# ruff: noqa: E501
"""Live check of walks over open water with a Riptide trident (docs/NAVIGATION.md, "Riding"), through the ``goto`` op.

In a fresh copy of natural world 1337 the body flies from the spawn to the sea in the east. There it swims a leg with
nothing in its bag, and then back and forth along the same line with a trident of each level. All must arrive unhurt, and
those with a trident must ride and be at least three times as fast as the swim.
Run on the server MCLAB_INSTANCE names. Exit 0 only if no case failed.
"""

import sys
import time

from live_common import (
    call,
    digest_on_exit,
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

SEED = 1337
SEA = [1925, 63, 1000]  # open water from here to x 2100, nine blocks wide and more
LEG = 165
FASTER = 3.0
LEG_S = 120
WINGS = [
    {"item": "minecraft:elytra", "count": 1},
    {"item": "minecraft:firework_rocket", "count": 32},
]


def check_ride(rides: int, hurt: float, speed: float, swum: float) -> str | None:
    """What was wrong with a leg on the trident: how many rides it took, the health it cost, blocks a second."""
    if rides == 0:
        return "it swam"
    if hurt > 0:
        return f"hurt {hurt}"
    return None if speed >= FASTER * swum else f"only {speed / swum:.1f} times the swim"


@script_run("ride")
def main(argv=None) -> int:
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

    with exclusive_arena(), companion_world(SEED):
        bridge = open_bridge(folder)

        def body() -> dict:
            return bridge.state()["body"]

        def leg(x: float) -> tuple[float, float, int]:
            """Goes along the line to ``x``: blocks a second, health lost and rides taken."""
            start, before, since = (
                body()["position"][0],
                body().get("health", 20.0),
                len(bridge.events),
            )
            began = time.monotonic()
            jobs_client.goto(
                bridge,
                jobs_client.near([int(x), SEA[1] - 1, SEA[2]], 3),
                timeout=LEG_S,
            )
            took = time.monotonic() - began
            rides = sum(e["type"] == "ride_started" for e in bridge.events[since:])
            return (
                abs(body()["position"][0] - start) / took,
                before - body().get("health", 20.0),
                rides,
            )

        def give(items) -> None:
            result = call(bridge, "trial", clear_inventory=True, give=items)
            if result["type"] != "trial_done":
                raise RuntimeError(f"trial give failed: {result.get('reason')}")

        try:
            bridge.send("spawn", companion=True)
            bridge.wait(lambda s: s["state"] == "ready", timeout=60)
            # the sea has drowned, and a guard would rightly leave the walk for them: this times the walk alone
            jobs_client.defense_set(bridge, enabled=False)
            kit(bridge, inventory=WINGS)
            jobs_client.goto(bridge, jobs_client.near(SEA, 4), timeout=240)
            give([])
            swum, hurt, rides = leg(SEA[0] + LEG)
            problem = "it rode" if rides else f"hurt {hurt}" if hurt > 0 else None
            line("swim", problem, speed=round(swum, 2))
            ends = (SEA[0], SEA[0] + LEG)
            for level in (1, 2, 3):
                give(
                    [
                        {
                            "item": "minecraft:trident",
                            "count": 1,
                            "enchantments": {"minecraft:riptide": level},
                        }
                    ]
                )
                speed, hurt, rides = leg(ends[(level - 1) % 2])
                line(
                    f"riptide {level}",
                    check_ride(rides, hurt, speed, swum),
                    speed=round(speed, 2),
                    rides=rides,
                )
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(folder, rows, error)
        finally:
            if bridge.body_name:
                try:
                    bridge.acknowledge(bridge.send("despawn"), "despawned", timeout=10)
                finally:
                    bridge.close()
    return finish(folder, rows, "check-ride")


if __name__ == "__main__":
    with digest_on_exit():
        sys.exit(main())
