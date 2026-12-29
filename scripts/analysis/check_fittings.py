"""Compare what a finished build holds, says and shows with its build file, read from the saved world.

Usage: check_fittings.py <world folder> <build file> <x> <y> <z>

Block states are check_house.py's to compare. This reads the containers, signs, exact items, frames, paintings,
stands, carts and animals from the region files, so the world has to be saved first (a server saves every five minutes and
when it stops). Which picture a painting shows is the game's choice and only printed. Animals walk about, so they are counted
by kind and color over the whole box.
"""

import base64
import gzip
import json
import struct
import sys
import zlib
from collections import Counter
from pathlib import Path

from mclab import block_data, entity_data, nbt

SECTOR = 4096
OPEN = {1: gzip.decompress, 2: zlib.decompress, 3: bytes}


def chunks(folder: Path, low, high):
    """The saved chunks of a region folder that touch the box."""
    for cx in range(low[0] >> 4, (high[0] >> 4) + 1):
        for cz in range(low[2] >> 4, (high[2] >> 4) + 1):
            path = folder / f"r.{cx >> 5}.{cz >> 5}.mca"
            if not path.exists():
                continue
            raw = path.read_bytes()
            at = 4 * ((cx & 31) + 32 * (cz & 31))
            start = int.from_bytes(raw[at : at + 3], "big") * SECTOR
            if start:
                size, how = struct.unpack(">IB", raw[start : start + 5])
                yield nbt.loads(OPEN[how](raw[start + 5 : start + 4 + size]))


def saved(world: Path, low, high):
    """(block entity by cell, entities) of the box."""
    where = world / "dimensions/minecraft/overworld"
    tiles = {}
    for chunk in chunks(where / "region", low, high):
        for tile in chunk.get("block_entities", []):
            tiles[tile["x"], tile["y"], tile["z"]] = tile
    entities = []
    for chunk in chunks(where / "entities", low, high):
        entities.extend(chunk.get("Entities", []))
    return tiles, entities


def local(entity: dict, origin) -> dict:
    """The entity counted from the build's corner, as a schematic has it."""
    out = dict(entity)
    out["Pos"] = [p - o for p, o in zip(entity["Pos"], origin, strict=True)]
    if at := entity.get("block_pos"):
        out["TileX"], out["TileY"], out["TileZ"] = (
            a - o for a, o in zip(at, origin, strict=True)
        )
    return out


def within(entity: dict, size) -> bool:
    return all(-0.1 <= p <= s for p, s in zip(entity["Pos"], size, strict=True))


def herd(entities) -> Counter:
    """The animals by kind and by what was used on them."""
    return Counter((e["type"], e.get("item", "")) for e in entities if e.get("alive"))


def main() -> int:
    world, path = Path(sys.argv[1]), Path(sys.argv[2])
    origin = tuple(map(int, sys.argv[3:6]))
    build = json.loads(path.read_text(encoding="utf-8"))
    size = build["size"]
    high = tuple(o + s - 1 for o, s in zip(origin, size, strict=True))
    tiles, there = saved(world, origin, high)
    cells = size[0] * size[1] * size[2]
    raw = struct.unpack(f"<{cells}H", base64.b64decode(build["blocks"]))
    wrong, right = [], 0
    for index, want in block_data.unpack(build, cells).items():
        y, rest = divmod(index, size[0] * size[2])
        z, x = divmod(rest, size[0])
        cell = (origin[0] + x, origin[1] + y, origin[2] + z)
        got, _ = block_data.read_tile(
            build["palette"][raw[index]], tiles.get(cell) or {}
        )
        if got == want:
            right += 1
        else:
            wrong.append((cell, want, got))
    inside = [e for e in map(lambda e: local(e, origin), there) if within(e, size)]
    found, _ = entity_data.read_entities(
        inside, (0, 0, 0), size, lambda i: build["palette"][raw[i]]
    )
    wanted = entity_data.unpack(build, cells)
    here = herd(found)
    for kind, count in sorted(herd(wanted).items()):
        if here[kind] == count:
            right += count
        else:
            wrong.append((*kind, f"{here[kind]} of {count}"))
    for want in (e for e in wanted if not e.get("alive")):
        got = [e for e in found if e["cell"] == want["cell"]]
        got = [e for e in got if e.get("facing") == want.get("facing")]
        if want["type"].endswith("painting") and got:
            print(f"painting {want['variant']}: {got[0]['variant']}")
            got = [{**got[0], "variant": want["variant"]}]
        if got == [want]:
            right += 1
        else:
            wrong.append((want["cell"], want, got))
    print(f"{right} right, {len(wrong)} wrong")
    for row in wrong:
        print(*row, sep="\n   ")
    return bool(wrong)


if __name__ == "__main__":
    raise SystemExit(main())
