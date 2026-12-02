"""Gathering planner against the real vanilla pack dumped from the game."""

import dataclasses
import json
import math
import random
from collections import Counter
from pathlib import Path

import pytest

from mclab.gather_check import Replay
from mclab.gather_plan import (
    Craft,
    Equip,
    Gather,
    Hunt,
    PlaceContainer,
    Shear,
    Smelt,
    Transform,
    check_order,
    plan,
    summarize,
)
from mclab.knowledge import load_pack
from mclab.schematic import load_litematic, material_list

ROOT = Path(__file__).parent.parent
PACK = ROOT / "knowledge" / "26.3-f7dba04d8b5b"
K = load_pack(
    PACK,
    sources=ROOT / "knowledge" / "sources" / "vanilla-26.3.json",
    transforms=ROOT / "knowledge" / "transforms" / "vanilla-26.3.json",
    foods=ROOT / "knowledge" / "sources" / "foods-26.3.json",
)
REAL_MOBS = PACK / "mobs.json"
# Until the Java re-dump lands, the contract-shaped vanilla mobs fixture stands in.
K_MOBS = (
    K
    if REAL_MOBS.is_file()
    else load_pack(
        PACK,
        sources=ROOT / "knowledge" / "sources" / "vanilla-26.3.json",
        transforms=ROOT / "knowledge" / "transforms" / "vanilla-26.3.json",
        foods=ROOT / "knowledge" / "sources" / "foods-26.3.json",
        mobs=ROOT / "tests" / "fixtures" / "knowledge" / "vanilla-mobs.json",
    )
)
K_NO_MOBS = dataclasses.replace(K, mobs={})
M = "minecraft:"
MOB_DROP_ITEMS = {
    M + "bookshelf",
    M + "book",
    M + "leather",
    M + "red_bed",
    M + "white_wool",
    M + "red_wool",
}


def _of(result, cls):
    return [t for t in result.tasks if isinstance(t, cls)]


def _idx(result, pred):
    return next(i for i, t in enumerate(result.tasks) if pred(t))


def _planned(targets, inventory=None, k=K_NO_MOBS, **kw):
    r = plan(targets, inventory or {}, k, **kw)
    problems = check_order(
        r.tasks, inventory or {}, k, kw.get("stations"), kw.get("storage")
    )
    assert problems == []
    return r


def test_tool_is_made_before_anything_that_needs_it():
    r = _planned({M + "iron_pickaxe": 1})

    assert r.ok
    wooden_at = _idx(
        r, lambda t: isinstance(t, Craft) and t.result == M + "wooden_pickaxe"
    )
    first_equip = _idx(r, lambda t: isinstance(t, Equip))
    first_mine = _idx(r, lambda t: isinstance(t, Gather) and t.tool_kind)
    assert wooden_at < first_equip < first_mine


def test_check_order_flags_a_gather_without_its_tool():
    bad = (Gather(M + "stone", 3, "pickaxe", "wood", M + "cobblestone", 3),)

    assert check_order(bad, {}, K)


def test_smelting_fuel_is_whole_items_not_a_coal_block():
    r = _planned({M + "iron_ingot": 3})

    smelt = _of(r, Smelt)[0]
    assert smelt.fuel != M + "coal_block"
    assert smelt.fuel_count == math.ceil(3 * 200 / K.items[smelt.fuel]["fuel_ticks"])
    assert M + "coal_block" not in {t.result for t in _of(r, Craft)}


def test_held_fuel_is_used_before_buying_more():
    inv = {M + "coal": 1}

    r = _planned({M + "iron_ingot": 3}, inv)

    smelt = _of(r, Smelt)[0]
    assert (smelt.fuel, smelt.fuel_count) == (M + "coal", 1)
    assert not any(t.block == M + "coal_ore" for t in _of(r, Gather))


def test_planks_are_crafted_once_and_leftovers_are_counted():
    r = _planned({M + "stick": 4, M + "crafting_table": 1})

    planks = [t for t in _of(r, Craft) if t.result.endswith("_planks")]
    assert len(planks) == 1
    assert planks[0].times == 2  # 2 for sticks + 4 for the table = 6 -> 8 planks
    assert r.surplus[planks[0].result] == 2


