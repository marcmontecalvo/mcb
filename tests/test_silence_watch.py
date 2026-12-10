import threading
import time

from mclab.silence_watch import SilenceWatchdog


def make(events, threshold=0.05):
    return SilenceWatchdog(
        lambda kind, payload: events.append((kind, payload)),
        threshold=threshold,
        interval=threshold,
    )


def test_records_stack_during_silence_then_duration(tmp_path):
    events = []
    dog = make(events)
    dog.touch()
    time.sleep(0.3)  # this frame is the silent thread's stack
    dog.touch()
    dog.close()
    stacks = [p for k, p in events if k == "python_silence"]
    assert 2 <= len(stacks) <= 6
    assert any("test_records_stack_during_silence" in f for f in stacks[0]["stack"])
    assert len(stacks[0]["stack"]) <= 16
    ends = [p for k, p in events if k == "python_silence_end"]
    assert len(ends) == 1 and ends[0]["duration_s"] >= 0.25
    assert ends[0]["stacks"] == len(stacks)


def test_quiet_when_requests_keep_flowing():
    events = []
    dog = make(events)
    dog.touch()
    for _ in range(15):
        time.sleep(0.01)
        dog.touch()
    dog.close()
    assert events == []


def test_close_stops_thread_even_mid_silence():
    before = threading.active_count()
    events = []
    dog = make(events, threshold=30)
    dog.touch()
    dog.touch()  # starts the thread
    started = time.monotonic()
    dog.close()
    assert time.monotonic() - started < 1
    assert threading.active_count() == before
    dog.close()  # idempotent


def test_a_full_collection_is_paid_once_and_a_long_pause_is_recorded():
    import gc

    from mclab import silence_watch

    events = []
    dog = make(events, threshold=30)
    heap = [{"position": [i, i, i]} for i in range(300_000)]  # a small map
    silence_watch.GC_PAUSE_S, kept = 0.0, silence_watch.GC_PAUSE_S
    try:
        dog.touch()  # the first request installs the collector hook
        gc.collect()
        frozen = gc.get_freeze_count()
        assert frozen >= 600_000  # what survived is never walked again
        started = time.perf_counter()
        gc.collect()
        second = time.perf_counter() - started
        dog.touch()  # the next request writes the pauses out
    finally:
        silence_watch.GC_PAUSE_S = kept
        dog.close()
    pauses = [p["pause_s"] for k, p in events if k == "python_gc"]
    assert len(pauses) >= 2 and second < max(pauses[0], 0.005)
    assert gc.get_freeze_count() == 0  # close hands everything back
    gc.collect()
    assert len(heap) == 300_000 and len(pauses) == len(
        [k for k, _ in events if k == "python_gc"]
    )  # no hook left behind


def _load_script(name: str):
    import importlib.util
    from pathlib import Path

    path = Path(__file__).resolve().parents[1] / "scripts" / "analysis" / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _heartbeat(seq: int, mono_ns: int) -> dict:
    return {
        "schema_version": 1,
        "run_id": "r",
        "episode_id": "e",
        "body_id": "b",
        "sequence": seq,
        "monotonic_ns": mono_ns,
        "type": "request",
        "payload": {"op": "heartbeat", "sequence": seq},
    }


def test_silence_gaps_handles_merged_heartbeats_without_false_gap(tmp_path):
    from mclab.event_log import EventWriter

    sg = _load_script("silence_gaps")
    writer = EventWriter(tmp_path / "events.sqlite3")
    t0 = 1_000_000_000_000
    for i in range(40):
        writer.add(_heartbeat(i + 1, t0 + i * 250_000_000))  # spans 9.75 s
    writer.add(
        {
            "schema_version": 1,
            "run_id": "r",
            "episode_id": "e",
            "body_id": "b",
            "sequence": 41,
            "monotonic_ns": t0 + 40 * 250_000_000,  # 0.25 s after last heartbeat
            "type": "request",
            "payload": {"op": "break_block", "sequence": 41, "pos": [1, 2, 3]},
        }
    )
    writer.close()

    res = sg.scan(tmp_path, min_seconds=1.5, show=lambda *_: None)
    assert res["silences"] == []


def test_silence_gaps_detects_real_gap_after_merged_heartbeats(tmp_path):
    from mclab.event_log import EventWriter

    sg = _load_script("silence_gaps")
    writer = EventWriter(tmp_path / "events.sqlite3")
    t0 = 1_000_000_000_000
    for i in range(40):
        writer.add(_heartbeat(i + 1, t0 + i * 250_000_000))  # last at t0 + 9.75 s
    writer.add(
        {
            "schema_version": 1,
            "run_id": "r",
            "episode_id": "e",
            "body_id": "b",
            "sequence": 41,
            "monotonic_ns": t0 + 9_750_000_000 + 3_000_000_000,  # 3.0 s later
            "type": "request",
            "payload": {"op": "break_block", "sequence": 41, "pos": [1, 2, 3]},
        }
    )
    writer.close()

    res = sg.scan(tmp_path, min_seconds=1.5, show=lambda *_: None)
    assert len(res["silences"]) == 1
    assert 2.9 <= res["silences"][0] <= 3.1


def test_watch_digest_uses_latest_seen_time_for_merged_rows(
    tmp_path, monkeypatch, capsys
):
    import sys

    from mclab.event_log import EventWriter

    wd = _load_script("watch_digest")
    writer = EventWriter(tmp_path / "events.sqlite3")
    t0 = 1_000_000_000_000
    seq = 0
    for i in range(801):  # 0 .. 200 s every 0.25 s
        seq += 1
        ns = t0 + i * 250_000_000
        writer.add(_heartbeat(seq, ns))
        if i % 40 == 0 and 560 <= i <= 760:  # 140s, 150s, ..., 190s
            seq += 1
            writer.add(
                {
                    "schema_version": 1,
                    "run_id": "r",
                    "episode_id": "e",
                    "body_id": "b",
                    "sequence": seq,
                    "monotonic_ns": ns,
                    "type": "server_event",
                    "payload": {
                        "type": "break_block_done",
                        "tick": i // 5,
                        "data": {"pos": [0, 64, 0]},
                    },
                }
            )
    writer.close()

    monkeypatch.setattr(
        sys, "argv", ["watch_digest.py", str(tmp_path), "--seconds", "60"]
    )
    wd.main()
    out = capsys.readouterr().out
    assert "window 60s" in out
    assert "longest gap without a successful edit: 10.0s" in out
