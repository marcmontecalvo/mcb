# ruff: noqa: E501
"""Live check: a bot builds redstone devices, throws their switches and sees whether they work.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-redstone.py --origin X Y Z [--only repeater_clock] [--rotation 90] [--survival]

Each device (mcb-core/redstone) is built in creative at its own spot, 12 blocks east of the last, and then tried with a
``try_device`` job, and with ``--run`` run by its name with ``run_device`` jobs. With ``--survival`` the bot has iron tools and scaffolding, and takes the device's blocks from a chest. What was built stays in the world to look at; ``--origin`` is where the first one goes. On a server of
its own only (docs/LAB_OPERATIONS.md, "Several servers at once"): it starts that server when it is down and leaves it running.
"""

import argparse
import importlib.util
import json
import sys
import time
import uuid
from collections import Counter
from pathlib import Path

from live_common import finish, kit, record_crash, results_folder

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.build_supply import supply_tool_stacks
from mclab.knowledge import load_vanilla_pack
from mclab.paths import INSTANCE, LAB_INSTANCE, ROOT

DEVICES = ROOT / "mcb-core/redstone/src/main/resources/mcb/devices"
APART = 12
JOB_S = (
    600  # the biggest door takes one bot some minutes: a job that takes longer hangs
)
TELL_S = 20  # how often a long job says how far it is
BUCKETS = {"minecraft:water": "minecraft:water_bucket"}
SURVIVAL_JOB_S = 3600  # one bot, on foot, with scaffolding to put up and take down
CHEST = [-2, 0, 0]  # from the bot's start, which is 3 west of the device
CHEST_SLOTS = 27
STORE = [-2, 0, 2]  # where a run empties a device into


