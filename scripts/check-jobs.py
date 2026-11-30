# ruff: noqa: E501
"""Live check: the job API (script job over two coexisting bodies, rejection while in a job, watch, region_dump, cancel)."""

import sys
import time
import uuid

from live_common import (
    at,
    call,
    feet_cell,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
    spawn_ready,
)  # fmt: skip

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

# Job ids stay unique for the server's launch: a fresh one per run, so the check runs twice per launch.
JOB = f"check-jobs-{uuid.uuid4().hex[:8]}"
CHEST_A = {"minecraft:diamond": 3}
CHEST_B = {"minecraft:oak_log": 5}
FAR = 8  # break/place targets this many cells from the body: the script steps must walk


def kit_for(bridge, name, chest):
    """Per body, offsets from its feet: stone to break 8 cells off at +z and air to place into 8 off at -z
    (both need a walk: the Java navigator brings the body in reach), a chest beside it at +z 2."""
    kit(
        bridge,
        player=name,
        clear=[4, 3, FAR + 1],
        place=[
            {"state": "minecraft:stone", "offset": [0, 0, FAR]},
            {
                "state": "minecraft:chest[facing=north]",
                "offset": [0, 0, 2],
                "contents": [{"item": i, "count": c} for i, c in chest.items()],
            },
            {"state": "minecraft:air", "offset": [0, 0, -FAR]},
        ],
        inventory=[
            {"item": "minecraft:cobblestone", "count": 16},
            {"item": "minecraft:diamond_pickaxe", "count": 1},
        ],
    )


