"""Companion session: the host's hand on the mod for one body (fakes, no server)."""

import json
from contextlib import contextmanager
from types import SimpleNamespace
from urllib.error import HTTPError

import pytest

from mclab import companion_session as cs
from mclab.body_ops import BodyDied, Result
from mclab.companion_intents import Actor
from mclab.companion_jobs import JobSpec

# --- fakes ---------------------------------------------------------------------------


def _player(name, pos):
    return {"type": cs.PLAYER, "name": name, "position": list(pos)}


def _row(pos=(0.5, 64.0, 0.5), state="ready", health=20.0, entities=(), tick=1, inv=()):
    return {
        "tick": tick,
        "state": "running" if state == "ready" else state,
        "body_state": state,
        "body": {
            "position": list(pos) if pos else None,
            "health": health,
            "food": 18,
            "inventory": list(inv),
        },
        "visible_entities": list(entities),
    }


class FakeBridge:
    def __init__(self, rows=(), http_state=None):
        self.rows = list(rows)
        self.sent, self.acks, self.trimmed = [], [], []
        self.events, self.samples = [], []
        self.http_state = http_state if http_state is not None else {"state": "running"}
        self.closed = False
        self.log_level = "live"
        self.log_changes = []
        self.log_error = None
        self.default = _row()
        # job ops: every op sent, the reason a refused one fails with, and the
        # snapshots a job is read as (the last repeating; an exception is raised)
        self.body_id = "body-1"
        self.ops, self.refuse, self.jobs = [], {}, []
        self.refuse_detail = {}
        self.order = {}  # the team book's order for this body
        # the guard in the mod: its settings, as defense_set and defense_stop serve them
        self.guard = {
            "defending": False,
            "resting_ticks": 0,
            "policy": {"floor_health": 6, "threat_radius": 12},
            "enabled": True,
        }
        # the world's place book, as the body's place ops serve it
        self.book = FakePlaces()

    def send(self, op, **fields):
        self.sent.append((op, fields))
        return {"op": op}

    def acknowledge(self, request, kind, timeout=None):
        self.acks.append((request["op"], kind))

    def set_log_level(self, level):
        if self.log_error is not None:
            raise self.log_error
        self.log_level = level
        self.log_changes.append(level)

    def envelope(self, op, **fields):
        return {"op": op, "sequence": len(self.ops), **fields}

    def send_raw(self, payload, lab=None):
        assert lab is False  # served by the body mod
        op = payload["op"]
        self.ops.append(payload)
        reply = {"request_sequence": payload["sequence"]}
        if op in self.refuse:
            kind, reply["reason"] = f"{op}_failed", self.refuse[op]
            reply["detail"] = self.refuse_detail.get(op, "")
        else:
            kind = f"{op}_done"
            if op in ("places", "place_set", "place_remove"):
                reply.update(self.book.serve(op, payload))
            if op == "defense_set":
                for key, value in payload.items():
                    if key == "enabled":
                        self.guard["enabled"] = value
                    elif key in cs.DEFENSE_SETTINGS:
                        self.guard["policy"][key] = value
            if op == "directive":
                order = {
                    k: v for k, v in payload.items() if k not in ("op", "sequence")
                }
                self.order.update(order)
                reply["directive"] = dict(self.order)
            if op in ("defense_set", "defense_stop"):
                reply["defense"] = json.loads(json.dumps(self.guard))
        self.events.append({"type": kind, "data": reply})

    def wait(self, predicate, timeout=None):
        assert predicate(self.state())

    def http(self, path):
        if path.startswith("/jobs?id="):
            value = self.jobs.pop(0) if len(self.jobs) > 1 else self.jobs[0]
            if isinstance(value, Exception):
                raise value
            return value
        if isinstance(self.http_state, Exception):
            raise self.http_state
        return self.http_state

    def state(self):
        row = self.rows.pop(0) if self.rows else self.default
        self.samples.append(row)
        return row

    def trim(self, keep):
        self.trimmed.append(keep)

    def close(self):
        self.closed = True


class FakePlaces:
    """The place book behind the body's place ops. A test edits it directly (``add``)
    as the Java side does by itself (home, death)."""

    def __init__(self):
        self.places = {}
        self.feet = (0, 64, 0)  # where the body stands: place_set's default cell

    def listed(self):
        return [
            {
                "name": p.name,
                "kind": p.kind,
                "position": list(p.position),
                "provenance": p.provenance,
            }
            for p in sorted(self.places.values(), key=lambda p: p.name)
        ]

    def named(self, name):
        return self.places.get(name)

    def add(self, name, position, *, kind="place", provenance="named"):
        place = SimpleNamespace(
            name=name, kind=kind, position=tuple(position), provenance=provenance
        )
        self.places[name] = place
        return place

    def serve(self, op, payload):
        if op == "places":
            return {"places": self.listed()}
        if op == "place_remove":
            return {"removed": self.places.pop(payload["name"], None) is not None}
        where = payload.get("pos") or self.feet
        place = self.add(payload["name"], where)
        return {
            "place": {
                "name": place.name,
                "kind": place.kind,
                "position": list(place.position),
                "provenance": place.provenance,
            }
        }


