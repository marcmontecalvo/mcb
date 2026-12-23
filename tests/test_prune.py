import json
import os
import sqlite3
import time
from datetime import UTC, datetime

import pytest
from run_fixtures import make_run

from mclab import prune

OLD = time.time() - 3 * 86400
BIG = b"x" * 1_100_000


def make(root, family, run, files):
    folder = root / "results" / family / run
    folder.mkdir(parents=True)
    for name in files:
        (folder / name).write_bytes(BIG if name != "summary.json" else b"{}")
        os.utime(folder / name, (OLD, OLD))


def run_ids(n):
    return [f"2026110{i}T000000000000Z" for i in range(1, n + 1)]


def test_old_raw_logs_go_small_results_stay_and_the_newest_runs_are_left_alone(
    tmp_path,
):
    ids = run_ids(5)  # ...01 to ...05
    for run in ids:
        make(tmp_path, "natural", run, ["events.jsonl", "map.sqlite3", "summary.json"])
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs" / "ROADMAP.md").write_text(f"see {ids[0]}", encoding="utf-8")

    result = prune.sweep(tmp_path)

    natural = tmp_path / "results/natural"
    # newest three untouched
    for run in ids[2:]:
        assert (natural / run / "events.jsonl").exists()
        assert (natural / run / "map.sqlite3").exists()
    # cited: events gzipped and kept, the derived map deleted
    assert (natural / ids[0] / "events.jsonl.gz").exists()
    assert not (natural / ids[0] / "events.jsonl").exists()
    assert not (natural / ids[0] / "map.sqlite3").exists()
    # uncited old: raw logs and databases deleted; summary always stays
    assert not (natural / ids[1] / "events.jsonl").exists()
    assert not (natural / ids[1] / "events.jsonl.gz").exists()
    assert not (natural / ids[1] / "map.sqlite3").exists()
    assert (natural / ids[1] / "summary.json").exists()
    assert result["gzip"] == 1 and result["delete"] == 3


def test_a_dry_run_changes_nothing(tmp_path):
    for run in run_ids(5):
        make(tmp_path, "navigation", run, ["events.jsonl"])

    result = prune.sweep(tmp_path, run=False)

    assert result["files"] == 2 and not result["applied"]
    assert len(list((tmp_path / "results").rglob("events.jsonl"))) == 5


def test_the_stage_library_is_never_pruned(tmp_path):
    # results/stages/<build key>/<stage>.json is what the stage labs start from.
    for run in run_ids(5):
        make(tmp_path, "stages", run, ["events.jsonl", "map.sqlite3"])

    assert prune.plan(tmp_path) == []


# ---- build/gather runs: per build key -----------------------------------------


def stamp(day, hour=10):
    return f"202611{day:02}T{hour:02}0000000000Z"


def verdicts(root, **options):
    return {v.run.name: v.verdict for v in prune.plan_superseded(root, **options)}


def test_the_per_family_sweep_leaves_build_and_gather_runs_to_the_build_key_rule(
    tmp_path,
):
    for day in range(1, 6):
        make_run(tmp_path, stamp(day))

    assert prune.sweep(tmp_path)["files"] == 0
    assert len(list(tmp_path.rglob("events.jsonl"))) == 5


def test_older_failed_attempts_are_superseded_latest_and_passing_runs_stay_whole(
    tmp_path,
):
    make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="pass")
    make_run(tmp_path, stamp(3), result="crash")
    make_run(tmp_path, stamp(4), result="fail")
    make_run(tmp_path, stamp(5), result="fail", start=[0, 64, 0])  # another build

    assert verdicts(tmp_path) == {
        stamp(1): "superseded",
        stamp(2): "pass",
        stamp(3): "superseded",
        stamp(4): "latest",
        stamp(5): "latest",
    }
    assert verdicts(tmp_path, keep=2)[stamp(3)] == "latest"


