"""What the companion remembers of the world's containers: ``CompanionPlaces``.

The companion keeps the containers it knows (positions and contents) across jobs, and
the world archive restores them (``hydrate_containers``, ``flush_containers``).
"""

from __future__ import annotations

from dataclasses import dataclass, field

Pos = tuple[int, int, int]

STATION_REACH = 3.5


@dataclass
class CompanionPlaces:
    """The containers the companion knows, by position (and between jobs)."""

    containers: dict[Pos, dict[str, int]] = field(default_factory=dict)


def hydrate_containers(body, places: CompanionPlaces) -> None:
    """Containers the world archive remembers (none: no archive on this body)."""
    archive = getattr(body, "places", None)
    if archive is not None:
        for pos, contents in archive.load_containers().items():
            places.containers.setdefault(pos, contents)


def flush_containers(body, places: CompanionPlaces) -> None:
    archive = getattr(body, "places", None)
    if archive is not None:
        archive.save_containers(places.containers)
