# ruff: noqa: E501
"""Live check: does the redstone of a finished build do what its drawing recorded?

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-circuits.py --build <file.build.json> --origin X Y Z [--at X Y Z] [--ticks 100]

A bot stands by the build while a ``check_circuits`` job watches it (docs/REDSTONE.md). Nothing is changed. Prints how many
machines rest as drawn, run, differ or were not loaded, and what differs; the whole answer is in ``circuits.json`` of the run folder.
"""

import argparse
import importlib.util
import json
import sys
import time
import uuid
from pathlib import Path

from live_common import results_folder

from mclab import jobs_client


def live_build():
    """``live-build.py`` has the bot of a run on one's own server."""
    path = Path(__file__).with_name("live-build.py")
    spec = importlib.util.spec_from_file_location("live_build", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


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
    args = parser.parse_args()
    plan = json.loads(args.build.read_text("utf-8"))
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    x, y, z = args.origin
    bot = live_build().Bot(
        folder, f"C_{uuid.uuid4().hex[:6]}", args.at or [x - 3, y, z]
    )
    bot.enter(first=True)
    try:
        job = f"circuits-{uuid.uuid4().hex[:8]}"
        jobs_client.start_job(
            bot.bridge,
            job,
            "check_circuits",
            [bot.bridge.body_id],
            timeout=120,
            template=plan,
            origin=args.origin,
            ticks=args.ticks,
        )
        deadline = time.monotonic() + 120 + args.ticks / 10
        while time.monotonic() < deadline:
            bot.beat()
            snap = jobs_client.job_snapshot(bot.bridge, job)
            if snap["status"] not in ("RUNNING", "PARKED"):
                break
            time.sleep(0.25)
        else:
            jobs_client.cancel_job(bot.bridge, job, "too_long")
            raise TimeoutError("the check is not over")
    finally:
        bot.leave()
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
    return 0


if __name__ == "__main__":
    sys.exit(main())
