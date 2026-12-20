"""Arena runtime, Python side: plans, wave presets, the bridge client, the CLI.

See docs/ARENA_RUNTIME.md.
"""

import json
import re
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest

from mclab import arena_cli, bridge
from mclab.arena import client as arena

PLAN = {
    "schema": 1,
    "name": "vault",
    "size": [9, 6, 9],
    "fills": [
        {"from": [0, 0, 0], "to": [8, 5, 8], "block": "minecraft:air"},
        {"from": [0, 0, 0], "to": [8, 0, 8], "block": "minecraft:stone"},
    ],
    "markers": {
        "teams": {"red": {"pads": [[1, 1, 1]]}, "blue": {"pads": [[7, 1, 7]]}},
        "mob_spawns": [[4, 1, 4]],
        "spectator": [4, 4, 4],
    },
    "capacity": {"teams": 2, "per_team": 10, "mobs": 15},
}


def put(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value))
    return path


# ---- plans and waves ---------------------------------------------------------


def test_load_plan_by_name_and_by_path(tmp_path):
    put(tmp_path / "vault.json", PLAN)
    assert arena.load_plan("vault", root=tmp_path) == PLAN
    other = put(tmp_path / "elsewhere" / "x.json", PLAN)
    assert arena.load_plan(str(other), root=tmp_path) == PLAN


def test_load_plan_says_what_is_missing_or_wrong(tmp_path):
    put(tmp_path / "other.json", PLAN)
    with pytest.raises(arena.ArenaError) as missing:
        arena.load_plan("vault", root=tmp_path)
    assert missing.value.reason == "no_plan" and "other" in missing.value.detail
    (tmp_path / "bad.json").write_text("{nope")
    with pytest.raises(arena.ArenaError) as broken:
        arena.load_plan("bad", root=tmp_path)
    assert broken.value.reason == "bad_plan"
    put(tmp_path / "list.json", [1])
    with pytest.raises(arena.ArenaError) as shape:
        arena.load_plan("list", root=tmp_path)
    assert shape.value.reason == "bad_plan"
    with pytest.raises(arena.ArenaError) as outside:
        arena.load_plan(
            "../etc/passwd", root=tmp_path
        )  # not a name: read as a path, and absent
    assert outside.value.reason == "no_plan"


def test_load_waves_takes_an_object_or_a_bare_list(tmp_path):
    waves = [{"mobs": {"minecraft:zombie": 2}, "delay_ticks": 10}]
    put(tmp_path / "a.json", {"waves": waves})
    put(tmp_path / "b.json", waves)
    assert arena.load_waves("a", root=tmp_path) == waves
    assert arena.load_waves("b", root=tmp_path) == waves
    assert arena.waves_presets(root=tmp_path) == ["a", "b"]
    assert arena.waves_presets(root=tmp_path / "nowhere") == []
    with pytest.raises(arena.ArenaError) as missing:
        arena.load_waves("c", root=tmp_path)
    assert missing.value.reason == "no_waves" and "a, b" in missing.value.detail


@pytest.mark.parametrize(
    "waves, text",
    [
        ([], "at least one"),
        ([{"mobs": {}}], "mobs"),
        ([{"mobs": {"zombie": 1}}], "namespaced"),
        ([{"mobs": {"minecraft:ender_dragon": 1}}], "not allowed"),
        ([{"mobs": {"minecraft:zombie": 0}}], "1..64"),
        ([{"mobs": {"minecraft:zombie": 1.5}}], "1..64"),
        ([{"mobs": {"minecraft:zombie": 65}}], "1..64"),
        ([{"mobs": {"minecraft:zombie": 1}, "delay_ticks": -1}], "delay_ticks"),
        ([{"mobs": {"minecraft:zombie": 1}, "delay_ticks": 72001}], "delay_ticks"),
        ([{"mobs": {"minecraft:zombie": 1}, "extra": 1}], "unknown"),
        (["x"], "object"),
        ([{"mobs": {f"minecraft:m{i}": 64 for i in range(5)}}], "256"),
        ([{"mobs": {"minecraft:zombie": 1}}] * 51, "50"),
        ([{"mobs": {"minecraft:zombie": 1}, "mob_cap": 0}], "mob_cap"),
        ([{"mobs": {"minecraft:zombie": 1}, "mob_cap": 129}], "1..128"),
        ([{"mobs": {"minecraft:zombie": 1}, "mob_cap": True}], "mob_cap"),
        ([{"mobs": {"minecraft:zombie": 1}, "mob_cap": "50"}], "mob_cap"),
    ],
)
def test_check_waves_refuses_what_the_runtime_would(waves, text):
    with pytest.raises(arena.ArenaError) as error:
        arena.check_waves(waves)
    assert error.value.reason == "bad_waves" and text in error.value.detail


