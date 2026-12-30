# ruff: noqa: E501
"""Looks for places in the Nether where the world eater has little in its way (docs/REDSTONE.md, "In the Nether").

    MCLAB_INSTANCE=<name> uv run --locked python scripts/nether-site.py X0 Z0 --size 256 --long 48 --wide 50

It has the server make so much of the Nether from X0 Z0 on, and goes by what a player sees there: open space for the deck,
rock and no lava under it. Where the debris lies it does not say.
"""

import argparse
from typing import NamedTuple

from rcon import Rcon
from region_blocks import AIR, FLOWING, LAVA, SOURCE, Box

from mclab.paths import SERVER

STEP = 8
LAYERS = range(8, 25)  # most debris lies here
DECKS = range(40, 91)
UNDER, OVER = (
    24,
    5,
)  # layers that have to be free from under a deck to over it, as dig-perimeter.py makes them
FULL = 0.6  # so much of the debris layers has to be rock
STANDS = bytes(int(k not in (AIR, SOURCE, FLOWING, LAVA)) for k in range(256))
MOLTEN = bytes(int(k == LAVA) for k in range(256))


class Site(NamedTuple):
    x: int
    z: int
    deck: int
    by_hand: int  # blocks that have to go before the first deck flies
    lava: int
    rock: int
    layer: float  # how much of the debris layers is rock


def sums(box, table: bytes) -> dict[tuple[int, int], list[int]]:
    """For every column of ``STEP`` by ``STEP`` blocks, how many of a kind lie in it under each layer."""
    out = {}
    for x in range(0, box.x1 - box.x0 - STEP + 1, STEP):
        for z in range(0, box.z1 - box.z0 - STEP + 1, STEP):
            under = [0]
            for y in range(box.low, box.high):
                rows = (box.rows[y, box.z0 + z + i] for i in range(STEP))
                under.append(
                    under[-1] + sum(sum(r[x : x + STEP].translate(table)) for r in rows)
                )
            out[x // STEP, z // STEP] = under
    return out


def sites(box, long: int, wide: int) -> list[Site]:
    """Places that do not overlap, the best first: the least to dig by hand and the least lava for each block of the
    debris layers, and of those the lowest deck."""
    rock, lava = sums(box, STANDS), sums(box, MOLTEN)
    nx, nz = -(-long // STEP), -(-wide // STEP)
    columns = (box.x1 - box.x0) // STEP, (box.z1 - box.z0) // STEP
    area = nx * nz * STEP * STEP
    found = []
    for cx in range(columns[0] - nx + 1):
        for cz in range(columns[1] - nz + 1):
            cells = [(cx + i, cz + j) for i in range(nx) for j in range(nz)]
            solid, wet = (
                [sum(level) for level in zip(*(kind[c] for c in cells), strict=True)]
                for kind in (rock, lava)
            )

            def between(field: list[int], low: int, high: int) -> int:
                return field[high - box.low] - field[low - box.low]

            layer = between(solid, LAYERS[0], LAYERS[-1] + 1)
            if layer < FULL * area * len(LAYERS):
                continue
            best = min(
                (
                    between(solid, deck - UNDER, min(deck + OVER, box.high))
                    + between(wet, box.low, deck),
                    deck,
                )
                for deck in DECKS
            )
            deck = best[1]
            site = Site(
                box.x0 + cx * STEP,
                box.z0 + cz * STEP,
                deck,
                between(solid, deck - UNDER, min(deck + OVER, box.high)),
                between(wet, box.low, deck),
                between(solid, box.low, deck - UNDER),
                round(layer / area / len(LAYERS), 2),
            )
            found.append((best[0] / layer, deck, site))
    out = []
    for *_, one in sorted(found):
        if all(
            abs(one.x - o.x) >= nx * STEP or abs(one.z - o.z) >= nz * STEP for o in out
        ):
            out.append(one)
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("x", type=int)
    parser.add_argument("z", type=int)
    parser.add_argument("--size", type=int, default=256)
    parser.add_argument("--long", type=int, default=48)
    parser.add_argument("--wide", type=int, default=50)
    a = parser.parse_args()
    if (a.wide - 2) % 6 or a.long < 24:
        parser.error(
            "the hole has to be two blocks wider than a multiple of six, and 24 long"
        )
    rcon = Rcon(within="minecraft:the_nether")
    for x in range(a.x, a.x + a.size, 256):
        for z in range(a.z, a.z + a.size, 256):
            ends = min(x + 255, a.x + a.size - 1), min(z + 255, a.z + a.size - 1)
            print(rcon(f"forceload add {x} {z} {ends[0]} {ends[1]}"), flush=True)
    rcon("save-all flush")
    box = Box(
        SERVER / "world",
        a.x,
        a.z,
        a.x + a.size,
        a.z + a.size,
        5,
        110,
        dimension="the_nether",
    )
    for site in sites(box, a.long, a.wide)[:8]:
        print(site)
        print(
            f"    dig-perimeter.py {site.x} {site.z} {a.long} {a.wide} --nether --deck {site.deck}"
        )


if __name__ == "__main__":
    main()
