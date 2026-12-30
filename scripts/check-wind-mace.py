"""How well a bot launches itself on a wind charge into a mace smash on another bot.

Pairs of companion bots duel on stone floors of their own (one pair a floor, in
parallel). The attacker carries a mace, wind charges, an iron sword and a shield and
gets an ``attack`` order at the other bot, in iron armor like itself; the target
stands still, runs (``goto`` legs round the floor), fights back with a sword and a
shield (``shield``), or stands with its shield held up at the attacker (``guard``).
Each trial ends with a death or after --seconds. Launches and swings are the fight's
own ``smash_log``; what landed is read off the server beside it (rcon: health and
height of both), with the time from leaving the ground to the blow.

Needs a server of its own with a companion host and ``enable-rcon=true``
(docs/LAB_OPERATIONS.md, "Several servers at once"); it writes floors at x 1000,
y 99, z 1000 and up, so never run it on a world anyone keeps.

    MCLAB_INSTANCE=arena-wind uv run --locked python scripts/check-wind-mace.py \\
        --target still,run,shield --mace plain,breacher --trials 8 --pairs 4

--weapon says what the attacker is ordered to use: mace (the default), iron_sword (the
same kit without the launch, to compare against), or free (the bot picks). Several take
turns, on the same floors. --axe gives the attacker an iron axe too, which takes a
shield down (for ``guard``).
Writes results/companion/wind-mace/<UTC stamp>.json and prints a row per case.
"""

import argparse
import itertools
import json
import math
import re
import statistics
import sys
import threading
import time
from datetime import UTC, datetime
from pathlib import Path

from rcon import Rcon

from mclab.companion_api import ApiClient

ROOT = Path(__file__).resolve().parents[1]
FLOOR_Y, HALF, APART, START = 100, 30, 100, 10
TARGETS = ("still", "run", "shield", "guard")
MACES = {
    "plain": "mace",
    "breacher": "mace[enchantments={density:4,wind_burst:2}]",
}
ARMOR = {
    "head": "iron_helmet",
    "chest": "iron_chestplate",
    "legs": "iron_leggings",
    "feet": "iron_boots",
}
WEAPONS = ("mace", "iron_sword", "free")
LEG = 18  # blocks from the floor's centre to the corners a runner goes round
TICK = 0.05
RISEN = 1.6  # blocks up: more than any jump, so the wind charge has lifted the body
NUMBER = re.compile(r"-?\d+(?:\.\d+)?(?:E-?\d+)?")


def gone(body, centre: float) -> bool:
    """Whether the body died: a dead bot is whole again at the world's spawn within a
    tick, which is off its floor to the side or, on a flat world, below it."""
    x, y, _, health = body
    return health <= 0 or abs(x - centre) > APART / 2 or y < FLOOR_Y - 5


def opening(round_: int) -> tuple[float, bool]:
    """How far apart the bots of this round start, and whether the attacker is ordered
    first. Every plan gets the same rounds; without a difference between them the game
    replays one duel, and ten trials say no more than one."""
    return START + (round_ % 5 - 2) * 0.7, round_ % 2 == 1


def order_of(weapon: str) -> dict:
    """What the attack order says of the weapon."""
    return {} if weapon == "free" else {"weapon": weapon}


class Console:
    """The server's console for every pair: one command at a time, for the game mixes
    up the answers of commands that arrive together."""

    def __init__(self):
        self._rcon, self._lock = Rcon(20), threading.Lock()

    def __call__(self, command: str) -> str:
        with self._lock:
            return self._rcon(command)


def bot_of(i: int) -> tuple[str, str]:
    """(fleet id, player name) of the i-th bot."""
    return ("default", "MCBot") if i == 0 else (f"mcbot{i + 1}", f"MCBot{i + 1}")


