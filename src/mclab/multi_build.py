"""Extra bodies for a lab job run by several bots (``--bots N``).

``scripts/run-build.py --bots N`` and ``scripts/check-gather-job.py`` put N bodies
beside the start and hand the one Java job all of them; the mod shares the work.
This module holds what is not live I/O: the argument checks, the build key suffix,
the extra bots' kit and where they spawn. ``multi_build_session`` opens and closes
the extra bodies.
"""

from __future__ import annotations

from collections.abc import Callable, Iterable
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from mclab import build_plan as bp
from mclab import jobs_client

MAX_BOTS = 16  # the most builders a job is planned for
SPAWN_RADIUS = 6  # extra bots stand within this many blocks of the start
SPAWN_GAP = 2  # and never closer than this to the start or to each other
TOOL_SUFFIXES = ("_pickaxe", "_axe", "_shovel", "_hoe")
TOOL_ITEMS = frozenset({"minecraft:shears"})


# --- arguments and keys ---


def check_args(
    bots: int | None,
    max_minutes: float | None,
    *,
    stage: bool,
    preview: bool,
    inspect: bool,
) -> str | None:
    """Why the fleet settings are invalid, or None."""
    n = 1 if bots is None else bots
    if not 1 <= n <= MAX_BOTS:
        return f"--bots must be between 1 and {MAX_BOTS}"
    if max_minutes is not None and max_minutes <= 0:
        return "--max-minutes must be positive"
    if n == 1:
        return "--max-minutes needs --bots of 2 or more" if max_minutes else None
    for flag, on in (("stage", stage), ("preview", preview), ("inspect", inspect)):
        if on:
            return f"--bots of 2 or more does not mix with --{flag}"
    return None


def key_suffix(bots: int | None) -> str:
    """Appended to the build key: ``mclab runs`` never compares fleets with one bot."""
    return f"+bots={bots}" if bots and bots > 1 else ""


# --- the extra bots' start ---


def tool_stacks(inventory: dict[str, int]) -> list[dict]:
    """The tools in ``inventory`` as kit stacks: what an extra bot starts with. The
    building materials stay in the chests, shared."""
    return [
        {"item": item, "count": count}
        for item, count in sorted(inventory.items())
        if item.endswith(TOOL_SUFFIXES) or item in TOOL_ITEMS
    ]


def all_stacks(inventory: dict[str, int]) -> list[dict]:
    """Everything in ``inventory`` as kit stacks. A stage holds part of its materials
    in bot 1's hands, not the chests: an extra bot given tools alone finds a shortfall
    and goes gathering, so each one starts a stage with a copy of what bot 1 holds."""
    return [{"item": item, "count": count} for item, count in sorted(inventory.items())]


def footprint_columns(template: bp.Template, margin: int = 1) -> frozenset:
    """Every (x, z) column of the template's bounding box plus ``margin``: nobody
    spawns in the house (its floor is standable) or in its wall line."""
    xs = [p[0] for p in template.cells]
    zs = [p[2] for p in template.cells]
    return frozenset(
        (x, z)
        for x in range(min(xs) - margin, max(xs) + margin + 1)
        for z in range(min(zs) - margin, max(zs) + margin + 1)
    )


FLUIDS = frozenset(
    {
        "water",
        "lava",
        "bubble_column",
        "kelp",
        "kelp_plant",
        "seagrass",
        "tall_seagrass",
    }
)
PASSABLE_NAMES = frozenset(
    {
        "short_grass",
        "tall_grass",
        "grass",
        "fern",
        "large_fern",
        "dead_bush",
        "snow",  # a layer of snow: walked through
        "vine",
        "cobweb",
        "fire",
        "rose_bush",
        "peony",
        "lilac",
        "sunflower",
        "sweet_berry_bush",
        "brown_mushroom",
        "red_mushroom",
        "poppy",
        "dandelion",
        "allium",
        "azure_bluet",
        "oxeye_daisy",
        "cornflower",
        "lily_of_the_valley",
        "wither_rose",
        "torchflower",
        "pink_petals",
    }
)
PASSABLE_SUFFIXES = (
    "torch",
    "_sign",
    "_button",
    "_pressure_plate",
    "_sapling",
    "_tulip",
    "_orchid",
    "rail",
)


