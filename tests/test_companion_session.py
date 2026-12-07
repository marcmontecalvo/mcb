"""Companion session: the host's one body in a kept world (fakes, no server)."""

import json
from contextlib import contextmanager
from types import SimpleNamespace

import pytest

from mclab import companion_session as cs
from mclab.body_ops import BodyDied, Result
from mclab.companion_combat import Tactic
from mclab.companion_defense import Action, DefensePolicy, Threat
from mclab.companion_intents import Actor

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
        self.cancel_check = None
        self.closed = False
        self.default = _row()
        # the body's /players: one payload per read, the last repeating; or an error
        self.players = []
        # job ops: every one sent, the reason a refused one fails with, and the
        # snapshots its job is read as, the last repeating
        self.body_id = "body-1"
        self.ops, self.refuse, self.jobs = [], {}, []
        # the body's /crews: what each crew's bodies have seen; or an error
        self.crews = None
        self.crew_reads = 0
        # the world's place book, as the body's place ops serve it
        self.book = FakePlaces()

    def send(self, op, **fields):
        self.sent.append((op, fields))
        return {"op": op}

    def acknowledge(self, request, kind, timeout=None):
        self.acks.append((request["op"], kind))

    def envelope(self, op, **fields):
        return {"op": op, "sequence": len(self.ops), **fields}

    def send_raw(self, payload, lab=None):
        assert lab is False  # served by the body mod
        op = payload["op"]
        self.ops.append(payload)
        reply = {"request_sequence": payload["sequence"]}
        if op in self.refuse:
            kind, reply["reason"] = f"{op}_failed", self.refuse[op]
        else:
            kind = f"{op}_done"
            if op in ("places", "place_set", "place_remove"):
                reply.update(self.book.serve(op, payload))
        self.events.append({"type": kind, "data": reply})

    def wait(self, predicate, timeout=None):
        assert predicate(self.state())

    def http(self, path):
        if path.startswith("/jobs?id="):
            return self.jobs.pop(0) if len(self.jobs) > 1 else self.jobs[0]
        if path == "/players":
            if isinstance(self.players, Exception):
                raise self.players
            if len(self.players) > 1:
                return self.players.pop(0)
            return self.players[0] if self.players else {"players": []}
        if path == "/crews" and self.crews is not None:
            self.crew_reads += 1
            if isinstance(self.crews, Exception):
                raise self.crews
            return self.crews
        if isinstance(self.http_state, Exception):
            raise self.http_state
        return self.http_state

    def state(self):
        if self.cancel_check is not None:
            self.cancel_check()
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
        self.changed = None  # the test's hook: tell the session the book moved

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
        if self.changed is not None:
            self.changed()
        return place

    def remove(self, name):
        self.places.pop(name, None)

    def serve(self, op, payload):
        if op == "places":
            return {"places": self.listed()}
        if op == "place_remove":
            return {"removed": self.places.pop(payload["name"], None) is not None}
        where = payload.get("pos") or self.feet
        place = self.add_quietly(payload["name"], where)
        return {"place": {**place, "position": list(place["position"])}}

    def add_quietly(self, name, position):
        self.places[name] = SimpleNamespace(
            name=name, kind="place", position=tuple(position), provenance="named"
        )
        return {
            "name": name,
            "kind": "place",
            "position": position,
            "provenance": "named",
        }


class FakeBody:
    def __init__(self, bridge, memory):
        self.bridge, self.memory = bridge, memory
        self.pos = (0, 64, 0)
        self.inv = {}
        self.log = []
        self.walk_ok = True
        self.observed = 0

    def observe(self):
        self.observed += 1

    def position(self):
        return self.pos

    def inventory(self):
        return dict(self.inv)

    def walk_far(self, goal, radius):
        self.log.append(("walk_far", tuple(goal), radius))
        if self.walk_ok:
            self.pos = tuple(goal)
        return self.walk_ok

    def walk_to(self, goal, radius=1.5):
        self.log.append(("walk_to", tuple(goal), radius))
        return self.walk_ok

    @contextmanager
    def walk_wall(self, seconds):
        self.log.append(("walk_wall", seconds))
        try:
            yield
        finally:
            self.log.append(("walk_wall_end",))

    def wait_ticks(self, ticks):
        self.log.append(("wait", ticks))

    def wear(self):
        self.log.append(("wear",))
        return Result(True, None, {"put_on": [], "worn": {}, "armor": 0})


class FakeMemory:
    closed = False
    cells: dict = {}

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

    def build(
        bridge=None,
        *,
        state=None,
        knowledge=None,
        clock=None,
        spawn=(0, 80, 0),
        body=FakeBody,
        **extra,
    ):
        bridge = bridge or FakeBridge()
        memory, say = FakeMemory(), FakeSay()
        state_file = tmp_path / "runtime" / "companion-state.json"
        if state is not None:
            state_file.parent.mkdir(parents=True, exist_ok=True)
            state_file.write_text(json.dumps(state))
        session = cs.Session(
            "MCBot",
            folder=tmp_path / "run",
            state_file=state_file,
            open_bridge=lambda folder: bridge,
            open_memory=lambda b, folder, awareness: memory,
            make_body=body,
            awareness=FakeAwareness(),
            say_client=say,
            knowledge=knowledge
            or (lambda: SimpleNamespace(foods={"minecraft:bread": 5})),
            clock=clock or (lambda: 0.0),
            world_spawn=lambda: spawn,
            **extra,
        )
        places = bridge.book
        places.changed = lambda: session.bridge is not None and session.refresh_places()
        return session, bridge, places, say, memory

    return build


def _started(make, **kw):
    session, bridge, places, say, memory = make(**kw)
    session.start()
    return session, bridge, places, say, memory


def _ops(bridge):
    return [op for op, _ in bridge.sent]


# --- spawn, state, close ---------------------------------------------------------


def test_spawn_sends_the_kept_body(make):
    session, bridge, _, _, _ = _started(make)
    op, fields = bridge.sent[0]
    assert op == "spawn"
    assert fields["name"] == "MCBot"
    assert fields["keep_state"] is True
    assert fields["companion"] is True  # a player's /mcb stop may name it
    assert fields["replace"] is True and fields["stream"] is True
    assert fields["extended_observation"] is True
    assert fields["terrain_encoding"] == "sections-v1"
    assert fields["awareness"] == {"radius": 64}
    assert fields["position"] == [0.5, 80, 0.5]  # no saved state: the world spawn
    assert ("spawn", "spawn_requested") in bridge.acks
    assert session.body.observed == 1
    saved = json.loads(session.state_file.read_text())
    assert saved["bot"] == "MCBot" and saved["position"] == [0, 64, 0]


