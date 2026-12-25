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
FRAME = "minecraft:iron_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]"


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

    def ladder(
        self, near: tuple, far: tuple, low: int, high: int, on: str = GLASS
    ) -> None:
        """Dust that climbs in one tick, and never down: at ``near`` (x, z) at the heights low, low + 2, ..., at ``far`` between."""
        for y in range(low, high + 1):
            x, z = near if (y - low) % 2 == 0 else far
            self.put((x, y, z), DUST)
            self.put((x, y - 1, z), on)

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


class Placed:
    """The same drawing elsewhere: with ``x`` turned over left and right gone over into each other, and with ``z`` front and back."""

    def __init__(self, drawing, x: tuple = (0, 1), z: tuple = (0, 1)):
        self.drawing, self.x, self.z = drawing, x, z

    def turn(self, at: tuple) -> tuple:
        return self.x[0] + self.x[1] * at[0], at[1], self.z[0] + self.z[1] * at[2]

    def put(self, at: tuple, state: str) -> None:
        swap = {}
        if self.x[1] < 0:
            swap |= {"facing=east": "facing=west", "facing=west": "facing=east"}
        if self.z[1] < 0:
            swap |= {"facing=north": "facing=south", "facing=south": "facing=north"}
        self.drawing.put(
            self.turn(at),
            next((state.replace(a, b) for a, b in swap.items() if a in state), state),
        )

    def dust(self, at: tuple) -> None:
        self.drawing.dust(self.turn(at))

    def line(self, *corners: tuple) -> None:
        self.drawing.line(*map(self.turn, corners))

    def ladder(
        self, near: tuple, far: tuple, low: int, high: int, on: str = GLASS
    ) -> None:
        near, far = (self.turn((p[0], 0, p[1]))[::2] for p in (near, far))
        self.drawing.ladder(near, far, low, high, on)

    def box(self, low: tuple, high: tuple, state: str) -> None:
        low, high = zip(
            *map(sorted, zip(self.turn(low), self.turn(high), strict=True)), strict=True
        )
        self.drawing.box(low, high, state)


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
    two_columns(Placed(d, x=(n + 1, -1)), n)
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
    right = Placed(d, x=(n + 1, -1))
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


HOPPER = "minecraft:hopper[enabled=true,facing=down]"
OPEN = -13  # the column from which the wiring of a side starts


def runs(d, at: tuple, way: str, delay: int) -> None:
    """A repeater with a block under it."""
    d.put(at, repeater(way, delay))
    d.put((at[0], at[1] - 1, at[2]), WALL)


def four_strokes(d, y: int, out: int, grip: str, lead: str) -> None:
    """Fills four columns of row ``y`` from the left. In the open door the cell that goes furthest is at x 0; z 0 to 2. ``out``: the row beside
    it that it has to itself. A fixed piston pushes the one that pushes the carriage, and another fixed one the one that pulls it back."""
    side = y + out
    d.put((-6, y, 1), piston("east"))
    d.put((-5, y, 1), "minecraft:piston[extended=false,facing=east]")
    d.put((-4, y, 1), piston("east"))
    for x in (-3, -2, -1, 0):
        d.put((x, y, 1), grip)
    d.put((-1, side, 1), grip)
    d.put((0, side, 1), DOOR)
    d.put((-3, y, 0), piston("east"))
    d.put((-2, y, 0), lead)
    d.put((-1, y, 0), lead)
    d.put((0, y, 0), DOOR)
    d.put((0, side, 2), lead)
    d.put((-1, side, 2), piston("east"))
    d.put((-2, side, 2), piston("east"))


def power_for_four(d, rows: tuple, pulls: tuple) -> None:
    """The dust beside the pistons of one layer. ``rows`` and ``pulls``: the heights at which the pistons that push and those that pull
    get power; the ones a row below hear it too, as it would power the cell over them. All of it climbs from the wiring under the floor."""
    d.ladder((-6, 0), (-5, 0), 0, 9)
    d.ladder((-8, 1), (-7, 1), 0, 9)
    d.ladder((-5, 2), (-4, 2), 0, 9)
    for y in rows:
        top = (
            y == 9
        )  # nothing tells the piston of a last row that has no row over it: there the dust lies on the block beside it
        d.put((-4, y - top, 0), HARD)
        d.put((-2, y - top, 2), HARD)
        d.put((-3, y, 2), repeater("east", 1))
        d.put((-3, y - 1, 2), HARD)
        if top:
            d.put((-4, y, 0), DUST)
            d.put(
                (-3, y, 0), GLASS
            )  # a stone here would hand it on to the pistons of the row
            d.put((-2, y, 2), DUST)
    d.ladder((-2, 4), (-3, 4), -1, 9)
    for y in pulls:
        d.put((-2, y, 3), repeater("north", 1))
        d.put((-2, y - 1, 3), GLASS)  # the dust of the puller ends beside it
    d.ladder((0, 5), (0, 4), -1, 8)
    for x in (0, -1):
        for y in pulls:
            d.put((x, y - (y == 9), 3), HARD)
            d.put((x, y + (y < 9), 3), DUST)