def test_two_hundred_cobblestone_upgrades_to_stone_pickaxes():
    r = _planned({M + "cobblestone": 200})

    crafts = Counter()
    for t in _of(r, Craft):
        crafts[t.result] += t.times
    assert crafts[M + "stone_pickaxe"] >= 1
    assert crafts[M + "wooden_pickaxe"] == 1
    mined = sum(t.count for t in _of(r, Gather) if t.item == M + "cobblestone")
    assert mined >= 200 + 3
    first = next(t for t in _of(r, Gather) if t.item == M + "cobblestone")
    stone_picks = crafts[M + "stone_pickaxe"]
    assert first.count == 3 * stone_picks  # mined with the wooden pickaxe


def test_oak_is_preferred_by_default_and_known_blocks_override():
    default = _planned({M + "oak_planks": 4})
    assert {t.block for t in _of(default, Gather)} == {M + "oak_log"}

    spruce = _planned({M + "stick": 4}, known_blocks={M + "spruce_log"})
    assert {t.block for t in _of(spruce, Gather)} == {M + "spruce_log"}


def test_prefer_multiplier_breaks_ties():
    r = _planned({M + "stick": 4}, prefer={M + "birch_log": 0.5})

    assert {t.block for t in _of(r, Gather)} == {M + "birch_log"}


def test_stripped_log_uses_an_axe_transform():
    r = _planned({M + "stripped_oak_log": 2})

    tr = _of(r, Transform)[0]
    assert (tr.transform_id, tr.count, tr.input) == (
        "strip_oak_log",
        2,
        M + "oak_log",
    )
    assert _idx(r, lambda t: isinstance(t, Equip) and "axe" in t.item) < _idx(
        r, lambda t: isinstance(t, Transform)
    )


def test_in_place_transforms_are_not_item_sources():
    r = plan({M + "farmland": 1}, {}, K)

    assert not _of(r, Transform)


def test_mossy_cobblestone_is_craftable():
    r = _planned({M + "mossy_cobblestone": 4})

    assert r.ok
    assert {t.item for t in _of(r, Gather)} & {M + "moss_block", M + "vine"}


def test_vine_needs_shears():
    r = _planned({M + "vine": 2})

    assert r.ok
    assert any(t.tool_kind == "shears" for t in _of(r, Gather))


def test_stone_pickaxe_from_nothing_real_pack():
    r = _planned({M + "stone_pickaxe": 1})

    assert r.ok
    assert len(r.tasks) <= 12


def _house():
    schem = load_litematic(
        ROOT / "tests" / "fixtures" / "schematics" / "house-154fc7cd.litematic"
    )
    blocks = json.loads((PACK / "blocks.json").read_text(encoding="utf-8"))
    return dict(material_list(schem, blocks)[0])


def test_house_without_mob_data_reports_only_mob_drops_missing():
    r = _planned(_house())

    assert {m.item for m in r.missing} <= MOB_DROP_ITEMS
    assert {m.reason for m in r.missing} == {"needs mob drop"}
    assert len(r.tasks) < 150


def test_house_plans_fully_with_shearing_hunting_tools_and_storage():
    r = _planned(_house(), k=K_MOBS)

    print(summarize(r))
    assert r.ok
    assert len(r.tasks) < 150
    assert {t.entity_type for t in _of(r, Shear)} == {M + "sheep"}
    assert {t.entity_type for t in _of(r, Hunt)} == {M + "cow"}
    assert _of(r, PlaceContainer)
    wooden = sum(t.times for t in _of(r, Craft) if t.result == M + "wooden_pickaxe")
    assert wooden == 1
    assert not any(t.result == M + "diamond_axe" for t in _of(r, Craft))
    assert r.stored


@pytest.mark.skipif(not REAL_MOBS.is_file(), reason="pack has no mobs.json yet")
def test_real_pack_mobs_give_leather_and_wool():
    r = _planned({M + "leather": 3, M + "white_wool": 3}, k=K_MOBS)

    assert _of(r, Hunt) and _of(r, Shear)


def test_stone_is_gathered_for_a_furnace_when_two_pickaxes_are_held():
    held = {M + "stone_pickaxe": 1, M + "wooden_pickaxe": 1}
    r = _planned({M + "iron_pickaxe": 1}, held, stations={"crafting_table": (0, 0, 0)})

    cobble = sum(t.item_count for t in _of(r, Gather) if t.item == M + "cobblestone")
    assert r.ok
    assert cobble >= 8


# ---- held stock -----------------------------------------------------------
# What is held counts first toward the wants that name it, only what is over is
# free to be used up, and what is held and can be made into something wanted is a
# source of it like any other, for as far as it goes.
FURNACE = {"crafting_table": True, "furnace": True}


