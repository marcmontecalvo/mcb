import io
import json
import os
import subprocess
import sys
import threading
import time

import fake_teams
import pytest

from mclab import companion_intents, mcb_mcp
from mclab.companion_api import ApiUnavailable, serve
from mclab.mcb_mcp import PROTOCOL_VERSIONS, Server


class FakeClient:
    def __init__(self):
        self.calls = []
        self.waits = []
        self.event_calls = []
        self.bot_actions = []
        self.reply = {"ok": True, "result": {"x": 1}}
        self.job = {"id": "j1", "state": "succeeded"}
        self.bot_rows = [
            {
                "id": "default",
                "name": "MCBot",
                "session": "ready",
                "job": None,
                "default": True,
                "chat_mode": "talker",
            }
        ]
        self.events_reply = {"latest": 0, "events": []}
        self.down = False

    def _check(self):
        if self.down:
            raise ApiUnavailable(
                "companion host is not running; start the play server with "
                "`uv run --locked mcplay server start`"
            )

    def call(self, intent, args=None, key=None, source="mcp", bot=None):
        self._check()
        self.calls.append((intent, args, key, source, bot))
        return self.reply

    def wait_job(self, job_id, wait=0.0, bot=None):
        self._check()
        self.waits.append((job_id, wait, bot))
        return self.job if job_id == "j1" else None

    def events(self, after=0, wait=0.0, bot=None, types=None, limit=None):
        self._check()
        self.event_calls.append((after, wait, bot, types, limit))
        return self.events_reply

    def bots(self):
        self._check()
        return list(self.bot_rows)

    def add_bot(self, bot_id=None):
        self._check()
        self.bot_actions.append(("add", bot_id))
        return {"ok": True, "bot": {"id": bot_id or "mcbot2", "name": "MCBot2"}}

    def remove_bot(self, bot_id):
        self._check()
        self.bot_actions.append(("remove", bot_id))
        return {"ok": True, "bot": {"id": bot_id, "name": "MCBot2"}}

    def set_chat_mode(self, bot_id, mode):
        self._check()
        self.bot_actions.append(("chat_mode", bot_id, mode))
        return {"ok": True, "bot": {"id": bot_id, "name": "MCBot", "chat_mode": mode}}


@pytest.fixture
def client():
    return FakeClient()


@pytest.fixture
def server(client):
    return Server(client, io.StringIO(), io.StringIO())


def rpc(server, method, params=None, id=1):
    message = {"jsonrpc": "2.0", "id": id, "method": method}
    if params is not None:
        message["params"] = params
    return server.handle(message)


def test_initialize_echoes_supported_versions(server):
    for version in PROTOCOL_VERSIONS:
        res = rpc(server, "initialize", {"protocolVersion": version})["result"]
        assert res["protocolVersion"] == version


def test_initialize_falls_back_to_latest(server):
    for params in ({"protocolVersion": "1999-01-01"}, {}, None, {"protocolVersion": 3}):
        res = rpc(server, "initialize", params)["result"]
        assert res["protocolVersion"] == "2025-06-18"


def test_initialize_shape(server):
    res = rpc(server, "initialize", {"protocolVersion": "2025-06-18"})
    assert res["jsonrpc"] == "2.0" and res["id"] == 1
    result = res["result"]
    assert result["capabilities"] == {"tools": {"listChanged": False}}
    assert result["serverInfo"]["name"] == "mcb-companion"
    assert result["serverInfo"]["version"]
    assert "status" in result["instructions"] and "stop" in result["instructions"]


def test_notifications_get_no_response(server):
    assert (
        server.handle({"jsonrpc": "2.0", "method": "notifications/initialized"}) is None
    )
    assert server.handle({"jsonrpc": "2.0", "method": "whatever"}) is None
    assert server.handle({"jsonrpc": "2.0", "method": "tools/list"}) is None


def test_ping(server):
    assert rpc(server, "ping")["result"] == {}


def test_tools_list_matches_intents(server):
    tools = {t["name"]: t for t in rpc(server, "tools/list")["result"]["tools"]}
    expected = companion_intents.tool_schemas()
    for intent in expected:
        tool = tools[intent["name"]]
        assert set(tool) == {"name", "description", "inputSchema"}
        schema = dict(
            tool["inputSchema"], properties=dict(tool["inputSchema"]["properties"])
        )
        schema["properties"].pop("key", None)  # MCP adds the idempotency key
        schema["properties"].pop("bot", None)  # fleet mode adds optional bot routing
        assert schema == intent["input_schema"]
        assert tool["description"] == intent["description"]


