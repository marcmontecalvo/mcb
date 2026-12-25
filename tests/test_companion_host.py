"""Companion host: jobs, authority, stop, death and events (the mod's queue faked).

The host sends jobs to the mod and reads what the mod did with them; nothing here
queues or cancels by itself. ``fake_mod_session.FakeSession`` plays the mod's
``JobQueue``: a test ends a job, tells its progress or kills the body, and the host's
records follow.
"""

import threading
import time

import pytest
from fake_mod_session import Clock, FakeSession, wait_until

from mclab import companion_host, companion_intents
from mclab.companion_body import BodyDied
from mclab.companion_host import Host
from mclab.companion_intents import Actor
from mclab.companion_jobs import JobFailed
from mclab.companion_protocol import TERMINAL_STATES

OPERATOR = Actor("mcp")
PLAYER = Actor("chat", name="Steve", uuid="u-1", position=(4.5, 64.0, 2.5))
_until = until = wait_until


@pytest.fixture
def made():
    return []


def made_factory(made):
    def factory():
        session = FakeSession()
        made.append(session)
        return session

    return factory


@pytest.fixture
def host(made, monkeypatch):
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    value = Host(
        made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02)
    )
    value.start()
    assert value.wait_ready(5)
    yield value
    value.shutdown(timeout=5)


def submit(host, intent="goto", key=None, actor=OPERATOR, **args):
    if intent == "goto" and not args:
        args = {"x": 1, "y": 64, "z": 1}
    reply = host.call(intent, args, actor, key=key)
    assert reply["ok"], reply
    return reply["result"]["job"]


def wait_state(host, job_id, state, timeout=5):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        job = host.call("job_status", {"job_id": job_id}, OPERATOR)["result"]["job"]
        if job["state"] == state:
            return job
        time.sleep(0.005)
    raise AssertionError(f"{job_id} never reached {state}: {job}")


def types(host):
    return [e["type"] for e in host.events()["events"]]


def _states(host):
    return [
        e["data"]["state"] for e in host.events()["events"] if e["type"] == "session"
    ]


def _steps(host):
    return [e["data"] for e in host.events()["events"] if e["type"] == "job_step"]


RESPAWNED = {
    "type": "body_respawned",
    "position": [0, 64, 0],
    "death": [9, 64, 9],
    "text": "I died at 9 64 9; I am back.",
}


# --- lifecycle: the host sends, the mod runs and ends ---------------------------------


def test_a_job_runs_to_success_with_its_progress_and_events(host, made):
    made[0].outcomes["goto"] = lambda snapshot: {"arrived": "1 64 1"}
    job = submit(host)
    assert job["id"].startswith("j-") and len(job["id"]) == 10
    assert job["state"] in ("queued", "running")
    mod = made[0].running()
    assert mod.java_id.startswith("goto-") and mod.when == "now"
    assert mod.args["target"] == {"pos": (1, 64, 1)}
    told = {"stage": "walking", "done": 1, "total": 2, "detail": "leg 1"}
    made[0].end(mod, "DONE", tell=told)
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "succeeded" and done["result"] == {"arrived": "1 64 1"}
    assert done["progress"] == told
    assert done["actor"] == {
        "source": "mcp",
        "name": None,
        "uuid": None,
        "position": None,
    }
    assert done["args"]["target"] == {"pos": (1, 64, 1)}
    assert done["started_at"] is not None and done["finished_at"] >= done["started_at"]
    order = [k for k in types(host) if k.startswith("job_")]
    assert order == ["job_queued", "job_started", "job_progress", "job_finished"]
    assert made[0].progress_records  # progress.json is written by the session


def test_a_job_step_is_an_event_of_its_own_never_throttled(host, made):
    """A job's body steps (an attack's fights) each land as a job_step event, however
    close together: a raid's analysis reads which weapon met which mob, what hurt.
    The mod sends them as its own job_step events on the bridge."""
    job = submit(host)
    mod = made[0].running()
    first = {"weapon": "minecraft:iron_sword", "hurt_by": {"pillager": 4.0}}
    second = {"weapon": "minecraft:bow"}
    made[0].tell(mod, stage="attacking", detail="pillager")
    made[0].step(mod, first)
    made[0].step(mod, second)
    assert wait_until(lambda: len(_steps(host)) == 2)
    made[0].end(mod)
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "succeeded"
    assert done["progress"]["stage"] == "attacking"  # a step is not progress
    assert _steps(host) == [
        {"id": job["id"], "intent": "goto", "step": first},
        {"id": job["id"], "intent": "goto", "step": second},
    ]


def test_a_step_is_relayed_once_and_survives_the_bridge_trimming(host, made):
    job = submit(host)
    mod = made[0].running()
    made[0].step(mod, {"n": 1})
    assert wait_until(lambda: len(_steps(host)) == 1)
    made[0].bridge.trim(0)  # the bridge dropped everything it held
    made[0].step(mod, {"n": 2})
    assert wait_until(lambda: len(_steps(host)) == 2)
    time.sleep(0.1)
    assert [s["step"] for s in _steps(host)] == [{"n": 1}, {"n": 2}]
    assert {s["id"] for s in _steps(host)} == {job["id"]}


def test_another_bodys_job_steps_are_not_relayed(host, made):
    """Job events are shared: every body's bridge sees every job's steps."""
    submit(host)
    mod = made[0].running()
    made[0].step(mod, {"whose": "mcbot2"}, java_id="attack-0123456789ab")
    made[0].step(mod, {"whose": "mine"})
    assert wait_until(lambda: len(_steps(host)) == 1)
    time.sleep(0.1)
    assert [s["step"] for s in _steps(host)] == [{"whose": "mine"}]


def test_the_step_of_a_jobs_last_tick_lands_before_it_finishes(host, made):
    """The killing blow is the attack's last step: the mod sends it in the tick the
    job ends, after the poll's drain. The host reads the events once more before it
    ends the record, so the step is relayed, and ahead of job_finished."""
    job = submit(host)
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    blow = {"action": "fight", "ok": False, "killed_by": "MCBot2"}
    made[0].end(mod, "DONE", last_step=blow)
    assert host.wait_job(job["id"], 5)["state"] == "succeeded"
    kinds = [e["type"] for e in host.events()["events"]]
    assert _steps(host) == [{"id": job["id"], "intent": "goto", "step": blow}]
    assert kinds.index("job_step") < kinds.index("job_finished")


def test_the_step_relay_starts_over_for_a_new_session(made):
    value = Host(
        made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02)
    )
    value.start()
    try:
        assert value.wait_ready(5)
        submit(value)
        made[0].step(made[0].running(), {"n": 1})
        assert _until(lambda: len(_steps(value)) == 1)
        made[0].health_value = "lost"
        made[0].idle_error = ConnectionError("server went away")
        assert _until(lambda: len(made) == 2)
        assert value.wait_ready(5)
        submit(value)
        made[1].step(made[1].running(), {"n": 2})  # sequence 1 again
        assert _until(lambda: len(_steps(value)) == 2)
    finally:
        value.shutdown(timeout=5)


