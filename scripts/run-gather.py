"""Live gather run: the mod's gather job on the real body.

Usage (lab server up, idle lab; start = a feet cell next to trees and stone):
    uv run --locked python scripts/run-gather.py --start X Y Z [--iron | --raw-iron N]
        [--seed N] [--vision-radius R] [--spare-pickaxes N] [--carry-logs N]

Kits an empty inventory, then runs one ``gather`` job per target: a stone pickaxe,
then an iron pickaxe (--iron) or N raw iron (--raw-iron). A target passes when its
job ended DONE and the bot really holds the items. Results folder:
results/companion/<stamp>/, with gather-<target>.json per target (the final job
snapshot, the job's events, the inventory).
"""

import argparse
import sys
from functools import partial

from live_common import digest_on_exit, finish, kit, record_crash, results_folder

from mclab import job_driver
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    start_session,
)
from mclab.companion_progress import write_progress
from mclab.paths import write_json
from mclab.recorder import exclusive_arena
from mclab.run_config import policies
from mclab.run_config_cli import invocation, parse_run
from mclab.run_launch import launch_record, record_outcome
from mclab.run_launch import record_effective_run as record_run

# a target's job is cancelled after this long
TIMEOUTS_S = {"stone_pickaxe": 300, "iron_pickaxe": 900, "raw_iron": 900}
# run settings the gather job takes as they are
JOB_SETTINGS = ("vision_radius", "spare_pickaxes", "carry_logs")


def options(argv=None):
    """(args, resolved run config) of a command line (``None``: this process's)."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--start", nargs=3, type=int, required=True)
    parser.add_argument(
        "--iron", action="store_true", help="then target an iron pickaxe"
    )
    parser.add_argument(
        "--seed",
        type=int,
        help="run in a fresh copy of this natural seed's world (the lab world is flat)",
    )
    parser.add_argument("--vision-radius", type=int, help="blocks seen around, max 64")
    parser.add_argument("--spare-pickaxes", type=int, help="carried below ground")
    parser.add_argument("--carry-logs", type=int, help="0: no kit")
    parser.add_argument(
        "--raw-iron", type=int, metavar="N", help="mine N raw iron, no smelting"
    )
    return parse_run(parser, "gather", argv)


def targets(args) -> list[tuple[str, int]]:
    """(item, count) per job, in order."""
    out = [("stone_pickaxe", 1)]
    if args.raw_iron:
        out.append(("raw_iron", args.raw_iron))
    elif args.iron:
        out.append(("iron_pickaxe", 1))
    return out


def gather(bridge, body, folder, args, number, item, count) -> dict:
    """Run one target's job; keep its evidence and return its summary row."""
    label = item.replace("_", " ")
    want = {"minecraft:" + item: count}
    payload = {"want": want, **{name: getattr(args, name) for name in JOB_SETTINGS}}
    total = len(targets(args))
    show = partial(write_progress, folder, job="gather", done=number, total=total)

    def tell(state):
        show(
            stage=f"{label}: {state.get('phase')}",
            detail=f"have={state.get('have')} short={state.get('short')}",
        )

    show(stage=label)
    snapshot, events, ticks = job_driver.run_job(
        [bridge],
        f"{bridge.episode_id}-{item}",
        "gather",
        [bridge.body_id],
        payload,
        timeout=TIMEOUTS_S[item],
        tell=tell,
    )
    body.observe()
    inventory = body.inventory()
    write_json(
        folder / f"gather-{label.replace(' ', '-')}.json",
        {
            "snapshot": snapshot,
            "events": events,
            "ticks": ticks,
            "inventory": inventory,
        },
    )
    passed, detail = job_driver.judge(want, snapshot, [inventory])
    return {"case": label, "pass": passed, "detail": f"{detail} ticks={ticks}"}


def run(args, config):
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    record_run(folder, config, invocation=invocation())
    write_progress(folder, job="gather", stage="starting")
    rows: list[dict] = []
    wanted = targets(args)
    with exclusive_arena(), companion_world(args.seed):
        bridge = open_bridge(folder)
        memory = None
        try:
            body, memory = start_session(bridge, folder, args.start, **policies(config))
            kit(bridge, inventory=[])
            job_driver.settle(bridge)
            # idle_gaps judges standstills between these two records
            bridge.record("job_started", {"job": "gather"})
            for number, (item, count) in enumerate(wanted):
                rows.append(gather(bridge, body, folder, args, number, item, count))
            bridge.record("job_finished", {"job": "gather"})
        except Exception as error:  # noqa: BLE001 - recorded, run ends as failed
            record_crash(folder, rows, error)
        finally:
            try:
                if memory is not None:
                    end_session(bridge, memory)
            finally:
                bridge.close()
    write_progress(
        folder, job="gather", stage="done", done=len(wanted), total=len(wanted)
    )
    return finish(folder, rows, "run-gather")


def main() -> int:
    args, config = options()
    with digest_on_exit(), launch_record(config):
        result = run(args, config)
        record_outcome(result)
        return result


if __name__ == "__main__":
    sys.exit(main())
