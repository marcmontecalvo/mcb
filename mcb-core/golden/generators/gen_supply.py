"""Topic 7: run-build.py supply bins, companion_jobs.materials_of and the refill/withdraw plan."""

from __future__ import annotations

import copy
import json
import runpy
import sys
from collections import Counter
from pathlib import Path

import common as c
from common import FIXTURES, REPO, fixture_name, load_build, rng, write

import test_companion_jobs as tcj
from test_build_plan import make_build

from mclab import build_plan as bp
from mclab import companion_jobs as cj
from mclab import gather_plan as gp
from mclab.gather_fake import FakeGatherBody
from mclab.gather_runner import GatherState
from mclab.gather_tasks import DEFAULT_STACK, Deposit, Withdraw, item_stack, slots_used
from mclab.build_plan import Template

STAGES = "D:/mcb/results/stages/build_house-large@-24,64,56#31415926"
M = "minecraft:"
SCRATCH = Path(__file__).parent / "_tmp"
SCRATCH.mkdir(exist_ok=True)

VANILLA = c.blocks_pack  # knowledge
VK = cj.load_vanilla_pack()
MINI = tcj.K

sys.path.insert(0, str(REPO / "scripts"))
try:
    PROG = runpy.run_path(str(REPO / "scripts/run-build.py"))
finally:
    sys.path.remove(str(REPO / "scripts"))


def pairs(d):
    return [[k, v] for k, v in d.items()]


def stacks_for(items, knowledge):
    return {i: item_stack(knowledge.items, i) for i in sorted(set(items))}


cases = {}

# =============== run-build.py supply =========================================================
rows = []
for fp in FIXTURES:
    name = fixture_name(fp)
    build = load_build(fp)
    for coal in ("item", "block", "ore"):
        row = {"fixture": fp.name, "coal": coal}
        try:
            give = PROG["supply_contents"](build, VK, coal)
            bins = PROG["supply_bins"](give, VK)
            boxes = PROG["supply_boxes"](give, VK)
            row.update({"give": dict(sorted(give.items())), "bins": bins, "boxes": boxes,
                        "item_stacks": stacks_for(give, VK)})
        except Exception as e:  # recorded, not hidden
            row["error"] = f"{type(e).__name__}: {e}"
        rows.append(row)
cases["supply_run_build"] = {
    "functions": ["scripts/run-build.py supply_contents(build, knowledge, coal) -> dict[str,int] (sorted by item here; the function's own order is give-insertion order)",
                  "supply_bins(give, knowledge) -> list[list[{item,count}]]", "supply_boxes(give, knowledge) -> list[{kind,pos,contents}]",
                  "supply_tool_stacks() -> list[{item,count}]"],
    "knowledge": "companion_jobs.load_vanilla_pack() (knowledge/26.3-446ec6bbd497 + sources/transforms/foods)",
    "constants": {k: PROG[k] for k in ("COAL_CONSUMERS", "COAL_FORMS", "BIN_TOOLS", "TOOL_SLOTS", "CHEST_SLOTS", "CAPS", "OFFSETS", "STATES",
                                       "SUPPLY_ROUNDS", "SUPPLY_MARGIN", "SUPPLY_FOOD", "SUPPLY_TOOLS")},
    "supply_tool_stacks": PROG["supply_tool_stacks"](),
    "depends_on": "mclab.gather_plan.plan (the gather planner) inside supply_contents: the Java port of that planner is outside this golden; compare 'give' only once it exists",
    "rows": rows}

pk = []
pool = sorted(VK.items)
stack_kinds = Counter(item_stack(VK.items, i) for i in pool)
for j in range(14):
    seed = f"pack-into-v1|{j}"
    rnd = rng(seed)
    items = {i: rnd.randint(1, 3 * item_stack(VK.items, i)) for i in rnd.sample(pool, rnd.randint(1, 24))}
    for extra in (M + "shulker_box", M + "ender_pearl", M + "oak_door", M + "water_bucket", M + "snowball"):
        if rnd.random() < 0.3:
            items[extra] = rnd.randint(1, 40)
    caps = PROG["CAPS"] if j % 3 else [rnd.randint(8, 40) for _ in range(rnd.randint(2, 6))]
    try:
        out = PROG["pack_into"](items, VK, caps)
        res = {"bins": out}
    except Exception as e:
        res = {"error": f"{type(e).__name__}: {e}"}
    pk.append({"seed": seed, "items": pairs(items), "caps": caps, "item_stacks": stacks_for(items, VK), **res})
