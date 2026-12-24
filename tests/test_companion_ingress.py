import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from mclab import companion_ingress
from mclab.companion_ingress import Ingress
from mclab.companion_intents import Actor

BOT = {"name": "MCBot"}
UUID = "11111111-2222-3333-4444-555555555555"


class FakeHost:
    def __init__(self):
        self.calls = []
        self.results = {}
        self.heard = []

    def hear(self, actor, text, route=None, *, channel="public"):
        self.heard.append((actor, text, route, channel))

    def call(self, intent, args, actor, *, key=None):
        self.calls.append((intent, args, actor))
        return self.results.get(intent, {"ok": True, "result": {}})

    def tells(self):
        return [(a["to"], a["text"]) for i, a, _ in self.calls if i == "say"]

    def non_say(self):
        return [c for c in self.calls if c[0] != "say"]


class FakeChat:
    def __init__(self):
        self.events, self.launches = [], []

    def handle(self, kind, data):
        self.events.append((kind, data))

    def sync(self, launch_id):
        self.launches.append(launch_id)

    def flush(self, timeout):
        self.events.append(("flush", None))
        return True


class Source:
    """events_source(after) -> batch; scripted batches, records the cursors asked."""

    def __init__(self, *batches):
        self.batches = list(batches)
        self.asked = []

    def __call__(self, after):
        self.asked.append(after)
        if not self.batches:
            return {"latest_sequence": 0, "gap": False, "events": []}
        item = self.batches.pop(0)
        if isinstance(item, Exception):
            raise item
        return item


def batch(events=(), latest=None, gap=False, launch_id="L1"):
    events = list(events)
    if latest is None:
        latest = events[-1]["sequence"] if events else 0
    return {
        "latest_sequence": latest,
        "gap": gap,
        "launch_id": launch_id,
        "events": events,
    }


def command(seq, sub, **data):
    return {
        "sequence": seq,
        "type": "player_command",
        "data": {
            "command": sub,
            "player_uuid": UUID,
            "player_name": "Owner",
            "position": [1.5, 64.0, -3.5],
            **data,
        },
    }


def make(*batches, host=None, players=None):
    host, chat = host or FakeHost(), FakeChat()
    source = Source(batch(latest=10), *batches)
    ingress = Ingress(host, source, bot=BOT, players=players, chat=chat)
    ingress.poll_once()  # the head: nothing replayed
    return ingress, host, chat, source


def test_starts_at_the_head_and_never_replays():
    host = FakeHost()
    old = batch([command(9, "stop")], latest=9)
    source = Source(old, batch([command(10, "status")]))
    ingress = Ingress(host, source, bot=BOT)
    ingress.poll_once()
    assert host.calls == [] and source.asked == [2**62]
    ingress.poll_once()
    assert source.asked[1] == 9
    assert [c[0] for c in host.non_say()] == ["status"]


def test_cursor_advances_and_events_are_handled_once():
    ingress, host, _, source = make(
        batch([command(11, "stop")], latest=11), batch([], latest=11)
    )
    ingress.poll_once()
    ingress.poll_once()
    assert source.asked[1:] == [10, 11]
    assert len(host.non_say()) == 1


def test_non_matching_events_are_skipped_but_advance():
    noise = {"sequence": 11, "type": "sample", "data": {}}
    ingress, host, _, source = make(batch([noise], latest=15), batch())
    ingress.poll_once()
    ingress.poll_once()
    assert host.calls == [] and source.asked[-1] == 15


def test_gap_is_logged_and_events_still_handled(capsys):
    ingress, host, _, _ = make(batch([command(900, "stop")], gap=True))
    ingress.poll_once()
    assert ingress.gaps == 1 and "gap" in capsys.readouterr().out
    assert [c[0] for c in host.non_say()] == ["stop"]


def test_relaunch_restarts_the_cursor():
    ingress, host, _, source = make(
        batch([], latest=3, launch_id="L2"),
        batch([command(1, "stop")], latest=1, launch_id="L2"),
    )
    ingress.poll_once()
    assert source.asked[1:] == [10, 0]
    assert [c[0] for c in host.non_say()] == ["stop"]
    assert ingress.cursor == 1


