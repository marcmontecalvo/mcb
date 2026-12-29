# ruff: noqa: E501
"""The shared move recorder: each scenario names its scene (blocks, armor, items, effects) and its held controls."""

import importlib.util
import sys
from pathlib import Path

import pytest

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
        "food": 17,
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


def test_effects_wait_until_the_body_has_stood():
    # A levitating body never stands, so it never becomes ready after the home
    # teleport: the effects go on in their own kit once it has stood.
    rm = load()
    levitation = [{"effect": "minecraft:levitation", "amplifier": 0}]
    setup = {"effects": levitation, "equip": rm.BOOTS}

    scene, late = rm.split_effects([5, 6, 7], setup)

    assert scene == {"equip": rm.BOOTS}
    assert late == {"at": [5, 6, 7], "effects": levitation}
    assert setup["effects"] == levitation
    assert rm.split_effects([5, 6, 7], {"equip": rm.BOOTS})[1] is None


def test_the_capture_reaches_the_floor_of_a_deep_scene():
    # The recorder keeps 4 blocks under the body unless told: a 12-deep shaft's floor was
    # missing from the file, and the replay fell through where the live body landed.
    rm = load()
    deep = {"place": [{"state": "minecraft:stone", "offset": [0, -13, 3]}]}

    assert rm.capture_down({}, 0) == 4
    assert rm.capture_down(deep, 0) == 14
    assert rm.capture_down({}, 8) == 10
    assert rm.capture_down(deep, 2) == 16


def test_the_capture_reaches_past_the_far_end_of_a_long_scene():
    # A 14-long pool ran to the edge of the 14-block capture: the wall the live body hopped out on was missing.
    rm = load()
    long = {
        "place": [
            {"state": "minecraft:water", "offset": [0, -1, 14]},
            {"state": "minecraft:stone", "offset": [-20, 0, 1]},
        ]
    }
    assert rm.capture_radius({}, 14) == 14
    assert rm.capture_radius({"place": long["place"][:1]}, 14) == 18
    assert rm.capture_radius(long, 14) == 24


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


def test_a_scene_takes_no_natural_healing_unless_it_asks_for_it():
    """Natural regeneration starts at 18 food; the replay does not model it."""
    rm = load()
    assert rm.scene_kit([0, 0, 0], {})["food"] == 17
    assert rm.scene_kit([0, 0, 0], {"food": 6})["food"] == 6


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
    kits = rm.scene_kits([0, 0, 0], {"place": strip}, previous=strip)
    assert all(len(k.get("place", [])) <= 64 for k in kits)
    placed = [c for k in kits for c in k.get("place", [])]
    assert len(placed) == 2 * len(strip)


def test_the_first_scene_puts_back_every_cell_any_scenario_places():
    rm = load()
    cells = rm.every_placed_cell()
    own = {
        tuple(c["offset"])
        for entry in rm.SCENARIOS.values()
        for c in rm.scenario_parts(entry)[0].get("place", [])
    }
    assert {tuple(c["offset"]) for c in cells} == own
    assert {tuple(c["offset"]) for c in rm.powder_snow_strip()} <= own
    assert len(cells) == len(own)
    kits = rm.scene_kits([0, 0, 0], {}, previous=cells)
    assert all(len(k.get("place", [])) <= 64 for k in kits)
    assert sum(len(k.get("place", [])) for k in kits) == len(cells)


def test_a_big_scene_is_laid_in_chunks_after_the_reset():
    rm = load()
    big = [{"state": "minecraft:stone", "offset": [i, 0, 0]} for i in range(150)]
    setup = {"place": big, "equip": rm.BOOTS}
    kits = rm.scene_kits([5, 6, 7], setup)
    assert [len(k["place"]) for k in kits] == [64, 64, 22]
    first = kits[0]
    assert first["at"] == [5, 6, 7] and first["home"] is True and first["bare"] is True
    assert first["equip"] == rm.BOOTS
    for later in kits[1:]:
        assert later["at"] == [5, 6, 7] and set(later) == {"at", "place"}
    assert [c for k in kits for c in k["place"]] == big


def test_the_item_scenarios_are_recordable_scenarios():
    rm = load()
    import move_scenarios_items as items

    assert items.SCENARIOS and set(items.SCENARIOS) <= set(rm.SCENARIOS)


def test_the_effect_scenarios_are_recordable_scenarios():
    rm = load()
    import move_scenarios_effects as effects

    assert effects.SCENARIOS and set(effects.SCENARIOS) <= set(rm.SCENARIOS)


def test_extras_carry_script_pitch_and_lift():
    rm = load()
    entry = {
        "setup": {},
        "play": [rm.hold(2)],
        "script": {"elytra": True},
        "pitch": 90,
        "lift": 30,
    }
    assert rm.scenario_extras(entry) == {
        "script": {"elytra": True},
        "pitch": 90,
        "yaw": 0,
        "lift": 30,
        "radius": 0,
    }
    assert rm.scenario_extras(rm.SCENARIOS["walk"]) == {
        "script": {},
        "pitch": 0,
        "yaw": 0,
        "lift": 0,
        "radius": 0,
    }
    assert rm.scenario_extras({"setup": {}, "play": [], "radius": 24})["radius"] == 24