def test_now_cancels_the_running_job_and_drops_the_queue(host, made):
    first = submit(host)
    made[0].running()
    queued = submit(host, when="next", x=2, y=64, z=2)
    assert wait_until(lambda: len(made[0].jobs) == 2)
    replacing = submit(host, x=3, y=64, z=3)
    assert host.wait_job(first["id"], 5)["state"] == "cancelled"
    assert host.wait_job(queued["id"], 5)["state"] == "cancelled"
    made[0].running(2)
    wait_state(host, replacing["id"], "running")
    # the mod ended the old ones when the replacing job arrived (``replace``)
    assert [j.status for j in made[0].jobs] == ["CANCELLED", "CANCELLED", "RUNNING"]
    assert [j.when for j in made[0].jobs] == ["now", "next", "now"]
    assert [j.args["target"]["pos"] for j in made[0].jobs] == [
        (1, 64, 1),
        (2, 64, 2),
        (3, 64, 3),
    ]


def test_next_appends_after_the_running_job(host, made):
    first = submit(host)
    wait_state(host, first["id"], "running")
    second = submit(host, when="next", x=2, y=64, z=2)
    queued = made[0].job(1)
    assert queued.status == "QUEUED" and queued.when == "next"
    assert (
        host.call("job_status", {"job_id": second["id"]}, OPERATOR)["result"]["job"][
            "state"
        ]
        == "queued"
    )
    status = host.call("status", {}, OPERATOR)["result"]
    assert status["job"]["id"] == first["id"]
    assert [j["id"] for j in status["queue"]] == [second["id"]]
    made[0].end(made[0].job(0))
    assert host.wait_job(first["id"], 5)["state"] == "succeeded"
    made[0].end(made[0].running(1))  # the mod started it when the first one ended
    assert host.wait_job(second["id"], 5)["state"] == "succeeded"


def test_the_same_key_returns_the_same_job(host, made):
    made[0].auto_end = True
    first = submit(host, key="k-1")
    again = submit(host, key="k-1", x=9, y=64, z=9)
    assert again["id"] == first["id"]
    host.wait_job(first["id"], 5)
    assert len(made[0].jobs) == 1


def test_jobs_wait_while_the_body_is_gone_and_go_when_it_is_back(host, made):
    session = made[0]
    session.body_state = "dead"
    assert wait_until(lambda: host.status()["session"] == "died")
    job = submit(host)
    time.sleep(0.1)  # a few ticks: the mod is never given a job for a dead body
    assert session.jobs == [] and wait_state(host, job["id"], "queued")
    session.body_state = "ready"
    session.notices.append(dict(RESPAWNED))  # the mod's keeper brought it back
    session.running()
    assert wait_until(lambda: "chat_out" in types(host))
    assert _states(host)[-2:] == ["died", "ready"]


# --- stop -----------------------------------------------------------------------------


def test_stop_with_nothing_running_is_safe(host, made):
    reply = host.call("stop", {}, OPERATOR)
    assert reply == {"ok": True, "result": {"stopped": None, "cancelled": []}}
    assert made[0].halts == 0  # nothing to stop: the mod is not asked


def test_stop_tells_the_mod_and_the_worker_goes_on(host, made):
    job = submit(host, "follow", player="Steve")
    wait_state(host, job["id"], "running")
    reply = host.call("stop", {}, OPERATOR)
    assert reply["ok"] and reply["result"]["stopped"] == job["id"]
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "cancelled" and done["error"] == "stopped"
    assert made[0].halts == 1 and made[0].closed is None  # the session stays
    assert made[0].jobs[0].status == "CANCELLED"
    assert made[0].job_levels[-1] == "restore"
    made[0].auto_end = True
    after = submit(host)  # a stop never reaches the next job
    assert host.wait_job(after["id"], 5)["state"] == "succeeded"


def test_stop_also_drops_the_queued_jobs(host, made):
    first = submit(host)
    wait_state(host, first["id"], "running")
    second = submit(host, when="next", x=2, y=64, z=2)
    assert wait_until(lambda: len(made[0].jobs) == 2)
    reply = host.call("stop", {}, OPERATOR)
    assert reply["result"] == {"stopped": first["id"], "cancelled": [second["id"]]}
    assert [j.status for j in made[0].jobs] == ["CANCELLED", "CANCELLED"]
    assert host.wait_job(second["id"], 5)["state"] == "cancelled"


def test_a_stop_the_body_cannot_hear_leaves_the_jobs_and_says_so(host, made):
    job = submit(host)
    wait_state(host, job["id"], "running")
    made[0].halt_error = ConnectionError("bridge gone")
    reply = host.call("stop", {}, OPERATOR)
    assert reply["ok"] is False and "Could not stop: bridge gone" in reply["error"]
    assert wait_state(host, job["id"], "running")


def test_a_job_stopped_in_the_mod_is_cancelled_here(host, made):
    # a player's /mcb stop reaches the mod without the host
    job = submit(host)
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    made[0].end(mod, "CANCELLED")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "cancelled" and done["error"] == "stopped"
    assert made[0].halts == 0 and made[0].job_levels[-1] == "restore"
    assert done["result"] is None  # its kind does not say what it had done


def _shooting(host, made):
    """An attack that has shot 13 arrows so far: (the host's job, the mod's)."""
    assert wait_until(lambda: made)
    made[0].spent["attack"] = lambda state: {"shots": state["shots"]}
    job = submit(host, "attack", mob="ender_dragon")
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    mod.state = {"stage": "fight", "shots": 13}
    return job, mod


def test_a_stopped_attack_keeps_what_it_had_done(host, made):
    job, _ = _shooting(host, made)
    assert host.call("stop", {}, OPERATOR)["ok"]
    done = host.wait_job(job["id"], 5)
    assert (done["state"], done["error"]) == ("cancelled", "stopped")
    assert done["result"] == {"shots": 13}


def test_an_attack_stopped_in_the_mod_keeps_what_it_had_done(host, made):
    job, mod = _shooting(host, made)
    made[0].end(mod, "CANCELLED")
    done = host.wait_job(job["id"], 5)
    assert (done["state"], done["error"]) == ("cancelled", "stopped")
    assert done["result"] == {"shots": 13}


def test_a_stop_stands_when_the_counts_cannot_be_read(host, made):
    job, _ = _shooting(host, made)
    halt = made[0].halt

    def halt_then_lose_the_mod():
        halt()
        made[0].snapshot_error = ConnectionError("bridge gone")

    made[0].halt = halt_then_lose_the_mod
    assert host.call("stop", {}, OPERATOR)["ok"]
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "cancelled" and done["result"] is None


# --- jobs the mod starts itself: an arena series sends its bots in ----------------


def _job(host):
    return host.call("status", {}, OPERATOR)["result"]["job"]


def test_a_job_the_mod_starts_is_the_hosts_job_too(host, made):
    mod = made[0].begin("attack-series-1")
    assert wait_until(lambda: _job(host) is not None)
    job = _job(host)
    assert (job["intent"], job["state"], job["args"]) == ("attack", "running", {})
    assert job["actor"]["source"] == "api"
    mod.state.update(stage="fighting", detail="a ravager", waves=3, waves_cleared=1)
    assert wait_until(lambda: _job(host)["progress"]["stage"] == "fighting")
    progress = _job(host)["progress"]
    assert (progress["done"], progress["total"]) == (1, 3)
    made[0].step(mod, {"action": "fight"})
    made[0].end(mod, "DONE")
    assert host.wait_job(job["id"], 5)["state"] == "succeeded"
    assert _steps(host) == [
        {"id": job["id"], "intent": "attack", "step": {"action": "fight"}}
    ]
    order = [t for t in types(host) if t in ("job_queued", "job_started")]
    assert order == ["job_queued", "job_started"]


def test_the_job_it_replaced_ends_before_it_is_taken_up(host, made):
    mine = submit(host, "gather", item="minecraft:dirt", count=1)
    made[0].running()
    made[0].begin("attack-series-1")
    assert host.wait_job(mine["id"], 5)["state"] == "cancelled"
    assert wait_until(lambda: (_job(host) or {}).get("intent") == "attack")