def test_spawn_position_prefers_the_saved_state_then_the_world_spawn(make):
    session, *_ = make(state={"bot": "MCBot", "position": [10.7, 70, -3.2]})
    assert session.spawn_position() == (10, 70, -4)

    other, *_ = make(
        state={"bot": "Someone", "position": [10, 70, 3]}, spawn=(1, 65, 3)
    )
    assert other.spawn_position() == (1, 65, 3)

    broken, *_ = make(state={"bot": "MCBot", "position": ["x", 1, 2]}, spawn=(4, 70, 4))
    assert broken.spawn_position() == (4, 70, 4)


def test_no_known_spawn_point_refuses_to_spawn_instead_of_guessing(make):
    """A guessed column dropped the bot into the ocean, where a body never settles
    and the session start timed out (play world, Nov 23, 2026). The host retries a
    failed start with backoff."""
    session, bridge, *_ = make(spawn=None)
    with pytest.raises(cs.JobFailed, match="world spawn"):
        session.start()
    assert bridge.sent == [] and bridge.closed


def _level(tmp_path, data):
    from mclab import nbt

    folder = tmp_path / "world"
    folder.mkdir(exist_ok=True)
    (folder / "level.dat").write_bytes(nbt.dumps({"Data": (nbt.COMPOUND, data)}))
    return folder


def test_world_spawn_reads_the_26_3_level_dat(tmp_path):
    from mclab import nbt

    spawn = {
        "pos": (nbt.INT_ARRAY, [-272, 76, -16]),
        "dimension": (nbt.STRING, "minecraft:overworld"),
        "yaw": (nbt.FLOAT, 0.0),
    }
    level = _level(tmp_path, {"spawn": (nbt.COMPOUND, spawn)})
    assert cs.world_spawn(level) == (-272, 76, -16)


def test_world_spawn_reads_the_older_level_dat(tmp_path):
    from mclab import nbt

    data = {k: (nbt.INT, v) for k, v in (("SpawnX", 5), ("SpawnY", 70), ("SpawnZ", -9))}
    assert cs.world_spawn(_level(tmp_path, data)) == (5, 70, -9)


def test_world_spawn_is_none_when_unknown(tmp_path):
    from mclab import nbt

    assert cs.world_spawn(tmp_path / "missing") is None
    nether = {
        "pos": (nbt.INT_ARRAY, [1, 2, 3]),
        "dimension": (nbt.STRING, "minecraft:the_nether"),
    }
    assert cs.world_spawn(_level(tmp_path, {"spawn": (nbt.COMPOUND, nether)})) is None
    (tmp_path / "world" / "level.dat").write_bytes(b"not nbt")
    assert cs.world_spawn(tmp_path / "world") is None


def test_the_session_reads_its_places_after_the_spawn(make):
    session, bridge, places, *_ = make()
    places.add("home", (5, 5, 5), kind="home", provenance="named")
    session.start()
    assert [op["op"] for op in bridge.ops] == ["places"]
    assert session._base() == (5, 5, 5)


def test_a_failed_start_closes_what_it_opened(make, monkeypatch):
    session, bridge, _, _, memory = make()

    def boom(*_a, **_k):
        raise RuntimeError("stream never sampled")

    monkeypatch.setattr(cs, "await_sampled_stream", boom)
    with pytest.raises(RuntimeError):
        session.start()
    assert bridge.closed and memory.closed
    assert "despawn" not in _ops(bridge)


def test_bridge_polls_run_the_hosts_poll_hook(make):
    session, bridge, *_ = _started(make)
    calls = []
    session.poll_hook = lambda: calls.append(1)
    bridge.state()
    assert calls == [1]
    session.poll_hook = None
    bridge.state()  # no hook: nothing happens


def test_write_atomic_replaces_and_read_state_tolerates_garbage(tmp_path):
    path = tmp_path / "a" / "s.json"
    cs.write_atomic(path, {"x": 1})
    cs.write_atomic(path, {"x": 2})
    assert cs.read_state(path) == {"x": 2}
    assert not path.with_name("s.json.tmp").exists()
    path.write_text("[1, 2]")
    assert cs.read_state(path) == {}
    path.write_text("{nope")
    assert cs.read_state(path) == {}
    assert cs.read_state(tmp_path / "missing.json") == {}


def test_close_with_despawn_saves_and_logs_out(make):
    session, bridge, _, _, memory = _started(make)
    bridge.cancel_check = lambda: pytest.fail("never cancelled half way out")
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


# --- idle, health, snapshot ------------------------------------------------------


@pytest.mark.parametrize("state", sorted(cs.GONE_STATES))
def test_idle_raises_body_died_once_the_body_is_gone(make, state):
    session, bridge, *_ = _started(make)
    bridge.rows = [_row(state=state)]
    with pytest.raises(BodyDied):
        session.idle()


def test_idle_feeds_memory_keeps_the_position_and_trims(make):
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
    assert session.last_good == (3, 64, 4)
    assert snap["position"] == [3.5, 64, 4.5]
    assert snap["players"] == [
        {"name": "Steve", "position": [6.5, 64, 4.5], "distance": 3.0}
    ]
    now[0] = 2.0
    bridge.rows = [_row(pos=(9.5, 64, 4.5))]
    session.idle()
    assert json.loads(session.state_file.read_text())["position"] == [
        0,
        64,
        0,
    ]  # throttled
    now[0] = 20.0
    bridge.rows = [_row(pos=(9.5, 64, 4.5))]
    session.idle()
    assert session.body.observed == observed + 1
    assert json.loads(session.state_file.read_text())["position"] == [9, 64, 4]


def test_an_unsafe_position_is_not_remembered(make):
    session, bridge, *_ = _started(make)
    bridge.rows = [_row(pos=(30.5, 10, 0.5), health=4.0)]
    session.idle()
    assert session.last_good == (0, 64, 0)
    bridge.rows = [_row(pos=None)]
    session.idle()
    assert session.last_good == (0, 64, 0)