class FakeBody:
    def __init__(self, bridge, memory):
        self.bridge, self.memory = bridge, memory
        self.log = []
        self.observed = 0

    def observe(self):
        self.observed += 1

    @contextmanager
    def walk_wall(self, seconds):
        self.log.append(("walk_wall", seconds))
        yield


class TrialBody(FakeBody):
    def __init__(self, *a, **k):
        super().__init__(*a, **k)
        self.trials = []

    def trial(self, **fields):
        self.log.append(("trial", fields))
        return self.trials.pop(0)


class FakeMemory:
    closed = False

    def close(self):
        self.closed = True


class FakeAwareness:
    def payload(self):
        return {"radius": 64}


class FakeSay:
    def __init__(self):
        self.said = []

    def say(self, text, to=None):
        self.said.append((text, to))


@pytest.fixture
def make(tmp_path, monkeypatch):
    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})

    def build(bridge=None, *, clock=None, body=FakeBody, **extra):
        bridge = bridge or FakeBridge()
        memory, say = FakeMemory(), FakeSay()
        session = cs.Session(
            "MCBot",
            folder=tmp_path / "run",
            open_bridge=lambda folder: bridge,
            open_memory=lambda b, folder, awareness, **kw: memory,
            make_body=body,
            awareness=FakeAwareness(),
            say_client=say,
            clock=clock or (lambda: 0.0),
            **extra,
        )
        return session, bridge, bridge.book, say, memory

    return build


def _started(make, **kw):
    parts = make(**kw)
    parts[0].start()
    return parts


def _ops(bridge):
    return [op for op, _ in bridge.sent]


def _event(kind, sequence, **data):
    return {"type": kind, "sequence": sequence, "data": data}


# --- spawn, close ----------------------------------------------------------------


def test_spawn_asks_the_mod_for_the_kept_body_and_names_no_position(make):
    session, bridge, _, _, _ = _started(make)
    op, fields = bridge.sent[0]
    assert op == "spawn"
    assert fields["name"] == "MCBot"
    assert fields["keep_state"] is True
    assert fields["companion"] is True  # a player's /mcb stop may name it
    assert fields["replace"] is True and fields["stream"] is True
    assert fields["coexist"] is True  # other companions may share the server
    assert fields["extended_observation"] is True
    assert fields["terrain_encoding"] == "sections-v1"
    assert fields["awareness"] == {"radius": 64}
    # the mod keeps where the companion was, else the world spawn: no position here
    assert "position" not in fields and "spawn_point" not in fields
    assert fields["defense"] == {}
    assert ("spawn", "spawn_requested") in bridge.acks
    assert session.body.observed == 1


def test_a_spawn_point_is_sent_for_the_mod_to_use_when_it_has_no_kept_position(make):
    _, bridge, *_ = _started(make, spawn_point=lambda: (-272.0, 76, -16))
    assert bridge.sent[0][1]["spawn_point"] == [-272, 76, -16]


def test_a_spawn_point_that_gives_no_cell_leaves_the_world_spawn_to_the_mod(make):
    _, bridge, *_ = _started(make, spawn_point=lambda: None)
    assert "spawn_point" not in bridge.sent[0][1]


def test_a_spawn_point_that_fails_stops_the_start_before_the_mod_hears(make):
    def lobby():
        raise cs.JobFailed("no lobby world spawn")

    session, bridge, *_ = make(spawn_point=lobby)
    with pytest.raises(cs.JobFailed, match="lobby"):
        session.start()
    assert bridge.sent == [] and bridge.closed


def test_the_bot_json_defense_settings_go_with_the_spawn(make):
    _, bridge, *_ = _started(make, defense={"floor_health": 8, "threat_radius": 16})
    assert bridge.sent[0][1]["defense"] == {"floor_health": 8, "threat_radius": 16}


def test_an_unknown_botjson_defense_setting_fails_at_construction(make):
    with pytest.raises(ValueError, match="unknown defense settings: hearts"):
        make(defense={"hearts": 3})


