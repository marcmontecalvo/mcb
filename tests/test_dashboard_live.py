"""The dashboard's live map: where every player on a server is, how they are doing and
what they carry (mclab.dashboard_live.players, GET /api/live), and the ground around
them (surface, GET /api/surface)."""

import json

import pytest

from mclab import dashboard_live as dl
from mclab import paths
from mclab import play_runs as pr
from mclab.arena.client import ArenaError


class Bridge:
    """The body bridge's ``/players`` and ``/state?body=`` answers, fixed."""

    def __init__(self, players, states=None, error=None):
        self.players, self.states, self.error = players, states or {}, error
        self.asked = []

    def get(self, path):
        self.asked.append(path)
        if self.error:
            raise self.error
        if path == "/players":
            return {"players": self.players}
        name = path.split("body=", 1)[1]
        if name not in self.states:
            raise ArenaError("http_404", "unknown body")
        return self.states[name]


class Client:
    def __init__(self, bridge):
        self.transport = bridge

    def online(self):
        return {p["name"].lower(): p for p in self.transport.get("/players")["players"]}


def player(name, *, fake=True, at=(1.0, 64.0, 2.0), **more):
    return {
        "name": name,
        "fake": fake,
        "position": list(at),
        "dimension": "minecraft:overworld",
        "mode": "survival",
        "alive": True,
        **more,
    }


def live(bridge):
    return dl.players("arena", client=Client(bridge))


def test_everyone_online_is_listed_with_position_and_the_bots_marked():
    answer = live(Bridge([player("Ann", fake=False, at=(3, 70, -4)), player("MCBot")]))
    assert answer["note"] is None
    by_name = {p["name"]: p for p in answer["players"]}
    assert by_name["Ann"]["bot"] is False and by_name["Ann"]["position"] == [3, 70, -4]
    assert by_name["MCBot"]["bot"] is True
    assert by_name["MCBot"]["alive"] is True and by_name["MCBot"]["mode"] == "survival"


def test_people_come_first_then_bots_each_by_name():
    answer = live(Bridge([player("zed"), player("Bo", fake=False), player("Al")]))
    assert [p["name"] for p in answer["players"]] == ["Bo", "Al", "zed"]


def test_a_bot_reports_its_health_food_and_what_it_carries():
    state = {
        "health": 14.0,
        "food": 18,
        "inventory": [
            {"slot": 0, "item": "minecraft:iron_sword", "count": 1, "damage": 5},
            {"slot": 36, "item": "minecraft:iron_boots", "count": 1},
            {"slot": 1, "item": "minecraft:arrow", "count": 12},
        ],
    }
    bridge = Bridge([player("MCBot")], {"MCBot": state})
    bot = live(bridge)["players"][0]
    assert (bot["health"], bot["food"]) == (14.0, 18)
    assert bot["inventory"][0] == {
        "slot": 0,
        "item": "iron_sword",
        "count": 1,
        "damage": 5,
    }
    assert bot["inventory"][2]["item"] == "arrow" and bot["inventory"][2]["count"] == 12
    assert "/state?body=MCBot" in bridge.asked


def test_a_person_has_no_inventory_to_read_and_is_not_asked_for_one():
    bridge = Bridge([player("Ann", fake=False)])
    person = live(bridge)["players"][0]
    assert person["inventory"] is None and person["health"] is None
    assert bridge.asked == ["/players"]


def test_a_body_that_cannot_be_read_still_shows_where_it_is():
    bot = live(Bridge([player("MCBot")]))["players"][0]  # /state says 404
    assert bot["position"] == [1.0, 64.0, 2.0] and bot["inventory"] is None


def test_a_stopped_arena_server_is_an_empty_list_and_a_plain_note():
    error = ArenaError("server_not_running", "no server state file")
    answer = live(Bridge([], error=error))
    assert answer["players"] == []
    assert "not running" in answer["note"]


def test_an_unreachable_bridge_is_a_note_not_an_error():
    answer = live(Bridge([], error=ArenaError("unreachable", "port 8800")))
    assert answer["players"] == [] and "port 8800" in answer["note"]


@pytest.mark.parametrize(
    "state", [{}, {"inventory": "garbage"}, {"inventory": [1, None]}]
)
def test_a_malformed_state_is_tolerated(state):
    bot = live(Bridge([player("MCBot")], {"MCBot": state}))["players"][0]
    assert bot["inventory"] in (None, [])


def test_a_player_name_that_cannot_join_a_match_is_left_out():
    answer = live(Bridge([player(".Bedrock"), player("Ann")]))
    assert [p["name"] for p in answer["players"]] == ["Ann"]


def test_a_bot_the_name_book_knows_is_read_even_when_the_server_does_not_flag_it(
    monkeypatch,
):
    class Names:
        def is_bot(self, name):
            return name == "MCBot"

    monkeypatch.setattr(pr, "bot_names", lambda *a, **k: Names())
    bridge = Bridge(
        [player("MCBot", fake=False)], {"MCBot": {"health": 14.0, "food": 18}}
    )
    bot = live(bridge)["players"][0]
    assert bot["bot"] is True and bot["health"] == 14.0 and bot["food"] == 18
    assert "/state?body=MCBot" in bridge.asked