def test_a_wet_or_airborne_position_is_not_remembered(make):
    """The play bot saved a spot in shallow water as good; every later start there
    drowned (Nov 23, 2026). Only a dry stance on the ground is a place to return to."""
    session, bridge, *_ = _started(make)
    wet = _row(pos=(30.5, 62, 0.5))
    wet["body"]["survival"] = {"in_water": True, "eye_in_water": False}
    falling = _row(pos=(31.5, 70, 0.5))
    falling["body"]["on_ground"] = False
    for row in (wet, falling):
        bridge.rows = [row]
        session.idle()
        assert session.last_good == (0, 64, 0)
    dry = _row(pos=(32.5, 64, 0.5))
    dry["body"].update(on_ground=True, survival={"in_water": False})
    bridge.rows = [dry]
    session.idle()
    assert session.last_good == (32, 64, 0)


def test_a_failed_start_from_the_saved_position_forgets_it(make, monkeypatch):
    """The host retries a failed start; the same saved spot failed the same way
    every time. The next start uses the world spawn."""
    session, *_ = make(state={"bot": "MCBot", "position": [-175, 63, -62]})

    def boom(*_a, **_k):
        raise RuntimeError("stream never sampled")

    monkeypatch.setattr(cs, "await_sampled_stream", boom)
    with pytest.raises(RuntimeError):
        session.start()
    assert "position" not in json.loads(session.state_file.read_text())
    assert session.spawn_position() == (0, 80, 0)


def test_a_failed_start_from_the_world_spawn_writes_no_state(make, monkeypatch):
    session, *_ = make()
    monkeypatch.setattr(
        cs, "await_sampled_stream", lambda *a, **k: (_ for _ in ()).throw(OSError())
    )
    with pytest.raises(OSError):
        session.start()
    assert not session.state_file.exists()


def test_health_classifies_the_bridge(make):
    session, bridge, *_ = _started(make)
    assert session.health() == "ok"
    bridge.http_state = {"state": "dead", "body_state": "dead"}
    assert session.health() == "dead"
    bridge.http_state = ConnectionRefusedError()
    assert session.health() == "lost"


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


def test_say_uses_the_say_client(make):
    session, _, _, say, _ = make()
    session.say("hello", "Steve")
    assert say.said == [("hello", "Steve")]
    session._say_client = None
    with pytest.raises(RuntimeError):
        session.say("x")


# --- places ----------------------------------------------------------------------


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
    names = [p["name"] for p in session.list_places()]
    assert names == ["home", "mine"]


def test_a_named_base_is_found_without_another_read_per_look(make):
    session, bridge, places, *_ = _started(make)
    assert session._base() is None
    session.remember_place("base", (20, 64, 0))
    reads = len(bridge.ops)
    assert session._base() == (20, 64, 0) and session._base() == (20, 64, 0)
    assert len(bridge.ops) == reads


def test_a_home_only_where_it_first_spawned_is_no_base(make):
    session, bridge, places, *_ = _started(make)
    places.add("home", (0, 64, 0), kind="home", provenance="spawn")
    assert session._base() is None
    places.add("home", (3, 64, 0), kind="home", provenance="named")
    assert session._base() == (3, 64, 0)


# --- death ---------------------------------------------------------------------------


def test_respawn_remembers_death_from_the_body_died_event(make):
    session, bridge, places, *_ = _started(make)
    session.last_good = (4, 64, 4)
    bridge.events.append(
        {"type": "body_died", "data": {"name": "MCBot", "position": [9.3, 64, 9.8]}}
    )
    old = session.body
    bridge.sent.clear()
    info = session.respawn()
    assert info["death"] == [9, 64, 9]
    assert [op["op"] for op in bridge.ops] == ["places"] * 2  # the Java body files it
    assert session.body is not old
    op, fields = bridge.sent[0]
    # vanilla: a dead player comes back at the world spawn, not beside what killed
    # it (play world, Nov 23, 2026: respawned at the death spot next to the zombie)
    assert op == "spawn" and fields["position"] == [0.5, 80, 0.5]
    assert fields["keep_state"] is True
    assert session.body is not old


def test_a_body_that_left_without_dying_comes_back_where_it_was(make):
    session, bridge, places, *_ = _started(make)
    session.last_good = (4, 64, 4)
    bridge.samples.append(_row(pos=(4.5, 64, 4.5)))
    bridge.sent.clear()
    info = session.respawn()
    assert info["death"] is None
    assert bridge.sent[0][1]["position"] == [4.5, 64, 4.5]


def test_a_handled_death_is_not_counted_again(make):
    session, bridge, places, *_ = _started(make)
    session.last_good = (4, 64, 4)
    bridge.events.append({"type": "body_died", "data": {"position": [9, 64, 9]}})
    session.respawn()
    session.last_good = (4, 64, 4)  # the respawn set it to the new feet
    bridge.sent.clear()
    assert session.respawn()["death"] is None  # the old event is still in the log
    assert bridge.sent[0][1]["position"] == [4.5, 64, 4.5]


def test_respawn_falls_back_to_the_last_sample(make):
    session, bridge, places, *_ = _started(make)
    bridge.events.append({"type": "body_died", "data": {}})
    bridge.samples.append(_row(pos=(-2.5, 70, 3.5)))
    assert session.respawn()["death"] == [-3, 70, 3]
    bridge.events.clear()
    bridge.samples.clear()
    assert session.respawn()["death"] is None


# --- jobs ---------------------------------------------------------------------------


def _progress():
    calls = []
    return calls, lambda **kw: calls.append(kw)


def test_run_refuses_a_non_job(make):
    session, *_ = _started(make)
    with pytest.raises(cs.JobFailed, match="not a job"):
        session.run("say", {}, Actor("api"), _progress()[1])


# --- build templates ----------------------------------------------------------------


def test_template_path_finds_builds_and_lists_the_known_ones():
    path = cs.template_path("small-house")
    assert path.name == "small-house.build.json"
    assert cs.template_path("small-house.build.json") == path
    with pytest.raises(
        cs.JobFailed, match="No build template called 'castle'; known: .*small-house"
    ):
        cs.template_path("castle")


# --- say client ----------------------------------------------------------------------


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


# --- defence ------------------------------------------------------------------------

ZOMBIE = "minecraft:zombie"
SWORD = "minecraft:iron_sword"
NIGHT, DAY = 18000, 1000


def _mob(uuid="z1", pos=(4.5, 64.0, 0.5), kind=ZOMBIE):
    return {"type": kind, "uuid": uuid, "position": list(pos)}


def _sword():
    return [{"slot": 0, "item": SWORD, "count": 1}]


def _day_row(*entities, health=20.0, inv=(), tick=10, time=NIGHT, food=18):
    row = _row(health=health, entities=entities, tick=tick, inv=inv)
    row["body"].update(time_of_day=time, food=food)
    return row