def _block(state: str) -> str:
    return state.split("[")[0].removeprefix("minecraft:")


def _is_air(name: str) -> bool:
    return f"minecraft:{name}" in bp.AIR


def _passable(name: str) -> bool:
    """A body walks through it: air, short plants, flowers, torches, signs, rails."""
    return _is_air(name) or name in PASSABLE_NAMES or name.endswith(PASSABLE_SUFFIXES)


WATER_PLANTS = frozenset(
    {"bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"}
)


def is_wet(state: str) -> bool:
    """Water fills the cell: water itself, a water plant, or a waterlogged block."""
    name = _block(state)
    return name == "water" or name in WATER_PLANTS or "waterlogged=true" in state


def live_standable(
    bridge, start: tuple, *, radius: int = SPAWN_RADIUS, wading: bool = False
) -> Callable[[tuple], bool]:
    """Whether a feet cell near ``start`` is somewhere a body can stand, read from the
    live world in one ``region_dump`` (``jobs_client.world_states``): a solid,
    loaded floor under it and room for the feet and the head. Never a remembered copy
    of the terrain. A cell outside the read or not loaded is not standable. With
    ``wading``, the feet and head may also be in water (the floor is still solid)."""
    x0, y0, z0 = start
    states = jobs_client.world_states(
        bridge,
        [[x0 - radius, y0 - 2, z0 - radius], [x0 + radius, y0 + 3, z0 + radius]],
    )

    def standable(feet: tuple) -> bool:
        x, y, z = feet
        floor, body, head = (states.get((x, y + dy, z)) for dy in (-1, 0, 1))
        if floor is None or body is None or head is None:
            return False
        ground = _block(floor)

        def room(state: str) -> bool:
            return _passable(_block(state)) or (wading and is_wet(state))

        return (
            not _passable(ground) and ground not in FLUIDS and room(body) and room(head)
        )

    return standable


def spawn_cells(
    start: tuple,
    count: int,
    is_standable: Callable[[tuple], bool],
    *,
    reserved: Iterable = (),
    radius: int = SPAWN_RADIUS,
) -> list[tuple]:
    """``count`` standable feet cells beside ``start``, nearest first, each at least
    SPAWN_GAP from the start and from each other. ``reserved``: (x, z) columns to
    keep clear (chests, the footprint). A cell may be one block up or down from the
    start's level. RuntimeError when the ground gives too few."""
    x0, y0, z0 = start
    blocked = set(reserved)
    ring = sorted(
        (
            (dx, dz)
            for dx in range(-radius, radius + 1)
            for dz in range(-radius, radius + 1)
            if max(abs(dx), abs(dz)) >= SPAWN_GAP
        ),
        key=lambda d: (max(map(abs, d)), sum(map(abs, d)), d),
    )
    chosen: list[tuple] = []
    for dx, dz in ring:
        if len(chosen) == count:
            break
        x, z = x0 + dx, z0 + dz
        if (x, z) in blocked or any(
            max(abs(x - c[0]), abs(z - c[2])) < SPAWN_GAP for c in chosen
        ):
            continue
        for y in (y0, y0 + 1, y0 - 1):
            if is_standable((x, y, z)):
                chosen.append((x, y, z))
                break
    if len(chosen) < count:
        raise RuntimeError(
            f"only {len(chosen)} of {count} standable cells within {radius} blocks "
            f"of {list(start)}"
        )
    return chosen


@dataclass(eq=False)
class Bot:
    """One body of the fleet: bot 1 is the session the run opened; the rest are
    spawned beside it."""

    k: int
    bridge: Any
    body: Any
    folder: Path
    name: str | None = None
