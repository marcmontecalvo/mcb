"""The swim, strafe and chained scenarios fill the rows no other file covers."""

import importlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

chains = importlib.import_module("move_scenarios_chains")
effects = importlib.import_module("move_scenarios_effects")
items = importlib.import_module("move_scenarios_items")
blocks = importlib.import_module("move_scenarios")

HOLD_KEYS = {"ticks", "forward", "strafe", "turn", "jump", "sprint", "sneak", "use"}
CATALOGUE = (
    "water-swim-walk",
    "water-swim-sprint",
    "water-exit-jump",
    "strafe-left",
    "strafe-right",
    "chain-sprint-jump-water-bank",
    "chain-ice-soul-sand",
    "chain-honey-slide-water",
    "chain-bubble-glide",
    "chain-water-ladder-out",
    "water-wall-too-high",
    "chain-sprint-jump-water-wall",
)


def states(name):
    return {c["state"] for c in chains.SCENARIOS[name]["setup"].get("place", [])}


def held(name):
    return chains.SCENARIOS[name]["play"]


def test_every_open_catalogue_row_has_its_scenario():
    assert set(CATALOGUE) <= set(chains.SCENARIOS)


def test_no_name_is_taken_by_another_scenario_file():
    taken = set(items.SCENARIOS) | set(blocks.SCENARIOS) | set(effects.SCENARIOS)
    assert not set(chains.SCENARIOS) & taken


def test_holds_and_offsets_are_within_what_the_recorder_reads():
    for name, entry in chains.SCENARIOS.items():
        assert entry["play"], name
        for step in entry["play"]:
            assert set(step) <= HOLD_KEYS and step["ticks"] >= 1, (name, step)
        for placed in entry["setup"].get("place", []):
            x, y, z = placed["offset"]
            assert abs(x) <= 8 and -24 <= y <= 24 and -8 <= z <= 24, (name, placed)


def test_pure_strafe_holds_no_forward_input():
    for name, sign in (("strafe-left", 1), ("strafe-right", -1)):
        moving = [step for step in held(name) if step.get("strafe")]
        assert moving and all(step["strafe"] == sign for step in moving), name
        assert not any(step.get("forward") for step in held(name)), name


def test_swimming_has_a_long_deep_pool():
    for name in ("water-swim-walk", "water-swim-sprint"):
        cells = [
            c["offset"]
            for c in chains.SCENARIOS[name]["setup"]["place"]
            if c["state"] == "minecraft:water"
        ]
        assert min(y for _, y, _ in cells) == -4, name
        assert max(z for _, _, z in cells) - min(z for _, _, z in cells) >= 12, name
    assert any(step.get("sprint") for step in held("water-swim-sprint"))


def raised(name):
    """Heights of the stone placed above the floor."""
    return {
        c["offset"][1]
        for c in chains.SCENARIOS[name]["setup"]["place"]
        if c["state"] == "minecraft:stone" and c["offset"][1] >= 0
    }


def test_the_exit_banks_are_the_floor_itself():
    # a swimmer rises to the surface, just under the floor's top: higher holds them in
    assert raised("water-exit-jump") == raised("chain-sprint-jump-water-bank") == set()


def test_the_walls_are_too_high_to_leave_the_water_over():
    assert raised("water-wall-too-high") == {0, 1}
    assert raised("chain-sprint-jump-water-wall") == {0}


def test_the_bubble_glide_wears_wings_and_presses_jump_after_the_column():
    entry = chains.SCENARIOS["chain-bubble-glide"]
    assert entry["script"] == {"elytra": True}
    assert entry["setup"]["equip"] == items.ELYTRA
    presses = [step for step in entry["play"] if step.get("jump")]
    assert len(presses) >= 20 and all(step["ticks"] == 1 for step in presses)
    # walking on would carry the body over the column before it lifts them
    assert not any(step.get("forward") for step in presses)
    assert "minecraft:bubble_column[drag=false]" in states("chain-bubble-glide")


def test_chains_cross_the_surfaces_their_names_promise():
    assert {"minecraft:ice", "minecraft:soul_sand"} <= states("chain-ice-soul-sand")
    assert {"minecraft:honey_block", "minecraft:water"} <= states(
        "chain-honey-slide-water"
    )
    ladders = {s for s in states("chain-water-ladder-out") if "ladder" in s}
    assert any("waterlogged=true" in s for s in ladders)
    assert any("waterlogged=false" in s for s in ladders)


def test_the_recorder_offers_the_chains():
    source = (ROOT / "scripts" / "record-move.py").read_text(encoding="utf-8")
    assert "SCENARIOS.update(CHAIN_SCENARIOS)" in source
