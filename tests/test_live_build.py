"""The driver of a live build: what it does about the bots a build lets go."""

import importlib.util
from pathlib import Path
from types import SimpleNamespace

import pytest

SCRIPTS = Path(__file__).parents[1] / "scripts"


def _driver(monkeypatch):
    monkeypatch.syspath_prepend(str(SCRIPTS))
    spec = importlib.util.spec_from_file_location(
        "live_build", SCRIPTS / "live-build.py"
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _bot(name):
    return SimpleNamespace(name=name, bridge=SimpleNamespace(body_id=f"body-{name}"))


def test_a_bot_the_build_let_go_joins_again_after_a_while(monkeypatch):
    live = _driver(monkeypatch)
    bots, away = [_bot("B0"), _bot("B1")], {}
    snap = {"status": "RUNNING", "bodies": ["body-B0"]}
    assert live.join_again(bots, snap, away, 1000) == []
    assert live.join_again(bots, snap, away, 1000 + live.AGAIN_S - 1) == []
    assert live.join_again(bots, snap, away, 1000 + live.AGAIN_S) == [bots[1]]
    assert live.join_again(bots, snap, away, 1001 + live.AGAIN_S) == [], "once"
    both = {"status": "RUNNING", "bodies": ["body-B0", "body-B1"]}
    assert live.join_again(bots, both, away, 5000) == []
    assert live.join_again(bots, snap, away, 5001) == [], "counted anew"


def test_nobody_joins_a_build_that_is_over(monkeypatch):
    live = _driver(monkeypatch)
    away = {"B0": 0.0}
    over = {"status": "FAILED", "bodies": []}
    assert live.join_again([_bot("B0")], over, away, 9000) == []


def test_a_server_that_misses_an_answer_is_asked_again(monkeypatch):
    """One long tick made the base's driver bring its bots in anew, and end over it."""
    live = _driver(monkeypatch)
    answers = [TimeoutError("late"), {"status": "DONE", "state": {}, "bodies": []}]

    def snapshot():
        answer = answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer

    build = SimpleNamespace(
        args=SimpleNamespace(stop_at=None, kill_at=None, survival=False),
        bots=[],
        snapshot=snapshot,
        hand_out=lambda: None,
        back=lambda: (_ for _ in ()).throw(AssertionError("it was not gone")),
    )
    monkeypatch.setattr(live.server, "status", lambda: {"state": "running"})
    monkeypatch.setattr(live.time, "sleep", lambda s: None)
    assert live.drive(build, {}, lambda *a: None)["status"] == "DONE"


def test_a_server_slow_to_come_back_is_asked_again(monkeypatch):
    live = _driver(monkeypatch)
    answers = [ConnectionResetError("reset"), {"status": "RUNNING"}]

    def back():
        answer = answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer

    monkeypatch.setattr(live, "start_server", lambda: None)
    monkeypatch.setattr(live.time, "sleep", lambda s: None)
    build = SimpleNamespace(bots=[], back=back)
    assert live.come_back(build)["status"] == "RUNNING"


def test_a_bot_that_is_back_already_is_not_sent_in_twice(monkeypatch):
    """A slow server: the snapshot lacked a bot that had joined (January 1)."""
    live = _driver(monkeypatch)
    snap = {"status": "RUNNING", "bodies": ["b0"], "state": {}}
    bots = [
        SimpleNamespace(
            name=n,
            bridge=SimpleNamespace(body_id=n),
            drop=lambda: None,
            enter=lambda first: None,
            beat=lambda: None,
        )
        for n in ("b0", "b1")
    ]
    asked = []

    def join(bridge, job, body):
        asked.append(body)
        raise live.jobs_client.JobError("job_join", reason)

    monkeypatch.setattr(live.jobs_client, "join_job", join)
    monkeypatch.setattr(live, "wait", lambda what, test, timeout: snap)
    build = SimpleNamespace(bots=bots, job="j", snapshot=lambda: snap)
    reason = "body_in_job"
    assert live.Build.back(build)["status"] == "RUNNING"
    assert asked == ["b1"]
    reason = "unknown_job"
    with pytest.raises(live.jobs_client.JobError):
        live.Build.back(build)


def test_a_bot_that_dies_as_it_logs_in_logs_in_again(monkeypatch):
    """It was falling when the server went down, and died each time it came back there,
    so it starts from the ground in the end (live tower, January 1)."""
    live = _driver(monkeypatch)
    snap = {"status": "RUNNING", "bodies": ["b0"], "state": {}}
    entries = []

    def enter(first):
        entries.append(first)
        if len(entries) <= 3:
            raise TimeoutError("not ready")

    bot = SimpleNamespace(
        name="b0",
        bridge=SimpleNamespace(body_id="b0"),
        drop=lambda: None,
        enter=enter,
        beat=lambda: None,
    )
    build = live.Build.__new__(live.Build)
    build.bots, build.job = [bot], "live-1"
    monkeypatch.setattr(build, "snapshot", lambda: snap, raising=False)
    assert build.back()["status"] == "RUNNING"
    assert entries == [False, False, True, True]


def test_who_has_no_tool_or_no_food_left_is_given_some(monkeypatch):
    """15 of 20 bots had no pickaxe left, and stone dug by hand drops nothing."""
    live = _driver(monkeypatch)

    def bot(name, *items):
        state = {"body": {"inventory": [{"item": i, "count": 1} for i in items]}}
        return SimpleNamespace(name=name, bridge=SimpleNamespace(state=lambda: state))

    bots = [
        bot("B0", "minecraft:iron_axe", "minecraft:diamond_shovel", "minecraft:bread"),
        bot("B1", "minecraft:iron_axe", "minecraft:stone_pickaxe"),
        bot(
            "B2",
            "minecraft:iron_axe",
            "minecraft:diamond_shovel",
            "minecraft:iron_pickaxe",
            "minecraft:cooked_beef",
        ),
    ]
    said = []
    live.replenish(bots, said.append)
    assert [s.split("[")[0] for s in said] == [
        "give B0 minecraft:diamond_pickaxe",
        "give B1 minecraft:diamond_shovel",
        "give B1 minecraft:cooked_beef 64",
    ]
