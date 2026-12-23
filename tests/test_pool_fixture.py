"""The pool live fixture: a basin of water, waterlogged stairs and one lava cell.

The live check for the build job's buckets (#102) runs::

    uv run --locked python scripts/run-build.py --start 0 -60 0 \
        --build tests/fixtures/schematics/pool.build.json

The chests hold two water buckets and one lava bucket, which is what a player
would bring: two sources next to each other make the rest of the basin, and the
lone waterlogged stair is filled with water scooped back out of it. Regenerate the
file after changing the layout with ``python tests/test_pool_fixture.py``.
"""

from __future__ import annotations

import json
from collections import Counter

from mclab.paths import ROOT
from mclab.schematic import Schematic, from_build_json, to_build_json

FIXTURE = ROOT / "tests/fixtures/schematics/pool.build.json"
AIR = "minecraft:air"
COB = "minecraft:cobblestone"
WATER = "minecraft:water[level=0]"
LAVA = "minecraft:lava[level=0]"
STAIR = (
    "minecraft:cobblestone_stairs"
    "[facing=north,half=bottom,shape=straight,waterlogged=true]"
)
SIZE = (10, 2, 6)
POOL_STAIR, LONE_STAIR, LAVA_CELL = (1, 1), (7, 4), (7, 2)
MATERIALS = {
    COB: 102,
    "minecraft:cobblestone_stairs": 2,
    "minecraft:water_bucket": 2,
    "minecraft:lava_bucket": 1,
}


def _state(x: int, y: int, z: int) -> str:
    if y == 0:
        return COB
    if (x, z) in (POOL_STAIR, LONE_STAIR):
        return STAIR
    if (x, z) == LAVA_CELL:
        return LAVA
    return WATER if 1 <= x <= 4 and 1 <= z <= 4 else COB


def _build() -> dict:
    palette = (AIR, COB, WATER, LAVA, STAIR)
    sx, sy, sz = SIZE
    cells = tuple(
        palette.index(_state(x, y, z))
        for y in range(sy)
        for z in range(sz)
        for x in range(sx)
    )
    schem = Schematic(
        name="Pool",
        source="generated",
        data_version=None,
        size=SIZE,
        palette=palette,
        cells=cells,
    )
    return {**to_build_json(schem), "materials": MATERIALS}


def test_the_fixture_file_is_what_this_module_builds():
    assert json.loads(FIXTURE.read_text(encoding="utf-8")) == _build()


def test_it_has_a_basin_two_waterlogged_stairs_and_one_lava_cell():
    schem = from_build_json(json.loads(FIXTURE.read_text(encoding="utf-8")))
    sx, sy, sz = schem.size
    counts = Counter(
        schem.state_at(x, y, z)
        for y in range(sy)
        for z in range(sz)
        for x in range(sx)
    )  # fmt: skip
    assert counts == Counter({COB: 102, WATER: 15, STAIR: 2, LAVA: 1})


def test_the_chests_hold_two_water_buckets_for_sixteen_wet_cells():
    data = json.loads(FIXTURE.read_text(encoding="utf-8"))
    assert data["materials"]["minecraft:water_bucket"] == 2
    assert data["materials"]["minecraft:lava_bucket"] == 1


if __name__ == "__main__":
    FIXTURE.write_text(json.dumps(_build()), encoding="utf-8")
