"""The companion host: one long-lived process per play instance that owns one bot.

``Host`` implements ``companion_protocol.Host``; MCP and the control API are thin
adapters over ``call``. The mod does the rest: it takes the orders of players, of the
bots' chat and of this host at one desk (mcb-core/orders), runs the jobs and keeps their
records. Docs: COMPANION.md.

Threads
- The **worker** (``companion-worker``) owns the session: the bridge and the body. About
  every ``idle_s`` it polls the bridge and turns what the mod says into host events and
  into this host's copy of the job records.
- Callers (API, ingress) send their orders to the mod themselves (``order``) and
  otherwise only touch host state under ``_cond``.
- Death and respawn are the mod's (``CompanionKeeper``): the host reports the body's
  state, the mod's ``body_respawned`` and what it said, and opens a new session when
  the mod gives up (``companion_respawn_failed``) or the bridge is lost.
"""

from __future__ import annotations

import copy
import logging
import os
import queue
import re
import secrets
import signal
import threading
import time
from collections import deque
from datetime import UTC, datetime

from mclab.companion_intents import Actor
from mclab.companion_orders import UNREACHABLE, order_line
from mclab.companion_protocol import EVENT_TYPES, TERMINAL_STATES, HostError

log = logging.getLogger(__name__)

IDLE_S = 0.25
EVENT_LIMIT = 1000
JOB_LIMIT = 500  # finished jobs whose copy is kept for wait_job
MAILBOX_TIMEOUT_S = 5.0
MAX_WAIT_S = 60.0
RETRY_S = (1.0, 30.0)  # session (re)start backoff, doubling
# the mod's guard events, passed on as they are
GUARD_EVENTS = frozenset(
    {
        "defense",
        "defense_step",
        "defense_end",
        "sleep",
        "sleep_end",
        "chore",
        "chore_end",
    }
)
# what else of the mod's events the host passes on in its own words
RELAYED = GUARD_EVENTS | {
    "order",  # a job's record: queued, started, further, finished
    "job_step",
    "tactic",  # the order for the fight a bot now holds, whoever gave or ended it
    "bot_said",
    "team_said",
    "log_level_set",
}
# a job's record on the wire leaves out what is null
JOB_FIELDS = (
    "id",
    "intent",
    "args",
    "actor",
    "key",
    "state",
    "created_at",
    "started_at",
    "finished_at",
    "progress",
    "result",
    "error",
)
PROGRESS_FIELDS = ("stage", "done", "total", "detail")
# body states the mod brings the body back from (CompanionKeeper's GONE)
GONE_STATES = frozenset({"dead", "disconnected_or_dead", "spawn_timeout"})
BOT_NAME = re.compile(r"[A-Za-z0-9_]{3,16}")
DEFAULT_BOT = {"name": "MCBot"}
OPERATOR = Actor("api")


def _whole(job: dict) -> dict:
    """The record with every field, those that are null too."""
    out = {key: job.get(key) for key in JOB_FIELDS}
    out["args"] = out["args"] or {}
    progress = out["progress"] or {}
    out["progress"] = {key: progress.get(key) for key in PROGRESS_FIELDS}
    return out