def test_stop_command_to_a_host_of_one_bot():
    ingress, host, _, _ = make(batch([command(11, "stop")]))
    ingress.poll_once()
    intent, args, actor = host.non_say()[0]
    assert (intent, args) == ("stop", {})
    assert actor == Actor("command", "Owner", UUID, (1.5, 64.0, -3.5))
    assert host.tells() == [("Owner", "Stopped.")]
    assert host.calls[-1][2].source == "api"


class Crew(FakeHost):
    """A host of several companions: remembers which one each call named."""

    def __init__(self, **companions):
        super().__init__()
        self.here = companions
        self.routes = []

    def companions(self):
        return dict(self.here)

    def call(self, intent, args, actor, *, key=None, bot=None):
        if intent != "say":
            self.routes.append((intent, bot))
        return super().call(intent, args, actor, key=key)


def crew(*events, **companions):
    """The host and what the player was told, after these events."""
    host = Crew(**(companions or {"default": "Fern", "mcbot2": "Moss"}))
    ingress, _, _, _ = make(batch(events), host=host)
    ingress.poll_once()
    return host


@pytest.mark.parametrize("bot", ["Moss", "moss", "mcbot2"])
def test_stop_reaches_the_companion_it_names(bot):
    host = crew(command(11, "stop", bot=bot))
    assert host.routes == [("stop", "mcbot2")]
    assert host.tells() == [("Owner", "Stopped Moss.")]


def test_stop_all_reaches_every_companion():
    host = crew(command(11, "stop", bot="all"))
    assert host.routes == [("stop", "all")]
    assert host.tells() == [("Owner", "Stopped Fern, Moss.")]


def test_a_bare_stop_with_several_companions_stops_none_and_asks_which():
    host = crew(command(11, "stop"))
    assert host.routes == []
    assert host.tells() == [
        ("Owner", "Which companion? /mcb stop <Fern|Moss> or /mcb stop all.")
    ]


def test_a_stop_the_game_already_asked_about_is_left_alone():
    host = crew(command(11, "stop", asked=True, stopped=[]))
    assert host.routes == [] and host.tells() == []


def test_a_bare_stop_follows_the_one_the_game_stopped():
    # one body in the world, though a second companion is still coming in
    host = crew(command(11, "stop", asked=False, stopped=["Moss"]))
    assert host.routes == [("stop", "mcbot2")]


def test_a_stop_the_game_answered_is_not_answered_twice():
    for data in ({"bot": "Moss"}, {"bot": "all"}):
        host = crew(command(11, "stop", stopped=["Moss"], asked=False, **data))
        assert len(host.routes) == 1 and host.tells() == []


def test_a_refused_stop_is_told_even_when_the_game_answered():
    host = Crew(default="Fern", mcbot2="Moss")
    host.results["stop"] = {"ok": False, "error": "not allowed"}
    ingress, _, _, _ = make(
        batch([command(11, "stop", bot="Moss", stopped=["Moss"])]), host=host
    )
    ingress.poll_once()
    assert host.tells() == [("Owner", "Can't do that: not allowed")]


@pytest.mark.parametrize("bot", ["Reed", 7, ""])
def test_a_stop_for_nobody_here_stops_nobody(bot):
    host = crew(command(11, "stop", bot=bot))
    assert host.routes == []
    assert host.tells() == [
        ("Owner", f"Can't do that: no companion {bot}; here: Fern, Moss")
    ]


def test_a_bare_stop_reaches_the_only_companion():
    host = crew(command(11, "stop"), mcbot2="Moss")
    assert host.routes == [("stop", "mcbot2")]
    assert host.tells() == [("Owner", "Stopped Moss.")]


def test_a_stop_with_no_companion_here_is_told():
    host = Crew()
    ingress, _, _, _ = make(batch([command(11, "stop")]), host=host)
    ingress.poll_once()
    assert host.routes == []
    assert host.tells() == [("Owner", "Can't do that: no companion is here")]


def test_other_commands_still_reach_the_first_companion():
    assert crew(command(11, "status")).routes == [("status", None)]


def test_stop_error_is_told():
    host = FakeHost()
    host.results["stop"] = {"ok": False, "error": "not allowed"}
    ingress, host, _, _ = make(batch([command(11, "stop")]), host=host)
    ingress.poll_once()
    assert host.tells() == [("Owner", "Can't do that: not allowed")]


def test_status_tells_the_explanation():
    host = FakeHost()
    host.results["status"] = {"ok": True, "result": {"explanation": "Mining at 1 2 3"}}
    ingress, host, _, _ = make(batch([command(11, "status")]), host=host)
    ingress.poll_once()
    assert host.tells() == [("Owner", "Mining at 1 2 3")]


