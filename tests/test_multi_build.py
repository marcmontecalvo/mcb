"""The multi-bot helpers (mclab.multi_build): argument checks, the build key, the
extra bots' kit and where they spawn. Nothing here touches a server."""

import pytest

from mclab import build_plan as bp
from mclab import multi_build as mb

STONE = "minecraft:stone"


# --- argument validation and the build key ---


def test_one_bot_is_always_valid_and_needs_nothing_else():
    assert mb.check_args(1, None, stage=False, preview=False, inspect=False) is None


@pytest.mark.parametrize("bots", [0, -1, mb.MAX_BOTS + 1])
def test_the_bot_count_is_between_one_and_the_server_cap(bots):
    assert "--bots" in mb.check_args(
        bots, None, stage=False, preview=False, inspect=False
    )


def test_the_server_cap_itself_is_allowed():
    assert (
        mb.check_args(mb.MAX_BOTS, None, stage=False, preview=False, inspect=False)
        is None
    )


@pytest.mark.parametrize("minutes", [0, -3, 0.0])
def test_max_minutes_must_be_positive(minutes):
    assert "--max-minutes" in mb.check_args(
        3, minutes, stage=False, preview=False, inspect=False
    )


def test_max_minutes_needs_more_than_one_bot():
    # a single-bot run behaves exactly as it always has: no time limit
    assert "--bots" in mb.check_args(1, 5, stage=False, preview=False, inspect=False)


@pytest.mark.parametrize("flag", ["stage", "preview", "inspect"])
def test_holds_and_references_do_not_mix_with_a_fleet(flag):
    flags = {"stage": False, "preview": False, "inspect": False, flag: True}
    assert flag in mb.check_args(2, None, **flags)


def test_a_fleet_with_a_time_limit_is_valid():
    assert mb.check_args(3, 12, stage=False, preview=False, inspect=False) is None


def test_the_build_key_suffix_only_marks_a_fleet():
    assert mb.key_suffix(1) == ""
    assert mb.key_suffix(None) == ""
    assert mb.key_suffix(3) == "+bots=3"


# --- the kit an extra bot is given ---


def test_extra_bots_get_the_tools_and_none_of_the_materials():
    inventory = {
        "minecraft:iron_pickaxe": 1,
        "minecraft:iron_shovel": 3,
        "minecraft:iron_hoe": 1,
        "minecraft:iron_axe": 1,
        "minecraft:shears": 1,
        "minecraft:scaffolding": 40,
        "minecraft:lantern": 24,
        "minecraft:cooked_beef": 16,
        "minecraft:shulker_box": 2,
    }
    stacks = mb.tool_stacks(inventory)
    assert {s["item"]: s["count"] for s in stacks} == {
        "minecraft:iron_axe": 1,
        "minecraft:iron_hoe": 1,
        "minecraft:iron_pickaxe": 1,
        "minecraft:iron_shovel": 3,
        "minecraft:shears": 1,
    }


def test_no_tools_means_no_stacks():
    assert mb.tool_stacks({"minecraft:dirt": 64}) == []


def test_all_stacks_copies_materials_as_well_as_tools():
    stacks = mb.all_stacks({"minecraft:lantern": 6, "minecraft:iron_axe": 1})
    assert stacks == [
        {"item": "minecraft:iron_axe", "count": 1},
        {"item": "minecraft:lantern", "count": 6},
    ]


# --- where the extra bots stand ---


def flat(feet):
    """A flat world: standable anywhere at y == 64."""
    return feet[1] == 64


START = (-24, 64, 56)


def test_extra_bots_stand_beside_the_start_not_on_it():
    cells = mb.spawn_cells(START, 2, flat)
    assert len(cells) == 2
    assert START not in cells
    for c in cells:
        assert max(abs(c[0] - START[0]), abs(c[2] - START[2])) <= mb.SPAWN_RADIUS


def test_extra_bots_do_not_stand_on_each_other_or_on_the_start():
    cells = mb.spawn_cells(START, 6, flat)
    everyone = [START, *cells]
    for i, a in enumerate(everyone):
        for b in everyone[i + 1 :]:
            assert max(abs(a[0] - b[0]), abs(a[2] - b[2])) >= mb.SPAWN_GAP


def test_the_nearest_ring_is_used_first():
    (cell,) = mb.spawn_cells(START, 1, flat)
    assert max(abs(cell[0] - START[0]), abs(cell[2] - START[2])) == mb.SPAWN_GAP


def test_reserved_columns_are_never_chosen():
    chests = {(START[0] + 2, START[2]), (START[0], START[2] + 2)}
    cells = mb.spawn_cells(START, 8, flat, reserved=chests)
    assert all((c[0], c[2]) not in chests for c in cells)


def test_a_cell_one_step_up_or_down_is_found():
    # the ground is a block higher east of the start
    def ground(feet):
        return feet[1] == (65 if feet[0] > START[0] else 64)

    cells = mb.spawn_cells(START, 5, ground)
    assert {c[1] for c in cells} <= {64, 65}
    assert any(c[1] == 65 for c in cells)


def test_too_little_standable_ground_is_an_error():
    with pytest.raises(RuntimeError, match="standable"):
        mb.spawn_cells(START, 2, lambda feet: False)


def test_the_template_footprint_is_reserved_with_its_margin():
    template = bp.Template(
        {(0, 64, 0): STONE, (3, 64, 3): STONE}, (4, 1, 4), (0, 64, 0)
    )
    reserved = mb.footprint_columns(template, margin=1)
    assert (-1, -1) in reserved and (4, 4) in reserved and (2, 2) in reserved
    assert (5, 5) not in reserved
