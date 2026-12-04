"""Topic 6: scaffolding rules (mclab.scaffolding, build_plan tower/bridge/prop/sealed/cleanup)."""

from __future__ import annotations

import copy

import common as c
import test_build_plan as tbp
from common import FIXTURES, fixture_name, load_build, rng, write
from test_build_plan import (
    AIR,
    BLOCKS,
    COBBLE,
    DOOR_LO,
    DOOR_UP,
    PANE,
    PLANKS,
    SCAFFOLD,
    STAIR,
    make_build,
)

from mclab import build_plan as bp
from mclab import scaffolding as sc
from mclab.build_plan import Template

FACT4 = ("item", "gravity", "needs_support", "full_cube")
PACK = c.blocks_pack().blocks
PACK4 = {i: {k: f[k] for k in FACT4 if k in f} for i, f in sorted(PACK.items())}
LEAVES = "minecraft:oak_leaves[distance=4,persistent=false,waterlogged=false]"
SLAB_TOP = "minecraft:oak_slab[type=top,waterlogged=false]"
SLAB_BOT = "minecraft:oak_slab[type=bottom,waterlogged=false]"
WATER = "minecraft:water[level=0]"
HOPPER_W = "minecraft:hopper[enabled=true,facing=west]"
HOPPER_E = "minecraft:hopper[enabled=true,facing=east]"
LANTERN_H = "minecraft:lantern[hanging=true,waterlogged=false]"
LANTERN_S = "minecraft:lantern[hanging=false,waterlogged=false]"
CHAIN = "minecraft:iron_chain[axis=y,waterlogged=false]"

# ---- world specs: a flat world (tests' flat_world) plus overrides; null = unknown -----------


def flat_spec(lo=-2, hi=8, floor_y=-1, overrides=()):
    return {
        "flat": {"lo": lo, "hi": hi, "floor_y": floor_y, "floor": "minecraft:stone", "fill": AIR},
        "overrides": [[*c.pos(p), s] for p, s in overrides],
    }


def build_world(spec):
    f = spec["flat"]
    w = {}
    for x in range(f["lo"], f["hi"]):
        for z in range(f["lo"], f["hi"]):
            for y in range(f["floor_y"], f["hi"]):
                w[(x, y, z)] = f["floor"] if y == f["floor_y"] else f["fill"]
    for x, y, z, s in spec["overrides"]:
        if s is None:
            w.pop((x, y, z), None)
        else:
            w[(x, y, z)] = s
    return w


def ov(*pairs):
    return list(pairs)


def tower_spec(top=5, hi=12, extra=()):
    return flat_spec(-2, hi, -1, [((0, y, 0), SCAFFOLD) for y in range(top + 1)] + list(extra))


OBSTACLES = [PLANKS, COBBLE, "minecraft:dirt", STAIR, SLAB_TOP, SLAB_BOT, LEAVES, WATER, SCAFFOLD, "minecraft:sand",
             "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]"]


def random_spec(rnd, hi_range=(8, 14), density=0.06, void=0.01, floor_y=-1):
    hi = rnd.randint(*hi_range)
    ovs = []
    for _ in range(int(density * (hi + 3) ** 2 * hi / 3)):
        p = (rnd.randint(-2, hi - 1), rnd.randint(floor_y + 1, hi - 1), rnd.randint(-2, hi - 1))
        ovs.append((p, rnd.choice(OBSTACLES)))
    for _ in range(int(void * (hi + 3) ** 2 * hi)):
        p = (rnd.randint(-2, hi - 1), rnd.randint(floor_y, hi - 1), rnd.randint(-2, hi - 1))
        ovs.append((p, None))
    if rnd.random() < 0.3:  # a pillar of stone, a pit
        x, z = rnd.randint(-1, hi - 2), rnd.randint(-1, hi - 2)
        for y in range(floor_y, floor_y + rnd.randint(1, 4)):
            ovs.append(((x, y, z), "minecraft:stone"))
    if rnd.random() < 0.3:
        x, z = rnd.randint(-1, hi - 2), rnd.randint(-1, hi - 2)
        for y in range(floor_y, floor_y - 1, -1):
            ovs.append(((x, y, z), AIR))
    return flat_spec(-2, hi, floor_y, ovs)


def rand_pos(rnd, spec, y_lo=0, y_hi=None):
    hi = spec["flat"]["hi"]
    return (rnd.randint(-1, hi - 2), rnd.randint(y_lo, y_hi if y_hi is not None else hi - 2), rnd.randint(-1, hi - 2))


def rand_reserved(rnd, spec, near=None, n=None):
    hi = spec["flat"]["hi"]
    cells = set()
    for _ in range(n if n is not None else rnd.randint(0, 12)):
        cells.add((rnd.randint(-1, hi - 2), rnd.randint(0, hi - 2), rnd.randint(-1, hi - 2)))
    if near is not None and rnd.random() < 0.6:
        x, y, z = near
        for v in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1)):
            if rnd.random() < 0.6:
                cells.add((x + v[0], y, z + v[2]))
    return cells


def blk(ref):
    """ref: 'test' (tests' BLOCKS), 'pack' (block_facts.json 4-key facts), or dict overlay on test."""
    if ref == "test":
        return BLOCKS
    if ref == "pack":
        return PACK4
    return {**BLOCKS, **ref}


def blk_doc(ref):
    return ref if isinstance(ref, str) else {"base": "test", "overlay": ref}


def fn_doc(name, sig):
    return f"{name}{sig}"


def pl(cells):
    return c.ser(list(cells))


def at(w):
    return lambda *p: w.get(p)


cases = {}

# ============================ mclab.scaffolding ===========================================


