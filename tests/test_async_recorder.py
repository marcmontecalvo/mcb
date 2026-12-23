import json
import threading
import time

import pytest

from mclab import bridge, event_log, recorded_bridge
from mclab.paths import write_json


@pytest.fixture
def client(tmp_path, monkeypatch):
    state = tmp_path / "state.json"
    write_json(state, {"launch_id": "launch", "token": "secret"})
    monkeypatch.setattr(bridge, "STATE", state)
    client = recorded_bridge.RecordedBridge(tmp_path / "events.jsonl")
    yield client
    if client.writer.is_alive():
        client.close()


@pytest.fixture
def slow_disk(client, monkeypatch):
    """The writer waits at its first record until ``release`` is set."""
    entered, release = threading.Event(), threading.Event()
    original = client.stream.add

    def add(*args):
        entered.set()
        assert release.wait(2)
        original(*args)

    monkeypatch.setattr(client.stream, "add", add)
    return entered, release


def test_last_record_failure_is_published_before_flush_can_pass(client, monkeypatch):
    def fail(*_args):
        raise OSError("simulated disk failure")

    monkeypatch.setattr(client.stream, "add", fail)
    client.record("critical_terminal", {"status": "success"})
    with pytest.raises(RuntimeError, match="recording failed"):
        client.flush_recording()
    assert isinstance(client.writer_error, OSError)
    with pytest.raises(RuntimeError, match="recording failed"):
        client.close()
    assert not client.writer.is_alive()


def test_blocked_disk_writer_does_not_block_motor_submission(client, slow_disk):
    entered, release = slow_disk
    client.record("sample", {})
    assert entered.wait(1)
    start = time.monotonic()
    client.record("request", {"op": "controls"})
    assert time.monotonic() - start < 0.05
    release.set()
    client.close()
    assert len(list(event_log.records(client.stream.name))) == 2


def test_queued_burst_is_written_in_bounded_batches(client, slow_disk, monkeypatch):
    entered, release = slow_disk
    add, flush = client.stream.add, client.stream.flush
    added, sizes = [], []

    def counted_add(*args):
        added.append(args)
        add(*args)

    def counted_flush():
        if threading.current_thread() is client.writer:
            sizes.append(len(added))
            added.clear()
        flush()

    monkeypatch.setattr(client.stream, "add", counted_add)
    monkeypatch.setattr(client.stream, "flush", counted_flush)
    client.record("first", {})
    assert entered.wait(1)
    for index in range(200):
        client.record("burst", {"index": index})
    assert client.record_queue.unfinished_tasks == 201
    release.set()
    client.flush_recording()
    assert len(list(event_log.records(client.stream.name))) == 201
    assert sum(sizes) == 201 and len(sizes) == 3
    assert all(1 <= size <= 128 for size in sizes)


def test_a_failed_commit_fails_the_recording(client, monkeypatch):
    def fail():
        raise OSError("simulated commit failure")

    monkeypatch.setattr(client.stream, "flush", fail)
    client.record("critical_terminal", {"status": "success"})
    with pytest.raises(RuntimeError, match="recording failed"):
        client.flush_recording()
    with pytest.raises(RuntimeError, match="recording failed"):
        client.close()


def test_burst_capacity_remains_bounded_and_overflow_invalidates(client, slow_disk):
    entered, release = slow_disk
    client.record("first", {})
    assert entered.wait(1)
    try:
        for _ in range(client.record_queue.maxsize):
            client.record("burst", {})
        with pytest.raises(RuntimeError, match="queue overflow.*writer_stage="):
            client.record("overflow", {})
        assert client.record_queue.qsize() == client.record_queue.maxsize
    finally:
        release.set()
        with pytest.raises(RuntimeError, match="recording failed"):
            client.close()


def test_large_payload_is_encoded_once_and_roundtrips(client, monkeypatch):
    payload = {
        "text": 'quoted "value"\nwith Unicode: café',
        "nested": [None, True, 1.5],
    }
    original = json.dumps
    encoded = []

    def dumps(value, *args, **kwargs):
        if value is payload:
            encoded.append(True)
        return original(value, *args, **kwargs)

    monkeypatch.setattr(recorded_bridge.json, "dumps", dumps)
    client.record("roundtrip", payload)
    client.flush_recording()
    records = list(event_log.records(client.stream.name))
    assert records[-1]["payload"] == payload
    assert encoded == [True]
