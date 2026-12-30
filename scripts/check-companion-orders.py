# ruff: noqa: E501
"""Live check: what a player tells a companion all day, by ``/mcb`` and in words, in a normal world.

Needs a play instance (``MCLAB_INSTANCE``) with ``enable-rcon=true``, its companion host up, and ``Steve`` on the allowlist
of ``config/companion.json``: a scripted player of that name gives the orders. The cases run in order. ``course`` is the
long follow: the leader goes over natural ground as fast as a person walks, climbs and swims, with pauses, and the report is how far behind the bot was.
"""

import argparse
import math
import re
import sys
import time
from pathlib import Path

from rcon import Rcon

from mclab import event_log
from mclab.paths import ROOT

BOT, LEADER = "MCBot", "Steve"
CASES = (
    "come",
    "follow",
    "stay",
    "places",
    "give",
    "fetch",
    "store",
    "resume",
    "words",
    "death",
    "course",
)
TOLD = ["player_command", "bot_said", "chat_turn"]
WALK, SWIM = 4.3, 2.2  # blocks a second
JUMP_S = 0.3  # what a block up costs besides
STEP_S, PAUSE_S = 0.1, 3
FAR = 8.0  # blocks behind the leader that count as left behind
LOST = 48.0  # past 64 the bot sees nobody: it must not come near that


