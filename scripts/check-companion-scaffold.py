"""Unscored scaffold climb and descent with the Java walk.

The fixture is a scaffolding column laid by the lab kit; the body then walks onto its
third block and back to the spawn, each as one ``goto`` the mod plans on the live world.
"""

import math
from datetime import UTC, datetime

from live_common import kit

from mclab import jobs_client
from mclab.companion_body import end_session, open_bridge, start_session
from mclab.paths import ROOT, write_json
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

SPAWN = (990, 80, 988)
FLOOR = [(x, 79) for x in range(990, 994)]
COLUMN = [(993, y, 988) for y in range(80, 86)]
PLATFORM = (993, 83, 988)  # on the third scaffolding block
KIT_MAX_PLACE = 64  # LabKit.MAX_PLACE
EMPTY = ("minecraft:air", "minecraft:cave_air")


def box(cells):
    """The two corners of the smallest box holding ``cells``."""
    return [
        [min(c[i] for c in cells) for i in range(3)],
        [max(c[i] for c in cells) for i in range(3)],
    ]


def read(bridge, cells):
    """The live blockstate of each of ``cells`` (``None``: not loaded)."""
    states = jobs_client.world_states(bridge, box(cells))
    return {c: states.get(c) for c in cells}


def missing_floor(bridge):
    """Floor cells under the work cells that are not solid."""
    floor = [(x, y, 988) for x, y in FLOOR]
    return [p for p, state in read(bridge, floor).items() if state in (*EMPTY, None)]


def lay(bridge, cells, state):
    """Put ``state`` in ``cells``, sent in the kit's batches from the spawn, with the
    body sent home first (offsets are from where the body stands)."""
    place = [
        {"state": state, "offset": [p[i] - SPAWN[i] for i in range(3)]} for p in cells
    ]
    for start_at in range(0, len(place), KIT_MAX_PLACE):
        kit(
            bridge,
            at=list(SPAWN),
            home=True,
            place=place[start_at : start_at + KIT_MAX_PLACE],
        )


@script_run("companion-scaffold")
def main():
    folder = (
        ROOT / "results/scaffolding" / datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
    )
    folder.mkdir(parents=True)
    summary = {"development_only": True, "passed": False}
    try:
        with exclusive_arena():
            bridge = open_bridge(folder)
            body, laid = None, False
            try:
                body = start_session(bridge, SPAWN)
                if missing := missing_floor(bridge):
                    # Run 20261116T155647537135Z: the stone under the spawn had gone,
                    # the body fell to y69 and the first placement had no support.
                    # Fill from the fallen body's feet up, then spawn again.
                    low = math.floor(body.position()[1]) - 1
                    lay(
                        bridge,
                        [(x, y, 988) for x, _ in FLOOR for y in range(low, 80)],
                        "minecraft:stone",
                    )
                    end_session(bridge)
                    body = start_session(bridge, SPAWN)  # on the restored floor
                    if missing_floor(bridge) or abs(body.position()[1] - 80) > 0.2:
                        raise RuntimeError(f"Could not restore floor {missing}")
                original = read(bridge, COLUMN)
                if any(s not in EMPTY for s in original.values()):
                    raise RuntimeError("Scaffold fixture needs an empty known column")
                laid = True  # first: a refused placement may still land
                lay(bridge, COLUMN[:3], "minecraft:scaffolding")
                body.wait_ticks(5)
                up = jobs_client.walk(bridge, jobs_client.stand_on(PLATFORM))
                observed = body.observe()["body"]
                position = observed["position"]
                summary.update(
                    ok=up.ok,
                    reason=up.reason,
                    position=position,
                    on_ground=observed.get("on_ground"),
                    placed=up.placed,
                    passed=up.ok
                    and observed.get("on_ground") is True
                    and abs(position[1] - 83) <= 0.2
                    and (math.floor(position[0]), math.floor(position[2]))
                    == (993, 988),
                )
                if not summary["passed"]:
                    raise RuntimeError("Scaffold platform was not reached and stood on")
                down = jobs_client.walk(bridge, jobs_client.stand_on(SPAWN))
                if not down.ok:
                    raise RuntimeError(
                        f"Could not descend from scaffold platform: {down.reason}"
                    )
            finally:
                try:
                    if laid:
                        # the column cells go back to what they held (empty), with the
                        # body home first so none is inside it
                        lay(bridge, COLUMN, "minecraft:air")
                finally:
                    try:
                        if body is not None:
                            summary["ops"] = body.log
                            end_session(bridge)
                    finally:
                        bridge.close()
    except Exception as error:
        summary.update(passed=False, error=str(error))
        raise
    finally:
        write_json(folder / "summary.json", summary)
        print(
            {k: v for k, v in summary.items() if k != "ops"}, "->", folder, flush=True
        )


if __name__ == "__main__":
    main()