def timing_for_four(d) -> None:
    """Under the floor, from the dust at (-13, -1, -1). In game ticks after the first repeater: the piston that carries the puller is on
    from 2 to 12; the puller from 4 to 8, and once more for a moment at 16, to pull a second time from where it then is; the piston that
    carries the pusher from 4 to 10, the pusher 6 later than the lever and the second piston 4 later."""
    y = -1
    d.line((-13, y, 0), (-13, y, 11))
    runs(d, (-12, y, 11), "east", 1)
    d.line((-11, y, 11), (0, y, 11))
    # the pusher
    d.line((-11, y, 10), (-11, y, 8))
    runs(d, (-11, y, 7), "north", 2)
    d.line((-11, y, 6), (-11, y, 0), (-9, y, 0))
    runs(d, (-8, y, 0), "east", 2)
    d.dust((-7, y, 0))
    # what carries it
    d.line((-8, y, 10), (-8, y, 4))
    runs(d, (-8, y, 3), "north", 3)
    d.dust((-8, y, 2))
    d.line((-9, y, 10), (-9, y, 5))
    runs(d, (-9, y, 4), "north", 4)
    runs(d, (-9, y, 3), "north", 2)
    d.dust((-9, y, 2))
    # the second piston
    d.line((-5, y, 10), (-5, y, 5))
    runs(d, (-5, y, 4), "north", 1)
    d.dust((-5, y, 3))
    # what carries the puller
    d.line((-2, y, 10), (-2, y, 7))
    runs(d, (-2, y, 6), "north", 1)
    d.dust((-2, y, 5))
    d.box((-2, 0, 5), (-2, 0, 10), WALL)
    d.dust((-3, y, 10))
    d.dust((-3, 0, 9))
    d.dust((-3, 0, 8))
    runs(d, (-3, 0, 7), "north", 4)
    d.dust((-3, 0, 6))
    runs(d, (-3, 0, 5), "north", 2)
    # the puller
    d.dust((0, y, 10))
    d.dust((1, y, 10))
    runs(d, (0, y, 9), "north", 2)
    runs(d, (1, y, 9), "north", 4)
    d.line((0, y, 8), (2, y, 8))
    runs(d, (0, y, 7), "north", 1)
    d.dust((0, y, 6))
    runs(d, (0, y, 12), "south", 2)
    d.line((0, y, 13), (3, y, 13))
    runs(d, (3, y, 12), "north", 4)
    d.line((2, y, 11), (4, y, 11), (4, y, 9))
    runs(d, (3, y, 9), "west", 1)
    runs(d, (2, y, 10), "north", 3)
    d.put((2, y, 9), "minecraft:comparator[facing=south,mode=subtract,powered=false]")
    d.put((2, y - 1, 9), WALL)


