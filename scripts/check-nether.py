"""The Nether, live: through a portal and back, over lava, and its mobs.

One or two companion bots on a server of its own with a companion host and
``enable-rcon=true`` (docs/LAB_OPERATIONS.md, "Several servers at once"). It builds a
portal pad at x 1000, z 1000 of the overworld and bedrock pens on the Nether's roof,
so never run it on a world anyone keeps.

    MCLAB_INSTANCE=nether-walk uv run --locked python scripts/check-nether.py \\
        --only raise,both_ends,up_tower,over_nothing,portal,follow,lava,ghast --trials 5

What happened is read off the server beside the bot (rcon). Writes
results/companion/nether/<UTC stamp>.json and prints a line per trial.
"""

import argparse
import json
import re
import sys
import time
from datetime import UTC, datetime
from pathlib import Path

from rcon import Rcon

from mclab.companion_api import ApiClient
from mclab.paths import SERVER
from mclab.recorder import exclusive_run

ROOT = Path(__file__).resolve().parents[1]
BOTS = (("default", "MCBot"), ("mcbot2", "MCBot2"))
PAD = (1000, 150, 1000)  # the overworld portal's pad: its floor is one below
PEN = (4000, 130, 4000)  # the pens on the Nether's roof: x runs on from here
NUMBER = re.compile(r"-?\d+(?:\.\d+)?(?:E-?\d+)?")
NETHER, OVERWORLD = "minecraft:the_nether", "minecraft:overworld"
IRON = {
    "head": "iron_helmet",
    "chest": "iron_chestplate",
    "legs": "iron_leggings",
    "feet": "iron_boots",
}
LAKE = 30  # blocks of lava from shore to shore


def first() -> bool:
    """This is not the run beside another one, which has the second bot."""
    return BOTS[0][0] == "default"


class OneAtATime(Rcon):
    """The server mixes up its answers when two runs beside each other ask at once."""

    def __call__(self, command: str) -> str:
        while True:
            try:
                with exclusive_run(SERVER.parent / "check-nether.lock"):
                    return super().__call__(command)
            except RuntimeError:  # the other one is asking
                time.sleep(0.002)