def test_tools_list_has_wait_job(server):
    tools = {t["name"]: t for t in rpc(server, "tools/list")["result"]["tools"]}
    schema = tools["wait_job"]["inputSchema"]
    assert schema["required"] == ["job_id"]
    assert schema["properties"]["job_id"]["type"] == "string"
    assert schema["properties"]["bot"]["type"] == "string"
    timeout = schema["properties"]["timeout_s"]
    assert (timeout["type"], timeout["minimum"], timeout["maximum"]) == (
        "integer",
        1,
        60,
    )
    assert timeout["default"] == 30
    assert schema["additionalProperties"] is False


def test_tool_call_forwards_and_formats(server, client):
    out = rpc(
        server,
        "tools/call",
        {"name": "gather", "arguments": {"item": "oak_log", "count": 3}},
    )["result"]
    assert client.calls == [
        ("gather", {"item": "oak_log", "count": 3}, None, "mcp", None)
    ]
    assert out["isError"] is False
    assert out["structuredContent"] == {"ok": True, "result": {"x": 1}}
    (block,) = out["content"]
    assert block["type"] == "text"
    assert block["text"] == '{"ok":true,"result":{"x":1}}'


def test_job_tools_take_an_idempotency_key(server, client):
    tools = {t["name"]: t for t in rpc(server, "tools/list")["result"]["tools"]}
    for name in companion_intents.JOB_INTENTS:
        assert tools[name]["inputSchema"]["properties"]["key"]["type"] == "string"
    for name in companion_intents.INSTANT_INTENTS:
        assert "key" not in tools[name]["inputSchema"]["properties"]
    rpc(
        server,
        "tools/call",
        {"name": "gather", "arguments": {"item": "dirt", "count": 2, "key": "k1"}},
    )
    assert client.calls == [("gather", {"item": "dirt", "count": 2}, "k1", "mcp", None)]


def test_a_bad_key_or_a_key_on_an_instant_tool_is_refused(server, client):
    out = rpc(
        server,
        "tools/call",
        {"name": "gather", "arguments": {"item": "dirt", "count": 2, "key": 5}},
    )
    assert out["result"]["isError"] is True
    rpc(server, "tools/call", {"name": "status", "arguments": {"key": "k"}})
    # status has no key: the host's validation reports the unknown argument
    assert client.calls == [("status", {"key": "k"}, None, "mcp", None)]


def test_wait_job_accepts_an_integral_float_timeout(server, client):
    rpc(
        server,
        "tools/call",
        {"name": "wait_job", "arguments": {"job_id": "j1", "timeout_s": 7.0}},
    )
    assert client.waits == [("j1", 7, None)]


def test_tool_call_without_arguments(server, client):
    out = rpc(server, "tools/call", {"name": "status"})["result"]
    assert client.calls[0][:2] == ("status", {})
    assert out["isError"] is False


def test_host_error_maps_to_is_error(server, client):
    client.reply = {"ok": False, "error": "no place named x"}
    out = rpc(server, "tools/call", {"name": "goto", "arguments": {"place": "x"}})
    out = out["result"]
    assert out["isError"] is True
    assert out["structuredContent"]["error"] == "no place named x"
    assert "no place named x" in out["content"][0]["text"]


def test_host_down_message(server, client):
    client.down = True
    out = rpc(server, "tools/call", {"name": "status"})["result"]
    assert out["isError"] is True
    text = out["content"][0]["text"]
    assert "companion host is not running" in text
    assert "mcplay server start" in text
    assert out["structuredContent"]["ok"] is False


def test_wait_job_default_timeout(server, client):
    out = rpc(server, "tools/call", {"name": "wait_job", "arguments": {"job_id": "j1"}})
    out = out["result"]
    assert client.waits == [("j1", 30, None)]
    assert out["isError"] is False
    assert out["structuredContent"] == {"ok": True, "result": {"job": client.job}}


def test_wait_job_explicit_timeout(server, client):
    rpc(
        server,
        "tools/call",
        {"name": "wait_job", "arguments": {"job_id": "j1", "timeout_s": 7}},
    )
    assert client.waits == [("j1", 7, None)]


@pytest.mark.parametrize(
    "arguments",
    [
        {},
        {"job_id": 5},
        {"job_id": ""},
        {"job_id": "j1", "timeout_s": 0},
        {"job_id": "j1", "timeout_s": 61},
        {"job_id": "j1", "timeout_s": "5"},
        {"job_id": "j1", "timeout_s": True},
        {"job_id": "j1", "extra": 1},
    ],
)
def test_wait_job_bad_arguments(server, client, arguments):
    out = rpc(server, "tools/call", {"name": "wait_job", "arguments": arguments})
    assert out["result"]["isError"] is True
    assert client.waits == []


