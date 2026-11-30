import json
import subprocess
import sys
import threading
from dataclasses import replace

import pytest

from mclab.awareness import Awareness
from mclab.memory_policy import MemoryPolicy
from mclab.spatial_memory import MapArchive, MapIdentity, SpatialMemory


def identity():
    return MapIdentity("save-uuid", "reset-1", "minecraft:overworld", Awareness())


def observation(*positions, tick=20, block="minecraft:stone"):
    return {
        "sensor_profile": "local-visibility-v1",
        "tick": tick,
        "visible_blocks": [{"position": list(p), "block": block} for p in positions],
    }


def test_live_observed_tick_uses_capture_and_falls_back_to_observation(tmp_path):
    memory = SpatialMemory(MapArchive(tmp_path / "map.db", identity()), "session")
    try:
        obs = observation((0, 0, 0), (1, 0, 0), tick=110)
        obs["visible_blocks"][0]["observed_tick"] = 102
        memory.ingest(obs)
        assert memory.live_observed_tick((0, 0, 0)) == 102
        assert memory.live_observed_tick((1, 0, 0)) == 110
        assert memory.live_observed_tick((2, 0, 0)) is None
        pid = memory.grid.provenance_id(120, "previous-session", 0)
        air = memory.grid.state_id({"block": "minecraft:air"})
        memory.grid.put((2, 0, 0), air, pid)
        assert memory.live_observed_tick((2, 0, 0)) is None
    finally:
        memory.close()


def test_a_payload_with_a_malformed_position_is_refused_whole(tmp_path):
    memory = SpatialMemory(MapArchive(tmp_path / "map.db", identity()), "session")
    try:
        for bad in ([True, 0, 0], [0, 0], (0, 0, 0), None):
            obs = observation((1, 0, 0))
            obs["visible_blocks"].append({"position": bad, "block": "minecraft:stone"})
            with pytest.raises(ValueError, match="Invalid observed cell position"):
                memory.ingest(obs)
        assert len(memory.cells) == 0
    finally:
        memory.close()


def test_evicted_cells_survive_restart_and_air_replaces_solid(tmp_path):
    archive = MapArchive(tmp_path / "map.db", identity())
    first = SpatialMemory(
        archive, "process-1", policy=MemoryPolicy(active_map_budget_mb=0.001)
    )
    try:
        start = observation((0, 0, 0), (1, 0, 0))
        start["body"] = {"position": [0.5, 1, 0.5]}
        first.ingest(start)
        assert len(first.cells) == 2  # Inside the view: kept although over budget.
        moved = observation((2, 0, 64), tick=21)
        moved["body"] = {"position": [2.5, 1, 64.5]}
        first.ingest(moved)
        assert len(first.cells) == 1
        assert (0, 0, 0) not in first.cells
    finally:
        first.close()
    second = SpatialMemory(MapArchive(archive.path, identity()), "process-2")
    try:
        second.recall((0, 0, 0), 5, 5)
        assert len(second.cells) == 2
        assert second.fresh(20) == {}  # Tick restart cannot freshen historical data.
        second.ingest(observation((0, 0, 0), tick=21, block="minecraft:air"))
        assert second.fresh(21)[(0, 0, 0)]["block"] == "minecraft:air"
        second.flush()
        assert archive.recall((0, 0, 0), 0, 0, limit=1)[0]["block"] == "minecraft:air"
    finally:
        second.close()


@pytest.mark.parametrize(
    "field,value",
    [
        ("world", "other-save"),
        ("generation", "reset-2"),
        ("dimension", "minecraft:the_nether"),
        ("awareness", Awareness.resolve("chunk")),
        ("awareness", Awareness.resolve("visible", horizontal_radius_blocks=4)),
    ],
)
def test_partitions_do_not_leak(tmp_path, field, value):
    archive = MapArchive(tmp_path / "map.db", identity())
    archive.write(observation((1, 2, 3))["visible_blocks"])
    restricted = MapArchive(archive.path, replace(identity(), **{field: value}))
    assert restricted.recall((1, 2, 3), 10, 10, limit=100) == []


