# ruff: noqa: E501
"""Real body adapter for the companion executors (gather and build), over ``Bridge``.

``CompanionBody`` implements ``build_runner.BuildBody`` and ``gather_runner.GatherBody``.
Ops: docs/BODY_ACTION_OPS.md.

Walking: every walk is one Java ``goto`` (``mclab.body_walk``): a goal and a policy go
to the body's navigator, which plans, edits, opens doors and ends the walk on its own
clocks. ``walk_wall`` is the only Python wall. ``goto_stance`` / ``walk_to`` /
``pillar_to`` ... build the goal and policy from the task policies.

Assumptions (the coordinator verifies them live)
1. A companion session is a ``natural_start`` episode (``start_session``): ``/policy``
   state is ``running``, a far goal and a huge tick limit keep it open. Body ops
   (``place_block`` ...) are accepted while it runs, and the lab ``kit`` op works in it.
2. ``world()`` reads only ``SpatialMemory.cells`` (delivered cells; None = unknown). Every
   ``observe()`` feeds the policy observation it fetched into the memory, so no
   ``/policy`` read is discarded. After an op succeeds the new state is also kept in a
   short-lived overlay (``OVERLAY_TICKS``) until the sensor has re-delivered the cell.
3. ``avoid`` cells are left out of a stance goal's cells (``body_walk.MAX_GOAL_CELLS``).
4. A walk that the navigator ends returns False; the episode stays open. Default:
   shared movement with doors and climbing, no terrain edits;
   ``start_session(dig=True)`` enables digging and support placement (DIG_TERRAIN).
5. Op ``_failed`` events map to ``Result(False, reason, data)``; a ``rejected`` event maps
   to ``Result(False, "rejected:<reason>")``; a wall timeout to ``Result(False, "timeout")``.
   ``bridge.wait`` heartbeats while waiting.
6. Entities come from ``visible_entities`` (``uuid``, ``type``, ``position``, items with
   ``item``/``count``), food from ``body.food``, inventory from ``body.inventory``.
"""

from __future__ import annotations

import logging
import math
import time
from collections import ChainMap
from collections.abc import Callable, Collection
from contextlib import contextmanager
from dataclasses import asdict, replace

from mclab import body_walk, jobs_client, place_sight
from mclab.awareness import Awareness
from mclab.bridge import REJECTIONS
from mclab.build_runner import Result
from mclab.collision_geometry import standable
from mclab.execution import RecordedBridge, policy_state
from mclab.gather_tasks import item_stack
from mclab.interaction_goal import _segment_hits_box, interacts
from mclab.markers import Markers
from mclab.memory_policy import MemoryPolicy
from mclab.movement_policy import MovementPolicy
from mclab.navigation_runner import _new_identity
from mclab.paths import ROOT, RUNTIME, SERVER, read_json
from mclab.place_graph import Connection, PlaceGraph
from mclab.progress_watch import BodyDied
from mclab.schematic import format_state, parse_state
from mclab.spatial_memory import (
    MapArchive,
    MapIdentity,
    SpatialMemory,
    world_archive,
)
from mclab.temporary_blocks import SCAFFOLDING
from mclab.temporary_blocks import order as temporary_order
from mclab.terrain_steps import BUILD_BREAK_COST, TerrainPolicy

Pos = tuple[int, int, int]
AIR_BLOCKS = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"}
FLUID_BLOCKS = {"minecraft:water", "minecraft:lava", "minecraft:bubble_column"}

OVERLAY_TICKS = 200  # until the sensor has re-delivered the cell; 40 was too short (run 20261102T222239739886Z: "occupied")
MAIN_SLOTS = 36  # inventory indices 0..35: hotbar and main
EAT_BELOW = 14  # the food bar a body eats at (gather_runner.EAT_BELOW)
REGEN_FOOD = 18  # health regenerates only at or above this food level

# Per-world knowledge that outlives sessions (git-ignored runtime/).
WORLD_MEMORY = RUNTIME / "world-memory"
_restored_world = False  # set inside companion_world(seed): a reset snapshot copy
# Placed blocks worth a waypoint: the crafting table marks the gathering site.
RECORDED_BLOCKS = ("crafting_table", "furnace", "chest", "barrel")
START_NEAR = 16.0  # go_to starts from a place only when standing this close
OP_TIMEOUT_S = 20.0
OP_TIMEOUTS = {
    "break_block": 45.0,
    "attack_entity": 30.0,
    "eat": 20.0,
    "drink": 20.0,  # 1.6 s of drinking, as long as an eat may take
    "fight": 2400 / 20 + 10.0,  # the longest fight the body accepts, and a margin
    "escape": 1200 / 20 + 10.0,  # the longest escape the body accepts, and a margin
}
# Ops after which the build's remaining needs may have changed: the plug's keep is
# brought up to date before each (a step edit's plug uses the last one sent).
PLUG_KEEP_OPS = frozenset({"break_block", "place_block", "use_block"})
STAND_SEARCH = 6  # walk_to_drop: vertical search for a standable cell in the column
FACES = ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))
# The lab episode a companion job runs in: the mod's companion cap (NaturalRun,
# ~16.7 h). 100 000 ticks (83 min) ended run 20261117T200337044791Z mid-roof, and
# every plan after it was cancelled.
COMPANION_TICK_LIMIT = 1_200_000
SETTLE_TICKS = 40  # settle(): longest wait for the map to show broken blocks
SETTLE_STEP = 5
DROP_RADIUS = 8.0  # collect_drops: items this close to the broken cells are picked up
DROP_WAIT_TICKS = 40  # a tower of scaffolding drops a layer per few ticks
DROP_POLL_TICKS = 5  # collect_drops: look again this often while items are falling
MAX_PICKUPS = 16
DROP_RISE = 4  # collect_drops: items resting up to this far above the feet (a step, a ledge) are walked to
BODY_HALF_WIDTH = 0.3
BODY_HEIGHT = 1.8
# goto_stance on a target that is neither placed into nor holds a block: stand within
# this of it (the interim radius goal; base has no radius goal yet)
STAND_RADIUS = 2.5
# blocks a walk opens on its way unless kept shut (no_opening_doors)
OPENABLE = ("_door", "_fence_gate", "_trapdoor")


# Gather sessions move like natural cohort 30 (without swimming) (results/natural/20261101T135049338315Z,
# 10/10, body planner): the planner may dig, pillar and bridge as Baritone does, so a
# target under the ground is reached by a planned dig whose way back is a route too.
# cut rules (RoutePlanner.cutAllowed): no break beside or under fluid or unknown cells.
NATURAL_MOVEMENT = MovementPolicy(
    allow_diagonals=True,
    allow_sprint=True,
    max_drop=3,
    allow_shapes=True,
    max_gap=2,
    # swimming is always on: the body has the drowning reflex (treadWater, surface)
    allow_swim=True,
    # every movement ability is always on; the planner prices them
    allow_climb=True,
)
DIG_TERRAIN = TerrainPolicy(
    break_budget=64,
    place_budget=64,
    # every allowed building block (dirt first): a bot holding only cobblestone was sent
    # place_supply 0 and could not pillar out of a hole (runs of 20261113)
    material_allowlist=("minecraft:dirt", "minecraft:cobblestone"),
    allow_bridge=True,
    max_support_stack=3,
    allow_pillar=True,
    planner_tick_costs=True,
    planner_unknown=True,
    planner_edits=True,
    baritone_search=True,
    baritone_diagonals=True,
    baritone_moves=True,
    planner_swim=True,
    heuristic_weight=4,  # see body_search.EDIT_NODE_LIMIT
    allow_falling_neighbours=False,
    use_doors=True,
    climb_vines=True,
)

# One motor and action inventory. A task changes permissions, not body classes.
WALK_TERRAIN = replace(
    DIG_TERRAIN,
    allow_break=False,
    allow_place=False,
    break_budget=0,
    place_budget=0,
    allow_bridge=False,
    allow_pillar=False,
    heuristic_weight=1,  # no digs: keep walking routes optimal
)


def _clickable(cell) -> bool:
    """A cell with a face to click: collision, or scaffolding (a lattice with none)."""
    return bool(cell) and bool(
        cell.get("collision_boxes") or cell.get("block") == "minecraft:scaffolding"
    )


