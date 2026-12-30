# ruff: noqa: E501
"""Digs a hole down to bedrock with the world eater, and writes down how it goes.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/dig-perimeter.py X0 Z0 500 500 [--ticks 5000] [--minutes 30]

X0 Z0 is the north-west corner of the hole; it is so many blocks long (east) and wide (south, two more than a multiple of
six). First a line one block wide is dug all the way round it, down to bedrock, and water falls down it: no TNT breaks
the wall behind that, and what runs in from outside falls down there, too (``--no-moat`` leaves it out).

A deck of machines flies back and forth at one height and drops TNT. TNT falls some 70 blocks before it goes off, so when
the floor is that far down the deck is taken away and put up again ``CLEARANCE`` over the ground that is left. TNT breaks
nothing under water: when a deck gets slow over a wet floor, wipers go wherever they can get at water or lava. Commands do
what a player would do by hand, and it is counted: the line round the hole, putting up the machines, room for them where they
stand and turn, and a stone in each spring that wipers cannot get at.

``--nether --deck Y`` digs in the Nether, for ancient debris, which no TNT breaks. The first deck flies at Y, in the open
space of a cavern (``nether-site.py`` finds one), and the ceiling over it stays. Water would dry up there, so lava falls
down the line; it stops a blast just the same, and is turned off at the end. ``debris.json`` then says where debris can be
seen.
"""

import argparse
import importlib.util
import json
import re
import time
from pathlib import Path
from typing import NamedTuple

from live_common import results_folder
from rcon import Rcon
from region_blocks import (
    AIR,
    BEDROCK,
    DEBRIS,
    FLOWING,
    ICE,
    LAVA,
    PLANT,
    SOURCE,
    Box,
)

from mclab.paths import SERVER

CLEARANCE, FALL = 25, 66
RIM = 12  # so near the walls the machines have room made for them at every deck
EDGE = 3  # the outermost blocks, which the TNT does not all reach
FEW = 12  # springs in a line that a player would scoop out
SMALL = 100  # springs that a player would plug by hand
DONE = 0.8  # so many layers left in a strip, and no lane flies over it any more
SPRINGS = (bytes([SOURCE]), bytes([LAVA]))
STANDS = bytes(int(k not in (AIR, SOURCE, FLOWING, LAVA)) for k in range(256))

spec = importlib.util.spec_from_file_location(
    "world_eater", Path(__file__).with_name("world-eater.py")
)
eater = importlib.util.module_from_spec(spec)
spec.loader.exec_module(eater)


class Ground(NamedTuple):
    dimension: str
    base: int  # the lowest layer
    floor: int  # over it there is no bedrock
    lakes: int  # and from here down the caves are full of lava
    fluid: str  # what falls down the line round the hole
    scrap: str  # what a spring of that is stopped with
    lowest: int  # no lane flies lower


OVERWORLD = Ground(
    "minecraft:overworld", -64, -59, -55, "minecraft:water", "minecraft:stone", -64
)
# no caves of lava at the bottom that would have to stay as they are; and most debris lies under y 25
NETHER = Ground(
    "minecraft:the_nether", 0, 5, 4, "minecraft:lava", "minecraft:netherrack", 45
)
HIGH = 200  # nothing in the overworld is dug from higher up
CURTAIN = 8  # the line in the Nether ends so far under the deck, or its lava could set the TNT of a lane on fire


def limits(where: Ground, deck: int | None) -> tuple[int, int]:
    """How high the script looks, and where the line round the hole ends at most. A ceiling is over both."""
    return (HIGH, HIGH) if where is OVERWORLD else (deck + 5, deck - CURTAIN)


def bare(rows: dict[tuple[int, int], bytes], x0: int) -> list[tuple[int, int, int]]:
    """Ancient debris with an open side, which is what a player can see of it."""
    out = []
    for (y, z), row in rows.items():
        x = -1
        while (x := row.find(DEBRIS, x + 1)) >= 0:
            beside = [*row[max(x - 1, 0) : x], *row[x + 1 : x + 2]]
            near = ((y - 1, z), (y + 1, z), (y, z - 1), (y, z + 1))
            beside += [rows[at][x] for at in near if at in rows]
            if not all(STANDS[k] for k in beside):
                out.append((x0 + x, y, z))
    return sorted(out)


def apart(lanes: list[tuple[tuple, int, int]]) -> list[tuple]:
    """Leaves out wipers that would get caught on one beside them: (what ``wet_lanes`` tells, from, to).

    Honey does not stick to slime, but both stick to the pistons of a wiper of two or three rows, which has them at its
    edge. So such a one flies only where nothing passes it: beside others that start with it, or alone.
    """
    kept, edges = [], {}
    for lane, a, b in sorted(lanes, key=lambda one: (-one[0][3], one[1] - one[2])):
        _, y, z, wide, *_ = lane
        near = edges.get((y, z, "end"), []) + edges.get((y, z + wide, "start"), [])
        if any(
            min(wide, other) <= 3 and start != a and start < b and a < end
            for other, start, end in near
        ):
            continue
        kept.append(lane)
        edges.setdefault((y, z, "start"), []).append((wide, a, b))
        edges.setdefault((y, z + wide, "end"), []).append((wide, a, b))
    return kept