def _seen_now(bridge, *entities, **kw):
    """The sample the guard reads: the newest one the bridge holds."""
    bridge.samples.append(_day_row(*entities, **kw))


class Plan:
    """A stand-in burrow plan (``companion_burrow.Burrow`` is patched to this)."""


class DefenseBody(FakeBody):
    def __init__(self, *a, **k):
        super().__init__(*a, **k)
        self.fights, self.containers, self.escapes, self.trials = [], [], [], []
        self.stance_ok = True
        self.ate = 0
        self.uses = []  # consume replies in turn, then ok

    def consume(self, use):
        self.log.append(("consume", use))
        return self.uses.pop(0) if self.uses else Result(True, None, {})

    def fight(self, **fields):
        self.log.append(("fight", fields))
        return self.fights.pop(0) if self.fights else Result(True, None, {"ticks": 200})

    def escape(self, **fields):
        self.log.append(("escape", fields))
        return self.escapes.pop(0) if self.escapes else Result(True, None, {})

    def trial(self, **fields):
        self.log.append(("trial", fields))
        return self.trials.pop(0)

    def goto_stance(self, pos, reach, avoid=()):
        self.log.append(("stance", tuple(pos), reach))
        return self.stance_ok

    def container(self, pos, action, items=None):
        self.log.append(("container", tuple(pos), action, items))
        return self.containers.pop(0)

    def eat_when_needed(self):
        self.ate += 1
        return False


@pytest.fixture
def guard(make):
    def build(**kw):
        session, bridge, places, _, _ = make(body=DefenseBody, **kw)
        session.start()
        session.body.log.clear()
        bridge.samples.clear()  # the start's place read is not a look at the world
        return session, bridge, places

    return build


def _logged(body, kind):
    return [e for e in body.log if e[0] == kind]


def test_no_hostile_means_no_threat(guard):
    session, bridge, _ = guard()
    _seen_now(bridge, _player("Marc", (3, 64, 0)))
    assert session.threat().kind == "none"


def test_no_threat_while_the_body_is_not_in_the_world(guard):
    session, bridge, _ = guard()
    row = _day_row(_mob())
    row["body"]["position"] = None
    bridge.samples.append(row)
    assert session.threat().kind == "none"


def test_threat_reads_the_newest_sample_and_never_polls(guard):
    # the guard runs inside bridge.state(): a poll from threat() would recurse
    session, bridge, _ = guard()
    _seen_now(bridge, _mob(), inv=_sword())
    count = len(bridge.samples)
    action = session.threat()
    assert (action.kind, action.target, action.item) == ("fight", "z1", SWORD)
    assert len(bridge.samples) == count


def test_a_loyal_trident_in_the_inventory_is_thrown_at_a_skeleton(guard):
    session, bridge, _ = guard()
    trident = {"slot": 1, "item": "minecraft:trident", "count": 1,
               "enchantments": {"minecraft:loyalty": 3}}  # fmt: skip
    skeleton = _mob("s1", kind="minecraft:skeleton")
    _seen_now(bridge, skeleton, inv=[*_sword(), trident])
    action = session.threat()
    assert (action.kind, action.tactic.style) == ("fight", "throw")


def test_threat_is_decided_once_per_tick(guard, monkeypatch):
    session, bridge, _ = guard()
    calls = []
    real = cs.defense.decide
    monkeypatch.setattr(
        cs.defense, "decide", lambda s, p: calls.append(1) or real(s, p)
    )
    _seen_now(bridge, _mob(), inv=_sword(), tick=10)
    session.threat()
    session.threat()
    _seen_now(bridge, _mob(), inv=_sword(), tick=11)
    session.threat()
    assert len(calls) == 2


def test_the_spawn_home_is_no_base_but_a_named_home_or_base_is(guard, monkeypatch):
    session, bridge, places = guard()
    monkeypatch.setattr(cs.burrow, "plan_burrow", lambda *a: "open floor: a cave")
    _seen_now(bridge, _mob(), health=4, tick=10)
    assert session.threat().kind == "escape"  # home is only where it first spawned
    places.add("home", (-20, 64, 0), kind="home", provenance="named")
    _seen_now(bridge, _mob(), health=4, tick=11)
    assert session.threat().where == (-20, 64, 0)
    places.add("base", (20, 64, 0))
    _seen_now(bridge, _mob(), health=4, tick=12)
    action = session.threat()
    assert (action.kind, action.where) == ("shelter", (20, 64, 0))


def test_low_health_burrows_where_the_ground_allows(guard, monkeypatch):
    session, bridge, _ = guard()
    seen = []
    monkeypatch.setattr(
        cs.burrow,
        "plan_burrow",
        lambda cells, feet, inv, k: seen.append(feet) or Plan(),
    )
    monkeypatch.setattr(cs.burrow, "Burrow", Plan)
    _seen_now(bridge, _mob(), health=4, tick=10)
    assert session.threat().kind == "burrow"
    assert seen == [(0, 64, 0)]


def test_threat_knows_the_day_and_whether_the_bot_can_heal(guard, monkeypatch):
    session, bridge, _ = guard()
    monkeypatch.setattr(cs.burrow, "plan_burrow", lambda *a: Plan())
    monkeypatch.setattr(cs.burrow, "Burrow", Plan)
    _seen_now(bridge, _mob(pos=(9.5, 64.0, 0.5)), tick=10, time=DAY)
    assert session.threat().kind == "walk_away"  # by day: walk away, no hole
    _seen_now(bridge, _mob(), tick=11, time=DAY, health=4, food=10)
    assert (
        session.threat().kind == "escape"
    )  # hungry with no food: a hole heals nothing
    bread = [{"slot": 1, "item": "minecraft:bread", "count": 2}]
    _seen_now(bridge, _mob(), tick=12, time=DAY, health=4, food=10, inv=bread)
    assert session.threat().kind == "burrow"
    row = _day_row(_mob(), tick=13, health=4, food=10)
    del row["body"]["time_of_day"]  # an older body: no clock, taken as day
    bridge.samples.append(row)
    assert session.threat().kind == "escape"


def _crews(*crews):
    """A /crews payload: per crew, its members and the containers it has seen."""

    def box(cell, contents):
        text = ",".join(map(str, cell))
        return {"cell": text, "contents": contents, "seen_by": "b", "seen_tick": 5}

    return {
        "schema_version": 1,
        "crews": [
            {
                "crew": name,
                "dimension": "minecraft:overworld",
                "members": dict.fromkeys(members, {}),
                "containers": [box(cell, contents) for cell, contents in boxes],
                "reservations": [],
            }
            for name, members, boxes in crews
        ],
    }