def _mc(counts):
    return {
        (("#" + M + i[1:]) if i.startswith("#") else M + i): n
        for i, n in counts.items()
    }


def _members(item):
    return K_NO_MOBS.item_tags[item] if item.startswith("#") else (item,)


def _meets(targets, held, stations=None):
    targets, held = _mc(targets), _mc(held)
    r = plan(targets, held, K_NO_MOBS, stations)
    assert r.missing == ()
    replay = Replay(K_NO_MOBS, held, stations, None)
    for i, t in enumerate(r.tasks):
        replay.step(i, t)
    assert replay.problems == [], r.tasks
    for item, n in targets.items():
        assert sum(replay.inv[i] for i in _members(item)) >= n, (item, r.tasks)
    return r


def _smelted(r, ingredient):
    return sum(t.count for t in _of(r, Smelt) if t.ingredient == M + ingredient)


def _mined(r, *items):
    return sum(t.item_count for t in _of(r, Gather) if t.item in {M + i for i in items})


def test_held_ingots_that_are_wanted_do_not_make_the_pickaxe():
    r = _meets({"iron_ingot": 3, "iron_pickaxe": 1}, {"iron_ingot": 3})

    assert _smelted(r, "raw_iron") == 3


def test_a_tool_made_for_the_work_is_added_to_the_count_that_is_partly_held():
    _meets({"iron_ingot": 16}, {"iron_ingot": 8})


def test_what_is_over_the_want_is_free_to_use():
    r = _meets(
        {"iron_ingot": 3, "iron_pickaxe": 1},
        {"iron_ingot": 6, "stick": 2},
        {"crafting_table": True},
    )

    assert len(r.tasks) == 1


@pytest.mark.parametrize(
    "targets, held",
    [
        ({"#planks": 4, "chest": 1}, {"oak_planks": 4}),
        ({"#planks": 8, "chest": 1}, {"oak_planks": 2, "birch_planks": 3}),
    ],
)
def test_members_held_for_a_group_want_are_kept_for_it(targets, held):
    _meets(targets, held)


@pytest.mark.parametrize(
    "ore, result, count",
    [
        ("coal_ore", "coal", 64),
        ("deepslate_coal_ore", "coal", 64),
        ("iron_ore", "iron_ingot", 8),
        ("deepslate_iron_ore", "iron_ingot", 8),
        ("copper_ore", "copper_ingot", 8),
        ("raw_copper", "copper_ingot", 8),
    ],
)
def test_held_ore_is_smelted_rather_than_mined_again(ore, result, count):
    r = _meets({result: count}, {ore: count})

    assert _smelted(r, ore) == count
    assert _mined(r, result, "raw_iron", "raw_copper") == 0


@pytest.mark.parametrize(
    "ore, result, usual, count, ores",
    [
        ("coal_ore", "coal", "coal", 64, 8),
        ("iron_ore", "iron_ingot", "raw_iron", 16, 8),
        ("deepslate_copper_ore", "copper_ingot", "raw_copper", 20, 5),
    ],
)
def test_held_ore_covers_what_it_can_and_the_rest_is_got_the_usual_way(
    ore, result, usual, count, ores
):
    r = _meets({result: count}, {ore: ores}, FURNACE)

    assert _smelted(r, ore) == ores
    assert _mined(r, usual) >= count - ores


def test_mining_stays_the_source_when_a_furnace_for_a_little_held_ore_costs_more():
    r = _meets({"coal": 4}, {"coal_ore": 1})

    assert _smelted(r, "coal_ore") == 0


def test_held_blocks_are_unpacked_as_far_as_they_go():
    r = _meets({"iron_ingot": 30}, {"iron_block": 2}, FURNACE)

    assert 12 <= _mined(r, "raw_iron") < 30


def test_held_ore_and_held_blocks_are_both_used():
    r = _meets({"iron_ingot": 30}, {"iron_block": 2, "iron_ore": 12}, FURNACE)

    assert _smelted(r, "iron_ore") == 12
    assert _mined(r, "raw_iron") == 0


def test_a_tool_is_never_the_means_of_getting_its_own_material():
    """A copper pickaxe is cheap on paper, but its own copper is not mined with it."""
    _meets({"gold_nugget": 4, "oak_planks": 4}, {}, FURNACE)


@pytest.mark.parametrize("pickaxes, cobblestone", [(24, 0), (24, 17), (3, 2)])
def test_a_batch_of_the_tool_that_mines_its_own_material_waits_for_all_of_it(
    pickaxes, cobblestone
):
    held = {"cobblestone": cobblestone} if cobblestone else {}

    _meets({"stone_pickaxe": pickaxes}, held, FURNACE)


