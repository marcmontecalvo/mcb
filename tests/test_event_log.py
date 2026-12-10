import gzip
import json
import shutil
import threading

import pytest

from mclab import event_log
from mclab.event_log import EventWriter


def make(sequence, type_="request", payload=None, **extra):
    return {
        "schema_version": 1,
        "run_id": "r",
        "episode_id": "e",
        "body_id": "b",
        "sequence": sequence,
        "monotonic_ns": 1000 + sequence,
        "type": type_,
        "payload": payload if payload is not None else {},
        **extra,
    }


SAMPLE = [
    make(1, "request", {"op": "plan_route", "plan_id": "plan-1"}),
    make(2, "server_event", {"type": "policy_sample", "data": {"tick": 7}}),
    make(3, "server_event", {"type": "plan_finished", "data": {"plan_id": "plan-1"}}),
    make(4, "observation", {"tick": 9, "x": 1.5, "nested": [1, {"a": None}]}),
]


def write_store(run, records):
    writer = EventWriter(run / "events.sqlite3")
    for record in records:
        writer.add(record)
    writer.close()
    return run / "events.sqlite3"


def write_jsonl(path, records):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "wt", encoding="utf-8", newline="\n") as stream:
        for record in records:
            stream.write(json.dumps(record) + "\n")


def test_round_trip_is_identical(tmp_path):
    write_store(tmp_path, SAMPLE)
    assert list(event_log.records(tmp_path)) == SAMPLE
    assert [list(r) for r in event_log.records(tmp_path)] == [list(r) for r in SAMPLE]


def test_filters(tmp_path):
    store = write_store(tmp_path, SAMPLE)
    seqs = lambda **kw: [r["sequence"] for r in event_log.records(store, **kw)]  # noqa: E731
    assert seqs(types=["server_event"]) == [2, 3]
    assert seqs(kinds=["policy_sample"]) == [2]
    assert seqs(kinds=["plan_route"]) == [1]
    assert seqs(plan_ids=["plan-1"]) == [1, 3]
    assert seqs(since_seq=2, until_seq=3) == [2, 3]
    assert seqs(limit=2, reverse=True) == [4, 3]
    assert seqs(kind_like=["plan\\_%"]) == [3] or seqs(kind_like=["plan_%"]) == [1, 3]
    with event_log.connect(store) as db:
        assert db.execute("SELECT tick FROM events ORDER BY sequence").fetchall() == [
            (None,),
            (7,),
            (None,),
            (9,),
        ]


@pytest.mark.parametrize("name", ["events.jsonl", "events.jsonl.gz"])
def test_jsonl_fallback_same_filters(tmp_path, name):
    write_jsonl(tmp_path / name, SAMPLE)
    assert event_log.locate(tmp_path) == tmp_path / name
    assert list(event_log.records(tmp_path)) == SAMPLE
    got = event_log.records(
        tmp_path / name, types=["server_event"], plan_ids=["plan-1"]
    )
    assert [r["sequence"] for r in got] == [3]
    found = event_log.records(tmp_path, kinds=["plan_route"])
    assert [r["sequence"] for r in found] == [1]
    assert [r["sequence"] for r in event_log.tail(tmp_path, 2)] == [3, 4]


def test_missing_jsonl_resolves_to_sqlite(tmp_path):
    write_store(tmp_path, SAMPLE)
    assert event_log.locate(tmp_path) == tmp_path / "events.sqlite3"
    assert list(event_log.records(tmp_path / "events.jsonl")) == SAMPLE
    assert event_log.locate(tmp_path / "nowhere") is None


def test_sqlite_wins_over_jsonl(tmp_path):
    write_store(tmp_path, SAMPLE[:1])
    write_jsonl(tmp_path / "events.jsonl", SAMPLE)
    assert event_log.locate(tmp_path) == tmp_path / "events.sqlite3"


def test_tail(tmp_path):
    store = write_store(tmp_path, SAMPLE)
    assert [r["sequence"] for r in event_log.tail(store, 2)] == [3, 4]
    assert [r["sequence"] for r in event_log.tail(store, 9, types=["request"])] == [1]


def test_max_size_skips_bulky_records(tmp_path):
    big = make(5, "server_event", {"type": "policy_sample", "pad": "x" * 5000})
    store = write_store(tmp_path, [*SAMPLE, big])
    small = event_log.records(store, max_size=1000)
    assert [r["sequence"] for r in small] == [1, 2, 3, 4]


