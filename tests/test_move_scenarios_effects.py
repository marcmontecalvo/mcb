# ruff: noqa: E501
"""The effect, fluid and climbing scenarios stay inside what the recorder, the lab kit and the replay read."""

import importlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

effects = importlib.import_module("move_scenarios_effects")
items = importlib.import_module("move_scenarios_items")
blocks = importlib.import_module("move_scenarios")

HOLD_KEYS = {"ticks", "forward", "strafe", "turn", "jump", "sprint", "sneak", "use"}
# The effects MoveReplay applies, plus fire resistance: the server needs it to
# keep the body alive in lava, and it changes no movement.
EFFECTS = {
    f"minecraft:{name}"
    for name in (
        "speed",
        "slowness",
        "jump_boost",
        "levitation",
        "slow_falling",
        "dolphins_grace",
        "blindness",
        "resistance",
        "fire_resistance",
        "haste",
        "mining_fatigue",
        "nausea",
    )  # fmt: skip
}
CATALOGUE = (
    "haste-sprint-jump", "mining-fatigue-sprint-jump", "nausea-sprint-jump",
    "speed-1", "speed-2", "speed-sprint-jump","slowness-1", "slowness-2", "slowness-4", "slowness-7",
    "jump-boost-1", "jump-boost-2", "jump-boost-5", "jump-boost-sprint-jump", "jump-boost-slime",
    "slow-falling", "levitation-1", "levitation-2", "levitation-then-slow-falling", "blindness-sprint",
    "swift-sneak-1", "swift-sneak-2", "swift-sneak-3", "soul-speed-1", "soul-speed-2", "soul-speed-3",
    "soul-speed-jump-to-ice", "depth-strider-1", "depth-strider-2", "depth-strider-3", "dolphins-grace",
    "lava-walk", "lava-swim", "lava-sink", "bubble-up", "bubble-down", "ladder-down", "ladder-sneak",
    "vine-up", "scaffolding-up", "scaffolding-down", "trapdoor-ladder", "berry-bush-walk",
    "fall-armor", "fall-resistance", "fall-jump-boost", "fall-water-3", "fall-slime-sneak", "fall-hay",
    "fall-cobweb", "fall-powder-snow", "fall-scaffolding", "fall-vine", "fall-berries", "fall-bed",
)  # fmt: skip


def test_every_catalogue_row_has_its_scenario():
    assert set(CATALOGUE) <= set(effects.SCENARIOS)


def test_no_name_is_taken_by_another_scenario_file():
    taken = set(items.SCENARIOS) | set(blocks.SCENARIOS)
    assert not set(effects.SCENARIOS) & taken


def test_holds_equipment_and_effects_are_known():
    for name, entry in effects.SCENARIOS.items():
        assert set(entry) <= {"setup", "play"}, name
        assert entry["play"], name
        for step in entry["play"]:
            assert set(step) <= HOLD_KEYS and step["ticks"] >= 1, (name, step)
        setup = entry["setup"]
        assert set(setup) <= {"place", "equip", "effects"}, name
        assert len(setup.get("equip", [])) <= 6, name
        for spec in setup.get("effects", []):
            assert spec["effect"] in EFFECTS, (name, spec)
            assert 0 <= spec["amplifier"] <= 255 and spec["ticks"] >= 1, (name, spec)
        for placed in setup.get("place", []):
            x, y, z = placed["offset"]
            assert abs(x) <= 8 and -24 <= y <= 24 and -8 <= z <= 24, (name, placed)


def test_an_effect_outlasts_its_playlist():
    for name, entry in effects.SCENARIOS.items():
        if name == "levitation-then-slow-falling":
            continue
        length = sum(step["ticks"] for step in entry["play"])
        for spec in entry["setup"].get("effects", []):
            assert spec["ticks"] >= length + 100, name


def states(name):
    return [c["state"] for c in effects.SCENARIOS[name]["setup"]["place"]]


def test_blocks_that_drop_on_an_update_are_placed_supported():
    assert all(
        "distance=0" in s for s in states("fall-scaffolding") if "scaffolding" in s
    )
    assert all(
        "distance=0" in s for s in states("scaffolding-up") if "scaffolding" in s
    )
    assert "minecraft:grass_block" in states("fall-berries")
    assert "minecraft:grass_block" in states("berry-bush-walk")
    assert {
        s.split("part=")[1].rstrip("]") for s in states("fall-bed") if "bed" in s
    } == {"head", "foot"}


def test_bubble_columns_stand_on_their_source():
    assert "minecraft:soul_sand" in states("bubble-up")
    assert "minecraft:bubble_column[drag=false]" in states("bubble-up")
    assert "minecraft:magma_block" in states("bubble-down")
    assert "minecraft:bubble_column[drag=true]" in states("bubble-down")


def test_lava_scenarios_cannot_burn_the_body():
    for name in ("lava-walk", "lava-swim", "lava-sink"):
        kit = effects.SCENARIOS[name]["setup"]["effects"]
        assert "minecraft:fire_resistance" in {e["effect"] for e in kit}, name