def test_a_stop_ends_the_mods_own_job(host, made):
    mod = made[0].begin("attack-series-1")
    assert wait_until(lambda: _job(host) is not None)
    job = _job(host)
    assert host.call("stop", {}, OPERATOR)["result"]["stopped"] == job["id"]
    assert mod.status == "CANCELLED"
    assert host.wait_job(job["id"], 5)["state"] == "cancelled"
    time.sleep(0.05)
    assert _job(host) is None  # not taken up again


def test_a_job_of_the_hosts_it_gave_up_is_not_taken_up_as_the_mods(host, made):
    """A new order cancels the record of the job before it at once; the mod may still
    run that one when its join is read."""
    submit(host)
    old = made[0].running()
    with made[0].lock:
        made[0].refuse["gather"] = JobFailed("no")
        made[0].halt_error = RuntimeError("deaf")
        submit(host, "gather", item="minecraft:dirt", count=1)
    assert wait_until(lambda: made[0].halts)
    made[0]._bridge_event("job_joined", {"job_id": old.java_id, "body": "mcbot"})
    time.sleep(0.1)
    assert old.status == "RUNNING" and _job(host) is None


def test_other_bodies_jobs_and_ended_ones_are_not_taken_up(host, made):
    submit(host)  # the host's own job joins too: one record
    own = made[0].running()
    made[0]._bridge_event("job_joined", {"job_id": own.java_id, "body": "mcbot"})
    made[0].begin("attack-series-2", body="mcbot2")
    made[0].end(own)
    with made[0].lock:  # begun and over between two polls
        made[0].end(made[0].begin("attack-series-1"))
    time.sleep(0.1)
    assert _job(host) is None
    assert types(host).count("job_started") == 1


def test_a_job_takes_its_log_level_for_its_run_only(host, made):
    job = submit(host, log="lab", x=1, y=64, z=1)
    mod = made[0].running()
    assert wait_until(lambda: made[0].job_levels == ["lab"])
    made[0].end(mod)
    host.wait_job(job["id"], 5)
    assert made[0].job_levels == ["lab", "restore"]


# --- defence -------------------------------------------------------------------------


def _guard_events(host):
    return [
        e for e in host.events()["events"] if e["type"].startswith("defense")
    ]  # fmt: skip


def test_a_defence_during_a_job_is_tagged_with_it_and_shown_as_its_stage(host, made):
    session = made[0]
    job = submit(host)
    mod = session.running()

    def progress():
        reply = host.call("job_status", {"job_id": job["id"]}, OPERATOR)
        return reply["result"]["job"]["progress"]

    wait_state(host, job["id"], "running")
    session.tell(mod, stage="walking", detail="to 1 64 1")
    assert _until(lambda: progress()["stage"] == "walking")
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    assert _until(lambda: len(_guard_events(host)) == 1)
    assert _guard_events(host)[0]["data"]["job"] == job["id"]
    assert progress()["stage"] == "defending"
    assert progress()["detail"] == "fighting the zombie"
    session.guard_event("defense_end", end="clear", steps=1)
    # the job tells the same as before the fight, and that is shown again
    assert _until(lambda: progress()["stage"] == "walking")
    session.end(mod)
    assert host.wait_job(job["id"], 5)["state"] == "succeeded"


def test_a_night_in_bed_is_told_and_a_stop_gets_it_up(host, made):
    session = made[0]
    assert host.status()["sleeping"] is False
    session.guard_event("sleep", at=[1, 64, 1], carried=False)
    assert _until(lambda: host.status()["sleeping"])
    assert host.status()["explanation"] == "Sleeping in a bed until morning."
    assert [e["type"] for e in host.events()["events"]].count("sleep") == 1
    host.call("stop", {}, OPERATOR)
    assert len(session.defense_stops) == 1
    session.guard_event("sleep_end", end="stopped", carried=False)
    assert _until(lambda: not host.status()["sleeping"])


def test_a_chore_it_does_unasked_is_told_and_a_stop_ends_it(host, made, monkeypatch):
    session = made[0]
    said = []
    monkeypatch.setattr(host, "_say", lambda text, _to: said.append(text))
    farm = {"do": "empty", "device": "kelp_farm", "title": "Kelp farm"}
    session.guard_event("chore", **farm)
    assert _until(lambda: "Kelp farm" in host.status()["explanation"])
    session.guard_event("chore_end", end="done", outcome="", **farm)
    assert _until(lambda: "Idle" in host.status()["explanation"])
    assert said == []  # it only had a look
    session.guard_event("chore", **farm)
    assert _until(lambda: "Kelp farm" in host.status()["explanation"])
    host.call("stop", {}, OPERATOR)
    assert len(session.defense_stops) == 1
    session.guard_event("chore_end", end="done", outcome="took out 9 kelp", **farm)
    assert _until(lambda: said == ["Kelp farm: took out 9 kelp."])


def test_a_job_is_shown_as_sleeping_and_then_as_itself(host, made):
    session = made[0]
    job = submit(host)
    mod = session.running()
    wait_state(host, job["id"], "running")
    session.tell(mod, stage="walking", detail="to 1 64 1")

    def stage():
        return host.status()["job"]["progress"]["stage"]

    assert _until(lambda: stage() == "walking")
    session.guard_event("sleep", at=[1, 64, 1], carried=False)
    assert _until(lambda: stage() == "sleeping")
    assert "goto paused" in host.status()["explanation"]
    session.guard_event("sleep_end", end="morning", carried=False)
    assert _until(lambda: stage() == "walking")


def test_the_relay_starts_over_for_a_new_session(made):
    value = Host(
        made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02)
    )
    value.start()
    try:
        assert value.wait_ready(5)
        first = made[0]
        first.guard_event("defense_end", end="clear", steps=0)
        assert _until(lambda: len(_guard_events(value)) == 1)
        first.health_value = "lost"
        first.idle_error = ConnectionError("server went away")
        assert _until(lambda: len(made) == 2)
        assert value.wait_ready(5)
        made[1].guard_event("defense_end", end="clear", steps=0)  # sequence 1 again
        assert _until(lambda: len(_guard_events(value)) == 2)
    finally:
        value.shutdown(timeout=5)


def test_a_stop_with_no_defence_under_way_sends_nothing(host, made):
    session = made[0]
    job = submit(host)
    wait_state(host, job["id"], "running")
    host.call("stop", {}, OPERATOR)  # stops the job, not a fight
    assert host.wait_job(job["id"], 5)["state"] == "cancelled"
    assert session.defense_stops == []
    assert host.status()["defense"] == {"active": None, "resting": 0.0}


def test_a_stop_of_a_job_during_a_defence_stops_both(host, made):
    session = made[0]
    job = submit(host)
    wait_state(host, job["id"], "running")
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    assert _until(lambda: host.status()["defense"]["active"] is not None)
    host.call("stop", {}, OPERATOR)
    assert host.wait_job(job["id"], 5)["state"] == "cancelled"
    assert session.defense_stops == ["companion-worker"]


