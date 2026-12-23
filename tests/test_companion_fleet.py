"""The fleet: several companions on one server, each with its own host and session."""

import threading
import time

import fake_teams
import pytest
from fake_mod_session import FakeSession
from test_companion_host import wait_state

from mclab import companion_intents, jobs_client
from mclab.companion_body import BodyDied
from mclab.companion_fleet import Fleet, Member
from mclab.companion_host import Host, HostError
from mclab.companion_intents import Actor
from mclab.companion_names import bot_name_for
from mclab.jobs_client import JobError

OPERATOR = Actor("mcp")
PLAYER = Actor("chat", name="Steve", uuid="u-1")
GOTO = {"x": 1, "y": 64, "z": 1}


class Heard:
    def __init__(self):
        self.lines = []

    def hear(self, actor, text, *, engaged=True):
        self.lines.append((actor, text, engaged))


RESPAWNED = {
    "type": "body_respawned",
    "position": [0, 64, 0],
    "death": [9, 64, 9],
    "text": "I died at 9 64 9; I am back.",
}


def is_running(session):
    """The mod runs a job for this bot."""
    return any(job.status == "RUNNING" for job in session.jobs)


@pytest.fixture
def sessions():
    """Every FakeSession made, by the bot it belongs to."""
    return {}


@pytest.fixture
def hub(monkeypatch):
    """The body's team book, faked (the Java TeamBook has its own tests)."""
    return fake_teams.install(monkeypatch)


@pytest.fixture
def fleet(sessions, hub, monkeypatch):
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    closed = []
    names = {}  # bot id -> a name it was renamed to, read each time it is built
    holds = {}  # bot id -> an Event its next build waits on

    def factory(bot_id):
        if bot_id in holds:
            assert holds.pop(bot_id).wait(5)
        bot = {"id": bot_id, "name": names.get(bot_id) or bot_name_for(bot_id)}

        def session():
            made = FakeSession()
            made.auto_end = True  # the mod's jobs are done as soon as they start
            sessions.setdefault(bot_id, []).append(made)
            return made

        host = Host(session, bot=bot, idle_s=0.01, retry_s=(0.01, 0.02))
        host.start()
        assert host.wait_ready(5)
        return Member(
            bot_id, bot, host, talker=Heard(), stop=[lambda: closed.append(bot_id)]
        )

    value = Fleet(factory, limit=3)
    value.closed, value.names, value.holds = closed, names, holds
    yield value
    value.shutdown()


def job_of(reply):
    assert reply["ok"], reply
    return reply["result"]["job"]


def until(check, timeout=5.0):
    deadline = time.monotonic() + timeout
    while not check():
        assert time.monotonic() < deadline, "condition never held"
        time.sleep(0.005)


def finished(fleet, bot_id, job_id, state="succeeded"):
    return wait_state(fleet.member(bot_id).host, job_id, state)


def hold(sessions, *bot_ids):
    """Make these bots' goto a long job: the mod runs it until a test ends it."""
    for bot_id in bot_ids:
        sessions[bot_id][0].auto_end = False


# --- adding and removing --------------------------------------------------------------


def test_companions_are_the_names_players_know_by_id(fleet):
    assert fleet.companions() == {}
    fleet.add()
    fleet.add()
    assert fleet.companions() == {"default": "MCBot", "mcbot2": "MCBot2"}
    fleet.remove("default")
    assert fleet.companions() == {"mcbot2": "MCBot2"}


def test_the_first_bot_added_is_the_default_one(fleet):
    assert fleet.ids() == []
    added = fleet.add()
    assert added["id"] == "default" and added["name"] == "MCBot"
    assert fleet.add()["id"] == "mcbot2"
    assert fleet.ids() == ["default", "mcbot2"]


def test_adding_a_bot_that_is_already_here_changes_nothing(fleet):
    fleet.add("mcbot2")
    again = fleet.add("mcbot2")
    assert again["id"] == "mcbot2" and fleet.ids() == ["mcbot2"]


def test_the_next_free_name_fills_a_gap_a_departed_bot_left(fleet):
    fleet.add()
    fleet.add()
    fleet.add()
    fleet.remove("mcbot2")
    assert fleet.add()["id"] == "mcbot2"


def test_a_fleet_holds_at_most_its_limit(fleet):
    for _ in range(3):
        fleet.add()
    with pytest.raises(HostError, match="at most 3"):
        fleet.add()
    assert len(fleet.ids()) == 3


def test_a_removed_bot_is_stopped_and_gone(fleet):
    fleet.add()
    fleet.add()
    removed = fleet.remove("mcbot2")
    assert removed["id"] == "mcbot2"
    assert fleet.closed == ["mcbot2"] and fleet.ids() == ["default"]
    with pytest.raises(HostError, match="No bot mcbot2"):
        fleet.remove("mcbot2")


def test_a_restarted_bot_comes_back_in_its_place_under_its_new_name(fleet):
    fleet.add()
    fleet.add()
    fleet.names["default"] = "Rex"
    assert fleet.restart("default") == {"id": "default", "name": "Rex"}
    assert fleet.closed == ["default"]
    # Still first: a request naming no bot reaches it, as before the restart.
    assert fleet.ids() == ["default", "mcbot2"] and fleet.default_id() == "default"
    assert [row["name"] for row in fleet.bots()] == ["Rex", "MCBot2"]
    assert fleet.call("status", {}, OPERATOR)["ok"]


def test_a_bot_that_is_restarting_says_so_until_it_is_back(fleet):
    fleet.add()
    gate = fleet.holds["default"] = threading.Event()
    worker = threading.Thread(target=fleet.restart, args=("default",))
    worker.start()
    until(lambda: fleet.closed == ["default"])
    reply = fleet.call("status", {}, OPERATOR)
    assert not reply["ok"] and "restarting" in reply["error"]
    assert fleet.bots()[0]["session"] == "restarting"
    with pytest.raises(HostError, match="restarting"):
        fleet.restart("default")
    gate.set()
    worker.join(5)
    assert fleet.call("status", {}, OPERATOR)["ok"]


