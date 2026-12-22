"""Launches that start in the same clock tick (two servers at once) get own folders."""

from datetime import UTC, datetime

from mclab import run_launch


class FrozenClock:
    @staticmethod
    def now(tz=None):
        return datetime(2026, 12, 22, 4, 50, 2, 297806, tzinfo=UTC)


def test_same_tick_gets_distinct_folders_that_still_parse(tmp_path, monkeypatch):
    monkeypatch.setattr(run_launch, "datetime", FrozenClock)
    first = run_launch.new_run_folder(tmp_path)
    second = run_launch.new_run_folder(tmp_path)
    third = run_launch.new_run_folder(tmp_path)

    assert len({first, second, third}) == 3
    assert first.name == "20261222T045002297806Z"
    for folder in (first, second, third):
        assert folder.is_dir()
        parsed = datetime.strptime(folder.name, "%Y%m%dT%H%M%S%fZ")
        assert parsed.year == 2026


def test_launch_record_uses_it(tmp_path, monkeypatch):
    monkeypatch.setattr(run_launch, "datetime", FrozenClock)
    monkeypatch.setattr(run_launch, "LAUNCHES", tmp_path)
    (tmp_path / "20261222T045002297806Z").mkdir()
    with run_launch.launch_record({"x": 1}) as state:
        assert state["folder"].parent == tmp_path
        assert state["folder"].name != "20261222T045002297806Z"
