# ruff: noqa: E501
"""The shared move recorder: each scenario names its scene (blocks, armor, items, effects) and its held controls."""

import importlib.util
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load():
    sys.path.insert(0, str(ROOT / "scripts"))
    try:
        spec = importlib.util.spec_from_file_location(
            "record_move", ROOT / "scripts/record-move.py"
        )
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module
    finally:
        sys.path.remove(str(ROOT / "scripts"))


def test_plain_scenarios_keep_the_bare_floor_and_their_holds():
    rm = load()
    setup, play = rm.scenario_parts(rm.SCENARIOS["walk"])
    assert setup == {}
    assert play == rm.SCENARIOS["walk"]
    kit = rm.scene_kit([990, 80, 988], setup)
    assert kit == {
        "at": [990, 80, 988],
        "home": True,
        "bare": True,
        "clear": [12, 6, 12],
    }


def test_a_scene_dict_carries_setup_and_play():
    rm = load()
    entry = {
        "setup": {
            "place": [{"state": "minecraft:powder_snow", "offset": [0, -1, 2]}],
            "equip": [{"slot": "feet", "item": "minecraft:leather_boots"}],
            "effects": [{"effect": "minecraft:speed", "amplifier": 1}],
            "inventory": [{"item": "minecraft:wind_charge", "count": 4}],
        },
        "play": [rm.hold(5, forward=1)],
    }
    setup, play = rm.scenario_parts(entry)
    assert play == [{"ticks": 5, "forward": 1}]
    kit = rm.scene_kit([1, 2, 3], setup)
    assert (
        kit["at"] == [1, 2, 3] and kit["home"] is True and kit["clear"] == [12, 6, 12]
    )
    assert kit["place"] == setup["place"] and kit["equip"] == setup["equip"]
    assert kit["effects"] == setup["effects"] and kit["inventory"] == setup["inventory"]


def test_setup_may_widen_the_cleared_pad_but_not_drop_the_home():
    rm = load()
    kit = rm.scene_kit([0, 0, 0], {"clear": [20, 8, 20], "home": False})
    assert kit["clear"] == [20, 8, 20] and kit["home"] is True


def test_every_scenario_has_plays_with_positive_ticks():
    rm = load()
    for name, entry in rm.SCENARIOS.items():
        setup, play = rm.scenario_parts(entry)
        assert play and all(step["ticks"] > 0 for step in play), name
        rm.scene_kit([0, 0, 0], setup)


def test_powder_snow_scenes_with_and_without_boots():
    rm = load()
    bare = rm.scenario_parts(rm.SCENARIOS["powder-snow-bare"])[0]
    booted = rm.scenario_parts(rm.SCENARIOS["powder-snow-boots"])[0]
    assert all(
        p["state"] == "minecraft:powder_snow" or p["state"] == "minecraft:stone"
        for p in bare["place"]
    )
    assert "equip" not in bare
    assert booted["equip"] == [{"slot": "feet", "item": "minecraft:leather_boots"}]
    assert bare["place"] == booted["place"]


def test_each_scene_starts_from_a_bare_body():
    rm = load()
    kit = rm.scene_kit([0, 0, 0], {"equip": rm.BOOTS})
    assert kit["bare"] is True
    assert rm.scene_kit([0, 0, 0], {"bare": False})["bare"] is True


def test_blocks_a_scene_placed_are_put_back_before_the_next_scene():
    rm = load()
    placed = [
        {"state": "minecraft:powder_snow", "offset": [0, -1, 2]},
        {"state": "minecraft:stone", "offset": [0, -3, 2]},
        {"state": "minecraft:glass", "offset": [1, 0, 2]},
    ]
    kit = rm.scene_kit([0, 0, 0], {}, previous=placed)
    assert kit["place"] == [
        {"state": "minecraft:stone", "offset": [0, -1, 2]},
        {"state": "minecraft:stone", "offset": [0, -3, 2]},
        {"state": "minecraft:air", "offset": [1, 0, 2]},
    ]
    own = [{"state": "minecraft:powder_snow", "offset": [0, -1, 2]}]
    kit = rm.scene_kit([0, 0, 0], {"place": own}, previous=placed)
    assert kit["place"][-1] == own[0] and len(kit["place"]) == 4
    assert "place" not in rm.scene_kit([0, 0, 0], {}, previous=[])


def test_the_whole_batch_fits_the_kit_place_limit():
    rm = load()
    strip = rm.powder_snow_strip()
    kit = rm.scene_kit([0, 0, 0], {"place": strip}, previous=strip)
    assert len(kit["place"]) <= 64


def test_the_first_scene_puts_back_every_cell_any_scenario_places():
    rm = load()
    cells = rm.every_placed_cell()
    # the powder snow strip is one scene among many (fall pits, ice floors, water pools...)
    assert {tuple(c["offset"]) for c in cells} >= {
        tuple(c["offset"]) for c in rm.powder_snow_strip()
    }
    assert len(cells) == len({tuple(c["offset"]) for c in cells})
    calls = rm.scene_kits([0, 0, 0], {}, previous=cells)
    assert all(len(call["place"]) <= 64 for call in calls)
    assert sum(len(call["place"]) for call in calls) == len(cells)
