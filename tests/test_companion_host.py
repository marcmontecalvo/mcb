"""The companion host over a faked mod: orders go to the mod's desk, what the mod says
of its jobs and bodies comes back as host events, and lost sessions are opened again."""

import threading
import time

import pytest
from fake_mod_session import FakeSession, wait_until

from mclab import companion_host
from mclab.companion_host import Host
from mclab.companion_intents import Actor
from mclab.companion_orders import UNREACHABLE

OPERATOR = Actor("mcp")
PLAYER = Actor("chat", name="Steve", uuid="u-1")
GOTO = {"x": 1, "y": 64, "z": 1}


@pytest.fixture
def mod():
    return FakeSession()


@pytest.fixture
def make(mod):
    """Hosts of the one bot, each shut down after the test."""
    hosts = []

    def make(factory=None, **kwargs):
        kwargs = {"bot": {"id": "default", "name": "MCBot"}, "idle_s": 0.01} | kwargs
        kwargs.setdefault("order", mod.order)
        host = Host(factory or (lambda: mod), retry_s=(0.01, 0.02), **kwargs)
        hosts.append(host)
        host.start()
        return host

    yield make
    for host in hosts:
        host.shutdown(timeout=5)


@pytest.fixture
def host(make):
    host = make()
    assert host.wait_ready(5)
    return host


def submit(host, intent="goto", key=None, actor=OPERATOR, **args):
    reply = host.call(intent, args or dict(GOTO), actor, key=key)
    assert reply["ok"], reply
    return reply["result"]["job"]


def wait_state(host, job_id, state, timeout=5):
    assert wait_until(lambda: host.wait_job(job_id, 0)["state"] == state, timeout)
    return host.wait_job(job_id, 0)


def told(host, *types):
    return [e["data"] for e in host.events(types=types)["events"]]


# --- orders ---------------------------------------------------------------------------


def test_an_order_goes_to_the_mod_as_it_is_and_its_answer_comes_back(host, mod):
    reply = host.call("defense", {"floor_hearts": 5}, PLAYER, key="k")
    assert reply == {"ok": True, "result": {"defense": {"floor_hearts": 5}}}
    assert mod.asked[-1] == ("defense", {"floor_hearts": 5}, PLAYER, "k")
    mod.refuse["goto"] = "Not allowed: Steve may not use goto; ask the bot's owner"
    reply = host.call("goto", GOTO, PLAYER)
    assert reply == {"ok": False, "error": mod.refuse["goto"]}
    assert host.call("status", {}, "not an actor")["ok"] is False


def test_a_job_is_followed_to_its_end(host, mod):
    job = submit(host)
    assert host.knows(job["id"]) and not host.knows("j-nope")
    mod.tell(job["id"], stage="walking", done=1, total=3)
    assert wait_until(lambda: told(host, "job_progress"))
    assert told(host, "job_progress") == [
        {
            "id": job["id"],
            "intent": "goto",
            "actor": OPERATOR.to_dict(),
            "progress": {"stage": "walking", "done": 1, "total": 3, "detail": None},
        }
    ]
    assert host.wait_job(job["id"], 0)["progress"]["done"] == 1
    mod.end(job["id"], result={"arrived": "1 64 1"})
    over = host.wait_job(job["id"], 5)
    assert over["state"] == "succeeded" and over["result"] == {"arrived": "1 64 1"}
    assert over["error"] is None and over["progress"]["total"] == 3
    assert wait_until(lambda: told(host, "job_finished"))
    types = [e["type"] for e in host.events()["events"] if e["type"] != "session"]
    assert types == ["job_queued", "job_started", "job_progress", "job_finished"]
    assert [state for state, _ in mod.progress_records][-1] == "succeeded"


def test_a_waiting_caller_is_woken_when_the_job_ends(host, mod):
    job = submit(host)
    threading.Timer(0.05, mod.end, (job["id"], "failed"), {"error": "stuck"}).start()
    started = time.monotonic()
    assert host.wait_job(job["id"], 5)["error"] == "stuck"
    assert time.monotonic() - started < 2