def test_status_without_an_explanation():
    ingress, host, _, _ = make(batch([command(11, "status")]))
    ingress.poll_once()
    assert host.tells() == [("Owner", "Status is not available.")]


def test_goto():
    host = FakeHost()
    host.results["goto"] = {"ok": True, "result": {"job": {"id": "j-ab12"}}}
    ingress, host, _, _ = make(
        batch([command(11, "goto", x=10, y=64, z=-5)]), host=host
    )
    ingress.poll_once()
    assert host.non_say()[0][:2] == ("goto", {"x": 10, "y": 64, "z": -5})
    assert host.tells() == [("Owner", "Started job j-ab12: goto 10 64 -5")]


def test_gather():
    host = FakeHost()
    host.results["gather"] = {"ok": True, "result": {"job": {"id": "j-1"}}}
    ingress, host, _, _ = make(
        batch([command(11, "gather", item="oak_log", count=16)]), host=host
    )
    ingress.poll_once()
    assert host.non_say()[0][:2] == ("gather", {"item": "oak_log", "count": 16})
    assert host.tells() == [("Owner", "Started job j-1: gather 16 oak_log")]


def test_build():
    host = FakeHost()
    host.results["build"] = {"ok": True, "result": {"job": {"id": "j-2"}}}
    ingress, host, _, _ = make(batch([command(11, "build", name="hut")]), host=host)
    ingress.poll_once()
    assert host.non_say()[0][:2] == ("build", {"template": "hut"})
    assert host.tells() == [("Owner", "Started job j-2: build hut")]


def test_device():
    sent = command(11, "device", name="iron_door", action="open")
    ingress, host, _, _ = make(batch([sent, command(12, "device", name="iron_door")]))
    ingress.poll_once()
    asked = [call[:2] for call in host.non_say()]
    assert asked == [("device", {"device": "iron_door", "do": "open"})]
    assert [text for _, text in host.tells()] == [
        "Started: open iron_door",
        "Can't do that: device needs a name and what to do.",
    ]


def test_job_without_an_id_still_acknowledges():
    ingress, host, _, _ = make(batch([command(11, "build", name="hut")]))
    ingress.poll_once()
    assert host.tells() == [("Owner", "Started: build hut")]


def test_validation_error_is_told_briefly():
    host = FakeHost()
    host.results["gather"] = {"ok": False, "error": "item must be " + "x" * 400}
    ingress, host, _, _ = make(
        batch([command(11, "gather", item="??", count=1)]), host=host
    )
    ingress.poll_once()
    (_, text) = host.tells()[0]
    assert text.startswith("Can't do that: item must be") and len(text) <= 256


def test_ask_goes_to_the_fleet_without_a_reply():
    ingress, host, _, _ = make(batch([command(11, "ask", text="what now?")]))
    ingress.poll_once()
    assert host.calls == []
    ((actor, text, route, channel),) = host.heard
    assert text == "what now?" and actor.source == "command" and channel == "ask"
    assert actor.name == "Owner" and actor.uuid == UUID


def attacking(*words, players=("flamingchicken", "Owner", "MCBot"), **extra):
    """The call and tells for one /mcb attack typed with ``words`` as the target."""
    host = FakeHost()
    host.results["attack"] = {"ok": True, "result": {"job": {"id": "j-9"}}}
    ingress, host, _, _ = make(
        batch([command(11, "attack", target=words[0], **extra)]),
        host=host,
        players=lambda: list(players) if players is not None else None,
    )
    ingress.poll_once()
    return host.non_say(), host.tells()


def test_attack_a_word_that_names_an_online_player_attacks_that_player():
    calls, tells = attacking("FlamingChicken")
    assert calls[0][:2] == ("attack", {"player": "flamingchicken"})
    assert tells == [("Owner", "Started job j-9: attack flamingchicken")]


def test_attack_a_word_that_is_not_a_player_is_a_mob_type():
    calls, tells = attacking("zombie")
    assert calls[0][:2] == ("attack", {"mob": "zombie"})
    assert tells == [("Owner", "Started job j-9: attack zombie")]


