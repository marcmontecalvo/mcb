"""The companion host's one body in a kept world (the play server, no mcb-lab).

A ``Session`` spawns the bot by its stable name straight through mcb-body (no
``natural_start`` episode: no frozen clock, no kit, no cleared mobs), keeps world
memory and places persistent, and runs all job intents as Java jobs
(``companion_java``; ``attack`` no longer runs on ``CompanionBody``). Every
method except ``say`` and ``snapshot`` runs on the host's worker thread (SQLite and
the bridge have thread affinity). Docs: COMPANION_LLM_PLAN_2026-11-23.md, section 2.

- Spawn position: the last good position saved in ``companion-state.json`` (instance
  runtime), else the world spawn from the server's ``level.dat``. Never a guessed
  column: one over the ocean drowned the bot, and a body in water never settles.
- Cancel: the host sets ``poll_hook``; the bridge runs it first in every ``state()``
  poll, and the host raises ``JobCancelled`` from it.
- Death (Carpet drops the items and disconnects the body): ``respawn`` remembers the
  place ``death`` and spawns the same name again with ``keep_state`` at the world
  spawn (vanilla), not beside what killed it.
"""

from __future__ import annotations

import http.client
import json
import logging
import math
import os
import time
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path

from mclab import build_plan, companion_java, jobs_client, log_level, paths
from mclab import companion_gear as gear
from mclab.body_ops import BodyDied
from mclab.companion_body import (
    CompanionBody,
    await_sampled_stream,
    open_bridge,
    session_archive,
)

log = logging.getLogger(__name__)

AWARENESS = paths.ROOT / "config/stepc/awareness-sections-64.json"
OVERWORLD = "minecraft:overworld"
PLAYER = "minecraft:player"
DIED_STATES = frozenset({"dead", "disconnected_or_dead"})
# a body that is no longer in the world: spawn it again
GONE_STATES = DIED_STATES | {"idle", "retired", "spawn_timeout"}
SPAWN_TIMEOUT_S = 60.0
IDLE_OBSERVE_S = 5.0  # idle: feed the world memory this often (never a discarded read)
SAVE_EVERY_S = 10.0  # last good position written this often while it changes
SAFE_HEALTH = 10.0  # a position is "good" only while the body is this healthy
KEEP_EVENTS = 2000  # bridge.trim while idle
BUILD_OFFSET = (3, 0, 2)  # default build origin from the feet (dashboard dx/dz)
HALT_TIMEOUT_S = 5.0
# the guard in the mod decides and carries out every defence; these are its settings
DEFENSE_SETTINGS = ("floor_health", "threat_radius", "ally_radius", "base_radius")


class JobCancelled(BaseException):
    """Raised from ``Bridge.state()`` when the running job is stopped. A
    BaseException: runner code that catches ``Exception`` must not swallow a stop."""


class JobFailed(Exception):
    """A job ended without reaching its goal; the message is for a player or model."""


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


def read_state(path: Path) -> dict:
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return value if isinstance(value, dict) else {}


def _cell(value) -> tuple[int, int, int] | None:
    if (
        isinstance(value, (list, tuple))
        and len(value) == 3
        and all(isinstance(v, (int, float)) and math.isfinite(v) for v in value)
    ):
        return tuple(int(math.floor(v)) for v in value)
    return None


def feet_cell(position) -> tuple[int, int, int]:
    """The integer feet cell, as ``CompanionBody.position`` names the body's own
    (a player on a slab top stands in the slab's cell)."""
    x, y, z = position
    return (math.floor(x), math.floor(y + 1e-6), math.floor(z))


def world_spawn(level_dir) -> tuple[int, int, int] | None:
    """The overworld spawn point saved in ``level.dat``: ``Data.spawn {pos,
    dimension}`` (Minecraft 26.x) or ``Data.SpawnX/Y/Z`` (older). None when the file
    is missing or unreadable, or the spawn is in another dimension."""
    from mclab import nbt

    try:
        data = nbt.load(Path(level_dir) / "level.dat").get("Data", {})
    except (OSError, ValueError, KeyError, IndexError, EOFError, AttributeError):
        return None
    spawn = data.get("spawn")
    if isinstance(spawn, dict):
        if spawn.get("dimension", OVERWORLD) != OVERWORLD:
            return None
        return _cell(spawn.get("pos"))
    return _cell([data.get(k) for k in ("SpawnX", "SpawnY", "SpawnZ")])