def test_a_wait_without_an_end_gives_the_job_as_it_is(host):
    assert host.wait_job("j-unknown", 0.01) is None
    job = submit(host)
    assert host.wait_job(job["id"], 0.02)["state"] == "running"


def test_the_mods_word_counts_when_its_events_went_missing(host, mod):
    job = submit(host)
    mod.deaf = True
    mod.end(job["id"])
    assert host.wait_job(job["id"], 0.05)["state"] == "succeeded"


def test_the_jobs_of_players_and_of_the_game_are_followed_too(host, mod):
    mod.order("MCBot", "attack", {"mob": "zombie"}, PLAYER)  # /mcb attack
    assert wait_until(lambda: host.brief()["job"] is not None)
    job = host.brief()["job"]
    assert job["actor"]["name"] == "Steve"
    mod.event(
        "order", bot="MCBot2", type="job_queued", job={"id": "x", "state": "queued"}
    )
    mod.event("job_step", job_id="x", step={"action": "hit"})
    mod.event("job_step", job_id=job["id"], step={"action": "shoot"})
    assert wait_until(lambda: told(host, "job_step"))
    assert told(host, "job_step") == [
        {"id": job["id"], "intent": "attack", "step": {"action": "shoot"}}
    ]
    assert not host.knows("x")


def test_old_jobs_are_forgotten_but_never_one_that_runs(make, mod):
    host = make(job_limit=2)
    assert host.wait_ready(5)
    running = submit(host)
    ids = [submit(host, when="next", **GOTO)["id"] for _ in range(4)]
    for job_id in ids:
        mod.end(job_id)
    assert wait_until(lambda: not host.knows(ids[0]))
    assert host.knows(running["id"])


def test_a_progress_record_failure_is_only_logged(host, mod):
    def broken(job):
        raise OSError("disk full")

    mod.record_progress = broken
    job = submit(host)
    mod.end(job["id"])
    assert host.wait_job(job["id"], 5)["state"] == "succeeded"


# --- status ---------------------------------------------------------------------------


def test_status_is_the_mods_with_the_session_beside_it(host):
    status = host.status()
    assert status["health"] == 20.0 and status["explanation"] == "Idle at 0 64 0."
    assert (status["session"], status["bot_id"]) == ("ready", "default")


def test_status_without_the_server_still_says_how_the_session_is(make, mod):
    def factory():
        raise OSError("server down")

    value = make(factory, order=lambda *a, **k: {"ok": False, "error": UNREACHABLE})
    lost = "Lost the body (could not start: server down)"
    assert wait_until(lambda: value.status()["explanation"].startswith(lost))
    assert value.call("goto", GOTO, OPERATOR) == {"ok": False, "error": UNREACHABLE}
    value.shutdown(timeout=5)
    assert value.status()["explanation"] == "Not running."


def test_a_fault_on_the_line_is_reported_not_raised(host, mod):
    mod.down = ZeroDivisionError("boom")
    reply = host.call("goto", GOTO, OPERATOR)
    assert reply == {"ok": False, "error": "Internal error: boom"}
    mod.down = None


# --- what the mod says ----------------------------------------------------------------


def test_the_guards_events_are_passed_on_with_the_job_they_interrupt(host, mod):
    mod.event("defense", action="fight", reason="a zombie")
    assert wait_until(lambda: told(host, "defense"))
    job = submit(host)
    assert wait_until(lambda: host.brief()["job"])
    mod.event("defense_end", end="clear", steps=1)
    mod.event("policy_sample", noise=True)
    assert wait_until(lambda: told(host, "defense_end"))
    assert told(host, "defense") == [
        {"action": "fight", "reason": "a zombie", "job": None}
    ]
    assert told(host, "defense_end")[0]["job"] == job["id"]


def test_an_event_is_passed_on_once_though_the_bridge_trims(host, mod):
    mod.event("defense", action="fight", reason="a zombie")
    assert wait_until(lambda: told(host, "defense"))
    mod.bridge.trim(0)
    mod.event("defense_step", action="fight", ok=True)
    assert wait_until(lambda: told(host, "defense_step"))
    time.sleep(0.05)
    assert len(told(host, "defense")) == 1