class Host:
    def __init__(
        self,
        session_factory,
        *,
        bot,
        order=None,
        clock=time.time,
        idle_s: float = IDLE_S,
        event_limit: int = EVENT_LIMIT,
        job_limit: int = JOB_LIMIT,
        mailbox_timeout: float = MAILBOX_TIMEOUT_S,
        retry_s: tuple[float, float] = RETRY_S,
    ):
        """``order``: the line to the mod's desk (``companion_orders.order_line``)."""
        self._factory = session_factory
        self._order = order or order_line()
        self.bot = dict(bot) if isinstance(bot, dict) else {"name": str(bot)}
        self.clock = clock
        self.idle_s, self.job_limit = idle_s, job_limit
        self.mailbox_timeout, self.retry_s = mailbox_timeout, retry_s
        self._cond = threading.Condition(threading.RLock())
        # the mod's job records as last told, the oldest first
        self._jobs: dict[str, dict] = {}
        self._keep_body_job = False  # what the mod does with the body goes on later
        self._events: deque[dict] = deque(maxlen=event_limit)
        self._seq = 0
        self._listeners: list = []
        self._session_state, self._session_detail = "starting", None
        self._mailbox: queue.Queue = queue.Queue()
        self._wake = threading.Event()
        self._stopping = threading.Event()
        self._dead = False  # the body is gone and the mod is bringing it back
        # the bridge read and the newest of its events passed on
        self._cursor: tuple[object, int] = (None, -1)
        self._tactic: dict | None = None  # the order for the fight last told
        self._session = None
        self._thread: threading.Thread | None = None

    @property
    def name(self) -> str:
        return str(self.bot.get("name") or DEFAULT_BOT["name"])

    # --- lifecycle --------------------------------------------------------------------
    def start(self) -> None:
        self._thread = threading.Thread(
            target=self._work, name="companion-worker", daemon=True
        )
        self._thread.start()

    def wait_ready(self, timeout: float) -> bool:
        """True once a session is up (tests and main use it; jobs wait in the mod)."""
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            with self._cond:
                if self._session_state == "ready":
                    return True
            time.sleep(0.005)
        return False

    def shutdown(self, timeout: float = 30.0, *, keep_builds: bool = False) -> None:
        """End what the bot does and stop the worker, which takes the body out (a
        logout that saves) before it closes the bridge. ``keep_builds``: a build under
        way is not ended. The mod sets it aside as the body leaves and goes on with it
        when the bot is back."""
        with self._cond:
            self._keep_body_job = keep_builds and any(
                job["intent"] == "build" and job["state"] == "running"
                for job in self._jobs.values()
            )
        self._stopping.set()
        with self._cond:
            self._cond.notify_all()
        self._wake.set()
        if self._thread is not None:
            self._thread.join(timeout)

    # --- the protocol --------------------------------------------------------------
    def call(self, intent, args, actor, *, key=None) -> dict:
        """Any order, carried out by the mod. Its answer, or why there is none."""
        if not isinstance(actor, Actor):
            return {"ok": False, "error": "actor must be an Actor"}
        try:
            reply = self._order(self.name, intent, args, actor, key)
        except Exception as error:  # noqa: BLE001 - never raise for a bad request
            log.exception("call %s failed", intent)
            return {"ok": False, "error": f"Internal error: {error}"}
        if intent == "status":
            if reply.get("error") == UNREACHABLE:
                reply = {"ok": True, "result": {"bot": self.name}}  # what is known here
            if reply.get("ok"):
                reply["result"] = self._with_session(reply["result"])
        elif reply.get("ok") and isinstance(reply["result"].get("job"), dict):
            self._take(reply["result"]["job"], overwrite=False)
        return reply

    def status(self) -> dict:
        return self.call("status", {}, OPERATOR)["result"]

    def brief(self) -> dict:
        """The session's state and the running job, without asking the mod."""
        with self._cond:
            running = [j for j in self._jobs.values() if j["state"] == "running"]
            return {
                "session": self._session_state,
                "job": copy.deepcopy(running[-1]) if running else None,
            }

    def _with_session(self, value: dict) -> dict:
        """The mod's status with this host's part: how its session is. A session that
        is not up says more than a body that is not there."""
        with self._cond:
            state, detail = self._session_state, self._session_detail
        said = {
            "starting": "Starting up: spawning the bot.",
            "died": "I died; coming back.",
            "lost": f"Lost the body ({detail}); reconnecting.",
            "stopped": "Not running.",
        }.get(state)
        value = {
            **value,
            "bot_id": self.bot.get("id"),
            "session": state,
            "session_detail": detail,
        }
        if said is not None:
            value["explanation"] = said
        value.setdefault("explanation", "The game server does not answer.")
        return value

    def knows(self, job_id: str) -> bool:
        """Whether this host has (or had) the job: a fleet routes by it."""
        with self._cond:
            return job_id in self._jobs

    def wait_job(self, job_id: str, timeout: float) -> dict | None:
        """The job once it is over, or as it is when ``timeout`` (s) ends. The mod is
        asked before and after: its word counts, also when an event went missing."""

        def over():
            return self._stopping.is_set() or (
                self._jobs.get(job_id, {}).get("state") in TERMINAL_STATES
            )

        with self._cond:
            if job_id not in self._jobs:
                return None
            done = over()
        if not done:
            self._refresh(job_id)
            with self._cond:
                done = self._cond.wait_for(over, timeout=max(0.0, float(timeout)))
            if not done and timeout > 0:
                self._refresh(job_id)
        with self._cond:
            job = self._jobs.get(job_id)
            return copy.deepcopy(job) if job is not None else None

    def _refresh(self, job_id: str) -> None:
        reply = self._order(self.name, "job_status", {"job_id": job_id}, OPERATOR)
        if reply.get("ok"):
            self._take(reply["result"]["job"])
        elif str(reply.get("error")).startswith("No job"):  # the server restarted
            with self._cond:
                job = self._jobs.get(job_id)
                if job is not None and job["state"] not in TERMINAL_STATES:
                    job.update(
                        state="failed",
                        finished_at=self.clock(),
                        error="lost: the game server restarted",
                    )
                    self._emit_locked("job_finished", copy.deepcopy(job))

    def _take(self, job: dict, *, overwrite: bool = True) -> dict:
        """Keep the mod's record of a job; without ``overwrite`` only one not yet kept
        (the events may have brought a later one already)."""
        job = _whole(job)
        with self._cond:
            if overwrite or job["id"] not in self._jobs:
                self._jobs[job["id"]] = job
                over = [
                    i for i, j in self._jobs.items() if j["state"] in TERMINAL_STATES
                ]
                for old in over[: max(0, len(self._jobs) - self.job_limit)]:
                    del self._jobs[old]
                self._cond.notify_all()
        return job

    def subscribe(self, callback):
        """Register ``callback(event)`` for every emitted event; returns unsubscribe."""
        with self._cond:
            self._listeners.append(callback)

        def unsubscribe():
            with self._cond:
                try:
                    self._listeners.remove(callback)
                except ValueError:
                    pass

        return unsubscribe

    def events(
        self,
        after: int = 0,
        wait: float = 0.0,
        *,
        types=None,
        limit: int | None = None,
    ) -> dict:
        wait = max(0.0, min(float(wait), MAX_WAIT_S))
        type_set = frozenset(types) if types is not None else None

        def matching():
            return [
                e
                for e in self._events
                if e["seq"] > after and (type_set is None or e["type"] in type_set)
            ]

        with self._cond:
            if wait > 0:
                self._cond.wait_for(
                    lambda: bool(matching()) or self._stopping.is_set(), timeout=wait
                )
            found = matching()
            if limit is not None and limit > 0:
                found = found[-int(limit) :]
            return {
                "latest": self._seq,
                "events": [copy.deepcopy(e) for e in found],
            }

    def trial(self, spec) -> dict:
        """Set the scene for an operator's combat trial (control API ``/trial`` only:
        no intent, so no MCP tool and no chat command can reach it). Shaped as call."""
        if not isinstance(spec, dict):
            return {"ok": False, "error": "a trial is a JSON object"}
        try:
            return {"ok": True, "result": self._on_worker(lambda s: s.trial(spec))}
        except (ValueError, HostError) as error:
            return {"ok": False, "error": str(error)}

    def note(self, type: str, data: dict) -> None:
        if type not in EVENT_TYPES:
            raise ValueError(f"Unknown event type {type!r}")
        self._emit(type, dict(data))

    # --- the worker's mailbox ---------------------------------------------------------
    def _on_worker(self, fn):
        """Run ``fn(session)`` on the worker thread (the bridge has
        thread affinity)."""
        if threading.current_thread() is self._thread:
            return fn(self._require_session())
        box = {"done": threading.Event()}
        self._mailbox.put((fn, box))
        self._wake.set()
        if not box["done"].wait(self.mailbox_timeout):
            box["abandoned"] = True
            raise HostError("The bot is busy; try again in a moment")
        if "error" in box:
            raise box["error"]
        return box["value"]

    def on_bridge(self, fn):
        """Run ``fn(bridge)`` on the worker thread: for the hub-wide ops (the team
        book is the body's, whichever bot asks)."""
        return self._on_worker(lambda session: fn(session.bridge))

    def _require_session(self):
        if self._session is None:
            raise HostError("The bot is not in the world right now")
        return self._session

    def _service_mailbox(self) -> None:
        while True:
            try:
                fn, box = self._mailbox.get_nowait()
            except queue.Empty:
                return
            if box.get("abandoned"):
                continue
            try:
                box["value"] = fn(self._require_session())
            except Exception as error:  # noqa: BLE001 - handed to the caller
                box["error"] = error
            finally:
                box["done"].set()

    # --- events -----------------------------------------------------------------------
    def _emit(self, kind: str, data: dict) -> None:
        with self._cond:
            self._emit_locked(kind, data)

    def _emit_locked(self, kind: str, data: dict) -> None:
        self._seq += 1
        event = {
            "seq": self._seq,
            "at": self.clock(),
            "type": kind,
            "data": data,
            "bot": self.bot.get("id"),
            "bot_name": self.bot.get("name"),
        }
        self._events.append(event)
        listeners = list(self._listeners)
        self._cond.notify_all()
        for callback in listeners:
            try:
                callback(copy.deepcopy(event))
            except Exception:  # noqa: BLE001 - a subscriber never breaks the host
                log.exception("event listener failed for %s", kind)

    def _session_event(self, state: str, detail: str | None = None) -> None:
        with self._cond:
            self._session_state, self._session_detail = state, detail
            self._emit_locked("session", {"state": state, "detail": detail})

    # --- what the mod says ------------------------------------------------------------
    def _fresh(self, session) -> list[dict]:
        """The bridge's events not yet passed on, oldest first. The cursor is the
        events' own ``sequence``: the bridge trims old events, so an index would slip. A
        new bridge starts it over."""
        bridge = session.bridge
        read, seq = self._cursor
        if bridge is not read:
            seq = -1
        fresh = sorted(
            (
                event
                for event in list(bridge.events)
                if event.get("type") in RELAYED and event.get("sequence", -1) > seq
            ),
            key=lambda e: e["sequence"],
        )
        if fresh:
            seq = fresh[-1]["sequence"]
        self._cursor = (bridge, seq)
        return fresh

    def _relay(self, session) -> None:
        for event in self._fresh(session):
            kind, data = event["type"], dict(event.get("data") or {})
            if kind in GUARD_EVENTS:
                self._emit(kind, {**data, "job": self._running()})
            elif kind == "order":
                if self._mine(data.get("bot")):
                    self._relay_job(session, data["type"], data["job"])
            elif kind == "job_step":
                self._relay_step(data)
            elif kind == "tactic":
                self._relay_tactic(data)
            elif kind == "log_level_set":
                session.log_level_is(data["level"])
            elif self._mine(data.get("name")):
                said = {"text": data["text"], "to": data.get("to")}
                if kind == "team_said":
                    said |= {"channel": "team", "team": data["team"]}
                    said["heard"] = list(data.get("heard") or ())
                self._emit("chat_out", said)

    def _mine(self, name) -> bool:
        return str(name).lower() == self.name.lower()

    def _running(self) -> str | None:
        job = self.brief()["job"]
        return job["id"] if job else None

    def _relay_job(self, session, kind: str, job: dict) -> None:
        """A job's record changed. Its progress comes as ``{id, intent, args, actor,
        progress}``; everything else is the whole record."""
        if kind == "job_progress":
            told = _whole(job)
            with self._cond:
                kept = self._jobs.get(job["id"])
                if kept is not None:
                    kept["progress"] = told["progress"]
                    job = copy.deepcopy(kept)
                fields = ("id", "intent", "actor", "progress")
                self._emit_locked(kind, {k: copy.deepcopy(told[k]) for k in fields})
        else:
            job = self._take(job)
            self._emit(kind, copy.deepcopy(job))
        if kind != "job_queued" and job.get("state") is not None:
            try:
                session.record_progress(job)
            except Exception as error:  # noqa: BLE001 - progress.json is a convenience
                log.warning("progress.json not written: %s", error)

    def _relay_step(self, data: dict) -> None:
        """One step of a job's body work. Job events are shared: the bridge holds every
        body's, and only the jobs of this bot are its own."""
        with self._cond:
            job = self._jobs.get(data.get("job_id"))
            if job is None or data.get("step") is None:
                return
            step = {"id": job["id"], "intent": job["intent"], "step": data["step"]}
            self._emit_locked("job_step", step)

    def _relay_tactic(self, data: dict) -> None:
        """Said when it is news: the body tells of an order again when it is renewed."""
        terms = {k: v for k, v in data.items() if k != "remaining_s"}
        if terms != self._tactic:
            self._tactic = terms
            self._emit("tactic", data)

    # --- the worker -------------------------------------------------------------------
    def _work(self) -> None:
        retry = self.retry_s[0]
        while not self._stopping.is_set():
            try:
                if self._session is None:
                    if self._open_session():
                        retry = self.retry_s[0]
                    else:
                        self._pause(retry)
                        retry = min(retry * 2, self.retry_s[1])
                    continue
                self._tick()
                self._pause(self.idle_s)
            except Exception:  # noqa: BLE001 - the worker never dies
                log.exception("companion worker")
                self._pause(self.idle_s)
        self._close_session()

    def _pause(self, seconds: float) -> None:
        self._service_mailbox()
        if self._wake.wait(seconds):
            self._wake.clear()
        self._service_mailbox()

    def _open_session(self) -> bool:
        self._session_event("starting")
        session = None
        try:
            session = self._factory()
            session.start()
        except Exception as error:  # noqa: BLE001 - retried with backoff
            log.exception("companion session did not start")
            self._session_event("lost", f"could not start: {error}")
            if session is not None:
                self._close(session, despawn=False)
            return False
        with self._cond:
            self._session = session
            self._dead = False
            open_jobs = [
                i for i, j in self._jobs.items() if j["state"] not in TERMINAL_STATES
            ]
        self._session_event("ready")
        for job_id in open_jobs:  # what became of them while nobody listened
            self._refresh(job_id)
        self._take_up()
        return True

    def _take_up(self) -> None:
        """What the bot is at already, as when only this host was restarted."""
        reply = self._order(self.name, "status", {}, OPERATOR)
        job = reply["result"].get("job") if reply.get("ok") else None
        if job is not None:
            self._take(job)

    def _close_session(self) -> None:
        session, self._session = self._session, None
        if session is not None:
            if not self._keep_body_job:
                self.call("stop", {}, OPERATOR)
            try:
                self._relay(session)
            except Exception as error:  # noqa: BLE001 - nothing more to do
                log.warning("the last events were not read: %s", error)
            self._close(session, despawn=True)
        with self._cond:
            self._session_state, self._session_detail = "stopped", None
            self._cond.notify_all()

    @staticmethod
    def _close(session, *, despawn: bool) -> None:
        try:
            session.close(despawn=despawn)
        except Exception as error:  # noqa: BLE001 - nothing more to do
            log.warning("session close failed: %s", error)

    def _tick(self) -> None:
        session = self._session
        try:
            state = session.idle()
            self._relay(session)
            self._watch_body(session, state)
        except Exception as error:  # noqa: BLE001 - classified below
            if self._health(session) == "lost":
                self._lose(session, str(error))
            else:
                log.warning("poll failed (session healthy): %s", error)

    def _watch_body(self, session, state) -> None:
        """Report the body's state and the mod's own return of it. When the mod gave up
        bringing it back the session is lost."""
        if state in GONE_STATES and not self._dead:
            self._dead = True
            self._session_event("died", f"body state {state}")
        for notice in session.take_notices():
            if notice["type"] == "companion_respawn_failed":
                self._lose(session, f"respawn failed: {notice.get('reason')}")
                return
            if not self._dead:  # died and came back between two polls
                self._session_event("died", "the body died")
            self._dead = False
            self._session_event("ready", "respawned")
            # the mod said it in the world itself; this is only the host's chat log
            if notice.get("text"):
                self._emit("chat_out", {"text": notice["text"], "to": None})
        if self._dead and state == "ready":
            self._dead = False
            self._session_event("ready", "respawned")

    @staticmethod
    def _health(session) -> str:
        try:
            return session.health()
        except Exception:  # noqa: BLE001 - unanswerable: lost
            return "lost"

    def _lose(self, session, detail) -> None:
        """The session is gone; the worker opens another. What became of the jobs the
        mod had is asked then."""
        self._session_event("lost", str(detail))
        with self._cond:
            if self._session is session:
                self._session = None
        self._close(session, despawn=False)


