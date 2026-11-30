"""Topic reach: stance, reach and placement-sight goldens (place_state, place_sight,
interaction_goal, collision_geometry.standable, companion_body stance/bridge/prop logic,
gather_runner free_spot). Throwaway generator; the outputs under mcb-core/golden/reach are what matters.

Worlds are lists of [x,y,z,state]; the generator defines one collision table (collision_of) and
cell_of(state), the single place that builds the Python cell dict for a state string.
"""

from __future__ import annotations

import dataclasses
import json
import time
import types

import common as c
from common import rng, write

import test_companion_body as tcb

from mclab import build_plan as bp
from mclab import companion_body as cb
from mclab import interaction_goal as ig
from mclab import place_sight as ps
from mclab import place_state as pst
from mclab import collision_geometry as cg
from mclab.gather_runner import _Exec

SEED = "reach-v1"
M = "minecraft:"
FACINGS = ("north", "south", "east", "west")
FACES = ("up", "down", "north", "south", "east", "west")
NEIGH = ((0, -1, 0), (0, 1, 0), (0, 0, -1), (0, 0, 1), (-1, 0, 0), (1, 0, 0))
T0 = time.time()


# ---------------------------------------------------------------- states, shapes, cells


def st(name, **props):
    s = M + name
    if props:
        s += "[" + ",".join(f"{k}={props[k]}" for k in sorted(props)) + "]"
    return s


def canon(state):
    name, props = pst.parse(state)
    if not props:
        return name
    return name + "[" + ",".join(f"{k}={props[k]}" for k in sorted(props)) + "]"


AIR = st("air")
STONE = st("stone")
DIRT = st("dirt")
PLANKS = st("oak_planks")
BIRCH = st("birch_planks")
GLASS = st("glass")
WATER = st("water", level="0")
LAVA = st("lava", level="0")
GRASS = st("short_grass")
TORCH = st("torch")
CHEST = st("chest", facing="north", type="single", waterlogged="false")
SLAB_B = st("oak_slab", type="bottom", waterlogged="false")
SLAB_T = st("oak_slab", type="top", waterlogged="false")
SLAB_D = st("oak_slab", type="double", waterlogged="false")
FENCE = st("oak_fence", east="false", north="false", south="false", waterlogged="false", west="false")
PANE = st("glass_pane", east="false", north="false", south="false", waterlogged="false", west="false")
HOPPER_W = st("hopper", enabled="true", facing="west")
SCAFF0 = st("scaffolding", bottom="false", distance="0", waterlogged="false")  # sensed collision: none
SCAFF1 = st("scaffolding", bottom="false", distance="1", waterlogged="false")  # sensed collision: the top plate
SCAFF_HANG = st("scaffolding", bottom="true", distance="0", waterlogged="false")
CHAIN_Y = st("iron_chain", axis="y", waterlogged="false")


def stairs(facing, half, wood="oak"):
    return st(wood + "_stairs", facing=facing, half=half, shape="straight", waterlogged="false")


def trap(facing, half, open_="false", wood="oak"):
    return st(wood + "_trapdoor", facing=facing, half=half, open=open_, powered="false", waterlogged="false")


def door(facing, half, open_="false", hinge="left", wood="oak"):
    return st(wood + "_door", facing=facing, half=half, hinge=hinge, open=open_, powered="false")


def log(axis, wood="oak"):
    return st(wood + "_log", axis=axis)


def hopper(facing):
    return st("hopper", enabled="true", facing=facing)


def box(*a):
    return [float(v) for v in a]


CW = {"north": "east", "east": "south", "south": "west", "west": "north"}
CCW = {v: k for k, v in CW.items()}
_LEAF = {  # a door (or open trapdoor) leaf on the side the facing names, as vanilla's shapes
    "north": box(0, 0, 0.8125, 1, 1, 1),
    "south": box(0, 0, 0, 1, 1, 0.1875),
    "east": box(0, 0, 0, 0.1875, 1, 1),
    "west": box(0.8125, 0, 0, 1, 1, 1),
}
NO_COLLISION = {
    "air", "cave_air", "void_air", "water", "lava", "short_grass", "tall_grass", "fern", "large_fern",
    "dead_bush", "torch", "wall_torch", "poppy", "orange_tulip", "vine", "seagrass", "tall_seagrass",
    "kelp", "kelp_plant", "bubble_column", "light",
    "barrier",  # as tests/test_place_sight.py's barrier: a block with no collision, hence no face
}


def collision_of(state):
    """The collision boxes the generator assigns to a state (generator-defined, not a vanilla dump)."""
    name, props = pst.parse(state)
    n = name.removeprefix(M)
    if n in NO_COLLISION:
        return []
    if n == "scaffolding":
        return [] if props.get("distance", "0") == "0" else [box(0, 0.875, 0, 1, 1, 1)]
    if n == "snow":
        layers = int(props.get("layers", "1"))
        if layers == 1:
            return []
        return [box(0, 0, 0, 1, 1.0 if layers == 8 else (layers - 1) / 8, 1)]
    if n.endswith("_slab"):
        t = props.get("type", "bottom")
        if t == "double":
            return [box(0, 0, 0, 1, 1, 1)]
        return [box(0, 0, 0, 1, 0.5, 1) if t == "bottom" else box(0, 0.5, 0, 1, 1, 1)]
    if n.endswith("_stairs"):
        f, half = props.get("facing", "north"), props.get("half", "bottom")
        y0, y1 = (0.5, 1.0) if half == "bottom" else (0.0, 0.5)
        base = box(0, 0, 0, 1, 0.5, 1) if half == "bottom" else box(0, 0.5, 0, 1, 1, 1)
        side = {
            "north": box(0, y0, 0, 1, y1, 0.5),
            "south": box(0, y0, 0.5, 1, y1, 1),
            "east": box(0.5, y0, 0, 1, y1, 1),
            "west": box(0, y0, 0, 0.5, y1, 1),
        }[f]
        return [base, side]
    if n.endswith("_trapdoor"):
        if props.get("open") == "true":
            return [list(_LEAF[props.get("facing", "north")])]
        return [box(0, 0, 0, 1, 0.1875, 1) if props.get("half") == "bottom" else box(0, 0.8125, 0, 1, 1, 1)]
    if n.endswith("_door"):
        f = props.get("facing", "north")
        if props.get("open") == "true":
            f = CW[f] if props.get("hinge") == "left" else CCW[f]
        return [list(_LEAF[f])]
    if n.endswith("_fence_gate"):
        if props.get("open") == "true":
            return []
        return [box(0, 0, 0.375, 1, 1.5, 0.625) if props.get("facing") in ("north", "south") else box(0.375, 0, 0, 0.625, 1.5, 1)]
    if n.endswith("_fence"):
        return [box(0.375, 0, 0.375, 0.625, 1.5, 0.625)]
    if n.endswith("glass_pane"):
        return [box(0.4375, 0, 0.4375, 0.5625, 1, 0.5625)]
    if n in ("chest", "trapped_chest", "ender_chest"):
        return [box(0.0625, 0, 0.0625, 0.9375, 0.875, 0.9375)]
    if n == "hopper":
        return [box(0, 0.625, 0, 1, 1, 1), box(0.25, 0.25, 0.25, 0.75, 0.625, 0.75)]
    if n.endswith("chain"):
        a = props.get("axis", "y")
        return [
            {
                "y": box(0.40625, 0, 0.40625, 0.59375, 1, 0.59375),
                "x": box(0, 0.40625, 0.40625, 1, 0.59375, 0.59375),
                "z": box(0.40625, 0.40625, 0, 0.59375, 0.59375, 1),
            }[a]
        ]
    if n.endswith("_carpet"):
        return [box(0, 0, 0, 1, 0.0625, 1)]
    if n == "lily_pad":
        return [box(0.0625, 0, 0.0625, 0.9375, 0.09375, 0.9375)]
    return [box(0, 0, 0, 1, 1, 1)]


def fluid_of(name, props):
    n = name.removeprefix(M)
    if n in ("water", "lava"):
        return name if props.get("level") in (None, "0") else M + "flowing_" + n
    if n in ("bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"):
        return M + "water"
    if props.get("waterlogged") == "true":
        return M + "water"
    return M + "empty"


def cell_of(state):
    """The Python cell dict for a canonical state string (None: unknown)."""
    if state is None:
        return None
    assert canon(state) == state, state
    name, props = pst.parse(state)
    return {
        "block": name,
        "properties": dict(props),
        "state": state,
        "fluid": fluid_of(name, props),
        "collision_boxes": [list(b) for b in collision_of(state)],
    }


def shapes_for(states):
    col, out = {}, {}
    for s in sorted({s for s in states if s}):
        cell = cell_of(s)
        col[s] = cell["collision_boxes"]
        out[s] = [[float(v) for v in b] for b in ps.outline(cell)]
    return {"collision": col, "outline": out}


class Worlds:
    """The worlds of one file: id -> sorted [x,y,z,state] (unknown cells are not listed)."""

    def __init__(self):
        self.table, self.py, self.states, self._ids = {}, {}, set(), {}

    def add(self, cells):
        items = sorted((tuple(p), s) for p, s in cells.items() if s is not None)
        key = json.dumps(items)
        if key in self._ids:
            return self._ids[key]
        wid = f"w{len(self.table):03d}"
        self._ids[key] = wid
        self.table[wid] = [[*p, s] for p, s in items]
        self.py[wid] = {p: cell_of(s) for p, s in items}
        self.states.update(s for _, s in items)
        return wid

    def fresh(self, wid):
        return dict(self.py[wid])


def pos3(p):
    return [int(p[0]), int(p[1]), int(p[2])]


def fl3(p):
    return [float(p[0]), float(p[1]), float(p[2])]


def finish(name, function, cases, w=None, **extra):
    obj = {"function": function, **extra}
    if w is not None:
        obj["shapes"] = shapes_for(w.states)
        obj["worlds"] = w.table
    obj["cases"] = cases
    path = write("reach", name, obj, depth=2)
    err = sum(1 for k in cases if "error" in k)
    print(f"{name}: {path.name} {path.stat().st_size} bytes, {len(cases)} cases, {err} errors, {time.time() - T0:.0f}s", flush=True)