def test_a_superseded_run_loses_logs_map_and_intermediate_checkpoints_only(tmp_path):
    old = make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="fail")
    before = sorted(p.name for p in old.rglob("*") if p.is_file())

    plan = prune.plan_superseded(tmp_path)
    summary = prune.summarize_superseded(plan)
    assert summary["need_digest"] == 1 and summary["files"] == 5
    assert sorted(p.name for p in old.rglob("*") if p.is_file()) == before  # dry run

    freed, kept = prune.apply_superseded(plan)

    left = sorted(p.relative_to(old).as_posix() for p in old.rglob("*") if p.is_file())
    assert kept == [] and freed > 0
    assert left == [
        "build.json",
        "checkpoints/final.json",
        "digest.json",
        "launch_status.json",
        "progress.json",
        "provenance.json",
        "run_config.json",
        "summary.json",
        "walkthrough.md",
    ]
    digest = json.loads((old / "digest.json").read_text())
    assert digest["deep"] and digest["stalls"]["standstills"]["count"] == 1
    assert (tmp_path / "results/companion" / stamp(2) / "events.jsonl").exists()


def test_without_final_json_the_highest_numbered_checkpoint_stays(tmp_path):
    run = make_run(tmp_path, stamp(1), result="killed", checkpoints=12)
    assert prune.final_checkpoint(run).name == "0012.json"
    assert run / "checkpoints/0012.json" not in prune.heavy_files(run)


def test_runs_that_may_still_be_going_are_never_touched_or_counted_as_latest(
    tmp_path,
):
    make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="fail")
    # newer attempts that may be live: no status and fresh; no status and quiet
    # for less than a day; ended but its store's -wal written a minute ago
    make_run(tmp_path, stamp(3), result="running", age_s=None)
    make_run(tmp_path, stamp(4), result="killed", age_s=6 * 3600)
    ended = make_run(tmp_path, stamp(5), result="fail")
    (ended / "events.sqlite3-wal").write_bytes(b"")

    found = verdicts(tmp_path)

    assert found[stamp(3)] == found[stamp(4)] == found[stamp(5)] == "active"
    assert found[stamp(2)] == "latest" and found[stamp(1)] == "superseded"


def test_a_killed_run_quiet_for_a_day_is_an_ordinary_superseded_attempt(tmp_path):
    make_run(tmp_path, stamp(1), result="killed", age_s=2 * 86400)
    make_run(tmp_path, stamp(2), result="fail")

    assert verdicts(tmp_path)[stamp(1)] == "superseded"


def test_runs_without_a_build_key_or_cited_in_the_docs_are_left_alone(tmp_path):
    keyless = make_run(tmp_path, stamp(1), result="fail")
    (keyless / "run_config.json").unlink()
    (keyless / "build.json").unlink()  # no argv either
    make_run(tmp_path, stamp(2), result="fail")
    make_run(tmp_path, stamp(3), result="fail")
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs" / "IMPLEMENTED.md").write_text(
        f"see {stamp(2)}", encoding="utf-8"
    )
    make_run(tmp_path, stamp(4), result="fail")

    found = verdicts(tmp_path)

    assert found[stamp(1)] == "unknown" and found[stamp(2)] == "cited"
    assert found[stamp(3)] == "superseded" and found[stamp(4)] == "latest"


def test_a_run_whose_digest_cannot_be_made_keeps_its_files(tmp_path, monkeypatch):
    old = make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="fail")
    plan = prune.plan_superseded(tmp_path)

    def broken(run):
        raise OSError("disk full")

    monkeypatch.setattr(prune.run_digest, "ensure", broken)
    freed, kept = prune.apply_superseded(plan)

    assert freed == 0 and kept == [(stamp(1), "digest failed: OSError('disk full')")]
    assert (old / "events.jsonl").exists() and (old / "checkpoints/0001.json").exists()


def test_keep_must_be_at_least_one(tmp_path):
    with pytest.raises(ValueError):
        prune.plan_superseded(tmp_path, keep=0)


# ---- aggressive retention: nested logs, keyless runs, ledgers, auto -----------


def test_nested_and_compressed_logs_of_old_uncited_runs_are_deleted(tmp_path):
    ids = run_ids(5)
    for run in ids:
        make(tmp_path, "natural", run, ["summary.json"])
        route = tmp_path / "results/natural" / run / "R1-calm-v8"
        route.mkdir()
        for name in ("events.jsonl", "events.jsonl.gz", "events.sqlite3"):
            (route / name).write_bytes(BIG)
            os.utime(route / name, (OLD, OLD))

    prune.sweep(tmp_path)

    oldest = tmp_path / "results/natural" / ids[0]
    assert list(oldest.rglob("events.*")) == []
    assert (oldest / "summary.json").exists()
    assert len(list((tmp_path / "results/natural" / ids[4]).rglob("events.*"))) == 3