def test_restarting_a_bot_that_is_not_here_is_refused(fleet):
    with pytest.raises(HostError, match="No bot mcbot2"):
        fleet.restart("mcbot2")


def test_a_bot_that_cannot_come_back_is_gone_not_left_half_closed():
    built = []

    def factory(bot_id):
        if built:
            raise ValueError("broken profile")
        built.append(bot_id)
        host = Host(FakeSession, bot={"id": bot_id, "name": "MCBot"}, idle_s=0.01)
        host.start()
        return Member(bot_id, {"id": bot_id, "name": "MCBot"}, host)

    fleet = Fleet(factory)
    fleet.add()
    with pytest.raises(ValueError, match="broken profile"):
        fleet.restart("default")
    assert fleet.ids() == []
    fleet.shutdown()


def test_a_factory_that_refuses_a_bot_leaves_the_fleet_as_it_was():
    calls = []

    def factory(bot_id):
        calls.append(bot_id)
        raise ValueError(f"No bot {bot_id}")

    fleet = Fleet(factory, limit=3)
    with pytest.raises(ValueError, match="No bot pal"):
        fleet.add("pal")
    with pytest.raises(ValueError, match="No bot pal"):
        fleet.add("pal")  # the failed id was released, so it is tried again
    assert fleet.ids() == [] and calls == ["pal", "pal"]


def test_the_default_bot_is_the_first_one_present(fleet):
    fleet.add("mcbot3")
    fleet.add("mcbot2")
    assert fleet.default_id() == "mcbot3"
    fleet.remove("mcbot3")
    assert fleet.default_id() == "mcbot2"


def test_a_fleet_that_is_shut_down_adds_no_more(fleet):
    fleet.add()
    fleet.shutdown()
    assert fleet.closed == ["default"]
    with pytest.raises(HostError, match="stopping"):
        fleet.add()
    fleet.shutdown()  # twice is harmless
    assert fleet.closed == ["default"]


def test_two_adds_at_once_make_two_different_bots(monkeypatch):
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    entered = threading.Barrier(2, timeout=5)

    def factory(bot_id):
        entered.wait()  # both factories run at the same time
        bot = {"id": bot_id, "name": bot_name_for(bot_id)}
        host = Host(FakeSession, bot=bot, idle_s=0.01)
        return Member(bot_id, bot, host, talker=None, stop=[])

    fleet = Fleet(factory, limit=4)
    ids = []
    threads = [
        threading.Thread(target=lambda: ids.append(fleet.add()["id"])) for _ in range(2)
    ]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(10)
    assert sorted(ids) == ["default", "mcbot2"]


# --- routing --------------------------------------------------------------------------


def test_a_call_without_a_bot_reaches_the_first_bot(fleet, sessions):
    fleet.add()
    fleet.add()
    job = job_of(fleet.call("goto", GOTO, OPERATOR))
    finished(fleet, "default", job["id"])
    assert [j.spec.kind for j in sessions["default"][0].jobs] == ["goto"]
    assert sessions["mcbot2"][0].jobs == []


def test_a_call_names_the_bot_it_is_for(fleet, sessions):
    fleet.add()
    fleet.add()
    job = job_of(fleet.call("goto", {**GOTO, "x": 5}, OPERATOR, bot="mcbot2"))
    finished(fleet, "mcbot2", job["id"])
    assert sessions["default"][0].jobs == []
    assert sessions["mcbot2"][0].jobs[0].args == job["args"]


def test_a_call_for_a_bot_that_is_not_here_says_so(fleet):
    fleet.add()
    reply = fleet.call("status", {}, OPERATOR, bot="mcbot9")
    assert reply == {"ok": False, "error": "No bot mcbot9; here: default"}
    empty = Fleet(lambda bot_id: None, limit=1)
    assert empty.call("status", {}, OPERATOR)["error"].startswith("No bot is running")


def test_each_bot_has_its_own_jobs_events_and_status(fleet):
    fleet.add()
    fleet.add()
    first = job_of(fleet.call("goto", GOTO, OPERATOR))
    finished(fleet, "default", first["id"])
    assert fleet.status("mcbot2")["job"] is None
    assert fleet.status("mcbot2")["bot"] == "MCBot2"
    assert fleet.status("mcbot2")["bot_id"] == "mcbot2"
    assert fleet.status()["bot"] == "MCBot"
    mine = [e["type"] for e in fleet.events(0, bot="default")["events"]]
    theirs = [e["type"] for e in fleet.events(0, bot="mcbot2")["events"]]
    assert "job_finished" in mine and "job_finished" not in theirs


def test_a_job_is_found_whichever_bot_runs_it(fleet):
    fleet.add()
    fleet.add()
    job = job_of(fleet.call("goto", {**GOTO, "x": 5}, OPERATOR, bot="mcbot2"))
    found = fleet.wait_job(job["id"], 5.0)
    assert found["id"] == job["id"]
    assert fleet.wait_job(job["id"], 0.0, bot="default") is None
    assert fleet.wait_job("j-nope", 0.0) is None


def test_stop_all_stops_every_bot(fleet, sessions):
    fleet.add()
    fleet.add()
    hold(sessions, "default", "mcbot2")
    jobs = {
        bot_id: job_of(fleet.call("goto", GOTO, OPERATOR, bot=bot_id))
        for bot_id in ("default", "mcbot2")
    }
    for bot_id in jobs:
        until(lambda b=bot_id: is_running(sessions[b][0]))
    reply = fleet.call("stop", {}, OPERATOR, bot="all")
    assert reply["ok"]
    assert sorted(reply["result"]["stopped"]) == sorted(j["id"] for j in jobs.values())
    assert set(reply["result"]["bots"]) == {"default", "mcbot2"}
    for bot_id, job in jobs.items():
        finished(fleet, bot_id, job["id"], "cancelled")