def test_guard_events_before_a_death_are_relayed_ahead_of_it(host, made):
    session = made[0]
    job = submit(host)
    mod = session.running()
    wait_state(host, job["id"], "running")
    session.outcomes["goto"] = lambda snapshot: (_ for _ in ()).throw(BodyDied("dead"))
    session.guard_event(
        "defense_step",
        action="fight",
        ok=False,
        reason="died",
        killed_by="minecraft:zombie",
        hurt_by={"minecraft:zombie": 20.0},
        health=0.0,
    )
    session.guard_event("defense_end", end="died", steps=1)
    session.body_state = "dead"
    session.end(mod, "FAILED", reason="no_bodies")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and done["error"] == "died"
    events = host.events()["events"]
    kinds = [e["type"] for e in events]
    step_idx, end_idx = kinds.index("defense_step"), kinds.index("defense_end")
    died_idx = next(
        i
        for i, e in enumerate(events)
        if e["type"] == "session" and e["data"].get("state") == "died"
    )
    assert step_idx < end_idx < died_idx
    assert events[step_idx]["data"]["killed_by"] == "minecraft:zombie"
    assert events[step_idx]["data"]["job"] == job["id"]


# --- failures, death and lost sessions ----------------------------------------------


def test_a_job_failure_keeps_its_message(host, made):
    def fail(snapshot):
        raise JobFailed("I can't see Alex")

    made[0].outcomes["goto"] = fail
    job = submit(host, player="Alex")
    made[0].end(made[0].running(), "FAILED", reason="no_player")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and done["error"] == "I can't see Alex"


def test_the_worker_survives_a_job_exception(host, made):
    def boom(snapshot):
        raise RuntimeError("planner exploded")

    made[0].outcomes["gather"] = boom
    job = submit(host, "gather", item="oak_log", count=4)
    made[0].end(made[0].running())
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and "planner exploded" in done["error"]
    status = host.call("status", {}, OPERATOR)["result"]
    assert "planner exploded" in status["last_failure"]
    made[0].auto_end = True
    assert host.wait_job(submit(host)["id"], 5)["state"] == "succeeded"


def test_an_end_the_spec_found_no_fault_in_still_fails_the_job(host, made):
    job = submit(host)
    made[0].end(made[0].running(), "FAILED")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and done["error"] == "failed"


def test_the_mod_losing_a_job_fails_it(host, made):
    job = submit(host)
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    made[0].lost.add(mod.java_id)
    done = host.wait_job(job["id"], 5)
    assert (
        done["state"] == "failed" and done["error"] == "the mod lost track of the job"
    )


def test_a_job_the_mod_refuses_fails_with_its_reason(host, made):
    made[0].refuse["goto"] = JobFailed("the goto was refused: unknown_item")
    done = host.wait_job(submit(host)["id"], 5)
    assert done["state"] == "failed"
    assert done["error"] == "the goto was refused: unknown_item"
    assert made[0].halts == 1  # its replace never arrived: the body stands still
    queued = host.wait_job(submit(host, when="next", x=2, y=64, z=2)["id"], 5)
    assert queued["state"] == "failed" and made[0].halts == 1  # nothing to undo
    made[0].refuse.clear()
    made[0].auto_end = True
    assert host.wait_job(submit(host)["id"], 5)["state"] == "succeeded"


def test_an_unexpected_send_error_fails_the_job_by_type(host, made):
    made[0].refuse["goto"] = RuntimeError("boom")
    done = host.wait_job(submit(host)["id"], 5)
    assert done["state"] == "failed" and done["error"] == "RuntimeError: boom"


def test_a_session_lost_while_sending_keeps_the_job_for_the_next_one():
    sessions = []

    def factory():
        session = FakeSession()
        session.auto_end = True
        sessions.append(session)
        return session

    value = Host(factory, bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02))
    value.start()
    try:
        assert value.wait_ready(5)
        sessions[0].refuse["goto"] = ConnectionError("bridge gone")
        sessions[0].health_value = "lost"
        job = submit(value)
        assert value.wait_job(job["id"], 5)["state"] == "succeeded"
        assert len(sessions) == 2 and sessions[0].closed == {"despawn": False}
    finally:
        value.shutdown(timeout=5)


def test_death_fails_the_job_and_the_mod_brings_the_body_back(host, made):
    def die(snapshot):
        raise BodyDied("the body left its build")

    made[0].outcomes["build"] = die
    job = submit(host, "build", template="hut")
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    made[0].body_state = "dead"
    made[0].end(mod, "FAILED", reason="no_bodies")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and done["error"] == "died"
    assert wait_until(lambda: "died" in _states(host))
    made[0].body_state = "ready"
    made[0].notices.append(dict(RESPAWNED))
    assert wait_until(lambda: "chat_out" in types(host))
    assert _states(host)[-2:] == ["died", "ready"]
    said = [e["data"] for e in host.events()["events"] if e["type"] == "chat_out"]
    assert said == [{"text": RESPAWNED["text"], "to": None}]
    assert made[0].said == []  # the mod said it in the world; the host only logs it


@pytest.mark.parametrize(
    ("failure", "error"),
    [(BodyDied("the body left its build"), "died"), (JobFailed("too far"), "too far")],
)
def test_a_failed_job_keeps_what_it_had_done(host, made, failure, error):
    def fall_short(snapshot):
        failure.result = {"shots": 13}
        raise failure

    made[0].outcomes["build"] = fall_short
    job = submit(host, "build", template="hut")
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    made[0].end(mod, "FAILED", reason="stopped short")
    done = host.wait_job(job["id"], 5)
    assert (done["state"], done["error"]) == ("failed", error)
    assert done["result"] == {"shots": 13}


def test_a_death_and_return_between_two_polls_is_still_reported(host, made):
    made[0].notices.append(dict(RESPAWNED))  # the state was ready at both polls
    assert wait_until(lambda: "chat_out" in types(host))
    assert _states(host)[-2:] == ["died", "ready"]


def test_death_while_idle_is_reported_until_the_mod_returns_the_body(host, made):
    made[0].body_state = "disconnected_or_dead"
    assert wait_until(lambda: host.status()["session"] == "died")
    assert host.status()["explanation"] == "I died; coming back."
    made[0].body_state = "ready"  # the mod's keeper respawned it
    assert wait_until(lambda: host.status()["session"] == "ready")
    assert "chat_out" not in types(host)  # no notice, nothing to log


def test_a_respawn_the_mod_gives_up_on_opens_a_new_session(made):
    value = Host(
        made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02)
    )
    value.start()
    try:
        assert value.wait_ready(5)
        made[0].notices.append(
            {"type": "companion_respawn_failed", "reason": "spawn_timeout"}
        )
        assert until(lambda: len(made) == 2)
        assert made[0].closed == {"despawn": False}
        detail = [
            e["data"]["detail"]
            for e in value.events()["events"]
            if e["type"] == "session"
        ]
        assert any("respawn failed: spawn_timeout" in (d or "") for d in detail)
    finally:
        value.shutdown(timeout=5)


def test_an_idle_error_is_classified_by_the_session_health(made):
    value = Host(
        made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02)
    )
    value.start()
    try:
        assert value.wait_ready(5)
        first = made[0]
        first.idle_error = TimeoutError("slow tick")  # healthy: keep going
        assert until(lambda: first.idle_failures >= 3)
        assert len(made) == 1 and first.closed is None
        first.health_value = "lost"
        assert until(lambda: len(made) == 2)
        assert first.closed == {"despawn": False}
        assert value.wait_ready(5)
    finally:
        value.shutdown(timeout=5)


def test_a_lost_session_fails_the_jobs_the_mod_had_and_opens_again(host, made):
    job = submit(host)
    made[0].running()
    wait_state(host, job["id"], "running")
    made[0].health_value = "lost"
    made[0].idle_error = ConnectionError("server went away")
    done = host.wait_job(job["id"], 5)
    assert done["state"] == "failed" and "server went away" in done["error"]
    assert done["error"].startswith("lost the body")
    assert host.wait_ready(5) and until(lambda: len(made) == 2)
    assert made[0].closed == {"despawn": False}
    assert "lost" in _states(host) and _states(host)[-1] == "ready"


