"""The --supply stock of scripts/run-build.py: the whole house, ready to build.

The plan comes from the mod (``gather_plan``); here it is a scripted fake."""

import json
import runpy
from collections import Counter
from pathlib import Path

import pytest

from mclab.companion_jobs import load_vanilla_pack, materials_of

ROOT = Path(__file__).parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/house-large.build.json"
CHEST_SLOTS = 27
# what the fake plan wants out of the world until the stock holds it
RAW = {"minecraft:iron_ingot": 6, "minecraft:white_wool": 3, "minecraft:leather": 2}


@pytest.fixture(scope="module")
def program():
    import sys

    sys.path.insert(0, str(ROOT / "scripts"))
    try:
        return runpy.run_path(str(ROOT / "scripts/run-build.py"))
    finally:
        sys.path.remove(str(ROOT / "scripts"))


@pytest.fixture(scope="module")
def knowledge():
    return load_vanilla_pack()


@pytest.fixture(scope="module")
def build():
    return json.loads(HOUSE.read_text(encoding="utf-8"))


class FakePlanner:
    """``gather_plan``: a Gather, a Shear and a Hunt for whatever of RAW the stock
    does not hold, plus a Craft, which takes nothing from the world."""

    def __init__(self, missing=(), forever=False):
        self.calls: list[tuple[dict, dict]] = []
        self.missing, self.forever = list(missing), forever

    def __call__(self, want, inventory):
        self.calls.append((dict(want), dict(inventory)))
        tasks = [{"type": "Craft", "result": "minecraft:torch", "times": 1}]
        kinds = ("Gather", "Shear", "Hunt")
        for kind, (item, n) in zip(kinds, RAW.items(), strict=True):
            held = 0 if self.forever else inventory.get(item, 0)
            if held >= n:
                continue
            task = {"type": kind, "item": item, "item_count": n, "count": n + 1}
            task["block" if kind == "Gather" else "entity_type"] = "minecraft:x"
            tasks.append(task)
        return {"tasks": tasks, "missing": self.missing, "cost": 1.0, "surplus": []}


def test_the_supply_holds_every_block_of_the_house(program, knowledge, build):
    give = program["supply_contents"](build, knowledge, "item", FakePlanner())
    for item, n in materials_of(build, knowledge).items():
        if item in program["COAL_CONSUMERS"]:
            continue  # crafted from the coal form, on purpose
        assert give.get(item, 0) >= n, item


def test_the_supply_adds_what_the_plan_takes_on_top_of_the_house(
    program, knowledge, build
):
    planner = FakePlanner()
    give = program["supply_contents"](build, knowledge, "block", planner)
    targets = materials_of(build, knowledge)
    for item, n in RAW.items():
        assert give[item] == targets.get(item, 0) + n + program["SUPPLY_MARGIN"]
    assert give["minecraft:coal_block"] == 4
    assert give["minecraft:cooked_beef"] == program["SUPPLY_FOOD"][
        "minecraft:cooked_beef"
    ]
    assert len(planner.calls) == 2


def test_the_plan_crafts_the_coal_consumers_without_seeing_the_house(
    program, knowledge, build
):
    planner = FakePlanner()
    program["supply_contents"](build, knowledge, "block", planner)
    targets = materials_of(build, knowledge)
    consumers = {i: targets[i] for i in program["COAL_CONSUMERS"] if i in targets}
    assert consumers
    (want, first), (_, second) = planner.calls
    assert want == consumers
    # the coal form and the bot's own tools; no block of the house to craft away
    tools = Counter(s["item"] for s in program["supply_tool_stacks"]())
    assert first == {"minecraft:coal_block": 4, **tools}
    assert second == first | {
        item: n + program["SUPPLY_MARGIN"] for item, n in RAW.items()
    }


def test_the_ore_form_hands_over_no_coal_only_ore_and_fuel(program, knowledge, build):
    """The planner does not smelt held ore for coal, it mines coal: the ore form's own
    furnace queue is what makes it, so that coal is never added to the bins."""

    def wants_coal(want, inventory):
        coal = {"type": "Gather", "block": "minecraft:coal_ore", "count": 7}
        coal |= {"item": "minecraft:coal", "item_count": 7}
        return {"tasks": [coal], "missing": [], "cost": 1.0, "surplus": []}

    give = program["supply_contents"](build, knowledge, "ore", wants_coal)
    assert "minecraft:coal" not in give
    assert give["minecraft:coal_ore"] == 32
    assert give["minecraft:birch_log"] >= program["COAL_FORMS"]["ore"][
        "minecraft:birch_log"
    ]
    # a form that is coal already still adds what the plan is short of
    with pytest.raises(RuntimeError, match="did not converge"):
        program["supply_contents"](build, knowledge, "item", wants_coal)


def test_a_house_with_nothing_to_craft_asks_for_no_plan(program, knowledge):
    planner = FakePlanner()
    house = {"materials": {"minecraft:oak_planks": 5}}
    give = program["supply_contents"](house, knowledge, "item", planner)
    assert give == {
        "minecraft:oak_planks": 5,
        **program["COAL_FORMS"]["item"],
        **program["SUPPLY_FOOD"],
    }
    assert planner.calls == []


def test_a_plan_with_something_missing_fails_the_supply(program, knowledge, build):
    gone = {"type": "Missing", "item": "minecraft:elytra", "reason": "no source"}
    with pytest.raises(RuntimeError, match="minecraft:elytra"):
        program["supply_contents"](build, knowledge, "item", FakePlanner([gone]))


def test_a_supply_that_never_converges_fails(program, knowledge, build):
    planner = FakePlanner(forever=True)
    with pytest.raises(RuntimeError, match="did not converge"):
        program["supply_contents"](build, knowledge, "item", planner)
    assert len(planner.calls) == program["SUPPLY_ROUNDS"]


def test_the_supply_holds_two_stacks_of_scaffolding_in_the_first_chest(
    program, knowledge, build
):
    tools = Counter()
    for stack in program["BIN_TOOLS"]:
        tools[stack["item"]] += stack["count"]
    assert tools["minecraft:scaffolding"] == 128

    give = program["supply_contents"](build, knowledge, "item", FakePlanner())
    bins = program["supply_bins"](give, knowledge)
    assert len(program["BIN_TOOLS"]) + len(bins[0]) <= CHEST_SLOTS
    assert all(len(b) <= CHEST_SLOTS for b in bins)