def test_only_stop_may_name_every_bot(fleet):
    fleet.add()
    reply = fleet.call("goto", GOTO, OPERATOR, bot="all")
    assert not reply["ok"] and "stop" in reply["error"]


def test_a_stop_for_one_bot_leaves_the_other_running(fleet, sessions):
    fleet.add()
    fleet.add()
    hold(sessions, "default", "mcbot2")
    running = {
        bot_id: job_of(fleet.call("goto", GOTO, OPERATOR, bot=bot_id))
        for bot_id in ("default", "mcbot2")
    }
    for bot_id in running:
        until(lambda b=bot_id: is_running(sessions[b][0]))
    assert fleet.call("stop", {}, OPERATOR, bot="mcbot2")["ok"]
    finished(fleet, "mcbot2", running["mcbot2"]["id"], "cancelled")
    assert fleet.status("default")["job"]["id"] == running["default"]["id"]
    assert fleet.status("default")["job"]["state"] == "running"


def test_the_trial_is_set_for_the_bot_named(fleet, sessions):
    fleet.add()
    fleet.add()
    assert fleet.trial({"heal": True}, bot="mcbot2")["ok"]
    assert [t[0] for t in sessions["mcbot2"][0].trials] == [{"heal": True}]
    assert sessions["default"][0].trials == []


# --- what the bots are, listed -------------------------------------------------------


def test_the_bots_are_listed_with_what_each_is_doing(fleet, sessions):
    fleet.add()
    fleet.add()
    hold(sessions, "mcbot2")
    job_of(fleet.call("goto", GOTO, OPERATOR, bot="mcbot2"))
    until(lambda: is_running(sessions["mcbot2"][0]))
    rows = {row["id"]: row for row in fleet.bots()}
    assert rows["default"] == {
        "id": "default",
        "name": "MCBot",
        "session": "ready",
        "job": None,
        "default": True,
        "chat_mode": "talker",
    }
    assert rows["mcbot2"]["job"] == "goto" and rows["mcbot2"]["default"] is False
    assert rows["mcbot2"]["name"] == "MCBot2"
    assert rows["mcbot2"]["chat_mode"] == "talker"


# --- chat ----------------------------------------------------------------------------


def lines(fleet, bot_id):
    return fleet.member(bot_id).talker.lines


def test_every_bot_hears_the_chat_and_the_first_answers_what_names_nobody(fleet):
    fleet.add()
    fleet.add()
    fleet.hear(PLAYER, "come here")
    assert lines(fleet, "default") == [(PLAYER, "come here", True)]
    assert lines(fleet, "mcbot2") == [(PLAYER, "come here", False)]


def test_a_line_that_names_a_bot_is_for_that_bot(fleet):
    fleet.add()
    fleet.add()
    fleet.hear(PLAYER, "hello MCBot2")
    assert lines(fleet, "default")[0][2] is False  # MCBot is not MCBot2
    assert lines(fleet, "mcbot2")[0][2] is True


def test_a_line_naming_both_is_for_both(fleet):
    fleet.add()
    fleet.add()
    fleet.hear(PLAYER, "@MCBot and mcbot2, line up")
    assert [lines(fleet, b)[0][2] for b in ("default", "mcbot2")] == [True, True]


def test_a_bot_with_no_talker_does_not_stop_the_others_hearing(fleet):
    fleet.add()
    fleet.add()
    fleet.member("default").talker = None
    fleet.hear(PLAYER, "hi mcbot2")
    assert lines(fleet, "mcbot2") == [(PLAYER, "hi mcbot2", True)]


def test_a_talker_that_fails_does_not_stop_the_others_hearing(fleet):
    fleet.add()
    fleet.add()

    class Broken:
        def hear(self, actor, text, *, engaged=True):
            raise RuntimeError("down")

    fleet.member("default").talker = Broken()
    fleet.hear(PLAYER, "hi")
    assert lines(fleet, "mcbot2") == [(PLAYER, "hi", False)]


# --- isolation under a shared server -------------------------------------------------


def _says_back(fleet, bot_id):
    """The bot's host has reported the mod's respawn line in its events."""
    events = fleet.events(0, bot=bot_id)["events"]
    return any(e["type"] == "chat_out" for e in events)


def test_one_bot_dying_does_not_touch_the_other(fleet, sessions):
    fleet.add()
    fleet.add()
    sessions["default"][0].body_state = "dead"
    until(lambda: fleet.status("default")["session"] == "died")
    assert fleet.status("mcbot2")["session"] == "ready"
    sessions["default"][0].body_state = "ready"
    sessions["default"][0].notices.append(dict(RESPAWNED))  # the mod brought it back
    until(lambda: fleet.status("default")["session"] == "ready")
    assert not _says_back(fleet, "mcbot2")
    assert len(sessions["mcbot2"]) == 1 and sessions["mcbot2"][0].halts == 0


def test_two_bots_that_die_and_return_together_each_report_it_once(fleet, sessions):
    fleet.add()
    fleet.add()
    for bot_id in ("default", "mcbot2"):
        sessions[bot_id][0].body_state = "dead"
    for bot_id in ("default", "mcbot2"):
        until(lambda b=bot_id: fleet.status(b)["session"] == "died")
    for bot_id in ("default", "mcbot2"):
        sessions[bot_id][0].body_state = "ready"
        sessions[bot_id][0].notices.append(dict(RESPAWNED))
    for bot_id in ("default", "mcbot2"):
        until(lambda b=bot_id: _says_back(fleet, b))
        until(lambda b=bot_id: fleet.status(b)["session"] == "ready")
        assert len(sessions[bot_id]) == 1  # the same session, brought back
        said = [
            e for e in fleet.events(0, bot=bot_id)["events"] if e["type"] == "chat_out"
        ]
        assert len(said) == 1


