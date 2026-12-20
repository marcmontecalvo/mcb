"""Record the arena designs, the plan validator and the lobby facts from the Python arena code.

Run once from the repo root at the commit that still has ``mclab.arena.{plan,designs,world}``
(``uv run --locked python mcb-core/golden/generators/gen_arena.py``); it writes
``mcb-core/golden/arena/*.json[.gz]``. The Java under ``mcb-core/arena`` reproduces every file
exactly (see ``golden/README.md``, section "arena"). This script is deleted with the Python it
imported; the files are frozen.
"""

from __future__ import annotations

import gzip
import json
import sys
from dataclasses import replace
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "src"))
sys.path.insert(0, str(ROOT / "tests"))

import test_arena_plan as t  # noqa: E402

from mclab.arena import designs, world  # noqa: E402
from mclab.arena import plan as ap  # noqa: E402
from mclab.arena.plan import Capacity, Fill, Plan, Team  # noqa: E402

OUT = ROOT / "mcb-core" / "golden" / "arena"


def write(name: str, data, *, gz: bool = False) -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    text = json.dumps(data, indent=1, ensure_ascii=False) + "\n"
    if gz:
        with open(OUT / f"{name}.gz", "wb") as raw:
            with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as out:
                out.write(text.encode("utf-8"))
    else:
        (OUT / name).write_text(text, encoding="utf-8")


def doc_description(fn) -> str:
    return " ".join((fn.__doc__ or "").strip().split("\n\n")[0].split())


# --- designs ---------------------------------------------------------------------------

CASES = [
    ("vault", {}),
    ("vault", {"pillars": 4}),
    ("duel", {}),
    ("duel", {"central_dais": False}),
    ("hall", {}),
    ("hall", {"pillars_per_row": 2}),
    ("hall", {"pillars_per_row": 1}),
    ("hall", {"pillars_per_row": 4}),
    ("crossroads", {}),
    ("crash_site", {}),
    ("lobby", {}),
]


def stats(plan: Plan) -> dict:
    grid = ap.voxelize(plan)
    light = ap.light_levels(grid)
    return {
        "fills": len(plan.fills),
        "palette": len(grid.palette),
        "standable": len(grid.standable()),
        "emit_cells": sum(1 for e in grid.emit if e),
        "light_sum": sum(light),
    }


def design_cases() -> list[dict]:
    rows = []
    for name, params in CASES:
        fn = designs.lobby if name == "lobby" else designs.DESIGNS[name]
        row = {"design": name, "params": params}
        try:
            plan = fn(**params)
        except (ValueError, RuntimeError) as error:
            row["error"] = {"type": type(error).__name__, "message": str(error)}
            rows.append(row)
            continue
        row["text"] = ap.to_json(plan)
        row["problems"] = ap.validate(plan)
        row["stats"] = stats(plan)
        rows.append(row)
    # parameter errors
    for name, params in (("vault", {"pillars": 5}), ("vault", {"pillars": 0})):
        try:
            designs.build(name, **params)
        except ValueError as error:
            rows.append(
                {
                    "design": name,
                    "params": params,
                    "error": {"type": "ValueError", "message": str(error)},
                }
            )
    return rows


def lobby_facts() -> dict:
    return {
        "version": designs.LOBBY_VERSION,
        "name": world.LOBBY,
        "origin": list(world.LOBBY_ORIGIN),
        "slot_stride": world.SLOT_STRIDE,
        "slots": [list(world.slot_origin(i)) for i in range(5)],
        "spawn": list(world.lobby_spawn(designs.lobby())),
        "stations": [
            {
                "id": s.id,
                "sign": list(s.sign),
                "button": None if s.button is None else list(s.button),
                "backing_block": s.backing_block,
                "backing": None if s.backing is None else [list(c) for c in s.backing],
                "facing": s.facing,
                "payload": s.payload,
            }
            for s in designs.LOBBY_STATIONS
        ],
        "descriptions": {
            name: doc_description(fn) for name, fn in designs.DESIGNS.items()
        }
        | {"lobby": doc_description(designs.lobby)},
    }


def origin_cases() -> list[dict]:
    def listed(name, origin, state="built", size=(41, 15, 47)):
        return {"name": name, "origin": list(origin), "size": list(size), "state": state}

    sets = {
        "registered": ("vault", [listed("vault", world.slot_origin(3))]),
        "first_free": (
            "hall",
            [
                listed("lobby", world.LOBBY_ORIGIN, size=(25, 9, 25)),
                listed("vault", world.slot_origin(0)),
                listed("duel", world.slot_origin(2)),
            ],
        ),
        "stray_overlap": (
            "hall",
            [
                listed(
                    "odd",
                    (
                        world.slot_origin(0)[0] + 10,
                        world.slot_origin(0)[1],
                        world.slot_origin(0)[2] + 10,
                    ),
                )
            ],
        ),
        "empty": ("vault", []),
        "lobby_only": (
            "vault",
            [listed("lobby", world.LOBBY_ORIGIN, size=(25, 12, 25))],
        ),
    }
    rows = []
    for key, (name, entries) in sets.items():
        rows.append(
            {
                "case": key,
                "name": name,
                "listed": entries,
                "origin": list(world.origin_for(name, entries)),
            }
        )
    return rows


