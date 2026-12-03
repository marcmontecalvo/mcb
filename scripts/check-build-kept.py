# ruff: noqa: E501
"""Live check: another job's cells and finished builds (docs/DECISIONS.md, "Another job's cells and finished builds").

Build A (the small test house) runs with body A. Once its walls are up, build B1 starts with body B: its only chest
sits in a sealed pocket against A's east wall, so its one way in is through A's wall. B1 waits on A (held, not ended).
A finishes: its cells stay kept, B1 still waits and the wall stands. B1 is cancelled; a chest put inside the house
serves build B2, which goes in through A's door and finishes without editing the house. A is released.
"""

import json
import sys
import time
import uuid
from pathlib import Path

from live_common import (  # fmt: skip
    at,
    feet_cell,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
    spawn_ready,
)

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

ROOT = Path(__file__).resolve().parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/small-house.build.json"
RUN = uuid.uuid4().hex[:8]
A, B1, B2 = (f"kept-{name}-{RUN}" for name in ("a", "b1", "b2"))
PLANKS = "minecraft:oak_planks"
# B's template: four planks in a row on the ground, north of the house (four oak_planks, palette index 1)
ROW = {
    "schema": 1,
    "size": [4, 1, 1],
    "palette": ["minecraft:air", PLANKS],
    "blocks": "AQABAAEAAQA=",
}
A_KIT = [
    {"item": PLANKS, "count": 64},
    {"item": PLANKS, "count": 32},
    {"item": "minecraft:oak_stairs", "count": 16},
    {"item": "minecraft:glass_pane", "count": 2},
    {"item": "minecraft:torch", "count": 2},
    {"item": "minecraft:oak_door", "count": 1},
    {"item": "minecraft:oak_trapdoor", "count": 1},
    {"item": "minecraft:scaffolding", "count": 32},
    # site prep cuts what stands in the margin: a builder carries the lab's tools (run-build-java's kit)
    {"item": "minecraft:stone_pickaxe", "count": 1},
    {"item": "minecraft:stone_axe", "count": 1},
    {"item": "minecraft:stone_shovel", "count": 1},
]
CLEAR = [14, 6, 14]