def sc_case(src, scaff, sturdy, removed=(), probes=(), seed=None):
    scaff, sturdy = set(scaff), set(sturdy)
    f = lambda p: p in sturdy  # noqa: E731
    d = sc.distances(scaff, f)
    return {
        "seed": seed,
        "source": src,
        "scaffolds": c.ser(sorted(scaff)),
        "sturdy_below_true_for": c.ser(sorted(sturdy)),
        "distances": [[*c.pos(p), d[p]] for p in sorted(d)],
        "roots": c.ser(sc.roots(scaff, f)),
        "removed": c.ser(sorted(removed)),
        "survivors": c.ser(sc.survivors(scaff, f, removed=removed)),
        "can_place": [[*c.pos(q), sc.can_place(q, scaff, f)] for q in probes],
    }


def tw(n, x=0, z=0, y=0):
    return {(x, y + i, z) for i in range(n)}


def ground_set(scaff, y=0):
    return {p for p in scaff if p[1] == y}


sc_rows = []
col = tw(4)
sc_rows.append(sc_case("test_a_tower_stands_on_the_ground_and_is_one_root", col, ground_set(col)))
sc_rows.append(sc_case("test_breaking_the_root_brings_down_the_whole_tower", col, ground_set(col), removed=[(0, 0, 0)]))
sc_rows.append(sc_case("test_breaking_the_root... (top only)", col, ground_set(col), removed=[(0, 3, 0)]))
column = tw(3); bridge = {(i, 2, 0) for i in range(1, 7)}; too_long = bridge | {(7, 2, 0)}
sc_rows.append(sc_case("test_a_bridge_hangs_from_its_column_up_to_six_blocks", column | bridge, ground_set(column | bridge),
                       probes=[(7, 2, 0)]))
sc_rows.append(sc_case("test_a_bridge_hangs... too long", column | too_long, ground_set(column | too_long),
                       probes=[(6, 2, 0), (7, 2, 0)]))
sc_rows.append(sc_case("test_a_bridge_hangs... can_place 6", column | {(i, 2, 0) for i in range(1, 6)},
                       ground_set(column | {(i, 2, 0) for i in range(1, 6)}), probes=[(6, 2, 0)]))
col3, br2 = tw(3), {(1, 2, 0), (2, 2, 0)}
sc_rows.append(sc_case("test_the_bridge_falls_with_its_column", col3 | br2, ground_set(col3 | br2), removed=[(0, 0, 0)]))
other = tw(3, x=3)
sc_rows.append(sc_case("test_a_second_support_keeps_the_bridge_up", col3 | other | br2, ground_set(col3 | other | br2), removed=[(0, 0, 0)]))
for i in range(30):
    seed = f"scaffolding-v1|{i}"
    rnd = rng(seed)
    cells = set()
    for _ in range(rnd.randint(1, 3)):  # towers
        x, z = rnd.randint(-4, 8), rnd.randint(-2, 2)
        cells |= tw(rnd.randint(1, 8), x, z, 0)
    for _ in range(rnd.randint(0, 3)):  # bridges
        x0, y, z = rnd.randint(-4, 6), rnd.randint(1, 7), rnd.randint(-2, 2)
        cells |= {(x0 + k, y, z) for k in range(rnd.randint(1, 9))}
    for _ in range(rnd.randint(0, 6)):
        cells.add((rnd.randint(-4, 10), rnd.randint(0, 8), rnd.randint(-2, 2)))
    sturdy = {p for p in cells if p[1] == 0 or rnd.random() < 0.05}
    removed = rnd.sample(sorted(cells), min(len(cells), rnd.randint(0, 3)))
    probes = [(rnd.randint(-4, 10), rnd.randint(0, 8), rnd.randint(-2, 2)) for _ in range(5)]
    sc_rows.append(sc_case("seeded", cells, sturdy, removed, probes, seed))
cases["scaffolding"] = {
    "functions": [
        "mclab.scaffolding.distances(scaffolds, sturdy_below) -> dict[Pos,int] (recorded sorted [x,y,z,d])",
        "mclab.scaffolding.survivors(scaffolds, sturdy_below, removed=()) -> set[Pos]",
        "mclab.scaffolding.roots(scaffolds, sturdy_below) -> list[Pos] (sorted)",
        "mclab.scaffolding.can_place(pos, scaffolds, sturdy_below) -> bool"],
    "constants": {"BLOCK": sc.BLOCK, "UNSTABLE": sc.UNSTABLE},
    "sturdy_below": "sturdy_below(p) is True exactly for the cells in sturdy_below_true_for (the cell under p is solid and not scaffolding)",
    "rows": sc_rows}

# ============================ _column_scaffold / _scaffold_pos =============================

col_rows = []
for i in range(40):
    seed = f"column-scaffold-v1|{i}"
    rnd = rng(seed)
    spec = random_spec(rnd)
    w = build_world(spec)
    x, z = rnd.randint(-1, spec["flat"]["hi"] - 2), rnd.randint(-1, spec["flat"]["hi"] - 2)
    top = rnd.randint(0, spec["flat"]["hi"] - 2)
    reserved = rand_reserved(rnd, spec, (x, top, z), 6)
    for scaff in (True, False):
        col_rows.append({"seed": seed, "world": spec, "x": x, "z": z, "top": top, "reserved": pl(sorted(reserved)),
                         "scaffolding": scaff, "blocks": "pack",
                         "result": c.ser(bp._column_scaffold(x, z, top, at(w), PACK4, reserved, scaffolding=scaff))})
cases["column_scaffold"] = {
    "function": "mclab.build_plan._column_scaffold(x, z, top, world, blocks, reserved, *, scaffolding=True) -> Pos | None",
    "constants": {"MAX_SCAFFOLD_DEPTH": bp.MAX_SCAFFOLD_DEPTH},
    "world_spec": "flat world: x,z in [lo,hi), y in [floor_y,hi): floor at floor_y, fill above; then overrides applied in order (null = delete = unknown)",
    "blocks_sets": {"test": BLOCKS, "pack": "golden/blocks/block_facts.json (item,gravity,needs_support,full_cube)"},
    "rows": col_rows}