class Check:
    def __init__(self):
        self.rcon, self.rows = Rcon(30), []

    # ---- the game

    def run(self, command: str) -> str:
        return self.rcon(command).strip()

    def order(self, text: str) -> str:
        """``/mcb <text>`` of the leader: the line they are answered with."""
        seen = self.latest()
        self.run(f"execute as {LEADER} at {LEADER} run mcb {text}")
        return self.until(lambda: self.said("player_command", seen, "answer"), 5) or ""

    def ask(self, text: str) -> str:
        """The same in words: what the bot says to it."""
        seen = self.latest()
        self.run(f"execute as {LEADER} at {LEADER} run mcb ask {text}")
        return self.until(lambda: self.said("chat_turn", seen, "reply"), 25) or ""

    def heard(self, words: str, seen: int, within: float) -> str | None:
        """What the bot says of its own accord, once it has these words."""
        return self.until(
            lambda: next(
                (s for s in self.lines("bot_said", seen, "text") if words in s), None
            ),
            within,
        )

    def where(self, name: str) -> tuple[float, ...]:
        found = re.findall(r"(-?[\d.]+)d", self.run(f"data get entity {name} Pos"))
        return tuple(float(n) for n in found) if len(found) == 3 else (math.nan,) * 3

    def gap(self) -> float:
        return math.dist(self.where(BOT), self.where(LEADER))

    def count(self, name: str, item: str) -> int:
        found = re.search(r"Found (\d+)", self.run(f"clear {name} {item} 0"))
        return int(found.group(1)) if found else 0

    def has(self, item: str, count: int) -> bool:
        """The leader has them, or they lie at their feet: a person takes the step, this one does not."""
        lying = f'execute at {LEADER} if entity @e[type=item,distance=..2,nbt={{Item:{{id:"minecraft:{item}",count:{count}}}}}]'
        return self.count(LEADER, item) >= count or "passed" in self.run(lying)

    def surface(self, x: float, z: float) -> None:
        self.run(
            f"execute positioned {x} 0 {z} positioned over motion_blocking_no_leaves run tp {LEADER} ~ ~ ~"
        )

    # ---- the log

    @staticmethod
    def log() -> Path:
        return sorted((ROOT / "results/companion-host").glob("2*/events.sqlite3"))[
            -1
        ].parent

    def latest(self) -> int:
        time.sleep(0.6)  # the log is written twice a second
        last = event_log.tail(
            self.log(), 1, kinds=TOLD
        )  # a row of anything else may stand for many
        return last[0]["sequence"] if last else 0

    def lines(self, kind: str, after: int, key: str) -> list[str]:
        found = event_log.records(self.log(), kinds=[kind], since_seq=after + 1)
        return [v for r in found if (v := r["payload"]["data"].get(key)) is not None]

    def said(self, kind: str, after: int, key: str) -> str | None:
        return next(iter(self.lines(kind, after, key)), None)

    @staticmethod
    def until(ready, within: float):
        end = time.monotonic() + within
        while time.monotonic() < end:
            if found := ready():
                return found
            time.sleep(0.25)
        return None

    # ---- the cases

    def record(self, case: str, ok, detail) -> None:
        print(f"RESULT {case} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        self.rows.append(bool(ok))

    def near(self, within: float, blocks: float = 5.5) -> bool:
        return bool(self.until(lambda: self.gap() <= blocks, within))

    def apart(self, blocks: int = 14) -> None:
        self.order("stop")
        x, _, z = self.where(BOT)
        self.surface(x + blocks, z)
        time.sleep(0.5)

    def come(self):
        self.apart()
        answer = self.order("come")
        self.record("come", self.near(20) and "come to you" in answer, answer)

    def follow(self):
        self.apart()
        answer = self.order("follow")
        beside = self.near(20)
        x, _, z = self.where(LEADER)
        self.surface(x, z + 16)
        self.record("follow", beside and self.near(20), answer)

    def stay(self):
        self.order("come")
        self.near(20)
        answer, post = self.order("stay"), self.where(BOT)
        self.apart_leader()
        time.sleep(3)
        still = math.dist(post, self.where(BOT))
        self.record(
            "stay", still < 2 and "stay here" in answer, f"{answer}; moved {still:.1f}"
        )

    def apart_leader(self):
        x, _, z = self.where(LEADER)
        self.surface(x - 14, z)

    def places(self):
        named = self.order("remember Test Spot")
        x, y, z = self.where(LEADER)
        listed = self.order("places")
        self.surface(x + 16, z)
        self.order("goto test spot")
        there = self.until(lambda: math.dist(self.where(BOT), (x, y, z)) < 4, 25)
        gone = self.order("forget test spot")
        self.record(
            "places",
            there and "test spot" in listed and "forgot" in gone,
            f"{named} | {listed} | {gone}",
        )

    def give(self):
        self.apart(10)
        self.run(f"clear {LEADER}")
        self.run(f"give {BOT} oak_planks 20")
        seen = self.latest()
        answer = self.order("give oak_planks 7")
        got = self.until(lambda: self.has("oak_planks", 7), 25)
        line = self.heard("Here you go", seen, 5)
        none = self.order("give diamond 1")
        why = self.heard("no diamond", seen, 8)
        self.record("give", got and why, f"{answer} | {line} | {none} | {why}")

    def fetch(self):
        self.run(f"clear {LEADER}")
        self.run(f"clear {BOT} dirt")
        answer = self.order("fetch dirt 4")
        got = self.until(lambda: self.has("dirt", 4), 60)
        self.record("fetch", got, f"{answer}; has {self.count(LEADER, 'dirt')}")

    def store(self):
        self.order("stop")
        self.run(f"clear {BOT}")
        self.run(f"give {BOT} cobblestone 70")
        self.run(f"give {BOT} iron_pickaxe")
        self.run(f"give {BOT} bread 3")
        x, y, z = (math.floor(v) for v in self.where(LEADER))
        self.run(f"setblock {x + 2} {y} {z} chest")
        self.order("remember base")
        carried, answer = self.order("inventory"), self.order("store")
        gone = self.until(lambda: self.count(BOT, "cobblestone") == 0, 40)
        kept = self.count(BOT, "iron_pickaxe") == 1 and self.count(BOT, "bread") == 3
        stored = "cobblestone" in self.run(f"data get block {x + 2} {y} {z} Items")
        self.record(
            "store",
            gone and kept and stored,
            f"{carried} | {answer} | {self.order('status')}",
        )

    def resume(self):
        self.apart(24)
        self.order("come")
        time.sleep(1)
        stopped = self.order("stop")
        time.sleep(1)
        away = self.gap()
        answer = self.order("resume")
        self.record(
            "resume",
            away > 6 and self.near(25),
            f"{stopped} at {away:.0f} blocks | {answer}",
        )

    def words(self):
        self.apart()
        come = self.ask("come here please")
        near = self.near(20)
        doing, why = self.ask("what are you doing?"), self.ask("why are you stuck?")
        bag, stay = self.ask("what do you have?"), self.ask("stay here")
        follow = self.ask("follow me")
        self.record(
            "words",
            near and come == "On my way." and follow == "Right behind you.",
            " | ".join((come, doing, why, bag, stay, follow)),
        )

    def death(self):
        self.apart(20)
        self.order("follow")
        self.near(20)
        seen = self.latest()
        self.run(f"kill {BOT}")
        time.sleep(2)
        back = self.near(60)
        self.record(
            "death",
            back and "follow" in self.order("status"),
            f"{self.heard('died', seen, 3)} | {self.order('status')}",
        )

    def course(self, blocks: int = 160):
        """A square of natural ground, with a stop of three seconds at every corner."""
        self.run("time set day")
        self.run("difficulty peaceful")  # the walk is measured, not a fight on the way
        self.order("follow")
        self.near(30)
        x, y, z = self.where(LEADER)
        x, z, gaps, due = math.floor(x), math.floor(z), [], time.monotonic()
        for dx, dz in ((1, 0), (0, 1), (-1, 0), (0, -1)):
            for _ in range(blocks // 4):
                x, z = x + dx, z + dz
                self.surface(x + 0.5, z + 0.5)
                low, y = y, self.where(LEADER)[1]
                wet = "passed" in self.run(
                    f"execute at {LEADER} if block ~ ~-1 ~ water"
                )
                # as long as it takes a person: swimming, or a jump for each block up
                due += 1 / (SWIM if wet else WALK) + JUMP_S * max(0.0, y - low)
                while True:
                    gaps.append(self.gap())
                    if time.monotonic() >= due:
                        break
                    time.sleep(STEP_S)
            due = time.monotonic() + PAUSE_S
            while time.monotonic() < due:
                gaps.append(self.gap())
                time.sleep(STEP_S)
        self.run("difficulty normal")
        behind = 100 * sum(g > FAR for g in gaps) / len(gaps)
        self.record("course", self.near(30) and max(gaps) < LOST,
                    f"{blocks} blocks: mean gap {sum(gaps) / len(gaps):.1f}, most {max(gaps):.1f}, over {FAR:.0f} blocks {behind:.0f}% of the time")  # fmt: skip


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", nargs="+", choices=CASES, default=CASES)
    asked = parser.parse_args(argv).only
    check = Check()
    if math.isnan(check.where(LEADER)[0]):
        check.run(f"player {LEADER} spawn at 8 100 8")
        time.sleep(4)
    check.run(f"gamemode creative {LEADER}")
    for case in asked:
        getattr(check, case)()
    print(f"{sum(check.rows)} of {len(check.rows)} passed")
    return 0 if all(check.rows) else 1


if __name__ == "__main__":
    sys.exit(main())