def attempt(fn):
    try:
        return {"result": fn()}
    except Exception as e:  # noqa: BLE001 - recorded
        return {"error": type(e).__name__}


def to_required(req):
    """null | [x,y,z] (one cell) | [[x,y,z],...] (several, as a set)."""
    if req is None:
        return None
    if len(req) == 3 and isinstance(req[0], int):
        return tuple(req)
    return {tuple(p) for p in req}


def req_json(req):
    if req is None:
        return None
    if len(req) == 3 and isinstance(req[0], int):
        return pos3(req)
    return [pos3(p) for p in sorted(tuple(p) for p in req)]


# ---------------------------------------------------------------- palettes

PALETTE_STAIRS = lambda r: stairs(r.choice(FACINGS), r.choice(("bottom", "top")))  # noqa: E731
PALETTE_TRAP = lambda r: trap(r.choice(FACINGS), r.choice(("bottom", "top")), r.choice(("false", "true")))  # noqa: E731
PALETTE = [
    (52, lambda r: AIR),
    (7, lambda r: STONE),
    (5, lambda r: DIRT),
    (3, lambda r: SLAB_T),
    (3, lambda r: SLAB_B),
    (4, PALETTE_STAIRS),
    (2, lambda r: CHEST),
    (4, lambda r: GRASS),
    (3, lambda r: WATER),
    (2, lambda r: SCAFF_HANG),
    (2, lambda r: SCAFF0),
    (2, lambda r: TORCH),
    (3, lambda r: FENCE),
    (3, PALETTE_TRAP),
    (3, lambda r: GLASS),
]
_TOTAL = sum(wt for wt, _ in PALETTE)


def pick(r):
    x = r.random() * _TOTAL
    for wt, mk in PALETTE:
        x -= wt
        if x < 0:
            return mk(r)
    return AIR


SOLIDS = (STONE, DIRT, SLAB_B, SLAB_T, CHEST, GLASS, PLANKS, FENCE)


def place_states(r):
    """A state to place from: None for 30%, else one of the click-sensitive ones."""
    if r.random() < 0.3:
        return None
    return r.choice(
        [
            STONE,
            SLAB_T,
            SLAB_B,
            stairs("north", "bottom"),
            stairs("south", "top"),
            trap("east", "top"),
            trap("west", "bottom"),
            log("x"),
            log("y"),
            log("z"),
            hopper("down"),
            hopper("north"),
            M + "scaffolding",
            PLANKS,
        ]
    )


# ================================================================ 1. click_gives


def gen_click_gives():
    states = [
        None, STONE, M + "scaffolding", M + "oak_slab", M + "oak_stairs", M + "hopper", M + "oak_log",
        SLAB_B, SLAB_T, SLAB_D, "minecraft:oak_slab[type=bottom,waterlogged=false]",
        "minecraft:birch_slab[type=top,waterlogged=false]", "minecraft:oak_slab[type=double]",
        stairs("north", "bottom"), stairs("east", "bottom"), stairs("south", "top"), stairs("west", "top"),
        "minecraft:oak_stairs[facing=south,half=top,shape=straight,waterlogged=false]",
        "minecraft:oak_stairs[facing=north,half=bottom,shape=straight]",
    ]
    states += [trap(f, h) for f in FACINGS for h in ("bottom", "top")]
    states += [trap("east", "top", "true"), trap("north", "bottom", "true")]
    states += [log("x"), log("y"), log("z"), log("y", "stripped_oak"), "minecraft:stripped_oak_log[axis=x]"]
    states += [st("iron_chain", axis=a, waterlogged="false") for a in "xyz"]
    states += [hopper(f) for f in ("down", "north", "south", "east", "west")]
    states += [
        "minecraft:furnace[facing=north,lit=false]",
        door("east", "lower", hinge="right"),
        "minecraft:hopper[enabled=true,facing=west]",
    ]
    fracs = [0.0625, 0.25, 0.5, 0.5000001, 0.75, 0.9375]
    rows = []
    for s in states:
        for face in FACES:
            for f in fracs:
                rows.append([s, face, f, pst.click_gives(s, face, f)])
    finish(
        "click_gives",
        "mclab.place_state.click_gives(state: str | None, face: str, frac_y: float) -> bool",
        [{"source": "tests/test_place_state.py states + generator grid", "rows": rows}],
        None,
        note="one case holding rows [state, face, frac_y, result]; face is one of up/down/north/south/east/west",
    )
    print("click_gives rows", len(rows))


# ================================================================ 2. takes_block


def gen_takes_block():
    spec = [  # (state, replaceable override or None)
        (None, None), (AIR, None), (st("cave_air"), None), (st("void_air"), None), (WATER, None),
        (st("water", level="3"), None), (LAVA, None), (st("lava", level="2"), None), (GRASS, None),
        (st("tall_grass", half="lower"), None), (st("fern"), None), (st("large_fern", half="lower"), None),
        (st("dead_bush"), None), (st("grass"), None), (st("snow", layers="1"), None),
        (st("snow", layers="3"), None), (st("vine", down="false", east="false", north="true", south="false", up="false", west="false"), None),
        (st("seagrass"), None), (st("tall_seagrass", half="lower"), None), (st("kelp", age="0"), None),
        (st("poppy"), None), (st("orange_tulip"), None), (TORCH, None), (st("wall_torch", facing="north"), None),
        (STONE, None), (SLAB_B, None), (CHEST, None), (SCAFF0, None), (SCAFF_HANG, None),
        (st("bubble_column", drag="true"), None), (st("light", level="15", waterlogged="false"), None),
        (stairs("north", "bottom"), None), (GLASS, None), (st("lily_pad"), None),
        (st("oak_slab", type="bottom", waterlogged="true"), None), (st("white_carpet"), None),
        (st("barrier"), None),
        # the sensor's flag wins over the name
        (GRASS, False), (GRASS, True), (STONE, True), (AIR, False), (poppy_ := st("poppy"), True),
        (WATER, False), (None, None),
    ]
    rows = []
    for s, rep in spec:
        cell = cell_of(s)
        if rep is not None:
            cell["replaceable"] = rep
        rows.append([s, rep, ps.takes_block(cell)])
    finish(
        "takes_block",
        "mclab.place_sight.takes_block(cell) with cell = cell_of(state) (None for unknown); when row[1] is not null the cell also carries 'replaceable': row[1]",
        [{"source": "tests/test_place_sight.py::test_takes_block + generator grid", "rows": rows}],
        None,
        note="rows [state|null, replaceable|null, result]",
    )


# ================================================================ 3. clickable_from


def eye_at(x, y, z):
    return (x + 0.5, y + 1.62, z + 0.5)


def pond(depth=2, land_y=63):
    cells = {}
    for x in range(-3, 6):
        for z in range(-3, 4):
            floor = land_y if x <= 0 else land_y - depth - 1
            for y in range(land_y - 6, land_y + 4):
                if y <= floor:
                    cells[(x, y, z)] = DIRT
                elif x >= 1 and y < land_y:
                    cells[(x, y, z)] = WATER
                else:
                    cells[(x, y, z)] = AIR
    return cells


