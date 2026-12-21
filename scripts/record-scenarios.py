"""Live recorder for the block-only movement scenarios (scripts/move_scenarios.py).

Usage: uv run --locked python scripts/record-scenarios.py [--start X Y Z] [--only name ...] [--list]

Like record-move.py (same scene kit, same `move_record` op, same output folder), but each scene puts back only
the blocks the scene before it placed, so a long list never builds one oversized request.
"""

import argparse
import sys
from datetime import UTC, datetime

from live_common import call, kit, results_folder
from move_scenarios import SCENARIOS

from mclab.companion_body import end_session, open_bridge, start_session
from mclab.paths import ROOT
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run


def put_back(placed):
    """Blocks an earlier scene placed, as the bare pad had them: stone at and below the floor, air above."""
    return [
        {
            "state": "minecraft:stone" if p["offset"][1] < 0 else "minecraft:air",
            "offset": p["offset"],
        }
        for p in placed
    ]


MAX_PLACE = 64  # LabKit.MAX_PLACE: cells one kit call may place


def scene_kits(start, setup, previous=()):
    """Kit calls for one scene: the first resets the pad and carries the setup, the rest only place cells."""
    fields = scene_kit(start, setup, previous)
    cells = fields.pop("place", [])
    fields["place"] = cells[:MAX_PLACE]
    calls = [fields]
    calls += [
        {"at": list(start), "place": cells[i : i + MAX_PLACE]}
        for i in range(MAX_PLACE, len(cells), MAX_PLACE)
    ]
    return calls


def scene_kit(start, setup, previous=()):
    fields = {"at": list(start), "home": True, "bare": True, "clear": [12, 6, 12]}
    fields.update({k: v for k, v in setup.items() if k not in ("at", "home", "bare")})
    place = put_back(previous) + list(setup.get("place", []))
    if place:
        fields["place"] = place
    return fields


@script_run("record-move")  # same flags as record-move.py
def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--start", nargs=3, type=int, default=[990, 80, 988])
    parser.add_argument("--only", nargs="*", default=list(SCENARIOS))
    parser.add_argument("--radius", type=int, default=14)
    parser.add_argument(
        "--down",
        type=int,
        default=24,
        help="blocks below the start the world snapshot keeps (falls need their floor)",
    )
    parser.add_argument("--list", action="store_true")
    args = parser.parse_args()
    if args.list:
        print("\n".join(SCENARIOS))
        return 0
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    out = ROOT / "results/moves" / datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    out.mkdir(parents=True, exist_ok=True)
    with exclusive_arena():
        bridge = open_bridge(folder)
        body = None
        # An aborted run leaves its last scene standing: the first scene puts back every cell the chosen ones touch.
        seen, previous = set(), []
        for name in args.only:
            for cell in SCENARIOS[name]["setup"].get("place", []):
                if (key := tuple(cell["offset"])) not in seen:
                    seen.add(key)
                    previous.append(cell)
        try:
            body = start_session(bridge, args.start)
            for name in args.only:
                entry = SCENARIOS[name]
                setup, play = dict(entry["setup"]), list(entry["play"])
                for fields in scene_kits(args.start, setup, previous):
                    kit(bridge, **fields)
                previous = list(setup.get("place", []))
                bridge.ticks(5)
                for settle in range(
                    4
                ):  # the recorder refuses a body that has not stood still for 3 ticks since its teleport
                    reply = call(
                        bridge,
                        "move_record",
                        timeout=60,
                        path=str(out / f"{name}.jsonl"),
                        play=play,
                        radius=args.radius,
                        down=args.down,
                        note=name,
                    )
                    if reply.get("reason") != "body_not_ready":
                        break
                    print(name, "body_not_ready, settling", settle, flush=True)
                    bridge.ticks(10)
                print(
                    name,
                    reply.get("type"),
                    reply.get("ticks"),
                    reply.get("reason"),
                    flush=True,
                )
                if reply["type"] != "move_record_done":
                    raise RuntimeError(f"{name}: {reply.get('reason')}")
            for fields in scene_kits(args.start, {}, previous):
                kit(bridge, **fields)
            print(f"MOVES {out}")
        finally:
            try:
                if body is not None:
                    end_session(bridge)
            finally:
                bridge.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