def test_a_failed_start_closes_what_it_opened(make, monkeypatch):
    session, bridge, _, _, memory = make()

    def boom(*_a, **_k):
        raise RuntimeError("stream never sampled")

    monkeypatch.setattr(cs, "await_sampled_stream", boom)
    with pytest.raises(RuntimeError):
        session.start()
    assert bridge.closed and memory.closed
    assert "despawn" not in _ops(bridge)


def test_start_loads_the_awareness_and_says_as_its_own_bot(make, monkeypatch):
    session, *_ = make()
    session._awareness = session._say_client = None
    made = []
    monkeypatch.setattr(cs, "load_awareness", FakeAwareness)
    monkeypatch.setattr(
        cs, "default_say_client", lambda speaker=None: made.append(speaker) or FakeSay()
    )
    session.start()
    assert made == ["MCBot"]
    assert session.bridge.sent[0][1]["awareness"] == {"radius": 64}


def test_close_with_despawn_saves_and_logs_out(make):
    session, bridge, _, _, memory = _started(make)
    session.close(despawn=True)
    assert ("despawn", "despawned") in bridge.acks
    assert bridge.closed and memory.closed
    assert session.body is None


def test_close_without_despawn_leaves_the_body(make):
    session, bridge, _, _, memory = _started(make)
    session.close(despawn=False)
    assert "despawn" not in _ops(bridge)
    assert bridge.closed and memory.closed


def test_close_goes_on_when_a_step_fails(make):
    session, bridge, _, _, memory = _started(make)

    def bad_close():
        raise OSError("disk")

    memory.close = bad_close
    session.close()
    assert bridge.closed


def test_halt_ends_what_the_body_does_and_lets_go_of_every_control(make):
    session, bridge, *_ = _started(make)
    session.halt()
    stop = bridge.ops[-1]
    assert stop["op"] == "job_stop" and stop["body"] == "body-1"
    assert stop["why"] == "halt"
    assert bridge.sent[-1][0] == "release"
    assert ("release", "released") in bridge.acks


def test_health_classifies_the_bridge(make):
    session, bridge, *_ = _started(make)
    assert session.health() == "ok"
    bridge.http_state = {"state": "dead", "body_state": "dead"}
    assert session.health() == "ok"  # a body that is gone shows in its state
    bridge.http_state = ConnectionRefusedError()
    assert session.health() == "lost"


# --- idle, the mod's word of a respawn -----------------------------------------------


@pytest.mark.parametrize("state", ["dead", "disconnected_or_dead", "spawn_timeout"])
def test_idle_does_not_end_the_session_when_the_body_is_gone(make, state):
    """The mod brings a dead body back; the host learns of it from the notices."""
    session, bridge, *_ = _started(make)
    bridge.rows = [_row(state=state)]
    assert session.idle()["body_state"] == state


def test_idle_feeds_memory_every_few_seconds_and_trims(make):
    now = [0.0]
    session, bridge, *_ = _started(make, clock=lambda: now[0])
    observed = session.body.observed
    now[0] = 1.0
    bridge.rows = [
        _row(pos=(3.5, 64, 4.5), entities=[_player("Steve", (6.5, 64, 4.5))])
    ]
    snap = session.idle()
    assert session.body.observed == observed  # too soon to observe again
    assert bridge.trimmed == [cs.KEEP_EVENTS]
    assert snap["position"] == [3.5, 64, 4.5]
    assert snap["players"] == [
        {"name": "Steve", "position": [6.5, 64, 4.5], "distance": 3.0}
    ]
    now[0] = 20.0
    bridge.rows = [_row(pos=(9.5, 64, 4.5))]
    session.idle()
    assert session.body.observed == observed + 1


def test_idle_does_not_observe_a_body_that_is_not_ready(make):
    now = [0.0]
    session, bridge, *_ = _started(make, clock=lambda: now[0])
    observed = session.body.observed
    now[0] = 99.0
    bridge.rows = [_row(state="dead")]
    session.idle()
    assert session.body.observed == observed


def test_a_respawn_is_noticed_and_the_new_body_taken_in_hand(make):
    session, bridge, *_ = _started(make)
    old = session.body
    bridge.events.append(
        _event(
            cs.RESPAWNED,
            7,
            position=[0.5, 80, 0.5],
            death=[9, 64, 9],
            text="I died at 9 64 9",
        )
    )
    session.idle()
    assert session.body is not old and session.body.observed == 1
    assert session.take_notices() == [
        {
            "type": "body_respawned",
            "position": [0.5, 80, 0.5],
            "death": [9, 64, 9],
            "text": "I died at 9 64 9",
        }
    ]
    assert session.take_notices() == []  # told once
    session.idle()
    assert session.take_notices() == []  # and the event in the log not again