def test_wait_job_unknown_job(server):
    out = rpc(server, "tools/call", {"name": "wait_job", "arguments": {"job_id": "zz"}})
    out = out["result"]
    assert out["isError"] is True
    assert "zz" in out["content"][0]["text"]


def test_wait_job_host_down(server, client):
    client.down = True
    out = rpc(server, "tools/call", {"name": "wait_job", "arguments": {"job_id": "j1"}})
    assert out["result"]["isError"] is True


def test_unknown_tool_is_invalid_params(server):
    out = rpc(server, "tools/call", {"name": "fly"})
    assert out["error"]["code"] == -32602
    assert "fly" in out["error"]["message"]


@pytest.mark.parametrize(
    "params",
    [None, {}, {"name": 5}, {"name": "status", "arguments": []}, []],
)
def test_bad_call_params(server, params):
    out = rpc(server, "tools/call", params)
    assert out["error"]["code"] == -32602


def test_unknown_method(server):
    out = rpc(server, "resources/list")
    assert out["error"]["code"] == -32601


@pytest.mark.parametrize(
    "message", [5, "x", None, [], {"id": 1}, {"id": 1, "method": 3}]
)
def test_invalid_requests_never_crash(server, message):
    out = server.handle(message)
    assert out is None or out["error"]["code"] == -32600


def test_unexpected_client_exception_is_internal_error(server, client):
    def boom(*a, **k):
        raise RuntimeError("boom")

    client.call = boom
    out = rpc(server, "tools/call", {"name": "status"})
    assert out["error"]["code"] == -32603


def test_batch(server):
    out = server.handle(
        [
            {"jsonrpc": "2.0", "id": 1, "method": "ping"},
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
            {"jsonrpc": "2.0", "id": 2, "method": "ping"},
        ]
    )
    assert [r["id"] for r in out] == [1, 2]
    assert server.handle([{"jsonrpc": "2.0", "method": "notifications/x"}]) is None
    assert server.handle([])["error"]["code"] == -32600


# --- transport -------------------------------------------------------------------


def run_lines(client, lines):
    stdout = io.StringIO()
    Server(client, io.StringIO("".join(line + "\n" for line in lines)), stdout).serve()
    return [json.loads(line) for line in stdout.getvalue().splitlines()]


def test_serve_over_pipes(client):
    out = run_lines(
        client,
        [
            json.dumps(
                {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}}
            ),
            json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized"}),
            "",
            "{broken",
            json.dumps(
                {
                    "jsonrpc": "2.0",
                    "id": 2,
                    "method": "tools/call",
                    "params": {"name": "status"},
                }
            ),
        ],
    )
    assert [r.get("id") for r in out] == [1, None, 2]
    assert out[1]["error"]["code"] == -32700
    assert out[2]["result"]["isError"] is False


class BlockingClient(FakeClient):
    """wait_job blocks until stop arrives (or 5 s pass)."""

    def __init__(self):
        super().__init__()
        self.stopped = threading.Event()

    def call(self, intent, args=None, key=None, source="mcp", bot=None):
        if intent == "stop":
            self.stopped.set()
        return super().call(intent, args, key, source, bot=bot)

    def wait_job(self, job_id, wait=0.0, bot=None):
        self.waits.append((job_id, wait, self.stopped.wait(5)))
        return self.job


def test_a_long_wait_job_does_not_hold_up_stop():
    client = BlockingClient()
    started = time.monotonic()
    out = run_lines(
        client,
        [
            json.dumps(
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "method": "tools/call",
                    "params": {"name": "wait_job", "arguments": {"job_id": "j1"}},
                }
            ),
            json.dumps(
                {
                    "jsonrpc": "2.0",
                    "id": 2,
                    "method": "tools/call",
                    "params": {"name": "stop"},
                }
            ),
        ],
    )
    # stop answered first; the wait saw it; serve returned only after both replied
    assert [r["id"] for r in out] == [2, 1]
    assert client.waits == [("j1", 30, True)]
    assert time.monotonic() - started < 4


def test_serve_returns_on_eof():
    Server(FakeClient(), io.StringIO(""), io.StringIO()).serve()


def test_responses_are_single_line(client):
    stdout = io.StringIO()
    client.reply = {"ok": True, "result": {"text": "a\nb"}}
    msg = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "say"}}
    Server(client, io.StringIO(json.dumps(msg) + "\n"), stdout).serve()
    assert len(stdout.getvalue().splitlines()) == 1