def test_a_session_that_will_not_start_is_retried(monkeypatch):
    attempts = []

    def factory():
        attempts.append(1)
        if len(attempts) == 1:
            raise OSError("server not up yet")
        return FakeSession()

    value = Host(factory, bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02))
    value.start()
    try:
        assert value.wait_ready(5)
        assert len(attempts) == 2
    finally:
        value.shutdown(timeout=5)


def test_queued_jobs_wait_for_a_session():
    gate = threading.Event()
    sessions = []

    def factory():
        gate.wait(5)
        session = FakeSession()
        session.auto_end = True
        sessions.append(session)
        return session

    value = Host(factory, bot={"name": "MCBot"}, idle_s=0.01)
    value.start()
    try:
        status = value.call("status", {}, OPERATOR)["result"]
        assert status["session"] == "starting"
        assert "Starting" in status["explanation"]
        job = submit(value)
        gate.set()
        assert value.wait_job(job["id"], 5)["state"] == "succeeded"
    finally:
        value.shutdown(timeout=5)


# --- status and explanations ----------------------------------------------------------


def test_status_explains_a_running_and_a_stalled_job(made):
    clock = Clock()
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, clock=clock)
    value.start()
    try:
        assert value.wait_ready(5)
        submit(value)
        mod = made[0].running()
        made[0].tell(mod, stage="walking", done=1, total=3)
        assert _until(
            lambda: value.status()["explanation"] == "Running goto: walking 1/3."
        )
        clock.now += companion_host.STALL_SECONDS + 5
        text = value.status()["explanation"]
        assert text.startswith("Stalled on goto (walking 1/3), no progress for 25s")
    finally:
        value.shutdown(timeout=5)


def test_a_waiting_job_is_not_stalled_and_its_detail_clears_on_resuming(made):
    clock = Clock()
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, clock=clock)
    value.start()
    try:
        assert value.wait_ready(5)
        submit(value)
        mod = made[0].running()
        held = "on job gather-7 for 8,65,0"
        made[0].tell(mod, stage="waiting", done=1, total=2, detail=held)
        waiting = f"Running goto: waiting 1/2 ({held})."
        assert _until(lambda: value.status()["explanation"] == waiting)
        clock.now += companion_host.STALL_SECONDS + 5
        assert value.status()["explanation"] == waiting
        made[0].tell(mod, stage="structure", done=1, total=2, detail="")
        assert _until(
            lambda: value.status()["explanation"] == "Running goto: structure 1/2."
        )
    finally:
        value.shutdown(timeout=5)


def test_progress_events_name_who_asked_for_the_job(host, made):
    job = submit(host)
    made[0].end(made[0].running(), tell={"stage": "walking", "done": 1, "total": 2})
    assert host.wait_job(job["id"], 5)["state"] == "succeeded"
    events = [e["data"] for e in host.events()["events"] if e["type"] == "job_progress"]
    assert events and all(e["actor"] == job["actor"] for e in events)


def test_wait_job_returns_none_for_unknown_and_running_on_timeout(host, made):
    assert host.wait_job("j-unknown", 0.01) is None
    job = submit(host)
    made[0].running()
    assert host.wait_job(job["id"], 0.02)["state"] in ("queued", "running")


def test_explanations_name_the_queue_the_last_failure_and_a_death(host, made):
    def fail(snapshot):
        raise JobFailed("I can't see Alex")

    made[0].outcomes["goto"] = fail
    failing = submit(host, player="Alex")
    made[0].end(made[0].running())
    host.wait_job(failing["id"], 5)
    assert host.status()["explanation"].endswith(
        "Last failure: goto: I can't see Alex."
    )
    made[0].outcomes.pop("goto")
    running = submit(host)
    wait_state(host, running["id"], "running")
    submit(host, when="next", x=2, y=64, z=2)
    with host._cond:
        job = host._jobs[host._active]
        value = {**host.status(), "job": None}
        assert "; 1 queued." in host._explain(value, None)
        assert (
            host._explain({**value, "session": "died"}, job) == "I died; coming back."
        )


def test_old_finished_jobs_and_their_keys_are_pruned(made):
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, job_limit=2)
    value.start()
    try:
        assert value.wait_ready(5)
        made[0].auto_end = True
        first = submit(value, key="a")
        value.wait_job(first["id"], 5)
        for n in range(3):
            value.wait_job(submit(value, key=f"k{n}")["id"], 5)
        assert value.wait_job(first["id"], 0) is None
        again = submit(value, key="a")
        assert again["id"] != first["id"]
    finally:
        value.shutdown(timeout=5)


def test_progress_events_are_throttled_but_stage_changes_always_announce(made):
    clock = Clock()
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, clock=clock)
    value.start()
    try:
        assert value.wait_ready(5)
        job = submit(value)
        mod = made[0].running()

        def told(**progress):
            made[0].tell(mod, **progress)
            key, wanted = next(iter(progress.items()))
            assert _until(
                lambda: value.wait_job(job["id"], 0)["progress"][key] == wanted
            )

        told(stage="walking")
        for n in range(1, 5):
            told(done=n)  # the same instant, the same stage: no event
        told(stage="arrived")
        clock.now += 2
        told(done=5)
        stages = [
            e["data"]["progress"]["stage"]
            for e in value.events()["events"]
            if e["type"] == "job_progress"
        ]
        assert stages == ["walking", "arrived", "arrived"]
    finally:
        value.shutdown(timeout=5)


def test_a_progress_record_failure_is_only_logged(host, made):
    def broken(job):
        raise OSError("disk full")

    made[0].record_progress = broken
    made[0].auto_end = True
    assert host.wait_job(submit(host)["id"], 5)["state"] == "succeeded"


# --- shutdown -----------------------------------------------------------------------


def test_shutdown_cancels_the_job_and_despawns_the_body(made):
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01)
    value.start()
    assert value.wait_ready(5)
    job = submit(value, "follow", player="Steve")
    wait_state(value, job["id"], "running")
    value.shutdown(timeout=5)
    assert value.wait_job(job["id"], 0)["state"] in TERMINAL_STATES
    assert made[0].closed == {"despawn": True}
    assert (
        made[0].jobs[0].status == "CANCELLED"
    )  # the mod was told before it logged out


def _shut_down(made, intent, keep_builds, **args):
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01)
    value.start()
    assert value.wait_ready(5)
    job = submit(value, intent, **args)
    wait_state(value, job["id"], "running")
    value.shutdown(timeout=5, keep_builds=keep_builds)
    assert made[0].closed == {"despawn": True}
    return value.wait_job(job["id"], 0), made[0].jobs[0].status


def test_a_build_is_left_to_go_on_when_everything_stops(made):
    job, in_the_mod = _shut_down(made, "build", True, template="hut")
    assert in_the_mod == "RUNNING"  # the mod sets it aside as the body leaves
    assert job["state"] == "cancelled" and "goes on" in job["error"]


def test_a_build_ends_with_a_bot_that_is_taken_out(made):
    job, in_the_mod = _shut_down(made, "build", False, template="hut")
    assert in_the_mod == "CANCELLED" and "goes on" not in job["error"]


def test_other_jobs_end_when_everything_stops(made):
    _, in_the_mod = _shut_down(made, "follow", True, player="Steve")
    assert in_the_mod == "CANCELLED"