def test_shipped_wave_presets_are_valid():
    names = arena.waves_presets()
    assert {"vault-raid", "mixed-10"} <= set(names)
    for name in names:
        waves = arena.load_waves(name)
        assert waves, name
    raid = arena.load_waves("vault-raid")
    kinds = [set(w["mobs"]) for w in raid]
    for mob in ("pillager", "vindicator", "witch", "evoker", "ravager"):
        assert any(f"minecraft:{mob}" in k for k in kinds), mob
    assert (
        max(sum(w["mobs"].values()) for w in raid) <= 15
    )  # the plan example's capacity
    first, last = sum(raid[0]["mobs"].values()), sum(raid[-1]["mobs"].values())
    assert last > first  # escalating
    mixed = arena.load_waves("mixed-10")
    assert sum(sum(w["mobs"].values()) for w in mixed) == 10
    assert len({m for w in mixed for m in w["mobs"]}) >= 4


def test_parse_teams():
    assert arena.parse_teams(["red=Ann,Bo", "blue=Cy"]) == {
        "red": ["Ann", "Bo"],
        "blue": ["Cy"],
    }
    assert arena.parse_teams(None) is None
    for bad in ("red", "=A", "red=", "Red Team=A"):
        with pytest.raises(arena.ArenaError):
            arena.parse_teams([bad])


# ---- the client --------------------------------------------------------------


class FakeTransport:
    """The mod as the client sees it: /events and /admin."""

    def __init__(self, replies=None, latest=5):
        self.events, self.sent, self.latest = [], [], latest
        self.replies = replies or {}
        self.gets = 0

    def get(self, path):
        self.gets += 1
        after = int(path.split("after=")[1])
        return {
            "latest_sequence": self.latest,
            "gap": False,
            "events": [e for e in self.events if e["sequence"] > after],
        }

    def post(self, path, payload):
        assert path == "/admin"
        self.sent.append(payload)
        for kind, data in self.replies.get(payload["op"], [("done", {})]):
            self.latest += 1
            self.events.append(
                {
                    "sequence": self.latest,
                    "type": kind if "_" in kind else f"{payload['op']}_{kind}",
                    "data": {
                        "request_sequence": payload["sequence"],
                        "request_id": payload["request_id"],
                        **data,
                    },
                }
            )
        return {"status": "queued"}


def client(transport, ticks=None):
    clock = iter(range(1000)) if ticks is None else iter(ticks)
    return arena.ArenaClient(
        transport, clock=lambda: next(clock), sleep=lambda _s: None
    )


def test_the_lab_needs_the_arena_protocol_it_speaks():
    current = {"arenas": [], "protocol": arena.PROTOCOL}
    arena.check_protocol(current)  # the same protocol: nothing to say
    for listing, reason in [
        ({"arenas": []}, "mod_outdated"),  # a mod from before the handshake
        ({"protocol": "2"}, "mod_outdated"),
        ({"protocol": arena.PROTOCOL - 1}, "mod_outdated"),
        ({"protocol": arena.PROTOCOL + 1}, "lab_outdated"),
    ]:
        with pytest.raises(arena.ArenaError) as caught:
            arena.check_protocol(listing)
        assert caught.value.reason == reason
    with pytest.raises(arena.ArenaError) as caught:
        arena.check_protocol({"arenas": []})
    assert "mcarena mod-install" in caught.value.detail


def test_require_protocol_asks_the_server_before_anything_starts():
    answer = {"arenas": [], "protocol": arena.PROTOCOL}
    t = FakeTransport({"arena_list": [("done", answer)]})
    assert client(t).require_protocol() == answer
    assert [p["op"] for p in t.sent] == ["arena_list"]
    old = FakeTransport({"arena_list": [("done", {"arenas": []})]})
    with pytest.raises(arena.ArenaError, match="mod_outdated"):
        client(old).require_protocol()


def test_the_lab_and_the_mod_name_the_same_arena_protocol():
    from mclab.paths import ROOT

    java = ROOT / "mcb-body/src/main/java/com/vulpine/mcb/arena/ArenaLogic.java"
    found = re.search(r"int PROTOCOL = (\d+);", java.read_text("utf-8"))
    assert found and int(found.group(1)) == arena.PROTOCOL


def test_start_sends_keep_inventory_only_when_requested():
    t = FakeTransport()
    c = client(t)
    c.start("vault", "teams", teams={"red": ["Ann"], "blue": ["Bob"]})
    c.start(
        "vault",
        "teams",
        teams={"red": ["Ann"], "blue": ["Bob"]},
        keep_inventory=True,
    )
    assert "keep_inventory" not in t.sent[0]
    assert t.sent[1]["keep_inventory"] is True


def test_call_sends_the_envelope_and_returns_the_answer_without_the_echo():
    t = FakeTransport({"arena_list": [("done", {"arenas": []})]})
    assert client(t).call("arena_list") == {"arenas": []}
    sent = t.sent[0]
    assert sent["op"] == "arena_list" and sent["schema_version"] == 1
    assert {"run_id", "episode_id", "body_id", "sequence", "request_id"} <= set(sent)
    assert isinstance(sent["sequence"], int)


def test_sequences_and_request_ids_are_unique_across_calls_and_clients():
    t = FakeTransport()
    c = client(t)
    c.call("arena_list")
    c.call("arena_list")
    other = client(t)
    other.call("arena_list")
    assert len({p["sequence"] for p in t.sent}) == 3
    assert len({p["request_id"] for p in t.sent}) == 3


