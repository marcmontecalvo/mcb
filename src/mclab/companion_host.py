"""The companion host: one long-lived process per play instance that owns one bot.

``Host`` implements ``companion_protocol.Host``; MCP, the control API, the talker and
``/mcb`` are thin adapters over ``call``. Docs: COMPANION.md.

Threads
- The **worker** (``companion-worker``) owns the session: the bridge, the body, world
  memory and places. About every ``idle_s`` it sends the jobs waiting for the mod,
  reads the mod's snapshot of each job it sent, and tells the world memory the body is
  there. Nothing here queues or cancels: the mod's ``JobQueue`` runs the jobs one
  after another and ends them.
- Callers (API, talker, ingress) only touch host state under ``_cond`` and the
  session's thread-safe ``say``. Place reads/writes are posted to a mailbox the
  worker serves between ticks.
- Stop / ``when="now"``: ``now`` sends its job with ``replace`` (the mod ends the
  body's job and queued jobs); a stop has the worker send ``job_stop`` and ``release``
  and marks the records. The session itself is never torn down by a stop.
- Death and respawn are the mod's (``CompanionKeeper``): the host reports the body's
  state, the mod's ``body_respawned`` and what it said, and opens a new session when
  the mod gives up (``companion_respawn_failed``) or the bridge is lost.
"""

from __future__ import annotations

import copy
import logging
import math
import os
import queue
import re
import secrets
import signal
import threading
import time
from collections import deque
from datetime import UTC, datetime

from mclab import companion_intents, companion_jobs
from mclab.companion_body import BodyDied
from mclab.companion_intents import (
    INTENTS,
    JOB_INTENTS,
    UNTRUSTED_INTENTS,
    Actor,
    authorized,
    validate,
)
from mclab.companion_jobs import JobFailed
from mclab.companion_protocol import EVENT_TYPES, TERMINAL_STATES, HostError
from mclab.companion_status import STALL_SECONDS

log = logging.getLogger(__name__)

IDLE_S = 0.25
EVENT_LIMIT = 1000
JOB_LIMIT = 500  # finished jobs kept for job_status / idempotency keys
MAILBOX_TIMEOUT_S = 5.0
MAX_WAIT_S = 60.0
PROGRESS_EVENT_S = 1.0  # job_progress events at most this often (a stage change always)
RETRY_S = (1.0, 30.0)  # session (re)start backoff, doubling
# standing still is the job (follow), or the night
QUIET_STAGES = {"waiting", "lost sight", "sleeping"}
# the mod's guard events
GUARD_EVENTS = ("defense", "defense_step", "defense_end", "sleep", "sleep_end")
# body states the mod brings the body back from (CompanionKeeper's GONE)
GONE_STATES = frozenset({"dead", "disconnected_or_dead", "spawn_timeout"})
BOT_NAME = re.compile(r"[A-Za-z0-9_]{3,16}")
DEFAULT_BOT = {"name": "MCBot"}


def _new_id() -> str:
    return "j-" + secrets.token_hex(4)


def _spent(spec, snapshot: dict) -> dict | None:
    """What a job cut short had done by then, for the kinds that count it."""
    return spec.spent(snapshot.get("state") or {}) if spec.spent is not None else None


