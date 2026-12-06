"""The shut-in live fixture: a roofed room the body starts inside, one block outside.

The live check for the build's break-out (docs/DECISIONS.md "A shut-in build bot
breaks out through its own block (December 2)") runs::

    uv run --locked python scripts/run-build-java.py --supply --margin 0 \
        --start 0 -60 0 --dx -1 --dz -1 \
        --build tests/fixtures/schematics/shut-in.build.json

on the flat lab world (its surface stands at feet y=-60; --dx/--dz -1 put the
template's (1, y, 1) column under the body; the driver clears the site round the
start first, as nothing restores the flat world). The walls ring the body's
one-cell column, the roof closes over it, and the one block outside the room's
reach stays unbuilt: the job needs the body out, and the body is in. A doorless
room without the roof is not enough - run 20261203T050943437790Z built two-high
walls, stepped over them and never shut itself in. The Java job does not shut
itself in either: run 20261206T233545319514Z stood on its walls, stepped out and
built the room from outside (26 placed, 0 broken), so the break-out itself is
proved by the mod's BreakOut and Egress tests, not by this run.
"""

from __future__ import annotations

import json
from collections import Counter

from mclab.paths import ROOT
from mclab.schematic import from_build_json, to_build_json

FIXTURE = ROOT / "tests/fixtures/schematics/shut-in.build.json"
COB = "minecraft:cobblestone"


def _at(schem, x, y, z):
    return schem.state_at(x, y, z)


def _reference_schematic():
    from mclab.schematic import Schematic

    sx, sy, sz = 11, 3, 3
    cells = []
    for y in range(sy):
        for z in range(sz):
            for x in range(sx):
                wall = y < 2 and x <= 2 and z <= 2 and (x - 1, z - 1) != (0, 0)
                roof = y == 2 and x <= 2 and z <= 2
                cells.append(
                    1 if wall or roof or (x, y, z) == (10, 0, 1) else 0
                )  # fmt: skip
    return Schematic(
        name="Shut-in room",
        source="generated",
        data_version=None,
        size=(sx, sy, sz),
        palette=("minecraft:air", COB),
        cells=tuple(cells),
    )


def _loaded():
    return from_build_json(json.loads(FIXTURE.read_text(encoding="utf-8")))


def test_the_fixture_is_a_roofed_room_with_an_air_column_at_its_centre():
    schem = _loaded()
    assert schem.size == (11, 3, 3)
    for y in range(3):
        for z in range(3):
            for x in range(3):
                wall = y < 2 and (x - 1, z - 1) != (0, 0)
                roof = y == 2
                want = COB if wall or roof else "minecraft:air"
                assert _at(schem, x, y, z) == want, (x, y, z)


def test_one_block_stays_outside_the_room_out_of_reach_from_inside():
    schem = _loaded()
    assert _at(schem, 10, 0, 1) == COB
    assert _at(schem, 10, 1, 1) == "minecraft:air"
    counts = Counter(
        _at(schem, x, y, z)
        for y in range(3)
        for z in range(3)
        for x in range(11)
    )  # fmt: skip
    assert counts == Counter({COB: 26, "minecraft:air": 11 * 3 * 3 - 26})


def test_the_materials_bill_is_the_whole_template():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    assert data["materials"] == {COB: 26}


def test_the_fixture_round_trips_through_the_loader():
    data = to_build_json(_reference_schematic())
    loaded = from_build_json(data)
    assert loaded.cells == _reference_schematic().cells
