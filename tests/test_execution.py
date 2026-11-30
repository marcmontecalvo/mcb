import pytest

from mclab import execution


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


@pytest.fixture(autouse=True)
def no_collection(monkeypatch):
    monkeypatch.setattr(execution.gc, "collect", lambda: 7)


def test_a_new_identity_drops_the_recorded_history_and_starts_fresh():
    client = Client()
    execution.new_identity(client, "companion")
    assert client.events == [] and client.samples == []
    assert client.calls == ["flush", "between_episode_gc"]
    assert client.recorded["collected_objects"] == 7
    assert client.episode_id.startswith("companion-")
    assert client.body_id.startswith("body-")
    assert isinstance(client.policy_memory, execution.PolicyMapRecorder)
    first = client.episode_id, client.body_id
    execution.new_identity(client, "companion")
    assert client.episode_id != first[0] and client.body_id != first[1]


def test_failed_flush_cannot_drop_history_or_advance_identity(monkeypatch):
    client = Client()

    def fail_flush():
        raise OSError("simulated flush failure")

    monkeypatch.setattr(client, "flush_recording", fail_flush)
    with pytest.raises(OSError, match="flush failure"):
        execution.new_identity(client, "companion")
    assert client.events == [{"critical": True}] and client.samples == [{"tick": 123}]
    assert (client.episode_id, client.body_id) == ("old-episode", "old-body")