EYE_HEIGHT = 1.62
_HIT_SAMPLES = ((0, 0), (0.25, 0.25), (-0.25, 0.25), (0.25, -0.25), (-0.25, -0.25))


def _reaches_scaffold_column(cells, node: Pos, target: Pos, reach: float) -> bool:
    """True when every eye offset around ``node`` reaches a side face of a scaffolding
    block below ``target`` (vanilla ScaffoldingBlockItem extends columns upward with no
    vertical cap on a side click)."""
    tx, ty, tz = target
    if (node[0], node[2]) == (tx, tz):
        return False
    col: list[Pos] = []
    cy = ty - 1
    while (cells.get((tx, cy, tz)) or {}).get("block") == "minecraft:scaffolding":
        col.append((tx, cy, tz))
        cy -= 1
    if not col:
        return False
    eyes = [
        (node[0] + 0.5 + dx, node[1] + EYE_HEIGHT, node[2] + 0.5 + dz)
        for dx, dz in ((0, 0), (0.2, 0.2), (-0.2, 0.2), (0.2, -0.2), (-0.2, -0.2))
    ]
    sides = ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1))
    for eye in eyes:
        hit = False
        for c in col:
            for d in sides:
                if (node[0] - c[0]) * d[0] + (node[2] - c[2]) * d[2] <= 0:
                    continue
                axis = 0 if d[0] else 2
                other = 2 if axis == 0 else 0
                for u, v in _HIT_SAMPLES:
                    point = [c[0] + 0.5, c[1] + 0.5, c[2] + 0.5]
                    point[axis] += d[axis] * 0.5
                    point[other] += u
                    point[1] += v
                    if math.dist(eye, point) <= reach and _ray_clear(
                        cells, eye, point, c
                    ):
                        hit = True
                        break
                if hit:
                    break
            if hit:
                break
        if not hit:
            return False
    return True


# ScaffoldingBlockItem walks at most this many cells sideways along a run.
SCAFFOLD_SIDEWAYS = 7
_TOP_SAMPLES = ((0, 0), (0.25, 0.25), (-0.25, 0.25), (0.25, -0.25), (-0.25, -0.25))


def _reaches_scaffold_run(cells, eye, target: Pos, reach: float) -> bool:
    """Does ``eye`` see the top face of a block of a horizontal scaffolding run
    beside ``target``? Clicked not sneaking with the heading toward ``target``, that
    top puts the new block past the run (vanilla ScaffoldingBlockItem; BodyBuild's
    bridge sources): from on top of a tower, the side face toward the next cell is
    under the body's feet, and the top face is how a player bridges."""
    tx, ty, tz = target
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        for k in range(1, SCAFFOLD_SIDEWAYS + 1):
            c = (tx + dx * k, ty, tz + dz * k)
            if (cells.get(c) or {}).get("block") != "minecraft:scaffolding":
                break
            top = c[1] + 1
            if eye[1] <= top:
                continue
            for u, v in _TOP_SAMPLES:
                point = (c[0] + 0.5 + u, top, c[2] + 0.5 + v)
                if math.dist(eye, point) <= reach and _ray_clear(cells, eye, point, c):
                    return True
    return False


def _ray_clear(cells, eye, point, block: Pos) -> bool:
    """Every cell the segment eye->point passes through, exactly (grid traversal, as the
    game's clip does), is clear except ``block``. Sampling the segment let a diagonal
    ray slip between two walls meeting at an edge."""
    eye_cell = tuple(math.floor(v) for v in eye)
    cell = list(eye_cell)
    end = tuple(math.floor(v) for v in point)
    d = [point[i] - eye[i] for i in range(3)]
    step = [1 if v > 0 else -1 for v in d]
    t_max, t_delta = [], []
    for i in range(3):
        if d[i] == 0:
            t_max.append(math.inf)
            t_delta.append(math.inf)
            continue
        edge = cell[i] + (1 if d[i] > 0 else 0)
        t_max.append((edge - eye[i]) / d[i])
        t_delta.append(abs(1 / d[i]))
    for _ in range(64):
        c = tuple(cell)
        if c == end or c == block:
            return True
        if c == eye_cell:
            ec = cells.get(c)
            if (
                ec is not None
                and ec.get("block") == "minecraft:scaffolding"
                and any(
                    _segment_hits_box(eye, point, c, box)
                    for box in (ec.get("collision_boxes") or ())
                )
            ):
                return False
        elif _clickable(cells.get(c)):
            return False
        i = t_max.index(min(t_max))
        if t_max[i] > 1:
            return True
        cell[i] += step[i]
        t_max[i] += t_delta[i]
    return True


def _support_cells(required) -> set[Pos] | None:
    """``required`` (one cell, several, or None for any) as a set of cells."""
    if required is None:
        return None
    if (
        isinstance(required, tuple)
        and len(required) == 3
        and isinstance(required[0], int)
    ):
        return {required}
    return {tuple(p) for p in required}


def _on_scaffold_column(cells, target: Pos) -> bool:
    return (cells.get((target[0], target[1] - 1, target[2])) or {}).get(
        "block"
    ) == "minecraft:scaffolding"


def places_from(
    cells,
    eye,
    node: Pos,
    target: Pos,
    reach: float,
    required=None,
    *,
    scaffold: bool = False,
    state: str | None = None,
) -> bool:
    """Would place_block put a block into the empty ``target`` from ``eye`` (a body
    standing in ``node``)? The server clicks any of 19 points of a support face in
    reach that the eye sees (place_sight) and that gives ``state`` (place_state: a
    slab's half, a log's axis). A ray to the target's centre is not that
    test: the block placed a moment before beside it hides the centre while the floor
    face past it shows, and the body walked after nearly every block of a wall (run
    20261119T225430670386Z: 119 walks, 195 s, to cells it could place from where it
    stood). Scaffolding on a column is the column's own rule: a side click anywhere
    up it extends it (vanilla ScaffoldingBlockItem)."""
    if scaffold and _on_scaffold_column(cells, target):
        return interacts(cells, node, target, reach) or _reaches_scaffold_column(
            cells, node, target, reach
        )
    if scaffold and _reaches_scaffold_run(cells, eye, target, reach):
        return True
    return place_sight.clickable_from(
        cells, eye, target, reach, sources=_support_cells(required), state=state
    )


# Build blocks the planner must never break: they do not drop themselves intact or hold
# state (glass and ice shatter, leaves decay, the rest have block entities or attachments).
_NO_BUILD_BREAK = (
    "glass",
    "_leaves",
    "ice",
    "chest",
    "barrel",
    "furnace",
    "smoker",
    "bed",
    "door",
    "sign",
    "bookshelf",
    "lantern",
    "hopper",
    "campfire",
    "shulker",
    "banner",
    "head",
)


def _holds_block(cell) -> bool:
    """A known cell holding a block to break or use (not air, not a fluid)."""
    block = (cell or {}).get("block")
    return bool(block) and block not in AIR_BLOCKS and block not in FLUID_BLOCKS


def _breakable_build_block(cell) -> bool:
    """A full cube (one 0..1 box) whose block drops itself."""
    block = cell.get("block") or ""
    boxes = cell.get("collision_boxes") or []
    return (
        len(boxes) == 1
        and tuple(boxes[0]) == (0, 0, 0, 1, 1, 1)
        and not any(w in block for w in _NO_BUILD_BREAK)
    )


