"""Companion session: the host's hand on the mod for one body (fakes, no server)."""

import json
from contextlib import contextmanager
from types import SimpleNamespace

import pytest

from mclab import companion_session as cs
from mclab.awareness import Awareness
from mclab.companion_body import Result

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
        self.default = _row()
        self.body_id = "body-1"

    def send(self, op, **fields):
        self.sent.append((op, fields))
        return {"op": op}

    def acknowledge(self, request, kind, timeout=None):
        self.acks.append((request["op"], kind))

    def http(self, path):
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


class FakeBody:
    def __init__(self, bridge):
        self.bridge = bridge
        self.log = []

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

    def boss_scene(self, **fields):
        self.log.append(("boss_scene", fields))
        return self.trials.pop(0)


class FakeAwareness:
    def payload(self):
        return {"radius": 64}


@pytest.fixture
def make(tmp_path, monkeypatch):
    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})

    def build(bridge=None, *, body=FakeBody, **extra):
        bridge = bridge or FakeBridge()
        session = cs.Session(
            "MCBot",
            folder=tmp_path / "run",
            open_bridge=lambda folder: bridge,
            make_body=body,
            awareness=FakeAwareness(),
            **extra,
        )
        return session, bridge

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
    session, bridge = _started(make)
    op, fields = bridge.sent[0]
    assert op == "spawn"
    assert fields["name"] == "MCBot"
    assert fields["keep_state"] is True
    assert fields["companion"] is True  # a player's /mcb stop may name it
    assert fields["replace"] is True and fields["stream"] is True
    assert fields["coexist"] is True  # other companions may share the server
    assert fields["extended_observation"] is True
    assert "terrain_encoding" not in fields  # the mod reads the live world
    assert fields["awareness"] == {"radius": 64}
    # the mod keeps where the companion was, else the world spawn: no position here
    assert "position" not in fields and "spawn_point" not in fields
    assert fields["defense"] == {}
    assert ("spawn", "spawn_requested") in bridge.acks
    assert session.body.bridge is bridge


def test_a_spawn_point_is_sent_for_the_mod_to_use_when_it_has_no_kept_position(make):
    _, bridge, *_ = _started(make, spawn_point=lambda: (-272.0, 76, -16))
    assert bridge.sent[0][1]["spawn_point"] == [-272, 76, -16]


def test_a_spawn_point_that_gives_no_cell_leaves_the_world_spawn_to_the_mod(make):
    _, bridge, *_ = _started(make, spawn_point=lambda: None)
    assert "spawn_point" not in bridge.sent[0][1]


def test_a_spawn_point_that_fails_stops_the_start_before_the_mod_hears(make):
    def lobby():
        raise RuntimeError("no lobby world spawn")

    session, bridge, *_ = make(spawn_point=lobby)
    with pytest.raises(RuntimeError, match="lobby"):
        session.start()
    assert bridge.sent == [] and bridge.closed


def test_the_bot_json_defense_settings_go_with_the_spawn(make):
    _, bridge, *_ = _started(make, defense={"floor_health": 8, "threat_radius": 16})
    assert bridge.sent[0][1]["defense"] == {"floor_health": 8, "threat_radius": 16}


def test_an_unknown_botjson_defense_setting_fails_at_construction(make):
    with pytest.raises(ValueError, match="unknown defense settings: hearts"):
        make(defense={"hearts": 3})


def test_a_failed_start_closes_what_it_opened(make, monkeypatch):
    session, bridge = make()

    def boom(*_a, **_k):
        raise RuntimeError("stream never sampled")

    monkeypatch.setattr(cs, "await_sampled_stream", boom)
    with pytest.raises(RuntimeError):
        session.start()
    assert bridge.closed
    assert "despawn" not in _ops(bridge)


def test_start_spawns_with_the_standard_awareness(make):
    session, *_ = make()
    session._awareness = None
    session.start()
    assert session.bridge.sent[0][1]["awareness"] == Awareness().payload()


def test_close_with_despawn_saves_and_logs_out(make):
    session, bridge = _started(make)
    session.close(despawn=True)
    assert ("despawn", "despawned") in bridge.acks
    assert bridge.closed
    assert session.body is None


def test_close_without_despawn_leaves_the_body(make):
    session, bridge = _started(make)
    session.close(despawn=False)
    assert "despawn" not in _ops(bridge)
    assert bridge.closed