def test_a_job_that_kills_one_bot_fails_only_that_bots_job(fleet, sessions):
    def die(snapshot):
        raise BodyDied("the body left its goto")

    fleet.add()
    fleet.add()
    hold(sessions, "default", "mcbot2")
    sessions["default"][0].outcomes["goto"] = die
    dying = job_of(fleet.call("goto", GOTO, OPERATOR, bot="default"))
    staying = job_of(fleet.call("goto", GOTO, OPERATOR, bot="mcbot2"))
    until(lambda: is_running(sessions["default"][0]))
    until(lambda: is_running(sessions["mcbot2"][0]))
    sessions["default"][0].end(
        sessions["default"][0].job(), "FAILED", reason="no_bodies"
    )
    finished(fleet, "default", dying["id"], "failed")
    assert fleet.status("mcbot2")["job"]["id"] == staying["id"]
    assert fleet.status("mcbot2")["job"]["state"] == "running"
    assert sessions["mcbot2"][0].jobs[0].status == "RUNNING"


def test_sessions_hold_their_own_bot_identity(fleet, sessions):
    fleet.add()
    fleet.add()
    assert fleet.member("default").host.bot["name"] == "MCBot"
    assert fleet.member("mcbot2").host.bot["name"] == "MCBot2"
    assert sessions["default"][0] is not sessions["mcbot2"][0]


# --- unified chat/event bus, chat modes and bot-to-bot -------------------------------


def test_fleet_events_aggregates_all_bots_and_records_chat_once(fleet):
    fleet.add()
    fleet.add()
    job = job_of(fleet.call("goto", GOTO, OPERATOR, bot="mcbot2"))
    finished(fleet, "mcbot2", job["id"])
    fleet.hear(PLAYER, "hello mcbot2")

    stream = fleet.events(0, bot="all")
    assert stream["latest"] >= len(stream["events"])
    chat_events = [e for e in stream["events"] if e["type"] == "chat_in"]
    assert len(chat_events) == 1
    assert chat_events[0]["data"]["text"] == "hello mcbot2"
    assert chat_events[0]["data"]["addressed"] == ["mcbot2"]
    job_events = [e for e in stream["events"] if e["type"] == "job_finished"]
    assert len(job_events) == 1
    assert job_events[0]["bot"] == "mcbot2"
    assert job_events[0]["bot_name"] == "MCBot2"

    # types and limit filters work on the fleet stream too
    only_chat = fleet.events(0, bot="all", types={"chat_in"}, limit=1)
    assert [e["type"] for e in only_chat["events"]] == ["chat_in"]


def test_fleet_events_long_poll_wakes_only_on_matching_type(fleet):
    fleet.add()
    start = fleet.events(0, bot="all")["latest"]
    got = []

    def waiter():
        got.append(fleet.events(start, wait=5.0, bot="all", types={"chat_in"}))

    thread = threading.Thread(target=waiter)
    thread.start()
    time.sleep(0.05)
    # Non-chat event should NOT wake the chat waiter
    job = job_of(fleet.call("goto", GOTO, OPERATOR, bot="default"))
    finished(fleet, "default", job["id"])
    time.sleep(0.05)
    assert got == []
    # Now chat arrives and wakes it
    fleet.hear(PLAYER, "wake up")
    thread.join(5.0)
    assert len(got) == 1
    assert [e["type"] for e in got[0]["events"]] == ["chat_in"]
    assert got[0]["events"][0]["data"]["text"] == "wake up"


def test_chat_is_recorded_even_when_talker_missing_or_external(fleet, sessions):
    fleet.add()
    fleet.add()
    fleet.member("default").talker = None
    assert fleet.set_chat_mode("mcbot2", "external") == {
        "id": "mcbot2",
        "name": "MCBot2",
        "chat_mode": "external",
    }
    fleet.hear(PLAYER, "hi mcbot2")

    # Talker on mcbot2 was NOT invoked in external mode
    assert lines(fleet, "mcbot2") == []
    # Both hosts recorded chat_in in their own event streams
    for bot_id in ("default", "mcbot2"):
        chat = fleet.events(0, bot=bot_id, types={"chat_in"})["events"]
        assert len(chat) == 1
        assert chat[0]["data"]["text"] == "hi mcbot2"
        assert chat[0]["data"]["actor"]["name"] == "Steve"


def test_stop_in_chat_still_works_in_external_mode(fleet, sessions):
    fleet.add()
    hold(sessions, "default")
    job = job_of(fleet.call("goto", GOTO, OPERATOR, bot="default"))
    until(lambda: is_running(sessions["default"][0]))
    fleet.set_chat_mode("default", "external")

    fleet.hear(PLAYER, "stop")
    finished(fleet, "default", job["id"], "cancelled")
    assert lines(fleet, "default") == []  # talker stayed silent
    # Chat line was still recorded so the external agent sees why it stopped
    chat = fleet.events(0, bot="default", types={"chat_in"})["events"]
    assert any(e["data"]["text"] == "stop" for e in chat)


def test_chat_mode_validation_and_unknown_bot(fleet):
    fleet.add()
    with pytest.raises(ValueError, match="chat_mode"):
        fleet.set_chat_mode("default", "telepathy")
    with pytest.raises(HostError, match="No bot mcbot9"):
        fleet.set_chat_mode("mcbot9", "external")


