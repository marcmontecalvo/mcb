"""Logging levels: `lab` keeps everything, `live` drops per-tick detail."""

import re
from pathlib import Path

import pytest

from mclab import bridge, event_log, log_level
from mclab.paths import ROOT, write_json


def test_levels_and_default():
    assert log_level.LEVELS == ("lab", "live")
    assert log_level.normalize("LIVE ") == "live"
    assert log_level.normalize("lab") == "lab"
    with pytest.raises(ValueError, match="unknown_log_level"):
        log_level.normalize("loud")


def test_resolve_precedence(monkeypatch):
    monkeypatch.delenv(log_level.ENV, raising=False)
    assert log_level.resolve(None, "live") == "live"
    assert log_level.resolve(None, "lab") == "lab"
    monkeypatch.setenv(log_level.ENV, "lab")
    assert log_level.resolve(None, "live") == "lab"
    # an explicit argument beats the environment
    assert log_level.resolve("live", "lab") == "live"
    monkeypatch.setenv(log_level.ENV, "")
    assert log_level.resolve(None, "live") == "live"


def test_resolve_rejects_a_bad_environment_value(monkeypatch):
    monkeypatch.setenv(log_level.ENV, "chatty")
    with pytest.raises(ValueError, match="unknown_log_level"):
        log_level.resolve(None, "live")


def test_keeps_event_only_drops_detail_when_live():
    for kind in log_level.DETAIL_EVENTS:
        assert log_level.keeps_event("lab", kind)
        assert not log_level.keeps_event("live", kind)
    for kind in ("place_block_done", "plan_finished", "chat", "body_died", "rejected"):
        assert log_level.keeps_event("live", kind)
    assert "policy_sample" in log_level.DETAIL_EVENTS
    # route_progress feeds /mcb status stall detection in the Java ring, not the log
    assert "route_progress" in log_level.DETAIL_EVENTS


def test_java_and_python_drop_the_same_event():
    # The Java source filter and the Python writer filter must agree on the big one.
    java = (
        ROOT / "mcb-core/base/src/main/java/com/vulpine/mcb/core/log/LogLevel.java"
    ).read_text(encoding="utf-8")
    line = next(row for row in java.splitlines() if "DROPPED_WHEN_LIVE =" in row)
    names = set(re.findall(r'"([a-z_]+)"', line))
    assert "policy_sample" in names
    assert names <= set(log_level.DETAIL_EVENTS)


# --- the bridge's writer ---------------------------------------------------------


@pytest.fixture
def make_bridge(tmp_path, monkeypatch):
    state = tmp_path / "supervisor.json"
    write_json(state, {"launch_id": "test-launch", "token": "private-token-1234567890"})
    monkeypatch.setattr(bridge, "STATE", state)
    monkeypatch.delenv(log_level.ENV, raising=False)
    made = []

    def build(**options):
        folder = tmp_path / f"run{len(made)}"
        value = bridge.Bridge(folder / "events.jsonl", **options)
        made.append((value, folder / "events.jsonl"))
        return value, folder / "events.jsonl"

    yield build
    for value, _ in made:
        value.close()


def logged(path, **filters):
    return list(event_log.records(path, **filters))


def test_bridge_defaults_to_lab_and_logs_everything(make_bridge):
    client, path = make_bridge()
    assert client.log_level == "lab"
    client.record("server_event", {"type": "policy_sample", "tick": 1})
    client.record("server_event", {"type": "place_block_done", "tick": 1})
    client.close()
    kinds = [r["payload"]["type"] for r in logged(path, types=["server_event"])]
    assert kinds == ["policy_sample", "place_block_done"]


def test_live_bridge_drops_detail_events_at_the_source(make_bridge):
    client, path = make_bridge(log_level="live")
    for kind in ("policy_sample", "route_progress", "place_block_done", "chat"):
        client.record("server_event", {"type": kind})
    client.record("request", {"op": "goto"})
    client.close()
    kinds = [r["payload"]["type"] for r in logged(path, types=["server_event"])]
    assert kinds == ["place_block_done", "chat"]
    assert len(logged(path, types=["request"])) == 1


def test_live_bridge_numbers_only_the_records_it_writes(make_bridge):
    client, path = make_bridge(log_level="live")
    client.record("server_event", {"type": "policy_sample"})
    client.record("server_event", {"type": "chat"})
    assert client.record_sequence == 1


def test_live_bridge_thins_observations(make_bridge, monkeypatch):
    clock = [100.0]
    monkeypatch.setattr(log_level.time, "monotonic", lambda: clock[0])
    client, path = make_bridge(log_level="live")
    for tick in range(5):
        client.record("observation", {"tick": tick, "x": tick})
        clock[0] += 1.0
    clock[0] += log_level.OBSERVATION_EVERY_S
    client.record("observation", {"tick": 99, "x": 99})
    client.close()
    ticks = [r["payload"]["tick"] for r in logged(path, types=["observation"])]
    assert ticks == [0, 99]


def test_lab_bridge_keeps_every_observation(make_bridge):
    client, path = make_bridge(log_level="lab")
    for tick in range(5):
        client.record("observation", {"tick": tick, "x": tick})
    client.close()
    assert len(logged(path, types=["observation"])) == 5


def test_environment_sets_the_level(make_bridge, monkeypatch):
    monkeypatch.setenv(log_level.ENV, "live")
    client, _ = make_bridge()
    assert client.log_level == "live"
    # an explicit argument beats the environment
    other, _ = make_bridge(log_level="lab")
    assert other.log_level == "lab"


def test_dropped_events_still_reach_control_flow(make_bridge):
    # drain() keeps events in memory for acknowledge/death checks; only the file
    # is thinned.
    client, path = make_bridge(log_level="live")
    client.lab = False
    client.http = lambda *a, **k: {
        "gap": False,
        "events": [{"type": "policy_sample", "sequence": 1, "tick": 1}],
        "latest_sequence": 1,
    }
    client.drain()
    assert any(e.get("type") == "policy_sample" for e in client.events)
    client.close()
    assert logged(path, types=["server_event"]) == []


def test_spawn_carries_the_level_to_the_body(make_bridge):
    client, _ = make_bridge(log_level="live")
    sent = []
    client._send = lambda op, **fields: sent.append((op, fields)) or {"op": op}
    client._spawn(name="Alex", position=[0, 64, 0])
    assert sent[0][1]["log_level"] == "live"


def test_set_log_level_sends_the_op_and_changes_the_writer(make_bridge):
    client, path = make_bridge(log_level="live")
    sent = []
    client._send = lambda op, **fields: sent.append((op, fields))
    client.body_name = "Alex"
    client.set_log_level("lab")
    assert client.log_level == "lab"
    assert sent == [("log_level", {"level": "lab"})]
    client.record("server_event", {"type": "policy_sample"})
    client.close()
    assert len(logged(path, types=["server_event"])) == 1


def test_set_log_level_without_a_body_only_changes_the_writer(make_bridge):
    client, _ = make_bridge(log_level="lab")
    client._send = lambda *a, **k: pytest.fail("no body to tell")
    client.set_log_level("live")
    assert client.log_level == "live"


def test_set_log_level_rejects_an_unknown_level(make_bridge):
    client, _ = make_bridge()
    with pytest.raises(ValueError, match="unknown_log_level"):
        client.set_log_level("loud")
    assert client.log_level == "lab"


def test_log_level_is_a_body_op():
    assert "log_level" in bridge.BODY_OPS


def test_docs_name_the_setting():
    doc = Path(ROOT / "docs/LOGGING_LEVELS.md").read_text(encoding="utf-8")
    assert log_level.ENV in doc
