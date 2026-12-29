import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from mclab import companion_ingress
from mclab.companion_ingress import Ingress
from mclab.companion_intents import Actor

UUID = "11111111-2222-3333-4444-555555555555"


class FakeHost:
    def __init__(self):
        self.heard = []

    def hear(self, actor, text, route=None, *, channel="public"):
        self.heard.append((actor, text, route, channel))

    def texts(self):
        return [text for _, text, _, _ in self.heard]


class FakeChat:
    def __init__(self):
        self.events, self.launches = [], []

    def handle(self, kind, data):
        self.events.append((kind, data))

    def sync(self, launch_id):
        self.launches.append(launch_id)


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


def ask(seq, text="hi"):
    return command(seq, "ask", text=text)


def make(*batches, host=None, players=None):
    host, chat = host or FakeHost(), FakeChat()
    source = Source(batch(latest=10), *batches)
    ingress = Ingress(host, source, players=players, chat=chat)
    ingress.poll_once()  # the head: nothing replayed
    return ingress, host, chat, source


def test_starts_at_the_head_and_never_replays():
    host = FakeHost()
    old = batch([ask(9)], latest=9)
    source = Source(old, batch([ask(10)]))
    ingress = Ingress(host, source)
    ingress.poll_once()
    assert host.heard == [] and source.asked == [2**62]
    ingress.poll_once()
    assert source.asked[1] == 9
    assert host.texts() == ["hi"]


def test_cursor_advances_and_events_are_handled_once():
    ingress, host, _, source = make(batch([ask(11)], latest=11), batch([], latest=11))
    ingress.poll_once()
    ingress.poll_once()
    assert source.asked[1:] == [10, 11]
    assert len(host.heard) == 1


def test_non_matching_events_are_skipped_but_advance():
    noise = {"sequence": 11, "type": "sample", "data": {}}
    ingress, host, _, source = make(batch([noise], latest=15), batch())
    ingress.poll_once()
    ingress.poll_once()
    assert host.heard == [] and source.asked[-1] == 15


def test_gap_is_logged_and_events_still_handled(capsys):
    ingress, host, _, _ = make(batch([ask(900)], gap=True))
    ingress.poll_once()
    assert ingress.gaps == 1 and "gap" in capsys.readouterr().out
    assert host.texts() == ["hi"]


def test_relaunch_restarts_the_cursor():
    ingress, host, _, source = make(
        batch([], latest=3, launch_id="L2"),
        batch([ask(1)], latest=1, launch_id="L2"),
    )
    ingress.poll_once()
    assert source.asked[1:] == [10, 0]
    assert host.texts() == ["hi"]
    assert ingress.cursor == 1


def test_an_order_the_mod_has_carried_out_is_left_alone():
    orders = [command(11, "stop", answer="Stopped MCBot."), command(12, "goto", x=1)]
    ingress, host, _, _ = make(batch([*orders, command(13, "ask")]))
    ingress.poll_once()
    assert host.heard == []


def test_ask_goes_to_the_fleet_without_a_reply():
    ingress, host, _, _ = make(batch([command(11, "ask", text="what now?")]))
    ingress.poll_once()
    ((actor, text, route, channel),) = host.heard
    assert text == "what now?" and actor.source == "command" and channel == "ask"
    assert actor.name == "Owner" and actor.uuid == UUID


def test_the_players_source_lists_the_online_names(bridge):
    port, seen = bridge
    names = companion_ingress.bridge_players_source(
        port=lambda: port, token=lambda: "tok"
    )
    assert names() == ["Owner", "flamingchicken"]
    assert seen[-1] == ("/players?after=0", "Bearer tok")
    down = companion_ingress.bridge_players_source(port=lambda: 1, token=lambda: "t")
    assert down() is None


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
    assert text == "MCBot come here"
    assert route["stopped"] == ["default"] and channel == "public"


def test_the_mods_chat_events_go_to_the_chat_link():
    events = [
        {"sequence": n, "type": kind, "data": {"n": n}}
        for n, kind in enumerate(("chat_turn", "bot_said"), 11)
    ]
    ingress, host, chat, _ = make(batch(events))
    ingress.poll_once()
    assert [kind for kind, _ in chat.events] == ["chat_turn"]
    assert chat.events[0][1] == {"n": 11}
    assert host.heard == []


def test_the_loop_keeps_the_mods_chat_set_up():
    chat = FakeChat()
    source = Source(batch(latest=5), batch(launch_id="L2"), batch(launch_id="L2"))
    ingress = Ingress(FakeHost(), source, poll_s=0.01, chat=chat)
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
        def hear(self, actor, text, route=None, *, channel="public"):
            if text == "bad":
                raise RuntimeError("x")
            super().hear(actor, text, route, channel=channel)

    ingress, host, _, _ = make(batch([ask(11, "bad"), ask(12)]), host=Boom())
    ingress.poll_once()
    assert host.texts() == ["hi"]


def test_bad_position_is_dropped():
    event = ask(11)
    event["data"]["position"] = "here"
    ingress, host, _, _ = make(batch([event]))
    ingress.poll_once()
    assert host.heard[0][0].position is None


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
        batch([ask(6)]),
    )
    ingress = Ingress(host, source, poll_s=0.01)
    ingress.start()
    try:
        assert seen.wait(5)
        stopper.wait(0.1)
    finally:
        ingress.stop()
    out = capsys.readouterr().out
    assert out.count("OSError") == 2  # once per streak: a repeat is not logged
    assert host.texts() == ["hi"]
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
        on_lobby_wanted=lambda: woken.append(1),
    )
    ingress.poll_once()
    ingress.poll_once()
    assert woken == [1]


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
        on_match=lambda: woken.append(1),
    )
    ingress.poll_once()
    ingress.poll_once()
    assert woken == [1]
    ingress.poll_once()
    assert woken == [1, 1]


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