def test_a_cited_run_keeps_its_logs_and_ledger(tmp_path):
    ids = run_ids(5)
    for run in ids:
        make(tmp_path, "navigation", run, ["events.jsonl.gz", "episodes.sqlite3"])
    (tmp_path / "README.md").write_text(f"see {ids[0]}", encoding="utf-8")

    prune.sweep(tmp_path)

    cited = tmp_path / "results/navigation" / ids[0]
    assert (cited / "events.jsonl.gz").exists() and (
        cited / "episodes.sqlite3"
    ).exists()
    assert not (tmp_path / "results/navigation" / ids[1] / "episodes.sqlite3").exists()


def keyless(root, day, **options):
    run = make_run(root, stamp(day), result="fail", **options)
    (run / "run_config.json").unlink()
    (run / "build.json").unlink()
    if options.get("age_s", 3 * 86400) is not None:
        prune_age = time.time() - options.get("age_s", 3 * 86400)
        for path in [run, *run.rglob("*")]:
            os.utime(path, (prune_age, prune_age))
    return run


def test_old_keyless_runs_lose_their_heavy_files_without_a_digest(tmp_path):
    old = keyless(tmp_path, 1)
    plan = prune.plan_superseded(tmp_path)
    [verdict] = plan
    assert verdict.verdict == "unknown" and verdict.actions

    freed, kept = prune.apply_superseded(plan)

    assert freed > 0 and kept == []
    assert not (old / "events.jsonl").exists()
    assert (old / "summary.json").exists() and not (old / "digest.json").exists()


def test_cited_keyless_runs_are_kept(tmp_path):
    keyless(tmp_path, 1)
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs/NOTES.md").write_text(stamp(1), encoding="utf-8")

    [verdict] = prune.plan_superseded(tmp_path)

    assert verdict.verdict == "cited" and not verdict.actions


def big_payload():
    return json.dumps({"type": "policy_sample", "data": "y" * 4000})


def ledger(path, runs):
    """An episode ledger as the runners wrote it before the event log."""
    path.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(path)
    db.executescript("""
        PRAGMA journal_mode=WAL;
        CREATE TABLE runs (run_id TEXT PRIMARY KEY, started_at TEXT NOT NULL,
            configuration TEXT NOT NULL, status TEXT NOT NULL);
        CREATE TABLE episodes (episode_id TEXT PRIMARY KEY, run_id TEXT NOT NULL);
        CREATE TABLE events (run_id TEXT NOT NULL, sequence INTEGER NOT NULL,
            episode_id TEXT NOT NULL, kind TEXT NOT NULL,
            monotonic_ns INTEGER NOT NULL, payload TEXT NOT NULL,
            PRIMARY KEY(run_id, sequence));
    """)
    for run_id, started in runs:
        db.execute(
            "INSERT INTO runs VALUES (?, ?, '{}', 'finished')", (run_id, started)
        )
        db.execute("INSERT INTO episodes VALUES (?, ?)", (f"{run_id}-e", run_id))
        db.executemany(
            "INSERT INTO events VALUES (?, ?, ?, 'server_event', ?, ?)",
            [(run_id, seq, f"{run_id}-e", seq, big_payload()) for seq in range(1, 51)],
        )
    db.commit()
    db.close()


def big_rows(path):
    with sqlite3.connect(path) as db:
        rows = dict(
            db.execute(
                "SELECT run_id, sum(length(payload) > ?) FROM events GROUP BY run_id",
                (prune.recorder.LEDGER_PAYLOAD_MAX,),
            )
        )
        total = db.execute("SELECT count(*) FROM events").fetchone()[0]
        episodes = db.execute("SELECT count(*) FROM episodes").fetchone()[0]
    return rows, total, episodes


