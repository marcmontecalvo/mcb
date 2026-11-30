"""Opening and closing the extra bodies (mclab.multi_build_session), with fakes."""

from pathlib import Path
from types import SimpleNamespace

import pytest

from mclab import multi_build_session as mbs
from mclab.multi_build import Bot

START = (-24, 64, 56)


class Bridge:
    def __init__(self, folder=None, fail_ack=False):
        self.folder = folder
        self.scoped = False
        self.lab = True
        self.body_name = None
        self.episode_id = "ep"
        self.cancel_check = None
        self.sent: list[tuple] = []
        self.closed = False
        self.fail_ack = fail_ack

    def send(self, op, **fields):
        self.sent.append((op, fields))
        if op == "spawn":
            self.body_name = "LabX"
        return {"sequence": len(self.sent)}

    def acknowledge(self, payload, kind, timeout=20):
        if self.fail_ack and kind == "spawn_requested":
            raise RuntimeError("rejected")
        return {"type": kind}

    def close(self):
        self.closed = True


class Memory:
    def __init__(self, *a, **k):
        self.cells = "cells"
        self.archive = "archive"
        self.closed = False

    def close(self):
        self.closed = True


class Body:
    log: list = []

    def __init__(self, bridge, memory, **policies):
        self.policies = policies

    def observe(self):
        pass

    def position(self):
        return (1, 64, 1)


@pytest.fixture
def patched(monkeypatch):
    made = SimpleNamespace(bridges=[], memories=[], places=[])

    def open_bridge(folder, budget=100000):
        b = Bridge(folder)
        b.budget = budget
        made.bridges.append(b)
        return b

    class Memory_(Memory):
        def __init__(self, *a, **k):
            super().__init__()
            made.memories.append(self)

    class Places:
        def __init__(self, archive):
            self.added = []
            made.places.append(self)

        def add(self, *a, **k):
            self.added.append((a, k))

    monkeypatch.setattr(mbs, "open_bridge", open_bridge)
    monkeypatch.setattr(mbs, "_new_identity", lambda bridge, prefix: None)
    monkeypatch.setattr(mbs, "session_archive", lambda *a, **k: "archive")
    monkeypatch.setattr(mbs, "SpatialMemory", Memory_)
    monkeypatch.setattr(mbs, "PlaceGraph", Places)
    monkeypatch.setattr(mbs, "CompanionBody", Body)
    monkeypatch.setattr(mbs, "await_sampled_stream", lambda bridge, **k: {})
    monkeypatch.setattr(mbs, "standable", lambda cells, pos: True)
    return made


AWARENESS = SimpleNamespace(payload=lambda: {"preset": "sections"})


def test_a_joining_body_is_a_scoped_body_only_bridge_that_coexists(patched, tmp_path):
    bot = mbs.join_session(
        2, tmp_path / "bot-2", (-22, 64, 56), policy={"awareness": AWARENESS}
    )

    bridge = patched.bridges[0]
    assert bridge.scoped is True and bridge.lab is False
    assert bridge.budget is None
    op, fields = bridge.sent[0]
    assert op == "spawn"
    assert fields["coexist"] is True and fields["replace"] is True
    assert fields["position"] == [-21.5, 64, 56.5]
    assert fields["terrain_encoding"] == "sections-v1"
    assert (bot.k, bot.name, bot.folder) == (2, "LabX", tmp_path / "bot-2")
    assert patched.places[0].added[0][0][:2] == ("home", (-22, 64, 56))


def test_a_joining_body_gets_the_same_policies_as_bot_one(patched, tmp_path):
    movement, terrain = object(), object()
    bot = mbs.join_session(
        2,
        tmp_path,
        START,
        policy={
            "awareness": AWARENESS,
            "movement_policy": movement,
            "terrain_policy": terrain,
        },
    )
    assert bot.body.policies == {"movement_policy": movement, "terrain_policy": terrain}