# --- the process ---------------------------------------------------------------------


def load_bot(
    settings: dict, root=None, bot_id: str | None = None, *, names=None
) -> dict:
    """A bot's profile.

    Without ``bot_id`` (or for ``default``): ``bots/<config companion.bot>/bot.json``
    (default name MCBot). Another id is its own ``bots/<id>/bot.json`` if there is
    one, else, for ``mcbot<N>``, a copy of the first bot's profile named MCBot<N>.
    ``names`` (a ``BotNames``) is the operator's renames: they win over the profile."""
    profile = _profile(settings, root, bot_id)
    renamed = (names.renamed if names is not None else {}).get(bot_id or "default")
    if renamed:
        profile["name"] = renamed
    return profile


def _profile(settings: dict, root, bot_id: str | None) -> dict:
    from mclab.paths import ROOT, read_json

    root = root or ROOT
    base_id = (settings.get("companion") or {}).get("bot", "default")

    def profile_at(identity):
        path = root / "bots" / identity / "bot.json"
        profile = dict(read_json(path)) if path.is_file() else None
        return path, profile

    def checked(path, profile):
        profile.setdefault("name", DEFAULT_BOT["name"])
        if not BOT_NAME.fullmatch(str(profile["name"])):
            raise ValueError(f"{path}: name must be 3-16 letters, digits or _")
        return profile

    base_path, base = profile_at(base_id)
    if bot_id in (None, "default"):
        return checked(base_path, base if base is not None else {})
    path, own = profile_at(bot_id)
    if own is not None:
        own.setdefault("id", bot_id)
        return checked(path, own)
    from mclab.companion_names import bot_name_for

    try:
        name = bot_name_for(bot_id)
    except ValueError:
        raise ValueError(f"No bot profile bots/{bot_id}/bot.json") from None
    derived = copy.deepcopy(checked(base_path, base if base is not None else {}))
    derived.update({"id": bot_id, "name": name})
    return derived


