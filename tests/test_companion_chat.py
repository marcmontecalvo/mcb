"""The host's half of the bots' chat: the setup the mod chats by, the tools it asks
for, and the log. The chat itself is Java (mcb-core/chat, with its own tests)."""

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace

import pytest

from mclab import companion_chat, companion_service
from mclab.companion_chat import ChatLink
from mclab.companion_intents import Actor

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


class FakeHost:
    def __init__(self):
        self.calls, self.notes = [], []
        self.reply = {"ok": True, "result": {"job": {"id": "j1"}}}

    def call(self, intent, args, actor):
        self.calls.append((intent, args, actor))
        if isinstance(self.reply, Exception):
            raise self.reply
        return self.reply

    def note(self, kind, data):
        self.notes.append((kind, data))


class FakeFleet:
    def __init__(self, *members):
        self.rows = list(members)

    def members(self):
        return list(self.rows)


def member(bot_id="default", name="MCBot", mode="talker", **bot):
    bot = {"id": bot_id, "name": name, "roles": {"talker": "atom"}, **bot}
    return SimpleNamespace(
        id=bot_id, name=name, bot=bot, host=FakeHost(), chat_mode=mode
    )


@pytest.fixture
def root(tmp_path, monkeypatch):
    files = {
        "prompts/companion-talker-v1.md": "PROMPT\n",
        "bots/default/SOUL.md": "You are MCBot, not MCBot2.\n",
        "bots/mcbot3/SOUL.md": "I am three.",
        "config/backends.json": json.dumps(BACKENDS),
    }
    for name, text in files.items():
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).write_text(text, encoding="utf-8")
    monkeypatch.setattr(companion_service, "CONFIG", tmp_path / "config/companion.json")
    return tmp_path


@pytest.fixture
def make(root):
    links = []

    def build(*members, coordinator=None, post=None):
        posted = []
        link = ChatLink(
            FakeFleet(*(members or (member(),))),
            post or posted.append,
            coordinator=coordinator,
            root=root,
        )
        links.append(link)
        return link, posted

    yield build
    for link in links:
        link.stop()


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
    assert setup["untrusted"] == ["list_places", "status"]
    assert {"goto", "stop", "status"} <= {t["name"] for t in setup["tools"]}
    assert setup["captains"] == []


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
    captains = []
    coordinator = SimpleNamespace(captains=lambda: list(captains))
    one = member()
    link, posted = make(one, coordinator=coordinator)
    link.sync(None)  # the server has not said who it is yet
    assert posted == []
    for launch in ("L1", "L1", "L2"):  # a restarted server knows nothing
        link.sync(launch)
    assert len(posted) == 2
    one.chat_mode = "off"
    link.sync("L2")
    assert setup_of(posted)["bots"][0]["mode"] == "off"
    captains.append("red")
    link.sync("L2")
    assert setup_of(posted)["captains"] == ["red"]
    (root / "config/companion.json").write_text('{"owners": ["U-1"]}')
    link.sync("L2")
    link.sync("L2")
    assert setup_of(posted)["commanders"] == ["u-1"]
    assert setup_of(posted)["anyone"] is False
    assert len(posted) == 5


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


@pytest.mark.parametrize(
    ("text", "anyone", "people"),
    [
        (None, True, []),
        ('{"owners": [], "allowlist": []}', True, []),
        ('{"owners": ["U-1"], "allowlist": ["Kid", ""]}', False, ["kid", "u-1"]),
        ("{broken", False, []),
    ],
)
def test_who_may_command(make, root, text, anyone, people):
    if text is not None:
        (root / "config/companion.json").write_text(text)
    link, posted = make()
    link.sync("L1")
    setup = setup_of(posted)
    assert (setup["anyone"], setup["commanders"]) == (anyone, people)


# --- tools ---------------------------------------------------------------------------


