# ruff: noqa: E501
"""The gallery live fixture: a small room with frames, paintings, armor stands and minecarts.

The live check for what hangs and stands (#109) runs::

    uv run --locked python scripts/run-build.py --start 0 -60 0 --bots 2 \
        --build tests/fixtures/schematics/gallery.build.json

Regenerate the file after changing the layout with ``python tests/test_gallery_fixture.py``.
"""

from __future__ import annotations

import json

from mclab.paths import ROOT
from mclab.schematic import AIR, Schematic, from_build_json, to_build_json

FIXTURE = ROOT / "tests/fixtures/schematics/gallery.build.json"
COB, PLANKS = "minecraft:cobblestone", "minecraft:oak_planks"
SIZE = (9, 4, 7)
FRAME, GLOW, STAND = (
    "minecraft:item_frame",
    "minecraft:glow_item_frame",
    "minecraft:armor_stand",
)
CLOCK, IRON = "minecraft:clock", "minecraft:iron_ingot"
RELIC = 'minecraft:stone{"minecraft:custom_name":"Relic"}'
BLOCKS = {
    (1, 1, 1): "minecraft:barrel[facing=south,open=false]",
    (3, 1, 5): "minecraft:smooth_stone_slab[type=bottom,waterlogged=false]",
    (7, 1, 3): "minecraft:rail[shape=north_south,waterlogged=false]",
    (7, 1, 4): "minecraft:rail[shape=north_south,waterlogged=false]",
    (3, 2, 1): "minecraft:stone_button[face=wall,facing=south,powered=false]",
}
DATA = {(1, 1, 1): {"slots": [[0, IRON, 20], [13, IRON, 3]]}}
ARMOR = {
    "head": "minecraft:iron_helmet",
    "chest": "minecraft:iron_chestplate",
    "legs": "minecraft:iron_leggings",
    "feet": "minecraft:leather_boots",
}
# what hangs or stands in which cell
THINGS = [
    ((1, 1, 2), {"type": FRAME, "facing": "south", "item": IRON, "turns": 4}),
    ((2, 2, 1), {"type": FRAME, "facing": "south", "item": RELIC}),
    ((3, 2, 1), {"type": FRAME, "facing": "south"}),
    ((4, 1, 3), {"type": GLOW, "facing": "up", "item": CLOCK, "turns": 1}),
    ((6, 2, 3), {"type": FRAME, "facing": "down", "item": CLOCK, "turns": 7}),
    ((5, 2, 1), {"type": "minecraft:painting", "facing": "south", "variant": "minecraft:orb"}),
    ((2, 1, 4), {"type": STAND, "yaw": 135, "worn": ARMOR}),
    ((3, 1, 5), {"type": STAND, "yaw": 180}),
    ((7, 1, 3), {"type": "minecraft:chest_minecart", "slots": [[0, COB, 32], [26, CLOCK, 1]]}),
    ((7, 1, 4), {"type": "minecraft:minecart"}),
]  # fmt: skip
BEAM = {(6, 1, 5), (6, 2, 5), (6, 3, 5), (6, 3, 4), (6, 3, 3)}


def _state(x: int, y: int, z: int) -> str:
    if (x, y, z) in BLOCKS:
        return BLOCKS[x, y, z]
    if (x, y, z) in BEAM:
        return PLANKS
    return COB if y == 0 or z == 0 else AIR


def _build() -> dict:
    sx, sy, sz = SIZE
    cells = [(x, y, z) for y in range(sy) for z in range(sz) for x in range(sx)]
    states = [_state(*c) for c in cells]
    palette = (AIR, *sorted(set(states) - {AIR}))
    schem = Schematic(
        name="Gallery",
        source="generated",
        data_version=None,
        size=SIZE,
        palette=palette,
        cells=tuple(palette.index(s) for s in states),
        data={cells.index(c): data for c, data in DATA.items()},
        entities=tuple({"cell": cells.index(c), **thing} for c, thing in THINGS),
    )
    return to_build_json(schem)


def test_the_fixture_file_is_what_this_module_builds():
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == json.loads(json.dumps(_build()))  # fmt: skip


def test_the_bill_counts_what_hangs_and_stands():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    assert len(from_build_json(data).entities) == len(THINGS)
    bill = data["materials"]
    assert bill[FRAME] == 4 and bill[GLOW] == 1 and bill[STAND] == 2
    assert bill[CLOCK] == 3 and bill[RELIC] == 1 and bill[IRON] == 24
    assert all(bill[piece] == 1 for piece in ARMOR.values())


if __name__ == "__main__":
    FIXTURE.write_text(json.dumps(_build()), encoding="utf-8")