def test_what_the_bot_says_is_chat_out(host, mod):
    mod.say("hello", "Steve")
    mod.event("bot_said", name="MCBot2", text="not mine")
    mod.event("team_said", name="mcbot", team="red", text="on me", heard=["MCBot2"])
    assert wait_until(lambda: len(told(host, "chat_out")) == 2)
    team = {"channel": "team", "team": "red", "heard": ["MCBot2"]}
    assert told(host, "chat_out") == [
        {"text": "hello", "to": "Steve"},
        {"text": "on me", "to": None, **team},
    ]


def test_an_order_for_the_fight_is_told_when_it_is_news(host, mod):
    for left in (20.0, 19.5):
        mod.event("tactic", mode="hold", active=True, remaining_s=left)
    mod.event("tactic", mode="auto", active=True)
    assert wait_until(lambda: len(told(host, "tactic")) == 2)
    assert [t["mode"] for t in told(host, "tactic")] == ["hold", "auto"]


def test_the_log_follows_the_level_the_mod_has(host, mod):
    mod.event("log_level_set", level="lab")
    assert wait_until(lambda: mod.log_level == "lab")


# --- the session ----------------------------------------------------------------------


def test_the_mods_respawn_is_reported(host, mod):
    mod.body_state = "dead"
    assert wait_until(lambda: host.brief()["session"] == "died")
    assert host.status()["explanation"] == "I died; coming back."
    mod.notices.append({"type": "body_respawned", "text": "I died; I am back."})
    mod.body_state = "ready"
    assert wait_until(lambda: host.brief()["session"] == "ready")
    assert told(host, "chat_out") == [{"text": "I died; I am back.", "to": None}]


def test_a_body_that_comes_back_by_itself_is_ready_again(host, mod):
    mod.body_state = "dead"
    assert wait_until(lambda: host.brief()["session"] == "died")
    mod.body_state = "ready"
    assert wait_until(lambda: host.brief()["session"] == "ready")


def test_a_death_between_two_polls_is_told(host, mod):
    mod.notices.append({"type": "body_respawned", "text": None})
    assert wait_until(lambda: len(told(host, "session")) == 4)
    assert [s["state"] for s in told(host, "session")][-2:] == ["died", "ready"]


def test_a_new_session_opens_when_the_mod_gives_up(make, mod):
    made = []

    def factory():
        made.append(mod)
        return mod

    host = make(factory)
    assert host.wait_ready(5)
    mod.notices.append({"type": "companion_respawn_failed", "reason": "no spot"})
    assert wait_until(lambda: len(made) == 2 and host.brief()["session"] == "ready")
    details = [s["detail"] for s in told(host, "session")]
    assert "respawn failed: no spot" in details


def test_a_poll_that_fails_on_a_healthy_bridge_loses_nothing(host, mod):
    mod.idle_error = TimeoutError("slow")
    assert wait_until(lambda: mod.idle_failures > 2)
    assert host.brief()["session"] == "ready"
    mod.idle_error = None


def test_jobs_outlast_a_lost_bridge_but_not_the_server(make, mod):
    host = make()
    assert host.wait_ready(5)
    kept, gone = submit(host), submit(host, when="next", **GOTO)
    assert wait_until(lambda: host.brief()["job"])
    mod.health_value, mod.idle_error = "lost", ConnectionError("gone")
    assert wait_until(lambda: "lost" in [s["state"] for s in told(host, "session")])
    del mod.jobs[gone["id"]]  # the server that comes back knows only the first
    mod.health_value, mod.idle_error = "ok", None
    lost = wait_state(host, gone["id"], "failed")
    assert lost["error"] == "lost: the game server restarted"
    assert host.wait_job(kept["id"], 0)["state"] == "running"


# --- shutdown -------------------------------------------------------------------------