def gen_clickable_from():
    w = Worlds()
    cases = []

    def add(source, cells, target, eye, reach=4.5, sources=None, state=None, seed=None, wid=None):
        wid = wid or w.add(cells)
        rec = {"source": source}
        if seed:
            rec["seed"] = seed
        rec.update(world=wid, target=pos3(target), eye=fl3(eye), reach=reach,
                   sources=None if sources is None else [pos3(s) for s in sources], state=state)
        rec.update(attempt(lambda: ps.clickable_from(w.py[wid], tuple(eye), tuple(target), reach, sources, state)))
        cases.append(rec)
        return wid

    P = "tests/test_place_sight.py::"
    add(P + "test_a_floor_face_in_reach_and_in_view_is_clickable", pond(1), (1, 62, 0), eye_at(0, 64, 0))
    add(P + "test_the_pond_bottom_two_below_the_rim_is_out_of_reach_from_the_land", pond(2), (1, 61, 0), eye_at(0, 64, 0))
    cc = pond(2)
    cc[1, 61, 0] = cc[1, 62, 0] = DIRT
    cc[2, 60, 0] = st("barrier")
    add(P + "test_a_face_turned_away_from_the_eye_is_never_clicked", cc, (2, 61, 0), eye_at(1, 63, 0))
    cc = pond(2)
    cc[1, 61, 0] = DIRT
    add(P + "test_a_filled_row_neighbour_is_clicked_from_behind_the_target", cc, (1, 61, 1), eye_at(0, 64, 1))
    cc = pond(2)
    cc[1, 61, 0] = cc[1, 62, 0] = DIRT
    add(P + "test_one_step_down_onto_a_filled_column_reaches_the_next_pond_bottom", cc, (2, 61, 0), eye_at(1, 63, 0))
    for cname, cover in (("seagrass", st("seagrass")), ("lily_pad", st("lily_pad"))):
        add(P + f"test_a_pond_plant_in_the_way_hides_the_face[{cname}] (before cover)", pond(1), (2, 62, 0), eye_at(0, 64, 0))
        cc = pond(1)
        for z in (-1, 0, 1):
            cc[1, 63, z] = cc[1, 62, z] = cc[2, 63, z] = cover
        add(P + f"test_a_pond_plant_in_the_way_hides_the_face[{cname}]", cc, (2, 62, 0), eye_at(0, 64, 0))
    cc = pond(1)
    cc[1, 62, 0] = st("seagrass")
    add(P + "test_seagrass_in_the_target_cell_hides_every_face_behind_it", cc, (1, 62, 0), eye_at(0, 64, 0))
    for plant in (GRASS, st("tall_grass", half="lower"), st("fern"), st("dead_bush")):
        cc = pond(1)
        cc[-1, 63, 0] = plant
        add(P + f"test_dry_grass_in_the_target_cell_is_broken_before_the_click[{plant}]", cc, (-1, 63, 0), eye_at(-3, 64, 0))
    cc = pond(1)
    cc[-1, 63, 0] = st("orange_tulip")
    add(P + "test_a_flower_in_the_target_cell_still_hides_the_faces_behind_it", cc, (-1, 63, 0), eye_at(-3, 64, 0))
    # partial sources: the upper half of the west face in view (a bottom slab between the eye and the source)
    T, WEST = (0, 64, 0), (-1, 64, 0)
    cc = {WEST: SLAB_B, (1, 64, 0): SLAB_B}
    add(P + "test_a_point_off_a_partial_source_is_no_click (bottom-half source)", cc, T, eye_at(3, 63, 0))
    cc = {WEST: PLANKS, (1, 64, 0): SLAB_B}
    add(P + "test_a_point_off_a_partial_source_is_no_click (full source)", cc, T, eye_at(3, 63, 0))
    for state in (
        None, "minecraft:oak_slab[type=top,waterlogged=false]", "minecraft:oak_slab[type=bottom,waterlogged=false]",
        "minecraft:oak_stairs[facing=north,half=bottom,shape=straight]", "minecraft:stripped_oak_log[axis=x]",
        "minecraft:stripped_oak_log[axis=y]", hopper("west"), hopper("down"), trap("west", "top"), M + "scaffolding",
    ):
        add(P + "test_only_points_that_give_the_state_count", cc, T, eye_at(3, 63, 0), state=state)
    for name, sc in (("sensed top plate", SCAFF1), ("sensed none", SCAFF0), ("bottom=true", SCAFF_HANG)):
        cc = {(0, 63, 0): DIRT, (1, 65, 0): sc}
        for state in (M + "stone", M + "scaffolding"):
            add(P + f"test_scaffolding_hides_what_is_behind_it_only_while_scaffolding_is_held[{name}]", cc, T, eye_at(2, 64, 0), state=state)
    cc = pond(1)
    del cc[1, 61, 0]
    add(P + "test_water_and_unknown_cells_are_no_support_and_no_obstacle (sources=[unknown floor])", cc, (1, 62, 0), eye_at(2, 64, 0), sources=[(1, 61, 0)])
    add(P + "test_water_and_unknown_cells_are_no_support_and_no_obstacle (any source)", cc, (1, 62, 0), eye_at(2, 64, 0))
    n_tests = len(cases)

    # seeded worlds
    palette_states = [
        None, None, STONE, SLAB_T, SLAB_B, stairs("north", "bottom"), stairs("south", "top"), trap("east", "top"),
        trap("west", "bottom"), log("x"), log("y"), log("z"), hopper("down"), hopper("north"), M + "scaffolding", PLANKS,
    ]
    for i in range(56):
        seed = f"{SEED}|clickable|{i}"
        r = rng(SEED, "clickable", i)
        tx, ty, tz = r.randint(-30, 30), r.randint(58, 72), r.randint(-30, 30)
        target = (tx, ty, tz)
        cells = {}
        for x in range(tx - 3, tx + 4):
            for z in range(tz - 3, tz + 4):
                for y in range(ty - 2, ty + 3):
                    if y == ty - 2:
                        s = STONE
                    elif y == ty - 1:
                        s = STONE if r.random() < 0.85 else pick(r)
                    else:
                        s = pick(r) if r.random() < 0.4 else AIR
                    cells[(x, y, z)] = None if r.random() < 0.04 else s
        cells[target] = AIR if r.random() < 0.7 else GRASS
        if r.random() < 0.9:
            d = r.choice(NEIGH)
            cells[(tx + d[0], ty + d[1], tz + d[2])] = r.choice(SOLIDS + (stairs(r.choice(FACINGS), r.choice(("bottom", "top"))),))
        wid = w.add(cells)
        for k in range(10):
            if k < 7:
                node = (tx + r.randint(-3, 3), ty + r.randint(-2, 1), tz + r.randint(-3, 3)) if k < 5 else (tx + r.randint(-4, 4), ty + r.randint(-2, 1), tz + r.randint(-4, 4))
                eye = cb.stance_eye(node)
            else:
                node = (tx + r.randint(-3, 3), ty + r.randint(-2, 1), tz + r.randint(-3, 3))
                eye = (node[0] + 0.5 + r.choice((-0.3, -0.15, 0.15, 0.3)), node[1] + (1.27 if k == 9 else 1.62), node[2] + 0.5 + r.choice((-0.3, -0.15, 0.15, 0.3)))
            reach = r.choice((4.5, 4.5, 4.5, 3.5, 5.5))
            state = r.choice(palette_states)
            sources = None
            if r.random() < 0.3:
                d = r.choice(NEIGH)
                sources = [(tx + d[0], ty + d[1], tz + d[2])]
            add("seeded", None, target, eye, reach, sources, state, seed=seed, wid=wid)
    res = [k["result"] for k in cases if "result" in k]
    print("clickable_from true/total", sum(res), len(res), "tests", n_tests)
    finish(
        "clickable_from",
        "mclab.place_sight.clickable_from(cells, eye, target, reach=4.5, sources=None, state=None) -> bool",
        cases, w, seed_prefix=f"{SEED}|clickable|<world index>",
        note="cells = the world's cells through cell_of; eye is a float triple, sources null or a list of cells",
    )


# ================================================================ 4. places_from


def gen_places_from():
    w = Worlds()
    cases = []

    def add(source, cells, node, eye, target, reach=4.5, required=None, scaffold=False, state=None, seed=None, wid=None):
        wid = wid or w.add(cells)
        rec = {"source": source}
        if seed:
            rec["seed"] = seed
        rec.update(world=wid, node=pos3(node), eye=fl3(eye), target=pos3(target), reach=reach,
                   required=req_json(required), scaffold=scaffold, state=state)
        rec.update(attempt(lambda: cb.places_from(w.py[wid], tuple(eye), tuple(node), tuple(target), reach,
                                                  to_required(required), scaffold=scaffold, state=state)))
        cases.append(rec)
        return wid

    def sees(source, cells, node, target, scaffold=False):
        add(source, cells, node, cb.stance_eye(node), target, scaffold=scaffold)

    CB = "tests/test_companion_body.py::"
    LAT = SCAFF0
    solid = PLANKS
    cells = {(4, 69, 5): solid}
    t = (5, 69, 5)
    wid = w.add(cells)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (east of it)", cells, (6, 66, 5), t)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (west of it)", cells, (3, 66, 5), t)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (lattice south side 1)", {(5, 69, 4): LAT}, (5, 66, 3), t)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (lattice south side 2)", {(5, 69, 4): LAT}, (5, 66, 6), t)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (scaffold column top)", {(5, 68, 5): LAT}, (7, 66, 5), t, scaffold=True)
    sees(CB + "test_a_stance_must_see_a_face_of_a_solid_neighbour (plank cannot extend scaffolding)", {(5, 68, 5): LAT}, (7, 66, 5), t)
    cells = {(0, 0, 0): solid}
    far, t = (3, 1, 3), (0, 1, 0)
    sees(CB + "test_a_face_hidden_behind_a_wall_does_not_make_a_stance (open)", cells, far, t)
    cells = dict(cells)
    for p in ((1, 1, 1), (1, 2, 1), (2, 2, 2), (1, 1, 0), (0, 1, 1), (1, 2, 0), (0, 2, 1)):
        cells[p] = solid
    sees(CB + "test_a_face_hidden_behind_a_wall_does_not_make_a_stance (walled)", cells, far, t)
    tower = {(0, y, 0): LAT for y in range(6)}
    sees(CB + "test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it (scaffold)", tower, (0, 6, 0), (1, 5, 0), True)
    sees(CB + "test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it (plank)", tower, (0, 6, 0), (1, 5, 0))
    bridge = {**tower, (1, 5, 0): LAT}
    sees(CB + "test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it (past the run)", bridge, (0, 6, 0), (2, 5, 0), True)
    sees(CB + "test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it (L turn)", bridge, (1, 6, 0), (1, 5, 1), True)
    sees(CB + "test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it (out of reach)", tower, (0, 6, 0), (8, 5, 0), True)

    def sc_state(r):
        return r.choice((SCAFF0, SCAFF1, SCAFF0))

    # scaffolding columns under the target (height 1-6), eyes around, scaffold on and off
    for i in range(16):
        seed = f"{SEED}|places_from|column|{i}"
        r = rng(SEED, "places_from", "column", i)
        tx, ty, tz = r.randint(-20, 20), r.randint(66, 74), r.randint(-20, 20)
        h = r.randint(1, 6)
        gy = ty - h - 1 - (1 if r.random() < 0.15 else 0)
        cells = {}
        for x in range(tx - 4, tx + 5):
            for z in range(tz - 4, tz + 5):
                cells[(x, gy, z)] = STONE
                for y in range(gy + 1, ty + 3):
                    cells[(x, y, z)] = AIR
        sc = sc_state(r)
        for y in range(ty - h, ty):
            cells[(tx, y, tz)] = sc
        if r.random() < 0.3:
            d = r.choice(FACINGS)
            dx, dz = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}[d]
            cells[(tx + dx, ty - 1, tz + dz)] = r.choice((PLANKS, STONE, SLAB_B))
        wid = w.add(cells)
        for k in range(5):
            node = (tx + r.randint(-4, 4), r.choice((gy + 1, gy + 1, r.randint(gy + 1, ty + 1))), tz + r.randint(-4, 4))
            eye = cb.stance_eye(node) if k < 3 else (node[0] + 0.5 + r.choice((-0.2, 0.2)), node[1] + 1.62, node[2] + 0.5 + r.choice((-0.2, 0.2)))
            reach = r.choice((4.5, 4.5, 5.0))
            for scaffold, state in ((True, r.choice((None, M + "scaffolding"))), (False, r.choice((None, PLANKS)))):
                if scaffold or k == 0:
                    add("seeded column", None, node, eye, (tx, ty, tz), reach, None, scaffold, state, seed, wid)

    # horizontal runs beside the target and a bridge off a tower top
    for i in range(10):
        seed = f"{SEED}|places_from|run|{i}"
        r = rng(SEED, "places_from", "run", i)
        tx, ty, tz = r.randint(-20, 20), r.randint(66, 74), r.randint(-20, 20)
        th = r.randint(2, 6)
        d = r.choice(FACINGS)
        dx, dz = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}[d]
        n = r.randint(1, 5)
        cells = {}
        gy = ty - th - 2
        for x in range(tx - 6, tx + 7):
            for z in range(tz - 6, tz + 7):
                cells[(x, gy, z)] = STONE
                for y in range(gy + 1, ty + 3):
                    cells[(x, y, z)] = AIR
        sc = sc_state(r)
        for k in range(1, n + 1):
            cells[(tx + dx * k, ty, tz + dz * k)] = sc
        if r.random() < 0.6:  # a tower under the run's far end, body standing on top
            bx, bz = tx + dx * n, tz + dz * n
            for y in range(gy + 1, ty):
                cells[(bx, y, bz)] = sc
        if r.random() < 0.4:
            cells[(tx + r.randint(-2, 2), ty + 1, tz + r.randint(-2, 2))] = r.choice((STONE, SLAB_B, PLANKS))
        wid = w.add(cells)
        for k in range(6):
            if k < 3:
                node = (tx + dx * n + r.randint(-1, 1), ty + 1, tz + dz * n + r.randint(-1, 1))
            else:
                node = (tx + r.randint(-4, 4), r.randint(gy + 1, ty + 2), tz + r.randint(-4, 4))
            eye = cb.stance_eye(node) if k % 2 == 0 else (node[0] + 0.5 + r.choice((-0.15, 0.15)), node[1] + 1.62, node[2] + 0.5)
            req = r.choice((None, None, (tx + dx, ty - 1, tz + dz), [(tx + dx, ty - 1, tz + dz), (tx, ty - 1, tz)]))
            state = r.choice((None, M + "scaffolding", PLANKS))
            for scaffold in (True, False):
                if scaffold or k < 2:
                    add("seeded run", None, node, eye, (tx, ty, tz), 4.5, req, scaffold, state, seed, wid)

    # scaffold=False passthroughs on random palette worlds, with required/state
    for i in range(10):
        seed = f"{SEED}|places_from|plain|{i}"
        r = rng(SEED, "places_from", "plain", i)
        tx, ty, tz = r.randint(-20, 20), r.randint(60, 70), r.randint(-20, 20)
        cells = {}
        for x in range(tx - 3, tx + 4):
            for z in range(tz - 3, tz + 4):
                for y in range(ty - 2, ty + 3):
                    cells[(x, y, z)] = STONE if y == ty - 2 else (pick(r) if y >= ty else (STONE if r.random() < 0.8 else pick(r)))
        cells[(tx, ty, tz)] = AIR
        wid = w.add(cells)
        for k in range(5):
            node = (tx + r.randint(-4, 4), ty + r.randint(-2, 1), tz + r.randint(-4, 4))
            eye = cb.stance_eye(node)
            nb = r.choice(NEIGH)
            req = r.choice((None, (tx + nb[0], ty + nb[1], tz + nb[2]), [(tx + nb[0], ty + nb[1], tz + nb[2]), (tx, ty - 1, tz)]))
            add("seeded plain", None, node, eye, (tx, ty, tz), 4.5, req, False, place_states(r), seed, wid)
    res = [k["result"] for k in cases if "result" in k]
    print("places_from true/total", sum(res), len(res))
    finish(
        "places_from",
        "mclab.companion_body.places_from(cells, eye, node, target, reach, required=None, *, scaffold=False, state=None) -> bool",
        cases, w, seed_prefix=f"{SEED}|places_from|<kind>|<world index>",
        note="required is null, one cell [x,y,z] or a list of cells (a set); eye is a float triple",
    )


