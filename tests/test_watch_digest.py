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
