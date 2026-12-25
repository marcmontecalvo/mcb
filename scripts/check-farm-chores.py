# ruff: noqa: E501
"""Live check: farms fill their chests by growing, and idle survival bots empty them unasked.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-farm-chores.py --origin X Y Z [--only kelp mob order cane]

Each case has a farm and a bot of its own, 200 blocks apart, and all run at the same time. Nobody puts anything into a farm's chest:
only the plants' growth is sped up (``--random-ticks``; the game's own is 3). The bot is told once where the harvest goes, and after
that nobody asks it for anything. In ``mob`` a husk comes at it while it carries the harvest, and in ``order`` it is sent
elsewhere; both have to end with the harvest in the store. It takes some 10 to 15 minutes, since the last hopper of a farm moves two and
a half items a second and a bot goes from three quarters full. On a server of its own only (docs/LAB_OPERATIONS.md, "Several servers at once").
"""

import argparse
import importlib.util
import json
import sys
import time
import uuid
from pathlib import Path

from live_common import count, finish, record_crash, results_folder

from mclab.paths import INSTANCE, LAB_INSTANCE

CASES = {
    "kelp": "kelp_farm",
    "mob": "kelp_farm",
    "order": "kelp_farm",
    "cane": "sugar_cane_farm",
}
CROPS = {"kelp_farm": "minecraft:kelp", "sugar_cane_farm": "minecraft:sugar_cane"}
APART = 200  # farther than a bot goes for a farm, and than one keeps chunks loaded for another
STORE = [-24, 0, 1]  # from the farm: far enough to be met on the way
NORMAL_PACE = 3
LEAST = 64 * 20  # three quarters of a chest
KIT = [
    {"item": "minecraft:iron_sword", "count": 1},
    {"item": "minecraft:cooked_beef", "count": 16},
]


