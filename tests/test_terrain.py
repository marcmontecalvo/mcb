"""Telling the ground a schematic was cut out with from what was built on it."""

import json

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
