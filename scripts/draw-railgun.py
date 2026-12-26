# ruff: noqa: E501
"""Draws the railgun of mcb-core/redstone: writes ``mcb/devices/railgun.json``.

    uv run --locked python scripts/draw-railgun.py

How it works is in docs/REDSTONE.md ("The railgun"). It shoots to the east (+x); the chamber is at 0, 0, 0.
"""

import importlib.util
from pathlib import Path


def _doors():
    path = Path(__file__).with_name("draw-piston-doors.py")
    spec = importlib.util.spec_from_file_location("draw_piston_doors", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


doors = _doors()
WALL, HARD, GLASS, DUST, AIR = (
    doors.WALL,
    doors.HARD,
    doors.GLASS,
    doors.DUST,
    doors.AIR,
)
repeater, piston = doors.repeater, doors.piston
RAIL = "minecraft:waxed_copper_block"
LAMP = "minecraft:redstone_lamp[lit=false]"
CHEST = "minecraft:chest[facing=west,type=single,waterlogged=true]"
ROD = "minecraft:waxed_lightning_rod[facing=up,powered=false,waterlogged=false]"
GLOW = "minecraft:end_rod[facing=up]"
BUTTON = "minecraft:stone_button[face=wall,facing=south,powered=false]"
STAIRS = "minecraft:smooth_quartz_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]"
BUSY = "minecraft:comparator[facing=west,mode=subtract,powered=false]"
TNT = "minecraft:tnt"

LEVELS = 16  # of dispensers that one climb of dust reaches: it is 15 long
FIRST = 4  # the lowest of them: over the barrel
STAGES = 10  # lamps of the countdown, eight game ticks apart
MUZZLE = 9 + 2 * (STAGES - 1) + 1
ROUNDS = 64  # shots that are loaded; one a dispenser
# With no charge under it a slug would go off in the breech: there are fewer of them than of charges.
SLUGS = 48
RANGE_DIAL = 2


def dispenser(facing: str) -> str:
    return f"minecraft:dispenser[facing={facing},triggered=false]"


def turned(at: tuple, quarters: int) -> tuple:
    x, y, z = at
    for _ in range(quarters):
        x, z = -z, x
    return x, y, z


def climb(d, cells: list, on: str = GLASS) -> None:
    """Dust that goes up in one tick, a cell to the side each time; what is under the first is there already."""
    for n, at in enumerate(cells):
        d.put(at, DUST)
        below = (at[0], at[1] - 1, at[2])
        d.cells.setdefault(below, WALL) if n == 0 else d.put(below, on)


def charges(d, base: int, delay: int, holds: dict) -> None:
    """Sixty-four dispensers round the shaft, all fired in one tick by four climbs of dust. Each has its input three blocks out."""
    ways = ["south", "west", "north", "east"]  # of the side at -z, and on round
    runs = ["east", "south", "west", "north"]
    for q in range(4):
        for y in range(base, base + LEVELS):
            at = turned((0, y, -1), q)
            if (
                y == base + 1
            ):  # see late(): nothing would tell this one that its power is gone
                d.put(at, GLASS)
                continue
            d.put(at, dispenser(ways[q]))
            holds[f"charge_{ways[q]}_{y}"] = (at, ROUNDS)
        near, far = turned((-1, 0, -1), q), turned((-2, 0, -1), q)
        d.put((near[0], base, near[2]), WALL)
        d.put((far[0], base, far[2]), repeater(runs[q], delay))
        d.cells.setdefault((far[0], base - 1, far[2]), WALL)
        climb(
            d,
            [
                (
                    (near if n % 2 == 0 else far)[0],
                    base + 1 + n,
                    (near if n % 2 == 0 else far)[2],
                )
                for n in range(LEVELS - 1)
            ],
        )
        late(d, base, q, ["north", "east", "south", "west"][q])


def late(d, base: int, q: int, runs: str) -> None:
    """
    Dust that powers nothing. A dispenser also fires for power two blocks over it, but nothing tells it when that goes out: it would
    take itself for fired and stay silent at the next shot. This dust goes out a tick after all other and tells them all.
    """
    at = turned((-2, base + 2, -2), q)
    d.put(at, repeater(runs, 1))
    d.put((at[0], at[1] - 1, at[2]), WALL)
    cells = [(-2, base + 2), (-1, base + 2)]
    cells += [(-(n % 2), base + 3 + n) for n in range(LEVELS - 5)]
    for x, y in cells:
        d.put(turned((x, y, -3), q), DUST)
        d.put(turned((x, y - 1, -3), q), GLASS)


def square(d) -> None:
    """
    Loads the slug from the side. A block of TNT is 0.98 wide and lies a hundredth to either side of where it was dropped; from one
    block away that is a hundredth of the way, four blocks in four hundred. A piston leaves what it shoves a hundredth ahead of its
    block, which is the very middle of the barrel.
    """
    d.put((1, 1, -1), AIR)
    d.put((1, 1, -2), RAIL)
    d.put((1, 1, -3), piston("south"))
    d.put((1, 1, -4), WALL)
    d.put((1, 2, -4), DUST)
    d.put((1, 2, -1), HARD)
    d.put((1, 2, 0), HARD)
    # dust runs over it, and a piston also hears what would power the cell over it
    d.put((1, 3, -3), GLASS)
    # nine repeaters there and back: seventy-two ticks after the charges' own signal
    for at in [(3, 3, -3), (4, 2, -3), (5, 1, -3), (5, 1, -2)]:
        d.dust(at)
    for x in (6, 8, 10, 12):
        d.put((x, 1, -2), repeater("east", 4))
        d.put((x + 1, 1, -2), LAMP)
    d.line((14, 1, -2), (14, 1, -4))
    for x in (13, 11, 9, 7, 5):
        d.put((x, 1, -4), repeater("west", 4))
        if x > 5:
            d.put((x - 1, 1, -4), LAMP)
    d.line((4, 1, -4), (2, 1, -4))
    d.put(
        (4, 2, -4), WALL
    )  # or the dust would climb back to where the signal came from
    d.box((-1, 0, -5), (15, 0, -2), WALL)


def railgun() -> None:
    d = doors.Drawing()
    holds: dict = {}

    # The chamber: the charges fall on the chest. What goes off there does so in water, and breaks nothing.
    d.put((0, 0, 0), CHEST)
    d.put((1, 0, 0), ROD)  # the slug stands on it: the blast gets past
    slug = (2, 1, -1)
    d.put(slug, dispenser("west"))
    holds["slug"] = (slug, SLUGS)
    for at in [(0, -1, 0), (1, -1, 0), (1, 3, 0)]:
        d.put(at, HARD)
    square(d)
    d.box((-1, 0, -1), (-1, 3, 1), HARD)
    for z in (-1, 1):
        d.box((0, 0, z), (0, 3, z), HARD)
        d.box((1, 0, z), (1, 3, z), HARD)

    # The barrel. The slug runs along its ceiling, which takes the upward part of the push away.
    d.put((2, 2, 0), RAIL)
    d.put((2, 2, -1), RAIL)
    d.line((2, 3, 0), (2, 3, -1))  # the slug's signal, over the barrel to its loader
    for x in range(2, MUZZLE + 1):
        for z in (-1, 0, 1):
            d.put((x, 0, z), RAIL)
        d.cells.setdefault((x, 1, -1), GLASS)
        d.put((x, 1, 1), GLASS)
        d.cells.setdefault((x, 2, 0), RAIL)
        d.cells.setdefault((x, 1, 0), AIR)
        if x > 3 and x % 2 == 0:
            d.put((x, 2, -1), GLOW)
            d.put((x, 2, 1), GLOW)

    # The trigger: nothing comes through while the countdown of the last shot runs.
    button = (-7, 4, 5)
    d.put(button, BUTTON)
    d.put((-7, 4, 4), WALL)
    d.line((-7, 4, 3), (-7, 4, 0))
    d.put(
        (-6, 4, 0), repeater("east", 1)
    )  # the comparator hands on no more than it gets
    d.put((-6, 3, 0), WALL)
    d.put((-5, 4, 0), BUSY)
    d.put((-5, 3, 0), WALL)
    d.line((-4, 4, 0), (-3, 4, 0))

    # The lower ring, three ticks ahead of its charges, as the upper one is three ticks away.
    d.line((-3, 4, 0), (-3, 4, -3), (2, 4, -3))
    d.line((-3, 4, 0), (-3, 4, 3), (3, 4, 3), (3, 4, 1))
    charges(d, FIRST, 3, holds)

    # Up to the second ring, which is one long climb and a repeater on.
    up = (
        FIRST + LEVELS + 1
    )  # a level between: the power of the one must not reach the other's top row
    d.dust((-4, 4, -2))
    climb(d, [(-4 - (y % 2), y, -2) for y in range(5, 14)])
    d.put((-5, 13, -3), repeater("north", 1))
    d.put((-5, 12, -3), WALL)
    d.put((-5, 13, -4), WALL)
    climb(d, [(-5 + (y % 2), y, -4) for y in range(14, up + 1)])
    d.put((-4, up, -3), repeater("south", 1))
    d.put((-4, up - 1, -3), WALL)
    d.line((-4, up, -2), (-3, up, -2))
    d.line((-3, up, -2), (-3, up, -3), (3, up, -3), (3, up, 1))
    d.line((-3, up, -2), (-3, up, 3), (-1, up, 3))
    charges(d, up, 1, holds)
    d.put((0, up + LEVELS, 0), RAIL)
    for q in range(4):
        d.put(turned((0, up - 1, -1), q), GLASS)
    d.box((0, 1, 0), (0, up + LEVELS - 1, 0), AIR)
    d.put((1, 1, 0), AIR)

    # The slug comes later than the charges by the dial: so long it flies before it goes off.
    d.put((4, 4, 3), repeater("east", 2))
    d.put((4, 3, 3), WALL)
    for at in [(5, 4, 3), (5, 3, 4), (5, 2, 5)]:
        d.dust(at)
    dial = (4, 2, 5)
    d.put(dial, repeater("west", RANGE_DIAL))
    d.line((3, 2, 5), (2, 2, 5), (2, 2, 2))
    d.put((2, 2, 1), repeater("north", 1))

    # The countdown, and with it what holds the trigger.
    for at in [(5, 3, 2), (6, 2, 2), (7, 1, 2)]:
        d.dust(at)
    lamps = {}
    for n in range(STAGES):
        d.put((8 + 2 * n, 1, 2), repeater("east", 4))
        d.put((9 + 2 * n, 1, 2), LAMP)
        lamps[f"lamp_{n + 1}"] = (9 + 2 * n, 1, 2)
        for x in (8 + 2 * n, 9 + 2 * n):
            d.put((x, 0, 2), WALL)
    d.put((18, 1, 3), repeater("west", 1))
    d.put((18, 0, 3), WALL)
    d.line((MUZZLE - 1, 1, 3), (19, 1, 3))
    d.line((17, 1, 3), (8, 1, 3))
    d.put((5, 0, 4), repeater("west", 1))
    d.line((8, 0, 4), (6, 0, 4))
    d.line((4, 0, 4), (-5, 0, 4))
    for at in [(-5, 1, 3), (-5, 2, 4), (-5, 3, 3), (-5, 4, 2)]:
        d.put(at, DUST)
        d.put((at[0], at[1] - 1, at[2]), GLASS)
    d.put((-5, 4, 1), repeater("north", 1))
    d.put((-5, 3, 1), WALL)

    # Where one stands to fire it, and the floor.
    d.box((-4, 1, 4), (7, 1, 4), WALL)
    d.box((-8, 0, 5), (7, 1, 7), WALL)
    for z in (5, 6, 7):
        d.put((-9, 1, z), STAIRS)
        d.put((-9, 0, z), WALL)
        d.put((-10, 0, z), STAIRS)
        d.put((-9, -1, z), WALL)
        d.put((-10, -1, z), WALL)
        d.put((-11, -1, z), STAIRS)
    d.box((-8, -1, -4), (8, -1, 7), WALL)
    d.box((9, -1, -1), (MUZZLE, -1, 3), WALL)
    d.box((-1, -1, -5), (15, -1, -2), WALL)

    parts = {
        "button": button,
        "chamber": (0, 0, 0),
        "rest": (1, 0, 0),
        "breech": (1, 1, 0),
        "dial": dial,
        "muzzle": (MUZZLE, 1, 0),
        **lamps,
        **{name: at for name, (at, _) in holds.items()},
    }
    whole = [
        {"part": "chamber", "stays": "minecraft:chest"},
        {"part": "rest", "stays": "minecraft:waxed_lightning_rod"},
    ]
    last = f"lamp_{STAGES}"
    d.save(
        "railgun",
        parts,
        title="Railgun",
        about="A cannon for one block of TNT. The button drops 120 more through a shaft onto a chest full of water; there they go off in one tick, four seconds later, and break nothing. The slug stands beside them and takes the whole push: some 98 blocks a tick, 1,960 metres a second. It runs along the ceiling of the barrel, which makes it fly level. A piston puts it into the very middle of the barrel before. The lamps count down to the shot, and while they run the button does nothing. The dial, a repeater on the deck, says how long the slug flies before it goes off.",
        holds={
            name: [{"item": TNT, "count": count}] for name, (_, count) in holds.items()
        },
        controls={"switches": ["button"], "input": "slug", "words": {"fire": "on"}},
        trial=[
            {
                "say": "untouched, it does nothing",
                "ticks": 40,
                "expect": [{"part": last, "shows": "lit", "stays": "false"}, *whole],
            },
            {
                "say": "a press, the lamps count down, and it fires and stands",
                "use": "button",
                "ticks": 160,
                "expect": [
                    {"part": "slug", "shows": "triggered", "turns": [2, 2]},
                    {"part": last, "shows": "lit", "turns": [2, 2]},
                    *whole,
                ],
            },
        ],
    )


if __name__ == "__main__":
    railgun()
