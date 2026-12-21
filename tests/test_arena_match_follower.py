"""The match the mod's series play, read for the fleet (its coordinator)."""

import threading

import pytest
from fake_wire import over_the_wire

from mclab.arena.client import ArenaError
from mclab.arena_match_follower import MatchFollower
from mclab.companion_host import HostError

MATCH = {"match_id": "m-1", "arena": "vault", "match": {"state": "running"}}


class Mod:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.asked = []
        self.seen = threading.Semaphore(0)

    def series(self, do, **fields):
        self.asked.append((do, fields))
        answer = self.answers.pop(0) if self.answers else None
        self.seen.release()
        if isinstance(answer, Exception):
            raise answer
        return over_the_wire({"hunting": answer})


class Fleet:
    def __init__(self):
        self.followed = []
        self.refuse = None

    def follow_match(self, hunting):
        if self.refuse is not None:
            raise self.refuse
        self.followed.append(hunting)


def follower(mod, fleet, **more):
    return MatchFollower(fleet, client_factory=lambda: mod, **more)


def test_a_match_is_handed_on_and_read_again_until_it_is_over():
    mod, fleet = Mod(MATCH, None), Fleet()
    follow = follower(mod, fleet)
    assert follow.step() is True
    assert follow.step() is False
    assert fleet.followed == [MATCH, None]
    assert mod.asked == [("hunting", {})] * 2


@pytest.mark.parametrize("where", ["server", "fleet"])
def test_an_answer_still_owed_is_asked_for_again_and_said_once(where, caplog):
    fleet = Fleet()
    down = ArenaError("unreachable", "not up")
    mod = Mod(down, down, None) if where == "server" else Mod(MATCH, MATCH, None)
    if where == "fleet":
        fleet.refuse = HostError("No bot is running; add one first")
    follow = follower(mod, fleet)
    with caplog.at_level("INFO", logger="mclab.arena_match_follower"):
        assert follow.step() is True
        assert follow.step() is True
    assert len(caplog.records) == 1
    fleet.refuse = None
    assert follow.step() is False


def test_a_fault_does_not_end_the_following():
    mod, fleet = Mod(MATCH, None), Fleet()
    fleet.refuse = KeyError("teams")
    follow = follower(mod, fleet)
    assert follow.step() is True
    fleet.refuse = None
    assert follow.step() is False


def test_a_fault_that_stays_is_logged_once(caplog):
    mod, fleet = Mod(MATCH, MATCH, MATCH), Fleet()
    follow = follower(mod, fleet)
    fleet.refuse = RuntimeError("odd")
    assert [follow.step() for _ in range(3)] == [True] * 3
    assert len(caplog.records) == 1


def test_it_looks_at_the_start_while_a_match_is_on_and_when_woken():
    mod, fleet = Mod(MATCH, MATCH, None), Fleet()
    follow = follower(mod, fleet, poll_s=0.01)
    follow.start()
    try:
        for _ in range(3):
            assert mod.seen.acquire(timeout=5)
        assert not mod.seen.acquire(timeout=0.1)  # nothing on: nothing asked
        follow.wake()
        assert mod.seen.acquire(timeout=5)
    finally:
        follow.stop()
    assert not follow._loop.is_alive()