@script_run("jobs")
def main() -> int:
    folder = results_folder()
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    with exclusive_arena():
        first = open_bridge(folder)
        second = None
        try:
            feet_a = feet_cell(spawn_ready(first))
            # a second, coexisting body on its own scoped body-only bridge, 8 cells east
            second = Bridge(folder / "events-b.sqlite3")
            second.budget = 12000
            second.synchronize()
            second.lab, second.scoped = False, True
            feet_b = at(feet_a, 8, 0, 0)
            second.send(
                "spawn",
                position=[feet_b[0] + 0.5, feet_b[1], feet_b[2] + 0.5],
                coexist=True,
                replace=True,
                stream=True,
            )
            second.wait(lambda s: s.get("body_state") == "ready", timeout=40)
            kit_for(first, first.body_name, CHEST_A)
            kit_for(first, second.body_name, CHEST_B)
            ids = {"a": first.body_id, "b": second.body_id}
            feet = {"a": feet_a, "b": feet_b}
            chests = {"a": CHEST_A, "b": CHEST_B}

            def pump():
                first.state()
                second.state()

            def until(predicate, timeout=20):
                deadline = time.monotonic() + timeout
                while time.monotonic() < deadline:
                    pump()
                    value = predicate()
                    if value:
                        return value
                    time.sleep(0.05)
                return None

            def snapshot():
                return jobs_client.job_snapshot(first, JOB)

            steps = {
                ids[k]: [
                    {"do": "break", "pos": at(feet[k], 0, 0, FAR)},
                    {
                        "do": "place",
                        "pos": at(feet[k], 0, 0, -FAR),
                        "state": "minecraft:cobblestone",
                    },
                    {"do": "peek", "pos": at(feet[k], 0, 0, 2)},
                ]
                for k in ids
            }
            low = [feet_a[0] - 6, feet_a[1] - 1, feet_a[2] - FAR - 2]
            high = [feet_b[0] + 6, feet_b[1] + 3, feet_b[2] + FAR + 2]

            # a, b: start, then the lifecycle events
            started = jobs_client.start_job(
                first,
                JOB,
                "script",
                list(ids.values()),
                steps=steps,
                watch=[low, high],
                hold=True,
            )
            record(
                "job_start_done names the job and both bodies",
                started.get("job_id") == JOB
                and sorted(started.get("bodies", [])) == sorted(ids.values()),
                started,
            )
            first.ticks(5)
            kinds = [e["type"] for e in jobs_client.job_events(first, JOB)]
            record(
                "job_started and two job_joined events",
                kinds.count("job_started") == 1 and kinds.count("job_joined") == 2,
                kinds,
            )

            # c: scripts finish, results are right
            def scripts_done():
                bodies = snapshot()["state"]["bodies"]
                return (
                    all(bodies.get(i, {}).get("status") == "DONE" for i in ids.values())
                    and bodies
                )

            bodies = until(scripts_done)
            record(
                "both scripts read DONE",
                bodies,
                snapshot()["state"].get("bodies") if not bodies else "ok",
            )
            if bodies:
                for k, body_id in ids.items():
                    results = {r["do"]: r for r in bodies[body_id]["results"]}
                    record(
                        f"{k}: break and place DONE",
                        results["break"]["status"]
                        == results["place"]["status"]
                        == "DONE",
                        [results["break"], results["place"]],
                    )
                    record(
                        f"{k}: peek items equal the kitted chest",
                        results["peek"].get("items") == chests[k],
                        results["peek"],
                    )
            record(
                "job still RUNNING under hold",
                snapshot()["status"] == "RUNNING",
                snapshot()["status"],
            )

            # d: a direct op to a body in the job is rejected
            try:
                reply = call(
                    first,
                    "place_block",
                    pos=at(feet_a, 0, 0, -FAR),
                    state="minecraft:cobblestone",
                )
                record(
                    "direct place_block is rejected body_in_job", False, reply["type"]
                )
            except RuntimeError as error:
                record(
                    "direct place_block is rejected body_in_job",
                    f"body_in_job:{JOB}" in str(error),
                    error,
                )

            # e: a block set by the lab inside the watch box shows up in changes; so do the job's own edits
            # beside body a's lane (x-3), so the walking body never stands on it; offsets from a's start
            # cell (`at`), since the scripts walked the body away from it
            outside = at(feet_a, -3, 0, -3)
            kit(
                first,
                player=first.body_name,
                at=feet_a,
                place=[{"state": "minecraft:gold_block", "offset": [-3, 0, -3]}],
            )
            started_at = time.monotonic()

            def seen_gold():
                return any(
                    c[:3] == outside and "gold_block" in c[4]
                    for c in snapshot()["state"]["changes"]
                )

            record(
                "watch box reports the lab-set block within a second",
                until(seen_gold, 1.5) and time.monotonic() - started_at < 1.6,
                outside,
            )
            changes = snapshot()["state"]["changes"]
            record(
                "changes include the job's break and place",
                any(c[:3] == at(feet_a, 0, 0, FAR) and "air" in c[4] for c in changes)
                and any(
                    c[:3] == at(feet_a, 0, 0, -FAR) and "cobblestone" in c[4]
                    for c in changes
                ),
                len(changes),
            )

            # f: region_dump of body a's cells and chest
            dump = jobs_client.region_dump(
                first,
                [at(feet_a, -3, 0, -FAR), at(feet_a, 2, 0, FAR)],
                containers=[at(feet_a, 0, 0, 2)],
            )
            states = {tuple(c[:3]): c[3] for c in dump["cells"]}

            def state_at(offset):
                return states.get(tuple(at(feet_a, *offset)), "minecraft:air")

            record(
                "region_dump states: broke, placed, lab-set",
                state_at((0, 0, FAR)).startswith("minecraft:air")
                and state_at((0, 0, -FAR)).startswith("minecraft:cobblestone")
                and state_at((-3, 0, -3)).startswith("minecraft:gold_block"),
                [state_at((0, 0, FAR)), state_at((0, 0, -FAR)), state_at((-3, 0, -3))],
            )
            held = {tuple(c["pos"]): c["contents"] for c in dump["containers"]}
            record(
                "region_dump chest contents",
                held.get(tuple(at(feet_a, 0, 0, 2))) == CHEST_A,
                dump["containers"],
            )

            # g: cancel ends the job and frees the bodies
            cancelled = jobs_client.cancel_job(first, JOB, why="check done")
            record("job_cancel_done", cancelled.get("job_id") == JOB, cancelled)
            first.ticks(5)
            events = jobs_client.job_events(first, JOB)
            ended = [
                e["data"].get("status") for e in events if e["type"] == "job_ended"
            ]
            record(
                "job_cancelled and job_ended CANCELLED",
                any(e["type"] == "job_cancelled" for e in events)
                and ended[-1:] == ["CANCELLED"],
                [e["type"] for e in events],
            )
            reply = None
            try:
                reply = call(
                    first,
                    "place_block",
                    pos=at(feet_a, 0, 0, -FAR),
                    state="minecraft:cobblestone",
                )
            except RuntimeError as error:
                reply = {"type": f"rejected: {error}"}
            record(
                "direct op is accepted again",
                reply["type"] in ("place_block_done", "place_block_failed"),
                reply["type"],
            )
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(folder, rows, error)
        finally:
            try:
                # round each body's start cell: the scripts walked the bodies away from it
                kit(first, player=first.body_name, at=feet_a, clear=[4, 3, FAR + 4])
                if second is not None:
                    kit(
                        first, player=second.body_name, at=feet_b, clear=[4, 3, FAR + 4]
                    )
            except Exception:  # noqa: BLE001 - cleanup must reach despawn
                pass
            # h: despawn both bodies
            for bridge in (second, first):
                if bridge is not None and bridge.body_name:
                    try:
                        bridge.send("despawn")
                    finally:
                        bridge.close()
    return finish(folder, rows, "check-jobs")


if __name__ == "__main__":
    sys.exit(main())