def test_bot_speech_is_mirrored_to_other_bots_without_echoing_or_looping(fleet):
    fleet.add()
    fleet.add()
    fleet.add()

    # Public say from default reaches mcbot2 and mcbot3 as bot chat_in, not default
    assert fleet.call("say", {"text": "found iron"}, OPERATOR, bot="default")["ok"]
    assert fleet.flush_relay(5.0)
    assert fleet.events(0, bot="default", types={"chat_in"})["events"] == []
    for peer in ("mcbot2", "mcbot3"):
        heard = fleet.events(0, bot=peer, types={"chat_in"})["events"]
        assert len(heard) == 1
        assert heard[0]["data"]["text"] == "found iron"
        assert heard[0]["data"]["actor"]["source"] == "bot"
        assert heard[0]["data"]["actor"]["name"] == "MCBot"
        assert heard[0]["data"]["from_bot"] == "default"
        assert heard[0]["data"]["channel"] == "bot"
        # Talker was NOT auto-triggered (no bot-to-bot LLM ping-pong)
        assert lines(fleet, peer) == []

    # Bot-to-bot whisper reaches ONLY the named bot
    assert fleet.call(
        "say", {"text": "cover left", "to": "MCBot2"}, OPERATOR, bot="default"
    )["ok"]
    assert fleet.flush_relay(5.0)
    m2 = fleet.events(0, bot="mcbot2", types={"chat_in"})["events"]
    m3 = fleet.events(0, bot="mcbot3", types={"chat_in"})["events"]
    assert len(m2) == 2 and m2[1]["data"]["text"] == "cover left"
    assert m2[1]["data"]["channel"] == "bot_whisper"
    assert len(m3) == 1

    # Whisper to a human player is NOT mirrored to other bots
    assert fleet.call(
        "say", {"text": "secret for steve", "to": "Steve"}, OPERATOR, bot="default"
    )["ok"]
    assert fleet.flush_relay(5.0)
    assert len(fleet.events(0, bot="mcbot2", types={"chat_in"})["events"]) == 2
    assert len(fleet.events(0, bot="mcbot3", types={"chat_in"})["events"]) == 1


# --- team coordination, directives, team_say, and group chat -------------------------


def test_tactic_intent_updates_live_directive_without_cancelling_running_job(
    fleet, sessions
):
    fleet.add()
    hold(sessions, "default")
    job = job_of(fleet.call("goto", GOTO, OPERATOR, bot="default"))
    until(lambda: is_running(sessions["default"][0]))

    reply = fleet.call(
        "tactic",
        {"mode": "focus", "target": "Bob", "reason": "finish him"},
        OPERATOR,
        bot="default",
    )
    assert reply["ok"] is True
    assert reply["result"]["tactic"]["mode"] == "focus"
    assert reply["result"]["tactic"]["target"] == "Bob"

    # Running job is STILL running (not cancelled!)
    status = fleet.status("default")
    assert status["job"]["id"] == job["id"]
    assert status["job"]["state"] == "running"
    assert status["tactic"]["mode"] == "focus"

    # Reading tactic with empty args returns current directive
    read = fleet.call("tactic", {}, OPERATOR, bot="default")
    assert read["ok"] and read["result"]["tactic"]["target"] == "Bob"

    # Event emitted
    tactics = fleet.events(0, bot="default", types={"tactic"})["events"]
    assert len(tactics) == 1 and tactics[0]["data"]["mode"] == "focus"


def test_team_say_and_team_status_are_strictly_isolated_between_opposing_teams(
    fleet, sessions
):
    fleet.add()  # MCBot
    fleet.add()  # MCBot2
    fleet.add()  # MCBot3
    fleet.set_teams(
        {"red": ["MCBot", "MCBot2", "Ann"], "blue": ["MCBot3", "Bob"]},
        arena="crossroads",
        mode="teams",
        match_id="m-1",
    )
    fleet.team_plan("red", "Focus Bob first", by="coordinator")
    fleet.team_plan("blue", "Split and kite", by="coordinator")

    # MCBot (red) sends team_say -> whispers Ann (human), delivers team chat_in
    # to MCBot2 (bot teammate), NEVER leaks to MCBot3 or Bob (blue)!
    reply = fleet.call("team_say", {"text": "Focus Bob now!"}, OPERATOR, bot="default")
    assert reply["ok"] is True
    assert reply["result"]["team"] == "red"
    assert sessions["default"][0].said == [("[red] Focus Bob now!", "Ann")]

    m2_chat = fleet.events(0, bot="mcbot2", types={"chat_in"})["events"]
    assert len(m2_chat) == 1
    assert m2_chat[0]["data"]["channel"] == "team"
    assert m2_chat[0]["data"]["team"] == "red"
    assert m2_chat[0]["data"]["text"] == "Focus Bob now!"
    # Blue bot received ZERO chat_in events from Red's team_say
    assert fleet.events(0, bot="mcbot3", types={"chat_in"})["events"] == []
    assert fleet.events(0, bot="default", types={"chat_in"})["events"] == []

    # team_status returns only that bot's own team
    red_status = fleet.call("team_status", {}, OPERATOR, bot="mcbot2")["result"]
    blue_status = fleet.call("team_status", {}, OPERATOR, bot="mcbot3")["result"]
    assert red_status["team"] == "red" and red_status["plan"] == "Focus Bob first"
    assert [m["text"] for m in red_status["recent_messages"]] == ["Focus Bob now!"]
    assert blue_status["team"] == "blue" and blue_status["plan"] == "Split and kite"
    assert blue_status["recent_messages"] == []

    # Clearing teams resets directives back to auto
    fleet.call("tactic", {"mode": "split"}, OPERATOR, bot="default")
    fleet.clear_teams(match_id="m-1")
    assert fleet.status("default")["tactic"]["mode"] == "auto"