def test_a_build_the_server_goes_on_with_is_taken_up_by_the_next_session(host, made):
    job = submit(host, "build", template="hut")
    java_id = made[0].running().java_id
    wait_state(host, job["id"], "running")
    made[0].health_value = "lost"
    made[0].idle_error = ConnectionError("server went away")
    assert host.wait_job(job["id"], 5)["state"] == "failed"
    assert wait_until(lambda: len(made) == 2)
    mod = made[1].begin(java_id, "build")
    mod.state.update(phase="structure", done=3, total=9)
    assert wait_until(lambda: (_job(host) or {}).get("intent") == "build")
    assert wait_until(lambda: _job(host)["progress"]["done"] == 3)
    assert _job(host)["id"] != job["id"]


def test_a_build_set_aside_is_not_over(host, made):
    job = submit(host, "build", template="hut")
    mod = made[0].running()
    wait_state(host, job["id"], "running")
    mod.status = "PARKED"
    time.sleep(0.1)
    assert _job(host)["state"] == "running"


def test_the_host_knows_its_own_jobs_and_names_its_bot_id(made):
    value = Host(
        made_factory(made), bot={"id": "mcbot2", "name": "MCBot2"}, idle_s=0.01
    )
    value.start()
    try:
        assert value.wait_ready(5)
        job = submit(value)
        assert value.knows(job["id"]) and not value.knows("j-nope")
        assert value.status()["bot_id"] == "mcbot2"
    finally:
        value.shutdown(timeout=5)


def test_the_host_has_no_queue_or_cancel_hook_of_its_own():
    # the mod's JobQueue owns queueing and cancelling; the host only sends and reads
    value = Host(lambda: FakeSession(), bot="MCBot")
    for gone in ("_queue", "_current", "_cancel_id", "_on_poll", "_next_job"):
        assert not hasattr(value, gone)


# --- authority and validation ---------------------------------------------------------


def test_unauthorized_players_may_only_look(host, monkeypatch):
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": False)
    stranger = Actor("chat", name="Griefer", uuid="u-9")
    for intent, args in (
        ("goto", {"player": "Griefer"}),
        ("stop", {}),
        ("say", {"text": "hi"}),
        ("remember_place", {"name": "mine"}),
    ):
        reply = host.call(intent, args, stranger)
        assert reply["ok"] is False and reply["error"].startswith("Not allowed")
    assert host.call("status", {}, stranger)["ok"]
    assert host.call("list_places", {}, stranger)["ok"]


def test_bad_requests_get_a_readable_error(host):
    assert "Unknown intent" in host.call("fly", {}, OPERATOR)["error"]
    assert "exactly one target" in host.call("goto", {}, OPERATOR)["error"]
    assert "No job" in host.call("job_status", {"job_id": "j-none"}, OPERATOR)["error"]
    assert host.call("status", {}, "not an actor")["ok"] is False
    reply = host.call("goto", {"x": 1, "y": 64, "z": 1}, OPERATOR, key="")
    assert reply["ok"] is False and "key" in reply["error"]


def test_places_are_answered_while_a_job_runs(host, made):
    submit(host)
    made[0].running()
    reply = host.call("list_places", {}, OPERATOR)
    assert reply["ok"] and reply["result"]["places"][0]["name"] == "home"


# --- the guard's relay, trials, defence settings, places and status -------------------


def test_the_mods_guard_events_are_relayed_in_order_with_their_data(host, made):
    session = made[0]
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    session.guard_event("defense_step", action="fight", ok=True, kills=1)
    session.guard_event("defense_end", end="clear", steps=1)
    assert _until(lambda: len(_guard_events(host)) == 3)
    events = _guard_events(host)
    assert [e["type"] for e in events] == ["defense", "defense_step", "defense_end"]
    assert events[0]["data"] == {
        "action": "fight",
        "reason": "fighting the zombie",
        "job": None,
    }
    assert events[1]["data"] == {"action": "fight", "ok": True, "kills": 1, "job": None}
    assert events[2]["data"] == {"end": "clear", "steps": 1, "job": None}


def test_a_guard_event_is_relayed_once_and_survives_the_bridge_trimming(host, made):
    session = made[0]
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    assert _until(lambda: len(_guard_events(host)) == 1)
    session.bridge.trim(0)  # the bridge dropped everything it held
    session.guard_event("defense_step", action="fight", ok=True)
    assert _until(lambda: len(_guard_events(host)) == 2)
    time.sleep(0.1)
    assert [e["type"] for e in _guard_events(host)] == ["defense", "defense_step"]


def test_other_bridge_events_are_not_relayed(host, made):
    session = made[0]
    session.bridge.events.append({"type": "chat", "data": {}, "sequence": 1})
    session.guard_event("defense_end", end="clear", steps=0)
    assert _until(lambda: len(_guard_events(host)) == 1)
    assert [e["type"] for e in host.events()["events"]].count("chat") == 0


def test_a_defence_is_announced_and_shown_while_it_lasts(host, made):
    session = made[0]
    session.guard_event("defense", action="burrow", reason="hurt: hiding in a hole")
    assert _until(lambda: host.status()["defense"]["active"] is not None)
    status = host.status()
    assert status["defense"]["active"] == "hurt: hiding in a hole"
    assert "hiding in a hole" in status["explanation"].lower()
    assert _until(lambda: len(session.said) == 1)
    assert session.said[0][0] == "Hurt: hiding in a hole."
    session.guard_event("defense_end", end="clear", steps=1)
    assert _until(lambda: host.status()["defense"]["active"] is None)


def test_a_trial_runs_on_the_worker_and_is_never_a_tool(host, made):
    assert host.wait_ready(5)
    session = made[0]
    session.trial_result = {"summoned": [{"type": "minecraft:zombie", "uuid": "u1"}]}
    reply = host.trial({"clear": 8})
    assert reply == {"ok": True, "result": session.trial_result}
    assert session.trials == [({"clear": 8}, "companion-worker")]
    # set-up for operator trials only: neither an intent nor an MCP tool
    assert "trial" not in companion_intents.INTENTS
    assert "trial" not in {t["name"] for t in companion_intents.tool_schemas()}


def test_a_failed_or_malformed_trial_says_why(host, made):
    assert host.wait_ready(5)
    made[0].trial_result = ValueError("trial failed: unknown_item")
    assert host.trial({"give": []}) == {
        "ok": False,
        "error": "trial failed: unknown_item",
    }
    assert host.trial(["clear"]) == {"ok": False, "error": "a trial is a JSON object"}


def test_stop_during_a_defence_tells_the_mod_to_stand_down(host, made):
    session = made[0]
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    assert _until(lambda: host.status()["defense"]["active"] is not None)
    host.call("stop", {}, OPERATOR)
    assert session.defense_stops == ["companion-worker"]


def test_stop_during_a_defence_updates_resting_and_resets_on_new_session(host, made):
    session = made[0]
    session.stop_defense = lambda: {"defending": False, "resting_ticks": 100}
    session.guard_event("defense", action="fight", reason="fighting the zombie")
    assert _until(lambda: host.status()["defense"]["active"] is not None)
    host.call("stop", {}, OPERATOR)
    assert host.status()["defense"]["resting"] == 5.0


def test_the_log_level_intent_reads_and_raises_one_bot(host, made):
    reply = host.call("log_level", {}, OPERATOR)
    assert reply["ok"] and reply["result"] == {"level": "live"}
    reply = host.call("log_level", {"level": "lab"}, OPERATOR)
    assert reply["ok"], reply
    assert reply["result"] == {"level": "lab"} and made[0].log_level == "lab"
    bad = host.call("log_level", {"level": "loud"}, OPERATOR)
    assert bad["ok"] is False and "level" in bad["error"]