class Lab:
    def __init__(self):
        self.api, self.rcon = ApiClient.from_runtime(), OneAtATime(30)
        self.bots = 1  # how many of BOTS this run has to itself
        self.kept = set()  # the areas this run keeps loaded

    # -- the server's side

    def there(self, dimension: str, command: str) -> str:
        return self.rcon(f"execute in {dimension} run {command}")

    def numbers(self, name: str, path: str) -> list[float]:
        said = self.rcon(f"data get entity {name} {path}")
        return [float(n) for n in NUMBER.findall(said.partition("data:")[2])]

    def dimension(self, name: str) -> str:
        said = self.rcon(f"data get entity {name} Dimension")
        return said.partition('"')[2].partition('"')[0]

    def health(self, name: str) -> float:
        return (self.numbers(name, "Health") or [0.0])[0]

    def at(self, name: str) -> tuple:
        return tuple(round(n, 1) for n in self.numbers(name, "Pos"))

    def fill(self, dimension: str, low, high, block: str) -> None:
        x0, y0, z0 = low
        x1, y1, z1 = high
        area = f"{x0} {z0} {x1} {z1}"
        self.there(dimension, f"forceload add {area}")
        self.kept.add((dimension, area))
        for _ in range(150):
            self.there(dimension, f"fill {x0} {y0} {z0} {x1} {y1} {z1} {block}")
            kind = block.partition("[")[0]
            if "passed" in self.there(
                dimension, f"execute if block {x1} {y1} {z1} {kind}"
            ):
                return
            time.sleep(0.2)
        raise RuntimeError(f"{block} at {low} was never there")

    def let_go(self) -> None:
        for dimension, area in self.kept:
            self.there(dimension, f"forceload remove {area}")
        self.kept.clear()

    # -- the bot's side

    def join(self, bot: str) -> None:
        if bot not in str(self.api.bots()):
            self.api.add_bot(bot)
            time.sleep(3)

    def order(self, intent: str, args: dict, bot: int = 0) -> str:
        reply = self.api.call(intent, args, source="api", bot=BOTS[bot][0])
        if not reply.get("ok"):
            raise RuntimeError(f"{intent} refused: {reply.get('error')}")
        job = reply.get("job") or reply.get("result", {}).get("job") or {}
        found = job.get("id") if isinstance(job, dict) else job
        return found or reply.get("job_id")

    def finish(self, job: str, seconds: float, watch=None, bot: int = 0) -> dict:
        """The job when it is over, or as it stands after ``seconds``."""
        end = time.monotonic() + seconds
        while True:
            row = self.api.wait_job(job, 0.0, bot=BOTS[bot][0]) or {}
            row = row.get("job", row)
            if row.get("state") in ("succeeded", "failed", "cancelled"):
                return row
            if time.monotonic() > end:
                return row | {"state": "time"}
            if watch:
                watch()
            time.sleep(0.25)

    def stop(self) -> None:
        for one, _ in BOTS[: min(len(self.api.bots()), self.bots)]:
            self.api.call("stop", {}, source="api", bot=one)

    def ready(self, dimension: str, at, items=(), armor=IRON, bot: int = 0) -> None:
        name = BOTS[bot][1]
        self.stop()
        for _ in range(200):
            if self.health(name) > 0:
                break
            time.sleep(0.1)
        else:
            raise RuntimeError(f"{name} did not come back")
        x, y, z = at
        self.rcon(f"clear {name}")
        for _ in range(100):  # one that has just died is not back yet
            self.there(dimension, f"tp {name} {x} {y} {z} -90 0")
            if self.dimension(name) == dimension and near(self.at(name), at, 2):
                break
            time.sleep(0.2)
        else:
            raise RuntimeError(f"{name} did not get to {at}")
        for slot, item in armor.items():
            self.rcon(f"item replace entity {name} armor.{slot} with {item}")
        for item in items:
            self.rcon(f"give {name} {item}")
        self.rcon(f"effect give {name} instant_health 1 9 true")
        self.rcon(f"effect give {name} saturation 1 10 true")
        time.sleep(1.5)


def pad(lab: Lab) -> None:
    """A pad high over the ground with a lit portal on it, facing the bot."""
    x, y, z = PAD
    lab.fill(OVERWORLD, (x - 12, y, z - 12), (x + 12, y + 8, z + 12), "air")
    lab.fill(OVERWORLD, (x - 12, y - 1, z - 12), (x + 12, y - 1, z + 12), "stone")
    lab.fill(OVERWORLD, (x + 6, y, z - 1), (x + 6, y + 4, z + 2), "obsidian")
    lab.fill(
        OVERWORLD,
        (x + 6, y + 1, z),
        (x + 6, y + 3, z + 1),
        "nether_portal[axis=z]",
    )


def pen(lab: Lab, number: int, length: int, width: int = 12, high: int = 10) -> tuple:
    """A roofless bedrock pen on the roof of the Nether; its low inner corner."""
    x, y, z = PEN[0] + number * 100, PEN[1], PEN[2] + (0 if first() else 300)
    out = (x + length, y + high, z + width)
    lab.there(NETHER, f"kill @e[type=!player,x={x},y={y},z={z},distance=..90]")
    lab.fill(NETHER, (x - 1, y - 2, z - 1), out, "bedrock")
    lab.fill(NETHER, (x, y, z), (out[0] - 1, out[1], out[2] - 1), "air")
    return x, y, z


def portal(lab: Lab, _: int) -> dict:
    pad(lab)
    x, y, z = PAD
    name = BOTS[0][1]
    lab.ready(
        OVERWORLD, (x - 5, y, z), ["iron_sword", "iron_pickaxe", "cobblestone 64"]
    )
    begun = time.monotonic()
    out = {}
    there = lab.finish(lab.order("goto", {"dimension": "nether"}), 90)
    out["there"] = there.get("state"), there.get("reason") or there.get("result")
    out["there_s"] = round(time.monotonic() - begun, 1)
    out["landed"] = lab.dimension(name), lab.at(name)
    walked = lab.at(name)
    if out["landed"][0] != NETHER:
        return out | {"ok": False}
    begun = time.monotonic()
    home = {"dimension": "overworld", "x": x - 5, "y": y, "z": z}
    back = lab.finish(lab.order("goto", home), 120)
    out["back"] = back.get("state"), back.get("reason") or back.get("result")
    out["back_s"] = round(time.monotonic() - begun, 1)
    out["ended"] = lab.dimension(name), lab.at(name)
    out["from"] = walked
    out["ok"] = out["ended"][0] == OVERWORLD and back.get("state") == "succeeded"
    return out