@pytest.mark.parametrize("word", ["hostile", "nearest_hostile", "HOSTILES"])
def test_attack_hostile_means_the_nearest_hostile(word):
    calls, tells = attacking(word)
    assert calls[0][:2] == ("attack", {"nearest_hostile": True})
    assert tells == [("Owner", "Started job j-9: attack the nearest hostile")]


def test_attack_arena_hunts_the_match_the_bot_stands_in():
    calls, tells = attacking("Arena")
    assert calls[0][:2] == ("attack", {"arena": True})
    assert tells == [("Owner", "Started job j-9: attack every wave mob in the arena")]


def test_attack_with_a_weapon_passes_it_on():
    calls, tells = attacking("flamingchicken", weapon="iron_sword")
    assert calls[0][:2] == (
        "attack",
        {"player": "flamingchicken", "weapon": "iron_sword"},
    )
    assert tells[0][1].endswith("attack flamingchicken with iron_sword")


def test_a_player_wins_over_a_mob_of_the_same_name_and_a_missing_roster_means_a_mob():
    calls, _ = attacking("zombie", players=("Zombie",))
    assert calls[0][:2] == ("attack", {"player": "Zombie"})
    calls, _ = attacking("flamingchicken", players=None)
    assert calls[0][:2] == ("attack", {"mob": "flamingchicken"})


def test_attack_without_a_target_is_refused_before_the_host():
    ingress, host, _, _ = make(batch([command(11, "attack")]))
    ingress.poll_once()
    assert host.non_say() == []
    assert host.tells() == [("Owner", "Can't do that: attack needs a target.")]


def test_a_refused_attack_tells_the_player_why():
    host = FakeHost()
    host.results["attack"] = {"ok": False, "error": "Not allowed: may not attack"}
    ingress, host, _, _ = make(
        batch([command(11, "attack", target="Alex")]),
        host=host,
        players=lambda: ["Alex"],
    )
    ingress.poll_once()
    assert host.tells() == [("Owner", "Can't do that: Not allowed: may not attack")]


def test_defense_shows_the_settings_and_changes_them():
    host = FakeHost()
    shown = {
        "floor_health": 6, "floor_hearts": 3.0, "threat_radius": 12,
        "ally_radius": 32, "base_radius": 64,
    }  # fmt: skip
    host.results["defense"] = {"ok": True, "result": {"defense": shown}}
    ingress, host, _, _ = make(
        batch(
            [
                command(11, "defense"),
                command(12, "defense", floor_hearts=4.5),
                command(13, "defense", threat_radius=16),
            ]
        ),
        host=host,
    )
    ingress.poll_once()
    assert [c[:2] for c in host.non_say()] == [
        ("defense", {}),
        ("defense", {"floor_hearts": 4.5}),
        ("defense", {"threat_radius": 16}),
    ]
    text = host.tells()[0][1]
    assert "3 hearts" in text and "12 blocks" in text


def test_defense_ignores_settings_that_are_not_numbers():
    ingress, host, _, _ = make(batch([command(11, "defense", floor_hearts="lots")]))
    ingress.poll_once()
    assert host.non_say() == []
    assert host.tells()[0][1].startswith("Can't do that")


def test_the_players_source_lists_the_online_names(bridge):
    port, seen = bridge
    names = companion_ingress.bridge_players_source(
        port=lambda: port, token=lambda: "tok"
    )
    assert names() == ["Owner", "flamingchicken"]
    assert seen[-1] == ("/players?after=0", "Bearer tok")
    down = companion_ingress.bridge_players_source(port=lambda: 1, token=lambda: "t")
    assert down() is None


def test_unknown_subcommand_and_missing_fields():
    ingress, host, _, _ = make(
        batch(
            [
                command(11, "dance"),
                command(12, "goto", x=1),
                command(13, "ask"),
                {"sequence": 14, "type": "player_command", "data": {"command": "stop"}},
            ]
        )
    )
    ingress.poll_once()
    assert host.non_say() == [] and host.heard == []
    assert host.tells()[0] == ("Owner", "Unknown command.")
    assert host.tells()[1][1].startswith("Can't do that")


def test_chat_line_goes_to_the_fleet():
    event = {
        "sequence": 11,
        "type": "player_chat",
        "data": {
            "player_name": "Kid",
            "player_uuid": "u-kid",
            "text": "MCBot come here",
            "position": {"x": 1, "y": 2, "z": 3},
            "stopped": ["default"],
        },
    }
    ingress, host, _, _ = make(batch([event]))
    ingress.poll_once()
    ((actor, text, route, channel),) = host.heard
    assert actor == Actor("chat", "Kid", "u-kid", (1.0, 2.0, 3.0))
    assert text == "MCBot come here" and host.calls == []
    assert route["stopped"] == ["default"] and channel == "public"


