"""Unscored regression at the natural pond where site prep became trapped.

Reads the live world to choose a shallow-water waypoint and a dry bank.
No building materials or terrain edits; normal session/world cleanup preserves
the lab. Evidence is kept even if either movement fails.
"""

import argparse
import math
from datetime import UTC, datetime

from mclab import jobs_client
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    start_session,
)
from mclab.multi_build import is_wet, live_standable
from mclab.paths import ROOT, write_json
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

READ = 8  # blocks read around the spawn: the goals are picked within 7


@script_run("companion-wading")
def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--trapped",
        action="store_true",
        help="Replay the large-house tall-seagrass trap",
    )
    args = parser.parse_args()
    folder = ROOT / "results/wading" / datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
    folder.mkdir(parents=True)
    summary = {
        "development_only": True,
        "seed": 31415926,
        "attempts": [],
        "passed": False,
    }
    try:
        with exclusive_arena(), companion_world(31415926):
            bridge = open_bridge(folder)
            body = None
            try:
                spawn = (-17, 62, 71) if args.trapped else (-16, 62, 70)
                body = start_session(bridge, spawn)
                start = body.position()
                shelf = math.floor(start[1])
                # the live world around the start, read once: its blockstates and
                # which cells a body can stand (or wade) in
                x0, _, z0 = spawn
                states = jobs_client.world_states(
                    bridge,
                    [
                        [x0 - READ, shelf - 2, z0 - READ],
                        [x0 + READ, shelf + 3, z0 + READ],
                    ],
                )
                can_stand = live_standable(bridge, spawn, radius=READ, wading=True)
                candidates = [
                    p
                    for p in states
                    if shelf <= p[1] <= shelf + 2
                    and can_stand(p)
                    and 1.5 <= math.dist(p, start) <= 7
                ]
                wet = [p for p in candidates if p[1] == shelf and is_wet(states[p])]
                dry = [p for p in candidates if p[1] > shelf and not is_wet(states[p])]
                if not wet or not dry:
                    raise RuntimeError("No wading/bank goals at the regression start")
                goals = [
                    min(wet, key=lambda p: math.dist(p, start)),
                    min(dry, key=lambda p: math.dist(p, start)),
                ]
                if args.trapped:
                    # Enter the tall-seagrass column from its adjacent shallow
                    # shelf, then leave for the bank. No teleport or terrain edit.
                    goals.insert(0, (-19, 63, 71))
                kinds = (
                    ("plant_water", "wade", "bank")
                    if args.trapped
                    else ("wade", "bank")
                )
                for kind, goal in zip(kinds, goals, strict=True):
                    before = body.position()
                    walk = jobs_client.walk(bridge, jobs_client.stand_on(goal))
                    after = body.position()
                    row = {
                        "kind": kind,
                        "before": before,
                        "goal": goal,
                        "after": after,
                        "ok": walk.ok,
                        "reason": walk.reason,
                        "placed": len(walk.placed),
                    }
                    summary["attempts"].append(row)
                    print(row, flush=True)
                    if (
                        not walk.ok
                        # swimming is always on: a wade must still end on the
                        # shallow floor, not afloat
                        or (kind == "wade" and math.floor(after[1]) != spawn[1])
                        or math.dist(before, after) < 1
                    ):
                        raise RuntimeError(f"Failed {kind} regression")
                summary["ops"] = body.log
                summary["passed"] = True
            finally:
                try:
                    if body is not None:
                        summary["ops"] = body.log
                        end_session(bridge)
                finally:
                    bridge.close()
    except Exception as exc:
        summary["error"] = repr(exc)
        raise
    finally:
        write_json(folder / "summary.json", summary)
        print(folder / "summary.json", flush=True)


if __name__ == "__main__":
    main()
