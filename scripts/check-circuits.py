# ruff: noqa: E501
"""Live check: does the redstone of a finished build do what its drawing recorded?

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-circuits.py --build <file.build.json> --origin X Y Z [--at X Y Z] [--ticks 100] [--use] [--prove [--slow] [--carry ITEM=COUNT ...]] [--bots 4]

A bot stands by the build while a ``check_circuits`` job watches it (docs/REDSTONE.md). Without ``--use`` nothing is
changed; with it bots use the levers and buttons, and put the levers back. ``--prove``: bots find out whether each machine does
what it is for, and with ``--slow`` they wait for what has to grow; with ``--carry`` they walk, as in survival, and use what they were given. Prints what each machine is for and how many
rest as drawn, run, differ or were not loaded, and what differs; the whole answer is in ``circuits.json`` of the run folder.
"""

import argparse
import importlib.util
import json
import sys
import time
import uuid
from pathlib import Path

from live_common import kit, results_folder

from mclab import jobs_client
from mclab.bridge import Bridge


def carried(asked: list[str]) -> list[dict]:
    """``ITEM=COUNT`` as the stacks of a kit; an item may have its data behind it."""
    out = []
    for one in asked:
        item, _, count = one.rpartition("=")
        out.append({"item": item, "count": int(count)})
    return out


def live_build():
    """``live-build.py`` has the bot of a run on one's own server."""
    path = Path(__file__).with_name("live-build.py")
    spec = importlib.util.spec_from_file_location("live_build", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def tell(snap: dict, told: set, last: bool) -> None:
    """Prints what each machine is for as soon as its trial is over, and at the end the ones without one."""
    for number, one in enumerate(snap["state"].get("purposes") or []):
        if number in told or one.get("works") is None and not last:
            continue
        told.add(number)
        works = {True: "WORKS", False: "FAILS", None: "OPEN"}[one.get("works")]
        print(
            f"{works} {one['is']} at {one['at']}: {one['what']}. {one['saw']}",
            flush=True,
        )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--build", type=Path, required=True)
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument(
        "--at",
        type=int,
        nargs=3,
        help="where the bot stands: open ground (default: 3 west of the origin)",
    )
    parser.add_argument("--ticks", type=int, default=100)
    parser.add_argument(
        "--use",
        action="store_true",
        help="then use every lever and button of a machine and see what reacts",
    )
    parser.add_argument(
        "--prove",
        action="store_true",
        help="then try each machine that a bot knows the purpose of and see whether it does its job",
    )
    parser.add_argument(
        "--slow", action="store_true", help="with --prove: wait for plants, too"
    )
    parser.add_argument(
        "--carry",
        nargs="+",
        metavar="ITEM=COUNT",
        help="with --prove: the bots stay in survival and have these things, and nothing else",
    )
    parser.add_argument("--bots", type=int, default=1)
    args = parser.parse_args()
    plan = json.loads(args.build.read_text("utf-8"))
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    x, y, z = args.origin
    name = uuid.uuid4().hex[:6]
    live = live_build()
    crew = [
        live.Bot(
            folder,
            f"C{i}_{name}",
            [(args.at or [x - 3, y, z])[0] - i, *(args.at or [x - 3, y, z])[1:]],
        )
        for i in range(args.bots)
    ]
    for one in crew:
        one.enter(first=True)
    if args.use or args.prove:  # they fly to the switches
        lab = Bridge(folder / "events-lab.sqlite3")
        lab.budget = None
        lab.synchronize()
        for one in crew:
            if args.carry:
                kit(
                    lab,
                    player=one.name,
                    gamemode="survival",
                    inventory=carried(args.carry),
                )
            else:
                kit(lab, player=one.name, gamemode="creative")
        lab.close()
    bot = crew[0]
    try:
        job = f"circuits-{uuid.uuid4().hex[:8]}"
        jobs_client.start_job(
            bot.bridge,
            job,
            "check_circuits",
            [one.bridge.body_id for one in crew],
            timeout=120,
            template=plan,
            origin=args.origin,
            ticks=args.ticks,
            use=args.use,
            prove=args.prove,
            slow=args.slow,
        )
        told: set = set()
        deadline = (
            time.monotonic()
            + 120
            + args.ticks / 10
            + 3_000 * args.use
            + 3_000 * args.prove
            + 7_000 * args.slow
        )
        while time.monotonic() < deadline:
            for one in crew:
                one.beat()
            snap = jobs_client.job_snapshot(bot.bridge, job)
            tell(snap, told, last=False)
            if snap["status"] not in ("RUNNING", "PARKED"):
                break
            time.sleep(0.25)
        else:
            jobs_client.cancel_job(bot.bridge, job, "too_long")
            raise TimeoutError("the check is not over")
    finally:
        for one in crew:
            one.leave()
    (folder / "circuits.json").write_text(json.dumps(snap, indent=1), "utf-8")
    seen = snap["state"].get("circuits")
    if seen is None:
        print(f"FAIL {snap['state']['reason']}")
        return 1
    counts = {k: seen[k] for k in ("machines", "as_drawn", "run", "differ", "unseen")}
    print(f"CIRCUITS {json.dumps(counts)} -> {folder}")
    for machine in seen["differing"]:
        print(f"DIFFERS {machine['at']} to {machine['to']}: {machine['differ']} of {machine['parts']} parts")  # fmt: skip
        for cell in machine["cells"]:
            print(f"    {cell['pos']} drawn {cell['drawn']}, is {cell['is']}")
    tell(snap, told, last=True)
    used = snap["state"].get("switches")
    if used:
        counts = {k: len(v) if isinstance(v, list) else v for k, v in used.items()}
        print(f"SWITCHES {json.dumps(counts)}")
        print(f"    nothing reacts to {used['dead'][:20]}")
        print(f"    not reached {used['unreached'][:20]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