# ================================================================ 5. interacts


def gen_interacts():
    w = Worlds()
    cases = []

    def add(source, wid, node, target, reach, seed):
        rec = {"source": source, "seed": seed, "world": wid, "node": pos3(node), "target": pos3(target), "reach": reach}
        rec.update(attempt(lambda: ig.interacts(w.py[wid], tuple(node), tuple(target), reach)))
        cases.append(rec)

    for i in range(22):
        seed = f"{SEED}|interacts|{i}"
        r = rng(SEED, "interacts", i)
        tx, ty, tz = r.randint(-30, 30), r.randint(58, 72), r.randint(-30, 30)
        target = (tx, ty, tz)
        cells = {}
        for x in range(tx - 5, tx + 6):
            for z in range(tz - 5, tz + 6):
                for y in range(ty - 3, ty + 4):
                    if y <= ty - 2:
                        s = STONE
                    elif y == ty - 1:
                        s = STONE if r.random() < 0.9 else pick(r)
                    else:
                        s = pick(r) if r.random() < 0.5 else (GRASS if r.random() < 0.15 else AIR)
                    cells[(x, y, z)] = None if r.random() < 0.015 else s
        cells[target] = r.choice((AIR, GRASS, STONE))
        col = None
        if i % 3 == 0:  # a scaffolding column through the box: eyes inside it
            cx, cz = tx + r.randint(-3, 3), tz + r.randint(-3, 3)
            sc = r.choice((SCAFF1, SCAFF0, SCAFF_HANG))
            for y in range(ty - 1, ty + 4):
                cells[(cx, y, cz)] = sc
            col = (cx, cz)
        if i % 4 == 1:  # grass between eye and target
            for k in range(1, 4):
                cells[(tx + k, ty, tz)] = GRASS
                cells[(tx + k, ty + 1, tz)] = GRASS
        wid = w.add(cells)
        for k in range(10):
            if col and k < 4:
                node = (col[0], r.randint(ty - 2, ty + 1), col[1])
            else:
                node = (tx + r.randint(-4, 4), ty + r.randint(-2, 1), tz + r.randint(-4, 4))
            add("seeded", wid, node, target, r.choice((4.5, 4.5, 3.0, 5.0)), seed)
    res = [k["result"] for k in cases if "result" in k]
    print("interacts true/total", sum(res), len(res))
    finish(
        "interacts",
        "mclab.interaction_goal.interacts(cells, node, target, reach) -> bool",
        cases, w, seed_prefix=f"{SEED}|interacts|<world index>",
        note="Java uses the executor's rule instead: these rows measure the difference. Unknown cells stop the ray (False).",
    )


# ================================================================ 6. standable


def gen_standable():
    w = Worlds()
    cases = []
    fy = 63
    kinds = 28
    cells = {}
    meta = []
    r = rng(SEED, "standable", "world")
    n_cols = 60
    for i in range(n_cols):
        x, z = i % 8, i // 8
        kind = i % kinds
        cells[(x, fy - 2, z)] = STONE
        cells[(x, fy - 1, z)] = STONE
        cells[(x, fy, z)] = STONE
        for y in range(fy + 1, fy + 7):
            cells[(x, y, z)] = AIR

        def put(dy, s):
            cells[(x, fy + dy, z)] = s

        f = r.choice(FACINGS)
        half = r.choice(("bottom", "top"))
        if kind == 1:
            put(1, SLAB_B)
        elif kind == 2:
            put(1, SLAB_T)
        elif kind == 3:
            put(1, stairs(f, "bottom"))
        elif kind == 4:
            put(1, stairs(f, "top"))
        elif kind == 5:
            put(1, FENCE)
        elif kind == 6:
            put(1, st(r.choice(("white", "red", "moss")) + "_carpet"))
        elif kind == 7:
            put(1, WATER)
        elif kind == 8:
            put(1, WATER)
            put(2, WATER)
        elif kind == 9:
            for dy in range(1, r.randint(2, 4) + 1):
                put(dy, SCAFF1)
        elif kind == 10:
            for dy in range(1, r.randint(2, 4) + 1):
                put(dy, SCAFF0)
        elif kind == 11:
            put(0, AIR)
            put(1, SCAFF_HANG)
        elif kind == 12:
            put(1, trap(f, "bottom"))
        elif kind == 13:
            put(1, trap(f, "top"))
        elif kind == 14:
            put(1, trap(f, half, "true"))
        elif kind == 15:
            put(1, st("snow", layers=str(r.choice((1, 3, 5)))))
        elif kind == 16:
            put(1, CHEST)
        elif kind == 17:
            put(1, WATER)
            put(2, st("lily_pad"))
        elif kind == 18:
            for dy in range(1, 7):
                cells[(x, fy + dy, z)] = None
        elif kind == 19:
            cells[(x, fy, z)] = None
        elif kind == 20:
            put(1, PANE)
        elif kind == 21:
            put(1, SLAB_B)
            put(2, SLAB_B)
        elif kind == 22:
            put(1, door(f, "lower"))
            put(2, door(f, "upper"))
        elif kind == 23:
            put(2, r.choice((STONE, SLAB_B, SLAB_T)))
        elif kind == 24:
            for dy in range(1, 4):
                put(dy, SCAFF0)
            put(4, AIR)
            put(5, AIR)
        elif kind == 25:
            put(1, GRASS)
        elif kind == 26:
            put(1, SLAB_T)
            put(3, SLAB_B)
        elif kind == 27:
            put(1, r.choice((st("poppy"), TORCH, st("vine", down="false", east="false", north="true", south="false", up="false", west="false"))))
        meta.append((x, z, kind))
        if r.random() < 0.1:  # a stray unknown cell
            cells[(x, fy + r.randint(1, 4), z)] = None
    wid = w.add(cells)
    pyc = w.py[wid]
    for x, z, kind in meta:
        for y in (fy - 1, fy, fy + 1, fy + 2, fy + 3):
            node = (x, y, z)
            rec = {"source": f"seeded column kind {kind}", "world": wid, "node": pos3(node)}
            try:
                rec["standable"] = bool(cg.standable(pyc, node))
                rec["tower_top"] = bool(cb._tower_top(pyc, node))
                rec["clean_feet"] = bool(cb._clean_feet(pyc, node))
                rec["scaffold_stance"] = bool(cb._scaffold_stance(pyc, node))
            except Exception as e:  # noqa: BLE001
                rec = {"source": rec["source"], "world": wid, "node": pos3(node), "error": type(e).__name__}
            cases.append(rec)
    # the tests' small scaffold worlds
    CB = "tests/test_companion_body.py::"
    for name, small, nodes in (
        ("test_the_top_of_a_scaffolding_column_is_a_stance", {(0, 0, 0): SCAFF0, (0, 1, 0): SCAFF0, (0, 2, 0): AIR, (0, 3, 0): AIR}, [(0, 1, 0), (0, 2, 0)]),
        ("test_scaffold_top_supports_feet_but_the_column_is_not_a_stance", {(0, 0, 0): SCAFF1, (0, 1, 0): AIR, (0, 2, 0): AIR}, [(0, 0, 0), (0, 1, 0)]),
    ):
        wid2 = w.add(small)
        for node in nodes:
            rec = {"source": CB + name, "world": wid2, "node": pos3(node)}
            pyc2 = w.py[wid2]
            rec["standable"] = bool(cg.standable(pyc2, node))
            rec["tower_top"] = bool(cb._tower_top(pyc2, node))
            rec["clean_feet"] = bool(cb._clean_feet(pyc2, node))
            rec["scaffold_stance"] = bool(cb._scaffold_stance(pyc2, node))
            cases.append(rec)
    print("standable true", sum(k.get("standable", False) for k in cases), "tower_top", sum(k.get("tower_top", False) for k in cases), "of", len(cases))
    finish(
        "standable",
        "mclab.collision_geometry.standable(cells, node); mclab.companion_body._tower_top(cells, node); _clean_feet(cells, node); _scaffold_stance(cells, node)",
        cases, w, seed_prefix=f"{SEED}|standable|world",
        note="columns at x 0..7, z 0..7 of one world (floor stone at y=63); node int cells; cells not listed are unknown",
    )


