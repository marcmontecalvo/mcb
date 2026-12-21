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
from move_scenarios import SCENARIOS as BLOCK_SCENARIOS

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


def powder_snow_strip():
    """A one-wide strip of powder snow two cells ahead (z 2..9), two deep, on a stone bed: walked along with the body's yaw 0."""
    cells = []
    for z in range(2, 10):
        cells.append({"state": "minecraft:powder_snow", "offset": [0, -1, z]})
        cells.append({"state": "minecraft:powder_snow", "offset": [0, -2, z]})
        cells.append({"state": "minecraft:stone", "offset": [0, -3, z]})
    return cells


POWDER_WALK = [hold(IDLE), hold(60, forward=1), hold(IDLE)]
BOOTS = [{"slot": "feet", "item": "minecraft:leather_boots"}]
# A scenario is a list of holds, or {"setup": <lab kit fields>, "play": <holds>}: the setup (place, equip,
# effects, inventory, food, summon ... see docs/BODY_ACTION_OPS.md "kit") is laid after the bare-floor reset.
SCENARIOS["powder-snow-bare"] = {
    "setup": {"place": powder_snow_strip()},
    "play": POWDER_WALK,
}
SCENARIOS["powder-snow-boots"] = {
    "setup": {"place": powder_snow_strip(), "equip": BOOTS},
    "play": POWDER_WALK,
}

SCENARIOS.update(BLOCK_SCENARIOS)


def every_placed_cell():
    """Each cell any scenario places (once): the first scene puts all of them back, so an aborted run leaves nothing behind."""
    seen, cells = set(), []
    for entry in SCENARIOS.values():
        for p in scenario_parts(entry)[0].get("place", []):
            key = tuple(p["offset"])
            if key not in seen:
                seen.add(key)
                cells.append(p)
    return cells


def scenario_parts(entry):
    """(setup, play) of a scenario entry: a bare list of holds has no setup."""
    if isinstance(entry, dict):
        return dict(entry.get("setup", {})), list(entry["play"])
    return {}, list(entry)


def put_back(placed):
    """Blocks an earlier scene placed, as the bare pad had them: stone at and below the floor, air above it."""
    return [
        {
            "state": "minecraft:stone" if p["offset"][1] < 0 else "minecraft:air",
            "offset": p["offset"],
        }
        for p in placed
    ]


def scene_kit(start, setup, previous=()):
    """The lab kit fields for one scenario: a bare body at the start, a cleared pad, the last scene's blocks put back, then the scenario's own setup."""
    fields = {"at": list(start), "home": True, "bare": True, "clear": [12, 6, 12]}
    fields.update({k: v for k, v in setup.items() if k not in ("at", "home", "bare")})
    place = put_back(previous) + list(setup.get("place", []))
    if place:
        fields["place"] = place
    return fields


MAX_PLACE = 64  # LabKit.MAX_PLACE: cells one kit call may place


def scene_kits(start, setup, previous=()):
    """Kit calls for one scene: the first resets the pad and carries the setup, the rest only place cells."""
    fields = scene_kit(start, setup, previous)
    cells = fields.pop("place", [])
    fields["place"] = cells[:MAX_PLACE]
    return [fields] + [
        {"at": list(start), "place": cells[i : i + MAX_PLACE]}
        for i in range(MAX_PLACE, len(cells), MAX_PLACE)
    ]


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
            previous = every_placed_cell()
            for name in args.only:
                path = out / f"{name}.jsonl"
                # Every scenario starts from the same bare stone floor: home the body, clear the space and
                # lay the floor under it (a scenario that ran off a ledge must not carry into the next).
                setup, play = scenario_parts(SCENARIOS[name])
                for fields in scene_kits(args.start, setup, previous):
                    kit(bridge, **fields)
                previous = list(setup.get("place", []))
                bridge.ticks(5)
                reply = call(
                    bridge,
                    "move_record",
                    timeout=60,
                    path=str(path),
                    play=play,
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
