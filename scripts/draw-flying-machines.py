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


def wipers(length: int, lanes: int) -> dict:
    """A pond one deep, with stone under it and round it, and wipers beside it."""
    out = {"blocks": {}, "carts": [], "then": []}
    wide = lanes * eater.WIDE
    for x in range(1, length + 13):
        for z in range(wide + 2):
            out["blocks"][key(x, 0, z)] = "minecraft:stone"
            if x < 7:
                continue
            pond = x < length + 7 and 0 < z <= wide
            out["blocks"][key(x, 1, z)] = (
                "minecraft:water"
                if pond
                else "minecraft:stone"
                if x < length + 7
                else AIR
            )
    for i in range(lanes):
        for (x, y, z), state in eater.wiper().items():
            out["blocks"][key(2 + x, 1 + y, 4 + z + i * eater.WIDE)] = state
        at = key(1, 2, 4 + i * eater.WIDE)
        out["blocks"][at] = STONE
        out["then"].append([5, at, AIR])
    return out


if __name__ == "__main__":
    MACHINES.mkdir(parents=True, exist_ok=True)
    for name, machine in (("world_eater", eaters(24, 3)), ("wiper", wipers(30, 3))):
        (MACHINES / f"{name}.json").write_text(json.dumps(machine, indent=0) + "\n")
        print(name, len(machine["blocks"]), "blocks")