# ================================================================ 7. stances


def default_world():
    cells = {}
    for x in range(-6, 7):
        for z in range(-6, 7):
            cells[(x, -1, z)] = STONE
            for y in range(0, 4):
                cells[(x, y, z)] = AIR
    cells[(2, 0, 0)] = stairs("north", "bottom")
    return cells


def base_world(floor=STONE, lo=-6, hi=6, top=3, depth=3):
    cells = {}
    for x in range(lo, hi + 1):
        for z in range(lo, hi + 1):
            for y in range(-depth, 0):
                cells[(x, y, z)] = floor
            for y in range(0, top + 1):
                cells[(x, y, z)] = AIR
    return cells


class StanceRunner:
    def __init__(self, w, name):
        self.w, self.cases, self.name = w, [], name

    def run(self, source, wid, pos, target, reach=4.5, *, precise, state=None, required=None, scaffold=False,
            cover=None, avoid=(), max_drop=None, probes=(), seed=None):
        w = self.w
        b, _, memory = tcb.body()
        cells = w.fresh(wid)
        memory.cells = cells
        b._obs["body"]["position"] = [float(v) for v in pos]
        b.precise_stance = precise
        b.placing_state = state
        b.required_support = to_required(required)
        b.placing_scaffold = scaffold
        b.stance_cover = {tuple(cell): (to_required(req), s) for cell, req, s in (cover or [])}
        if max_drop is not None and max_drop != b.movement_policy.max_drop:
            b.movement_policy = dataclasses.replace(b.movement_policy, max_drop=max_drop)
        target = tuple(target)
        rec = {"source": source}
        if seed:
            rec["seed"] = seed
        rec.update(
            world=wid, position=fl3(pos), target=pos3(target), reach=reach, avoid=[pos3(a) for a in sorted(map(tuple, avoid))],
            precise_stance=precise, placing_state=state, required_support=req_json(required), placing_scaffold=scaffold,
            stance_cover=[[pos3(cell), req_json(req), s] for cell, req, s in (cover or [])],
            max_drop=b.movement_policy.max_drop, probes=[pos3(p) for p in probes],
        )
        try:
            found = b.stances(target, reach, {tuple(a) for a in avoid})
            here = b.position()
            placing = b._placing(target)
            rec["here"] = pos3(here)
            rec["placing"] = bool(placing)
            rec["stances"] = [pos3(n) for n in found]
            rec["sound"] = [bool(b._sound(cells, n, target, reach)) if placing else None for n in found]
            rec["covers"] = [int(b._stance_covers(cells, n, reach)) for n in found]
            walk = b._walkable(cells, here)
            tx, ty, tz = target
            rec["walk_total"] = len(walk)
            assert len(walk) < cb.WALK_CELLS
            rec["walk"] = [[*pos3(p), int(cost)] for p, cost in sorted(walk.items()) if max(abs(p[0] - tx), abs(p[1] - ty), abs(p[2] - tz)) <= 6]
            rec["can_place_here"] = bool(b.can_place_here(target, reach, b.required_support, b.placing_state)) if placing else None
            rec["walk_distance"] = b.walk_distance(target)
            rec["probe_results"] = [
                {
                    "node": pos3(p),
                    "covers": int(b._stance_covers(cells, tuple(p), reach)),
                    "sound": bool(b._sound(cells, tuple(p), target, reach)) if placing else None,
                    "places_from_centre": bool(b._places_from(cells, cb.stance_eye(tuple(p)), tuple(p), target, reach)) if placing else None,
                }
                for p in probes
            ]
        except Exception as e:  # noqa: BLE001
            rec["error"] = type(e).__name__
            rec["error_message"] = str(e)[:200]
        self.cases.append(rec)
        return rec


def feature_world(r):
    cells = base_world(floor=r.choice((STONE, DIRT, PLANKS)))
    feats = r.sample(["wall", "steps", "pit", "doorway", "house", "scatter"], r.randint(2, 4))
    for f in feats:
        if f == "wall":
            axis, off, gap, gw, h = r.choice("xz"), r.randint(-3, 3), r.randint(-4, 4), r.randint(1, 2), r.choice((2, 3))
            mat = r.choice((PLANKS, STONE, BIRCH))
            for t in range(-6, 7):
                if gap <= t < gap + gw:
                    continue
                for y in range(h):
                    cells[(off, y, t) if axis == "x" else (t, y, off)] = mat
        elif f == "steps":
            x0, z0, n = r.randint(-4, 2), r.randint(-4, 2), r.randint(2, 3)
            for i in range(n):
                for dz in range(3):
                    for y in range(i + 1):
                        cells[(x0 + i, y, z0 + dz)] = STONE
                    if r.random() < 0.3:
                        cells[(x0 + i, i, z0 + dz)] = stairs("east", "bottom")
        elif f == "pit":
            x0, z0, d = r.randint(-4, 3), r.randint(-4, 3), r.randint(1, 2)
            for x in range(x0, x0 + 3):
                for z in range(z0, z0 + 3):
                    for y in range(-d, 0):
                        cells[(x, y, z)] = AIR
        elif f == "doorway":
            axis, off, g = r.choice("xz"), r.randint(-3, 3), r.randint(-4, 4)
            face = "east" if axis == "x" else "south"
            op = r.choice(("false", "false", "true"))
            for t in range(-6, 7):
                p = (lambda y, t=t: (off, y, t) if axis == "x" else (t, y, off))
                if t == g:
                    cells[p(0)] = door(face, "lower", op)
                    cells[p(1)] = door(face, "upper", op)
                    continue
                for y in (0, 1):
                    cells[p(y)] = PLANKS
        elif f == "house":
            hx, hz = r.randint(-5, 0), r.randint(-5, 0)
            gx, gz = r.choice([(hx + 2, hz), (hx + 2, hz + 4), (hx, hz + 2), (hx + 4, hz + 2)])
            roof = r.choice((PLANKS, SLAB_B, SLAB_T, stairs("north", "bottom")))
            with_door = r.random() < 0.4
            for x in range(hx, hx + 5):
                for z in range(hz, hz + 5):
                    perimeter = x in (hx, hx + 4) or z in (hz, hz + 4)
                    if perimeter and (x, z) != (gx, gz):
                        cells[(x, 0, z)] = PLANKS
                        cells[(x, 1, z)] = GLASS if r.random() < 0.1 else PLANKS
                    elif (x, z) == (gx, gz) and with_door:
                        cells[(x, 0, z)] = door("south", "lower")
                        cells[(x, 1, z)] = door("south", "upper")
                    cells[(x, 2, z)] = roof
        else:  # scatter
            for _ in range(r.randint(3, 10)):
                x, z = r.randint(-6, 6), r.randint(-6, 6)
                for y in (0, 1):
                    if cells.get((x, y, z)) == AIR and (y == 0 or r.random() < 0.3):
                        cells[(x, y, z)] = pick(r)
    return cells


