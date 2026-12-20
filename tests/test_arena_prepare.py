"""The arena server's world from the lab's side: the mod builds the lobby and places the
arenas in slots (``arena_build`` without a cell); the client only asks and waits.

See docs/ARENA_RUNTIME.md ("The arena server").
"""

import pytest

from mclab.arena import client as arena

SLOT = [320 - 12, 100, -12]


def _listed(name, state="built", origin=(0, 100, 0)):
    return {"name": name, "origin": list(origin), "size": [41, 15, 47], "state": state}


class FakeArenas(arena.ArenaClient):
    """The calls prepare makes, against an in-memory registry (no transport)."""

    def __init__(self, listed=()):
        self.arenas = {a["name"]: dict(a) for a in listed}
        self.calls = []
        self.outcome = "arena_built"

    def list(self):
        self.calls.append(("list",))
        return {"arenas": list(self.arenas.values())}

    def build_design(self, design, **kwargs):
        self.calls.append(("design", design, kwargs))
        self.arenas[design] = _listed(design, "building", SLOT)
        return {"name": design}

    def build(self, plan, origin=None, *, name=None, dimension=None):
        self.calls.append(("plan", name, origin))
        self.arenas[name] = _listed(name, "building", SLOT)
        return {"name": name}

    def remove(self, name, *, restore=False):
        self.calls.append(("remove", name, restore))
        del self.arenas[name]
        return {"name": name}

    def wait_for(self, name, kinds, *, timeout, on_event=None):
        self.calls.append(("wait", name))
        assert self.outcome in kinds
        on_event and on_event(
            {"type": "arena_build_progress", "data": {"name": name, "percent": 50}}
        )
        self.arenas[name]["state"] = "built"
        return {
            "type": self.outcome,
            "data": {"name": name, "reason": "chunks_not_loaded"},
        }


def _lobby(state="built"):
    return _listed(arena.LOBBY, state, (-12, 100, -12))


def test_prepare_places_a_design_in_a_slot_and_waits_for_it():
    fake, lines = FakeArenas([_lobby()]), []
    out = fake.prepare("vault", echo=lines.append)
    assert [c[0] for c in fake.calls] == ["list", "list", "design", "wait", "list"]
    assert fake.calls[2] == ("design", "vault", {})  # no cell: the mod picks the slot
    assert out == {
        "arena": "vault",
        "origin": SLOT,
        "spawn": arena.LOBBY_SPAWN,
        "built": ["vault"],
    }
    assert any("building vault" in line for line in lines)
    assert any("50%" in line for line in lines)


def test_prepare_builds_a_plan_file_arena_the_same_way(monkeypatch):
    monkeypatch.setattr(
        arena, "load_plan", lambda name: {"name": name, "size": [9, 6, 9]}
    )
    fake = FakeArenas([_lobby()])
    out = fake.prepare("custom", echo=lambda _: None)
    assert ("plan", "custom", None) in fake.calls
    assert out["built"] == ["custom"]


def test_prepare_leaves_built_arenas_alone():
    fake = FakeArenas([_lobby(), _listed("vault", origin=SLOT)])
    out = fake.prepare("vault", echo=lambda _: None)
    assert not any(c[0] in {"design", "plan", "wait", "remove"} for c in fake.calls)
    assert out["built"] == [] and out["origin"] == SLOT
    assert out["spawn"] == arena.LOBBY_SPAWN


def test_prepare_waits_for_a_build_in_progress_and_redoes_an_incomplete_one():
    fake = FakeArenas([_lobby("building"), _listed("vault", "incomplete")])
    fake.prepare("vault", echo=lambda _: None)
    waits = [c for c in fake.calls if c[0] == "wait"]
    assert waits == [("wait", arena.LOBBY), ("wait", "vault")]
    assert ("remove", "vault", False) in fake.calls
    assert any(c[0] == "design" for c in fake.calls)


def test_prepare_waits_for_an_arena_that_is_building():
    fake = FakeArenas([_lobby(), _listed("vault", "building")])
    out = fake.prepare("vault", echo=lambda _: None)
    assert [c for c in fake.calls if c[0] in {"design", "plan"}] == []
    assert ("wait", "vault") in fake.calls and out["built"] == ["vault"]


def test_prepare_refuses_an_arena_that_is_being_cleared():
    fake = FakeArenas([_lobby(), _listed("vault", "clearing")])
    with pytest.raises(arena.ArenaError) as busy:
        fake.prepare("vault", echo=lambda _: None)
    assert busy.value.reason == "arena_busy"


def test_prepare_says_why_a_build_stopped():
    fake = FakeArenas([_lobby()])
    fake.outcome = "arena_build_aborted"
    with pytest.raises(arena.ArenaError) as aborted:
        fake.prepare("vault", echo=lambda _: None)
    assert aborted.value.reason == "chunks_not_loaded"
    assert "vault" in aborted.value.detail


def test_the_lobby_cannot_be_played_in():
    with pytest.raises(arena.ArenaError) as lobby:
        FakeArenas([_lobby()]).prepare(arena.LOBBY, echo=lambda _: None)
    assert lobby.value.reason == "bad_request"


def test_the_lobby_spawn_needs_a_standing_lobby():
    assert FakeArenas([_lobby()]).lobby_spawn() == arena.LOBBY_SPAWN
    for listed in ([], [_lobby("building")]):
        with pytest.raises(arena.ArenaError) as not_ready:
            FakeArenas(listed).lobby_spawn()
        assert not_ready.value.reason == "arena_not_ready"


def test_the_bots_world_spawn_on_the_arena_server_is_the_lobby():
    # The void has nothing under the level's spawn: the bot must wait for the lobby.
    spawn = arena.lobby_world_spawn(client_factory=lambda: FakeArenas([_lobby()]))
    assert spawn == arena.LOBBY_SPAWN
    with pytest.raises(arena.ArenaError):
        arena.lobby_world_spawn(client_factory=lambda: FakeArenas())


def test_a_design_build_and_a_plan_plan_say_what_they_send():
    sent = []

    class Recorder(arena.ArenaClient):
        def __init__(self):
            pass

        def call(self, op, **fields):
            sent.append((op, fields))
            return {}

    client = Recorder()
    client.build_design("hall", params={"pillars_per_row": 2}, at=(1, 2, 3), name="h2")
    client.build_design("duel")
    client.plan("vault")
    client.plan("hall", {"pillars_per_row": 2})
    client.build({"name": "x"}, name="x")
    client.build({"name": "x"}, (4, 5, 6))
    assert sent == [
        (
            "arena_build",
            {
                "design": "hall",
                "params": {"pillars_per_row": 2},
                "name": "h2",
                "at": [1, 2, 3],
            },
        ),
        ("arena_build", {"design": "duel"}),
        ("arena_plan", {"design": "vault"}),
        ("arena_plan", {"design": "hall", "params": {"pillars_per_row": 2}}),
        ("arena_build", {"plan": {"name": "x"}, "name": "x"}),
        ("arena_build", {"plan": {"name": "x"}, "origin": [4, 5, 6]}),
    ]
