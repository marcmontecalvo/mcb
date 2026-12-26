import gzip
import struct
import sys
import zlib
from pathlib import Path

import pytest

from mclab import nbt

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import region_blocks as rb


@pytest.mark.parametrize(
    "entry, wanted",
    [
        ("minecraft:cave_air", rb.AIR),
        ("minecraft:stone", rb.SOLID),
        ({"": "minecraft:bedrock"}, rb.BEDROCK),
        ({"id": "minecraft:water", "properties": {"level": "0"}}, rb.SOURCE),
        ({"id": "minecraft:water", "properties": {"level": "8"}}, rb.FLOWING),
        ({"id": "minecraft:lava", "properties": {"level": "2"}}, rb.FLOWING),
        ("minecraft:lava", rb.LAVA),
        ({"Name": "minecraft:obsidian"}, rb.OBSIDIAN),
    ],
)
def test_kind(entry, wanted):
    assert rb.kind(entry) == wanted


def section(y: int, names: list[str], cells: list[int] | None) -> dict:
    palette = (nbt.STRING, names)
    states = {"palette": (nbt.LIST, palette)}
    if cells is not None:
        longs = []
        for i in range(0, 4096, 16):
            value = sum(c << 4 * n for n, c in enumerate(cells[i : i + 16]))
            longs.append(value - (1 << 64) if value >= 1 << 63 else value)
        states["data"] = (nbt.LONG_ARRAY, longs)
    return {"Y": (nbt.BYTE, y), "block_states": (nbt.COMPOUND, states)}


def saved(world: Path, sections: list[dict]) -> None:
    """A region file with one chunk, 0 0."""
    data = gzip.decompress(
        nbt.dumps({"sections": (nbt.LIST, (nbt.COMPOUND, sections))})
    )
    packed = zlib.compress(data)
    folder = world / "dimensions/minecraft/overworld/region"
    folder.mkdir(parents=True)
    head = struct.pack(">I", 2 << 8 | 1).ljust(8192, b"\0")
    (folder / "r.0.0.mca").write_bytes(
        head + struct.pack(">IB", len(packed) + 1, 2) + packed
    )


def test_box(tmp_path):
    cells = [0] * 4096
    cells[(3 * 16 + 5) * 16 + 7] = 1  # x 7, y 3, z 5
    cells[(1 * 16 + 5) * 16 + 8] = 2
    names = ["minecraft:air", "minecraft:stone", "minecraft:water"]
    saved(tmp_path, [section(0, names, cells), section(-1, ["minecraft:stone"], None)])
    box = rb.Box(tmp_path, 6, 5, 10, 6, -2, 16)
    assert box.rows[3, 5] == bytes([0, 1, 0, 0])
    assert box.count(1)["water"] == 1
    assert box.counts()["solid"] == 1 + 2 * 4
    assert box.tops(50, 75, 100) == [-1, 1, 3]
    assert box.tops(100, inset=0) == [3]


def test_a_chunk_that_was_never_saved(tmp_path):
    saved(tmp_path, [])
    with pytest.raises(LookupError):
        rb.chunk((tmp_path, 1, 0, -4, 4))