def test_the_tools_made_for_the_work_are_new_ones_on_top_of_those_held():
    """Two wooden pickaxes are 118 uses: the one made for the rest is not taken to be
    one of the two."""
    _meets({"cobblestone": 130}, {"wooden_pickaxe": 2}, FURNACE)


def test_a_tool_cheap_only_for_the_stock_is_not_made_to_get_the_means_of_getting_it():
    """The golden pickaxe is cheap only while gold is held; its gold would take the
    pickaxes it is meant to precede."""
    _meets(
        {"gold_block": 1, "crafting_table": 1, "gold_ingot": 17},
        {"gold_nugget": 17, "cobblestone": 3, "charcoal": 1},
        FURNACE,
    )


@pytest.mark.parametrize(
    "targets", [{"cobblestone": 3}, {"golden_sword": 1}, {"stone_pickaxe": 1}]
)
def test_logs_do_not_wait_for_a_worn_axe_they_can_be_got_without(targets):
    """The worn axe's replacement takes cobblestone, so the pickaxe, so logs: logs,
    which need no axe, are not what waits."""
    axe = {"item": M + "stone_axe", "count": 1, "damage": 63, "max_damage": 131}
    wants = _mc(targets)

    r = plan(wants, [axe], K_NO_MOBS)

    assert r.missing == ()
    made = [t.result for t in _of(r, Craft) if t.result.endswith("_pickaxe")]
    assert M + "wooden_pickaxe" in made, r.tasks
    assert M + "golden_pickaxe" not in made, r.tasks
    replay = Replay(K_NO_MOBS, [axe], None, None)
    for i, t in enumerate(r.tasks):
        replay.step(i, t)
    assert replay.problems == [], r.tasks


def test_the_cobble_of_a_furnace_wanted_late_is_mined_before_the_furnace_is_crafted():
    """The iron of a new pickaxe needs a furnace, and the furnace cobblestone, which a
    held pickaxe mines: no demand arrives after its item's turn and gets lost."""
    held = [
        {"item": M + "iron_pickaxe", "count": 1, "damage": 247, "max_damage": 250},
        {"item": M + "wooden_pickaxe", "count": 1},
        {"item": M + "crafting_table", "count": 1},
        {"item": M + "oak_log", "count": 16},
    ]

    # Not replayed: unlike Java, this planner still digs with a pickaxe that wears out.
    r = plan({M + "diamond": 6}, held, K_NO_MOBS, {"crafting_table": (0, 0, 0)})

    assert r.missing == ()
    furnace = next(
        i for i, t in enumerate(r.tasks) if getattr(t, "result", "") == M + "furnace"
    )
    mined = sum(
        t.item_count
        for t in r.tasks[:furnace]
        if isinstance(t, Gather) and t.item == M + "cobblestone"
    )
    assert mined >= 8, r.tasks


_POOL = (
    "oak_log oak_planks #planks stick coal charcoal coal_block coal_ore iron_ingot "
    "iron_block iron_nugget raw_iron raw_iron_block iron_ore copper_ingot copper_block "
    "raw_copper copper_ore gold_ingot gold_nugget gold_block cobblestone stone sand "
    "glass crafting_table furnace chest torch iron_pickaxe stone_pickaxe "
    "wooden_pickaxe bone_meal bone_block wheat hay_block"
).split()


def test_whatever_is_held_a_plan_meets_its_wants_in_order():
    failures = []

    def fitting(counted):  # pickaxes do not stack: forty would not fit the inventory
        return {i: min(n, 4) if "pickaxe" in i else n for i, n in counted.items()}

    for seed in range(400):
        rng = random.Random(seed)
        counts = (1, 2, 3, 4, 8, 9, 17, 40)
        targets = fitting(
            {rng.choice(_POOL): rng.choice(counts) for _ in range(rng.randint(1, 3))}
        )
        held = fitting(
            {
                item: rng.choice(counts)
                for item in (rng.choice(_POOL) for _ in range(rng.randint(1, 4)))
                if not item.startswith("#")
            }
        )
        stations = rng.choice((None, FURNACE))
        try:
            if not plan(_mc(targets), _mc(held), K_NO_MOBS, stations).missing:
                _meets(targets, held, stations)
        except AssertionError as failure:
            failures.append(f"seed {seed} {targets} {held}: {str(failure)[:200]}")
    assert failures[:8] == [], f"{len(failures)} of 400 plans fail"