def follow(lab: Lab, _: int) -> dict:
    """The second bot follows the first through the portal and back."""
    pad(lab)
    x, y, z = PAD
    lab.bots = 2
    lab.join(BOTS[1][0])
    lab.ready(OVERWORLD, (x - 8, y, z + 4), ["iron_sword"], bot=1)
    lab.ready(OVERWORLD, (x - 5, y, z), ["iron_sword"])
    job = lab.order("follow", {"player": BOTS[0][1]}, bot=1)
    time.sleep(2)
    out = {"legs": []}
    for leg in ("nether", "overworld"):
        begun = time.monotonic()
        first = lab.finish(lab.order("goto", {"dimension": leg}), 90)
        want = NETHER if leg == "nether" else OVERWORLD
        while lab.dimension(BOTS[1][1]) != want and time.monotonic() - begun < 90:
            time.sleep(0.25)
        here = [lab.dimension(n) for _, n in BOTS]
        out["legs"].append(
            {
                "to": leg,
                "leader": (first.get("state"), first.get("reason")),
                "together": here == [want, want],
                "seconds": round(time.monotonic() - begun, 1),
            }
        )
        time.sleep(3)
    out["follower"] = lab.finish(job, 0, bot=1).get("state")
    out["ok"] = all(leg["together"] for leg in out["legs"])
    lab.stop()
    return out


def lava(lab: Lab, _: int) -> dict:
    """From shore to shore of a lava lake level with both, with blocks to spare."""
    x, y, z = pen(lab, 0, LAKE + 10)
    lab.fill(NETHER, (x + 5, y - 1, z), (x + 4 + LAKE, y - 1, z + 11), "lava")
    # a lid, or it goes round by the top of the wall
    lab.fill(NETHER, (x, y + 4, z), (x + LAKE + 9, y + 4, z + 11), "bedrock")
    name = BOTS[0][1]
    lab.ready(NETHER, (x + 2, y, z + 6), ["cobblestone 64", "iron_pickaxe"])
    low, burnt = [20.0], [0]
    begun = time.monotonic()

    hurt = []

    def watch():
        now = lab.health(name)
        if now < low[0]:
            fire = lab.numbers(name, "Fire")
            hurt.append((round(time.monotonic() - begun, 1), now, lab.at(name), fire))
        low[0] = min(low[0], now)
        burnt[0] = max(burnt[0], int((lab.numbers(name, "Fire") or [0])[0]))

    goal = {"x": x + LAKE + 7, "y": y, "z": z + 6}
    job = lab.finish(lab.order("goto", goal), 180, watch)
    return {
        "ok": job.get("state") == "succeeded" and burnt[0] <= 0,
        "state": job.get("state"),
        "reason": job.get("reason"),
        "seconds": round(time.monotonic() - begun, 1),
        "lowest_health": low[0],
        "on_fire": burnt[0],
        "hurt": hurt,
        "at": lab.at(name),
    }


