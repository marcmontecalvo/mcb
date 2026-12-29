# ruff: noqa: E501
"""Read-only view of a knowledge pack (docs/KNOWLEDGE_PACK_FORMAT.md, schema 1).

Items and blocks; recipes, drops, tags, mobs, foods and where ores generate are read
by the mod (core.item.GamePack). Pure data loading: no world access, no HTTP.
Everything returned is immutable.
"""

from __future__ import annotations

import json
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
from types import MappingProxyType
from typing import Any

from mclab.paths import ROOT

SCHEMA = 1
KNOWLEDGE = ROOT / "knowledge"
DEFAULT_STACK = 64


def item_stack(items: Mapping[str, Mapping[str, Any]], item: str) -> int:
    """How many of ``item`` (an id, or an item key with data) fit in one inventory slot."""
    return int(items.get(item.partition("{")[0], {}).get("stack", DEFAULT_STACK))


class KnowledgePackError(ValueError):
    """The pack is missing a file or has an unsupported schema."""


def _freeze(value: Any) -> Any:
    if isinstance(value, dict):
        return MappingProxyType({k: _freeze(v) for k, v in value.items()})
    if isinstance(value, list):
        return tuple(_freeze(v) for v in value)
    return value


def _read(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise KnowledgePackError(f"knowledge pack file missing: {path}")
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict) or data.get("schema") != SCHEMA:
        found = data.get("schema") if isinstance(data, dict) else type(data).__name__
        raise KnowledgePackError(
            f"{path}: unsupported schema {found!r}, this build reads schema {SCHEMA}"
        )
    return data


@dataclass(frozen=True)
class Knowledge:
    items: Mapping[str, Mapping[str, Any]]
    blocks: Mapping[str, Mapping[str, Any]]


def load_pack(path: str | Path) -> Knowledge:
    """Load `knowledge/<pack_id>/`."""
    root = Path(path)
    return Knowledge(
        items=_freeze(_read(root / "items.json")["items"]),
        blocks=_freeze(_read(root / "blocks.json")["blocks"]),
    )


def load_vanilla_pack() -> Knowledge:
    """The committed vanilla pack."""
    return load_pack(KNOWLEDGE / "26.4.1-100311144da6")
