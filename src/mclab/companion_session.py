"""The companion host's one body in a kept world (the play server, no mcb-lab).

A ``Session`` is the host's hand on the mod: it opens the bridge and the world memory,
asks the mod for the body by its stable name and forwards what the host decides. The
mod keeps the body in the world: where it spawns (the position it was kept at, else
``spawn_point``, else the world spawn), the respawn after a death and the line it says
for it, the gear it puts on, the guard settings it was given, and every job's queue.
Every method except ``say`` and ``snapshot`` runs on the host's worker thread (SQLite
and the bridge have thread affinity). Docs: COMPANION_LLM_PLAN_2026-11-23.md, section 2;
what moved to Java: docs/migration/FIX_PARITY_MATRIX_2026-12-07.md.

- Spawn: ``spawn`` carries no position. The mod fills it in and persists the spot, the
  place ``death`` and the guard settings in ``mcb-companions.json`` in the world.
- Jobs: ``prepare`` turns an intent into a ``JobSpec`` (``companion_jobs``),
  ``start_job`` sends it as a Java ``job_start`` (``when="queue"`` after the running
  one, else ``replace``), ``job_snapshot`` reads it, ``finish`` reads its end.
- Death and respawn: the mod does both and emits ``body_respawned`` (or
  ``companion_respawn_failed``); ``idle`` collects them for the host and, after a
  respawn, takes the new body in hand.
"""

from __future__ import annotations

import http.client
import json
import logging
import math
import os
import time
from dataclasses import dataclass
from pathlib import Path

from mclab import companion_jobs, jobs_client, log_level, paths
from mclab.companion_body import (
    CompanionBody,
    await_sampled_stream,
    open_bridge,
    session_archive,
)
from mclab.companion_jobs import JobFailed, JobSpec

log = logging.getLogger(__name__)

AWARENESS = paths.ROOT / "config/stepc/awareness-sections-64.json"
PLAYER = "minecraft:player"
SPAWN_TIMEOUT_S = 60.0
IDLE_OBSERVE_S = 5.0  # idle: feed the world memory this often (never a discarded read)
KEEP_EVENTS = 2000  # bridge.trim while idle
HALT_TIMEOUT_S = 5.0
# the guard in the mod decides and carries out every defence; these are its settings
DEFENSE_SETTINGS = ("floor_health", "threat_radius", "ally_radius", "base_radius")
# what the mod says when it brought the body back (events the host reports)
RESPAWNED, RESPAWN_FAILED = "body_respawned", "companion_respawn_failed"


@dataclass(frozen=True)
class Directive:
    """The order the body holds for this bot (the ``directive`` op's reply): the mode
    and what it names. The team book, its expiry and its rules live in Java."""

    mode: str = "auto"
    target: str | None = None
    ally: str | None = None
    position: tuple[int, int, int] | None = None
    weapon: str | None = None

    @classmethod
    def from_wire(cls, data: dict | None) -> Directive:
        data = data or {}
        position = data.get("position")
        return cls(
            mode=data.get("mode") or "auto",
            target=data.get("target"),
            ally=data.get("ally"),
            position=tuple(int(v) for v in position) if position else None,
            weapon=data.get("weapon"),
        )


AUTO = Directive()


# --- files ----------------------------------------------------------------------------


def instance_runtime() -> Path:
    """This instance's runtime folder (``runtime/instances/<name>``; the lab's is
    ``runtime``). The only place that knows where paths keeps it."""
    return Path(getattr(paths, "INSTANCE_RUNTIME", paths.RUNTIME))


def write_atomic(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(value, indent=1, sort_keys=True), encoding="utf-8")
    os.replace(temporary, path)


# --- chat out ---------------------------------------------------------------------


