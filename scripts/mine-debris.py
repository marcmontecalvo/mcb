# ruff: noqa: E501
"""Bots go and get the ancient debris that a world eater laid bare in the Nether.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/mine-debris.py <run folder of dig-perimeter.py> [--bots 2] [--minutes 8]

They start on the floor of the hole with diamond pickaxes, food and blocks to climb with, and are told how much there is
but not where: they find it themselves.
"""

import argparse
import json
import sys
import time
from pathlib import Path

from live_common import finish, kit, record_crash, results_folder
from rcon import Rcon
from region_blocks import AIR, FLOWING, LAVA, Box
from region_blocks import DEBRIS as ORE

from mclab import job_driver
from mclab.bridge import Bridge
from mclab.paths import SERVER

NETHER = "minecraft:the_nether"
DEBRIS = "minecraft:ancient_debris"
KIT = [
    {"item": "minecraft:diamond_pickaxe", "count": 1},
    {"item": "minecraft:diamond_pickaxe", "count": 1},
    {"item": "minecraft:diamond_sword", "count": 1},
    {"item": "minecraft:cooked_beef", "count": 32},
    {"item": "minecraft:cobblestone", "count": 64},
    {"item": "minecraft:cobblestone", "count": 64},
]
LOW, HIGH = 1, 40  # where the floor is looked for
SKY = 120


def floors(box: Box, x: int, z: int, count: int) -> list[tuple[int, int, int]]:
    """Dry places to stand nearest to a column, two blocks apart at least."""
    wet = (LAVA, FLOWING)
    out = []
    columns = [
        (cx, cz)
        for cx in range(box.x0 + 1, box.x1 - 1)
        for cz in range(box.z0 + 1, box.z1 - 1)
    ]
    for cx, cz in sorted(columns, key=lambda c: (c[0] - x) ** 2 + (c[1] - z) ** 2):
        kinds = [box.rows[y, cz][cx - box.x0] for y in range(box.low, box.high)]
        top = max((i for i, k in enumerate(kinds) if k != AIR), default=None)
        if top is None or top + 2 >= len(kinds) or kinds[top] in wet:
            continue
        feet = box.low + top + 1
        beside = (
            box.rows[feet, cz + d][cx - box.x0 + e]
            for d, e in ((0, 1), (0, -1), (1, 0), (-1, 0))
        )
        if any(k in wet for k in beside) or any(
            abs(cx - a) + abs(cz - c) < 2 for a, _, c in out
        ):
            continue
        out.append((cx, feet, cz))
        if len(out) == count:
            break
    return out


def enter(folder: Path, name: str) -> Bridge:
    bridge = Bridge(folder / f"events-{name}.sqlite3")
    bridge.budget = None
    bridge.synchronize()
    bridge.lab, bridge.scoped = False, True
    bridge.send(
        "spawn",
        name=name,
        coexist=True,
        companion=True,
        replace=True,
        stream=True,
        position=[0.5, 150, 0.5],
    )
    bridge.wait(lambda s: s.get("body_state") == "ready", timeout=60)
    return bridge


def rounds(left, held, go) -> tuple[list, list[str]]:
    """Sends the bots until nothing is left in the hole or a round brings in nothing: they are told a number, and the
    pieces they find in the walls count for it like those in the hole. Gives what is left and how each round ended."""
    ended = []
    while there := left():
        before = held()
        ended.append(go(before + len(there)))
        if held() <= before:
            return left(), ended
    return [], ended


def mine(a, folder: Path) -> list[dict]:
    seen = json.loads((a.dug / "debris.json").read_text())
    xs, _, zs = zip(*seen, strict=True)
    rcon = Rcon(within=NETHER)
    rcon("save-all flush")
    hole = min(xs) - 8, min(zs) - 8, max(xs) + 9, max(zs) + 9
    box = Box(SERVER / "world", *hole, LOW, HIGH, "the_nether")
    middle = (min(xs) + max(xs)) // 2, (min(zs) + max(zs)) // 2
    spots = floors(box, *middle, a.bots)
    lab = Bridge(folder / "events-lab.sqlite3")
    lab.budget = None
    lab.synchronize()
    bots = []
    try:
        for i, (x, y, z) in enumerate(spots):
            name = f"Digger{i}"
            bots.append(enter(folder, name))
            kit(lab, player=name, gamemode="survival", inventory=KIT)
            print(rcon(f"tp {name} {x + 0.5} {y} {z + 0.5}"), flush=True)
        for bot in bots:
            job_driver.settle(bot)
        said = [None]

        def tell(state):
            line = f"{state.get('phase')} have={state.get('have')} short={state.get('short')}"
            if line != said[0]:
                said[0] = line
                print(time.strftime("%H:%M:%S"), line, flush=True)

        until, ticks, jobs = time.monotonic() + 60 * a.minutes, [], []

        def left() -> list:
            rcon("save-all flush")
            now = Box(SERVER / "world", *hole, LOW, SKY, "the_nether")
            return [(x, y, z) for x, y, z in seen if now.rows[y, z][x - now.x0] == ORE]

        def go(want: int) -> str:
            payload = {
                "want": {DEBRIS: want},
                "dimension": NETHER,
                "home": list(spots[0]),
                "explore_cap": 48,
                "starter_tools": False,
                "spare_pickaxes": 0,
                "carry_logs": 0,
                "grab_ores": False,
                "seen_only": True,
            }
            last, events, took = job_driver.run_job(
                bots,
                f"debris-{folder.name[-8:]}-{len(jobs)}",
                "gather",
                [b.body_id for b in bots],
                payload,
                timeout=max(until - time.monotonic(), 1),
                tell=tell,
            )
            ticks.append(took or 0)
            jobs.append({"last": last, "events": events})
            (folder / "job.json").write_text(json.dumps(jobs, indent=1))
            return f"{last['status']} {last.get('reason') or ''}".strip()

        def held() -> int:
            return sum(held_by(b) for b in bots)

        missed, ended = rounds(left, held, go)
        return [
            {
                "case": "ancient debris",
                "pass": not missed,
                "detail": f"{len(seen) - len(missed)} of {len(seen)} from the hole in {sum(ticks)} ticks, "
                f"{held()} held, jobs {ended}" + (f", left {missed}" if missed else ""),
            }
        ]
    finally:
        for bot in bots:
            bot.send("despawn")
            bot.close()
        lab.close()


def held_by(bot: Bridge) -> int:
    """What a bot holds of it."""
    stacks = bot.state()["body"]["inventory"]
    return sum(s["count"] for s in stacks if s["item"] == DEBRIS)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("dug", type=Path)
    parser.add_argument("--bots", type=int, default=2)
    parser.add_argument("--minutes", type=float, default=8)
    a = parser.parse_args()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows = []
    try:
        rows += mine(a, folder)
    except Exception as error:
        record_crash(folder, rows, error)
    return finish(folder, rows, "mine-debris")


if __name__ == "__main__":
    sys.exit(main())
