# ruff: noqa: E501
"""Live check: a bot builds redstone devices, throws their switches and sees whether they work.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-redstone.py [--only repeater_clock] [--origin X Y Z] [--rotation 90]

Each device (mcb-core/redstone) is built in creative at its own spot, 12 blocks east of the last, and then tried with a
``try_device`` job. What was built stays in the world to look at; ``--origin`` is where the first one goes. On a server of
its own only (docs/LAB_OPERATIONS.md, "Several servers at once"): it starts that server when it is down and leaves it running.
"""

import argparse
import importlib.util
import json
import sys
import time
import uuid
from pathlib import Path

from live_common import finish, kit, record_crash, results_folder

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.paths import INSTANCE, LAB_INSTANCE, ROOT

DEVICES = ROOT / "mcb-core/redstone/src/main/resources/mcb/devices"
APART = 12
JOB_S = 180  # a device is small: a job that takes longer hangs


def live_build():
    """``live-build.py`` has the bot and the server handling of a run on one's own server."""
    path = Path(__file__).with_name("live-build.py")
    spec = importlib.util.spec_from_file_location("live_build", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def run_job(bot, kind: str, **payload) -> dict:
    job = f"redstone-{uuid.uuid4().hex[:8]}"
    jobs_client.start_job(
        bot.bridge, job, kind, [bot.bridge.body_id], timeout=60, **payload
    )
    deadline = time.monotonic() + JOB_S
    while time.monotonic() < deadline:
        bot.beat()
        snap = jobs_client.job_snapshot(bot.bridge, job)
        if snap["status"] not in ("RUNNING", "PARKED"):
            return snap
        time.sleep(0.25)
    jobs_client.cancel_job(bot.bridge, job, "too_long")
    raise TimeoutError(f"{kind} {payload} not over after {JOB_S} s: {snap['state']}")


def parse(argv=None):
    known = sorted(p.stem for p in DEVICES.glob("*.json"))
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--only", nargs="+", choices=known, default=known)
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument("--rotation", type=int, choices=(0, 90, 180, 270), default=0)
    return parser.parse_args(argv)


def main() -> int:
    args = parse()
    if INSTANCE.name == LAB_INSTANCE:
        print("What it builds stays: set MCLAB_INSTANCE to a server of your own")
        return 2
    live = live_build()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    x, y, z = args.origin
    bot = live.Bot(folder, f"R_{uuid.uuid4().hex[:6]}", [x - 3, y, z])
    ended = {}
    try:
        live.start_server()
        bot.enter(first=True)
        lab = Bridge(folder / "events-lab.sqlite3")
        lab.budget = None
        lab.synchronize()
        kit(lab, player=bot.name, gamemode="creative")
        lab.close()
        for i, device in enumerate(args.only):
            where = {
                "device": device,
                "origin": [x + i * APART, y, z],
                "rotation": args.rotation,
            }
            built = run_job(bot, "creative_build", margin=0, **where)
            state = built["state"]
            record(
                f"{device}: built",
                built["status"] == "DONE",
                {k: state.get(k) for k in ("done", "total", "failed", "elapsed_ticks")},
            )
            tried = run_job(bot, "try_device", **where)
            ended[device] = {"where": where, "built": built, "tried": tried}
            for step in tried["state"]["trial"]:
                record(f"{device}: {step['step']}", step["works"], step["saw"])
            record(
                f"{device}: works",
                tried["status"] == "DONE",
                f"{tried['state']['reason']} {tried['state']['detail']}".strip(),
            )
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        (folder / "devices.json").write_text(json.dumps(ended, indent=1), "utf-8")
        bot.leave()
    return finish(folder, rows, "check-redstone")


if __name__ == "__main__":
    sys.exit(main())