class Host:
    def __init__(
        self,
        session_factory,
        *,
        bot,
        clock=time.time,
        idle_s: float = IDLE_S,
        event_limit: int = EVENT_LIMIT,
        job_limit: int = JOB_LIMIT,
        mailbox_timeout: float = MAILBOX_TIMEOUT_S,
        retry_s: tuple[float, float] = RETRY_S,
    ):
        self._factory = session_factory
        self.bot = dict(bot) if isinstance(bot, dict) else {"name": str(bot)}
        self.clock = clock
        self.idle_s, self.job_limit = idle_s, job_limit
        self.mailbox_timeout, self.retry_s = mailbox_timeout, retry_s
        self._cond = threading.Condition(threading.RLock())
        self._jobs: dict[str, dict] = {}
        self._keys: dict[str, str] = {}
        # jobs not yet sent to the mod (no session, or the body not ready), oldest first
        self._unsent: list[str] = []
        # jobs the mod has: host id -> (the mod's job id, its spec); one start each
        self._sent: dict[str, tuple[str, object]] = {}
        # host id -> the mod's id of every job on record, over or not
        self._java_ids: dict[str, str] = {}
        self._keep_body_job = False  # what the mod does with the body goes on later
        self._told: dict[str, dict] = {}  # host id -> the progress last told
        self._active: str | None = None  # the job shown as running (until finished)
        self._events: deque[dict] = deque(maxlen=event_limit)
        self._seq = 0
        self._listeners: list = []
        self._progress_at: dict[str, tuple[float, float]] = {}  # id -> (update, event)
        self._snapshot: dict = {}
        self._snap_at = -math.inf
        self._moved_at = clock()
        self._session_state, self._session_detail = "starting", None
        self._last_failure: str | None = None
        self._mailbox: queue.Queue = queue.Queue()
        self._wake = threading.Event()
        self._stopping = threading.Event()
        self._ready = threading.Event()
        self._dead = False  # the body is gone and the mod is bringing it back
        # the guard runs in the mod; its events are relayed from the bridge
        self._defending: str | None = None  # the reason, while the guard defends
        self._sleeping = False  # in bed, or on the way there
        self._defense_resting: float = 0.0
        # the mod events relayed from the bridge (guard, job steps): per stream, the
        # bridge read and the newest sequence relayed from it
        self._cursors: dict[str, tuple[object, int]] = {}
        # the last order the body confirmed, and the clock() it lapses at (None: never)
        self._tactic: tuple[dict, float | None] = (
            {"mode": "auto", "active": True},
            None,
        )
        self._team_say_fn = None
        self._team_status_fn = None
        self._session = None
        self._thread: threading.Thread | None = None

    def attach_team(self, *, team_say=None, team_status=None) -> None:
        """Bind the fleet's team_say / team_status callbacks."""
        with self._cond:
            self._team_say_fn = team_say
            self._team_status_fn = team_status

    def tactic(self) -> dict:
        """The order this bot last got from the body, auto once it has lapsed."""
        with self._cond:
            snap, lapses = self._tactic
            if lapses is not None and self.clock() >= lapses:
                return {"mode": "auto", "active": True}
            return dict(snap)

    def give_tactic(self, args: dict, issued_by: str | None) -> dict:
        """Give the order through the body (the team book holds it) and say so."""
        snap = self._on_worker(lambda s: s.give_directive(**args, issued_by=issued_by))
        remaining = snap.get("remaining_s")
        with self._cond:
            self._tactic = (
                snap,
                None if remaining is None else self.clock() + remaining,
            )
            self._emit_locked("tactic", dict(snap))
        return snap

    def say_raw(self, text: str, to: str | None = None) -> None:
        """Speak in Minecraft without emitting a public chat_out mirror event."""
        session = self._session
        if session is None:
            raise HostError("The bot is not in the world right now")
        session.say(text, to)

    # --- lifecycle --------------------------------------------------------------------
    def start(self) -> None:
        self._thread = threading.Thread(
            target=self._work, name="companion-worker", daemon=True
        )
        self._thread.start()

    def wait_ready(self, timeout: float) -> bool:
        """True once a session is up (tests and main use it; jobs simply queue)."""
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            with self._cond:
                if self._session_state == "ready":
                    return True
            time.sleep(0.005)
        return False

    def shutdown(self, timeout: float = 30.0, *, keep_builds: bool = False) -> None:
        """Cancel the job and the queue, stop the worker; it halts the body and
        despawns it (a logout that saves) before closing memory and the bridge.
        ``keep_builds``: a build under way is not ended in the mod, only here. The mod
        sets it aside as the body leaves and goes on with it when the bot is back."""
        with self._cond:
            self._keep_body_job = keep_builds and any(
                spec.lasts and self._jobs[job_id]["state"] == "running"
                for job_id, (_, spec) in self._sent.items()
            )
        self._stopping.set()
        with self._cond:
            why = "the host is stopping"
            if self._keep_body_job:
                why += "; the build goes on when the bot is back"
            self._cancel_all_locked(why)
            self._cond.notify_all()
        self._wake.set()
        if self._thread is not None:
            self._thread.join(timeout)

    # --- the protocol --------------------------------------------------------------
    def call(self, intent, args, actor, *, key=None) -> dict:
        try:
            if not isinstance(actor, Actor):
                raise ValueError("actor must be an Actor")
            if intent not in INTENTS:
                validate(intent, args)  # raises the readable "Unknown intent"
            if intent not in UNTRUSTED_INTENTS and not authorized(actor):
                who = actor.name or actor.source
                return {
                    "ok": False,
                    "error": f"Not allowed: {who} may not use {intent}; "
                    "ask the bot's owner",
                }
            boss = False
            if intent == "attack" and actor.source == "api" and "boss" in (args or {}):
                # operator-only (O7): a planned boss fight is ordered by the lab's
                # own API, never by the public attack schema, an MCP tool or chat
                args = dict(args)
                boss = args.pop("boss")
                if type(boss) is not bool:
                    raise ValueError("boss must be true or false")
            clean = validate(intent, args)
            if boss:
                clean["boss"] = True
            if intent == "attack" and "player" in clean["target"]:
                self._check_player_target(clean["target"]["player"], actor)
            if key is not None and (
                not isinstance(key, str) or not 1 <= len(key) <= 128
            ):
                raise ValueError("key must be a string of 1 to 128 characters")
            return {"ok": True, "result": self._dispatch(intent, clean, actor, key)}
        except (ValueError, LookupError, HostError) as error:
            return {"ok": False, "error": str(error).strip("'\"")}
        except Exception as error:  # noqa: BLE001 - never raise for a bad request
            log.exception("call %s failed", intent)
            return {"ok": False, "error": f"Internal error: {error}"}

    def _check_player_target(self, name: str, actor: Actor) -> None:
        """Hitting a player is stricter than commanding the bot: the bot is never its
        own target, and only the operator or someone the config names may order it.
        The owner may name themselves: the target is whoever is named."""
        if str(self.bot.get("name") or "").lower() == name.lower():
            raise ValueError("The bot cannot attack itself")
        if not companion_intents.may_attack_players(actor):
            who = actor.name or actor.source
            raise HostError(
                f"Not allowed: {who} may not attack a player; only the bot's owner "
                "or an allowlisted player may"
            )

    def knows(self, job_id: str) -> bool:
        """Whether this host has (or had) the job: a fleet routes by it."""
        with self._cond:
            return job_id in self._jobs

    def wait_job(self, job_id: str, timeout: float) -> dict | None:
        with self._cond:
            if job_id not in self._jobs:
                return None
            self._cond.wait_for(
                lambda: job_id not in self._jobs
                or self._jobs[job_id]["state"] in TERMINAL_STATES,
                timeout=max(0.0, float(timeout)),
            )
            job = self._jobs.get(job_id)
            return copy.deepcopy(job) if job is not None else None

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

    def status(self) -> dict:
        with self._cond:
            job = self._jobs.get(self._active) if self._active else None
            value = {
                "bot": self.bot.get("name"),
                "bot_id": self.bot.get("id"),
                "session": self._session_state,
                "session_detail": self._session_detail,
                **copy.deepcopy(self._snapshot),
                "job": copy.deepcopy(job),
                "queue": [
                    self._brief(j)
                    for j in self._jobs.values()
                    if j["state"] == "queued"
                ],
                "last_failure": self._last_failure,
                "defense": {
                    "active": self._defending,
                    "resting": self._defense_resting,
                },
                "sleeping": self._sleeping,
                "tactic": self.tactic(),
            }
            value["explanation"] = self._explain(value, job)
        return value

    # --- requests ------------------------------------------------------------------
    def _dispatch(self, intent, args, actor, key):
        if intent == "status":
            return self.status()
        if intent == "say":
            return self._say(args["text"], args["to"])
        if intent == "team_say":
            if self._team_say_fn is not None:
                return self._team_say_fn(args["text"])
            return self._say(args["text"], None)
        if intent == "team_status":
            if self._team_status_fn is not None:
                return self._team_status_fn()
            return {
                "team": None,
                "arena": None,
                "mode": None,
                "members": [],
                "plan": None,
                "bot_states": {},
                "recent_messages": [],
            }
        if intent == "tactic":
            if not args:
                return {"tactic": self.tactic()}
            return {"tactic": self.give_tactic(args, actor.name or actor.source)}
        if intent == "list_places":
            return {"places": self._on_worker(lambda s: s.list_places())}
        if intent == "remember_place":
            return {
                "place": self._on_worker(
                    lambda s: s.remember_place(args["name"], args["pos"])
                )
            }
        if intent == "job_status":
            with self._cond:
                job = self._jobs.get(args["job_id"])
                if job is None:
                    raise HostError(f"No job {args['job_id']}")
                return {"job": copy.deepcopy(job)}
        if intent == "stop":
            return self._stop()
        if intent == "defense":
            return {"defense": self._on_worker(lambda s: s.defense_settings(args))}
        if intent == "log_level":
            return self._on_worker(lambda s: s.set_log_level(args.get("level")))
        if intent in JOB_INTENTS:
            return {"job": self._submit(intent, args, actor, key)}
        raise HostError(
            f"{intent} is not served"
        )  # pragma: no cover - INTENTS cover all

    def _say(self, text, to):
        session = self._session
        if session is None:
            raise HostError("The bot is not in the world right now")
        session.say(text, to)
        self._emit("chat_out", {"text": text, "to": to})
        return {"said": text, "to": to}

    def _submit(self, intent, args, actor, key) -> dict:
        with self._cond:
            if key is not None and key in self._keys:
                return copy.deepcopy(self._jobs[self._keys[key]])
            replaces = args.get("when", "now") == "now"
            job = self._new_job_locked(intent, args, actor, key, replaces=replaces)
            self._unsent.append(job["id"])
        self._wake.set()
        return copy.deepcopy(job)

    def _new_job_locked(self, intent, args, actor, key, *, replaces=False) -> dict:
        """A new queued record. ``replaces``: the mod ends the body's own job when this
        one starts, so the records before it are cancelled now."""
        job_id = _new_id()
        while job_id in self._jobs:
            job_id = _new_id()
        if replaces:
            self._cancel_all_locked(f"replaced by {job_id}")
        job = {
            "id": job_id,
            "intent": intent,
            "args": args,
            "actor": actor.to_dict(),
            "key": key,
            "state": "queued",
            "created_at": self.clock(),
            "started_at": None,
            "finished_at": None,
            "progress": {
                "stage": None,
                "done": None,
                "total": None,
                "detail": None,
            },
            "result": None,
            "error": None,
        }
        self._jobs[job_id] = job
        if key is not None:
            self._keys[key] = job_id
        self._emit_locked("job_queued", copy.deepcopy(job))
        self._prune_locked()
        return job

    def _stop(self) -> dict:
        """End the running job and drop the queued ones: the body stands still (the mod
        ends its jobs, walk and action) and every record is cancelled. A body that
        cannot be told to stop leaves the records as they are, and says so."""
        with self._cond:
            targets = self._open_locked()
            defending = self._defending is not None or self._sleeping
            # told now: once the mod ends its jobs, the worker may record them first
            running = self._active if self._active in targets else None
            cancelled = [i for i in targets if i != running]
        if targets:
            try:
                done = self._on_worker(
                    lambda session: self._halt_jobs(session, targets)
                )
            except HostError:
                raise
            except Exception as error:  # noqa: BLE001 - nothing was stopped
                raise HostError(f"Could not stop: {error}") from error
            with self._cond:
                self._cancel_all_locked("stopped", only=targets, results=done)
        if defending:
            # "stop" in a fight means stand still: the mod's guard rests a while. In
            # bed it means get up, for the rest of the night.
            # A stop of a job alone sends nothing.
            try:
                resting = self._on_worker(self._stop_guard)
                with self._cond:
                    self._defense_resting = resting
            except Exception as error:  # noqa: BLE001 - the job's stop stands
                log.warning("could not stop the guard: %s", error)
        return {"stopped": running, "cancelled": cancelled}

    def _stop_guard(self, session) -> float:
        defense = session.stop_defense()
        self._relay_guard(session)
        if isinstance(defense, dict) and "resting_ticks" in defense:
            ticks = defense["resting_ticks"] or 0
            return round(max(0.0, float(ticks)) / 20.0, 1)
        return float(getattr(session, "defense_resting", 0.0) or 0.0)

    def _open_locked(self) -> list[str]:
        """The jobs not yet ended, oldest first."""
        return [i for i, j in self._jobs.items() if j["state"] not in TERMINAL_STATES]

    def _halt_jobs(self, session, job_ids) -> dict[str, dict | None]:
        """Stop the body, then read what each of these jobs had done by then. The stop
        stands even when that cannot be read."""
        session.halt()
        session.restore_log_level()
        with self._cond:
            sent = {i: self._sent[i] for i in job_ids if i in self._sent}
        done = {}
        for job_id, (java_id, spec) in sent.items():
            try:
                done[job_id] = _spent(spec, session.job_snapshot(java_id))
            except Exception as error:  # noqa: BLE001 - the stop itself went through
                log.warning("could not read what job %s had done: %s", job_id, error)
        return done

    def _cancel_all_locked(self, reason: str, only=None, results=None):
        """Cancel the jobs not yet ended (of ``only``, if given), each with what it had
        done (``results``, by job id). Returns (the running job's id or None, the ids of
        the others). The mod is told separately (a stop) or by the job that replaces
        them (``replace``)."""
        running, cancelled = None, []
        for job_id in self._open_locked():
            if only is not None and job_id not in only:
                continue
            if job_id == self._active:
                running = job_id
            else:
                cancelled.append(job_id)
            result = (results or {}).get(job_id)
            self._finish_locked(
                self._jobs[job_id], "cancelled", result=result, error=reason
            )
        return running, cancelled

    def _on_worker(self, fn):
        """Run ``fn(session)`` on the worker thread (SQLite thread affinity)."""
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

    # --- events and job records -----------------------------------------------------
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

    def _finish_locked(self, job, state, *, result=None, error=None) -> None:
        if job["state"] in TERMINAL_STATES:
            return  # a stop and the worker's own reading of the mod can meet here
        job.update(state=state, finished_at=self.clock(), result=result, error=error)
        if state == "failed":
            self._last_failure = f"{job['intent']}: {error}"
        if self._active == job["id"]:
            self._active = None
        if job["id"] in self._unsent:
            self._unsent.remove(job["id"])
        self._sent.pop(job["id"], None)
        self._told.pop(job["id"], None)
        self._progress_at.pop(job["id"], None)
        self._emit_locked("job_finished", copy.deepcopy(job))

    def _prune_locked(self) -> None:
        excess = len(self._jobs) - self.job_limit
        for job_id in [
            i for i, j in self._jobs.items() if j["state"] in TERMINAL_STATES
        ][: max(0, excess)]:
            key = self._jobs.pop(job_id)["key"]
            self._java_ids.pop(job_id, None)
            if key is not None and self._keys.get(key) == job_id:
                del self._keys[key]

    def _progress(
        self, job_id, stage=None, done=None, total=None, detail=None, step=None
    ):
        """A running job's progress (throttled job_progress events), or with ``step``
        one body step's outcome (a job_step event each, never throttled)."""
        now = self.clock()
        with self._cond:
            job = self._jobs.get(job_id)
            if job is None or job["state"] != "running":
                return
            if step is not None:
                self._emit_locked(
                    "job_step", {"id": job_id, "intent": job["intent"], "step": step}
                )
                if (stage, done, total, detail) == (None, None, None, None):
                    return
            progress = job["progress"]
            new_stage = stage is not None and stage != progress["stage"]
            for name, value in (
                ("stage", stage),
                ("done", done),
                ("total", total),
                ("detail", detail),
            ):
                if value is not None:
                    progress[name] = value
            _, emitted = self._progress_at.get(job_id, (now, -math.inf))
            announce = new_stage or now - emitted >= PROGRESS_EVENT_S
            self._progress_at[job_id] = (now, now if announce else emitted)
            if announce:
                self._emit_locked(
                    "job_progress",
                    {
                        "id": job_id,
                        "intent": job["intent"],
                        "actor": copy.deepcopy(job["actor"]),
                        "progress": dict(progress),
                    },
                )
            record = copy.deepcopy(job) if announce else None
        if record is not None:
            self._record_progress(record)

    def _record_progress(self, job) -> None:
        session = self._session
        if session is None:
            return
        try:
            session.record_progress(job)
        except Exception as error:  # noqa: BLE001 - progress.json is a convenience
            log.warning("progress.json not written: %s", error)

    @staticmethod
    def _brief(job) -> dict:
        return {
            "id": job["id"],
            "intent": job["intent"],
            "args": copy.deepcopy(job["args"]),
        }

    def _explain(self, value, job) -> str:
        state = value["session"]
        if state == "starting":
            return "Starting up: spawning the bot."
        if state == "died":
            return "I died; coming back."
        if state == "lost":
            return f"Lost the body ({value['session_detail']}); reconnecting."
        if state == "stopped":
            return "Not running."
        if self._defending is not None:
            paused = f" ({job['intent']} paused)" if job is not None else ""
            return f"Defending: {self._defending}{paused}."
        if self._sleeping:
            paused = f" ({job['intent']} paused)" if job is not None else ""
            return f"Sleeping in a bed until morning{paused}."
        failure = (
            f" Last failure: {value['last_failure']}." if value["last_failure"] else ""
        )
        if job is None:
            where = value.get("position")
            text = "Idle" + (
                f" at {' '.join(str(math.floor(v)) for v in where)}" if where else ""
            )
            queued = f"; {len(value['queue'])} queued" if value["queue"] else ""
            return f"{text}{queued}.{failure}"
        progress = job["progress"]
        stage = progress["stage"] or "starting"
        counts = ""
        if progress["total"]:
            counts = f" {progress['done'] or 0:g}/{progress['total']:g}"
        updated = self._progress_at.get(job["id"], (job["started_at"] or 0, 0))[0]
        age = self.clock() - max(updated, self._moved_at)
        if age > STALL_SECONDS and stage not in QUIET_STAGES:
            return (
                f"Stalled on {job['intent']} ({stage}{counts}), no progress for "
                f"{age:.0f}s;{failure or ' no failure reported.'}"
            )
        detail = f" ({progress['detail']})" if progress["detail"] else ""
        return f"Running {job['intent']}: {stage}{counts}{detail}."

    def _publish(self, snapshot: dict) -> None:
        session = self._session
        resting = (
            float(getattr(session, "defense_resting", 0.0) or 0.0)
            if session is not None
            else 0.0
        )
        with self._cond:
            if snapshot.get("position") != self._snapshot.get("position"):
                self._moved_at = self.clock()
            self._snapshot = snapshot
            self._defense_resting = resting
            self._snap_at = time.monotonic()

    def _session_event(self, state: str, detail: str | None = None) -> None:
        with self._cond:
            self._session_state, self._session_detail = state, detail
            self._emit_locked("session", {"state": state, "detail": detail})

    # --- the worker -------------------------------------------------------------------
    def _fresh(self, session, stream: str, kinds) -> list[dict]:
        """The bridge's events of ``kinds`` not yet taken for ``stream``, oldest first.
        The cursor is the events' own ``sequence``: the bridge trims old events, so an
        index would slip. A new bridge starts the cursor over."""
        bridge = getattr(session, "bridge", None)
        if bridge is None:
            return []
        read, seq = self._cursors.get(stream, (None, -1))
        if bridge is not read:
            seq = -1
        fresh = sorted(
            (
                event
                for event in list(bridge.events)
                if event.get("type") in kinds and event.get("sequence", -1) > seq
            ),
            key=lambda e: e["sequence"],
        )
        if fresh:
            seq = fresh[-1]["sequence"]
        self._cursors[stream] = (bridge, seq)
        return fresh

    def _relay_guard(self, session) -> None:
        """Re-emit the mod's guard events (``defense``, ``defense_step``,
        ``defense_end``) as host events, tagged with the running job."""
        for event in self._fresh(session, "guard", GUARD_EVENTS):
            self._relay_one(event["type"], dict(event.get("data") or {}))

    def _job_steps(self, session) -> dict[str, list]:
        """The mod's new ``job_step`` events (a Java job's body steps, an attack's
        fights), by the mod id of their job. Job events are shared: the bridge holds
        every body's, and only the jobs this host sent are its own."""
        steps: dict[str, list] = {}
        for event in self._fresh(session, "steps", ("job_step",)):
            data = event.get("data") or {}
            if data.get("step") is not None:
                steps.setdefault(data.get("job_id"), []).append(data["step"])
        return steps

    def _relay_one(self, kind: str, data: dict) -> None:
        with self._cond:
            job_id = self._active
            self._emit_locked(kind, {**data, "job": job_id})
            if kind == "defense":
                self._defending = data.get("reason") or "a threat"
            elif kind == "defense_end":
                self._defending = None
                self._told.pop(job_id, None)  # the job's own stage shows again
            elif kind == "sleep":
                self._sleeping = True
            elif kind == "sleep_end":
                self._sleeping = False
                self._told.pop(job_id, None)
        if kind == "sleep":
            self._announce("going to bed")
            if job_id is not None:
                self._progress(job_id, stage="sleeping", detail="in a bed")
        if kind == "defense":
            reason = data.get("reason")
            if reason:
                self._announce(reason)
                if job_id is not None:
                    self._progress(job_id, stage="defending", detail=reason)

    def _announce(self, reason: str) -> None:
        try:
            self._say(reason[:1].upper() + reason[1:] + ".", None)
        except Exception as error:  # noqa: BLE001 - chat is not essential
            log.warning("could not say: %s", error)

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
        self._close_session(despawn=True)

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
            self._defending = None  # a new body starts with no fight
            self._sleeping = False
            self._defense_resting = 0.0
            self._dead = False
            self._cursors = {}
        self._session_event("ready")
        self._publish(session.snapshot())
        return True

    def _close_session(self, *, despawn: bool) -> None:
        session, self._session = self._session, None
        if session is not None:
            if despawn and not self._keep_body_job:
                self._halt(session)
            self._close(session, despawn=despawn)
        with self._cond:
            self._session_state, self._session_detail = "stopped", None
            self._cond.notify_all()

    @staticmethod
    def _close(session, *, despawn: bool) -> None:
        try:
            session.close(despawn=despawn)
        except Exception as error:  # noqa: BLE001 - nothing more to do
            log.warning("session close failed: %s", error)

    # --- one tick: send what waits, read what the mod did --------------------------
    def _tick(self) -> None:
        session = self._session
        try:
            snapshot = session.idle()
            self._publish(snapshot)
            self._relay_guard(session)
            if not self._watch_body(session, snapshot):
                return
            self._send_pending(session, snapshot)
            self._watch_jobs(session)
        except Exception as error:  # noqa: BLE001 - classified below
            if self._health(session) == "lost":
                self._lose(session, str(error))
            else:
                log.warning("poll failed (session healthy): %s", error)

    def _watch_body(self, session, snapshot) -> bool:
        """Report the body's state and the mod's own return of it. False: the mod gave
        up bringing it back and the session is lost."""
        state = snapshot.get("body_state")
        if state in GONE_STATES and not self._dead:
            self._dead = True
            self._session_event("died", f"body state {state}")
        for notice in session.take_notices():
            if notice["type"] == "companion_respawn_failed":
                self._lose(session, f"respawn failed: {notice.get('reason')}")
                return False
            if not self._dead:  # died and came back between two polls
                self._session_event("died", "the body died")
            self._dead = False
            self._session_event("ready", "respawned")
            self._publish(session.snapshot())
            # the mod said it in the world itself; this is only the host's chat log
            if notice.get("text"):
                self._emit("chat_out", {"text": notice["text"], "to": None})
        if self._dead and state == "ready":
            self._dead = False
            self._session_event("ready", "respawned")
        return True

    def _send_pending(self, session, snapshot) -> None:
        """Hand the waiting jobs to the mod, in order, once the body is ready. The mod
        runs them one after another (``next``) or instead of the running one (``now``);
        a job it refuses fails here with its reason."""
        if snapshot.get("body_state") != "ready":
            return
        with self._cond:
            waiting = list(self._unsent)
        for job_id in waiting:
            with self._cond:
                job = self._jobs.get(job_id)
                if (
                    job is None
                    or job["state"] != "queued"
                    or job_id not in self._unsent
                ):
                    continue
                intent, args = job["intent"], copy.deepcopy(job["args"])
                actor = Actor.from_dict(job["actor"])
            when = args.get("when", "now")
            try:
                spec = session.prepare(intent, args, actor)
                java_id = f"{spec.kind}-{secrets.token_hex(6)}"
                with self._cond:
                    self._java_ids[job_id] = java_id
                session.start_job(java_id, spec, when)
            except JobFailed as failure:
                self._refuse(session, job_id, when, str(failure))
                continue
            except Exception as failure:  # noqa: BLE001 - recorded on the job
                log.exception("job %s (%s) was not sent", job_id, intent)
                if self._health(session) == "lost":
                    raise  # the tick's handler loses the session; the job waits
                self._refuse(
                    session, job_id, when, f"{type(failure).__name__}: {failure}"
                )
                continue
            with self._cond:
                if job_id in self._unsent:
                    self._unsent.remove(job_id)
                    self._sent[job_id] = (java_id, spec)

    def _refuse(self, session, job_id, when, error) -> None:
        """A job that could not be sent fails. The job it was to replace was cancelled
        when it was submitted; the mod still has it, so the body stands still."""
        with self._cond:
            self._finish_locked(self._jobs[job_id], "failed", error=error)
        self._record_progress(self._record(job_id))
        if when == "now":
            self._halt(session)

    def _watch_jobs(self, session) -> None:
        """Read the mod's snapshot of each job sent: start the record when the mod
        starts the job, relay its body steps, tell what it does once per change and end
        the record when the mod ends the job.

        A job's last tick can send a step (an attack's killing blow) after the poll's
        drain: the mod forwards a tick's job events before it publishes that tick's
        snapshots, so one more drain after reading an ended snapshot holds every step
        the job sent, and they land ahead of ``job_finished``."""
        self._take_up_joined(session)
        with self._cond:
            sent = list(self._sent.items())
        read = [
            (job_id, java_id, spec, session.job_snapshot(java_id))
            for job_id, (java_id, spec) in sent
        ]
        if any(
            snapshot is not None and snapshot["status"] not in ("QUEUED", "RUNNING")
            for *_, snapshot in read
        ):
            session.drain_events()
        steps = self._job_steps(session)
        for job_id, java_id, spec, snapshot in read:
            with self._cond:
                if job_id not in self._sent:  # stopped while it was read
                    continue
            if snapshot is None:
                self._end(
                    session, job_id, "failed", error="the mod lost track of the job"
                )
                continue
            status = snapshot["status"]
            if status in ("QUEUED", "PARKED"):  # it waits for its turn, or a body
                continue
            self._begin(session, job_id, spec)
            for step in steps.get(java_id, ()):
                self._progress(job_id, step=step)
            state = snapshot.get("state") or {}
            told = spec.telling(state)
            if told and told != self._told.get(job_id):
                self._told[job_id] = told
                self._progress(job_id, **told)
            if status != "RUNNING":
                self._conclude(session, job_id, spec, snapshot)

    def _take_up_joined(self, session) -> None:
        """A job this body joined that the host did not send is the mod's own (an arena
        series sends its bots in): it gets a record, so its status, a stop and a wait
        work like those of any job. One that is over already has nothing to show."""
        for event in self._fresh(session, "joined", ("job_joined",)):
            data = event.get("data") or {}
            java_id = data.get("job_id")
            if data.get("body") != session.bridge.body_id:
                continue
            with self._cond:
                if java_id in self._java_ids.values():
                    continue
            snapshot = session.job_snapshot(java_id)
            if snapshot is None or snapshot["status"] != "RUNNING":
                continue
            spec = companion_jobs.started_by_the_mod(snapshot["kind"])
            with self._cond:
                job = self._new_job_locked(spec.kind, {}, Actor("api"), None)
                self._java_ids[job["id"]] = java_id
                self._sent[job["id"]] = (java_id, spec)

    def _begin(self, session, job_id, spec) -> None:
        """The mod started the job: it is the running one."""
        with self._cond:
            job = self._jobs[job_id]
            if job["state"] != "queued":
                return
            job.update(state="running", started_at=self.clock())
            self._active = job_id
            self._progress_at[job_id] = (self.clock(), -math.inf)
            self._emit_locked("job_started", copy.deepcopy(job))
            level = job["args"].get("log")
        session.job_log_level(level)
        if spec.notice:
            self._announce(spec.notice)
        self._record_progress(self._record(job_id))

    def _conclude(self, session, job_id, spec, snapshot) -> None:
        """The mod ended the job: its result, or why it ended short of its aim."""
        status = snapshot["status"]
        result = error = None
        state = "succeeded"
        if status == "CANCELLED":  # a player's /mcb stop reached the mod directly
            state, error = "cancelled", "stopped"
            result = _spent(spec, snapshot)
        else:
            try:
                result = session.finish(spec, snapshot)
                if status != "DONE":  # an end the spec found no fault in
                    state, result, error = "failed", None, status.lower()
            except BodyDied as death:
                state, result, error = "failed", death.result, "died"
            except JobFailed as failure:
                state, result, error = "failed", failure.result, str(failure)
            except Exception as failure:  # noqa: BLE001 - recorded on the job
                log.exception("job %s did not end well", job_id)
                state, error = "failed", f"{type(failure).__name__}: {failure}"
        self._end(session, job_id, state, result=result, error=error)

    def _end(self, session, job_id, state, *, result=None, error=None) -> None:
        with self._cond:
            self._finish_locked(self._jobs[job_id], state, result=result, error=error)
        session.restore_log_level()
        self._record_progress(self._record(job_id))

    def _record(self, job_id) -> dict:
        with self._cond:
            return copy.deepcopy(self._jobs[job_id])

    @staticmethod
    def _halt(session) -> None:
        try:
            session.halt()
        except Exception as error:  # noqa: BLE001 - best effort
            log.warning("halt failed: %s", error)

    @staticmethod
    def _health(session) -> str:
        try:
            return session.health()
        except Exception:  # noqa: BLE001 - unanswerable: lost
            return "lost"

    def _lose(self, session, detail) -> None:
        """The session is gone. The jobs the mod had die with its body (a new session
        spawns it again); the ones not yet sent wait for it."""
        self._session_event("lost", str(detail))
        with self._cond:
            if self._session is session:
                self._session = None
            for job_id, (_, spec) in list(self._sent.items()):
                self._finish_locked(
                    self._jobs[job_id], "failed", error=f"lost the body: {detail}"
                )
                if spec.lasts:  # the mod goes on with it: a new record when it does
                    self._java_ids.pop(job_id, None)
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
    host (worker, session) and its talker. A talker that will not start is logged:
    the bot still plays, it just cannot chat. The name book (``bot-names.json`` in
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
        try:
            from mclab import companion_talker, paths

            talker = companion_talker.start(
                host, bot=bot, instance=paths.INSTANCE.name, **_talker_kwargs(fleet_id)
            )
            member.talker = talker
            member.stop.append(talker.stop)
        except Exception:  # noqa: BLE001
            log.exception("talker for %s not started", fleet_id)
        return member

    return make


def _talker_kwargs(fleet_id) -> dict:
    """Every bot but the first logs its chats under its own results folder."""
    if fleet_id in (None, "default"):
        return {}
    from mclab.paths import ROOT

    return {"results_dir": ROOT / "results" / "companion-host" / fleet_id}


def _start_adapters(fleet, settings, token, runtime, *, on_shutdown=None):
    """API and chat ingress over the whole fleet, each optional: a missing or failing
    one is logged. ``on_shutdown`` is the API's ``POST /shutdown`` hook (the
    supervisor's stop)."""
    from mclab.companion_session import write_atomic

    stops = []
    try:
        from mclab import companion_coordinator

        coord = companion_coordinator.start_for_fleet(fleet, bot=load_bot(settings))
        if coord is not None:
            stops.append(coord.stop)
    except Exception:  # noqa: BLE001 - the host still plays without it
        log.exception("team coordinator not started")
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
        from mclab import companion_ingress, paths

        on_match = _start_match_follower(fleet, stops)
        if paths.is_arena_instance(paths.INSTANCE.name):
            ingress = companion_ingress.Ingress(
                fleet,
                fleet,
                companion_ingress.bridge_events_source(),
                players=companion_ingress.bridge_players_source(),
                poll_s=0.25,
                on_lobby_wanted=_start_lobby_link(fleet, runtime, stops),
                on_match=on_match,
            )
        else:
            ingress = companion_ingress.Ingress(
                fleet,
                fleet,
                companion_ingress.bridge_events_source(),
                players=companion_ingress.bridge_players_source(),
                on_match=on_match,
            )
        ingress.start()
        stops.append(ingress.stop)
    except Exception:  # noqa: BLE001
        log.exception("chat ingress not started")
    return stops


def _start_match_follower(fleet, stops):
    """Tell the fleet's coordinator of the matches the arena mod's series play, on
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
    "JobFailed",
    "companion_intents",
    "main",
]

if __name__ == "__main__":
    raise SystemExit(main())