def level_spawn() -> tuple[int, int, int] | None:
    """The play server's world spawn (its level folder from server.properties)."""
    from mclab.companion_body import _level_dir

    return world_spawn(_level_dir())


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


def template_path(name: str) -> Path:
    """``builds/<name>.build.json`` (or a test schematic), resolved as the dashboard
    resolves its build list."""
    from mclab.dashboard_runs import SCHEMATIC_DIRS, companion_file, companion_files

    stem = name.removesuffix(".build.json")
    for directory in SCHEMATIC_DIRS:
        relative = f"{directory}/{stem}.build.json"
        if (paths.ROOT / relative).is_file():
            return companion_file(relative, ".build.json", SCHEMATIC_DIRS, "template")
    known = [
        Path(p).name.removesuffix(".build.json")
        for p in companion_files(".build.json", SCHEMATIC_DIRS)
    ]
    raise JobFailed(
        f"No build template called {stem!r}; known: {', '.join(known) or 'none'}"
    )


def _short(item: str) -> str:
    """An id as words: ``minecraft:oak_log`` -> oak log, ``#minecraft:logs`` -> logs."""
    return item.removeprefix("#").removeprefix("minecraft:").replace("_", " ")


def _total(counts: dict | None) -> int:
    return sum((counts or {}).values())


WAIT_CELLS = 3  # cells named in a line about a wait; the rest is counted


def _waiting(waits) -> str:
    """What a build waits on (other jobs' cells its only way crosses), as one line:
    each job once, with the cells it holds in the way. Empty when there are none."""
    on: dict[str, set[str]] = {}
    for wait in waits or ():
        on.setdefault(wait["on"], set()).update(wait["cells"])
    parts = []
    for job, cells in on.items():
        named = sorted(cells, key=lambda c: tuple(int(v) for v in c.split(",")))
        more = len(named) - WAIT_CELLS
        text = " ".join(named[:WAIT_CELLS]) + (f" and {more} more" if more > 0 else "")
        parts.append(f"job {job} for {text}")
    return f"on {'; '.join(parts)}" if parts else ""


def _building(state: dict) -> dict:
    """A Java build's state as progress fields. While it is ``held`` (nobody works
    and a wait on other jobs' cells is held), its stage is ``waiting`` (a quiet
    stage, not a stall) and the detail names them; otherwise the detail is "" so
    the host clears it."""
    detail = _waiting(state.get("waits")) if state.get("held") else ""
    return {
        "stage": "waiting" if detail else state.get("phase"),
        "done": state.get("done"),
        "total": state.get("total"),
        "detail": detail,
    }


