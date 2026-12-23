"""The hopper yard: every way a hopper meets what is beside it, and a chiseled
bookshelf looking each way. The build file is generated here; write it again with
``uv run --locked python tests/test_hoppers_fixture.py``. Build it live with

    uv run --locked python scripts/run-build.py --start 0 -59 0 --bots 1 \
        --build tests/fixtures/schematics/hoppers.build.json [--creative]

and compare it with ``scripts/analysis/check_house.py <run folder>``.
"""

import json
import re

import pytest

from mclab.paths import ROOT
from mclab.schematic import AIR, Schematic, from_build_json, to_build_json

FIXTURES = ROOT / "tests/fixtures/schematics"
FIXTURE = FIXTURES / "hoppers.build.json"
FILES = sorted(p.name for p in FIXTURES.glob("*.build.json"))
SIZE = (13, 4, 13)
CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]"
STONE = "minecraft:cobblestone"
SIDES = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}


def _hopper(facing: str) -> str:
    return f"minecraft:hopper[enabled=true,facing={facing}]"


def _shelf(facing: str, slots: tuple[int, ...]) -> str:
    full = ",".join(f"slot_{i}_occupied={str(i in slots).lower()}" for i in range(6))
    return f"minecraft:chiseled_bookshelf[facing={facing},{full}]"


# where each bookshelf stands, which way it looks and the slots with a book
SHELVES = {
    (3, 2, 10): ("north", (0, 4, 5)),
    (3, 2, 12): ("south", (1, 2, 3)),
    (8, 2, 11): ("west", (0, 1, 2, 3, 4, 5)),
    (10, 2, 11): ("east", (2,)),
}


def _cells() -> dict[tuple[int, int, int], str]:
    cells = {(x, 0, z): STONE for x in range(13) for z in range(13)}
    # four round a chest and four round a hopper that points down, each into it
    for (x, z), middle in {(2, 2): CHEST, (7, 2): _hopper("down")}.items():
        cells[x, 1, z] = middle
        for facing, (dx, dz) in SIDES.items():
            cells[x - dx, 1, z - dz] = _hopper(facing)
    cells[2, 2, 2] = _hopper("down")
    # two and two face to face, along both axes, and a pair up in the air
    cells[1, 1, 6], cells[2, 1, 6] = _hopper("east"), _hopper("west")
    cells[5, 1, 5], cells[5, 1, 6] = _hopper("south"), _hopper("north")
    # a line that ends in a chest, and a stack
    cells.update({(x, 1, 6): _hopper("east") for x in (7, 8, 9)})
    cells[10, 1, 6] = CHEST
    cells.update({(11, y, 3): _hopper("down") for y in (1, 2, 3)})
    # a ring: each points at the next one
    ring = {(0, 9): "east", (1, 9): "south", (1, 10): "west", (0, 10): "north"}
    cells.update({(x, 1, z): _hopper(f) for (x, z), f in ring.items()})
    for (x, y, z), (facing, slots) in SHELVES.items():
        cells[x, y - 1, z] = STONE
        cells[x, y, z] = _shelf(facing, slots)
    return cells


def _build() -> dict:
    sx, sy, sz = SIZE
    order = [(x, y, z) for y in range(sy) for z in range(sz) for x in range(sx)]
    cells = _cells()
    palette = (AIR, *sorted(set(cells.values())))
    schem = Schematic(
        name="Hopper yard",
        source="generated",
        data_version=None,
        size=SIZE,
        palette=palette,
        cells=tuple(palette.index(cells.get(c, AIR)) for c in order),
        data={
            order.index(cell): {"slots": [[i, "minecraft:book", 1] for i in slots]}
            for cell, (_, slots) in SHELVES.items()
        },
    )
    return to_build_json(schem)


def test_the_fixture_file_is_what_this_module_builds():
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == _build()


def test_the_bill_counts_the_books():
    bill = _build()["materials"]
    assert bill["minecraft:book"] == 13
    assert bill["minecraft:chiseled_bookshelf"] == 4


@pytest.mark.parametrize("name", FILES)
def test_every_book_a_bookshelf_shows_is_in_the_build_file(name):
    """A file converted before build files had contents shows books it never names."""
    build = json.loads((FIXTURES / name).read_text(encoding="utf-8"))
    schem = from_build_json(build)
    shelves = {
        i: {int(slot) for slot in re.findall(r"slot_(\d)_occupied=true", state)}
        for i, state in enumerate(schem.palette)
        if state.startswith("minecraft:chiseled_bookshelf")
    }
    for cell, state in enumerate(schem.cells):
        if state in shelves:
            named = {row[0] for row in schem.data.get(cell, {}).get("slots", ())}
            assert named == shelves[state], cell


if __name__ == "__main__":
    FIXTURE.write_text(json.dumps(_build()), encoding="utf-8")
