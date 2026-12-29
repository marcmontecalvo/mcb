"""What the live checks call the block that was drawn."""

import importlib.util
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "live_common", Path(__file__).resolve().parents[1] / "scripts/live_common.py"
)
live = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(live)


def test_a_rail_that_lies_another_way_does_not_match():
    drawn = "minecraft:powered_rail[powered=true,shape=ascending_east]"
    assert live.state_matches(drawn, drawn.replace("true", "false"))
    assert not live.state_matches(drawn, drawn.replace("ascending_east", "east_west"))


def test_the_shape_of_stairs_comes_by_itself():
    stairs = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight]"
    assert live.state_matches(stairs, stairs.replace("straight", "inner_left"))
    assert not live.state_matches(stairs, stairs.replace("east", "west"))
