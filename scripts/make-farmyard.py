"""Writes tests/fixtures/schematics/farmyard.build.json: small pens for every way an animal comes to a build (#110).

A row of fenced pens on grass, a glass house with bees over flowers and a pool of squid:
what `mclab schematic convert` gives for a schematic with animals in it, small enough to
build live in a minute or two.
"""

import json
from pathlib import Path

from mclab import schematic
from mclab.schematic import AIR, Schematic

OUT = Path("tests/fixtures/schematics/farmyard.build.json")
SIZE = (33, 7, 9)
GRASS = "minecraft:grass_block[snowy=false]"
GATE = "minecraft:oak_fence_gate[facing=north,in_wall=false,open=false,powered=false]"
WATER, STONE, GLASS = (
    "minecraft:water[level=0]",
    "minecraft:stone_bricks",
    "minecraft:glass",
)
# west edge of each pen, and who lives in it: (type, x and z in the pen, item)
PENS = [
    (0, [("cow", 1, 2, None), ("cow", 3, 4, None), ("cow", 2, 3, None)]),
    (
        5,
        [
            ("sheep", 1, 2, "white_dye"),
            ("sheep", 3, 4, "white_dye"),
            ("sheep", 2, 5, "red_dye"),
        ],
    ),
    (10, [("chicken", 1, 2, None), ("chicken", 3, 2, None), ("chicken", 2, 5, None)]),
    (15, [("wolf", 2, 3, "bone"), ("horse", 2, 5, None)]),
    (20, [("snow_golem", 2, 2, None), ("iron_golem", 2, 5, None)]),
]


def fence(x: int, z: int, wide: set) -> str:
    sides = {"east": (1, 0), "north": (0, -1), "south": (0, 1), "west": (-1, 0)}
    joined = {
        side: str((x + dx, z + dz) in wide).lower() for side, (dx, dz) in sides.items()
    }
    props = {**joined, "waterlogged": "false"}
    return (
        "minecraft:oak_fence["
        + ",".join(f"{k}={props[k]}" for k in sorted(props))
        + "]"
    )


def farmyard() -> Schematic:
    sx, sy, sz = SIZE
    grid = {(x, 0, z): GRASS for x in range(sx) for z in range(sz)}
    rails = {
        (x, z)
        for x in range(25)
        for z in range(1, 8)
        if x % 5 == 0 or x == 24 or z in (1, 7)
    }
    for x, z in rails:
        grid[x, 1, z] = fence(x, z, rails)
    for west, _ in PENS:
        grid[west + 2, 1, 1] = GATE
    # the bees' house: 2 x 5 inside, 3 high
    for x in range(25, 29):
        for z in range(1, 8):
            for y in range(1, 5):
                edge = x == 28 or x == 25 or z in (1, 7) or y == 4
                grid[x, y, z] = GLASS if edge else AIR
    grid[26, 1, 3] = "minecraft:dandelion"
    grid[27, 1, 5] = "minecraft:cornflower"
    # the pool: 2 x 5 of water, 2 deep, in a basin on the ground
    for x in range(29, 33):
        for z in range(1, 8):
            for y in range(1, 4):
                edge = x in (29, 32) or z in (1, 7) or y == 1
                grid[x, y, z] = STONE if edge else WATER
    animals = [
        (kind, west + x, 1, z, item)
        for west, them in PENS
        for kind, x, z, item in them
    ]
    animals += [("bee", 26, 3, 3, None), ("bee", 27, 2, 4, None)]
    animals += [("squid", 30, 2, 3, None), ("squid", 31, 3, 5, None)]
    palette, cells = [AIR], [0] * (sx * sy * sz)
    for (x, y, z), state in sorted(grid.items()):
        if state not in palette:
            palette.append(state)
        cells[(y * sz + z) * sx + x] = palette.index(state)
    entities = tuple(
        {
            "type": f"minecraft:{kind}",
            "cell": (y * sz + z) * sx + x,
            "alive": True,
            **({"item": f"minecraft:{item}"} if item else {}),
        }
        for kind, x, y, z, item in animals
    )
    return Schematic(
        name="Farmyard",
        source="scripts/make-farmyard.py",
        data_version=4325,
        size=SIZE,
        palette=tuple(palette),
        cells=tuple(cells),
        data={},
        entities=entities,
    )


if __name__ == "__main__":
    OUT.write_text(json.dumps(schematic.to_build_json(farmyard())), encoding="utf-8")
    print(f"wrote {OUT}")