def test_a_weapon_the_crew_has_seen_at_the_base_is_fetched(guard):
    """A Java gather or container op saw the chest: the defence knows of it."""
    session, bridge, places = guard()
    places.add("base", (20, 64, 0))
    bridge.crews = _crews(
        (
            "crew-a",
            ["body-1"],
            [
                ((21, 64, 1), {SWORD: 1}),
                # a better sword, near the bot but not at the base: not the base's
                ((-40, 64, 0), {"minecraft:diamond_sword": 1}),
            ],
        ),
        # another crew's chest, though at the base, is not this bot's knowledge
        ("crew-b", ["body-9"], [((20, 64, 2), {"minecraft:diamond_sword": 1})]),
    )
    _seen_now(bridge, _mob(), tick=10)
    action = session.threat()
    assert (action.kind, action.where, action.item) == ("arm", (21, 64, 1), SWORD)


def test_no_crew_knowledge_means_no_chest_to_fetch_from(guard):
    session, bridge, places = guard()
    places.add("base", (20, 64, 0))
    bridge.crews = RuntimeError("an older body: no /crews")
    _seen_now(bridge, _mob(), tick=10)
    assert session.threat().kind == "shelter"


def test_crews_are_not_read_with_nothing_in_sight(guard):
    session, bridge, places = guard()
    places.add("base", (20, 64, 0))
    bridge.crews = _crews()
    _seen_now(bridge, tick=10)
    assert session.threat().kind == "none"
    assert bridge.crew_reads == 0


def test_defend_fights_with_the_policys_floor_and_radius(guard):
    session, _, _ = guard(defense=DefensePolicy(floor_health=8, threat_radius=10))
    session.defend(
        Action("fight", "fighting", target="z1", item=SWORD, anchor=(3.5, 64, 0.5),
               leash=6.0)
    )  # fmt: skip
    ((_, fields),) = _logged(session.body, "fight")
    assert {k: v for k, v in fields.items() if v is not None} == {
        "entity": "z1",
        "weapon": SWORD,
        "radius": 10,
        "floor": 8,
        "max_ticks": cs.FIGHT_TICKS,
        "anchor": (3.5, 64, 0.5),
        "leash": 6,
    }
    assert not _logged(session.body, "wait")


def test_defend_widens_the_fight_to_an_archer_past_the_radius(guard):
    session, _, _ = guard(defense=DefensePolicy(threat_radius=10))
    archer = Threat("s1", "minecraft:skeleton", (14.5, 64.0, 0.5), 14.4)
    session.defend(
        Action("fight", "fighting", target="s1", item=SWORD, threats=(archer,))
    )
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["radius"] == 15


def test_defend_passes_the_tactic_to_the_body(guard):
    session, _, _ = guard()
    plan = Tactic("snipe", "minecraft:bow", keep=(8.0, 15.0), melee=SWORD)
    session.defend(
        Action("fight", "fighting", target="s1", item=plan.weapon, tactic=plan)
    )
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["tactic"] == plan.wire() and fields["weapon"] == "minecraft:bow"


def test_a_fight_that_ends_at_once_waits_but_low_health_does_not(guard):
    session, _, _ = guard()
    body = session.body
    body.fights = [
        Result(True, None, {"ticks": 2}),
        Result(False, "busy", {}),
        Result(False, "low_health", {}),
        Result(False, "avoid", {}),
    ]
    for _ in range(4):
        session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    assert _logged(body, "wait") == [
        ("wait", cs.DEFEND_WAIT_TICKS - 2),
        ("wait", cs.DEFEND_WAIT_TICKS),
    ]


def test_a_mob_the_fight_could_not_reach_is_left_alone_for_a_while(guard):
    session, bridge, _ = guard()
    now = [100.0]
    session.clock = lambda: now[0]
    session.body.fights = [Result(False, "unreachable", {})]
    session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    assert not _logged(session.body, "wait")  # decide again at once
    _seen_now(bridge, _mob(), inv=_sword(), tick=11)
    action = session.threat()
    assert action.kind != "fight" and "out of reach" in action.reason
    now[0] += cs.OUT_OF_REACH_S + 1  # it may have come down since
    _seen_now(bridge, _mob(), inv=_sword(), tick=12)
    assert session.threat().kind == "fight"


def test_defend_reports_the_fight_outcome_without_the_inventory(guard):
    session, _, _ = guard()
    session.body.fights = [
        Result(True, None, {"kills": 1, "hits": 3, "crits": 2, "shots": 0,
                            "damage": 20.0, "style": "melee", "ticks": 80,
                            "health": 18.0, "end": "clear", "flees": 1,
                            "closest": 3.9, "inventory": [{"slot": 0}]})
    ]  # fmt: skip
    outcome = session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    assert outcome == {
        "action": "fight", "weapon": SWORD, "ok": True, "reason": None, "kills": 1,
        "hits": 3,
        "crits": 2, "shots": 0, "damage": 20.0, "style": "melee", "ticks": 80,
        "health": 18.0, "end": "clear", "flees": 1, "closest": 3.9,
    }  # fmt: skip


def test_defend_reports_a_spear_charges_evidence(guard):
    session, _, _ = guard()
    hit = {"tick": 31, "eye": 3.9, "dealt": 8.0, "speed": 5.6, "after": "charge"}
    session.body.fights = [
        Result(True, None, {"kills": 1, "style": "lance", "lance": {"charge": 9},
                            "charge_log": [hit], "flee_log": [{"tick": 1}]})
    ]  # fmt: skip
    outcome = session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    assert (outcome["lance"], outcome["charge_log"]) == ({"charge": 9}, [hit])
    assert "flee_log" not in outcome  # the step event stays small


CHEST = {"slot": 4, "item": "minecraft:iron_chestplate", "count": 1}
SHIELD = {"slot": 5, "item": "minecraft:shield", "count": 1}


def test_idle_puts_on_armor_and_a_shield_the_bot_carries_once(make):
    # armor given, picked up or crafted is worn: a full iron set halves a zombie's
    # hits, and the shield goes in the off hand
    session, bridge, *_ = make()
    session.start()
    session.body.log.clear()
    bridge.default = _row(inv=[CHEST, SHIELD])

    session.idle()
    session.idle()  # the same gear carried: asked once (a worse piece stays carried)

    assert session.body.log.count(("wear",)) == 1
    boots = {**CHEST, "slot": 6, "item": "minecraft:iron_boots"}
    bridge.default = _row(inv=[CHEST, SHIELD, boots])
    session.idle()
    assert session.body.log.count(("wear",)) == 2