def leftovers(row: bytes, over: bytes) -> list[int]:
    """Springs with no spring over them that lie at most ``FEW`` in a line. What more there is waits for a wiper."""
    still = (SOURCE, LAVA)
    out, line = [], []
    for x, k in enumerate(row):
        if k in still:
            line.append(x)
            continue
        if 0 < len(line) <= FEW:
            out += line
        line = []
    if len(line) <= FEW:
        out += line
    return [x for x in out if over[x] not in still]


def pools(
    rows: dict[tuple[int, int], bytes], lakes: int = OVERWORLD.lakes
) -> list[list[tuple]]:
    """Springs over the lava caves that touch each other, as rows ``((y, z), from, to)``: a sea has millions of springs."""
    still = bytes(int(k in (SOURCE, LAVA)) for k in range(256))
    found, root = {}, {}

    def top(run: tuple) -> tuple:
        while root[run] != run:
            root[run] = run = root[root[run]]
        return run

    for at in sorted(rows):
        if at[0] <= lakes:
            continue
        row, here, b = rows[at].translate(still), [], 0
        while (a := row.find(1, b)) >= 0:
            b = row.find(0, a)
            b = len(row) if b < 0 else b
            run = (at, a, b)
            root[run] = run
            here.append(run)
            for near in ((at[0] - 1, at[1]), (at[0], at[1] - 1)):
                for other in found.get(near, ()):
                    if other[1] < b and a < other[2]:
                        root[top(other)] = top(run)
        found[at] = here
    out = {}
    for run in root:
        out.setdefault(top(run), []).append(run)
    return list(out.values())


