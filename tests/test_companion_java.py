"""The companion's goto and follow run as Java jobs: one is started on the bot's body,
watched to its end and told on as progress, a result or a readable failure (fakes)."""

import pytest
from test_companion_session import (  # noqa: F401 - fixtures
    _progress,
    _row,
    _started,
    make,
)

from mclab import companion_java
from mclab import companion_session as cs
from mclab.companion_intents import Actor
from mclab.jobs_client import JobError
from mclab.progress_watch import BodyDied

API = Actor("api")


def _job(status="RUNNING", **state):
    return {"id": "j", "kind": "goto", "status": status, "state": state}


def _goto(target, radius=2):
    return {"target": target, "radius": radius, "when": "now"}


def _follow(player="Steve", distance=3):
    return {"player": player, "distance": distance, "when": "now"}


@pytest.fixture
def ready(make, monkeypatch):  # noqa: F811
    monkeypatch.setattr(companion_java, "LOOK_S", 0.0)

    def build(*jobs, **kw):
        session, bridge, places, *_ = _started(make, **kw)
        bridge.jobs = list(jobs)
        return session, bridge, places

    return build


def _starts(bridge):
    return [p for p in bridge.ops if p["op"] == "job_start"]


# --- run_job ------------------------------------------------------------------------


def test_a_job_is_started_on_the_bots_body_and_watched_until_it_ends(ready):
    _, bridge, _ = ready(_job(gap=9.0), _job(gap=4.0), _job("DONE", gap=1.0))
    looks, told, naps = [], [], []
    end = companion_java.run_job(
        bridge,
        "goto",
        {"radius": 2},
        look=lambda: looks.append(1),
        tell=lambda state: told.append(state["gap"]),
        sleep=naps.append,
    )
    (start,) = _starts(bridge)
    assert start["kind"] == "goto" and start["bodies"] == [bridge.body_id]
    assert start["radius"] == 2
    assert start["replace"] is True  # the newest order is the one that runs
    assert end["status"] == "DONE" and told == [9.0, 4.0, 1.0]
    assert naps == [companion_java.LOOK_S] * 2 and len(looks) == 3


def test_every_start_has_its_own_id(ready):
    _, bridge, _ = ready(_job("DONE"))
    for _ in range(2):
        companion_java.run_job(
            bridge, "goto", {}, look=lambda: None, tell=lambda s: None
        )
    first, second = _starts(bridge)
    assert first["job_id"] != second["job_id"]


def test_a_refused_start_is_raised(ready):
    _, bridge, _ = ready()
    bridge.refuse["job_start"] = "bad_request"
    with pytest.raises(JobError, match="bad_request"):
        companion_java.run_job(
            bridge, "goto", {}, look=lambda: None, tell=lambda s: None
        )


# --- goto ---------------------------------------------------------------------------


def test_goto_a_position(ready):
    session, bridge, _ = ready(
        _job(stage="walking", gap=12.4),
        _job(stage="walking", gap=12.4),
        _job("DONE", stage="arrived", gap=2.0),
    )
    session.body.pos = (10, 64, 11)
    calls, progress = _progress()
    result = session.run("goto", _goto({"pos": (10, 64, 10)}), API, progress)
    assert result == {"arrived": "10 64 10", "position": [10, 64, 11]}
    (start,) = _starts(bridge)
    assert start["target"] == {"pos": [10, 64, 10]} and start["radius"] == 2
    assert "hint" not in start
    # told once per change: an unchanged job ages, which is how a stall shows
    assert calls == [
        {"stage": "walking", "detail": "to 10 64 10, 12 blocks to go"},
        {"stage": "walking", "detail": "to 10 64 10, 2 blocks to go"},
    ]


def test_goto_before_the_first_step_names_only_the_place(ready):
    session, *_ = ready(_job(stage="walking"), _job("DONE"))
    calls, progress = _progress()
    session.run("goto", _goto({"pos": (10, 64, 10)}), API, progress)
    assert calls == [{"stage": "walking", "detail": "to 10 64 10"}]


def test_goto_a_failed_walk_says_where_it_stopped_and_why(ready):
    session, *_ = ready(_job("FAILED", reason="unreachable", gap=9.0))
    with pytest.raises(cs.JobFailed) as raised:
        session.run("goto", _goto({"pos": (10, 64, 10)}), API, _progress()[1])
    assert str(raised.value) == (
        "I could not get to 10 64 10; I stopped at 0 64 0 (unreachable)"
    )


