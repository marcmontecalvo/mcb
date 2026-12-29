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

from live_common import at, call, feet_cell, kit, results_folder
from move_scenarios import SCENARIOS as BLOCK_SCENARIOS
from move_scenarios_chains import SCENARIOS as CHAIN_SCENARIOS
from move_scenarios_effects import SCENARIOS as EFFECT_SCENARIOS
from move_scenarios_items import SCENARIOS as ITEM_SCENARIOS
from move_scenarios_items import absolute_act

from mclab.companion_body import end_session, open_bridge, start_session
from mclab.paths import ROOT
from mclab.recorder import exclusive_arena
from mclab.run_launch import new_run_folder, script_run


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
SCENARIOS.update(ITEM_SCENARIOS)
SCENARIOS.update(EFFECT_SCENARIOS)
SCENARIOS.update(CHAIN_SCENARIOS)
MAX_PLACE = 64  # the lab kit's per-call block limit (LabKit.MAX_PLACE)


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


def scenario_extras(entry):
    """What a scenario adds beyond setup and holds: the header ``script`` setup, the start ``yaw`` and ``pitch`` and the ``lift`` in blocks."""
    entry = entry if isinstance(entry, dict) else {}
    return {
        "script": dict(entry.get("script", {})),
        "pitch": entry.get("pitch", 0),
        # always sent: the lab's home teleport keeps whatever yaw the last scene left
        "yaw": entry.get("yaw", 0),
        "lift": entry.get("lift", 0),
        "radius": entry.get("radius", 0),
    }


def lift_kit(start, lift):
    """The kit call that raises the body ``lift`` blocks above the home cell once the scene's floor is laid (None: stay home)."""
    if not lift:
        return None
    x, y, z = start
    return {"at": [x, y + lift, z], "home": True}


def absolute_play(play, start):
    """The holds with item-action positions moved from home offsets to world coordinates (the input is left as it is)."""
    return [
        {**step, "act": absolute_act(step["act"], start)}
        if "act" in step
        else dict(step)
        for step in play
    ]


def put_back(placed):
    """Blocks an earlier scene placed, as the bare pad had them: stone at and below the floor, air above it."""
    return [
        {
            "state": "minecraft:stone" if p["offset"][1] < 0 else "minecraft:air",
            "offset": p["offset"],
        }
        for p in placed
    ]


def split_effects(start, setup):
    """(setup without its effects, the kit that puts them on once the body has stood, or None).

    The home teleport makes the body unready until it has stood on the floor, which a levitating body never does.
    """
    scene = {k: v for k, v in setup.items() if k != "effects"}
    if not setup.get("effects"):
        return scene, None
    return scene, {"at": list(start), "effects": list(setup["effects"])}


def capture_down(setup, lift):
    """How far below the start the recorder must keep blocks: one past the scene's lowest block, at least its own 4."""
    lowest = min([-1] + [p["offset"][1] for p in setup.get("place", [])])
    return max(4, lift - lowest + 1)


def capture_radius(setup, radius):
    """How far out the recorder must keep blocks: four past the scene's far edge, so the floor and walls beyond a
    pool are in the replay's world; at least ``radius``."""
    edge = max(
        (max(abs(p["offset"][0]), abs(p["offset"][2])) for p in setup.get("place", [])),
        default=0,
    )
    return max(radius, edge + 4)


def scene_kit(start, setup, previous=()):
    """The lab kit fields for one scenario: a bare body at the start, a cleared pad, the last scene's blocks put back, then the scenario's own setup."""
    fields = {"at": list(start), "home": True, "bare": True, "clear": [12, 6, 12]}
    fields["food"] = 17  # below 18 no natural healing, which the replay does not model
    fields.update({k: v for k, v in setup.items() if k not in ("at", "home", "bare")})
    place = put_back(previous) + list(setup.get("place", []))
    if place:
        fields["place"] = place
    return fields