pos_rows = []
w = tbp.flat_world()
spec = flat_spec()
reserved = {(1, y, 1) for y in range(3)}
for kw, src in (({}, "test_scaffold_never_goes_into_template_cells"), ({"reserved": reserved, "sideways": True}, "same, sideways"),
                ({"reserved": reserved}, "same, plain")):
    pos_rows.append({"seed": None, "source": src, "world": spec, "pos": [1, 3, 1], "reserved": pl(sorted(kw.get("reserved", ()))),
                     "sideways": kw.get("sideways", False), "level": False, "scaffolding": True, "blocks": "test",
                     "result": c.ser(bp._scaffold_pos((1, 3, 1), at(w), BLOCKS, kw.get("reserved", frozenset()), sideways=kw.get("sideways", False)))})
for i in range(50):
    seed = f"scaffold-pos-v1|{i}"
    rnd = rng(seed)
    spec = random_spec(rnd)
    w = build_world(spec)
    pos = rand_pos(rnd, spec, 0)
    reserved = rand_reserved(rnd, spec, pos)
    sideways, level, scaff = rnd.random() < 0.6, rnd.random() < 0.3, rnd.random() < 0.7
    pos_rows.append({"seed": seed, "world": spec, "pos": c.pos(pos), "reserved": pl(sorted(reserved)), "sideways": sideways,
                     "level": level, "scaffolding": scaff, "blocks": "pack",
                     "result": c.ser(bp._scaffold_pos(pos, at(w), PACK4, reserved, sideways=sideways, level=level, scaffolding=scaff))})
cases["scaffold_pos"] = {
    "function": "mclab.build_plan._scaffold_pos(pos, world, blocks, reserved=frozenset(), sideways=False, level=False, scaffolding=True) -> Pos | None",
    "rows": pos_rows}

# ============================ tower_cells ===================================================


def make_rule(rule):
    if rule is None:
        return None
    if rule["kind"] == "by_foot_y":
        return lambda foot, cells: rule["scores"].get(str(foot[1]), rule["default"])
    if rule["kind"] == "constant":
        return lambda foot, cells: rule["score"]
    if rule["kind"] == "max_cells":
        return lambda foot, cells: rule["score"] if len(cells) <= rule["n"] else 0
    raise ValueError(rule)


def tower_case(src, spec, pos, reserved=(), blocks="test", seed=None, **kw):
    w = build_world(spec)
    rule = kw.pop("can_reach", None)
    calls = []
    fn = make_rule(rule)
    reach = None
    if fn is not None:
        def reach(foot, cells):
            s = fn(foot, cells)
            calls.append([c.pos(foot), pl(cells), s])
            return s
    out = bp.tower_cells(pos, at(w), blk(blocks), frozenset(reserved), can_reach=reach, **kw)
    row = {"seed": seed, "source": src, "world": spec, "pos": c.pos(pos), "reserved": pl(sorted(reserved)),
           "blocks": blk_doc(blocks), "roof": kw.get("roof", False), "scaffolding": kw.get("scaffolding", True),
           "allow_roof_lift": kw.get("allow_roof_lift", True), "can_reach_rule": rule, "result": c.ser(out)}
    if rule is not None:
        row["can_reach_calls"] = calls
    return row


tower_rows = []
t_blocks_stairs = {"minecraft:oak_stairs": {"item": "minecraft:oak_stairs", "full_cube": False},
                   "minecraft:oak_slab": {"item": "minecraft:oak_slab", "full_cube": False}}
tower_rows.append(tower_case("test_a_tower_reaches_a_gable_lantern_eleven_up", flat_spec(hi=16), (3, 11, 3)))
res = {(4, 3, 4), (5, 3, 4), (3, 3, 4), (4, 3, 5), (4, 3, 3), (5, 4, 4), (3, 4, 4), (4, 4, 5), (4, 4, 3)}
tower_rows.append(tower_case("test_tower_cells_finds_nearby_roof_column (no roof)", flat_spec(hi=10), (4, 4, 4), res))
tower_rows.append(tower_case("test_tower_cells_finds_nearby_roof_column (roof)", flat_spec(hi=10), (4, 4, 4), res, roof=True))
floor_ov = [((x, 3, z), PLANKS) for x in range(-2, 6) for z in range(-2, 6)]
head = flat_spec(hi=6, overrides=floor_ov)
tower_rows.append(tower_case("test_a_tower_top_needs_room_for_the_head", head, (3, 2, 3)))
tower_rows.append(tower_case("test_a_tower_top_needs_room_for_the_head (roof)", head, (3, 2, 3), roof=True))
head2 = flat_spec(hi=6, overrides=floor_ov + [((4, 3, 3), AIR)])
tower_rows.append(tower_case("test_a_tower_top_needs_room_for_the_head (hole)", head2, (3, 2, 3)))
tower_rows.append(tower_case("test_a_dirt_tower_top... scaffolding", head, (3, 1, 3)))
tower_rows.append(tower_case("test_a_dirt_tower_top... dirt", head, (3, 1, 3), scaffolding=False))
tower_rows.append(tower_case("test_a_dirt_tower_top... dirt with hole", head2, (3, 1, 3), scaffolding=False))
stairs_ov = [((3 + dx, 1, 3 + dz), "minecraft:oak_stairs[facing=north,half=bottom]") for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))]
st = flat_spec(hi=8, overrides=stairs_ov)
tower_rows.append(tower_case("test_tower_cells_rejects_non_sturdy_stairs (scaffolding)", st, (3, 4, 3), blocks=t_blocks_stairs))
tower_rows.append(tower_case("test_tower_cells_rejects_non_sturdy_stairs (dirt)", st, (3, 4, 3), blocks=t_blocks_stairs, scaffolding=False))
st2 = flat_spec(hi=8, overrides=stairs_ov + [((4, 1, 3), SLAB_TOP)])
tower_rows.append(tower_case("test_tower_cells_rejects_non_sturdy_stairs (top slab)", st2, (3, 4, 3), blocks=t_blocks_stairs))
lv = flat_spec(hi=8, overrides=[((3 + dx, 1, 3 + dz), LEAVES) for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))])
tower_rows.append(tower_case("test_scaffolding_never_stands_on_leaves", lv, (3, 4, 3), blocks={"minecraft:oak_leaves": {"item": "minecraft:oak_leaves", "full_cube": True}}))
around = {(4, 6, 3), (2, 6, 3), (3, 6, 4)}
tower_rows.append(tower_case("test_tower_cells_use_the_margin_but_never_template_cells", flat_spec(hi=14), (3, 6, 3), around))
tower_rows.append(tower_case("... plus all four neighbours reserved", flat_spec(hi=14), (3, 6, 3), around | {(3, 6, 2)}))
tower_rows.append(tower_case("... beyond MAX_TOWER", flat_spec(hi=14), (3, 20, 3), around))