def world_spawn_for(settings: dict):
    """Where a bot without a kept position comes in: None, the level's spawn (the mod
    reads it from ``level.dat``), or on the arena server (``companion.spawn:
    "lobby"``) a function giving the lobby's cell, built first."""
    spawn = (settings.get("companion") or {}).get("spawn", "level")
    if spawn == "level":
        return None
    if spawn == "lobby":
        from mclab.arena import client as arena_client

        return arena_client.lobby_world_spawn
    raise ValueError(f"companion.spawn must be 'level' or 'lobby', not {spawn!r}")


def session_factory(bot: dict, *, results=None, world_spawn=None, slot=None):
    """New Session per (re)connect: its own results folder.

    ``slot`` is the bot's place in a fleet. The first one (``default``, or none) keeps
    the results folder a single bot always had; every other bot gets its own, so two
    bots never share a file. The mod keeps each companion's spot and defence settings
    (``mcb-companions.json`` in the world), by name.
    ``world_spawn``: None (the level's), or a function giving the cell to start at."""
    from mclab.companion_session import Session, _defense_settings
    from mclab.paths import ROOT

    results = results or ROOT / "results/companion-host"
    defense = bot.get("defense")
    _defense_settings(defense)  # a typo fails here, not at the first spawn
    if slot not in (None, "default"):
        results = results / slot

    def make():
        stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
        return Session(
            bot["name"],
            folder=results / stamp,
            defense=defense,
            spawn_point=world_spawn,
        )

    return make