def test_team_say_speaks_publicly_in_spectated_match_without_leaking_to_enemy_bots(
    fleet, sessions
):
    fleet.add()  # MCBot
    fleet.add()  # MCBot2
    fleet.add()  # MCBot3
    fleet.set_teams(
        {"red": ["MCBot", "MCBot2"], "blue": ["MCBot3"]},
        arena="crossroads",
        mode="teams",
        match_id="m-2",
    )

    reply = fleet.call("team_say", {"text": "Flanking right!"}, OPERATOR, bot="default")
    assert reply["ok"] is True
    # No opposing humans -> visible in public chat for spectators with [red] tag
    assert sessions["default"][0].said == [("[red] Flanking right!", None)]
    # Still delivered ONLY to same-team bot MCBot2, NOT mirrored to enemy MCBot3!
    m2_chat = fleet.events(0, bot="mcbot2", types={"chat_in"})["events"]
    assert len(m2_chat) == 1 and m2_chat[0]["data"]["channel"] == "team"
    assert fleet.events(0, bot="mcbot3", types={"chat_in"})["events"] == []


def test_group_addressing_engages_all_bots_in_fleet(fleet):
    fleet.add()  # MCBot
    fleet.add()  # MCBot2
    fleet.hear(PLAYER, "everyone grab some wood")
    until(
        lambda: len(lines(fleet, "default")) == 1 and len(lines(fleet, "mcbot2")) == 1
    )
    assert lines(fleet, "default")[0][2] is True
    assert lines(fleet, "mcbot2")[0][2] is True


def test_multi_bot_handoff_runs_async_talkers_sequentially_and_team_say_falls_back(
    fleet, sessions
):
    fleet.add()
    fleet.add()
    order = []

    class AsyncTalker:
        def __init__(self, tag):
            self.tag = tag
            self.done = threading.Event()

        def hear(self, actor, text, *, engaged=True):
            order.append((self.tag, engaged))
            self.done.set()

        def wait_idle(self, timeout=5.0):
            return self.done.wait(timeout)

    fleet.member("default").talker = AsyncTalker("first")
    fleet.member("mcbot2").talker = AsyncTalker("second")

    fleet.hear(PLAYER, "MCBot and MCBot2 split up")
    until(lambda: len(order) == 2)
    assert order == [("first", True), ("second", True)]

    # team_say without active teams falls back to public say
    res = fleet.team_say("default", "Hello all!")
    assert res["team"] is None and res["delivered_to"] == ["public"]
    assert ("Hello all!", None) in sessions["default"][0].said


# --- integration regressions: restart, match start, removal, team chat routing -------


class Coordinator:
    """A fake team coordinator that claims every teammate line it is handed."""

    def __init__(self):
        self.heard = []
        self.teams_changed = []

    def on_team_chat(self, team, actor, text):
        self.heard.append((team, actor.name, text))
        return True

    def on_teams_changed(self, snap):
        self.teams_changed.append(snap)


def test_a_restarted_bot_keeps_its_chat_mode(fleet):
    fleet.add()
    fleet.add()
    fleet.set_chat_mode("default", "external")
    fleet.restart("default")
    assert fleet.chat_mode("default") == "external"
    assert fleet.bots()[0]["chat_mode"] == "external"
    modes = fleet.events(0, bot="default", types={"chat_mode"})["events"]
    assert [e["data"]["mode"] for e in modes] == ["external"]
    fleet.hear(PLAYER, "come here")  # addressed to the first bot by default
    assert lines(fleet, "default") == []  # the talker stays out of an external bot


def test_a_restarted_talker_bot_stays_in_talker_mode_without_a_mode_note(fleet):
    fleet.add()
    fleet.restart("default")
    assert fleet.chat_mode("default") == "talker"
    assert fleet.events(0, bot="default", types={"chat_mode"})["events"] == []


def test_setting_teams_starts_every_bot_on_a_clean_directive(fleet):
    fleet.add()
    fleet.add()
    for bot_id in ("default", "mcbot2"):
        reply = fleet.call(
            "tactic",
            {"mode": "focus", "target": "Bob", "ttl_s": 0},
            OPERATOR,
            bot=bot_id,
        )
        assert reply["ok"], reply
    fleet.set_teams({"red": ["MCBot"], "blue": ["MCBot2"]}, match_id="m-next")
    assert fleet.status("default")["tactic"]["mode"] == "auto"
    assert fleet.status("mcbot2")["tactic"]["mode"] == "auto"


def test_setting_teams_resets_directives_before_the_coordinator_hears(fleet):
    fleet.add()
    coordinator = Coordinator()
    seen = []
    coordinator.on_teams_changed = lambda snap: seen.append(
        fleet.status("default")["tactic"]["mode"]
    )
    fleet.attach_coordinator(coordinator)
    fleet.call("tactic", {"mode": "split", "ttl_s": 0}, OPERATOR, bot="default")
    fleet.set_teams({"red": ["MCBot"]})
    assert seen == ["auto"]


class MatchCoordinator:
    def __init__(self):
        self.heard = []

    def on_teams_changed(self, snap):
        self.heard.append(("teams", snap["match_id"], sorted(snap["teams"])))

    def on_teams_cleared(self):
        self.heard.append(("cleared",))

    def on_match_snapshot(self, arena, match):
        self.heard.append(("match", arena, match["wave"]))


def _in_the_mod(fleet, match_id, teams):
    """The arena mod teams the bots up by itself (SeriesBots.team)."""
    fleet._hub(
        lambda bridge: jobs_client.team_set(
            bridge, teams, arena="vault", mode="waves", match_id=match_id
        )
    )


def _hunting(match_id, wave=1):
    return {"match_id": match_id, "arena": "vault", "match": {"wave": wave}}