def chain_reach_rule():
    return {"kind": "by_foot_y", "scores": {"5": 1, "6": 2, "7": 2, "8": 2, "9": 2}, "default": 0}


tower_rows.append(tower_case("test_tower_cells_with_can_reach_picks_shortest_sound_height", flat_spec(hi=16), (3, 10, 3),
                             roof=True, can_reach=chain_reach_rule(), allow_roof_lift=False))
tower_rows.append(tower_case("test_tower_cells_with_can_reach ... nothing reachable", flat_spec(hi=16), (3, 10, 3), roof=True,
                             can_reach={"kind": "constant", "score": 0}, allow_roof_lift=False))
for i in range(60):
    seed = f"tower-cells-v1|{i}"
    rnd = rng(seed)
    spec = random_spec(rnd, hi_range=(10, 18), density=0.04)
    pos = rand_pos(rnd, spec, 1, 14)
    reserved = rand_reserved(rnd, spec, pos)
    rule = rnd.choice([None, None,
                       {"kind": "by_foot_y", "scores": {str(y): rnd.choice([0, 1, 2]) for y in range(0, 16)}, "default": 0},
                       {"kind": "constant", "score": rnd.choice([1, 2])},
                       {"kind": "max_cells", "n": rnd.randint(1, 10), "score": rnd.choice([1, 2])}])
    tower_rows.append(tower_case("seeded", spec, pos, reserved, blocks="pack", seed=seed, roof=rnd.random() < 0.5,
                                 scaffolding=rnd.random() < 0.7, allow_roof_lift=rnd.random() < 0.7, can_reach=rule))
cases["tower_cells"] = {
    "function": "mclab.build_plan.tower_cells(pos, world, blocks, reserved=frozenset(), *, roof=False, scaffolding=True, can_reach=None, allow_roof_lift=True) -> list[Pos]",
    "constants": {"MAX_TOWER": bp.MAX_TOWER},
    "can_reach_rule": "can_reach(foot, cells) -> int score: by_foot_y: scores[str(foot.y)] or default; constant: score; max_cells: score if len(cells)<=n else 0. can_reach_calls lists every call in order as [foot, cells, score].",
    "rows": tower_rows}

# ============================ bridge_cells / _scaffold_distance ==============================

br_rows = []


def bridge_case(src, spec, floor, reserved=(), max_len=None, blocks="test", seed=None):
    w = build_world(spec)
    kw = {} if max_len is None else {"max_len": max_len}
    out = bp.bridge_cells(floor, at(w), blk(blocks), frozenset(reserved), **kw)
    return {"seed": seed, "source": src, "world": spec, "floor": c.pos(floor), "reserved": pl(sorted(reserved)),
            "max_len": max_len if max_len is not None else sc.UNSTABLE - 1, "blocks": blk_doc(blocks), "result": c.ser(out)}


ts = tower_spec()
br_rows.append(bridge_case("test_a_floor_beside_a_tower_top_is_one_scaffolding_block_off_it", ts, (1, 5, 0)))
for fl in ((3, 5, 0), (6, 5, 0), (7, 5, 0)):
    br_rows.append(bridge_case("test_a_bridge_runs_root_side_first...", ts, fl))
br_rows.append(bridge_case("test_a_bridge_goes_round_template_cells", ts, (2, 5, 0), {(1, 5, 0)}))
br_rows.append(bridge_case("test_a_bridge_goes_round_template_cells (floor reserved)", ts, (2, 5, 0), {(2, 5, 0)}))
br_rows.append(bridge_case("test_a_bridge_leaves_only_from_a_tower_top (mid column)", ts, (1, 3, 0)))
br_rows.append(bridge_case("test_a_bridge_leaves_only_from_a_tower_top (no headroom)", tower_spec(extra=[((1, 7, 0), PLANKS)]), (1, 5, 0)))
earlier = tower_spec(extra=[((x, 5, 0), SCAFFOLD) for x in (1, 2, 3)] + [((0, 6, 0), AIR)])
br_rows.append(bridge_case("test_a_bridge_counts_the_distance_its_root_already_hangs_at", earlier, (6, 5, 0)))
br_rows.append(bridge_case("test_a_bridge_counts_the_distance_its_root_already_hangs_at (7)", earlier, (7, 5, 0)))
br_rows.append(bridge_case("test_no_bridge_over_unknown_or_solid_cells (unknown)", tower_spec(extra=[((1, 5, 0), None)]), (1, 5, 0)))
br_rows.append(bridge_case("test_no_bridge_over_unknown_or_solid_cells (solid)", tower_spec(extra=[((1, 5, 0), PLANKS)]), (1, 5, 0)))
for i in range(40):
    seed = f"bridge-v1|{i}"
    rnd = rng(seed)
    top = rnd.randint(2, 7)
    extras = []
    for _ in range(rnd.randint(0, 3)):  # a second tower or an earlier bridge
        if rnd.random() < 0.5:
            x, z = rnd.randint(1, 8), rnd.randint(-1, 3)
            extras += [((x, y, z), SCAFFOLD) for y in range(rnd.randint(1, top + 1))]
        else:
            y = rnd.randint(1, top)
            extras += [((x, y, 0), SCAFFOLD) for x in range(1, rnd.randint(2, 6))]
    for _ in range(rnd.randint(0, 8)):
        extras.append(((rnd.randint(1, 9), rnd.randint(0, top + 3), rnd.randint(-1, 3)), rnd.choice([PLANKS, COBBLE, WATER, AIR, None, SLAB_TOP])))
    spec = tower_spec(top, 14, extras)
    floor = (rnd.randint(0, 9), top if rnd.random() < 0.8 else rnd.randint(1, top + 1), rnd.choice([0, 0, 0, 1, -1, 2]))
    reserved = rand_reserved(rnd, spec, floor, 4)
    br_rows.append(bridge_case("seeded", spec, floor, reserved, rnd.choice([None, None, 3, 6, 8]), "pack", seed))