# --- lazy runtime client ---------------------------------------------------------


def test_runtime_client_reads_runtime_file_each_call(monkeypatch, tmp_path):
    class Host:
        def call(self, intent, args, actor, *, key=None):
            return {"ok": True, "result": {"intent": intent, "actor": actor.source}}

        def wait_job(self, job_id, timeout):
            return None

        def events(self, after=0, wait=0.0):
            return {}

        def note(self, type, data):
            pass

    path = tmp_path / "companion-host.json"
    monkeypatch.setattr("mclab.companion_api.runtime_file", lambda: path)
    client = mcb_mcp.RuntimeClient()
    with pytest.raises(ApiUnavailable):  # host not started yet
        client.call("status")
    srv = serve(Host(), port=0, token="t")
    try:
        path.write_text(
            json.dumps({"port": srv.port, "token": "t", "pid": os.getpid()})
        )
        out = client.call("status")
        assert out["result"] == {"intent": "status", "actor": "mcp"}
        assert client.wait_job("x", 0) is None
    finally:
        srv.shutdown()


def test_main_runs_server(monkeypatch, capsys):
    monkeypatch.setattr(
        sys, "stdin", io.StringIO('{"jsonrpc":"2.0","id":1,"method":"ping"}\n')
    )
    assert mcb_mcp.main([]) == 0
    assert json.loads(capsys.readouterr().out) == {
        "jsonrpc": "2.0",
        "id": 1,
        "result": {},
    }


def test_end_to_end_subprocess_with_fake_host(tmp_path):
    class Host:
        def call(self, intent, args, actor, *, key=None):
            return {"ok": True, "result": {"echo": intent, "actor": actor.source}}

        def wait_job(self, job_id, timeout):
            return {"id": job_id, "state": "succeeded"}

        def events(self, after=0, wait=0.0):
            return {"latest": 0, "events": []}

        def note(self, type, data):
            pass

    srv = serve(Host(), port=0, token="tok")
    try:
        runtime = tmp_path / "runtime/instances/play"
        runtime.mkdir(parents=True)
        (runtime / "companion-host.json").write_text(
            json.dumps({"port": srv.port, "token": "tok", "pid": os.getpid()})
        )
        requests = [
            {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}},
            {
                "jsonrpc": "2.0",
                "id": 2,
                "method": "tools/call",
                "params": {"name": "status"},
            },
            {
                "jsonrpc": "2.0",
                "id": 3,
                "method": "tools/call",
                "params": {"name": "wait_job", "arguments": {"job_id": "abc"}},
            },
        ]
        file = str(runtime / "companion-host.json")
        code = (
            "import sys, pathlib\n"
            "from mclab import companion_api\n"
            f"companion_api.runtime_file = lambda: pathlib.Path({file!r})\n"
            "from mclab import mcb_mcp\n"
            "sys.exit(mcb_mcp.main())\n"
        )
        # The child reads its defaults from these; whatever the parent process
        # holds must not pin it to another instance or bot.
        env = {
            k: v
            for k, v in os.environ.items()
            if k not in ("MCLAB_INSTANCE", "MCB_BOT", "MCB_CLAIM_CHAT")
        }
        proc = subprocess.run(
            [sys.executable, "-c", code],
            input="".join(json.dumps(r) + "\n" for r in requests),
            capture_output=True,
            text=True,
            timeout=60,
            env=env,
        )
    finally:
        srv.shutdown()
    assert proc.returncode == 0, proc.stderr
    # tool calls answer as they finish, so match replies by id
    replies = sorted(
        (json.loads(line) for line in proc.stdout.splitlines()), key=lambda r: r["id"]
    )
    assert [r["id"] for r in replies] == [1, 2, 3]
    assert "result" in replies[1], (replies, proc.stderr)
    assert replies[1]["result"]["structuredContent"]["result"] == {
        "echo": "status",
        "actor": "mcp",
    }
    assert replies[2]["result"]["structuredContent"]["result"]["job"]["id"] == "abc"


# --- chat reading, events and multi-bot control -------------------------------------


