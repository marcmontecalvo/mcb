"""What a bot can be asked, and who asks.

The mod owns the intents: it checks the arguments, decides who may ask what and carries
them out (mcb-core/orders/API.md). Their one list is its ``mcb/intents.json``, read here
for the MCP server's tools. Docs: COMPANION.md, "Intents".
"""

import json
from dataclasses import asdict, dataclass

from mclab.paths import ROOT

FILE = ROOT / "mcb-core/orders/src/main/resources/mcb/intents.json"
SOURCES = ("mcp", "api", "chat", "command", "bot")

_ALL = json.loads(FILE.read_text(encoding="utf-8"))
# name -> its input schema, in the order of the tools
INTENTS = {row["name"]: row["input_schema"] for row in _ALL}
JOB_INTENTS = frozenset(row["name"] for row in _ALL if row["job"])
INSTANT_INTENTS = frozenset(INTENTS) - JOB_INTENTS


def tool_schemas() -> list[dict]:
    """Every intent as a tool: ``name``, ``description``, ``input_schema``."""
    keys = ("name", "description", "input_schema")
    return [{key: row[key] for key in keys} for row in _ALL]


# --- who is asking -----------------------------------------------------------------


@dataclass(frozen=True)
class Actor:
    """Who asked: ``mcp``/``api`` are the local operator; ``chat``/``command`` are
    players in the game and go through the owner/allowlist."""

    source: str
    name: str | None = None
    uuid: str | None = None
    position: tuple[float, float, float] | None = None

    def __post_init__(self):
        if self.source not in SOURCES:
            raise ValueError(f"Unknown actor source {self.source!r}")
        if self.position is not None:
            object.__setattr__(self, "position", tuple(float(v) for v in self.position))

    def to_dict(self) -> dict:
        value = asdict(self)
        if self.position is not None:
            value["position"] = list(self.position)
        return value

    @classmethod
    def from_dict(cls, value: dict) -> "Actor":
        position = value.get("position")
        return cls(
            value["source"],
            name=value.get("name"),
            uuid=value.get("uuid"),
            position=tuple(position) if position is not None else None,
        )