def live_build():
    """``live-build.py`` has the bot and the server handling of a run on one's own server."""
    path = Path(__file__).with_name("live-build.py")
    spec = importlib.util.spec_from_file_location("live_build", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def lab_kit(folder: Path, **fields) -> None:
    """One request to the lab: the game closes a connection that is idle while a job runs."""
    number = len(list(folder.glob("events-lab-*.sqlite3"))) + 1
    lab = Bridge(folder / f"events-lab-{number}.sqlite3")
    lab.budget = None
    lab.synchronize()
    try:
        kit(lab, **fields)
    finally:
        lab.close()


def stacks(counts: Counter) -> list[dict]:
    out = []
    for item, n in sorted(counts.items()):
        if item in BUCKETS.values():  # each takes a slot of its own
            out += [{"item": item, "count": 1}] * n
        else:
            out.append({"item": item, "count": n})
    return out


def with_spares(counts: Counter) -> Counter:
    """A few more of each, as whoever gathers for a machine takes: a block taken out for another may fall out of reach."""
    return Counter(
        {
            item: n if item in BUCKETS.values() else n + max(2, n // 20)
            for item, n in counts.items()
        }
    )


def stocks(counts: Counter) -> list[dict]:
    """Chests with all of it: a big door takes more than one holds. They stand apart, or two would join."""
    slots = [
        {"item": s["item"], "count": min(64, s["count"] - taken)}
        for s in stacks(counts)
        for taken in range(0, s["count"], 64)
    ]
    x, y, z = CHEST
    return [
        {
            "offset": [x, y, z - 2 * n],
            "state": "minecraft:chest[facing=east]",
            "contents": slots[first : first + CHEST_SLOTS],
        }
        for n, first in enumerate(range(0, len(slots), CHEST_SLOTS))
    ]


def materials(drawing: dict, blocks) -> Counter:
    """The items its blocks take, and what is inside them from the start."""
    out: Counter = Counter()
    for mark in "".join(row for layer in drawing["layers"] for row in layer):
        state = drawing["key"].get(mark, "")
        # a door is one item, and water that falls comes from above
        if state and "half=upper" not in state and "level=8" not in state:
            block = state.partition("[")[0]
            out[BUCKETS.get(block) or blocks[block]["item"]] += 1
            if block == "minecraft:kelp":  # it is planted in water of its own
                out["minecraft:water_bucket"] += 1
    for slots in drawing.get("holds", {}).values():
        for slot in slots:
            out[slot["item"]] += slot["count"]
    return out


def drawn(device: str, items: dict[str, str]) -> dict:
    """The drawing for these items; where it says ``$name`` an item is meant."""
    text = (DEVICES / f"{device}.json").read_text("utf-8")
    for name, item in {**json.loads(text).get("with", {}), **items}.items():
        text = text.replace(f'"${name}"', f'"{item}"')
    return json.loads(text)


def to_put(drawing: dict) -> Counter:
    """What the trial puts into chests: the bot has to carry that."""
    out: Counter = Counter()
    for step in drawing["trial"]:
        for slots in step.get("put", {}).values():
            for slot in slots:
                out[slot["item"]] += slot["count"]
    return out


def progress(state: dict) -> str:
    keys = ("reason", "phase", "done", "total", "failed", "elapsed_ticks")
    return " ".join(f"{k}={state[k]}" for k in keys if state.get(k) not in (None, ""))


def run_job(bot, kind: str, limit_s: float = JOB_S, mates=(), **payload) -> dict:
    job = f"redstone-{uuid.uuid4().hex[:8]}"
    # a kit that moved it sets it down first
    bot.bridge.wait(lambda s: s.get("body_state") == "ready", timeout=30)
    jobs_client.start_job(
        bot.bridge,
        job,
        kind,
        [b.bridge.body_id for b in (bot, *mates)],
        timeout=60,
        **payload,
    )
    deadline = time.monotonic() + limit_s
    told = time.monotonic()
    while time.monotonic() < deadline:
        for b in (bot, *mates):
            b.beat()
        snap = jobs_client.job_snapshot(bot.bridge, job)
        if snap["status"] not in ("RUNNING", "PARKED"):
            return snap
        if time.monotonic() - told > TELL_S:
            told = time.monotonic()
            print(f"      {kind}: {progress(snap['state'])}", flush=True)
        time.sleep(0.25)
    jobs_client.cancel_job(bot.bridge, job, "too_long")
    raise TimeoutError(f"{kind} {payload} not over after {limit_s} s: {snap['state']}")


def to_load(drawing: dict) -> Counter:
    """Something to put into its input: what the trial puts there, else what it holds from the start."""
    into = drawing["controls"]["input"]
    return to_put(drawing) or Counter(
        {slot["item"]: slot["count"] for slot in drawing["holds"][into]}
    )


def to_come(drawing: dict) -> Counter:
    """What the trial found in the outputs at the end."""
    last = {}
    for step in drawing["trial"]:
        for expect in step["expect"]:
            if "holds" in expect and expect["part"] in drawing["controls"]["outputs"]:
                last[expect["part"]] = expect["holds"]
    return sum((Counter(holds) for holds in last.values()), Counter())


def run_it(bot, folder, record, device: str, drawing: dict, start: list[int]) -> None:
    """Everything its controls allow, asked for by its name alone: the bot knows where it built it."""
    controls = drawing["controls"]

    def ask(do, **more):
        ended = run_job(bot, "run_device", device=device, do=do, **more)
        return ended["status"] == "DONE", ended["state"]

    stays = "shows" in controls or "button" not in str(drawing["key"])
    words = ["on"] * ("switches" in controls)
    words += ["off"] * ("switches" in controls and stays)
    for do in words + list(controls.get("words", {})):
        ok, state = ask(do)
        record(f"{device}: {do}", ok, state["detail"])
        time.sleep(2)  # a button comes out again
    chest = [a + b for a, b in zip(start, STORE, strict=True)]
    place = [{"offset": STORE, "state": "minecraft:chest[facing=east]"}]
    lab_kit(folder, player=bot.name, at=start, home=True, place=place, inventory=[])
    if "outputs" in controls:  # what the trial left in it
        ok, state = ask("empty")
        record(f"{device}: empty", ok, state["detail"])
    if "input" in controls:
        given = to_load(drawing)
        lab_kit(folder, player=bot.name, inventory=stacks(given))
        ok, state = ask("load")
        record(f"{device}: load", ok and state["moved"] == given, state["detail"])
    if "input" in controls and "outputs" in controls:
        if "switches" in controls:
            ask("on")
        # it takes as long as it did in the trial, and no less comes out
        time.sleep(sum(step["ticks"] for step in drawing["trial"]) / 20 + 5)
        ok, state = ask("empty", into=chest)
        record(
            f"{device}: empty into a chest",
            ok and state["moved"] == to_come(drawing),
            state["detail"],
        )
        if "switches" in controls:
            ask("off")


def parse(argv=None):
    known = sorted(p.stem for p in DEVICES.glob("*.json"))
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--only", nargs="+", choices=known, default=known)
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument(
        "--feet",
        type=int,
        nargs=3,
        help="where the bot starts (default: 3 west of the first one); for a device that goes into the ground, a place on top of it",
    )
    parser.add_argument("--rotation", type=int, choices=(0, 90, 180, 270), default=0)
    parser.add_argument("--survival", action="store_true")
    parser.add_argument(
        "--bots", type=int, default=1, help="how many build it (with --survival)"
    )
    parser.add_argument(
        "--run", action="store_true", help="then run it by its name (run_device), too"
    )
    parser.add_argument(
        "--with",
        dest="items",
        nargs="+",
        default=[],
        metavar="NAME=ITEM",
        help="other items than the drawing's own (one device only)",
    )
    return parser.parse_args(argv)


def main() -> int:
    args = parse()
    if INSTANCE.name == LAB_INSTANCE:
        print("What it builds stays: set MCLAB_INSTANCE to a server of your own")
        return 2
    items = dict(pair.split("=", 1) for pair in args.items)
    live = live_build()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    x, y, z = args.origin
    bot = live.Bot(folder, f"R_{uuid.uuid4().hex[:6]}", args.feet or [x - 3, y, z])
    mates = [
        live.Bot(folder, f"R{n}_{uuid.uuid4().hex[:6]}", [x - 3, y, z + 2 * n])
        for n in range(1, args.bots if args.survival else 1)
    ]
    ended = {}
    try:
        live.start_server()
        for b in (bot, *mates):
            b.enter(first=True)
        blocks = load_vanilla_pack().blocks
        lab_kit(
            folder,
            player=bot.name,
            gamemode="survival" if args.survival else "creative",
        )
        for i, device in enumerate(args.only):
            where = {
                "device": device,
                "origin": [x + i * APART, y, z],
                "rotation": args.rotation,
            }
            drawing = drawn(device, items)
            if items:
                where["with"] = items
            build = {"kind": "creative_build", "margin": 0}
            if args.survival:
                start = [where["origin"][0] - 3, y, z]
                stock = stocks(with_spares(materials(drawing, blocks)))
                tools = [
                    *supply_tool_stacks(),
                    {"item": "minecraft:scaffolding", "count": 64},
                ]
                lab_kit(
                    folder,
                    player=bot.name,
                    at=start,
                    home=True,
                    place=stock,
                    inventory=tools,
                )
                for n, mate in enumerate(mates, 1):
                    beside = [start[0], y, z + 2 * n]
                    lab_kit(
                        folder,
                        player=mate.name,
                        gamemode="survival",
                        at=beside,
                        home=True,
                        inventory=tools,
                    )
                chests = [
                    [a + b for a, b in zip(start, chest["offset"], strict=True)]
                    for chest in stock
                ]
                build = {
                    "kind": "build",
                    "margin": 1,
                    "supply_chests": chests,
                    "limit_s": SURVIVAL_JOB_S,
                }
            crew = mates if args.survival else ()
            built = run_job(bot, mates=crew, **build, **where)
            if args.survival and to_put(drawing):
                lab_kit(folder, player=bot.name, inventory=stacks(to_put(drawing)))
            state = built["state"]
            record(
                f"{device}: built",
                built["status"] == "DONE",
                {
                    k: state[k]
                    for k in (
                        "done",
                        "total",
                        "failed",
                        "stop",
                        "counts",
                        "elapsed_ticks",
                    )
                    if k in state
                },
            )
            if args.survival and built["status"] != "DONE":
                ended[device] = {"where": where, "built": built}
                continue  # it would dig its way to the switch of half a machine
            tried = run_job(bot, "try_device", slow=True, **where)
            if args.survival:
                # let go of it, or nothing can be built there again
                jobs_client.release_job(bot.bridge, built["id"])
            ended[device] = {"where": where, "built": built, "tried": tried}
            for step in tried["state"]["trial"]:
                record(f"{device}: {step['step']}", step["works"], step["saw"])
            record(
                f"{device}: works",
                tried["status"] == "DONE",
                f"{tried['state']['reason']} {tried['state']['detail']}".strip(),
            )
            if args.run:
                beside = args.feet or [x + i * APART - 3, y, z]
                run_it(bot, folder, record, device, drawing, beside)
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        (folder / "devices.json").write_text(json.dumps(ended, indent=1), "utf-8")
        for b in (bot, *mates):
            b.leave()
    return finish(folder, rows, "check-redstone")


if __name__ == "__main__":
    sys.exit(main())