def test_the_mods_chat_events_go_to_the_chat_link():
    events = [
        {"sequence": n, "type": kind, "data": {"n": n}}
        for n, kind in enumerate(("chat_tool", "chat_turn", "bot_said"), 11)
    ]
    ingress, host, chat, _ = make(batch(events))
    ingress.poll_once()
    assert [kind for kind, _ in chat.events] == ["chat_tool", "chat_turn", "bot_said"]
    assert chat.events[0][1] == {"n": 11}
    assert host.calls == [] and host.heard == []


def test_a_stop_comes_after_the_orders_asked_for_before_it():
    said = {"player_name": "Ann", "text": "stop", "stopped": ["default"]}
    events = [
        {"sequence": 11, "type": "chat_tool", "data": {}},
        {"sequence": 12, "type": "player_chat", "data": said},
        {"sequence": 13, "type": "player_chat", "data": {**said, "stopped": []}},
    ]
    ingress, host, chat, _ = make(batch(events))
    order = []
    host.hear = lambda *a, **k: order.append(len(chat.events))
    ingress.poll_once()
    assert [kind for kind, _ in chat.events] == ["chat_tool", "flush"]
    assert order == [2, 2]  # the order was handed in before the stop was


def test_the_loop_keeps_the_mods_chat_set_up():
    chat = FakeChat()
    source = Source(batch(latest=5), batch(launch_id="L2"), batch(launch_id="L2"))
    ingress = Ingress(FakeHost(), source, bot=BOT, poll_s=0.01, chat=chat)
    ingress.start()
    try:
        deadline = time.monotonic() + 5
        while "L2" not in chat.launches:
            assert time.monotonic() < deadline
            time.sleep(0.005)
    finally:
        ingress.stop()
    assert chat.launches[0] == "L1"


def test_chat_without_text_or_name_is_ignored():
    events = [
        {"sequence": 11, "type": "player_chat", "data": {"player_name": "Kid"}},
        {"sequence": 12, "type": "player_chat", "data": {"text": "hi"}},
        {"sequence": 13, "type": "player_chat", "data": "junk"},
    ]
    ingress, host, _, _ = make(batch(events))
    ingress.poll_once()
    assert host.heard == []


def test_a_raising_host_does_not_stop_the_batch():
    class Boom(FakeHost):
        def call(self, intent, args, actor, *, key=None):
            if intent == "stop":
                raise RuntimeError("x")
            return super().call(intent, args, actor)

    ingress, host, _, _ = make(
        batch([command(11, "stop"), command(12, "status")]), host=Boom()
    )
    ingress.poll_once()
    assert ("Owner", "Something went wrong.") in host.tells()
    assert [c[0] for c in host.non_say()] == ["status"]


def test_bad_position_is_dropped():
    event = command(11, "stop")
    event["data"]["position"] = "here"
    ingress, host, _, _ = make(batch([event]))
    ingress.poll_once()
    assert host.non_say()[0][2].position is None


def test_run_loop_survives_source_errors(capsys):
    host = FakeHost()
    seen = threading.Event()
    stopper = threading.Event()

    class Flaky(Source):
        def __call__(self, after):
            if not self.batches:
                seen.set()
            return super().__call__(after)

    source = Flaky(
        OSError("down"),
        batch(latest=5),
        OSError("down"),
        OSError("down"),
        batch([command(6, "stop")]),
    )
    ingress = Ingress(host, source, bot=BOT, poll_s=0.01)
    ingress.start()
    try:
        assert seen.wait(5)
        stopper.wait(0.1)
    finally:
        ingress.stop()
    out = capsys.readouterr().out
    assert out.count("OSError") == 2  # once per streak: a repeat is not logged
    assert [c[0] for c in host.non_say()] == ["stop"]
    assert not ingress._thread.is_alive()


# --- the real HTTP source -------------------------------------------------------


