"""Topic 5: site_prep.plan_site and the fill helpers, plus prepare_site end to end on FakeBody."""

from __future__ import annotations

import json
from types import SimpleNamespace

import common as c
import test_site_prep as tsp
from common import FIXTURES, fixture_name, load_build, rng, write
from test_build_plan import AIR, BLOCKS, HOUSE

from mclab import build_plan as bp
from mclab import build_runner as br
from mclab import site_prep as sp
from mclab.build_plan import Template
from mclab.tree_removal import is_log

STAGES = "D:/mcb/results/stages/build_house-large@-24,64,56#31415926"
ROT_MIRROR = [(0, False), (90, False), (180, True), (270, True)]
FACE_NAMES = ("air", "water", "seagrass")


def site_doc(s):
    return {k: getattr(s, k) for k in ("x0", "x1", "z0", "z1", "ground_y", "top_y", "margin")}


def make_site(d):
    return sp.Site(d["x0"], d["x1"], d["z0"], d["z1"], d["ground_y"], d["top_y"], d["margin"])


def plan_out(p):
    return {
        "breaks": c.ser(p.breaks),
        "fills": c.ser(p.fills),
        "unknown": c.ser(p.unknown),
        "blocked": [[c.pos(k), v] for k, v in p.blocked.items()],
        "held": c.ser(p.held),
    }


def face_fn(w, names):
    if names is None:
        return None
    return lambda *q: not any(n in (w.get(q) or "") for n in names)


def tpl_doc(t, build=None, origin=None, rotation=0, mirror=False, fixture=None):
    d = {
        "origin": c.pos(t.origin),
        "size": list(t.size),
        "rotation": rotation,
        "mirror": mirror,
    }
    if fixture:
        d["fixture"] = fixture
    else:
        d["inline_cells"] = c.world_cells(t.cells)
    return d


def plan_case(cid, source, t, tdoc, site, w, protected=(), face_names=None, keep=(), world_note=None):
    """Record one plan_site call: world is a dict (absent cells unknown)."""
    plan = sp.plan_site(
        site,
        t,
        lambda *q: w.get(q),
        protected=frozenset(protected),
        face=face_fn(w, face_names),
        keep=frozenset(keep),
    )
    return {
        "id": cid,
        "source": source,
        "template": tdoc,
        "site": site_doc(site),
        "protected": c.ser(sorted(protected)),
        "keep": c.ser(sorted(keep)),
        "face_excludes_substrings": list(face_names) if face_names else None,
        "world_cells": c.world_cells(w),
        "result": plan_out(plan),
    }


# --- seeded terrain ----------------------------------------------------------------