cases["pack_into"] = {
    "function": "scripts/run-build.py pack_into(items, knowledge, caps) -> list[list[{item,count}]]; items iterated sorted by item; chunks of item_stack(knowledge.items,item); empty bins dropped",
    "constants": {"DEFAULT_STACK": DEFAULT_STACK},
    "rows": pk}

# =============== materials_of / materials_left / phase_left =====================================
mats = []
for fp in FIXTURES:
    build = load_build(fp)
    mats.append({"fixture": fp.name, "has_build_materials_key": bool(build.get("materials")),
                 "materials_of": pairs(cj.materials_of(build, VK))})
    b2 = {k: v for k, v in build.items() if k != "materials"}
    mats.append({"fixture": fp.name, "variant": "materials key removed (computed through schematic.material_list)",
                 "materials_of": pairs(cj.materials_of(b2, VK))})
    b3 = {**build, "materials": {M + "oak_planks": 7, M + "cobblestone": 3}}
    mats.append({"fixture": fp.name, "variant": "materials key overridden", "build_materials": b3["materials"],
                 "materials_of": pairs(cj.materials_of(b3, VK))})
cases["materials_of"] = {
    "function": "mclab.companion_jobs.materials_of(build, knowledge) -> dict[str,int] (the build's own 'materials' when present, else schematic.material_list over the pack's blocks; dict order recorded)",
    "rows": mats}

left = []


def world_from(cells_dict):
    return lambda *p: cells_dict.get(p)


for fp in FIXTURES:
    name = fixture_name(fp)
    build = load_build(fp)
    origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
    t = Template.from_build(build, origin, 0, False)
    worlds = []
    flat = {p: (M + "dirt" if p[1] < origin[1] else M + "air") for p in t.cells}
    worlds.append(("flat_floor_all_air_above", flat, {}))
    worlds.append(("finished", dict(t.cells), {}))
    for i in range(6):
        seed = f"materials-left-v1|{name}|{i}"
        rnd = rng(seed)
        w = dict(t.cells)
        cells = list(t.cells)
        for p in rnd.sample(cells, min(len(cells), 5 + i * 15)):
            w[p] = rnd.choice([M + "air", M + "stone", M + "dirt", t.cells[rnd.choice(cells)]])
        for p in rnd.sample(cells, min(len(cells), i * 4)):
            w.pop(p, None)  # unknown
        worlds.append((f"perturbed_{i}", w, {"seed": seed}))
    if name == "house-large":
        for sf in ("site_ready.json", "structure_done.json"):
            data = json.loads(open(f"{STAGES}/{sf}", encoding="utf-8").read())
            sw = {(x, y, z): s for x, y, z, s in data["cells"]}
            worlds.append((f"stage:{sf}", {p: sw.get(p) for p in t.cells}, {"stage_file_sha256": c.sha256(f"{STAGES}/{sf}")}))
    for label, w, extra in worlds:
        cells_list = c.world_cells({p: s for p, s in w.items()})
        unfinished, phase = cj.phase_left(t, world_from(w), VK)
        left.append({"fixture": fp.name, "origin": list(origin), "world": label, **extra, "world_cells_at_template_positions": cells_list,
                     "materials_left": pairs(cj.materials_left(t, world_from(w), VK)),
                     "phase_left": {"structure_unfinished": unfinished, "materials": pairs(phase)}})
cases["materials_left"] = {
    "functions": ["mclab.companion_jobs.materials_left(template, world, knowledge) -> dict[str,int]",
                  "mclab.companion_jobs.phase_left(template, world, knowledge) -> (bool, dict[str,int])"],
    "note": "world is a dict lookup over the listed template positions; absent = unknown (null). Dict orders are the functions' own and are recorded as [item,count] pairs.",
    "rows": left}

# =============== refill / withdraw plan helpers ==============================================


def make_world(chests):
    w = tcj.world()
    for p in chests:
        w[p] = M + "chest"
    return w


def body_for(knowledge, inv, chests, slots=36, rows=None):
    w = make_world(chests)
    b = FakeGatherBody(knowledge, w, dict(inv), slots=slots)
    for p, cont in chests.items():
        b.boxes[p] = dict(cont)
    if rows is not None:
        b._obs = {"body": {"inventory": rows}}
    return b, GatherState(containers={p: dict(cont) for p, cont in chests.items()})