def test_a_failed_answer_raises_with_the_reason_and_detail():
    t = FakeTransport(
        {
            "arena_start": [
                ("failed", {"reason": "arena_not_ready", "detail": "state is building"})
            ]
        }
    )
    with pytest.raises(arena.ArenaError) as error:
        client(t).call("arena_start", name="vault", mode="waves")
    assert (error.value.reason, error.value.detail) == (
        "arena_not_ready",
        "state is building",
    )
    assert "arena_not_ready" in str(error.value)


def test_events_of_other_requests_are_ignored_and_a_silent_mod_times_out():
    t = FakeTransport({"arena_list": []})
    t.events.append(
        {
            "sequence": 99,
            "type": "arena_list_done",
            "data": {"request_sequence": 1, "request_id": "other"},
        }
    )
    with pytest.raises(arena.ArenaError) as error:
        client(t).call("arena_list", timeout=3)
    assert error.value.reason == "timeout"


def test_only_events_after_the_send_count():
    t = FakeTransport({"arena_list": []}, latest=3)
    t.events.append(
        {
            "sequence": 2,
            "type": "arena_list_done",
            "data": {"request_sequence": 0, "request_id": "stale"},
        }
    )
    with pytest.raises(arena.ArenaError):
        client(t).call("arena_list", timeout=2)


def test_build_start_stop_status_remove_list_send_their_fields():
    t = FakeTransport()
    c = client(t)
    c.build(PLAN, [10, 64, 10], name="v2", dimension="minecraft:the_nether")
    c.build(PLAN, [0, 0, 0])
    c.remove("vault", restore=True)
    c.status("vault")
    c.list()
    c.start(
        "vault",
        "waves",
        waves=[{"mobs": {"minecraft:zombie": 1}}],
        participants=["Ann"],
    )
    c.start("vault", "teams", teams={"red": ["A"], "blue": ["B"]})
    c.stop("vault")
    fields = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert fields[0] == {
        "plan": PLAN,
        "origin": [10, 64, 10],
        "name": "v2",
        "dimension": "minecraft:the_nether",
    }
    assert fields[1] == {"plan": PLAN, "origin": [0, 0, 0]}
    assert fields[2] == {"name": "vault", "restore": True}
    assert fields[3] == fields[7] == {"name": "vault"}
    assert fields[4] == {}
    assert fields[5] == {
        "name": "vault",
        "mode": "waves",
        "waves": [{"mobs": {"minecraft:zombie": 1}}],
        "participants": ["Ann"],
    }
    assert fields[6] == {
        "name": "vault",
        "mode": "teams",
        "teams": {"red": ["A"], "blue": ["B"]},
    }
    assert [p["op"] for p in t.sent] == [
        "arena_build", "arena_build", "arena_remove", "arena_status", "arena_list",
        "arena_start", "arena_start", "arena_stop",
    ]  # fmt: skip


def test_start_checks_waves_before_sending():
    t = FakeTransport()
    with pytest.raises(arena.ArenaError) as error:
        client(t).start("vault", "waves", waves=[{"mobs": {}}])
    assert error.value.reason == "bad_waves" and not t.sent


def test_wait_for_returns_the_arena_event_or_gives_up():
    t = FakeTransport()
    c = client(t)
    c.call("arena_list")
    t.events.append(
        {
            "sequence": 50,
            "type": "arena_build_progress",
            "data": {"name": "vault", "percent": 10},
        }
    )
    t.events.append({"sequence": 51, "type": "arena_built", "data": {"name": "other"}})
    t.events.append(
        {"sequence": 52, "type": "arena_built", "data": {"name": "vault", "placed": 9}}
    )
    seen = []
    event = c.wait_for(
        "vault",
        {"arena_built", "arena_build_aborted"},
        timeout=30,
        on_event=seen.append,
    )
    assert event["type"] == "arena_built" and event["data"]["placed"] == 9
    assert [e["type"] for e in seen] == ["arena_build_progress"]
    with pytest.raises(arena.ArenaError) as error:
        c.wait_for("vault", {"arena_match_won"}, timeout=2)
    assert error.value.reason == "timeout"


def test_a_build_that_ends_in_the_answers_batch_is_still_waited_for():
    # A small arena is built within one poll of its answer: the answer and arena_built
    # come in the same batch, and the wait that follows still sees the build end.
    t = FakeTransport(
        replies={
            "arena_build": [
                ("done", {"name": "duel"}),
                ("arena_built", {"name": "duel", "placed": 3}),
            ]
        }
    )
    c = client(t)
    assert c.build_design("duel")["name"] == "duel"
    event = c.wait_for("duel", {"arena_built", "arena_build_aborted"}, timeout=5)
    assert event["data"]["placed"] == 3


def test_events_after_the_one_waited_for_are_kept_for_the_next_wait():
    t = FakeTransport()
    c = client(t)
    c.call("arena_list")
    t.events += [
        {"sequence": 70, "type": "arena_built", "data": {"name": "vault"}},
        {"sequence": 71, "type": "arena_match_won", "data": {"name": "vault"}},
    ]
    assert c.wait_for("vault", {"arena_built"}, timeout=5)["sequence"] == 70
    assert c.wait_for("vault", {"arena_match_won"}, timeout=5)["sequence"] == 71