@pytest.fixture
def bridge():
    seen = []

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            seen.append((self.path, self.headers.get("Authorization")))
            if self.path.startswith("/big"):
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b"x" * 9_000_000)
                return
            if self.path.startswith("/players"):
                roster = {"players": [{"name": "Owner"}, {"name": "flamingchicken"}]}
                body = json.dumps(roster).encode()
            else:
                body = json.dumps(
                    {"latest_sequence": 4, "gap": False, "events": [], "launch_id": "L"}
                ).encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield server.server_address[1], seen
    server.shutdown()
    server.server_close()


def test_bridge_source_sends_the_token_and_cursor(bridge):
    port, seen = bridge
    source = companion_ingress.bridge_events_source(
        port=lambda: port, token=lambda: "tok"
    )
    assert source(7)["latest_sequence"] == 4
    assert seen == [("/events?after=7", "Bearer tok")]


def test_bridge_source_errors_are_plain_oserrors(bridge):
    port, _ = bridge
    source = companion_ingress.bridge_events_source(
        port=lambda: port, token=lambda: "tok", path="/big"
    )
    with pytest.raises(OSError, match="byte limit"):
        source(1)
    down = companion_ingress.bridge_events_source(port=lambda: 1, token=lambda: "t")
    with pytest.raises(OSError):
        down(1)


def test_default_source_reads_instance_state(monkeypatch, bridge, tmp_path):
    port, seen = bridge
    from mclab import paths, server

    state = tmp_path / "supervisor.json"
    state.write_text(json.dumps({"token": "abc"}))
    monkeypatch.setattr(server, "STATE", state)
    monkeypatch.setattr(paths, "config", lambda: {"bridge_port": port})
    companion_ingress.bridge_events_source()(2)
    assert seen[0] == ("/events?after=2", "Bearer abc")


# --- the lobby's game menu -----------------------------------------------------


def test_the_lobbys_call_for_work_wakes_the_host_link():
    host = FakeHost()
    woken = []
    wanted = {"sequence": 11, "type": "arena_lobby_wanted", "data": {"work": "orders"}}
    ingress = companion_ingress.Ingress(
        host,
        Source(batch(latest=10), batch([wanted], latest=11)),
        bot=BOT,
        on_lobby_wanted=lambda: woken.append(1),
    )
    ingress.poll_once()
    ingress.poll_once()
    assert woken == [1]
    assert host.calls == []


def test_a_change_of_the_series_match_wakes_its_follower_and_so_does_a_gap():
    woken = []
    changed = {
        "sequence": 11,
        "type": "arena_series_match",
        "data": {"match_id": "m-1"},
    }
    ingress = companion_ingress.Ingress(
        FakeHost(),
        Source(
            batch(latest=10),
            batch([changed], latest=11),
            {**batch(latest=900), "gap": True},
        ),
        bot=BOT,
        on_match=lambda: woken.append(1),
    )
    ingress.poll_once()
    ingress.poll_once()
    assert woken == [1]
    ingress.poll_once()
    assert woken == [1, 1]


def test_a_lobby_command_is_not_this_hosts_business():
    # the mod answers /mcb lobby and the menu itself; nothing here knows them
    host = FakeHost()
    ingress = companion_ingress.Ingress(host, Source(batch(latest=10)), bot=BOT)
    ingress._command(Actor("command", "Ann", "u-a", None), {"command": "lobby"})
    assert [text for _, text in host.tells()] == ["Unknown command."]


def test_ingress_emits_player_join_and_leave_after_baseline():
    class NotingHost(FakeHost):
        def __init__(self):
            super().__init__()
            self.notes = []

        def bots(self):
            return [{"id": "default", "name": "MCBot"}]

        def note(self, kind, data):
            self.notes.append((kind, data))

    host = NotingHost()
    rosters = iter(
        [
            ["MCBot", "Marc"],  # initial baseline: no events emitted
            ["MCBot", "Marc", "Alice"],  # Alice joined
            ["MCBot", "Alice"],  # Marc left
        ]
    )
    source = Source(batch(latest=1), batch(latest=1), batch(latest=1), batch(latest=1))
    ingress = Ingress(host, source, players=lambda: next(rosters))
    ingress.poll_once()  # head sync + baseline
    assert host.notes == []
    ingress.poll_once()  # Alice joins
    assert host.notes == [("player_join", {"player": "Alice"})]
    ingress.poll_once()  # Marc leaves
    assert host.notes == [
        ("player_join", {"player": "Alice"}),
        ("player_leave", {"player": "Marc"}),
    ]
