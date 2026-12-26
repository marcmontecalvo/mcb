"""Digs a hole down to bedrock with the world eater, and writes down how it goes.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/dig-perimeter.py X0 Z0 --length 96 --lanes 16 [--ticks 4000] [--minutes 30]

A deck of machines flies back and forth at one height and drops TNT. TNT falls some 70 blocks before it goes off, so when
the floor is that far down the deck is taken away and put up again ``CLEARANCE`` over the highest block left. TNT breaks
nothing under water: when a deck gets no further, wipers go along the layers that have water or lava, from the top one down
as long as no more than a few lanes are blocked. What the machines need at the ends of the hole is cleared for them.
"""

import argparse
import importlib.util
import json
import time
from pathlib import Path

from live_common import results_folder
from rcon import Rcon
from region_blocks import AIR, FLOWING, LAVA, SOURCE, Box

from mclab.paths import SERVER

CLEARANCE, FALL = 25, 66
FLOOR = -59  # over it there is no bedrock
STANDS = bytes(int(k not in (AIR, SOURCE, FLOWING, LAVA)) for k in range(256))

spec = importlib.util.spec_from_file_location("world_eater", Path(__file__).with_name("world-eater.py"))
eater = importlib.util.module_from_spec(spec)
spec.loader.exec_module(eater)


class Dig:
    def __init__(self, a):
        self.a, self.rcon = a, Rcon()
        self.south = a.z + a.lanes * eater.PITCH
        self.area = a.length * (self.south - a.z)
        self.deck, self.flown, self.sprinted, self.moves, self.wiped = None, 0, 0.0, 0, 0
        self.folder = results_folder()
        self.folder.mkdir(parents=True, exist_ok=True)
        self.log = (self.folder / "dig.jsonl").open("a")
        print(f"LOG {self.folder / 'dig.jsonl'}", flush=True)
        self.look()

    def look(self) -> None:
        self.rcon("save-all flush")
        a = self.a
        top = 200 if self.deck is None else self.deck - 2
        self.box = Box(SERVER / "world", a.x, a.z, a.x + a.length, self.south, -64, top)
        self.seen = self.box.counts()
        self.top = self.box.tops(10, 50, 90, 99, 100)

    def tell(self, what: str, **more) -> None:
        kinds = {k: v for k, v in self.seen.items() if k not in ("air", "bedrock") and v}
        line = {"did": what, "ticks": self.flown, "sprint_s": round(self.sprinted), "deck": self.deck, **more, **kinds, "tops": self.top}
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

    def ends(self, low: int, high: int) -> list[str]:
        """Room for the machines in the walls at the two ends of the hole."""
        a, out = self.a, []
        for west, east in ((a.x - 7, a.x + 8), (a.x + a.length - 4, a.x + a.length + 9)):
            for z in range(a.z - 2, self.south + 2, 128):
                to = min(z + 127, self.south + 1)
                out.append(f"fill {west} {low} {z} {east} {high} {to} minecraft:air strict")
        return out

    def clear(self, low: int, high: int) -> None:
        a = self.a
        eater.clear(self.rcon, (a.x - 12, low, a.z - 4), (a.x + a.length + 12, high, self.south + 4))

    def raise_deck(self) -> None:
        self.deck = max(self.top[4], FLOOR) + CLEARANCE
        eater.play(self.rcon, ends=self.ends(self.deck - 3, self.deck + 1))
        eater.put_up(self.rcon, self.a.x, self.deck, self.a.z, self.a.length, self.a.lanes)
        self.moves += 1

    def lower_deck(self) -> None:
        self.clear(self.deck - 2, self.deck)
        self.deck = None

    def carts(self) -> int:
        said = self.rcon("execute if entity @e[type=minecraft:minecart]")
        return int(said.rpartition(" ")[2]) if "Count" in said else 0

    def reach(self, y: int) -> tuple[int, int]:
        """How much of the water and lava in layer ``y`` wipers get to before something stops them, and how much there is."""
        got = there = 0
        for z in range(self.a.z, self.south, eater.WIDE):
            lane = range(z, min(z + eater.WIDE, self.south))
            stops = [
                at
                for level in (y, y + 1)
                for w in lane
                if (at := self.box.rows.get((level, w), b"").translate(STANDS).find(1)) >= 0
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
            eater.play(self.rcon, ends=self.ends(y, y + 1))
            eater.wipe(self.rcon, self.a.x, y, self.a.z, -(-(self.south - self.a.z) // eater.WIDE))
            self.fly((self.a.length + 14) * 10)
            self.clear(y, y + 1)
            done.append(y)
        self.wiped += len(done)
        return done

    def run(self) -> str:
        a, until = self.a, time.monotonic() + 60 * self.a.minutes
        self.rcon("tick unfreeze")
        self.tell("start")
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
                return f"{2 * a.lanes - left} minecarts are gone"
            deep = self.top[1] <= self.deck - FALL
            if layers >= a.least and not deep:
                continue
            idle = 0 if layers >= a.least else idle + 1
            lower = max(self.top[4], FLOOR) + CLEARANCE < self.deck - 3
            self.lower_deck()
            wiped = self.wipe()
            if wiped:
                self.look()
                self.tell("wiped", layers_wiped=wiped)
            elif idle > 1 and not lower:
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
    parser.add_argument("--least", type=float, default=0.5, help="layers a look, or the deck gives way to wipers")
    parser.add_argument("--share", type=float, default=0.5, help="of a layer's water that wipers have to get at")
    dig = Dig(parser.parse_args())
    why = dig.run()
    dig.tell("end", why=why, decks=dig.moves, layers_wiped=dig.wiped)


if __name__ == "__main__":
    main()