class Duel:
    """One pair of bots on its own floor."""

    def __init__(self, index: int, console: Console, seconds: float, health: int):
        self.api, self.rcon = ApiClient.from_runtime(), console
        self.a, self.b = bot_of(2 * index), bot_of(2 * index + 1)
        self.x, self.z, self.seconds = 1000 + index * APART, 1000, seconds
        self.health = health
        self.axe = False

    def floor(self) -> None:
        x, z = self.x, self.z
        area = f"{x - HALF} {z - HALF} {x + HALF} {z + HALF}"
        self.rcon(f"forceload add {area}")
        for _ in range(100):
            low = f"{x - HALF} {FLOOR_Y - 1} {z - HALF}"
            high = f"{x + HALF} {FLOOR_Y - 1} {z + HALF}"
            self.rcon(f"fill {low} {high} minecraft:smooth_stone")
            last = f"{x + HALF} {FLOOR_Y - 1} {z + HALF}"
            if "passed" in self.rcon(f"execute if block {last} smooth_stone"):
                return
            time.sleep(0.2)
        raise RuntimeError("the floor's chunks did not load")

    def _numbers(self, name: str, path: str) -> list[float]:
        said = self.rcon(f"data get entity {name} {path}")
        return [float(n) for n in NUMBER.findall(said.partition("data:")[2])]

    def look(self) -> dict | None:
        """Heights and healths of both; None while one is not in the world."""
        out = {"t": time.monotonic()}
        for key, (_, name) in (("a", self.a), ("b", self.b)):
            pos, health = self._numbers(name, "Pos"), self._numbers(name, "Health")
            if len(pos) != 3 or not health:
                return None
            out[key] = (*pos, health[0])
        return out

    def dress(self, name: str, hotbar: list[str], shield: bool) -> None:
        self.rcon(f"clear {name}")
        for slot, item in ARMOR.items():
            self.rcon(f"item replace entity {name} armor.{slot} with {item}")
        for i, item in enumerate(hotbar):
            self.rcon(f"item replace entity {name} hotbar.{i} with {item}")
        if shield:
            self.rcon(f"item replace entity {name} weapon.offhand with shield")

    def ready(self, target: str, mace: str, apart: float) -> None:
        for bot_id, _ in (self.a, self.b):
            self.api.call("stop", {}, source="api", bot=bot_id)
        for _ in range(200):  # one that died is back when the server knows its health
            seen = self.look()
            if seen and min(seen["a"][3], seen["b"][3]) > 0:
                break
            time.sleep(0.1)
        else:
            raise RuntimeError("a bot did not come back")
        for side, (_, name) in ((-1, self.a), (1, self.b)):
            at = self.x + 0.5 + side * apart / 2
            turn = 90 * side  # face to face
            self.rcon(f"tp {name} {at} {FLOOR_Y} {self.z + 0.5} {turn} 0")
            self.rcon(f"effect clear {name}")
            most = self.health if name == self.b[1] else 20
            self.rcon(f"attribute {name} max_health base set {most}")
            self.rcon(f"effect give {name} instant_health 1 9 true")
            self.rcon(f"effect give {name} saturation 1 10 true")
        kit = [MACES[mace], "iron_sword", "wind_charge 16"]
        self.dress(self.a[1], kit + ["iron_axe"] * self.axe, True)
        fighter = target == "shield"
        shield = target in ("shield", "guard")
        self.dress(self.b[1], ["iron_sword"] if fighter else [], shield)
        time.sleep(1.2)  # the bodies settle and see what they now carry

    def order_target(self, target: str) -> None:
        bot = self.b[0]
        if target == "shield":
            foe = {"player": self.a[1]}
            self._ordered(self.api.call("attack", foe, source="api", bot=bot))
        elif target == "guard":
            self.rcon(f"player {self.b[1]} use continuous")
        elif target == "run":
            corners = [(LEG, -LEG), (-LEG, -LEG), (-LEG, LEG), (LEG, LEG)]
            for i, (dx, dz) in enumerate(corners * 2):
                goal = {"x": self.x + dx, "y": FLOOR_Y, "z": self.z + dz}
                goal["when"] = "next" if i else "now"
                reply = self.api.call("goto", goal, source="api", bot=bot)
                if i < 1:
                    self._ordered(reply)

    def _blocks(self, body) -> bool:
        """Whether the target's shield stops a blow from the attacker's side."""
        x, y, z = body[0] - 3, body[1], body[2]
        hit = f"damage {self.b[1]} 1 minecraft:mob_attack at {x} {y} {z}"
        return "invulnerable" in self.rcon(hit)

    def _fights(self, bot_id: str, after: int) -> list[dict]:
        events = self.api.events(after, bot=bot_id).get("events") or []
        steps = map(step_of, events)
        return [s for s in steps if s and s.get("action") == "fight"]

    @staticmethod
    def _ordered(reply: dict) -> dict:
        if not reply.get("ok"):
            raise RuntimeError(f"order refused: {reply.get('error')}")
        return reply

    def trial(self, target: str, mace: str, weapon: str, round_: int) -> dict:
        apart, first = opening(round_)
        self.ready(target, mace, apart)
        after = int(self.api.events(0, bot=self.a[0]).get("latest", 0))
        foes = int(self.api.events(0, bot=self.b[0]).get("latest", 0))
        order = {"player": self.b[1]} | order_of(weapon)
        if first:
            self._ordered(self.api.call("attack", order, source="api", bot=self.a[0]))
        self.order_target(target)
        if target == "run" and not first:
            time.sleep(0.5)  # it is on its way when the attacker starts
        if not first:
            self._ordered(self.api.call("attack", order, source="api", bot=self.a[0]))
        begun, seen, end, up = time.monotonic(), [], "time", None
        while time.monotonic() - begun < self.seconds:
            now = self.look()
            dead = [k for k in "ab" if now and gone(now[k], self.x)]
            if dead:  # a dead bot is back at the world's spawn within a tick
                end = "died" if "a" in dead else "killed"
                break
            if now:
                seen.append(now)
            if target == "guard" and up is None and now["a"][1] > FLOOR_Y + 3:
                up = self._blocks(now["b"])
            time.sleep(TICK / 4)
        time.sleep(0.4)
        for bot_id, _ in (self.a, self.b):
            self.api.call("stop", {}, source="api", bot=bot_id)
        time.sleep(0.2)
        if target == "guard":
            self.rcon(f"player {self.b[1]} stop")
        return {
            "target": target,
            "mace": mace,
            "weapon": weapon,
            "apart": apart,
            "attacker_first": first,
            "end": end,
            "seconds": round(seen[-1]["t"] - begun, 2) if seen else None,
            "health": seen[-1]["a"][3] if seen else None,
            "steps": self._fights(self.a[0], after),
            "foe_steps": self._fights(self.b[0], foes),
            "shield_up": up,
            "flights": flights(seen, end == "killed"),
            "track": [
                [round(s["t"] - begun, 3), *(round(v, 2) for v in (*s["a"], *s["b"]))]
                for s in seen
            ],
        }


