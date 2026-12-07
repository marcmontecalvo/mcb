"""What a gather job remembers between tasks: ``GatherState``.

The gather loop runs on the Java job (``mcb-core/gather``); the Python executor is gone.
The companion keeps the containers and stations it knows (positions and contents)
across jobs, and the world archive restores them (``hydrate_containers``,
``flush_containers``).
"""

from __future__ import annotations

from dataclasses import dataclass, field

Pos = tuple[int, int, int]

STATION_REACH = 3.5


@dataclass
class GatherState:
    """What the companion remembers between tasks (and between jobs)."""

    stations: dict[str, Pos] = field(default_factory=dict)
    containers: dict[Pos, dict[str, int]] = field(default_factory=dict)
    last_container: Pos | None = None
    explored: set = field(default_factory=set)
    origin: Pos | None = None
    equipped: set[str] = field(default_factory=set)  # the planner re-lists Equip tasks
    dig_tail: Pos | None = (
        None  # where the last dig-down ended (its staircase is the way)
    )
    dig_dir: tuple[int, int] | None = None
    dig_start_y: int | None = None  # surface height where that staircase began


def hydrate_containers(body, state: GatherState) -> None:
    """Containers the world archive remembers (none: no archive on this body)."""
    places = getattr(body, "places", None)
    if places is not None:
        for pos, contents in places.load_containers().items():
            state.containers.setdefault(pos, contents)


def flush_containers(body, state: GatherState) -> None:
    places = getattr(body, "places", None)
    if places is not None:
        places.save_containers(state.containers)