def test_the_notices_come_oldest_first_by_the_mods_own_sequence(make):
    session, bridge, *_ = _started(make)
    bridge.events += [
        _event(cs.RESPAWN_FAILED, 9, reason="spawn_timeout"),
        _event(cs.RESPAWNED, 4, position=[1, 64, 1], text="back"),
        {"type": "job_start_done", "data": {}},  # not a respawn event
    ]
    session.idle()
    assert [n["type"] for n in session.take_notices()] == [
        "body_respawned",
        "companion_respawn_failed",
    ]


def test_a_respawn_that_failed_keeps_the_old_body_and_says_why(make):
    session, bridge, *_ = _started(make)
    old = session.body
    bridge.events.append(_event(cs.RESPAWN_FAILED, 3, reason="no_spawn_position"))
    session.idle()
    assert session.body is old
    assert session.take_notices() == [
        {"type": "companion_respawn_failed", "reason": "no_spawn_position"}
    ]


def test_a_respawn_from_before_the_start_is_not_news(make):
    bridge = FakeBridge()
    bridge.events.append(_event(cs.RESPAWNED, 5, position=[0, 64, 0], text="old"))
    session, *_ = _started(make, bridge=bridge)
    bridge.events.append(_event(cs.RESPAWNED, 5, position=[0, 64, 0], text="again"))
    bridge.events.append(_event(cs.RESPAWNED, 6, position=[1, 64, 1], text="new"))
    session.idle()
    assert [n["text"] for n in session.take_notices()] == ["new"]


def test_an_event_without_data_still_makes_a_notice(make):
    session, bridge, *_ = _started(make)
    bridge.events.append({"type": cs.RESPAWN_FAILED, "sequence": 2})
    session.idle()
    assert session.take_notices() == [{"type": "companion_respawn_failed"}]


# --- snapshot, progress, say, places ----------------------------------------------


def test_snapshot_counts_stacks_and_uses_the_latest_sample(make):
    session, bridge, *_ = _started(make)
    bridge.samples.append(
        _row(
            inv=[
                {"item": "minecraft:dirt", "count": 3},
                {"item": "minecraft:dirt", "count": 2},
                {"item": "minecraft:stick", "count": 1},
            ],
            entities=[{"type": "minecraft:cow", "position": [1, 64, 1]}],
            tick=77,
        )
    )
    snap = session.snapshot()
    assert snap["tick"] == 77
    assert snap["body_state"] == "ready"
    assert snap["inventory"] == {"minecraft:dirt": 5, "minecraft:stick": 1}
    assert snap["players"] == []
    assert snap["health"] == 20.0 and snap["food"] == 18
    bridge.samples.clear()
    assert session.snapshot()["position"] is None


def test_a_player_seen_without_a_body_position_has_no_distance(make):
    session, *_ = make()
    state = _row(pos=None, entities=[_player("Steve", (1, 64, 1))])
    assert session.snapshot(state)["players"][0]["distance"] is None


def test_record_progress_writes_progress_json(make):
    session, *_ = _started(make)
    session.record_progress(
        {
            "intent": "goto",
            "id": "j-12345678",
            "state": "running",
            "progress": {"stage": "walking", "done": 1, "total": 3, "detail": None},
        }
    )
    value = json.loads((session.folder / "progress.json").read_text())
    assert value["job"] == "goto" and value["stage"] == "walking" and value["done"] == 1
    assert not (session.folder / "progress.json.tmp").exists()


def test_say_uses_the_say_client(make):
    session, _, _, say, _ = make()
    session.say("hello", "Steve")
    assert say.said == [("hello", "Steve")]
    session._say_client = None
    with pytest.raises(RuntimeError):
        session.say("x")


def test_places_list_and_remember(make):
    session, bridge, places, *_ = _started(make)
    places.add("home", (0, 64, 0), kind="home", provenance="spawn")
    places.feet = (7, 65, 8)
    assert session.remember_place("mine") == {
        "name": "mine",
        "kind": "place",
        "position": [7, 65, 8],
        "provenance": "named",
    }
    session.remember_place("mine", (1, 2, 3))
    assert places.named("mine").position == (1, 2, 3)
    assert [o for o in bridge.ops if o["op"] == "place_set"][-1]["pos"] == [1, 2, 3]
    assert [p["name"] for p in session.list_places()] == ["home", "mine"]


def test_write_atomic_replaces_the_file_whole(tmp_path):
    path = tmp_path / "a" / "s.json"
    cs.write_atomic(path, {"x": 1})
    cs.write_atomic(path, {"x": 2})
    assert json.loads(path.read_text()) == {"x": 2}
    assert not path.with_name("s.json.tmp").exists()


