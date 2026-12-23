"""Build templates and the block vocabulary the Python side shares: pure logic, no I/O.

The build itself (order, scaffolding, site preparation, supply) is planned and
driven in Java (mcb-core/building, scripts/run-build.py). What stays here is what
the drivers, checkpoints, views and gather code read: a schematic placed in the
world (`Template`), the site around it (`site_area`), and the block classes
(air, fluids, replaceables, flowers).

Contract: docs/KNOWLEDGE_PACK_FORMAT.md, "Build file".
"""

from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass

from mclab.schematic import format_state, from_build_json, parse_state
from mclab.terrain import VOID

__all__ = [
    "AIR",
    "FLOWERS",
    "FLUIDS",
    "REPLACEABLE",
    "WATER_PLANTS",
    "Site",
    "Template",
    "format_state",
    "is_wet",
    "parse_state",
    "site_area",
    "transform_state",
]

Pos = tuple[int, int, int]

AIR = frozenset({"minecraft:air", "minecraft:cave_air", "minecraft:void_air"})
FLUIDS = frozenset({"minecraft:water", "minecraft:lava"})
# Always water, yet carry no ``waterlogged`` property.
WATER_PLANTS = frozenset(
    "minecraft:" + n
    for n in ("seagrass", "tall_seagrass", "kelp", "kelp_plant", "bubble_column")
)


def is_wet(state: str | None) -> bool:
    """A fluid, water plant or waterlogged state: breaking beside it floods."""
    if not state:
        return False
    ident, props = parse_state(state)
    return (
        ident in FLUIDS or ident in WATER_PLANTS or props.get("waterlogged") == "true"
    )


REPLACEABLE = (
    AIR
    | FLUIDS
    | frozenset(
        "minecraft:" + n
        for n in (
            "short_grass",
            "grass",
            "tall_grass",
            "snow",
            "fern",
            "large_fern",
            "dead_bush",
            "vine",
        )
    )
)
# Small plants a body walks through and a block is never placed on. A named list, not
# a block tag: add a plant here when a run trips over one.
FLOWERS = frozenset(
    "minecraft:" + n
    for n in (
        "dandelion",
        "poppy",
        "blue_orchid",
        "allium",
        "azure_bluet",
        "red_tulip",
        "orange_tulip",
        "white_tulip",
        "pink_tulip",
        "oxeye_daisy",
        "cornflower",
        "lily_of_the_valley",
        "sunflower",
        "lilac",
        "rose_bush",
        "peony",
        "fern",
        "large_fern",
        "dead_bush",
        "brown_mushroom",
        "red_mushroom",
        "sugar_cane",
    )
)


@dataclass(frozen=True)
class Site:
    """The template's footprint grown by ``margin`` on every side; ``ground_y`` is the
    layer under the template's lowest one, ``top_y`` its highest."""

    x0: int
    x1: int
    z0: int
    z1: int
    ground_y: int
    top_y: int
    margin: int

    def columns(self) -> Iterable[tuple[int, int]]:
        for z in range(self.z0, self.z1 + 1):
            for x in range(self.x0, self.x1 + 1):
                yield x, z


def site_area(template: Template, margin: int = 1) -> Site:
    if isinstance(margin, bool) or not isinstance(margin, int) or margin < 0:
        raise ValueError(f"site margin must be an integer >= 0, got {margin!r}")
    xs = [p[0] for p in template.cells]
    ys = [p[1] for p in template.cells]
    zs = [p[2] for p in template.cells]
    return Site(
        min(xs) - margin,
        max(xs) + margin,
        min(zs) - margin,
        max(zs) + margin,
        min(ys) - 1,
        max(ys),
        margin,
    )


# --- rotation / mirror ----------------------------------------------------------

_SIDES = frozenset({"north", "east", "south", "west"})
_CW = ("north", "east", "south", "west")
_RAIL_RANK = {"north": 0, "south": 1, "east": 2, "west": 3}


def transform_state(state: str, quarter_turns: int, mirror: bool) -> str:
    """Mirror across X (east<->west), then rotate clockwise seen from above."""
    ident, props = parse_state(state)

    def face(d: str) -> str:
        if mirror and d in ("east", "west"):
            d = "west" if d == "east" else "east"
        if d in _CW:
            d = _CW[(_CW.index(d) + quarter_turns) % 4]
        return d

    swap_lr = {"left": "right", "right": "left"}
    out: dict[str, str] = {}
    for key, val in props.items():
        if key == "facing":
            out[key] = face(val)
        elif key == "axis":
            odd = quarter_turns % 2 == 1
            out[key] = {"x": "z", "z": "x"}.get(val, val) if odd else val
        elif key == "rotation":
            r = (-int(val)) % 16 if mirror else int(val)
            out[key] = str((r + 4 * quarter_turns) % 16)
        elif key in _SIDES:
            out[face(key)] = val
        elif key == "shape" and ident.endswith("_stairs"):
            if mirror:
                for a, b in (("left", "right"), ("right", "left")):
                    if val.endswith(a):
                        val = val[: -len(a)] + b
                        break
            out[key] = val
        elif key == "shape" and "rail" in ident:
            words = (
                [face(w) for w in val.split("_")] if "ascending" not in val else None
            )
            if words is None:
                head, d = val.split("_", 1)
                out[key] = f"{head}_{face(d)}"
            else:
                out[key] = "_".join(sorted(words, key=_RAIL_RANK.get))
        elif key == "hinge" and mirror:
            out[key] = swap_lr.get(val, val)
        elif key == "type" and mirror and "chest" in ident:
            out[key] = swap_lr.get(val, val)
        else:
            out[key] = val
    return format_state(ident, out)


# --- template -------------------------------------------------------------------


@dataclass(frozen=True)
class Template:
    cells: dict[Pos, str]  # world position -> target state (air included)
    size: tuple[int, int, int]  # footprint after rotation
    origin: Pos
    name: str = ""

    @classmethod
    def from_build(
        cls, build: dict, origin: Pos, rotation: int = 0, mirror: bool = False
    ) -> Template:
        if rotation not in (0, 90, 180, 270):
            raise ValueError("rotation must be 0, 90, 180 or 270")
        turns = rotation // 90
        schem = from_build_json(build)
        sx, sy, sz = schem.size
        cache: dict[str, str] = {}
        cells: dict[Pos, str] = {}
        for y in range(sy):
            for z in range(sz):
                for x in range(sx):
                    state = schem.state_at(x, y, z)
                    if state == VOID:  # left as it is: not the build's
                        continue
                    if state not in cache:
                        cache[state] = transform_state(state, turns, mirror)
                    px, pz, w, d = (sx - 1 - x) if mirror else x, z, sx, sz  # noqa: E741
                    for _ in range(turns):  # clockwise: (x, z) -> (d-1-z, x)
                        px, pz, w, d = d - 1 - pz, px, d, w
                    cells[(origin[0] + px, origin[1] + y, origin[2] + pz)] = cache[
                        state
                    ]
        size = (sz, sy, sx) if turns % 2 else (sx, sy, sz)
        return cls(cells, size, tuple(origin), build.get("name", ""))