def test_wait_for_surfaces_an_aborted_build_as_the_event():
    t = FakeTransport()
    c = client(t)
    c.call("arena_list")
    t.events.append(
        {
            "sequence": 60,
            "type": "arena_build_aborted",
            "data": {"name": "vault", "reason": "chunks_not_loaded"},
        }
    )
    event = c.wait_for("vault", {"arena_built", "arena_build_aborted"}, timeout=5)
    assert event["data"]["reason"] == "chunks_not_loaded"


# ---- the real HTTP transport against a local server ---------------------------


class Handler(BaseHTTPRequestHandler):
    log = []

    def do_GET(self):  # noqa: N802
        self.log.append(("GET", self.path, self.headers.get("Authorization")))
        self.reply(200, {"latest_sequence": 7, "gap": False, "events": []})

    def do_POST(self):  # noqa: N802
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.log.append(("POST", self.path, self.headers.get("Authorization"), body))
        self.reply(202 if body.get("op") != "boom" else 413, {"status": "queued"})

    def reply(self, code, value):
        data = json.dumps(value).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *_):
        pass


def test_http_transport_sends_the_bearer_token_and_maps_errors():
    Handler.log = []
    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        transport = arena.HttpTransport(server.server_port, "s" * 32)
        assert transport.get("/events?after=0")["latest_sequence"] == 7
        assert transport.post("/admin", {"op": "arena_list"}) == {"status": "queued"}
        assert all(entry[2] == "Bearer " + "s" * 32 for entry in Handler.log)
        with pytest.raises(arena.ArenaError) as too_big:
            transport.post("/admin", {"op": "boom"})
        assert too_big.value.reason == "http_413"
    finally:
        server.shutdown()
    with pytest.raises(arena.ArenaError) as down:
        arena.HttpTransport(server.server_port, "s" * 32, timeout=0.2).get(
            "/events?after=0"
        )
    assert down.value.reason == "unreachable"


def test_from_state_reads_the_token_and_the_configured_port(tmp_path):
    state = put(tmp_path / "state.json", {"token": "t" * 32, "launch_id": "L"})
    made = arena.ArenaClient.from_state(
        state_file=state, settings={"bridge_port": 4321}
    )
    assert (made.transport.port, made.transport.token) == (4321, "t" * 32)
    with pytest.raises(arena.ArenaError) as down:
        arena.ArenaClient.from_state(
            state_file=tmp_path / "none.json", settings={"bridge_port": 1}
        )
    assert down.value.reason == "server_not_running"


# ---- the CLI -----------------------------------------------------------------


class Recorder:
    """Stands in for ArenaClient: records calls, answers from ``answers``."""

    def __init__(self, answers=None, fail=None):
        self.calls, self.answers, self.fail = [], answers or {}, fail

    def __getattr__(self, name):
        def call(*args, **kwargs):
            self.calls.append((name, args, kwargs))
            if self.fail:
                raise arena.ArenaError(*self.fail)
            return self.answers.get(name, {"ok_for": name})

        return call


def run(argv, recorder, tmp_path, capsys):
    code = arena_cli.main(argv, client=recorder, arenas=tmp_path)
    return code, json.loads(capsys.readouterr().out)


def test_cli_build_reads_the_plan_and_the_origin(tmp_path, capsys):
    put(tmp_path / "custom.json", PLAN)
    rec = Recorder()
    code, out = run(
        ["build", "custom", "--at", "10", "64", "-5"], rec, tmp_path, capsys
    )
    assert code == 0 and out["ok"] is True
    assert rec.calls == [
        ("build", (PLAN, [10, 64, -5]), {"name": None, "dimension": None})
    ]
    run(
        [
            "build",
            "custom",
            "--at",
            "1",
            "2",
            "3",
            "--as",
            "v2",
            "--dimension",
            "minecraft:the_end",
        ],
        rec,
        tmp_path,
        capsys,
    )
    assert rec.calls[-1] == (
        "build",
        (PLAN, [1, 2, 3]),
        {"name": "v2", "dimension": "minecraft:the_end"},
    )
    other = put(tmp_path / "x" / "p.json", PLAN)
    run(
        ["build", "ignored", "--plan", str(other), "--at", "0", "0", "0"],
        rec,
        tmp_path,
        capsys,
    )
    assert rec.calls[-1][1][0] == PLAN


def test_cli_build_without_at_takes_the_first_free_slot(tmp_path, capsys):
    put(tmp_path / "custom.json", PLAN)
    rec = Recorder()
    code, _ = run(["build", "custom"], rec, tmp_path, capsys)
    assert code == 0
    assert rec.calls == [("build", (PLAN, None), {"name": None, "dimension": None})]


