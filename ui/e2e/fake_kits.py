"""An in-memory stand-in for the arena mod's kit library, for the UI contract fixture.

The real library lives in the arena mod (``arena_kits`` op); the fixture runs no
Minecraft, so this answers the same calls (``list_kits``, ``duplicate_kit``, ...) with
the JSON shapes the kit builder reads (``ui/src/kits.ts``).
"""

from __future__ import annotations

from mclab.arena.client import ArenaError

_ITEMS = [
    ("minecraft:iron_sword", "Iron Sword", "sword", "melee", "mainhand", 1, 4),
    ("minecraft:bow", "Bow", "bow", "ranged", "mainhand", 1, 3),
    ("minecraft:arrow", "Arrow", "arrow", "ammo", "inventory", 64, 0),
    ("minecraft:shield", "Shield", "shield", "offhand", "offhand", 1, 2),
    ("minecraft:cooked_beef", "Cooked Beef", "food", "food", "inventory", 64, 0),
]
_BUILTIN = {
    "fighter": ("Fighter", ["minecraft:iron_sword", "minecraft:cooked_beef"]),
    "archer": ("Archer", ["minecraft:bow", "minecraft:arrow"]),
    "tank": ("Tank", ["minecraft:iron_sword", "minecraft:shield"]),
    "skirmisher": ("Skirmisher", ["minecraft:iron_sword"]),
}
_TIERS = [
    ("Starter", 20),
    ("Balanced", 50),
    ("Heavy", 100),
    ("Champion", None),
]


def _catalog() -> dict:
    return {
        "schema": 1,
        "kit_modes": [
            "uniform",
            "team_kits",
            "class_picker",
            "everyone_random",
            "player_choice",
        ],
        "random_sentinel": "random",
        "caps": {
            "max_give": 36,
            "max_enchantments_per_item": 5,
            "max_weapons": 3,
            "max_arrows": 128,
            "max_food": 64,
            "max_golden_apples": 8,
            "max_potions": 8,
            "max_name_len": 40,
            "max_description_len": 200,
        },
        "items": [
            {
                "id": item,
                "label": label,
                "category": category,
                "group": group,
                "slot": slot,
                "max_stack": stack,
                "damageable": group in ("melee", "ranged", "offhand"),
                "requires_potion": False,
                "power_points": points,
            }
            for item, label, category, group, slot, stack, points in _ITEMS
        ],
        "potions": [],
        "enchantments": [],
        "tiers": [{"name": name, "max_score": cap} for name, cap in _TIERS],
    }


def _power(items: list[dict]) -> dict:
    points = {item: pts for item, _l, _c, _g, _s, _m, pts in _ITEMS}
    score = sum(points.get(entry["item"], 0) for entry in items)
    tier = next(name for name, cap in _TIERS if cap is None or score <= cap)
    return {
        "score": score,
        "tier": tier,
        "breakdown": {
            "melee": score,
            "ranged": 0,
            "armor": 0,
            "offhand": 0,
            "enchantments": 0,
            "consumables": 0,
        },
        "bot_notes": [],
    }


def _record(kit_id: str, name: str, description: str, items: list[dict], builtin: bool):
    return {
        "id": kit_id,
        "name": name,
        "description": description,
        "builtin": builtin,
        "items": items,
        "created_at": None,
        "updated_at": None,
        "power": _power(items),
        "compiled": {
            "give": items,
            "clear_inventory": True,
            "heal": True,
            "wear": True,
        },
    }


class FixtureKits:
    """The four built-in classes and whatever the UI saves, for the fixture's run."""

    def __init__(self) -> None:
        self._kits = {
            kit_id: _record(
                kit_id,
                name,
                f"The {name} class.",
                [{"item": item, "count": 1} for item in items],
                True,
            )
            for kit_id, (name, items) in _BUILTIN.items()
        }

    def _find(self, kit_id: str) -> dict:
        if kit_id not in self._kits:
            raise ArenaError("not_found", f"no kit {kit_id!r}")
        return self._kits[kit_id]

    def _writable(self, kit_id: str) -> dict:
        kit = self._find(kit_id)
        if kit["builtin"]:
            raise ArenaError("readonly_builtin", f"{kit_id} is built in")
        return kit

    def _store(self, kit_id: str, body: dict) -> dict:
        made = _record(
            kit_id,
            str(body["name"]),
            str(body.get("description") or ""),
            list(body.get("items") or []),
            False,
        )
        self._kits[kit_id] = made
        return made

    def list_kits(self, *, catalog: bool = False, include_compiled: bool = True):
        out: dict = {"kits": list(self._kits.values())}
        if catalog:
            out["catalog"] = _catalog()
        return out

    def kit_catalog(self) -> dict:
        return {"catalog": _catalog()}

    def get_kit(self, kit_id: str, *, include_compiled: bool = True) -> dict:
        return {"kit": self._find(kit_id)}

    def check_kit(self, kit: dict) -> dict:
        items = list(kit.get("items") or [])
        return {
            "valid": True,
            "kit": kit,
            "power": _power(items),
            "compiled": {"give": items},
        }

    def create_kit(self, kit: dict) -> dict:
        kit_id = str(kit.get("id") or kit["name"]).strip().lower().replace(" ", "-")
        if kit_id in self._kits:
            raise ArenaError("duplicate_id", f"a kit {kit_id!r} already exists")
        return {"kit": self._store(kit_id, kit)}

    def update_kit(self, kit_id: str, kit: dict) -> dict:
        self._writable(kit_id)
        return {"kit": self._store(kit_id, kit)}

    def delete_kit(self, kit_id: str) -> dict:
        self._writable(kit_id)
        del self._kits[kit_id]
        return {"deleted": kit_id}

    def duplicate_kit(
        self, kit_id, *, name, new_id=None, description=None, tweak=None
    ) -> dict:
        source = self._find(kit_id)
        slug = (new_id or name).strip().lower().replace(" ", "-")
        if slug in self._kits:
            raise ArenaError("duplicate_id", f"a kit {slug!r} already exists")
        made = _record(
            slug,
            name,
            description or source["description"],
            [dict(entry) for entry in source["items"]],
            False,
        )
        self._kits[slug] = made
        return {"kit": made}