def test_the_instance_runtime_is_where_paths_keeps_it(monkeypatch, tmp_path):
    monkeypatch.setattr(cs.paths, "INSTANCE_RUNTIME", tmp_path / "inst", raising=False)
    assert cs.instance_runtime() == tmp_path / "inst"
    monkeypatch.delattr(cs.paths, "INSTANCE_RUNTIME")
    assert cs.instance_runtime() == cs.paths.RUNTIME


# --- jobs: the mod runs and queues them ------------------------------------------

GOTO = {"target": {"pos": (10, 64, 10)}, "radius": 2, "when": "now"}


def test_prepare_makes_the_java_job_an_intent_is(make):
    session, bridge, *_ = _started(make)
    spec = session.prepare("goto", GOTO, Actor("api"))
    assert isinstance(spec, JobSpec) and spec.kind == "goto"
    assert spec.payload == {"target": {"pos": [10, 64, 10]}, "radius": 2}
    with pytest.raises(cs.JobFailed, match="not a job"):
        session.prepare("say", {}, Actor("api"))


def test_prepare_gives_a_build_the_feet_of_the_newest_sample(make):
    session, bridge, *_ = _started(make)
    bridge.samples.append(_row(pos=(4.5, 64, 6.5)))
    assert session._feet() == (4, 64, 6)
    bridge.samples.clear()
    assert session._feet() is None


def test_a_job_that_must_not_wait_replaces_whatever_the_body_does(make):
    session, bridge, *_ = _started(make)
    spec = session.prepare("goto", GOTO, Actor("api"))
    session.start_job("j-1", spec, "now")
    start = bridge.ops[-1]
    assert start["op"] == "job_start" and start["job_id"] == "j-1"
    assert start["kind"] == "goto" and start["bodies"] == ["body-1"]
    assert start["replace"] is True and "when" not in start
    assert start["target"] == {"pos": [10, 64, 10]} and start["radius"] == 2


def test_a_job_for_next_waits_in_the_mods_queue(make):
    session, bridge, *_ = _started(make)
    spec = session.prepare("goto", GOTO, Actor("api"))
    session.start_job("j-2", spec, "next")
    start = bridge.ops[-1]
    assert start["when"] == "queue" and "replace" not in start


def test_a_job_the_mod_refuses_fails_naming_why(make):
    session, bridge, *_ = _started(make)
    bridge.refuse["job_start"] = "unknown_place"
    bridge.refuse_detail["job_start"] = "no place called shop"
    spec = session.prepare("goto", GOTO, Actor("api"))
    with pytest.raises(cs.JobFailed, match="goto was refused: no place called shop"):
        session.start_job("j-3", spec, "now")
    bridge.refuse_detail.clear()
    with pytest.raises(cs.JobFailed, match="refused: unknown_place"):
        session.start_job("j-4", spec, "now")


def test_a_job_is_read_as_the_mod_serves_it(make):
    session, bridge, *_ = _started(make)
    bridge.jobs = [{"status": "RUNNING", "state": {"stage": "walking"}}]
    assert session.job_snapshot("j-1")["status"] == "RUNNING"


def test_a_job_the_mod_does_not_know_reads_as_none(make):
    session, bridge, *_ = _started(make)
    bridge.jobs = [HTTPError("/jobs?id=j-9", 404, "missing", {}, None)]
    assert session.job_snapshot("j-9") is None


def test_any_other_failure_reading_a_job_is_raised(make):
    session, bridge, *_ = _started(make)
    bridge.jobs = [HTTPError("/jobs?id=j-9", 500, "boom", {}, None)]
    with pytest.raises(HTTPError):
        session.job_snapshot("j-9")


def test_finish_gives_the_result_of_a_job_that_is_done(make):
    session, bridge, *_ = _started(make)
    bridge.samples.append(_row(pos=(10.5, 64, 11.5)))
    spec = session.prepare("goto", GOTO, Actor("api"))
    snapshot = {"status": "DONE", "state": {"stage": "arrived"}}
    assert session.finish(spec, snapshot) == {
        "arrived": "10 64 10",
        "position": [10, 64, 11],
    }


def test_finish_says_why_a_job_failed_and_a_death_is_a_death(make):
    session, bridge, *_ = _started(make)
    spec = session.prepare("goto", GOTO, Actor("api"))
    failed = {"status": "FAILED", "state": {"reason": "unreachable"}}
    with pytest.raises(cs.JobFailed, match="could not get to 10 64 10.*unreachable"):
        session.finish(spec, failed)
    gone = {"status": "FAILED", "state": {"reason": "no_bodies"}}
    with pytest.raises(BodyDied):
        session.finish(spec, gone)


