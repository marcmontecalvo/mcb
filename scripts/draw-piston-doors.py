# ruff: noqa: E501
"""Draws the big piston doors of mcb-core/redstone: writes their files in ``mcb/devices``.

    uv run --locked python scripts/draw-piston-doors.py [three ...]

Every door is put together from the same parts, so the drawings are made here and not by hand. How they work is in
docs/REDSTONE.md ("Piston doors").
"""

import json
import sys

from mclab.paths import ROOT

DEVICES = ROOT / "mcb-core/redstone/src/main/resources/mcb/devices"
SLIME, HONEY = "minecraft:slime_block", "minecraft:honey_block"
WALL, HARD, GLASS = "minecraft:smooth_stone", "minecraft:obsidian", "minecraft:glass"
DUST = "minecraft:redstone_wire"
DOOR = "minecraft:polished_andesite"
AIR = "minecraft:air"


def piston(facing: str) -> str:
    return f"minecraft:sticky_piston[extended=false,facing={facing}]"


def repeater(runs: str, delay: int) -> str:
    """The game names the side its input is on."""
    back = {"east": "west", "west": "east", "north": "south", "south": "north"}[runs]
    return f"minecraft:repeater[delay={delay},facing={back},locked=false,powered=false]"


class Drawing:
    def __init__(self):
        self.cells: dict[tuple, str] = {}

    def put(self, at: tuple, state: str) -> None:
        there = self.cells.get(at)
        if there not in (None, AIR, state):
            raise ValueError(f"{at}: {there} is there, not {state}")
        self.cells[at] = state

    def line(self, *corners: tuple) -> None:
        """Dust from corner to corner, on glass unless something is there."""
        for a, b in zip(corners, corners[1:], strict=False):
            step = tuple((q > p) - (q < p) for p, q in zip(a, b, strict=True))
            if sum(map(abs, step)) != 1:
                raise ValueError(f"no straight line {a} {b}")
            at = a
            while True:
                self.dust(at)
                if at == b:
                    break
                at = tuple(p + d for p, d in zip(at, step, strict=True))

    def dust(self, at: tuple) -> None:
        self.put(at, DUST)
        self.cells.setdefault((at[0], at[1] - 1, at[2]), WALL)

    def ladder(self, near: tuple, far: tuple, low: int, high: int) -> None:
        """Dust that climbs in one tick, and never down: at ``near`` (x, z) at the heights low, low + 2, ..., at ``far`` between."""
        for y in range(low, high + 1):
            x, z = near if (y - low) % 2 == 0 else far
            self.put((x, y, z), DUST)
            self.put((x, y - 1, z), GLASS)

    def box(self, low: tuple, high: tuple, state: str) -> None:
        """Fills what is still open."""
        for x in range(low[0], high[0] + 1):
            for y in range(low[1], high[1] + 1):
                for z in range(low[2], high[2] + 1):
                    self.cells.setdefault((x, y, z), state)

    def save(self, name: str, parts: dict, **fields) -> None:
        low = [min(c[i] for c in self.cells) for i in range(3)]
        high = [max(c[i] for c in self.cells) for i in range(3)]
        marks = {
            AIR: ".",
            WALL: "#",
            HARD: "O",
            GLASS: "g",
            DUST: "*",
            DOOR: "@",
            SLIME: "~",
            HONEY: "%",
        }
        free = iter("abcdefhijklmnopqrstuvwxyzABCDEFGHIJKLMNPQRSTUVWXYZ0123456789")
        for state in sorted(set(self.cells.values()) - set(marks)):
            marks[state] = next(free)
        layers = [
            [
                "".join(
                    marks[self.cells[x, y, z]] if (x, y, z) in self.cells else " "
                    for x in range(low[0], high[0] + 1)
                )
                for z in range(low[2], high[2] + 1)
            ]
            for y in range(low[1], high[1] + 1)
        ]
        used = {m for layer in layers for row in layer for m in row}
        key = {m: s for s, m in marks.items() if m in used and m != "."}
        parts = {
            n: [p - q for p, q in zip(c, low, strict=True)] for n, c in parts.items()
        }
        drawing = {
            "title": fields.pop("title"),
            "about": fields.pop("about"),
            "key": key,
            "layers": layers,
            "parts": parts,
            **fields,
        }
        (DEVICES / f"{name}.json").write_text(dumps(drawing), "utf-8")
        print(
            name,
            [b - a + 1 for a, b in zip(low, high, strict=True)],
            len([s for s in self.cells.values() if s != AIR]),
            "blocks",
        )