def _where(pos) -> str:
    return " ".join(str(int(math.floor(v))) for v in pos)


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
        state_file: Path,
        open_bridge=open_host_bridge,
        open_memory=open_world_memory,
        make_body=CompanionBody,
        awareness=None,
        say_client=None,
        clock=time.monotonic,
        world_spawn=level_spawn,
        defense: dict | None = None,
        defense_file: Path | None = None,
        memory_root: Path | None = None,
    ):
        self.bot_name = bot_name
        self.folder = Path(folder)
        self.state_file = Path(state_file)
        # where this bot's world memory lives; None is the shared default (the
        # first bot's), so one bot's remembered cells are never another's
        self.memory_root = None if memory_root is None else Path(memory_root)
        self._open_bridge, self._open_memory = open_bridge, open_memory
        self._make_body = make_body
        self._awareness, self._say_client = awareness, say_client
        self._world_spawn = world_spawn
        self.clock = clock
        self.poll_hook = None  # set by the host: runs first in every bridge poll
        self.bridge = self.memory = self.body = None
        self.last_good: tuple[int, int, int] | None = None
        self._died_event = self._handled_death = None  # respawn: body_died seen
        self._saved_at = -math.inf
        self._saved: tuple[int, int, int] | None = None
        self._observed_at = -math.inf
        self._dressed_for: tuple | None = None  # the gear rows the last wear saw
        # the guard's settings: bot.json, then the ones changed in play (saved apart:
        # _save rewrites the state file whole). Sent to the mod at every spawn.
        self._defense_base = _defense_settings(defense)
        self.defense_file = (
            Path(defense_file)
            if defense_file is not None
            else self.state_file.with_name("companion-defense.json")
        )
        self.defense_policy = self._load_defense()
        self.defense_resting: float = 0.0
        # the host sets the running job's id; a job's last sight of its player
        # (job, player, position) is only used by that job
        self.current_job: str | None = None
        self._last_seen: tuple[str | None, str | None, list] = (None, None, [])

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
        position = None
        try:
            if self._awareness is None:
                self._awareness = load_awareness()
            if self._say_client is None:
                self._say_client = default_say_client(self.bot_name)
            self.bridge = self._open_bridge(self.folder)
            self.bridge.cancel_check = self._on_poll
            extra = (
                {} if self.memory_root is None else {"memory_root": self.memory_root}
            )
            self.memory = self._open_memory(
                self.bridge, self.folder, self._awareness, **extra
            )
            position = self.spawn_position()
            self._spawn(position)
        except BaseException:
            if position is not None and position == self._saved_position():
                # the host retries a failed start: not at the same spot (it drowned
                # the bot at every retry), at the world spawn
                self._forget_saved()
            self.close(despawn=False)
            raise

    def _on_poll(self) -> None:
        if self.poll_hook is not None:
            self.poll_hook()

    def _saved_position(self) -> tuple[int, int, int] | None:
        saved = read_state(self.state_file)
        return (
            _cell(saved.get("position")) if saved.get("bot") == self.bot_name else None
        )

    def _forget_saved(self) -> None:
        saved = read_state(self.state_file)
        saved.pop("position", None)
        try:
            write_atomic(self.state_file, saved)
        except OSError as error:
            log.warning("could not forget the saved position: %s", error)

    def spawn_position(self) -> tuple[int, int, int]:
        if (cell := self._saved_position()) is not None:
            return cell
        spawn = self._world_spawn()
        if spawn is None:
            raise JobFailed(
                "No saved position and no world spawn in level.dat; "
                "is the play server's world created?"
            )
        return spawn

    def _spawn(self, position) -> None:
        x, y, z = position
        request = self.bridge.send(
            "spawn",
            name=self.bot_name,
            position=[x + 0.5, y, z + 0.5],
            yaw=0.0,
            replace=True,
            coexist=True,  # other companions may be in the world: add, don't take over
            companion=True,  # a player's /mcb stop may reach it
            stream=True,
            extended_observation=True,
            keep_state=True,  # the saved inventory, health and food stay
            awareness=self._awareness.payload(),
            terrain_encoding="sections-v1",
        )
        self.bridge.acknowledge(request, "spawn_requested", timeout=10)
        await_sampled_stream(self.bridge, timeout=SPAWN_TIMEOUT_S)
        body = self._make_body(self.bridge, self.memory)
        self.body = body
        body.observe()
        self._observed_at = self.clock()
        feet = tuple(body.position())
        self._send_defense(**self.defense_policy)  # the guard in the mod: its settings
        self.last_good = feet
        self._save(feet, force=True)

    def respawn(self) -> dict:
        """Bring the same name back. One that died (its items lie where it died; the
        spot becomes the place ``death``) comes back at the world spawn like a vanilla
        player, not beside what killed it; one that left the world without dying
        comes back where it was. The one place to change how a companion returns."""
        death = self._new_death()
        self.body = None
        if self._died_event is not None:
            self._spawn(self._world_spawn() or self.last_good or self.spawn_position())
        else:
            self._spawn(self.last_good or self.spawn_position())
        return {
            "death": list(death) if death is not None else None,
            "position": list(self.body.position()),
        }

    def _new_death(self):
        """Where the body died, from the newest ``body_died`` not yet handled (else
        the last sample); sets ``_died_event``. None when it did not die."""
        self._died_event = None
        for event in reversed(getattr(self.bridge, "events", None) or ()):
            if event is self._handled_death:
                break
            if event.get("type") == "body_died":
                self._died_event = self._handled_death = event
                break
        if self._died_event is None:
            return None
        cell = _cell((self._died_event.get("data") or {}).get("position"))
        if cell is not None:
            return cell
        for sample in reversed(getattr(self.bridge, "samples", None) or ()):
            cell = _cell((sample.get("body") or {}).get("position"))
            if cell is not None:
                return cell
        return None

    def halt(self) -> None:
        """Stand still: end the body's job, walk and action, and release every held
        control."""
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
        self.bridge.cancel_check = None  # never cancelled half way out
        try:
            if self.last_good is not None:
                self._save(self.last_good, force=True)
            request = self.bridge.send("despawn")
            self.bridge.acknowledge(request, "despawned", timeout=HALT_TIMEOUT_S)
        finally:
            self.bridge.cancel_check = self._on_poll

    # --- observation ---------------------------------------------------------------
    def idle(self) -> dict:
        """One heartbeat poll (about every 250 ms from the host)."""
        state = self._look()
        if state.get("body_state", state.get("state")) == "ready":
            self._dress((state.get("body") or {}).get("inventory"))
        return self.snapshot(state)

    def _look(self) -> dict:
        """A poll of a body that needs nothing from Python (idle, or in a Java job):
        feeds the world memory every IDLE_OBSERVE_S and keeps the last good position.
        Raises BodyDied when the body is gone."""
        state = self.bridge.state()
        body_state = state.get("body_state", state.get("state"))
        if body_state in GONE_STATES:
            raise BodyDied(f"body state {body_state}")
        now = self.clock()
        if body_state == "ready" and now - self._observed_at >= IDLE_OBSERVE_S:
            self.body.observe()
            self._observed_at = now
        self._keep_position(state)
        self.bridge.trim(KEEP_EVENTS)
        return state

    def _dress(self, rows) -> None:
        """Put on the armor and shield carried (the body's wear op picks the best
        piece per slot), once per change in the gear carried or worn: a worse piece
        left carried is not asked about again."""
        if not gear.unworn(rows):
            return
        seen = gear.signature(rows)
        if seen == self._dressed_for:
            return
        self._dressed_for = seen
        result = self.body.wear()
        if not result.ok:
            log.warning("wear failed: %s", result.reason)
            self._dressed_for = None  # a busy body: ask again next time

    def health(self) -> str:
        """ok | dead (the body is gone) | lost (no bridge, or another server launch)."""
        try:
            state = self.bridge.http("/state")
        except Exception:  # noqa: BLE001 - any failure is a lost bridge
            return "lost"
        return (
            "dead"
            if state.get("body_state", state.get("state")) in GONE_STATES
            else "ok"
        )

    def _keep_position(self, state: dict) -> None:
        """Only a healthy, dry stance on the ground is a place to come back to: a
        shallow-water spot saved as good drowned the bot at every later start."""
        body = state.get("body") or {}
        cell = _cell(body.get("position"))
        if (
            cell is None
            or state.get("body_state", state.get("state")) != "ready"
            or float(body.get("health", 20.0)) < SAFE_HEALTH
            or body.get("on_ground") is False
            or (body.get("survival") or {}).get("in_water") is True
        ):
            return
        self.last_good = cell
        self._save(cell)

    def _save(self, cell, *, force: bool = False) -> None:
        now = self.clock()
        if not force and (cell == self._saved or now - self._saved_at < SAVE_EVERY_S):
            return
        write_atomic(
            self.state_file,
            {"bot": self.bot_name, "position": list(cell), "saved_at": time.time()},
        )
        self._saved, self._saved_at = tuple(cell), now

    def _update_resting(self, defense: dict | None) -> float:
        ticks = (defense or {}).get("resting_ticks") or 0
        self.defense_resting = round(max(0.0, float(ticks)) / 20.0, 1)
        return self.defense_resting

    def snapshot(self, state: dict | None = None) -> dict:
        """Plain data for ``status``: position, health, food, held items, players in
        sight. Without ``state``: the bridge's latest observation."""
        if state is None:
            samples = getattr(self.bridge, "samples", None) or ()
            state = samples[-1] if samples else {}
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
        place = jobs_client.place_set(
            self.bridge, name, None if pos is None else list(pos)
        )
        return place

    # --- defence (the guard in the mod decides and acts; here only its settings) ---
    def _load_defense(self) -> dict:
        """The bot.json settings, with the saved ones (the ``defense`` intent) on top.
        What is saved but unknown or not a number is ignored."""
        settings = dict(self._defense_base)
        saved = read_state(self.defense_file)
        if not isinstance(saved, dict):
            return settings
        for key, value in saved.items():
            if key in DEFENSE_SETTINGS and _number(value):
                settings[key] = value
            else:
                log.warning(
                    "ignoring saved defense setting %s=%r in %s",
                    key,
                    value,
                    self.defense_file,
                )
        return settings

    def _send_defense(self, **settings) -> dict:
        try:
            return jobs_client.defense_set(self.bridge, **settings)
        except jobs_client.JobError as error:
            raise JobFailed(
                f"the guard refused its settings: {error.detail or error.reason}"
            ) from error

    def defense_settings(self, changes: dict) -> dict:
        """The guard's settings, after ``changes`` (validated ``defense`` intent
        args) are sent to the mod and, once it accepts them, saved. Empty
        ``changes``: just the current ones, as the newest sample carries them."""
        if changes:
            guard = self._send_defense(**changes)
            saved = read_state(self.defense_file)
            saved = saved if isinstance(saved, dict) else {}
            saved.update(changes)
            write_atomic(self.defense_file, saved)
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

    def _latest(self) -> dict:
        """The newest sample the bridge holds, without a poll."""
        samples = getattr(self.bridge, "samples", None) or ()
        return samples[-1] if samples else {}

    def trial(self, spec: dict) -> dict:
        """Set the scene for an operator's combat trial (the body's trial op). The
        body checks every field; a refusal raises ValueError with its reason."""
        if self.body is None:  # respawning after a lost fight
            raise ValueError("trial failed: body_not_ready")
        result = self.body.trial(**spec)
        if not result.ok:
            raise ValueError(f"trial failed: {result.reason}")
        return {k: v for k, v in (result.data or {}).items() if k != "inventory"}

    # --- jobs ------------------------------------------------------------------------
    def run(self, intent: str, args: dict, actor, progress) -> dict:
        handler = {
            "goto": self.goto,
            "follow": self.follow,
            "gather": self.gather,
            "build": self.build,
            "attack": self.attack,
        }.get(intent)
        if handler is None:
            raise JobFailed(f"{intent} is not a job")
        with self._job_logging(args.get("log")):
            return handler(args, actor, progress)

    def set_log_level(self, level: str | None) -> dict:
        """Raise or lower this bot's logging (lab: full detail, live: lean) without a
        restart; None reads it. Logging only: the bot behaves the same."""
        if level is not None:
            self.bridge.set_log_level(level)
        return {"level": self.bridge.log_level}

    @contextmanager
    def _job_logging(self, level: str | None):
        """A job asked for its own level: hold it for the job, then give the bot its
        old one back. A level that cannot be sent is a logging fault, not the job's."""
        previous = None if level is None else self.bridge.log_level
        if level is None or level == previous:
            yield
            return
        try:
            self.bridge.set_log_level(level)
        except Exception as error:
            log.warning("could not set the log level %s for a job: %s", level, error)
        try:
            yield
        finally:
            try:
                self.bridge.set_log_level(previous)
            except Exception as error:
                log.warning("could not restore the log level %s: %s", previous, error)

    # --- jobs in Java (companion_port_spec.md 2 and 3) -------------------------------
    def goto(self, args: dict, actor, progress) -> dict:
        target, player = args["target"], args["target"].get("player")
        if player is not None:
            to, label = {"player": player}, player
        elif "place" in target:
            label = target["place"]
            to = {"place": label}  # the job looks it up in the body's places
        else:
            to, label = {"pos": list(target["pos"])}, _where(target["pos"])

        def telling(state):
            gap = state.get("gap")
            left = "" if gap is None else f", {gap:.0f} blocks to go"
            return {"stage": "walking", "detail": f"to {label}{left}"}

        payload = {"target": to, "radius": args["radius"]}
        self._walk_job(
            "goto", payload, f"get to {label}", player, actor, progress, telling
        )
        return {"arrived": label, "position": list(self.body.position())}

    def follow(self, args: dict, actor, progress) -> dict:
        """Keep within ``distance`` of the player until stopped (never returns by
        itself). Out of sight, the bot goes where they were last seen and waits."""
        player = args["player"]
        return self._walk_job(
            "follow",
            {"player": player, "distance": args["distance"]},
            f"follow {player}",
            player,
            actor,
            progress,
            lambda state: {"stage": state.get("stage"), "detail": state.get("detail")},
        )

    def _java_job(self, kind, payload, progress, telling, see=None):
        """Run a Java job to its end, telling what it does (``telling``: its state as
        ``progress`` fields) once per change, so that a job at a standstill ages.
        Returns its last state and why it ended short of its aim (None: it did not)."""
        told = None

        def tell(state):
            nonlocal told
            if see is not None:
                see(state)
            now = telling(state)
            if now != told:
                told = now
                progress(**now)

        end = companion_java.run_job(
            self.bridge, kind, payload, look=self._look, tell=tell
        )
        state = end["state"]
        if end["status"] == "DONE":
            return state, None
        ended = (state.get(key) for key in ("reason", "stop", "error"))
        why = next(filter(None, ended), end["status"].lower())
        if end["status"] == "CANCELLED":  # on the server: a player's /mcb stop
            raise JobCancelled(why)
        if why == "no_bodies":
            raise BodyDied(f"the body left its {kind}")
        return state, why

    def _walk_job(self, kind, payload, aim, player, actor, progress, telling) -> dict:
        """Run a job that goes somewhere; returns its last state, or raises how it
        ended short of its aim."""

        def see(state):
            where = state.get("last_seen") or state.get("goal")
            if player is not None and where is not None:
                self._last_seen = (self.current_job, player, list(where))

        payload = {**payload, **self._hint(player, actor)}
        state, why = self._java_job(kind, payload, progress, telling, see)
        if why is None:
            return state
        if why == "not_seen":
            raise JobFailed(f"I can't see {player}")
        if why == "unknown_place":
            raise JobFailed(state["detail"])
        here = _where(self.body.position())
        if why == "target_left_dimension":
            there = _short(state.get("target_dimension") or "another dimension")
            raise JobFailed(f"{player} went to {there}; I am at {here}")
        raise JobFailed(f"I could not {aim}; I stopped at {here} ({why})")

    def _hint(self, player: str | None, actor) -> dict:
        """Where a player out of sight is looked for first: where this job last saw
        them (before a defence), else where they asked from."""
        job, name, where = self._last_seen
        if player is not None and (job, name) == (self.current_job, player) and job:
            return {"hint": where}
        position = getattr(actor, "position", None)
        if player is None or position is None:
            return {}
        asked = (actor.name or "").lower() == player.lower()
        return {"hint": list(feet_cell(position))} if asked else {}

    def attack(self, args: dict, actor, progress) -> dict:
        """The owner's order, run by the attack job in the mod: it finds the target,
        closes in and fights it, and the guard stands down for an arena match. It ends
        on a kill, the health floor, losing the target or a match's end; a stop
        raises ``JobCancelled``. ``target``: ``{"mob": id}``, ``{"player": name}``,
        ``{"arena": name | True}`` or ``{}`` (any hostile)."""
        payload = {"target": args["target"]}
        if args.get("weapon"):
            payload["weapon"] = args["weapon"]

        def telling(state):
            told = {"stage": state.get("stage"), "detail": state.get("detail")}
            if state.get("waves") is not None:
                told["done"] = state.get("waves_cleared")
                told["total"] = state.get("waves")
            return told

        state, why = self._java_job("attack", payload, progress, telling)
        if why is not None:
            raise JobFailed(state.get("detail") or why)
        return {
            key: value
            for key, value in state.items()
            if key not in ("stage", "detail", "reason")
        }

    def gather(self, args: dict, actor, progress) -> dict:
        item, count = args["item"], args["count"]
        state, why, gathered = self._gather({item: count}, progress)
        held = _total(state.get("have"))
        if why is None:
            tasks = len(state.get("plan") or ())
            return {"item": item, "held": held, "gathered": gathered, "tasks": tasks}
        reasons = [row["reason"] for row in state.get("missing") or ()]
        reason = f": {', '.join(dict.fromkeys(reasons))}" if reasons else ""
        raise JobFailed(
            f"I have {held}/{count} {_short(item)}; gathering stopped ({why}{reason})"
        )

    def _gather(self, want: dict, progress, stage=None, **payload):
        """Run the Java ``gather`` for ``want`` (totals to hold); its last state, why it
        ended short (None: it did not) and how many of the wanted items it got.
        ``stage`` names it in the progress in place of its own phase."""
        had = None

        def telling(state):
            nonlocal had
            have = _total(state.get("have"))
            had = have if had is None else had
            return {
                "stage": stage or state.get("phase"),
                "done": have,
                "total": sum(want.values()),
                "detail": f"{len(state.get('plan') or ())} tasks",
            }

        payload = {"want": want, **payload}
        state, why = self._java_job("gather", payload, progress, telling)
        return state, why, _total(state.get("have")) - had

    def build(self, args: dict, actor, progress) -> dict:
        """Build with what the body carries; what the build is then short of is
        gathered, and it goes on, for as long as a gather brings anything."""
        name, origin = args["template"], args["origin"]
        schematic = json.loads(template_path(name).read_text(encoding="utf-8"))
        if origin is None:
            feet = self.body.position()
            origin = tuple(a + b for a, b in zip(feet, BUILD_OFFSET, strict=True))
        template = build_plan.Template.from_build(
            schematic, tuple(origin), args["rotation"]
        )
        # between two build jobs the half-built house is nobody's: a gather must know it
        house = [
            list(cell)
            for cell, state in sorted(template.cells.items())
            if state.split("[")[0] not in build_plan.AIR
        ]
        payload = {
            "template": schematic,
            "origin": list(origin),
            "rotation": args["rotation"],
        }
        scaffolds: list = []
        while True:
            state, why = self._java_job(
                "build", {**payload, "scaffolds": scaffolds}, progress, _building
            )
            if why is None:
                return {
                    "template": name,
                    "origin": list(origin),
                    "placed": state.get("done", 0),
                }
            short = state.get("shortfall") or {}
            if why != "blocked" or not short:
                break
            # the job ended, its scaffolding stands: the next one takes it over
            scaffolds = [
                [int(v) for v in row["cell"].split(",")]
                for row in state.get("scaffolds") or ()
            ]
            held = self.body.inventory()
            bill = schematic.get("materials") or {}
            _, _, gathered = self._gather(
                {item: held.get(item, 0) + n for item, n in short.items()},
                progress,
                stage="refilling materials",
                protected_cells=house,
                keep=sorted(item for item in held if item in bill),
            )
            if gathered <= 0:
                why = "gather_failed"
                break
        lacks = ", ".join(f"{n} {_short(i)}" for i, n in sorted(short.items()))
        raise JobFailed(
            f"The {name} build stopped: {why}"
            + (f" (short of {lacks})" if lacks else "")
        )