def scene_kits(start, setup, previous=()):
    """``scene_kit`` split into kit calls of at most ``MAX_PLACE`` blocks: the first resets and equips, the rest only lay blocks."""
    whole = scene_kit(start, setup, previous)
    place = whole.pop("place", [])
    chunks = [place[i : i + MAX_PLACE] for i in range(0, len(place), MAX_PLACE)]
    kits = [dict(whole, **({"place": chunks[0]} if chunks else {}))]
    kits += [{"at": list(start), "place": chunk} for chunk in chunks[1:]]
    return kits


REST_TICKS = 5  # ticks between two looks at a settling body
REST_TRIES = 40  # 200 ticks: a body not at rest by then is not going to be


def settle(bridge, name):
    """Wait for the body to come to rest where the kit put it. ``move_record`` needs it
    ready; one still bobbing in water after the whole wait is recorded as it is, since
    the recording starts from the live position and velocity. One still travelling
    across the pad is not at a start."""
    state, position, last = {}, None, None
    for _ in range(REST_TRIES):
        state = bridge.ticks(REST_TICKS)
        last, position = position, (state.get("body") or {}).get("position")
        if state.get("body_state") == "ready" and position and position == last:
            return
    if (
        state.get("body_state") == "ready"
        and position
        and last
        and (position[0], position[2]) == (last[0], last[2])
    ):
        return
    raise RuntimeError(
        f"{name}: the body never came to rest "
        f"(body {state.get('body_state')} at {position})"
    )


def lay(bridge, start, setup, previous=()):
    for fields in scene_kits(start, setup, previous):
        kit(bridge, **fields)


def prepare(bridge, name, start, setup, previous, lift):
    """Lay a scenario's scene and leave the body at rest in it. Effects go in last:
    a body under levitation never stands, and one still falling or sinking when
    ``move_record`` arrives is refused (``body_not_ready``)."""
    scene, effects = split_effects(start, setup)
    # The home teleport takes the footing from a body that comes from afar, and one that
    # comes home into a pool never stands again: it stands on the bare floor first.
    lay(bridge, start, {}, previous)
    settle(bridge, name)
    lay(bridge, start, scene)
    lifted = lift_kit(start, lift)
    if lifted:
        kit(bridge, **lifted)
    settle(bridge, name)
    if effects:
        kit(bridge, **effects)


@script_run("record-move")
def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--start", nargs=3, type=int, default=[990, 80, 988])
    parser.add_argument("--only", nargs="*", default=list(SCENARIOS))
    parser.add_argument("--radius", type=int, default=14)
    args = parser.parse_args()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    out = new_run_folder(ROOT / "results/moves")
    with exclusive_arena():
        bridge = open_bridge(folder)
        body = None
        previous = every_placed_cell()
        try:
            body = start_session(bridge, args.start)
            feet = feet_cell({"body": {"position": body.observe()["body"]["position"]}})
            print("feet", at(feet, 0, 0, 0), flush=True)
            for name in args.only:
                path = out / f"{name}.jsonl"
                # Every scenario starts from the same bare stone floor: home the body, clear the space and
                # lay the floor under it (a scenario that ran off a ledge must not carry into the next).
                setup, play = scenario_parts(SCENARIOS[name])
                extras = scenario_extras(SCENARIOS[name])
                prepare(bridge, name, args.start, setup, previous, extras["lift"])
                previous = list(setup.get("place", []))
                reply = call(
                    bridge,
                    "move_record",
                    timeout=60,
                    path=str(path),
                    play=absolute_play(play, args.start),
                    script=extras["script"],
                    pitch=extras["pitch"],
                    yaw=extras["yaw"],
                    radius=capture_radius(setup, extras["radius"] or args.radius),
                    down=capture_down(setup, extras["lift"]),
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
                    # the next session's body has to find a floor here, not this scene's pool
                    lay(bridge, args.start, {}, previous)
                    end_session(bridge)
            finally:
                bridge.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
