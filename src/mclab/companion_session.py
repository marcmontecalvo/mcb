"""The companion host's one body in a kept world (the play server, no mcb-lab).

A ``Session`` spawns the bot by its stable name straight through mcb-body (no
``natural_start`` episode: no frozen clock, no kit, no cleared mobs), keeps world
memory and places persistent, and runs the job intents: ``attack`` on
``CompanionBody``, the others as Java jobs (``companion_java``). Every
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

import functools
import http.client
import json
import logging
import math
import os
import threading
import time
from dataclasses import replace
from pathlib import Path

from mclab import build_plan, companion_java, jobs_client, paths
from mclab import companion_attack as commanded
from mclab import companion_burrow as burrow
from mclab import companion_combat as combat
from mclab import companion_consumables as consumables
from mclab import companion_defense as defense
from mclab import companion_gear as gear
from mclab import companion_squad as squad
from mclab.build_runner import Result
from mclab.companion_body import (
    REGEN_FOOD,
    CompanionBody,
    await_sampled_stream,
    open_bridge,
    session_archive,
)
from mclab.companion_defense import DefensePolicy
from mclab.companion_pursuit import Pursuit, own_speed
from mclab.companion_team import DEFAULT_DIRECTIVE, TacticDirective
from mclab.gather_runner import STATION_REACH, flush_containers
from mclab.progress_watch import BodyDied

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
# defence (COMPANION_DEFENSE_PLAN_2026-11-23.md): one ``defend`` call is one step,
# and the host's guard decides again after each
FIGHT_TICKS = 200  # one fight step: the guard decides again at least this often
PLAYER_LOOK_TICKS = 60  # ...a player foe's: it runs, so the attack job looks every 3 s
# decide again at once
FIGHT_ENDS = frozenset({"low_health", "avoid", "timeout", "unreachable"})
OUT_OF_REACH_S = 30.0  # a mob no walk reached is fought only from range this long
# A defence step's outcome (host event defense_step): the fight and escape ops' scalars.
OUTCOME_FIELDS = (
    "kills", "hits", "crits", "shots", "damage", "style", "ticks", "health", "end",
    "jumps", "flees", "closest",
    "distance", "nearest",
    "lance", "charge_log",  # a spear charge's ticks per move and first hits (small)
    "kill_types",  # kills by mob type: an evoker's vexes are not the evoker
    "hurt_by", "killed_by",  # damage taken per source type; what landed the last
    "raises", "block_ticks",  # the shield: times raised, ticks up
)  # fmt: skip


def _outcome(result: Result) -> dict:
    """A body op's ok, reason and scalar result fields (never the inventory)."""
    data = result.data or {}
    return {
        "ok": result.ok,
        "reason": result.reason,
        **{k: data[k] for k in OUTCOME_FIELDS if k in data},
    }


def _fight_step(weapon, target_type, result) -> dict:
    """One fight op as a step (defense_step, an attack's job_step): which weapon met
    which mob, and how it went."""
    step = {"action": "fight", "weapon": weapon}
    if target_type is not None:
        step["target_type"] = target_type
    if isinstance(result, Result):
        step.update(_outcome(result))
    return step


STALL_CLOSED = 1.0  # a look that got this much nearer its target is still closing


def _stalled(data: dict, distance: float) -> bool:
    """Whether a fight that ran its ticks did nothing at all: no hit, no shot, and
    never nearer the target than it began. The body steers locally and a bow needs
    a line of sight, so only a walk through the navigator ends that."""
    closest = data.get("closest")
    return (
        closest is not None
        and not data.get("hits")
        and not data.get("shots")
        and closest > distance - STALL_CLOSED
    )


DEFEND_WAIT_TICKS = 10  # a step that could do nothing waits this long
# a commanded attack (companion_attack.py): beyond this the bot walks to the target
# first, and the fight op then starts with all of it in reach
ATTACK_CHASE = 24.0
ATTACK_WALK_RADIUS = 6  # a walk toward the target ends this close
# ...and the walk after a fight that could not reach it ends in melee reach: from
# inside ATTACK_WALK_RADIUS the wider walk is over before it starts
RETRY_WALK_RADIUS = 2
ATTACK_WAIT_TICKS = 20  # no walk got nearer: look again after this
ARENA_WALK_S = 4.0  # a hunt's walk ends by then: the next look heals or fights back
ARENA_WAIT_TICKS = 20  # between an arena's waves: look again after this
# A bot under an order, or in a squad whose plan is urgent (companion_squad.Plan:
# enemy players, a peel, a hurt teammate), looks again this often (3 s) at most: the
# squad's call moves on a health drop or a kill (a kill ends the fight by itself),
# and an order is read between fights, never mid-fight. Not shorter: every look ends
# the fight op,
# drops a drawn bow and costs ticks. At 30, a squad's bots fought 14% less of a raid
# and loosed 18% fewer arrows a tick than bots at FIGHT_TICKS (series
# 20261129T010704Z against 20261129T005754Z: 3.67 waves against 4.33).
TEAM_LOOK_TICKS = 60
# The orders that name no target of their own: the squad's rules weigh the foes
SQUAD_MODES = frozenset({"auto", "kite"})
REGROUP_RADIUS = 6.0  # regroup directive walks to rally point until this close
MATE_CHEST = 1.0  # a heal for a teammate is aimed this far above its feet
# A follower walks back to its leader (companion_squad.Plan.walk_to) again only while
# the last walk closed the gap by this much: a walk that gets nowhere is no reason to
# stand out of the fight.
REGROUP_GAIN = 1.0
PROTECT_FOLLOW = 10.0  # protect directive steps toward ally beyond this distance
PROTECT_ENGAGE = 12.0  # protect directive engages foes within this distance of ally
HOLD_LEASH = 12  # fight op leash around hold anchor
HOLD_RETURN = 12.0  # hold directive walks back to anchor past this distance
FLANK_MIN_DIST = 6.0  # flank directive takes one off-angle step when farther than this
FLEE_DISTANCE = 12  # blocks: one flee step
FLEE_RADIUS = 3.0
FLEE_TURNS = (0, 45, -45, 90, -90)  # degrees off straight away, tried in order
ESCAPE_SCAN = 24  # the escape steers around every hostile this close, new ones too
ESCAPE_CLEAR = 16  # and ends once none is this close
ESCAPE_TICKS = 200  # one step; the guard decides again after it
REGROUP_NEAR = 3.0  # beside an ally
BASE_NEAR = 2.0  # at the base place
BASE_EXTENT = 16.0  # known containers this close to the base place are the base's
BASE_PLACES = ("base", "home")  # a home recorded at the first spawn is no base
HEAL_MARGIN = 4  # leave a burrow at the floor plus this much health
USE_RETRY_S = 5.0  # a food or potion use the body refused is not tried again sooner
BURROW_WAIT_TICKS = 20
DUSK = 12000  # time_of_day from here to the end of the day: night, mobs about
NO_THREAT = defense.Action("none", "no threat near")