def test_read_chat_formats_player_ask_bot_and_speech_messages(server, client):
    client.events_reply = {
        "latest": 12,
        "events": [
            {
                "seq": 9,
                "at": 100.0,
                "type": "chat_in",
                "data": {
                    "actor": {
                        "source": "chat",
                        "name": "Marc",
                        "uuid": "u-1",
                        "position": [1.0, 64.0, 2.0],
                    },
                    "text": "MCBot come here",
                    "channel": "public",
                    "addressed": ["default"],
                },
            },
            {
                "seq": 10,
                "at": 101.0,
                "type": "chat_out",
                "bot": "default",
                "bot_name": "MCBot",
                "data": {"text": "On my way!", "to": None},
            },
            {
                "seq": 11,
                "at": 102.0,
                "type": "chat_in",
                "data": {
                    "actor": {"source": "bot", "name": "MCBot2", "uuid": None},
                    "text": "found iron",
                    "channel": "bot",
                    "from_bot": "mcbot2",
                    "to": None,
                },
            },
            {
                "seq": 12,
                "at": 103.0,
                "type": "chat_in",
                "data": {
                    "actor": {"source": "command", "name": "Marc", "uuid": "u-1"},
                    "text": "status please",
                    "channel": "ask",
                },
            },
        ],
    }
    out = rpc(
        server,
        "tools/call",
        {
            "name": "read_chat",
            "arguments": {"after": 5, "wait_s": 10, "limit": 20, "bot": "all"},
        },
    )["result"]
    assert out["isError"] is False
    assert client.event_calls == [(5, 10, "all", ("chat_in", "chat_out"), 20)]
    res = out["structuredContent"]["result"]
    assert res["latest"] == 12
    msgs = res["messages"]
    assert [m["kind"] for m in msgs] == [
        "player_chat",
        "bot_speech",
        "bot_chat",
        "ask",
    ]
    assert msgs[0]["sender"] == "Marc" and msgs[0]["position"] == [1.0, 64.0, 2.0]
    assert msgs[1]["sender"] == "MCBot" and msgs[1]["text"] == "On my way!"
    assert msgs[2]["sender"] == "MCBot2" and msgs[2]["from_bot"] == "mcbot2"


def test_read_chat_labels_a_bots_team_speech_as_team_chat_not_public(server, client):
    client.events_reply = {
        "latest": 3,
        "events": [
            {
                "seq": 3,
                "at": 100.0,
                "type": "chat_out",
                "bot": "default",
                "bot_name": "MCBot",
                "data": {
                    "text": "Flank left",
                    "to": None,
                    "channel": "team",
                    "team": "red",
                },
            }
        ],
    }
    out = rpc(server, "tools/call", {"name": "read_chat", "arguments": {"bot": "all"}})[
        "result"
    ]
    [msg] = out["structuredContent"]["result"]["messages"]
    assert msg["kind"] == "team_chat"
    assert msg["channel"] == "team" and msg["team"] == "red"
    assert msg["sender"] == "MCBot" and msg["text"] == "Flank left"
    assert msg["bot"] == "default"


def test_read_chat_can_exclude_bot_speech_and_validates_args(server, client):
    rpc(
        server,
        "tools/call",
        {"name": "read_chat", "arguments": {"include_bot_speech": False}},
    )
    assert client.event_calls[-1] == (0, 0, None, ("chat_in",), 30)
    for bad in (
        {"after": -1},
        {"wait_s": 61},
        {"limit": 0},
        {"limit": 101},
        {"include_bot_speech": "yes"},
        {"bot": ""},
        {"extra": 1},
    ):
        out = rpc(server, "tools/call", {"name": "read_chat", "arguments": bad})
        assert out["result"]["isError"] is True, bad


def test_wait_events_long_polls_with_types_and_validates(server, client):
    client.events_reply = {
        "latest": 4,
        "events": [{"seq": 4, "at": 1.0, "type": "job_finished", "data": {"id": "j1"}}],
    }
    out = rpc(
        server,
        "tools/call",
        {
            "name": "wait_events",
            "arguments": {
                "after": 3,
                "timeout_s": 15,
                "types": ["chat_in", "job_finished"],
                "limit": 10,
                "bot": "all",
            },
        },
    )["result"]
    assert out["isError"] is False
    assert client.event_calls == [(3, 15, "all", ("chat_in", "job_finished"), 10)]
    assert out["structuredContent"]["result"]["latest"] == 4
    for bad in (
        {"timeout_s": 0},
        {"timeout_s": 61},
        {"types": ["not_a_real_event"]},
        {"types": "chat_in"},
        {"after": -1},
    ):
        out = rpc(server, "tools/call", {"name": "wait_events", "arguments": bad})
        assert out["result"]["isError"] is True, bad