class CompanionBody:
    def __init__(
        self,
        bridge,
        memory: SpatialMemory,
        *,
        movement_policy=None,
        terrain_policy: TerrainPolicy | None = None,
    ):
        self.bridge, self.memory = bridge, memory
        # walks end on the navigator's own clocks; walk_wall sets a shorter wall
        self.walk_wall_s: float | None = None
        self.last_walk: body_walk.Walk | None = None
        self.movement_policy = (
            movement_policy if movement_policy is not None else NATURAL_MOVEMENT
        )
        self.terrain_policy = (
            terrain_policy if terrain_policy is not None else WALK_TERRAIN
        )
        # building: arrive near the cell centre, clear of the target
        self.precise_stance = False
        self.stray_footholds: set[Pos] = set()  # blocks the planner placed to walk
        self.stray_breaks: dict[
            Pos, str
        ] = {}  # blocks it broke to walk -> original state
        self.edits_placed = self.edits_broken = (
            0  # planner edits, every placement counted
        )
        self.build_cells: dict[
            Pos, str
        ] = {}  # the template's non-air cells (see protect)
        # set per placement by build_runner: the one face the block hangs on
        self.required_support: Pos | None = None
        # set with it: the block state placed, whose half, axis or facing the click
        # decides (place_state); None for any click
        self.placing_state: str | None = None
        self.placing_scaffold: bool = False
        # in-game route, stance and block markers (mclab.markers); None: off
        self.markers = None
        self._obs: dict = {}
        self._inv: dict[str, int] = {}
        self._rows: list[dict] = []  # the per-slot rows behind _inv
        self._inv_at = -math.inf  # how fresh _inv is (_set_inventory)
        self._overlay: dict[Pos, tuple[str, int, list | None]] = {}
        self.log: list[dict] = []  # one row per op or goto, for the results folder
        self.places: PlaceGraph | None = None  # named waypoints (start_session)
        self.policies: list[dict] = []
        self.boxed_in = False  # the last walk's last plan found no move at all

    def policy_id(self) -> int:
        """Deduplicate large protected footprints across navigation records."""
        snapshot = self.policy_snapshot()
        if snapshot not in self.policies:
            self.policies.append(snapshot)
        return self.policies.index(snapshot)

    def policy_snapshot(self) -> dict:
        """Record the effective task permissions, separately from available ops."""
        return {
            "movement": asdict(self.movement_policy),
            "terrain": asdict(self.terrain_policy),
        }

    # --- observation -------------------------------------------------------
    def observe(self) -> dict:
        """Fetch one policy observation and ingest it into the map."""
        obs = policy_state(self.bridge)
        self.memory.ingest(obs)
        # A cell the sensor sampled after our own edit is the truth: a door we
        # placed closed and the motor then walked through stayed "closed" in the
        # overlay for 200 ticks, so the final door repair saw nothing to fix (run
        # 20261112T032720895516Z, door [-19, 65, 58] opened at tick 3402).
        for pos, (_, at, _boxes) in list(self._overlay.items()):
            sensed_at = self.memory.live_observed_tick(pos)
            if sensed_at is not None and sensed_at > at:
                del self._overlay[pos]
        self._obs = obs
        self._set_inventory(obs.get("body", {}).get("inventory"), obs.get("tick"))
        return obs

    def _set_inventory(self, stacks, tick=None, *, op=False) -> None:
        """Keep the newest inventory. Snapshots (/state, /policy) are published at
        the end of the tick they are stamped with, but the body runs ops at the
        start of the next one, before the server bumps its count, so an op stamped
        T happened after the snapshot stamped T: an op ranks half a tick later.
        Run 20261122T142224546926Z replanned from the snapshot stamped with its craft's own
        tick and crafted planks again from logs it had used up. Unstamped stacks
        (offline fakes) always apply."""
        if stacks is None:
            return
        if tick is not None:
            at = float(tick) + (0.5 if op else 0.0)
            if at < self._inv_at:
                return
            self._inv_at = at
        inv: dict[str, int] = {}
        for stack in stacks:
            inv[stack["item"]] = inv.get(stack["item"], 0) + stack["count"]
        self._inv, self._rows = inv, list(stacks)

    def free_slots(self) -> int:
        """Empty main-inventory slots (0..35; armour and offhand excluded). The mod
        sends only the non-empty slots."""
        return MAIN_SLOTS - len(
            {r["slot"] for r in self._rows if 0 <= r["slot"] < MAIN_SLOTS}
        )

    def can_hold(self, item: str, items: dict | None = None) -> bool:
        """A free slot, or a held stack of ``item`` below its max size (``items``:
        the knowledge pack's item table, 64 where unknown)."""
        if self.free_slots():
            return True
        top = item_stack(items or {}, item)
        return any(
            r["item"] == item and r["count"] < top and 0 <= r["slot"] < MAIN_SLOTS
            for r in self._rows
        )

    def _tick(self) -> int:
        return int(self._obs.get("tick", 0))

    def position(self) -> Pos:
        pos = self._obs["body"].get("position")
        if pos is None:
            raise BodyDied("observation has no position: the body is dead")
        x, y, z = pos
        return (math.floor(x), math.floor(y + 1e-6), math.floor(z))

    def _state_body(self) -> dict | None:
        """The body block of the bridge's small /state: it carries the held inventory,
        food and health already, so the gather loop's many reads of them need no
        /policy round trip (run 20261116T181120247153Z: ~1 s each, 12-75 s standstills).
        None when the bridge has no /state or it holds no body."""
        state = getattr(self.bridge, "state", None)
        return (state().get("body") or None) if state is not None else None

    def episode_ended(self) -> bool:
        """True once the lab episode under the body is over (its tick limit hit):
        every plan after it is cancelled, so the body can only stand still."""
        state = getattr(self.bridge, "state", None)
        return state is not None and state().get("state") == "episode_terminal"

    def inventory(self) -> dict[str, int]:
        """Fresh from the body: an op result's inventory predates the pickup of its
        own drop, so a stale count made each replan ask for more stone (run
        20261102T042713034884Z: five stone passes, 102 cobblestone), unless that
        /state predates the last op (_set_inventory)."""
        state = getattr(self.bridge, "state", None)
        snap = state() if state is not None else {}
        body = snap.get("body") or None
        if body is None or body.get("inventory") is None:
            self.observe()
        else:
            self._set_inventory(body["inventory"], snap.get("tick"))
        return dict(self._inv)

    def food(self) -> int:
        body = self._state_body()
        if body is None or body.get("food") is None:
            body = self.observe()["body"]
        return int(body.get("food", 20))

    def health(self) -> float:
        body = self._state_body()
        if body is None or body.get("health") is None:
            body = self.observe()["body"]
        return float(body.get("health", 20.0))

    def held_food(self) -> int:
        foods = getattr(self, "foods", None) or {}
        return sum(n for i, n in self.inventory().items() if i in foods)

    def eat_when_needed(self) -> bool:
        """Eat the most filling held food when hungry (EAT_BELOW, as gathering
        does), or when hurt and the bar is too low to regenerate (REGEN_FOOD).
        `foods` ({item: facts}) is set by the job from the knowledge pack; without
        it the body does not know what is food."""
        foods = getattr(self, "foods", None) or {}
        food = self.food()
        if food > EAT_BELOW and (food >= REGEN_FOOD or self.health() >= 20):
            return False
        held = [i for i, n in self.inventory().items() if n > 0 and i in foods]
        if not held:
            return False
        best = max(held, key=lambda i: float(foods[i].get("nutrition", 0)))
        return self.eat(best).ok

    def entities(self) -> list[dict]:
        """From the small /state (it carries visible_entities); /policy only when it does not."""
        state = getattr(self.bridge, "state", None)
        found = state().get("visible_entities") if state is not None else None
        if found is None:
            found = self.observe().get("visible_entities")
        return list(found or ())

    def has_face(self, x: int, y: int, z: int) -> bool:
        """The cell has a collision box to click or stand on, by its real shape (modded
        blocks included): a flower, torch or carpet has none."""
        return _clickable(self._cells_now().get((x, y, z)))

    def world(self, x: int, y: int, z: int) -> str | None:
        over = self._overlay.get((x, y, z))
        if over is not None and self._tick() - over[1] <= OVERLAY_TICKS:
            return over[0]
        cell = self.memory.cells.get((x, y, z))
        if cell is None:
            return None
        return format_state(cell["block"], dict(cell.get("properties") or {}))

    def find_blocks(
        self,
        block: str,
        where: Callable[[Pos], bool] | None = None,
        within: list[tuple[Pos, float]] | None = None,
    ) -> list[Pos]:
        """Delivered cells holding ``block`` (no properties compared) that have a
        known open face: a block buried in stone cannot be reached without digging,
        and a gather loop that tried each one cost minutes. ``where`` narrows the
        cells before the face test, which is the slow part for a common block.
        ``within`` (centre, radius pairs) bounds the scan itself: see ``_scan``."""
        keep = set(self.terrain_policy.protected_positions)
        return [
            p
            for p in self._scan(block, within)
            if p not in keep and (where is None or where(p)) and self._open_face(p)
        ]

    def _open_face(self, pos: Pos) -> bool:
        cells = self.memory.cells
        x, y, z = pos
        for dx, dy, dz in FACES:
            cell = cells.get((x + dx, y + dy, z + dz))
            if (
                cell is not None
                and not cell.get("collision_boxes")
                # A wet face is not a way in: mining swamp-bottom dirt drowned the
                # body (run 20261110T011637401098Z, disconnected_or_dead).
                and cell.get("block") not in ("minecraft:water", "minecraft:lava")
            ):
                return True
        return False

    def _scan(
        self, block: str, within: list[tuple[Pos, float]] | None = None
    ) -> list[Pos]:
        """Cells holding ``block``. ``within`` keeps the scan to the 16-block sections
        touching a cube of that radius round one of the centres; cells of those
        sections just outside the cube still come back (the caller tests exactly).
        Listing every stone cell of a 2,040-section map took 0.6-1.1 s a call."""
        cells = self.memory.cells
        sections = getattr(cells, "sections", None)
        if sections is None:  # plain dict map
            return [p for p, c in cells.items() if c.get("block") == block]
        # Pathing-grid view: match palette ids, and scan only sections that hold one
        # (a per-cell walk of the whole map took minutes per call).
        ids = {i for i, s in enumerate(cells.states) if s and s.get("block") == block}
        boxes = [
            [(math.floor(c - r) >> 4, math.floor(c + r) >> 4) for c in centre]
            for centre, r in within or ()
        ]
        found: list[Pos] = []
        for key, section in list(sections.items()):
            sx, sy, sz = key
            if within is not None and not any(
                all(lo <= s <= hi for s, (lo, hi) in zip(key, box, strict=True))
                for box in boxes
            ):
                continue
            if ids.isdisjoint(set(section.states)):
                continue
            found.extend(
                (sx * 16 + (o >> 8), sy * 16 + ((o >> 4) & 15), sz * 16 + (o & 15))
                for o, sid in enumerate(section.states)
                if sid in ids
            )
        return found

    def wait_ticks(self, ticks: int) -> None:
        self.bridge.ticks(ticks)

    def settle(self, cells, max_ticks: int = SETTLE_TICKS) -> bool:
        """Wait until the sensed map shows every cell passable (just broken blocks reach
        ``memory.cells`` a few ticks late; planning before that routes over the
        surface instead). Live run 20261101T205857512430Z: 170 ticks per stair step."""
        for _ in range(0, max_ticks, SETTLE_STEP):
            self.observe()
            known = [self.memory.cells.get(tuple(c)) for c in cells]
            if all(c is not None and not c.get("collision_boxes") for c in known):
                return True
            self.wait_ticks(SETTLE_STEP)
        return False

    # --- ops ---------------------------------------------------------------
    def _await(self, op: str, payload: dict, timeout: float):
        sequence = payload["sequence"]
        kinds = {f"{op}_done", f"{op}_failed"} | REJECTIONS

        def find():
            for event in reversed(self.bridge.events):
                if (
                    event["type"] in kinds
                    and int(event["data"].get("request_sequence", -1)) == sequence
                ):
                    return event
            return None

        self.bridge.wait(lambda _state: find() is not None, timeout=timeout)
        return find()

    def sync_plug_keep(self) -> None:
        """Tell the body's water plug what the build still has to place, so it plugs
        with spare blocks only (sent when it changed). Run 20261121T180806599463Z
        plugged site-prep water with 21 of the house's cobblestone."""
        if not getattr(self, "build_cells", None):
            return
        keep = self.still_needed()
        if keep != getattr(self, "_plug_keep_sent", None):
            self.bridge.send("plug_keep", items=keep)
            self._plug_keep_sent = keep

    def op(
        self, name: str, /, **fields
    ) -> Result:  # positional-only: arena ops carry a ``name`` field
        if name in PLUG_KEEP_OPS:
            self.sync_plug_keep()
        payload = self.bridge.send(name, **fields)
        try:
            event = self._await(name, payload, OP_TIMEOUTS.get(name, OP_TIMEOUT_S))
        except TimeoutError:
            result = Result(False, "timeout")
        else:
            data = dict(event["data"])
            self._set_inventory(data.get("inventory"), event.get("tick"), op=True)
            if event["type"] == f"{name}_done":
                if name in {"place_block", "break_block", "use_block"}:
                    data["_event_tick"] = event.get("tick")
                result = Result(True, None, data)
            elif event["type"] == f"{name}_failed":
                result = Result(False, str(data.get("reason", "failed")), data)
            else:
                result = Result(False, f"rejected:{data.get('reason')}", data)
        self.log.append({"op": name, "ok": result.ok, "reason": result.reason})
        return result

    def _remember(
        self,
        pos: Pos,
        state: str | None,
        tick: int | None = None,
        boxes: list | None = None,
    ) -> None:
        """``boxes``: the cell's real collision boxes from the body's edit result."""
        if state:
            self._overlay[tuple(pos)] = (
                state,
                self._tick() if tick is None else int(tick),
                boxes,
            )

    def _mark(self, **aim) -> None:
        """Point the in-game markers (mclab.markers), when the session has them."""
        if self.markers is not None:
            self.markers.aim(**aim)

    def place_block(self, pos: Pos, state: str, item: str) -> Result:
        self._mark(target=pos)
        result = self.op("place_block", pos=list(pos), state=state, item=item)
        if result.ok:
            placed = result.data.get("placed")
            self._remember(
                pos,
                placed,
                result.data.get("_event_tick"),
                result.data.get("collision_boxes"),
            )
            kind = (placed or "").split("[")[0].removeprefix("minecraft:")
            if kind in RECORDED_BLOCKS:
                self._record(kind, pos)
        return result

    def _record(self, kind: str, pos: Pos) -> None:
        if self.places is not None:
            self.places.remember(kind, pos)

    def go_to(self, name: str) -> bool:
        """Walk to a named place of this world; False when the name is unknown.

        From the place the bot stands at (within START_NEAR), follow the place
        graph's walked connections when they reach the target, else go straight.
        Every stop actually reached records the connection it walked."""
        if self.places is None or (target := self.places.named(name)) is None:
            return False
        here = self.position()
        start = self.places.nearest(here)
        if start is not None and math.dist(start.position, here) > START_NEAR:
            start = None
        stops = [target]
        if start is not None and start.id != target.id:
            by_id = {p.id: p for p in self.places.listed()}
            path = self.places.route(start.id, target.id, verified_after_ns=0)
            stops = [by_id[i] for i in path[1:]] or stops
        for stop in stops:
            if not self.walk_far(stop.position):
                return False
            if start is not None and start.id != stop.id:
                self.places.put_connection(
                    Connection(
                        start.id,
                        stop.id,
                        "walk",
                        max(1.0, math.dist(start.position, stop.position)),
                        (),
                        "walked",
                        time.time_ns(),
                    )
                )
            start = stop
        return True

    def use_block(self, pos: Pos, item: str | None = None) -> Result:
        extra = {"item": item} if item else {}
        self._mark(target=pos)
        result = self.op("use_block", pos=list(pos), **extra)
        if result.ok:
            self._remember(
                pos,
                result.data.get("after"),
                result.data.get("_event_tick"),
                result.data.get("collision_boxes"),
            )
        return result

    def break_block(
        self, pos: Pos, tool: str | None = None, drops_optional: bool = False
    ) -> Result:
        extra: dict = {"tool": tool} if tool else {}
        if drops_optional:
            extra["drops_optional"] = True
        self._mark(target=pos)
        result = self.op("break_block", pos=list(pos), **extra)
        if result.ok:
            self._remember(pos, "minecraft:air", result.data.get("_event_tick"))
        elif (data := result.data or {}).get("plugged"):
            # fluid ran in and the leak-plug reflex refilled the cell with a block
            self._remember(
                pos,
                data["plugged"],
                data.get("_event_tick"),
                data.get("collision_boxes"),
            )
        return result

    def craft(self, recipe: str, times: int, table: Pos | None = None) -> Result:
        extra = {"table": list(table)} if table else {}
        return self.op("craft", recipe=recipe, times=times, **extra)

    def furnace(self, pos: Pos, action: str, **fields) -> Result:
        result = self.op("furnace", pos=list(pos), action=action, **fields)
        if result.ok:
            self._record("furnace", pos)
        return result

    def equip(self, item: str, slot: int | None = None) -> Result:
        if slot is None:
            return self.op("equip", item=item)
        return self.op("equip", item=item, slot=slot)

    def _axe(self) -> str | None:
        tiers = ("wooden", "golden", "stone", "copper", "iron", "diamond", "netherite")
        axes = [
            f"minecraft:{t}_axe" for t in tiers if self._inv.get(f"minecraft:{t}_axe")
        ]
        return axes[-1] if axes else None

    def attack_entity(self, entity: str, weapon: str | None = None) -> Result:
        extra = {"weapon": weapon} if weapon else {}
        return self.op("attack_entity", entity=entity, **extra)

    def fight(
        self,
        *,
        radius: int,
        floor: int,
        max_ticks: int,
        entity: str | None = None,
        weapon: str | None = None,
        anchor=None,
        leash: int | None = None,
        tactic: dict | None = None,
        allow_player: bool = False,
    ) -> Result:
        """The body's fight motor (BODY_ACTION_OPS ``fight``): hostiles within
        ``radius`` until none is left, health is at ``floor``, a creeper comes close
        or ``max_ticks`` pass. ``anchor`` and ``leash`` keep it beside an ally;
        ``tactic`` (``companion_combat.Tactic.wire``) says how to fight.
        ``allow_player``: ``entity`` may be a player (an owner-commanded attack
        only; the mod refuses a player target otherwise)."""
        fields = {
            "entity": entity,
            "weapon": weapon,
            "anchor": list(anchor) if anchor is not None else None,
            "leash": leash,
            "tactic": tactic,
            "allow_player": True if allow_player else None,
        }
        extra = {k: v for k, v in fields.items() if v is not None}
        return self.op(
            "fight", radius=radius, floor=floor, max_ticks=max_ticks, **extra
        )

    def escape(self, *, radius: int, clear: int, max_ticks: int) -> Result:
        """The body's escape motor (BODY_ACTION_OPS ``escape``): sprint-jump away
        from every hostile within ``radius`` (new ones too) until none is within
        ``clear``; fails ``cornered`` when no safe heading is left."""
        return self.op("escape", radius=radius, clear=clear, max_ticks=max_ticks)

    def trial(self, **spec) -> Result:
        """Operator combat trials only (BODY_ACTION_OPS ``trial``): clear the area and
        the inventory, give, heal, set the time, summon. Never an intent or a tool."""
        return self.op("trial", **spec)

    # --- arena runtime (docs/ARENA_RUNTIME.md; ops of com.vulpine.mcb.arena) ---
    def arena_build(
        self,
        plan: dict,
        origin,
        *,
        name: str | None = None,
        dimension: str | None = None,
    ) -> Result:
        """Register and place an arena plan with its min corner at ``origin``. The ack
        (``state`` building) comes at once; the job then ends with an ``arena_built``
        event (``arena_build_aborted`` when it cannot finish)."""
        extra = {
            k: v for k, v in (("name", name), ("dimension", dimension)) if v is not None
        }
        return self.op("arena_build", plan=plan, origin=list(origin), **extra)

    def arena_remove(self, name: str, *, restore: bool = False) -> Result:
        """Unregister an arena; ``restore`` first sets its whole box to air."""
        return self.op("arena_remove", name=name, restore=restore)

    def arena_list(self) -> Result:
        return self.op("arena_list")

    def arena_status(self, name: str) -> Result:
        """State, build progress, and the match (wave, live wave mobs, participants)."""
        return self.op("arena_status", name=name)

    def arena_start(
        self, name: str, mode: str, *, waves=None, participants=None, teams=None
    ) -> Result:
        """Start a ``waves`` or ``teams`` match; ``participants`` default to everyone inside."""
        fields = {"waves": waves, "participants": participants, "teams": teams}
        given = {k: v for k, v in fields.items() if v is not None}
        return self.op("arena_start", name=name, mode=mode, **given)

    def arena_stop(self, name: str) -> Result:
        """End the match and discard every wave mob."""
        return self.op("arena_stop", name=name)

    def wear(self) -> Result:
        """Put on the best armor carried in each slot and a shield in the off hand
        (BODY_ACTION_OPS ``wear``); data: ``put_on``, ``worn`` by slot, ``armor``."""
        return self.op("wear")

    def rows(self) -> list[dict]:
        """The inventory rows last seen (slot, item, count): 36-39 armor, 40 the
        off hand."""
        return list(self._rows)

    def use_entity(self, entity: str, item: str | None = None) -> Result:
        extra = {"item": item} if item else {}
        return self.op("use_entity", entity=entity, **extra)

    def eat(self, item: str | None = None) -> Result:
        return self.op("eat", **({"item": item} if item else {}))

    def drink(self, potion: str) -> Result:
        """Drink the first held potion of that id (BODY_ACTION_OPS ``drink``)."""
        return self.op("drink", potion=potion)

    def throw_potion(
        self, potion: str, at, *, item: str = "minecraft:splash_potion"
    ) -> Result:
        """Throw a splash (or lingering) potion of that id (BODY_ACTION_OPS
        ``throw_potion``); ``at``: "self" (at its feet), ``{"entity": uuid}`` or
        ``{"position": [x, y, z]}``. The body aims the arc."""
        return self.op("throw_potion", potion=potion, item=item, at=at)

    def consume(self, use) -> Result:
        """Carry out a ``companion_consumables.Use``."""
        fields = use.fields()
        if use.op == "eat":
            return self.eat(fields["item"])
        if use.op == "drink":
            return self.drink(fields["potion"])
        return self.throw_potion(fields["potion"], fields["at"], item=fields["item"])

    def container(self, pos: Pos, action: str, items: list[dict] | None = None):
        extra = {"items": items} if items is not None else {}
        result = self.op("container", pos=list(pos), action=action, **extra)
        if result.ok:
            self._record("container", pos)
        return result

    # --- walking helpers ---------------------------------------------------
    def temporary_items(
        self, scaffolding: bool = True, prop: bool = False
    ) -> list[str]:
        """Held blocks the body may put down to climb or bridge and take back, best
        first (mclab.temporary_blocks): scaffolding, dirt, cobblestone, then spare
        plain blocks that drop themselves. Spare means beyond what the build still
        has to place. Without a build job: the policy's own materials. ``prop``: a
        block to click against, taken back in the same placement, so scaffold_only
        does not apply (scaffolding over a rail does not place: run
        20261121T222050257793Z left two facing hoppers out)."""
        allowed = getattr(self, "temporary_ok", None)
        if allowed is None:
            items = list(self.terrain_policy.material_allowlist)
            held = self.inventory()
            return [i for i in items if held.get(i, 0) > 0]
        if getattr(self, "scaffold_only", False) and not prop:
            # A build that carries scaffolding climbs, bridges and steps on nothing
            # else: a place scaffolding cannot make is a rule to fix, not a dirt step
            # left behind (run 20261121T180806599463Z).
            held = self.inventory().get(SCAFFOLDING, 0) > 0
            return [SCAFFOLDING] if scaffolding and held else []
        items = temporary_order(self.inventory(), self.still_needed(), allowed)
        return items if scaffolding else [i for i in items if i != SCAFFOLDING]

    def still_needed(self) -> dict[str, int]:
        """Blocks the build has yet to place, by block id (for the plain cubes that
        can be temporaries, block id and item id are the same)."""
        need: dict[str, int] = {}
        for p, state in (getattr(self, "build_cells", None) or {}).items():
            block = parse_state(state)[0]
            if parse_state(self.world(*p) or "minecraft:air")[0] != block:
                need[block] = need.get(block, 0) + 1
        return need

    def _stand_y(self, x: int, y: int, z: int) -> int:
        cells = self._cells_now()

        def solid(cy: int) -> bool:
            cell = cells.get((x, cy, z))
            return bool(cell and cell.get("collision_boxes"))

        for dy in sorted(range(-STAND_SEARCH, STAND_SEARCH + 1), key=abs):
            if not standable(cells, (x, y + dy, z)):
                continue
            # More than a step up is a hill only if the column below is solid; an
            # air gap means an overhang. Run 20261117T011432772067Z: a site-prep
            # walk to the ground under leaves snapped 3 up onto the canopy, and two
            # plans burnt their 10000 nodes on a goal the body cannot climb to.
            # The same for one step up: the block stepped onto must rest on
            # something. Run 20261117T033515924527Z: a walk to the ground beside a
            # pond snapped onto a lone leaf over the water, 2 plans x 10000 nodes.
            if dy > 0 and not all(solid(cy) for cy in range(y - (dy == 1), y + dy)):
                continue
            return y + dy
        return y

    def _walk_beside_drop(self, pos: Pos, at) -> bool:
        """An item resting over an empty cell lies on a neighbour's edge: stand beside it
        at its height (pickup reaches a block past the body's box)."""
        x, y, z = pos
        here = self.position()
        spots = []
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if dx or dz:
                    sy = self._stand_y(x + dx, y, z + dz)
                    if abs(sy - y) <= 1 and sy - here[1] <= DROP_RISE:
                        spots.append((x + dx, sy, z + dz))

        def gap(c):
            return math.hypot(c[0] + 0.5 - at[0], c[2] + 0.5 - at[2])

        for spot in sorted(spots, key=gap):
            if self.walk_to(spot, 0.8):
                return True
        return False

    def collect_drops(self, near: Collection[Pos], radius: float = DROP_RADIUS) -> None:
        """Wait for what fell (a scaffolding tower drops block by block), then walk onto
        the dropped items within ``radius`` of the cells ``near``."""
        centres = [(x + 0.5, y + 0.5, z + 0.5) for x, y, z in near]
        skipped: set = set()
        # Items are remembered once seen, across calls: from the bottom of a pit a stack on its
        # steps is out of sight (scaffold course 20261118T013316689139Z left 3 there), and from
        # its steps the pit floor is (20261118T014026041814Z left 4). One no longer seen where
        # the body stands was picked up or is gone.
        known: dict = getattr(self, "_known_drops", None)
        if known is None:
            known = self._known_drops = {}

        def sight() -> dict:
            found = {
                e["uuid"]: e
                for e in self.entities()
                if e.get("item")
                and e.get("uuid")
                and any(math.dist(e["position"], c) <= radius for c in centres)
            }
            known.update(found)
            return found

        # Wait only for items that are there: none in range, none to wait for; otherwise
        # look every few ticks and go as soon as they rest (or were picked up). A blind
        # 40-tick wait per break was 62 s of a house build (run 20261119T133618892664Z).
        seen = sight()
        waited = 0
        while seen and waited < DROP_WAIT_TICKS:
            before = {u: e["position"][1] for u, e in seen.items()}
            self.wait_ticks(DROP_POLL_TICKS)
            waited += DROP_POLL_TICKS
            seen = sight()
            if all(
                abs(before.get(u, math.inf) - e["position"][1]) < 0.01
                for u, e in seen.items()
            ):
                break  # every item in view rests (an empty view: all picked up)
        if waited and (record := getattr(self.bridge, "record", None)) is not None:
            # The wait leaves no event of its own; idle_gaps.py counts this note as work.
            record("gather_note", {"gather": "drop_wait", "ticks": waited})
        last_y: dict = {}
        view = seen

        def resting(e) -> bool:
            before = last_y.get(e["uuid"])
            return before is not None and abs(before - e["position"][1]) < 0.01

        for _ in range(MAX_PICKUPS):
            here = self.position()
            for u, e in known.items():
                last_y[u] = e["position"][1]
            # the first look is the last one the wait took
            seen, view = (view if view is not None else sight()), None
            for uuid in [u for u, e in known.items() if u not in seen]:
                if math.dist(known[uuid]["position"], here) <= 2.0:
                    del known[uuid]
            drops = [
                e
                for u, e in known.items()
                if u not in skipped
                and e["position"][1] - here[1] <= DROP_RISE
                and any(math.dist(e["position"], c) <= radius for c in centres)
            ]
            if not drops:
                return
            e = min(drops, key=lambda e: math.dist(e["position"], here))
            x, y, z = (math.floor(v) for v in e["position"])
            reached = self.walk_to_drop((x, y, z), 0.8)
            if reached is None and e["uuid"] in seen and resting(e):
                # Not falling: it rests on the edge of a neighbour's block, over an empty cell
                # (scaffold course 20261118T015734978753Z waited on one at a pit rim all leg).
                reached = self._walk_beside_drop((x, y, z), e["position"])
            if not reached and e["uuid"] not in seen:
                # Remembered, not in view, and not walkable to as remembered: it merged into
                # another stack or was last seen mid-fall. Waiting on it spent every pickup of
                # each round (scaffold course 20261118T014508840305Z: 47 of 64 collected).
                del known[e["uuid"]]
            elif reached is None:  # still falling: look again shortly
                self.wait_ticks(5)
            elif not reached:
                skipped.add(e["uuid"])

    def find_all(
        self, block: str, within: list[tuple[Pos, float]] | None = None
    ) -> list[Pos]:
        """Delivered cells holding ``block``, buried ones included."""
        return self._scan(block, within)

    def _cells_now(self):
        """The sensed map plus this body's own recent edits (the overlay): a wall
        placed a moment ago is not sensed yet, and the sight check must not look
        through it (run 20261102T221946087817Z)."""
        tick = self._tick()
        recent = {}
        for pos, (state, at, boxes) in self._overlay.items():
            if tick - at > OVERLAY_TICKS:
                continue
            block = parse_state(state)[0]
            if boxes is None:
                # Old body or fake: the sensed cell already holding this block has the
                # real shape; else a full cube (a placed trapdoor or torch is not one).
                sensed = self.memory.cells.get(pos)
                if sensed is not None and sensed.get("block") == block:
                    boxes = sensed.get("collision_boxes")
            if boxes is None:
                boxes = [] if block in AIR_BLOCKS else [[0, 0, 0, 1, 1, 1]]
            recent[pos] = {
                "block": block,
                "fluid": "minecraft:empty",
                "collision_boxes": boxes,
            }
        # ponytail: a lookup view, never a copy. Copying the whole sensed map here was
        # 79% of build time, ~13 s per placed block (py-spy, run 20261110T024448883505Z)
        return ChainMap(recent, self.memory.cells) if recent else self.memory.cells

    def _placing(self, target: Pos) -> bool:
        """Building into a cell that takes a block (air, fluid, unknown or grass): the
        stance must show the server a support face. A flower is broken first, and its
        stance is a break's: while the flower counted as a cell to place into, it hid
        every face and site prep found no stance to break 16 tulips (run
        20261120T075123420431Z, stopped "blocked")."""
        return self.precise_stance and place_sight.takes_block(
            self._cells_now().get(target)
        )

    def _overlaps(self, target: Pos) -> bool:
        """Does the body's box (0.6 wide, 1.8 tall) intersect the cell `target`?"""
        x, y, z = self._obs["body"]["position"]
        tx, ty, tz = target
        half = BODY_HALF_WIDTH
        return (
            tx - half < x < tx + 1 + half
            and tz - half < z < tz + 1 + half
            and ty - BODY_HEIGHT < y < ty + 1
        )

    def sees_placement(
        self, target: Pos, eye=None, reach: float = place_sight.PLACE_REACH
    ) -> bool:
        """Would the server's place_block find a support face of ``target`` to click
        from ``eye`` (default: the body's real eye, as the server uses)? See
        place_sight; the server's answer stays final."""
        if eye is None:
            eye = place_sight.eye_of(self._obs["body"]["position"])
        return place_sight.clickable_from(self._cells_now(), eye, target, reach)

    def can_place_here(
        self, target: Pos, reach: float, required=None, state: str | None = None
    ) -> bool:
        """Would place_block put ``state`` (None: any block) into ``target`` from where
        the body stands, its real eye as the server uses (``places_from``)? Checked
        before an optimistic direct action."""
        if self._overlaps(target):
            return False
        return self._places_from_here(target, reach, required, state)

    def _places_from_here(
        self, target: Pos, reach: float, required, state: str | None = None
    ) -> bool:
        cells = self._cells_now()
        return places_from(
            cells,
            place_sight.eye_of(self._obs["body"]["position"]),
            self.position(),
            target,
            reach,
            required,
            scaffold=self.placing_scaffold,
            state=state,
        )

    # --- walking: one Java goto per walk (mclab.body_walk) --------------------
    # Routes, stances, edits on the way, doors and the stuck clocks are the body's
    # navigator's (mcb-core/nav); a walk here is a goal and a policy. What this body
    # may do on the way comes from its task policies (terrain_policy,
    # movement_policy) until those become walk policies themselves (plan S5).

    def goto_stance(
        self, target_pos: Pos, reach: float, avoid: Collection[Pos] = ()
    ) -> bool:
        """Stand where ``target_pos`` can be worked: placed into while building
        (``precise_stance`` and a cell that takes a block, as ``placing_state``),
        broken or used when it holds a block. The server's own reach and sight rules
        decide the spot, so ``reach`` only sizes the interim radius goal for a target
        that is neither (cells within it, :func:`body_walk.cells_around`)."""
        target = tuple(target_pos)
        self._mark(target=target)
        if not self._obs:
            self.observe()
        cell = self._cells_now().get(target)
        avoid = sorted({tuple(a) for a in avoid}, key=lambda a: math.dist(a, target))
        avoid = avoid[: body_walk.MAX_GOAL_CELLS]
        if self._placing(target) and self.placing_state:
            goal = jobs_client.reach(
                target, "place", state=self.placing_state, avoid=avoid
            )
        elif _holds_block(cell):
            goal = jobs_client.reach(target, "break", avoid=avoid)
        else:
            near = body_walk.cells_around(target, min(reach, STAND_RADIUS), avoid)
            goal = jobs_client.stand_on(*near)
        return self._walk(goal)

    def walk_to(self, pos: Pos, radius: float = 1.5) -> bool:
        """Stand within ``radius`` of ``pos``: the known standing height in that column
        nearest ``pos`` (``_stand_y``), and for a radius of a block or more one step
        either way (the cells, :func:`body_walk.cells_around`). A wide band would let
        the navigator pick any standable height in the column, such as the ground
        under a scaffold platform the caller named."""
        x, y, z = pos
        centre = (x, self._stand_y(x, y, z), z)
        band = 0 if radius < 1 else 1
        return self._walk(
            jobs_client.stand_on(*body_walk.cells_around(centre, radius, band=band))
        )

    def walk_far(self, goal: Pos, radius: float = 1.5) -> bool:
        """A walk of any length: the navigator plans to the edge of what it knows and
        on from there, so this is one walk."""
        return self.walk_to(goal, radius)

    def walk_to_drop(self, pos: Pos, radius: float = 0.8) -> bool | None:
        """Pickups must not turn a nearby falling item into a canopy-climbing goal.
        None: the item is still above its ground (falling); try again after a wait."""
        x, y, z = pos
        standing_y = self._stand_y(x, y, z)
        refused = None
        if y - standing_y > 2:
            refused = "falling"
        elif standing_y - self.position()[1] > DROP_RISE or standing_y - y > 2:
            refused = "out_of_reach"
        if refused is not None:
            if (record := getattr(self.bridge, "record", None)) is not None:
                record(
                    "gather_note",
                    {
                        "gather": "drop_" + refused,
                        "item_cell": list(pos),
                        "stand_y": standing_y,
                        "feet": self.position()[1],
                    },
                )
            return None if refused == "falling" else False
        return self.walk_to((x, standing_y, z), radius)

    def dig_to(self, feet: Pos) -> bool:
        """Stand at ``feet``, digging there if need be (the walk's breaking is always on)."""
        return self._walk(jobs_client.stand_on(feet))

    def pillar_to(
        self, feet: Pos, item: str, n: int, release: Pos | None = None
    ) -> bool:
        """Stand at ``feet`` spending at most ``n`` of ``item``: the build's tower of
        dirt, or, with ``release``, the template's own block put into that protected
        cell under a body the house closed round (build_runner ``_climb_out``). The
        rest of ``item`` is the walk's reserve, so the count is the cap."""
        protected, costly = self._guarded()
        if release is not None:
            protected = [p for p in protected if p != tuple(release)]
            costly = {p: v for p, v in costly.items() if p != tuple(release)}
        held = self.inventory().get(item, 0)
        policy = jobs_client.walk_policy(
            protected=protected,
            costly=costly,
            keep_shut=self._keep_shut(),
            reserve={item: max(0, held - n)},
        )
        return self._walk(jobs_client.stand_on(feet), policy)

    @contextmanager
    def no_opening_doors(self):
        """Doors and gates of the build stay as they are (their states are final)."""
        saved = self.terrain_policy
        self.terrain_policy = replace(saved, use_doors=False)
        try:
            yield
        finally:
            self.terrain_policy = saved

    @contextmanager
    def walk_wall(self, seconds: float):
        """Give up any walk after ``seconds``, policies untouched: a fight's walk
        toward its target ends soon enough that the next look can heal or strike."""
        saved = self.walk_wall_s
        self.walk_wall_s = seconds if saved is None else min(saved, seconds)
        try:
            yield
        finally:
            self.walk_wall_s = saved

    def _walk(self, goal: dict, policy: dict | None = None) -> bool:
        """One goto; what it did is kept for the build (stray footholds and breaks)."""
        if policy is None:
            policy = self._walk_policy()
        # The bridge keeps every event and observation and each reply wait rescans
        # them: after 835 blocks (run 20261110T075452397123Z, 18.6 GB) the scans ate
        # whole waits. events.jsonl has the full record; nothing here reads far back.
        for kept in (
            getattr(self.bridge, "events", None),
            getattr(self.bridge, "samples", None),
        ):
            if isinstance(kept, list) and len(kept) > 20_000:
                del kept[:-2_000]
        walked = body_walk.walk(self.bridge, goal, policy, wall=self.walk_wall_s)
        self.last_walk = walked
        self.boxed_in = walked.boxed_in
        placed, broken = walked.placed, walked.broken
        self.edits_placed += len(placed)
        self.edits_broken += len(broken)
        self.stray_footholds |= set(placed)
        for pos, state in broken.items():
            self.stray_breaks.setdefault(pos, state)
        self.observe()
        outcome = walked.outcome
        self.log.append(
            {
                "goto": goal,
                "ok": walked.ok,
                "why": walked.reason or "arrived",
                "detail": walked.detail,
                "ticks": outcome.get("ticks"),
                "plans": outcome.get("plans"),
                "placed": len(placed),
                "broken": len(broken),
                "policy_id": self.policy_id(),
            }
        )
        return walked.ok

    def _walk_policy(self) -> dict:
        """The one restriction a walk carries: what the task owns. The navigator takes
        the rest (breaking, placing, pillars, drops by health) from the body and the
        world (docs/BODY_ACTION_OPS.md ``goto``)."""
        protected, costly = self._guarded()
        return jobs_client.walk_policy(
            protected=protected,
            costly=costly,
            keep_shut=self._keep_shut(),
            reserve=self.still_needed(),
        )

    def _guarded(self) -> tuple[list[Pos], dict[Pos, float]]:
        """(protected, costly) cells for a walk. The template's air cells
        (``build_air``) may take footholds: the build adopts those and takes them
        back. Foliage in a protected cell is not the build's block, and site prep
        cuts it anyway (a protected leaf canopy sealed a 2-block walk, run
        20261117T035331768325Z); the build's own placed full cube that drops itself
        is breakable at BUILD_BREAK_COST and put back by the build (the upper floor
        of a closed house was unreachable without it, run 20261117T055944364786Z)."""
        cells = self._cells_now()
        built = getattr(self, "build_cells", None) or {}
        air = getattr(self, "build_air", None) or ()
        protected: list[Pos] = []
        costly: dict[Pos, float] = {}
        for p in self.terrain_policy.protected_positions:
            p = tuple(p)
            if p in air:
                continue
            cell = cells.get(p) or {}
            block = cell.get("block") or ""
            if "_leaves" in block:
                continue
            if (
                p in built
                and block == parse_state(built[p])[0]
                and _breakable_build_block(cell)
            ):
                costly[p] = BUILD_BREAK_COST
            else:
                protected.append(p)
        return protected, costly

    def _keep_shut(self) -> list[Pos]:
        """The build's doors and gates while their states are final (no_opening_doors)."""
        if self.terrain_policy.use_doors:
            return []
        return [
            p
            for p, state in (getattr(self, "build_cells", None) or {}).items()
            if parse_state(state)[0].endswith(OPENABLE)
        ]