cases["bridge_cells"] = {
    "function": "mclab.build_plan.bridge_cells(floor, world, blocks, reserved=frozenset(), max_len=UNSTABLE-1) -> list[Pos] (floor first, then toward the root)",
    "tower_world": "tower_spec: flat world lo=-2..hi, floor y=-1 stone, scaffolding column at (0, 0..top, 0)",
    "rows": br_rows}

sd_rows = []
for i in range(25):
    seed = f"scaffold-distance-v1|{i}"
    rnd = rng(seed)
    spec = tower_spec(rnd.randint(1, 7), 14, [((x, rnd.randint(1, 6), rnd.randint(-1, 2)), SCAFFOLD) for x in range(rnd.randint(1, 6), rnd.randint(7, 10))]
                      + [((rnd.randint(-1, 9), rnd.randint(0, 6), rnd.randint(-1, 3)), rnd.choice([SCAFFOLD, PLANKS, SLAB_TOP, LEAVES])) for _ in range(8)])
    w = build_world(spec)
    roots_ = sorted(p for p, s in w.items() if s == SCAFFOLD)
    root = rnd.choice(roots_)
    sd_rows.append({"seed": seed, "world": spec, "root": c.pos(root), "blocks": "pack",
                    "result": bp._scaffold_distance(root, at(w), PACK4)})
cases["scaffold_distance"] = {
    "function": "mclab.build_plan._scaffold_distance(root, world, blocks) -> int", "constants": {"_DISTANCE_FLOOD": bp._DISTANCE_FLOOD}, "rows": sd_rows}

# ============================ prop_cells =======================================================

prop_rows = []


def prop_case(src, spec, pos, state, blocks="test", seed=None):
    w = build_world(spec)
    return {"seed": seed, "source": src, "world": spec, "pos": c.pos(pos), "state": state, "blocks": blk_doc(blocks),
            "result": c.ser(bp.prop_cells(pos, state, at(w), blk(blocks)))}


hop = {"minecraft:hopper": {"item": "minecraft:hopper"}}
ws = flat_spec(hi=6, overrides=[((2, 2, 0), PLANKS), ((1, 2, 0), PLANKS)])
prop_rows.append(prop_case("test_prop_cells... west hopper", ws, (2, 2, 1), HOPPER_W, hop))
prop_rows.append(prop_case("test_prop_cells... east hopper", ws, (1, 2, 1), HOPPER_E, hop))
ws2 = flat_spec(hi=6, overrides=[((2, 2, 0), PLANKS), ((1, 2, 0), PLANKS), ((2, 2, 1), HOPPER_W)])
prop_rows.append(prop_case("test_prop_cells... once one hopper stands", ws2, (1, 2, 1), HOPPER_E, hop))
prop_rows.append(prop_case("test_prop_cells... top slab over a floor", ws2, (4, 0, 4), SLAB_TOP))
ws3 = flat_spec(hi=6, overrides=[((2, 2, 0), PLANKS), ((1, 2, 0), PLANKS), ((2, 2, 1), HOPPER_W), ((5, 0, 4), PLANKS)])
prop_rows.append(prop_case("test_prop_cells... top slab beside a block", ws3, (4, 0, 4), SLAB_TOP))
prop_rows.append(prop_case("test_prop_cells... hanging lantern never props", ws3, (4, 2, 4), LANTERN_H))
PROP_STATES = [HOPPER_W, HOPPER_E, "minecraft:hopper[enabled=true,facing=down]", "minecraft:hopper[enabled=true,facing=north]",
               SLAB_TOP, SLAB_BOT, "minecraft:oak_slab[type=double,waterlogged=false]", STAIR,
               "minecraft:oak_stairs[facing=east,half=top,shape=straight,waterlogged=false]", LANTERN_H, LANTERN_S,
               "minecraft:wall_torch[facing=east]", "minecraft:torch", "minecraft:sand", "minecraft:gravel", PLANKS,
               "minecraft:oak_trapdoor[facing=north,half=top,open=false,powered=false,waterlogged=false]",
               "minecraft:oak_trapdoor[facing=south,half=bottom,open=false,powered=false,waterlogged=false]",
               "minecraft:oak_log[axis=x]", "minecraft:oak_log[axis=z]", "minecraft:chest[facing=north,type=single,waterlogged=false]",
               "minecraft:dispenser[facing=up,triggered=false]", "minecraft:observer[facing=east,powered=false]",
               "minecraft:barrel[facing=up,open=false]", "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]",
               "minecraft:iron_chain[axis=y,waterlogged=false]", "minecraft:oak_fence_gate[facing=north,in_wall=false,open=false,powered=false]",
               "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]", "minecraft:ladder[facing=north,waterlogged=false]",
               "minecraft:piston[extended=false,facing=north]", "minecraft:stone_button[face=floor,facing=north,powered=false]"]
