"""What the bridge does to an answer: the mod's event writer leaves null fields out, at
every depth, so a fake that answers with None hides a reader that insists on it."""

from typing import Any


def over_the_wire(value: Any) -> Any:
    if isinstance(value, dict):
        return {k: over_the_wire(v) for k, v in value.items() if v is not None}
    if isinstance(value, (list, tuple)):
        return [over_the_wire(v) for v in value]
    return value
