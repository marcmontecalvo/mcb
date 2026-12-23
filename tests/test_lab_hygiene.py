"""Launch records stay out of the real
results/ under pytest, and an ending arena session runs the automatic prune."""

from mclab import recorder, run_launch


def test_launch_records_under_pytest_land_in_the_test_folder(tmp_path):
    assert tmp_path in run_launch.LAUNCHES.parents
    with run_launch.launch_record({"run": {"test": "x"}}) as state:
        pass
    assert run_launch.LAUNCHES in state["folder"].parents


def test_an_ending_arena_session_runs_the_automatic_prune(monkeypatch):
    from mclab import prune

    calls = []
    monkeypatch.delenv("PYTEST_CURRENT_TEST")
    monkeypatch.delenv("MCLAB_NO_PRUNE", raising=False)
    monkeypatch.setattr(prune, "auto", lambda: calls.append(1) or {"ok": 1})
    with recorder.exclusive_arena():
        pass
    assert calls == [1]