class Dig:
    where, deck = OVERWORLD, None  # and no deck flies higher than that
    sky = brim = HIGH

    def __init__(self, a):
        if a.nether:
            if a.deck is None:
                raise SystemExit("--nether needs the height of the first deck: --deck")
            self.where, self.deck = NETHER, a.deck
        self.sky, self.brim = limits(self.where, self.deck)
        self.a = a
        self.rcon = Rcon(within=self.where.dimension if a.nether else None)
        # over the limit a fill does nothing at all, and nobody is told
        self.rcon("gamerule max_block_modifications 4000000")
        self.west, self.east, self.north, self.south = (
            a.x,
            a.x + a.long,
            a.z,
            a.z + a.wide,
        )
        self.lanes, rest = divmod(a.wide - 2, eater.PITCH)
        if rest or a.long < 24:
            raise SystemExit(
                "the hole has to be two blocks wider than a multiple of six, and 24 long"
            )
        self.length = a.long - 8  # what a deck calls so
        self.area = a.long * a.wide
        self.flown, self.sprinted, self.moves, self.wiped = 0, 0.0, 0, 0
        self.cleared = self.plugged = self.lost = 0
        self.wet = self.mended = self.scooped = self.dug = 0
        self.bailed = 0
        self.heights, self.first, self.shift = [], self.north + 2, 0  # of the deck
        self.niches = self.dams = self.ice = 0
        self.taken = set()  # debris that was in the way of the machines
        self.saved = set()  # and what they flew over instead
        self.folder = results_folder()
        self.folder.mkdir(parents=True, exist_ok=True)
        self.log = (self.folder / "dig.jsonl").open("a")
        print(f"LOG {self.folder / 'dig.jsonl'}", flush=True)
        self.look()

    def world(self, low: int, high: int, more: int = 0) -> Box:
        west, north, east, south = (
            self.west - more,
            self.north - more,
            self.east + more,
            self.south + more,
        )
        dimension = self.where.dimension.partition(":")[2]
        return Box(SERVER / "world", west, north, east, south, low, high, dimension)

    def moat(self) -> int:
        """The line round the outline: air down to bedrock, and water that falls down it. Gives how many blocks were dug.
        In the Nether it is lava.

        The springs lie in the ground behind the line. In the line itself they would run into the hole as well, but water
        that has come from the side only falls.
        """
        base, floor = self.where.base, self.where.floor
        ring = self.world(base, self.brim, more=3)
        west, east, north, south = self.west - 1, self.east, self.north - 1, self.south
        cells = [
            (x, z, x, z + d)
            for x in range(west, east + 1)
            for z, d in ((north, -1), (south, 1))
        ]
        cells += [
            (x, z, x + d, z)
            for z in range(north + 1, south)
            for x, d in ((west, -1), (east, 1))
        ]
        dig, springs, solid = [], [], 0

        def top(x: int, z: int, *over: int) -> int:
            column = (
                y
                for y in range(self.brim - 1, base - 1, -1)
                if ring.rows[y, z][x - ring.x0] not in over
            )
            return next(column)

        for x, z, bx, bz in cells:
            ground = top(bx, bz, AIR, PLANT, SOURCE, FLOWING)
            high = max(top(x, z, AIR), ground)
            kinds = [ring.rows[y, z][x - ring.x0] for y in range(base, high + 1)]
            solid += sum(STANDS[k] for k in kinds if k != BEDROCK)
            dig.append(f"fill {x} {floor} {z} {x} {high} {z} minecraft:air")
            dig += [
                f"setblock {x} {base + y} {z} minecraft:air"
                for y, kind in enumerate(kinds[: floor - base])
                if kind not in (AIR, BEDROCK)
            ]
            if ground >= floor:  # or an older hole is there: no wall to keep whole
                springs.append(f"setblock {bx} {ground} {bz} {self.where.fluid}")
        for n in range(0, len(dig), 5000):
            eater.play(self.rcon, moat=dig[n : n + 5000])
        eater.play(self.rcon, springs=springs)
        self.note().write_text(json.dumps(springs))
        self.fly(1000)  # for the water to come down
        return solid

    def mend(self) -> int:
        """Keeps the line round the hole open: where water meets lava, or gravel comes down, a block stops the fall and
        the water runs into the hole. Lava that runs close behind the line gets a stone."""
        near, floor, fluid = 6, self.where.floor, self.where.fluid
        ring = self.world(floor, min(self.brim, 128), more=near)
        out = []
        for (y, z), row in ring.rows.items():
            z_far = max(self.north - z, z - self.south + 1)
            # inside the hole there is nothing to mend, and it is most of the box
            rim = range(len(row))
            if z_far < 1:
                rim = (*rim[:near], *rim[-near:])
            for x in rim:
                k = row[x]
                if not STANDS[k] and k != LAVA:
                    continue
                far = max(z_far, near - x, x - near - self.a.long + 1)
                if far == 1 and STANDS[k]:
                    out.append(f"setblock {ring.x0 + x} {y} {z} minecraft:air")
                # in the Nether that lava feeds the line, or falls down it like the rest
                elif far > 1 and k == LAVA and self.where is OVERWORLD:
                    beside = (
                        ring.rows.get((y - 1, z)),
                        ring.rows.get((y, z - 1)),
                        ring.rows.get((y, z + 1)),
                    )
                    around = [r[x] for r in beside if r] + [
                        *row[max(x - 1, 0) : x],
                        *row[x + 1 : x + 2],
                    ]
                    if FLOWING in around:
                        out.append(f"setblock {ring.x0 + x} {y} {z} {eater.STONE}")
        # water that got in keeps itself up beside the fall, so all of it has to go at once
        rim = [
            self.box.rows[y, z]
            for y in range(self.box.low, self.box.high)
            for z in (self.north, self.south - 1)
        ]
        sides = [row[i] for row in self.box.rows.values() for i in (0, -1)]
        if FLOWING in sides or any(FLOWING in row for row in rim):
            west, east, north, south = (
                self.west,
                self.east - 1,
                self.north,
                self.south - 1,
            )
            for z in range(north, south + 1, 32):
                for y in range(floor, self.box.high, 32):
                    box = f"{west} {y} {z} {east} {y + 31} {min(z + 31, south)}"
                    # the springs of a lake stay: only what runs goes
                    out += [
                        f"fill {box} minecraft:air replace {fluid}[level={n}]"
                        for n in range(1, 9)
                    ]
        if out:
            eater.play(self.rcon, mend=out)
        self.mended += len(out)
        return len(out)

    def note(self) -> Path:
        """Where the springs of the line are written down, for whoever turns them off."""
        return SERVER / f"line-{self.west}-{self.north}.json"

    def dry_up(self) -> None:
        """Turns the lava round the hole off: whoever comes for the debris has to get at the walls and the floor."""
        if not self.note().exists():
            return
        springs = json.loads(self.note().read_text())
        fluid, scrap = self.where.fluid, self.where.scrap
        stop = [one.replace(fluid, scrap) for one in springs]
        # what came down the line from outside would run on: it is walled off right behind the line
        ring = self.world(self.where.floor, self.brim, more=2)
        rows = (ring.z0, ring.z1 - 1)
        for (y, z), row in ring.rows.items():
            for x in range(len(row)) if z in rows else (0, len(row) - 1):
                if row[x] in (LAVA, FLOWING):
                    stop.append(f"setblock {ring.x0 + x} {y} {z} {scrap}")
        for z in range(self.north - 1, self.south + 1, 32):
            for y in range(self.where.floor - 1, self.sky, 32):
                box = f"{self.west - 1} {y} {z} {self.east} {y + 31} {min(z + 31, self.south)}"
                stop += [
                    f"fill {box} minecraft:air replace {fluid}[level={n}]"
                    for n in range(1, 16)
                ]
        eater.play(self.rcon, dry=stop)
        self.fly(1500)

    def bail(self) -> int:
        """Takes out the lava springs that no wiper gets at, as a player does with a bucket: pools in the corners, where
        a wiper has no room. TNT does nothing to the rock under them as long as they are there. Gives how many."""
        box = self.world(self.where.base, self.sky)
        out = [
            f"setblock {box.x0 + x} {y} {z} minecraft:air"
            for (y, z), row in box.rows.items()
            for x, k in enumerate(row)
            if k == LAVA
        ]
        if out:
            eater.play(self.rcon, bail=out)
        self.bailed += len(out)
        return len(out)

    def headroom(self) -> int:
        """Digs out what is in the way of the first deck and so close under it that TNT would go off beside the machines.
        In a cavern that is little. Gives how many blocks it was."""
        low, high = self.deck - CLEARANCE + 1, self.deck + 5
        box = self.world(low, high)
        out, solid = [], 0
        for (y, z), row in box.rows.items():
            solid += sum(row.translate(STANDS))
            # debris that hangs clear of the machines is no bed for TNT to go off on
            clear = y < self.deck - 8
            way = rb"[^\0%c]+" % DEBRIS if clear else rb"[^\0]+"
            if not clear:
                self.taken |= {
                    (box.x0 + x, y, z) for x, k in enumerate(row) if k == DEBRIS
                }
            for run in re.finditer(way, row):
                a, b = box.x0 + run.start(), box.x0 + run.end() - 1
                out.append(f"fill {a} {y} {z} {b} {y} {z} minecraft:air")
        if out:
            eater.play(self.rcon, headroom=out)
        return solid

    def wall(self) -> set[tuple[int, int, int]]:
        """The ground right behind the line round the hole."""
        ring = self.world(self.where.base, self.brim, more=2)
        rows = {z: range(self.a.long + 4) for z in (ring.z0, ring.z1 - 1)}
        out = set()
        for (y, z), row in ring.rows.items():
            for x in rows.get(z, (0, len(row) - 1)):
                if STANDS[row[x]] and row[x] != PLANT:
                    out.add((x, y, z))
        return out

    def look(self) -> None:
        self.rcon("save-all flush")
        high = max(self.flying()) + 6 if self.heights else self.sky
        self.box = self.world(self.where.base, high)
        for z, y in self.rows_of_lanes():  # what is left without the machines
            for at in ((h, z) for h in range(y - 2, y + 5)):
                if at in self.box.rows:
                    self.box.rows[at] = bytes(len(self.box.rows[at]))
        self.seen = self.box.counts()
        self.top = self.box.tops(10, 50, 95, 99, 100, inset=EDGE)

    def flying(self) -> list[int]:
        """The heights of the lanes there are: over a strip that is done flies none."""
        return [y for y in self.heights if y is not None]

    def rows_of_lanes(self) -> list[tuple[int, int]]:
        """Every row that a lane of the deck flies along, with its height."""
        return [
            (self.first + i * eater.PITCH + n, y)
            for i, y in enumerate(self.heights)
            if y is not None
            for n in range(-1, eater.PITCH - 1)
        ]

    def tell(self, what: str, **more) -> None:
        kinds = {
            k: v for k, v in self.seen.items() if k not in ("air", "bedrock") and v
        }
        line = {
            "did": what,
            "ticks": self.flown,
            "sprint_s": round(self.sprinted),
            "deck": [min(self.flying()), max(self.flying())] if self.heights else None,
            **more,
            **kinds,
            "tops": self.top,
        }
        self.log.write(json.dumps(line) + "\n")
        self.log.flush()
        print(json.dumps(line), flush=True)

    def fly(self, ticks: int) -> None:
        began = time.monotonic()
        self.rcon(f"tick sprint {ticks}")
        while "sprinting" in self.rcon("tick query"):
            time.sleep(0.1)
        self.flown += ticks
        self.sprinted += time.monotonic() - began

    def room(self, shift: int) -> list[str]:
        """Room for the machines: along the walls, and where single blocks were left hanging in their way.

        Water hears of the first, or it would stay when its spring goes. The TNT of a deck that is shifted falls where no
        other did; what hangs there is taken away further down, or it goes off right below.
        """
        west, east = self.west, self.east - 1
        out, loose = [], []
        for n, (z, y) in enumerate(self.rows_of_lanes()):
            if not self.north <= z < self.south:
                continue
            low, high = y - 8, y + 4
            wall = z < self.north + 7 or z > self.south - 8
            ends = [(west, east)] if wall else [(west, west + 11), (east - 11, east)]
            for h in range(low, high + 1):
                if row := self.box.rows.get((h, z)):
                    part = row if wall else row[:12] + row[-12:]
                    self.dug += sum(part.translate(STANDS))
                    for x in (x for x, k in enumerate(row) if k == DEBRIS):
                        if wall or not 12 <= x < len(row) - 12:
                            self.taken.add((west + x, h, z))
            if n % eater.PITCH == 0:
                last = min(z + eater.PITCH - 1, self.south - 1)
                out += [
                    f"fill {a} {low} {z} {b} {high} {last} minecraft:air"
                    for a, b in ends
                ]
            for h in range(y - 14 * shift - 3, y + 2):
                for x, k in enumerate(self.box.rows.get((h, z), b"")):
                    if k == DEBRIS:
                        self.taken.add((west + x, h, z))
                loose += [
                    f"setblock {west + x} {h} {z} minecraft:air strict"
                    for x, k in enumerate(self.box.rows.get((h, z), b""))
                    if STANDS[k]
                ]
        self.cleared += len(loose)
        return loose + out

    def plug(self) -> int:
        """Puts a stone into every spring that runs, in the hole and without a moat 48 blocks round it, too.

        A pool of more than ``--small`` springs is a lake and left to the wipers: stones in it would only stop them.
        """
        if self.a.no_plug:
            return 0
        box = self.world(self.where.floor - 1, 128, 48 if self.a.no_moat else 0)
        out = []
        for pool in pools(box.rows, self.where.lakes):
            if sum(b - a for _, a, b in pool) > self.a.small:
                continue
            if any(self.runs(box.rows, *run) for run in pool):
                out += [
                    f"setblock {box.x0 + x} {y} {z} {eater.STONE}"
                    for (y, z), a, b in pool
                    for x in range(a, b)
                ]
        if out:
            eater.play(self.rcon, plug=out)
        self.plugged += len(out)
        return len(out)

    @staticmethod
    def runs(rows: dict, at: tuple[int, int], a: int, b: int) -> bool:
        """Whether water or lava runs off somewhere from a row of springs."""
        y, z = at
        beside = [(y, z - 1), (y, z + 1), (y - 1, z), (y + 1, z)]
        return FLOWING in rows[at][max(a - 1, 0) : b + 1] or any(
            FLOWING in rows[n][a:b] for n in beside if n in rows
        )

    def levels(self, shift: int) -> list[int | None]:
        """How low each lane can fly: far enough over the ground from what goes off there. A mound holds up only the lanes
        near it, and the others get down to where their TNT reaches the ground before it goes off.

        What lies near the walls does not count. Over hills a lane flies higher, as long as its TNT still gets down to the
        lower half of its strip.
        """
        higher = self.box.higher(min(RIM, self.a.wide // 4))
        left = dict.fromkeys(range(self.north, self.south), 0)  # blocks in each row
        for (y, w), row in self.box.rows.items():
            if y >= self.where.floor:
                left[w] += sum(row.translate(STANDS)) - row.count(BEDROCK)
        rim = min(RIM, self.a.wide // 4)
        out, self.over = [], set()
        for i in range(self.lanes - shift):
            z = self.north + 2 + 3 * shift + i * eater.PITCH
            first = min(max(z - 9, self.north + rim), self.south - rim - 6)
            last = max(min(z + 15, self.south - rim), first + 6)
            strip = range(first, last)
            area = len(strip) * (self.a.long - 2 * rim)
            if sum(left[w] for w in strip) < DONE * len(strip) * self.a.long:
                out.append(None)
                continue
            tops = {}
            for percent in (50, 95, 99):
                over = area * (100 - percent) / 100
                y = self.box.high - 1
                while y > self.where.floor and sum(higher[y, w] for w in strip) <= over:
                    y -= 1
                tops[percent] = y
            # some lanes break on small mounds. Higher up they would not, but 1,000 by 1,000 went down slower that way
            hills = min(tops[99] + CLEARANCE, tops[50] + FALL - 8)
            y = max(tops[95] + CLEARANCE, tops[99] + 10, hills, self.where.lowest)
            if self.deck is not None:
                y = min(y, self.deck)
                y = self.over_debris(y, z, shift, min(tops[50] + FALL, self.deck))
            out.append(y)
        return out

    def in_the_way(self, y: int, z: int, shift: int) -> list[tuple[int, int, int]]:
        """The debris that ``room`` would take away for a lane at ``y`` whose rows begin before ``z``."""
        out = []
        for row in range(max(z - 1, self.north), min(z + eater.PITCH - 1, self.south)):
            wall = row < self.north + 7 or row > self.south - 8
            for h in range(y - 14 * shift - 3 if shift else y - 8, y + 5):
                kinds = self.box.rows.get((h, row), b"")
                for x in (x for x, k in enumerate(kinds) if k == DEBRIS):
                    dug = y - 8 <= h and (wall or not 12 <= x < len(kinds) - 12)
                    if dug or y - 14 * shift - 3 <= h < y + 2:
                        out.append((self.west + x, h, row))
        return out

    def over_debris(self, y: int, z: int, shift: int, highest: int) -> int:
        """The lowest height from ``y`` on where a lane has no debris in its way, or ``y`` if its TNT would go off too high."""
        for higher in range(y, highest + 1):
            if not self.in_the_way(higher, z, shift):
                self.over |= set(self.in_the_way(y, z, shift))
                return higher
        return y

    def raise_deck(self) -> None:
        """Every fourth deck has a lane less and lies three rows on: near the two ends TNT falls from half the lanes only."""
        self.shift = shift = int(self.moves % 4 == 3)
        self.heights = self.levels(shift)
        self.saved |= self.over
        self.first = self.north + 2 + 3 * shift
        eater.play(self.rcon, room=self.room(shift))
        eater.put_up(self.rcon, self.west + 2, self.heights, self.first, self.length)
        self.moves += 1

    def lower_deck(self) -> None:
        boxes = []
        for i, y in enumerate(self.heights):
            if y is None:
                continue
            z = self.first + i * eater.PITCH - 1
            last = min(z + eater.PITCH - 1, self.south - 1)
            boxes.append((self.west, y - 2, z, self.east - 1, y + 3, last))
        eater.clear(self.rcon, *boxes)
        self.heights = []

    def carts(self) -> int:
        """How many minecarts still fly with the others: a lane that is broken or stuck has fallen behind."""
        best, low, high = 0, min(self.flying()), max(self.flying())
        for _ in range(5):  # the one that is asked may be one of the lost
            asked = "@e[type=minecraft:minecart,limit=1,sort=random]"
            found = re.search(
                r"(-?[0-9.]+)d", self.rcon(f"data get entity {asked} Pos[0]")
            )
            if not found:
                return 0
            for far in (-12, 0, 12):
                box = f"x={float(found[1]) + far - 6:.1f},dx=12,y={low - 1},dy={high - low + 3},z={self.north},dz={self.a.wide}"
                said = self.rcon(f"execute if entity @e[type=minecraft:minecart,{box}]")
                best = max(best, int(said.rpartition(" ")[2]) if "Count" in said else 0)
        return best

    def wet_lanes(
        self, way: int
    ) -> list[tuple[int, int, int, int, int, list, list, int]]:
        """Where wipers can take the top off some water or lava, eastward or (``way`` -1) westward: from which x, layer,
        first row, rows, how far, which blocks have to be dug for them to start, which springs need a block, and where
        they are stopped.

        Only the bar is in the water. The engine is a layer higher and starts on the bank, two blocks behind the first
        place where the whole bar has room. A spring right behind the bar would fill up again all that the bar takes, so
        it gets a block that no slime takes along. A wiper goes only where it takes more springs than that costs. All fly at once, side by side:
        what is left of a layer would fill the rest up again. A lake goes from the top.
        """
        lakes = self.where.lakes
        box = self.world(self.where.floor, self.top[4] + 4, more=1)
        rows = {at: row[::way] for at, row in box.rows.items()}
        still = bytes(int(k in (SOURCE, LAVA)) for k in range(256))
        bits = {
            at: int.from_bytes(row.translate(still), "big") for at, row in rows.items()
        }
        solid = {
            at: int.from_bytes(row.translate(STANDS), "big") for at, row in rows.items()
        }
        runs = bytes(int(k == FLOWING) for k in range(256))
        flow = {
            at: int.from_bytes(row.translate(runs), "big") for at, row in rows.items()
        }
        self.wet = sum(n.bit_count() for (y, _), n in bits.items() if y > lakes)
        self.few = set()  # springs that no wiper is worth
        long = box.x1 - box.x0

        def there(field: dict, x: int, y: int, z: int) -> int:
            return field[y, z] >> 8 * (long - 1 - x) & 1

        def cover(y: int, z: int, wide: int, busy: int) -> tuple[int, list[tuple]]:
            """How much of the top of the water one row of wipers gets, or narrower ones where blocks stop it."""
            top, stop = 0, busy  # where another wiper flies close by
            for w in range(z, z + wide):
                top |= bits[y, w] & ~bits[y + 1, w]
            if not top:
                return 0, []
            # the slime over the bar holds on to what is beside it and over it
            for w in range(z, z + wide):
                stop |= solid[y, w] | solid[y + 1, w] | solid[y + 2, w]
            stop |= solid[y + 1, z - 1] | solid[y + 1, z + wide]
            # water a layer higher runs in front of the observers, and the wiper jams and those beside it
            for w in range(z, z + wide):
                stop |= bits[y + 1, w]
            middle = z + (wide + 1) // 2 - 1
            stop |= flow[y + 1, middle] | flow[y + 1, middle + 1]
            wet, held = top.to_bytes(long, "big"), stop.to_bytes(long, "big")
            engine = z + (wide + 1) // 2 - 1  # the first of its two rows
            out, got, end = [], 0, 0
            while (free := held.find(0, end)) >= 0:
                end = held.find(1, free)
                end = long - 1 if end < 0 else end
                x, last = wet.find(1, free, end), wet.rfind(1, free, end)
                first = min(max(x - 4, free - 2, 1), long - 11)
                if x >= 0 and last >= first + 3 and first + 6 <= end:
                    at = [(first, y + 1, engine), (first, y + 1, engine + 1)]
                    at += [(first + 1, y + 1, w) for w in range(engine, engine + 3)]
                    at += [(first + 1, y, engine + 1), (first + 1, y + 2, engine + 1)]
                    dig = [c for c in at if there(solid, *c)]
                    bar = {w: first + 2 + (w <= engine) for w in range(z, z + wide)}
                    dam = [
                        (b - 1, y, w)
                        for w, b in bar.items()
                        if there(bits, b - 1, y, w)
                    ]
                    new = (bits[y, w] & ~bits[y + 1, w] for w in bar)
                    gain = sum(
                        (
                            n & (1 << 8 * (long - b)) - 1 & -1 << 8 * (long - end)
                        ).bit_count()
                        for n, b in zip(new, bar.values(), strict=True)
                    )
                    if gain > len(dig) + len(dam):
                        got += gain - len(dig) - len(dam)
                        real = [
                            [
                                (box.x0 + i if way > 0 else box.x1 - 1 - i, *yz)
                                for i, *yz in c
                            ]
                            for c in ([(first, y, z)], dig, dam)
                        ]
                        till = min(last + 4, long - 2)  # there it is stopped
                        far = box.x0 + till if way > 0 else box.x1 - 1 - till
                        lane = (*real[0][0], wide, last - first, *real[1:], far)
                        out.append((lane, first, till + 3))
                    elif wide <= 3:
                        self.few |= {
                            (box.x0 + i if way > 0 else box.x1 - 1 - i, y, w)
                            for w in range(z, z + wide)
                            for i in range(free, end)
                            if there(bits, i, y, w) and not there(bits, i, y + 1, w)
                        }
                if end >= long - 1:
                    break
            if wide > 3:
                half = wide // 2
                some, left = cover(y, z, half, busy)
                more, right = cover(y, z + half, wide - half, busy)
                if some + more > 1.1 * got:
                    return some + more, left + right
            return got, out

        lanes, strips = [], eater.shares(self.a.wide)
        # for each strip the layers of its wipers and where they fly
        taken = {i: [] for i in range(-1, len(strips) + 1)}
        # the highest water first, over the whole width: what stays there would keep a lake under it for good
        for y in range(box.high - 3, lakes, -1):
            for i, (first, wide) in enumerate(strips):
                # in the same rows three layers lie between two wipers; next to them it is those or none
                near = [(a, b) for other, a, b in taken[i] if other - y < 3]
                near += [
                    (a, b)
                    for other, a, b in taken[i - 1] + taken[i + 1]
                    if 0 < other - y < 3
                ]
                busy = 0
                for a, b in near:
                    b = min(b, long)
                    ones = int.from_bytes(b"\1" * (b - a), "big")
                    busy |= ones << 8 * (long - b)
                for lane, start, end in cover(y, self.north + first, wide, busy)[1]:
                    lanes.append((lane, start, end))
                    taken[i].append((y, start, end))
        return apart(lanes)

    def thaw(self) -> None:
        """Takes the ice out of lakes, icebergs too: TNT in the water round them does not break them, and they stop wipers."""
        rows = self.box.rows
        wet = (y for (y, _), row in rows.items() if SOURCE in row)
        top = max(wet, default=self.where.floor)
        ice = {at[0]: 0 for at, row in rows.items() if ICE in row and at[0] <= top}
        for (y, _), row in rows.items():
            if y in ice:
                ice[y] += row.count(ICE)
        if not ice:
            return
        self.ice += sum(ice.values())
        fills = [
            f"fill {self.west} {y} {z} {self.east - 1} {y} {min(z + 255, self.south - 1)} "
            "minecraft:air replace #minecraft:ice"
            for y in ice
            for z in range(self.north, self.south, 256)
        ]
        eater.play(self.rcon, thaw=fills)
        self.fly(40)

    def wipe(self) -> int:
        """Sends out wipers as long as the water and lava get less, and says how many."""
        self.thaw()
        sent, before, way, idle = 0, None, 1, 0
        while True:
            lanes = self.wet_lanes(way)
            if before is not None:
                # a round is short, and one deep lake alone gives a few hundred
                worth = min(0.03 * before + 5, 200)
                idle = 0 if self.wet < before - worth else idle + 1
            before = self.wet if before is None else min(self.wet, before)
            if idle > 1 or not lanes:
                break  # from neither side do they get at the rest, or it comes back
            places = []
            for *_, dig, dam, _ in lanes:
                self.niches += len(dig)
                self.dams += len(dam)
                places += [f"setblock {x} {y} {z} minecraft:air" for x, y, z in dig]
                places += [f"setblock {x} {y} {z} {eater.FIRM}" for x, y, z in dam]
            eater.play(self.rcon, room=places)
            eater.wipe(self.rcon, [(*one[:4], one[-1]) for one in lanes], way)
            self.fly((max(one[4] for one in lanes) + 14) * 10)
            path = [
                (self.west, y, z, self.east - 1, y + 1, z + wide - 1)
                for _, y, z, wide, *_ in lanes
            ]
            # time stands still from here on, or what is left spreads before it is scooped
            self.rcon("tick freeze")
            self.scoop(
                {(y, w) for _, y, z, wide, *_ in lanes for w in range(z, z + wide)}
            )
            eater.clear(self.rcon, *dict.fromkeys(path))
            way = -way
            self.fly(60)  # for what still runs to run off
            self.rcon("save-all flush")
            sent += len(lanes)
        self.wiped += sent
        return sent

    def scoop(self, rows: set[tuple[int, int]]) -> None:
        """Takes the last springs out of layers that wipers went along, as a player does with a bucket."""
        self.rcon("save-all flush")
        box = self.world(self.where.floor, self.top[4] + 4)
        cells = {
            (self.west + x, y, z)
            for y, z in rows
            for x in leftovers(box.rows[y, z], box.rows[y + 1, z])
        }
        cells |= {
            (x, y, z)
            for x, y, z in self.few
            if box.rows[y, z][x - self.west : x - self.west + 1] in SPRINGS
        }
        out = [f"setblock {x} {y} {z} minecraft:air" for x, y, z in cells]
        if out:
            eater.play(self.rcon, scoop=out)
        self.scooped += len(out)

    def run(self) -> None:
        """Digs, and tells at the end what became of the walls."""
        ore = self.seen["debris"]
        why = self.dig()
        if self.heights:
            self.lower_deck()
        more = {}
        if self.a.nether:
            self.bail()  # a strip that is done may have a pool left
            self.dry_up()
            seen = bare(
                self.world(self.where.base, self.sky, more=1).rows, self.west - 1
            )
            (self.folder / "debris.json").write_text(json.dumps(seen))
            (self.folder / "debris-in-the-way.json").write_text(
                json.dumps(sorted(self.taken))
            )
        self.look()
        if self.a.nether:
            more = {
                "debris_to_be_seen": len(seen),
                "debris_in_the_way": len(self.taken),
                "debris_flown_over": len(self.saved),
                "debris_gone": ore - self.seen["debris"],
                "headroom": self.space,
            }
        broken = len(self.standing - self.wall())
        self.tell(
            "end",
            **more,
            why=why,
            decks=self.moves,
            wipers=self.wiped,
            plugged=self.plugged,
            scooped=self.scooped,
            bailed=self.bailed,
            dug_for_room=self.dug,
            dug_for_wipers=self.niches,
            blocks_behind_wipers=self.dams,
            loose=self.cleared,
            ice_taken=self.ice,
            mended=self.mended,
            decks_damaged=self.lost,
            wall=len(self.standing),
            wall_broken=broken,
        )

    def dig(self) -> str:
        a, until = self.a, time.monotonic() + 60 * self.a.minutes
        self.rcon("tick unfreeze")
        self.tell("start")
        if not a.no_moat and not a.resume:
            line = self.moat()
            self.look()
            self.tell("moat", dug=line, mended=self.mend())
        self.standing = self.wall()
        if a.nether:
            self.space = self.headroom()
            stones = self.plug()  # lava that falls from the ceiling
            self.fly(300)
            self.look()
            self.tell("headroom", dug=self.space, plugged=stones)
        if (
            wiped := self.wipe()
        ):  # before the TNT breaks lakes open that can be got at already
            self.look()
            self.tell("wiped", wipers=wiped)
        idle = 0
        while time.monotonic() < until:
            if not self.heights:
                self.raise_deck()
            if not self.flying():
                self.heights = []
                return "every strip is done"
            before = self.seen["solid"]
            self.fly(a.ticks)
            self.look()
            mended = 0 if a.no_moat else self.mend()
            layers, left = (before - self.seen["solid"]) / self.area, self.carts()
            self.tell("tnt", layers=round(layers, 2), carts=left, mended=mended)
            wet = self.seen["flowing"] > self.area * a.wet and layers < a.slow
            if left < 2 * len(self.flying()) * 0.95:
                self.lost += 1
                if self.lost > a.lost:
                    return f"{self.lost} decks lost machines"
                if not wet:
                    self.lower_deck()
                    continue
            both = zip(self.heights, self.levels(self.shift), strict=True)
            lower = (
                sum(a - (a - 12 if b is None else b) - 12 for a, b in both if a) >= 0
            )
            if layers >= a.least and not lower and not wet:
                idle = 0
                continue
            idle = 0 if layers >= a.least or lower else idle + 1
            self.lower_deck()
            wiped, plugged = self.wipe(), self.plug()
            if not wiped:  # it is as dry as it gets for now
                a.slow = min(a.slow, 0.8 * layers)
            if wiped or plugged:
                self.look()
                self.tell(
                    "wiped",
                    wipers=wiped,
                    plugged=plugged,
                    scooped=self.scooped,
                    dug_for_wipers=self.niches,
                    blocks_behind_wipers=self.dams,
                    ice_taken=self.ice,
                    dug_for_room=self.dug,
                    loose=self.cleared,
                )
            elif idle > 1:
                bailed = self.bail() if a.nether else 0
                if not bailed:
                    return "nothing more to be had"
                self.fly(300)  # for what still runs to run off
                self.look()
                self.tell("bailed", bailed=bailed)
                idle = 0
        return "out of time"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("x", type=int)
    parser.add_argument("z", type=int)
    parser.add_argument("long", type=int)
    parser.add_argument("wide", type=int)
    parser.add_argument("--nether", action="store_true", help="dig there, for debris")
    parser.add_argument("--deck", type=int, help="the first deck there: its rails' y")
    parser.add_argument("--no-moat", action="store_true", help="no line round the hole")
    parser.add_argument(
        "--no-plug", action="store_true", help="leave the springs to the wipers"
    )
    parser.add_argument(
        "--small",
        type=int,
        default=SMALL,
        help="springs in the biggest pool that gets stones; more to finish the last lakes",
    )
    parser.add_argument(
        "--resume",
        action="store_true",
        help="go on with a hole that has its line already",
    )
    parser.add_argument("--ticks", type=int, default=4000, help="between two looks")
    parser.add_argument("--minutes", type=float, default=30)
    parser.add_argument(
        "--least",
        type=float,
        default=0.5,
        help="layers a look, or the deck gives way to wipers",
    )
    parser.add_argument(
        "--wet",
        type=float,
        default=0.05,
        help="so much flowing water for each block of ground ...",
    )
    parser.add_argument(
        "--slow",
        type=float,
        default=3.5,
        help="... with fewer layers a look than this: send wipers",
    )
    parser.add_argument(
        "--lost",
        type=int,
        default=4,
        help="decks that may lose machines and be put up again",
    )
    dig = Dig(parser.parse_args())
    dig.run()


if __name__ == "__main__":
    main()
