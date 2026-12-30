"""The companion host's one body in a kept world (the play server, no mcb-lab).

A ``Session`` is the host's hand on the body: it opens the bridge, asks the mod for the
body by its stable name and reads what the mod says of it. The mod keeps the body in
the world: where it spawns (the position it was kept at, else ``spawn_point``, else the
world spawn), the respawn after a death and the line it says for it, the gear it puts
on, the guard settings it was given, and its orders and jobs. Every method runs on the
host's worker thread (the bridge has thread affinity).
Docs: COMPANION.md, "Parts"; what moved to Java:
docs/migration/FIX_PARITY_MATRIX_2026-12-07.md.

- Spawn: ``spawn`` carries no position. The mod fills it in and persists the spot, the
  place ``death`` and the guard settings in ``mcb-companions.json`` in the world.
- Death and respawn: the mod does both and emits ``body_respawned`` (or
  ``companion_respawn_failed``); ``idle`` collects them for the host and, after a
  respawn, takes the new body in hand.
"""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path

from mclab import log_level, paths
from mclab.awareness import Awareness
from mclab.companion_body import (
    CompanionBody,
    await_sampled_stream,
    open_bridge,
)

log = logging.getLogger(__name__)

PLAYER = "minecraft:player"
SPAWN_TIMEOUT_S = 60.0
WIND_LIFT_SETTLE_TICKS = 20  # a lift measurement waits for the body to stand first
KEEP_EVENTS = 2000  # bridge.trim while idle
HALT_TIMEOUT_S = 5.0
# the guard in the mod decides and carries out every defence; these are its settings
DEFENSE_SETTINGS = ("floor_health", "threat_radius", "ally_radius", "base_radius")
# what the mod says when it brought the body back (events the host reports)
RESPAWNED, RESPAWN_FAILED = "body_respawned", "companion_respawn_failed"


# --- files ----------------------------------------------------------------------------


def instance_runtime() -> Path:
    """This instance's runtime folder (``runtime/instances/<name>``; the lab's is
    ``runtime``). The only place that knows where paths keeps it."""
    return Path(getattr(paths, "INSTANCE_RUNTIME", paths.RUNTIME))


def write_atomic(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(value, indent=1, sort_keys=True), encoding="utf-8")
    paths.replace_file(temporary, path)


# --- defaults for the live session --------------------------------------------------


def open_host_bridge(folder: Path):
    """A recorded bridge with no request budget and a fresh companion identity. It is
    scoped to that identity's body: other companions may share the server, and this
    one reads only what its own body did and what concerns everyone. A lab mod on the
    same server is no concern of the host's: its episodes are not the bodies' state."""
    from mclab.recorded_bridge import new_identity

    # The play host logs lean (docs/LOGGING_LEVELS.md); MCB_LOG_LEVEL=lab restores
    # the full detail, and a job or the log_level tool raises one bot at runtime.
    bridge = open_bridge(
        folder, budget=None, log_level=log_level.resolve(None, log_level.LIVE)
    )
    new_identity(bridge, "companion")
    bridge.lab, bridge.scoped = False, True
    return bridge


def _defense_settings(raw: dict | None) -> dict:
    """The bot.json ``defense`` settings; a key the guard does not know fails here
    (the mod checks the values)."""
    raw = dict(raw or {})
    unknown = sorted(set(raw) - set(DEFENSE_SETTINGS))
    if unknown:
        raise ValueError(f"unknown defense settings: {', '.join(unknown)}")
    return raw


# --- the session -------------------------------------------------------------------


class Session:
    def __init__(
        self,
        bot_name: str,
        *,
        folder: Path,
        open_bridge=open_host_bridge,
        make_body=CompanionBody,
        awareness=None,
        spawn_point=None,
        defense: dict | None = None,
    ):
        """``spawn_point``: a callable giving the cell a bot with no kept position
        comes in at, or None for the world spawn (the mod reads ``level.dat``)."""
        self.bot_name = bot_name
        self.folder = Path(folder)
        self._open_bridge = open_bridge
        self._make_body = make_body
        self._awareness = awareness
        self._spawn_point = spawn_point
        self.bridge = self.body = None
        # the guard's settings in bot.json: the mod takes them at the spawn, keeps the
        # ones changed in play on top and persists both
        self._defense_base = _defense_settings(defense)
        self._noticed = -1  # the newest respawn event's sequence taken
        self._notices: list[dict] = []

    # --- lifecycle ---------------------------------------------------------------
    def start(self) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        try:
            if self._awareness is None:
                self._awareness = Awareness()
            self.bridge = self._open_bridge(self.folder)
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
        respawn)."""
        await_sampled_stream(self.bridge, timeout=SPAWN_TIMEOUT_S)
        self.body = self._make_body(self.bridge)

    def close(self, despawn: bool = False) -> None:
        """Despawn (a logout that saves the body, not a death) when asked, then close
        the bridge. Every step runs even if one fails."""
        steps = []
        if despawn and self.bridge is not None and self.body is not None:
            steps.append(self._despawn)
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
    def idle(self) -> str | None:
        """One poll (about every 250 ms from the host): the state of the body, and the
        mod's word of a respawn is taken in."""
        state = self.bridge.state()
        self.bridge.trim(KEEP_EVENTS)
        self._collect_notices()
        return state.get("body_state", state.get("state"))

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

    def trial(self, spec: dict) -> dict:
        """Set the scene for an operator's combat trial (the body's trial op). The
        body checks every field; a refusal raises ValueError with its reason."""
        if self.body is None:  # respawning after a lost fight
            raise ValueError("trial failed: body_not_ready")
        spec = dict(spec)
        if "boss" in spec:  # a built boss (the body's play-instance boss_scene op)
            result = self.body.boss_scene(**spec)
            if not result.ok:
                raise ValueError(f"boss_scene failed: {result.reason}")
            return {k: v for k, v in (result.data or {}).items() if k != "inventory"}
        measure = spec.pop("measure", None)
        method = spec.pop("method", "jump")
        timing = spec.pop("throw_after_jump", None)
        if measure not in (None, "wind_lift"):
            raise ValueError(f"trial failed: unknown_measure {measure!r}")
        result = self.body.trial(**spec)
        if not result.ok:
            raise ValueError(f"trial failed: {result.reason}")
        scene = {k: v for k, v in (result.data or {}).items() if k != "inventory"}
        if measure is None:
            return scene
        self.body.wait_ticks(WIND_LIFT_SETTLE_TICKS)  # the surface drop lands first
        lift = self.body.wind_lift(method=method, throw_after_jump=timing)
        if not lift.ok:
            raise ValueError(f"trial failed: wind_lift {lift.reason}")
        measured = {k: v for k, v in (lift.data or {}).items() if k != "inventory"}
        return {**scene, "lift": measured}

    def log_level_is(self, level: str) -> None:
        """The mod changed how much this bot logs; what is written here follows."""
        self.bridge.log_level = log_level.normalize(level)


def _respawn(event: dict) -> bool:
    return event.get("type") in (RESPAWNED, RESPAWN_FAILED)