def dumps(drawing: dict) -> str:
    """One layer, part or step to a line."""

    def lines(value, brackets):
        rows = (
            [f"    {json.dumps(k)}: {json.dumps(v)}" for k, v in value.items()]
            if isinstance(value, dict)
            else [f"    {json.dumps(v)}" for v in value]
        )
        return brackets[0] + "\n" + ",\n".join(rows) + "\n  " + brackets[1]

    out = []
    for name, value in drawing.items():
        if name in ("key", "parts"):
            text = lines(value, "{}")
        elif name in ("layers", "trial"):
            text = lines(value, "[]")
        else:
            text = json.dumps(value)
        out.append(f"  {json.dumps(name)}: {text}")
    return "{\n" + ",\n".join(out) + "\n}\n"


def shows(cells: dict, shut: bool) -> list:
    return [
        {"part": name, "stays": state if shut else AIR}
        for name, (_, state) in cells.items()
    ]


def trial(cells: dict, settle: int) -> list:
    """``cells``: by its name, each cell of the doorway and what stands in it when it is shut."""
    return [
        {"say": "off, it stands open", "ticks": 40, "expect": shows(cells, False)},
        {
            "say": "on, it shuts",
            "use": "switch",
            "settle": settle,
            "ticks": settle + 40,
            "expect": shows(cells, True),
        },
        {
            "say": "off again, it opens",
            "use": "switch",
            "settle": settle,
            "ticks": settle + 40,
            "expect": shows(cells, False),
        },
    ]


class Mirrored:
    """The same drawing with left and right changed over: ``x`` becomes ``about - x``."""

    def __init__(self, drawing: Drawing, about: int):
        self.drawing, self.about = drawing, about

    def turn(self, at: tuple) -> tuple:
        return self.about - at[0], *at[1:]

    def put(self, at: tuple, state: str) -> None:
        swap = {"facing=east": "facing=west", "facing=west": "facing=east"}
        self.drawing.put(
            self.turn(at),
            next((state.replace(a, b) for a, b in swap.items() if a in state), state),
        )

    def dust(self, at: tuple) -> None:
        self.drawing.dust(self.turn(at))

    def line(self, *corners: tuple) -> None:
        self.drawing.line(*map(self.turn, corners))

    def ladder(self, near: tuple, far: tuple, low: int, high: int) -> None:
        self.drawing.ladder(self.turn(near), self.turn(far), low, high)


def two_columns(d, n: int) -> None:
    """Fills the columns 1 and 2 of a doorway ``n`` high from the left. Takes its power from the dust at (-1, -1, -2)."""
    for y in range(1, n + 1):
        grip, lead = (HONEY, SLIME) if y % 2 else (SLIME, HONEY)
        d.put((-3, y, 1), piston("east"))
        for x in (-2, -1, 0):
            d.put((x, y, 1), grip)
        d.put((-2, y, 0), piston("east"))
        d.put((-1, y, 0), lead)
        d.put((0, y, 0), DOOR)
        d.put((-1, y, -1), HARD)
        d.put((0, y, -1), HARD)
    for y in (0, n + 1):  # nothing sticks to it
        for x in range(-2, 2):
            for z in (0, 1):
                d.put((x, y, z), HARD)
    # the inner pistons, then the outer ones, which go back two repeater ticks later; where the dust is a row lower or higher,
    # a piston has power from what would power the cell over it
    if n % 2 == 0:
        d.put((-1, n + 1, -1), HARD)
    d.ladder((-1, -2), (-1, -3), -1, n + 1 - n % 2)
    d.ladder((-4, 1), (-5, 1), -1, n + 1 - n % 2)
    d.line((-7, -1, -2), (-2, -1, -2))
    d.line((-4, -1, -1), (-4, -1, 0))
    d.dust((-7, -1, -1))
    d.dust((-7, 0, 0))
    d.dust((-7, 0, 1))
    d.put((-6, 0, 1), repeater("east", 2))
    d.put((-6, -1, 1), WALL)


def switch(d: Drawing, x: int = 0) -> tuple:
    """The lever left of the doorway; the dust under it goes to (x, -1, -2)."""
    lever = (x, 1, -3)
    d.put(lever, "minecraft:lever[face=floor,facing=north,powered=false]")
    d.put((x, 0, -3), WALL)
    d.dust((x, -1, -3))
    return lever


def side(n: int, *columns: int) -> dict:
    """What stands in these columns when it is shut."""
    lead = {y: SLIME if y % 2 else HONEY for y in range(1, n + 1)}
    return {
        f"door_{x}_{y}": (
            (x, y, 0),
            lead[y] if x in (1, n) and n > 3 or x == 1 else DOOR,
        )
        for y in lead
        for x in columns
    }


