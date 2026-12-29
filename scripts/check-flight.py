# ruff: noqa: E501
"""Live check of walks that take to the air (docs/NAVIGATION.md, "Flying"), through the ``goto`` op.

- far: 1,000 blocks out and back, --times in all: each is one flight that lands within 4 blocks of the goal,
  unhurt, and the walk ends there.
- stop: a goto stopped in mid-air is over at once, and the body still comes down on dry ground unhurt.
- kept: with the rockets kept back for their owner, the same far walk starts on foot.
On the lab's flat world the body starts on the plain far under the platform. --seed runs in a fresh copy of that
natural world instead, from its spawn: over hills, trees and water a landing is as near as there is open ground, so
there the far case only wants each flight to end in one within 48 blocks, with no more than a bump (3 damage).
--far sets the distance, for a goal at sea leaves no ground to set out from again.
Run on the server MCLAB_INSTANCE names. Exit 0 only if no case failed.
"""

import argparse
import math
import sys
import time

from live_common import (
    digest_on_exit,
    feet_cell,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
)

from mclab import jobs_client
from mclab.companion_body import companion_world
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

CASES = ("far", "stop", "kept")
FAR = 1000
LANDS_WITHIN = 4.0
ROCKETS = 32
PLAIN = [1300.5, -60, 1000.5]  # the flat world's ground, clear of the lab's platform
ROUGH_WITHIN = 48.0
BUMP = 3.0
FLIGHT_S = 120
HIGH = 15  # blocks over the start: well off the ground
KIT = [
    {"item": "minecraft:elytra", "count": 1},
    {"item": "minecraft:firework_rocket", "count": ROCKETS},
]


def options(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", nargs="+", choices=CASES, help="run only these cases")
    parser.add_argument("--times", type=int, default=5, help="flights of the far case")
    parser.add_argument("--seed", type=int, help="fly in this natural world")
    parser.add_argument("--far", type=int, default=FAR, help="blocks to fly")
    return parser.parse_args(argv)


def check_flight(
    finished: list[dict], hurt: float, within: float = LANDS_WITHIN, bump: float = 0.0
) -> str | None:
    """What was wrong with a far walk's flight, from its flight_finished events and the health it cost."""
    if len(finished) != 1:
        return f"{len(finished)} flights"
    if finished[0].get("state") != "done":
        return f"flight {finished[0].get('state')} {finished[0].get('reason')}"
    if float(finished[0]["left"]) > within:
        return f"landed {finished[0]['left']} off"
    return f"hurt {hurt}" if hurt > bump else None


@script_run("flight")
def main(argv=None) -> int:
    args = options(sys.argv[1:] if argv is None else argv)
    wanted = args.only or CASES
    folder = results_folder()
    rows: list[dict] = []

    def line(case, problem, **fields):
        text = " ".join(f"{k}={v}" for k, v in fields.items())
        print(
            f"RESULT {case} {'FAIL ' + problem if problem else 'PASS'} {text}",
            flush=True,
        )
        rows.append(
            {
                "case": case,
                "pass": not problem,
                "detail": f"{problem or ''} {text}".strip(),
            }
        )

    within, bump = (LANDS_WITHIN, 0.0) if args.seed is None else (ROUGH_WITHIN, BUMP)
    with exclusive_arena(), companion_world(args.seed):
        bridge = open_bridge(folder)

        def health() -> float:
            return float(bridge.state()["body"].get("health", 20.0))

        def seen(kind: str, since: int) -> list[dict]:
            return [e["data"] for e in bridge.events[since:] if e["type"] == kind]

        def rockets() -> int:
            stacks = bridge.state()["body"].get("inventory") or []
            return sum(
                s["count"]
                for s in stacks
                if s.get("item") == "minecraft:firework_rocket"
            )

        def far(goal):
            kit(bridge, inventory=KIT)
            since, before, started = len(bridge.events), health(), time.monotonic()
            if args.seed is None:
                jobs_client.goto(bridge, jobs_client.near(goal, 2), timeout=FLIGHT_S)
            else:  # how high the ground is there nobody knows yet: the walk ends with the flight
                jobs_client.send_goto(bridge, jobs_client.near(goal, 2))
                bridge.wait(lambda _s: seen("flight_finished", since), timeout=FLIGHT_S)
                bridge.send("cancel_route")
            finished = seen("flight_finished", since)
            line(
                "far",
                check_flight(finished, before - health(), within, bump),
                left=finished[0]["left"] if finished else None,
                rockets=ROCKETS - rockets(),
                wall_s=round(time.monotonic() - started, 1),
            )

        def stop(goal):
            kit(bridge, inventory=KIT)
            floor, before, since = (
                feet_cell(bridge.state())[1],
                health(),
                len(bridge.events),
            )
            sequence = jobs_client.send_goto(bridge, jobs_client.near(goal, 2))
            bridge.wait(
                lambda s: s["body"]["position"][1] > floor + HIGH, timeout=FLIGHT_S
            )
            bridge.send("cancel_route")
            try:
                jobs_client.wait_goto(bridge, sequence, timeout=5)
                problem = "the stopped walk arrived"
            except jobs_client.GotoError as error:
                problem = None if error.reason == "cancelled" else error.reason
            height = bridge.state()["body"]["position"][1] - floor
            bridge.wait(
                lambda s: s["body"]["on_ground"]
                and (args.seed is not None or s["body"]["position"][1] < floor + 2),
                timeout=FLIGHT_S,
            )
            hurt = before - health()
            stops = [e for e in seen("flight_progress", since) if e.get("landing")]
            line(
                "stop",
                problem or (f"hurt {hurt}" if hurt > bump else None),
                stopped_at=round(height, 1),
                landing=stops[-1]["landing"] if stops else None,
            )

        def kept(goal):
            kit(bridge, inventory=KIT)
            since = len(bridge.events)
            policy = jobs_client.walk_policy(
                reserve={"minecraft:firework_rocket": ROCKETS}
            )
            sequence = jobs_client.send_goto(
                bridge, jobs_client.near(goal, 2), policy=policy
            )
            bridge.wait(
                lambda _s: seen("native_route_finished", since)
                or seen("flight_started", since),
                timeout=60,
            )
            bridge.send("cancel_route")
            try:
                jobs_client.wait_goto(bridge, sequence, timeout=5)
            except jobs_client.GotoError:
                pass
            line("kept", "it flew" if seen("flight_started", since) else None)

        try:
            place = {"position": PLAIN} if args.seed is None else {"companion": True}
            bridge.send("spawn", **place)
            bridge.wait(lambda s: s["state"] == "ready", timeout=60)
            home = feet_cell(bridge.state())
            away = [home[0] + args.far, home[1], home[2]]
            if "kept" in wanted:
                kept(away)
            for _ in range(args.times if "far" in wanted else 0):
                x, _, z = bridge.state()["body"]["position"]
                nearer = math.dist((x, z), (home[0], home[2])) < args.far / 2
                far(away if nearer else home)
            if "stop" in wanted:
                stop([home[0], home[1], home[2] + FAR])
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(folder, rows, error)
        finally:
            if bridge.body_name:
                try:
                    bridge.acknowledge(bridge.send("despawn"), "despawned", timeout=10)
                finally:
                    bridge.close()
    return finish(folder, rows, "check-flight")


if __name__ == "__main__":
    with digest_on_exit():
        sys.exit(main())