@script_run("build-kept")
def main() -> int:
    folder = results_folder()
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    with exclusive_arena():
        first = open_bridge(folder)
        first.budget = None
        second = None
        feet = None
        try:
            feet = feet_cell(spawn_ready(first))
            # as the lab driver sets a house: template layer 0 (the floor) at feet y, on the ground below it
            origin = at(feet, 2, 0, 2)

            def o(dx, dy, dz):
                return at(origin, dx, dy, dz)

            kit(first, player=first.body_name, at=feet, clear=CLEAR, inventory=A_KIT)
            second = Bridge(folder / "events-b.sqlite3")
            second.budget = None
            second.synchronize()
            second.lab, second.scoped = False, True
            feet_b = at(feet, 8, 0, 0)
            second.send(
                "spawn",
                position=[feet_b[0] + 0.5, feet_b[1], feet_b[2] + 0.5],
                coexist=True,
                replace=True,
                stream=True,
            )
            second.wait(lambda s: s.get("body_state") == "ready", timeout=40)
            kit(first, player=second.body_name, inventory=[])

            # the pocket: B1's chest against A's east wall (template x 4, z 1), sealed with bedrock on every other side
            pocket = o(5, 1, 1)
            bedrock = [
                o(5, 0, 1),
                o(5, 1, 0),
                o(5, 2, 0),
                o(5, 1, 2),
                o(5, 2, 2),
                o(6, 1, 1),
                o(6, 2, 1),
                o(5, 3, 1),
            ]
            place = [
                {
                    "state": "minecraft:bedrock",
                    "offset": [c[i] - feet[i] for i in range(3)],
                }
                for c in bedrock
            ]
            place.append(
                {
                    "state": "minecraft:chest[facing=west]",
                    "offset": [pocket[i] - feet[i] for i in range(3)],
                    "contents": [{"item": PLANKS, "count": 16}],
                }
            )
            kit(first, player=first.body_name, at=feet, place=place)
            wall = [o(4, 1, 1), o(4, 2, 1)]

            def pump():
                first.state()
                second.state()

            def snap(job):
                return jobs_client.job_snapshot(first, job)

            def until(predicate, timeout):
                deadline = time.monotonic() + timeout
                while time.monotonic() < deadline:
                    pump()
                    value = predicate()
                    if value:
                        return value
                    time.sleep(0.25)
                return None

            def states(cells):
                low = [min(c[i] for c in cells) for i in range(3)]
                high = [max(c[i] for c in cells) for i in range(3)]
                dump = jobs_client.region_dump(first, [low, high])
                wanted = {tuple(c) for c in cells}
                return {
                    tuple(c[:3]): c[3] for c in dump["cells"] if tuple(c[:3]) in wanted
                }

            def waits_on(job, owner):
                state = snap(job)["state"]
                return state.get("held") is True and any(
                    w.get("on") == owner for w in state.get("waits", [])
                )

            # A: the house
            house = json.loads(HOUSE.read_text(encoding="utf-8"))
            # A is built flush against the pocket: no margin, so A's site prep has nothing of the pocket to clear
            # (a protected cell or a chest in the site area ends a build site_blocked)
            jobs_client.start_job(
                first,
                A,
                "build",
                [first.body_id],
                template=house,
                origin=origin,
                margin=0,
                protected_cells=[pocket, *bedrock],
            )
            walls_up = until(
                lambda: all(s.startswith(PLANKS) for s in states(wall).values())
                and len(states(wall)) == 2,
                900,
            )
            record("A's east wall by the pocket is built", walls_up, states(wall))

            # half 1: B1's only chest is behind A's wall while A runs: B1 waits, it does not end
            row_origin = o(0, 0, -5)
            jobs_client.start_job(
                first,
                B1,
                "build",
                [second.body_id],
                template=ROW,
                origin=row_origin,
                supply_chests=[pocket],
            )
            until(lambda: snap(A)["status"] != "RUNNING" or waits_on(B1, A), 180)
            a_running = snap(A)["status"] == "RUNNING"
            record(
                "B1 waits on running A (held, waits names A)",
                waits_on(B1, A),
                {"a_running": a_running, "b1": snap(B1)["state"].get("waits")},
            )
            record(
                "B1 is still RUNNING",
                snap(B1)["status"] == "RUNNING",
                snap(B1)["status"],
            )

            # A finishes: its cells are kept
            until(lambda: snap(A)["status"] != "RUNNING", 1200)
            a_end = snap(A)
            record(
                "A ends DONE with stop done",
                a_end["status"] == "DONE" and a_end["state"].get("stop") == "done",
                (
                    a_end["status"],
                    a_end["state"].get("stop"),
                    a_end["state"].get("counts"),
                ),
            )
            kinds = [e["type"] for e in jobs_client.job_events(first, A)]
            record("A emitted job_kept", "job_kept" in kinds, kinds[-6:])
            kept = {
                row["id"]: row for row in jobs_client.job_index(first).get("kept", [])
            }
            record("GET /jobs lists A as kept", A in kept, kept.get(A))

            # half 2, no door on the way: B1 keeps waiting on the kept house, quietly, and the wall is not cut
            def told():
                return sum(
                    e["type"] == "job_waiting"
                    for e in jobs_client.job_events(first, B1)
                )

            until(lambda: False, 5)
            said = told()
            until(lambda: False, 20)
            record(
                "B1 still waits on kept A, RUNNING",
                snap(B1)["status"] == "RUNNING" and waits_on(B1, A),
                snap(B1)["state"].get("waits"),
            )
            record(
                "B1 holds quietly on kept A (no new job_waiting in 20 s)",
                said >= 1 and told() == said,
                (said, told()),
            )
            record(
                "A's wall by the pocket stands",
                all(s.startswith(PLANKS) for s in states(wall).values()),
                states(wall),
            )
            if snap(B1)["status"] == "RUNNING":
                jobs_client.cancel_job(first, B1, "check: the door case next")
                until(lambda: snap(B1)["status"] != "RUNNING", 30)
            try:  # a B1 that got its chest and finished keeps the row B2 builds again
                jobs_client.release_job(first, B1)
            except jobs_client.JobError:
                pass

            # half 2, through the door: a chest inside the house serves B2
            body_a = feet_cell(first.state())
            inside = next(
                c
                for c in (o(1, 1, 3), o(3, 1, 1), o(1, 1, 1))
                if c != body_a and c != at(body_a, 0, 1, 0)
            )
            low, high = o(0, 0, 0), o(4, 3, 4)
            cells = [
                [x, y, z]
                for x in range(low[0], high[0] + 1)
                for y in range(low[1], high[1] + 1)
                for z in range(low[2], high[2] + 1)
            ]
            before = states(cells)
            kit(
                first,
                player=first.body_name,
                at=feet,
                place=[
                    {
                        "state": "minecraft:chest[facing=north]",
                        "offset": [inside[i] - feet[i] for i in range(3)],
                        "contents": [{"item": PLANKS, "count": 16}],
                    }
                ],
            )
            jobs_client.start_job(
                first,
                B2,
                "build",
                [second.body_id],
                template=ROW,
                origin=row_origin,
                supply_chests=[inside],
            )
            until(lambda: snap(B2)["status"] != "RUNNING", 600)
            b2 = snap(B2)
            record(
                "B2 fetched from inside the kept house and ended DONE",
                b2["status"] == "DONE" and b2["state"].get("stop") == "done",
                (b2["status"], b2["state"].get("stop"), b2["state"].get("failed")),
            )
            after = states(cells)
            changed = {
                c: (before.get(c), after.get(c))
                for c in set(before) | set(after)
                if before.get(c) != after.get(c)
                and list(c) != inside
                and "door" not in str(before.get(c))
            }
            record(
                "no cell of the house changed (doors and the chest aside)",
                not changed,
                changed,
            )
            door = [s for c, s in after.items() if "oak_door" in s]
            record("the door is still a door", len(door) == 2, door)

            # the owner lets A go
            released = jobs_client.release_job(first, A)
            record("job_release_done for A", released.get("job_id") == A, released)
            kept = {row["id"] for row in jobs_client.job_index(first).get("kept", [])}
            record("A is no longer kept", A not in kept, sorted(kept))
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(folder, rows, error)
        finally:
            for job in (A, B1, B2):
                try:
                    jobs_client.cancel_job(first, job, "check over")
                except jobs_client.JobError:
                    pass
                try:
                    jobs_client.release_job(first, job)
                except jobs_client.JobError:
                    pass
            if feet is not None:
                try:
                    # the house, the row and the pocket all stand from feet y up: the clear takes them
                    kit(first, player=first.body_name, at=feet, clear=CLEAR)
                except Exception:  # noqa: BLE001 - cleanup must reach despawn
                    pass
            for bridge in (second, first):
                if bridge is not None and bridge.body_name:
                    try:
                        bridge.send("despawn")
                    finally:
                        bridge.close()
    return finish(folder, rows, "check-build-kept")


if __name__ == "__main__":
    sys.exit(main())
