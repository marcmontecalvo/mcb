"""The dashboard's arena designer: parameters in, a plan the arena validator accepts out."""

from __future__ import annotations

import json
import math

import pytest

from mclab import arena_designer as designer

BANNED = {"sand", "gravel", "water", "lava", "chest", "ice", "grass_block"}


def params(**over):
    base = {"name": "my_pit", "width": 36, "depth": 24, "height": 12}
    base.update(over)
    return base


def raster(plan):
    sx, sy, sz = plan["size"]
    grid = {}
    for fill in plan["fills"]:
        (x0, y0, z0), (x1, y1, z1) = fill["from"], fill["to"]
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                for z in range(z0, z1 + 1):
                    grid[(x, y, z)] = (
                        fill["block"].removeprefix("minecraft:").split("[")[0]
                    )
    return grid


def solid(grid, cell):
    return grid.get(cell, "air") not in ("air", "lantern")


def light_levels(plan, grid):
    sx, sy, sz = plan["size"]
    emit = {"sea_lantern": 15, "lantern": 15}
    level = {cell: emit[b] for cell, b in grid.items() if b in emit}
    queue = sorted(level, key=lambda c: -level[c])
    seen = list(queue)
    while seen:
        nxt = []
        for cell in seen:
            for d in (
                (1, 0, 0),
                (-1, 0, 0),
                (0, 1, 0),
                (0, -1, 0),
                (0, 0, 1),
                (0, 0, -1),
            ):
                n = (cell[0] + d[0], cell[1] + d[1], cell[2] + d[2])
                if not (0 <= n[0] < sx and 0 <= n[1] < sy and 0 <= n[2] < sz):
                    continue
                if solid(grid, n):
                    continue
                if level.get(n, 0) < level[cell] - 1:
                    level[n] = level[cell] - 1
                    nxt.append(n)
        seen = nxt
    return level


def standable(grid, cell):
    x, y, z = cell
    return (
        solid(grid, (x, y - 1, z))
        and not solid(grid, cell)
        and not solid(grid, (x, y + 1, z))
    )


def test_plan_has_the_documented_shape():
    plan = designer.design(params())
    assert plan["schema"] == 1
    assert plan["name"] == "my_pit"
    assert plan["size"] == [40, 12, 28]
    assert set(plan["markers"]["teams"]) == {"red", "blue"}
    assert plan["capacity"] == {"teams": 2, "per_team": 2, "mobs": 6}
    assert len(plan["markers"]["spectator"]) == 3


def test_leading_air_fills_clear_all_bounds_and_fit_the_limit():
    plan = designer.design(params(width=60, depth=40, height=20))
    sx, sy, sz = plan["size"]
    leading = []
    for fill in plan["fills"]:
        if fill["block"] != "minecraft:air":
            break
        leading.append(fill)
    assert sum(_volume(f) for f in leading) >= sx * sy * sz
    assert all(_volume(f) <= 32768 for f in plan["fills"])
    assert len(plan["fills"]) <= 5000
    assert len({f["block"] for f in plan["fills"]}) <= 255


def _volume(fill):
    (x0, y0, z0), (x1, y1, z1) = fill["from"], fill["to"]
    return (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1)


def test_shell_is_solid_and_roof_has_no_glass():
    plan = designer.design(params())
    grid = raster(plan)
    sx, sy, sz = plan["size"]
    for x in range(sx):
        for y in range(sy):
            for z in range(sz):
                edge = x in (0, sx - 1) or y in (0, sy - 1) or z in (0, sz - 1)
                if edge:
                    assert solid(grid, (x, y, z)), (x, y, z)
                    assert not grid[(x, y, z)].endswith("glass")


def test_no_banned_blocks_for_any_palette_or_cover():
    for floor in designer.FLOORS:
        for cover in designer.COVERS:
            plan = designer.design(params(floor=floor, cover=cover))
            assert (
                not {f["block"].removeprefix("minecraft:") for f in plan["fills"]}
                & BANNED
            )