def test_health_food_and_gear_come_from_the_servers_roster_when_it_carries_them():
    roster = player(
        "MCBot",
        health=17.5,
        food=18,
        inventory=[
            {"slot": 0, "item": "minecraft:diamond_sword", "count": 1, "damage": 3}
        ],
    )
    bridge = Bridge([roster])
    row = live(bridge)["players"][0]
    assert row["health"] == 17.5 and row["food"] == 18
    assert row["inventory"] == [
        {"slot": 0, "item": "diamond_sword", "count": 1, "damage": 3}
    ]
    assert bridge.asked == ["/players"]  # no /state read needed


# --- every server of the lab page ------------------------------------------------


@pytest.mark.parametrize("server", ["lab", "play", "arena"])
def test_each_server_of_the_page_is_asked_about_its_own_players(server, monkeypatch):
    monkeypatch.setattr(dl, "client_for", lambda s: Client(Bridge([player(f"on_{s}")])))
    answer = dl.players(server)
    assert answer["server"] == server
    assert [p["name"] for p in answer["players"]] == [f"on_{server}"]


def test_a_server_the_page_does_not_have_is_refused():
    with pytest.raises(ValueError, match="Unknown server"):
        dl.players("../etc")
    with pytest.raises(ValueError, match="Unknown server"):
        dl.surface("", {})


def instance(tmp_path, name, port, token):
    where = paths.InstancePaths(
        name, tmp_path / f"{name}.json", tmp_path / name, tmp_path / name, "lock"
    )
    paths.write_json(where.config_file, {"bridge_port": port})
    paths.write_json(where.state, {"token": token})
    return where


def test_the_lab_is_the_instance_this_dashboard_runs_on(tmp_path, monkeypatch):
    monkeypatch.setattr(paths, "INSTANCE", instance(tmp_path, "mine", 8816, "mine"))
    made = {n: instance(tmp_path, n, 8700 + i, n) for i, n in enumerate(pr.SERVERS)}
    monkeypatch.setattr(pr, "instance_for", lambda server: server)
    monkeypatch.setattr(paths, "instance_paths", lambda name, root=None: made[name])
    lab = dl.client_for("lab").transport
    assert (lab.port, lab.token, lab.timeout) == (8816, "mine", dl.TIMEOUT_S)
    assert dl.client_for("play").transport.token == "play"
    assert dl.client_for("arena").transport.token == "arena"


def test_a_server_that_was_never_started_is_a_note(tmp_path, monkeypatch):
    where = instance(tmp_path, "mine", 8816, "x")
    where.state.unlink()
    monkeypatch.setattr(paths, "INSTANCE", where)
    assert dl.players("lab")["note"] == "The lab server is not running."
    assert dl.surface("lab", {})["note"] == "The lab server is not running."


# --- the ground --------------------------------------------------------------------


class Ground:
    def __init__(self, answer):
        self.answer, self.asked, self.transport = answer, [], self

    def get(self, path):
        self.asked.append(path)
        if isinstance(self.answer, Exception):
            raise self.answer
        return self.answer


def test_the_ground_is_what_the_bridge_paints_for_the_area_asked_for():
    ground = Ground({"cells": 2, "data": "AAAA"})
    asked = {"x": "-64", "z": "0", "cells": "128", "dimension": "minecraft:the_nether"}
    answer = dl.surface("play", {**asked, "y": "", "token": "no"}, client=ground)
    assert answer == {"server": "play", "ground": ground.answer, "note": None}
    assert ground.asked == [
        "/surface?dimension=minecraft%3Athe_nether&x=-64&z=0&cells=128"
    ]


@pytest.mark.parametrize(
    ("reason", "says"),
    [
        ("http_404", "older mod"),
        ("http_503", "too busy"),
        ("http_400", "http_400"),
        ("unreachable", "does not answer"),
    ],
)
def test_no_ground_is_a_note_that_says_why(reason, says):
    answer = dl.surface("lab", {"x": "0"}, client=Ground(ArenaError(reason, "why")))
    assert answer["ground"] is None and says in answer["note"]


def test_the_routes_pass_the_server_and_the_area_on(monkeypatch):
    import threading
    import urllib.error
    import urllib.request
    from http.server import ThreadingHTTPServer

    from mclab import dashboard

    seen = []
    monkeypatch.setattr(
        dl, "client_for", lambda s: seen.append(s) or Ground({"players": []})
    )
    monkeypatch.setattr(Ground, "online", lambda self: {}, raising=False)
    handler = dashboard.handler(object())
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as http:
        threading.Thread(target=http.serve_forever, daemon=True).start()
        base = f"http://127.0.0.1:{http.server_port}"

        def get(path):
            with urllib.request.urlopen(base + path, timeout=10) as reply:
                return json.loads(reply.read())

        try:
            assert get("/api/live?server=play")["server"] == "play"
            ground = get("/api/surface?server=lab&x=1&z=2&cells=16")
            assert ground["ground"] == {"players": []}
            assert seen == ["play", "lab"]
            with pytest.raises(urllib.error.HTTPError) as refused:
                get("/api/live")
            assert refused.value.code == 400
        finally:
            http.shutdown()
            handler.events.close()