# --- live session helpers (scripts) ---------------------------------------------


def open_bridge(folder, budget: int = 100000) -> RecordedBridge:
    bridge = RecordedBridge(folder / "events.sqlite3")
    bridge.budget = budget
    bridge.synchronize()
    return bridge


def _raise_interrupt(*_):
    raise KeyboardInterrupt


@contextmanager
def companion_world(seed: int | None):
    """Run in a fresh copy of natural seed `seed` (the lab `world` is flat), then
    restore the lab world and restart the server. None: keep the current world.
    Ctrl+C, SIGTERM and Ctrl+Break unwind through the restore; a hard kill leaves a
    properties backup that the next natural_world restores."""
    if seed is None:
        yield
        return
    import signal
    import threading

    from mclab import natural

    saved = {}
    if threading.current_thread() is threading.main_thread():
        for name in ("SIGTERM", "SIGBREAK"):
            if (number := getattr(signal, name, None)) is not None:
                saved[number] = signal.signal(number, _raise_interrupt)
    global _restored_world
    try:
        with natural.natural_world(seed):
            natural._restore(seed)  # fresh snapshot copy, server started
            _restored_world = True
            yield
    finally:
        _restored_world = False
        try:
            natural._start()
        finally:
            for number, handler in saved.items():
                signal.signal(number, handler)


