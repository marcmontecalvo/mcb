from types import SimpleNamespace

from mclab import build_lab


def test_resume_runs_the_remaining_phases():
    assert build_lab.phases(None, None) == ("site", "structure", "details")
    assert build_lab.phases({"stage": "site_ready"}, "structure") == ("structure",)
    assert build_lab.phases({"stage": "structure_done"}, None) == ("details",)
    assert build_lab.phases({"phase": "site"}, None) == ("site", "structure", "details")
    assert build_lab.phases({"stage": "band_2"}, None) == ("structure", "details")


def test_checkpoint_reads_the_server_and_preserves_each_bodys_load(monkeypatch):
    bridge = object()
    primary = SimpleNamespace(inventory=lambda: {"minecraft:oak_planks": 9})
    extra = SimpleNamespace(inventory=lambda: {"minecraft:lantern": 2})
    scaffold = {"cell": "-4,72,-1", "owner": "a", "state": "minecraft:scaffolding"}
    snapshot = {"phase": "structure", "scaffolds": [scaffold]}
    seen = []

    def dump(client, box, *, containers):
        seen.append((client, box, containers))
        return {
            "cells": [[-4, 72, -1, scaffold["state"]]],
            "containers": [],
            "unloaded": 0,
        }

    monkeypatch.setattr(build_lab.jobs_client, "region_dump", dump)
    result = build_lab.checkpoint(
        bridge,
        [primary, extra],
        [[-8, 65, 0]],
        [[0, 56, 0], [4, 76, 4]],
        {"origin": [1, 65, 1]},
        snapshot,
        stage="structure_done",
    )
    assert seen == [(bridge, [[-4, 56, -1], [4, 76, 4]], [[-8, 65, 0]])]
    assert result["stage"] == "structure_done"
    assert result["scaffolds"] == [[-4, 72, -1]]
    assert result["inventory"] == {"minecraft:oak_planks": 9}
    assert result["crew_inventories"] == [{"minecraft:lantern": 2}]


def test_watch_publishes_snapshot_and_returns_the_hubs_terminal_status(monkeypatch):
    bridge = SimpleNamespace(state=lambda: None)
    progress = SimpleNamespace(write=lambda **kw: progress.writes.append(kw), writes=[])
    state = {"phase": "structure", "done": 4, "total": 10, "bodies": {}}
    answers = iter(
        [{"status": "RUNNING", "state": state}, {"status": "FAILED", "state": state}]
    )
    monkeypatch.setattr(build_lab.jobs_client, "job_snapshot", lambda *_: next(answers))
    monkeypatch.setattr(build_lab.time, "sleep", lambda _: None)

    assert build_lab.watch(bridge, "house", progress)["status"] == "FAILED"
    assert progress.writes[-1]["done"] == 4
    assert progress.writes[-1]["stage"] == "placing"
