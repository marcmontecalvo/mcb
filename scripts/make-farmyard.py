"""Writes tests/fixtures/schematics/farmyard.build.json: a build with animals (#110).

A row of fenced pens on grass, a glass house with a door and bees over flowers
and a pool of squid: what `mclab schematic convert` gives for a schematic with
animals in it, small enough to build live in a minute or two.
"""

import json
from pathlib import Path

from mclab import schematic
from mclab.schematic import AIR, Schematic

OUT = Path("tests/fixtures/schematics/farmyard.build.json")
SIZE = (21, 7, 17)
GRASS = "minecraft:grass_block[snowy=false]"
GATE = "minecraft:oak_fence_gate[facing=north,in_wall=false,open=false,powered=false]"
WATER = "minecraft:water[level=0]"
DOOR = "minecraft:oak_door[facing=north,half={},hinge=left,open=false,powered=false]"
STONE, GLASS = "minecraft:stone_bricks", "minecraft:glass"
# north-west corner of each pen (6 by 7, 4 by 5 inside), and who lives in it:
# (kind, x and z in the pen, item)
PENS = [
    ((0, 1), [("cow", 1, 2, None), ("cow", 3, 4, None), ("cow", 2, 3, None)]),
    (
        (5, 1),
        [
            ("sheep", 1, 2, "white_dye"),
            ("sheep", 3, 4, "white_dye"),
            ("sheep", 2, 5, "red_dye"),
        ],
    ),
    (
        (10, 1),
        [("chicken", 1, 2, None), ("chicken", 3, 2, None), ("chicken", 2, 5, None)],
    ),
    ((0, 9), [("wolf", 2, 3, "bone"), ("horse", 2, 5, None)]),
    ((5, 9), [("snow_golem", 2, 2, None), ("iron_golem", 2, 4, None)]),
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
        (x0 + x, z0 + z)
        for (x0, z0), _ in PENS
        for x in range(6)
        for z in range(7)
        if x in (0, 5) or z in (0, 6)
    }
    for x, z in rails:
        grid[x, 1, z] = fence(x, z, rails)
    for (x0, z0), _ in PENS:
        if z0 == 1 or x0 == 5:
            grid[x0 + 2, 1, z0] = GATE
    # a horse fits neither through one gate nor into the lane between the pens
    grid[2, 1, 15] = grid[3, 1, 15] = GATE
    # the bees' house: 3 x 5 inside, 3 high
    for x in range(12, 17):
        for z in range(9, 16):
            for y in range(1, 5):
                edge = x in (12, 16) or z in (9, 15) or y == 4
                grid[x, y, z] = GLASS if edge else AIR
    for y, half in ((1, "lower"), (2, "upper")):
        grid[14, y, 9] = DOOR.format(half)
    grid[14, 1, 11] = "minecraft:dandelion"
    grid[13, 1, 13] = "minecraft:cornflower"
    # the pool: 2 x 5 of water, 2 deep, in a basin on the ground
    for x in range(17, 21):
        for z in range(1, 8):
            for y in range(1, 4):
                edge = x in (17, 20) or z in (1, 7) or y == 1
                grid[x, y, z] = STONE if edge else WATER
            grid[x, 0, z] = "minecraft:dirt"  # grass does not last under stone
    animals = [
        (kind, x0 + x, 1, z0 + z, item)
        for (x0, z0), them in PENS
        for kind, x, z, item in them
    ]
    animals += [("bee", 14, 3, 11, None), ("bee", 15, 2, 12, None)]
    animals += [("squid", 18, 2, 3, None), ("squid", 19, 3, 5, None)]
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