def test_the_defense_intent_reads_and_changes_the_settings(host, made):
    reply = host.call("defense", {}, OPERATOR)
    assert reply["ok"] and reply["result"]["defense"]["floor_health"] == 6
    reply = host.call("defense", {"floor_hearts": 5, "threat_radius": 16}, OPERATOR)
    assert reply["ok"], reply
    assert reply["result"]["defense"]["floor_health"] == 10
    assert made[0].defense["threat_radius"] == 16
    bad = host.call("defense", {"floor_hearts": 50}, OPERATOR)
    assert bad["ok"] is False and "floor_hearts" in bad["error"]


def test_places_are_read_and_written_on_the_worker_thread(host, made):
    reply = host.call(
        "remember_place", {"name": "Mine", "x": 5, "y": 12, "z": 5}, OPERATOR
    )
    assert reply["result"]["place"] == {"name": "mine", "position": [5, 12, 5]}
    listed = host.call("list_places", {}, OPERATOR)["result"]["places"]
    assert {"name": "mine", "position": [5, 12, 5]} in listed
    assert set(made[0].place_threads) == {"companion-worker"}


def test_say_goes_to_the_session_and_the_event_log(host, made):
    reply = host.call("say", {"text": "hello  there", "to": "Steve"}, PLAYER)
    assert reply == {"ok": True, "result": {"said": "hello there", "to": "Steve"}}
    assert made[0].said == [("hello there", "Steve")]
    event = host.events()["events"][-1]
    assert event["type"] == "chat_out" and event["data"] == {
        "text": "hello there",
        "to": "Steve",
    }


def test_status_is_a_snapshot_with_an_explanation(host, made):
    status = host.call("status", {}, OPERATOR)["result"]
    assert status["session"] == "ready" and status["bot"] == "MCBot"
    assert status["position"] == [0.5, 64.0, 0.5] and status["food"] == 20
    assert status["inventory"] == {"minecraft:dirt": 3}
    assert status["players"][0]["name"] == "Steve"
    assert status["job"] is None and status["queue"] == []
    assert status["explanation"].startswith("Idle at 0 64 0")
    status["inventory"]["minecraft:dirt"] = 99  # a copy: the host's view is unchanged
    assert host.status()["inventory"] == {"minecraft:dirt": 3}


