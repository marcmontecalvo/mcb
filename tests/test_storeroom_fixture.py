# ruff: noqa: E501
"""The storeroom live fixture: a small room of blocks that hold, say or show something.

The live check for contents and signs (#106) runs::

    uv run --locked python scripts/run-build.py --start 0 -60 0 --bots 2 \
        --build tests/fixtures/schematics/storeroom.build.json

Regenerate the file after changing the layout with ``python tests/test_storeroom_fixture.py``.
"""

from __future__ import annotations

import json

from mclab.paths import ROOT
from mclab.schematic import AIR, Schematic, from_build_json, to_build_json

FIXTURE = ROOT / "tests/fixtures/schematics/storeroom.build.json"
COB, PLANKS = "minecraft:cobblestone", "minecraft:oak_planks"
SIZE = (9, 4, 7)
FILTER = 'minecraft:stone{"minecraft:custom_name":"Item filter"}'
BANNER = 'minecraft:blue_banner{"minecraft:banner_patterns":[{"color":"white","pattern":"minecraft:border"}]}'
POT = 'minecraft:decorated_pot{"minecraft:pot_decorations":{"front":"minecraft:angler_pottery_sherd"}}'
BOOK = "minecraft:book"


def _side(*lines: str, color: str = "black", glow: bool = False) -> dict:
    return {"lines": [*lines, "", "", "", ""][:4], "color": color, "glow": glow}


EXIT = _side("Exit", color="red")
# (x, y, z) -> the block and what it holds, says or is placed from
THINGS = {
    (2, 1, 1): ("chest[facing=south,type=left,waterlogged=false]", {"slots": [[0, "minecraft:cobblestone", 64], [26, "minecraft:torch", 12]]}),
    (1, 1, 1): ("chest[facing=south,type=right,waterlogged=false]", {"slots": [[i, "minecraft:stick", i + 1] for i in range(11)]}),
    (3, 1, 1): ("barrel[facing=up,open=false]", {"slots": [[4, "minecraft:bread", 5]]}),
    (4, 1, 1): ("hopper[enabled=true,facing=down]", {"slots": [[0, FILTER, 2], [1, FILTER, 1], [4, "minecraft:dirt", 1]]}),
    (5, 1, 1): ("lectern[facing=south,has_book=true,powered=false]", {"slots": [[0, "minecraft:writable_book", 1]]}),
    (6, 1, 1): (
        "chiseled_bookshelf[facing=south,slot_0_occupied=true,slot_1_occupied=false,slot_2_occupied=false,slot_3_occupied=false,slot_4_occupied=true,slot_5_occupied=false]",
        {"slots": [[0, BOOK, 1], [4, BOOK, 1]]},
    ),
    (7, 1, 1): ("furnace[facing=south,lit=false]", {"slots": [[0, "minecraft:sand", 3]]}),
    (1, 2, 1): ("oak_wall_sign[facing=south,waterlogged=false]", {"sign": {"front": _side("", "Stone"), "waxed": False}}),
    (3, 2, 1): ("oak_wall_sign[facing=south,waterlogged=false]", {"sign": {"front": _side("Food", color="orange", glow=True), "waxed": True}}),
    (1, 1, 4): ("jukebox[has_record=true]", {"slots": [[0, "minecraft:music_disc_cat", 1]]}),
    (2, 1, 5): ("decorated_pot[cracked=false,facing=north,waterlogged=false]", {"item": POT, "slots": [[0, "minecraft:wheat", 3]]}),
    (4, 1, 4): ("oak_sign[rotation=2,waterlogged=false]", {"sign": {"front": _side("Way", "in", glow=True), "back": EXIT, "waxed": True}}),
    (6, 1, 5): ("blue_banner[rotation=7]", {"item": BANNER}),
    (6, 2, 3): ("oak_hanging_sign[attached=false,rotation=0,waterlogged=false]", {"sign": {"front": _side("Bar"), "waxed": False}}),
}  # fmt: skip
BEAM = {(7, 1, 3), (7, 2, 3), (7, 3, 3), (6, 3, 3)}


def _state(x: int, y: int, z: int) -> str:
    if (x, y, z) in THINGS:
        return "minecraft:" + THINGS[x, y, z][0]
    if (x, y, z) in BEAM:
        return PLANKS
    return COB if y == 0 or z == 0 and y < 3 else AIR


def _build() -> dict:
    sx, sy, sz = SIZE
    cells = [(x, y, z) for y in range(sy) for z in range(sz) for x in range(sx)]
    states = [_state(*c) for c in cells]
    palette = (AIR, *sorted(set(states) - {AIR}))
    schem = Schematic(
        name="Storeroom",
        source="generated",
        data_version=None,
        size=SIZE,
        palette=palette,
        cells=tuple(palette.index(s) for s in states),
        data={cells.index(c): data for c, (_, data) in THINGS.items()},
    )
    return to_build_json(schem)


def test_the_fixture_file_is_what_this_module_builds():
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == json.loads(json.dumps(_build()))  # fmt: skip


def test_the_bill_counts_what_goes_in_and_on():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    assert len(from_build_json(data).data) == len(THINGS)
    bill = data["materials"]
    assert bill[FILTER] == 3 and bill[BANNER] == 1 and bill[POT] == 1
    assert bill["minecraft:stick"] == sum(range(1, 12))
    assert bill["minecraft:glow_ink_sac"] == 2 and bill["minecraft:honeycomb"] == 2
    assert "minecraft:decorated_pot" not in bill


if __name__ == "__main__":
    FIXTURE.write_text(json.dumps(_build()), encoding="utf-8")
