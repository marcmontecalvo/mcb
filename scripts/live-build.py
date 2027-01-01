# ruff: noqa: E501
"""A crew builds a plan on a server of its own, and goes on when the server stops or crashes.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/live-build.py --build <build.json> --origin X Y Z --bots 10

``--origin`` is where the plan's lowest north-west corner goes. The build is asked for with ``survives_restart``: when the server is
gone this script starts it again and brings the same bots back, and the build goes on from the last world save. When this script or the
computer went down too, run it again with ``--go-on <job>``, which it prints at the start. ``--stop-at`` and ``--kill-at`` (shares of the
build) stop and kill the server on purpose, to check just that; ``--check`` compares every block with the plan at the end.

With ``--survival`` the crew builds on foot: each bot gets iron tools, food, scaffolding and its share of the materials in full
shulker boxes, which it sets down beside the site; what does not fit the bag it is handed once those stand, and nothing after that. For a
large site ``--round`` starts the bots on all four sides of it, so that the boxes stand there too, and ``--dig`` gives each of them diamond
shovels for a deep hole (an iron one digs 250 blocks). Who has worn out a pickaxe, an axe or a shovel is given a new one, and who has no food left some. A build that ended with cells left is taken up
by the same bots, with what they still carry, by ``--again <job>``.
"""

import argparse
import http.client
import json
import os
import signal
import sys
import time
import uuid
from pathlib import Path

from live_common import finish, kit, record_crash, results_folder, state_matches
from rcon import Rcon

from mclab import boxed, build_plan, jobs_client, server
from mclab.bridge import Bridge
from mclab.build_supply import supply_tool_stacks
from mclab.knowledge import load_vanilla_pack
from mclab.paths import INSTANCE, LAB_INSTANCE

START_S, STOP_S, BACK_S = 180, 90, 60
# in the bag of a survival bot, besides its tools and its boxes
CARRIED = [
    {"item": "minecraft:cooked_beef", "count": 64},
    {"item": "minecraft:scaffolding", "count": 128},
    {"item": "minecraft:shears", "count": 1},
]
# a worn out one is replaced: dug by hand, stone and deepslate drop nothing
TOOLS = ("pickaxe", "axe", "shovel")
FOOD = {"minecraft:cooked_beef", "minecraft:bread"}
LASTING = '[enchantments={"minecraft:unbreaking":3,"minecraft:efficiency":3}]'
# how often that is looked at: a new one that lay before full hands has been picked up by then
TOOLS_S = 600
POLL_S = 0.5
# A bot the build let go helps again after this long.
AGAIN_S = 300
# Questions in a row that a running server may leave without an answer: a long tick,
# not its end. Its bots work on meanwhile.
PATIENCE = 12
# boxes a bot is handed at once: what else it carries takes the other slots
BAG = 24
# four dig 6,200 blocks: a tenth of the hole for the base dome is 5,400
DIAMOND = [{"item": "minecraft:diamond_shovel", "count": 1}] * 4
# how far round the plan an ended build's boxes are looked for, and how many boxes and scaffolds a job is told of
ROUND, MOST_BOXES, MOST_SCAFFOLDS = 12, 64, 4096
AIRS = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"}
GONE = (OSError, http.client.HTTPException, TimeoutError)