# --- build templates and the say client ----------------------------------------------


class FakeResponse:
    def __init__(self, status):
        self.status = status

    def read(self):
        return b"{}"


def test_say_client_posts_with_the_token(monkeypatch):
    seen = {}

    class Connection:
        def __init__(self, host, port, timeout):
            seen["where"] = (host, port)

        def request(self, method, path, body, headers):
            seen.update(
                method=method, path=path, body=json.loads(body), headers=headers
            )

        def getresponse(self):
            return FakeResponse(seen.get("status", 200))

        def close(self):
            seen["closed"] = True

    monkeypatch.setattr(cs.http.client, "HTTPConnection", Connection)
    client = cs.SayClient(8765, "tok")
    client.say("hi", "Steve")
    assert seen["where"] == ("127.0.0.1", 8765)
    assert seen["method"] == "POST" and seen["path"] == "/say"
    assert seen["body"] == {"text": "hi", "to": "Steve"}
    assert seen["headers"]["Authorization"] == "Bearer tok"
    assert seen["closed"]
    client.say("all")
    assert seen["body"] == {"text": "all"}
    seen["status"] = 400
    with pytest.raises(RuntimeError, match="HTTP 400"):
        client.say("bad")


def test_say_client_can_speak_as_a_named_bot(monkeypatch):
    seen = {}

    class Connection:
        def __init__(self, host, port, timeout):
            pass

        def request(self, method, path, body, headers):
            seen["body"] = json.loads(body)

        def getresponse(self):
            return FakeResponse(200)

        def close(self):
            pass

    monkeypatch.setattr(cs.http.client, "HTTPConnection", Connection)
    cs.SayClient(8765, "tok", speaker="MCBot2").say("hi", "Steve")
    assert seen["body"] == {"text": "hi", "to": "Steve", "speaker": "MCBot2"}


def test_the_default_say_client_reads_the_bridge_port_and_token(monkeypatch):
    from mclab import server

    monkeypatch.setattr(cs.paths, "config", lambda: {"bridge_port": 8123})
    monkeypatch.setattr(cs.paths, "read_json", lambda path: {"token": "secret"})
    monkeypatch.setattr(server, "STATE", "state.json")
    client = cs.default_say_client("MCBot")
    assert (client.port, client._token, client.speaker) == (8123, "secret", "MCBot")


def test_the_host_bridge_reads_only_its_own_body(monkeypatch, tmp_path):
    made = SimpleNamespace(policy_memory=1)
    monkeypatch.setattr(cs, "open_bridge", lambda folder, budget, **kw: made)
    from mclab import execution

    monkeypatch.setattr(execution, "new_identity", lambda client, prefix: None)
    bridge = cs.open_host_bridge(tmp_path)
    assert bridge is made and bridge.scoped is True and bridge.policy_memory is None


# --- defence: the guard in the mod decides; here only its settings -----------------


ZOMBIE = "minecraft:zombie"
SWORD = "minecraft:iron_sword"


def _defense_ops(bridge):
    return [op for op in bridge.ops if op["op"] == "defense_set"]


def test_trial_sets_the_scene_through_the_body(make):
    session, *_ = make(body=TrialBody)
    session.start()
    body = session.body
    summoned = [{"type": ZOMBIE, "uuid": "u1"}]
    body.trials = [
        Result(True, None, {"summoned": summoned, "given": 1, "inventory": []}),
        Result(False, "unknown_item", {}),
    ]
    spec = {"clear": 24, "give": [{"item": SWORD, "count": 1}], "time": 6000}
    assert session.trial(spec) == {"summoned": summoned, "given": 1}
    assert body.log == [("trial", spec)]
    with pytest.raises(ValueError, match="unknown_item"):
        session.trial({"give": [{"item": "minecraft:nope", "count": 1}]})
    session.body = None  # respawning: refused, not a 500
    with pytest.raises(ValueError, match="body_not_ready"):
        session.trial(spec)


def test_defense_settings_go_to_the_mod_which_keeps_them(make):
    session, bridge, *_ = _started(make)
    policy = session.defense_settings({"floor_health": 10})
    assert policy["floor_health"] == 10 and policy["floor_hearts"] == 5.0
    (sent,) = _defense_ops(bridge)
    assert sent["floor_health"] == 10


def test_a_settings_change_the_guard_refuses_fails_naming_why(make):
    session, bridge, *_ = _started(make)
    bridge.refuse["defense_set"] = "bad_setting"
    bridge.refuse_detail["defense_set"] = "floor_health must be 0..20"
    with pytest.raises(cs.JobFailed, match="guard refused.*floor_health must be"):
        session.defense_settings({"floor_health": 99})
    bridge.refuse_detail.clear()
    with pytest.raises(cs.JobFailed, match="guard refused.*bad_setting"):
        session.defense_settings({"floor_health": 99})