class SayClient:
    """``POST /say {text, to?}`` on the body bridge. Its own connection per call, so
    any thread may use it (the Bridge object belongs to the worker thread)."""

    def __init__(
        self,
        port: int,
        token: str,
        timeout: float = 4.0,
        speaker: str | None = None,
    ):
        """``speaker``: the bot's name; with several bots on the server the bridge
        speaks as the one named (without it, as the first)."""
        self.port, self._token, self.timeout = port, token, timeout
        self.speaker = speaker

    def say(self, text: str, to: str | None = None) -> None:
        payload = {
            "text": text,
            **({"to": to} if to else {}),
            **({"speaker": self.speaker} if self.speaker else {}),
        }
        connection = http.client.HTTPConnection(
            "127.0.0.1", self.port, timeout=self.timeout
        )
        try:
            connection.request(
                "POST",
                "/say",
                body=json.dumps(payload).encode(),
                headers={
                    "Authorization": "Bearer " + self._token,
                    "Content-Type": "application/json",
                },
            )
            response = connection.getresponse()
            data = response.read()
        finally:
            connection.close()
        if not 200 <= response.status < 300:
            raise RuntimeError(f"say failed: HTTP {response.status} {data[:200]!r}")


def default_say_client(speaker: str | None = None) -> SayClient:
    from mclab.server import STATE

    return SayClient(
        paths.config()["bridge_port"],
        paths.read_json(STATE)["token"],
        speaker=speaker,
    )


# --- defaults for the live session --------------------------------------------------


def open_host_bridge(folder: Path):
    """A recorded bridge with no request budget and a fresh companion identity. It is
    scoped to that identity's body: other companions may share the server, and this
    one reads only what its own body did and what concerns everyone."""
    from mclab.execution import new_identity

    # The play host logs lean (docs/LOGGING_LEVELS.md); MCB_LOG_LEVEL=lab restores
    # the full detail, and a job or the log_level tool raises one bot at runtime.
    bridge = open_bridge(
        folder, budget=None, log_level=log_level.resolve(None, log_level.LIVE)
    )
    new_identity(bridge, "companion")
    bridge.policy_memory = None
    bridge.scoped = True
    return bridge


def load_awareness():
    from mclab.awareness import Awareness

    return Awareness.from_payload(paths.read_json(AWARENESS))


def open_world_memory(bridge, folder: Path, awareness, memory_root=None):
    """Persistent world memory (the real level's archive; per-run if it has no seed).
    ``memory_root``: where this bot's archive lives, when it is not the first bot."""
    from mclab.memory_policy import MemoryPolicy
    from mclab.spatial_memory import SpatialMemory

    policy = MemoryPolicy()
    extra = {} if memory_root is None else {"memory_root": memory_root}
    archive = session_archive(
        folder, awareness, bridge.episode_id, True, policy, **extra
    )
    return SpatialMemory(archive, bridge.episode_id, policy=policy)


def _number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _defense_settings(raw: dict | None) -> dict:
    """The bot.json ``defense`` settings; a key the guard does not know fails here
    (the mod checks the values)."""
    raw = dict(raw or {})
    unknown = sorted(set(raw) - set(DEFENSE_SETTINGS))
    if unknown:
        raise ValueError(f"unknown defense settings: {', '.join(unknown)}")
    return raw


def _counts(stacks) -> dict[str, int]:
    """Item counts from a list of ``{item, count}`` stacks."""
    counts: dict[str, int] = {}
    for stack in stacks or ():
        counts[stack["item"]] = counts.get(stack["item"], 0) + int(stack["count"])
    return counts


# --- the session -------------------------------------------------------------------