def fight(lab: Lab, number: int, mobs, items, *, up=0, apart=9, most=45, hit=False):
    """The bot in a pen with these mobs, (type, data) each, left to defend itself.

    ``hit``: it is told to attack them, for those that only fight back."""
    x, y, z = pen(lab, number, 40, 14, 10 if not up else 3)
    name = BOTS[0][1]
    tag = f"trial_{name}"
    lab.ready(NETHER, (x + 6, y, z + 7), items)
    for i, (mob, data) in enumerate(mobs):
        side = (i + 1) // 2 * (-2 if i % 2 else 2)
        at = f"{x + 6 + apart} {y + up} {z + 7 + side}"
        lab.there(NETHER, f"summon {mob} {at} {{Tags:[{tag}]{data}}}")
    if hit:
        time.sleep(0.5)  # they have to be seen first
        lab.order("attack", {"mob": mobs[0][0]})
    begun, low, end, hurt = time.monotonic(), 20.0, "time", []
    while time.monotonic() - begun < most:
        now = lab.health(name)
        if now < low:  # from how far off it was hurt
            foes = NUMBER.findall(lab.rcon(WHERE.format(tag)).replace("d", ""))
            me = lab.at(name)
            hurt.append((round(time.monotonic() - begun, 1), now, me, foes[-9:]))
        low = min(low, now)
        if lab.dimension(name) != NETHER or low <= 0:
            end = "died"
            break
        if "passed" not in lab.rcon(f"execute if entity @e[tag={tag}]"):
            end = "killed"
            break
        time.sleep(0.1)
    seconds = round(time.monotonic() - begun, 1)
    left = len(re.findall(r"\bhas the following", lab.rcon(LEFT.format(tag))))
    lab.rcon(f"kill @e[tag={tag}]")
    time.sleep(1.5)  # a stop in a fight has the bot rest from defending for ten seconds
    return {
        "end": end,
        "ok": end == "killed",
        "left": left,
        "hurt": [] if end == "killed" else hurt,
        "seconds": seconds,
        "lowest_health": round(low, 1),
        "worn": lab.rcon(f"data get entity {name} equipment.head").rpartition(":")[2],
    }


WHERE = "execute as @e[tag={}] run data get entity @s Pos"
LEFT = "execute as @e[tag={}] run data get entity @s Health"
SWORD = ["iron_sword", "shield"]
STAYS = ",IsImmuneToZombification:1b"  # out of the Nether's own air it would turn


def held(item: str) -> str:
    return f',equipment:{{mainhand:{{id:"minecraft:{item}",count:1}}}}'


def ghast(lab: Lab, _: int) -> dict:
    # it takes no aim at a player more than four blocks above or below it
    return fight(lab, 1, [("ghast", "")], ["iron_sword"], up=2, apart=20)


def blaze(lab: Lab, _: int) -> dict:
    return fight(lab, 2, [("blaze", "")], SWORD)


def piglin(lab: Lab, _: int) -> dict:
    return fight(lab, 3, [("piglin", held("golden_sword") + STAYS)], SWORD)


def gold(lab: Lab, _: int) -> dict:
    """A gold helmet in the pack goes on, and the piglin lets the bot be."""
    items = ["iron_sword", "golden_helmet"]
    mob = ("piglin", held("golden_sword") + STAYS)
    out = fight(lab, 4, [mob], items, most=15)
    return out | {"ok": out["end"] == "time" and out["lowest_health"] >= 19.5}


def hoglin(lab: Lab, _: int) -> dict:
    return fight(lab, 5, [("hoglin", STAYS)], SWORD)


def zombified(lab: Lab, _: int) -> dict:
    """Three zombified piglins, one of which the bot is told to attack."""
    mob = ("zombified_piglin", held("golden_sword"))
    return fight(lab, 6, [mob] * 3, SWORD, hit=True)


def peace(lab: Lab, _: int) -> dict:
    """Zombified piglins nobody has struck are let be."""
    mob = ("zombified_piglin", held("golden_sword"))
    out = fight(lab, 7, [mob] * 3, SWORD, most=15)
    calm = out["end"] == "time" and out["left"] == 3
    return out | {"ok": calm and out["lowest_health"] >= 19.5}


def piglins(lab: Lab, _: int) -> dict:
    """Two with swords and one with a crossbow."""
    arms = ("golden_sword", "golden_sword", "crossbow")
    return fight(lab, 8, [("piglin", held(a) + STAYS) for a in arms], SWORD)


def sniper(lab: Lab, _: int) -> dict:
    """A blaze that shoots from the far end of the pen."""
    return fight(lab, 12, [("blaze", "")], SWORD, apart=28)


