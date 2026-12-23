# ruff: noqa: E501
"""Live check: a build goes on after a restart of the server (docs/BUILDING.md, "After a restart").

A creative and a survival body each build the small test house. A quarter in, the bodies log out and the server is
stopped, as the companion host does it; back up, a body of the same name goes on. Half way the server is killed: the world
and the build are back at the last save and go on from there. The houses end complete, with nothing temporary standing.

It stops, starts and kills the server, so it runs only on a named instance (docs/LAB_OPERATIONS.md, "Several servers at once"),
stopped or running: ``$env:MCLAB_INSTANCE = '<name>'``. The server is left running.
"""

import json
import os
import signal
import subprocess
import sys
import time
import uuid
from pathlib import Path

from live_common import at, finish, kit, record_crash, results_folder, state_matches

from mclab import build_plan, jobs_client, server
from mclab.bridge import Bridge
from mclab.paths import INSTANCE, LAB_INSTANCE, read_json
from mclab.run_launch import script_run

ROOT = Path(__file__).resolve().parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/small-house.build.json"
RUN = uuid.uuid4().hex[:6]
START_S, STOP_S, BUILD_S = 150, 60, 900
KIT = [
    {"item": "minecraft:oak_planks", "count": 64},
    {"item": "minecraft:oak_planks", "count": 32},
    {"item": "minecraft:oak_stairs", "count": 16},
    {"item": "minecraft:glass_pane", "count": 2},
    {"item": "minecraft:torch", "count": 2},
    {"item": "minecraft:oak_door", "count": 1},
    {"item": "minecraft:oak_trapdoor", "count": 1},
    {"item": "minecraft:scaffolding", "count": 32},
    {"item": "minecraft:stone_pickaxe", "count": 1},
    {"item": "minecraft:stone_axe", "count": 1},
    {"item": "minecraft:stone_shovel", "count": 1},
]