def random_terrain(template, site, rnd):
    """Stone ground at ground_y with seeded holes, ponds, mounds, trees, plants,
    containers, stumps, voids and unknown cells inside the site box."""
    g, top = site.ground_y, site.top_y
    w = {}
    for x, z in site.columns():
        for y in range(g - sp.MAX_FILL_DEPTH - 1, top + 1):
            w[(x, y, z)] = "minecraft:stone" if y <= g else AIR
    cols = list(site.columns())

    def pick(n):
        return rnd.sample(cols, min(n, len(cols)))

    for x, z in pick(max(1, len(cols) // 25)):  # holes of depth 1-3
        for y in range(g, g - rnd.randint(1, 3), -1):
            w[(x, y, z)] = AIR
    for x, z in pick(max(1, len(cols) // 40)):  # ponds, optionally planted
        depth = rnd.randint(1, 2)
        for y in range(g, g - depth, -1):
            w[(x, y, z)] = "minecraft:water[level=0]"
        r = rnd.random()
        if r < 0.3:
            w[(x, g - depth, z)] = "minecraft:seagrass"
        elif r < 0.5:
            w[(x, g + 1, z)] = "minecraft:lily_pad"
    for x, z in pick(max(1, len(cols) // 15)):  # mounds
        for y in range(g + 1, g + 1 + rnd.randint(1, 3)):
            w[(x, y, z)] = rnd.choice(["minecraft:dirt", "minecraft:grass_block", "minecraft:stone"])
    for x, z in pick(max(1, len(cols) // 60)):  # trees
        for y in range(g + 1, g + 1 + rnd.randint(2, 4)):
            w[(x, y, z)] = "minecraft:oak_log[axis=y]"
        w[(x, g + 5, z)] = "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]"
    for x, z in pick(max(1, len(cols) // 20)):  # plants on the ground
        w[(x, g + 1, z)] = rnd.choice(
            ["minecraft:vine", "minecraft:dandelion", "minecraft:poppy", "minecraft:short_grass",
             "minecraft:fern", "minecraft:dead_bush", "minecraft:sugar_cane", "minecraft:tall_grass"]
        )
    for x, z in pick(max(1, len(cols) // 80)):  # flower in a ground level hole
        w[(x, g, z)] = rnd.choice(["minecraft:orange_tulip", "minecraft:lilac"])
        w[(x, g - 1, z)] = "minecraft:dirt"
    for x, z in pick(2):
        w[(x, g + 1, z)] = rnd.choice(["minecraft:chest", "minecraft:barrel", "minecraft:crafting_table", "minecraft:bedrock"])
    for x, z in pick(2):  # a stump in the ground
        w[(x, g, z)] = "minecraft:oak_log[axis=y]"
    for x, z in pick(1):  # a void deeper than MAX_FILL_DEPTH
        for y in range(g, g - sp.MAX_FILL_DEPTH - 1, -1):
            w[(x, y, z)] = AIR
    keys = sorted(w)
    for p in rnd.sample(keys, max(1, len(keys) // 400)):
        del w[p]  # unknown
    return w


def box_cells(w):
    return w


def main():
    cases = {}

    # ---- site_area --------------------------------------------------------------------
    rows = []
    for margin in (0, 1, 2, 10):
        for rot, mir in ROT_MIRROR:
            t = tsp.template(rot, mir)
            s = sp.site_area(t, margin)
            rows.append({
                "template": {**tpl_doc(t, rotation=rot, mirror=mir), "inline_build": "HOUSE"},
                "margin": margin,
                "site": site_doc(s),
                "columns": len(list(s.columns())),
            })
    for fp in FIXTURES:
        b = load_build(fp)
        origin = (-21, 64, 58) if fixture_name(fp) == "house-large" else (0, 64, 0)
        for rot, mir in ROT_MIRROR:
            t = Template.from_build(b, origin, rot, mir)
            for margin in (0, 1, 3):
                s = sp.site_area(t, margin)
                rows.append({
                    "template": tpl_doc(t, rotation=rot, mirror=mir, fixture=fp.name),
                    "margin": margin,
                    "site": site_doc(s),
                    "columns": len(list(s.columns())),
                })
    bad = []
    for m in (-1, -10, 1.5, "1", True):
        try:
            sp.site_area(tsp.template(), m)
            bad.append({"margin": m, "error": None})
        except ValueError as e:
            bad.append({"margin": m if not isinstance(m, bool) else "True(bool)", "error": "ValueError", "message": str(e)})
    cases["site_area"] = {
        "function": "mclab.site_prep.site_area(template, margin=1) -> Site(x0,x1,z0,z1,ground_y,top_y,margin)",
        "inline_build": {"name": "tests/test_build_plan.py HOUSE", "build": HOUSE},
        "rows": rows,
        "invalid_margins": bad,
    }

    # ---- plan_site ----------------------------------------------------------------------
    plan_rows = []
    t = tsp.template()
    s, w = tsp.mixed_world(t)
    TD = {**tpl_doc(t), "inline_build": "HOUSE", "rotation": 0, "mirror": False}
    plan_rows.append(plan_case("level_mixed_world", "tests/test_site_prep.py::mixed_world", t, TD, s, w))
    w2 = dict(w); g = s.ground_y; cx = (s.x0 + s.x1) // 2
    w2[(s.x0, g + 1, s.z0)] = tsp.LOG; w2[(s.x0, g + 2, s.z0)] = tsp.LOG; w2[(s.x0, g + 3, s.z0)] = tsp.LEAVES
    w2[(s.x1, g + 1, s.z1)] = tsp.DIRT; w2[(s.x1, g, s.z1)] = tsp.DIRT
    w2[(cx, g, s.z0)] = AIR; w2[(cx, g, s.z0 + 1)] = tsp.WATER
    plan_rows.append(plan_case("test_mixed_site_becomes_level", "tests/test_site_prep.py::test_mixed_site_becomes_level", t, TD, s, w2))
    w3 = dict(w); chest = (s.x0, g + 1, s.z0); w3[chest] = "minecraft:chest"
    plan_rows.append(plan_case("protected_chest", "test_protected_cells_survive_and_are_reported", t, TD, s, w3, protected=[chest]))
    plan_rows.append(plan_case("chest_unprotected", "container without protected", t, TD, s, w3))
    w4 = dict(w); del w4[(s.x0, g + 1, s.z0)]
    plan_rows.append(plan_case("unknown_cell", "test_unknown_terrain_is_not_success", t, TD, s, w4))
    w5 = dict(w); w5[(s.x0, g + 1, s.z0)] = "minecraft:vine"
    plan_rows.append(plan_case("vine_in_margin", "test_vines_in_margin_are_required_site_work", t, TD, s, w5))
    w6 = dict(w); x, z = s.x0, s.z0
    w6[(x, g, z)], w6[(x, g - 1, z)], w6[(x, g - 2, z)] = tsp.WATER, tsp.WATER, "minecraft:seagrass"
    plan_rows.append(plan_case("seagrass_pond_by_name", "test_seagrass_under_a_pond...", t, TD, s, w6))
    plan_rows.append(plan_case("seagrass_pond_with_face", "test_seagrass_under_a_pond...", t, TD, s, w6, face_names=FACE_NAMES))
    w7 = dict(w); w7[(x, g, z)], w7[(x, g - 1, z)], w7[(x, g - 2, z)] = "minecraft:lily_pad", tsp.WATER, tsp.WATER
    plan_rows.append(plan_case("lily_pad_by_name", "test_a_lily_pad_on_a_pond_is_no_support_for_the_house", t, TD, s, w7))
    plan_rows.append(plan_case("lily_pad_with_face", "test_a_lily_pad_on_a_pond_is_no_support_for_the_house", t, TD, s, w7, face_names=("air", "water")))
    # inline tiny templates from the tests
    small = sp.Site(0, 0, 0, 0, 63, 66, 0)
    tt = Template({}, (1, 1, 1), (0, 64, 0))
    wd = {(0, 63, 0): "minecraft:orange_tulip", (0, 62, 0): "minecraft:dirt"}
    for yy in range(64, 67):
        wd[(0, yy, 0)] = AIR
    plan_rows.append(plan_case("flower_in_ground_hole", "test_a_flower_in_a_ground_level_hole_is_a_hole_to_fill", tt, tpl_doc(tt), small, wd))
    cells = {(0, 64, 0): "minecraft:crafting_table", (0, 65, 0): "minecraft:oak_log"}
    t2 = Template(cells, (1, 2, 1), (0, 64, 0))
    wd = {(0, 63, 0): "minecraft:dirt", (0, 64, 0): "minecraft:oak_log", (0, 65, 0): "minecraft:oak_log", (0, 66, 0): AIR}
    plan_rows.append(plan_case("tree_log_in_house_cell", "test_a_tree_log_in_a_cell_the_house_wants_is_still_cleared", t2, tpl_doc(t2), small, wd, protected=list(cells)))
    site2 = sp.Site(0, 1, 0, 0, 63, 66, 0)
    cells = {(0, 64, 0): "minecraft:oak_planks", (0, 65, 0): "minecraft:oak_planks", (1, 64, 0): "minecraft:chest"}
    t3 = Template(cells, (2, 2, 1), (0, 64, 0))
    wd = {(0, 63, 0): tsp.DIRT, (0, 64, 0): "minecraft:grass_block", (0, 65, 0): "minecraft:oak_planks",
          (1, 63, 0): tsp.DIRT, (1, 64, 0): "minecraft:barrel"}
    for p in [(0, 66, 0), (1, 65, 0), (1, 66, 0)]:
        wd[p] = AIR
    plan_rows.append(plan_case("ground_where_house_goes", "test_ground_standing_where_the_house_goes_is_cut_for_fill", t3, tpl_doc(t3), site2, wd))
    # seeded terrains over every fixture
    for fp in FIXTURES:
        name = fixture_name(fp)
        b = load_build(fp)
        origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
        for i in range(5):
            seed = f"site-plan-v1|{name}|{i}"
            rnd = rng(seed)
            rot, mir = ROT_MIRROR[i % 4]
            tpl = Template.from_build(b, origin, rot, mir)
            margin = (1, 2, 1, 0, 3)[i]
            site = sp.site_area(tpl, margin)
            w = random_terrain(tpl, site, rnd)
            prot = rnd.sample(sorted(p for p, s_ in w.items() if p[1] > site.ground_y and s_ not in bp.AIR), 2) if any(
                p[1] > site.ground_y and s_ not in bp.AIR for p, s_ in w.items()) else []
            keep = rnd.sample(sorted(w), 3)
            for fn in (None, FACE_NAMES):
                row = plan_case(f"seeded|{name}|{i}|face={'names' if fn else 'none'}", f"seeded terrain, seed {seed!r}", tpl,
                                tpl_doc(tpl, rotation=rot, mirror=mir, fixture=fp.name), site, w,
                                protected=prot, face_names=fn, keep=keep if i % 2 else ())
                row["seed"] = seed
                plan_rows.append(row)
    # the saved stages (after site prep / after structure): what plan_site says of them
    tpl = Template.from_build(load_build([f for f in FIXTURES if fixture_name(f) == "house-large"][0]), (-21, 64, 58), 0, False)
    for sf in ("site_ready.json", "structure_done.json"):
        data = json.loads(open(f"{STAGES}/{sf}", encoding="utf-8").read())
        sw = {(x_, y_, z_): s_ for x_, y_, z_, s_ in data["cells"]}
        for margin in (0, 1):
            site = sp.site_area(tpl, margin)
            lo, hi = site.ground_y - sp.MAX_FILL_DEPTH - 1, site.top_y
            wbox = {p: v for p, v in sw.items() if site.x0 <= p[0] <= site.x1 and site.z0 <= p[2] <= site.z1 and lo <= p[1] <= hi}
            row = plan_case(f"stage|{sf}|margin={margin}", f"saved stage {sf}", tpl, tpl_doc(tpl, fixture="house-large.build.json"), site, wbox)
            row["stage_file"] = f"{STAGES}/{sf}"
            row["stage_file_sha256"] = c.sha256(f"{STAGES}/{sf}")
            row["note"] = "stage cells restricted to the site box; cells not in the stage are unknown (null)"
            plan_rows.append(row)
    cases["plan_site"] = {
        "function": "mclab.site_prep.plan_site(site, template, world, protected=frozenset(), face=None, keep=frozenset()) -> _Plan(breaks, fills, unknown, blocked, held)",
        "inline_build": {"name": "tests/test_build_plan.py HOUSE", "build": HOUSE},
        "constants": {"MAX_FILL_DEPTH": sp.MAX_FILL_DEPTH, "CONTAINERS": list(sp.CONTAINERS), "UNBREAKABLE": list(sp.UNBREAKABLE),
                      "FLOWERS": sorted(sp.FLOWERS), "POND_PLANTS": sorted(sp.POND_PLANTS), "FILLERS": list(sp.FILLERS), "SOILS": sorted(sp.SOILS)},
        "face": "face(x,y,z) is True when the world state at (x,y,z) (empty string when unknown) contains none of face_excludes_substrings; null = no face function",
        "cases": plan_rows,
    }

    # ---- fill_stock / fill_item -----------------------------------------------------------
    fs_rows = []
    tpls = [("test", Template({(0, 64, 0): "minecraft:cobblestone"}, (1, 1, 1), (0, 64, 0)), None)]
    for fp in FIXTURES:
        name = fixture_name(fp)
        origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
        tpls.append((name, Template.from_build(load_build(fp), origin, 0, False), fp.name))
    for j in range(12):
        for name, tpl, fx in tpls:
            rnd = rng(f"fill-stock-v1|{name}|{j}")
            house = {}
            for st in tpl.cells.values():
                house[st.partition("[")[0]] = house.get(st.partition("[")[0], 0) + 1
            inv = {}
            for item in rnd.sample(list(sp.FILLERS), rnd.randint(1, 6)):
                base = house.get(item, 0)
                inv[item] = max(0, base + rnd.randint(-3, 12)) if rnd.random() < 0.7 else rnd.randint(0, 30)
            for extra in ("minecraft:gravel", "minecraft:oak_planks", "minecraft:sand"):
                if rnd.random() < 0.4:
                    inv[extra] = rnd.randint(0, 20)
            out = sp.fill_stock(inv, tpl)
            fs_rows.append({
                "seed": f"fill-stock-v1|{name}|{j}",
                "template": {"fixture": fx} if fx else {"inline_cells": c.world_cells(tpl.cells)},
                "inventory": [[k, v] for k, v in inv.items()],
                "result": [[k, v] for k, v in out.items()],
            })
    test_held = {"minecraft:cobblestone": 9, "minecraft:stone": 3, "minecraft:dirt": 2, "minecraft:gravel": 5}
    fs_rows.append({"seed": None, "source": "test_fill_stock_is_any_dug_up_solid...",
                    "template": {"inline_cells": [[0, 64, 0, "minecraft:cobblestone"]]},
                    "inventory": [[k, v] for k, v in test_held.items()],
                    "result": [[k, v] for k, v in sp.fill_stock(test_held, tpls[0][1]).items()]})
    fi_rows = []
    pool = list(sp.FILLERS)
    for j in range(80):
        rnd = rng(f"fill-item-v1|{j}")
        stock = {i: rnd.randint(0, 5) for i in rnd.sample(pool, rnd.randint(0, 5))}
        ground = rnd.randint(55, 70)
        y = ground + rnd.randint(-4, 3)
        fi_rows.append({"seed": f"fill-item-v1|{j}", "stock": [[k, v] for k, v in stock.items()],
                        "y": y, "ground": ground, "result": sp.fill_item(stock, y, ground)})
    for stock, y, gr in (
        ({"minecraft:dirt": 2, "minecraft:cobblestone": 5, "minecraft:stone": 1}, 63, 63),
        ({"minecraft:dirt": 2, "minecraft:cobblestone": 5, "minecraft:stone": 1}, 62, 63),
        ({"minecraft:dirt": 2}, 60, 63), ({"minecraft:cobblestone": 2}, 63, 63), ({"minecraft:dirt": 0}, 63, 63),
    ):
        fi_rows.append({"seed": None, "source": "tests/test_site_prep.py", "stock": [[k, v] for k, v in stock.items()],
                        "y": y, "ground": gr, "result": sp.fill_item(stock, y, gr)})
    cases["fill_stock"] = {
        "function": "mclab.site_prep.fill_stock(inventory, template) -> dict (insertion order = FILLERS order; recorded as [item,count] pairs)",
        "rows": fs_rows}
    cases["fill_item"] = {
        "function": "mclab.site_prep.fill_item(stock, y, ground) -> str | None (stock insertion order matters: first held soil/stone wins; pairs keep it)",
        "rows": fi_rows}

    # ---- _hill_dirt ------------------------------------------------------------------------
    hd = []
    site = sp.Site(0, 2, 0, 2, 63, 70, 1)
    world = {(5, 64, 1): "minecraft:grass_block", (9, 64, 1): "minecraft:dirt", (5, 63, 1): "minecraft:dirt",
             (1, 64, 1): "minecraft:dirt", (6, 64, 1): "minecraft:stone"}

    class Body:
        def __init__(self, w):
            self.w = w

        def world(self, x, y, z):
            return self.w.get((x, y, z), "minecraft:air")

    hd.append({"seed": None, "source": "test_hill_dirt_is_raised_ground...", "site": site_doc(site), "world_cells": c.world_cells(world),
               "world_default": "minecraft:air", "protected": [], "here": [3, 64, 1], "need": 10,
               "result": c.ser(sp._hill_dirt(site, Body(world), frozenset(), (3, 64, 1), 10))})
    for j in range(14):
        seed = f"hill-dirt-v1|{j}"
        rnd = rng(seed)
        x0, z0 = rnd.randint(-5, 5), rnd.randint(-5, 5)
        site = sp.Site(x0, x0 + rnd.randint(0, 6), z0, z0 + rnd.randint(0, 6), 63, 70, 1)
        w = {}
        for _ in range(rnd.randint(10, 160)):
            p = (rnd.randint(site.x0 - 9, site.x1 + 9), rnd.randint(61, 70), rnd.randint(site.z0 - 9, site.z1 + 9))
            w[p] = rnd.choice(["minecraft:dirt", "minecraft:grass_block", "minecraft:stone", "minecraft:dirt", "minecraft:grass_block", "minecraft:air"])
        prot = rnd.sample(sorted(w), min(len(w), rnd.randint(0, 4)))
        here = (rnd.randint(site.x0 - 3, site.x1 + 3), 64, rnd.randint(site.z0 - 3, site.z1 + 3))
        need = rnd.randint(1, 60)
        hd.append({"seed": seed, "site": site_doc(site), "world_cells": c.world_cells(w), "world_default": "minecraft:air",
                   "protected": c.ser(sorted(prot)), "here": list(here), "need": need,
                   "result": c.ser(sp._hill_dirt(site, Body(w), frozenset(prot), here, need))})
    cases["hill_dirt"] = {
        "function": "mclab.site_prep._hill_dirt(site, body, protected, here, need) -> list[Pos]; body.world(x,y,z) reads world_cells with world_default for absent cells",
        "constants": {"BORROW_RADIUS": sp.BORROW_RADIUS, "BORROW_MAX": sp.BORROW_MAX, "HIGH": sp.HIGH},
        "rows": hd}

    # ---- small pure helpers --------------------------------------------------------------
    rings = []
    for j in range(12):
        rnd = rng(f"rings-v1|{j}")
        cols = set()
        for _ in range(rnd.randint(1, 4)):
            cx_, cz_ = rnd.randint(-5, 5), rnd.randint(-5, 5)
            for dx in range(rnd.randint(1, 6)):
                for dz in range(rnd.randint(1, 6)):
                    cols.add((cx_ + dx, cz_ + dz))
        rings.append({"seed": f"rings-v1|{j}", "columns": c.ser(sorted(cols)),
                      "result": [[k[0], k[1], v] for k, v in sorted(sp._rings(cols).items())]})
    work = []
    for j in range(20):
        rnd = rng(f"workable-v1|{j}")
        ground = 63
        todo = set()
        for _ in range(rnd.randint(1, 40)):
            todo.add((rnd.randint(0, 5), rnd.randint(ground - 3, ground + 1), rnd.randint(0, 5)))
        work.append({"seed": f"workable-v1|{j}", "ground": ground, "todo": c.ser(sorted(todo)),
                     "result_sorted": c.ser(sorted(sp._workable(todo, ground)))})
    mff = []
    for j in range(60):
        rnd = rng(f"mayfill-v1|{j}")
        here = (rnd.randint(0, 3), rnd.randint(60, 66), rnd.randint(0, 3))
        p = (rnd.randint(0, 3), rnd.randint(60, 66), rnd.randint(0, 3))
        gr = 63
        mff.append({"here": list(here), "p": list(p), "ground": gr, "result": sp._may_fill_from(here, p, gr)})
    states = ["minecraft:oak_log[axis=y]", "minecraft:spruce_log", "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]",
              "minecraft:azalea_leaves", "minecraft:grass_block", "minecraft:dirt", "minecraft:vine", "minecraft:stone", None,
              "minecraft:air", "minecraft:oak_wood", "minecraft:stripped_oak_log", "minecraft:mangrove_roots", "minecraft:cherry_log"]
    ph = []
    for j in range(8):
        rnd = rng(f"phases-v1|{j}")
        cells = [(rnd.randint(0, 6), rnd.randint(63, 68), rnd.randint(0, 6)) for _ in range(rnd.randint(3, 25))]
        cells = list(dict.fromkeys(cells))
        w = {p: rnd.choice(states) for p in cells}
        logs, cuts, leaves = sp._phases(cells, lambda *p, w=w: w[p])
        ph.append({"seed": f"phases-v1|{j}", "breaks": c.ser(cells), "world_cells": c.world_cells(w),
                   "result": {"logs": c.ser(logs), "cuts": c.ser(cuts), "leaves": c.ser(leaves)}})
    solid_states = states + ["minecraft:water[level=0]", "minecraft:lava", "minecraft:seagrass", "minecraft:lily_pad", "minecraft:sea_pickle",
                             "minecraft:poppy", "minecraft:short_grass", "minecraft:snow", "minecraft:chest", "minecraft:cobblestone",
                             "minecraft:tall_seagrass", "minecraft:kelp", "minecraft:sugar_cane", "minecraft:fern", "minecraft:gravel"]
    cases["helpers"] = {
        "functions": ["mclab.site_prep._rings(columns) -> dict[(x,z)->ring] (recorded sorted [x,z,ring])",
                      "mclab.site_prep._workable(todo, ground) -> list[Pos] (set iteration order: compare as sets; recorded sorted)",
                      "mclab.site_prep._may_fill_from(here, p, ground) -> bool",
                      "mclab.site_prep._phases(breaks, world) -> (logs, cuts, leaves) in plan order; is_log from tree_removal",
                      "mclab.site_prep._solid(state) -> bool"],
        "rings": rings, "workable": work, "may_fill_from": mff, "phases": ph,
        "solid": [[st, sp._solid(st)] for st in solid_states],
        "is_log": [[st, is_log(st)] for st in solid_states]}

    # ---- _round_plan ----------------------------------------------------------------------
    rp = []
    t = tsp.template()
    site, world = tsp.mixed_world(t)
    x, g, z = site.x0, site.ground_y, site.z0
    low, top = (x, g - 1, z), (x, g, z)
    world[low], world[top] = AIR, AIR
    skipped = {low: "state_unreachable"}
    body = SimpleNamespace(world=lambda *q: world.get(q))
    plan = sp._round_plan(site, t, body, frozenset(), skipped)
    rp.append({"seed": None, "source": "test_a_skipped_fill_is_never_buried...", "template": {**tpl_doc(t), "inline_build": "HOUSE"},
               "site": site_doc(site), "world_cells": c.world_cells(world), "protected": [], "keep": [],
               "has_face": None, "skipped": [[c.pos(k), v] for k, v in skipped.items()], "result": plan_out(plan)})
    for fp in FIXTURES:
        name = fixture_name(fp)
        origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
        tpl = Template.from_build(load_build(fp), origin, 0, False)
        for i in range(4):
            seed = f"round-plan-v1|{name}|{i}"
            rnd = rng(seed)
            site = sp.site_area(tpl, 1)
            w = random_terrain(tpl, site, rnd)
            base = sp.plan_site(site, tpl, lambda *q, w=w: w.get(q), face=face_fn(w, FACE_NAMES if i % 2 else None))
            pool = base.breaks + base.fills
            sk = {p: rnd.choice(["state_unreachable", "no_stance", "stalled", "forbidden"]) for p in rnd.sample(pool, min(len(pool), 5))}
            outside = (site.x1 + 5, site.ground_y, site.z1 + 5)
            sk[outside] = "no_stance"
            fn = face_fn(w, FACE_NAMES) if i % 2 else None
            body = SimpleNamespace(world=lambda *q, w=w: w.get(q))
            if fn:
                body.has_face = fn
            plan = sp._round_plan(site, tpl, body, frozenset(), sk)
            rp.append({"seed": seed, "template": tpl_doc(tpl, fixture=fp.name), "site": site_doc(site), "world_cells": c.world_cells(w),
                       "protected": [], "keep": [], "has_face": list(FACE_NAMES) if fn else None,
                       "skipped": [[c.pos(k), v] for k, v in sk.items()], "result": plan_out(plan)})
    cases["round_plan"] = {
        "function": "mclab.site_prep._round_plan(site, template, body, protected, skipped, keep=frozenset()) -> _Plan; body is SimpleNamespace(world=dict-lookup[, has_face=face])",
        "inline_build": {"name": "tests/test_build_plan.py HOUSE", "build": HOUSE},
        "rows": rp}

    # ---- prepare_site end to end on FakeBody -------------------------------------------------
    e2e = []

    def run_e2e(cid, source, t, site, world, inv, pos, fail=None, protected=(), direct=None):
        before = dict(world)
        body = tsp.LoggedBody(world, inv, BLOCKS, pos=pos, fail=fail)
        if direct:
            runner = direct()
            rep = sp.prepare_site(t, body, runner, site)
            out = {"stop": rep.stop, "site": rep.summary()}
            skipped = [[c.pos(k), v] for k, v in runner.report.skipped.items()]
            out["runner_skipped"] = skipped
        else:
            rep = br.run_build(t, body, BLOCKS, survey=False, site_margin=site.margin, protected=list(protected),
                               until="site", max_steps=5000)
            out = {"stop": rep.stop, "site": rep.site}
            out["skipped"] = [[c.pos(k) if isinstance(k, tuple) else k, v] for k, v in rep.skipped.items()]
        out["ops"] = [[op, c.pos(p), st] for op, p, st in body.ops]
        out["world_changes"] = [[*c.pos(p), before.get(p), world.get(p)] for p in sorted(set(before) | set(world)) if before.get(p) != world.get(p)]
        out["inventory_after"] = dict(body.inv)
        e2e.append({"id": cid, "source": source, "template": {**tpl_doc(t), "inline_build": "HOUSE"},
                    "entry": "site_prep.prepare_site(template, body, runner_stub, site)" if direct else "build_runner.run_build(template, body, BLOCKS, survey=False, site_margin, protected, until='site', max_steps=5000)",
                    "site": site_doc(site), "world_cells_before": c.world_cells(before), "inventory": dict(inv),
                    "body_start": list(pos), "fail": {str(k): list(v) for k, v in (fail or {}).items()},
                    "protected": c.ser(list(protected)), "result": out})

    t = tsp.template()
    site, world = tsp.mixed_world(t)
    run_e2e("level_world", "mixed_world, nothing to do", t, site, dict(world), {tsp.DIRT: 50}, (1, 0, 1))
    s, w = tsp.mixed_world(t); g = s.ground_y; cx = (s.x0 + s.x1) // 2
    w[(s.x0, g + 1, s.z0)] = tsp.LOG; w[(s.x0, g + 2, s.z0)] = tsp.LOG; w[(s.x0, g + 3, s.z0)] = tsp.LEAVES
    w[(s.x1, g + 1, s.z1)] = tsp.DIRT; w[(s.x1, g, s.z1)] = tsp.DIRT
    w[(cx, g, s.z0)] = AIR; w[(cx, g, s.z0 + 1)] = tsp.WATER
    w[(s.x0 - 6, g + 1, s.z0)] = tsp.LOG; w[(s.x0 - 6, g, s.z0 - 3)] = AIR
    run_e2e("mixed_site_becomes_level", "test_mixed_site_becomes_level", t, s, w, {tsp.DIRT: 50}, (t.origin[0], t.origin[1], t.origin[2]))
    s, w = tsp.mixed_world(t); chest = (s.x0, s.ground_y + 1, s.z0); w[chest] = "minecraft:chest"
    run_e2e("protected_chest", "test_protected_cells_survive_and_are_reported", t, s, w, {tsp.DIRT: 50}, (1, 0, 1), protected=[chest])
    s, w = tsp.mixed_world(t); w[(s.x0, s.ground_y, s.z0)] = AIR
    run_e2e("insufficient_fill", "test_insufficient_fill_is_not_success", t, s, w, {tsp.DIRT: 0}, (1, 0, 1))
    s, w = tsp.mixed_world(t); del w[(s.x0, s.ground_y + 1, s.z0)]
    run_e2e("unknown_terrain", "test_unknown_terrain_is_not_success", t, s, w, {tsp.DIRT: 5}, (1, 0, 1))
    s, w = tsp.mixed_world(t); cell = (s.x0, s.ground_y + 1, s.z0); w[cell] = tsp.LOG
    run_e2e("forbidden_edit", "test_forbidden_edit_is_reported_blocked", t, s, w, {tsp.DIRT: 5}, (1, 0, 1), fail={cell: ("forbidden", 99)})
    s, w = tsp.mixed_world(t)
    for xx, zz in [(s.x0 + i, s.z0 + j) for i in range(3) for j in range(3)] + [(s.x1 - i, s.z1 - j) for i in range(3) for j in range(3)]:
        w[(xx, s.ground_y, zz)] = AIR
    run_e2e("fill_grows_outward", "test_fill_grows_outward_from_the_body", t, s, w, {tsp.DIRT: 400}, (s.x0, s.ground_y + 1, s.z0))
    s, w = tsp.mixed_world(t); cell = (s.x0, s.ground_y, s.z0); w[cell] = AIR

    def direct1():
        rep = br.BuildReport(); rep.skipped[cell] = "no_stance"
        return SimpleNamespace(report=rep, max_steps=100, fails={cell: 3}, avoid={cell: set()})
    run_e2e("early_no_stance_retried", "test_site_retries_early_no_stance...", t, s, w, {tsp.DIRT: 10}, (cell[0] - 1, cell[1] + 1, cell[2]), direct=direct1)
    s, w = tsp.mixed_world(t); xx, g = s.x0, s.ground_y
    low, topc = (xx, g - 1, s.z0), (xx, g, s.z0); w[low], w[topc] = AIR, AIR

    def direct2():
        rep = br.BuildReport(); rep.skipped[low] = "state_unreachable"
        return SimpleNamespace(report=rep, max_steps=100, fails={low: 3}, avoid={low: set()})
    run_e2e("skipped_fill_retried_bottom_up", "test_a_skipped_fill_is_never_buried...", t, s, w, {tsp.DIRT: 10}, (xx - 1, g + 1, s.z0), direct=direct2)
    s, w = tsp.mixed_world(t)
    leaf = next(p for p, st in t.cells.items() if p[1] == s.ground_y + 1 and st not in bp.AIR)
    hole = (leaf[0], s.ground_y, leaf[2]); w[leaf], w[hole] = tsp.LEAVES, AIR
    run_e2e("leaf_in_house_cell", "test_leaf_in_future_house_cell_is_cleared_before_filling_below_it", t, s, w, {tsp.DIRT: 10},
            (leaf[0] - 1, leaf[1], leaf[2]),
            direct=lambda: SimpleNamespace(report=br.BuildReport(), max_steps=100))
    cases["prepare_site"] = {
        "function": "mclab.site_prep.prepare_site(template, body, runner, site, *, protected=(), keep=(), on_need_materials=None, max_rounds=400, cut_only=False, log) -> SiteReport; "
                    "also reached through build_runner.run_build(until='site')",
        "fakes": "tests/test_build_runner.py::FakeBody via tests/test_site_prep.py::LoggedBody (dict world, teleport stances, reach 4.5); BLOCKS = tests/test_build_plan.py::BLOCKS",
        "inline_build": {"name": "tests/test_build_plan.py HOUSE", "build": HOUSE},
        "block_facts": c.ser(BLOCKS),
        "ops": "[op, pos, state]: break rows carry the state broken, place rows the state placed",
        "world_changes": "[x,y,z,before,after] where the world differs after the run",
        "rows": e2e}

    for k, v in cases.items():
        p = write("site", k, v, depth=2)
        print(k, p.name, p.stat().st_size)


main()
