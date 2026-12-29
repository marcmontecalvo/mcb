"""The host's line to the mod's order desk: one POST per order, never an exception."""

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from mclab.companion_intents import Actor
from mclab.companion_orders import UNREACHABLE, bridge_post, order_line


@pytest.fixture
def bridge():
    """A body bridge that keeps what it is sent and answers as a test says."""
    seen, answers = [], []

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            seen.append((self.path, self.headers["Authorization"], body))
            status, data = answers.pop(0)
            self.send_response(status)
            self.end_headers()
            self.wfile.write(data)

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    where = {"port": lambda: server.server_port, "token": lambda: "tok"}
    yield where, seen, answers
    server.shutdown()
    server.server_close()


def test_an_order_carries_who_asks_and_brings_the_answer_back(bridge):
    where, seen, answers = bridge
    answers.append((200, b'{"ok":false,"error":"no"}'))
    ann = Actor("chat", "Ann", "u", (1, 2, 3))
    reply = order_line(**where)("MCBot", "goto", None, ann, "k")
    assert reply == {"ok": False, "error": "no"}
    order = {"bot": "MCBot", "intent": "goto", "args": {}, "key": "k"}
    assert seen == [("/order", "Bearer tok", {**order, "actor": ann.to_dict()})]


def test_a_server_that_does_not_answer_is_an_answer_too(bridge):
    where, _, answers = bridge
    down = {"ok": False, "error": UNREACHABLE}
    answers += [(500, b""), (200, b"what?")]
    for _ in range(2):
        assert order_line(**where)("MCBot", "stop", {}, Actor("api")) == down
    nowhere = order_line(port=lambda: 1, token=lambda: "t")
    assert nowhere("MCBot", "stop", {}, Actor("api")) == down


def test_the_line_follows_the_instances_server(bridge, monkeypatch, tmp_path):
    from mclab import paths, server

    where, seen, answers = bridge
    state = tmp_path / "supervisor.json"
    state.write_text('{"token": "abc"}')
    monkeypatch.setattr(server, "STATE", state)
    monkeypatch.setattr(paths, "config", lambda: {"bridge_port": where["port"]()})
    answers.append((202, b"{}"))
    assert bridge_post("/chat")({"kind": "setup"}) == {}
    assert seen[0][:2] == ("/chat", "Bearer abc")