def test_cli_build_a_design_asks_the_mod_for_it(tmp_path, capsys):
    rec = Recorder()
    code, out = run(["build", "vault"], rec, tmp_path, capsys)
    assert code == 0 and out["ok"] is True
    assert rec.calls == [
        ("build_design", ("vault",), {"at": None, "name": None, "dimension": None})
    ]
    run(["build", "duel", "--at", "1", "2", "3", "--as", "d2"], rec, tmp_path, capsys)
    assert rec.calls[-1] == (
        "build_design",
        ("duel",),
        {"at": [1, 2, 3], "name": "d2", "dimension": None},
    )
    # --plan wins over the design of the same name
    other = put(tmp_path / "x" / "p.json", PLAN)
    run(["build", "vault", "--plan", str(other)], rec, tmp_path, capsys)
    assert rec.calls[-1][0] == "build" and rec.calls[-1][1][0] == PLAN


def test_cli_build_wait_follows_the_job_to_the_end(tmp_path, capsys):
    put(tmp_path / "custom.json", PLAN)
    rec = Recorder(
        {"wait_for": {"type": "arena_built", "data": {"name": "custom", "placed": 5}}}
    )
    code, out = run(
        ["build", "custom", "--at", "0", "0", "0", "--wait"], rec, tmp_path, capsys
    )
    assert code == 0 and out["built"]["placed"] == 5
    assert [c[0] for c in rec.calls] == ["build", "wait_for"]
    assert rec.calls[1][1][0] == PLAN["name"]
    rec = Recorder(
        {
            "wait_for": {
                "type": "arena_build_aborted",
                "data": {"name": "custom", "reason": "chunks_not_loaded"},
            }
        }
    )
    code, out = run(
        ["build", "custom", "--at", "0", "0", "0", "--wait"], rec, tmp_path, capsys
    )
    assert code == 1 and out["reason"] == "chunks_not_loaded"


def test_cli_build_wait_on_a_design_follows_its_registered_name(tmp_path, capsys):
    rec = Recorder({"wait_for": {"type": "arena_built", "data": {"name": "v2"}}})
    code, _ = run(["build", "vault", "--as", "v2", "--wait"], rec, tmp_path, capsys)
    assert code == 0
    assert rec.calls[1][0] == "wait_for" and rec.calls[1][1][0] == "v2"
    rec = Recorder(
        {
            "build_design": {"name": "vault-2"},
            "wait_for": {"type": "arena_built", "data": {"name": "vault-2"}},
        }
    )
    run(["build", "vault", "--wait"], rec, tmp_path, capsys)
    assert rec.calls[1][1][0] == "vault-2"


def test_cli_prepare_readies_the_lobby_and_the_arena(tmp_path, capsys):
    rec = Recorder(
        {"prepare": {"arena": "vault", "origin": [64, 100, 0], "built": ["vault"]}}
    )
    code, out = run(["prepare", "vault", "--timeout", "30"], rec, tmp_path, capsys)
    assert code == 0 and out == {
        "ok": True,
        "arena": "vault",
        "origin": [64, 100, 0],
        "built": ["vault"],
    }
    (name, args, kwargs) = rec.calls[0]
    assert (name, args, kwargs["timeout"]) == ("prepare", ("vault",), 30.0)
    kwargs["echo"]("building vault")  # progress goes to stderr, not the JSON
    assert capsys.readouterr().err == "building vault\n"


def test_cli_start_waves_loads_the_preset_and_players(tmp_path, capsys):
    put(
        tmp_path / "waves" / "tiny.json", {"waves": [{"mobs": {"minecraft:zombie": 1}}]}
    )
    rec = Recorder()
    code, _ = run(
        ["start", "vault", "--waves", "tiny", "--players", "Ann", "Bo"],
        rec,
        tmp_path,
        capsys,
    )
    assert code == 0
    assert rec.calls[0] == (
        "start",
        ("vault", "waves"),
        {
            "waves": [{"mobs": {"minecraft:zombie": 1}}],
            "participants": ["Ann", "Bo"],
            "teams": None,
        },
    )
    code, out = run(
        ["start", "vault"], rec, tmp_path, capsys
    )  # waves mode with no waves named
    assert code == 1 and out["reason"] == "bad_request" and "tiny" in out["detail"]
    code, out = run(
        ["start", "vault", "--waves", "tiny", "--team", "red=A"], rec, tmp_path, capsys
    )
    assert code == 1 and out["reason"] == "bad_request"
    code, out = run(
        ["start", "vault", "--mode", "teams", "--waves", "tiny"], rec, tmp_path, capsys
    )
    assert code == 1 and out["reason"] == "bad_request"


def test_cli_start_teams(tmp_path, capsys):
    rec = Recorder()
    code, _ = run(
        ["start", "vault", "--mode", "teams", "--team", "red=A,B", "--team", "blue=C"],
        rec,
        tmp_path,
        capsys,
    )
    assert code == 0
    assert rec.calls[0] == (
        "start",
        ("vault", "teams"),
        {
            "waves": None,
            "participants": None,
            "teams": {"red": ["A", "B"], "blue": ["C"]},
        },
    )
    run(
        ["start", "vault", "--mode", "teams", "--players", "A", "B"],
        rec,
        tmp_path,
        capsys,
    )
    assert rec.calls[-1][2]["participants"] == ["A", "B"]


