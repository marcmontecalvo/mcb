"""How high each column of a saved world stands and what it ends in, for flights in the simulator.

    uv run --locked python scripts/analysis/world_tops.py WORLD OUT.gz WEST NORTH EAST SOUTH

The game's own MOTION_BLOCKING height map gives the heights. The file holds the box, the names of the blocks, an
empty line, and for each column (x first) a height and the number of its block; height -128 where nothing was saved.
``RealGround`` in the route unit's tests reads it.
"""

import gzip
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from region_blocks import _root  # noqa: E402

BOTTOM, UNSAVED = -64, -128


def unpack(longs, bits: int, index: int) -> int:
    each = 64 // bits
    return longs[index // each] >> (bits * (index % each)) & ((1 << bits) - 1)


def name(entry) -> str:
    """A block with its state, from a palette's entry (see ``region_blocks.kind``)."""
    if isinstance(entry, str):
        return entry
    if "" in entry:
        return name(entry[""])
    state = entry.get("properties") or entry.get("Properties") or {}
    text = ",".join(f"{k}={v}" for k, v in sorted(state.items()))
    return (entry.get("id") or entry["Name"]) + (f"[{text}]" if text else "")


def columns(root: dict):
    """(x, z, height, block) of a chunk's 256 columns."""
    heights = root["Heightmaps"]["MOTION_BLOCKING"]
    sections = {s["Y"]: s.get("block_states") for s in root["sections"]}
    for k in range(256):
        high = unpack(heights, 9, k) + BOTTOM
        states = sections[(high - 1) >> 4]
        palette, pick = states["palette"], 0
        if len(palette) > 1:
            bits = max(4, (len(palette) - 1).bit_length())
            pick = unpack(states["data"], bits, ((high - 1) & 15) << 8 | k)
        yield k & 15, k >> 4, high, name(palette[pick])


def main(argv: list[str]) -> None:
    world, out = Path(argv[0]), Path(argv[1])
    west, north, east, south = map(int, argv[2:6])
    deep = south - north + 1
    names = ["?"]
    cells = [(UNSAVED, 0)] * ((east - west + 1) * deep)
    for cx in range(west >> 4, (east >> 4) + 1):
        for cz in range(north >> 4, (south >> 4) + 1):
            try:
                root = _root(world, cx, cz)
            except (LookupError, FileNotFoundError):
                continue
            if "MOTION_BLOCKING" not in root.get("Heightmaps", {}):
                continue
            for dx, dz, high, block in columns(root):
                x, z = cx * 16 + dx, cz * 16 + dz
                if west <= x <= east and north <= z <= south:
                    if block not in names:
                        names.append(block)
                    at = (x - west) * deep + z - north
                    cells[at] = (high, names.index(block))
    head = "\n".join([f"{west} {north} {east - west + 1} {deep}", *names]) + "\n\n"
    body = b"".join(struct.pack(">hB", *cell) for cell in cells)
    out.write_bytes(gzip.compress(head.encode() + body, 9, mtime=0))
    unsaved = sum(high == UNSAVED for high, _ in cells)
    print(f"{len(cells)} columns, {unsaved} never saved, {len(names) - 1} blocks")


if __name__ == "__main__":
    main(sys.argv[1:])