def member_factory(settings, runtime, world_spawn, *, root=None):
    """The fleet's factory: ``make(fleet_id)`` loads the bot's profile, starts its
    host (worker, session). The name book (``bot-names.json`` in
    ``runtime``) is read at every build, so a restarted bot comes back renamed."""
    from mclab.companion_fleet import Member
    from mclab.companion_names import BotNames

    def make(fleet_id):
        bot = load_bot(settings, root, fleet_id, names=BotNames.load(runtime))
        bot.setdefault("id", fleet_id)
        host = Host(
            session_factory(bot, world_spawn=world_spawn, slot=fleet_id),
            bot=bot,
        )
        mode = bot.get("chat_mode") or "talker"
        member = Member(fleet_id, bot, host, chat_mode=mode)
        host.start()
        return member

    return make


def _start_adapters(fleet, settings, token, runtime, *, on_shutdown=None):
    """API and chat ingress over the whole fleet, each optional: a missing or failing
    one is logged. ``on_shutdown`` is the API's ``POST /shutdown`` hook (the
    supervisor's stop)."""
    from mclab.companion_session import write_atomic

    stops = []
    try:
        from mclab import companion_api

        server = companion_api.serve(
            fleet,
            port=settings["companion_port"],
            token=token,
            on_shutdown=on_shutdown,
        )
        stops.append(server.shutdown)
        write_atomic(
            runtime / "companion-host.json",
            {"port": server.port, "token": token, "pid": os.getpid()},
        )
    except Exception:  # noqa: BLE001 - the host still plays without it
        log.exception("control API not started")
    try:
        from mclab import companion_chat, companion_ingress, paths

        on_match = _start_match_follower(fleet, stops)
        chat = companion_chat.ChatLink(fleet, companion_chat.bridge_chat_post())
        lobby = None
        if paths.is_arena_instance(paths.INSTANCE.name):
            lobby = _start_lobby_link(fleet, runtime, stops)
        ingress = companion_ingress.Ingress(
            fleet,
            companion_ingress.bridge_events_source(),
            chat=chat,
            players=companion_ingress.bridge_players_source(),
            on_lobby_wanted=lobby,
            on_match=on_match,
        )
        ingress.start()
        stops.append(ingress.stop)
    except Exception:  # noqa: BLE001
        log.exception("chat ingress not started")
    return stops