def save(d: Drawing, name: str, lever: tuple, cells: dict, settle: int, **said) -> None:
    d.save(
        name,
        {"switch": lever, **{k: c for k, (c, _) in cells.items()}},
        **said,
        controls={"switches": ["switch"], "words": {"open": "off", "shut": "on"}},
        trial=trial(cells, settle),
    )


def three() -> None:
    """Doorway x 1-3, y 1-3, z 0. From the left two columns, two strokes; from the right one."""
    d, n = Drawing(), 3
    two_columns(d, n)
    for y in range(1, n + 1):
        d.put((4, y, 0), DOOR)
        d.put((5, y, 0), piston("west"))
    d.ladder((6, 0), (7, 0), -1, n)
    d.line((0, -1, -2), (6, -1, -2), (6, -1, -1))
    lever = switch(d)
    d.box((1, 0, 0), (3, 0, 1), WALL)
    d.box((0, 0, -2), (5, 0, -1), WALL)
    d.box((-3, n + 1, 0), (5, n + 1, 0), WALL)
    d.box((4, 1, -1), (5, n + 1, -1), WALL)
    d.box((0, n + 1, -1), (5, n + 1, -1), WALL)
    d.box((-7, -1, -3), (7, n + 1, 2), AIR)
    save(
        d,
        "piston_door_3x3",
        lever,
        side(n, 1, 2, 3),
        20,
        title="Piston door, three by three",
        about="Two columns come from the left and one from the right, with no flying machine. On the left a fixed piston pushes a carriage, and on that sits a second piston with the two door blocks of its row before it: two strokes, two columns. The second piston has power only where the first one brings it, so shutting times itself, and in opening it goes back first. The carriage is honey and the first door block slime, and the other way round in the next row: they do not stick to each other, so every row runs by itself. Obsidian does not stick to either.",
    )


def from_above(d: Drawing, x: int, top: int, out: int, grip: str, lead: str) -> None:
    """Fills the top three rows of column ``x`` with three strokes, at z 3. ``top``: the row over the doorway; ``out`` (1 or -1): the
    side where it has a column more to itself. The fixed piston pushes the carriage down through a stone, or the second one would
    hear of its power; a second fixed one pulls the carriage up again, by the block that goes first."""

    def at(u: int, v: int, w: int) -> tuple:
        return x + v * out, top - u, 3 + w

    d.put(at(-2, 0, 0), piston("down"))
    d.put(at(-1, 0, 0), lead)
    d.put(at(0, 0, 0), DOOR)
    for u in (-2, -1, 0):
        d.put(at(u, 0, 1), grip)
    d.put(at(-1, 1, 1), grip)
    d.put(at(0, 1, 1), DOOR)
    d.put(at(-3, 0, 1), piston("down"))
    d.put(at(-4, 0, 1), WALL)
    d.put(at(-5, 0, 1), piston("down"))
    d.put(at(-6, 0, 1), WALL)
    for w in (2, 3):
        d.put(at(0, 1, w), lead)
    d.put(at(-1, 1, 3), piston("down"))
    d.put(at(0, 0, -1), HARD)  # power for the inner piston, once it is there
    d.put(at(-2, 0, 2), HARD)  # and for the second one