def _level_dir():
    for line in (SERVER / "server.properties").read_text().splitlines():
        if line.startswith("level-name="):
            return SERVER / line.split("=", 1)[1].strip()
    return SERVER / "world"


def session_archive(
    folder,
    awareness,
    episode_id,
    world_memory=None,
    memory_policy=None,
    memory_root=None,
):
    """Per-world archive that outlives the session, or a per-run one.

    ``memory_root``: the folder the world's archive lives in (default
    ``WORLD_MEMORY``). Companions sharing a server each get their own, so one bot's
    remembered cells and places are never another's.

    None: world memory only in a kept world. A companion_world(seed) copy is
    restored fresh every run, so remembering it would make a run depend on the
    runs before it. Arena/course runs (natural.py) never come here.
    """
    memory_policy = memory_policy or MemoryPolicy()
    if not isinstance(memory_policy, MemoryPolicy):
        raise ValueError("Invalid memory policy")
    if world_memory is None:
        world_memory = not _restored_world
    else:
        # A copied seed world is isolated even if a caller requests persistence.
        world_memory = bool(world_memory) and not _restored_world
    world_memory = world_memory and memory_policy.memory_mode == "persistent"
    level = _level_dir()
    if world_memory:
        archive = world_archive(level, awareness, memory_root or WORLD_MEMORY)
        if archive is not None:
            return archive
        logging.getLogger(__name__).warning(
            "world memory off: no seed in %s/level.dat; using a per-run archive",
            level,
        )
    return MapArchive(
        folder / "map.sqlite3",
        MapIdentity(str(level.resolve()), episode_id, "minecraft:overworld", awareness),
    )


