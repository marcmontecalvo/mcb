"""Isolated UI contract fixture: real HTTP/SSE/static assets, no Minecraft workers."""

import argparse
import base64
import copy
import os
import threading
from datetime import UTC, datetime
from http.server import ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory

from fake_kits import FixtureKits

from mclab import (
    arena_kit_api,
    arena_roster,
    arena_scenarios,
    dashboard,
    dashboard_live,
    dashboard_runs,
    dashboard_suites,
    play_runs,
    server,
)
from mclab.dashboard_metrics import compare_data
from mclab.paths import read_json
from mclab.run_config import resolve_config
from mclab.run_launch import validate_launch


def fake_players(server):
    """Two on the lab, one of them a person; nobody can be asked elsewhere."""
    if server != "lab":
        return {"server": server, "players": [], "note": f"The {server} server is off."}
    row = {
        "dimension": "minecraft:overworld",
        "mode": "survival",
        "alive": True,
        "health": 20.0,
        "food": 20,
        "inventory": [{"slot": 0, "item": "iron_sword", "count": 1}],
    }
    return {
        "server": server,
        "players": [
            {**row, "name": "Dad_", "bot": False, "position": [100.5, 64.0, -40.2]},
            {**row, "name": "MCBot", "bot": True, "position": [130.5, 64.0, -20.5]},
        ],
        "note": None,
    }


def fake_surface(server, query):
    """Grass with a pond in the north-west corner, as the mod's /surface answers."""
    x, z, cells, step = (int(query[k]) for k in ("x", "z", "cells", "step"))
    grass, water = 1 << 2 | 1, 2 << 2 | 0
    data = bytes(
        water if i < cells // 4 and j < cells // 4 else grass
        for j in range(cells)
        for i in range(cells)
    )
    ground = {
        "dimension": query["dimension"],
        "x": x,
        "z": z,
        "cells": cells,
        "step": step,
        "colors": [0, 0x7FB238, 0x4040FF],
        "shades": [180, 220, 255],
        "data": base64.b64encode(data).decode(),
    }
    return {"server": server, "ground": ground, "note": None}


def finished_runs():
    """Three gather runs of the same seeds, the second one the fastest."""
    rows = []
    for day, ticks in ((1, 400), (2, 200), (3, 300)):
        name = f"results/gather/2026120{day}T120000/summary.json"
        summary = {
            "status": "passed",
            "seeds": [7],
            "specs": ["oak"],
            "attempts": [{"seed": 7, "status": "success", "ticks": ticks}],
        }
        rows.append(
            {
                "id": name,
                "path": name,
                "date": f"2026120{day}T120000",
                "suite": "gather",
                "stage": "wood",
                "body": f"Bot {day}",
                "status": "passed",
                "attempted": 1,
                "statuses": {"success": 1},
                "median_ticks": ticks,
                "comparison": compare_data(summary, summary["attempts"]),
            }
        )
    return rows[::-1]


def saved_runs(root):
    """Two finished builds of one house, the later one faster and with more bots."""
    for stamp, bots, end in (
        ("20261204T120000000000Z", 1, 900),
        ("20261205T120000000000Z", 3, 600),
    ):
        folder = root / "results/companion" / stamp
        folder.mkdir(parents=True)
        run = {"test": "build", "build": "builds/cabin.build.json", "seed": 7}
        config = {"run": {**run, "start": [0, 64, 0], "bots": bots}}
        dashboard.save(folder / "run_config.json", config)
        rows = [{"case": "details job", "pass": True, "detail": "done"}]
        dashboard.save(folder / "summary.json", rows)
        began = datetime.strptime(stamp, "%Y%m%dT%H%M%S%fZ").replace(tzinfo=UTC)
        for path in folder.iterdir():
            os.utime(path, (began.timestamp() + end,) * 2)