def step_of(event: dict) -> dict | None:
    """The fight step an event carries, wherever it sits in it."""
    data = event.get("data") or event
    step = data.get("step") if isinstance(data, dict) else None
    return step if isinstance(step, dict) else None


def flights(seen: list[dict], killed: bool) -> list[dict]:
    """Each time the attacker went up past a jump: how high, and what the target and
    the attacker lost until it was down again. ``killed``: the target died where
    ``seen`` ends, which takes what health it had left."""
    out, i = [], 0
    while i < len(seen):
        if seen[i]["a"][1] < FLOOR_Y + RISEN:
            i += 1
            continue
        up = i
        while up > 0 and seen[up]["a"][1] > FLOOR_Y + 0.01:
            up -= 1
        down = i
        while down < len(seen) - 1 and seen[down]["a"][1] > FLOOR_Y + 0.01:
            down += 1
        row = {"up_t": seen[up]["t"], "peak": 0.0, "dealt": 0.0, "hit_s": None}
        row |= {"hurt": 0.0, "down_s": round(seen[down]["t"] - seen[up]["t"], 2)}
        for was, now in itertools.pairwise(seen[up : down + 1]):
            row["peak"] = max(row["peak"], round(now["a"][1] - FLOOR_Y, 2))
            lost = was["b"][3] - now["b"][3]
            if lost > 0.05:
                row["dealt"] = round(row["dealt"] + lost, 1)
                if row["hit_s"] is None:
                    row["hit_s"] = round(now["t"] - seen[up]["t"], 2)
                    flat = math.dist(was["a"][:3:2], was["b"][:3:2])
                    row["hit_gap"] = round(flat, 2)
            row["hurt"] += max(0.0, was["a"][3] - now["a"][3])
        last = seen[down]
        if killed and down == len(seen) - 1 and last["a"][1] > FLOOR_Y + 0.01:
            row["killed"] = True
            row["dealt"] = round(row["dealt"] + last["b"][3], 1)
            if row["hit_s"] is None:
                row["hit_s"] = round(last["t"] - seen[up]["t"], 2)
                flat = math.dist(last["a"][:3:2], last["b"][:3:2])
                row["hit_gap"] = round(flat, 2)
        row["hurt"] = round(row["hurt"], 1)
        del row["up_t"]
        out.append(row)
        i = down + 1
    return out