def test_cli_simple_ops(tmp_path, capsys):
    rec = Recorder()
    for argv, call in [
        (["stop", "vault"], ("stop", ("vault",), {})),
        (["status", "vault"], ("status", ("vault",), {})),
        (["list"], ("list", (), {})),
        (["remove", "vault"], ("remove", ("vault",), {"restore": False})),
        (["remove", "vault", "--restore"], ("remove", ("vault",), {"restore": True})),
    ]:
        code, out = run(argv, rec, tmp_path, capsys)
        assert code == 0 and out["ok"] is True
        assert rec.calls[-1] == call


def test_cli_reports_failures_as_json_and_exit_one(tmp_path, capsys):
    rec = Recorder(fail=("arena_not_ready", "state is building"))
    code, out = run(["status", "vault"], rec, tmp_path, capsys)
    assert code == 1 and out == {
        "ok": False,
        "reason": "arena_not_ready",
        "detail": "state is building",
    }
    put(tmp_path / "waves" / "bad.json", [{"mobs": {}}])
    code, out = run(["start", "vault", "--waves", "bad"], Recorder(), tmp_path, capsys)
    assert code == 1 and out["reason"] == "bad_waves"
    code, out = run(
        ["build", "missing", "--at", "0", "0", "0"], Recorder(), tmp_path, capsys
    )
    assert code == 1 and out["reason"] == "no_plan"


def test_cli_status_prints_the_answer(tmp_path, capsys):
    rec = Recorder({"status": {"name": "vault", "state": "built"}})
    code, out = run(["status", "vault"], rec, tmp_path, capsys)
    assert code == 0 and out == {"ok": True, "name": "vault", "state": "built"}


def test_cli_rejects_a_bad_arena_name(tmp_path, capsys):
    with pytest.raises(SystemExit) as error:
        arena_cli.main(["status", "Bad Name"], client=Recorder(), arenas=tmp_path)
    assert error.value.code == 2


def test_cli_builds_the_real_client_when_none_is_given(monkeypatch, tmp_path, capsys):
    made = Recorder()
    monkeypatch.setattr(
        arena.ArenaClient, "from_state", classmethod(lambda cls, **_: made)
    )
    assert arena_cli.main(["list"]) == 0
    assert made.calls == [("list", (), {})]
    capsys.readouterr()

    def down(cls, **_):
        raise arena.ArenaError("server_not_running", "start the server")

    monkeypatch.setattr(arena.ArenaClient, "from_state", classmethod(down))
    assert arena_cli.main(["list"]) == 1
    assert json.loads(capsys.readouterr().out)["reason"] == "server_not_running"


def test_mclab_cli_routes_arena_to_the_arena_cli(monkeypatch):
    from mclab import cli

    seen = []
    monkeypatch.setattr(arena_cli, "main", lambda argv: seen.append(argv) or 0)
    monkeypatch.setattr("sys.argv", ["mcplay", "arena", "list"])
    assert cli.main() == 0
    assert seen == [["list"]]


# ---- the bridge knows the ops --------------------------------------------------


def test_the_bridge_routes_arena_ops_to_the_body_mod():
    assert set(arena.OPS) <= bridge.BODY_OPS
    assert arena.OPS == (
        "arena_build",
        "arena_remove",
        "arena_list",
        "arena_status",
        "arena_start",
        "arena_stop",
        "arena_spawn",
        "arena_op",
        "arena_kit",
        "arena_board",
        "arena_recap",
        "arena_lobby_view",
        "arena_plan",
        "arena_kits",
    )


def test_a_match_of_a_series_says_which_and_the_lobby_gets_its_board_and_chat():
    t = FakeTransport()
    c = client(t)
    c.start("duel", "teams", teams={"red": ["Ann"], "blue": ["Bo"]}, series=(2, 5))
    rows = [{"text": "Red", "value": "2 wins", "color": "red", "bold": True}]
    c.board("duel", "duel · 2 of 5", rows)
    c.clear_board("duel")
    lines = [[{"text": "Red 2", "color": "red", "bold": True}]]
    players = [{"name": "Ann", "team": "red", "dealt": 70.5}]
    c.recap("duel", "duel · final standings", players, teams=["red"], lines=lines)
    c.recap("vault", "vault · final standings", [{"name": "Ann"}])
    fields = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert fields[0]["series"] == {"match": 2, "of": 5}
    assert fields[1] == {"name": "duel", "title": "duel · 2 of 5", "rows": rows}
    assert fields[2] == {"name": "duel", "clear": True}
    title = "duel · final standings"
    assert fields[3] == {"name": "duel", "title": title, "players": players,
                         "teams": ["red"], "lines": lines}  # fmt: skip
    assert fields[4] == {"name": "vault", "title": "vault · final standings",
                         "players": [{"name": "Ann"}]}  # fmt: skip
    assert [p["op"] for p in t.sent] == [
        "arena_start", "arena_board", "arena_board", "arena_recap", "arena_recap",
    ]  # fmt: skip


def test_names_match_the_runtime_rule():
    assert re.fullmatch(arena.NAME.pattern, "vault-2_a")
    assert not arena.NAME.fullmatch("Vault")
    assert not arena.NAME.fullmatch("a" * 33)


