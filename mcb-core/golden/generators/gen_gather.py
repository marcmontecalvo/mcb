# ruff: noqa: E501
"""Gather: the cost planner, its scheduler, the small choices (margins, kit, tools, hunt weapon)
and the candidate rules, recorded from the real Python gather modules of this checkout.

The storage pass (batching gathers behind chests) is not ported, so ``add_storage`` is
replaced by one that passes the tasks through; everything else is the module as it is.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace

import common as c

# The shared helpers name one fixed checkout; this generator records the one it lies in.
HERE = Path(__file__).resolve().parents[3]
c.OUT = HERE / "mcb-core" / "golden"
for sub in ("scripts", "tests", "src"):
    sys.path.insert(0, str(HERE / sub))

import mclab.gather_plan as gp  # noqa: E402
from mclab.gather_options import GatherOptions  # noqa: E402
from mclab.gather_tasks import Craft, Gather, Smelt  # noqa: E402

from mclab import companion_combat as combat  # noqa: E402
from mclab import gather_kit, gather_options  # noqa: E402
from mclab import gather_runner as gr  # noqa: E402
from mclab.knowledge import Drop  # noqa: E402

assert Path(gp.__file__).is_relative_to(HERE), gp.__file__

M = "minecraft:"
K = c.blocks_pack()
gp.add_storage = lambda tasks, counts, boxes, k, goal, keep=(): SimpleNamespace(
    tasks=tuple(tasks), needs_chest=False, stored={}
)


def pairs(d):
    return [[k, v] for k, v in d.items()]


def mc(d: dict) -> dict:
    return {
        (k if k.startswith("#") else M + k if ":" not in k else k): v
        for k, v in d.items()
    }


# =============== plan ========================================================================
def stacks(counts: dict, worn: dict | None = None) -> list[dict]:
    """An inventory as the body reports it: one entry per tool piece, with its wear."""
    out = []
    for item, n in counts.items():
        top = K.items.get(item, {}).get("durability")
        if not top:
            out.append({"item": item, "count": n})
            continue
        used = (worn or {}).get(item, [])
        for i in range(n):
            damage = used[i] if i < len(used) else 0
            out.append({"item": item, "count": 1, "damage": damage, "max_damage": top})
    return out


def plan_case(name: str, targets: dict, held: dict | None = None, **kw) -> dict:
    targets, held = mc(targets), mc(held or {})
    worn = mc(kw.pop("worn", {}))
    stations = kw.pop("stations", [])
    known = [M + b if ":" not in b else b for b in kw.pop("known", [])]
    food, starter = kw.pop("food", None), kw.pop("starter", False)
    kit, prefer = kw.pop("kit", None), kw.pop("prefer", None)
    assert not kw, kw
    inventory = stacks(held, worn)
    result = gp.plan(
        targets,
        inventory,
        K,
        dict.fromkeys(stations, True),
        known_blocks=known,
        prefer=None if prefer is None else mc(prefer),
        food_target=food,
        starter_tools=starter,
        kit=GatherOptions(spare_pickaxes=kit[0], carry_logs=kit[1]) if kit else None,
    )
    return {
        "name": name,
        "targets": pairs(targets),
        "inventory": inventory,
        "stations": stations,
        "known": known,
        "prefer": None if prefer is None else pairs(mc(prefer)),
        "food": food,
        "starter": starter,
        "kit": list(kit) if kit else None,
        "tasks": list(result.tasks),
        "missing": list(result.missing),
        "cost": result.estimated_cost,
        "surplus": pairs(result.surplus),
    }


WOOD_AGE = {"oak_log": 12, "cobblestone": 40, "wooden_pickaxe": 1, "stone_pickaxe": 1}
plans = [
    plan_case("nothing", {}),
    plan_case("already_held", {"oak_planks": 4}, {"oak_planks": 8}),
    plan_case("one_log", {"oak_log": 1}),
    plan_case("planks", {"oak_planks": 17}),
    plan_case("sticks", {"stick": 5}),
    plan_case("any_log", {"#minecraft:logs": 10}),
    plan_case("any_log_seen_spruce", {"#minecraft:logs": 10}, known=["spruce_log"]),
    plan_case("any_planks_held_birch", {"#minecraft:planks": 12}, {"birch_log": 2}),
    plan_case("any_planks_partly", {"#minecraft:planks": 12}, {"birch_planks": 5}),
    plan_case("any_wool", {"#minecraft:wool": 3}),
    plan_case(
        "group_and_member", {"oak_planks": 4, "#minecraft:planks": 9}, {"oak_log": 1}
    ),
    plan_case("empty_group", {"#minecraft:no_such_tag": 2}),
    plan_case("unreachable_group", {"#minecraft:chest_boats": 1}),
    plan_case("wooden_pickaxe", {"wooden_pickaxe": 1}),
    plan_case("stone_pickaxe", {"stone_pickaxe": 1}),
    plan_case("stone_pickaxe_starter", {"stone_pickaxe": 1}, starter=True),
    plan_case(
        "stone_pickaxe_starter_wood",
        {"stone_pickaxe": 1},
        {"wooden_pickaxe": 1, "oak_log": 2},
        starter=True,
    ),
    plan_case(
        "stone_pickaxe_starter_iron",
        {"stone_pickaxe": 1},
        {"iron_pickaxe": 1},
        starter=True,
    ),
    plan_case("iron_pickaxe", {"iron_pickaxe": 1}),
    plan_case(
        "iron_pickaxe_starter_kit", {"iron_pickaxe": 1}, starter=True, kit=(3, 16)
    ),
    plan_case("iron_pickaxe_kit_held", {"iron_pickaxe": 1}, WOOD_AGE, kit=(3, 16)),
    plan_case("diamond_pickaxe", {"diamond_pickaxe": 1}),
    plan_case("diamond_pickaxe_kit", {"diamond_pickaxe": 1}, kit=(2, 8), starter=True),
    plan_case("netherite_is_missing", {"netherite_pickaxe": 1}),
    plan_case("bucket_table_known", {"bucket": 2}, stations=["crafting_table"]),
    plan_case(
        "bucket_stations_known", {"bucket": 2}, stations=["crafting_table", "furnace"]
    ),
    plan_case("cobble_300", {"cobblestone": 300}),
    plan_case("cobble_2000", {"cobblestone": 2000}),
    plan_case(
        "cobble_300_worn",
        {"cobblestone": 300},
        {"stone_pickaxe": 1},
        worn={"stone_pickaxe": [120]},
    ),
    plan_case("stone_100", {"stone": 100}),
    plan_case("stone_bricks_200", {"stone_bricks": 200}),
    plan_case("glass_64", {"glass": 64}),
    plan_case("glass_coal_held", {"glass": 64}, {"coal": 10}),
    plan_case("glass_charcoal_held", {"glass": 9}, {"charcoal": 1, "sand": 9}),
    plan_case("glass_pane", {"glass_pane": 30}),
    plan_case("charcoal", {"charcoal": 8}),
    plan_case("torch", {"torch": 16}),
    plan_case("coal_from_block", {"coal": 18}, {"coal_block": 3}),
    plan_case("coal_block", {"coal_block": 1}),
    plan_case("iron_ingot_held_one", {"iron_ingot": 12}, {"iron_ingot": 1}),
    plan_case("iron_block_unwrap", {"iron_ingot": 9}, {"iron_block": 1}),
    plan_case("gold_ingot", {"gold_ingot": 3}),
    plan_case("copper_ingot", {"copper_ingot": 5}),
    plan_case("lapis", {"lapis_lazuli": 9}),
    plan_case("redstone", {"redstone": 9}),
    plan_case("flint", {"flint": 3}),
    plan_case("flint_and_steel", {"flint_and_steel": 1}),
    plan_case("apple", {"apple": 1}),
    plan_case("sapling", {"oak_sapling": 2}),
    plan_case("white_wool", {"white_wool": 4}),
    plan_case("white_wool_shears", {"white_wool": 4}, {"shears": 1}),
    plan_case("white_bed", {"white_bed": 1}),
    plan_case("red_wool", {"red_wool": 3}),
    plan_case("leather", {"leather": 5}),
    plan_case("leather_sword", {"leather": 5}, {"iron_sword": 1}),
    plan_case("leather_bow", {"leather": 5}, {"bow": 1, "arrow": 8}),
    plan_case(
        "leather_worn_sword",
        {"leather": 5},
        {"iron_sword": 1, "stone_axe": 1},
        worn={"iron_sword": [249]},
    ),
    plan_case("beef_known_cow", {"beef": 3}, known=["cow"]),
    plan_case("cooked_beef", {"cooked_beef": 6}),
    plan_case("mutton_or_wool", {"mutton": 2, "white_wool": 2}),
    plan_case("feather_arrow", {"arrow": 8}),
    plan_case("string", {"string": 2}),
    plan_case("bone", {"bone": 2}),
    plan_case("vine", {"vine": 3}),
    plan_case("vine_shears", {"vine": 3}, {"shears": 1}),
    plan_case("stripped_log", {"stripped_oak_log": 6}),
    plan_case("stripped_log_axe", {"stripped_oak_log": 6}, {"iron_axe": 1}),
    plan_case("stripped_birch", {"stripped_birch_log": 40}),
    plan_case("chest", {"chest": 4}),
    plan_case(
        "chest_mixed_planks", {"chest": 2}, {"spruce_planks": 7, "oak_planks": 3}
    ),
    plan_case("barrel", {"barrel": 3}),
    plan_case("bookshelf", {"bookshelf": 2}),
    plan_case("ladder_door_fence", {"ladder": 12, "oak_door": 3, "oak_fence": 9}),
    plan_case(
        "spruce_house", {"spruce_planks": 64, "spruce_stairs": 24, "spruce_door": 1}
    ),
    plan_case(
        "house",
        {
            "cobblestone": 120,
            "oak_planks": 180,
            "glass_pane": 16,
            "oak_door": 2,
            "torch": 12,
            "oak_stairs": 48,
            "furnace": 1,
            "chest": 2,
        },
        starter=True,
    ),
    plan_case(
        "house_mid_job",
        {"cobblestone": 120, "oak_planks": 180, "glass_pane": 16, "oak_door": 2},
        {
            "cobblestone": 60,
            "oak_log": 20,
            "stone_pickaxe": 1,
            "stone_axe": 1,
            "sand": 3,
        },
        worn={"stone_pickaxe": [100], "stone_axe": [17]},
        stations=["crafting_table"],
        known=["sand", "oak_log"],
        starter=True,
    ),
    plan_case("dirt_200", {"dirt": 200}),
    plan_case("dirt_sand_gravel", {"dirt": 64, "sand": 64, "gravel": 32}),
    plan_case("bricks", {"brick": 8, "bricks": 4}),
    plan_case("clay_ball", {"clay_ball": 4}),
    plan_case("terracotta", {"terracotta": 4}),
    plan_case("smooth_stone", {"smooth_stone": 6}),
    plan_case("obsidian", {"obsidian": 1}),
    plan_case("obsidian_held", {"obsidian": 2}, {"diamond_pickaxe": 1}),
    plan_case("diamonds", {"diamond": 3}, {"iron_pickaxe": 1}),
    plan_case(
        "diamond_worn",
        {"diamond": 3},
        {"iron_pickaxe": 1},
        worn={"iron_pickaxe": [248]},
    ),
    plan_case("emerald", {"emerald": 1}, {"iron_pickaxe": 2}),
    plan_case("unknown_item", {"no_such_item": 1}),
    plan_case("unreachable_mixed", {"nether_star": 1, "oak_planks": 2}),
    plan_case("enchanted_table", {"enchanting_table": 1}),
    plan_case("smithing_station", {"netherite_ingot": 1}),
    plan_case("stone_cutter_only", {"cut_copper": 4}),
    plan_case("pickaxe_held_target", {"stone_pickaxe": 2}, {"stone_pickaxe": 1}),
    plan_case(
        "iron_pick_and_iron", {"iron_pickaxe": 1, "raw_iron": 5, "cobblestone": 20}
    ),
    plan_case("axe_target_and_logs", {"stone_axe": 1, "oak_log": 90}),
    plan_case("logs_300", {"oak_log": 300}),
    plan_case(
        "prefer_birch",
        {"birch_planks": 8, "#minecraft:logs": 4},
        prefer={"birch_log": 0.5},
    ),
    plan_case("prefer_none", {"#minecraft:logs": 4, "glass": 2}, prefer={}),
    plan_case("known_ore", {"iron_ingot": 4}, {"stone_pickaxe": 1}, known=["iron_ore"]),
    plan_case(
        "known_unlisted",
        {"mossy_cobblestone": 4},
        {"stone_pickaxe": 1},
        known=["mossy_cobblestone"],
    ),
    plan_case("food_10", {"oak_log": 4}, food=10),
    plan_case("food_10_held_bread", {"oak_log": 4}, {"bread": 1}, food=10),
    plan_case("food_enough", {"oak_log": 4}, {"bread": 4}, food=10),
    plan_case("food_known_pig", {}, known=["pig"], food=20),
    plan_case("food_known_apples", {}, {"apple": 1}, food=7),
    plan_case("bread", {"bread": 2}),
    plan_case("cake", {"cake": 1}),
    plan_case("milk", {"milk_bucket": 1}),
    plan_case("ink", {"ink_sac": 2}),
    plan_case("boat_shield_sign", {"oak_boat": 1, "shield": 1, "oak_sign": 2}),
    plan_case("rail_hopper", {"rail": 16, "hopper": 1, "minecart": 1}),
    plan_case("piston_dispenser", {"piston": 2, "dispenser": 1}),
    plan_case("lantern", {"lantern": 2}),
    plan_case("armour", {"iron_helmet": 1, "iron_chestplate": 1, "leather_boots": 1}),
    # What is held counts first toward the wants that name it; the rest is free.
    plan_case(
        "held_ingots_wanted",
        {"iron_ingot": 3, "iron_pickaxe": 1},
        {"iron_ingot": 3},
    ),
    plan_case("held_ingots_partly", {"iron_ingot": 16}, {"iron_ingot": 8}),
    plan_case(
        "held_planks_for_group",
        {"#minecraft:planks": 4, "chest": 1},
        {"oak_planks": 4},
    ),
    plan_case("held_coal_ore", {"coal": 64}, {"coal_ore": 64}),
    plan_case(
        "held_copper_ore_part",
        {"copper_ingot": 20},
        {"deepslate_copper_ore": 5},
        stations=["crafting_table", "furnace"],
    ),
    plan_case(
        "held_iron_ore_and_blocks",
        {"iron_ingot": 30},
        {"iron_block": 2, "iron_ore": 12},
        stations=["crafting_table", "furnace"],
    ),
    plan_case(
        "tool_own_material",
        {"gold_nugget": 4, "oak_planks": 4},
        stations=["crafting_table", "furnace"],
    ),
    plan_case(
        "tool_batch",
        {"stone_pickaxe": 3},
        {"cobblestone": 2},
        stations=["crafting_table", "furnace"],
    ),
    plan_case(
        "tools_beyond_held",
        {"cobblestone": 130},
        {"wooden_pickaxe": 2},
        stations=["crafting_table", "furnace"],
    ),
]

# Seeded draws over everything the planner can make, from inventories of every kind.
ALL = sorted(
    gp._Model(K, {}, {}, {}, gp.DEFAULT_STATIONS, (), gp.DEFAULT_PREFER).producible
)
TOOLS = [i for i in sorted(K.items) if (K.items[i].get("tool") or {}).get("kind")]
STUFF = [
    M + i
    for i in (
        "oak_log birch_log oak_planks stick cobblestone coal charcoal raw_iron iron_ingot "
        "sand dirt beef bread white_wool coal_block diamond arrow crafting_table furnace"
    ).split()
]
for i in range(60):
    r = c.rng("gather-v1", "plan", i)
    targets = {
        r.choice(ALL): r.choice((1, 2, 3, 8, 17, 64, 130))
        for _ in range(r.randint(1, 4))
    }
    held = {r.choice(STUFF): r.randint(1, 40) for _ in range(r.randint(0, 5))}
    worn = {}
    for tool in (r.choice(TOOLS) for _ in range(r.randint(0, 3))):
        held[tool] = r.randint(1, 2)
        top = K.items[tool].get("durability") or 0
        worn[tool] = [r.randrange(top) for _ in range(held[tool])] if top else []
    plans.append(
        plan_case(
            f"seeded_{i}",
            targets,
            held,
            worn=worn,
            stations=[s for s in ("crafting_table", "furnace") if r.random() < 0.3],
            known=r.sample(sorted(K.sources), r.choice((0, 0, 1, 3))),
            food=r.choice((None, None, 6, 14)),
            starter=r.random() < 0.4,
            kit=r.choice((None, None, (3, 16), (1, 0))),
        )
    )

# =============== scheduler ===================================================================
STATION_OF = {"inventory": Craft, "crafting_table": Craft, "furnace": Smelt}


def stub(key: str, group: str):
    if group == "gather":
        return Gather(key, 1, None, "hand", key, 1)
    if group == "furnace":
        return Smelt(key, 1, "f", 1, group, key, "x")
    return Craft(key, 1, group, key, ())


def label(task) -> str:
    return task.block if isinstance(task, Gather) else task.recipe_id


def schedule_case(name: str, groups: dict, deps: dict) -> dict:
    out = gp._schedule({k: [stub(k, g)] for k, g in groups.items()}, deps)
    return {
        "name": name,
        "groups": pairs(groups),
        "deps": [[k, sorted(v)] for k, v in deps.items()],
        "order": [label(t) for t in out],
    }


schedules = [
    schedule_case("empty", {}, {}),
    schedule_case(
        "group_together",
        {"d": "crafting_table", "c": "inventory", "b": "crafting_table", "a": "gather"},
        {"d": {"c"}, "b": {"a"}, "c": {"a"}},
    ),
    schedule_case(
        "split_gather",
        {
            "pick": "crafting_table",
            "stone": "gather",
            "stone#rest": "gather",
            "bricks": "crafting_table",
        },
        {"pick": {"stone"}, "stone#rest": {"pick"}, "bricks": {"stone"}},
    ),
    schedule_case("cycle", {"a": "gather", "b": "inventory"}, {"a": {"b"}, "b": {"a"}}),
]
for i in range(20):
    r = c.rng("gather-v1", "schedule", i)
    keys = [f"k{n}" for n in range(r.randint(3, 12))]
    groups = {k: r.choice(("gather", "gather", *STATION_OF)) for k in keys}
    deps = {
        k: {keys[j] for j in range(n + 1, len(keys)) if r.random() < 0.25}
        for n, k in enumerate(keys)
    }
    for k in keys:
        if groups[k] == "gather" and r.random() < 0.2:
            groups[k + gp.REST] = "gather"
            deps[k + gp.REST] = {r.choice(keys)} - {k}
    schedules.append(schedule_case(f"seeded_{i}", groups, deps))

# The cases where the Java planner deliberately differs from this one (when a worn tool's replacement is
# planned, mcb-core/gather/API.md "Differs from the old Python"): their outputs are the Java planner's.
JAVA_PLANS = json.loads(
    (Path(__file__).with_name("gather_java_plans.json")).read_text(encoding="utf-8")
)
assert set(JAVA_PLANS) <= {row["name"] for row in plans}, JAVA_PLANS.keys()
for row in plans:  # Java also takes an ore's deepslate twin, which gives the same
    for task in row["tasks"]:
        block = task.get("block", "")
        if task["type"] == "Gather" and block.endswith("_ore"):
            deep = "minecraft:deepslate_"
            twin = (
                block.replace(deep, "minecraft:")
                if block.startswith(deep)
                else block.replace("minecraft:", deep)
            )
            task["alternatives"] = [[task["item"], twin], *task["alternatives"]]
plans = [row | JAVA_PLANS.get(row["name"], {}) for row in plans]

c.write("gather", "plan", {"cases": plans, "schedules": schedules}, depth=2)

# =============== helpers =====================================================================
helpers: dict = {}
helpers["margin"] = [
    {"min": lo, "max": hi, "chance": ch, "margin": gp.margin_for(Drop("x", lo, hi, ch))}
    for lo, hi in ((1, 1), (0, 2), (1, 3), (4, 9))
    for ch in (1.0, 0.75, 0.5, 0.4, 0.25, 0.1, 0.05, 0.02, 0.01)
]
helpers["food_needed"] = [
    {"ticks": t, "food": f, "points": gp.food_needed(t, f)}
    for t in (0, 1, 79, 80, 81, 800, 12345.5)
    for f in (0, 5, 6, 7, 13, 20)
]
helpers["pickaxe_for"] = [
    {"need": n, "item": gather_kit.pickaxe_for(K, n)} for n in range(7)
]
helpers["harvest_rank"] = pairs(
    {b: gather_options.harvest_rank(K, b) for b in sorted(K.drops)}
)
helpers["harvest_rank_unlisted"] = gather_options.harvest_rank(K, M + "no_such_block")

rows = []
for i in range(40):
    r = c.rng("gather-v1", "kit", i)
    ores = [
        [
            M + r.choice(("iron", "coal", "diamond", "gold")) + "_ore",
            r.choice(("wood", "stone", "iron", "diamond", "hand")),
        ]
        for _ in range(r.randint(0, 3))
    ]
    held = {r.choice(TOOLS): r.randint(1, 4) for _ in range(r.randint(0, 3))}
    held.update(
        {
            M + r.choice(("oak", "birch", "spruce")) + "_log": r.randint(1, 20)
            for _ in range(r.randint(0, 3))
        }
    )
    opts = GatherOptions(
        spare_pickaxes=r.randint(0, 4), carry_logs=r.choice((0, 8, 16))
    )
    tasks = [Gather(b, 1, "pickaxe", t, "x", 1) for b, t in ores]
    tasks.append(Gather(M + "stone", 1, "pickaxe", "wood", "x", 1))
    rows.append(
        {
            "ores": ores,
            "held": pairs(held),
            "spare": opts.spare_pickaxes,
            "logs": opts.carry_logs,
            "extra": pairs(gather_kit.kit_targets(tasks, held, K, opts)),
        }
    )
helpers["kit"] = rows

MINED = [
    M + b
    for b in (
        "stone iron_ore diamond_ore oak_log dirt sand obsidian "
        "gold_ore oak_leaves vine glass coal_ore gravel"
    ).split()
]
rows = []
for i in range(60):
    r = c.rng("gather-v1", "tool", i)
    held = {r.choice(TOOLS): 1 for _ in range(r.randint(0, 6))}
    block = r.choice(MINED)
    rows.append(
        {
            "held": sorted(held),
            "block": block,
            "lowest": gather_options.pick_tool(K, held, block, "lowest_sufficient"),
            "best": gather_options.pick_tool(K, held, block, "best"),
        }
    )
helpers["pick_tool"] = rows

ANIMALS = [
    M + a
    for a in (
        "cow",
        "pig",
        "sheep",
        "chicken",
        "rabbit",
        "cod",
        "camel",
        "goat",
        "turtle",
        "armadillo",
        "donkey",
    )
]
ARMS = [M + "bow", M + "arrow", M + "trident", *sorted(combat.WEAPONS)]
rows = []
for i in range(120):
    r = c.rng("gather-v1", "weapon", i)
    held = {r.choice(ARMS): r.randint(1, 2) for _ in range(r.randint(0, 4))}
    worn = {
        a: [r.choice((1, 2, 3, 50)) for _ in range(n)]
        for a, n in held.items()
        if K.items.get(a, {}).get("durability") and r.random() < 0.6
    }
    animal = r.choice((None, *ANIMALS))
    w = combat.hunt_weapon(animal, held, worn)
    t = combat.tactic(animal, held) if animal else None
    rows.append(
        {
            "animal": animal,
            "held": pairs(held),
            "worn": pairs(worn),
            "weapon": w.item if w else None,
            "tactic": None if t is None else {"weapon": t.weapon, "wire": t.wire()},
        }
    )
helpers["hunt"] = rows
c.write("gather", "helpers", helpers, depth=2)

# =============== candidates ==================================================================
SIZE = 7
PALETTE = (
    [M + "stone"] * 8
    + [M + "dirt"] * 3
    + [M + "air"] * 6
    + [
        M + "coal_ore",
        M + "coal_ore",
        M + "gravel",
        M + "water[level=0]",
        M + "lava[level=0]",
        M + "oak_slab[type=bottom,waterlogged=true]",
        M + "cave_air",
        None,
    ]
)


class World:
    def __init__(self, cells):
        self.cells = cells

    def world(self, *p):
        return self.cells.get(p)

    def find_all(self, block, within=None):
        return [p for p, s in sorted(self.cells.items()) if s and c.ident(s) == block]


rows = []
for i in range(24):
    r = c.rng("gather-v1", "world", i)
    layered = i % 2 == 0  # half the worlds are ground with air on top, half are noise
    cells = {}
    for x in range(SIZE):
        for y in range(SIZE):
            for z in range(SIZE):
                state = r.choice(PALETTE)
                if layered and y >= 5 and state is not None:
                    state = M + "air"
                cells[(x, y, z)] = state
    body = World(cells)
    here = (r.randint(1, 5), r.randint(1, 6), r.randint(1, 5))
    block = r.choice((M + "stone", M + "coal_ore", M + "dirt"))
    found = body.find_all(block)
    need = r.choice((1, 2, 6, 30))
    radius, up, down = r.choice(((24.0, 6, 12), (3.0, 1, 2), (2.5, 4, 4)))
    inner = [p for p in found if all(0 < v < SIZE - 1 for v in p)]
    rows.append(
        {
            "cells": c.world_cells({p: s for p, s in cells.items() if s is not None}),
            "here": list(here),
            "block": block,
            "sealed": [list(p) for p in inner if gr._sealed(body, p)],
            "sealed_unknown_ok": [
                list(p) for p in inner if gr._sealed(body, p, unknown_ok=True)
            ],
            "floored": [
                list(p)
                for p in sorted(cells)
                if gr._floored(body, p, here) and p == (here[0], here[1] - 1, here[2])
            ],
            "buried": {
                "radius": radius,
                "up": up,
                "down": down,
                "tops": [
                    list(p) for p in gr.buried_tops(body, block, here, radius, up, down)
                ],
            },
            "need": need,
            "by_yield": [list(p) for p in gr._by_yield(found, here, need)],
        }
    )

ranges = []
for i in range(60):
    r = c.rng("gather-v1", "range", i)
    home = (r.randint(-9, 9), r.randint(50, 70), r.randint(-9, 9))
    p = (
        home[0] + r.randint(-40, 40),
        home[1] + r.choice((0, 5, 6, 7, -11, -12, -13, 47, 48, 49, -48, -49)),
        home[2] + r.randint(-30, 30),
    )
    start_y = home[1] + r.randint(-4, 4)
    ranges.append(
        {
            "pos": list(p),
            "home": list(home),
            "start_y": start_y,
            "near": gr._near(p, home),
            "seen": gr._seen_near(p, home, start_y, 32),
        }
    )
c.write("gather", "candidates", {"worlds": rows, "ranges": ranges}, depth=2)
