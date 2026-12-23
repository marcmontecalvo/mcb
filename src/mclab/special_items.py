"""The items of a build file that carry data of their own: a name, an enchantment, a
banner's pattern, a pot's sherds. No recipe and no gather brings one, so whoever ordered
the build supplies them or adds them later; the build goes on without (the Java job's
``special_items`` and ``special_left``)."""

from __future__ import annotations

import json
from collections.abc import Mapping

NAMED = 6  # kinds of items named in one line of chat; the rest is counted


def needed(build: Mapping) -> dict[str, int]:
    """Every such item key of a build file and how many of it the build takes."""
    return {k: n for k, n in build.get("materials", {}).items() if "{" in k}


def _text(value) -> str:
    """A text component as plain words."""
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        return "".join(map(_text, value))
    return str(value.get("text", "")) + "".join(map(_text, value.get("extra", [])))


def describe(key: str) -> str:
    """An item key as words: ``enchanted diamond sword "Slayer"``."""
    item, brace, data = key.partition("{")
    words = item.removeprefix("minecraft:").replace("_", " ")
    if not brace:
        return words
    parts = json.loads(brace + data)
    has = {name.removeprefix("minecraft:") for name in parts}
    if "enchantments" in has:
        words = f"enchanted {words}"
    if "banner_patterns" in has:
        words = f"patterned {words}"
    if "pot_decorations" in has:
        words = f"{words} with sherds"
    name = _text(parts.get("minecraft:custom_name", ""))
    if name:
        return f'{words} "{name}"'
    told = {"enchantments", "banner_patterns", "pot_decorations"}
    return words if has & told else f"special {words}"


def listed(items: Mapping[str, int]) -> str:
    """``2 patterned blue banner, 1 stone "Relic"``: the first few, the rest counted."""
    counts: dict[str, int] = {}
    for key, n in sorted(items.items()):
        counts[describe(key)] = counts.get(describe(key), 0) + n
    names = [f"{n} {what}" for what, n in counts.items()]
    more = f" and {len(names) - NAMED} more kinds" if len(names) > NAMED else ""
    return ", ".join(names[:NAMED]) + more


def missing(state: Mapping) -> dict[str, int]:
    """What a build job's state says is still to be brought, by item key."""
    out: dict[str, int] = {}
    for row in state.get("special_left") or []:
        out[row["item"]] = out.get(row["item"], 0) + row["count"]
    return out