def await_sampled_stream(bridge, timeout: float = 60.0) -> dict:
    """Wait on /state (never /policy) until the stream runs and the sensor has
    sampled: before that the terrain batch is an empty placeholder (tick -100).
    Shared by start_session (lab episode) and the companion host's own spawn."""
    deadline = time.monotonic() + timeout
    while True:
        state = bridge.http("/state")
        sampled = state.get("awareness", {}).get("coverage", {}).get("sample_tick")
        if state["state"] == "running" and isinstance(sampled, int) and sampled >= 0:
            return state
        if time.monotonic() > deadline:
            raise RuntimeError("Policy stream did not reach a sampled running state")
        time.sleep(0.05)


def start_session(
    bridge,
    folder,
    start,
    *,
    awareness: Awareness | None = None,
    dig: bool = False,
    movement_policy: MovementPolicy | None = None,
    terrain_policy: TerrainPolicy | None = None,
    world_memory: bool | None = None,
    memory_policy: MemoryPolicy | None = None,
    markers=None,
):
    """Begin the long ``natural_start`` episode that keeps /policy and the follower
    open, and return ``(CompanionBody, SpatialMemory)``. Needs an idle lab.
    ``dig`` selects edit permissions; explicit movement/terrain policies override
    the defaults, without changing the available action methods.
    ``world_memory``: see session_archive (default: on in a kept world).
    ``memory_policy`` controls retention, history visibility and memory budgets.
    ``markers``: a switch (callable -> bool, e.g. markers.file_switch) for the
    in-game route, stance and block markers; None: never shown."""
    # sections-v1 terrain needs the "sections" preset; same profile as natural runs.
    awareness = awareness or Awareness.from_payload(
        read_json(ROOT / "config/stepc/awareness-sections-64.json")
    )
    memory_policy = memory_policy or MemoryPolicy()
    if not isinstance(memory_policy, MemoryPolicy):
        raise ValueError("Invalid memory policy")
    _new_identity(bridge, "companion")
    bridge.policy_memory = None
    # Opened before the body exists: creating the file costs about a second of disk
    # syncs, which the bot used to spend standing at spawn (1.75 s in run
    # 20261112T043759535110Z). Same db for places: per-world when world memory is
    # on, else per-run. Home is the requested feet cell (the mod spawns the body
    # there; the standable check below verifies the observed one).
    memory = SpatialMemory(
        session_archive(
            folder, awareness, bridge.episode_id, world_memory, memory_policy
        ),
        bridge.episode_id,
        policy=memory_policy,
    )
    places = PlaceGraph(memory.archive)
    if places.named("home") is None:
        places.add("home", tuple(start), kind="home", provenance="spawn")
    try:
        request = bridge.send(
            "natural_start",
            subject="carpet_body",
            player="",
            start=list(start),
            goal=[start[0] + 4000, start[1], start[2]],
            yaw=0,
            goal_radius=3,
            tick_limit=COMPANION_TICK_LIMIT,
            mobs=False,
            stall_ticks=0,
            awareness=awareness.payload(),
            terrain_encoding="sections-v1",
        )
        bridge.acknowledge(request, "natural_accepted", timeout=10)
        await_sampled_stream(bridge)
    except BaseException:
        memory.close()
        raise
    body = CompanionBody(
        bridge,
        memory,
        movement_policy=movement_policy,
        terrain_policy=terrain_policy
        if terrain_policy is not None
        else (DIG_TERRAIN if dig else WALK_TERRAIN),
    )
    body.observe()
    if not standable(memory.cells, body.position()):
        # live run 20261102T135116924480Z started inside a grass block: every route
        # search expanded nothing, and the bot cut logs whose drops it never reached
        end_session(bridge, memory)
        raise RuntimeError(f"start {list(start)} is not a standable feet cell")
    body.places = places
    if markers is not None:
        body.markers = Markers(bridge, markers)
        body.markers.aim()  # shown from the start when switched on
    return body, memory


END_REPLY_S = 20.0  # a despawn is answered within a few server ticks


def end_session(bridge, memory) -> None:
    # Stop the body first: the archive flush can take seconds and the bot must not
    # stand in the world waiting for it (r5 run 20261112T041306068037Z, 16.5 s).
    started = time.perf_counter()
    despawns = bool(bridge.body_name)  # natural_stop despawns a body it spawned
    request = bridge.send("natural_stop")  # a stop, then the despawn after it
    try:
        bridge.acknowledge(request, "received")
        # `despawned` ends the run's active interval in its log (the battery's
        # standstill check); closing the bridge on `received` could lose it
        # (battery natural-ops 20261130T130325133723Z, UNSURE).
        if despawns:
            bridge.wait(
                lambda _state: any(
                    e["type"] == "despawned"
                    and int(e["data"].get("request_sequence", -1)) > request["sequence"]
                    for e in bridge.events
                ),
                timeout=END_REPLY_S,
                heartbeat=False,
            )
    finally:
        stopped = time.perf_counter()
        memory.close()
    print(
        f"end_session: stop acknowledged {stopped - started:.2f}s, "
        f"memory.close {time.perf_counter() - stopped:.2f}s"
    )