def test_fleet_tools_and_bot_routing_in_fleet_mode(server, client):
    out = rpc(server, "tools/call", {"name": "list_bots"})["result"]
    assert out["isError"] is False
    assert out["structuredContent"]["result"]["bots"][0]["id"] == "default"

    out = rpc(server, "tools/call", {"name": "add_bot", "arguments": {"id": "mcbot2"}})
    assert out["result"]["isError"] is False
    out = rpc(
        server,
        "tools/call",
        {"name": "status", "arguments": {"bot": "mcbot2"}},
    )
    assert client.calls[-1] == ("status", {}, None, "mcp", "mcbot2")
    rpc(
        server,
        "tools/call",
        {"name": "stop", "arguments": {"bot": "all"}},
    )
    assert client.calls[-1] == ("stop", {}, None, "mcp", "all")
    rpc(
        server,
        "tools/call",
        {"name": "wait_job", "arguments": {"job_id": "j1", "bot": "mcbot2"}},
    )
    assert client.waits[-1] == ("j1", 30, "mcbot2")
    out = rpc(
        server,
        "tools/call",
        {"name": "set_chat_mode", "arguments": {"bot": "mcbot2", "mode": "external"}},
    )
    assert out["result"]["isError"] is False
    out = rpc(
        server, "tools/call", {"name": "remove_bot", "arguments": {"bot": "mcbot2"}}
    )
    assert out["result"]["isError"] is False
    assert client.bot_actions == [
        ("add", "mcbot2"),
        ("chat_mode", "mcbot2", "external"),
        ("remove", "mcbot2"),
    ]


def test_pinned_bot_mode_routes_all_calls_hides_fleet_mutations_and_claims_chat(client):
    srv = Server(
        client,
        io.StringIO(
            json.dumps(
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "method": "tools/call",
                    "params": {"name": "status"},
                }
            )
            + "\n"
            + json.dumps(
                {
                    "jsonrpc": "2.0",
                    "id": 2,
                    "method": "tools/call",
                    "params": {"name": "read_chat", "arguments": {"after": 2}},
                }
            )
            + "\n"
        ),
        io.StringIO(),
        bot="mcbot2",
        claim_chat=True,
    )
    tools = {t["name"]: t for t in rpc(srv, "tools/list")["result"]["tools"]}
    assert "add_bot" not in tools and "remove_bot" not in tools
    assert "list_bots" in tools and "read_chat" in tools and "set_chat_mode" in tools
    assert "bot" not in tools["status"]["inputSchema"]["properties"]
    assert "bot" not in tools["read_chat"]["inputSchema"]["properties"]
    assert "mcbot2" in rpc(srv, "initialize", {})["result"]["instructions"]

    srv.serve()
    # Claimed external mode on start and restored talker mode on clean exit
    assert client.bot_actions == [
        ("chat_mode", "mcbot2", "external"),
        ("chat_mode", "mcbot2", "talker"),
    ]
    assert client.calls == [("status", {}, None, "mcp", "mcbot2")]
    assert client.event_calls == [(2, 0, "mcbot2", ("chat_in", "chat_out"), 30)]


def test_cli_flags_parse_instance_bot_and_claim_chat(monkeypatch):
    monkeypatch.delenv("MCLAB_INSTANCE", raising=False)
    monkeypatch.delenv("MCB_BOT", raising=False)
    monkeypatch.delenv("MCB_CLAIM_CHAT", raising=False)
    opts = mcb_mcp.parse_args(
        ["--instance", "arena", "--bot", "mcbot2", "--claim-chat"]
    )
    assert (opts.instance, opts.bot, opts.claim_chat) == ("arena", "mcbot2", True)
    monkeypatch.setenv("MCLAB_INSTANCE", "play")
    monkeypatch.setenv("MCB_BOT", "default")
    monkeypatch.setenv("MCB_CLAIM_CHAT", "1")
    env_opts = mcb_mcp.parse_args([])
    assert (env_opts.instance, env_opts.bot, env_opts.claim_chat) == (
        "play",
        "default",
        True,
    )