def five() -> None:
    """Doorway 5 x 5: the outer columns from the sides at z 0, the middle one at z 3 from above (three strokes) and below (two)."""
    d, n = Drawing(), 5
    two_columns(d, n)
    two_columns(Mirrored(d, n + 1), n)
    lever = switch(d)
    d.line((-1, -1, -2), (3, -1, -2))
    d.put((4, -1, -2), repeater("east", 1))
    d.put((4, -2, -2), WALL)
    d.line((5, -1, -2), (6, -1, -2))
    # above
    from_above(d, 3, 6, 1, SLIME, HONEY)
    d.put((-1, 6, -3), DUST)
    d.put((-1, 5, -3), GLASS)
    d.put((-1, 7, -2), DUST)
    d.put((-1, 6, -2), GLASS)
    d.line((0, 7, -2), (1, 7, -2), (1, 7, 0))
    d.put((1, 7, 1), repeater("south", 1))
    d.ladder((1, 2), (0, 2), 7, 13)
    d.line((2, 7, 2), (4, 7, 2))
    d.line((2, 13, 2), (3, 13, 2), (3, 13, 4))
    d.line((1, 7, 3), (1, 7, 8), (6, 7, 8), (6, 7, 6))
    d.put((5, 7, 6), repeater("west", 4))
    for at in ((5, 6, 6), (4, 6, 7)):  # beside honey that moves
        d.put(at, HARD)
    d.dust((4, 7, 7))
    d.put((4, 8, 7), WALL)
    d.dust((3, 8, 7))
    d.put((3, 8, 6), repeater("north", 2))
    d.put((3, 7, 6), WALL)
    # below
    up = piston("up")
    d.put((3, -3, 4), up)
    for y in (-2, -1, 0):
        d.put((3, y, 4), SLIME)
    d.put((3, -2, 3), up)
    d.put((3, -1, 3), HONEY)
    d.put((3, 0, 3), DOOR)
    d.put((3, -1, 2), HARD)
    d.line((3, -1, -1), (3, -1, 0))
    d.put((3, -1, 1), repeater("south", 2))
    d.put((3, -2, 1), WALL)
    d.line((1, -1, -1), (1, -1, 0))
    d.dust((1, -2, 1))
    d.line((1, -3, 2), (1, -3, 6), (3, -3, 6))
    d.dust((2, -3, 4))
    d.put((3, -3, 5), repeater("north", 4))
    d.put((3, -4, 5), WALL)
    for at in ((2, 0, 3), (4, 0, 3), (2, 0, 4), (4, 0, 4), (3, 0, 5), (3, 0, 2)):
        d.put(at, HARD)
    d.box((1, 0, 0), (5, 0, 6), WALL)
    d.box((0, 0, -2), (6, 0, -1), WALL)
    d.box((0, n + 1, -1), (6, n + 1, 1), WALL)
    d.box((-7, -3, -3), (13, 13, 8), AIR)
    middle = {5: "minecraft:piston_head", 4: HONEY, 3: DOOR, 2: DOOR, 1: HONEY}
    cells = {
        **side(n, 1, 2, 4, 5),
        **{f"door_3_{y}": ((3, y, 3), what) for y, what in middle.items()},
    }
    save(
        d,
        "piston_door_5x5",
        lever,
        cells,
        40,
        title="Piston door, five by five",
        about="The two outer columns on each side work as in the three by three. The middle one is three blocks behind them and comes from above in three strokes and from below in two. A piston above carries a second one down, and that one a third. The slime and honey that hold the carriage together are pulled up again by a second fixed piston, by the block that goes first, since one piston could not move them all.",
    )


def from_below(d, x: int, out: int, grip: str, lead: str) -> None:
    """The rows 1 to 3 of column ``x``, from the floor up. Three door blocks, so that the inner piston ends under the floor, where its
    power is. A piston also hears what would power the cell over it, so the second and the inner one get theirs only when they are on their way."""

    def at(u: int, v: int, w: int) -> tuple:
        return x + v * out, u, 3 + w

    up = piston("up")
    d.put(at(-3, 0, 0), up)
    for u, state in ((-2, lead), (-1, lead), (0, DOOR)):
        d.put(at(u, 0, 0), state)
    for u in (-3, -2, -1, 0):
        d.put(at(u, 0, 1), grip)
    d.put(at(-1, 1, 1), grip)
    d.put(at(0, 1, 1), DOOR)
    d.put(at(-4, 0, 1), up)
    d.put(at(-5, 0, 1), "minecraft:piston[extended=false,facing=up]")
    d.put(at(0, 1, 2), lead)
    d.put(at(-1, 1, 2), up)
    d.put(at(-1, 1, 0), HARD)  # power for the inner piston
    d.put(at(-3, 0, 2), HARD)  # and for the second one