def test_close_goes_on_when_a_step_fails(make):
    session, bridge = _started(make)

    def bad_despawn():
        raise OSError("gone")

    session._despawn = bad_despawn
    session.close(despawn=True)
    assert bridge.closed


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
    assert session.idle() == state


def test_idle_tells_the_bodys_state_and_trims(make):
    session, bridge, *_ = _started(make)
    bridge.rows = [_row(pos=(3.5, 64, 4.5))]
    assert session.idle() == "ready"
    assert bridge.trimmed == [cs.KEEP_EVENTS]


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
    assert session.body is not old and session.body.bridge is bridge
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


# --- progress ----------------------------------------------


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


def test_the_host_bridge_reads_only_its_own_body(monkeypatch, tmp_path):
    made = SimpleNamespace()
    monkeypatch.setattr(cs, "open_bridge", lambda folder, budget, **kw: made)
    from mclab import recorded_bridge

    monkeypatch.setattr(recorded_bridge, "new_identity", lambda client, prefix: None)
    bridge = cs.open_host_bridge(tmp_path)
    assert bridge is made and bridge.scoped is True


def test_the_host_bridge_stays_off_the_lab(monkeypatch, tmp_path):
    """On a server with the lab mod too, /state would tell of the lab's episode, which
    never runs for a companion: each session gave up waiting for its body."""
    made = SimpleNamespace(lab=True)
    monkeypatch.setattr(cs, "open_bridge", lambda folder, budget, **kw: made)
    from mclab import recorded_bridge

    monkeypatch.setattr(recorded_bridge, "new_identity", lambda client, prefix: None)
    assert cs.open_host_bridge(tmp_path).lab is False


# --- trials --------------------------------------------------------------------------

ZOMBIE = "minecraft:zombie"
SWORD = "minecraft:iron_sword"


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


def test_a_boss_trial_goes_to_the_boss_scene_op_not_the_summon(make):
    session, *_ = make(body=TrialBody)
    session.start()
    body = session.body
    boss = [{"type": "minecraft:wither", "uuid": "w1"}]
    body.trials = [
        Result(True, None, {"scene": "pit", "summoned": boss, "inventory": []}),
        Result(False, "not_play_instance", {}),
    ]
    spec = {"boss": "minecraft:wither"}
    assert session.trial(spec) == {"scene": "pit", "summoned": boss}
    assert body.log == [("boss_scene", spec)]
    with pytest.raises(ValueError, match="boss_scene failed: not_play_instance"):
        session.trial(spec)


# --- one companion among several ------------------------------------------------------


def test_a_session_holds_no_world_memory(make):
    session, *_ = _started(make)
    assert not hasattr(session, "memory") and not hasattr(session, "memory_root")


@pytest.fixture
def pair(tmp_path, monkeypatch):
    """Two real sessions on one 'server': each has its own bridge, places, body and
    results folder, as a fleet makes them."""
    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})

    def build(name, spawn):
        parts = SimpleNamespace(bridge=FakeBridge())
        parts.session = cs.Session(
            name,
            folder=tmp_path / name / "run",
            open_bridge=lambda folder: parts.bridge,
            make_body=FakeBody,
            awareness=FakeAwareness(),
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
    assert first.bridge.closed
    assert not second.bridge.closed
    second.session.idle()  # still works


# --- logging level (docs/LOGGING_LEVELS.md) -------------------------------------


def test_the_host_bridge_logs_live_unless_told_otherwise(monkeypatch, tmp_path):
    seen = []
    made = SimpleNamespace()
    monkeypatch.setattr(
        cs, "open_bridge", lambda folder, budget, **kw: seen.append(kw) or made
    )
    from mclab import recorded_bridge

    monkeypatch.setattr(recorded_bridge, "new_identity", lambda client, prefix: None)
    monkeypatch.delenv("MCB_LOG_LEVEL", raising=False)
    cs.open_host_bridge(tmp_path)
    monkeypatch.setenv("MCB_LOG_LEVEL", "lab")
    cs.open_host_bridge(tmp_path)
    assert seen == [{"log_level": "live"}, {"log_level": "lab"}]


def test_the_log_follows_the_level_the_mod_changed(make):
    session, bridge, *_ = _started(make)
    session.log_level_is("LAB")
    assert bridge.log_level == "lab"
