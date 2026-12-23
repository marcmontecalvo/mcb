"""Trees in a schematic that the game would grow by itself.

A survival build grows these from a sapling with bone meal instead of copying them leaf
by leaf: the same kind of tree in the same place, not the same leaves. Trees somebody
shaped by hand (branches, two trunks, a lantern in the crown) are not found here and are
built as they are drawn.
"""

from collections.abc import Callable

At = Callable[[int, int, int], str | None]  # a cell's block id, None outside

# kind -> the trunk heights the game gives it when it is grown from one sapling
HEIGHTS = {"oak": (4, 6), "birch": (5, 7), "jungle": (4, 12)}
CROWN = 2  # leaves reach this far from the trunk
CROWN_DEPTH = 3  # and start this far below its top
FEWEST_LEAVES = 12
SOIL = frozenset(
    f"minecraft:{n}"
    for n in (
        "dirt",
        "grass_block",
        "podzol",
        "coarse_dirt",
        "rooted_dirt",
        "moss_block",
    )
)
# what gives way to a growing tree, besides leaves
_GIVES_WAY = frozenset(
    f"minecraft:{n}"
    for n in (
        "air",
        "cave_air",
        "void_air",
        "vine",
        "short_grass",
        "tall_grass",
        "fern",
        "large_fern",
        "dead_bush",
        "glow_lichen",
    )
)


def _around(reach: int):
    span = range(-reach, reach + 1)
    return [(dx, dz) for dx in span for dz in span if (dx, dz) != (0, 0)]


def _trunk(at: At, x: int, y: int, z: int, log: str) -> int:
    """The height of the bare trunk that starts here; 0 when it is none."""
    if at(x, y - 1, z) not in SOIL:
        return 0
    height = 0
    while at(x, y + height, z) == log:
        height += 1
    return height


def _has_room(at: At, x: int, y: int, z: int, height: int) -> bool:
    """The game wants the ring round the trunk free from its second block to one above
    the top; whatever stands there is part of the build or of another trunk."""
    for up in range(1, height + 1):
        for dx, dz in [*_around(1), *([(0, 0)] if up == height else [])]:
            there = at(x + dx, y + up, z + dz)
            if there is None:
                continue  # past the schematic's edge: nothing of the build
            if there not in _GIVES_WAY and not there.endswith("_leaves"):
                return False
    return True


def find_trees(size: tuple[int, int, int], at: At, starts) -> list[dict]:
    """The trees whose trunk begins at one of ``starts`` (x, y, z): ``cell`` is the
    lowest log, ``kind`` its wood, ``cells`` its other logs and its leaves, all as cell
    indexes (``(y * size_z + z) * size_x + x``)."""
    sx, _, sz = size
    taken: set[int] = set()
    out = []
    for x, y, z in starts:
        name = at(x, y, z) or ""
        kind = name.removeprefix("minecraft:").removesuffix("_log")
        if kind not in HEIGHTS or name != f"minecraft:{kind}_log":
            continue
        height = _trunk(at, x, y, z, name)
        low, high = HEIGHTS[kind]
        if not low <= height <= high or not _has_room(at, x, y, z, height):
            continue
        leaves = [
            (x + dx, y + up, z + dz)
            for up in range(height - CROWN_DEPTH, height + 1)
            for dx, dz in [*_around(CROWN), (0, 0)]
            if at(x + dx, y + up, z + dz) == f"minecraft:{kind}_leaves"
        ]
        if len(leaves) < FEWEST_LEAVES:
            continue
        cells = [(x, y + up, z) for up in range(1, height)] + leaves
        mine = {(cy * sz + cz) * sx + cx for cx, cy, cz in cells} - taken
        taken |= mine
        out.append({"cell": (y * sz + z) * sx + x, "kind": kind, "cells": sorted(mine)})
    return out