def test_the_coordinator_follows_the_matches_of_an_arena_series(fleet):
    fleet.add()
    coordinator = MatchCoordinator()
    fleet.attach_coordinator(coordinator)
    fleet.follow_match(None)
    assert coordinator.heard == []
    fleet.call("tactic", {"mode": "split", "ttl_s": 0}, OPERATOR, bot="default")
    _in_the_mod(fleet, "m-1", {"coop": ["MCBot"]})
    fleet.follow_match(_hunting("m-1"))
    fleet.follow_match(_hunting("m-1", wave=2))
    assert coordinator.heard == [
        ("teams", "m-1", ["coop"]),
        ("match", "vault", 1),
        ("match", "vault", 2),
    ]
    assert fleet.status("default")["tactic"]["mode"] == "auto"
    # the next match of the series, seen without a look between the two
    _in_the_mod(fleet, "m-2", {"coop": ["MCBot"]})
    fleet.follow_match(_hunting("m-2"))
    assert coordinator.heard[3:] == [("teams", "m-2", ["coop"]), ("match", "vault", 1)]
    fleet._hub(lambda bridge: jobs_client.team_clear(bridge, "m-2"))
    fleet.follow_match(None)
    fleet.follow_match(None)
    assert coordinator.heard[5:] == [("cleared",)]
    updates = fleet.events(0, bot="all", types={"team_update"})["events"]
    assert [sorted(e["data"]["teams"]) for e in updates] == [["coop"], ["coop"], []]


def test_teams_set_since_the_followed_match_are_left_alone(fleet):
    fleet.add()
    coordinator = MatchCoordinator()
    _in_the_mod(fleet, "m-1", {"coop": ["MCBot"]})
    fleet.attach_coordinator(coordinator)
    fleet.follow_match(_hunting("m-1"))
    fleet.set_teams({"red": ["MCBot"]})
    fleet.follow_match(None)
    assert ("cleared",) not in coordinator.heard


def test_a_match_whose_teams_cannot_be_read_yet_is_followed_later(fleet):
    coordinator = MatchCoordinator()
    fleet.attach_coordinator(coordinator)
    with pytest.raises(HostError):
        fleet.follow_match(_hunting("m-1"))  # no bot to ask through
    fleet.add()
    _in_the_mod(fleet, "m-1", {"coop": ["MCBot"]})
    fleet.follow_match(_hunting("m-1"))
    assert coordinator.heard[0] == ("teams", "m-1", ["coop"])


def test_team_say_between_two_teams_without_a_mode_is_never_public(fleet, sessions):
    fleet.add()
    fleet.add()
    fleet.set_teams({"red": ["MCBot", "Ann"], "blue": ["MCBot2", "Bob"]})
    reply = fleet.team_say("default", "Push mid")
    assert sessions["default"][0].said == [("[red] Push mid", "Ann")]
    assert "public" not in reply["delivered_to"]


def test_team_say_on_a_single_team_without_a_mode_is_coop_and_public(fleet, sessions):
    fleet.add()
    fleet.add()
    fleet.set_teams({"red": ["MCBot", "MCBot2", "Ann"]})
    reply = fleet.team_say("default", "Wood here")
    assert sessions["default"][0].said == [("Wood here", None)]
    assert "public" in reply["delivered_to"]


def test_a_teamed_players_group_call_engages_only_their_own_bots(fleet):
    fleet.add()  # MCBot (red)
    fleet.add()  # MCBot2 (red)
    fleet.add()  # MCBot3 (blue)
    fleet.set_teams(
        {"red": ["MCBot", "MCBot2", "Steve"], "blue": ["MCBot3", "Bob"]}, mode="teams"
    )
    fleet.hear(PLAYER, "team regroup")
    until(lambda: len(lines(fleet, "mcbot2")) == 1)
    assert lines(fleet, "default") == [(PLAYER, "team regroup", True)]
    assert lines(fleet, "mcbot2") == [(PLAYER, "team regroup", True)]
    assert lines(fleet, "mcbot3") == [(PLAYER, "team regroup", False)]
    chat = fleet.events(0, bot="all", types={"chat_in"})["events"]
    assert chat[-1]["data"]["addressed"] == ["default", "mcbot2"]


def test_a_group_call_from_a_player_on_no_team_still_engages_every_bot(fleet):
    fleet.add()
    fleet.add()
    fleet.set_teams({"red": ["MCBot"], "blue": ["MCBot2"]}, mode="teams")
    fleet.hear(PLAYER, "everyone grab some wood")  # Steve is on no team
    until(lambda: len(lines(fleet, "mcbot2")) == 1)
    assert lines(fleet, "default")[0][2] is True
    assert lines(fleet, "mcbot2")[0][2] is True


def test_a_teamed_line_naming_a_bot_goes_to_that_bot_not_the_coordinator(fleet):
    fleet.add()
    fleet.add()
    coordinator = Coordinator()
    fleet.attach_coordinator(coordinator)
    fleet.set_teams({"red": ["MCBot", "MCBot2", "Steve"]}, mode="teams")
    fleet.hear(PLAYER, "MCBot gather wood")
    assert coordinator.heard == []
    assert lines(fleet, "default") == [(PLAYER, "MCBot gather wood", True)]
    assert lines(fleet, "mcbot2") == [(PLAYER, "MCBot gather wood", False)]


def test_a_teamed_group_call_and_callout_still_go_to_the_coordinator(fleet):
    fleet.add()
    fleet.add()
    fleet.add()
    coordinator = Coordinator()
    fleet.attach_coordinator(coordinator)
    fleet.set_teams(
        {"red": ["MCBot", "MCBot2", "Steve"], "blue": ["MCBot3"]}, mode="teams"
    )
    fleet.hear(PLAYER, "team regroup")
    fleet.hear(PLAYER, "enemy on the left")
    assert coordinator.heard == [
        ("red", "Steve", "team regroup"),
        ("red", "Steve", "enemy on the left"),
    ]
    assert lines(fleet, "default") == [] and lines(fleet, "mcbot2") == []
    # The enemy bot is not engaged by red's group call.
    assert [line[2] for line in lines(fleet, "mcbot3")] == [False, False]


