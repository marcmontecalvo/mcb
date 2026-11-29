"""Squad roles for an arena match and the kits that go with them.

A role says what a bot is for in its squad (``companion_squad`` reads it from the
team's board): the **vanguard** leads and holds the front against the brutes, the
**striker** kills the casters and archers, the **medic** keeps the squad alive with
splash potions and weakens the brutes from range. A preset in ``arenas/kits/``
(or a file) holds one kit per role as the trial op's give entries
(docs/BODY_ACTION_OPS.md ``trial``): those go straight to the bots, so they are not
held to the lobby's kit library caps (four weapons, six potions).

``scripts/arena-hunt.py --role NAME=ROLE [--role-kits PRESET]`` dresses each named
player in its role's kit and registers the roles on the companion fleet.
"""

from __future__ import annotations

import copy
import json
from collections.abc import Iterable, Mapping
from pathlib import Path

from mclab.paths import ROOT

VANGUARD = "vanguard"
STRIKER = "striker"
MEDIC = "medic"
ROLES = (VANGUARD, STRIKER, MEDIC)
KITS = ROOT / "arenas" / "kits"
DEFAULT_PRESET = "raid"
MAX_GIVE = 36  # the trial op's give entries
MAX_COUNT = 256
_ENTRY_FIELDS = frozenset({"item", "count", "enchantments", "potion"})


def _check_role(role: str) -> str:
    name = str(role).strip().lower()
    if name not in ROLES:
        raise ValueError(f"role {role!r} is not one of {', '.join(ROLES)}")
    return name


def _check_give(role: str, give) -> list[dict]:
    if not isinstance(give, list) or len(give) > MAX_GIVE:
        raise ValueError(f"the {role} kit must be a list of at most {MAX_GIVE} entries")
    for i, entry in enumerate(give):
        where = f"{role}[{i}]"
        if not isinstance(entry, dict) or set(entry) - _ENTRY_FIELDS:
            allowed = ", ".join(sorted(_ENTRY_FIELDS))
            raise ValueError(f"{where} must hold only {allowed}")
        item, count = entry.get("item"), entry.get("count")
        if not isinstance(item, str) or not item:
            raise ValueError(f"{where} needs an item")
        if type(count) is not int or not 1 <= count <= MAX_COUNT:
            raise ValueError(f"{where} count must be 1..{MAX_COUNT}")
        enchantments = entry.get("enchantments", {})
        if not isinstance(enchantments, dict) or len(enchantments) > 4:
            raise ValueError(f"{where} may carry at most 4 enchantments")
    return give


def load_role_kits(ref: str = DEFAULT_PRESET, root: Path = KITS) -> dict[str, list]:
    """The role kits of preset ``ref`` (``arenas/kits/<ref>.json``) or of the file at
    that path: ``{"roles": {role: [give entry, ...]}}``."""
    path = Path(ref)
    if not path.is_file():
        path = root / f"{ref}.json"
    if not path.is_file():
        raise ValueError(f"no role kits named {ref!r} in {root} and no such file")
    data = json.loads(path.read_text(encoding="utf-8"))
    kits = data.get("roles") if isinstance(data, dict) else None
    if not isinstance(kits, dict) or not kits:
        raise ValueError(f"{path.name} has no roles")
    return {_check_role(role): _check_give(role, give) for role, give in kits.items()}


def parse_roles(specs: Iterable[str] | None) -> dict[str, str]:
    """``["MCBot=vanguard", ...]`` as ``{name: role}``; a name given twice (in any
    case) or a role not in ROLES is refused."""
    out: dict[str, str] = {}
    seen: set[str] = set()
    for spec in specs or ():
        name, eq, role = str(spec).partition("=")
        name = name.strip()
        if not eq or not name or not role.strip():
            raise ValueError(f"a role is NAME=ROLE, not {spec!r}")
        if name.lower() in seen:
            raise ValueError(f"{name} is given a role twice")
        seen.add(name.lower())
        out[name] = _check_role(role)
    return out


def player_kits(roles: Mapping[str, str], kits: Mapping[str, list]) -> dict[str, list]:
    """Each player's give entries: its role's kit (a copy)."""
    out = {}
    for name, role in roles.items():
        if role not in kits:
            raise ValueError(f"the kits have no {role} kit (for {name})")
        out[name] = copy.deepcopy(kits[role])
    return out


def default_roles(bots: Iterable[str]) -> dict[str, str]:
    """Roles for a squad nobody assigned: the first bot leads (vanguard), a squad of
    three or more has its last bot as the medic, the rest strike."""
    names = list(bots)
    out = {}
    for i, name in enumerate(names):
        if i == 0:
            out[name] = VANGUARD
        elif len(names) >= 3 and i == len(names) - 1:
            out[name] = MEDIC
        else:
            out[name] = STRIKER
    return out


__all__ = [
    "DEFAULT_PRESET",
    "MEDIC",
    "ROLES",
    "STRIKER",
    "VANGUARD",
    "default_roles",
    "load_role_kits",
    "parse_roles",
    "player_kits",
]