def test_old_ledger_payloads_are_elided_rows_and_episodes_stay(tmp_path):
    path = tmp_path / "results/episodes.sqlite3"
    ledger(
        path,
        [
            ("old-run", "2026-10-01T00:00:00+00:00"),
            ("new-run", "2026-11-18T00:00:00+00:00"),
        ],
    )
    nav = tmp_path / "results/navigation/r1/episodes.sqlite3"
    ledger(nav, [("nav-old", "2026-10-02T00:00:00+00:00")])
    now = datetime(2026, 11, 19, tzinfo=UTC).timestamp()
    before = path.stat().st_size

    dry = prune.trim_ledgers(tmp_path, days=7, now=now, run=False)
    assert dry["rows"] == 100 and big_rows(path)[0]["old-run"] == 50

    result = prune.trim_ledgers(tmp_path, days=7, now=now)

    # every row stays (navigationproof counts them); old payloads are stubs
    assert big_rows(path) == ({"old-run": 0, "new-run": 50}, 100, 2)
    assert big_rows(nav) == ({"nav-old": 0}, 50, 1)
    assert result["rows"] == 100 and result["databases"] == 2
    assert path.stat().st_size < before
    assert prune.trim_ledgers(tmp_path, days=7, now=now)["rows"] == 0


def test_a_locked_ledger_is_skipped_not_fatal(tmp_path, monkeypatch):
    path = tmp_path / "results/episodes.sqlite3"
    ledger(path, [("old-run", "2026-10-01T00:00:00+00:00")])

    def locked(*args, **kwargs):
        raise prune.sqlite3.OperationalError("database is locked")

    monkeypatch.setattr(prune, "_trim_one", locked)
    result = prune.trim_ledgers(tmp_path, days=7)

    assert result["rows"] == 0 and result["skipped"] == [str(path)]


def test_auto_runs_every_rule_and_caps_the_digest_work(tmp_path):
    for day in range(1, 5):
        make_run(tmp_path, stamp(day), result="fail")
    keyless(tmp_path, 9)
    ledger(tmp_path / "results/episodes.sqlite3", [("r", "2026-01-01T00:00:00+00:00")])

    result = prune.auto(tmp_path, max_runs=2)

    gone = [
        d.name
        for d in sorted((tmp_path / "results/companion").iterdir())
        if not (d / "events.jsonl").exists()
    ]
    # two oldest superseded runs (capped) plus the keyless one
    assert gone == [stamp(1), stamp(2), stamp(9)]
    assert result["superseded_runs"] == 2 and result["ledger"]["rows"] == 50
    assert result["deferred"] == 1


def test_auto_is_off_under_the_opt_out(tmp_path, monkeypatch):
    make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="fail")
    monkeypatch.setenv("MCLAB_NO_PRUNE", "1")

    assert prune.auto(tmp_path) == {"skipped": "MCLAB_NO_PRUNE"}
    assert (tmp_path / "results/companion" / stamp(1) / "events.jsonl").exists()


def test_main_dry_run_and_apply(tmp_path, capsys):
    make_run(tmp_path, stamp(1), result="fail")
    make_run(tmp_path, stamp(2), result="fail")
    ledger(tmp_path / "results/episodes.sqlite3", [("r", "2026-01-01T00:00:00+00:00")])

    assert prune.main(["--root", str(tmp_path)]) == 0
    out = capsys.readouterr().out
    assert "dry run" in out and "ledgers" in out
    assert (tmp_path / "results/companion" / stamp(1) / "events.jsonl").exists()

    assert prune.main(["--root", str(tmp_path), "--apply", "--ledger-days", "3"]) == 0
    assert "freed" in capsys.readouterr().out
    assert not (tmp_path / "results/companion" / stamp(1) / "events.jsonl").exists()


# ---- companion-host sessions, nested groups, files in use ---------------------


def make_at(root, rel, files, when=OLD):
    folder = root / "results" / rel
    folder.mkdir(parents=True)
    for name in files:
        (folder / name).write_bytes(b"{}" if name.endswith(".json") else BIG)
        os.utime(folder / name, (when, when))
    return folder


def test_nested_per_bot_groups_are_pruned_by_the_family_rule(tmp_path):
    ids = run_ids(5)
    for run in ids:
        make_at(tmp_path, f"navigation/bot2/{run}", ["events.jsonl"])

    prune.sweep(tmp_path)

    left = [
        r
        for r in ids
        if (tmp_path / f"results/navigation/bot2/{r}/events.jsonl").exists()
    ]
    assert left == ids[2:]  # newest three stay, as in a family


def test_nested_groups_do_not_descend_into_never_or_supersede_families(tmp_path):
    for family in ("stages", "companion"):
        for run in run_ids(5):
            make_at(tmp_path, f"{family}/sub/{run}", ["events.jsonl"])

    assert prune.plan(tmp_path) == []