def test_the_current_settings_come_from_the_newest_sample_else_the_state(make):
    session, bridge, *_ = _started(make)
    bridge.samples.append({"defense": {"policy": {"floor_health": 4}}})
    assert session.defense_settings({}) == {"floor_health": 4, "floor_hearts": 2.0}
    bridge.samples.clear()
    bridge.default = {**_row(), "defense": {"policy": {"threat_radius": 9}}}
    assert session.defense_settings({}) == {"threat_radius": 9}
    assert len(bridge.samples) == 1  # one read, no poll loop
    assert _defense_ops(bridge) == []  # nothing changed: nothing sent


def test_the_current_settings_are_empty_when_the_guard_is_not_reported(make):
    session, *_ = _started(make)
    assert session.defense_settings({}) == {}


def test_stop_defense_tells_the_mod_to_stand_down(make):
    session, bridge, *_ = _started(make)
    bridge.guard["resting_ticks"] = 105
    assert session.stop_defense()["defending"] is False
    assert bridge.ops[-1]["op"] == "defense_stop"
    assert session.defense_resting == 5.2

    snap = session.snapshot({**_row(), "defense": {"resting_ticks": 40}})
    assert session.defense_resting == 2.0
    assert set(snap) == {
        "tick",
        "body_state",
        "position",
        "health",
        "food",
        "inventory",
        "players",
    }


# --- the team book ------------------------------------------------------------


def test_a_directive_is_given_and_read_through_the_body(make):
    session, bridge, *_ = _started(make)
    assert session.directive() == cs.AUTO  # no order held: auto
    given = session.give_directive(mode="focus", target="zombie", ttl_s=30)
    assert given["mode"] == "focus" and given["target"] == "zombie"
    order = [op for op in bridge.ops if op["op"] == "directive"][-1]
    assert order["ttl_s"] == 30
    assert session.directive() == cs.Directive(mode="focus", target="zombie")


def test_a_directive_reads_from_the_wire():
    order = cs.Directive.from_wire(
        {
            "mode": "protect",
            "ally": "Steve",
            "position": [1.0, 64, 2],
            "weapon": "mace",
        }
    )
    assert order == cs.Directive(
        mode="protect", ally="Steve", position=(1, 64, 2), weapon="mace"
    )
    assert cs.Directive.from_wire(None) == cs.AUTO


# --- one companion among several ------------------------------------------------------


def test_a_session_opens_the_memory_of_its_own_root(make, tmp_path):
    opened = []
    session, _, _, _, memory = make()
    session._open_memory = lambda *args, **kwargs: opened.append(kwargs) or memory
    session.start()
    assert opened == [{}]  # the first bot keeps the shared default
    session.close()
    other, _, _, _, memory = make(memory_root=tmp_path / "mcbot2")
    other._open_memory = lambda *args, **kwargs: opened.append(kwargs) or memory
    other.start()
    assert opened[1] == {"memory_root": tmp_path / "mcbot2"}


def test_each_bot_opens_its_own_world_memory(monkeypatch, tmp_path):
    seen = []
    monkeypatch.setattr(
        cs,
        "session_archive",
        lambda *args, **kwargs: seen.append(kwargs.get("memory_root")) or object(),
    )
    import mclab.spatial_memory as sm

    monkeypatch.setattr(sm, "SpatialMemory", lambda archive, episode, policy: archive)
    bridge = SimpleNamespace(episode_id="e")
    cs.open_world_memory(bridge, tmp_path, object())
    cs.open_world_memory(bridge, tmp_path, object(), memory_root=tmp_path / "mcbot2")
    assert seen == [None, tmp_path / "mcbot2"]


@pytest.fixture
def pair(tmp_path, monkeypatch):
    """Two real sessions on one 'server': each has its own bridge, memory, places,
    body and results folder, as a fleet makes them."""
    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})

    def build(name, spawn):
        parts = SimpleNamespace(bridge=FakeBridge(), memory=FakeMemory(), say=FakeSay())
        parts.session = cs.Session(
            name,
            folder=tmp_path / name / "run",
            open_bridge=lambda folder: parts.bridge,
            open_memory=lambda b, folder, awareness: parts.memory,
            make_body=FakeBody,
            awareness=FakeAwareness(),
            say_client=parts.say,
            clock=lambda: 0.0,
            spawn_point=lambda: spawn,
        )
        parts.session.start()
        return parts

    return build("MCBot", (0, 80, 0)), build("MCBot2", (40, 80, 40))