def wait(what, predicate, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(0.25)
    raise TimeoutError(f"{what}: not after {timeout} s")


def start_server():
    if server.status()["state"] != "running":
        server.start()
    wait("server start", lambda: server.status()["state"] == "running", START_S)


def stop_server():
    server.stop()
    wait(
        "server stop",
        lambda: server.status()["state"] in ("stopped", "exited"),
        STOP_S,
    )


def java_pid() -> int:
    """The JVM of this instance, and of no other."""
    query = (
        "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
        f"Where-Object {{ $_.CommandLine -match '{server.INSTANCE_FLAG}{INSTANCE.name}(\\s|$)' }} | "
        "ForEach-Object { $_.ProcessId }"
    )
    found = subprocess.run(
        ["powershell", "-NoProfile", "-Command", query],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.split()
    if len(found) != 1:
        raise RuntimeError(f"expected one JVM of {INSTANCE.name}, found {found}")
    return int(found[0])


def kill_server():
    supervisor = read_json(server.STATE).get("pid")
    os.kill(java_pid(), signal.SIGTERM)  # TerminateProcess on Windows: no shutdown hook
    wait(
        "killed server gone",
        lambda: (
            server.status()["state"] in ("stopped", "exited")
            or not server.pid_alive(supervisor)
        ),
        STOP_S,
    )


class Builder:
    """One body with one house, over several launches of the server."""

    def __init__(self, folder, kind, offset):
        self.folder, self.kind = folder, kind
        self.name = f"Res{kind[:1].upper()}{RUN}"
        self.job = f"resume-{kind}-{RUN}"
        origin = read_json(INSTANCE.config_file)["origin"]
        self.feet = at(origin, offset, 0, 0)
        self.origin = at(self.feet, 3, 0, 2)
        self.launch = 0
        self.bridge: Bridge | None = None

    def enter(self, first: bool):
        self.launch += 1
        self.bridge = Bridge(self.folder / f"events-{self.kind}-{self.launch}.sqlite3")
        self.bridge.budget = None
        self.bridge.synchronize()
        self.bridge.lab, self.bridge.scoped = False, True
        x, y, z = self.feet
        # as the companion host logs its bot in: the mod knows where it was
        place = {"position": [x + 0.5, y, z + 0.5]} if first else {"keep_state": True}
        self.bridge.send(
            "spawn",
            name=self.name,
            coexist=True,
            companion=True,
            replace=True,
            stream=True,
            **place,
        )
        self.bridge.wait(lambda s: s.get("body_state") == "ready", timeout=60)

    def leave(self):
        self.bridge.acknowledge(self.bridge.send("despawn"), "despawned", timeout=20)
        self.bridge.close()

    def begin(self, house):
        creative = self.kind == "creative"
        jobs_client.start_job(
            self.bridge,
            self.job,
            "creative_build" if creative else "build",
            [self.bridge.body_id],
            template=house,
            origin=self.origin,
            margin=0,
            survives_restart=True,
        )

    def snapshot(self) -> dict:
        self.bridge.state()
        return jobs_client.job_snapshot(self.bridge, self.job)

    def done(self) -> int:
        return self.snapshot()["state"].get("done") or 0


def tidy(folder, builders):
    """Nothing of this run waits on the server for a body that never comes back."""
    if server.status()["state"] != "running":
        return
    for b in builders:
        if b.bridge is not None and not b.bridge.closed and b.bridge.body_name:
            b.bridge.send("despawn")
            b.bridge.close()
    bridge = Bridge(folder / "events-tidy.sqlite3")
    bridge.budget = None
    bridge.synchronize()
    for b in builders:
        for over in (jobs_client.cancel_job, jobs_client.release_job):
            try:
                over(bridge, b.job)
            except jobs_client.JobError:
                pass  # it ended, or was let go
    bridge.close()


@script_run("build-resume")
def main() -> int:
    if INSTANCE.name == LAB_INSTANCE:
        print(
            "This check stops and kills its server: set MCLAB_INSTANCE to one of your own"
        )
        return 2
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    house = json.loads(HOUSE.read_text(encoding="utf-8"))
    builders = [
        Builder(folder, "creative", -11),
        Builder(folder, "survival", 11),
    ]

    def reach(share):
        """Both builds this far. A build that ended before is told, not waited for."""

        def there():
            snaps = [b.snapshot() for b in builders]
            for b, s in zip(builders, snaps, strict=True):
                if s["status"] in ("FAILED", "CANCELLED"):
                    raise RuntimeError(f"{b.kind} {s['status']}: {s['state']}")
            return all(
                s["status"] == "DONE"
                or (s["state"].get("done") or 0) >= share * (s["state"]["total"] or 1)
                for s in snaps
            )

        wait(f"{share:.0%} of both houses", there, BUILD_S)

    def back(case, at_least):
        for b in builders:
            b.enter(first=False)
        for b, before in zip(builders, at_least, strict=True):
            try:  # the job starts again on the tick after its body is ready
                wait("goes on", lambda b=b: b.snapshot()["status"] != "PARKED", 10)
            except TimeoutError:
                pass  # told below
            snap = b.snapshot()
            state = snap["state"]
            record(
                f"{b.kind}: {case}",
                snap["status"] == "RUNNING"
                and snap["bodies"] == [b.bridge.body_id]
                and (state.get("done") or 0) >= before,
                {
                    "status": snap["status"],
                    "done": state.get("done"),
                    "at least": before,
                    "phase": state.get("phase"),
                    "elapsed_ticks": state.get("elapsed_ticks"),
                },
            )

    try:
        start_server()
        for b in builders:
            b.enter(first=True)
            lab = Bridge(folder / f"events-lab-{b.kind}.sqlite3")
            lab.budget = None
            lab.synchronize()
            creative = b.kind == "creative"
            kit(
                lab,
                player=b.name,
                at=b.feet,
                clear=[10, 8, 12],
                inventory=[] if creative else KIT,
                **({"gamemode": "creative"} if creative else {}),
            )
            lab.close()
            b.begin(house)

        # a normal stop, a quarter in
        reach(0.25)
        for b in builders:
            b.leave()
        looker = Bridge(folder / "events-look.sqlite3")
        looker.budget = None
        looker.synchronize()
        looker.lab = False
        waiting = {
            row["id"]: row for row in jobs_client.job_index(looker).get("parked", [])
        }
        for b in builders:
            row = waiting.get(b.job)
            record(
                f"{b.kind}: waits for its bot when it logs out",
                row is not None and row["waits_for"] == [b.name],
                row,
            )
        stood = [
            jobs_client.job_snapshot(looker, b.job)["state"]["done"] for b in builders
        ]
        looker.close()
        stop_server()
        start_server()
        back("goes on after a stop", stood)

        # a crash, half way: the last save was the stop above, or one since
        reach(0.55)
        for b in builders:
            b.bridge.close()
        kill_server()
        start_server()
        back("goes on after a crash", [n - 2 for n in stood])

        ended = {}
        for b in builders:
            ended[b.kind] = wait(
                f"{b.kind} house",
                lambda b=b: (s := b.snapshot())["status"] != "RUNNING" and s,
                BUILD_S,
            )
        for b in builders:
            snap = ended[b.kind]
            record(
                f"{b.kind}: the house is done",
                snap["status"] == "DONE",
                (snap["status"], snap["state"].get("stop"), snap["state"]["counts"]),
            )
            template = build_plan.Template.from_build(house, b.origin, 0)
            low, high = at(b.origin, -4, 0, -4), at(b.origin, 9, 9, 9)
            dump = jobs_client.region_dump(b.bridge, [low, high])
            cells = {tuple(c[:3]): c[3] for c in dump["cells"]}
            wrong = {
                c: (want, cells.get(tuple(c)))
                for c, want in template.cells.items()
                if not want.startswith("minecraft:air")
                and not state_matches(want, cells.get(tuple(c), "minecraft:air"))
            }
            record(f"{b.kind}: every block is right", not wrong, wrong)
            stray = {
                c: s
                for c, s in cells.items()
                if c not in template.cells and s != "minecraft:air"
            }
            record(f"{b.kind}: nothing else stands", not stray, stray)
            jobs_client.release_job(b.bridge, b.job)
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        tidy(folder, builders)
    return finish(folder, rows, "check-build-resume")


if __name__ == "__main__":
    sys.exit(main())
