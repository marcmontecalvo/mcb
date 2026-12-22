"""Design an arena layout from a few numbers; write ``arenas/<name>.json``.

The dashboard's "Design an arena" form calls :func:`create`. The plan follows the
format in docs/ARENAS.md and is built to pass the mod's validator
(``PlanValidator``): sealed two-thick shell, every floor cell lit to 8 or more,
pads and entries standable, mob spawns 12 or more blocks from every pad, and a
spectator gallery behind a glass window that cannot be walked to the floor. The
mod still validates the plan when it builds it, so a rule this module misses
shows up there as a problem list, never as a bad arena.

Layout, in plan coordinates: floor surface at y=1 (feet y=2), roof two thick, red
pads at the west end and blue at the east end, mob spawn pads down the middle
line, spectator gallery along the north wall (low z).
"""

from __future__ import annotations

import json
import math
import random
import re
import zlib
from pathlib import Path

ARENAS = Path(__file__).resolve().parents[2] / "arenas"
RESERVED = (
    "lobby",
    "vault",
    "duel",
    "hall",
    "crossroads",
    "crash_site",
    "lagoon",
    "waves",
)
NAME = re.compile(r"[a-z][a-z0-9_]{0,31}")
FLOORS = (
    "stone_bricks",
    "polished_andesite",
    "smooth_stone",
    "deepslate_bricks",
    "polished_blackstone_bricks",
    "quartz_bricks",
    "cut_sandstone",
    "nether_bricks",
    "oak_planks",
    "spruce_planks",
    "terracotta",
)
WALLS = FLOORS
COVERS = ("open", "pillars", "walls", "mixed")
LIMITS = {
    "width": (20, 60),
    "depth": (16, 40),
    "height": (11, 24),
    "per_team": (1, 12),
    "mobs": (0, 60),
}
DEFAULTS = {
    "name": "",
    "description": "",
    "width": 36,
    "depth": 24,
    "height": 12,
    "floor": "stone_bricks",
    "wall": "deepslate_bricks",
    "cover": "mixed",
    "per_team": 2,
    "mobs": 6,
}
LAMP = "minecraft:sea_lantern"
GLASS = "minecraft:glass"
HANGING = "minecraft:lantern[hanging=true]"
MAX_FILL = 32768
MIN_SPAWN_DISTANCE = 12
GALLERY_DEPTH = 3  # inner depth; the wall with the window is one more
GALLERY_RAISE = 3  # the gallery floor stands this far above the arena floor
LAMP_SPACING = 5


def options() -> dict:
    """What the form needs: palettes, cover styles, limits and defaults."""
    return {
        "floors": list(FLOORS),
        "walls": list(WALLS),
        "covers": list(COVERS),
        "limits": {k: list(v) for k, v in LIMITS.items()},
        "defaults": dict(DEFAULTS),
    }


def _int(params: dict, key: str) -> int:
    value = params.get(key, DEFAULTS[key])
    if type(value) is not int:
        raise ValueError(f"{key} must be a whole number")
    low, high = LIMITS[key]
    if not low <= value <= high:
        raise ValueError(f"{key} must be {low}..{high}")
    return value


def _block(params: dict, key: str, allowed: tuple) -> str:
    value = str(params.get(key, DEFAULTS[key])).removeprefix("minecraft:")
    if value not in allowed:
        raise ValueError(f"{key} must be one of: {', '.join(allowed)}")
    return "minecraft:" + value


def _fill(a, b, block) -> dict:
    return {"from": list(a), "to": list(b), "block": block}