def test_the_world_ops_and_a_match_with_an_exit_send_their_fields():
    t = FakeTransport()
    c = client(t)
    c.start(
        "hall", "race", waves=[{"mobs": {"minecraft:zombie": 2}}],
        teams={"red": ["Ann"], "blue": ["Bo"]}, exit=(0, 102, 0),
    )  # fmt: skip
    c.start("hall", "teams", teams={"red": ["Ann"], "blue": ["Bo"]}, waves=[])
    c.spawn((0, 102, 0))
    c.op("Ann")
    c.op("Bo", op=False)
    kit = [{"item": "minecraft:iron_sword", "count": 1}]
    c.kit(["Ann", "Bo"], kit)
    fields = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert fields[0] == {
        "name": "hall", "mode": "race", "waves": [{"mobs": {"minecraft:zombie": 2}}],
        "teams": {"red": ["Ann"], "blue": ["Bo"]}, "exit": [0, 102, 0],
    }  # fmt: skip
    assert fields[1] == {
        "name": "hall",
        "mode": "teams",
        "teams": {"red": ["Ann"], "blue": ["Bo"]},
    }, "no waves: a team match without mobs"
    assert fields[2] == {"position": [0, 102, 0]}
    assert fields[3] == {"player": "Ann", "operator": True}
    assert fields[4] == {"player": "Bo", "operator": False}
    assert fields[5] == {
        "players": ["Ann", "Bo"],
        "kit": {"give": kit, "clear_inventory": True, "heal": True, "wear": True},
    }
    assert [p["op"] for p in t.sent][2:] == [
        "arena_spawn", "arena_op", "arena_op", "arena_kit",
    ]  # fmt: skip


def test_a_kit_can_keep_what_each_player_carries():
    t = FakeTransport()
    client(t).kit(["Ann"], None)
    (sent,) = t.sent
    assert sent["kit"] == {"heal": True}, "no kit: healed, inventory untouched"


def test_normalize_respawns_validates_and_normalizes():
    assert arena.normalize_respawns() == ("elimination", 0, None)
    assert arena.normalize_respawns("elimination", 0) == ("elimination", 0, None)
    assert arena.normalize_respawns("player", 2, 40) == ("player", 2, 40)
    assert arena.normalize_respawns("team", 3) == ("team", 3, None)
    assert arena.normalize_respawns("player", 0) == ("elimination", 0, None)
    assert arena.normalize_respawns("team", 0, 20) == ("elimination", 0, 20)
    for args in [
        ("bogus", 1, None),
        ("elimination", 1, None),
        ("player", None, None),
        ("team", -1, None),
        ("team", 100, None),
        ("team", True, None),
        ("team", 1, -1),
        ("team", 1, 9999),
    ]:
        with pytest.raises(arena.ArenaError) as caught:
            arena.normalize_respawns(*args)
        assert caught.value.reason == "bad_request"


def test_start_sends_respawn_fields_only_when_configured():
    t = FakeTransport()
    c = client(t)
    c.start("duel", "teams", teams={"red": ["Ann"], "blue": ["Bob"]})
    c.start(
        "duel",
        "teams",
        teams={"red": ["Ann"], "blue": ["Bob"]},
        respawn_mode="team",
        respawn_count=2,
        respawn_delay_ticks=40,
    )
    c.start(
        "duel",
        "teams",
        teams={"red": ["Ann"], "blue": ["Bob"]},
        respawn_mode="player",
        respawn_count=0,
    )
    fields = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert "respawn_mode" not in fields[0] and "respawn_count" not in fields[0]
    assert fields[1]["respawn_mode"] == "team"
    assert fields[1]["respawn_count"] == 2
    assert fields[1]["respawn_delay_ticks"] == 40
    assert "respawn_mode" not in fields[2] and "respawn_count" not in fields[2]
    with pytest.raises(arena.ArenaError) as bad:
        c.start(
            "vault",
            "waves",
            waves=[{"mobs": {"minecraft:zombie": 1}}],
            respawn_mode="player",
            respawn_count=1,
        )
    assert bad.value.reason == "bad_request"
    assert len(t.sent) == 3


def test_start_sends_team_mobs_and_team_mob_kits_only_in_teams_mode():
    t = FakeTransport()
    c = client(t)
    mobs = {
        "red": [{"type": "minecraft:skeleton", "count": 2}],
        "blue": [{"type": "minecraft:zombie", "count": 3}],
    }
    kits = {"red": {"give": [{"item": "minecraft:bow", "count": 1}]}}
    c.start("crossroads", "teams", team_mobs=mobs, team_mob_kits=kits)
    fields = {k: v for k, v in t.sent[0].items() if k not in arena.ENVELOPE}
    assert fields == {
        "name": "crossroads",
        "mode": "teams",
        "team_mobs": mobs,
        "team_mob_kits": kits,
    }
    with pytest.raises(arena.ArenaError) as bad_mode:
        c.start(
            "vault",
            "waves",
            waves=[{"mobs": {"minecraft:zombie": 1}}],
            team_mobs=mobs,
        )
    assert bad_mode.value.reason == "bad_request"
    with pytest.raises(arena.ArenaError) as bad_mob:
        c.start(
            "crossroads",
            "teams",
            team_mobs={"red": [{"type": "minecraft:villager", "count": 1}]},
        )
    assert bad_mob.value.reason == "unsupported_mob"
    assert len(t.sent) == 1


