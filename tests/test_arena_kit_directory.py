"""The lobby's kit directory: the arena mod's kits behind a short cache."""

from __future__ import annotations

import pytest

from mclab import arena_kit_directory as akd
from mclab.arena.client import ArenaError
from mclab.arena_kit_directory import KitDirectory, KitDirectoryError


class Clock:
    def __init__(self):
        self.now = 100.0

    def __call__(self):
        return self.now


def make(kit_client, clock=None, ttl=2.0):
    asked = []

    def factory():
        asked.append(1)
        return kit_client

    return KitDirectory(factory, ttl=ttl, clock=clock or Clock()), asked


def test_the_list_is_asked_once_within_the_cache_window(kit_client):
    clock = Clock()
    directory, asked = make(kit_client, clock)
    first = directory.list_kits()
    assert {k["id"] for k in first} >= {"fighter", "archer", "tank", "skirmisher"}
    first[0]["name"] = "mutated"  # a caller cannot corrupt the cache
    clock.now += 1.9
    assert directory.list_kits()[0]["name"] != "mutated"
    assert len(asked) == 1
    clock.now += 0.2
    directory.list_kits()
    assert len(asked) == 2


def test_with_compiled_kits_are_never_cached(kit_client):
    directory, asked = make(kit_client)
    directory.list_kits(include_compiled=True)
    directory.list_kits(include_compiled=True)
    assert len(asked) == 2


def test_has_kit_ignores_case_and_space(kit_client):
    directory, _ = make(kit_client)
    assert directory.has_kit(" Archer ")
    assert not directory.has_kit("healer")
    assert not directory.has_kit("")


def test_the_default_ttl_comes_from_the_module(kit_client, monkeypatch):
    monkeypatch.setattr(akd, "CACHE_SECONDS", 7.0)
    assert KitDirectory(lambda: kit_client)._ttl == 7.0
    assert KitDirectory(lambda: kit_client, ttl=0.5)._ttl == 0.5


def test_clone_and_tweak_asks_the_mod_to_duplicate_with_the_tweak(kit_client):
    directory, _ = make(kit_client)
    directory.list_kits()
    made = directory.clone_and_tweak(
        "fighter",
        "Boosted",
        new_id="boosted",
        description="More food",
        add_items=[{"item": "minecraft:cooked_beef", "count": 4}],
        remove_items=[],
        enchant_tweaks=None,
    )
    assert made["id"] == "boosted" and made["description"] == "More food"
    assert kit_client.duplicates[-1]["tweak"] == {
        "add_items": [{"item": "minecraft:cooked_beef", "count": 4}]
    }
    assert directory.has_kit("boosted")  # the cache was dropped


def test_clone_without_edits_sends_no_tweak(kit_client):
    directory, _ = make(kit_client)
    directory.clone_and_tweak("fighter", "Plain")
    assert kit_client.duplicates[-1]["tweak"] is None


def test_the_mods_refusal_comes_back_with_its_code_and_issues(kit_client):
    directory, _ = make(kit_client)
    with pytest.raises(KitDirectoryError) as refused:
        directory.clone_and_tweak(
            "fighter", "Cheat", enchant_tweaks={"minecraft:sword": {"sharp": 100}}
        )
    assert refused.value.code == "invalid_kit"
    assert refused.value.issues and "level" in str(refused.value)


@pytest.mark.parametrize("reason", ["server_not_running", "unreachable", "timeout"])
def test_a_server_that_does_not_answer_is_arena_unavailable(kit_client, reason):
    class Down:
        def list_kits(self, **_):
            raise ArenaError(reason, "no bridge")

    directory = KitDirectory(lambda: Down())
    with pytest.raises(KitDirectoryError) as down:
        directory.list_kits()
    assert down.value.code == "arena_unavailable"
    assert "not answering" in str(down.value)


def test_the_default_client_is_the_arena_instances(monkeypatch):
    from mclab import play_runs

    sentinel = object()
    monkeypatch.undo()  # drop the autouse fake: this asks for the real default
    monkeypatch.setattr(play_runs, "_arena_client", lambda: sentinel)
    assert akd.default_client() is sentinel