def test_idle_with_nothing_to_put_on_never_asks(make):
    session, bridge, *_ = make()
    session.start()
    session.body.log.clear()
    bridge.default = _row(inv=[{**CHEST, "slot": 38}])  # already worn
    session.idle()
    assert ("wear",) not in session.body.log


def test_defend_dresses_before_the_fight(guard):
    session, _, _ = guard()
    session.body.rows = lambda: [CHEST]
    session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    kinds = [entry[0] for entry in session.body.log]
    assert kinds.index("wear") < kinds.index("fight")


def test_defend_reports_what_a_fight_step_fought_with_what_and_killed(guard):
    # a raid trial reads which weapon met which mob, and an evoker's vexes are
    # counted as vexes, not as the evoker
    session, _, _ = guard()
    session.body.fights = [
        Result(True, None, {"kills": 2, "style": "melee",
                            "kill_types": {"minecraft:vex": 2}})
    ]  # fmt: skip
    evoker = Threat("e1", "minecraft:evoker", (5.5, 64.0, 0.5), 5.0)
    action = Action("fight", "fighting", target="e1", item=SWORD, threats=(evoker,))

    outcome = session.defend(action)

    assert outcome["kill_types"] == {"minecraft:vex": 2}
    assert (outcome["target_type"], outcome["weapon"]) == ("minecraft:evoker", SWORD)
    # a target the scan did not list (engaged by uuid alone) has no type to report
    session.body.fights = [Result(True, None, {"kills": 0})]
    bare = session.defend(Action("fight", "fighting", target="z9", item=SWORD))
    assert "target_type" not in bare and bare["weapon"] == SWORD


def test_defend_reports_the_damage_a_fight_took_and_what_killed_the_body(guard):
    session, _, _ = guard()
    hurt = {"minecraft:ravager": 24.0}
    session.body.fights = [
        Result(False, "died", {"hurt_by": hurt, "killed_by": "minecraft:ravager",
                               "raises": 4, "block_ticks": 52})
    ]  # fmt: skip
    outcome = session.defend(Action("fight", "fighting", target="r1", item=SWORD))
    assert outcome["reason"] == "died"
    assert (outcome["raises"], outcome["block_ticks"]) == (4, 52)  # the shield's use
    assert (outcome["hurt_by"], outcome["killed_by"]) == (hurt, "minecraft:ravager")


def test_defend_reports_an_escape_and_a_step_with_no_body_op(guard):
    session, _, _ = guard()
    data = {"end": "clear", "jumps": 9, "distance": 21.5, "nearest": 17.0, "ticks": 90}
    session.body.escapes = [Result(True, None, data), Result(False, "cornered", {})]
    assert session.defend(Action("escape", "getting away")) == {
        "action": "escape",
        "ok": True,
        "reason": None,
        **data,
    }
    cornered = session.defend(Action("escape", "getting away"))
    assert (cornered["ok"], cornered["reason"]) == (False, "cornered")
    session.body.walk_ok = True
    assert session.defend(Action("walk_away", "walking away")) == {
        "action": "walk_away"
    }


def test_trial_sets_the_scene_through_the_body(guard):
    session, _, _ = guard()
    body = session.body
    summoned = [{"type": ZOMBIE, "uuid": "u1"}]
    body.trials = [
        Result(True, None, {"summoned": summoned, "given": 1, "inventory": []}),
        Result(False, "unknown_item", {}),
    ]
    spec = {"clear": 24, "give": [{"item": SWORD, "count": 1}], "time": 6000}
    assert session.trial(spec) == {"summoned": summoned, "given": 1}
    assert _logged(body, "trial") == [("trial", spec)]
    with pytest.raises(ValueError, match="unknown_item"):
        session.trial({"give": [{"item": "minecraft:nope", "count": 1}]})
    session.body = None  # respawning: refused, not a 500
    with pytest.raises(ValueError, match="body_not_ready"):
        session.trial(spec)


def test_a_target_the_body_refuses_is_fought_as_the_nearest_instead(guard):
    session, _, _ = guard()
    body = session.body
    body.fights = [Result(False, "not_allowed", {}), Result(True, None, {"ticks": 50})]
    session.defend(Action("fight", "fighting", target="z1", item=SWORD))
    fights = [fields for _, fields in _logged(body, "fight")]
    assert fights[0]["entity"] == "z1" and fights[1]["entity"] is None


def test_walk_away_walks_from_the_threats_and_tries_other_headings(guard):
    session, _, _ = guard()
    body = session.body  # feet (0, 64, 0)
    threat = Threat("z1", ZOMBIE, (5.5, 64.0, 0.5), 5.0)
    session.defend(Action("walk_away", "walking away", threats=(threat,)))
    ((_, goal, radius),) = _logged(body, "walk_to")
    assert goal == (-cs.FLEE_DISTANCE, 64, 0) and radius == cs.FLEE_RADIUS
    body.log.clear()
    body.walk_ok = False
    session.defend(Action("walk_away", "walking away", threats=(threat,)))
    goals = [g for _, g, _ in _logged(body, "walk_to")]
    assert len(goals) == len(cs.FLEE_TURNS) == len(set(goals))
    assert _logged(body, "wait") == [("wait", cs.DEFEND_WAIT_TICKS)]
    assert not _logged(body, "escape")


def test_escape_runs_the_bodys_sprinting_escape(guard):
    session, _, _ = guard(defense=DefensePolicy(threat_radius=10))
    threat = Threat("z1", ZOMBIE, (5.5, 64.0, 0.5), 5.0)
    session.defend(Action("escape", "running", threats=(threat,)))
    ((_, fields),) = _logged(session.body, "escape")
    assert fields == {
        "radius": cs.ESCAPE_SCAN,
        "clear": cs.ESCAPE_CLEAR,
        "max_ticks": cs.ESCAPE_TICKS,
    }
    assert not _logged(session.body, "walk_to")


def test_a_cornered_escape_falls_back_to_a_planned_walk(guard):
    # the per-tick escape only looks one cell ahead; the route planner sees further
    session, _, _ = guard()
    body = session.body
    body.escapes = [Result(False, "cornered", {})]
    threat = Threat("z1", ZOMBIE, (5.5, 64.0, 0.5), 5.0)
    session.defend(Action("escape", "running", threats=(threat,)))
    assert [g for _, g, _ in _logged(body, "walk_to")][0] == (
        -cs.FLEE_DISTANCE,
        64,
        0,
    )


