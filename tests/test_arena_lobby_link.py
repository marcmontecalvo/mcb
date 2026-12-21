"""The arena host's side of the lobby: reports, orders and matches for the mod."""

import threading

import pytest

from mclab import arena_lobby_link
from mclab.arena.client import ArenaError
from mclab.arena_lobby_link import LobbyLink
from mclab.companion_host import HostError
from mclab.companion_names import BotNames


class Clock:
    def __init__(self):
        self.now = 100.0

    def __call__(self):
        return self.now


class Fleet:
    def __init__(self, **sessions):
        self.sessions = sessions or {"default": "ready"}
        self.names = {bot: ("MCBot" + bot[5:]) for bot in self.sessions}
        self.names["default"] = "MCBot"
        self.calls = []
        self.refuse = {}

    def bots(self):
        return [
            {"id": bot, "name": self.names[bot], "session": session}
            for bot, session in self.sessions.items()
        ]

    def _do(self, what, bot):
        self.calls.append((what, bot))
        if bot in self.refuse:
            raise self.refuse[bot]

    def add(self, bot):
        self._do("add", bot)
        self.sessions[bot] = "ready"
        self.names[bot] = "named"

    def restart(self, bot):
        self._do("restart", bot)

    def remove(self, bot):
        self._do("remove", bot)
        del self.sessions[bot]


class Lobby:
    """The mod's ``arena_lobby`` op: answers reports with what a test puts there."""

    def __init__(self):
        self.id = "L1"
        self.orders = []
        self.match = None
        self.calls = []
        self.errors = []

    def lobby(self, do, **fields):
        self.calls.append((do, fields))
        if self.errors:
            raise self.errors.pop(0)
        if do != "fleet":
            return {"accepted": True}
        out = {"lobby": self.id, "orders": list(self.orders)}
        if self.match:
            out["match"] = self.match
        return out

    def reports(self):
        return [fields for do, fields in self.calls if do == "fleet"]


class Later:
    """Work the link starts on another thread, run when the test says so."""

    def __init__(self):
        self.waiting = []

    def __call__(self, work, name):
        self.waiting.append(work)

    def run(self):
        while self.waiting:
            self.waiting.pop(0)()


@pytest.fixture
def made(tmp_path):
    class Made:
        fleet, lobby, clock, later = Fleet(), Lobby(), Clock(), Later()
        runtime = tmp_path
        played = []

        def play(self, config):
            self.played.append(config)
            return {"winner": "red"}

    made = Made()
    made.played = []
    made.link = LobbyLink(
        made.fleet,
        tmp_path,
        client_factory=lambda: made.lobby,
        play=lambda config: made.play(config),
        clock=made.clock,
        spawn=made.later,
        retry_s=0,
    )
    return made


def order(seq, do, bot, name=None):
    return {"seq": seq, "do": do, "id": bot, "name": name}


def test_a_report_says_which_bots_are_ready_and_which_were_renamed(made):
    made.fleet.sessions["mcbot2"] = "restarting"
    made.fleet.names["mcbot2"] = "Rex"
    BotNames({"mcbot2": "Rex"}).save(made.runtime)
    made.link.step()
    assert made.lobby.calls == [
        (
            "fleet",
            {
                "lobby": "",
                "done": 0,
                "names": {"mcbot2": "Rex"},
                "bots": [
                    {"id": "default", "ready": True},
                    {"id": "mcbot2", "ready": False},
                ],
            },
        )
    ]


def test_it_reports_when_something_changed_when_woken_and_every_few_seconds(made):
    made.link.step()
    made.link.step()
    # the lobby's id is news to report the first time it is heard
    assert [r["lobby"] for r in made.lobby.reports()] == ["", "L1"]
    made.link.step()
    assert len(made.lobby.calls) == 2
    made.link.wake()
    made.link.step()
    assert len(made.lobby.calls) == 3
    made.fleet.sessions["default"] = "down"
    made.link.step()
    assert len(made.lobby.calls) == 4
    made.clock.now += arena_lobby_link.REPORT_S
    made.link.step()
    assert len(made.lobby.calls) == 5


