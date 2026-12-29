"""The garden live fixture: what no single click makes, all in one small build.

A nether portal, a fire, lit and unlit candles, a cake with a candle, crops, tall
grass, a vine that hangs free below a wall, kelp and seagrass in a sloping pond, and
an oak. The live check of both builders (#107, #108) runs::

    uv run --locked python scripts/run-build.py --start 0 -60 0 \
        --build tests/fixtures/schematics/garden.build.json [--creative]

The survival crew grows the oak from a sapling; with ``--creative`` it is copied.
Regenerate the file after changing the layout with
``python tests/test_garden_fixture.py``.
"""

from __future__ import annotations

import json

from mclab.paths import ROOT
from mclab.schematic import (
    Schematic,
    format_state,
    from_build_json,
    to_build_json,
    with_trees,
)

FIXTURE = ROOT / "tests/fixtures/schematics/garden.build.json"
KNOWLEDGE = ROOT / "knowledge/26.4.1-100311144da6/blocks.json"
AIR = "minecraft:air"
SIDES = ("east", "north", "south", "up", "west")
SIZE = (17, 8, 12)
SOIL = "coarse_dirt"  # grass does not spread over it


def _candle(color: str, n: int, lit: bool) -> tuple[str, dict]:
    lit_ = str(lit).lower()
    return f"{color}candle", {"candles": n, "lit": lit_, "waterlogged": "false"}


def _layout() -> dict[tuple[int, int, int], str]:
    cells: dict[tuple[int, int, int], str] = {}

    def put(x, y, z, name, **props):
        cells[x, y, z] = format_state(f"minecraft:{name}", props)

    for x in range(SIZE[0]):
        for z in range(SIZE[2]):
            put(x, 0, z, SOIL)
    # the portal, in the plane x = 1
    for z in range(1, 5):
        for y in range(1, 6):
            if z in (1, 4) or y in (1, 5):
                put(1, y, z, "obsidian")
            else:
                put(1, y, z, "nether_portal", axis="z")
    # a hearth and the lights
    put(4, 0, 1, "netherrack")
    put(4, 1, 1, "fire", age=0, **dict.fromkeys(SIDES, "false"))
    for x, (name, props) in {
        6: _candle("red_", 4, True),
        8: _candle("", 2, False),
    }.items():
        put(x, 1, 1, name, **props)
    put(10, 1, 1, "candle_cake", lit="true")
    # a bed of crops
    for x in range(4, 8):
        for z, crop, age in ((4, "wheat", 7), (5, "carrots", 4)):
            put(x, 0, z, "farmland", moisture=0)
            put(x, 1, z, crop, age=age)
    for y, half in ((1, "lower"), (2, "upper")):
        put(9, y, 4, "tall_grass", half=half)
    # a post with an arm, and a vine that hangs free below the arm
    for y in range(1, 4):
        put(12, y, 2, "vine", **dict.fromkeys(SIDES, "false") | {"north": "true"})
    put(12, 3, 1, "stone_bricks")
    for y in range(1, 4):
        put(13, y, 1, "stone_bricks")
    # a pond that slopes from one block deep to three
    for x in range(9, 16):
        for z in range(6, 11):
            for y in range(1, 4):
                rim = x in (9, 15) or z in (6, 10)
                if rim or y <= 12 - x:
                    put(x, y, z, "stone_bricks")
                else:
                    put(x, y, z, "water", level=0)
    for y in range(1, 4):
        if y < 3:
            put(13, y, 8, "kelp_plant")
        else:
            put(13, y, 8, "kelp", age=20)
    for y, half in ((1, "lower"), (2, "upper")):
        put(14, y, 7, "tall_seagrass", half=half)
    # an oak as the game grows it
    leaves = {"distance": 1, "persistent": "false", "waterlogged": "false"}
    for y in range(3, 7):
        reach = 2 if y < 5 else 1
        for x in range(3 - reach, 4 + reach):
            for z in range(8 - reach, 9 + reach):
                put(x, y, z, "oak_leaves", **leaves)
    for y in range(1, 6):
        put(3, y, 8, "oak_log", axis="y")
    return cells


def _build() -> dict:
    layout = _layout()
    palette = (AIR, *sorted(set(layout.values())))
    number = {state: i for i, state in enumerate(palette)}
    sx, sy, sz = SIZE
    cells = tuple(
        number[layout.get((x, y, z), AIR)]
        for y in range(sy)
        for z in range(sz)
        for x in range(sx)
    )
    schem = Schematic(
        name="Garden",
        source="generated",
        data_version=None,
        size=SIZE,
        palette=palette,
        cells=cells,
    )
    blocks = json.loads(KNOWLEDGE.read_text(encoding="utf-8"))
    built = to_build_json(with_trees(schem), blocks)
    # two sources beside each other make the rest; some meals to spare, as luck decides
    bill = built["materials"]
    bill["minecraft:water_bucket"] = 2
    bill["minecraft:bone_meal"] = 128
    return built


def test_the_fixture_file_is_what_this_module_builds():
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == _build()


def test_its_oak_is_grown_and_its_lights_are_struck():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    (tree,) = data["trees"]
    assert from_build_json(data).cells[tree["cell"]] == data["palette"].index(
        "minecraft:oak_log[axis=y]"
    )
    bill = data["materials"]
    assert bill["minecraft:oak_sapling"] == 1
    assert bill["minecraft:flint_and_steel"] == 1
    assert "minecraft:oak_log" not in bill


if __name__ == "__main__":
    FIXTURE.write_text(json.dumps(_build()), encoding="utf-8")