def test_status_reads_are_thread_safe(host, made):
    errors = []

    def reader():
        try:
            for _ in range(200):
                status = host.status()
                assert status["session"] == "ready"
        except Exception as error:  # noqa: BLE001 - collected for the assert
            errors.append(error)

    threads = [threading.Thread(target=reader) for _ in range(4)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    assert errors == []


# --- events --------------------------------------------------------------------------


def test_events_long_poll_until_something_happens(host):
    latest = host.events()["latest"]
    found = {}

    def poll():
        found.update(host.events(after=latest, wait=5))

    thread = threading.Thread(target=poll)
    thread.start()
    time.sleep(0.05)
    host.note("chat_in", {"actor": PLAYER.to_dict(), "text": "come here"})
    thread.join(5)
    assert [e["type"] for e in found["events"]] == ["chat_in"]
    assert found["latest"] == latest + 1 and found["events"][0]["seq"] == latest + 1


def test_events_without_news_return_after_the_wait(host):
    latest = host.events()["latest"]
    started = time.monotonic()
    assert host.events(after=latest, wait=0.05)["events"] == []
    assert time.monotonic() - started >= 0.04


def test_note_takes_only_protocol_event_types(host):
    with pytest.raises(ValueError):
        host.note("hack", {})


def test_the_event_ring_is_bounded(made):
    value = Host(made_factory(made), bot={"name": "MCBot"}, event_limit=5)
    for n in range(12):
        value.note("chat_in", {"text": str(n)})
    events = value.events()["events"]
    assert len(events) == 5 and events[-1]["seq"] == 12


def test_a_mailbox_request_times_out_while_the_worker_is_stuck(made):
    stuck = threading.Event()

    def factory():
        stuck.wait(5)
        return FakeSession()

    value = Host(factory, bot={"name": "MCBot"}, idle_s=0.01, mailbox_timeout=0.05)
    value.start()
    try:
        reply = value.call("list_places", {}, OPERATOR)
        assert reply == {"ok": False, "error": "The bot is busy; try again in a moment"}
        reply = value.call("say", {"text": "hi"}, OPERATOR)
        assert reply["ok"] is False and "not in the world" in reply["error"]
    finally:
        stuck.set()
        value.shutdown(timeout=5)


def test_places_without_a_session_say_so(made):
    def factory():
        raise OSError("server down")

    value = Host(factory, bot={"name": "MCBot"}, idle_s=0.01, retry_s=(0.01, 0.02))
    value.start()
    try:
        assert until(
            lambda: value.status()["explanation"].startswith(
                "Lost the body (could not start: server down)"
            )
        )
        reply = value.call("list_places", {}, OPERATOR)
        assert reply["ok"] is False and "not in the world" in reply["error"]
    finally:
        value.shutdown(timeout=5)
    assert value.status()["explanation"] == "Not running."


def test_place_errors_reach_the_caller(host, made):
    def broken(name, pos):
        raise ValueError("Place names are 1-32 characters")

    made[0].remember_place = broken
    reply = host.call("remember_place", {"name": "mine"}, OPERATOR)
    assert reply == {"ok": False, "error": "Place names are 1-32 characters"}


def test_an_internal_error_is_reported_not_raised(host, monkeypatch):
    monkeypatch.setattr(host, "status", lambda: 1 / 0)
    reply = host.call("status", {}, OPERATOR)
    assert reply["ok"] is False and reply["error"].startswith("Internal error")


def test_a_failing_halt_and_close_do_not_stop_the_worker(made):
    class Stubborn(FakeSession):
        def halt(self):
            raise ConnectionError("bridge gone")

        def close(self, despawn=False):
            raise ConnectionError("bridge gone")

    value = Host(lambda: Stubborn(), bot={"name": "MCBot"}, idle_s=0.01)
    value.start()
    assert value.wait_ready(5)
    value.shutdown(timeout=5)
    assert value.status()["session"] == "stopped"


def test_wait_ready_times_out():
    value = Host(lambda: FakeSession(), bot="MCBot")
    assert value.bot == {"name": "MCBot"}
    assert value.wait_ready(0.02) is False


# --- attack: who may hit whom -------------------------------------------------------


@pytest.fixture
def listed(monkeypatch):
    """Whom the config names, for the stricter player-attack rule."""
    names = set()
    monkeypatch.setattr(
        companion_intents,
        "_listed",
        lambda uuid, name="": bool({uuid, name.lower()} & names),
    )
    return names


def attack(host, actor, **args):
    return host.call("attack", args, actor)


def test_an_attack_on_a_player_needs_the_operator_or_a_listed_name(host, listed):
    stranger = Actor("chat", name="Alex", uuid="u-9")
    refused = attack(host, stranger, player="Bob")
    assert not refused["ok"] and "player" in refused["error"]
    assert host.status()["job"] is None
    assert attack(host, PLAYER, player="Bob")["ok"] is False  # Steve is not listed
    listed.add("steve")
    assert attack(host, PLAYER, player="Bob")["ok"]


def test_the_operator_may_attack_a_player_without_a_config_entry(host, listed):
    assert attack(host, OPERATOR, player="Bob")["ok"]


def test_mobs_and_the_nearest_hostile_need_only_the_ordinary_authority(host, listed):
    assert attack(host, PLAYER, mob="zombie")["ok"]
    assert attack(host, PLAYER, nearest_hostile=True)["ok"]


def test_the_bot_may_not_be_ordered_to_attack_itself(host, listed):
    for name in ("MCBot", "mcbot"):
        reply = attack(host, OPERATOR, player=name)
        assert not reply["ok"] and "itself" in reply["error"]
    assert host.status()["job"] is None


def test_the_owner_may_attack_themselves_only_by_asking_for_it(host, listed):
    # decision: the target is whoever is named; the owner is not special-cased
    listed.add("steve")
    assert attack(host, PLAYER, player="Steve")["ok"]


def test_events_filter_by_types_and_limit(host):
    host.note("chat_in", {"actor": PLAYER.to_dict(), "text": "one"})
    host.call("say", {"text": "two"}, OPERATOR)
    host.note("chat_in", {"actor": PLAYER.to_dict(), "text": "three"})

    all_events = host.events(0)
    chat_only = host.events(0, types={"chat_in", "chat_out"})
    assert [e["type"] for e in chat_only["events"]] == [
        "chat_in",
        "chat_out",
        "chat_in",
    ]
    assert chat_only["latest"] == all_events["latest"]

    limited = host.events(0, types={"chat_in"}, limit=1)
    assert len(limited["events"]) == 1
    assert limited["events"][0]["data"]["text"] == "three"
    assert limited["latest"] == all_events["latest"]


def test_events_long_poll_waits_for_matching_type(host):
    start = host.events(0)["latest"]
    got = []

    def waiter():
        got.append(host.events(start, wait=5.0, types={"chat_in"}))

    thread = threading.Thread(target=waiter)
    thread.start()
    time.sleep(0.05)
    # chat_out does not match types={"chat_in"}
    host.call("say", {"text": "ignored by waiter"}, OPERATOR)
    time.sleep(0.05)
    assert got == []
    host.note("chat_in", {"actor": PLAYER.to_dict(), "text": "hello"})
    thread.join(5.0)
    assert len(got) == 1
    assert [e["type"] for e in got[0]["events"]] == ["chat_in"]
    assert got[0]["events"][0]["data"]["text"] == "hello"


def test_subscribe_receives_events_and_isolates_failures(host):
    seen = []

    def bad(_event):
        raise RuntimeError("subscriber boom")

    host.subscribe(bad)
    host.subscribe(seen.append)
    host.call("say", {"text": "hi"}, OPERATOR)
    assert len(seen) == 1
    assert seen[0]["type"] == "chat_out"
    assert seen[0]["data"]["text"] == "hi"
    assert seen[0]["bot_name"] == "MCBot"


# --- tactical orders: the body's team book holds them, the host just relays ----------


def test_a_tactic_order_goes_to_the_body_and_is_announced(host, made):
    reply = host.call(
        "tactic", {"mode": "focus", "target": "Bob", "ttl_s": 30}, OPERATOR
    )
    tactic = reply["result"]["tactic"]
    assert tactic["mode"] == "focus" and tactic["target"] == "Bob"
    (order,) = made[0].orders
    assert order["mode"] == "focus" and order["target"] == "Bob"
    assert order["ttl_s"] == 30 and order["issued_by"]
    (event,) = [e for e in host.events(types=["tactic"])["events"]]
    assert event["data"]["mode"] == "focus"
    assert host.call("tactic", {}, OPERATOR)["result"]["tactic"]["target"] == "Bob"


def test_a_tactic_order_lapses_to_auto_when_its_time_is_up(made):
    clock = Clock()
    value = Host(made_factory(made), bot={"name": "MCBot"}, idle_s=0.01, clock=clock)
    value.start()
    try:
        assert value.wait_ready(5)
        value.give_tactic({"mode": "hold", "ttl_s": 20}, "Marc")
        assert value.tactic()["mode"] == "hold"
        clock.now += 21
        assert value.tactic() == {"mode": "auto", "active": True}
        value.give_tactic({"mode": "hold", "ttl_s": 0}, "Marc")  # 0: never lapses
        clock.now += 10_000
        assert value.tactic()["mode"] == "hold"
    finally:
        value.shutdown(timeout=5)


# --- the session the host makes -------------------------------------------------------


def test_session_factory_makes_a_session_per_connect(tmp_path):
    make = companion_host.session_factory(
        {"name": "MCBot"}, results=tmp_path / "results"
    )
    first, second = make(), make()
    assert first.bot_name == "MCBot"
    assert first is not second
    assert first.folder.parent == tmp_path / "results"
    # the mod keeps the companion's spot and defence settings: no files here
    assert not hasattr(first, "state_file") and not hasattr(first, "defense_file")


def test_the_first_bot_keeps_its_folders_and_the_others_get_their_own(tmp_path):
    results = tmp_path / "results"
    first = companion_host.session_factory(
        {"name": "MCBot", "id": "default"},
        results=results,
        slot="default",
    )()
    second = companion_host.session_factory(
        {"name": "MCBot2", "id": "mcbot2"},
        results=results,
        slot="mcbot2",
    )()
    assert first.folder.parent == results
    assert second.bot_name == "MCBot2"
    assert second.folder.parent == results / "mcbot2"


def test_the_world_spawn_is_the_levels_unless_the_instance_names_the_lobby():
    from mclab.arena import client as arena_client

    assert companion_host.world_spawn_for({}) is None
    assert companion_host.world_spawn_for({"companion": {"bot": "x"}}) is None
    lobby = companion_host.world_spawn_for({"companion": {"spawn": "lobby"}})
    assert lobby is arena_client.lobby_world_spawn
    with pytest.raises(ValueError, match="spawn"):
        companion_host.world_spawn_for({"companion": {"spawn": "moon"}})


def test_session_factory_passes_the_spawn_point_to_every_session(tmp_path):
    def spawn():
        return (0, 102, 0)

    make = companion_host.session_factory(
        {"name": "MCBot"},
        results=tmp_path / "results",
        world_spawn=spawn,
    )
    assert make()._spawn_point is spawn
    default = companion_host.session_factory(
        {"name": "MCBot"}, results=tmp_path / "results"
    )
    assert default()._spawn_point is None  # the mod reads the level's spawn


def test_session_factory_hands_the_bots_defense_settings_to_the_session(tmp_path):
    make = companion_host.session_factory(
        {"name": "MCBot", "defense": {"floor_health": 8}},
        results=tmp_path / "results",
    )
    assert make()._defense_base == {"floor_health": 8}
    # a typo in bot.json stops the host at start, not at the first zombie
    with pytest.raises(ValueError, match="unknown defense"):
        companion_host.session_factory({"name": "MCBot", "defense": {"hearts": 3}})


def test_only_the_api_may_order_a_planned_boss_fight(host, listed):
    ok = attack(host, Actor("api"), mob="wither", boss=True)
    assert ok["ok"]
    assert ok["result"]["job"]["args"]["boss"] is True
    for actor in (OPERATOR, PLAYER):
        reply = attack(host, actor, mob="wither", boss=True)
        assert not reply["ok"] and "Unknown argument 'boss'" in reply["error"]


def test_a_boss_order_must_be_a_real_boolean(host, listed):
    reply = attack(host, Actor("api"), mob="wither", boss="yes")
    assert not reply["ok"] and "boss must be true or false" in reply["error"]