for i in range(70):
    seed = f"prop-v1|{i}"
    rnd = rng(seed)
    spec = random_spec(rnd, (6, 9), 0.05, 0.005)
    state = rnd.choice(PROP_STATES)
    pos = rand_pos(rnd, spec, 0, 4)
    prop_rows.append(prop_case("seeded", spec, pos, state, "pack", seed))
cases["prop_cells"] = {
    "function": "mclab.build_plan.prop_cells(pos, state, world, blocks) -> list[Pos]",
    "constants": {"_PROP_FRACS": list(bp._PROP_FRACS)}, "rows": prop_rows}

# ============================ sealed_air ========================================================

sealed_rows = []


def sealed_case(src, t, blocks, seed=None, tdoc=None):
    b = None if blocks is None else blk(blocks)
    out = bp.sealed_air(t, b)
    return {"seed": seed, "source": src, "template": tdoc or {"origin": c.pos(t.origin), "size": list(t.size), "cells": c.world_cells(t.cells)},
            "blocks": blk_doc(blocks) if blocks is not None else None, "result": c.ser(out)}


cells = {}
for x in range(5):
    for z in range(5):
        cells[(x, 0, z)] = PLANKS; cells[(x, 3, z)] = PLANKS; cells[(x, 5, z)] = PLANKS
for x in range(5):
    for y in (1, 2, 4):
        cells[(x, y, 0)] = PLANKS; cells[(x, y, 4)] = PLANKS
for z in range(5):
    for y in (1, 2, 4):
        cells[(0, y, z)] = PLANKS; cells[(4, y, z)] = PLANKS
cells[(2, 1, 0)], cells[(2, 2, 0)] = DOOR_LO, DOOR_UP
t = Template.from_build(make_build(cells, (5, 6, 5)), (0, 0, 0))
sealed_rows.append(sealed_case("test_sealed_air_marks_enclosed_attic_cavity", t, "test"))
sealed_rows.append(sealed_case("same, blocks=None", t, None))
for fp in FIXTURES:
    name = fixture_name(fp)
    origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
    tt = Template.from_build(load_build(fp), origin, 0, False)
    for ref in ("pack", None):
        sealed_rows.append(sealed_case(f"fixture {fp.name}", tt, ref, tdoc={"fixture": fp.name, "origin": list(origin)}))
for i in range(25):
    seed = f"sealed-v1|{i}"
    rnd = rng(seed)
    nx, ny, nz = rnd.randint(3, 7), rnd.randint(3, 8), rnd.randint(3, 7)
    cs = {}
    for x in range(nx):
        for y in range(ny):
            for z in range(nz):
                shell = x in (0, nx - 1) or z in (0, nz - 1) or y in (0, ny - 1)
                cs[(x, y, z)] = PLANKS if shell else AIR
    for _ in range(rnd.randint(0, 4)):  # inner partitions
        y = rnd.randint(1, ny - 2)
        for x in range(1, nx - 1):
            for z in range(1, nz - 1):
                if rnd.random() < 0.7:
                    cs[(x, y, z)] = COBBLE
    for _ in range(rnd.randint(0, 3)):  # doors / windows / gaps
        x, z = rnd.choice([(0, rnd.randint(1, nz - 2)), (nx - 1, rnd.randint(1, nz - 2)), (rnd.randint(1, nx - 2), 0)])
        y = rnd.randint(1, max(1, ny - 3))
        kind = rnd.choice(["door", "pane", "gap", "trapdoor", "torch"])
        if kind == "door":
            cs[(x, y, z)], cs[(x, y + 1, z)] = DOOR_LO, DOOR_UP
        elif kind == "pane":
            cs[(x, y, z)] = PANE
        elif kind == "gap":
            cs[(x, y, z)] = AIR
        elif kind == "trapdoor":
            cs[(x, y, z)] = "minecraft:oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]"
        else:
            cs[(x, y, z)] = "minecraft:wall_torch[facing=east]"
    tt = Template(cs, (nx, ny, nz), (0, 0, 0))
    for ref in ("pack", None):
        sealed_rows.append(sealed_case("seeded", tt, ref, seed))
cases["sealed_air"] = {
    "function": "mclab.build_plan.sealed_air(template, blocks=None) -> frozenset[Pos] (recorded sorted)",
    "rows": sealed_rows}

# ============================ _given_up ==========================================================

gu_rows = []


def gu_case(src, todo, skipped, world_spec=None, blocks="test", seed=None):
    w = build_world(world_spec) if world_spec is not None else None
    out = bp._given_up(todo, skipped, blk(blocks), at(w) if w is not None else None)
    return {"seed": seed, "source": src, "todo": [[c.pos(p), s] for p, s in todo], "skipped": pl(sorted(skipped)),
            "world": world_spec, "blocks": blk_doc(blocks), "result": c.ser(out)}


gu_rows.append(gu_case("test_a_lantern_hanging_from_a_cell_given_up...",
                       [((0, 0, 0), DOOR_LO), ((0, 1, 0), DOOR_UP), ((2, 1, 0), PLANKS), ((2, 0, 0), LANTERN_H)], {(2, 1, 0)},
                       blocks={"minecraft:lantern": {"item": "minecraft:lantern"}}))
chain_blocks = {"minecraft:iron_chain": {"item": "minecraft:iron_chain", "solid": True}, "minecraft:lantern": {"item": "minecraft:lantern"}}
chain_todo = [((0, 0, 0), DOOR_LO), ((0, 1, 0), DOOR_UP), ((2, 3, 0), PLANKS), ((2, 2, 0), CHAIN), ((2, 1, 0), CHAIN), ((2, 0, 0), LANTERN_H)]
gu_rows.append(gu_case("test_axis_y_chain_and_lantern_under_skipped_chain... (skip chain)", chain_todo, {(2, 2, 0)}, flat_spec(), chain_blocks))
gu_rows.append(gu_case("... (nothing skipped)", chain_todo, set(), flat_spec(), chain_blocks))
gu_rows.append(gu_case("... (no world)", chain_todo, {(2, 2, 0)}, None, chain_blocks))
HANGERS = [LANTERN_H, CHAIN, "minecraft:oak_log[axis=x]", "minecraft:oak_log[axis=z]", PLANKS, "minecraft:wall_torch[facing=east]",
           "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]", "minecraft:torch", COBBLE, LANTERN_S]