def eight() -> None:
    """Doorway 8 x 8, two layers, z 1 and 3: the rows 2, 3, 6 and 7 in front, the others behind. Every row is four blocks from each side."""
    d, n = Drawing(), 8
    layers = {
        1: (
            ((2, -1, SLIME), (3, 1, HONEY), (6, -1, SLIME), (7, 1, HONEY)),
            (3, 7),
            (1, 5, 9),
        ),
        3: (
            ((1, 1, HONEY), (4, -1, SLIME), (5, 1, HONEY), (8, -1, SLIME)),
            (1, 5, 9),
            (3, 7),
        ),
    }
    cells = {}
    for turned in ((0, 1), (n + 1, -1)):
        for z, (rows, pushes, pulls) in layers.items():
            at = Placed(d, turned, (z, z - 2))
            for y, out, grip in rows:
                lead = HONEY if grip == SLIME else SLIME
                four_strokes(at, y, out, grip, lead)
                for x, what in enumerate(
                    ("minecraft:piston_head", lead, lead, DOOR), 1
                ):
                    cell = at.turn((x, y, 0))
                    cells[f"door_{cell[0]}_{y}"] = (cell, what)
            power_for_four(at, pushes, pulls)
            timing_for_four(at)
        # the inner pistons of both layers have their power between them
        between = Placed(d, turned, (2, 1))
        for y in (1, 3, 5, 7, 8):
            between.put((0, y, 0), HARD)
        between.put((0, 9, 0), DUST)
        # the piston of row 7 also hears the stone for row 8, whose dust goes out after its own: this dust tells it to look again
        between.put((0, 9, -1), DUST)
        between.put((0, 8, -1), HOPPER)
        between.ladder((-2, 0), (-1, 0), 0, 9, HOPPER)
        between.dust((OPEN, -1, 0))
        between.dust((-12, -2, 0))
        between.line((-11, -3, 0), (-7, -3, 0))
        runs(between, (-6, -3, 0), "east", 1)
        for at in ((-5, -3, 0), (-4, -2, 0), (-3, -1, 0)):
            between.dust(at)
        for y in (0, n + 1):
            between.box((1, y, 0), (4, y, 0), WALL)
            for z in layers:
                Placed(d, turned, (z, z - 2)).box((-3, y, 0), (4, y, 2), HARD)
    # both sides have to hear it at once, or their dust would mix in the middle: to the left through three repeaters in a row, to the
    # right deep under it all through three far apart
    lever = (OPEN - 4, 1, 2)
    d.put(lever, "minecraft:lever[face=floor,facing=north,powered=false]")
    d.put((lever[0], 0, 2), WALL)
    d.dust((lever[0], -1, 2))
    for x in (-16, -15, -14):
        runs(d, (x, -1, 2), "east", 1)
    for at in ((-18, -2, 2), (-18, -3, 3)):
        d.dust(at)
    d.line((-17, -4, 3), (-6, -4, 3))
    runs(d, (-5, -4, 3), "east", 1)
    d.line((-4, -4, 3), (10, -4, 3))
    runs(d, (11, -4, 3), "east", 1)
    d.line((12, -4, 3), (22, -4, 3))
    for at in ((23, -3, 3), (24, -2, 3), (24, -1, 2)):
        d.dust(at)
    runs(d, (23, -1, 2), "west", 1)
    for low, high in (
        (-12, -4),
        (13, 21),
    ):  # the dust of the inner pistons runs a step higher
        d.box((low, -3, 3), (high, -3, 3), WALL)
    d.box((-18, -5, -12), (24, 10, 16), AIR)
    save(
        d,
        "piston_door_8x8",
        lever,
        dict(sorted(cells.items())),
        60,
        title="Piston door, eight by eight",
        about="Every block goes four cells to the side, and each row takes a row beside it for its machinery, so the rows lie in two layers with one block between them: 2, 3, 6 and 7 in front, the others behind. A fixed piston pushes the one that pushes the carriage, on that sits the third and on its carriage the fourth. What pulls it back is a piston that is carried, too: it pulls once, is taken back a block, and pulls again.",
    )


def row_of_floor(d, z: int, grip: str) -> None:
    """Fills three cells of row ``z`` of a hole in the floor from the left; in the open door they lie at x -2 to 0, under the frame. Three
    pistons one over the other each hold the slime (or honey) of the row themselves, and it takes those along that have not had their stroke:
    the lower fixed one goes first, then the upper one, then the lowest. Twelve blocks with the first, which is all a piston moves."""
    for x in (-2, -1, 0):
        d.put((x, 0, z), DOOR)
        d.put((x, -1, z), grip)
    for y in (-2, -3, -4, -5):
        d.put((-1, y, z), grip)
    for at in ((-2, -3, z), (-3, -1, z), (-2, -5, z)):
        d.put(at, piston("east"))
    # the first and, once it is there, the second
    d.dust((-4, -1, z))
    d.put((-3, -2, z), repeater("east", 1))
    d.put((-2, -2, z), HARD)
    # holds the first until the second is back
    d.dust((-5, -3, z))
    runs(d, (-4, -3, z), "east", 1)
    d.put((-3, -3, z), WALL)
    # the third, once it is there
    d.dust((-2, -6, z))
    runs(d, (-1, -6, z), "east", 1)
    d.put((0, -6, z), HARD)
    for x in (-2, -1, 0):
        d.put((x, 1, z), FRAME)


