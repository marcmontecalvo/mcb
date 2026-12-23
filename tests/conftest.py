import os

import pytest

# A lab variable left over in the shell (build-mod.ps1 once left
# MCLAB_SHARED_RUNTIME) aims tests, and the subprocesses they start, at the real
# instances and their server jars. mclab reads some of them at import, so this
# runs before the first mclab import.
for _name in [name for name in os.environ if name.startswith("MCLAB_")]:
    del os.environ[_name]

from mclab import recorder  # noqa: E402


@pytest.fixture(autouse=True)
def isolated_environment():
    """Put os.environ back after every test. A script's main() run in-process
    (arena-hunt and combat-trial pin MCLAB_INSTANCE=play, mcplay sets it) is right
    for a CLI but used to leak into later tests and the subprocesses they start."""
    saved = dict(os.environ)
    yield
    if os.environ != saved:
        os.environ.clear()
        os.environ.update(saved)


@pytest.fixture(autouse=True)
def isolated_arena_lock(tmp_path, monkeypatch):
    """Unit transports must never share a lock with a real running experiment."""
    monkeypatch.setattr(recorder, "ROOT", tmp_path)


@pytest.fixture(autouse=True)
def isolated_launch_records(tmp_path, monkeypatch):
    """A launch record written by a test must not land in the real results/
    (they were ~2/3 of results/launches, all recorded as failed launches)."""
    from mclab import run_launch

    monkeypatch.setattr(run_launch, "LAUNCHES", tmp_path / "results/launches")


@pytest.fixture(autouse=True)
def isolated_supervisor_log(tmp_path, monkeypatch):
    """Starting the supervisor in a test must never append to the checkout's
    runtime/supervisor.log (the folder does not exist in a fresh worktree)."""
    from mclab import server

    monkeypatch.setattr(server, "SUPERVISOR_LOG", tmp_path / "supervisor.log")


@pytest.fixture(autouse=True)
def no_real_orphan_kills(monkeypatch):
    """A unit test that reaches server start or stop must never kill a real lab JVM."""
    from mclab import server

    monkeypatch.setattr(server, "orphans", lambda: [])


@pytest.fixture(autouse=True)
def isolated_arena_roster(tmp_path, monkeypatch):
    """A match a test starts must never write the real saved player names, nor
    read or rename the arena server's real bots."""
    from mclab import arena_roster, play_runs

    monkeypatch.setattr(
        arena_roster, "ROSTER_FILE", tmp_path / "runtime/arena-roster.json"
    )
    monkeypatch.setattr(
        play_runs, "bots_runtime", lambda root=None: tmp_path / "runtime/arena-bots"
    )


