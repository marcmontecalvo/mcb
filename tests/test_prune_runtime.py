"""Logs outside results/: runtime text logs, Minecraft server logs, stale 'newest N'."""

import os
import time

from mclab import logrotate, prune

DAY = 86400
NOW = time.time()


def write(path, size=10, age_days=0.0):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"x" * size)
    stamp = NOW - age_days * DAY
    os.utime(path, (stamp, stamp))
    return path


# ---- rotation at open ----------------------------------------------------------


def test_a_log_under_the_cap_is_left_alone(tmp_path):
    log = write(tmp_path / "companion-host.log", size=100)

    assert logrotate.rotate(log, max_bytes=1000) is False
    assert log.read_bytes() == b"x" * 100


def test_a_log_over_the_cap_becomes_dot_1_and_the_old_copies_shift(tmp_path):
    log = write(tmp_path / "server-console.log", size=2000)
    (tmp_path / "server-console.log.1").write_bytes(b"one")
    (tmp_path / "server-console.log.2").write_bytes(b"two")

    assert logrotate.rotate(log, max_bytes=1000, keep=3) is True

    assert not log.exists()  # the caller opens a fresh one
    assert (tmp_path / "server-console.log.1").stat().st_size == 2000
    assert (tmp_path / "server-console.log.2").read_bytes() == b"one"
    assert (tmp_path / "server-console.log.3").read_bytes() == b"two"


def test_rotation_keeps_at_most_keep_copies(tmp_path):
    log = write(tmp_path / "a.log", size=2000)
    for n in (1, 2, 3):
        (tmp_path / f"a.log.{n}").write_bytes(b"old")

    logrotate.rotate(log, max_bytes=1000, keep=3)

    assert sorted(p.name for p in tmp_path.iterdir()) == [
        "a.log.1",
        "a.log.2",
        "a.log.3",
    ]


def test_a_missing_log_is_not_rotated(tmp_path):
    assert logrotate.rotate(tmp_path / "none.log", max_bytes=1) is False


def test_a_log_a_process_holds_open_is_skipped_not_raised(tmp_path, monkeypatch):
    log = write(tmp_path / "held.log", size=2000)

    def refuse(self, target):
        raise PermissionError("in use")

    monkeypatch.setattr(type(log), "replace", refuse)

    assert logrotate.rotate(log, max_bytes=1000) is False
    assert log.exists()


# ---- plan_runtime: stale logs --------------------------------------------------


def names(actions, root):
    return sorted(a.path.relative_to(root).as_posix() for a in actions)


def test_an_old_ad_hoc_runtime_log_goes_a_fresh_one_stays(tmp_path):
    runtime = tmp_path / "runtime"
    write(runtime / "q2.log", age_days=30)
    write(runtime / "server-console.log", age_days=1)
    write(runtime / "supervisor.json", age_days=90)  # not a log

    actions = prune.plan_runtime(tmp_path, now=NOW)

    assert names(actions, tmp_path) == ["runtime/q2.log"]
    assert {a.kind for a in actions} == {"delete"}


def test_rotated_copies_age_out_like_their_log(tmp_path):
    runtime = tmp_path / "runtime"
    write(runtime / "supervisor.log.2", age_days=40)
    write(runtime / "supervisor.log.1", age_days=2)

    assert names(prune.plan_runtime(tmp_path, now=NOW), tmp_path) == [
        "runtime/supervisor.log.2"
    ]


def test_instance_runtime_logs_are_swept_too(tmp_path):
    inst = tmp_path / "runtime/instances/arena"
    write(inst / "companion-host.log", age_days=20)
    write(inst / "companion-state.json", age_days=20)

    assert names(prune.plan_runtime(tmp_path, now=NOW), tmp_path) == [
        "runtime/instances/arena/companion-host.log"
    ]


def test_a_log_a_doc_names_stays(tmp_path):
    write(tmp_path / "runtime/java-migration-post.log", age_days=40)
    write(tmp_path / "runtime/other.log", age_days=40)
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs/X.md").write_text(
        "baseline in runtime/java-migration-post.log", encoding="utf-8"
    )

    assert names(prune.plan_runtime(tmp_path, now=NOW), tmp_path) == [
        "runtime/other.log"
    ]