for i in range(40):
    seed = f"given-up-v1|{i}"
    rnd = rng(seed)
    cells = {}
    for _ in range(rnd.randint(4, 24)):
        cells[(rnd.randint(0, 5), rnd.randint(0, 5), rnd.randint(0, 3))] = rnd.choice(HANGERS)
    todo = list(cells.items())
    rnd.shuffle(todo)
    skipped = set(rnd.sample(sorted(cells), min(len(cells), rnd.randint(0, 3)))) | ({(9, 9, 9)} if rnd.random() < 0.2 else set())
    spec = random_spec(rnd, (6, 8), 0.03, 0.0) if rnd.random() < 0.6 else None
    gu_rows.append(gu_case("seeded", todo, skipped, spec, "pack", seed))
cases["given_up"] = {
    "function": "mclab.build_plan._given_up(todo, skipped, blocks, world=None) -> set[Pos]; todo items are (pos, state, ...) - only the first two fields are read; list order matters not (set result, recorded sorted)",
    "rows": gu_rows}

# ============================ cleanup_actions ====================================================

cl_rows = []


def cl_case(src, tdoc, t, spec, scaffolds, seed=None):
    w = build_world(spec)
    out = bp.cleanup_actions(t, at(w), set(scaffolds))
    return {"seed": seed, "source": src, "template": tdoc, "world": spec, "scaffolds": pl(sorted(scaffolds)),
            "result": c.ser(out)}


tower = [(0, y, 0) for y in range(3)]
t = Template.from_build(make_build({}, (1, 1, 1)), (5, 0, 5))
cl_rows.append(cl_case("test_cleanup_breaks_only_the_scaffolding_that_stands_on_the_ground",
                       {"origin": [5, 0, 5], "size": [1, 1, 1], "cells": c.world_cells(t.cells)}, t,
                       flat_spec(overrides=[(p, SCAFFOLD) for p in tower]), tower))
b1 = make_build({(0, 0, 0): COBBLE}, (1, 1, 1))
t1 = Template.from_build(b1, (2, 5, 2))
cl_rows.append(cl_case("test_scaffold_for_floating_block (after the build)",
                       {"origin": [2, 5, 2], "size": [1, 1, 1], "cells": c.world_cells(t1.cells)}, t1,
                       flat_spec(overrides=[((2, y, 2), SCAFFOLD) for y in range(5)] + [((2, 5, 2), COBBLE)]),
                       {(2, y, 2) for y in range(5)}))
for i in range(30):
    seed = f"cleanup-v1|{i}"
    rnd = rng(seed)
    spec_ov = []
    scaffolds = set()
    for _ in range(rnd.randint(1, 3)):
        x, z = rnd.randint(0, 6), rnd.randint(0, 6)
        top = rnd.randint(0, 7)
        for y in range(top + 1):
            spec_ov.append(((x, y, z), SCAFFOLD)); scaffolds.add((x, y, z))
        for k in range(rnd.randint(0, 4)):
            spec_ov.append(((x + 1 + k, top, z), SCAFFOLD)); scaffolds.add((x + 1 + k, top, z))
    for _ in range(rnd.randint(0, 4)):  # scaffolds the build ended up using, replaced, or gone
        p = (rnd.randint(0, 6), rnd.randint(0, 7), rnd.randint(0, 6))
        spec_ov.append((p, rnd.choice([PLANKS, AIR, None, COBBLE, SCAFFOLD, WATER]))); scaffolds.add(p)
    tcells = {}
    for p in rnd.sample(sorted(scaffolds), min(len(scaffolds), 4)):
        tcells[p] = rnd.choice([PLANKS, COBBLE, SCAFFOLD, AIR])
    tt = Template(tcells, (7, 8, 7), (0, 0, 0))
    cl_rows.append(cl_case("seeded", {"origin": [0, 0, 0], "size": [7, 8, 7], "cells": c.world_cells(tt.cells)}, tt,
                           flat_spec(-2, 12, -1, spec_ov), scaffolds, seed))
cases["cleanup_actions"] = {
    "function": "mclab.build_plan.cleanup_actions(template, world, scaffolds, ignore_props=DEFAULT_IGNORE) -> list[Break] (top first: y desc, x, z)",
    "rows": cl_rows}

# ============================ next_actions scaffold scenarios (existing tests' runs) ==================


def run_recorded(t, w, inv, scaffolds, limit=8, blocks=BLOCKS, near=None, max_batches=1500):
    batches = []
    for _ in range(max_batches):
        before_scaf = copy.copy(scaffolds)
        kw = {"limit": limit, "scaffolds": scaffolds}
        if near is not None:
            kw["near"] = near
        acts = bp.next_actions(t, at(w), blocks, inv, **kw)
        batches.append({"output": c.ser(acts), "scaffolds_after": c.ser(scaffolds)})
        if not acts or isinstance(acts[0], bp.NeedMaterials):
            return batches
        for a in acts:
            tbp.check_and_apply(w, inv, a, blocks)
    raise AssertionError("did not terminate")