def test_two_bots_speaking_at_once_do_not_deadlock_on_each_others_host(monkeypatch):
    """Host listeners run under the emitting host's lock; mirroring one bot's speech
    into a sibling must never take the sibling's lock from there (AB/BA deadlock)."""
    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    both_speaking = threading.Barrier(2, timeout=2)

    def factory(bot_id):
        bot = {"id": bot_id, "name": bot_name_for(bot_id)}
        host = Host(FakeSession, bot=bot, idle_s=0.01)
        fired = []

        def hold_until_both_speak(event):
            # Runs before the fleet's listener, while this host holds its lock.
            if event["type"] == "chat_out" and not fired:
                fired.append(True)
                both_speaking.wait()

        host.subscribe(hold_until_both_speak)
        return Member(bot_id, bot, host, talker=None, stop=[])

    fleet = Fleet(factory, limit=2)
    fleet.add()
    fleet.add()
    speakers = [
        threading.Thread(
            target=fleet.member(bot_id).host.note,
            args=("chat_out", {"text": f"hi from {bot_id}", "to": None}),
            daemon=True,
        )
        for bot_id in ("default", "mcbot2")
    ]
    for thread in speakers:
        thread.start()
    for thread in speakers:
        thread.join(5)
    assert not any(t.is_alive() for t in speakers), "bots deadlocked on chat_out"
    assert fleet.flush_relay(5.0)
    for bot_id, other in (("default", "mcbot2"), ("mcbot2", "default")):
        heard = fleet.events(0, bot=bot_id, types={"chat_in"})["events"]
        assert [e["data"]["text"] for e in heard] == [f"hi from {other}"]
    fleet.shutdown()


def test_mirrored_speech_reaches_a_sibling_in_the_order_it_was_said(fleet):
    fleet.add()
    fleet.add()
    for n in range(20):
        fleet.member("default").host.note("chat_out", {"text": f"l{n}", "to": None})
    assert fleet.flush_relay(5.0)
    heard = fleet.events(0, bot="mcbot2", types={"chat_in"})["events"]
    assert [e["data"]["text"] for e in heard] == [f"l{n}" for n in range(20)]


def test_a_solo_team_is_marked_solo_on_the_book(fleet):
    fleet.add()
    fleet.add()
    snap = fleet.set_teams(
        {"red": ["MCBot"], "blue": ["MCBot2"]}, mode="teams", solo=["blue"]
    )
    assert snap["teams"]["blue"]["solo"] is True
    assert snap["teams"]["red"]["solo"] is False
    with pytest.raises(JobError) as refused:
        fleet.set_teams({"red": ["MCBot"]}, solo=["green"])
    assert refused.value.reason == "bad_request"


def test_set_teams_puts_the_roles_on_the_book(fleet):
    fleet.add()
    fleet.add()
    snap = fleet.set_teams(
        {"coop": ["MCBot", "MCBot2"]}, mode="waves", roles={"MCBot2": "medic"}
    )
    assert snap["teams"]["coop"]["roles"] == {"MCBot2": "medic"}


def test_the_fleet_reads_and_writes_the_teams_through_the_body(fleet, hub):
    fleet.add()
    fleet.set_teams({"red": ["MCBot", "Ann"]}, mode="teams")
    assert fleet.team_view().same_team("mcbot", "ANN")
    assert fleet.team_snapshot("red")["members"] == ["MCBot", "Ann"]
    assert fleet.team_snapshot("green") is None
    fleet.team_plan("red", "hold", by="coordinator")
    assert fleet.team_snapshot("red")["plan"] == "hold"
    kept = fleet.team_strategy("red", {"mode": "spread"}, by="coordinator")
    assert kept["strategy"]["mode"] == "spread"
    fleet.team_record("red", "Ann", "on me")
    fleet.team_record("nowhere", "Ann", "lost")  # refused: logged, not raised
    assert [m["sender"] for m in fleet.team_snapshot("red")["recent_messages"]] == [
        "Ann"
    ]
    assert "claims" not in fleet.team_status("default")
    assert fleet.clear_teams(match_id="other")["teams"] != {}
    assert fleet.clear_teams()["teams"] == {}
    assert fleet.team_view().team_names() == []


def test_the_teams_need_a_bot_to_ask_through(fleet):
    with pytest.raises(HostError, match="No bot"):
        fleet.set_teams({"red": ["Ann"]})
    assert fleet.team_view().team_names() == []


def test_the_hub_asks_the_next_bot_when_one_bots_body_does_not_know_it(fleet, hub):
    """The body routes a team op by the asking bot's body id: a bot whose id the body no
    longer holds answers wrong_identity, and the team book (the body's, not the bot's)
    must still be reachable through the next bot."""
    fleet.add()
    fleet.add()
    first, second = fleet._snapshot()[:2]

    def stale(fn):
        raise JobError("team_set", "wrong_identity")

    first.host.on_bridge = stale
    snap = fleet.set_teams({"red": ["MCBot", "MCBot2"]}, mode="teams")
    assert snap["teams"]["red"]["members"] == ["MCBot", "MCBot2"]
    assert second is not first


def test_the_hub_reports_the_refusal_when_no_bot_can_ask_for_it(fleet, hub):
    fleet.add()

    def stale(fn):
        raise JobError("team_set", "wrong_identity")

    for member in fleet._snapshot():
        member.host.on_bridge = stale
    with pytest.raises(JobError, match="wrong_identity"):
        fleet.set_teams({"red": ["MCBot"]})
