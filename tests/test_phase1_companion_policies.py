from types import SimpleNamespace

from mclab import companion_body
from mclab.awareness import Awareness
from mclab.memory_policy import MemoryPolicy


class _Body:
    def __init__(self, inventory=None):
        self._inventory = inventory or {}
        self.precise_stance = False

    def inventory(self):
        return dict(self._inventory)

    def world(self, x, y, z):
        return None  # nothing seen: the build needs the whole template


def test_session_archive_respects_memory_mode_and_fresh_world_isolation(
    tmp_path, monkeypatch
):
    world_archive = object()
    world_calls = []
    monkeypatch.setattr(companion_body, "_level_dir", lambda: tmp_path / "level")
    monkeypatch.setattr(
        companion_body,
        "world_archive",
        lambda *args: world_calls.append(args) or world_archive,
    )
    awareness = Awareness()

    current = companion_body.session_archive(
        tmp_path / "current", awareness, "e1", memory_policy=MemoryPolicy("current")
    )
    session = companion_body.session_archive(
        tmp_path / "session", awareness, "e2", memory_policy=MemoryPolicy("session")
    )
    assert current.path == tmp_path / "current/map.sqlite3"
    assert session.path == tmp_path / "session/map.sqlite3"
    assert world_calls == []

    persistent = companion_body.session_archive(
        tmp_path / "persistent",
        awareness,
        "e3",
        memory_policy=MemoryPolicy("persistent"),
    )
    assert persistent is world_archive
    assert len(world_calls) == 1

    monkeypatch.setattr(companion_body, "_restored_world", True)
    restored = companion_body.session_archive(
        tmp_path / "restored",
        awareness,
        "e4",
        world_memory=True,
        memory_policy=MemoryPolicy("persistent"),
    )
    assert restored.path == tmp_path / "restored/map.sqlite3"
    assert len(world_calls) == 1


def test_start_session_passes_resolved_memory_policy_to_spatial_memory(
    tmp_path, monkeypatch
):
    policy = MemoryPolicy(
        "session",
        use_historical_geometry=False,
        active_map_budget_mb=16,
        persistence_queue_budget_mb=8,
    )
    observed = {}

    class Memory:
        def __init__(self, archive, session, *, policy):
            observed.update(archive=archive, session=session, policy=policy)
            self.archive = object()
            self.cells = {}
            self.policy = policy

        def close(self):
            pass

    class Body:
        def __init__(self, *args, **kwargs):
            pass

        def observe(self):
            pass

        def position(self):
            return (1, 2, 3)

    bridge = SimpleNamespace(
        episode_id="episode-1",
        http=lambda _: {
            "state": "running",
            "awareness": {"coverage": {"sample_tick": 1}},
        },
        send=lambda *args, **kwargs: "request-1",
        acknowledge=lambda *args, **kwargs: None,
    )
    monkeypatch.setattr(companion_body, "new_identity", lambda *args: None)
    monkeypatch.setattr(companion_body, "session_archive", lambda *args: "archive")
    monkeypatch.setattr(companion_body, "SpatialMemory", Memory)
    monkeypatch.setattr(
        companion_body,
        "PlaceGraph",
        lambda archive: SimpleNamespace(
            named=lambda _: object(), add=lambda *a, **k: None
        ),
    )
    monkeypatch.setattr(companion_body, "CompanionBody", Body)
    monkeypatch.setattr(companion_body, "standable", lambda *args: True)

    _, memory = companion_body.start_session(
        bridge,
        tmp_path,
        (1, 2, 3),
        awareness=Awareness(),
        memory_policy=policy,
    )
    assert memory.policy is policy
    assert observed["policy"] is policy
    assert observed["session"] == "episode-1"
