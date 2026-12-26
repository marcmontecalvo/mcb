# ruff: noqa: E501
"""Digs a hole down to bedrock with the world eater, and writes down how it goes.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/dig-perimeter.py X0 Z0 --length 96 --lanes 16 [--ticks 4000] [--minutes 30]

A deck of machines flies back and forth at one height and drops TNT. TNT falls some 70 blocks before it goes off, so when
the floor is that far down the deck is taken away and put up again ``CLEARANCE`` over the highest block left. TNT breaks
nothing under water: when a deck gets no further, wipers go along the layers that have water or lava, from the top one down
as long as no more than a few lanes are blocked. Two things are done by command, as a player would by hand, and counted:
room for the machines is cleared where they stand and turn, and springs in the walls round the hole are plugged.
"""

import argparse
import importlib.util
import json
import re
import time
from pathlib import Path

from live_common import results_folder
from rcon import Rcon
from region_blocks import AIR, FLOWING, LAVA, SOURCE, Box

from mclab.paths import SERVER

CLEARANCE, FALL = 25, 66
EDGE = 4  # the outermost blocks, which the TNT does not all reach
FLOOR = -59  # over it there is no bedrock
STANDS = bytes(int(k not in (AIR, SOURCE, FLOWING, LAVA)) for k in range(256))

spec = importlib.util.spec_from_file_location(
    "world_eater", Path(__file__).with_name("world-eater.py")
)
eater = importlib.util.module_from_spec(spec)
spec.loader.exec_module(eater)