def gen_stances():
    w = Worlds()
    run = StanceRunner(w, "stances")
    CB = "tests/test_companion_body.py::"
    BODY0 = (0.5, 0.0, 0.5)
    dw = w.add(default_world())
    ON_FLOOR = (3, 0, 3)
    TOP_SLAB, BOTTOM_SLAB = SLAB_T, SLAB_B

    # --- tests on the default FakeMemory world
    a = run.run(CB + "test_stances_exclude_avoided_cells_and_are_reached_by_interacts (no avoid)", dw, BODY0, (3, 0, 3), precise=False)
    run.run(CB + "test_stances_exclude_avoided_cells_and_are_reached_by_interacts (avoid the first)", dw, BODY0, (3, 0, 3), precise=False, avoid=[tuple(a["stances"][0])])
    _ROW = [(x, 0, 4) for x in range(4, 7)] + [(x, 0, 5) for x in range(3, 7)]
    nocover = run.run(CB + "test_stances_prefer_one_that_also_places_the_next_cells_of_the_sweep (no cover)", dw, BODY0, (3, 0, 4), precise=True)
    run.run(CB + "test_stances_prefer_one_that_also_places_the_next_cells_of_the_sweep (cover the row)", dw, BODY0, (3, 0, 4), precise=True,
            cover=[[p, None, None] for p in _ROW], probes=[tuple(nocover["stances"][0])])
    run.run(CB + "test_a_stance_inside_a_cell_of_the_sweep_does_not_count_it_covered", dw, BODY0, (3, 0, 4), precise=True,
            cover=[[(4, 0, 4), None, None]], probes=[(4, 0, 4), (4, 0, 3)])
    cc = default_world()
    cc[(3, 0, 0)] = st("orange_tulip")
    run.run(CB + "test_a_flower_cell_is_broken_not_placed_into", w.add(cc), BODY0, (3, 0, 0), precise=True)
    for occ in (None, AIR, WATER, GRASS):
        cc = default_world()
        if occ is None:
            del cc[(3, 0, 0)]
        else:
            cc[(3, 0, 0)] = occ
        run.run(CB + f"test_an_empty_or_replaceable_cell_is_placed_into[{occ}]", w.add(cc), BODY0, (3, 0, 0), precise=True)
    run.run(CB + "test_stances_need_a_click_that_gives_the_requested_state (no state)", dw, BODY0, ON_FLOOR, precise=True)
    run.run(CB + "test_stances_need_a_click_that_gives_the_requested_state (bottom slab)", dw, BODY0, ON_FLOOR, precise=True, state=BOTTOM_SLAB)
    run.run(CB + "test_stances_need_a_click_that_gives_the_requested_state (top slab)", dw, BODY0, ON_FLOOR, precise=True, state=TOP_SLAB)
    run.run(CB + "test_stance_cover_counts_a_cell_only_where_its_state_can_be_made (bottom)", dw, BODY0, ON_FLOOR, precise=True,
            cover=[[ON_FLOOR, None, BOTTOM_SLAB]], probes=[(1, 0, 3)])
    run.run(CB + "test_stance_cover_counts_a_cell_only_where_its_state_can_be_made (top)", dw, BODY0, ON_FLOOR, precise=True,
            cover=[[ON_FLOOR, None, TOP_SLAB]], probes=[(1, 0, 3)])
    # rank walkable before nearer unreachable: a ledge three up on a pillar
    cc = default_world()
    for y in range(3):
        cc[(1, y, 0)] = STONE
    run.run(CB + "test_stances_rank_walkable_cells_before_nearer_unreachable_ones", w.add(cc), BODY0, (4, 2, 0), precise=False)
    # scaffolding column top
    cc = {}
    for x in range(-3, 4):
        for z in range(-3, 4):
            cc[(x, -1, z)] = STONE
            for y in range(0, 4):
                cc[(x, y, z)] = AIR
    cc[(0, 0, 0)] = cc[(0, 1, 0)] = SCAFF0
    sw = w.add(cc)
    run.run(CB + "test_the_top_of_a_scaffolding_column_is_a_stance (break rule)", sw, (3.5, 0.0, 3.5), (1, 2, 0), precise=False)
    run.run(CB + "test_the_top_of_a_scaffolding_column_is_a_stance (place rule)", sw, (3.5, 0.0, 3.5), (1, 2, 0), precise=True)
    # tall scaffolding column
    cc = {}
    for x in range(-4, 5):
        for z in range(-4, 5):
            cc[(x, -1, z)] = STONE
            for y in range(0, 13):
                cc[(x, y, z)] = AIR
    for y in range(0, 10):
        cc[(0, y, 0)] = SCAFF1
    run.run(CB + "test_tall_scaffolding_column_is_reachable_from_ground_stances", w.add(cc), (2.5, 0.0, 0.5), (0, 10, 0), precise=True, scaffold=True)
    run.run(CB + "test_tall_scaffolding_column_is_reachable_from_ground_stances (state scaffolding)", w.add(cc), (2.5, 0.0, 0.5), (0, 10, 0), precise=True, scaffold=True, state=M + "scaffolding")
    run.run(CB + "test_tall_scaffolding_column_is_reachable_from_ground_stances (max_drop 1)", w.add(cc), (2.5, 0.0, 0.5), (0, 10, 0), precise=True, scaffold=True, max_drop=1)
    # clean feet over an open trapdoor, body on the roof
    cc = {}
    for x in range(-2, 4):
        for z in range(-2, 4):
            cc[(x, -1, z)] = BIRCH
            for y in range(0, 4):
                cc[(x, y, z)] = AIR
    cc[(1, 0, 0)] = trap("west", "bottom", "true")
    cc[(2, 2, 0)] = BIRCH
    run.run(CB + "test_stances_prefer_clean_feet_over_occupied_trapdoor", w.add(cc), (1.5, 5.0, 0.5), (2, 1, 0), precise=True)
    # same side of a wall
    cc = {}
    for x in range(-1, 10):
        for z in range(-1, 5):
            for y in range(0, 4):
                cc[(x, y, z)] = AIR
            cc[(x, -1, z)] = STONE
    for x in (*range(-1, 7), 8, 9):
        for y in (0, 1, 2):
            cc[(x, y, 1)] = PLANKS
    for z in range(1, 5):
        for y in (0, 1, 2):
            cc[(-1, y, z)] = PLANKS
            cc[(9, y, z)] = PLANKS
    for x in range(-1, 10):
        for y in (0, 1, 2):
            cc[(x, y, 4)] = PLANKS
    cc[(2, 1, 1)] = AIR
    cc[(7, 0, 1)] = door("south", "lower")
    cc[(7, 1, 1)] = door("south", "upper")
    ww = w.add(cc)
    run.run(CB + "test_walkable_bfs_ranks_same_side_of_wall_before_walk_around_wall", ww, (1.5, 0.0, 2.5), (2, 1, 1), precise=True, state=PLANKS, probes=[(2, 0, 2), (2, 0, 0)])
    run.run(CB + "test_walkable_bfs (max_drop 1)", ww, (1.5, 0.0, 2.5), (2, 1, 1), precise=True, state=PLANKS, max_drop=1)
    run.run(CB + "test_walkable_bfs (break the wall block)", ww, (1.5, 0.0, 2.5), (2, 1, 1 + 0), precise=False)
    # the eave: stances empty, bridge handled in scaffold_spots
    n_tests = len(run.cases)

    # --- seeded worlds
    for i in range(20):
        seed = f"{SEED}|stances|{i}"
        r = rng(SEED, "stances", i)
        cells = feature_world(r)
        wid = w.add(cells)
        free = sorted(
            (x, z) for x in range(-6, 7) for z in range(-6, 7)
            if cells.get((x, -1, z)) not in (None, AIR) and cells.get((x, 0, z)) == AIR and cells.get((x, 1, z)) == AIR
        )
        px, pz = r.choice(free) if free else (0, 0)
        pos = (px + 0.5, 0.0, pz + 0.5)
        solids = sorted(
            p for p, s in cells.items()
            if 0 <= p[1] <= 2 and abs(p[0] - px) <= 5 and abs(p[2] - pz) <= 5 and cg.safe_cell(cell_of(s)) and collision_of(s) and s != AIR
        )
        airs = []
        for x in range(px - 5, px + 6):
            for z in range(pz - 5, pz + 6):
                for y in range(0, 3):
                    p = (x, y, z)
                    if cells.get(p) == AIR and any(collision_of(cells.get((p[0] + d[0], p[1] + d[1], p[2] + d[2])) or AIR) for d in NEIGH):
                        airs.append(p)
        reach = r.choice((4.5, 4.5, 4.5, 3.5))
        if solids:
            run.run("seeded break", wid, pos, r.choice(solids), reach, precise=False, seed=seed)
        if airs:
            t1 = r.choice(airs)
            b1 = run.run("seeded place (any state)", wid, pos, t1, reach, precise=True, seed=seed)
            t2 = r.choice(airs)
            nbs = [(t2[0] + d[0], t2[1] + d[1], t2[2] + d[2]) for d in NEIGH if collision_of(cells.get((t2[0] + d[0], t2[1] + d[1], t2[2] + d[2])) or AIR)]
            req = None
            if nbs and r.random() < 0.5:
                req = r.choice(nbs) if r.random() < 0.6 else sorted(r.sample(nbs, min(2, len(nbs))))
            state = place_states(r)
            if state == M + "scaffolding":
                state = PLANKS
            run.run("seeded place (state, required)", wid, pos, t2, reach, precise=True, state=state, required=req, seed=seed)
            dx, dz = r.choice(((1, 0), (-1, 0), (0, 1), (0, -1)))
            row = [(t1[0] + dx * k, t1[1], t1[2] + dz * k) for k in (1, 2, 3)]
            cover = [[p, None, state if r.random() < 0.5 else None] for p in row if cells.get(p) == AIR]
            avoid = [tuple(n) for n in b1.get("stances", [])[:2]]
            run.run("seeded place (cover, avoid)", wid, pos, t1, reach, precise=True, cover=cover, avoid=avoid, seed=seed)
            run.run("seeded place (max_drop 1)", wid, pos, t1, reach, precise=True, max_drop=1, seed=seed)

    # --- placing scaffolding on top of / beside a column, scaffold rule on
    for i in range(4):
        seed = f"{SEED}|stances|scaffold|{i}"
        r = rng(SEED, "stances", "scaffold", i)
        cells = base_world(depth=1, top=9)
        h = r.randint(1, 5)
        cx, cz = r.randint(-2, 2), r.randint(-2, 2)
        sc = r.choice((SCAFF0, SCAFF1))
        for y in range(0, h):
            cells[(cx, y, cz)] = sc
        wid = w.add(cells)
        run.run("seeded scaffold column (scaffold rule, state scaffolding)", wid, (3.5 + r.randint(-2, 2), 0.0, 3.5), (cx, h, cz), 4.5, precise=True, scaffold=True, state=M + "scaffolding", seed=seed)
        run.run("seeded scaffold column (scaffold rule, no state)", wid, (-3.5, 0.0, 2.5), (cx, h, cz), 4.5, precise=True, scaffold=True, seed=seed)
    ok = [k for k in run.cases if "error" not in k]
    mixed = sum(1 for k in ok if k.get("placing") and True in k["sound"] and False in k["sound"])
    print("stances cases", len(run.cases), "tests", n_tests, "errors", len(run.cases) - len(ok), "non-empty", sum(1 for k in ok if k["stances"]),
          "with mixed sound", mixed, "with covers>0", sum(1 for k in ok if any(k["covers"])), "avg stances", sum(len(k["stances"]) for k in ok) / max(1, len(ok)))
    finish(
        "stances",
        "mclab.companion_body.CompanionBody.stances(self, target, reach, avoid=()) on tests/test_companion_body.py body(): CompanionBody(FakeBridge(), FakeMemory()), memory.cells = the world's cells, _obs body position set",
        run.cases, w, seed_prefix=f"{SEED}|stances|<world index>",
        note=(
            "stance_cover is [[cell, required, state], ...]; required is null, a cell, or a list of cells. avoid and probes are cell lists. "
            "stances is the full ranked output; sound[i] (place cases) is CompanionBody._sound for stances[i]; covers[i] is _stance_covers. "
            "walk is _walkable from here restricted to cells within 6 (Chebyshev) of the target, [x,y,z,cost]; walk_total is the full size. "
            "probe_results are direct calls on the listed nodes."
        ),
    )