def blazes(lab: Lab, _: int) -> dict:
    return fight(lab, 9, [("blaze", "")] * 2, SWORD)


def fortress(lab: Lab, _: int) -> dict:
    """Two wither skeletons and a blaze, as at a fortress."""
    bones = ("wither_skeleton", held("stone_sword"))
    return fight(lab, 10, [bones, ("blaze", ""), bones], SWORD)


def hunt(lab: Lab, _: int) -> dict:
    """A hoglin and a piglin, as in a crimson forest."""
    mobs = [("hoglin", STAYS), ("piglin", held("golden_sword") + STAYS)]
    return fight(lab, 11, mobs, SWORD)


KIT = (
    "obsidian 40",
    "flint_and_steel",
    "diamond_pickaxe",
    "iron_sword",
    "cobblestone 128",
    "bread 16",
)


def ground(lab: Lab, case: int, number: int) -> tuple:
    """A stone floor in the air of the overworld, out of reach of every other portal."""
    # two runs beside each other keep out of reach of each other's portals
    x = 20000 + case * 40000 + (int(time.time()) % 1000) * 32
    y, z = 150, number * 4000 + (0 if first() else 2000)
    lab.fill(OVERWORLD, (x - 12, y, z - 12), (x + 12, y + 8, z + 12), "air")
    lab.fill(OVERWORLD, (x - 12, y - 1, z - 12), (x + 12, y - 1, z + 12), "stone")
    lab.ready(OVERWORLD, (x, y, z), KIT)
    return x, y, z


def raised(lab: Lab, args: dict, most: float) -> dict:
    begun = time.monotonic()
    job = lab.finish(lab.order("portal", args), most)
    return {
        "state": job.get("state"),
        "said": job.get("reason") or job.get("error") or job.get("result"),
        "seconds": round(time.monotonic() - begun, 1),
        "at": (lab.dimension(BOTS[0][1]), lab.at(BOTS[0][1])),
    }


def near(at, want, reach: float) -> bool:
    return len(at) == 3 and all(
        abs(a - b) <= reach for a, b in zip(at, want, strict=True)
    )


def through(lab: Lab, dimension: str) -> tuple:
    lab.finish(lab.order("goto", {"dimension": dimension}), 90)
    return lab.dimension(BOTS[0][1]), lab.at(BOTS[0][1])


def raise_one(lab: Lab, n: int) -> dict:
    """A portal beside the bot, then through it and back."""
    ground(lab, 1, n)
    out = raised(lab, {}, 120)
    out["there"] = through(lab, "nether")
    out["back"] = through(lab, "overworld")
    out["ok"] = (
        out["state"] == "succeeded"
        and out["there"][0] == NETHER
        and out["back"][0] == OVERWORLD
    )
    return out


def own_way(lab: Lab, n: int) -> dict:
    """Sent to the nether where there is no portal, with what one takes."""
    ground(lab, 2, n)
    out = {"there": through(lab, "nether")}
    return out | {"ok": out["there"][0] == NETHER}


def both_ends(lab: Lab, n: int) -> dict:
    """The far end on a floor some way from where the game would put it."""
    x, y, z = ground(lab, 3, n)
    fx, fy, fz = x // 8 + 11, 80, z // 8
    lab.fill(NETHER, (fx - 6, fy, fz - 6), (fx + 6, fy + 6, fz + 6), "air")
    lab.fill(NETHER, (fx - 6, fy - 1, fz - 6), (fx + 6, fy - 1, fz + 6), "netherrack")
    want = {"to_x": fx, "to_y": fy, "to_z": fz, "to_dimension": "nether"}
    out = raised(lab, {"x": x, "y": y, "z": z} | want, 420)
    out["home"] = through(lab, "overworld")
    out["there"] = through(lab, "nether")
    out["back"] = through(lab, "overworld")
    out["wanted"] = fx, fy, fz
    out["ok"] = (
        out["state"] == "succeeded"
        and out["there"][0] == NETHER
        and near(out["there"][1], (fx, fy, fz), 9)
        and near(out["back"][1], (x, y, z), 12)
    )
    return out