def test_a_job_that_broke_says_its_error(ready):
    session, *_ = ready(_job("FAILED", error="NullPointerException"))
    with pytest.raises(cs.JobFailed, match=r"0 64 0 \(NullPointerException\)"):
        session.run("goto", _goto({"pos": (10, 64, 10)}), API, _progress()[1])


def test_goto_a_place_goes_to_its_position_under_its_name(ready):
    session, bridge, places = ready(_job("DONE"), _job("FAILED", reason="stuck"))
    places.add("camp", (7, 70, -9))
    result = session.run("goto", _goto({"place": "camp"}), API, _progress()[1])
    assert result["arrived"] == "camp"
    assert _starts(bridge)[0]["target"] == {"pos": [7, 70, -9]}
    with pytest.raises(cs.JobFailed, match="could not get to camp; I stopped at"):
        session.run("goto", _goto({"place": "camp"}), API, _progress()[1])


def test_goto_an_unknown_place_lists_the_known_ones(ready):
    session, bridge, places = ready()
    with pytest.raises(
        cs.JobFailed, match="I don't know a place called 'shop'; known: home"
    ):
        session.run("goto", _goto({"place": "shop"}), API, _progress()[1])
    places.remove("home")
    with pytest.raises(cs.JobFailed, match="known: none"):
        session.run("goto", _goto({"place": "shop"}), API, _progress()[1])
    assert _starts(bridge) == []


def test_goto_a_player_is_found_by_the_job(ready):
    session, bridge, _ = ready(_job("DONE"))
    result = session.run("goto", _goto({"player": "Steve"}), API, _progress()[1])
    assert result["arrived"] == "Steve"
    (start,) = _starts(bridge)
    assert start["target"] == {"player": "Steve"} and "hint" not in start


def test_the_asking_players_own_position_is_the_hint(ready):
    session, bridge, _ = ready(_job("DONE"))
    actor = Actor("chat", name="Steve", uuid="u", position=(20.5, 70, 3.5))
    session.run("goto", _goto({"player": "STEVE"}), actor, _progress()[1])
    session.run("goto", _goto({"player": "Alex"}), actor, _progress()[1])
    mine, other = _starts(bridge)
    assert mine["hint"] == [20, 70, 3] and "hint" not in other


def test_goto_a_player_remembers_where_they_were(ready):
    session, bridge, _ = ready(_job("DONE", goal=[30, 64, 0]))
    session.current_job = "job-1"
    for _ in range(2):
        session.run("goto", _goto({"player": "Steve"}), API, _progress()[1])
    first, rerun = _starts(bridge)
    assert "hint" not in first and rerun["hint"] == [30, 64, 0]


@pytest.mark.parametrize("intent", ["goto", "follow"])
def test_an_unseen_player_fails(ready, intent):
    session, *_ = ready(_job("FAILED", reason="not_seen"))
    args = _goto({"player": "Steve"}) if intent == "goto" else _follow()
    with pytest.raises(cs.JobFailed, match="^I can't see Steve$"):
        session.run(intent, args, API, _progress()[1])


@pytest.mark.parametrize("intent", ["goto", "follow"])
def test_a_player_who_left_the_dimension_is_named_with_where(ready, intent):
    session, *_ = ready(
        _job(
            "FAILED",
            reason="target_left_dimension",
            target_dimension="minecraft:the_nether",
        )
    )
    args = _goto({"player": "Steve"}) if intent == "goto" else _follow()
    with pytest.raises(cs.JobFailed, match="^Steve went to the nether; I am at 0 64 0"):
        session.run(intent, args, API, _progress()[1])


# --- follow -------------------------------------------------------------------------