def finished_builds():
    """A house built twice, the second time in half as long again."""
    house = {"build": "builds/cabin.build.json", "seed": 7}
    stats = {"result": "done", "state": "ready", "events": 9, "per_minute": 20}
    return [
        {
            **house,
            "run": "20261205T120000",
            "previous": "20261204T120000",
            "stats": {**stats, "total_s": 900, "placed": 300},
        },
        {
            **house,
            "run": "20261204T120000",
            "previous": None,
            "stats": {**stats, "total_s": 600, "placed": 300},
        },
    ]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True)
    args = parser.parse_args()
    original_root = dashboard.ROOT
    # The real arena mission (its fields and defaults) from the real catalog.
    arena = next(t for t in dashboard_suites.test_catalog() if t["id"] == "arena")
    with TemporaryDirectory(prefix="mcb-ui-e2e-") as temporary:
        root = Path(temporary)
        dashboard.ROOT = dashboard_runs.ROOT = dashboard_suites.ROOT = root
        dashboard.SESSIONS = root / "results/sessions"
        saved_runs(root)
        preset = root / "config/presets/careful.json"
        preset.parent.mkdir(parents=True)
        dashboard.save(
            preset, {"body": {"awareness": {"horizontal_radius_blocks": 48}}}
        )
        tests = [
            {
                "id": "gather",
                "label": "Gather",
                "family": "gather",
                "section": "Big jobs",
                "basic_fields": ["seeds", "repetitions"],
                "description": "Isolated gather contract fixture",
                "locked_fields": ["run.test"],
                "default_config": resolve_config(
                    "gather",
                    overrides={"run": {"start": [0, 70, 0]}},
                    root=original_root,
                ),
            },
            {
                "id": "companion:crafting",
                "label": "Crafting",
                "family": "companion",
                "section": "Skills",
                "description": "Isolated companion contract fixture",
                "locked_fields": ["run.test", "run.check"],
                "default_config": resolve_config(
                    "companion",
                    overrides={"run": {"check": "crafting"}},
                    root=original_root,
                ),
            },
            arena,
        ]
        dashboard_suites.test_catalog = lambda: copy.deepcopy(tests)

        def plan(request):
            config = request["run_config"]
            validate_launch(config)
            return [{"kind": config["run"]["test"], "run_config": config}]

        dashboard_runs.plan = plan
        dashboard_runs.catalog = lambda: {
            "tests": tests,
            "presets": dashboard_suites.presets(),
            "suites": dashboard_suites.list_suites(),
            "sections": dashboard_suites.sections(),
            "companion": {},
        }
        dashboard_runs.natural_seeds = lambda: []
        # The saved roster and scenarios live in the temporary folder; the kit
        # library is the arena mod's, which this fixture replaces with a memory one.
        arena_roster.ROSTER_FILE = root / "runtime/arena-roster.json"
        kits = FixtureKits()
        arena_kit_api.default_client = lambda: kits
        arena_scenarios.DEFAULT_STORE_PATH = root / "runtime/arena-scenarios.json"
        arena_scenarios.DEFAULT_RESULTS_DIR = root / "results/companion/arena"
        # So does the bots' name book; the companion host has two idle bots, and a
        # renamed one comes back at once.
        play_runs.bots_runtime = lambda root_=None: root / "runtime/arena-bots"

        class Companions:
            def bots(self):
                return [
                    {"id": "default", "name": "MCBot", "job": None},
                    {"id": "mcbot2", "name": "MCBot2", "job": None},
                ]

            def restart_bot(self, bot_id):
                return {"ok": True, "bot": {"id": bot_id}}

        play_runs._client = lambda instance, **_: Companions()
        play_runs.online_players = lambda **_: {
            "online": [
                {"name": "Dad_", "bot": False},
                {"name": "Son_", "bot": False},
                {"name": "MCBot", "bot": True},
                {"name": "MCBot2", "bot": True},  # second bot put in on the server
                {"name": "Carpet_1", "bot": True},  # fake player not ours
            ],
            "bot": "MCBot",
            "note": None,
        }
        dashboard_live.players = fake_players
        dashboard_live.surface = fake_surface
        server.status = lambda: {"state": "fixture idle"}
        play_runs.server_states = lambda **_: {"play": "stopped", "arena": "stopped"}
        play_runs.where = lambda **_: {
            "servers": {
                "lab": {"address": "127.0.0.1:25575", "label": "Lab server"},
                "play": {"address": "127.0.0.1:25565", "label": "Play server"},
                "arena": {"address": "127.0.0.1:25566", "label": "Arena server"},
            },
            "arena_server": "arena",
            "lobby": True,
            "bot": "MCBot",
            "arenas": {
                name: {
                    "built": name == "vault",
                    "teleport": "/tp @s -325 82 -56" if name == "vault" else None,
                    "match": None,
                    "corner": None,
                    "spectator": None,
                }
                for name in play_runs.arena_names()
            },
        }

        class Fixture:
            lock = threading.RLock()

            def sessions(self):
                with self.lock:
                    return [
                        read_json(path)
                        for path in sorted(dashboard.SESSIONS.glob("*/session.json"))
                    ]

            def history(self):
                return finished_runs()

            def builds(self):
                return finished_builds()

            def start(self, request):
                jobs = dashboard_suites.resolve_entries(request["entries"])
                with self.lock:
                    identity = f"fixture-{len(self.sessions()) + 1}"
                    value = {
                        "id": identity,
                        "kind": "suite",
                        "status": "running",
                        "jobs": [dict(job, status="queued") for job in jobs],
                        "entries": request["entries"],
                    }
                    path = dashboard.SESSIONS / identity / "session.json"
                    path.parent.mkdir(parents=True)
                    dashboard.save(path, value)
                    return value

        application = Fixture()
        dashboard.request_kill = lambda: {"status": "Fixture cancellation requested"}
        handler = dashboard.handler(application)
        with ThreadingHTTPServer(("127.0.0.1", args.port), handler) as http:
            try:
                http.serve_forever()
            finally:
                handler.events.close()


if __name__ == "__main__":
    main()