class JobCancelled(BaseException):
    """Raised from ``Bridge.state()`` when the running job is stopped. A
    BaseException: runner code that catches ``Exception`` must not swallow a stop."""


class JobFailed(Exception):
    """A job ended without reaching its goal; the message is for a player or model."""


class Defend(BaseException):
    """Raised from ``Bridge.state()`` when a threat needs the bot now: the job unwinds
    (like a stop), the host defends, then runs the job again. ``action`` is the
    ``companion_defense.Action`` that was decided."""

    def __init__(self, action):
        super().__init__(action.reason)
        self.action = action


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

    bridge = open_bridge(folder, budget=None)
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


def open_places(memory):
    from mclab.place_graph import PlaceGraph

    return PlaceGraph(memory.archive)


@functools.cache
def vanilla_knowledge():
    from mclab.companion_jobs import load_vanilla_pack

    return load_vanilla_pack()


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


def _night(body: dict) -> bool:
    """Mobs about: from dusk to the end of the day. A body without a clock (an older
    mcb-body) counts as day."""
    time_of_day = body.get("time_of_day")
    return time_of_day is not None and int(time_of_day) >= DUSK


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
        gather_state=None,
        open_bridge=open_host_bridge,
        open_memory=open_world_memory,
        make_places=open_places,
        make_body=CompanionBody,
        awareness=None,
        say_client=None,
        knowledge=vanilla_knowledge,
        clock=time.monotonic,
        world_spawn=level_spawn,
        defense: DefensePolicy | None = None,
        defense_file: Path | None = None,
        memory_root: Path | None = None,
    ):
        from mclab.gather_runner import GatherState

        self.bot_name = bot_name
        self.folder = Path(folder)
        self.state_file = Path(state_file)
        # where this bot's world memory lives; None is the shared default (the
        # first bot's), so one bot's remembered cells are never another's
        self.memory_root = None if memory_root is None else Path(memory_root)
        self.gather_state = gather_state if gather_state is not None else GatherState()
        self._open_bridge, self._open_memory = open_bridge, open_memory
        self._make_places, self._make_body = make_places, make_body
        self._awareness, self._say_client = awareness, say_client
        self._knowledge = knowledge
        self._world_spawn = world_spawn
        self.clock = clock
        self.poll_hook = None  # set by the host: runs first in every bridge poll
        self.bridge = self.memory = self.places = self.body = None
        self.last_good: tuple[int, int, int] | None = None
        self._died_event = self._handled_death = None  # respawn: body_died seen
        self._saved_at = -math.inf
        self._saved: tuple[int, int, int] | None = None
        self._observed_at = -math.inf
        self._dressed_for: tuple | None = None  # the gear rows the last wear saw
        self.hunting = False  # an arena hunt runs: the guard stands down
        # defence: bot.json settings, then the ones changed in play (saved apart:
        # _save rewrites the state file whole)
        self._defense_base = defense or DefensePolicy()
        self.defense_file = (
            Path(defense_file)
            if defense_file is not None
            else self.state_file.with_name("companion-defense.json")
        )
        self.defense_policy = self._load_defense()
        self._threat: defense.Action | None = None
        self._threat_tick = None
        self._spent_chests: set = set()  # this defence: a chest that failed
        self._burrow_failed = None  # this defence: feet where a burrow failed
        self._out_of_reach: dict[str, float] = {}  # uuid -> clock() until
        self._marks = consumables.Marks()  # potion effects thrown on mobs
        self._use_failed: dict[tuple, float] = {}  # a refused use -> clock() until
        # the host sets the running job's id: a job re-run after a defence keeps its
        # tally
        self.current_job: str | None = None
        # ...and where it saw the player it goes to: (job, player, position)
        self._last_seen: tuple[str | None, str | None, list] = (None, None, [])
        self._tally: commanded.Tally | None = None
        # team coordination: optional shared TeamBoard + live tactical directive
        self.team_board = None
        self.bot_id: str | None = None
        self._directive_lock = threading.Lock()
        self._directive: TacticDirective = DEFAULT_DIRECTIVE

    def set_directive(self, directive: TacticDirective | None) -> TacticDirective:
        value = DEFAULT_DIRECTIVE if directive is None else directive
        with self._directive_lock:
            self._directive = value
            return self._directive

    def get_directive(self, now: float | None = None) -> TacticDirective:
        current = time.time() if now is None else now
        with self._directive_lock:
            if not self._directive.active(current):
                self._directive = DEFAULT_DIRECTIVE
            return self._directive

    def clear_directive(self) -> None:
        self.set_directive(DEFAULT_DIRECTIVE)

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
            self.places = self._make_places(self.memory)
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
        body.places = self.places
        self.body = body
        body.observe()
        self._observed_at = self.clock()
        feet = tuple(body.position())
        if self.places.named("home") is None:
            self.places.add("home", feet, kind="home", provenance="spawn")
        from mclab.gather_runner import hydrate_containers

        hydrate_containers(body, self.gather_state)
        self.last_good = feet
        self._save(feet, force=True)

    def respawn(self) -> dict:
        """Bring the same name back. One that died (its items lie where it died; the
        spot becomes the place ``death``) comes back at the world spawn like a vanilla
        player, not beside what killed it; one that left the world without dying
        comes back where it was. The one place to change how a companion returns."""
        death = self._new_death()
        if death is not None:
            self.places.remove("death")
            self.places.add("death", death, kind="death", provenance="died")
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

    def snapshot(self, state: dict | None = None) -> dict:
        """Plain data for ``status``: position, health, food, held items, players in
        sight. Without ``state``: the bridge's latest observation."""
        if state is None:
            samples = getattr(self.bridge, "samples", None) or ()
            state = samples[-1] if samples else {}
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
    def list_places(self) -> list[dict]:
        return [
            {"name": p.name, "kind": p.kind, "position": list(p.position)}
            for p in self.places.listed()
        ]

    def remember_place(self, name: str, pos=None) -> dict:
        where = tuple(pos) if pos is not None else tuple(self.body.position())
        self.places.remove(name)
        place = self.places.add(name, where, kind="place", provenance="named")
        return {
            "name": place.name,
            "kind": place.kind,
            "position": list(place.position),
        }

    # --- defence (the host's guard; COMPANION_DEFENSE_PLAN_2026-11-23.md) ----------
    def _load_defense(self) -> DefensePolicy:
        saved = read_state(self.defense_file)
        try:
            return self._defense_base.changed(**saved) if saved else self._defense_base
        except (TypeError, ValueError) as error:
            log.warning(
                "ignoring saved defense settings %s: %s", self.defense_file, error
            )
            return self._defense_base

    def defense_settings(self, changes: dict) -> dict:
        """The defence settings, after ``changes`` (validated ``defense`` intent
        args) are applied and saved. Empty ``changes``: just the current ones."""
        if changes:
            policy = self.defense_policy.changed(**changes)
            saved = read_state(self.defense_file)
            saved.update(changes)
            write_atomic(self.defense_file, saved)
            self.defense_policy = policy
            self._threat = None  # decide again with the new settings
        policy = self.defense_policy
        return {**policy.as_dict(), "floor_hearts": policy.floor_health / 2}

    def threat(self) -> defense.Action:
        """What to do about hostiles now, from the newest sample. Runs inside every
        guarded ``bridge.state()`` poll, so it never polls itself; decided once per
        server tick."""
        if self.hunting:
            return NO_THREAT  # an arena hunt already fights the nearest wave mob
        samples = getattr(self.bridge, "samples", None) or ()
        state = samples[-1] if samples else {}
        tick = state.get("tick")
        if self._threat is not None and tick is not None and tick == self._threat_tick:
            return self._threat
        action = self._decide(state)
        self._threat, self._threat_tick = action, tick
        if action.kind == "none":  # this defence is over: what failed may work next
            self._spent_chests.clear()
            self._burrow_failed = None
        return action

    def _decide(self, state: dict) -> defense.Action:
        body = state.get("body") or {}
        position = body.get("position")
        if self.body is None or position is None:
            return NO_THREAT
        inventory = _counts(body.get("inventory"))
        base = self._base()
        entities = tuple(state.get("visible_entities") or ())
        situation = defense.Situation(
            health=float(body.get("health", 20.0)),
            position=tuple(position),
            entities=entities,
            inventory=inventory,
            loyal=combat.loyal(body.get("inventory")),
            name=self.bot_name,
            base=base,
            base_weapons=self._base_weapons(base, entities),
            night=_night(body),
            can_heal=self._can_heal(body, inventory),
            out_of_reach=self._still_out_of_reach(),
        )
        action = defense.decide(situation, self.defense_policy)
        if action.kind == "burrow":
            plan = self._burrow_plan(_cell(position), inventory)
            if not isinstance(plan, burrow.Burrow):
                situation = replace(situation, can_burrow=False)
                action = defense.decide(situation, self.defense_policy)
        return action

    def _still_out_of_reach(self) -> frozenset[str]:
        now = self.clock()
        for uuid in [u for u, until in self._out_of_reach.items() if until <= now]:
            del self._out_of_reach[uuid]
        return frozenset(self._out_of_reach)

    def _base(self) -> tuple | None:
        """The place named base, else home unless it is only where the bot first
        spawned (an open field is no shelter)."""
        for name in BASE_PLACES:
            place = self.places.named(name) if self.places is not None else None
            if place is not None and place.provenance != "spawn":
                return tuple(place.position)
        return None

    def _base_weapons(self, base, entities=()) -> tuple:
        """(container, weapon) for every weapon known to be in a chest at the base.
        What the bot's crew has seen (GET /crews: Java gathers and every container
        op feed it) is the fresher record of a chest; the bot's own fills the rest.
        It is read only with something in sight, when a fight may call for it."""
        if base is None:
            return ()
        known = dict(self.gather_state.containers)
        if entities:
            known.update(self._crew_containers())
        found = []
        for pos, contents in known.items():
            if pos in self._spent_chests or math.dist(pos, base) > BASE_EXTENT:
                continue
            found.extend(
                (tuple(pos), item)
                for item in defense.WEAPONS
                if contents.get(item, 0) > 0
            )
        return tuple(found)

    def _crew_containers(self) -> dict:
        """cell -> item counts of the containers this bot's crew has seen; none when
        the body serves no /crews."""
        try:
            crews = self.bridge.http("/crews").get("crews") or ()
        except Exception as exc:  # an older body or a dropped read: the bot's own
            log.debug("no crew containers: %s", exc)
            return {}
        body_id = getattr(self.bridge, "body_id", None)
        for crew in crews:
            if body_id in (crew.get("members") or {}):
                return {
                    tuple(int(v) for v in box["cell"].split(",")): {
                        item: int(n) for item, n in (box.get("contents") or {}).items()
                    }
                    for box in crew.get("containers") or ()
                }
        return {}

    def _burrow_plan(self, feet, inventory):
        if feet == self._burrow_failed:
            return "a burrow here already failed"
        return burrow.plan_burrow(self.memory.cells, feet, inventory, self.knowledge())

    def _feet(self) -> tuple[int, int, int]:
        """The feet cell from the newest sample (the body's own snapshot can be
        seconds old when a job is cut short)."""
        samples = getattr(self.bridge, "samples", None) or ()
        if samples:
            cell = _cell((samples[-1].get("body") or {}).get("position"))
            if cell is not None:
                return cell
        return tuple(self.body.position())

    def defend(self, action: defense.Action) -> dict:
        """One step of ``action``; the host's guard decides again after it. Returns
        the step's outcome: the action, and for a body op (fight, escape) its ok,
        reason and scalar result fields (OUTCOME_FIELDS; never the inventory). Food
        or a potion the moment calls for comes first (a heal before a fight, a
        splash on a pack): that use is the step."""
        self.knowledge()  # body.foods: eat_when_needed knows what is food
        rows = getattr(self.body, "rows", None)
        if rows is not None:
            self._dress(rows())  # armor picked up mid-job goes on before the fight
        state = self._latest()
        foes = [consumables.Foe(t.uuid, t.type, t.position) for t in action.threats]
        used = self._consume(state.get("body") or {}, foes, self._friends(state))
        if used is not None and used["ok"]:
            return used
        step = {
            "fight": self._fight,
            "walk_away": self._walk_away,
            "escape": self._escape,
            "regroup": self._regroup,
            "shelter": self._shelter,
            "arm": self._arm,
            "burrow": self._burrow,
        }.get(action.kind)
        result = step(action) if step is not None else None
        if action.kind == "fight":  # which weapon met which mob (a raid's analysis)
            types = (t.type for t in action.threats if t.uuid == action.target)
            return _fight_step(action.item, next(types, None), result)
        outcome = {"action": action.kind}
        if isinstance(result, Result):
            outcome.update(_outcome(result))
        return outcome

    def trial(self, spec: dict) -> dict:
        """Set the scene for an operator's combat trial (the body's trial op). The
        body checks every field; a refusal raises ValueError with its reason."""
        if self.body is None:  # respawning after a lost fight
            raise ValueError("trial failed: body_not_ready")
        result = self.body.trial(**spec)
        if not result.ok:
            raise ValueError(f"trial failed: {result.reason}")
        return {k: v for k, v in (result.data or {}).items() if k != "inventory"}

    def _rest(self) -> None:
        """Nothing to move for: eat if hungry or hurt, and let a few ticks pass."""
        self._recover(self._latest().get("body") or {})
        self.body.wait_ticks(DEFEND_WAIT_TICKS)

    # --- food and potions (companion_consumables) ----------------------------------
    def _latest(self) -> dict:
        """The newest sample the bridge holds, without a poll (the guard runs inside
        bridge.state())."""
        samples = getattr(self.bridge, "samples", None) or ()
        return samples[-1] if samples else {}

    def _held(self, body: dict) -> tuple:
        foods = getattr(self.body, "foods", None) or {}
        return consumables.held(body.get("inventory"), foods)

    def _friends(self, state: dict, foe: str | None = None, enemies=()) -> list:
        """Where the players in sight stand (but ``foe`` and a team match's
        ``enemies``, by uuid): no harmful splash breaks beside them."""
        skip = {foe, *enemies}
        return [
            tuple(e["position"])
            for e in state.get("visible_entities") or ()
            if e.get("type") == PLAYER
            and e.get("position")
            and str(e.get("uuid")) not in skip
            and e.get("name") != self.bot_name
        ]

    def _consume(self, body: dict, foes=(), friends=()) -> dict | None:
        """Eat, drink or throw what the moment calls for (``consumables.decide``).
        Returns the use as a step with the op's outcome, or None: nothing suits, or
        the same use was refused a moment ago (USE_RETRY_S)."""
        items = self._held(body)
        if not items or body.get("position") is None:
            return None
        me = consumables.Body.from_observation(body)
        now = self.clock()
        use = consumables.decide(
            me,
            items,
            consumables.ranged(foes, me.position),
            self._marks.active(now),
            friends,
        )
        return None if use is None else self._use(use, now)

    def _use(self, use: consumables.Use, now: float) -> dict | None:
        """Carry out ``use`` unless the same one was refused a moment ago
        (USE_RETRY_S); the use as a step with the op's outcome, or None."""
        key = (use.op, use.item, use.potion, use.at)
        if self._use_failed.get(key, -math.inf) > now:
            return None
        result = self.body.consume(use)
        if result.ok:
            self._marks.record(use, self.clock())  # from its end: a drink takes 1.6 s
            self._use_failed.pop(key, None)
        else:
            log.info("%s %s refused: %s", use.op, use.potion or use.item, result.reason)
            self._use_failed[key] = now + USE_RETRY_S
        return {**use.summary(), **_outcome(result)}

    def _support(self, body: dict, plan: squad.Plan, progress) -> bool:
        """The squad medic's splash for a hurt teammate (``squad.Plan.heal``), aimed
        at its chest: a throw at its feet a few blocks off meets the floor inside the
        body's 4.75-block refusal (BodyPotion). True when one was thrown."""
        heal = plan.heal
        if heal is None or body.get("position") is None:
            return False
        x, y, z = heal.position
        now = self.clock()
        use = consumables.mate_heal(
            self._held(body),
            heal.kind,
            heal.mate,
            (x, y + MATE_CHEST, z),
            self._marks.active(now),
        )
        used = None if use is None else self._use(use, now)
        if used is None:
            return False
        progress(step={**used, "mate": heal.mate})
        return bool(used["ok"])

    def _recover(self, body: dict, progress=None) -> None:
        """No foe at hand: eat or heal as the moment calls for, else as hunger does."""
        used = self._consume(body)
        if used is None:
            self.body.eat_when_needed()
        elif progress is not None:
            progress(step=used)

    def _fight_floor(self, body: dict, floor: int) -> int:
        """The fight breaks off at HEAL_AT while something held heals."""
        me = consumables.Body.from_observation(body)
        return consumables.fight_floor(me, self._held(body), floor)

    def _fight(self, action: defense.Action) -> Result:
        policy = self.defense_policy
        floor = self._fight_floor(
            self._latest().get("body") or {}, int(policy.floor_health)
        )

        def once(entity):
            return self.body.fight(
                entity=entity,
                weapon=action.item,
                radius=defense.fight_radius(action.threats, policy),
                floor=floor,
                max_ticks=FIGHT_TICKS,
                anchor=action.anchor,
                leash=int(action.leash) if action.leash is not None else None,
                tactic=action.tactic.wire() if action.tactic is not None else None,
            )

        result = once(action.target)
        if not result.ok and action.target is not None:
            if result.reason in ("not_allowed", "not_found"):
                result = once(None)  # the nearest the body will fight instead
        if not result.ok and result.reason in FIGHT_ENDS:
            if result.reason == "unreachable" and action.target is not None:
                # the body found no walk to it (a ledge): from range only, a while
                self._out_of_reach[action.target] = self.clock() + OUT_OF_REACH_S
                self._threat = None  # decide again with it out of reach
            return result
        spent = int((result.data or {}).get("ticks", 0)) if result.ok else 0
        if spent < DEFEND_WAIT_TICKS:  # nothing in reach yet: let the mob come
            self.body.wait_ticks(DEFEND_WAIT_TICKS - spent)
        return result

    def _escape(self, action: defense.Action) -> Result:
        """Sprint-jump away from every hostile around (the body steers each tick)."""
        result = self.body.escape(
            radius=ESCAPE_SCAN, clear=ESCAPE_CLEAR, max_ticks=ESCAPE_TICKS
        )
        if not result.ok and result.reason == "cornered":
            self._walk_away(action)  # the route planner sees past the next cell
        return result

    def _walk_away(self, action: defense.Action) -> None:
        """Walk FLEE_DISTANCE straight away from the threats, else off to a side."""
        x, y, z = self._feet()
        dx, dz = 1.0, 0.0
        if action.threats:
            n = len(action.threats)
            cx = sum(t.position[0] for t in action.threats) / n
            cz = sum(t.position[2] for t in action.threats) / n
            if math.hypot(x + 0.5 - cx, z + 0.5 - cz) > 1e-6:
                dx, dz = x + 0.5 - cx, z + 0.5 - cz
        heading = math.atan2(dz, dx)
        for turn in FLEE_TURNS:
            angle = heading + math.radians(turn)
            goal = (
                x + round(FLEE_DISTANCE * math.cos(angle)),
                y,
                z + round(FLEE_DISTANCE * math.sin(angle)),
            )
            if self.body.walk_to(goal, FLEE_RADIUS):
                return
        self.body.wait_ticks(DEFEND_WAIT_TICKS)

    def _regroup(self, action: defense.Action) -> None:
        x, y, z = self._feet()
        if math.dist((x + 0.5, y, z + 0.5), action.where) > REGROUP_NEAR:
            if self.body.walk_to(_cell(action.where), REGROUP_NEAR):
                return
        self._rest()

    def _shelter(self, action: defense.Action) -> None:
        base = _cell(action.where)
        if math.dist(self._feet(), base) > BASE_NEAR:
            if self.body.walk_far(base, BASE_NEAR):
                return
        self._rest()

    def _arm(self, action: defense.Action) -> None:
        """Take the weapon from the base chest; what the chest holds is learned from
        the result, so a stale record is not fetched from twice."""
        chest, item = tuple(action.where), action.item
        if not self.body.goto_stance(chest, STATION_REACH):
            self._spent_chests.add(chest)
            return
        result = self.body.container(chest, "withdraw", [{"item": item, "count": 1}])
        if result.ok:
            self.gather_state.containers[chest] = _counts(result.data.get("contents"))
        elif result.reason == "not_a_container":
            self.gather_state.containers.pop(chest, None)
        else:
            self._spent_chests.add(chest)
        self._flush(flush_containers)

    def _burrow(self, action: defense.Action) -> None:
        """Dig in and seal, wait until healed (and armed or day), dig out. A stop or
        a death still ends it: every wait is a bridge poll."""
        feet = self._feet()
        plan = self._burrow_plan(feet, self.body.inventory())
        if not isinstance(plan, burrow.Burrow):
            self._burrow_failed = feet
            return
        result = burrow.dig_in(self.body, plan)
        if not result.ok:
            log.info("burrow at %s failed: %s", feet, result.reason)
            self._burrow_failed = feet
            return
        while True:
            state = self.bridge.state()
            if state.get("body_state", state.get("state")) in GONE_STATES:
                raise BodyDied("died in the burrow")
            if self._may_leave(state.get("body") or {}):
                break
            self._recover(state.get("body") or {})
            self.body.wait_ticks(BURROW_WAIT_TICKS)
        burrow.dig_out(self.body, plan)

    def _may_leave(self, body: dict) -> bool:
        """Healed (or unable to heal: hungry with no food), and armed or day."""
        inventory = _counts(body.get("inventory"))
        floor = self.defense_policy.floor_health
        healed = float(body.get("health", 20.0)) >= min(20, floor + HEAL_MARGIN)
        armed = defense.best_weapon(inventory) is not None
        return (healed or not self._can_heal(body, inventory)) and (
            armed or not _night(body)
        )

    def _can_heal(self, body: dict, inventory: dict) -> bool:
        """Health comes back: the food bar is high enough to regenerate, or food, a
        healing potion or a golden apple is held."""
        foods = getattr(self.knowledge(), "foods", None) or {}
        return (
            int(body.get("food", 20)) >= REGEN_FOOD
            or any(inventory.get(item, 0) > 0 for item in foods)
            or consumables.can_heal(self._held(body))
        )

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
        return handler(args, actor, progress)

    def knowledge(self):
        value = self._knowledge()
        self.body.foods = dict(getattr(value, "foods", None) or {})  # eat_when_needed
        return value

    # --- jobs in Java (companion_port_spec.md 2 and 3) -------------------------------
    def goto(self, args: dict, actor, progress) -> dict:
        target, player = args["target"], args["target"].get("player")
        if player is not None:
            to, label = {"player": player}, player
        elif "place" in target:
            label = target["place"]
            place = self.places.named(label)
            if place is None:
                known = ", ".join(p.name for p in self.places.listed()) or "none"
                raise JobFailed(
                    f"I don't know a place called {label!r}; known: {known}"
                )
            to = {"pos": list(_cell(place.position))}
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
        """The owner's order: find the target, close in, fight it with the tactic
        ``companion_combat`` picks (the named weapon decides it when one is named),
        and look again after every fight. Ends on a kill, the health floor, losing
        the target (logged out, another dimension, nothing of the type in sight) or a
        target that cannot be hurt; a stop raises ``JobCancelled``. No failure counter
        ends it early. Auto-defence never targets a player: only this job does, and
        the fight op is told so (``allow_player``).

        An ``arena`` target hunts every wave mob of that arena's match, wherever it
        is (``arena_status``), and ends only with the match: won, lost or stopped. It
        fights to the end (no floor: a match is lost only by dying, and an arena has
        no shelter to fall back to) and stands the guard down while it runs, since
        it already fights the nearest wave mob first."""
        target, weapon = args["target"], args.get("weapon")
        tally = self._tally = commanded.Tally.for_job(self._tally, self.current_job)
        arena = self._arena_name(target["arena"]) if "arena" in target else None
        label = (
            arena
            or target.get("player")
            or (
                target["mob"].removeprefix("minecraft:")
                if "mob" in target
                else "hostile"
            )
        )
        self.hunting = arena is not None
        self.knowledge()  # body.foods: what of the inventory is food
        try:
            return self._attack_loop(target, weapon, tally, arena, label, progress)
        finally:
            self.hunting = False
            if self.team_board is not None:
                self.team_board.clear_bot_state(self.bot_name)

    def _arena_name(self, arena) -> str:
        """The arena named, or for ``True`` the one whose bounds hold the bot."""
        if arena is not True:
            return arena
        here = (self.bridge.state().get("body") or {}).get("position")
        listing = self.body.arena_list()
        name = commanded.arena_here(listing.data or {}, here) if here else None
        if not listing.ok or name is None:
            raise JobFailed("I am not in an arena")
        return name

    def _arena_status(self, arena: str) -> dict:
        reply = self.body.arena_status(arena)
        if not reply.ok:
            raise JobFailed(f"arena {arena}: {reply.reason}")
        return reply.data or {}

    def _attack_foes(
        self, state: dict, status: dict | None, target: dict, found
    ) -> list:
        """What a splash may be thrown at: every foe of an arena match (its wave mobs
        and, team against team, the live enemies), else the hostiles in sight and
        the player the owner named."""
        if status is not None:
            rows = commanded.foes(status.get("match") or {}, self.bot_name)
        else:
            rows = [
                e
                for e in state.get("visible_entities") or ()
                if e.get("type") in defense.HOSTILE
                or ("player" in target and str(e.get("uuid")) == found.uuid)
            ]
        foes = (consumables.read_foe(r) for r in rows)  # with velocity where known
        return [f for f in foes if f is not None]

    def _in_squad(self) -> bool:
        """Whether the bot fights by the squad's rules: on a team of the fleet's
        board, and that team not named solo."""
        board = self.team_board
        return board is not None and board.squad_on(self.bot_name)

    def _squad_plan(self, match, directive: TacticDirective) -> squad.Plan:
        """The squad's plan for this look (``companion_squad``), the team's call
        kept on the board for the teammates' next look. No plan under an order that
        names its own target, nor for a bot on no team or on a solo one."""
        if directive.mode not in SQUAD_MODES or not self._in_squad():
            return squad.NO_PLAN
        board = self.team_board
        made = squad.plan(
            match,
            self.bot_name,
            board.squad_focus(self.bot_name),
            board.healths(self.bot_name),
            roles=board.roles_for(self.bot_name),
            strategy=board.strategy_for(self.bot_name),
            claims=board.claims_for(self.bot_name),
        )
        board.set_squad_focus(self.bot_name, made.focus)
        return made

    def _directive_move(
        self,
        directive: TacticDirective,
        match: dict | None,
        here,
        found,
        arena: str | None,
        flanked_uuid: str | None,
    ) -> tuple[bool, str | None, tuple[int, int, int] | None, int | None]:
        """Apply positioning for regroup / protect / hold / flank directives.

        Returns ``(moved, new_flanked_uuid, fight_anchor, fight_leash)``.
        """
        mode = directive.mode
        if mode == "regroup":
            rally = commanded.ally_position(match, directive.ally) or (
                tuple(float(v) for v in directive.position)
                if directive.position is not None
                else None
            )
            if rally is not None and math.dist(here, rally) > REGROUP_RADIUS:
                self._approach(feet_cell(rally), arena, far=False)
                return True, flanked_uuid, None, None
            return False, flanked_uuid, None, None
        if mode == "protect":
            ally_pos = commanded.ally_position(match, directive.ally)
            if (
                ally_pos is not None
                and math.dist(here, ally_pos) > PROTECT_FOLLOW
                and math.dist(found.position, ally_pos) > PROTECT_ENGAGE
            ):
                self._approach(feet_cell(ally_pos), arena, far=False)
                return True, flanked_uuid, None, None
            return False, flanked_uuid, None, None
        if mode == "hold":
            anchor = directive.position
            if anchor is None:
                ally_pos = commanded.ally_position(match, directive.ally)
                anchor = (
                    feet_cell(ally_pos) if ally_pos is not None else feet_cell(here)
                )
            if math.dist(here, anchor) > HOLD_RETURN:
                self._approach(anchor, arena, far=False)
                return True, flanked_uuid, anchor, HOLD_LEASH
            return False, flanked_uuid, anchor, HOLD_LEASH
        if mode == "flank" and found.uuid != flanked_uuid:
            if math.dist(here, found.position) > FLANK_MIN_DIST:
                allies = commanded.teammate_positions(match, self.bot_name)
                goal = commanded.flank_goal(found.position, tuple(here), allies)
                if goal is not None:
                    self._approach(goal, arena, far=False)
                    return True, found.uuid, None, None
        return False, flanked_uuid, None, None

    def _attack_loop(self, target, weapon, tally, arena, label, progress) -> dict:
        chosen = None
        picked_at = None  # the game tick the foe in ``chosen`` was picked
        flanked_uuid = None  # one flank step per target in flank mode
        pursuit = Pursuit()  # the gap to a player foe across the looks
        regroup_gap = math.inf  # the gap to the leader when the last walk back began
        squad_plan = squad.NO_PLAN
        log.info(
            "%s attacks in %s: squad rules %s, order %s",
            self.bot_name,
            arena or "the open",
            "on" if self._in_squad() else "off",
            self.get_directive().mode,
        )
        while True:
            state = self.bridge.state()
            body = state.get("body") or {}
            here = body.get("position")
            if here is None:
                raise BodyDied("observation has no position: the body is dead")
            tick = state.get("tick")
            tick = tick if isinstance(tick, int) else None
            directive = self.get_directive()
            team_claims = (
                self.team_board.claims_for(self.bot_name)
                if self.team_board is not None
                else None
            )
            status = None
            match = None
            if arena is not None:
                status = self._arena_status(arena)
                match = status.get("match") if isinstance(status, dict) else None
                held = None if tick is None or picked_at is None else tick - picked_at
                stuck = pursuit.blocked(tick) if tick is not None else frozenset()
                squad_plan = self._squad_plan(match, directive)
                found = commanded.hunt(
                    status,
                    state,
                    chosen,
                    self.bot_name,
                    held=held,
                    stuck=stuck,
                    directive=directive,
                    team_claims=team_claims,
                    weights=squad_plan.weights,
                )
                if found == commanded.NO_MATCH:
                    raise JobFailed(f"arena {arena} runs no match")
                if found == commanded.WAITING:
                    progress(stage="waiting", detail=f"{arena}: the next wave")
                    if self._support(body, squad_plan, progress):
                        continue
                    self._recover(body, progress)
                    self.body.wait_ticks(ARENA_WAIT_TICKS)
                    continue
                if isinstance(found, str):
                    match = match or {}
                    return {
                        **self._attack_over(tally, found, arena),
                        "waves_cleared": int(match.get("wave_index") or 0),
                        "waves": match.get("waves"),
                    }
            else:
                roster = self._roster() if "player" in target else None
                found = commanded.find(target, state, roster, self.bot_name, chosen)
                if isinstance(found, str):
                    return self._attack_over(tally, found, label)
                label = found.label
            if "player" not in target:
                if found.uuid != chosen:
                    picked_at = tick
                chosen = found.uuid  # this one, not whichever is nearest next look
            if self.team_board is not None:
                self.team_board.update_bot_state(
                    self.bot_id or "default",
                    self.bot_name,
                    target_uuid=found.uuid,
                    target_label=found.label,
                    health=body.get("health"),
                    position=here,
                    directive_mode=directive.mode,
                    arena=arena,
                )
            foes = self._attack_foes(state, status, target, found)
            enemies = [f.uuid for f in foes if f.type == PLAYER]
            used = self._consume(body, foes, self._friends(state, found.uuid, enemies))
            if used is not None:
                progress(step=used)
                if used["ok"]:
                    continue  # look again: the heal, the splash, the buff took
            if self._support(body, squad_plan, progress):
                continue  # the teammate's heal thrown: look again
            base = 0 if arena is not None else int(self.defense_policy.floor_health)
            if float(body.get("health", 20.0)) <= base:
                return self._attack_over(tally, commanded.LOW_HEALTH, label)
            moved, flanked_uuid, fight_anchor, fight_leash = self._directive_move(
                directive, match, here, found, arena, flanked_uuid
            )
            if moved:
                continue
            if squad_plan.walk_to is None:
                regroup_gap = math.inf
            else:  # back to the leader (or the medic to a hurt teammate) first
                gap = math.dist(here, squad_plan.walk_to)
                if gap < regroup_gap - REGROUP_GAIN:
                    regroup_gap = gap
                    if self._approach(feet_cell(squad_plan.walk_to), arena, far=False):
                        continue
            if fight_anchor is None and squad_plan.anchor is not None:
                fight_anchor = feet_cell(squad_plan.anchor)
                fight_leash = squad_plan.leash
            floor = self._fight_floor(body, base)  # breaks off to heal while it can
            rows = body.get("inventory")
            counts, loyal = _counts(rows), combat.loyal(rows)
            effective_weapon = weapon
            if (
                effective_weapon is None
                and directive.weapon
                and directive.weapon in combat.WEAPONS
                and combat.forced_tactic(directive.weapon, found.type, counts, loyal)
                is not None
            ):
                effective_weapon = directive.weapon
            # a kite order, or the squad's (the medic shoots its tipped arrows)
            kiting = (directive.mode == "kite" or squad_plan.ranged) and not (
                effective_weapon
            )
            if found.type == PLAYER and tick is not None and not kiting:
                kiting = self._kiting(
                    pursuit,
                    found,
                    tick,
                    body,
                    counts,
                    loyal,
                    named=bool(effective_weapon),
                )
            plan = self._attack_tactic(
                found.type, effective_weapon, counts, label, loyal, kiting=kiting
            )
            distance = math.dist(here, found.position)
            progress(
                stage="attacking",
                detail=f"{found.label if arena else label}, {distance:.0f} blocks away"
                + ("" if found.seen else " (out of sight)"),
            )
            # In an arena the status places every wave mob this look, and the fight op
            # tracks it by uuid: the body's short entity sensor (8 blocks, in view) is
            # no reason to walk at a pillager shooting from 15.
            if distance > ATTACK_CHASE or (arena is None and not found.seen):
                if not self._approach(feet_cell(found.position), arena, far=True):
                    self.body.wait_ticks(ATTACK_WAIT_TICKS)
                continue
            max_ticks = PLAYER_LOOK_TICKS if found.type == PLAYER else FIGHT_TICKS
            if directive.mode != "auto" or (self._in_squad() and squad_plan.urgent):
                max_ticks = min(max_ticks, TEAM_LOOK_TICKS)
            fight_kwargs = {
                "entity": found.uuid,
                "weapon": plan.weapon,
                "radius": defense.FIGHT_RADIUS_MAX
                if arena is not None
                else min(
                    defense.FIGHT_RADIUS_MAX,
                    max(
                        int(self.defense_policy.threat_radius),
                        math.ceil(distance) + 2,
                    ),
                ),
                "floor": floor,
                "max_ticks": max_ticks,
                "tactic": plan.wire(),
                "allow_player": "player" in target or found.type == PLAYER,
            }
            if fight_anchor is not None:
                fight_kwargs["anchor"] = fight_anchor
            if fight_leash is not None:
                fight_kwargs["leash"] = fight_leash
            result = self.body.fight(**fight_kwargs)
            data = result.data or {}
            tally.add(data)
            progress(step=_fight_step(plan.weapon, found.type, result))
            if result.ok:
                if data.get("killed") and arena is None:
                    return self._attack_over(tally, commanded.KILLED, label)
                if data.get("killed"):
                    chosen = None  # the next wave mob: the nearest one
                    continue
                spent = int(data.get("ticks", 0))
            else:
                reason = result.reason or ""
                if reason.startswith("cancelled"):
                    raise JobCancelled  # /mcb stop cancelled the fight op itself
                if reason == commanded.LOW_HEALTH and floor > base:
                    continue  # broke off at the heal floor: the next look heals
                if reason == commanded.LOW_HEALTH:
                    return self._attack_over(tally, commanded.LOW_HEALTH, label)
                if reason == commanded.INVULNERABLE:
                    return self._attack_over(tally, commanded.INVULNERABLE, label)
                if reason in ("not_allowed", "bad_request"):
                    raise JobFailed(f"I may not attack {label}")
                # a timeout is a fight that ran its ticks: the target has moved on a
                # while, so no pause before the next look
                spent = int(data.get("ticks", 0)) if reason == "timeout" else 0
                # A walk that gets nearer, then try again. The body says "unreachable"
                # only after more ticks than a short look runs, and a bow with no
                # line of sight never says it, so a look that neither closed, hit
                # nor shot is the same case (series 20261129T002049Z run 6: three
                # bots 11.6 blocks apart for 150 s).
                if reason == "unreachable" or (
                    reason == "timeout" and _stalled(data, distance)
                ):
                    self._approach(
                        feet_cell(found.position),
                        arena,
                        far=False,
                        radius=RETRY_WALK_RADIUS,
                    )
            if spent < DEFEND_WAIT_TICKS:  # nothing came of it: let the target move
                self.body.wait_ticks(DEFEND_WAIT_TICKS - spent)

    def _approach(
        self, goal, arena, *, far: bool, radius: int = ATTACK_WALK_RADIUS
    ) -> bool:
        """Walk toward the target. In an arena one walk of at most ARENA_WALK_S: the
        whole match is in reach, and the look after it can heal or fight back (live
        run 20261124T040230Z: a 29 s walk toward an unreachable vindicator ended in
        death with five heals held). Outside, a far target is walked to in legs."""
        if arena is not None:
            with self.body.walk_wall(ARENA_WALK_S):
                return self.body.walk_to(goal, radius)
        if far:
            return self.body.walk_far(goal, radius)
        return self.body.walk_to(goal, radius)

    def _attack_over(self, tally, outcome: str, label: str) -> dict:
        self._tally = None
        return tally.result(outcome, label)

    def _roster(self) -> list | None:
        """The body's online players, or None when it cannot say."""
        try:
            players = self.bridge.http("/players").get("players")
        except Exception as error:  # noqa: BLE001 - an older mod, or the bridge down
            log.warning("no player roster: %s", error)
            return None
        return players if isinstance(players, list) else None

    def _kiting(self, pursuit, found, tick, body, counts, loyal, *, named) -> bool:
        """Look at the player ``found``: whether it keeps out of melee (the gap held
        across the looks, ``companion_pursuit``). With nothing to reach it from range
        (and no weapon named: that is the owner's word) it is left alone for a
        while, so the other enemy is fought instead."""
        pursuit.observe(found.uuid, tick, body["position"], found.position)
        if not pursuit.cannot_close(own_speed(body.get("effects"))):
            pursuit.clear_block(found.uuid)
            return False
        if not named and combat.ranged_tactic(found.type, counts, loyal=loyal) is None:
            pursuit.block(found.uuid, tick)
            return False
        return True

    @staticmethod
    def _attack_tactic(
        kind, weapon, inventory, label, loyal=False, kiting=False
    ) -> combat.Tactic:
        """How to fight ``kind``: the named weapon when there is one (it must be
        held), else what the held weapons suit, else the best melee weapon held, else
        the fists (it is the owner's order: combat.ordered_tactic). A target the
        profiles never engage is refused. ``loyal``: a carried trident has Loyalty,
        so it may be thrown. ``kiting``: the target keeps out of melee, so what
        reaches it from range comes first."""
        if combat.never_engaged(kind):
            raise JobFailed(f"I won't fight a {label}: it is too dangerous")
        if weapon:
            plan = combat.forced_tactic(weapon, kind, inventory, loyal)
            if plan is None:
                name = weapon.removeprefix("minecraft:")
                if inventory.get(weapon, 0) > 0:
                    raise JobFailed(f"I have a {name} but no arrows for it")
                raise JobFailed(f"I am not holding a {name}")
            return plan
        return combat.ordered_tactic(kind, inventory, loyal=loyal, kiting=kiting)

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

    def _flush(self, flush) -> None:
        try:
            flush(self.body, self.gather_state)
        except Exception as error:  # noqa: BLE001 - the job's own outcome wins
            log.warning("could not save known containers: %s", error)