POOL = [M + "oak_planks", M + "cobblestone", M + "spruce_planks", M + "stripped_birch_log", M + "oak_stairs", M + "lantern",
        M + "barrel", M + "anvil", M + "scaffolding", M + "iron_axe", M + "iron_pickaxe", M + "dirt", M + "bread", M + "cooked_beef",
        M + "shulker_box", M + "poppy", M + "oak_sapling", M + "bookshelf", M + "smoker", M + "glass_pane", M + "oak_door", M + "torch",
        M + "oak_slab", M + "stone_bricks", M + "iron_shovel", M + "water_bucket"]
FOODS_REAL = dict(VK.foods) if getattr(VK, "foods", None) else {}


def rand_inv(rnd, n, big=0.3):
    inv = {}
    for i in rnd.sample(POOL, n):
        inv[i] = rnd.choice([1, 3, 7, 16, 30, 64, 64 * 3, 64 * 9]) if rnd.random() < big else rnd.randint(1, 70)
    return inv


def rows_for(rnd, inv, knowledge):
    rows, slot = [], 0
    for item, n in inv.items():
        stack = item_stack(knowledge.items, item)
        left_ = n
        while left_ > 0:
            take = min(left_, rnd.randint(max(1, stack // 3), stack))
            rows.append({"slot": slot, "item": item, "count": take})
            slot += 1
            left_ -= take
    return rows


def kname(k):
    return "mini" if k is MINI else "vanilla"


def kn(name):
    return MINI if name == "mini" else VK


load_rows, mr_rows, wd_rows, mix_rows = [], [], [], []
real_run_gather = cj.run_gather
for i in range(40):
    seed = f"load-v1|{i}"
    rnd = rng(seed)
    kname_ = "mini" if i % 2 else "vanilla"
    knowledge = kn(kname_)
    held = rand_inv(rnd, rnd.randint(2, 14))
    chests = {}
    for ci in range(rnd.randint(1, 2)):
        chests[(2 + ci, 0, 2)] = rand_inv(rnd, rnd.randint(1, 8))
    wanted = {}
    for it in rnd.sample(POOL, rnd.randint(1, 9)):
        wanted[it] = rnd.choice([1, 5, 9, 49, 119, 223, 64 * 14, 64 * 2])
    first = rnd.sample(sorted(wanted), rnd.randint(0, min(2, len(wanted))))
    slots = 36
    use_rows = rnd.random() < 0.4
    rows = rows_for(rnd, held, knowledge) if use_rows else None
    body, state = body_for(knowledge, held, chests, slots, rows)
    foods = {i_: {"nutrition": rnd.randint(1, 10)} for i_ in (M + "bread", M + "cooked_beef") if rnd.random() < 0.6}
    body.foods = foods
    load = cj._load(wanted, body, knowledge, state, first=first)
    inp = {"seed": seed, "knowledge": kname_, "held": pairs(held), "slot_rows": rows, "chests": [[list(p), pairs(cn)] for p, cn in chests.items()],
           "foods": foods, "wanted": pairs(wanted), "first": first, "item_stacks": stacks_for([*held, *wanted, *[i for cn in chests.values() for i in cn]], knowledge)}
    load_rows.append({**inp, "result": pairs(load)})
    # _make_room on the same state, with the load just computed
    body2, state2 = body_for(knowledge, held, chests, slots, rows)
    body2.foods = foods
    calls = []

    def spy(plan, b, k, *a, _c=calls, **kw):
        _c.append([[type(t).__name__, pairs(dict(t.items)), c.ser(t.pos)] for t in plan.tasks])
        return real_run_gather(plan, b, k, *a, **kw)
    cj.run_gather = spy
    try:
        keep = frozenset(load) if i % 3 else cj._keeping(wanted, body2)
        free = 0 if i % 3 else 3
        cj._make_room(load if i % 3 else {}, keep, body2, knowledge, state2, wanted=wanted, free=free)
    finally:
        cj.run_gather = real_run_gather
    mr_rows.append({**inp, "load": pairs(load if i % 3 else {}), "keep": sorted(keep), "free": free, "deposit_tasks": calls,
                    "inventory_after": pairs(body2.inventory()),
                    "chests_after": [[list(p), pairs(cn)] for p, cn in state2.containers.items()]})

for i in range(30):
    seed = f"withdraw-v1|{i}"
    rnd = rng(seed)
    held = rand_inv(rnd, rnd.randint(0, 8))
    chests = {(2 + ci, 0, 2 + ci): rand_inv(rnd, rnd.randint(1, 8)) for ci in range(rnd.randint(1, 3))}
    needed = {it: rnd.choice([1, 4, 9, 30, 64, 200]) for it in rnd.sample(POOL, rnd.randint(1, 8))}
    delta = rnd.random() < 0.5
    body, state = body_for(MINI, held, chests)
    plan = cj._withdraw_plan(needed, body, state, delta=delta)
    wd_rows.append({"seed": seed, "held": pairs(held), "chests": [[list(p), pairs(cn)] for p, cn in chests.items()], "needed": pairs(needed),
                    "delta": delta, "tasks": [[type(t).__name__, [[i_, n] for i_, n in t.items], list(t.pos)] for t in plan.tasks]})

topups = []
for i in range(30):
    seed = f"topup-v1|{i}"
    rnd = rng(seed)
    held = rand_inv(rnd, rnd.randint(0, 6))
    if rnd.random() < 0.5:
        held[M + "scaffolding"] = rnd.choice([0, 10, 63, 64, 65, 100, 128, 200])
    if rnd.random() < 0.5:
        held[M + "bread"] = rnd.randint(0, 20)
    chests = {(2 + ci, 0, 2): rand_inv(rnd, rnd.randint(0, 6)) for ci in range(rnd.randint(0, 3))}
    for p in chests:
        if rnd.random() < 0.6:
            chests[p][M + "scaffolding"] = rnd.randint(0, 200)
        if rnd.random() < 0.6:
            chests[p][rnd.choice([M + "bread", M + "cooked_beef", M + "apple"])] = rnd.randint(0, 40)
    foods = {i_: {"nutrition": rnd.randint(1, 10)} for i_ in (M + "bread", M + "cooked_beef", M + "apple") if rnd.random() < 0.8}
    body, state = body_for(MINI, held, chests)
    body.foods = foods
    topups.append({"seed": seed, "held": pairs(held), "chests": [[list(p), pairs(cn)] for p, cn in chests.items()], "foods": foods,
                   "food_topup": pairs(cj._food_topup(body, state)), "scaffold_topup": pairs(cj._scaffold_topup(body, state)),
                   "held_food": cj._held_food(body), "stored": pairs(cj._stored(state))})

junk_rows = []
for i in range(30):
    seed = f"junk-v1|{i}"
    rnd = rng(seed)
    inv = rand_inv(rnd, rnd.randint(2, 14))
    inv[M + "dirt"] = rnd.randint(0, 100)
    wanted = {it: rnd.randint(1, 80) for it in rnd.sample(POOL, rnd.randint(0, 6))}
    foods = {i_: {"nutrition": 5} for i_ in (M + "bread", M + "cooked_beef") if rnd.random() < 0.5}
    stow = rnd.random() < 0.5
    junk_rows.append({"seed": seed, "inventory": pairs(inv), "wanted": pairs(wanted), "foods": sorted(foods), "stow_dirt": stow,
                      "junk": pairs(cj.junk(inv, wanted, foods, stow_dirt=stow)),
                      "keeping": sorted(cj._keeping(wanted, type("B", (), {"foods": foods})())),
                      "essential": [[i_, cj._essential(i_, type("B", (), {"foods": foods})())] for i_ in inv]})

cases["refill_helpers"] = {
    "functions": [
        "mclab.companion_jobs._load(wanted, body, knowledge, state, *, first=()) -> dict[str,int]",
        "mclab.companion_jobs._make_room(load, keep, body, knowledge, state, gather_options=None, *, wanted=(), free=0) -> None (effect: one Deposit task through run_gather)",
        "mclab.companion_jobs._withdraw_plan(needed, body, state, *, delta=False) -> PlanResult(Withdraw tasks)",
        "mclab.companion_jobs._food_topup(body, state) / _scaffold_topup(body, state) / _held_food / _stored",
        "mclab.companion_jobs.junk(inventory, wanted, foods=(), *, stow_dirt=False) / _keeping(wanted, body) / _essential(item, body)"],
    "constants": {"INVENTORY_SLOTS": cj.INVENTORY_SLOTS, "FOOD_KEEP": cj.FOOD_KEEP, "SCAFFOLD_CARRY": cj.SCAFFOLD_CARRY, "SCAFFOLD_STACK": cj.SCAFFOLD_STACK,
                  "TOOL_WORDS": list(cj.TOOL_WORDS), "SHULKER": cj.SHULKER, "MAX_REFILLS": cj.MAX_REFILLS, "DEFAULT_STACK": DEFAULT_STACK},
    "fakes": "mclab.gather_fake.FakeGatherBody (dict world, boxes = chest contents, slots=36); mclab.gather_runner.GatherState(containers=...). knowledge 'mini' = tests/fixtures/knowledge/mini (+ vanilla transforms/foods; every item stack 64); 'vanilla' = companion_jobs.load_vanilla_pack()",
    "order": "every dict is recorded in its Python insertion order (inventory, wanted, chest contents): order is semantic for _load's stable sorts and _withdraw_plan",
    "load": load_rows, "make_room": mr_rows, "withdraw_plan": wd_rows, "topups": topups, "junk": junk_rows}

# =============== the whole refill closure ===================================================
refill_rows = []


def run_refill(case_id, source, seed, cells, held, chests, shortfall, rows=None, foods_on=True, scaffold_site_level=False):
    path = SCRATCH / f"{case_id.replace('|', '_')}.build.json"
    size = (3, 2, 3)
    path.write_text(json.dumps(make_build(cells, size)), encoding="utf-8")
    w = make_world(chests)
    body = FakeGatherBody(MINI, w, {})
    state0 = GatherState()
    captured = {}

    def fake_run_build(template, b, blocks, *, on_need_materials, **kw):
        captured["refill"] = on_need_materials
        return cj.BuildReport(stop="done")

    real_rb = cj.run_build
    cj.run_build = fake_run_build
    try:
        cj.build_job(path, (4, 0, 4), 0, body, MINI, state=state0, build_only=True)
    finally:
        cj.run_build = real_rb
    # now the case's state
    body.inv = dict(held)
    for p in list(body.boxes):
        del body.boxes[p]
    for p, cn in chests.items():
        body.boxes[p] = dict(cn)
    state0.containers.clear()
    state0.containers.update({p: dict(cn) for p, cn in chests.items()})
    if rows is not None:
        body._obs = {"body": {"inventory": rows}}
    tasks_log, plan_log = [], []
    real_rg, real_plan = cj.run_gather, gp.plan

    def spy_rg(plan, b, k, *a, **kw):
        tasks_log.append([[type(t).__name__, c.ser(getattr(t, "items", None)) if not hasattr(t, "items") or isinstance(t.items, tuple) else None,
                           c.ser(getattr(t, "pos", None))] for t in plan.tasks])
        return real_rg(plan, b, k, *a, **kw)

    depth = [0]

    def spy_plan(targets, inventory, knowledge, *a, **kw):
        if depth[0] == 0:  # the outermost call only (plan recurses through _chest_first)
            inv_doc = pairs(dict(inventory)) if isinstance(inventory, dict) else c.ser(list(inventory))
            plan_log.append({"targets": pairs(dict(targets)), "keep": sorted(kw.get("keep") or ()), "inventory": inv_doc})
        depth[0] += 1
        try:
            return real_plan(targets, inventory, knowledge, *a, **kw)
        finally:
            depth[0] -= 1

    cj.run_gather, gp.plan = spy_rg, spy_plan
    before = body.inventory()
    try:
        ok = captured["refill"](dict(shortfall))
    finally:
        cj.run_gather, gp.plan = real_rg, real_plan
    refill_rows.append({
        "id": case_id, "source": source, "seed": seed,
        "template": {"origin": [4, 0, 4], "size": list(size), "cells": c.world_cells({k: v for k, v in cells.items()})},
        "inventory_before": pairs(before), "slot_rows": rows, "chests_before": [[list(p), pairs(cn)] for p, cn in chests.items()],
        "shortfall": pairs(shortfall),
        "result": {"returned": ok, "inventory_after": pairs(body.inventory()),
                   "chests_after": [[list(p), pairs(cn)] for p, cn in state0.containers.items()],
                   "boxes_after": [[list(p), pairs(cn)] for p, cn in body.boxes.items()],
                   "gather_run_tasks": tasks_log, "gather_plan_calls": plan_log}})


PL, CB, LAN = M + "oak_planks", M + "cobblestone", M + "lantern"
chest = (2, 0, 2)
# the existing tests' scenarios first
run_refill("test|decor_after_structure_1", "test_a_refill_while_the_structure_is_unfinished_carries_no_decor", None,
           {(0, 0, 0): PL, (1, 0, 0): CB, (0, 1, 0): LAN, (1, 1, 0): LAN}, {}, {chest: {PL: 5, LAN: 4}}, {PL: 1, CB: 1, LAN: 1})
run_refill("test|decor_only", "test_a_decor_only_request_mid_structure_is_still_served", None,
           {(0, 0, 0): PL, (0, 1, 0): LAN}, {}, {chest: {LAN: 4}}, {LAN: 1})
spruce, anvil = M + "spruce_planks", M + "anvil"
run_refill("test|full_inventory_lantern_in_chest", "test_refill_skips_gather_when_chests_cover_wanted (case 1)", None,
           {(0, 0, 0): PL, (1, 0, 0): CB}, {M + "scaffolding": 50, spruce: 64 * 34, anvil: 1}, {chest: {LAN: 4}},
           {spruce: 64 * 34, anvil: 1, LAN: 4})
run_refill("test|cobble_missing", "test_refill_skips_gather_when_chests_cover_wanted (case 2)", None,
           {(0, 0, 0): PL, (1, 0, 0): CB}, {M + "scaffolding": 50, M + "iron_pickaxe": 1, spruce: 64 * 33, anvil: 1}, {chest: {LAN: 4}},
           {spruce: 64 * 33, anvil: 1, LAN: 4, CB: 3})
# seeded inventory and chest states
TPL_ITEMS = [PL, CB, LAN, M + "oak_stairs", M + "barrel", M + "glass_pane", M + "torch", M + "oak_door", M + "bookshelf"]
for i in range(24):
    seed = f"refill-v1|{i}"
    rnd = rng(seed)
    cells = {}
    for p in rnd.sample([(x, y, z) for x in range(3) for y in range(2) for z in range(3)], rnd.randint(2, 12)):
        cells[p] = rnd.choice(
            [PL, CB, LAN + "[hanging=false,waterlogged=false]", M + "oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
             M + "barrel[facing=up,open=false]", M + "bookshelf"])
    held = rand_inv(rnd, rnd.randint(0, 10))
    if rnd.random() < 0.6:
        held[M + "scaffolding"] = rnd.choice([10, 50, 64, 128])
    chests = {(2 + ci, 0, 2): rand_inv(rnd, rnd.randint(0, 8)) for ci in range(rnd.randint(0, 2))}
    wanted_pool = sorted({s.partition("[")[0] for s in cells.values()} | {M + "cobblestone", M + "oak_planks"})
    shortfall = {it: rnd.choice([1, 2, 5, 12, 40, 100]) for it in rnd.sample(wanted_pool, rnd.randint(0, min(4, len(wanted_pool))))}
    if rnd.random() < 0.3 or not shortfall:
        shortfall[M + "bread"] = 0  # a food-only trip (n=0 is dropped by the refill)
        shortfall = {k: v for k, v in shortfall.items() if v > 0}
    rows = rows_for(rnd, held, MINI) if rnd.random() < 0.3 else None
    run_refill(f"seeded|{i}", f"seeded refill state, seed {seed!r}", seed, cells, held, chests, shortfall, rows)
cases["refill"] = {
    "function": "the closure companion_jobs.build_job(...).refill(shortfall) -> bool, reached as tests/test_companion_jobs.py::_captured_refill does: companion_jobs.run_build is replaced by a stub that stores on_need_materials, build_job(build_only=True) runs against an empty FakeGatherBody, then the case's inventory and chests are installed and refill is called",
    "fakes": "mclab.gather_fake.FakeGatherBody(knowledge=tests/fixtures/knowledge/mini, world=tests/test_companion_jobs.py::world() + chests, slots=36); GatherState(containers=...); run_gather and gather_plan.plan are wrapped to record their calls and then run for real",
    "recorded_calls": "gather_run_tasks: one list per run_gather call, tasks as [Type, items-or-null, pos]; gather_plan_calls: targets/keep/inventory of each gather_plan.plan call",
    "constants": {"MAX_REFILLS": cj.MAX_REFILLS},
    "rows": refill_rows}

for k, v in cases.items():
    p = write("supply", k, v, depth=2)
    print(k, p.name, p.stat().st_size, len(v.get("rows", [])))
