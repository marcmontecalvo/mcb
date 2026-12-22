"""The dashboard's live view of an arena match: where every player is, how they are
doing and what they carry (mclab.play_runs.arena_live, GET /api/arena/live)."""

import pytest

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
    return pr.arena_live(client=Client(bridge))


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
