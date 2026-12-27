# ruff: noqa: E501
"""Writes the flying machines of ``world-eater.py`` down for their GameTests (``FlyingMachines`` in mcb-lab).

uv run --locked python scripts/draw-flying-machines.py
"""

import importlib.util
import json
from pathlib import Path

from mclab.paths import ROOT

MACHINES = ROOT / "mcb-lab/src/gametest/resources/flying"
AIR, STONE = "minecraft:air", "minecraft:smooth_stone"

spec = importlib.util.spec_from_file_location(
    "world_eater", Path(__file__).with_name("world-eater.py")
)
eater = importlib.util.module_from_spec(spec)
spec.loader.exec_module(eater)


def key(*at: int) -> str:
    return ",".join(map(str, at))


def eaters(length: int, lanes: int) -> dict:
    """Some lanes side by side; the stone in front of each goes in tick 5, and its place is closed after that."""
    blocks, carts, first = eater.lane(length)
    out = {"blocks": {}, "carts": [], "then": []}
    for i in range(lanes):
        ox, oy, oz = 6, 4, 3 + i * eater.PITCH
        for (x, y, z), state in blocks.items():
            at = key(ox + x, oy + y, oz + z)
            if (x, y, z) == first:
                out["blocks"][at] = STONE
                out["then"] += [[5, at, AIR], [25, at, state]]
            else:
                out["blocks"][at] = state
        out["carts"] += [key(ox + x, oy + y, oz + z) for x, y, z in carts]
    return out


def wipers(length: int, wide: int) -> dict:
    """A pond two deep in stone, and wipers beside it that take its upper layer."""
    out = {"blocks": {}, "carts": [], "then": []}
    for x in range(1, length + 13):
        for z in range(wide + 2):
            out["blocks"][key(x, 0, z)] = "minecraft:stone"
            if not 7 <= x < length + 7:
                continue
            for y in (1, 2):
                pond = x > 7 and 0 < z <= wide and (y == 2 or x < length + 6)
                out["blocks"][key(x, y, z)] = (
                    "minecraft:water" if pond else "minecraft:stone"
                )
    for z in range(1, wide + 1):
        out["blocks"][key(7, 2, z)] = AIR  # the wipers come in here
    for first, rows in eater.shares(wide):
        middle = first + (rows + 1) // 2
        for (x, y, z), state in eater.wiper(rows).items():
            out["blocks"][key(2 + x, 2 + y, middle + z)] = state
        at = key(1, 3, middle)
        out["blocks"][at] = STONE
        out["then"].append([5, at, AIR])
    return out


def waders(length: int, wide: int) -> dict:
    """A pond with stone all round it and an uneven bank: the engines start on the bank, and only the bars in the water.

    A spring right behind a bar has a block in it, and the ground under the one slime block over the bank is dug away.
    """
    out = {"blocks": {}, "carts": [], "then": []}
    for x in range(length + 2):
        for z in range(wide + 2):
            out["blocks"][key(x, 0, z)] = "minecraft:stone"
            bank = 4 - z % 3  # some rows of water reach further west than others
            for y in (1, 2):
                pond = bank < x <= length and 0 < z <= wide
                out["blocks"][key(x, y, z)] = (
                    "minecraft:water" if pond else "minecraft:stone"
                )
    for n, (first, rows) in enumerate(eater.shares(wide)):
        sticky = (eater.SLIME, eater.HONEY)[n % 2]
        middle = first + (rows + 1) // 2
        for z in range(first + 1, first + rows + 1):
            behind = key(5 if z <= middle else 4, 2, z)
            if out["blocks"][behind] == "minecraft:water":
                out["blocks"][behind] = eater.FIRM
        if out["blocks"][key(4, 2, middle + 1)] == "minecraft:stone":
            out["blocks"][key(4, 2, middle + 1)] = AIR
        for (x, y, z), state in eater.wiper(rows, sticky).items():
            out["blocks"][key(4 + x, 2 + y, middle + z)] = state
        out["blocks"][key(3, 3, middle + 1)] = eater.FIRM
        at = key(3, 3, middle)
        out["blocks"][at] = STONE
        out["then"].append([5, at, AIR])
    return out


def startled(wide: int) -> dict:
    """A wiper in the open, with water that comes and goes in front of it before it is started."""
    x, y, z = 24, 2, wide
    out = {"blocks": {}, "carts": [], "then": []}
    for (dx, dy, dz), state in eater.wiper(wide).items():
        out["blocks"][key(x + 1 + dx, y + dy, z + dz)] = state
    out["blocks"][key(x, y + 1, z)] = STONE
    out["blocks"][key(x, y + 1, z + 1)] = eater.FIRM
    ahead = key(x + 5, y + 1, z + 1)
    out["then"] = [
        [5, ahead, "minecraft:water[level=3]"],
        [8, ahead, AIR],
        [60, key(x, y + 1, z), AIR],
    ]
    return out


def passing(wide: int) -> dict:
    """Two wipers side by side: one of honey that is stopped soon, and one of slime that has to get past it."""
    out = {"blocks": {}, "carts": [], "then": []}
    kinds = ((eater.SLIME, 3, 45), (eater.HONEY, 10, 20))
    for n, (sticky, x, stop) in enumerate(kinds):
        z = 1 + n * wide + (wide + 1) // 2 - 1
        for (dx, dy, dz), state in eater.wiper(wide, sticky).items():
            out["blocks"][key(x + 1 + dx, 2 + dy, z + dz)] = state
        out["blocks"][key(x, 3, z)] = STONE
        for at in ((x, 3, z + 1), (stop, 3, z), (stop, 3, z + 1)):
            out["blocks"][key(*at)] = eater.FIRM
        out["then"].append([5, key(x, 3, z), AIR])
    return out


if __name__ == "__main__":
    MACHINES.mkdir(parents=True, exist_ok=True)
    whole, bare = eaters(24, 3), eaters(24, 3)
    bare["blocks"] = {k: v for k, v in bare["blocks"].items() if v != "minecraft:tnt"}
    machines = {
        "world_eater": whole,
        "without_tnt": bare,
        "wiper": wipers(30, 25),
        "wader": waders(36, 25),
        "startled": startled(8),
        "passing": passing(8),
    }
    for name, machine in machines.items():
        (MACHINES / f"{name}.json").write_text(json.dumps(machine, indent=0) + "\n")
        print(name, len(machine["blocks"]), "blocks")
