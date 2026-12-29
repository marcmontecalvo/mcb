# ruff: noqa: E501
"""The item movement scenarios keep the MoveScript vocabulary the replay and the recorder read."""

import importlib.util
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOLD_KEYS = {
    "ticks",
    "forward",
    "strafe",
    "turn",
    "jump",
    "sprint",
    "sneak",
    "use",
    "tilt",
    "act",
}
SCRIPT_KEYS = {
    "elytra",
    "depthStrider",
    "riptide",
    "featherFalling",
    "food",
    "fallDistance",
    "effects",
    "crawling",
}
ACT_ARGS = {
    "wind_charge": (0, 0),
    "ender_pearl": (0, 0),
    "wind_burst": (3, 3),
    "rocket": (1, 1),
    "riptide": (1, 1),
    "knockback": (3, 4),
    "explosion": (5, 6),
    "lunge": (1, 1),
    "smash": (0, 0),
}


def load():
    spec = importlib.util.spec_from_file_location(
        "move_scenarios_items", ROOT / "scripts/move_scenarios_items.py"
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_every_hold_and_act_is_known():
    m = load()
    assert len(m.SCENARIOS) >= 25
    for name, entry in m.SCENARIOS.items():
        assert set(entry) <= {"setup", "script", "pitch", "lift", "radius", "play"}, (
            name
        )
        assert set(entry.get("script", {})) <= SCRIPT_KEYS, name
        assert entry["play"], name
        for step in entry["play"]:
            assert set(step) <= HOLD_KEYS and step["ticks"] >= 1, (name, step)
            if "act" in step:
                kind, _, args = step["act"].partition(":")
                low, high = ACT_ARGS[kind]
                parts = args.split(",") if args else []
                assert low <= len(parts) <= high, (name, step["act"])
                [float(v) for v in parts]


def test_the_groups_the_catalogue_names_are_all_there():
    m = load()
    for name in (
        "glide-flat", "glide-dive", "glide-climb", "glide-land", "glide-wall", "glide-water",
        "rocket-flat", "rocket-up", "rocket-dive", "rocket-ground", "rocket-then-wind-charge",
        "riptide-1", "riptide-2", "riptide-3", "riptide-ground", "riptide-into-glide",
        "windcharge-down-stand", "windcharge-down-jump", "windcharge-down-sprint-jump",
        "windcharge-side", "windcharge-fall-forgiveness", "windcharge-elytra-rocket",
        "hit-knockback", "hit-knockback-ice", "tnt-ground", "tnt-air",
    ):  # fmt: skip
        assert name in m.SCENARIOS, name


def test_gliding_scenes_wear_the_elytra_and_start_high():
    m = load()
    for name in ("glide-flat", "rocket-flat", "windcharge-elytra-rocket"):
        entry = m.SCENARIOS[name]
        assert entry["script"]["elytra"] is True
        assert {"slot": "chest", "item": "minecraft:elytra"} in entry["setup"]["equip"]
    assert m.SCENARIOS["glide-flat"]["lift"] == m.GLIDE_LIFT


def test_item_use_scenarios_hold_use_with_the_item_in_hand():
    m = load()
    for name, item in (
        ("use-eat-walk", "minecraft:bread"),
        ("use-eat-sprint", "minecraft:bread"),
        ("use-eat-jump", "minecraft:bread"),
        ("use-bow-walk", "minecraft:bow"),
        ("use-shield-walk", "minecraft:shield"),
    ):
        entry = m.SCENARIOS[name]
        # the kit selects the first stack it gives, so that one is in hand
        assert entry["setup"]["inventory"][0] == {"item": item, "count": 1}, name
        assert any(step.get("use") and step.get("forward") for step in entry["play"])
        # eating needs an empty stomach, or the use never starts
        if item == "minecraft:bread":
            # above 14: a hungrier bot eats by itself (Hunger.EAT_AT) before the scene begins
            assert 14 < entry["setup"]["food"] < 20


def test_crawl_scenarios_lower_a_ceiling_over_the_start():
    m = load()
    for name in ("crawl-tunnel", "crawl-tunnel-sprint-jump"):
        cells = {tuple(p["offset"]) for p in m.SCENARIOS[name]["setup"]["place"]}
        assert (0, 1, 0) in cells, (
            name
        )  # over the start cell, so the body begins crawling
        assert max(z for _, _, z in cells) < 8, name  # and walks out from under it


def test_strafe_scenarios_turn_the_look_45_degrees_before_strafing():
    m = load()
    for straight, angled in (
        ("strafe-straight-walk", "strafe-45-walk"),
        ("strafe-straight-sprint", "strafe-45-sprint"),
        ("strafe-straight-sprint-jump", "strafe-45-sprint-jump"),
    ):
        a, b = m.SCENARIOS[straight]["play"], m.SCENARIOS[angled]["play"]
        assert sum(s["ticks"] for s in a) == sum(s["ticks"] for s in b)
        assert not any(s.get("strafe") for s in a)
        assert sum(s.get("turn", 0) * s["ticks"] for s in b) == 45
        assert any(s.get("strafe") and s.get("forward") for s in b)
    assert any(s.get("strafe") for s in m.SCENARIOS["glide-strafe"]["play"])


def test_glide_boost_scenarios_share_their_start():
    m = load()
    for names in (
        ("glide-flat", "rocket-flat", "glide-windcharge-open"),
        ("glide-low", "glide-low-rocket", "glide-low-windcharge"),
    ):
        entries = [m.SCENARIOS[n] for n in names]
        assert len({e["lift"] for e in entries}) == 1, names
        assert all(e["play"][: len(m.DEPLOY)] == m.DEPLOY for e in entries), names
    low = m.SCENARIOS["glide-low-windcharge"]["play"]
    assert any(s.get("act") == "wind_charge" for s in low)
    assert m.SCENARIOS["glide-low"]["lift"] < m.GLIDE_LIFT


def test_bursts_behind_the_glider_flick_back_throw_and_face_forward_again():
    m = load()
    for lift, height in ((15, 2), (16, 3)):
        baseline = m.SCENARIOS[f"glide-low-{height}"]
        for name, down, charges in (
            ("behind-45", 45, 1),
            ("behind-60", 60, 1),
            ("chain-60", 60, 3),
        ):
            entry = m.SCENARIOS[f"glide-low-{height}-{name}"]
            steps = entry["play"]
            assert entry["lift"] == lift
            assert sum(s["ticks"] for s in steps) == sum(
                s["ticks"] for s in baseline["play"]
            )
            at = [i for i, s in enumerate(steps) if s.get("act") == "wind_charge"]
            assert len(at) == charges
            for i in at:
                back, front = steps[i], steps[i + 1]
                assert (back["turn"], back["tilt"], back["ticks"]) == (180.0, down, 1)
                assert (front["turn"], front["tilt"], front["ticks"]) == (
                    -180.0,
                    -down,
                    1,
                )
            # no sooner than the item's cooldown allows
            starts = [sum(s["ticks"] for s in steps[:i]) for i in at]
            assert all(
                b - a == m.CHARGE_COOLDOWN + 1
                for a, b in zip(starts, starts[1:], strict=False)
            )


def test_the_skim_throws_behind_when_the_glide_is_half_a_block_up():
    m = load()
    steps = m.SCENARIOS["glide-low-2-skim"]["play"]
    starts, tick = [], 0
    for s in steps:
        if s.get("act") == "wind_charge":
            starts.append(tick)
            assert (s["turn"], s["tilt"]) == (180.0, 60)
        tick += s["ticks"]
    # the ticks the live glide was back at about 0.5 blocks over the floor
    assert starts == [52, 95]
    assert tick == 140


def test_ground_bursts_are_tried_from_four_heights_and_two_pitches():
    m = load()
    heights = sorted(m.LOW_LIFTS)
    # the lowest is about two blocks over the floor at the throw: a burst reaches 2.4
    assert len(heights) == 4 and m.LOW_LIFT in heights
    assert heights[0] - m.SETTLE_DROP == 2
    for lift in heights:
        tag = "" if lift == m.LOW_LIFT else f"-{lift - m.SETTLE_DROP}"
        baseline = m.SCENARIOS[f"glide-low{tag}"]
        assert baseline["lift"] == lift
        assert not any(s.get("act") for s in baseline["play"])
        for suffix, down in (("", 90), ("-60", 60)):
            thrown = m.SCENARIOS[f"glide-low{tag}-windcharge{suffix}"]
            assert thrown["lift"] == lift
            steps = thrown["play"]
            at = next(i for i, s in enumerate(steps) if s.get("act") == "wind_charge")
            assert (steps[at - 1]["tilt"], steps[at + 1]["tilt"]) == (down, -down)
            # the same ticks as the baseline, so the two compare tick for tick
            assert sum(s["ticks"] for s in steps) == sum(
                s["ticks"] for s in baseline["play"]
            )


def test_dives_pull_up_before_they_reach_the_floor():
    m = load()
    # A 45 degree dive from GLIDE_LIFT kills the body and the recording with it.
    for name in ("glide-dive", "rocket-dive"):
        pitch, steep_ticks = 0.0, 0
        for step in m.SCENARIOS[name]["play"]:
            for _ in range(step["ticks"]):
                pitch += step.get("tilt", 0)
                steep_ticks += pitch > 30
        assert 0 < steep_ticks <= 25, name


def test_no_burst_or_blast_is_placed_inside_the_floor():
    # offsets are from the feet cell's corner: below y 0 is stone, which hides the body from it
    m = load()
    for name, entry in m.SCENARIOS.items():
        for step in entry["play"]:
            kind, _, args = step.get("act", "").partition(":")
            if kind in m.POSITION_ACTS:
                x, y, _z = (float(v) for v in args.split(",")[:3])
                assert y > 0, (name, step["act"])
                assert x == 0.5, (name, step["act"])  # the body stands mid-cell


def test_wind_charges_are_really_thrown_the_way_a_player_uses_them():
    m = load()
    for name in (
        "windcharge-down-stand",
        "windcharge-down-jump",
        "windcharge-down-sprint-jump",
        "windcharge-side",
        "windcharge-fall-forgiveness",
        "windcharge-elytra-rocket",
        "rocket-then-wind-charge",
    ):
        acts = [s.get("act") for s in m.SCENARIOS[name]["play"]]
        assert "wind_charge" in acts, name
    # near enough to the floor for a charge thrown down from a glide to hit it
    assert m.SCENARIOS["rocket-then-wind-charge"]["lift"] == m.LOW_LIFT


def test_absolute_act_moves_only_positions():
    m = load()
    assert (
        m.absolute_act("wind_burst:0,-1,0", (990, 80, 988)) == "wind_burst:990,79,988"
    )
    assert (
        m.absolute_act("explosion:0,-0.5,-2,4,1", (10, 80, 20))
        == "explosion:10,79.5,18,4,1"
    )
    assert m.absolute_act("rocket:22", (1, 2, 3)) == "rocket:22"
    assert m.absolute_act("knockback:0.4,0,1", (1, 2, 3)) == "knockback:0.4,0,1"


def test_air_strafe_jumps_facing_forward_and_turns_45_degrees_only_in_the_air():
    m = load()
    entry = m.SCENARIOS["strafe-45-air-sprint-jump"]
    ticks = [
        step for step in entry["play"] for _ in range(step["ticks"]) if step.get("jump")
    ]
    assert len(ticks) == 40
    yaw = 0.0
    for i, step in enumerate(ticks):
        yaw += step.get("turn", 0.0)
        # a sprint jump on flat ground lands after 11 ticks and leaves again on the 12th
        takeoff = i % 12 == 0
        assert (yaw, step.get("strafe", 0)) == ((0.0, 0) if takeoff else (45.0, 1)), i


def acts(entry):
    return [s["act"] for s in entry["play"] if "act" in s]


def test_lunges_cover_every_level_and_where_the_game_refuses_one():
    m = load()
    for level in (1, 2, 3):
        assert acts(m.SCENARIOS[f"lunge-{level}"]) == [f"lunge:{level}"]
    for name in ("lunge-3-sprint-jump", "lunge-3-look-down", "lunge-3-water"):
        assert acts(m.SCENARIOS[name]) == ["lunge:3"], name
    assert m.SCENARIOS["lunge-3-glide"]["script"]["elytra"] is True
    assert acts(m.SCENARIOS["lunge-3-glide"]) == ["lunge:3"]
    # below 7 food the enchantment does nothing
    assert m.SCENARIOS["lunge-3-hungry"]["setup"]["food"] < 7
    assert m.SCENARIOS["lunge-3-hungry"]["script"]["food"] < 7


def test_mace_smashes_follow_a_fall_a_wind_charge_and_a_hop_too_low():
    m = load()
    assert acts(m.SCENARIOS["mace-smash-fall"]) == ["smash"]
    assert m.SCENARIOS["mace-smash-fall"]["lift"] >= 6
    assert acts(m.SCENARIOS["mace-smash-windcharge"]) == ["wind_charge", "smash"]
    assert acts(m.SCENARIOS["mace-smash-low"]) == ["smash"]
