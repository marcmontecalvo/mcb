"""The --supply chests of scripts/run-build.py (the stock: test_build_supply.py)."""

import json
import runpy
from collections import Counter
from pathlib import Path

import pytest

from mclab.build_supply import supply_contents
from mclab.companion_jobs import load_vanilla_pack

ROOT = Path(__file__).parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/house-large.build.json"
CHEST_SLOTS = 27


@pytest.fixture(scope="module")
def program():
    import sys

    sys.path.insert(0, str(ROOT / "scripts"))
    try:
        return runpy.run_path(str(ROOT / "scripts/run-build.py"))
    finally:
        sys.path.remove(str(ROOT / "scripts"))


def test_the_supply_holds_two_stacks_of_scaffolding_in_the_first_chest(program):
    knowledge = load_vanilla_pack()
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    tools = Counter()
    for stack in program["BIN_TOOLS"]:
        tools[stack["item"]] += stack["count"]
    assert tools["minecraft:scaffolding"] == 128

    def no_world_steps(want, inventory):
        return {"tasks": [], "missing": []}

    give = supply_contents(build, knowledge, "item", no_world_steps)
    bins = program["supply_bins"](give, knowledge)
    assert len(program["BIN_TOOLS"]) + len(bins[0]) <= CHEST_SLOTS
    assert all(len(b) <= CHEST_SLOTS for b in bins)