def test_pads_and_entries_are_standable_and_spawns_are_far_from_pads():
    plan = designer.design(params(per_team=5, mobs=12))
    grid = raster(plan)
    pads = []
    for team in plan["markers"]["teams"].values():
        pads += team["pads"]
        assert standable(grid, tuple(team["entry"]))
    for pad in pads:
        assert standable(grid, tuple(pad))
    assert len(set(map(tuple, pads))) == len(pads)
    assert len(plan["markers"]["teams"]["red"]["pads"]) >= 5
    spawns = plan["markers"]["mob_spawns"]
    assert spawns
    for sx, sy, sz in spawns:
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                assert solid(grid, (sx + dx, sy - 1, sz + dz))
                for yy in range(sy, sy + 3):
                    assert not solid(grid, (sx + dx, yy, sz + dz))
        for px, _, pz in pads:
            assert math.hypot(sx - px, sz - pz) >= 12


def test_every_floor_cell_is_lit_to_eight():
    for cover in designer.COVERS:
        plan = designer.design(params(cover=cover, width=44, depth=30))
        grid = raster(plan)
        level = light_levels(plan, grid)
        sx, sy, sz = plan["size"]
        dark = [
            (x, y, z)
            for x in range(sx)
            for y in range(sy)
            for z in range(sz)
            if standable(grid, (x, y, z)) and level.get((x, y, z), 0) < 8
        ]
        assert not dark, (cover, dark[:5])


def test_spectator_gallery_is_behind_a_glass_window_with_no_walk_to_the_floor():
    plan = designer.design(params())
    grid = raster(plan)
    spec = tuple(plan["markers"]["spectator"])
    assert standable(grid, spec)
    # flood the gallery on foot (step up/down one): it must not touch any pad or entry
    frontier, seen = [spec], {spec}
    while frontier:
        x, y, z = frontier.pop()
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            for dy in (-1, 0, 1):
                n = (x + dx, y + dy, z + dz)
                if (
                    n not in seen
                    and standable(grid, n)
                    and not solid(grid, (x, y + 1, z))
                ):
                    seen.add(n)
                    frontier.append(n)
    for team in plan["markers"]["teams"].values():
        assert not seen & {tuple(p) for p in team["pads"]}
        assert tuple(team["entry"]) not in seen
    assert any(b.endswith("glass") for b in grid.values())


@pytest.mark.parametrize(
    "bad",
    [
        {"name": "Has Space"},
        {"name": "9starts_digit"},
        {"name": "lobby"},
        {"name": "vault"},
        {"name": "lagoon"},
        {"width": 5},
        {"width": 400},
        {"depth": 8},
        {"height": 4},
        {"height": 99},
        {"per_team": 0},
        {"per_team": 99},
        {"mobs": -1},
        {"mobs": 999},
        {"floor": "minecraft:gravel"},
        {"cover": "lava_pools"},
        {"width": 20, "mobs": 6},
    ],
)
def test_bad_input_is_refused_with_a_reason(bad):
    with pytest.raises(ValueError):
        designer.design(params(**bad))


def test_same_parameters_make_the_same_plan():
    assert designer.design(params(cover="mixed")) == designer.design(
        params(cover="mixed")
    )
    assert designer.design(params(cover="mixed", seed=1)) != designer.design(
        params(cover="mixed", seed=2)
    )


def test_no_mobs_needs_no_spawns_and_can_be_smaller():
    plan = designer.design(params(width=20, mobs=0))
    assert plan["markers"]["mob_spawns"] == []
    assert plan["capacity"]["mobs"] == 0


def test_create_writes_the_file_once_and_never_overwrites(tmp_path):
    made = designer.create(params(), root=tmp_path)
    path = tmp_path / "my_pit.json"
    assert json.loads(path.read_text()) == made["plan"]
    assert made["path"] == "arenas/my_pit.json"
    with pytest.raises(ValueError, match="already exists"):
        designer.create(params(), root=tmp_path)


def test_options_lists_palettes_limits_and_defaults():
    opts = designer.options()
    assert "stone_bricks" in opts["floors"]
    assert opts["covers"] == list(designer.COVERS)
    assert opts["limits"]["width"][0] < opts["limits"]["width"][1]
    assert opts["defaults"]["name"] == ""