def test_rejects_mismatched_observation_and_owns_nested_data(tmp_path):
    memory = SpatialMemory(MapArchive(tmp_path / "map.db", identity()), "session")
    try:
        with pytest.raises(ValueError, match="partition"):
            memory.ingest({"sensor_profile": "awareness-v1"})
        obs = observation((0, 0, 0))
        obs["visible_blocks"][0].update(
            collision_boxes=[[0, 0, 0, 1, 1, 1]],
            properties={"axis": "x"},
            extra={"nested": [1]},
        )
        memory.ingest(obs)
        obs["visible_blocks"][0]["position"][0] = 999
        obs["visible_blocks"][0]["collision_boxes"][0][3] = 0.5
        obs["visible_blocks"][0]["properties"]["axis"] = "z"
        obs["visible_blocks"][0]["extra"]["nested"][0] = 2
        assert memory.cells.record((0, 0, 0))["position"] == [0, 0, 0]
        assert memory.cells[(0, 0, 0)]["collision_boxes"][0][3] == 1
        assert memory.cells[(0, 0, 0)]["properties"]["axis"] == "x"
        assert memory.cells[(0, 0, 0)]["extra"]["nested"] == [1]
        _, snapshot = memory.snapshot()
        snapshot[0]["position"][0] = 100
        assert memory.cells.record((0, 0, 0))["position"] == [0, 0, 0]
    finally:
        memory.close()


def test_overflow_is_explicit_and_persists_untrusted_coverage(tmp_path):
    archive = MapArchive(tmp_path / "map.db", identity())
    entered, release = threading.Event(), threading.Event()
    write = archive.write_deltas

    def blocked_write(cells):
        entered.set()
        assert release.wait(5)
        write(cells)

    archive.write_deltas = blocked_write
    memory = SpatialMemory(archive, "session", queue_limit=1)
    try:
        memory.ingest(observation((0, 0, 0)))
        assert entered.wait(5)
        memory.ingest(observation((16, 0, 0)))
        # Further samples of a pending section coalesce instead of queueing.
        for tick in range(21, 40):
            memory.ingest(observation((17, 0, 0), tick=tick))
        assert memory.status()["persistence_queue"] == 1
        with pytest.raises(RuntimeError, match="queue full"):
            memory.ingest(observation((32, 0, 0)))
        with pytest.raises(RuntimeError, match="gap"):
            memory.snapshot()
    finally:
        release.set()
        with pytest.raises(RuntimeError, match="gap"):
            memory.close()
    with pytest.raises(RuntimeError, match="gap"):
        MapArchive(archive.path, identity()).recall((0, 0, 0), 5, 5, limit=100)


def test_missing_cells_remain_unknown_and_recall_is_bounded(tmp_path):
    archive = MapArchive(tmp_path / "map.db", identity())
    archive.write(observation(*[(x, 0, 0) for x in range(100)])["visible_blocks"])
    rows = archive.recall((0, 0, 0), 100, 0, limit=3)
    assert [r["position"] for r in rows] == [[0, 0, 0], [1, 0, 0], [2, 0, 0]]
    assert archive.recall((0, 1, 0), 100, 0, limit=100) == []


def test_writer_failure_is_reported_and_archived_as_gap(tmp_path):
    archive = MapArchive(tmp_path / "map.db", identity())

    def failed_write(_):
        raise OSError("disk unavailable")

    archive.write_deltas = failed_write
    memory = SpatialMemory(archive, "session")
    memory.ingest(observation((1, 2, 3)))
    with pytest.raises(RuntimeError, match="persistence failed"):
        memory.close()
    assert memory.closed
    with pytest.raises(RuntimeError, match="gap"):
        MapArchive(archive.path, identity()).recall((0, 0, 0), 10, 10, limit=10)


def test_duplicate_native_samples_are_not_requeued(tmp_path):
    selected = Awareness.resolve("visible")
    archive = MapArchive(tmp_path / "map.db", replace(identity(), awareness=selected))
    memory = SpatialMemory(archive, "session")
    try:
        obs = observation((0, 0, 0))
        obs.update(
            sensor_profile=selected.sensor_profile,
            awareness={
                "config": selected.payload(),
                "revision": "r1",
                "coverage": {"sample_tick": 20},
            },
        )
        memory.ingest(obs)
        revision = memory.revision
        obs["tick"] += 1
        memory.ingest(obs)
        assert memory.revision == revision
    finally:
        memory.close()