def _shut_down(make, mod, intent, keep_builds, **args):
    host = make()
    assert host.wait_ready(5)
    job = submit(host, intent, **args)
    wait_state(host, job["id"], "running")
    host.shutdown(timeout=5, keep_builds=keep_builds)
    assert mod.closed == {"despawn": True}
    assert host.brief()["session"] == "stopped"
    return host.wait_job(job["id"], 0)["state"]


def test_a_bot_that_leaves_ends_what_it_does_first(make, mod):
    assert _shut_down(make, mod, "build", False, template="hut") == "cancelled"


def test_a_build_goes_on_later_when_everything_stops(make, mod):
    assert _shut_down(make, mod, "build", True, template="hut") == "running"
    assert "stop" not in [asked[0] for asked in mod.asked]


def test_a_host_that_was_restarted_knows_the_build_under_way(make, mod):
    mod.deaf = True  # its events are older than the new host's bridge
    mod.order("MCBot", "build", {"template": "hut"}, PLAYER)
    host = make()
    assert host.wait_ready(5) and wait_until(lambda: host.brief()["job"])
    host.shutdown(timeout=5, keep_builds=True)
    assert "stop" not in [asked[0] for asked in mod.asked]


def test_an_escort_goes_on_later_when_everything_stops(make, mod):
    assert _shut_down(make, mod, "follow", True, player="Steve") == "running"
    assert "stop" not in [asked[0] for asked in mod.asked]


def test_an_escort_of_a_bot_that_leaves_ends(make, mod):
    assert _shut_down(make, mod, "follow", False, player="Steve") == "cancelled"


def test_any_other_job_ends_when_everything_stops(make, mod):
    assert _shut_down(make, mod, "gather", True, item="dirt", count=1) == "cancelled"


def test_a_failing_close_does_not_stop_the_worker(make, mod):
    def broken(despawn=False):
        raise ConnectionError("bridge gone")

    mod.close = broken
    host = make()
    assert host.wait_ready(5)
    host.shutdown(timeout=5)
    assert host.brief()["session"] == "stopped"


def test_wait_ready_times_out():
    value = Host(lambda: FakeSession(), bot="MCBot")
    assert value.bot == {"name": "MCBot"}
    assert value.wait_ready(0.02) is False


# --- trials ---------------------------------------------------------------------------


def test_a_trial_runs_on_the_worker(host, mod):
    mod.trial_result = {"summoned": [{"type": "minecraft:zombie", "uuid": "u1"}]}
    assert host.trial({"clear": 8}) == {"ok": True, "result": mod.trial_result}
    assert mod.trials == [({"clear": 8}, "companion-worker")]


def test_a_failed_or_malformed_trial_says_why(host, mod):
    mod.trial_result = ValueError("trial failed: unknown_item")
    assert host.trial({"give": []}) == {
        "ok": False,
        "error": "trial failed: unknown_item",
    }
    assert host.trial(["clear"]) == {"ok": False, "error": "a trial is a JSON object"}


def test_a_trial_gives_up_on_a_worker_that_is_stuck(make):
    stuck = threading.Event()

    def factory():
        stuck.wait(5)
        return FakeSession()

    value = make(factory, mailbox_timeout=0.05)
    busy = {"ok": False, "error": "The bot is busy; try again in a moment"}
    assert value.trial({"clear": 8}) == busy
    stuck.set()


# --- events ---------------------------------------------------------------------------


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


def test_the_event_ring_is_bounded():
    value = Host(FakeSession, bot={"name": "MCBot"}, event_limit=5)
    for n in range(12):
        value.note("chat_in", {"text": str(n)})
    events = value.events()["events"]
    assert len(events) == 5 and events[-1]["seq"] == 12


def test_events_filter_by_types_and_limit(host):
    host.note("chat_in", {"actor": PLAYER.to_dict(), "text": "one"})
    host.note("chat_out", {"text": "two", "to": None})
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
    host.note("chat_out", {"text": "ignored by waiter", "to": None})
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
    host.note("chat_out", {"text": "hi", "to": None})
    assert len(seen) == 1
    assert seen[0]["type"] == "chat_out"
    assert seen[0]["data"]["text"] == "hi"
    assert seen[0]["bot_name"] == "MCBot"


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
