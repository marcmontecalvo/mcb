"""The dashboard's ``/api/lobby`` routes: a proxy to the mod's ``arena_lobby`` op."""

import pytest

from mclab import arena_lobby_api as api
from mclab.arena.client import ArenaError


class Client:
    def __init__(self, answer=None, error=None):
        self.answer, self.error, self.calls = answer, error, []

    def lobby(self, do, **fields):
        self.calls.append((do, fields))
        if self.error:
            raise self.error
        return self.answer


def test_the_state_is_the_mods():
    client = Client({"lobby": {"revision": 3, "phase": "open"}})
    assert api.state(lambda: client) == (200, {"revision": 3, "phase": "open"})
    assert client.calls == [("state", {})]


def test_an_action_goes_to_the_mod_as_its_player():
    client = Client({"ok": True, "message": "Ann joined.", "lobby": {}})
    request = {"actor": "Ann", "action": "join", "team": "red"}
    assert api.act(request, lambda: client) == (200, client.answer)
    assert client.calls == [
        ("act", {"player": "Ann", "payload": request, "operator": False})
    ]


def test_an_action_without_an_actor_is_the_operators_name_without_the_power():
    client = Client({"ok": True})
    api.act({"action": "reset"}, lambda: client)
    api.act({"action": "reset", "operator": True}, lambda: client)
    assert [c[1]["player"] for c in client.calls] == ["operator"] * 2
    assert [c[1]["operator"] for c in client.calls] == [False, True]


@pytest.mark.parametrize(
    ("code", "status"),
    [
        ("stale_revision", 409),
        ("frozen", 409),
        ("permission_denied", 403),
        ("team_full", 400),
    ],
)
def test_a_refused_action_has_its_status_code_and_revision(code, status):
    client = Client({"ok": False, "code": code, "message": "No.", "revision": 7})
    assert api.act({"action": "join"}, lambda: client) == (
        status,
        {"error": "No.", "code": code, "revision": 7},
    )


@pytest.mark.parametrize("reason", ["server_not_running", "unreachable", "timeout"])
def test_an_arena_server_that_does_not_answer_is_a_503(reason):
    client = Client(error=ArenaError(reason, "no bridge"))
    status, body = api.state(lambda: client)
    assert status == 503 and body["code"] == "arena_unavailable"
    assert api.act({"action": "join"}, lambda: client)[0] == 503


def test_a_request_the_mod_rejects_is_a_400():
    client = Client(error=ArenaError("bad_request", "action must be text"))
    assert api.act({"action": 3}, lambda: client) == (
        400,
        {"error": "action must be text", "code": "bad_request"},
    )