def test_an_order_is_carried_out_once_and_reported_done(made):
    made.lobby.orders = [order(1, "add", "mcbot2", "MCBot2")]
    made.link.step()
    made.link.step()  # the mod repeats an order until it is reported done
    made.later.run()
    assert made.fleet.calls == [("add", "mcbot2")]
    made.lobby.orders = []
    made.link.step()
    last = made.lobby.reports()[-1]
    assert (last["lobby"], last["done"]) == ("L1", 1)
    assert {"id": "mcbot2", "ready": True} in last["bots"]


def test_an_orders_name_is_written_down_before_the_bot_comes(made):
    seen = []
    made.fleet.add = lambda bot: seen.append(BotNames.load(made.runtime).renamed)
    made.lobby.orders = [order(1, "add", "mcbot2", "Rex")]
    made.link.step()
    made.later.run()
    assert seen == [{"mcbot2": "Rex"}]


def test_adding_a_bot_that_is_here_under_another_name_restarts_it(made):
    made.lobby.orders = [
        order(1, "add", "default", "Rex"),
        order(2, "add", "default", "MCBot"),
    ]
    made.link.step()
    made.later.run()
    assert made.fleet.calls == [("restart", "default")]
    assert BotNames.load(made.runtime).renamed == {}


def test_restarting_a_bot_that_is_gone_adds_it_and_removing_one_is_quiet(made):
    made.lobby.orders = [
        order(1, "restart", "mcbot2", "MCBot2"),
        order(2, "remove", "mcbot2"),
        order(3, "remove", "mcbot3"),
    ]
    made.link.step()
    made.later.run()
    assert made.fleet.calls == [("add", "mcbot2"), ("remove", "mcbot2")]


def test_a_bot_that_could_not_come_is_reported_with_the_reason(made):
    made.fleet.refuse["mcbot2"] = HostError("A server holds at most 8 bots")
    made.lobby.orders = [order(1, "add", "mcbot2", "MCBot2")]
    made.link.step()
    made.later.run()
    made.link.step()
    last = made.lobby.reports()[-1]
    assert last["done"] == 1
    assert last["bots"][-1] == {
        "id": "mcbot2",
        "ready": False,
        "error": "A server holds at most 8 bots",
    }
    # the next order for it starts afresh
    made.lobby.orders = [order(2, "remove", "mcbot2")]
    made.link.wake()
    made.link.step()
    made.later.run()
    made.link.step()
    assert [b["id"] for b in made.lobby.reports()[-1]["bots"]] == ["default"]


def test_a_name_that_is_taken_is_an_orders_failure(made):
    made.lobby.orders = [order(1, "add", "mcbot2", "MCBot")]
    made.link.step()
    made.later.run()
    made.link.step()
    assert "already" in made.lobby.reports()[-1]["bots"][-1]["error"]
    assert made.fleet.calls == []


def test_a_new_lobby_starts_the_orders_over(made):
    made.lobby.orders = [order(1, "add", "mcbot2", "MCBot2")]
    made.link.step()
    made.later.run()
    made.lobby.id = "L2"  # the arena server restarted: its orders count from 1 again
    made.lobby.orders = [order(1, "remove", "mcbot2")]
    made.link.step()
    made.link.step()
    assert made.lobby.reports()[-1]["done"] == 0
    made.later.run()
    assert made.fleet.calls == [("add", "mcbot2"), ("remove", "mcbot2")]
    made.link.step()
    assert made.lobby.reports()[-1]["done"] == 1


def test_an_old_lobbys_order_does_not_count_for_the_new_one(made):
    made.lobby.orders = [order(7, "add", "mcbot2", "MCBot2")]
    made.link.step()
    work = made.later.waiting.pop()
    real_add = made.fleet.add

    def add(bot):  # the server restarts while the bot is being added
        made.lobby.id, made.lobby.orders = "L2", []
        made.link.wake()
        made.link.step()
        real_add(bot)

    made.fleet.add = add
    work()
    made.link.step()
    assert made.lobby.reports()[-1]["done"] == 0


