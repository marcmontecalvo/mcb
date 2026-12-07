"""mclab.build_supply: the --supply stock of a build run, the house ready to build.

The plan comes from the mod (``gather_plan``); here it is a scripted fake."""

import json
from collections import Counter
from pathlib import Path

import pytest

from mclab import build_supply as bs
from mclab.knowledge import load_vanilla_pack
from mclab.schematic import materials_of

ROOT = Path(__file__).parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/house-large.build.json"
# what the fake plan wants out of the world until the stock holds it
RAW = {"minecraft:iron_ingot": 6, "minecraft:white_wool": 3, "minecraft:leather": 2}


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


def test_the_supply_holds_every_block_of_the_house(knowledge, build):
    give = bs.supply_contents(build, knowledge, "item", FakePlanner())
    for item, n in materials_of(build, knowledge).items():
        if item in bs.COAL_CONSUMERS:
            continue  # crafted from the coal form, on purpose
        assert give.get(item, 0) >= n, item


def test_the_supply_adds_what_the_plan_takes_on_top_of_the_house(knowledge, build):
    planner = FakePlanner()
    give = bs.supply_contents(build, knowledge, "block", planner)
    targets = materials_of(build, knowledge)
    for item, n in RAW.items():
        assert give[item] == targets.get(item, 0) + n + bs.SUPPLY_MARGIN
    assert give["minecraft:coal_block"] == 4
    assert give["minecraft:cooked_beef"] == bs.SUPPLY_FOOD["minecraft:cooked_beef"]
    assert len(planner.calls) == 2


def test_the_plan_crafts_the_coal_consumers_without_seeing_the_house(knowledge, build):
    planner = FakePlanner()
    bs.supply_contents(build, knowledge, "block", planner)
    targets = materials_of(build, knowledge)
    consumers = {i: targets[i] for i in bs.COAL_CONSUMERS if i in targets}
    assert consumers
    (want, first), (_, second) = planner.calls
    assert want == consumers
    # the coal form and the bot's own tools; no block of the house to craft away
    tools = Counter(s["item"] for s in bs.supply_tool_stacks())
    assert first == {"minecraft:coal_block": 4, **tools}
    assert second == first | {item: n + bs.SUPPLY_MARGIN for item, n in RAW.items()}


@pytest.mark.parametrize("coal", ["item", "block", "ore"])
def test_every_coal_form_adds_what_the_plan_still_takes(knowledge, build, coal):
    """The planner makes coal from whatever form it holds, so coal it would still take
    from the world is short in every form."""

    def wants_coal(want, inventory):
        task = {"type": "Gather", "block": "minecraft:coal_ore", "count": 7}
        task |= {"item": "minecraft:coal", "item_count": 7}
        short = inventory.get("minecraft:coal", 0) < 7 + bs.SUPPLY_MARGIN
        return {"tasks": [task] if short else [], "missing": [], "cost": 1.0}

    give = bs.supply_contents(build, knowledge, coal, wants_coal)

    assert give["minecraft:coal"] >= 7 + bs.SUPPLY_MARGIN
    for item, n in bs.COAL_FORMS[coal].items():
        assert give[item] >= n, item


def test_ore_is_a_furnace_queue_with_the_logs_that_fire_it():
    assert bs.COAL_FORMS["ore"]["minecraft:coal_ore"] >= 25  # house-large's coal bill
    assert "minecraft:birch_log" in bs.COAL_FORMS["ore"]


def test_a_house_with_nothing_to_craft_asks_for_no_plan(knowledge):
    planner = FakePlanner()
    house = {"materials": {"minecraft:oak_planks": 5}}
    give = bs.supply_contents(house, knowledge, "item", planner)
    assert give == {
        "minecraft:oak_planks": 5,
        **bs.COAL_FORMS["item"],
        **bs.SUPPLY_FOOD,
    }
    assert planner.calls == []


def test_a_plan_with_something_missing_fails_the_supply(knowledge, build):
    gone = {"type": "Missing", "item": "minecraft:elytra", "reason": "no source"}
    with pytest.raises(RuntimeError, match="minecraft:elytra"):
        bs.supply_contents(build, knowledge, "item", FakePlanner([gone]))


def test_a_supply_that_never_converges_fails(knowledge, build):
    planner = FakePlanner(forever=True)
    with pytest.raises(RuntimeError, match="did not converge"):
        bs.supply_contents(build, knowledge, "item", planner)
    assert len(planner.calls) == bs.SUPPLY_ROUNDS


def test_an_unknown_coal_form_is_refused(knowledge, build):
    with pytest.raises(ValueError, match="charcoal"):
        bs.supply_contents(build, knowledge, "charcoal", FakePlanner())