def up_tower(lab: Lab, n: int) -> dict:
    """From a floor to one 140 blocks over it by way of the nether, after one climb."""
    return climbed(lab, *ground(lab, 4, n))


def over_nothing(lab: Lab, n: int) -> dict:
    """The same where the nether is one great cave over lava: no portal finds ground."""
    x, y, z = ground(lab, 5, n)
    nx, nz = x // 8, z // 8
    for low in range(31, 127, 8):
        for west in range(nx - 34, nx + 47, 27):
            for north in (nz - 48, nz):
                high = (west + 26, low + 7, north + 47)
                lab.fill(NETHER, (west, low, north), high, "air")
                if low == 31:
                    lab.fill(
                        NETHER, (west, low, north), (high[0], low, high[2]), "lava"
                    )
    return climbed(lab, x, y, z)


def climbed(lab: Lab, x: int, y: int, z: int) -> dict:
    top = y + 140
    lab.fill(OVERWORLD, (x + 8, top, z - 8), (x + 40, top + 8, z + 8), "air")
    lab.fill(OVERWORLD, (x + 8, top - 1, z - 8), (x + 40, top - 1, z + 8), "stone")
    lab.fill(OVERWORLD, (x + 8, y, z), (x + 8, top - 1, z), "stone")
    lab.fill(OVERWORLD, (x + 7, y, z), (x + 7, top - 1, z), "ladder[facing=west]")
    out = raised(
        lab, {"x": x, "y": y, "z": z, "to_x": x + 32, "to_y": top, "to_z": z}, 600
    )
    said = out["said"] if isinstance(out["said"], dict) else {}
    ends = [p["pos"] for p in said.get("portals", []) if p["dimension"] == NETHER]
    out["leads"] = []
    for px, py, pz in ends:
        through(lab, "nether")
        lab.finish(
            lab.order("goto", {"x": px, "y": py, "z": pz, "dimension": "nether"}), 60
        )
        lab.finish(lab.order("goto", {"dimension": "overworld"}), 60)
        out["leads"].append(lab.at(BOTS[0][1]))
    heights = [at[1] for at in out["leads"] if len(at) == 3]
    out["ok"] = (
        out["state"] == "succeeded"
        and any(abs(h - top) < 6 for h in heights)
        and any(abs(h - y) < 6 for h in heights)
    )
    return out


CASES = {
    "raise": raise_one,
    "own_way": own_way,
    "both_ends": both_ends,
    "up_tower": up_tower,
    "over_nothing": over_nothing,
    "portal": portal,
    "follow": follow,
    "lava": lava,
    "ghast": ghast,
    "blaze": blaze,
    "piglin": piglin,
    "gold": gold,
    "hoglin": hoglin,
    "zombified": zombified,
    "peace": peace,
    "piglins": piglins,
    "sniper": sniper,
    "blazes": blazes,
    "fortress": fortress,
    "hunt": hunt,
}
ONCE = ("portal", "follow", "lava", "gold", "peace")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", default=",".join(CASES))
    parser.add_argument("--trials", type=int, default=5, help="of each fight")
    parser.add_argument(
        "--second", action="store_true", help="with the second bot, beside another run"
    )
    args = parser.parse_args()
    names = args.only.split(",")
    if set(names) - set(CASES):
        parser.error(f"unknown case in {args.only}")
    if args.second:
        global BOTS
        BOTS = BOTS[::-1]
    lab, rows = Lab(), []
    lab.join(BOTS[0][0])
    for rule in ("spawn_mobs", "advance_time"):
        lab.rcon(f"gamerule {rule} false")
    for name in names:
        for n in range(1 if name in ONCE else args.trials):
            lab.let_go()
            row = {"case": name} | CASES[name](lab, n)
            rows.append(row)
            print(json.dumps(row), flush=True)
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    path = ROOT / "results" / "companion" / "nether" / f"{stamp}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(rows), encoding="utf-8")
    print(f"NETHER {sum(r['ok'] for r in rows)}/{len(rows)} {path}")
    return 0 if all(r["ok"] for r in rows) else 1


if __name__ == "__main__":
    sys.exit(main())