def test_end_to_end_fleet_chat_and_per_bot_mcp_agents(monkeypatch):
    """Real Fleet + real HTTP Control API + fleet commander MCP + per-bot MCP."""
    from fake_mod_session import FakeSession

    from mclab.companion_api import ApiClient
    from mclab.companion_fleet import Fleet, Member
    from mclab.companion_host import Host
    from mclab.companion_intents import Actor
    from mclab.companion_names import bot_name_for

    monkeypatch.setattr(companion_intents, "_allowlisted", lambda uuid, name="": True)
    fake_teams.install(monkeypatch)  # the body's team book

    def make_member(bot_id):
        bot = {"id": bot_id, "name": bot_name_for(bot_id)}

        def make_session():
            sess = FakeSession()
            sess.auto_end = True  # the mod's goto is done as soon as it starts
            return sess

        host = Host(make_session, bot=bot, idle_s=0.01, retry_s=(0.01, 0.02))
        host.start()
        assert host.wait_ready(5)
        return Member(bot_id, bot, host)

    fleet = Fleet(make_member, limit=4)
    fleet.add()
    fleet.add()
    srv = serve(fleet, port=0, token="e2e-token")
    try:
        api = ApiClient(srv.port, "e2e-token")
        commander = Server(api, io.StringIO(), io.StringIO())
        bot2_agent = Server(
            api, io.StringIO(), io.StringIO(), bot="mcbot2", claim_chat=True
        )

        # Bot 2 agent claims chat ownership and checks teammates
        bot2_agent._ensure_claimed()
        bots = rpc(commander, "tools/call", {"name": "list_bots"})["result"][
            "structuredContent"
        ]["result"]["bots"]
        by_id = {b["id"]: b for b in bots}
        assert by_id["default"]["chat_mode"] == "talker"
        assert by_id["mcbot2"]["chat_mode"] == "external"

        # Player speaks in-game -> both agents can read it
        fleet.hear(
            Actor("chat", "Marc", "u-1", (1.0, 64.0, 2.0)),
            "MCBot2 scout ahead",
            {"named": ["mcbot2"], "engaged": ["mcbot2"]},
        )
        chat2 = rpc(bot2_agent, "tools/call", {"name": "read_chat"})["result"][
            "structuredContent"
        ]["result"]
        assert len(chat2["messages"]) == 1
        assert chat2["messages"][0]["sender"] == "Marc"
        assert chat2["messages"][0]["text"] == "MCBot2 scout ahead"

        # Bot 2 replies publicly -> default hears bot_chat, commander sees both
        assert (
            rpc(
                bot2_agent,
                "tools/call",
                {"name": "say", "arguments": {"text": "Scouting north!"}},
            )["result"]["isError"]
            is False
        )
        bot1_chat = rpc(
            commander,
            "tools/call",
            {"name": "read_chat", "arguments": {"bot": "default"}},
        )["result"]["structuredContent"]["result"]["messages"]
        assert any(
            m["kind"] == "bot_chat"
            and m["sender"] == "MCBot2"
            and m["text"] == "Scouting north!"
            for m in bot1_chat
        )
        all_chat = rpc(
            commander, "tools/call", {"name": "read_chat", "arguments": {"bot": "all"}}
        )["result"]["structuredContent"]["result"]["messages"]
        assert [m["text"] for m in all_chat] == [
            "MCBot2 scout ahead",
            "Scouting north!",
        ]

        # Bot 2 executes a job and commander sees job_finished via wait_events
        cursor = rpc(
            commander,
            "tools/call",
            {"name": "wait_events", "arguments": {"bot": "all", "timeout_s": 1}},
        )["result"]["structuredContent"]["result"]["latest"]
        started = rpc(
            bot2_agent,
            "tools/call",
            {"name": "goto", "arguments": {"x": 5, "y": 64, "z": 5}},
        )["result"]["structuredContent"]["result"]["job"]
        done = rpc(
            commander,
            "tools/call",
            {
                "name": "wait_events",
                "arguments": {
                    "after": cursor,
                    "timeout_s": 5,
                    "types": ["job_finished"],
                    "bot": "all",
                },
            },
        )["result"]["structuredContent"]["result"]["events"]
        assert any(
            e["bot"] == "mcbot2" and e["data"]["id"] == started["id"] for e in done
        )
        bot2_agent._release_claim()
        assert fleet.chat_mode("mcbot2") == "talker"
    finally:
        srv.shutdown()
        fleet.shutdown()


