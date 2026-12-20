import sqlite3

import pytest

from mclab.recorder import EpisodeRecorder, exclusive_run


def test_recorder_commits_attempt_before_events_and_never_rewrites_terminal(tmp_path):
    recorder = EpisodeRecorder(tmp_path / "episodes.sqlite3")
    try:
        recorder.begin_run("run", {"sensor_profile": "test"})
        recorder.begin("run", 1, "episode", "body", "events.jsonl")
        assert recorder.db.execute("SELECT status FROM episodes").fetchone() == (
            "pending",
        )
        recorder.append("run", 1, "episode", "request", 10, {"op": "goto"})
        recorder.finish("episode", "failed", "timeout", {"tick": 600})
        with pytest.raises(ValueError, match="already finalized"):
            recorder.finish("episode", "success", "collected", {})
        assert recorder.db.execute("SELECT status,reason FROM episodes").fetchone() == (
            "failed",
            "timeout",
        )
    finally:
        recorder.close()


def test_interrupted_attempt_is_preserved_as_interrupted_not_reused(tmp_path):
    path = tmp_path / "episodes.sqlite3"
    recorder = EpisodeRecorder(path)
    recorder.begin_run("run", {})
    recorder.begin("run", 1, "episode", "body", "events.jsonl")
    recorder.close()
    recorder = EpisodeRecorder(path)
    try:
        assert recorder.recover_interrupted() == 1
        assert recorder.recover_interrupted() == 0
        assert recorder.db.execute("SELECT status FROM episodes").fetchone() == (
            "interrupted",
        )
    finally:
        recorder.close()


def test_future_schema_rejected(tmp_path):
    path = tmp_path / "episodes.sqlite3"
    with sqlite3.connect(path) as db:
        db.execute("PRAGMA user_version=99")
    with pytest.raises(ValueError, match="Unsupported"):
        EpisodeRecorder(path)


def test_active_runner_lock_cannot_be_stolen_and_releases_on_exit(tmp_path):
    path = tmp_path / "runner.lock"
    with exclusive_run(path):
        with pytest.raises(RuntimeError, match="runner is active"):
            with exclusive_run(path):
                pytest.fail("Concurrent runner admitted")
    with exclusive_run(path):
        pass