def test_convert_and_delete(tmp_path):
    source = tmp_path / "events.jsonl.gz"
    write_jsonl(source, SAMPLE)
    target = event_log.convert(source)
    assert target == tmp_path / "events.sqlite3" and source.exists()
    assert list(event_log.records(target)) == SAMPLE
    other = tmp_path / "other"
    other.mkdir()
    write_jsonl(other / "events.jsonl", SAMPLE)
    event_log.convert(other / "events.jsonl", delete=True)
    assert not (other / "events.jsonl").exists()
    assert list(event_log.records(other)) == SAMPLE


def test_cli_stats_and_show(tmp_path, capsys):
    write_store(tmp_path, SAMPLE)
    assert event_log.main(["stats", str(tmp_path)]) == 0
    assert "policy_sample" in capsys.readouterr().out
    assert event_log.main(["show", str(tmp_path), "--kind", "plan_route"]) == 0
    assert json.loads(capsys.readouterr().out) == SAMPLE[0]


def test_concurrent_writers(tmp_path):
    writer = EventWriter(tmp_path / "events.sqlite3")

    def work(base):
        for i in range(500):
            writer.add(make(base + i))

    threads = [threading.Thread(target=work, args=(b,)) for b in (0, 10_000)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    writer.close()
    assert len(list(event_log.records(tmp_path))) == 1000


def test_crash_without_flush_loses_only_the_batch(tmp_path, monkeypatch):
    monkeypatch.setattr(event_log, "FLUSH_SECONDS", 3600)
    writer = EventWriter(tmp_path / "events.sqlite3")
    for i in range(event_log.FLUSH_ROWS + 10):
        writer.add(make(i))  # one full batch commits, ten stay pending
    copy = tmp_path / "crash"
    copy.mkdir()
    for suffix in ("", "-wal", "-shm"):
        src = tmp_path / f"events.sqlite3{suffix}"
        if src.exists():
            shutil.copy(src, copy / src.name)
    writer.close()
    survived = len(list(event_log.records(copy)))
    assert event_log.FLUSH_ROWS <= survived <= event_log.FLUSH_ROWS + 10


def test_existing_store_is_not_overwritten(tmp_path):
    write_store(tmp_path, SAMPLE)
    with pytest.raises(FileExistsError):
        EventWriter(tmp_path / "events.jsonl")  # maps to the same store


# --- repeated samples: one row per unchanged stretch (first/last/repeats) ---


def idle(sequence, tick, *, x=0.5, body_id="b", **body):
    """A policy sample of a standing bot; only clocks and timings differ per tick."""
    return make(
        sequence,
        "server_event",
        {
            "sequence": 900 + sequence,
            "tick": tick,
            "type": "policy_sample",
            "data": {
                "tick": tick,
                "resources": {"average_mspt": 0.4 + tick / 1000},
                "awareness": {"coverage": {"sample_tick": tick, "sample_ms": 0.01}},
                "body": {"position": [x, 64.0, 0.5], "time_of_day": tick, **body},
                "route_follower": {"state": "idle"},
            },
        },
        body_id=body_id,
    )


def rows(store):
    with event_log.connect(store) as db:
        return db.execute(
            "SELECT sequence, last_sequence, last_monotonic_ns, last_tick, repeats "
            "FROM events ORDER BY sequence"
        ).fetchall()


def test_an_unchanged_sample_extends_one_row_with_first_last_and_count(tmp_path):
    store = write_store(tmp_path, [idle(s, 100 + s) for s in range(1, 6)])
    assert rows(store) == [(1, 5, 1005, 105, 5)]
    (record,) = event_log.records(store)
    assert record["payload"]["tick"] == 101  # the first sample, as recorded
    assert (record["repeats"], record["last_sequence"]) == (5, 5)
    assert (record["last_monotonic_ns"], record["last_tick"]) == (1005, 105)


def test_a_change_starts_a_new_row_and_going_back_is_new_again(tmp_path):
    samples = [idle(1, 1), idle(2, 2), idle(3, 3, x=1.5), idle(4, 4), idle(5, 5)]
    store = write_store(tmp_path, samples)
    assert [(r[0], r[4]) for r in rows(store)] == [(1, 2), (3, 1), (4, 2)]


def test_other_events_in_between_do_not_break_a_stretch(tmp_path):
    heartbeat = lambda s: make(s, "request", {"op": "heartbeat", "sequence": s})  # noqa: E731
    samples = [idle(1, 1), heartbeat(2), idle(3, 2), heartbeat(4), idle(5, 3)]
    store = write_store(tmp_path, samples)
    assert [(r[0], r[1], r[4]) for r in rows(store)] == [(1, 5, 3), (2, 4, 2)]


def test_events_with_content_are_never_merged(tmp_path):
    done = lambda s: make(s, "server_event", {"type": "dig_done", "data": {"x": 1}})  # noqa: E731
    store = write_store(tmp_path, [done(1), done(2)])
    assert [r[4] for r in rows(store)] == [1, 1]
    assert [set(r) & {"repeats"} for r in event_log.records(store)] == [set(), set()]


def test_each_body_has_its_own_stretch(tmp_path):
    samples = [idle(1, 1), idle(2, 1, body_id="b2")]
    samples += [idle(3, 2), idle(4, 2, body_id="b2")]
    store = write_store(tmp_path, samples)
    assert [(r[0], r[4]) for r in rows(store)] == [(1, 2), (2, 2)]


def test_a_stretch_continues_across_commits(tmp_path):
    writer = EventWriter(tmp_path / "events.sqlite3")
    writer.add(idle(1, 1))
    writer.flush()
    writer.add(idle(2, 2))
    writer.flush()
    writer.add(idle(3, 3))
    writer.close()
    assert rows(tmp_path / "events.sqlite3") == [(1, 3, 1003, 3, 3)]


def test_since_seq_finds_a_stretch_that_reaches_it(tmp_path):
    finished = {**SAMPLE[2], "sequence": 6}
    store = write_store(tmp_path, [idle(s, s) for s in range(1, 6)] + [finished])
    store_rows = list(event_log.records(store, since_seq=4))
    assert [r["sequence"] for r in store_rows] == [1, 6]
    assert [r["sequence"] for r in event_log.records(store, since_seq=6)] == [6]


def test_stats_count_every_event_not_every_row(tmp_path):
    store = write_store(tmp_path, [idle(s, s) for s in range(1, 6)])
    ((_, kind, count, _size),) = event_log.stats(store)
    assert (kind, count) == ("policy_sample", 5)


def test_a_version_1_store_without_the_new_columns_still_reads(tmp_path):
    import sqlite3

    store = tmp_path / "events.sqlite3"
    db = sqlite3.connect(store)
    db.executescript(
        "CREATE TABLE events(sequence INTEGER PRIMARY KEY, monotonic_ns INTEGER, "
        "type TEXT, kind TEXT, tick INTEGER, plan_id TEXT, run_id TEXT, "
        "episode_id TEXT, body_id TEXT, schema_version INTEGER, size INTEGER, "
        "payload BLOB); PRAGMA user_version=1;"
    )
    db.executemany(
        "INSERT INTO events VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        [event_log._row(r)[:12] for r in SAMPLE],
    )
    db.commit()
    db.close()
    assert list(event_log.records(store)) == SAMPLE
    assert list(event_log.records(store, since_seq=3)) == SAMPLE[2:]
    assert [c for _, _, c, _ in event_log.stats(store)] == [1, 1, 1, 1]


def test_tail_orders_by_the_latest_report_of_each_row(tmp_path):
    finished = {**SAMPLE[2], "sequence": 2}
    store = write_store(tmp_path, [idle(1, 1), finished, idle(3, 2), idle(4, 3)])
    newest = event_log.tail(store, 1)
    assert [r["sequence"] for r in newest] == [1]
    assert event_log.seen_ns(newest[0]) == 1004
    assert [r["sequence"] for r in event_log.tail(store, 2)] == [2, 1]
    assert event_log.seen_ns(SAMPLE[0]) == 1001  # an unmerged record: its own time


def test_a_pause_in_reports_starts_a_new_row_so_stalls_stay_visible(tmp_path):
    late = {**idle(3, 3), "monotonic_ns": 1002 + event_log.QUIET_NS + 1}
    store = write_store(tmp_path, [idle(1, 1), idle(2, 2), late, idle(4, 4)])
    assert [(r[0], r[4]) for r in rows(store)] == [(1, 2), (3, 2)]


def test_only_heartbeat_receipts_merge(tmp_path):
    def received(sequence, op, request_sequence):
        data = {"op": op, "request_sequence": request_sequence, "queue_delay_ms": 1}
        payload = {"type": "received", "tick": sequence, "data": data}
        return make(sequence, "server_event", payload)

    samples = [received(1, "craft", 10), received(2, "craft", 11)]
    samples += [received(3, "heartbeat", 12), received(4, "heartbeat", 13)]
    store = write_store(tmp_path, samples)
    assert [(r[0], r[4]) for r in rows(store)] == [(1, 1), (2, 1), (3, 2)]