def test_regroup_walks_to_the_ally_then_stays_beside_them(guard):
    session, _, _ = guard()
    body = session.body
    ally = Action("regroup", "staying with Marc", where=(10.5, 64.0, 0.5))
    session.defend(ally)
    assert _logged(body, "walk_to") == [("walk_to", (10, 64, 0), cs.REGROUP_NEAR)]
    body.log.clear()
    body.pos = (9, 64, 0)
    session.defend(ally)
    assert body.log == [("wait", cs.DEFEND_WAIT_TICKS)] and body.ate == 1


def test_shelter_walks_home_then_waits_there(guard):
    session, _, _ = guard()
    body = session.body
    home = Action("shelter", "going home", where=(30, 64, 0))
    session.defend(home)
    assert body.log == [("walk_far", (30, 64, 0), cs.BASE_NEAR)]
    body.log.clear()
    session.defend(home)  # the walk put it there
    assert body.log == [("wait", cs.DEFEND_WAIT_TICKS)] and body.ate == 1


def test_arm_takes_the_weapon_from_the_chest(guard):
    session, _, _ = guard()
    body = session.body
    chest = (21, 64, 1)
    left = [{"slot": 0, "item": "minecraft:bread", "count": 2}]
    body.containers = [Result(True, None, {"contents": left})]
    session.defend(Action("arm", "fetching", item=SWORD, where=chest))
    assert _logged(body, "stance") == [("stance", chest, cs.STATION_REACH)]
    assert _logged(body, "container") == [
        ("container", chest, "withdraw", [{"item": SWORD, "count": 1}])
    ]
    assert chest not in session._spent_chests


def test_a_chest_that_failed_is_left_until_the_threat_is_gone(guard):
    session, bridge, places = guard()
    body = session.body
    places.add("base", (20, 64, 0))
    chest = (21, 64, 1)
    bridge.crews = _crews(("crew-a", ["body-1"], [(chest, {SWORD: 1})]))
    body.containers = [Result(False, "cannot_open", {})]
    _seen_now(bridge, _mob(), tick=10)
    session.defend(session.threat())
    _seen_now(bridge, _mob(), tick=11)
    assert session.threat().kind == "shelter"
    _seen_now(bridge, tick=12)  # gone: the next defence may try that chest again
    assert session.threat().kind == "none"
    _seen_now(bridge, _mob(), tick=13)
    assert session.threat().kind == "arm"
    body.containers = [Result(False, "not_a_container", {})]
    session.defend(session.threat())
    assert chest in session._spent_chests


def test_arm_that_cannot_reach_the_chest_leaves_it(guard):
    session, bridge, places = guard()
    body = session.body
    body.stance_ok = False
    places.add("base", (20, 64, 0))
    bridge.crews = _crews(("crew-a", ["body-1"], [((21, 64, 1), {SWORD: 1})]))
    _seen_now(bridge, _mob(), tick=10)
    session.defend(session.threat())
    assert not _logged(body, "container")
    _seen_now(bridge, _mob(), tick=11)
    assert session.threat().kind == "shelter"


@pytest.fixture
def hole(monkeypatch):
    steps = []
    monkeypatch.setattr(cs.burrow, "plan_burrow", lambda cells, feet, inv, k: Plan())
    monkeypatch.setattr(cs.burrow, "Burrow", Plan)
    monkeypatch.setattr(
        cs.burrow, "dig_in", lambda body, plan: steps.append("in") or Result(True)
    )
    monkeypatch.setattr(
        cs.burrow, "dig_out", lambda body, plan: steps.append("out") or Result(True)
    )
    return steps


def test_burrow_waits_sealed_until_healed_and_day(guard, hole):
    session, bridge, _ = guard()
    bridge.rows = [
        _day_row(health=4),
        _day_row(health=14),  # healed, but unarmed at night: stay
        _day_row(health=14, time=DAY),
    ]
    session.defend(Action("burrow", "hiding"))
    assert hole == ["in", "out"]
    assert len(_logged(session.body, "wait")) == 2 and session.body.ate == 2


def test_an_armed_bot_leaves_the_hole_once_healed_even_at_night(guard, hole):
    session, bridge, _ = guard()
    bridge.rows = [_day_row(health=14, inv=_sword())]
    session.defend(Action("burrow", "hiding"))
    assert hole == ["in", "out"] and not _logged(session.body, "wait")


def test_a_bot_that_cannot_heal_leaves_at_day_anyway(guard, hole):
    session, bridge, _ = guard()
    bridge.rows = [_day_row(health=4, food=10, time=DAY)]  # hungry, no food held
    session.defend(Action("burrow", "hiding"))
    assert hole == ["in", "out"]


def test_a_body_that_dies_in_the_hole_raises(guard, hole):
    session, bridge, _ = guard()
    bridge.rows = [_row(state="dead")]
    with pytest.raises(BodyDied):
        session.defend(Action("burrow", "hiding"))


def test_a_burrow_that_failed_is_not_planned_at_that_spot_again(guard, monkeypatch):
    session, bridge, _ = guard()
    monkeypatch.setattr(cs.burrow, "plan_burrow", lambda cells, feet, inv, k: Plan())
    monkeypatch.setattr(cs.burrow, "Burrow", Plan)
    monkeypatch.setattr(
        cs.burrow, "dig_in", lambda body, plan: Result(False, "did_not_drop")
    )
    session.defend(Action("burrow", "hiding"))
    _seen_now(bridge, _mob(), health=4, tick=20)
    assert session.threat().kind == "escape"
    _seen_now(bridge, _mob(), health=4, tick=21)  # somewhere else may still do
    bridge.samples[-1]["body"]["position"] = [5.5, 64.0, 5.5]
    assert session.threat().kind == "burrow"


def test_defense_settings_change_persist_and_reload(make, tmp_path):
    saved = tmp_path / "defense.json"
    session, *_ = make(defense=DefensePolicy(threat_radius=16), defense_file=saved)
    assert session.defense_settings({}) == {
        "floor_health": 6,
        "floor_hearts": 3.0,
        "threat_radius": 16,
        "ally_radius": 32,
        "base_radius": 64,
    }
    assert session.defense_settings({"floor_health": 10})["floor_hearts"] == 5.0
    assert session.defense_policy.floor_health == 10
    again, *_ = make(defense=DefensePolicy(threat_radius=16), defense_file=saved)
    assert again.defense_policy == DefensePolicy(floor_health=10, threat_radius=16)