def under_the_floor(d, late: int) -> None:
    """The wiring of ``from_below`` for column 3, from the dust at (0, -1, -1), one repeater tick late. In game ticks from there:
    the one that pulls back is on from 0 to 12, the one that pushes from 2, the second from 6 to 8, the inner one from 8 to 4."""
    south = "minecraft:redstone_wall_torch[facing=south,lit=true]"

    def runs(at: tuple, way: str, delay: int) -> None:
        d.put(at, repeater(way, delay))
        d.put((at[0], at[1] - 1, at[2]), WALL)

    runs((0, -1, 0), "south", 1)
    for at in (
        (0, -1, 1),
        (0, -2, 2),
        (1, -2, 2),
        (1, -3, 3),
        (0, -3, 3),
        (0, -3, 4),
        (-1, -3, 4),
        (-1, -3, 5),
        (-1, -2, 6),
        (0, -1, 6),
    ):
        d.dust(at)
    # the one that pulls back
    for at in ((0, -1, 5), (1, -1, 5), (0, -1, 7), (2, -1, 7)):
        d.dust(at)
    runs((1, -1, 7), "east", 4)
    runs((2, -1, 6), "north", 2)
    # the one that pushes
    for at in (
        (-2, -4, 4),
        (-2, -5, 5),
        (-1, -5, 5),
        (0, -5, 5),
        (1, -5, 5),
        (1, -5, 4),
    ):
        d.dust(at)
    runs((2, -5, 4), "east", 1)
    # the second one
    runs((0, -3, 5), "east", 3)
    runs((1, -3, 4), "south", 4)
    d.line((1, -3, 5), (2, -3, 5))
    # the inner one: its torch burns when neither of two others does, and one of those is late
    d.put((1, -2, 3), GLASS)
    for at in (
        (1, -1, 2),
        (-1, -2, 4),
    ):  # dust a step apart that has nothing to do with each other
        d.put(at, WALL)
    d.dust((1, -1, 3))
    d.put((0, -1, 3), "minecraft:redstone_torch[lit=false]")
    d.put((0, -2, 3), WALL)
    d.line((-3, -2, 3), (-1, -2, 3))
    d.dust((-1, -2, 1))
    for x in (-2, -3):
        d.put((x, -2, 1), WALL)
        d.put((x, -2, 2), south)
    d.dust((-3, -2, -1))  # it hangs on the dust of the outer columns
    runs((-3, -2, 0), "south", late)


def six() -> None:
    """Doorway 6 x 6: two columns from each side at z 0, the two in the middle at z 3, three rows from above and three from below."""
    d, n = Drawing(), 6
    right = Mirrored(d, n + 1)
    two_columns(d, n)
    two_columns(right, n)
    lever = switch(d, -2)
    d.line((-1, -1, -2), (6, -1, -2))
    d.put((7, -1, -2), repeater("east", 1))
    d.put((7, -2, -2), WALL)
    # above
    from_above(d, 3, 7, -1, SLIME, HONEY)
    from_above(d, 4, 7, 1, HONEY, SLIME)
    d.put((-1, 8, -3), DUST)
    d.put((-1, 7, -3), GLASS)
    d.line((0, 8, -3), (1, 8, -3), (1, 8, -1))
    d.put((1, 8, 0), repeater("south", 1))
    d.dust((1, 8, 1))
    d.ladder((0, 2), (-1, 2), 8, 14)
    d.line((1, 8, 2), (7, 8, 2), (7, 8, 6))
    d.line((1, 14, 2), (3, 14, 2), (3, 14, 4), (4, 14, 4))
    d.line((0, 8, 3), (0, 8, 8), (5, 8, 8))
    for x, out in ((2, "east"), (5, "west")):
        beside = 1 if x == 2 else 6
        d.dust((x, 8, 7))
        d.put((x, 9, 7), WALL)
        d.put((beside, 8, 6), repeater(out, 4))
        for at in ((beside, 7, 6), (x, 7, 7)):  # beside slime and honey that move
            d.cells[at] = HARD
    for x in (3, 4):
        d.dust((x, 9, 7))
        d.put((x, 9, 6), repeater("north", 2))
        d.put((x, 8, 6), WALL)
    # below
    from_below(d, 3, -1, SLIME, HONEY)
    from_below(d, 4, 1, HONEY, SLIME)
    d.dust((0, -1, -1))
    d.line((6, -1, -1), (7, -1, -1))
    under_the_floor(d, 3)
    under_the_floor(right, 2)  # there the outer columns have a repeater before them
    d.box((1, 0, 0), (6, 0, 1), WALL)
    d.box((1, 0, 2), (6, 0, 7), HARD)
    d.box((0, 0, -2), (7, 0, -1), WALL)
    d.box((0, n + 1, -1), (7, n + 1, 1), WALL)
    d.box((-7, -6, -3), (14, 14, 8), AIR)
    first, other = (
        {6: "minecraft:piston_head", 5: HONEY, 4: DOOR, 3: DOOR, 2: HONEY, 1: HONEY},
        {HONEY: SLIME},
    )
    middle = {
        f"door_{x}_{y}": ((x, y, 3), what if x == 3 else other.get(what, what))
        for x in (3, 4)
        for y, what in first.items()
    }
    save(
        d,
        "piston_door_6x6",
        lever,
        {**side(n, 1, 2, 5, 6), **middle},
        40,
        title="Piston door, six by six",
        about="Two columns from each side as in the three by three. The two in the middle, three blocks behind them, meet halfway: three rows come from above and three from below, in three strokes each. A piston also hears what would power the cell over it, so below, where they face up, each gets its power only once the one before it is on its way.",
    )


DOORS = {"three": three, "five": five, "six": six}

if __name__ == "__main__":
    for name in sys.argv[1:] or DOORS:
        DOORS[name]()