def _air_fills(sx: int, sy: int, sz: int) -> list[dict]:
    slab = max(1, MAX_FILL // (sy * sz))
    fills = []
    for x in range(0, sx, slab):
        fills.append(
            _fill((x, 0, 0), (min(x + slab, sx) - 1, sy - 1, sz - 1), "minecraft:air")
        )
    return fills


def _spans(low: int, high: int, spacing: int) -> list[int]:
    length = high - low + 1
    count = max(1, math.ceil(length / spacing))
    return sorted({low + int((i + 0.5) * length / count) for i in range(count)})


def design(params: dict) -> dict:
    """The plan for ``params`` (see :func:`options`); ``ValueError`` says why not."""
    name = params.get("name")
    if not isinstance(name, str) or not NAME.fullmatch(name):
        raise ValueError(
            "name must be lowercase letters, digits and underscores, "
            "starting with a letter (32 max)"
        )
    if name in RESERVED:
        raise ValueError(f"{name!r} is a built-in arena name")
    width, depth, height = (_int(params, k) for k in ("width", "depth", "height"))
    per_team, mobs = _int(params, "per_team"), _int(params, "mobs")
    floor, wall = _block(params, "floor", FLOORS), _block(params, "wall", WALLS)
    cover = params.get("cover", DEFAULTS["cover"])
    if cover not in COVERS:
        raise ValueError(f"cover must be one of: {', '.join(COVERS)}")
    seed = params.get("seed")
    if seed is None:
        seed = zlib.crc32(name.encode())
    if type(seed) is not int:
        raise ValueError("seed must be a whole number")

    sx, sy, sz = width + 4, height, depth + 4
    top = sy - 3
    x_lo, x_hi, z_lo, z_hi = 2, sx - 3, 2, sz - 3  # walkable interior
    cx = sx // 2

    # --- gallery along the north wall
    gw = min(6, (width - 8) // 2)  # half width of the gallery
    front = z_lo + GALLERY_DEPTH
    box = (cx - gw - 1, cx + gw + 1)
    g_floor = 1 + GALLERY_RAISE  # gallery floor surface
    g_feet = g_floor + 1
    spectator = [cx, g_feet, z_lo + 1]

    # --- team pads
    rows = per_team if per_team <= 6 else math.ceil(per_team / 2)
    cols = 1 if per_team <= 6 else 2
    lo, hi = front + 2 + (rows - 1), z_hi - (rows - 1)
    if lo > hi:
        raise ValueError("depth is too small for that many pads per team")
    zc = min(max(sz // 2, lo), hi)
    pad_z = [zc - (rows - 1) + 2 * i for i in range(rows)]
    red_x = [x_lo + 2 + 2 * c for c in range(cols)]
    blue_x = [x_hi - 2 - 2 * c for c in range(cols)]
    red_pads = [[x, 2, z] for x in red_x for z in pad_z]
    blue_pads = [[x, 2, z] for x in blue_x for z in pad_z]
    red_entry = [red_x[-1] + 3, 2, zc]
    blue_entry = [blue_x[-1] - 3, 2, zc]
    pads = red_pads + blue_pads

    # --- mob spawn pads down the middle
    spawns: list[list[int]] = []
    if mobs > 0:
        want = min(6, max(1, math.ceil(mobs / 6)))
        z_first, z_last = front + 4, z_hi - 3
        step = 5
        fit = (z_last - z_first) // step + 1
        count = max(1, min(want, fit))
        span = (count - 1) * step
        start = z_first + max(0, (z_last - z_first - span) // 2)
        spawns = [[cx, 2, start + step * i] for i in range(count)]
        for sxp, _, szp in spawns:
            for px, _, pz in pads:
                if math.hypot(sxp - px, szp - pz) < MIN_SPAWN_DISTANCE:
                    raise ValueError(
                        f"width is too small for mob spawns: they must be "
                        f"{MIN_SPAWN_DISTANCE}+ blocks from every pad"
                    )

    # --- the fills (later fills win)
    fills = _air_fills(sx, sy, sz)
    fills.append(_fill((0, 0, 0), (sx - 1, 1, sz - 1), floor))
    fills.append(_fill((0, sy - 2, 0), (sx - 1, sy - 1, sz - 1), wall))
    fills.append(_fill((0, 2, 0), (1, sy - 3, sz - 1), wall))
    fills.append(_fill((sx - 2, 2, 0), (sx - 1, sy - 3, sz - 1), wall))
    fills.append(_fill((2, 2, 0), (sx - 3, sy - 3, 1), wall))
    fills.append(_fill((2, 2, sz - 2), (sx - 3, sy - 3, sz - 1), wall))
    # gallery: solid box, then carve the inner room and cut the window
    fills.append(_fill((box[0], 2, z_lo), (box[1], top, front), wall))
    fills.append(
        _fill((cx - gw, g_feet, z_lo), (cx + gw, top, front - 1), "minecraft:air")
    )
    fills.append(
        _fill((cx - gw + 1, g_feet, front), (cx + gw - 1, g_feet + 2, front), GLASS)
    )
    for gx in range(cx - gw + 1, cx + gw, 4):
        fills.append(_fill((gx, g_floor, z_lo + 1), (gx, g_floor, z_lo + 1), LAMP))
    for gx in (cx - gw + 1, cx + gw - 1):
        fills.append(_fill((gx, top, z_lo + 1), (gx, top, z_lo + 1), HANGING))

    # rectangles (x0, z0, x1, z1) that cover and floor lamps keep clear of
    reserved = [(box[0] - 2, z_lo, box[1] + 2, front + 2)]
    for team_x, entry in ((red_x, red_entry), (blue_x, blue_entry)):
        reserved.append(
            (
                min(team_x + [entry[0]]) - 2,
                pad_z[0] - 2,
                max(team_x + [entry[0]]) + 2,
                pad_z[-1] + 2,
            )
        )
    for sxp, _, szp in spawns:
        reserved.append((sxp - 3, szp - 3, sxp + 3, szp + 3))

    def clear(x0, z0, x1, z1, margin) -> bool:
        return all(
            x1 + margin < r[0]
            or x0 - margin > r[2]
            or z1 + margin < r[1]
            or z0 - margin > r[3]
            for r in reserved
        )

    # cover: 2x2 pillars and low walls, 3 apart so a ravager fits between them
    rng = random.Random(seed)
    placed: list[tuple] = []
    want_pillars = want_walls = 0
    area = width * depth
    if cover == "pillars":
        want_pillars = area // 60
    elif cover == "walls":
        want_walls = area // 45
    elif cover == "mixed":
        want_pillars, want_walls = area // 110, area // 90
    cover_fills = []
    for kind, count in (("pillar", want_pillars), ("wall", want_walls)):
        made = tries = 0
        while made < count and tries < count * 40:
            tries += 1
            if kind == "pillar":
                w, d = 2, 2
            else:
                w, d = (
                    (rng.choice((3, 4, 5)), 1)
                    if rng.random() < 0.5
                    else (1, rng.choice((3, 4, 5)))
                )
            x0 = rng.randint(x_lo + 3, x_hi - 3 - w + 1)
            z0 = rng.randint(max(z_lo + 3, front + 3), z_hi - 3 - d + 1)
            x1, z1 = x0 + w - 1, z0 + d - 1
            if not clear(x0, z0, x1, z1, 2):
                continue
            if any(
                not (x1 + 3 < p[0] or x0 - 3 > p[2] or z1 + 3 < p[1] or z0 - 3 > p[3])
                for p in placed
            ):
                continue
            placed.append((x0, z0, x1, z1))
            made += 1
            y1 = top if kind == "pillar" else 2
            cover_fills.append(_fill((x0, 2, z0), (x1, y1, z1), wall))

    # floor lamps on a grid, skipping cells under the gallery box
    for lx in _spans(x_lo, x_hi, LAMP_SPACING):
        for lz in _spans(z_lo, z_hi, LAMP_SPACING):
            if box[0] <= lx <= box[1] and lz <= front:
                continue
            if any(p[0] <= lx <= p[2] and p[1] <= lz <= p[3] for p in placed):
                continue
            fills.append(_fill((lx, 1, lz), (lx, 1, lz), LAMP))
    fills.extend(cover_fills)
    for sxp, _, szp in spawns:
        fills.append(_fill((sxp, 1, szp), (sxp, 1, szp), LAMP))

    plan = {
        "schema": 1,
        "name": name,
        "description": str(
            params.get("description")
            or f"{width}x{depth} designed arena ({cover} cover)"
        ),
        "size": [sx, sy, sz],
        "fills": fills,
        "markers": {
            "teams": {
                "red": {"pads": red_pads, "entry": red_entry},
                "blue": {"pads": blue_pads, "entry": blue_entry},
            },
            "mob_spawns": spawns,
            "spectator": spectator,
        },
        "capacity": {"teams": 2, "per_team": per_team, "mobs": mobs},
    }
    return plan


def create(params: dict, root: Path = ARENAS) -> dict:
    """Design and write ``<root>/<name>.json``; refuses to overwrite a plan."""
    plan = design(params)
    path = Path(root) / f"{plan['name']}.json"
    if path.exists():
        raise ValueError(f"an arena named {plan['name']!r} already exists")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(plan, indent=1) + "\n", encoding="utf-8")
    rel = f"arenas/{path.name}"
    return {"name": plan["name"], "path": rel, "plan": plan, "size": plan["size"]}