def redstone():
    """``check-redstone.py`` has the jobs and the lab's requests."""
    path = Path(__file__).with_name("check-redstone.py")
    spec = importlib.util.spec_from_file_location("check_redstone", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class Case:
    """One bot and its farm. ``watch`` is called over and over until ``over``."""

    def __init__(self, tools, live, folder: Path, name: str, origin: list[int]):
        self.tools, self.folder, self.name = tools, folder, name
        self.device = CASES[name]
        self.crop = CROPS[self.device]
        self.origin = origin
        self.start = [origin[0] - 4, origin[1], origin[2] + 1]
        self.store = [a + b for a, b in zip(origin, STORE, strict=True)]
        self.bot = live.Bot(folder, f"F_{name}_{uuid.uuid4().hex[:4]}", self.start)
        self.chores: list[dict] = []
        self.seen = 0
        self.disturbed = self.over = False
        self.began = self.first = None

    def kit(self, **fields):
        self.tools.lab_kit(self.folder, player=self.bot.name, **fields)

    def prepare(self, pace: int):
        self.bot.enter(first=True)
        self.kit(gamemode="creative", random_ticks=NORMAL_PACE)
        built = self.tools.run_job(
            self.bot,
            "creative_build",
            device=self.device,
            origin=self.origin,
            margin=0,
        )
        if built["status"] != "DONE":
            raise RuntimeError(f"{self.name}: not built {built['state']}")
        chest = [{"offset": STORE_FROM_START, "state": "minecraft:chest[facing=east]"}]
        self.kit(
            at=self.start, home=True, place=chest, inventory=KIT, gamemode="survival"
        )
        self.kit(random_ticks=pace)

    def tell_where(self):
        """The one thing asked of it: the first pieces that grew go to the store."""
        for _ in range(20):
            told = self.tools.run_job(
                self.bot,
                "run_device",
                device=self.device,
                do="empty",
                origin=self.origin,
                into=self.store,
            )
            if told["state"]["moved"]:
                self.first = told["state"]["moved"]
                self.began = time.monotonic()
                self.seen = len(self.bot.bridge.events)
                return
            time.sleep(1)
        raise RuntimeError(f"{self.name}: nothing grew {told}")

    def carried(self) -> int:
        return count(self.bot.bridge.http("/state")["body"]["inventory"], self.crop)

    def watch(self):
        self.bot.beat()
        for event in self.bot.bridge.events[self.seen :]:
            if event["type"] in ("chore", "chore_end", "defense", "defense_end"):
                self.chores.append(
                    {"type": event["type"], "tick": event["tick"], **event["data"]}
                )
                print(
                    f"{self.minutes():5.1f} min  {self.name}: {event['type']} {event['data'].get('do', '')} {event['data'].get('end', '')} {event['data'].get('outcome', '')}",
                    flush=True,
                )
        self.seen = len(self.bot.bridge.events)
        if not self.disturbed and self.name in ("mob", "order"):
            if self.carried() >= LEAST:
                self.disturb()
        # over once a round ended by itself with something taken out, and nothing cut it short before that was due to
        last = self.chores[-1] if self.chores else {}
        due = self.disturbed or self.name not in ("mob", "order")
        self.over = due and last.get("end") == "done" and bool(last.get("outcome"))

    def disturb(self):
        self.disturbed = True
        print(f"{self.minutes():5.1f} min  {self.name}: disturbed", flush=True)
        if self.name == "mob":
            husk = {"entity": "minecraft:husk", "offset": [-5, 0, 0], "awake": True}
            self.kit(summon=[husk])
            return
        there = [self.start[0], self.start[1], self.start[2] + 30]
        self.tools.run_job(self.bot, "goto", target={"pos": there}, radius=2)

    def minutes(self) -> float:
        return (time.monotonic() - self.began) / 60

    def stored(self) -> int:
        """What the store holds, as the bot sees it when it opens it."""
        box = self.bot.bridge
        payload = box.send("container", pos=self.store, action="peek")
        done = box.acknowledge(payload, "container_done")
        return count(done["data"]["contents"], self.crop)

    def judge(self, record):
        ends = [c for c in self.chores if c["type"] == "chore_end"]
        last = ends[-1] if ends else {}
        record(f"{self.name}: emptied unasked", self.over, last.get("outcome", ends))
        if self.name in ("mob", "order"):
            why = {"mob": "threat", "order": "new_order"}[self.name]
            cut = any(e["end"] == why for e in ends)
            record(f"{self.name}: cut short", cut, [e["end"] for e in ends])
            went_on = any(
                c["type"] == "chore" and c["do"] == "deliver" for c in self.chores
            )
            record(f"{self.name}: went on with it", went_on, last.get("do"))
        left = self.carried()
        record(f"{self.name}: nothing left in the bag", left == 0, left)
        self.tools.run_job(
            self.bot, "goto", target={"pos": self.store}, radius=2
        )  # to where it can open it
        stored = self.stored()
        record(f"{self.name}: in the store", stored >= LEAST, stored)


STORE_FROM_START = [STORE[0] + 4, STORE[1], STORE[2] - 1]


def parse(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument("--only", nargs="+", choices=list(CASES), default=list(CASES))
    parser.add_argument("--random-ticks", type=int, default=3000)
    parser.add_argument("--minutes", type=float, default=25)
    return parser.parse_args(argv)


def main() -> int:
    args = parse()
    if INSTANCE.name == LAB_INSTANCE:
        print("What it builds stays: set MCLAB_INSTANCE to a server of your own")
        return 2
    tools = redstone()
    live = tools.live_build()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    print(f"-> {folder}", flush=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    x, y, z = args.origin
    cases = [
        Case(tools, live, folder, name, [x + i * APART, y, z])
        for i, name in enumerate(args.only)
    ]
    try:
        live.start_server()
        for case in cases:
            case.prepare(args.random_ticks)
            for other in cases:
                if other.bot.bridge is not None:
                    other.bot.beat()
        for case in cases:
            case.tell_where()
        deadline = time.monotonic() + args.minutes * 60
        told = time.monotonic()
        while not all(c.over for c in cases) and time.monotonic() < deadline:
            for case in cases:
                case.watch()
            if time.monotonic() - told >= 60:
                told = time.monotonic()
                tick = cases[0].bot.bridge.http("/state")["tick"]
                print(f"{time.strftime('%H:%M:%S')} tick {tick}", flush=True)
            time.sleep(0.25)
        for case in cases:
            case.judge(record)
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        (folder / "chores.json").write_text(
            json.dumps({c.name: c.chores for c in cases}, indent=1), "utf-8"
        )
        for case in cases:
            case.bot.leave()
    return finish(folder, rows, "check-farm-chores")


if __name__ == "__main__":
    sys.exit(main())