class Dig:
    def __init__(self, a):
        self.a, self.rcon = a, Rcon()
        self.south = a.z + a.lanes * eater.PITCH
        self.area = a.length * (self.south - a.z)
        self.deck, self.flown, self.sprinted, self.moves, self.wiped = (
            None,
            0,
            0.0,
            0,
            0,
        )
        self.cleared = self.plugged = self.lost = 0
        self.folder = results_folder()
        self.folder.mkdir(parents=True, exist_ok=True)
        self.log = (self.folder / "dig.jsonl").open("a")
        print(f"LOG {self.folder / 'dig.jsonl'}", flush=True)
        self.look()

    def look(self) -> None:
        self.rcon("save-all flush")
        a = self.a
        top = 200 if self.deck is None else self.deck - 3
        self.box = Box(SERVER / "world", a.x, a.z, a.x + a.length, self.south, -64, top)
        self.seen = self.box.counts()
        self.top = self.box.tops(10, 50, 95, 99, 100, inset=EDGE)

    def tell(self, what: str, **more) -> None:
        kinds = {
            k: v for k, v in self.seen.items() if k not in ("air", "bedrock") and v
        }
        line = {
            "did": what,
            "ticks": self.flown,
            "sprint_s": round(self.sprinted),
            "deck": self.deck,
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

    def room(self, low: int, high: int) -> list[str]:
        """Room for the machines along the walls of the hole. Water hears of it, or it would stay when its spring goes."""
        a, out = self.a, []
        for west, east in (
            (a.x - 7, a.x + 8),
            (a.x + a.length - 4, a.x + a.length + 9),
        ):
            for z in range(a.z - 2, self.south + 2, 128):
                to = min(z + 127, self.south + 1)
                out.append(f"fill {west} {low} {z} {east} {high} {to} minecraft:air")
        for north, south in ((a.z - 2, a.z + 4), (self.south - 6, self.south + 1)):
            out.append(
                f"fill {a.x} {low} {north} {a.x + a.length} {high} {south} minecraft:air"
            )
        return out

    def loose(self, low: int, high: int) -> list[str]:
        """Takes single blocks that were left hanging out of the way of a deck."""
        a, out = self.a, []
        for (y, z), row in self.box.rows.items():
            if low <= y <= high:
                out += [
                    f"setblock {a.x + x} {y} {z} minecraft:air strict"
                    for x, k in enumerate(row)
                    if STANDS[k]
                ]
        self.cleared += len(out)
        return out

    def plug(self) -> int:
        """Puts a stone into every spring that runs round the hole, in its walls and in the caves behind them."""
        a, edge, deep = self.a, 48, FLOOR - 1
        box = Box(
            SERVER / "world",
            a.x - edge,
            a.z - edge,
            a.x + a.length + edge,
            self.south + edge,
            deep,
            128,
        )
        out = []
        for (y, z), row in box.rows.items():
            inside = a.z <= z < self.south
            for liquid in (SOURCE, LAVA):
                x = row.find(liquid)
                while x >= 0:
                    beside = [
                        box.rows.get(at, b"")[x : x + 1]
                        for at in ((y - 1, z), (y, z - 1), (y, z + 1))
                    ]
                    beside += [row[x - 1 : x], row[x + 1 : x + 2]]
                    if not (inside and edge <= x < edge + a.length) and any(
                        k and k[0] == FLOWING for k in beside
                    ):
                        out.append(f"setblock {box.x0 + x} {y} {z} {eater.STONE}")
                    x = row.find(liquid, x + 1)
        if out:
            eater.play(self.rcon, plug=out)
        self.plugged += len(out)
        return len(out)

    def clear(self, low: int, high: int) -> None:
        a = self.a
        eater.clear(
            self.rcon,
            (a.x - 12, low, a.z - 4),
            (a.x + a.length + 12, high, self.south + 4),
        )

    def lowest(self) -> int:
        """How low a deck can fly: far enough over the ground from what goes off there, where little is left hanging."""
        least = max(self.top[2], FLOOR) + CLEARANCE
        if least + 12 > self.box.high:
            return least
        hanging = {
            y: sum(
                sum(self.box.rows[y, z].translate(STANDS))
                for z in range(self.box.z0, self.box.z1)
            )
            for y in range(least - 6, least + 12)
        }
        return min(
            range(least, least + 10),
            key=lambda y: sum(hanging[n] for n in range(y - 6, y + 2)),
        )

    def raise_deck(self) -> None:
        self.deck = self.lowest()
        ready = self.loose(self.deck - 3, self.deck + 1) + self.room(
            self.deck - 3, self.deck + 1
        )
        eater.play(self.rcon, room=ready)
        eater.put_up(
            self.rcon, self.a.x, self.deck, self.a.z, self.a.length, self.a.lanes
        )
        self.moves += 1

    def lower_deck(self) -> None:
        self.clear(self.deck - 2, self.deck)
        self.deck = None

    def carts(self) -> int:
        """How many minecarts still fly with the others: a lane that is broken or stuck has fallen behind."""
        where = self.rcon(
            "data get entity @e[type=minecraft:minecart,limit=1,sort=arbitrary] Pos[0]"
        )
        found = re.search(r"(-?[0-9.]+)d", where)
        if not found:
            return 0
        best = 0
        for x in (float(found[1]), *(float(found[1]) + d for d in (-12, 12))):
            box = f"x={x - 6:.1f},dx=12,y={self.deck - 1},dy=3,z={self.a.z - 9},dz={self.south - self.a.z + 18}"
            said = self.rcon(f"execute if entity @e[type=minecraft:minecart,{box}]")
            best = max(best, int(said.rpartition(" ")[2]) if "Count" in said else 0)
        return best

    def reach(self, y: int) -> tuple[int, int]:
        """How much of the water and lava in layer ``y`` wipers get to before something stops them, and how much there is."""
        got = there = 0
        for z in range(self.a.z, self.south, eater.WIDE):
            lane = range(z, min(z + eater.WIDE, self.south))
            stops = [
                at
                for level in (y, y + 1)
                for w in lane
                if (at := self.box.rows.get((level, w), b"").translate(STANDS).find(1))
                >= 0
            ]
            end = min(stops, default=self.a.length)
            for w in lane:
                row = self.box.rows[y, w]
                got += row.count(SOURCE, 0, end) + row.count(LAVA, 0, end)
                there += row.count(SOURCE) + row.count(LAVA)
        return got, there

    def wipe(self) -> list[int]:
        """Wipes the layers in which most of the water can be got at, from the top down, and gives them."""
        done = []
        for y in range(min(self.top[4], self.box.high - 3), FLOOR - 1, -1):
            got, there = self.reach(y)
            if there and got < self.a.share * there:
                if there > self.area * 0.002:
                    break
                continue
            if not there:
                continue
            eater.play(
                self.rcon, room=self.room(y, y + 2)
            )  # slime would hold on to a ceiling
            eater.wipe(
                self.rcon,
                self.a.x,
                y,
                self.a.z,
                -(-(self.south - self.a.z) // eater.WIDE),
            )
            self.fly((self.a.length + 14) * 10)
            self.clear(y, y + 1)
            done.append(y)
        self.wiped += len(done)
        return done

    def run(self) -> str:
        a, until = self.a, time.monotonic() + 60 * self.a.minutes
        self.rcon("tick unfreeze")
        self.tell("start")
        if self.plug():
            self.look()
        idle = 0
        while time.monotonic() < until:
            if self.deck is None:
                self.raise_deck()
            before = self.seen["solid"]
            self.fly(a.ticks)
            self.look()
            layers, left = (before - self.seen["solid"]) / self.area, self.carts()
            self.tell("tnt", layers=round(layers, 2), carts=left)
            if left < 2 * a.lanes:
                self.lost += 1
                if self.lost > a.lost:
                    return f"{self.lost} decks lost machines"
                self.lower_deck()
                continue
            deep = self.top[1] <= self.deck - FALL
            lower = self.lowest() <= self.deck - 12
            if layers >= a.least and not (deep and lower):
                idle = 0
                continue
            idle = 0 if layers >= a.least or lower else idle + 1
            self.lower_deck()
            plugged, wiped = self.plug(), self.wipe()
            if wiped or plugged:
                self.look()
                self.tell("wiped", layers_wiped=wiped, plugged=plugged)
            elif idle > 1:
                return "nothing more to be had"
        return "out of time"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("x", type=int)
    parser.add_argument("z", type=int)
    parser.add_argument("--length", type=int, default=96)
    parser.add_argument("--lanes", type=int, default=16)
    parser.add_argument("--ticks", type=int, default=4000, help="between two looks")
    parser.add_argument("--minutes", type=float, default=30)
    parser.add_argument(
        "--least",
        type=float,
        default=0.5,
        help="layers a look, or the deck gives way to wipers",
    )
    parser.add_argument(
        "--share",
        type=float,
        default=0.5,
        help="of a layer's water that wipers have to get at",
    )
    parser.add_argument(
        "--lost",
        type=int,
        default=4,
        help="decks that may lose machines and be put up again",
    )
    dig = Dig(parser.parse_args())
    why = dig.run()
    dig.tell(
        "end",
        why=why,
        decks=dig.moves,
        layers_wiped=dig.wiped,
        plugged=dig.plugged,
        loose=dig.cleared,
        decks_damaged=dig.lost,
    )


if __name__ == "__main__":
    main()
