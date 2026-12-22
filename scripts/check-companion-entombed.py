"""Unscored escape from inside solid stone.

Two fixtures built round the spawn by the lab kit: a one-block pillar of stone (feet
and head cells only, open air beside it: it must walk out) and a stone mass with no open
neighbour but the far end (it must dig out). The body is teleported in afterwards.
Pass: the feet cell ends open and the body is alive.
"""

from datetime import UTC, datetime

from live_common import kit

from mclab import jobs_client
from mclab.companion_body import end_session, open_bridge, start_session
from mclab.paths import ROOT, write_json
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

SPAWN = (990, 80, 988)
FLOOR = [(x, 79, 988) for x in range(990, 994)]
KIT_MAX_PLACE = 64  # LabKit.MAX_PLACE
EMPTY = ("minecraft:air", "minecraft:cave_air")
PILLAR = [SPAWN, (990, 81, 988)]
MASS = [
    (x, y, z) for x in range(989, 993) for y in range(80, 83) for z in range(987, 990)
]
SCENES = {"pillar": PILLAR, "mass": MASS}
SETTLE_TICKS = 400  # a dig through up to 3 stone with bare hands, plus the walk


def box(cells):
    return [
        [min(c[i] for c in cells) for i in range(3)],
        [max(c[i] for c in cells) for i in range(3)],
    ]


def read(bridge, cells):
    states = jobs_client.world_states(bridge, box(cells))
    return {c: states.get(c) for c in cells}


AWAY = (996, 80, 988)  # where the body waits while its own cells are filled


def lay(bridge, cells, state):
    """Fill ``cells`` with ``state`` while the body is parked at ``AWAY``.

    The kit never places in the cells the body stands in."""
    kit(bridge, at=list(AWAY), home=True)
    place = [
        {"state": state, "offset": [p[i] - SPAWN[i] for i in range(3)]} for p in cells
    ]
    for start_at in range(0, len(place), KIT_MAX_PLACE):
        kit(bridge, at=list(SPAWN), place=place[start_at : start_at + KIT_MAX_PLACE])


def run_scene(bridge, name, cells, summary):
    body = start_session(bridge, SPAWN)
    laid = False
    try:
        lay(bridge, cells, "minecraft:air")  # clear what an earlier failed run left
        original = read(bridge, cells)
        if any(s not in EMPTY for s in original.values()):
            raise RuntimeError(f"{name}: fixture needs empty known cells")
        floor = read(bridge, FLOOR)
        if any(s in (*EMPTY, None) for s in floor.values()):
            raise RuntimeError(f"{name}: no floor under the spawn")
        laid = True  # first: a refused placement may still land
        lay(bridge, cells, "minecraft:stone")
        walls = read(bridge, cells)
        if any(s != "minecraft:stone" for s in walls.values()):
            raise RuntimeError(f"{name}: stone did not land")
        kit(bridge, at=list(SPAWN), home=True)  # the body into the stone
        before = body.observe()["body"]
        body.wait_ticks(SETTLE_TICKS)
        after = body.observe()["body"]
        summary[name] = {"before": before, "after": after}
        if not after.get("position") or not (after.get("health") or 0) > 0:
            raise RuntimeError(f"{name}: the body died inside the stone")
        x, y, z = (int(v // 1) for v in after["position"])
        feet = read(bridge, [(x, y, z), (x, y + 1, z)])
        result = {
            "before": {k: before.get(k) for k in ("position", "health")},
            "after": {k: after.get(k) for k in ("position", "health", "on_ground")},
            "feet_cells": {str(k): v for k, v in feet.items()},
            "passed": all(s in EMPTY for s in feet.values())
            and (after.get("health") or 0) > 0,
        }
        summary[name] = result
        return result["passed"]
    finally:
        try:
            summary.setdefault("ops", {})[name] = body.log
            if laid:
                lay(bridge, cells, "minecraft:air")  # the body parked away first
            end_session(bridge)
        except Exception as error:
            summary[f"{name}_cleanup_error"] = str(error)


@script_run("companion-entombed")
def main():
    folder = ROOT / "results/entombed" / datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
    folder.mkdir(parents=True)
    summary = {"development_only": True, "passed": False}
    try:
        with exclusive_arena():
            bridge = open_bridge(folder)
            try:
                results = [run_scene(bridge, n, c, summary) for n, c in SCENES.items()]
                summary["passed"] = all(results)
                if not summary["passed"]:
                    raise RuntimeError("A body stayed inside stone or died")
            finally:
                bridge.close()
    except Exception as error:
        summary.update(error=str(error))
        raise
    finally:
        write_json(folder / "summary.json", summary)
        print(
            {k: v for k, v in summary.items() if k != "ops"}, "->", folder, flush=True
        )


if __name__ == "__main__":
    main()