def summary(trials: list[dict]) -> dict:
    """What a case came to. Launches and swings are the bots' own log; what landed is
    what the server says the target lost while the attacker was in the air (the log
    reads 0 for a blow that kills a bot, which is back with full health at once)."""
    steps = [s for t in trials for s in t["steps"]]
    log = [row for s in steps for row in s.get("smash_log") or ()]
    thrown = [r for r in log if "threw" in r]
    swung = [r for r in thrown if "fall" in r]
    up = [f for t in trials for f in t["flights"]]
    hits = [f for f in up if f["dealt"] > 0]
    first = [t["flights"][0] for t in trials if t["flights"]]
    won = [t for t in trials if t["end"] == "killed"]
    return {
        "trials": len(trials),
        "won": len(won),
        "kill_s": middle([t["seconds"] for t in won if t["seconds"] is not None]),
        "health_left": middle([t["health"] for t in won if t["health"] is not None]),
        "trials_launched": len(first),
        "first_flight_hit": sum(f["dealt"] > 0 for f in first),
        "first_flight_killed": sum("killed" in f for f in first),
        "launches": len(thrown),
        "flights": len(up),
        "swung": len(swung),
        "flights_hit": len(hits),
        "dealt": middle([f["dealt"] for f in hits]),
        "fall": middle([r["fall"] for r in swung]),
        "launch_to_hit_s": middle([f["hit_s"] for f in hits]),
        "fall_hurt": [s["fall_taken"] for s in steps if s.get("fall_taken")],
        "hurt_in_flight": sum(f["hurt"] > 0 for f in up),
        "given_up": count(s["smash_given_up"] for s in steps if "smash_given_up" in s),
        "step_ends": count(s.get("end") or s.get("reason") for s in steps),
        "shield_up": count(t["shield_up"] for t in trials if t["target"] == "guard"),
        "foe_raises": sum(s.get("raises", 0) for t in trials for s in t["foe_steps"]),
        "styles": count(f"{s.get('style')}:{s.get('weapon')}" for s in steps),
        "ends": count(t["end"] for t in trials),
    }


def middle(values: list[float]) -> list[float] | None:
    """Least, median and most."""
    if not values:
        return None
    return [min(values), round(statistics.median(values), 2), max(values)]


def count(values) -> dict[str, int]:
    out: dict[str, int] = {}
    for value in values:
        out[str(value)] = out.get(str(value), 0) + 1
    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--target", default=",".join(TARGETS))
    parser.add_argument("--mace", default="plain")
    parser.add_argument("--trials", type=int, default=4, help="per case")
    parser.add_argument("--pairs", type=int, default=2)
    parser.add_argument("--seconds", type=float, default=12, help="longest trial")
    parser.add_argument(
        "--health", type=int, default=20, help="the target's (more: several blows)"
    )
    parser.add_argument("--weapon", default="mace", help="mace, iron_sword, free")
    parser.add_argument("--axe", action="store_true", help="an axe for the attacker")
    args = parser.parse_args()
    cases = list(
        itertools.product(
            args.target.split(","), args.mace.split(","), args.weapon.split(",")
        )
    )
    for target, mace, weapon in cases:
        if target not in TARGETS or mace not in MACES or weapon not in WEAPONS:
            parser.error(f"unknown case {target}/{mace}/{weapon}")
    api = ApiClient.from_runtime()
    have = {b["id"] for b in api.bots()}
    for i in range(2 * args.pairs):
        if bot_of(i)[0] not in have:
            reply = api.add_bot(bot_of(i)[0])
            if not reply.get("ok"):
                raise RuntimeError(f"no bot: {reply.get('error')}")
    console = Console()
    todo = [(*case, n) for n in range(args.trials) for case in cases]
    done, failed, lock = [], [], threading.Lock()

    def work(index: int) -> None:
        try:
            duel = Duel(index, console, args.seconds, args.health)
            duel.axe = args.axe
            duel.floor()
            while True:
                with lock:
                    if not todo or failed:
                        return
                    case = todo.pop(0)
                row = duel.trial(*case)
                with lock:
                    done.append(row)
        except Exception as error:  # noqa: BLE001 - said below, and ends the check
            failed.append(f"pair {index}: {type(error).__name__}: {error}")

    threads = [threading.Thread(target=work, args=(i,)) for i in range(args.pairs)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    rows = {
        "/".join(case): summary(
            [t for t in done if (t["target"], t["mace"], t["weapon"]) == case]
        )
        for case in cases
    }
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    path = ROOT / "results" / "companion" / "wind-mace" / f"{stamp}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    record = {
        "health": args.health,
        "summary": rows,
        "trials": done,
        "failed": failed,
    }
    path.write_text(json.dumps(record), encoding="utf-8")
    for case, row in rows.items():
        print(case, json.dumps(row))
    for why in failed:
        print("FAILED", why, file=sys.stderr)
    print(f"WIND_MACE {path}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