def test_the_lobby_view_op_carries_the_menu_fields_to_the_named_lobby():
    t = FakeTransport()
    c = client(t)
    c.lobby_view(signs={"ready": ["Ready"]}, close=["Ann"])
    c.lobby_view("hub", show={"Ann": {"screen": "home"}})
    sent = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert sent[0] == {"name": "lobby", "signs": {"ready": ["Ready"]}, "close": ["Ann"]}
    assert sent[1] == {"name": "hub", "show": {"Ann": {"screen": "home"}}}
    assert [p["op"] for p in t.sent] == ["arena_lobby_view"] * 2


def test_protocol_7_adds_the_lobby_view():
    assert arena.PROTOCOL >= 7


def test_a_wave_may_hold_more_mobs_at_once_than_its_arena_does():
    # protocol 9+: a wave's mob_cap (1..MAX_MOB_CAP) overrides the arena's capacity
    assert arena.PROTOCOL >= 9 and arena.MAX_MOB_CAP == 128
    arena.check_waves(
        [
            {"mobs": {"minecraft:zombie": 64, "minecraft:husk": 36}, "mob_cap": 100},
            {"mobs": {"minecraft:zombie": 1}},
        ]
    )


def test_protocol_10_adds_the_kit_library_and_kits_on_start_and_kit():
    assert arena.PROTOCOL >= 10
    t = FakeTransport()
    c = client(t)
    kits = {"mode": "everyone_random", "reroll_on_respawn": True}
    roles = {"players": {"Ann": "medic"}, "preset": "raid"}
    c.start("hall", "teams", teams={"red": ["Ann"], "blue": ["Bo"]}, kits=kits)
    c.start("hall", "teams", teams={"red": ["Ann"], "blue": ["Bo"]}, roles=roles)
    c.start("hall", "teams", teams={"red": ["Ann"], "blue": ["Bo"]})
    c.kit(["Ann", "Bo"], kits=kits, roles=roles)
    c.kit(["Ann"], roles=roles)
    sent = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert sent[0]["kits"] == kits and "roles" not in sent[0]
    assert sent[1]["roles"] == roles and "kits" not in sent[1]
    assert "kits" not in sent[2] and "roles" not in sent[2]
    assert sent[3] == {"players": ["Ann", "Bo"], "kits": kits, "roles": roles}
    assert sent[4] == {"players": ["Ann"], "roles": roles}, "no kit object alongside"


def test_the_kit_library_actions_send_their_fields_and_drop_the_empty_ones():
    t = FakeTransport()
    c = client(t)
    spec = {"name": "Duelist", "items": []}
    c.list_kits()
    c.list_kits(catalog=True, include_compiled=False)
    c.get_kit("fighter")
    c.get_kit("fighter", include_compiled=False)
    c.kit_catalog()
    c.check_kit(spec)
    c.create_kit(spec)
    c.update_kit("duelist", spec)
    c.delete_kit("duelist")
    c.duplicate_kit("fighter", name="Copy", tweak={"remove_items": ["minecraft:bow"]})
    c.duplicate_kit("fighter")
    sent = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert [p["op"] for p in t.sent] == ["arena_kits"] * 11
    assert sent == [
        {"action": "list"},
        {"action": "list", "catalog": True, "include_compiled": False},
        {"action": "get", "id": "fighter"},
        {"action": "get", "id": "fighter", "include_compiled": False},
        {"action": "catalog"},
        {"action": "check", "kit": spec},
        {"action": "create", "kit": spec},
        {"action": "update", "id": "duelist", "kit": spec},
        {"action": "delete", "id": "duelist"},
        {
            "action": "duplicate",
            "id": "fighter",
            "name": "Copy",
            "tweak": {"remove_items": ["minecraft:bow"]},
        },
        {"action": "duplicate", "id": "fighter"},
    ]


def test_a_refused_kit_raises_with_the_mods_issues():
    t = FakeTransport(
        {
            "arena_kits": [
                (
                    "failed",
                    {
                        "reason": "invalid_kit",
                        "detail": "2 problems",
                        "issues": ["sharpness 100 is above 5", "no such item"],
                    },
                )
            ]
        }
    )
    with pytest.raises(arena.ArenaError) as error:
        client(t).create_kit({"name": "OP", "items": []})
    assert error.value.reason == "invalid_kit"
    assert error.value.issues == ["sharpness 100 is above 5", "no such item"]
    plain = arena.ArenaError("timeout", "slow")
    assert plain.issues == []


def test_protocol_8_adds_the_lobby_views_strip_and_action_bar():
    assert arena.PROTOCOL >= 8
    t = FakeTransport()
    client(t).lobby_view(
        strip=["Ann"], actionbar={"Ann": {"text": "Ready!", "color": "green"}}
    )
    (sent,) = [{k: v for k, v in p.items() if k not in arena.ENVELOPE} for p in t.sent]
    assert sent == {
        "name": "lobby",
        "strip": ["Ann"],
        "actionbar": {"Ann": {"text": "Ready!", "color": "green"}},
    }