def test_idle_host_sessions_lose_raw_files_even_the_newest(tmp_path):
    ids = run_ids(2)
    for run in ids:
        make_at(tmp_path, f"companion-host/{run}", ["events.sqlite3", "summary.json"])
        make_at(tmp_path, f"companion-host/mcbot2/{run}", ["events.sqlite3"])

    result = prune.sweep(tmp_path)

    host = tmp_path / "results/companion-host"
    for run in ids:
        assert not (host / run / "events.sqlite3").exists()
        assert (host / run / "summary.json").exists()
        assert not (host / "mcbot2" / run / "events.sqlite3").exists()
    assert result["delete"] == 4


def test_a_host_session_with_a_recently_written_file_is_skipped_whole(tmp_path):
    run = run_ids(1)[0]
    folder = make_at(tmp_path, f"companion-host/{run}", ["events.sqlite3", "log.txt"])
    now = time.time()
    os.utime(folder / "log.txt", (now, now))  # something is still writing

    assert prune.plan(tmp_path) == []


def test_a_cited_host_session_keeps_its_event_log(tmp_path):
    run = run_ids(1)[0]
    make_at(tmp_path, f"companion-host/{run}", ["events.sqlite3", "map.sqlite3"])
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs" / "N.md").write_text(run, encoding="utf-8")

    prune.sweep(tmp_path)

    folder = tmp_path / "results/companion-host" / run
    assert (folder / "events.sqlite3").exists()
    assert not (folder / "map.sqlite3").exists()


def test_a_file_held_open_is_skipped_with_its_sidecars_and_reported(
    tmp_path, monkeypatch
):
    ids = run_ids(5)
    for run in ids:
        make(tmp_path, "natural", run, ["events.jsonl"])
    held = tmp_path / "results/natural" / ids[0] / "events.jsonl"
    side = held.with_name("events.jsonl-wal")
    side.write_bytes(BIG)
    os.utime(side, (OLD, OLD))
    real = type(held).unlink

    def unlink(self, *args, **kwargs):
        if self == held:
            raise PermissionError("in use")
        return real(self, *args, **kwargs)

    monkeypatch.setattr(type(held), "unlink", unlink)

    result = prune.sweep(tmp_path)

    assert held.exists()
    assert result["in_use"] >= 1
    assert not (tmp_path / "results/natural" / ids[1] / "events.jsonl").exists()
    assert result["gigabytes"] == round(len(BIG) / 1e9, 2)  # only what was freed


def test_a_held_file_reports_its_sidecar_is_not_deleted_either(tmp_path, monkeypatch):
    run = run_ids(1)[0]
    folder = make_at(tmp_path, f"companion-host/{run}", ["events.sqlite3"])
    side = folder / "events.sqlite3-wal"
    side.write_bytes(BIG)
    os.utime(side, (OLD, OLD))
    held = folder / "events.sqlite3"
    real = type(held).unlink

    def unlink(self, *args, **kwargs):
        if self == held:
            raise PermissionError("in use")
        return real(self, *args, **kwargs)

    monkeypatch.setattr(type(held), "unlink", unlink)

    result = prune.sweep(tmp_path)

    assert side.exists() and held.exists()
    assert result["in_use"] == 2


def test_the_host_start_sweep_runs_in_a_thread_unless_opted_out(tmp_path, monkeypatch):
    monkeypatch.delenv("PYTEST_CURRENT_TEST", raising=False)
    monkeypatch.delenv("MCLAB_NO_PRUNE", raising=False)
    seen = []
    monkeypatch.setattr(prune, "sweep", lambda root: seen.append(root) or {"files": 0})

    thread = prune.sweep_in_background(tmp_path)

    assert thread is not None and thread.daemon
    thread.join(5)
    assert seen == [tmp_path]


def test_the_host_start_sweep_is_skipped_by_opt_out_and_under_pytest(
    tmp_path, monkeypatch
):
    monkeypatch.setattr(prune, "sweep", lambda root: pytest.fail("swept"))
    monkeypatch.setenv("MCLAB_NO_PRUNE", "1")
    monkeypatch.delenv("PYTEST_CURRENT_TEST", raising=False)
    assert prune.sweep_in_background(tmp_path) is None
    monkeypatch.delenv("MCLAB_NO_PRUNE")
    monkeypatch.setenv("PYTEST_CURRENT_TEST", "x")
    assert prune.sweep_in_background(tmp_path) is None