def timing_of_floor(d) -> None:
    """From the dust at (1, -1, -2), which is on while the door is shut. In shutting all may come at once, as each piston has its power
    where the one before brings it. In opening the third goes off first, the second 4 game ticks later and the first 4 after that."""
    d.put((-5, -2, -2), GLASS)  # the dust below has to see the dust above
    d.line((1, -1, -2), (-6, -1, -2))
    # the second: at once on, late off
    runs(d, (-4, -1, -1), "south", 1)
    runs(d, (-6, -1, -1), "south", 2)
    d.dust((-6, -1, 0))
    runs(d, (-5, -1, 0), "east", 1)
    d.dust((-4, -1, 0))
    # the first
    for at in ((-4, -1, -3), (-5, -2, -3), (-5, -3, -2)):
        d.dust(at)
    runs(d, (-5, -3, -1), "south", 4)
    runs(d, (-5, -3, 0), "south", 1)
    # the third
    for at in (
        (1, -1, -3),
        (0, -2, -3),
        (-1, -3, -3),
        (-2, -4, -3),
        (-2, -5, -2),
        (-2, -6, -1),
    ):
        d.dust(at)
    runs(d, (-2, -6, 0), "south", 1)


def floor() -> None:
    """A hole in the floor, x 1 to 6 and z 1 to 14, y 0. Each row three blocks from each side; a button on the floor and one under it all."""
    d, wide, long = Drawing(), 6, 14
    left, right = Placed(d), Placed(d, x=(wide + 1, -1))
    for z in range(1, long + 1):
        grips = (SLIME, HONEY) if z % 2 else (HONEY, SLIME)
        for half, grip in zip((left, right), grips, strict=True):
            row_of_floor(half, z, grip)
    for half in (left, right):
        timing_of_floor(half)
    # the memory: every pulse turns it
    d.line((1, -1, -2), (6, -1, -2))
    memory, above, below = (3, -1, -4), (3, 1, -5), (3, -8, -7)
    d.put((3, -1, -3), "minecraft:comparator[facing=north,mode=compare,powered=false]")
    d.put((3, -2, -3), WALL)
    d.put(memory, "minecraft:waxed_copper_bulb[lit=false,powered=false]")
    d.put(above, "minecraft:stone_button[face=floor,facing=north,powered=false]")
    d.put(below, "minecraft:stone_button[face=ceiling,facing=north,powered=false]")
    d.dust((3, -1, -5))
    d.dust((3, -6, -7))
    d.ladder((3, -7), (3, -6), -4, -2)
    d.put((3, -5, -6), DUST)
    d.put((3, -6, -6), GLASS)
    d.put((3, -1, -6), DUST)
    d.put((3, -2, -6), GLASS)
    # slime and honey run along the ends
    for z in (0, long + 1):
        for x in range(-2, wide + 4):
            for y in range(-5, 0):
                d.cells.setdefault((x, y, z), HARD)
    # the floor, and the ceiling of what is below
    hole = {(x, z) for x in range(1, wide + 1) for z in range(1, long + 1)}
    for x in range(-7, wide + 9):
        for z in range(-8, long + 3):
            for y in (0, -7):
                if (x, z) not in hole:
                    d.cells.setdefault((x, y, z), WALL)
    d.box((-7, -6, -8), (wide + 8, 0, long + 2), AIR)
    d.box((1, -7, 1), (wide, -7, long), AIR)
    cells = {
        f"door_{x}_{z}": ((x, 0, z), DOOR)
        for z in range(1, long + 1)
        for x in range(1, wide + 1)
    }
    steps = trial(cells, 40)
    steps[0]["say"] = "untouched, it stands open"
    steps[1] |= {
        "say": "a press above, and it shuts and stays shut",
        "use": "button_above",
    }
    steps[2] |= {"say": "a press below opens it", "use": "button_below"}
    d.save(
        "floor_door_6x14",
        {
            "button_above": above,
            "button_below": below,
            "memory": memory,
            **{k: c for k, (c, _) in cells.items()},
        },
        title="Piston door in the floor, six by fourteen",
        about="A hole in the floor six wide and fourteen long. Each row comes three blocks from each side, in three strokes. Three pistons, one over the other, all hold the slime or honey under the row themselves, so it takes along those that have not had their stroke yet: no carriage and no second piston to pull it back. Each has power only where the one before brings it, so shutting times itself; in opening the last goes back first. Every row is the same, so the door is as fast at any length. The blocks lie under a frame of trapdoors while it is open. A button above and one below turn the same copper bulb, which remembers.",
        controls={
            "switches": ["button_above", "button_below"],
            "shows": {"part": "memory", "property": "lit"},
            "words": {"open": "off", "shut": "on"},
        },
        trial=steps,
    )


DOORS = {"three": three, "five": five, "six": six, "eight": eight, "floor": floor}

if __name__ == "__main__":
    for name in sys.argv[1:] or DOORS:
        DOORS[name]()
