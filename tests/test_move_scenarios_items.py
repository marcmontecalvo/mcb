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
    "wind_burst": (3, 3),
    "rocket": (1, 1),
    "riptide": (1, 1),
    "knockback": (3, 4),
    "explosion": (5, 6),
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
        assert set(entry) <= {"setup", "script", "pitch", "lift", "play"}, name
        assert set(entry.get("script", {})) <= SCRIPT_KEYS, name
        assert entry["play"], name
        for step in entry["play"]:
            assert set(step) <= HOLD_KEYS and step["ticks"] >= 1, (name, step)
            if "act" in step:
                kind, _, args = step["act"].partition(":")
                low, high = ACT_ARGS[kind]
                assert low <= len(args.split(",")) <= high, (name, step["act"])
                [float(v) for v in args.split(",")]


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
        assert {"slot": "mainhand", "item": item} in entry["setup"]["equip"], name
        assert any(step.get("use") and step.get("forward") for step in entry["play"])
        # eating needs an empty stomach, or the use never starts
        if item == "minecraft:bread":
            assert entry["setup"]["food"] < 20


def test_crawl_scenarios_lower_a_ceiling_over_the_start():
    m = load()
    for name in ("crawl-tunnel", "crawl-tunnel-sprint-jump"):
        cells = {tuple(p["offset"]) for p in m.SCENARIOS[name]["setup"]["place"]}
        assert (0, 1, 0) in cells, (
            name
        )  # over the start cell, so the body begins crawling
        assert max(z for _, _, z in cells) < 8, name  # and walks out from under it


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