def wait(what, predicate, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(0.25)
    raise TimeoutError(f"{what}: not after {timeout} s")


def down() -> bool:
    return server.status()["state"] in ("stopped", "exited")


def start_server():
    if server.status()["state"] != "running":
        if down():
            server.stop_orphans()
            server.start()
        wait("server start", lambda: server.status()["state"] == "running", START_S)


def stop_server():
    server.stop()
    wait("server stop", down, STOP_S)


def kill_server():
    """As a crash: no world save, no shutdown hook."""
    pids = server.orphans()  # every JVM of this instance, supervised or not
    if len(pids) != 1:
        raise RuntimeError(f"expected one JVM of {INSTANCE.name}, found {pids}")
    os.kill(pids[0], getattr(signal, "SIGKILL", signal.SIGTERM))
    wait("killed server gone", down, STOP_S)


class Bot:
    def __init__(self, folder: Path, name: str, feet):
        self.folder, self.name, self.feet = folder, name, feet
        self.launch = 0
        self.bridge: Bridge | None = None

    def open(self) -> Bridge:
        self.launch += 1
        bridge = Bridge(self.folder / f"events-{self.name}-{self.launch}.sqlite3")
        bridge.budget = None
        bridge.synchronize()
        bridge.lab, bridge.scoped, bridge.gapless = False, True, False
        self.bridge = bridge
        return bridge

    def enter(self, first: bool):
        x, y, z = self.feet
        place = {"position": [x + 0.5, y, z + 0.5]} if first else {"keep_state": True}
        self.open().send(
            "spawn",
            name=self.name,
            coexist=True,
            companion=True,
            replace=True,
            stream=True,
            **place,
        )
        self.bridge.wait(lambda s: s.get("body_state") == "ready", timeout=BACK_S)

    def beat(self):
        self.bridge.send("heartbeat")
        self.bridge.drain()

    def drop(self):
        if self.bridge is not None and not self.bridge.closed:
            self.bridge.close()

    def leave(self):
        if self.bridge is not None and not self.bridge.closed:
            try:
                self.bridge.send("despawn")
            except GONE:
                pass
            self.bridge.close()


class Build:
    def __init__(self, args, folder: Path):
        self.args, self.folder = args, folder
        self.job = args.go_on or f"live-{uuid.uuid4().hex[:6]}"
        x, y, z = args.feet or [args.origin[0] - 4, args.origin[1], args.origin[2]]
        tag = (args.again or self.job)[-6:]
        dx, dz = (2, 0) if args.along == "x" else (0, 2)
        spots = [[x + dx * i, z + dz * i] for i in range(args.bots)]
        if args.round:
            w, _, d = json.loads(args.build.read_text(encoding="utf-8"))["size"]
            ox, _, oz = args.origin
            spots = boxed.round_the_site((ox, oz), (ox + w - 1, oz + d - 1), args.bots)
        self.bots = [
            Bot(folder, f"B{i}_{tag}", [a, y, b]) for i, (a, b) in enumerate(spots)
        ]
        self.later: dict[str, list[dict]] = {}  # the kits still to be handed out

    def snapshot(self) -> dict:
        return jobs_client.job_snapshot(self.bots[0].bridge, self.job)

    def kits(self, plan: dict):
        """What each bot is given, in turn."""
        if not self.args.survival:
            yield from ({"gamemode": "creative"} for _ in self.bots)
            return
        pack = load_vanilla_pack()
        rows = boxed.boxes(boxed.bill(plan, pack), pack)
        print(f"{len(rows)} boxes for {len(self.bots)} bots", flush=True)
        tools = supply_tool_stacks()
        if self.args.dig:
            tools = [t for t in tools if "shovel" not in t["item"]] + DIAMOND
        for bot, share in zip(
            self.bots, boxed.shared(rows, len(self.bots)), strict=True
        ):
            first, *rest = (
                {"gamemode": "survival", "inventory": tools + CARRIED + batch}
                for batch in boxed.batches(share, BAG)
            )
            if rest:
                self.later[bot.name] = rest
            yield first

    def hand_out(self):
        """The next boxes for each bot that has set all of its own down."""
        for bot in self.bots:
            rest = self.later.get(bot.name)
            if not rest or any(
                "shulker_box" in s["item"]
                for s in bot.bridge.state()["body"]["inventory"]
            ):
                continue
            lab = Bridge(self.folder / f"events-lab-{bot.name}-{len(rest)}.sqlite3")
            lab.budget = None
            lab.synchronize()
            kit(lab, player=bot.name, **rest[0])
            rest.pop(0)
            lab.close()
            print(
                f"{bot.name} is handed its next boxes, {len(rest)} times more",
                flush=True,
            )
            if not rest:
                del self.later[bot.name]

    def begin(self, plan: dict):
        lab = Bridge(self.folder / "events-lab.sqlite3")
        lab.budget = None
        lab.synchronize()
        kits = None if self.args.again else self.kits(plan)
        for bot in self.bots:
            bot.enter(first=kits is not None)
            if kits is not None:
                kit(lab, player=bot.name, **next(kits))
        lab.close()
        found = self.standing(plan) if self.args.again else {}
        jobs_client.start_job(
            self.bots[0].bridge,
            self.job,
            "build" if self.args.survival else "creative_build",
            [b.bridge.body_id for b in self.bots],
            template=plan,
            origin=self.args.origin,
            margin=1 if self.args.survival else 0,
            survives_restart=True,
            timeout=60,
            **found,
        )

    def standing(self, plan: dict) -> dict:
        """What an ended build left round its site: its scaffolding and its boxes. The site itself is cleared already, and a
        clearing now would fell the trees that were drawn."""
        cells = build_plan.Template.from_build(plan, tuple(self.args.origin), 0).cells
        low = [min(c[i] for c in cells) - (0 if i == 1 else ROUND) for i in range(3)]
        high = [max(c[i] for c in cells) + ROUND for i in range(3)]
        scaffolds, boxes = [], []
        for box in jobs_client.dump_boxes([low, high]):
            for x, y, z, state in (
                c[:4]
                for c in jobs_client.region_dump(self.bots[0].bridge, box)["cells"]
            ):
                name = state.split("[")[0]
                if cells.get((x, y, z), "minecraft:air").split("[")[0] == name:
                    continue
                if name == "minecraft:scaffolding":
                    scaffolds.append([x, y, z])
                elif name.endswith("shulker_box") and (x, y, z) not in cells:
                    boxes.append([x, y, z])
        print(f"{len(scaffolds)} scaffolds and {len(boxes)} boxes stand", flush=True)
        return {
            "phase": "details",
            "scaffolds": scaffolds[:MOST_SCAFFOLDS],
            "supply_chests": boxes[:MOST_BOXES],
        }

    def back(self) -> dict:
        """The server is up again: the same bots log in, and the build goes on with all of them."""
        for bot in self.bots:
            for left in range(3, -1, -1):
                bot.drop()
                try:
                    # where it stood it may fall to its death each time: then it starts from the ground
                    bot.enter(first=left < 2)
                    break
                # it was falling as the server went down, and died; or the server is busy
                except TimeoutError:
                    if not left:
                        raise

        came = [0, time.monotonic()]

        def together():
            for bot in self.bots:
                bot.beat()
            snap = self.snapshot()
            crew = len(snap.get("bodies") or [])
            if crew != came[0]:
                came[:] = crew, time.monotonic()
            # one the build let go before the restart does not come back to it
            whole = crew == len(self.bots) or crew and time.monotonic() - came[1] > 5
            return snap["status"] not in ("PARKED", "RUNNING") or whole and snap

        try:
            together_now = wait("the crew goes on", together, BACK_S)
        except TimeoutError as error:
            snap = self.snapshot()
            raise TimeoutError(
                f"{error}: {snap['status']}, {sorted(snap.get('bodies') or [])}, {snap['state'].get('waits')}"
            ) from error
        snap = self.snapshot() if together_now is True else together_now
        if snap["status"] != "RUNNING":
            return snap
        for bot in self.bots:  # one it let go helps again
            if bot.bridge.body_id not in (snap.get("bodies") or []):
                try:
                    jobs_client.join_job(bot.bridge, self.job, bot.bridge.body_id)
                except jobs_client.JobError as error:
                    if "body_in_job" not in str(error):
                        raise  # else it has come back since the snapshot: the server was slow
                print(f"{bot.name} joins again", flush=True)
        return self.snapshot()


def come_back(build) -> dict:
    """Brings the bots back to a server that was gone; one slow to come up is asked again."""
    for left in range(4, -1, -1):
        for bot in build.bots:
            bot.drop()
        time.sleep(2)
        try:
            start_server()
            return build.back()
        except GONE as error:
            if not left:
                raise
            print(f"not back yet: {error}", flush=True)
            time.sleep(10)


def join_again(bots, snap: dict, away: dict, now: float) -> list:
    """The bots the build let go AGAIN_S ago, to help again; ``away`` keeps since when each is out.

    A build of hours goes on round a bot that was shut in: what it stood behind is another place by then. Two of the
    tower's ten stood idle until the next restart (December 31).
    """
    here = snap.get("bodies") or []
    if snap["status"] != "RUNNING" or not here:
        away.clear()
        return []
    for bot in bots:
        if bot.bridge.body_id in here:
            away.pop(bot.name, None)
        else:
            away.setdefault(bot.name, now)
    due = [bot for bot in bots if now - away.get(bot.name, now) >= AGAIN_S]
    for bot in due:
        away[bot.name] = now
    return due


def replenish(bots, command) -> None:
    """Who has no pickaxe, axe or shovel left is given one, and who has no food some, as an operator does with /give."""
    for bot in bots:
        held = [s["item"] for s in bot.bridge.state()["body"]["inventory"]]
        for tool in TOOLS:
            if not any(item.endswith(f"_{tool}") for item in held):
                command(f"give {bot.name} minecraft:diamond_{tool}{LASTING} 1")
                print(f"{bot.name} is given a new {tool}", flush=True)
        if not FOOD.intersection(held):
            command(f"give {bot.name} minecraft:cooked_beef 64")
            print(f"{bot.name} is given food", flush=True)


def share(snap: dict) -> float:
    state = snap["state"]
    return (state.get("done") or 0) / max(1, state.get("total") or 1)


def mended(cells: dict) -> dict:
    """The cells as the crew builds them: the upper half of a door goes by its lower half (old files name it wrongly)."""
    out = dict(cells)
    for (x, y, z), state in sorted(cells.items(), key=lambda cell: cell[0][1]):
        name = state.split("[")[0]
        below = out.get((x, y - 1, z), "")
        if (
            name.endswith("_door")
            and below.startswith(name + "[")
            and "half=lower" in below
        ):
            out[(x, y, z)] = below.replace("half=lower", "half=upper")
    return out


def compare(bridge: Bridge, plan: dict, origin) -> dict:
    """What does not stand as drawn, by cell."""
    cells = mended(build_plan.Template.from_build(plan, tuple(origin), 0).cells)
    low = [min(c[i] for c in cells) for i in range(3)]
    high = [max(c[i] for c in cells) for i in range(3)]
    stands: dict = {}
    for box in jobs_client.dump_boxes([low, high]):
        dump = jobs_client.region_dump(bridge, box)
        stands.update({tuple(c[:3]): c[3] for c in dump["cells"]})
    air = "minecraft:air"
    return {
        ",".join(map(str, c)): [want, stands.get(tuple(c), air)]
        for c, want in cells.items()
        if not state_matches(want, stands.get(tuple(c), air))
        and not (want in AIRS and stands.get(tuple(c), air) in AIRS)
    }


def drive(build: Build, plan: dict, record) -> dict:
    args = build.args
    trials = [
        t for t in ((args.stop_at, "stop"), (args.kill_at, "kill")) if t[0] is not None
    ]
    told = looked = 0.0
    away = {}
    missed = 0
    while True:
        try:
            for bot in build.bots:
                bot.beat()
            snap = build.snapshot()
            build.hand_out()
            if args.survival and time.monotonic() - looked >= TOOLS_S:
                looked = time.monotonic()
                console = Rcon(60)
                try:
                    replenish(build.bots, console)
                finally:
                    console.sock.close()
            for bot in join_again(build.bots, snap, away, time.monotonic()):
                jobs_client.join_job(bot.bridge, build.job, bot.bridge.body_id)
                print(
                    f"{bot.name} was let go ({snap['state'].get('stall_reason')}) and joins again",
                    flush=True,
                )
            missed = 0
        except (*GONE, jobs_client.JobError) as error:
            missed += 1
            if missed <= PATIENCE and server.status()["state"] == "running":
                print(f"no answer ({missed}): {error}", flush=True)
                time.sleep(5)
                continue
            missed = 0
            print(f"the server is gone: {error}", flush=True)
            snap = come_back(build)
            record(
                "went on after the server was gone",
                snap["status"] == "RUNNING",
                snap["state"].get("done"),
            )
        if time.monotonic() - told >= 60:
            told = time.monotonic()
            state = snap["state"]
            print(
                f"{time.strftime('%H:%M:%S')} {snap['status']} {state.get('done')} / {state.get('total')}",
                flush=True,
            )
        if snap["status"] not in ("RUNNING", "PARKED"):
            return snap
        if trials and share(snap) >= trials[0][0]:
            _, how = trials.pop(0)
            before = snap["state"]["done"]
            for bot in build.bots:
                bot.drop()
            (stop_server if how == "stop" else kill_server)()
            start_server()
            snap = build.back()
            state = snap["state"]
            record(
                f"went on after a {how}",
                snap["status"] == "RUNNING" and len(snap["bodies"]) == args.bots,
                {
                    "before": before,
                    "after": state.get("done"),
                    "bodies": len(snap["bodies"]),
                    "status": snap["status"],
                },
            )
        time.sleep(POLL_S)


def parse(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--build", type=Path, required=True)
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument(
        "--feet",
        type=int,
        nargs=3,
        help="where the first bot stands, the others in a row from it",
    )
    parser.add_argument(
        "--along", choices=("x", "z"), default="z", help="which way that row goes"
    )
    parser.add_argument(
        "--round",
        action="store_true",
        help="the bots start on all four sides of the site, at the height of --feet",
    )
    parser.add_argument(
        "--dig",
        action="store_true",
        help="diamond shovels, for a site with a deep hole",
    )
    parser.add_argument("--bots", type=int, default=10)
    parser.add_argument("--survival", action="store_true")
    parser.add_argument("--go-on", metavar="JOB")
    parser.add_argument(
        "--again",
        metavar="JOB",
        help="that build has ended with cells left: its bots come back with what they have, and a new one does the rest",
    )
    parser.add_argument("--stop-at", type=float)
    parser.add_argument("--kill-at", type=float)
    parser.add_argument("--check", action="store_true")
    return parser.parse_args(argv)


def main() -> int:
    args = parse()
    if INSTANCE.name == LAB_INSTANCE:
        print("This restarts its server: set MCLAB_INSTANCE to one of your own")
        return 2
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    plan = json.loads(args.build.read_text(encoding="utf-8"))
    build = Build(args, folder)
    print(f"JOB {build.job}  (go on with --go-on {build.job})  -> {folder}", flush=True)
    began = time.monotonic()
    try:
        start_server()
        if args.go_on:
            build.back()
        else:
            build.begin(plan)
        snap = drive(build, plan, record)
        state = snap["state"]
        record(
            "the build is done",
            snap["status"] == "DONE",
            {
                "status": snap["status"],
                "done": state.get("done"),
                "total": state.get("total"),
                "failed": state.get("failed"),
                "minutes": round((time.monotonic() - began) / 60, 1),
                "ticks": state.get("elapsed_ticks"),
            },
        )
        if args.check:
            wrong = compare(build.bots[0].bridge, plan, args.origin)
            (folder / "wrong.json").write_text(
                json.dumps(wrong, indent=0), encoding="utf-8"
            )
            record(
                "every block is right",
                not wrong,
                f"{len(wrong)} differ {dict(list(wrong.items())[:5])}",
            )
        try:
            jobs_client.release_job(build.bots[0].bridge, build.job)
        except jobs_client.JobError:
            pass  # nothing of it is kept: it ended with cells it could not do
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        for bot in build.bots:
            bot.leave()
    return finish(folder, rows, "live-build")


if __name__ == "__main__":
    sys.exit(main())