def test_defense_settings_default_file_and_bad_saved_settings(make):
    session, *_ = make()
    assert session.defense_file == session.state_file.with_name(
        "companion-defense.json"
    )
    for bad in ("{not json", '{"hearts": 3}', '{"floor_health": 99}'):
        session.defense_file.parent.mkdir(parents=True, exist_ok=True)
        session.defense_file.write_text(bad)
        again, *_ = make()
        assert again.defense_policy == DefensePolicy()


# --- one companion among several ------------------------------------------------------


def test_spawn_shares_the_server_with_other_bodies(make):
    _, bridge, _, _, _ = _started(make)
    assert bridge.sent[0][1]["coexist"] is True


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


def test_a_session_says_as_its_own_bot(make, monkeypatch):
    session, _, _, _, _ = make()
    session._say_client = None
    made = []
    monkeypatch.setattr(
        cs, "default_say_client", lambda speaker=None: made.append(speaker) or FakeSay()
    )
    session.start()
    assert made == ["MCBot"]


def test_the_host_bridge_reads_only_its_own_body(monkeypatch, tmp_path):
    made = SimpleNamespace(policy_memory=1)
    monkeypatch.setattr(cs, "open_bridge", lambda folder, budget: made)
    from mclab import execution

    monkeypatch.setattr(execution, "new_identity", lambda client, prefix: None)
    bridge = cs.open_host_bridge(tmp_path)
    assert bridge is made and bridge.scoped is True and bridge.policy_memory is None


def test_a_session_opens_the_memory_of_its_own_root(make, tmp_path):
    opened = []
    session, _, _, _, memory = make()
    session._open_memory = lambda *args, **kwargs: opened.append(kwargs) or memory
    session.start()
    assert opened == [{}]  # the first bot keeps the shared default
    session.close()
    other, _, _, _, memory = make()
    other.memory_root = tmp_path / "mcbot2"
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


# --- two companions, two sessions: nothing is shared ----------------------------------


@pytest.fixture
def pair(tmp_path, monkeypatch):
    """Two real sessions on one 'server': each has its own bridge, memory, places,
    body, state file and results folder, as a fleet makes them."""
    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})

    def build(name, spawn):
        parts = SimpleNamespace(bridge=FakeBridge(), memory=FakeMemory(), say=FakeSay())
        parts.session = cs.Session(
            name,
            folder=tmp_path / name / "run",
            state_file=tmp_path / name / "companion-state.json",
            open_bridge=lambda folder: parts.bridge,
            open_memory=lambda b, folder, awareness: parts.memory,
            make_body=FakeBody,
            awareness=FakeAwareness(),
            say_client=parts.say,
            knowledge=lambda: SimpleNamespace(foods={}),
            clock=lambda: 0.0,
            world_spawn=lambda: spawn,
        )
        parts.session.start()
        return parts

    return build("MCBot", (0, 80, 0)), build("MCBot2", (40, 80, 40))


def test_two_sessions_spawn_their_own_names_where_they_belong(pair):
    first, second = pair
    for parts, name, where in (
        (first, "MCBot", [0.5, 80, 0.5]),
        (second, "MCBot2", [40.5, 80, 40.5]),
    ):
        op, fields = parts.bridge.sent[0]
        assert op == "spawn" and fields["name"] == name
        assert fields["position"] == where and fields["coexist"] is True
    assert first.session.body is not second.session.body
    assert first.session.state_file != second.session.state_file


def test_a_command_to_one_session_never_reaches_the_other(pair):
    first, second = pair
    second.bridge.sent.clear()
    second.bridge.ops.clear()
    first.bridge.ops.clear()  # the start's place read
    _, progress = _progress()
    first.bridge.jobs = [{"status": "DONE", "state": {}}]
    args = {"target": {"pos": (10, 64, 10)}, "radius": 2, "when": "now"}
    first.session.run("goto", args, Actor("api"), progress)
    first.session.halt()
    assert [p["op"] for p in first.bridge.ops] == ["job_start", "job_stop"]
    assert first.bridge.sent[-1][0] == "release"
    assert second.session.body.log == []
    assert second.bridge.sent == [] and second.bridge.ops == []


def test_a_death_is_seen_by_the_body_it_happened_to(pair):
    first, second = pair
    first.bridge.events.append(
        {"type": "body_died", "data": {"name": "MCBot", "position": [9.3, 64, 9.8]}}
    )
    first.session.last_good = (4, 64, 4)
    second.session.last_good = (44, 64, 44)
    first.session.respawn()
    assert first.session._died_event is not None
    assert second.session._died_event is None
    # the other one, leaving without dying, comes back where it was
    second.bridge.sent.clear()
    second.session.respawn()
    assert second.bridge.sent[0][1]["position"] == [44.5, 64, 44.5]


def test_both_dying_in_the_same_moment_each_come_back_once(pair):
    first, second = pair
    first.bridge.events.append({"type": "body_died", "data": {"position": [1, 64, 1]}})
    second.bridge.events.append(
        {"type": "body_died", "data": {"position": [50, 64, 50]}}
    )
    for parts in pair:
        parts.bridge.sent.clear()
    first.session.respawn()
    second.session.respawn()
    # each is brought back at its own server's spawn, once
    assert [op for op, _ in first.bridge.sent] == ["spawn"]
    assert [op for op, _ in second.bridge.sent] == ["spawn"]
    assert first.bridge.sent[0][1]["name"] == "MCBot"
    assert second.bridge.sent[0][1]["name"] == "MCBot2"
    # and a death already handled is not counted again by either
    first.session.respawn()
    assert first.session._died_event is None


def test_saved_state_is_kept_per_bot(pair):
    first, second = pair
    first.session._save((7, 65, 8), force=True)
    second.session._save((41, 81, 42), force=True)
    assert cs.read_state(first.session.state_file)["position"] == [7, 65, 8]
    assert cs.read_state(first.session.state_file)["bot"] == "MCBot"
    assert cs.read_state(second.session.state_file)["position"] == [41, 81, 42]
    assert cs.read_state(second.session.state_file)["bot"] == "MCBot2"


def test_closing_one_session_leaves_the_other_open(pair):
    first, second = pair
    first.session.close()
    assert first.bridge.closed and first.memory.closed
    assert not second.bridge.closed and not second.memory.closed
    second.session.respawn()  # still works
