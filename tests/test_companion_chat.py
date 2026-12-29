"""The host's half of the bots' chat: the setup the mod chats by, and the log. The chat
itself is Java (mcb-core/chat, with its own tests)."""

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace

import pytest

from mclab import companion_chat
from mclab.companion_chat import ChatLink

BACKENDS = {
    "backends": [
        {
            "name": "atom",
            "kind": "chat",
            "root": "http://atom/v1/",
            "model": "qwen",
            "enable_thinking": False,
            "key_env": "SOME_KEY",
        }
    ]
}


class FakeFleet:
    def __init__(self, *members):
        self.rows = list(members)

    def members(self):
        return list(self.rows)


def member(bot_id="default", name="MCBot", mode="talker", **bot):
    bot = {"id": bot_id, "name": name, "roles": {"talker": "atom"}, **bot}
    return SimpleNamespace(id=bot_id, name=name, bot=bot, chat_mode=mode)


@pytest.fixture
def root(tmp_path):
    files = {
        "prompts/companion-talker-v1.md": "PROMPT\n",
        "bots/default/SOUL.md": "You are MCBot, not MCBot2.\n",
        "bots/mcbot3/SOUL.md": "I am three.",
        "config/backends.json": json.dumps(BACKENDS),
    }
    for name, text in files.items():
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).write_text(text, encoding="utf-8")
    return tmp_path


@pytest.fixture
def make(root):
    def build(*members, post=None):
        posted = []
        link = ChatLink(
            FakeFleet(*(members or (member(),))),
            post or posted.append,
            root=root,
        )
        return link, posted

    return build


def setup_of(posted):
    return [p for p in posted if p["kind"] == "setup"][-1]


# --- the setup ---------------------------------------------------------------------


def test_the_setup_says_who_chats_and_how(make):
    link, posted = make(
        member(talker={"max_tool_rounds": 2, "history_turns": 3, "deadline_s": 7.5}),
        member("mcbot2", "MCBot2", "external"),
        member("mcbot3", "MCBot3"),
    )
    link.sync("L1")
    setup = setup_of(posted)
    first, second, third = setup["bots"]
    assert first == {
        "id": "default",
        "name": "MCBot",
        "soul": "You are MCBot, not MCBot2.",
        "mode": "talker",
        "rounds": 2,
        "history": 3,
        "room": 12,
        "model": {
            "url": "http://atom/v1/chat/completions",
            "model": "qwen",
            "key_env": "SOME_KEY",
            "enable_thinking": False,
            "reasoning_effort": None,
            "deadline_ms": 7500,
        },
    }
    assert second["mode"] == "external"
    # a bot with no soul of its own speaks with the first one's, under its own name
    assert second["soul"] == "You are MCBot2, not MCBot2."
    assert third["soul"] == "I am three."
    assert setup["prompt"] == "PROMPT"
    assert set(setup) == {"kind", "bots", "prompt"}  # who may do what is the mod's


def test_the_first_bot_may_use_another_profile(make, root):
    (root / "bots/pal").mkdir()
    (root / "bots/pal/SOUL.md").write_text("I am Pal.")
    pal = member(name="Pal")
    pal.bot["id"] = "pal"
    link, posted = make(pal)
    link.sync("L1")
    (bot,) = setup_of(posted)["bots"]
    assert (bot["id"], bot["soul"]) == ("default", "I am Pal.")


def test_a_bot_whose_model_is_not_configured_says_why(make):
    link, posted = make(
        member(roles={"talker": "nope"}), member("mcbot2", "MCBot2", roles={})
    )
    link.sync("L1")
    first, second = setup_of(posted)["bots"]
    assert first["model_error"] == "unknown backend 'nope'" and "model" not in first
    assert second["model_error"] == "no talker backend configured"


def test_the_setup_is_sent_again_only_when_something_changed(make, root):
    one = member()
    link, posted = make(one)
    link.sync(None)  # the server has not said who it is yet
    assert posted == []
    for launch in ("L1", "L1", "L2"):  # a restarted server knows nothing
        link.sync(launch)
    assert len(posted) == 2
    one.chat_mode = "off"
    link.sync("L2")
    assert setup_of(posted)["bots"][0]["mode"] == "off"
    (root / "prompts/companion-talker-v1.md").write_text("OTHER")
    link.sync("L2")
    link.sync("L2")
    assert setup_of(posted)["prompt"] == "OTHER"
    assert len(posted) == 4


def test_a_setup_that_did_not_arrive_is_sent_again(make):
    sent = []

    def post(payload):
        sent.append(payload)
        if len(sent) == 1:
            raise OSError("down")

    link, _ = make(post=post)
    with pytest.raises(OSError, match="down"):
        link.sync("L1")
    link.sync("L1")
    link.sync("L1")
    assert len(sent) == 2


# --- what was said, and the log ------------------------------------------------------


def test_turns_are_logged_per_bot(make, root):
    link, _ = make(member(), member("mcbot2", "MCBot2"))
    link.handle("chat_turn", {"bot": "default", "text": "hey", "reply": "ho"})
    link.handle("chat_turn", {"bot": "mcbot2", "text": "a"})
    link.handle("chat_turn", {"bot": "../evil", "text": "a"})  # not a bot of ours
    (first,) = (root / "results/companion-talker").glob("*.jsonl")
    entry = json.loads(first.read_text(encoding="utf-8"))
    assert entry["text"] == "hey" and entry["reply"] == "ho"
    assert entry["error"] is None and entry["ts"].endswith("Z")
    folder = root / "results/companion-host/mcbot2/companion-talker"
    assert len(list(folder.glob("*.jsonl"))) == 1
    assert len(list(root.rglob("*.jsonl"))) == 2


# --- the wire ------------------------------------------------------------------------


def test_posting_to_the_mod():
    got = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            got.append((self.path, self.headers["Authorization"], json.loads(body)))
            self.send_response(202 if len(got) == 1 else 400)
            self.end_headers()
            self.wfile.write(b"{}")

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        post = companion_chat.bridge_chat_post(
            port=lambda: server.server_port, token=lambda: "tok"
        )
        post({"kind": "setup"})
        assert got == [("/chat", "Bearer tok", {"kind": "setup"})]
        with pytest.raises(OSError, match="HTTP 400"):
            post({"kind": "setup"})
    finally:
        server.shutdown()
        server.server_close()