# --- validator cases -------------------------------------------------------------------

GOOD = t.good_plan()
AIR, STONE, LAMP, GLASS = t.AIR, t.STONE, t.LAMP, t.GLASS
wf = t.with_fills


def one(block, at=(12, 4, 12)):
    return Fill(at, at, block)


def validator_plans() -> dict[str, Plan]:
    plan = GOOD
    out: dict[str, Plan] = {
        "good": plan,
        "schema_2": replace(plan, schema=2),
        "name_empty": replace(plan, name=""),
        "name_bad": replace(plan, name="Bad Name"),
        "size_zero": replace(plan, size=(0, 5, 5)),
        "size_tall": replace(plan, size=(20, ap.MAX_HEIGHT + 1, 20)),
        "size_wide": replace(plan, size=(257, 12, 20)),
        "fill_bounds_far": wf(plan, Fill((0, 0, 0), (99, 5, 5), STONE)),
        "fill_bounds_negative": wf(plan, Fill((-1, 0, 0), (3, 3, 3), STONE)),
        "fill_order": wf(plan, Fill((5, 5, 5), (4, 5, 5), STONE)),
        "fill_volume": Plan(
            "big",
            (40, 30, 30),
            [Fill((0, 0, 0), (39, 29, 29), AIR)],
            {},
            [],
            (0, 1, 0),
            Capacity(1, 1, 0),
        ),
        "no_fills": replace(plan, fills=[]),
        "clear_first_missing": replace(plan, fills=plan.fills[1:]),
        "clear_first_short": replace(
            plan, fills=[Fill((0, 0, 0), (5, 5, 5), AIR), *plan.fills[1:]]
        ),
        "block_format_bare": wf(plan, Fill((5, 4, 5), (5, 4, 5), "stone")),
        "block_format_caps": wf(plan, Fill((5, 4, 5), (5, 4, 5), "minecraft:Stone")),
        "banned_overwritten": wf(plan, one("minecraft:sand"), one(AIR)),
        "palette": Plan(
            "t",
            (10, 10, 10),
            [Fill((0, 0, 0), (9, 9, 9), AIR)]
            + [
                Fill((0, 0, i % 10), (0, 0, i % 10), f"minecraft:x{i}")
                for i in range(300)
            ],
            {},
            [],
            (0, 1, 0),
            Capacity(1, 1, 0),
        ),
        "marker_pad_outside": replace(
            plan,
            teams={
                "red": Team(
                    pads=[*plan.teams["red"].pads, (99, 4, 3)], entry=(7, 4, 28)
                )
            },
        ),
        "marker_spectator_outside": replace(plan, spectator=(0, 0, -1)),
        "marker_spawn_outside": replace(plan, mob_spawns=[(18, 4, 99)]),
        "team_purple": replace(plan, teams={"purple": plan.teams["red"]}),
        "team_none": replace(plan, teams={}),
        "team_no_pads": replace(
            plan, teams={"red": Team(pads=[], entry=(7, 4, 28))}
        ),
        "team_duplicate_pad": replace(
            plan,
            teams={
                "red": Team(
                    pads=[*plan.teams["red"].pads, plan.teams["red"].pads[0]],
                    entry=(7, 4, 28),
                )
            },
        ),
        "pad_solid": wf(plan, Fill((6, 4, 27), (6, 4, 27), STONE)),
        "pad_low_ceiling": wf(plan, Fill((6, 5, 27), (6, 5, 27), STONE)),
        "pad_floating": wf(plan, Fill((6, 3, 27), (6, 3, 27), AIR)),
        "entry_bad": replace(
            plan, teams={"red": Team(pads=plan.teams["red"].pads, entry=(7, 5, 28))}
        ),
        "spawn_hole": wf(plan, Fill((17, 3, 7), (17, 3, 7), AIR)),
        "spawn_low": wf(plan, Fill((19, 6, 9), (19, 6, 9), STONE)),
        "spawn_near_pads": replace(plan, mob_spawns=[(12, 4, 22)]),
        "capacity_teams": replace(plan, capacity=Capacity(2, 4, 5)),
        "capacity_pads": replace(plan, capacity=Capacity(1, 9, 5)),
        "capacity_no_spawns": replace(
            plan, capacity=Capacity(1, 4, 5), mob_spawns=[]
        ),
        "capacity_negative_mobs": replace(plan, capacity=Capacity(1, 4, -1)),
        "capacity_zero_per_team": replace(plan, capacity=Capacity(1, 0, 5)),
        "shell_top": wf(plan, Fill((12, 11, 12), (12, 11, 12), AIR)),
        "shell_side": wf(plan, Fill((0, 5, 12), (0, 5, 12), AIR)),
        "top_glass": wf(plan, Fill((12, 11, 12), (12, 11, 12), GLASS)),
        "inner_glass": wf(plan, Fill((12, 10, 12), (12, 11, 12), GLASS)),
        "roof_hole": wf(plan, Fill((12, 10, 12), (12, 11, 12), AIR)),
        "dark": replace(plan, fills=[f for f in plan.fills if f.block != LAMP]),
        "spectator_standing": replace(plan, spectator=(11, 6, 3)),
        "spectator_path": wf(plan, Fill((11, 5, 5), (11, 7, 5), AIR)),
        "spectator_sealed": wf(plan, Fill((10, 6, 5), (13, 7, 5), STONE)),
        "spectator_no_glass": wf(plan, Fill((10, 6, 5), (13, 7, 5), AIR)),
        "perch": wf(plan, Fill((12, 4, 15), (12, 5, 15), STONE)),
        "one_step": wf(plan, Fill((12, 4, 15), (12, 4, 15), STONE)),
        "pit": wf(plan, Fill((12, 2, 15), (14, 3, 17), AIR)),
        "sealed_off": wf(plan, Fill((2, 4, 24), (21, 9, 24), STONE)),
        "ravager_gate": wf(
            plan,
            Fill((2, 4, 20), (21, 9, 20), STONE),
            Fill((10, 4, 20), (10, 9, 20), AIR),
            Fill((10, 3, 20), (10, 3, 20), LAMP),
        ),
        "wide_gate": wf(
            plan,
            Fill((2, 4, 20), (21, 9, 20), STONE),
            Fill((9, 4, 20), (11, 9, 20), AIR),
        ),
        "split_clear": replace(
            plan,
            fills=[
                *ap.split_fill(Fill((0, 0, 0), (23, 11, 31), AIR), limit=2000),
                *plan.fills[1:],
            ],
        ),
        "split_clear_partial": replace(
            plan,
            fills=[
                *ap.split_fill(Fill((0, 0, 0), (23, 11, 31), AIR), limit=2000)[:-1],
                *plan.fills[1:],
            ],
        ),
    }
    for block in (
        "sand red_sand gravel white_concrete_powder anvil water lava oak_leaves wheat fire "
        "oak_door[half=lower] oak_trapdoor stone_button oak_pressure_plate redstone_wire "
        "redstone_lamp lever tnt red_bed chest barrel spawner white_carpet sandstone "
        "stone_bricks"
    ).split():
        out[f"banned_{block}"] = wf(plan, one(f"minecraft:{block}"))
    sign = Fill((5, 5, 5), (5, 5, 5), "minecraft:oak_wall_sign[facing=east]")
    button = Fill((6, 5, 5), (6, 5, 5), "minecraft:stone_button[face=wall,facing=east]")
    for name in ("lobby", "room"):
        out[f"wall_station_blocks_{name}"] = replace(
            plan, name=name, fills=[*plan.fills, sign, button]
        )
    out["standing_sign_lobby"] = replace(
        plan,
        name="lobby",
        fills=[*plan.fills, Fill((5, 5, 5), (5, 5, 5), "minecraft:oak_sign[rotation=4]")],
    )
    return out