def test_archive_recall_from_independent_python_process(tmp_path):
    archive = MapArchive(tmp_path / "map.db", identity())
    memory = SpatialMemory(archive, "writer-process")
    memory.ingest(observation((7, 8, 9)))
    memory.close()
    code = """
import json, sys
from mclab.awareness import Awareness
from mclab.memory_policy import MemoryPolicy
from mclab.spatial_memory import MapArchive, MapIdentity, SpatialMemory
identity = MapIdentity('save-uuid', 'reset-1', 'minecraft:overworld', Awareness())
memory = SpatialMemory(MapArchive(sys.argv[1], identity), 'reader-process')
try:
    memory.recall((7, 8, 9), 0, 0)
    print(json.dumps({'cells': memory.snapshot()[1], 'fresh': len(memory.fresh(20))}))
finally:
    memory.close()
"""
    result = subprocess.run(
        [sys.executable, "-c", code, str(archive.path)],
        capture_output=True,
        text=True,
        check=True,
        timeout=15,
    )
    recalled = json.loads(result.stdout)
    assert recalled["cells"][0]["position"] == [7, 8, 9]
    assert recalled["fresh"] == 0


def test_planning_view_keeps_its_revision_when_live_cells_change(tmp_path):
    memory = SpatialMemory(MapArchive(tmp_path / "map.db", identity()), "session")
    try:
        memory.ingest(observation((0, 0, 0), tick=1))
        revision, view = memory.planning_snapshot()
        memory.ingest(observation((0, 0, 0), tick=2, block="minecraft:air"))
        assert view[(0, 0, 0)]["block"] == "minecraft:stone"
        assert memory.cells[(0, 0, 0)]["block"] == "minecraft:air"
        assert memory.revision > revision
    finally:
        memory.close()


def test_opening_the_archive_again_does_not_rebuild_or_sync_the_log(tmp_path):
    # Run 20261112T043759535110Z stood 1.75 s at spawn in ten archive opens: with no
    # connection left open each close checkpointed and deleted the write-ahead log,
    # and every commit synced the disk (610 ms per write on the results drive, 6 ms
    # with the log kept and synchronous=NORMAL).
    archive = MapArchive(tmp_path / "map.db", identity())
    log = tmp_path / "map.db-wal"
    with archive.connect(writing=True) as db:
        assert db.execute("PRAGMA synchronous").fetchone()[0] == 1
    assert log.exists()
    archive.close()
    assert not log.exists()
    with archive.connect() as db:  # still usable, only slower
        assert db.execute("SELECT count(*) FROM sections").fetchone()[0] == 0


def test_place_writes_and_reads_do_not_wait_on_a_long_terrain_flush(tmp_path):
    # Run 20261112T033833606944Z: one terrain flush held the write lock ~4 s and
    # the place graph waited on it at spawn; mid-run that is a standstill.
    import time

    from mclab import spatial_archive
    from mclab.place_graph import Place, PlaceGraph

    archive = MapArchive(tmp_path / "map.db", identity())
    graph = PlaceGraph(archive)
    started = threading.Event()

    def slow_merge(old, rows):
        started.set()
        time.sleep(0.01)
        return merge(old, rows)

    merge = spatial_archive.merge_rows
    deltas = [((x, 0, 0), [(0, {"block": "minecraft:stone"}, {})]) for x in range(150)]
    spatial_archive.merge_rows = slow_merge
    try:
        flush = threading.Thread(target=archive.write_deltas, args=(deltas,))
        flush.start()
        assert started.wait(5)
        t0 = time.monotonic()
        graph.put_place(Place("p", "chest", (1, 2, 3), "test", 1, kind="chest"))
        assert graph.named("chest")
        assert time.monotonic() - t0 < 0.3  # the flush alone is >= 1.5 s
        flush.join()
    finally:
        spatial_archive.merge_rows = merge


def test_a_terrain_flush_does_not_give_way_to_readers(tmp_path):
    # r5 run 20261112T041306068037Z: the writer paused 0.2 s per slice whenever a
    # recall had a connection open, and end_session waited 16.5 s for the drain.
    import time

    from mclab import spatial_archive

    archive = MapArchive(tmp_path / "map.db", identity())

    def slow_merge(old, rows):
        time.sleep(0.03)  # past one write slice: every section commits
        return merge(old, rows)

    merge = spatial_archive.merge_rows
    deltas = [((x, 0, 0), [(0, {"block": "minecraft:stone"}, {})]) for x in range(20)]
    spatial_archive.merge_rows = slow_merge
    try:
        with archive.connect():  # a reader, open for the whole flush
            t0 = time.monotonic()
            archive.write_deltas(deltas)
            assert time.monotonic() - t0 < 2  # 20 yields of 0.2 s would add 4 s
    finally:
        spatial_archive.merge_rows = merge