def test_a_match_is_played_once_and_its_results_are_sent_before_it_is_let_go(made):
    made.lobby.match = {"id": "L1-1", "config": {"map": "crossroads"}}
    made.link.step()
    made.link.wake()
    made.link.step()
    assert made.lobby.reports()[-1]["match"] == "L1-1"
    assert len(made.later.waiting) == 1
    made.later.run()
    assert made.played == [{"map": "crossroads"}]
    assert made.lobby.calls[-1] == (
        "complete",
        {"match": "L1-1", "recap": {"winner": "red"}},
    )
    made.lobby.match = None
    made.link.step()
    assert "match" not in made.lobby.reports()[-1]


def test_a_match_that_could_not_run_says_why(made):
    def play(config):
        raise RuntimeError("the arena was busy")

    made.play = play
    made.lobby.match = {"id": "L1-1", "config": {}}
    made.link.step()
    made.later.run()
    assert made.lobby.calls[-1] == (
        "fail",
        {"match": "L1-1", "detail": "the arena was busy"},
    )


def test_a_failure_without_a_message_names_its_kind(made):
    def play(config):
        raise KeyError()

    made.play = play
    made.lobby.match = {"id": "L1-1", "config": {}}
    made.link.step()
    made.later.run()
    assert made.lobby.calls[-1][1]["detail"] == "KeyError"


def test_results_are_sent_again_while_the_server_does_not_answer(made):
    made.lobby.match = {"id": "L1-1", "config": {}}
    made.link.step()
    made.lobby.errors = [ArenaError("unreachable"), ArenaError("timeout")]
    made.later.run()
    assert [do for do, _ in made.lobby.calls] == ["fleet"] + ["complete"] * 3


def test_results_the_mod_refuses_are_not_sent_again(made):
    made.lobby.match = {"id": "L1-1", "config": {}}
    made.link.step()
    made.lobby.errors = [ArenaError("bad_request", "recap")]
    made.later.run()
    assert [do for do, _ in made.lobby.calls] == ["fleet", "complete"]


def test_results_are_given_up_after_a_few_tries_and_the_next_match_can_run(made):
    made.lobby.match = {"id": "L1-1", "config": {}}
    made.link.step()
    made.lobby.errors = [ArenaError("unreachable")] * arena_lobby_link.RESULT_TRIES
    made.later.run()
    assert len(made.lobby.calls) == 1 + arena_lobby_link.RESULT_TRIES
    made.lobby.match = {"id": "L2-1", "config": {}}
    made.link.wake()
    made.link.step()
    made.later.run()
    assert len(made.played) == 2


def test_a_server_that_is_down_is_asked_again_later(made):
    made.lobby.errors = [ArenaError("server_not_running")]
    made.link.step()
    made.link.step()
    assert len(made.lobby.calls) == 1
    made.clock.now += arena_lobby_link.REPORT_S
    made.link.step()
    assert len(made.lobby.calls) == 2


def test_the_loop_reports_on_its_own_thread_and_stops(tmp_path):
    heard = threading.Event()

    class Told(Lobby):
        def lobby(self, do, **fields):
            heard.set()
            return super().lobby(do, **fields)

    lobby = Told()
    link = LobbyLink(
        Fleet(), tmp_path, client_factory=lambda: lobby, play=lambda config: {}
    )
    link.start()
    assert heard.wait(5)
    link.stop()
    assert not link.running


def test_a_step_that_breaks_does_not_end_the_loop(tmp_path):
    asked = threading.Semaphore(0)

    class Broken(Fleet):
        def bots(self):
            asked.release()
            raise RuntimeError("boom")

    link = LobbyLink(
        Broken(), tmp_path, client_factory=Lobby, play=lambda config: {}, poll_s=0.01
    )
    link.start()
    assert asked.acquire(timeout=5) and asked.acquire(timeout=5)
    link.stop()