def validator_cases() -> list[dict]:
    return [
        {"case": name, "plan": ap.to_dict(plan), "problems": ap.validate(plan)}
        for name, plan in validator_plans().items()
    ]


def split_cases() -> list[dict]:
    rows = []
    for frm, to, limit in (
        ((0, 0, 0), (99, 49, 99), 32768),
        ((0, 0, 0), (3, 3, 3), 32768),
        ((0, 0, 0), (23, 11, 31), 2000),
        ((5, 7, 9), (88, 3 + 60, 40), 1000),
        ((0, 0, 0), (88, 21, 96), 32768),
    ):
        fill = Fill(frm, to, STONE)
        rows.append(
            {
                "from": list(frm),
                "to": list(to),
                "limit": limit,
                "parts": [[list(p.frm), list(p.to)] for p in ap.split_fill(fill, limit)],
            }
        )
    return rows


def scatter_cases() -> list[dict]:
    rows = []
    for seed, count, radius, cx, cz in (
        (7, 70, 40, 44, 52),
        (11, 46, 38, 44, 52),
        (23, 18, 16, 44, 52),
        (1, 5, 3.5, 0, 0),
    ):
        rows.append(
            {
                "seed": seed,
                "count": count,
                "radius": radius,
                "cx": cx,
                "cz": cz,
                "points": [list(p) for p in designs._scatter_points(seed, count, radius, cx, cz)],
            }
        )
    return rows


def main() -> None:
    # the designs file is large (crash_site), so it is gzipped
    write("designs.json", {
        "function": "mclab.arena.designs.<design>(**params); plan.to_json; plan.validate",
        "cases": design_cases(),
    }, gz=True)
    write("lobby.json", lobby_facts())
    write("slots.json", {
        "function": "mclab.arena.world.origin_for(name, listed)",
        "cases": origin_cases(),
    })
    write("validator.json", {
        "function": "mclab.arena.plan.validate(plan); plan.to_dict(plan)",
        "cases": validator_cases(),
    }, gz=True)
    write("helpers.json", {
        "function": "mclab.arena.plan.split_fill; mclab.arena.designs._scatter_points",
        "split_fill": split_cases(),
        "scatter_points": scatter_cases(),
    })


if __name__ == "__main__":
    main()