class FakeKitClient:
    """The arena mod's kit library as the lobby sees it (``arena_kits`` list and
    duplicate): the ten built-in classes, plus whatever a test duplicates."""

    BUILTIN = {
        "fighter": [
            {"item": "minecraft:iron_sword", "count": 1},
            {"item": "minecraft:cooked_beef", "count": 16},
        ],
        "archer": [
            {"item": "minecraft:bow", "count": 1},
            {"item": "minecraft:arrow", "count": 64},
        ],
        "tank": [{"item": "minecraft:shield", "count": 1}],
        "skirmisher": [{"item": "minecraft:stone_sword", "count": 1}],
        "aeronaut": [{"item": "minecraft:elytra", "count": 1}],
        "breacher": [{"item": "minecraft:mace", "count": 1}],
        "diver": [{"item": "minecraft:trident", "count": 1}],
        "blinker": [{"item": "minecraft:ender_pearl", "count": 16}],
        "lancer": [{"item": "minecraft:iron_spear", "count": 1}],
        "paladin": [{"item": "minecraft:shield", "count": 1}],
    }

    def __init__(self):
        self.kits = [
            {
                "id": kid,
                "name": kid.title(),
                "description": f"The {kid.title()} class.",
                "builtin": True,
                "items": [dict(entry) for entry in items],
            }
            for kid, items in self.BUILTIN.items()
        ]
        self.duplicates: list[dict] = []
        self.down = False

    def _check_up(self):
        from mclab.arena.client import ArenaError

        if self.down:
            raise ArenaError("server_not_running", "no arena server")

    def _find(self, kit_id):
        from mclab.arena.client import ArenaError

        kit = next((k for k in self.kits if k["id"] == kit_id), None)
        if kit is None:
            raise ArenaError("not_found", f"no kit {kit_id!r}")
        return kit

    def _refuse(self, issues):
        from mclab.arena.client import ArenaError

        if issues:
            raise ArenaError("invalid_kit", issues[0], issues=issues)

    @staticmethod
    def _issues(items):
        issues = []
        for entry in items:
            if entry["item"] == "minecraft:enchanted_golden_apple":
                issues.append(f"{entry['item']} is not in the catalog")
            for enchant, level in (entry.get("enchantments") or {}).items():
                if level > 5:
                    issues.append(
                        f"{entry['item']}: {enchant} level {level} is above legal"
                    )
        return issues

    def _store(self, kit, kit_id=None):
        self._refuse(self._issues(kit.get("items") or []))
        slug = kit_id or str(kit.get("id") or kit["name"]).strip().lower()
        slug = slug.replace(" ", "-")
        made = {
            "id": slug,
            "name": kit["name"],
            "description": kit.get("description", ""),
            "builtin": False,
            "items": list(kit.get("items") or []),
        }
        return made

    def list_kits(self, *, catalog=False, include_compiled=False):
        self._check_up()
        out = {"kits": [dict(k) for k in self.kits]}
        if catalog:
            out["catalog"] = {"enchantments": {}}
        return out

    def get_kit(self, kit_id, *, include_compiled=True):
        self._check_up()
        return {"kit": dict(self._find(kit_id))}

    def kit_catalog(self):
        self._check_up()
        return {"catalog": {"enchantments": {}}}

    def check_kit(self, kit):
        self._check_up()
        self._refuse(self._issues(kit.get("items") or []))
        return {
            "valid": True,
            "kit": kit,
            "power": {"score": len(kit.get("items") or [])},
            "compiled": {"give": list(kit.get("items") or [])},
        }

    def create_kit(self, kit):
        from mclab.arena.client import ArenaError

        self._check_up()
        made = self._store(kit)
        if any(k["id"] == made["id"] for k in self.kits):
            raise ArenaError("duplicate_id", f"a kit {made['id']!r} already exists")
        self.kits.append(made)
        return {"kit": dict(made)}

    def update_kit(self, kit_id, kit):
        from mclab.arena.client import ArenaError

        self._check_up()
        current = self._find(kit_id)
        if current["builtin"]:
            raise ArenaError("readonly_builtin", f"{kit_id} is built in")
        made = self._store(kit, kit_id)
        self.kits[self.kits.index(current)] = made
        return {"kit": dict(made)}

    def delete_kit(self, kit_id):
        from mclab.arena.client import ArenaError

        self._check_up()
        current = self._find(kit_id)
        if current["builtin"]:
            raise ArenaError("readonly_builtin", f"{kit_id} is built in")
        self.kits.remove(current)
        return {"deleted": kit_id}

    def duplicate_kit(self, kit_id, *, name, new_id=None, description=None, tweak=None):
        from mclab.arena.client import ArenaError

        self._check_up()
        source = self._find(kit_id)
        for item, enchants in ((tweak or {}).get("enchant_tweaks") or {}).items():
            for enchant, level in enchants.items():
                if level and level > 5:
                    self._refuse(
                        [f"{item}: {enchant} level {level} is above the legal level"]
                    )
        slug = (new_id or name).strip().lower().replace(" ", "-")
        if any(k["id"] == slug for k in self.kits):
            raise ArenaError("duplicate_id", f"a kit {slug!r} already exists")
        made = {
            "id": slug,
            "name": name,
            "description": description or source["description"],
            "builtin": False,
            "items": list(source["items"]),
        }
        self.kits.append(made)
        self.duplicates.append({"source": kit_id, "tweak": tweak, "kit": made})
        return {"kit": dict(made)}


@pytest.fixture
def kit_client():
    """The kit library the lobby tests share (see ``arena_kit_client``)."""
    return FakeKitClient()


@pytest.fixture(autouse=True)
def arena_kit_client(kit_client, monkeypatch):
    """A lobby asks the arena mod which kits exist; tests ask this fake, uncached,
    and never reach a real arena server."""
    from mclab import arena_kit_api

    monkeypatch.setattr(arena_kit_api, "default_client", lambda: kit_client)
    return kit_client