# ================================================================ 8. scaffold_spots


def body_for(w, wid, pos, *, precise=True, state=None, required=None, scaffold=False, max_drop=None):
    b, _, memory = tcb.body()
    memory.cells = w.fresh(wid)
    b._obs["body"]["position"] = [float(v) for v in pos]
    b.precise_stance = precise
    b.placing_state = state
    b.required_support = to_required(required)
    b.placing_scaffold = scaffold
    return b


def gen_scaffold_spots():
    w = Worlds()
    cases = []
    CB = "tests/test_companion_body.py::"

    def setup_rec(fn, source, wid, pos, precise, state, required, scaffold, seed):
        rec = {"function": fn, "source": source}
        if seed:
            rec["seed"] = seed
        rec.update(world=wid, position=fl3(pos), precise_stance=precise, placing_state=state,
                   required_support=req_json(required), placing_scaffold=scaffold)
        return rec

    def bridge(source, wid, pos, target, reach=4.5, avoid=(), *, precise=True, state=None, required=None, scaffold=False, seed=None):
        b = body_for(w, wid, pos, precise=precise, state=state, required=required, scaffold=scaffold)
        rec = setup_rec("bridge_stances", source, wid, pos, precise, state, required, scaffold, seed)
        rec.update(target=pos3(target), reach=reach, avoid=[pos3(a) for a in avoid])
        try:
            rec["result"] = [pos3(n) for n in b.bridge_stances(tuple(target), reach, {tuple(a) for a in avoid})]
            rec["stances"] = [pos3(n) for n in b.stances(tuple(target), reach, {tuple(a) for a in avoid})]
            rec["placing"] = bool(b._placing(tuple(target)))
        except Exception as e:  # noqa: BLE001
            rec["error"] = type(e).__name__
        cases.append(rec)
        return rec

    def tower(source, wid, pos, target, reach, foot, towerc, *, scaffolding=True, avoid=(), precise=True, state=None, required=None, scaffold=False, seed=None):
        b = body_for(w, wid, pos, precise=precise, state=state, required=required, scaffold=scaffold)
        rec = setup_rec("can_reach_from_tower", source, wid, pos, precise, state, required, scaffold, seed)
        rec.update(target=pos3(target), reach=reach, foot=pos3(foot), tower=[pos3(t) for t in towerc], scaffolding=scaffolding, avoid=[pos3(a) for a in avoid])
        rec.update(attempt(lambda: int(b.can_reach_from_tower(tuple(target), reach, tuple(foot), [tuple(t) for t in towerc], scaffolding=scaffolding, avoid={tuple(a) for a in avoid}))))
        cases.append(rec)

    def prop_stances(source, wid, pos, prop_pos, prop_item, target, target_state, reach=4.5, avoid=(), *, precise=True, state=None, required=None, scaffold=False, seed=None):
        b = body_for(w, wid, pos, precise=precise, state=state, required=required, scaffold=scaffold)
        rec = setup_rec("prop_stances", source, wid, pos, precise, state, required, scaffold, seed)
        rec.update(prop_pos=pos3(prop_pos), prop_item=prop_item, target=pos3(target), target_state=target_state, reach=reach, avoid=[pos3(a) for a in avoid])
        try:
            rec["result"] = [pos3(n) for n in b.prop_stances(tuple(prop_pos), prop_item, tuple(target), target_state, reach, {tuple(a) for a in avoid})]
            rec["stances"] = [pos3(n) for n in b.stances(tuple(target), reach)]
        except Exception as e:  # noqa: BLE001
            rec["error"] = type(e).__name__
        cases.append(rec)

    def prop_here(source, wid, pos, prop_pos, prop_item, target, target_state, reach=4.5, *, precise=True, state=None, required=None, scaffold=False, seed=None):
        b = body_for(w, wid, pos, precise=precise, state=state, required=required, scaffold=scaffold)
        rec = setup_rec("can_place_with_prop_here", source, wid, pos, precise, state, required, scaffold, seed)
        rec.update(prop_pos=pos3(prop_pos), prop_item=prop_item, target=pos3(target), target_state=target_state, reach=reach)
        rec.update(attempt(lambda: bool(b.can_place_with_prop_here(tuple(prop_pos), prop_item, tuple(target), target_state, reach))))
        cases.append(rec)

    # --- roof eave: a tower at (0, 0..5, 0), a plank the eave cell hangs on
    def eave(extra=()):
        cells = base_world(depth=1, lo=-6, hi=6, top=9)
        for y in range(6):
            cells[(0, y, 0)] = SCAFF0
        cells[(0, 6, -1)] = PLANKS
        for p, s in extra:
            cells[p] = s
        return cells

    ew = w.add(eave())
    et = (-1, 6, -1)
    epos = (0.5, 6.0, 0.5)
    bridge(CB + "test_a_cell_out_of_sight_from_the_tower_top_has_a_bridge_stance_beside_it", ew, epos, et)
    bridge(CB + "test_a_cell_out_of_sight_from_the_tower_top_has_a_bridge_stance_beside_it (avoid)", ew, epos, et, avoid=[(-1, 6, 0)])
    bridge(CB + "test_a_bridge_stance_needs_room_for_the_body", w.add(eave([((-1, 7, 0), STONE)])), epos, et)
    bridge("eave, break rule", ew, epos, et, precise=False)
    bridge("eave, scaffolding placed", ew, epos, et, state=M + "scaffolding", scaffold=True)
    bridge("eave, planks", ew, epos, et, state=PLANKS)
    bridge("eave, required the plank", ew, epos, et, required=(0, 6, -1))

    # --- hopper room
    def hopper_room(extra=()):
        cells = {}
        for x in range(-1, 6):
            for z in range(-1, 6):
                for y in range(-1, 5):
                    cells[(x, y, z)] = AIR
                cells[(x, -1, z)] = STONE
                cells[(x, 3, z)] = BIRCH
            for y in range(0, 3):
                cells[(x, y, 0)] = PLANKS
        for p, s in extra:
            cells[p] = s
        return cells

    hw = w.add(hopper_room())
    west = hopper("west")
    prop_stances(CB + "test_prop_stances_and_can_place_with_prop_here_solve_hopper_room", hw, (2.5, 0.0, 2.5), (1, 2, 1), M + "dirt", (2, 2, 1), west, state=west)
    prop_stances(CB + "test_prop_stances_and_can_place_with_prop_here_solve_hopper_room (avoid the first)", hw, (2.5, 0.0, 2.5), (1, 2, 1), M + "dirt", (2, 2, 1), west, avoid=[(2, 0, 2)], state=west)
    prop_here(CB + "test_prop_stances_and_can_place_with_prop_here_solve_hopper_room (here)", hw, (2.5, 0.0, 2.5), (1, 2, 1), M + "dirt", (2, 2, 1), west, state=west)
    prop_here(CB + "test_prop_stances_and_can_place_with_prop_here_solve_hopper_room (west of the prop)", hw, (0.5, 0.0, 2.5), (1, 2, 1), M + "dirt", (2, 2, 1), west, state=west)
    for k, pos in enumerate([(1.5, 0.0, 2.5), (3.5, 0.0, 2.5), (2.5, 0.0, 1.5), (2.5, 0.0, 3.5), (2.5, 0.0, 4.5), (4.5, 0.0, 2.5), (2.2, 0.0, 2.5), (2.8, 0.0, 2.9), (1.5, 0.0, 1.5), (1.4, 1.0, 1.5)]):
        prop_here(f"hopper room, body position {k}", hw, pos, (1, 2, 1), M + "dirt", (2, 2, 1), west, state=west)

    # --- chain tower
    def chain_world():
        cells = {}
        for x in range(-3, 4):
            for z in range(-3, 4):
                for y in range(0, 12):
                    cells[(x, y, z)] = AIR
                cells[(x, -1, z)] = STONE
        cells[(0, 10, 0)] = CHAIN_Y
        return cells

    cw = w.add(chain_world())
    chain_req = [(0, 10, 0), (0, 8, 0)]
    tall = [(-1, h, 0) for h in range(0, 9)]
    short = [(-1, h, 0) for h in range(0, 6)]
    tower(CB + "test_can_reach_from_tower_rejects_eye_above_chain_down_face_and_wrong_side (eye above)", cw, BODY := (0.5, 0.0, 0.5), (0, 9, 0), 4.5, (-1, 9, 0), tall, required=chain_req, state=CHAIN_Y)
    tower(CB + "test_can_reach_from_tower_rejects_eye_above_chain_down_face_and_wrong_side (sound)", cw, BODY, (0, 9, 0), 4.5, (-1, 6, 0), short, required=chain_req, state=CHAIN_Y)
    for foot_y in (5, 7, 8):
        tower(f"chain tower, feet y={foot_y}", cw, BODY, (0, 9, 0), 4.5, (-1, foot_y, 0), [(-1, h, 0) for h in range(0, foot_y)], required=chain_req, state=CHAIN_Y)
    tower("chain tower, solid prop tower", cw, BODY, (0, 9, 0), 4.5, (-1, 6, 0), short, scaffolding=False, required=chain_req, state=CHAIN_Y)
    cc = chain_world()
    for x in range(-3, 4):
        for y in range(0, 6):
            cc[(x, y, 1)] = PLANKS
    cc[(0, 2, -1)] = PLANKS
    ow = w.add(cc)
    tower(CB + "test_can_reach_from_tower_rejects_eye_above_chain_down_face_and_wrong_side (wrong side)", ow, BODY, (0, 2, 0), 4.5, (0, 2, 2), [(0, 0, 2), (0, 1, 2)], state=PLANKS)
    tower("wall, foot in the target cell", ow, BODY, (0, 2, 0), 4.5, (0, 2, 0), [(0, 1, 0)], state=PLANKS)
    tower("wall, foot avoided", ow, BODY, (0, 2, 0), 4.5, (0, 2, -1), [(0, 0, -1), (0, 1, -1)], avoid=[(0, 2, -1)], state=PLANKS)
    tower("wall, outside tower to the near side", ow, BODY, (0, 2, 0), 4.5, (1, 2, -1), [(1, 0, -1), (1, 1, -1)], state=PLANKS)

    # --- seeded
    for i in range(10):  # bridge
        seed = f"{SEED}|scaffold_spots|bridge|{i}"
        r = rng(SEED, "scaffold_spots", "bridge", i)
        cells = base_world(depth=1, top=9)
        th = r.randint(3, 8)
        tx, tz = r.randint(-2, 2), r.randint(-2, 2)
        for y in range(th):
            cells[(tx, y, tz)] = r.choice((SCAFF0, SCAFF1))
        for _ in range(r.randint(2, 8)):
            cells[(r.randint(-5, 5), r.randint(2, 9), r.randint(-5, 5))] = r.choice((PLANKS, STONE, SLAB_B, GLASS))
        wid = w.add(cells)
        target = (tx + r.randint(-3, 3), r.randint(max(2, th - 2), th + 1), tz + r.randint(-3, 3))
        cells_t = w.py[wid]
        if (cells_t.get(target) or {}).get("block") not in ("minecraft:air", None):
            continue
        precise = r.random() < 0.8
        sc = r.random() < 0.3
        bridge("seeded bridge", wid, (tx + 0.5, float(th), tz + 0.5), target, 4.5, [], precise=precise,
               state=r.choice((None, PLANKS, M + "scaffolding", SLAB_T)), required=None, scaffold=sc, seed=seed)
    for i in range(30):  # towers
        seed = f"{SEED}|scaffold_spots|tower|{i}"
        r = rng(SEED, "scaffold_spots", "tower", i)
        cells = base_world(depth=1, top=11)
        for _ in range(r.randint(3, 12)):
            cells[(r.randint(-5, 5), r.randint(0, 9), r.randint(-5, 5))] = r.choice((PLANKS, STONE, SLAB_B, GLASS, FENCE, CHEST))
        target = (r.randint(-2, 2), r.randint(2, 8), r.randint(-2, 2))
        cells[target] = AIR
        wid = w.add(cells)
        fx, fz = target[0] + r.randint(-3, 3), target[2] + r.randint(-3, 3)
        fy = r.randint(max(1, target[1] - 3), target[1] + 1)
        towerc = [(fx, y, fz) for y in range(0, fy)]
        tower("seeded tower", wid, (0.5, 0.0, 0.5), target, 4.5, (fx, fy, fz), towerc, scaffolding=r.random() < 0.7, precise=r.random() < 0.85,
              state=r.choice((None, PLANKS, SLAB_B, stairs("north", "top"), M + "scaffolding")), required=None, scaffold=r.random() < 0.2, seed=seed)
    for i in range(6):  # props
        seed = f"{SEED}|scaffold_spots|prop|{i}"
        r = rng(SEED, "scaffold_spots", "prop", i)
        extra = []
        for _ in range(r.randint(0, 3)):
            extra.append(((r.randint(0, 4), r.randint(0, 2), r.randint(1, 4)), r.choice((PLANKS, STONE, SLAB_B, FENCE))))
        wid = w.add(hopper_room(extra))
        target = (r.randint(1, 4), r.randint(0, 2), r.randint(1, 3))
        d = r.choice(((1, 0), (-1, 0), (0, 1), (0, -1)))
        prop = (target[0] + d[0], target[1], target[2] + d[1])
        ts = r.choice((hopper("west"), hopper("east"), hopper("south"), hopper("north"), hopper("down"), PLANKS, SLAB_T, stairs("north", "bottom")))
        pi = r.choice((M + "dirt", M + "cobblestone", PLANKS))
        spos = (r.randint(0, 4) + 0.5, 0.0, r.randint(1, 4) + 0.5)
        prop_stances("seeded prop_stances", wid, spos, prop, pi, target, ts, 4.5, [], state=ts, seed=seed)
        for k in range(4):
            pos = (r.randint(0, 4) + r.choice((0.5, 0.2, 0.8)), 0.0, r.randint(1, 4) + r.choice((0.5, 0.3)))
            prop_here("seeded can_place_with_prop_here", wid, pos, prop, pi, target, ts, 4.5, state=ts, seed=seed)
    from collections import Counter

    print("scaffold_spots cases", len(cases), dict(Counter(k["function"] for k in cases)), "errors", sum(1 for k in cases if "error" in k))
    finish(
        "scaffold_spots",
        "CompanionBody.bridge_stances(target, reach, avoid=()); can_reach_from_tower(target, reach, foot, tower, *, scaffolding=True, avoid=()) -> int; prop_stances(prop_pos, prop_item, target, target_state, reach, avoid=()); can_place_with_prop_here(prop_pos, prop_item, target, target_state, reach)",
        cases, w, seed_prefix=f"{SEED}|scaffold_spots|<kind>|<index>",
        note="each case has its own 'function'; body = tests body(), memory.cells = the world, position set to the case's float position (can_place_with_prop_here uses it for _overlaps and the eye); bridge and prop cases also record stances(target, reach)",
    )


