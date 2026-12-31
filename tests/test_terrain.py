"""Telling the ground a schematic was cut out with from what was built on it."""

import json
from dataclasses import replace

import pytest

from mclab import build_plan, schematic, terrain
from mclab.schematic import AIR, Schematic

STONE, GRASS, WATER = (
    "minecraft:stone",
    "minecraft:grass_block[snowy=false]",
    "minecraft:water[level=0]",
)
PLANKS, FLOWER, CHEST = (
    "minecraft:oak_planks",
    "minecraft:poppy",
    "minecraft:chest[facing=north]",
)


def made(size, state, **extra) -> Schematic:
    sx, sy, sz = size
    palette = {AIR: 0}
    cells = tuple(
        palette.setdefault(state(x, y, z) or AIR, len(palette))
        for y in range(sy)
        for z in range(sz)
        for x in range(sx)
    )
    return Schematic("t", "t", 1, size, tuple(palette), cells, **extra)


def left(schem):
    """The cells left out, by position."""
    sx, _, sz = schem.size
    flags, _ = terrain.left_out(schem)
    return {
        (i % sx, i // (sx * sz), i // sx % sz) for i, f in enumerate(flags) if f == "1"
    }


def hill(x, y, z):
    """Ground up to layer 5, a knoll on it, a cellar in it and a house over that."""
    if 8 <= x <= 14 and 8 <= z <= 14 and 2 <= y <= 9:
        shell = x in (8, 14) or z in (8, 14) or y in (2, 9)
        return PLANKS if shell else None
    if y == 6 and (x, z) == (2, 2):
        return FLOWER
    if y <= 5 or (17 <= x and z <= 5 and y <= 8):
        return GRASS if y == 5 else STONE
    return None


HILL = made((22, 12, 22), hill)


def test_a_closed_cave_in_the_hill_is_not_dug():
    """Nothing was built in or beside it: it would be dug free only to be shut again."""

    def cave(x, y, z):
        return None if (x, y, z) == (4, 2, 18) else hill(x, y, z)

    assert (4, 2, 18) in left(made((22, 12, 22), cave))


def test_a_closed_cave_somebody_only_lit_is_not_dug_either():
    """A torch keeps monsters away; nobody is ever to see the cave it stands in."""
    lit = {(4, 2, 18): "minecraft:torch", (5, 2, 18): None, (5, 3, 18): None}

    def cave(x, y, z):
        return lit[x, y, z] if (x, y, z) in lit else hill(x, y, z)

    assert set(lit) <= left(made((22, 12, 22), cave))


def test_a_lit_room_with_something_built_in_it_stays():
    room = {(4, 2, 18): "minecraft:torch", (5, 2, 18): None, (6, 2, 18): CHEST}

    def cellar(x, y, z):
        return room[x, y, z] if (x, y, z) in room else hill(x, y, z)

    assert not set(room) & left(made((22, 12, 22), cellar))


def test_a_hill_goes_and_the_house_with_its_cellar_stays():
    gone = left(HILL)
    assert terrain.left_out(HILL)[1] == 5
    assert {(0, 0, 0), (2, 5, 2), (11, 0, 11), (20, 8, 2)} <= gone
    assert (2, 6, 2) in gone, "the flower stands on ground that is left out"
    for x in range(8, 15):
        for y in range(2, 10):
            for z in range(8, 15):
                assert (x, y, z) not in gone, "the house and the air in it are built"
    assert (0, 9, 0) not in gone, "over the ground is kept clear"


def test_a_stone_wall_on_the_ground_is_not_the_ground():
    walled = made(
        HILL.size,
        lambda x, y, z: STONE if x == 4 and 6 <= y <= 9 else hill(x, y, z),
    )
    gone = left(walled)
    assert not any((4, y, z) in gone for y in range(6, 10) for z in range(22))


def test_ground_over_the_surface_stays_where_something_stands_on_it():
    hut = made(
        HILL.size, lambda x, y, z: PLANKS if (x, y, z) == (19, 9, 2) else hill(x, y, z)
    )
    gone = left(hut)
    assert (19, 8, 2) not in gone and (20, 8, 2) in gone and (19, 7, 2) in gone


@pytest.mark.parametrize("lined", [False, True])
def test_a_pond_goes_unless_it_is_the_builds(lined):
    def pond(x, y, z):
        if 1 <= x <= 5 and 16 <= z <= 20 and 4 <= y <= 5:
            return WATER
        if lined and y == 3 and 1 <= x <= 5 and 16 <= z <= 20:
            return PLANKS
        return hill(x, y, z)

    assert ((3, 5, 18) in left(made(HILL.size, pond))) is not lined


def test_a_valley_is_left_open_but_the_ditch_at_the_wall_is_dug():
    def valley(x, y, z):
        return None if x <= 6 and 2 <= y <= 5 else hill(x, y, z)

    gone = left(made(HILL.size, valley))
    assert (1, 4, 11) in gone and (7, 4, 11) not in gone or (6, 4, 11) not in gone


def test_air_under_a_drawn_lawn_is_not_dug():
    """Two blocks from the wall it is kept with the valley beside it, yet it touches
    nothing built, and grass that stays covers it."""

    def slope(x, y, z):
        if z == 11 and (x, y) in {(5, 4), (6, 4), (4, 4), (3, 4), (2, 4), (1, 4)}:
            return None
        return None if x == 0 and y >= 3 else hill(x, y, z)

    gone = left(made(HILL.size, slope))
    assert (6, 4, 11) in gone, "shut in once the air beside it is ground"


def test_a_torch_in_a_valley_goes_with_it():
    """Kept, it would stand in a room of its own in the flat ground."""

    def valley(x, y, z):
        if (x, y, z) == (2, 2, 11):
            return "minecraft:torch"
        return None if x <= 4 and 2 <= y <= 5 else hill(x, y, z)

    near = {(x, y, z) for x in range(5) for y in (2, 3, 4) for z in range(9, 14)}
    assert near <= left(made(HILL.size, valley))


def test_no_ground_no_answer():
    lawn = made((9, 4, 9), lambda x, y, z: GRASS if y == 0 else None)
    assert terrain.left_out(made((9, 4, 9), lambda *_: PLANKS)) is None
    found = terrain.left_out(lawn)
    assert found is None or not terrain.is_hill(lawn, *found)
    assert terrain.is_hill(HILL, *terrain.left_out(HILL))


def test_what_holds_something_is_never_left_out():
    schem = made(HILL.size, hill, data={0: {"item": 0}})
    out = schematic.leave_ground(schem, terrain.left_out(schem)[0])
    assert out.palette[out.cells[0]] == STONE
    assert out.palette[out.cells[1]] == terrain.VOID


def test_the_soil_a_tree_is_to_grow_on_stays():
    at = 6 * 22 * 22 + 18 * 22 + 3  # on the hill's grass, far from the house
    schem = made(HILL.size, hill, trees=({"cell": at, "kind": "oak", "cells": []},))
    out = schematic.leave_ground(schem, terrain.left_out(schem)[0])
    soil = at - 22 * 22
    assert out.palette[out.cells[soil]] == GRASS
    assert out.palette[out.cells[soil + 1]] == terrain.VOID


def test_a_build_file_says_what_is_left_and_costs_nothing_for_it():
    schem = schematic.leave_ground(HILL, terrain.left_out(HILL)[0])
    build = json.loads(json.dumps(schematic.to_build_json(schem)))
    assert build["schema"] == 2
    assert schematic.from_build_json(build).cells == schem.cells
    assert "minecraft:structure_void" not in build["materials"]
    assert build["flags"] == []
    template = build_plan.Template.from_build(build, (100, 60, 100))
    assert (100, 60, 100) not in template.cells
    assert template.cells[(108, 62, 108)] == PLANKS


LOG, LEAVES = "minecraft:oak_log[axis=y]", "minecraft:oak_leaves[persistent=false]"


def grown(at, extra=None):
    """The hill with a small tree standing at a cell."""
    ax, ay, az = at

    def state(x, y, z):
        if extra and (x, y, z) in extra:
            return extra[x, y, z]
        if (x, z) == (ax, az) and ay <= y < ay + 2:
            return LOG
        if y == ay + 2 and abs(x - ax) + abs(z - az) <= 1:
            return LEAVES
        return hill(x, y, z)

    return made((22, 13, 22), state)


def test_a_tree_on_a_knoll_goes_with_it():
    """It would hang in the air over the flat ground."""
    gone = left(grown((19, 9, 2)))
    assert {(19, 8, 2), (19, 9, 2), (19, 10, 2), (19, 11, 2), (18, 11, 2)} <= gone


def test_a_chorus_plant_keeps_its_end_stone():
    plants = {(3, 6, 18): "minecraft:chorus_plant", (3, 5, 18): "minecraft:end_stone"}

    def garden(x, y, z):
        return plants.get((x, y, z)) or hill(x, y, z)

    gone = left(made(HILL.size, garden))
    assert (3, 5, 18) not in gone
    assert {(3, 4, 18), (4, 5, 18)} <= gone


def test_sugar_cane_goes_with_the_cave_it_grew_in():
    """Its pond is gone, and it does not grow without; one in a garden stays."""
    cane = "minecraft:sugar_cane"

    def garden(x, y, z):
        return cane if (x, y, z) in {(3, 6, 18), (10, 2, 10)} else hill(x, y, z)

    gone = left(made(HILL.size, garden))
    assert (10, 2, 10) in gone
    assert (3, 6, 18) not in gone


def test_sand_that_something_stands_on_keeps_what_it_lies_on():
    """It would fall over the ground that was left out."""
    sand = "minecraft:sand"

    def beach(x, y, z):
        if (x, y, z) == (19, 9, 2):
            return CHEST
        return sand if 17 <= x and z <= 5 and 7 <= y <= 8 else hill(x, y, z)

    gone = left(made(HILL.size, beach))
    assert not {(19, 9, 2), (19, 8, 2), (19, 7, 2), (19, 6, 2)} & gone
    assert {(18, 8, 2), (18, 7, 2), (19, 5, 2)} <= gone


def test_the_leaves_of_a_tree_past_the_edge_go():
    crown = made(
        (22, 13, 22),
        lambda x, y, z: LEAVES
        if x <= 1 and y == 10 and 16 <= z <= 18
        else hill(x, y, z),
    )
    assert {(0, 10, 17), (1, 10, 16)} <= left(crown)


def test_a_tree_on_the_flat_or_with_something_built_on_it_stays():
    assert not {(3, 6, 18), (3, 8, 18), (2, 8, 18)} & left(grown((3, 6, 18)))
    tended = grown((19, 9, 2), {(20, 10, 2): PLANKS})
    assert not {(19, 8, 2), (19, 9, 2), (19, 11, 2)} & left(tended)


def test_the_list_of_trees_to_grow_is_without_those_that_went():
    sx, _, sz = HILL.size
    trees = [
        {"cell": (y * sz + z) * sx + x, "kind": "oak", "cells": []}
        for x, y, z in ((19, 9, 2), (3, 6, 18))
    ]
    schem = replace(grown((19, 9, 2), {(3, 6, 18): LOG}), trees=tuple(trees))
    out = schematic.leave_ground(schem, terrain.left_out(schem)[0])
    assert out.trees == (trees[1],)


def test_a_slope_under_the_surface_is_not_dug_for_its_grass():
    """The flat ground covers it: what lies below is as good as any other soil."""

    def slope(x, y, z):
        if z >= 17 and x <= 6:
            top = 1 + x // 2
            return GRASS if y == top else STONE if y < top else None
        return hill(x, y, z)

    gone = left(made(HILL.size, slope))
    assert {(x, 1 + x // 2, z) for x in range(5) for z in range(19, 22)} <= gone


def test_a_hollow_shell_of_a_slope_is_ground_too():
    """Some hills are saved as their skin alone, one block thick."""

    def shell(x, y, z):
        if z >= 17 and x <= 6:
            return GRASS if y == 1 + x // 2 else None
        if z >= 17 and x >= 17 and y == 8:
            return GRASS  # and a scrap of it above the surface
        return hill(x, y, z)

    gone = left(made(HILL.size, shell))
    assert {(x, 1 + x // 2, z) for x in range(5) for z in range(19, 22)} <= gone
    assert {(x, 8, z) for x in range(17, 22) for z in range(17, 22)} <= gone


def test_a_lawn_somebody_laid_stays():
    def roof(x, y, z):
        return GRASS if y == 10 and 8 <= x <= 14 and 8 <= z <= 14 else hill(x, y, z)

    assert not {(x, 10, 11) for x in range(8, 15)} & left(made(HILL.size, roof))
