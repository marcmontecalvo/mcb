from types import SimpleNamespace

import pytest

from mclab import build_lab


def test_resume_runs_the_remaining_phases():
    assert build_lab.phases(None, None) == ("site", "structure", "details")
    assert build_lab.phases({"stage": "site_ready"}, "structure") == ("structure",)
    assert build_lab.phases({"stage": "structure_done"}, None) == ("details",)
    assert build_lab.phases({"phase": "site"}, None) == ("site", "structure", "details")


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
    assert result["furnaces"] == []


def test_checkpoint_keeps_the_crews_furnaces_and_reads_their_cells(monkeypatch):
    seen = []

    def dump(client, box, *, containers):
        seen.append(containers)
        return {"cells": [], "containers": [], "unloaded": 0}

    monkeypatch.setattr(build_lab.jobs_client, "region_dump", dump)
    snapshot = {
        "phase": "structure",
        "crafting_table": [-6, 65, 0],
        "furnaces": [[-10, 65, 0], [-12, 65, 0]],
    }
    result = build_lab.checkpoint(
        object(),
        [SimpleNamespace(inventory=dict)],
        [[-8, 65, 0]],
        [[0, 56, 0], [4, 76, 4]],
        {},
        snapshot,
        stage="structure_done",
    )
    assert seen == [[[-8, 65, 0], [-6, 65, 0], [-10, 65, 0], [-12, 65, 0]]]
    assert result["furnaces"] == [[-10, 65, 0], [-12, 65, 0]]


def test_a_stage_with_a_cut_scaffold_list_is_not_saved(monkeypatch):
    monkeypatch.setattr(
        build_lab.jobs_client,
        "region_dump",
        lambda *_, **__: pytest.fail("the world must not be read for a refused stage"),
    )
    snapshot = {"scaffolds": [{"cell": "1,2,3"}], "scaffolds_count": 2}
    body = SimpleNamespace(inventory=dict)
    with pytest.raises(RuntimeError, match="1 of 2 scaffolds"):
        build_lab.checkpoint(
            object(),
            [body],
            [],
            [[0, 0, 0], [1, 1, 1]],
            {},
            snapshot,
            stage="site_ready",
        )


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


def test_a_resume_past_the_requested_milestone_is_refused():
    with pytest.raises(ValueError, match="already reached"):
        build_lab.phases({"stage": "site_ready"}, "site")


def test_a_stage_with_unloaded_cells_is_not_saved(monkeypatch):
    monkeypatch.setattr(
        build_lab.jobs_client,
        "region_dump",
        lambda *_, **__: {"cells": [], "containers": [], "unloaded": 3},
    )
    body = SimpleNamespace(inventory=dict)
    args = (object(), [body], [], [[0, 0, 0], [1, 1, 1]], {}, {})
    with pytest.raises(RuntimeError, match="3 unloaded"):
        build_lab.checkpoint(*args, stage="site_ready")
    assert build_lab.checkpoint(*args)["unloaded"] == 3  # a final dump keeps the count


def test_watch_cancels_the_job_at_the_deadline(monkeypatch):
    bridge = SimpleNamespace(state=lambda: None)
    progress = SimpleNamespace(write=lambda **_: None)
    state = {"phase": "site", "bodies": {"a": {"state": "idle", "task": "waiting"}}}
    cancelled = []
    monkeypatch.setattr(
        build_lab.jobs_client,
        "job_snapshot",
        lambda *_: {"status": "CANCELLED" if cancelled else "RUNNING", "state": state},
    )
    monkeypatch.setattr(
        build_lab.jobs_client, "cancel_job", lambda *a: cancelled.append(a[1:])
    )

    result = build_lab.watch(bridge, "house", progress, deadline=0)

    assert cancelled == [("house", "time_limit")]
    assert result["status"] == "CANCELLED"
    assert result["state"]["stop"] == "time_limit"


def test_the_report_sums_each_bodys_phases_and_keeps_every_long_stop():
    def run(milestone, placed, stop):
        return {
            "status": "DONE",
            "state": {
                "stop": stop,
                "elapsed_ticks": 10,
                "done": placed,
                "total": 9,
                "milestones": {milestone: 10},
                "counts": {"wrong": 0, "missing": 9 - placed, "unknown": 0},
                "bodies": {"a": {"placed": placed, "failed": {"occupied": 1}}},
                "long_stops": [{"ticks": placed}],
            },
        }

    runs = {"site": run("site_ready", 4, "until_site"), "details": run("x", 5, "done")}
    out = build_lab.report(runs, {"site": 1.5, "details": 2.5}, ["--bots", "1"])

    assert out["stop"] == "done" and out["job_duration_s"] == 4.0
    assert out["site"] == {"stop": "ready"}
    assert out["bots"][0]["placed"] == 9 and out["bots"][0]["fetches"] == 0
    assert out["failure_summary"] == {"build_by_reason": {"occupied": 2}}
    assert [row["ticks"] for row in out["long_stops"]] == [4, 5]
    assert out["final_diff"] == {"breaks": 0, "places": 4, "unknown": 0}
    assert out["phases_s"] == {"clearing_and_site_prep": 1.5, "placing_details": 2.5}


def test_report_records_setup_and_teardown_without_inflating_job_duration():
    def run(milestone, placed, stop):
        return {
            "status": "DONE",
            "state": {
                "stop": stop,
                "elapsed_ticks": 10,
                "done": placed,
                "total": 9,
                "milestones": {milestone: 10},
                "counts": {"wrong": 0, "missing": 0, "unknown": 0},
                "bodies": {"a": {"placed": placed, "failed": {}}},
                "long_stops": [],
            },
        }

    runs = {
        "site": run("site_ready", 4, "until_site"),
        "structure": run("structure_done", 9, "done"),
    }
    out = build_lab.report(
        runs,
        {"site": 1.5, "structure": 2.5},
        ["--bots", "1"],
        setup_s=12.346,
        teardown_s=15.671,
    )

    assert out["job_duration_s"] == 4.0
    assert list(out["phases_s"].items()) == [
        ("setup_arena", 12.35),
        ("clearing_and_site_prep", 1.5),
        ("building_structure", 2.5),
        ("teardown_arena", 15.67),
    ]


def test_release_lets_go_of_the_builds_the_run_finished(monkeypatch):
    released = []

    def release(bridge, job_id):
        if job_id.endswith("-details"):
            released.append((bridge, job_id))
            return {"job_id": job_id, "cells": 54}
        raise build_lab.jobs_client.JobError("job_release", "no_kept_job", job_id)

    monkeypatch.setattr(build_lab.jobs_client, "release_job", release)
    bridge = SimpleNamespace(episode_id="ep")
    assert build_lab.release(bridge) == ["ep-details"]
    assert released == [(bridge, "ep-details")]


def test_release_raises_what_is_not_a_missing_kept_build(monkeypatch):
    def release(bridge, job_id):
        raise build_lab.jobs_client.JobError("job_release", "bad_request", job_id)

    monkeypatch.setattr(build_lab.jobs_client, "release_job", release)
    with pytest.raises(build_lab.jobs_client.JobError):
        build_lab.release(SimpleNamespace(episode_id="ep"))
