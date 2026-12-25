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
        marks = {AIR: ".", WALL: "#", HARD: "O", GLASS: "g", DUST: "*", DOOR: "@", SLIME: "~", HONEY: "%"}
        free = iter("abcdefhijklmnopqrstuvwxyzABCDEFGHIJKLMNPQRSTUVWXYZ0123456789")
        for state in sorted(set(self.cells.values()) - set(marks)):
            marks[state] = next(free)
        layers = [
            ["".join(marks[self.cells[x, y, z]] if (x, y, z) in self.cells else " " for x in range(low[0], high[0] + 1)) for z in range(low[2], high[2] + 1)]
            for y in range(low[1], high[1] + 1)
        ]
        used = {m for layer in layers for row in layer for m in row}
        key = {m: s for s, m in marks.items() if m in used and m != "."}
        parts = {n: [p - q for p, q in zip(c, low, strict=True)] for n, c in parts.items()}
        drawing = {"title": fields.pop("title"), "about": fields.pop("about"), "key": key, "layers": layers, "parts": parts, **fields}
        (DEVICES / f"{name}.json").write_text(dumps(drawing), "utf-8")
        print(name, [h - l + 1 for l, h in zip(low, high, strict=True)], len([s for s in self.cells.values() if s != AIR]), "blocks")


def dumps(drawing: dict) -> str:
    """One layer, part or step to a line."""
    def lines(value, brackets):
        rows = [f"    {json.dumps(k)}: {json.dumps(v)}" for k, v in value.items()] if isinstance(value, dict) else [f"    {json.dumps(v)}" for v in value]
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
    return [{"part": name, "stays": state if shut else AIR} for name, (_, state) in cells.items()]


def trial(cells: dict, settle: int) -> list:
    """``cells``: by its name, each cell of the doorway and what stands in it when it is shut."""
    return [
        {"say": "off, it stands open", "ticks": 40, "expect": shows(cells, False)},
        {"say": "on, it shuts", "use": "switch", "settle": settle, "ticks": settle + 40, "expect": shows(cells, True)},
        {"say": "off again, it opens", "use": "switch", "settle": settle, "ticks": settle + 40, "expect": shows(cells, False)},
    ]


def three() -> None:
    """Doorway x 1-3, y 1-3, z 0. From the left two columns, two strokes; from the right one."""
    d, n = Drawing(), 3
    for y in range(1, n + 1):
        grip, lead = (HONEY, SLIME) if y % 2 else (SLIME, HONEY)
        d.put((-3, y, 1), piston("east"))
        for x in (-2, -1, 0):
            d.put((x, y, 1), grip)
        d.put((-2, y, 0), piston("east"))
        d.put((-1, y, 0), lead)
        d.put((0, y, 0), DOOR)
        d.put((4, y, 0), DOOR)
        d.put((5, y, 0), piston("west"))
        d.put((-1, y, -1), HARD)
        d.put((0, y, -1), HARD)
    for y in (0, n + 1):  # nothing sticks to it
        d.box((-2, y, 0), (1, y, 1), HARD)
    # the inner pistons, the outer ones and the right side
    d.ladder((-1, -2), (-1, -3), -1, n)
    d.ladder((-4, 1), (-5, 1), -1, n)
    d.ladder((6, 0), (7, 0), -1, n)
    d.line((-7, -1, -2), (-2, -1, -2))
    d.line((0, -1, -2), (6, -1, -2), (6, -1, -1))
    d.line((-4, -1, -1), (-4, -1, 0))
    # the outer ones go back two repeater ticks after the inner ones
    d.dust((-7, -1, -1))
    d.dust((-7, 0, 0))
    d.dust((-7, 0, 1))
    d.put((-6, 0, 1), repeater("east", 2))
    d.put((-6, -1, 1), WALL)
    lever = (0, 1, -3)
    d.put(lever, "minecraft:lever[face=floor,facing=north,powered=false]")
    d.put((0, 0, -3), WALL)
    d.dust((0, -1, -3))
    d.box((1, 0, 0), (3, 0, 1), WALL)
    d.box((0, 0, -2), (5, 0, -1), WALL)
    d.box((-3, n + 1, 0), (5, n + 1, 0), WALL)
    d.box((4, 1, -1), (5, n + 1, -1), WALL)
    d.box((0, n + 1, -1), (5, n + 1, -1), WALL)
    d.box((-7, -1, -3), (7, n + 1, 2), AIR)
    cells = {f"door_{x}_{y}": ((x, y, 0), DOOR if x > 1 else SLIME if y % 2 else HONEY) for y in range(1, n + 1) for x in range(1, n + 1)}
    d.save("piston_door_3x3", {"switch": lever, **{k: c for k, (c, _) in cells.items()}}, title="Piston door, three by three",
           about="Two columns come from the left and one from the right, with no flying machine. On the left a fixed piston pushes a carriage, and on that sits a second piston with the two door blocks of its row before it: two strokes, two columns. The second piston has power only where the first one brings it, so shutting times itself, and in opening it goes back first. The carriage is honey and the first door block slime, and the other way round in the next row: they do not stick to each other, so every row runs by itself. Obsidian does not stick to either.", controls={"switches": ["switch"], "words": {"open": "off", "shut": "on"}}, trial=trial(cells, 20))


DOORS = {"three": three}

if __name__ == "__main__":
    for name in sys.argv[1:] or DOORS:
        DOORS[name]()
