"""The dashboard's kit routes as proxies of the arena mod's ``arena_kits`` op."""

from __future__ import annotations

import pytest

from mclab import arena_kit_api as api
from mclab.arena.client import ArenaError


def factory(client):
    return lambda: client


def test_list_and_catalog_pass_the_mods_answer_through(kit_client):
    status, body = api.list_kits(factory(kit_client))
    assert status == 200
    assert {k["id"] for k in body["kits"]} >= {"fighter", "archer"}
    assert "enchantments" in body["catalog"]
    assert api.catalog(factory(kit_client))[1] == {"enchantments": {}}


def test_get_create_update_delete_round_trip(kit_client):
    spec = {"name": "Duelist", "items": [{"item": "minecraft:iron_sword", "count": 1}]}
    status, made = api.create_kit(spec, factory(kit_client))
    assert status == 200 and made["id"] == "duelist"
    assert api.get_kit("duelist", factory(kit_client))[1]["name"] == "Duelist"
    status, updated = api.update_kit(
        "duelist", {**spec, "name": "Duelist Plus"}, factory(kit_client)
    )
    assert status == 200 and updated["name"] == "Duelist Plus"
    assert api.delete_kit("duelist", factory(kit_client)) == (
        200,
        {"deleted": "duelist"},
    )


def test_check_kit_answers_with_the_power_score(kit_client):
    status, body = api.check_kit(
        {"name": "Duelist", "items": [{"item": "minecraft:iron_sword", "count": 1}]},
        factory(kit_client),
    )
    assert status == 200 and body["valid"] and body["power"]["score"] == 1


def test_duplicate_maps_the_request_onto_the_op(kit_client):
    status, body = api.duplicate_kit(
        "fighter",
        {
            "name": "Copy",
            "id": "copy-1",
            "description": "mine",
            "tweak": {"remove_items": ["minecraft:iron_sword"]},
        },
        factory(kit_client),
    )
    assert status == 200 and body["id"] == "copy-1"
    assert kit_client.duplicates[-1]["tweak"] == {
        "remove_items": ["minecraft:iron_sword"]
    }


@pytest.mark.parametrize(
    ("reason", "status"),
    [
        ("readonly_builtin", 403),
        ("not_found", 404),
        ("duplicate_id", 409),
        ("invalid_kit", 400),
        ("anything_else", 400),
    ],
)
def test_the_mods_reasons_become_statuses(reason, status):
    class Refuses:
        def kit_catalog(self):
            raise ArenaError(reason, "because")

    got, body = api.catalog(factory(Refuses()))
    assert got == status
    assert body == {"error": "because", "code": reason}


def test_issues_come_back_as_errors():
    class Refuses:
        def check_kit(self, kit):
            raise ArenaError("invalid_kit", "bad kit", issues=["a", "b"])

    status, body = api.check_kit({}, factory(Refuses()))
    assert status == 400 and body["errors"] == ["a", "b"]
    assert body["code"] == "invalid_kit"


@pytest.mark.parametrize(
    "reason", ["server_not_running", "unreachable", "timeout", "http_502"]
)
def test_a_down_server_is_a_503(reason):
    class Down:
        def kit_catalog(self):
            raise ArenaError(reason, "gone")

    status, body = api.catalog(factory(Down()))
    assert status == 503 and body["code"] == "arena_unavailable"


def test_the_default_client_is_the_arena_instances(monkeypatch):
    from mclab import play_runs

    sentinel = object()
    monkeypatch.undo()  # drop the autouse fake: this asks for the real default
    monkeypatch.setattr(play_runs, "_arena_client", lambda: sentinel)
    assert api.default_client() is sentinel


def test_the_default_client_is_resolved_when_called(kit_client, monkeypatch):
    monkeypatch.setattr(api, "default_client", lambda: kit_client)
    assert api.list_kits()[0] == 200


@pytest.fixture
def kits_dir(tmp_path, monkeypatch):
    path = tmp_path / "arena-kits.json"
    path.write_text('{"kits": {"healer": {"name": "Healer"}}, "schema": 1}')
    monkeypatch.setattr(api, "kits_file", lambda: path)
    return tmp_path


def _backups(kits_dir):
    return sorted((kits_dir / "backups" / "arena-kits").glob("arena-kits-*.json"))


@pytest.mark.parametrize(
    "call",
    [
        lambda c: api.create_kit({"name": "A", "items": []}, factory(c)),
        lambda c: api.update_kit("fighter", {"name": "A", "items": []}, factory(c)),
        lambda c: api.delete_kit("fighter", factory(c)),
        lambda c: api.duplicate_kit("fighter", {"name": "A"}, factory(c)),
    ],
)
def test_every_kit_write_keeps_a_dated_backup(kits_dir, kit_client, call):
    call(kit_client)
    (backup,) = _backups(kits_dir)
    assert "Healer" in backup.read_text()


def test_reads_make_no_backup(kits_dir, kit_client):
    api.list_kits(factory(kit_client))
    api.get_kit("fighter", factory(kit_client))
    assert _backups(kits_dir) == []


def test_identical_content_is_not_backed_up_twice(kits_dir, kit_client):
    api.delete_kit("fighter", factory(kit_client))
    api.delete_kit("fighter", factory(kit_client))
    assert len(_backups(kits_dir)) == 1


def test_old_backups_are_pruned_to_the_newest(kits_dir, kit_client, monkeypatch):
    monkeypatch.setattr(api, "BACKUPS_KEPT", 3)
    path = api.kits_file()
    for n in range(6):
        path.write_text(f'{{"kits": {{}}, "n": {n}}}')
        api.delete_kit("fighter", factory(kit_client))
    assert len(_backups(kits_dir)) == 3


def test_a_missing_kits_file_is_no_error(tmp_path, monkeypatch, kit_client):
    monkeypatch.setattr(api, "kits_file", lambda: tmp_path / "none.json")
    assert api.delete_kit("fighter", factory(kit_client))[0] in (200, 403, 404)