# ================================================================ 9. free_spot


def gen_free_spot():
    w = Worlds()
    cases = []
    floor_choices = [
        STONE, STONE, STONE, DIRT, CHEST, st("red_shulker_box", facing="up"), st("trapped_chest", facing="east", type="single", waterlogged="false"),
        st("ender_chest", facing="south", waterlogged="false"), st("orange_tulip"), GRASS, SLAB_B, SLAB_T, WATER, AIR, TORCH,
        st("crafting_table"), st("white_carpet"), SCAFF0, FENCE, st("oak_trapdoor", facing="north", half="bottom", open="false", powered="false", waterlogged="false"),
        st("poppy"), st("snow", layers="1"), st("lily_pad"), st("cave_air"),
    ]
    mid_choices = [AIR] * 8 + [st("cave_air"), st("void_air"), GRASS, TORCH, STONE, WATER, st("poppy"), SLAB_B, st("snow", layers="1")]
    for i in range(64):
        seed = f"{SEED}|free_spot|{i}"
        r = rng(SEED, "free_spot", i)
        cx, cy, cz = r.randint(-40, 40), r.randint(5, 90), r.randint(-40, 40)
        cells = {}
        for dx in range(-3, 4):
            for dz in range(-3, 4):
                p = (cx + dx, cy, cz + dz)
                cells[(p[0], p[1] - 1, p[2])] = r.choice(floor_choices)
                cells[p] = r.choice(mid_choices)
                cells[(p[0], p[1] + 1, p[2])] = r.choice(mid_choices) if r.random() < 0.3 else AIR
                cells[(p[0], p[1] - 2, p[2])] = STONE
        for p in list(cells):
            if r.random() < 0.04:
                cells[p] = None
        wid = w.add(cells)
        pyc = w.py[wid]
        center = None if i % 2 == 0 else (cx + r.randint(-1, 1), cy, cz + r.randint(-1, 1))
        here = (cx + r.randint(-1, 1), cy, cz + r.randint(-1, 1)) if r.random() < 0.7 else (cx + r.randint(-3, 3), cy + r.randint(-1, 1), cz + r.randint(-3, 3))
        skip = []
        for _ in range(r.choice((0, 0, 1, 3, 6))):
            base = center or here
            skip.append((base[0] + r.randint(-2, 2), base[1], base[2] + r.randint(-2, 2)))
        if i % 9 == 8:  # a free spot nowhere: every floor a chest
            for dx in range(-3, 4):
                for dz in range(-3, 4):
                    cells[(cx + dx, cy - 1, cz + dz)] = CHEST
            wid = w.add(cells)
            pyc = w.py[wid]
        body = types.SimpleNamespace()
        body.position = lambda here=here: here
        body.world = lambda x, y, z, pyc=pyc: (pyc.get((x, y, z)) or {}).get("state")
        body.has_face = lambda x, y, z, pyc=pyc: cb._clickable(pyc.get((x, y, z)))
        fake = types.SimpleNamespace(body=body)
        fake._face = types.MethodType(_Exec._face, fake)
        rec = {"seed": seed, "world": wid, "position": pos3(here), "skip": [pos3(s) for s in skip], "center": None if center is None else pos3(center)}
        try:
            out = _Exec.free_spot(fake, skip, center=center)
            rec["result"] = None if out is None else pos3(out)
        except Exception as e:  # noqa: BLE001
            rec["error"] = type(e).__name__
        cases.append(rec)
    print("free_spot found", sum(1 for k in cases if k.get("result")), "of", len(cases))
    finish(
        "free_spot",
        "mclab.gather_runner._Exec.free_spot(self, skip=(), *, center=None) -> Pos | None, called unbound on a fake self whose body has position(), world(x,y,z) (the cell's canonical state or None) and has_face(x,y,z) = companion_body._clickable(cell_of(state))",
        cases, w, seed_prefix=f"{SEED}|free_spot|<index>",
        note="position is the body's cell (position() result); _face reads body.has_face (the sensor rule); the name-based fallback is not recorded",
    )


if __name__ == "__main__":
    gen_click_gives()
    gen_takes_block()
    gen_clickable_from()
    gen_places_from()
    gen_interacts()
    gen_standable()
    gen_scaffold_spots()
    gen_free_spot()
    gen_stances()
