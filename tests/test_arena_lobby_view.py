"""The lobby's state on its way to the mod, which words and draws everything."""

from __future__ import annotations

import json

import pytest

from mclab.arena_lobby import ArenaLobby
from mclab.arena_lobby_view import LobbySender


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


class Wire:
    """Records what the mod was sent; can fail on demand."""

    def __init__(self):
        self.sent = []
        self.fail = 0

    def __call__(self, **fields):
        if self.fail:
            self.fail -= 1
            raise OSError("mod unreachable")
        self.sent.append(fields)
        return {"ok": True}


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def lobby(tmp_path, clock):
    return ArenaLobby(
        state_path=tmp_path / "arena-lobby.json", runtime_dir=tmp_path, clock=clock
    )


@pytest.fixture
def wire():
    return Wire()


@pytest.fixture
def sender(wire, lobby):
    return LobbySender(wire, lobby)


def test_every_send_carries_the_whole_state_as_plain_json(sender, wire, lobby):
    lobby.join("Ann", "red")
    assert sender.publish()
    assert wire.sent == [{"state": lobby.snapshot()}]
    assert json.loads(json.dumps(wire.sent[0])) == wire.sent[0]


def test_an_answer_goes_with_the_state_it_is_about(sender, wire, lobby):
    lobby.join("Ann", "red")
    show = {"Ann": {"screen": "teams"}}
    assert sender.publish(show=show)
    bar = {"Ann": {"text": "Saved.", "color": "green"}}
    assert sender.publish(close=["Ann"], actionbar=bar, saved=["Ann"])
    state = lobby.snapshot()
    assert wire.sent == [
        {"state": state, "show": show},
        {"state": state, "close": ["Ann"], "actionbar": bar, "saved": ["Ann"]},
    ]


def test_an_idle_tick_sends_nothing(sender, wire, lobby):
    sender.tick()
    sender.tick()
    assert len(wire.sent) == 1
    sender.publish()
    sender.tick()
    assert len(wire.sent) == 2


def test_a_tick_sends_any_change_of_the_lobby(sender, wire, lobby):
    sender.tick()
    for change in (
        lambda: lobby.join("Ann", "red"),
        lambda: lobby.watch("Bob"),  # spectators change no revision
        lambda: lobby.ready("Ann"),  # nor does a ready vote
        lambda: lobby.leave("Bob"),
    ):
        before = len(wire.sent)
        change()
        sender.tick()
        sender.tick()
        assert len(wire.sent) == before + 1
        assert wire.sent[-1] == {"state": lobby.snapshot()}


def test_the_countdown_is_sent_each_second_and_not_each_poll(
    sender, wire, lobby, clock
):
    lobby.join("Ann", "red")
    lobby.join("Bob", "blue")
    lobby.ready("Ann")
    lobby.ready("Bob")
    assert lobby.snapshot()["phase"] == "countdown"
    seconds = []
    for _ in range(12):
        before = len(wire.sent)
        sender.tick()
        if len(wire.sent) > before:
            seconds.append(wire.sent[-1]["state"]["countdown_remaining_s"])
        clock.now += 0.25
    assert seconds == [5.0, 4.0, 3.0]


def test_a_failed_send_is_logged_and_sent_again_by_the_next_tick(
    sender, wire, lobby, caplog
):
    wire.fail = 1
    assert not sender.publish()
    assert "will retry" in caplog.text
    sender.tick()
    sender.tick()
    assert wire.sent == [{"state": lobby.snapshot()}]


def test_closes_action_bars_and_saves_that_failed_go_with_the_next_send(sender, wire):
    wire.fail = 2
    bar = {"text": "Everyone is ready!", "color": "green"}
    sender.publish(close=["Ann"], actionbar={"Ann": bar}, saved=["Ann"])
    # a screen that never opened isn't opened late, over whatever they do by then
    sender.publish(close=["Ann", "Bob"], show={"Bob": {"screen": "home"}})
    sender.tick()
    (sent,) = wire.sent
    assert sent["close"] == ["Ann", "Bob"]
    assert sent["actionbar"] == {"Ann": bar} and sent["saved"] == ["Ann"]
    assert "show" not in sent
    sender.publish()
    assert set(wire.sent[-1]) == {"state"}


def test_a_lobby_that_cannot_be_read_is_survived_and_keeps_what_waits(
    sender, wire, lobby, monkeypatch, caplog
):
    def broken():
        raise OSError("disk")

    with monkeypatch.context() as patch:
        patch.setattr(lobby, "snapshot", broken)
        sender.tick()
        assert not sender.publish(close=["Ann"])
    assert wire.sent == [] and "could not be read" in caplog.text
    sender.tick()
    assert wire.sent == [{"state": lobby.snapshot(), "close": ["Ann"]}]
