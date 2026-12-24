"""A small build file with one of every kind of block of big ones, each with what is round it.

Usage: sample_board.py OUT BUILD [BUILD ...]
One place of every kind of block is cut out of the plan with what holds it (3 by 3 by 3) and
set on a floor, so a live run of some minutes shows what a real server makes of states
that the simulator takes as they are drawn. Blocks only: no contents, no open water.
"""

import argparse
import base64
import gzip
import itertools
import json
import math
import re
import struct
from pathlib import Path

GAP = 2  # air between two pieces, so that nothing on one touches the next
PIECE = 3
AIR = "minecraft:air"
VOID = "minecraft:structure_void"
FLOOR = "minecraft:smooth_stone"
# Looks that a proven builder makes the same way for every colour or wood: one of each is enough.
ALIKE = re.compile(
    r"^minecraft:.*?_(stairs|slab|fence|fence_gate|wall|stained_glass|stained_glass_pane|"
    r"concrete|concrete_powder|terracotta|wool|carpet|planks|log|wood|leaves|trapdoor|"
    r"door|button|bed|banner|wall_banner|wall_sign|shulker_box|pressure_plate|candle|"
    r"froglight)(?=\[|$)"
)

# Hangs or stands on something: beside another sample it may have lost that.
FRAIL = re.compile(
    r"torch|button|lever|sign|banner|ladder|vine|wire|repeater|comparator|rail|carpet|"
    r"door|_bed|lantern|chain|candle|plate|tripwire|skull|head|coral|plant|flower|grass$|"
    r"sapling|bamboo|cactus|cane|wart|kelp|lichen|snow$|portal|fire$|dripstone|sand$|"
    r"gravel|powder$|chorus|bell|pickle|cake|pot|fern|bush|rod|fungus|roots|cocoa|"
    r"dandelion|tulip|poppy|orchid|allium|bluet|daisy|azalea|chest|piston|"
    r"fence_gate|scaffolding|observer|moss_|petals|mushroom"
)
OPEN = re.compile(r"^minecraft:(water|lava|bubble_column|kelp|seagrass|tall_seagrass)")


SIDES = {
    "north": (0, 0, -1),
    "south": (0, 0, 1),
    "west": (-1, 0, 0),
    "east": (1, 0, 0),
    "up": (0, 1, 0),
    "down": (0, -1, 0),
}
ROUND = ["north", "east", "south", "west"]


def partner(state: str) -> tuple[int, int, int] | None:
    """Where the rest of a door, bed, tall plant, double chest or piston is."""
    props = dict(p.split("=") for p in re.findall(r"\w+=\w+", state))
    half, facing = props.get("half"), props.get("facing")
    if half in ("lower", "upper"):
        return SIDES["up" if half == "lower" else "down"]
    if "_bed[" in state and facing:
        step = SIDES[facing]
        return step if props["part"] == "foot" else tuple(-v for v in step)
    if props.get("type") in ("left", "right") and facing:
        turn = 1 if props["type"] == "left" else -1
        return SIDES[ROUND[(ROUND.index(facing) + turn) % 4]]
    if "piston_head[" in state:
        return tuple(-v for v in SIDES[facing])
    return SIDES[facing] if props.get("extended") == "true" else None


def name(state: str) -> str:
    return state.split("[")[0].removeprefix("minecraft:")


def kind(state: str) -> str:
    return ALIKE.sub(lambda m: f"*_{m.group(1)}", state)


def unpack(build: dict) -> list[int]:
    raw = gzip.decompress(base64.b64decode(build["blocks"]))
    x, y, z = build["size"]
    count = x * y * z
    return list(struct.unpack(f"<{count}H", raw) if len(raw) == 2 * count else raw)


def pieces(build: dict, seen: set[str]) -> list[dict]:
    """The cells {(dx, dy, dz): state} of the first place of each new kind."""
    sx, sy, sz = build["size"]
    palette, cells = build["palette"], unpack(build)
    out = []
    for index, value in enumerate(cells):
        state = palette[value]
        if state in (AIR, VOID) or OPEN.match(state) or kind(state) in seen:
            continue
        seen.add(kind(state))
        y, rest = divmod(index, sx * sz)
        z, x = divmod(rest, sx)
        cut = {(1, 1, 1): state}
        for dy, dz, dx in itertools.product((-1, 0, 1), repeat=3):
            inside = 0 <= x + dx < sx and 0 <= y + dy < sy and 0 <= z + dz < sz
            if not inside or not (dx or dy or dz):
                continue
            near = palette[cells[(y + dy) * sx * sz + (z + dz) * sx + x + dx]]
            if near in (AIR, VOID) or OPEN.match(near):
                continue
            if (dx, dy, dz) == partner(state) or not FRAIL.search(name(near)):
                cut[dx + 1, dy + 1, dz + 1] = near
        out.append(cut)
    return out


def board(builds: list[dict]) -> dict:
    seen: set[str] = set()
    cuts = [cut for build in builds for cut in pieces(build, seen)]
    side = math.ceil(len(cuts) ** 0.5)
    step = PIECE + GAP
    size = [side * step, PIECE + 2, math.ceil(len(cuts) / side) * step]
    layer = size[0] * size[2]
    palette = [AIR, FLOOR]
    cells = [1] * layer + [0] * layer * (size[1] - 1)
    for n, cut in enumerate(cuts):
        row, column = divmod(n, side)
        for (dx, dy, dz), state in cut.items():
            if state not in palette:
                palette.append(state)
            at = (row * step + dz) * size[0] + column * step + dx
            cells[(dy + 1) * layer + at] = palette.index(state)
    blocks = gzip.compress(struct.pack(f"<{len(cells)}H", *cells), mtime=0)
    return {
        "schema": 2,
        "name": "Sample board",
        "source": ", ".join(build["name"] for build in builds),
        "data_version": max(build["data_version"] for build in builds),
        "size": size,
        "palette": palette,
        "blocks": base64.b64encode(blocks).decode(),
        "materials": {},
        "flags": [],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument("builds", type=Path, nargs="+")
    args = parser.parse_args()
    made = board([json.loads(p.read_text(encoding="utf-8")) for p in args.builds])
    args.out.write_text(json.dumps(made), encoding="utf-8")
    print(f"{len(made['palette'])} states on {made['size']} -> {args.out}")


if __name__ == "__main__":
    main()
