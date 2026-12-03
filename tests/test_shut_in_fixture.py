"""The shut-in live fixture: a sealed room the body starts inside, one block outside.

The live check for the build's break-out (docs/DECISIONS.md "A shut-in build bot
breaks out through its own block") runs run-build.py --supply --build
tests/fixtures/schematics/shut-in.build.json with --start at the room's centre
cell (``--dx -1 --dz -1`` puts the template's (1, 0, 1) under the body). The
walls surround and overgrow the body, and the one block outside the room's reach
stays unbuilt: the job needs the body out, and the body is in.
"""

from __future__ import annotations

import json
from collections import Counter

from mclab.paths import ROOT
from mclab.schematic import from_build_json, to_build_json

FIXTURE = ROOT / "tests/fixtures/schematics/shut-in.build.json"


def _reference_schematic():
    from mclab.schematic import Schematic

    sx, sy, sz = 9, 2, 3
    cells = []
    for y in range(sy):
        for z in range(sz):
            for x in range(sx):
                shell = x <= 2 and z <= 2 and (x - 1, z - 1) != (0, 0)
                cells.append(1 if shell or (x, y, z) == (8, 0, 1) else 0)
    return Schematic(
        name="Shut-in room",
        source="generated",
        data_version=None,
        size=(sx, sy, sz),
        palette=("minecraft:air", "minecraft:cobblestone"),
        cells=tuple(cells),
    )


def _loaded():
    return from_build_json(json.loads(FIXTURE.read_text(encoding="utf-8")))


def test_the_fixture_is_a_walled_room_with_an_air_column_at_its_centre():
    schem = _loaded()
    assert schem.size == (9, 2, 3)
    for y in range(2):
        for z in range(3):
            for x in range(3):
                wall = x <= 2 and z <= 2 and (x - 1, z - 1) != (0, 0)
                want = "minecraft:cobblestone" if wall else "minecraft:air"
                assert schem.state_at(x, y, z) == want, (x, y, z)


def test_one_block_stays_outside_the_room_out_of_reach_from_inside():
    schem = _loaded()
    assert schem.state_at(8, 0, 1) == "minecraft:cobblestone"
    assert schem.state_at(8, 1, 1) == "minecraft:air"
    # the only other cells are air: no door, no roof seam, nothing else to build
    counts = Counter(
        schem.state_at(x, y, z) for y in range(2) for z in range(3) for x in range(9)
    )
    assert counts == Counter(
        {"minecraft:cobblestone": 17, "minecraft:air": 9 * 2 * 3 - 17}
    )


def test_the_materials_bill_is_the_whole_template():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    assert data["materials"] == {"minecraft:cobblestone": 17}


def test_the_fixture_round_trips_through_the_loader():
    data = to_build_json(_reference_schematic())
    loaded = from_build_json(data)
    assert loaded.cells == _reference_schematic().cells
