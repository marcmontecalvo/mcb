"""The body's awareness profile: how far it reads the world and senses entities.

One mode is left (schema 2). The body reads the live world within these radii
(the route reader) and senses entities in their box; nothing is scanned or
copied out. The October presets (legacy, visible, chunk) and the preset field
itself are gone; the Java side is ``com.vulpine.mcb.body.AwarenessConfig``.
"""

from dataclasses import asdict, dataclass

SCHEMA_VERSION = 2
_RADII = (
    "horizontal_radius_blocks",
    "entity_radius_blocks",
    "entity_vertical_radius_blocks",
)


@dataclass(frozen=True)
class Awareness:
    horizontal_radius_blocks: int = 64
    vertical_radius_blocks: int = 48  # -1 means the full dimension height
    entity_radius_blocks: int = 64
    entity_vertical_radius_blocks: int = 64
    entity_visibility: str = "visible"
    schema_version: int = SCHEMA_VERSION

    def __post_init__(self):
        for key in _RADII:
            if not _whole(getattr(self, key), 1, 64):
                raise ValueError(f"Invalid awareness {key}")
        vertical = self.vertical_radius_blocks
        if not (_whole(vertical, 1, 64) or (type(vertical) is int and vertical == -1)):
            raise ValueError("Invalid awareness vertical_radius_blocks")
        if type(self.entity_visibility) is not str or self.entity_visibility not in {
            "visible",
            "unoccluded",
        }:
            raise ValueError("Invalid entity visibility")
        if (
            type(self.schema_version) is not int
            or self.schema_version != SCHEMA_VERSION
        ):
            raise ValueError("Invalid awareness schema_version")

    def payload(self):
        return asdict(self)

    @classmethod
    def from_payload(cls, value):
        if (
            not isinstance(value, dict)
            or value.keys() != cls.__dataclass_fields__.keys()
        ):
            raise ValueError("Awareness profile must contain exactly the schema fields")
        return cls(**value)


def _whole(value, low, high):
    return type(value) is int and low <= value <= high