def test_minecraft_server_logs_and_crash_reports_age_out(tmp_path):
    for server in ("runtime/server", "runtime/instances/play/server"):
        base = tmp_path / server
        write(base / "logs/2026-10-22-1.log.gz", age_days=60)
        write(base / "logs/2026-12-17-1.log.gz", age_days=1)
        write(base / "logs/latest.log", age_days=0)
        write(base / "crash-reports/crash-2026-11-21_14.47.50-server.txt", age_days=60)
        write(base / "debug/debug.log", age_days=45)
        write(base / "server.properties", age_days=300)  # config stays
        write(base / "world/region/r.0.0.mca", age_days=300)  # world data stays

    got = names(prune.plan_runtime(tmp_path, now=NOW), tmp_path)

    assert got == sorted(
        f"{server}/{name}"
        for server in ("runtime/server", "runtime/instances/play/server")
        for name in (
            "logs/2026-10-22-1.log.gz",
            "crash-reports/crash-2026-11-21_14.47.50-server.txt",
            "debug/debug.log",
        )
    )


def test_a_missing_runtime_folder_plans_nothing(tmp_path):
    assert prune.plan_runtime(tmp_path, now=NOW) == []


def test_sweep_applies_the_runtime_plan_and_counts_it(tmp_path):
    (tmp_path / "results").mkdir()
    old = write(tmp_path / "runtime/old.log", size=5000, age_days=30)
    keep = write(tmp_path / "runtime/new.log", age_days=0)

    dry = prune.sweep(tmp_path, run=False)
    assert old.exists() and dry["runtime_files"] == 1

    result = prune.sweep(tmp_path)

    assert not old.exists() and keep.exists()
    assert result["runtime_files"] == 1 and result["delete"] == 1


def test_a_held_runtime_log_is_counted_in_use_not_raised(tmp_path, monkeypatch):
    (tmp_path / "results").mkdir()
    held = write(tmp_path / "runtime/held.log", age_days=30)
    real_unlink = type(held).unlink

    def refuse(self, *args, **kwargs):
        if self.name == "held.log":
            raise PermissionError("in use")
        return real_unlink(self, *args, **kwargs)

    monkeypatch.setattr(type(held), "unlink", refuse)

    result = prune.sweep(tmp_path)

    assert result["in_use"] == 1 and held.exists()


# ---- the newest-N protection lapses ---------------------------------------------


def make_family(root, family, ids, age_days):
    for run in ids:
        write(
            root / "results" / family / run / "events.jsonl",
            size=1_100_000,
            age_days=age_days,
        )


IDS = [f"2026110{i}T000000000000Z" for i in range(1, 6)]


def test_the_newest_runs_of_a_dormant_family_lose_their_protection(tmp_path):
    make_family(tmp_path, "navigation", IDS, age_days=prune.STALE_DAYS + 1)

    prune.sweep(tmp_path)

    assert not list((tmp_path / "results").rglob("events.jsonl"))


def test_recent_newest_runs_stay_protected(tmp_path):
    make_family(tmp_path, "navigation", IDS, age_days=3)

    prune.sweep(tmp_path)

    assert len(list((tmp_path / "results").rglob("events.jsonl"))) == 3


def test_a_stale_newest_run_that_the_docs_cite_keeps_its_log_gzipped(tmp_path):
    make_family(tmp_path, "natural", IDS, age_days=prune.STALE_DAYS + 5)
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs/R.md").write_text(IDS[-1], encoding="utf-8")

    prune.sweep(tmp_path)

    natural = tmp_path / "results/natural"
    assert (natural / IDS[-1] / "events.jsonl.gz").exists()
    assert not (natural / IDS[-2] / "events.jsonl").exists()


def test_a_run_with_a_recent_file_inside_is_not_stale(tmp_path):
    make_family(tmp_path, "navigation", IDS, age_days=prune.STALE_DAYS + 1)
    write(tmp_path / "results/navigation" / IDS[-1] / "progress.json", age_days=0)

    prune.sweep(tmp_path)

    assert (tmp_path / "results/navigation" / IDS[-1] / "events.jsonl").exists()
    assert not (tmp_path / "results/navigation" / IDS[-2] / "events.jsonl").exists()