def tool(**changes):
    data = {
        "call_id": "c-1",
        "bot": "default",
        "intent": "gather",
        "args": {"item": "dirt"},
        "actor": {"source": "chat", "name": "Ann", "uuid": "u", "position": [1, 2, 3]},
    }
    return {**data, **changes}


def test_a_tool_runs_as_the_player_and_its_answer_goes_back(make):
    one = member()
    link, posted = make(one)
    link.handle("chat_tool", tool())
    assert link.flush()
    assert one.host.calls == [
        ("gather", {"item": "dirt"}, Actor("chat", "Ann", "u", (1.0, 2.0, 3.0)))
    ]
    assert posted == [{"kind": "tool", "call_id": "c-1", "result": one.host.reply}]


def test_a_tool_that_cannot_run_is_answered_too(make):
    one = member()
    link, posted = make(one)
    one.host.reply = RuntimeError("secret")
    link.handle("chat_tool", tool())
    link.handle("chat_tool", tool(call_id="c-2", bot="gone"))
    # Only a player speaks in chat: nothing on the wire makes them the operator.
    link.handle("chat_tool", tool(call_id="c-3", actor={"source": "api"}))
    assert link.flush()
    answers = {p["call_id"]: p["result"] for p in posted}
    failed = {"ok": False, "error": "the tool failed unexpectedly"}
    assert answers == {"c-1": failed, "c-2": failed, "c-3": failed}
    assert len(one.host.calls) == 1


def test_an_answer_that_cannot_be_delivered_does_not_end_the_link(make, caplog):
    fails = [True]

    def post(payload):
        if fails.pop() if fails else False:
            raise OSError("down")

    link, _ = make(post=post)
    link.handle("chat_tool", tool())
    link.handle("chat_tool", tool())
    assert link.flush()
    assert "chat" in caplog.text


# --- what was said, and the log ------------------------------------------------------


def test_what_a_bot_said_is_on_its_event_stream(make):
    one = member()
    link, _ = make(one)
    link.handle("bot_said", {"name": "mcbot", "text": "hi"})
    link.handle("bot_said", {"name": "Nobody", "text": "hi"})
    assert one.host.notes == [("chat_out", {"text": "hi", "to": None})]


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


# --- job news ------------------------------------------------------------------------


def job(source="chat", **more):
    return {
        "id": "j1",
        "intent": "goto",
        "args": {},
        "actor": {"source": source},
        "state": "succeeded",
        "error": None,
        "result": {"big": "x" * 100},
        **more,
    }


def test_news_of_a_players_jobs_goes_to_the_mod_in_order(make):
    link, posted = make()
    link.on_member_event("default", {"type": "job_progress", "data": job("command")})
    link.on_member_event("default", {"type": "job_finished", "data": job()})
    link.on_member_event("default", {"type": "job_finished", "data": job("mcp")})
    link.on_member_event("default", {"type": "job_started", "data": job()})
    assert link.flush()
    assert [(p["kind"], p["type"], p["bot"]) for p in posted] == [
        ("news", "job_progress", "default"),
        ("news", "job_finished", "default"),
    ]
    assert "result" not in posted[1]["job"] and posted[1]["job"]["id"] == "j1"


def test_a_stopped_link_takes_nothing_more(make):
    link, posted = make()
    link.stop()
    link.handle("chat_tool", tool())
    link.on_member_event("default", {"type": "job_finished", "data": job()})
    assert posted == []


# --- the wire ------------------------------------------------------------------------


def test_posting_to_the_mod():
    got = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            got.append((self.path, self.headers["Authorization"], json.loads(body)))
            self.send_response(202 if len(got) == 1 else 400)
            self.end_headers()

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        post = companion_chat.bridge_chat_post(
            port=lambda: server.server_port, token=lambda: "tok"
        )
        post({"kind": "news"})
        assert got == [("/chat", "Bearer tok", {"kind": "news"})]
        with pytest.raises(OSError, match="HTTP 400"):
            post({"kind": "news"})
    finally:
        server.shutdown()
        server.server_close()