def test_end_to_end_team_coordination_between_external_mcp_and_built_in_coordinator(
    monkeypatch, tmp_path
):
    from fake_mod_session import FakeSession

    from mclab import companion_api, companion_intents
    from mclab.companion_coordinator import TeamCoordinator
    from mclab.companion_fleet import Fleet, Member
    from mclab.companion_host import Host
    from mclab.companion_names import bot_name_for
    from mclab.llm_chat import Reply

    monkeypatch.setattr(companion_intents, "_allowlisted", lambda u, n="": True)
    fake_teams.install(monkeypatch)  # the body's team book
    sessions = {}

    def factory(bot_id):
        bot = {"id": bot_id, "name": bot_name_for(bot_id)}

        def make_session():
            s = FakeSession()
            s.auto_end = True
            sessions.setdefault(bot_id, []).append(s)
            return s

        host = Host(make_session, bot=bot, idle_s=0.01)
        host.start()
        assert host.wait_ready(5)
        return Member(bot_id, bot, host, stop=[])

    class _StubBackend:
        def complete(self, messages, tools=None):
            return Reply(
                text=json.dumps(
                    {
                        "strategy": "Pinch Blue with MCBot2",
                        "orders": {
                            "MCBot": {"mode": "focus", "target": "MCBot3"},
                            "MCBot2": {"mode": "kite"},  # ignored: external!
                        },
                        "chat": [
                            {
                                "bot": "MCBot",
                                "text": "Focusing MCBot3!",
                                "scope": "team",
                            }
                        ],
                    }
                ),
                model="stub",
            )

    fleet = Fleet(factory, limit=4)
    fleet.add()  # default -> MCBot (talker, coordinated by built-in brain)
    fleet.add()  # mcbot2 -> MCBot2 (external MCP agent!)
    fleet.add()  # mcbot3 -> MCBot3 (blue team)
    coord = TeamCoordinator(
        fleet,
        backend=_StubBackend(),
        results_dir=tmp_path,
        interval_s=60.0,
        min_turn_gap_s=0.0,
        min_chat_gap_s=0.0,
    )
    fleet.attach_coordinator(coord)
    coord.start()
    srv = companion_api.serve(fleet, port=0, token="team-tok")
    try:
        api = companion_api.ApiClient(srv.port, "team-tok")
        commander = Server(api, io.StringIO(), io.StringIO())
        bot2_agent = Server(
            api, io.StringIO(), io.StringIO(), bot="mcbot2", claim_chat=True
        )
        bot2_agent._ensure_claimed()

        # Pinned bot does NOT expose set_teams; fleet commander DOES
        assert "set_teams" in {t["name"] for t in mcb_mcp._tools()}
        assert "set_teams" not in {
            t["name"] for t in mcb_mcp._tools(pinned_bot="mcbot2")
        }

        # Commander sets teams -> built-in coordinator plans for Red's MCBot
        out = rpc(
            commander,
            "tools/call",
            {
                "name": "set_teams",
                "arguments": {
                    "teams": {"red": ["MCBot", "MCBot2"], "blue": ["MCBot3"]},
                    "arena": "crossroads",
                    "mode": "teams",
                },
            },
        )["result"]
        assert out["isError"] is False
        fleet.push_match_snapshot(
            "crossroads",
            {
                "mode": "teams",
                "state": "running",
                "participants": [
                    {
                        "name": "MCBot",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [988, 102, 4],
                    },
                    {
                        "name": "MCBot2",
                        "team": "red",
                        "alive": True,
                        "health": 20.0,
                        "position": [991, 102, 4],
                    },
                    {
                        "name": "MCBot3",
                        "team": "blue",
                        "alive": True,
                        "health": 20.0,
                        "position": [1018, 102, 25],
                    },
                ],
                "wave_mobs": [],
            },
        )
        assert coord.wait_idle(5.0)

        # MCBot2 (external) reads team_chat from MCBot via read_chat!
        chat2 = rpc(bot2_agent, "tools/call", {"name": "read_chat"})["result"][
            "structuredContent"
        ]["result"]["messages"]
        assert any(
            m["kind"] == "team_chat"
            and m["sender"] == "MCBot"
            and m["text"] == "Focusing MCBot3!"
            for m in chat2
        )

        # MCBot2 sets its OWN tactic and sends a team_say back
        t = rpc(
            bot2_agent,
            "tools/call",
            {"name": "tactic", "arguments": {"mode": "flank", "target": "MCBot3"}},
        )["result"]
        assert t["isError"] is False
        assert t["structuredContent"]["result"]["tactic"]["mode"] == "flank"
        assert (
            rpc(
                bot2_agent,
                "tools/call",
                {"name": "team_say", "arguments": {"text": "Flanking behind MCBot3!"}},
            )["result"]["isError"]
            is False
        )

        # MCBot3 (Blue) saw ZERO of Red's team_say messages
        blue_chat = rpc(
            commander,
            "tools/call",
            {"name": "read_chat", "arguments": {"bot": "mcbot3"}},
        )["result"]["structuredContent"]["result"]["messages"]
        assert blue_chat == []

        # MCBot2 reads team_status and sees Red's plan and both messages
        ts = rpc(bot2_agent, "tools/call", {"name": "team_status"})["result"][
            "structuredContent"
        ]["result"]
        assert ts["team"] == "red"
        assert ts["plan"] == "Pinch Blue with MCBot2"
        assert len(ts["recent_messages"]) == 2
    finally:
        coord.stop()
        srv.shutdown()
        fleet.shutdown()
