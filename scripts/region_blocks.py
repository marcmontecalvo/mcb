# ruff: noqa: E501
"""Reads a box of a saved world (after ``save-all flush``) as one byte per block, which tells its kind."""

import struct
import zlib
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

from mclab import nbt

AIR, SOLID, SOURCE, FLOWING, LAVA, OBSIDIAN, BEDROCK, ICE, PLANT, DEBRIS = range(10)
KINDS = (
    "air",
    "solid",
    "water",
    "flowing",
    "lava",
    "obsidian",
    "bedrock",
    "ice",
    "plant",
    "debris",
)
_NAMED = {
    "ancient_debris": DEBRIS,
    "air": AIR,
    "cave_air": AIR,
    "void_air": AIR,
    "lava": LAVA,
    "obsidian": OBSIDIAN,
    "crying_obsidian": OBSIDIAN,
    "bedrock": BEDROCK,
    "ice": ICE,
    "packed_ice": ICE,
    "blue_ice": ICE,
    "seagrass": SOURCE,
    "tall_seagrass": SOURCE,
    "kelp": SOURCE,
    "kelp_plant": SOURCE,
}


_PLANTS = (
    "grass",
    "leaves",
    "_log",
    "snow",
    "vine",
    "bush",
    "sapling",
    "mushroom",
    "flower",
    "fern",
    "bamboo",
    "sugar_cane",
    "dandelion",
    "poppy",
    "tulip",
    "daisy",
    "bluet",
    "cornflower",
    "lily",
    "pumpkin",
    "lilac",
    "peony",
    "bee_nest",
    "leaf_litter",
)


def _grows(name: str) -> bool:
    """What stands on the ground and is not part of it."""
    return name not in ("grass_block", "snow_block", "powder_snow") and any(
        p in name for p in _PLANTS
    )


def kind(entry: dict | str) -> int:
    """A palette names a block without properties alone since 26.x, and beside others in a compound of its own."""
    if isinstance(entry, str):
        name, level = entry, "0"
    else:
        name = entry.get("id") or entry.get("Name") or entry[""]
        properties = entry.get("properties") or entry.get("Properties") or {}
        level = properties.get("level", "0")
    name = name.removeprefix("minecraft:")
    if name in ("water", "lava") and level != "0":
        return FLOWING
    if name == "water":
        return SOURCE
    return _NAMED.get(name, PLANT if _grows(name) else SOLID)


def _root(world: Path, cx: int, cz: int, dimension: str = "overworld") -> dict:
    file = f"dimensions/minecraft/{dimension}/region/r.{cx >> 5}.{cz >> 5}.mca"
    with (world / file).open("rb") as f:
        f.seek(4 * ((cx & 31) + (cz & 31) * 32))
        where = struct.unpack(">I", f.read(4))[0]
        if not where:
            raise LookupError(f"chunk {cx} {cz} was never saved")
        f.seek((where >> 8) * 4096)
        size, how = struct.unpack(">IB", f.read(5))
        data = f.read(size - 1)
    if how != 2:
        raise ValueError(f"compression {how}")
    return nbt.loads(zlib.decompress(data))


def chunk(job: tuple) -> bytes:
    """The kinds in one chunk from section ``low`` up to ``high``, in y, z, x order."""
    world, cx, cz, low, high, *dimension = job
    out = {}
    for section in _root(world, cx, cz, *dimension)["sections"]:
        states = section.get("block_states")
        if not states or not low <= section["Y"] < high:
            continue
        kinds = [kind(p) for p in states["palette"]]
        longs = states.get("data")
        if longs is None or len(set(kinds)) == 1:
            out[section["Y"]] = bytes([kinds[0]]) * 4096
            continue
        bits = max(4, (len(kinds) - 1).bit_length())
        mask = (1 << bits) - 1
        shifts = [bits * i for i in range(64 // bits)]
        cells = [kinds[v >> s & mask] for v in longs for s in shifts]
        out[section["Y"]] = bytes(cells[:4096])
    return b"".join(out.get(y, bytes(4096)) for y in range(low, high))


class Box:
    """The kinds of the blocks from (x0, low, z0) up to but not in (x1, high, z1): a row of bytes along x for every (y, z)."""

    def __init__(
        self,
        world: Path,
        x0: int,
        z0: int,
        x1: int,
        z1: int,
        low: int,
        high: int,
        dimension: str = "overworld",
    ):
        self.x0, self.z0, self.x1, self.z1, self.low, self.high = (
            x0,
            z0,
            x1,
            z1,
            low,
            high,
        )
        first, last = low >> 4, (high - 1 >> 4) + 1
        cxs, czs = range(x0 >> 4, (x1 - 1 >> 4) + 1), range(z0 >> 4, (z1 - 1 >> 4) + 1)
        jobs = [(world, cx, cz, first, last, dimension) for cz in czs for cx in cxs]
        with ProcessPoolExecutor(6) as pool:
            chunks = list(pool.map(chunk, jobs, chunksize=8))
        self.rows: dict[tuple[int, int], bytes] = {}
        for z in range(z0, z1):
            line = chunks[((z >> 4) - czs[0]) * len(cxs) :][: len(cxs)]
            for y in range(low, high):
                at = ((y - first * 16) * 16 + (z & 15)) * 16
                row = b"".join(c[at : at + 16] for c in line)
                self.rows[y, z] = row[x0 - cxs[0] * 16 :][: x1 - x0]

    def count(self, y: int) -> dict[str, int]:
        rows = [self.rows[y, z] for z in range(self.z0, self.z1)]
        return {name: sum(r.count(k) for r in rows) for k, name in enumerate(KINDS)}

    def counts(self) -> dict[str, int]:
        total = dict.fromkeys(KINDS, 0)
        for y in range(self.low, self.high):
            for name, n in self.count(y).items():
                total[name] += n
        return total

    def higher(self, inset: int = 0) -> dict[tuple[int, int], int]:
        """For every (y, z) how many columns of that row have something at y or over it. ``inset`` leaves out the ends."""
        any_block = bytes(int(k != AIR) for k in range(256))
        width = self.x1 - self.x0 - 2 * inset
        out = {}
        for z in range(self.z0, self.z1):
            covered = 0
            for y in range(self.high - 1, self.low - 1, -1):
                row = self.rows[y, z][inset : inset + width].translate(any_block)
                covered |= int.from_bytes(row, "big")
                out[y, z] = covered.bit_count()
        return out

    def tops(self, *percent: float, inset: int = 0) -> list[int]:
        """How high the highest block of a column is: so many percent of the columns are no higher. ``inset`` leaves out the edge."""
        any_block = bytes(int(k != AIR) for k in range(256))
        width, deep = self.x1 - self.x0 - 2 * inset, self.z1 - self.z0 - 2 * inset
        area = width * deep
        covered = dict.fromkeys(range(self.z0 + inset, self.z1 - inset), 0)
        higher = {}  # columns with something at y or over it
        for y in range(self.high - 1, self.low - 1, -1):
            for z in covered:
                covered[z] |= int.from_bytes(
                    self.rows[y, z][inset : inset + width].translate(any_block), "big"
                )
            higher[y] = sum(c.to_bytes(width, "big").count(1) for c in covered.values())
        out = []
        for p in percent:
            above = area * (100 - p) / 100
            out.append(
                next(
                    (
                        y
                        for y in range(self.high - 1, self.low - 1, -1)
                        if higher[y] > above
                    ),
                    self.low - 1,
                )
            )
        return out
