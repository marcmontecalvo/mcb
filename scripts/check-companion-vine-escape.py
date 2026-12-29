"""Unscored regression: out of a 2-deep pond up a free-hanging vine column.

House-large run 20261119T202232979013Z fell into the pond at (-14, 61, 76),
surfaced, then hung 0.22 off the centre of the vine column above it with its
head under the oak leaves of the next column, and failed the same rise 25 times
(RouteMotor vertical climbs now keep the body inside the column; repeat failures
are banned longer each time). The body swims from the pond's shallow shelf into
the deep water beside the vines, then must reach the canopy top the vines lead
to, without placing blocks. Minecraft 26.4 grew other trees there, so the place is
now the nearest pond like it: 2 deep, vines hanging free from the edge of a canopy.
No teleport after spawn; normal session/world cleanup preserves the lab.
"""

import math
from datetime import UTC, datetime

from mclab import jobs_client
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    start_session,
)
from mclab.paths import ROOT, write_json
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

SEED = 31415926
SPAWN = (-44, 62, 111)  # the shallow shelf of the same pond (a standable spawn)
POND = (-42, 63, 112)  # afloat in the 2-deep water beside the vines
VINES = [(-41, y, 112) for y in range(63, 67)]
GOAL = (-40, 67, 112)  # on the oak leaves the vines climb to
LEGS = (("swim_in", POND), ("vine_escape", GOAL))


@script_run("companion-vine-escape")
def main():
    folder = ROOT / "results/wading" / datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
    folder.mkdir(parents=True)
    summary = {"development_only": True, "seed": SEED, "attempts": [], "passed": False}
    try:
        with exclusive_arena(), companion_world(SEED):
            bridge = open_bridge(folder)
            body = None
            try:
                body = start_session(bridge, SPAWN)
                states = jobs_client.world_states(
                    bridge, [list(VINES[0]), list(VINES[-1])]
                )
                missing = [
                    p
                    for p in VINES
                    if not states.get(p, "").startswith("minecraft:vine")
                ]
                if missing:
                    raise RuntimeError(
                        f"Scenario terrain changed: no vine at {missing}"
                    )
                for kind, goal in LEGS:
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
                        "placed": walk.placed,
                    }
                    summary["attempts"].append(row)
                    print(row, flush=True)
                    if not walk.ok or math.dist(after, goal) > 1.5:
                        raise RuntimeError(f"Failed {kind} regression")
                    if walk.placed:
                        # the leg climbs the vines; a block under the body would be
                        # the scaffolding this regression is about not needing
                        raise RuntimeError(f"{kind} placed blocks: {walk.placed}")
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
