"""Topic 3: build_plan.diff / progress of each template against several worlds."""

from __future__ import annotations

import json
from pathlib import Path

import common as c
from common import (
    FIXTURES,
    fixture_name,
    load_build,
    rng,
    sha256,
    world_cells,
    write,
)

from mclab import build_plan as bp
from mclab.build_plan import Template

STAGES = Path(r"D:\mcb\results\stages\build_house-large@-24,64,56#31415926")
STAGE_FILES = ["site_ready.json", "structure_done.json"]
SEED_BASE = "diff-v1"


def diff_row(template, wdict, label, extra=None):
    cells = world_cells({p: wdict.get(p) for p in template.cells})
    world = lambda *p: wdict.get(p)
    out = {"label": label}
    if extra:
        out.update(extra)
    out["world_cells"] = cells
    for tag, kw in (("default", {}), ("keep_existing", {"keep_existing": True})):
        d = bp.diff(template, world, **kw)
        out[f"diff_{tag}"] = {
            "breaks": c.ser(d.breaks),
            "places": [[c.pos(p), s] for p, s in d.places],
            "unknown": c.ser(d.unknown),
            "uses": [[c.pos(p), i] for p, i in d.uses],
        }
        out[f"progress_{tag}"] = bp.progress(template, world, **kw)
    return out


def flat_world(template, origin):
    ground_y = origin[1] - 1
    w = {}
    for p in template.cells:
        w[p] = "minecraft:dirt" if p[1] <= ground_y else "minecraft:air"
    return w, ground_y


def finished(template):
    return dict(template.cells)


def perturb(template, rnd, n_each):
    """Wrong / missing / extra blocks and opened doors on a finished build."""
    w = finished(template)
    cells = list(template.cells)
    palette = sorted({s for s in template.cells.values()})
    solid = [p for p in cells if template.cells[p] != "minecraft:air"]
    airs = [p for p in cells if template.cells[p] == "minecraft:air"]
    doors = [p for p in cells if bp._is_door(template.cells[p])]
    log = []
    for p in rnd.sample(solid, min(n_each, len(solid))):
        w[p] = rnd.choice(palette + ["minecraft:stone", "minecraft:oak_planks"])
        log.append(["wrong", c.pos(p), w[p]])
    for p in rnd.sample(solid, min(n_each, len(solid))):
        w[p] = "minecraft:air"
        log.append(["missing", c.pos(p), "minecraft:air"])
    for p in rnd.sample(airs, min(n_each, len(airs))):
        w[p] = rnd.choice(["minecraft:cobblestone", "minecraft:dirt", "minecraft:stone"])
        log.append(["extra", c.pos(p), w[p]])
    for p in rnd.sample(doors, min(max(1, n_each // 2), len(doors))):
        s = w[p]
        if "open=false" in s:
            w[p] = s.replace("open=false", "open=true")
            log.append(["opened_door", c.pos(p), w[p]])
    return w, log


def main():
    for path in FIXTURES:
        name = fixture_name(path)
        build = load_build(path)
        origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
        template = Template.from_build(build, origin, 0, False)
        rows = []
        w, gy = flat_world(template, origin)
        rows.append(diff_row(template, w, "flat_floor_all_air_above", {"ground_y": gy}))
        rows.append(diff_row(template, finished(template), "finished"))
        if name == "house-large":
            for sf in STAGE_FILES:
                data = json.loads((STAGES / sf).read_text(encoding="utf-8"))
                assert data["origin"] == list(origin) and data["rotation"] == 0
                sw = {(x, y, z): s for x, y, z, s in data["cells"]}
                rows.append(
                    diff_row(
                        template,
                        sw,
                        f"stage:{sf}",
                        {
                            "stage_file": f"D:/mcb/results/stages/{STAGES.name}/{sf}",
                            "stage_file_sha256": sha256(STAGES / sf),
                            "stage_stage": data.get("stage"),
                            "note": "cells outside the stage list are unknown (null); only template positions stored",
                        },
                    )
                )
        for i in range(10):
            seed = f"{SEED_BASE}|{name}|{i}"
            rnd = rng(seed)
            n_each = 2 + i * 2
            pw, log = perturb(template, rnd, n_each)
            rows.append(
                diff_row(template, pw, f"perturbation_{i}", {"seed": seed, "n_each": n_each, "edits": log})
            )
        doc = {
            "function": "mclab.build_plan.diff(template, world, ignore_props=DEFAULT_IGNORE, keep_existing=False); progress(same args)",
            "fixture": path.name,
            "fixture_sha256": sha256(path),
            "origin": list(origin),
            "rotation": 0,
            "mirror": False,
            "template_cell_count": len(template.cells),
            "cases": rows,
        }
        p = write("diff", name, doc, depth=3)
        print(name, p.name, p.stat().st_size, len(rows))


main()
