# ruff: noqa: E501
"""Live recorder: held controls and observed state, tick by tick, as the shared move-script format.

Usage: uv run --locked python scripts/record-move.py [--start X Y Z] [--only walk sprint ...]
(idle lab; start = a feet cell on open flat ground). Starts a natural session, clears a pad, then
runs each scenario through the `move_record` op: the body holds the scenario's controls, the mod writes
results/moves/<stamp>/<scenario>.jsonl (docs/MOVEMENT_RULES.md, "One script format"). Replay one
through the simulator with:

    mcb-core/gradlew -p mcb-core :sim:replay --args="<file> 0.001 0.001"
"""

import argparse
from datetime import UTC, datetime

from live_common import at, call, feet_cell, kit, results_folder

from mclab.companion_body import end_session, open_bridge, start_session
from mclab.paths import ROOT
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run


def hold(ticks, **keys):
    return {"ticks": ticks, **keys}


IDLE = 10
SCENARIOS = {
    "walk": [hold(IDLE), hold(40, forward=1), hold(IDLE)],
    "sprint": [hold(IDLE), hold(40, forward=1, sprint=True), hold(IDLE)],
    "sneak": [hold(IDLE), hold(30, forward=1, sneak=True), hold(IDLE)],
    "back": [hold(IDLE), hold(20, forward=-1), hold(IDLE)],
    "jump": [hold(IDLE), hold(40, forward=1, jump=True), hold(IDLE)],
    "sprint-jump": [
        hold(IDLE),
        hold(40, forward=1, sprint=True, jump=True),
        hold(IDLE),
    ],
    "turn": [hold(IDLE), hold(40, forward=1, turn=4.0), hold(IDLE)],
    "stand-jump": [hold(IDLE), hold(1, jump=True), hold(30)],
}


@script_run("record-move")
def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--start", nargs=3, type=int, default=[990, 80, 988])
    parser.add_argument("--only", nargs="*", default=list(SCENARIOS))
    parser.add_argument("--radius", type=int, default=14)
    args = parser.parse_args()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    out = ROOT / "results/moves" / datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    out.mkdir(parents=True, exist_ok=True)
    with exclusive_arena():
        bridge = open_bridge(folder)
        body = None
        try:
            body = start_session(bridge, args.start)
            feet = feet_cell({"body": {"position": body.observe()["body"]["position"]}})
            print("feet", at(feet, 0, 0, 0), flush=True)
            for name in args.only:
                path = out / f"{name}.jsonl"
                # Every scenario starts from the same bare stone floor: home the body, clear the space and
                # lay the floor under it (a scenario that ran off a ledge must not carry into the next).
                kit(bridge, at=list(args.start), home=True, clear=[12, 6, 12])
                bridge.ticks(5)
                reply = call(
                    bridge,
                    "move_record",
                    timeout=60,
                    path=str(path),
                    play=SCENARIOS[name],
                    radius=args.radius,
                    note=name,
                )
                print(
                    name,
                    reply.get("type"),
                    reply.get("ticks"),
                    reply.get("reason"),
                    flush=True,
                )
                if reply["type"] != "move_record_done":
                    raise RuntimeError(f"{name}: {reply.get('reason')}")
            print(f"MOVES {out}")
        finally:
            try:
                if body is not None:
                    end_session(bridge)
            finally:
                bridge.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