def test_two_sessions_spawn_their_own_names_where_they_belong(pair):
    first, second = pair
    for parts, name, where in (
        (first, "MCBot", [0, 80, 0]),
        (second, "MCBot2", [40, 80, 40]),
    ):
        op, fields = parts.bridge.sent[0]
        assert op == "spawn" and fields["name"] == name
        assert fields["spawn_point"] == where and fields["coexist"] is True
    assert first.session.body is not second.session.body
    assert first.session.folder != second.session.folder


def test_a_command_to_one_session_never_reaches_the_other(pair):
    first, second = pair
    second.bridge.sent.clear()
    second.bridge.ops.clear()
    first.bridge.ops.clear()
    first.session.start_job(
        "j-1", first.session.prepare("goto", GOTO, Actor("api")), "now"
    )
    first.session.halt()
    assert [p["op"] for p in first.bridge.ops] == ["job_start", "job_stop"]
    assert first.bridge.sent[-1][0] == "release"
    assert second.session.body.log == []
    assert second.bridge.sent == [] and second.bridge.ops == []


def test_a_respawn_is_seen_by_the_body_it_happened_to(pair):
    first, second = pair
    first.bridge.events.append(
        _event(cs.RESPAWNED, 3, position=[0.5, 80, 0.5], text="I died at 9 64 9")
    )
    first.session.idle()
    second.session.idle()
    assert [n["text"] for n in first.session.take_notices()] == ["I died at 9 64 9"]
    assert second.session.take_notices() == []


def test_closing_one_session_leaves_the_other_open(pair):
    first, second = pair
    first.session.close()
    assert first.bridge.closed and first.memory.closed
    assert not second.bridge.closed and not second.memory.closed
    second.session.idle()  # still works


# --- logging level (docs/LOGGING_LEVELS.md) -------------------------------------


def test_the_host_bridge_logs_live_unless_told_otherwise(monkeypatch, tmp_path):
    seen = []
    made = SimpleNamespace(policy_memory=1)
    monkeypatch.setattr(
        cs, "open_bridge", lambda folder, budget, **kw: seen.append(kw) or made
    )
    from mclab import execution

    monkeypatch.setattr(execution, "new_identity", lambda client, prefix: None)
    monkeypatch.delenv("MCB_LOG_LEVEL", raising=False)
    cs.open_host_bridge(tmp_path)
    monkeypatch.setenv("MCB_LOG_LEVEL", "lab")
    cs.open_host_bridge(tmp_path)
    assert seen == [{"log_level": "live"}, {"log_level": "lab"}]


def test_the_session_reads_and_sets_the_level(make):
    session, bridge, *_ = _started(make)
    assert session.set_log_level(None) == {"level": "live"}
    assert session.set_log_level("lab") == {"level": "lab"}
    assert bridge.log_changes == ["lab"]


def test_a_job_can_run_at_full_detail_and_the_level_comes_back(make):
    session, bridge, *_ = _started(make)
    session.job_log_level("lab")
    assert bridge.log_level == "lab"
    session.job_log_level("lab")  # already there
    session.restore_log_level()
    assert bridge.log_level == "live" and bridge.log_changes == ["lab", "live"]
    session.restore_log_level()  # nothing held: nothing to give back
    assert bridge.log_changes == ["lab", "live"]


def test_a_second_job_level_still_comes_back_to_the_bots_own(make):
    session, bridge, *_ = _started(make)
    session.job_log_level("lab")
    session.job_log_level("live")
    session.restore_log_level()
    assert bridge.log_level == "live"


def test_a_job_without_a_level_leaves_the_bot_alone(make):
    session, bridge, *_ = _started(make)
    session.job_log_level(None)
    session.job_log_level("live")  # already there: no change
    session.restore_log_level()
    assert bridge.log_changes == []


def test_a_level_that_cannot_be_sent_is_a_logging_fault_not_the_jobs(make, caplog):
    session, bridge, *_ = _started(make)
    bridge.log_error = RuntimeError("body gone")
    with caplog.at_level("WARNING"):
        session.job_log_level("lab")
    assert "log level" in caplog.text
    session.restore_log_level()  # nothing was lowered
    assert bridge.log_changes == []


def test_a_level_that_cannot_be_given_back_is_a_logging_fault_too(make, caplog):
    session, bridge, *_ = _started(make)
    session.job_log_level("lab")
    bridge.log_error = RuntimeError("body gone")
    with caplog.at_level("WARNING"):
        session.restore_log_level()
    assert "could not restore" in caplog.text
