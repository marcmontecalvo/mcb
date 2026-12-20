import json

import pytest

from mclab import event_log, recorded_bridge
from mclab.recorded_bridge import PolicyMapRecorder, terminal_event
from mclab.recorder import EpisodeRecorder


def observation(position=(0.5, 80, 0.5), blocks=(), yaw=0, pitch=0, ray=None):
    return {
        "sensor_profile": "local-visibility-v1",
        "tick": 1,
        "body": {"position": position, "yaw": yaw, "pitch": pitch, "ray": ray or {}},
        "visible_blocks": list(blocks),
    }


class Client:
    def __init__(self):
        self.episode_id, self.body_id = "old-episode", "old-body"
        self.events, self.samples = [{"critical": True}], [{"tick": 123}]
        self.calls: list = []

    def flush_recording(self):
        self.calls.append("flush")

    def record(self, kind, data):
        self.calls.append(kind)
        self.recorded = data


def test_a_new_identity_drops_the_recorded_history_and_starts_fresh(monkeypatch):
    monkeypatch.setattr(recorded_bridge.gc, "collect", lambda: 7)
    client = Client()
    recorded_bridge.new_identity(client, "companion")
    assert client.events == [] and client.samples == []
    assert client.calls == ["flush", "between_episode_gc"]
    assert client.recorded["collected_objects"] == 7
    assert client.episode_id.startswith("companion-")
    assert client.body_id.startswith("body-")
    assert isinstance(client.policy_memory, PolicyMapRecorder)
    first = client.episode_id, client.body_id
    recorded_bridge.new_identity(client, "companion")
    assert client.episode_id != first[0] and client.body_id != first[1]


def test_failed_flush_cannot_drop_history_or_advance_identity(monkeypatch):
    monkeypatch.setattr(recorded_bridge.gc, "collect", lambda: 7)
    client = Client()

    def fail_flush():
        raise OSError("simulated flush failure")

    monkeypatch.setattr(client, "flush_recording", fail_flush)
    with pytest.raises(OSError, match="flush failure"):
        recorded_bridge.new_identity(client, "companion")
    assert client.events == [{"critical": True}] and client.samples == [{"tick": 123}]
    assert (client.episode_id, client.body_id) == ("old-episode", "old-body")


def test_terminal_result_must_match_all_attempt_identifiers():
    class Attempt:
        run_id, episode_id, body_id = "run", "episode", "body"
        events = []

    client = Attempt()
    event = {
        "type": "course_episode_complete",
        "run_id": "run",
        "episode_id": "old",
        "body_id": "body",
        "data": {"status": "success"},
    }
    client.events = [event]
    assert terminal_event(client) is None
    event["episode_id"] = "episode"
    assert terminal_event(client) is event


def test_large_policy_audit_can_be_deferred_without_retimestamping_observation():
    class Attempt:
        run_id, episode_id, body_id = "run", "episode", "body"
        recorded = []

        def state(self):
            return {}

        def http(self, _path):
            return {
                **observation(),
                "run_id": self.run_id,
                "episode_id": self.episode_id,
                "body_id": self.body_id,
            }

        def record(self, kind, payload):
            self.recorded.append((kind, payload))

    client = Attempt()
    visible = recorded_bridge.policy_state(client, record=False)
    assert visible["tick"] == 1
    assert client.recorded == []
    captured = client.pending_policy[2]
    recorded_bridge.record_pending_policy(client)
    kind, recorded = client.recorded[0]
    assert kind == "policy_observation" and recorded["tick"] == 1
    assert recorded["captured_monotonic_ns"] == captured
    assert client.pending_policy is None


def test_async_recording_flush_preserves_sequence_identity_and_durable_events(
    tmp_path, monkeypatch
):
    from mclab import bridge
    from mclab.paths import write_json

    state = tmp_path / "state.json"
    write_json(state, {"launch_id": "launch", "token": "secret-token-not-recorded"})
    monkeypatch.setattr(bridge, "STATE", state)
    client = recorded_bridge.RecordedBridge(tmp_path / "events.jsonl")
    ledger = EpisodeRecorder(tmp_path / "episodes.sqlite3")
    ledger.begin_run(client.run_id, {})
    client.recorder = ledger
    first = client.episode_id
    for n in range(20):
        client.record("sample", {"tick": n})
    client.episode_id = "next-episode"
    client.record("boundary", {})
    client.flush_recording()
    client.close()
    rows = ledger.db.execute(
        "SELECT sequence,episode_id FROM events ORDER BY sequence"
    ).fetchall()
    assert rows == [(n + 1, first) for n in range(20)] + [(21, "next-episode")]
    stored = list(event_log.records(tmp_path))
    assert len(stored) == 21
    assert "secret-token-not-recorded" not in json.dumps(stored)
    assert not client.writer.is_alive()
    ledger.close()


def test_replay_map_keeps_last_seen_tick_and_never_invents_air():
    memory = PolicyMapRecorder()
    seen = {
        "tick": 5,
        "visible_blocks": [{"position": [0, 0, 0], "block": "minecraft:stone"}],
    }
    kind, full = memory.update(seen)
    assert kind == "policy_map_full"
    assert full["cells"][0]["observed_tick"] == 5
    kind, delta = memory.update({"tick": 6, "visible_blocks": []})
    assert kind == "policy_map_delta" and delta["cells"] == []
    assert memory.cells[(0, 0, 0)]["observed_tick"] == 5
    assert not delta["unknown_is_air"]
    _, stale = memory.update(
        {
            "tick": 8,
            "visible_blocks": [
                {"position": [0, 0, 0], "block": "minecraft:stone", "observed_tick": 5}
            ],
        }
    )
    assert stale["cells"] == []