def _start_match_follower(fleet, stops):
    """Tell the fleet of the matches the arena mod's series play, on
    every server; returns the call that makes it look at once."""
    from mclab import arena_match_follower

    follower = arena_match_follower.MatchFollower(fleet)
    follower.start()
    stops.append(follower.stop)
    return follower.wake


def _start_lobby_link(fleet, runtime, stops):
    """Serve the arena mod's lobby (its bots and matches); returns the call that makes
    the link report at once."""
    from mclab import arena_lobby_link, arena_lobby_match

    link = arena_lobby_link.LobbyLink(
        fleet,
        runtime,
        play=lambda config: arena_lobby_match.play(config, runtime=runtime),
    )
    link.start()
    stops.append(link.stop)
    return link.wake


def main(argv=None) -> int:
    """``python -m mclab.companion_host``: run the play instance's companions until
    the control API's ``POST /shutdown`` (the supervisor) or SIGTERM / Ctrl+Break /
    Ctrl+C. One bot (MCBot) starts; the API adds and removes the others on demand
    (``POST /bots``). On the way out: adapters stop, the jobs are cancelled, the
    bodies halt and despawn (a logout that saves), memory and bridges close,
    ``companion-host.json`` is removed."""
    from mclab import paths
    from mclab.companion_fleet import Fleet
    from mclab.companion_session import instance_runtime

    logging.basicConfig(
        level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s"
    )
    from mclab import prune

    prune.sweep_in_background()  # idle host sessions and old runs; not under pytest
    settings = paths.config()
    runtime = instance_runtime()
    fleet = Fleet(member_factory(settings, runtime, world_spawn_for(settings)))
    stopping = threading.Event()

    def stop(*_):
        stopping.set()

    for name in ("SIGTERM", "SIGBREAK", "SIGINT"):
        if (number := getattr(signal, name, None)) is not None:
            signal.signal(number, stop)
    fleet.add()  # the first bot; a bad profile stops the host here, at start
    stops = _start_adapters(
        fleet, settings, secrets.token_urlsafe(32), runtime, on_shutdown=stop
    )
    try:
        while not stopping.wait(0.5):
            pass
    except KeyboardInterrupt:
        pass
    finally:
        for halt in reversed(stops):
            try:
                halt()
            except Exception:  # noqa: BLE001 - stop the rest anyway
                log.exception("adapter stop failed")
        fleet.shutdown()
        (runtime / "companion-host.json").unlink(missing_ok=True)
    return 0


__all__ = [
    "Host",
    "HostError",
    "main",
]

if __name__ == "__main__":
    raise SystemExit(main())