def test_digging_is_the_default_terrain_policy(patched, tmp_path):
    bot = mbs.join_session(2, tmp_path, START, policy={"awareness": AWARENESS})
    assert bot.body.policies["terrain_policy"] is mbs.DIG_TERRAIN


def test_a_spawn_that_is_refused_releases_everything(patched, tmp_path, monkeypatch):
    monkeypatch.setattr(
        mbs,
        "open_bridge",
        lambda folder, budget=0: patched.bridges.append(Bridge(fail_ack=True))
        or patched.bridges[-1],
    )
    with pytest.raises(RuntimeError, match="rejected"):
        mbs.join_session(2, tmp_path, START, policy={"awareness": AWARENESS})
    assert patched.bridges[0].closed
    assert patched.memories[0].closed
    # it was asked to spawn, so it is asked to despawn
    assert [op for op, _ in patched.bridges[0].sent] == ["spawn", "despawn"]


def test_a_body_that_spawns_in_a_wall_is_despawned(patched, tmp_path, monkeypatch):
    monkeypatch.setattr(mbs, "standable", lambda cells, pos: False)
    with pytest.raises(RuntimeError, match="not a standable"):
        mbs.join_session(3, tmp_path, START, policy={"awareness": AWARENESS})
    assert patched.bridges[0].closed
    assert patched.bridges[0].sent[-1][0] == "despawn"


def fake_bot(k):
    return Bot(
        k=k,
        bridge=Bridge(),
        body=SimpleNamespace(log=[]),
        memory=Memory(),
        folder=Path(f"bot-{k}"),
        name=f"Lab{k}",
    )


def test_extras_are_spawned_beside_the_start_and_given_the_tools(tmp_path):
    first = fake_bot(1)
    joined, given = [], []

    def join(k, folder, cell):
        joined.append((k, folder, cell))
        return fake_bot(k)

    extras = mbs.spawn_extras(
        first,
        3,
        folder=tmp_path,
        start=START,
        reserved=(),
        is_standable=lambda feet: feet[1] == 64,
        tools=[{"item": "minecraft:iron_axe", "count": 1}],
        give=lambda name, stacks: given.append((name, stacks)),
        join=join,
    )

    assert first.bridge.scoped is True  # set before anyone else exists
    assert [e.k for e in extras] == [2, 3]
    assert [j[1] for j in joined] == [tmp_path / "bot-2", tmp_path / "bot-3"]
    assert [g[0] for g in given] == ["Lab2", "Lab3"]


def test_no_tools_means_no_give(tmp_path):
    given = []
    mbs.spawn_extras(
        fake_bot(1),
        2,
        folder=tmp_path,
        start=START,
        reserved=(),
        is_standable=lambda feet: True,
        tools=[],
        give=lambda *a: given.append(a),
        join=lambda k, folder, cell: fake_bot(k),
    )
    assert given == []


def test_a_failure_part_way_closes_the_bodies_already_open(tmp_path):
    opened = []

    def join(k, folder, cell):
        if k == 3:
            raise RuntimeError("spawn refused")
        bot = fake_bot(k)
        opened.append(bot)
        return bot

    with pytest.raises(RuntimeError, match="refused"):
        mbs.spawn_extras(
            fake_bot(1),
            3,
            folder=tmp_path,
            start=START,
            reserved=(),
            is_standable=lambda feet: True,
            tools=[],
            give=lambda *a: None,
            join=join,
        )
    assert opened[0].bridge.closed and opened[0].memory.closed


def test_closing_despawns_each_body_and_survives_a_failure():
    a, b = fake_bot(2), fake_bot(3)

    def boom(*a, **k):
        raise RuntimeError("already gone")

    a.bridge.acknowledge = boom
    mbs.close_extras([a, b])
    assert a.bridge.closed and a.memory.closed  # the failed despawn did not stop it
    assert b.bridge.closed and b.memory.closed
    assert b.bridge.sent[0][0] == "despawn"