def test_a_lifted_scene_raises_the_body_after_the_floor_is_laid():
    rm = load()
    assert rm.lift_kit([990, 80, 988], 30) == {"at": [990, 110, 988], "home": True}
    assert rm.lift_kit([990, 80, 988], 0) is None


class Settling:
    """A bridge whose body passes through the given (body_state, height) pairs, one per wait."""

    def __init__(self, *frames):
        self.frames = list(frames)
        self.waits = 0

    def ticks(self, _duration):
        state, y = self.frames[min(self.waits, len(self.frames) - 1)]
        self.waits += 1
        return {"body_state": state, "body": {"position": [990.5, y, 988.5]}}


def test_a_recording_waits_until_the_body_is_ready_and_no_longer_moving():
    rm = load()
    # settling while it sinks, then ready but still falling, then at rest
    bridge = Settling(
        ("settling", 79.0), ("ready", 78.2), ("ready", 77.0), ("ready", 77.0)
    )
    rm.settle(bridge, "riptide-2")
    assert bridge.waits == 4


def test_a_body_that_never_comes_to_rest_fails_with_the_scenario_and_its_state():
    rm = load()
    bridge = Settling(("settling", 79.0))
    with pytest.raises(RuntimeError, match=r"riptide-2.*settling.*79"):
        rm.settle(bridge, "riptide-2")
    assert bridge.waits == rm.REST_TRIES


def test_a_ready_body_still_bobbing_in_water_is_recorded_as_it_is():
    rm = load()
    # The recording starts from the live position and velocity, so only readiness is required.
    bobbing = [("ready", 79.6 + 0.01 * (i % 2)) for i in range(rm.REST_TRIES)]
    bridge = Settling(*bobbing)
    rm.settle(bridge, "riptide-1")
    assert bridge.waits == rm.REST_TRIES


def test_a_ready_body_still_travelling_is_not_recorded():
    rm = load()

    # A body left gliding by the scene before moves across the pad: that is not a start.
    class Gliding(Settling):
        def ticks(self, _duration):
            self.waits += 1
            return {
                "body_state": "ready",
                "body": {"position": [990.5, 100.0, 988.5 + self.waits]},
            }

    with pytest.raises(RuntimeError, match=r"glide-climb"):
        rm.settle(Gliding(("ready", 100.0)), "glide-climb")


def test_effects_are_given_only_once_the_body_rests(monkeypatch):
    rm = load()
    calls = []
    monkeypatch.setattr(rm, "kit", lambda _bridge, **fields: calls.append(fields))
    monkeypatch.setattr(rm, "settle", lambda _bridge, name: calls.append(name))
    effects = [{"id": "minecraft:levitation", "amplifier": 0, "seconds": 30}]
    bridge = Settling(("ready", 80.0))
    rm.prepare(bridge, "levitation-1", [990, 80, 988], {"effects": effects}, [], 0)
    bare, stood, scene, rested, given = calls
    assert bare["home"] and scene["home"] and "effects" not in {**bare, **scene}
    assert stood == rested == "levitation-1"
    assert given == {"at": [990, 80, 988], "effects": effects}


def test_a_lifted_scene_is_raised_before_the_body_rests(monkeypatch):
    rm = load()
    calls = []
    monkeypatch.setattr(rm, "kit", lambda _bridge, **fields: calls.append(fields))
    monkeypatch.setattr(rm, "settle", lambda _bridge, name: calls.append(name))
    rm.prepare(Settling(("ready", 110.0)), "glide-flat", [990, 80, 988], {}, [], 30)
    assert calls[3] == {"at": [990, 110, 988], "home": True}
    assert calls[4:] == ["glide-flat"]


def test_the_body_stands_on_the_bare_floor_before_a_pool_replaces_it(monkeypatch):
    rm = load()
    calls = []
    monkeypatch.setattr(rm, "kit", lambda _bridge, **fields: calls.append(fields))
    monkeypatch.setattr(rm, "settle", lambda _bridge, name: calls.append(name))
    pool = [{"state": "minecraft:water", "offset": [0, -1, 0]}]
    last = [{"state": "minecraft:ice", "offset": [2, -1, 0]}]
    rm.prepare(
        Settling(("ready", 79.4)), "pool", [990, 80, 988], {"place": pool}, last, 0
    )
    bare, stood, scene, _ = calls
    assert bare["place"] == [{"state": "minecraft:stone", "offset": [2, -1, 0]}]
    assert stood == "pool"
    assert scene["place"] == pool


def test_item_actions_are_made_absolute_against_the_start():
    rm = load()
    play = [
        rm.hold(3),
        rm.hold(1, act="wind_burst:0,-1,0"),
        rm.hold(1, act="rocket:22"),
    ]
    out = rm.absolute_play(play, [990, 80, 988])
    assert out[0] == {"ticks": 3}
    assert out[1]["act"] == "wind_burst:990,79,988"
    assert out[2]["act"] == "rocket:22"
    assert play[1]["act"] == "wind_burst:0,-1,0"


def test_one_recorder_plays_every_scene_there_is_a_recording_of():
    rm = load()
    recorded = {p.stem for p in (ROOT / "tests/data/moves").glob("*.jsonl")}
    assert recorded - set(rm.SCENARIOS) == set()