class Session:
    def __init__(
        self,
        bot_name: str,
        *,
        folder: Path,
        open_bridge=open_host_bridge,
        open_memory=open_world_memory,
        make_body=CompanionBody,
        awareness=None,
        say_client=None,
        clock=time.monotonic,
        spawn_point=None,
        defense: dict | None = None,
        memory_root: Path | None = None,
    ):
        """``spawn_point``: a callable giving the cell a bot with no kept position
        comes in at, or None for the world spawn (the mod reads ``level.dat``)."""
        self.bot_name = bot_name
        self.folder = Path(folder)
        # where this bot's world memory lives; None is the shared default (the
        # first bot's), so one bot's remembered cells are never another's
        self.memory_root = None if memory_root is None else Path(memory_root)
        self._open_bridge, self._open_memory = open_bridge, open_memory
        self._make_body = make_body
        self._awareness, self._say_client = awareness, say_client
        self._spawn_point = spawn_point
        self.clock = clock
        self.bridge = self.memory = self.body = None
        self._observed_at = -math.inf
        # the guard's settings in bot.json: the mod takes them at the spawn, keeps the
        # ones changed in play on top and persists both
        self._defense_base = _defense_settings(defense)
        self.defense_resting: float = 0.0
        self._noticed = -1  # the newest respawn event's sequence taken
        self._notices: list[dict] = []
        self._lowered_from: str | None = None  # the level a job's own level replaced

    # --- the team book (the body holds it; see docs/TEAM_COORDINATION.md) ----------
    def directive(self) -> Directive:
        """The order the body holds for this bot (auto once it has expired)."""
        return Directive.from_wire(jobs_client.directive(self.bridge))

    def give_directive(self, **order) -> dict:
        """Give this bot an order (``mode``, ``target``, ... ``ttl_s``); returns it."""
        return jobs_client.directive(self.bridge, **order)

    # --- lifecycle ---------------------------------------------------------------
    def start(self) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        try:
            if self._awareness is None:
                self._awareness = load_awareness()
            if self._say_client is None:
                self._say_client = default_say_client(self.bot_name)
            self.bridge = self._open_bridge(self.folder)
            extra = (
                {} if self.memory_root is None else {"memory_root": self.memory_root}
            )
            self.memory = self._open_memory(
                self.bridge, self.folder, self._awareness, **extra
            )
            self._spawn()
        except BaseException:
            self.close(despawn=False)
            raise

    def _spawn(self) -> None:
        """Ask the mod for the body. No position: the mod keeps where the companion
        was, else uses ``spawn_point``, else the world spawn, and it brings the body
        back itself after a death."""
        point = self._spawn_point() if self._spawn_point is not None else None
        place = {} if point is None else {"spawn_point": [int(v) for v in point]}
        request = self.bridge.send(
            "spawn",
            name=self.bot_name,
            yaw=0.0,
            replace=True,
            coexist=True,  # other companions may be in the world: add, don't take over
            companion=True,  # a player's /mcb stop may reach it
            stream=True,
            extended_observation=True,
            keep_state=True,  # the saved inventory, health and food stay
            awareness=self._awareness.payload(),
            terrain_encoding="sections-v1",
            defense=dict(self._defense_base),
            **place,
        )
        self.bridge.acknowledge(request, "spawn_requested", timeout=10)
        self._take_body()
        self._noticed = max(
            (e.get("sequence", -1) for e in self.bridge.events if _respawn(e)),
            default=-1,
        )

    def _take_body(self) -> None:
        """Wait for the body's first samples, then hold it (a new body after a
        respawn) and put it in the world memory."""
        await_sampled_stream(self.bridge, timeout=SPAWN_TIMEOUT_S)
        self.body = self._make_body(self.bridge, self.memory)
        self.body.observe()
        self._observed_at = self.clock()

    def halt(self) -> None:
        """Stand still: end the body's job, queued jobs, walk and action, and release
        every held control."""
        jobs_client.stop_job(
            self.bridge, self.bridge.body_id, "halt", timeout=HALT_TIMEOUT_S
        )
        request = self.bridge.send("release")
        self.bridge.acknowledge(request, "released", timeout=HALT_TIMEOUT_S)

    def close(self, despawn: bool = False) -> None:
        """Despawn (a logout that saves the body, not a death) when asked, then close
        the world memory and the bridge. Every step runs even if one fails."""
        steps = []
        if despawn and self.bridge is not None and self.body is not None:
            steps.append(self._despawn)
        if self.memory is not None:
            steps.append(self.memory.close)
        if self.bridge is not None:
            steps.append(self.bridge.close)
        for step in steps:
            try:
                step()
            except Exception as error:  # noqa: BLE001 - closing goes on
                log.warning("session close: %s failed: %s", step.__name__, error)
        self.body = None

    def _despawn(self) -> None:
        request = self.bridge.send("despawn")
        self.bridge.acknowledge(request, "despawned", timeout=HALT_TIMEOUT_S)

    def health(self) -> str:
        """ok | lost (no bridge, or another server launch). A body that is gone shows
        in its state; the mod brings it back."""
        try:
            self.bridge.http("/state")
        except Exception:  # noqa: BLE001 - any failure is a lost bridge
            return "lost"
        return "ok"

    # --- observation ---------------------------------------------------------------
    def idle(self) -> dict:
        """One poll (about every 250 ms from the host): the world memory's feed, the
        mod's word of a respawn and the snapshot."""
        state = self._look()
        self._collect_notices()
        return self.snapshot(state)

    def _look(self) -> dict:
        """A poll of a body that needs nothing from Python (idle, or in a Java job):
        feeds the world memory every IDLE_OBSERVE_S."""
        state = self.bridge.state()
        body_state = state.get("body_state", state.get("state"))
        now = self.clock()
        if body_state == "ready" and now - self._observed_at >= IDLE_OBSERVE_S:
            self.body.observe()
            self._observed_at = now
        self.bridge.trim(KEEP_EVENTS)
        return state

    def _collect_notices(self) -> None:
        """The mod's ``body_respawned`` / ``companion_respawn_failed`` events not yet
        taken, oldest first, by their own ``sequence`` (the bridge trims old events).
        A respawned body is a new one: take it in hand."""
        fresh = [
            e
            for e in list(self.bridge.events)
            if _respawn(e) and e.get("sequence", -1) > self._noticed
        ]
        for event in sorted(fresh, key=lambda e: e["sequence"]):
            self._noticed = event["sequence"]
            data = dict(event.get("data") or {})
            if event["type"] == RESPAWNED:
                self._take_body()
            self._notices.append({"type": event["type"], **data})

    def take_notices(self) -> list[dict]:
        """What the mod said of the body's return since the last call:
        ``{"type": "body_respawned", position, death?, text}`` or
        ``{"type": "companion_respawn_failed", reason}``."""
        notices, self._notices = self._notices, []
        return notices

    def _update_resting(self, defense: dict | None) -> float:
        ticks = (defense or {}).get("resting_ticks") or 0
        self.defense_resting = round(max(0.0, float(ticks)) / 20.0, 1)
        return self.defense_resting

    def snapshot(self, state: dict | None = None) -> dict:
        """Plain data for ``status``: position, health, food, held items, players in
        sight. Without ``state``: the bridge's latest observation."""
        if state is None:
            state = self._latest()
        self._update_resting(state.get("defense"))
        body = state.get("body") or {}
        position = body.get("position")
        inventory = _counts(body.get("inventory"))
        players = [
            {
                "name": e.get("name"),
                "position": [round(v, 1) for v in e["position"]],
                "distance": round(math.dist(position, e["position"]), 1)
                if position
                else None,
            }
            for e in state.get("visible_entities") or ()
            if e.get("type") == PLAYER and e.get("position")
        ]
        return {
            "tick": state.get("tick"),
            "body_state": state.get("body_state", state.get("state")),
            "position": [round(v, 2) for v in position] if position else None,
            "health": body.get("health"),
            "food": body.get("food"),
            "inventory": inventory,
            "players": players,
        }

    def _latest(self) -> dict:
        """The newest sample the bridge holds, without a poll."""
        samples = getattr(self.bridge, "samples", None) or ()
        return samples[-1] if samples else {}

    def _feet(self) -> tuple[int, int, int] | None:
        """The feet cell of the newest sample (None: the body has none)."""
        position = (self._latest().get("body") or {}).get("position")
        return companion_jobs.feet_cell(position) if position else None

    def record_progress(self, job: dict) -> None:
        write_atomic(
            self.folder / "progress.json",
            {
                "job": job["intent"],
                "job_id": job["id"],
                "state": job["state"],
                **job["progress"],
                "updated_at": time.time(),
            },
        )

    def say(self, text: str, to: str | None = None) -> None:
        if self._say_client is None:
            raise RuntimeError("The bot is not in the world right now")
        self._say_client.say(text, to)

    # --- places (instant intents, on the worker thread) --------------------------
    # The book is the Java body's (PlaceBook): it files home and death itself.
    def list_places(self) -> list[dict]:
        return jobs_client.places(self.bridge)

    def remember_place(self, name: str, pos=None) -> dict:
        return jobs_client.place_set(
            self.bridge, name, None if pos is None else list(pos)
        )

    # --- defence (the guard in the mod decides and acts; here only its settings) ---
    def _send_defense(self, **settings) -> dict:
        try:
            return jobs_client.defense_set(self.bridge, **settings)
        except jobs_client.JobError as error:
            raise JobFailed(
                f"the guard refused its settings: {error.detail or error.reason}"
            ) from error

    def defense_settings(self, changes: dict) -> dict:
        """The guard's settings after ``changes`` (validated ``defense`` intent args)
        are sent to the mod, which keeps them for the companion's next start too.
        Empty ``changes``: just the current ones, as the newest sample carries them."""
        if changes:
            guard = self._send_defense(**changes)
        else:
            guard = (self._latest().get("defense") or None) or self.bridge.state().get(
                "defense"
            )
        policy = dict((guard or {}).get("policy") or {})
        if "floor_health" in policy:
            policy["floor_hearts"] = policy["floor_health"] / 2
        return policy

    def stop_defense(self) -> dict:
        """End the guard's defence in progress; it decides again after."""
        defense = jobs_client.defense_stop(self.bridge)
        self._update_resting(defense)
        return defense

    def trial(self, spec: dict) -> dict:
        """Set the scene for an operator's combat trial (the body's trial op). The
        body checks every field; a refusal raises ValueError with its reason."""
        if self.body is None:  # respawning after a lost fight
            raise ValueError("trial failed: body_not_ready")
        result = self.body.trial(**spec)
        if not result.ok:
            raise ValueError(f"trial failed: {result.reason}")
        return {k: v for k, v in (result.data or {}).items() if k != "inventory"}

    # --- jobs: the mod runs and queues them ------------------------------------------
    def prepare(self, intent: str, args: dict, actor) -> JobSpec:
        """An intent as the Java job it is. ``JobFailed`` when it is none or its
        template is unknown."""
        return companion_jobs.prepare(intent, args, actor, self._feet())

    def start_job(self, job_id: str, spec: JobSpec, when: str) -> None:
        """Send the job. ``when="now"`` replaces whatever the body does (its running
        job and its queued ones); ``"next"`` waits for them."""
        order = {"when": "queue"} if when == "next" else {"replace": True}
        try:
            jobs_client.start_job(
                self.bridge,
                job_id,
                spec.kind,
                [self.bridge.body_id],
                **order,
                **spec.payload,
            )
        except jobs_client.JobError as error:
            raise JobFailed(
                f"the {spec.kind} was refused: {error.detail or error.reason}"
            ) from error

    def job_snapshot(self, job_id: str) -> dict | None:
        """The mod's snapshot of the job (``status``: RUNNING, DONE, FAILED, CANCELLED
        or QUEUED, and its ``state``); None when the mod does not know the id."""
        try:
            return jobs_client.job_snapshot(self.bridge, job_id)
        except jobs_client.JobError as error:
            if error.reason == "unknown_job":
                return None
            raise

    def finish(self, spec: JobSpec, snapshot: dict) -> dict:
        """What a job that ended with ``DONE`` gave (its intent's result), or the
        ``JobFailed`` / ``BodyDied`` of its end."""
        state = snapshot.get("state") or {}
        why = companion_jobs.why_ended(spec.kind, snapshot["status"], state)
        return spec.result(state, why, self._feet())

    def set_log_level(self, level: str | None) -> dict:
        """Raise or lower this bot's logging (lab: full detail, live: lean) without a
        restart; None reads it. Logging only: the bot behaves the same."""
        if level is not None:
            self.bridge.set_log_level(level)
        return {"level": self.bridge.log_level}

    def job_log_level(self, level: str | None) -> None:
        """A job asked for its own level: hold it until ``restore_log_level``. A level
        that cannot be sent is a logging fault, not the job's."""
        if level is None or level == self.bridge.log_level:
            return
        previous = self.bridge.log_level
        try:
            self.bridge.set_log_level(level)
        except Exception as error:  # noqa: BLE001
            log.warning("could not set the log level %s for a job: %s", level, error)
            return
        if self._lowered_from is None:
            self._lowered_from = previous

    def restore_log_level(self) -> None:
        """Give the bot the level it had before a job's own."""
        previous, self._lowered_from = self._lowered_from, None
        if previous is None:
            return
        try:
            self.bridge.set_log_level(previous)
        except Exception as error:  # noqa: BLE001
            log.warning("could not restore the log level %s: %s", previous, error)


def _respawn(event: dict) -> bool:
    return event.get("type") in (RESPAWNED, RESPAWN_FAILED)