def test_follow_tells_what_the_job_does_until_it_is_stopped(ready):
    session, bridge, _ = ready(
        _job(stage="following", detail="20 blocks from Steve", last_seen=[20, 64, 0]),
        _job(stage="waiting", detail="near Steve", last_seen=[2, 64, 0]),
        _job(stage="lost sight", detail="where Steve was", last_seen=[2, 64, 0]),
        _job(stage="following", detail="9 blocks from Steve", last_seen=[9, 64, 0]),
    )
    looks = [0]

    def hook():
        looks[0] += 1
        if looks[0] > 6:
            raise cs.JobCancelled("j")

    session.poll_hook = hook
    calls, progress = _progress()
    with pytest.raises(cs.JobCancelled):
        session.run("follow", _follow(), API, progress)
    (start,) = _starts(bridge)
    assert start["kind"] == "follow"
    assert start["player"] == "Steve" and start["distance"] == 3
    assert [c["stage"] for c in calls] == [
        "following",
        "waiting",
        "lost sight",
        "following",
    ]
    assert calls[0]["detail"] == "20 blocks from Steve"


def test_follow_that_breaks_says_so(ready):
    session, *_ = ready(_job("FAILED", error="boom"))
    with pytest.raises(cs.JobFailed, match="could not follow Steve; .* 0 64 0 .boom"):
        session.run("follow", _follow(), API, _progress()[1])


def test_a_rerun_after_a_defence_knows_where_the_player_was(ready):
    session, bridge, _ = ready(
        _job(stage="following", detail="", last_seen=[20, 64, 0]),
    )

    class Defend(BaseException):
        pass

    looks = [0]

    def hook():
        looks[0] += 1
        if looks[0] == 3:
            raise Defend

    session.poll_hook = hook
    session.current_job = "job-1"
    with pytest.raises(Defend):
        session.run("follow", _follow(), API, _progress()[1])
    bridge.jobs = [_job("FAILED", reason="not_seen")]
    actor = Actor("chat", name="Steve", uuid="u", position=(1.5, 64, 1.5))
    with pytest.raises(cs.JobFailed):  # the same job: where they were last seen
        session.run("follow", _follow(), actor, _progress()[1])
    session.current_job = "job-2"
    with pytest.raises(cs.JobFailed):  # another job: nothing remembered
        session.run("follow", _follow(), API, _progress()[1])
    _, rerun, other = _starts(bridge)
    assert rerun["hint"] == [20, 64, 0] and "hint" not in other


# --- while a job runs, stops and deaths ---------------------------------------------


def test_the_session_looks_after_itself_while_a_job_runs(ready):
    now = [0.0]
    session, bridge, _ = ready(_job(gap=3.0), _job("DONE"), clock=lambda: now[0])
    observed = session.body.observed
    now[0] = 20.0
    bridge.default = _row(pos=(9.5, 64, 4.5))
    session.run("goto", _goto({"pos": (9, 64, 4)}), API, _progress()[1])
    assert session.body.observed == observed + 1  # the world memory is fed
    assert session.last_good == (9, 64, 4)
    assert cs.read_state(session.state_file)["position"] == [9, 64, 4]
    assert bridge.trimmed
    assert ("wear",) not in session.body.log  # the body is the job's


@pytest.mark.parametrize("state", sorted(cs.GONE_STATES))
def test_a_body_gone_while_its_job_runs_is_a_death(ready, state):
    session, bridge, _ = ready(_job(gap=3.0))
    bridge.rows = [_row(), _row(state=state)]
    with pytest.raises(BodyDied, match=state):
        session.run("goto", _goto({"pos": (9, 64, 4)}), API, _progress()[1])


@pytest.mark.parametrize("intent", ["goto", "follow"])
def test_a_job_left_without_its_body_is_a_death(ready, intent):
    session, *_ = ready(_job("FAILED", reason="no_bodies"))
    args = _goto({"pos": (9, 64, 4)}) if intent == "goto" else _follow()
    with pytest.raises(BodyDied):
        session.run(intent, args, API, _progress()[1])


def test_a_job_somebody_else_stopped_is_cancelled(ready):
    """A player's /mcb stop ends it on the server."""
    session, *_ = ready(_job("CANCELLED", reason="player_stop"))
    with pytest.raises(cs.JobCancelled, match="player_stop"):
        session.run("follow", _follow(), API, _progress()[1])


def test_halt_ends_whatever_the_body_does_and_lets_go(ready):
    session, bridge, _ = ready()
    session.halt()
    stop = bridge.ops[-1]
    assert stop["op"] == "job_stop" and stop["body"] == bridge.body_id
    assert bridge.acks[-1] == ("release", "released")