na_rows = []
# 1: floating cobble
t1 = Template.from_build(make_build({(0, 0, 0): COBBLE}, (1, 1, 1)), (2, 5, 2))
w = tbp.flat_world(); inv = {COBBLE: 1, "minecraft:dirt": 10}
spec = flat_spec(); inv0 = dict(inv); sc_set: set = set()
bat = run_recorded(t1, w, inv, sc_set)
clean = bp.cleanup_actions(t1, at(w), sc_set)
na_rows.append({"source": "test_scaffold_for_floating_block_and_cleanup", "template": {"origin": [2, 5, 2], "size": [1, 1, 1], "cells": c.world_cells(t1.cells)},
                "world": spec, "inventory": inv0, "limit": 8, "blocks": "test", "batches": bat, "final_scaffolds": c.ser(sc_set),
                "cleanup_actions_after": c.ser(clean)})
# 2: no dirt
w = tbp.flat_world()
na_rows.append({"source": "test_scaffold_needs_material", "template": {"origin": [2, 5, 2], "size": [1, 1, 1], "cells": c.world_cells(t1.cells)},
                "world": spec, "inventory": {COBBLE: 1}, "limit": 8, "blocks": "test",
                "batches": [{"output": c.ser(bp.next_actions(t1, at(w), BLOCKS, {COBBLE: 1})), "scaffolds_after": []}]})
# 3: trapped foothold
cells = {(1, 0, 1): PLANKS, (1, 2, 1): PLANKS}
w = tbp.flat_world(hi=5); w[(1, 2, 1)] = PLANKS; w[(1, 1, 1)] = "minecraft:dirt"
tt = Template.from_build(make_build(cells, (4, 4, 4)), (0, 0, 0)); sset = {(1, 1, 1)}
spec3 = flat_spec(hi=5, overrides=[((1, 2, 1), PLANKS), ((1, 1, 1), "minecraft:dirt")])
out = bp.next_actions(tt, at(w), BLOCKS, {PLANKS: 4}, scaffolds=sset, near=(50, 0, 50))
na_rows.append({"source": "test_next_actions_breaks_trapped_foothold_before_placing_underneath",
                "template": {"origin": [0, 0, 0], "size": [4, 4, 4], "cells": c.world_cells(tt.cells)}, "world": spec3, "inventory": {PLANKS: 4},
                "scaffolds_in": [[1, 1, 1]], "near": [50, 0, 50], "limit": 8, "blocks": "test",
                "batches": [{"output": c.ser(out), "scaffolds_after": c.ser(sset)}]})
# 4: sealed cavity foothold
cells = {(1, 0, 1): PLANKS, (0, 1, 1): PLANKS, (2, 1, 1): PLANKS, (1, 1, 0): PLANKS, (1, 1, 2): PLANKS, (1, 2, 1): PLANKS}
w = tbp.flat_world(hi=5)
for p in ((1, 0, 1), (0, 1, 1), (2, 1, 1), (1, 1, 0), (1, 1, 2)):
    w[p] = PLANKS
w[(1, 1, 1)] = "minecraft:dirt"
spec4 = flat_spec(hi=5, overrides=[(p, PLANKS) for p in ((1, 0, 1), (0, 1, 1), (2, 1, 1), (1, 1, 0), (1, 1, 2))] + [((1, 1, 1), "minecraft:dirt")])
tt = Template.from_build(make_build(cells, (3, 3, 3)), (0, 0, 0)); sset = {(1, 1, 1)}
out = bp.next_actions(tt, at(w), BLOCKS, {PLANKS: 4}, scaffolds=sset, near=(50, 0, 50))
na_rows.append({"source": "test_next_actions_breaks_foothold_in_sealed_cavity_before_sealing_roof",
                "template": {"origin": [0, 0, 0], "size": [3, 3, 3], "cells": c.world_cells(tt.cells)}, "world": spec4, "inventory": {PLANKS: 4},
                "scaffolds_in": [[1, 1, 1]], "near": [50, 0, 50], "limit": 8, "blocks": "test",
                "batches": [{"output": c.ser(out), "scaffolds_after": c.ser(sset)}]})
# 5: the real house floating (origin y=3) and on the ground
for origin in ((1, 0, 1), (1, 3, 1)):
    t, blocks_full, materials = tbp.real_house(origin)
    facts = {i: {k: f[k] for k in FACT4 + ("solid",) if k in f} for i, f in sorted(blocks_full.items())}
    w = tbp.flat_world(-2, 30, -1)
    inv = {**materials, "minecraft:dirt": materials.get("minecraft:dirt", 0) + 300}
    inv0 = dict(inv); w0 = dict(w); sset = set()
    bat = run_recorded(t, w, inv, sset, blocks=blocks_full)
    # the same run with the trimmed facts must give the same actions
    w2 = tbp.flat_world(-2, 30, -1); inv2 = dict(inv0); s2 = set()
    bat2 = run_recorded(t, w2, inv2, s2, blocks=facts)
    assert bat == bat2, "trimmed facts changed the output"
    clean = bp.cleanup_actions(t, at(w), sset)
    na_rows.append({"source": f"test_real_house_builds_with_empty_diff_and_no_scaffold_left origin={list(origin)}",
                    "template": {"origin": list(origin), "size": list(t.size), "cells": c.world_cells(t.cells)},
                    "world": flat_spec(-2, 30, -1), "inventory": inv0, "limit": 8,
                    "blocks": {"facts": facts, "from": "knowledge/26.3-f7dba04d8b5b/blocks.json (tests/test_build_plan.py PACK), keys item/gravity/needs_support/full_cube/solid"},
                    "batches": bat, "final_scaffolds": c.ser(sset), "cleanup_actions_after": c.ser(clean)})
cases["next_actions_scaffold_runs"] = {
    "function": "mclab.build_plan.next_actions(template, world, blocks, inventory, limit=8, scaffolds, near=None) looped as tests/test_build_plan.py::run does; each batch's actions are applied to the dict world by tests/test_build_plan.py::check_and_apply before the next call (scaffolds is the same set across calls)",
    "rows": na_rows}

for k, v in cases.items():
    p = write("scaffold", k, v, depth=2)
    print(k, p.name, p.stat().st_size, len(v.get("rows", [])))
