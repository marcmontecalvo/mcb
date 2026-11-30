"""Topics 1 (template) and 2 (states)."""

from __future__ import annotations

import common as c
from common import FIXTURES, fixture_name, load_build, pos, sha256, write

from mclab import build_plan as bp
from mclab import place_state
from mclab import schematic as sch

ROTATIONS = (0, 90, 180, 270)
FACES = ("up", "down", "north", "south", "east", "west")
FRACS = (0.25, 0.5, 0.75)

# States the existing tests use that no fixture palette holds, so the rules around
# water, plants, scaffolding, double slabs, farmland and the rest are pinned too.
EXTRA_STATES = [
    "minecraft:water[level=0]",
    "minecraft:water[level=3]",
    "minecraft:lava[level=0]",
    "minecraft:seagrass",
    "minecraft:tall_seagrass[half=lower]",
    "minecraft:kelp[age=0]",
    "minecraft:lily_pad",
    "minecraft:short_grass",
    "minecraft:tall_grass[half=lower]",
    "minecraft:vine[east=false,north=false,south=false,up=true,west=false]",
    "minecraft:snow[layers=2]",
    "minecraft:fern",
    "minecraft:oak_leaves[distance=4,persistent=false,waterlogged=false]",
    "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]",
    "minecraft:sand",
    "minecraft:gravel",
    "minecraft:dirt",
    "minecraft:grass_block[snowy=false]",
    "minecraft:farmland[moisture=0]",
    "minecraft:farmland[moisture=7]",
    "minecraft:dirt_path",
    "minecraft:flower_pot",
    "minecraft:potted_blue_orchid",
    "minecraft:potted_azalea_bush",
    "minecraft:oak_slab[type=bottom,waterlogged=false]",
    "minecraft:oak_slab[type=top,waterlogged=false]",
    "minecraft:oak_slab[type=double,waterlogged=false]",
    "minecraft:birch_slab[type=bottom,waterlogged=false]",
    "minecraft:oak_door[facing=south,half=lower,hinge=left,open=true,powered=false]",
    "minecraft:oak_door[facing=south,half=upper,hinge=left,open=true,powered=false]",
    "minecraft:oak_trapdoor[facing=north,half=bottom,open=true,powered=false]",
    "minecraft:oak_trapdoor[facing=north,half=top,open=false,powered=true]",
    "minecraft:wall_torch[facing=east]",
    "minecraft:torch",
    "minecraft:lantern[hanging=true,waterlogged=false]",
    "minecraft:lantern[hanging=false,waterlogged=false]",
    "minecraft:iron_chain[axis=y,waterlogged=false]",
    "minecraft:iron_chain[axis=x,waterlogged=false]",
    "minecraft:iron_bars",
    "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]",
    "minecraft:glass",
    "minecraft:hopper[enabled=true,facing=west]",
    "minecraft:hopper[enabled=true,facing=down]",
    "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
    "minecraft:oak_stairs[facing=north,half=top,shape=inner_left,waterlogged=false]",
    "minecraft:stripped_birch_log[axis=z]",
    "minecraft:oak_log[axis=x]",
    "minecraft:oak_sign[rotation=4]",
    "minecraft:oak_fence[north=true,east=false,south=false,west=false]",
    "minecraft:rail[shape=north_east]",
    "minecraft:rail[shape=ascending_east]",
    "minecraft:powered_rail[powered=true,shape=north_south,waterlogged=false]",
    "minecraft:chest[facing=north,type=left,waterlogged=false]",
    "minecraft:chest[foo=bar]",
    "minecraft:red_bed[facing=east,occupied=false,part=head]",
    "minecraft:red_bed[facing=east,occupied=false,part=foot]",
    "minecraft:white_candle[candles=3,lit=false,waterlogged=false]",
    "minecraft:sea_pickle[pickles=2,waterlogged=true]",
    "minecraft:piston_head[facing=up,short=false,type=normal]",
    "minecraft:bubble_column[drag=true]",
    "minecraft:fire[age=0,east=false,north=false,south=false,up=false,west=false]",
    "minecraft:bedrock",
    "minecraft:cave_air",
    "minecraft:void_air",
    "minecraft:chiseled_bookshelf[facing=north,slot_0_occupied=true,slot_1_occupied=false,"
    "slot_2_occupied=false,slot_3_occupied=false,slot_4_occupied=false,slot_5_occupied=false]",
    "minecraft:cobblestone_wall[east=low,north=none,south=none,up=true,waterlogged=false,west=none]",
    "minecraft:oak_log",
    "minecraft:stone",
]

OPEN_TARGET = (
    "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]"
)


def template_topic(blocks):
    for path in FIXTURES:
        name = fixture_name(path)
        build = load_build(path)
        schem = sch.from_build_json(build)
        sx, sy, sz = schem.size
        cells = []
        for y in range(sy):
            for z in range(sz):
                for x in range(sx):
                    cells.append([x, y, z, schem.state_at(x, y, z)])
        parsed = {
            "fixture": name,
            "source_file": f"tests/fixtures/schematics/{path.name}",
            "source_sha256": sha256(path),
            "from_build_json": {
                "schema": build["schema"],
                "name": schem.name,
                "source": schem.source,
                "data_version": schem.data_version,
                "size": list(schem.size),
                "palette": list(schem.palette),
                "index_order": "cells[i] has x = i % sx, z = (i // sx) % sz, y = i // (sx*sz): "
                "index (y*sz+z)*sx+x, the uint16 little-endian palette index at that slot",
                "palette_indices": list(schem.cells),
                "cells": cells,
                "materials": build.get("materials"),
                "flags": build.get("flags"),
            },
        }
        transforms = []
        for rotation in ROTATIONS:
            for mirror in (False, True):
                t = bp.Template.from_build(build, (0, 0, 0), rotation, mirror)
                transforms.append(
                    {
                        "origin": [0, 0, 0],
                        "rotation": rotation,
                        "mirror": mirror,
                        "size": list(t.size),
                        "name": t.name,
                        "cell_order": "dict insertion order of Template.cells: source y, then z, then x",
                        "cells": [[*pos(p), s] for p, s in t.cells.items()],
                    }
                )
        # a real origin: only offsets differ, pinned for one rotation and the mirror
        origin = (-21, 64, 58)
        t = bp.Template.from_build(build, origin, 90, True)
        transforms.append(
            {
                "origin": list(origin),
                "rotation": 90,
                "mirror": True,
                "size": list(t.size),
                "name": t.name,
                "cell_order": "as above",
                "cells": [[*pos(p), s] for p, s in t.cells.items()],
            }
        )
        palette_rows = []
        for state in schem.palette:
            for rotation in ROTATIONS:
                for mirror in (False, True):
                    palette_rows.append(
                        [state, rotation, mirror, bp.transform_state(state, rotation // 90, mirror)]
                    )
        parsed["transforms"] = transforms
        parsed["transform_state_rows"] = {
            "columns": ["state", "rotation_degrees", "mirror", "result"],
            "rows": palette_rows,
        }
        write("template", name, parsed, depth=3)

    # transform_state over states no fixture holds, every quarter turn
    rows = []
    extra = [
        "minecraft:oak_stairs[facing=north,half=bottom,shape=inner_left]",
        "minecraft:oak_stairs[facing=east,half=bottom,shape=outer_right]",
        "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]",
        "minecraft:oak_door[facing=east,half=upper,hinge=right,open=true,powered=false]",
        "minecraft:oak_log[axis=x]",
        "minecraft:oak_log[axis=y]",
        "minecraft:oak_log[axis=z]",
        *(f"minecraft:oak_sign[rotation={r}]" for r in range(16)),
        "minecraft:oak_fence[north=true,east=false,south=false,west=false]",
        "minecraft:oak_fence[north=false,east=true,south=true,west=false]",
        "minecraft:cobblestone_wall[east=low,north=tall,south=none,up=true,waterlogged=false,west=none]",
        "minecraft:glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]",
        "minecraft:rail[shape=north_east]",
        "minecraft:rail[shape=north_south]",
        "minecraft:rail[shape=east_west]",
        "minecraft:rail[shape=south_west]",
        "minecraft:rail[shape=south_east]",
        "minecraft:rail[shape=north_west]",
        "minecraft:rail[shape=ascending_north]",
        "minecraft:rail[shape=ascending_east]",
        "minecraft:rail[shape=ascending_south]",
        "minecraft:rail[shape=ascending_west]",
        "minecraft:detector_rail[powered=false,shape=east_west,waterlogged=false]",
        "minecraft:chest[facing=north,type=left,waterlogged=false]",
        "minecraft:chest[facing=east,type=right,waterlogged=false]",
        "minecraft:chest[foo=bar]",
        "minecraft:wall_torch[facing=west]",
        "minecraft:hopper[enabled=true,facing=down]",
        "minecraft:hopper[enabled=true,facing=north]",
        "minecraft:red_bed[facing=south,occupied=false,part=foot]",
        "minecraft:oak_trapdoor[facing=south,half=top,open=true,powered=false]",
        "minecraft:oak_wall_sign[facing=north,waterlogged=false]",
        "minecraft:oak_planks",
        "minecraft:air",
    ]
    for state in extra:
        for rotation in ROTATIONS:
            for mirror in (False, True):
                rows.append([state, rotation, mirror, bp.transform_state(state, rotation // 90, mirror)])
    errors = []
    for rotation in (45, -90, 360, 1):
        try:
            bp.Template.from_build(load_build(FIXTURES[0]), (0, 0, 0), rotation)
            errors.append({"call": "Template.from_build", "rotation": rotation, "raises": None})
        except Exception as e:  # noqa: BLE001
            errors.append({"call": "Template.from_build", "rotation": rotation,
                           "raises": type(e).__name__, "message": str(e)})
    good = load_build(FIXTURES[-1])
    bad_builds = {
        "schema_2": {**good, "schema": 2},
        "size_mismatch": {**good, "size": [good["size"][0] + 1, *good["size"][1:]]},
        "palette_0_not_air": {**good, "palette": ["minecraft:stone", *good["palette"][1:]]},
        "empty_palette": {**good, "palette": []},
        "index_outside_palette": {**good, "palette": good["palette"][:1]},
    }
    for label, bad in bad_builds.items():
        try:
            sch.from_build_json(bad)
            errors.append({"call": "schematic.from_build_json", "case": label, "raises": None})
        except Exception as e:  # noqa: BLE001
            errors.append({"call": "schematic.from_build_json", "case": label,
                           "raises": type(e).__name__, "message": str(e)})
    write(
        "template",
        "transform_state_extra",
        {
            "function": "mclab.build_plan.transform_state(state: str, quarter_turns: int, mirror: bool) -> str",
            "columns": ["state", "rotation_degrees", "mirror", "result"],
            "rows": rows,
            "errors": errors,
        },
        depth=2,
    )


def classify_rows(state, blocks):
    """For each property of the state, every other allowed value: is it the same block
    for the diff, and what is it as a current block under this target."""
    ident, props = bp.parse_state(state)
    allowed = (blocks.get(ident) or {}).get("properties") or {}
    rows = []
    for key in sorted(props):
        values = list(allowed.get(key, ())) or [v for v in ("true", "false")]
        for v in values:
            if v == props[key]:
                continue
            cur = sch.format_state(ident, {**props, key: v})
            rows.append(
                [key, v, cur, bp._same(state, cur, bp.DEFAULT_IGNORE),
                 bp._classify(state, cur, bp.DEFAULT_IGNORE, False)]
            )
    return rows


def states_topic(blocks):
    seen: dict[str, list[str]] = {}
    for path in FIXTURES:
        for state in sch.from_build_json(load_build(path)).palette:
            seen.setdefault(state, []).append(fixture_name(path))
    for state in EXTRA_STATES:
        seen.setdefault(state, [])
    currents = [
        "minecraft:air", "minecraft:cave_air", "minecraft:water[level=0]", "minecraft:lava[level=0]",
        "minecraft:short_grass", "minecraft:snow[layers=1]", "minecraft:vine", "minecraft:dirt",
        "minecraft:stone", "minecraft:flower_pot", "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]",
        "minecraft:oak_slab[type=bottom,waterlogged=false]", "minecraft:oak_slab[type=top,waterlogged=false]",
        "minecraft:grass_block[snowy=false]", None,
    ]
    rows = []
    for state in sorted(seen):
        ident, props = bp.parse_state(state)
        facts = blocks.get(ident) or {}
        item = bp.item_for_state(state, blocks)
        items, flag = sch.state_materials(state, blocks)
        kind = bp._support_kind(ident, props, facts)
        sup = bp._support_cell(kind, props, (0, 0, 0)) if kind else None
        skip = set(bp._ignored(ident, bp.DEFAULT_IGNORE))
        if props.get("half") == "upper":
            skip |= {"open"}
        use_rows = []
        for cur in [*currents[:-1]]:
            use_rows.append([cur, *bp._use_item(state, cur, bp.DEFAULT_IGNORE)])
        # the matching "other open value" for doors/trapdoors, plus potted plants on a pot
        if props.get("open") in ("true", "false"):
            flip = "false" if props["open"] == "true" else "true"
            cur = sch.format_state(ident, {**props, "open": flip})
            use_rows.append([cur, *bp._use_item(state, cur, bp.DEFAULT_IGNORE)])
        click = {
            face: [place_state.click_gives(state, face, f) for f in FRACS] for face in FACES
        }
        rows.append(
            {
                "state": state,
                "fixtures": seen[state],
                "ident": ident,
                "properties": props,
                "facts": c.facts_for(blocks, [ident]).get(ident),
                "is_air": ident in bp.AIR,
                "is_fluid": ident in bp.FLUIDS,
                "is_replaceable": ident in bp.REPLACEABLE,
                "is_wet": bp.is_wet(state),
                "is_structure": bp.is_structure(state),
                "is_detail": bp.is_detail(state),
                "is_door": bp._is_door(state),
                "is_glazing": bp._glazing(state),
                "is_scaffolding": ident == "minecraft:scaffolding",
                "is_solid": bp._is_solid(state, blocks),
                "sturdy_up": bp._sturdy_up(state, blocks),
                "template_passable": bp._template_passable(state, blocks),
                "template_passable_no_facts": bp._template_passable(state, None),
                "support_kind": kind,
                "support_cell_offset": list(sup) if sup else None,
                "gravity": bool(facts.get("gravity")),
                "needs_support_fact": facts.get("needs_support"),
                "item_for_state": list(item) if item else None,
                "cost": bp._cost(state, blocks),
                "state_materials": {"items": dict(items), "flag": flag},
                "place_state": bp._place_state(state),
                "ignored_properties": sorted(skip),
                "same_as_self": bp._same(state, state, bp.DEFAULT_IGNORE),
                "classify_vs_current": [
                    [cur, bp._classify(state, cur, bp.DEFAULT_IGNORE, False),
                     bp._classify(state, cur, bp.DEFAULT_IGNORE, True)]
                    for cur in currents
                ],
                "classify_columns": ["current", "keep_existing=false", "keep_existing=true"],
                "classify_vs_other_property_values": {
                    "columns": ["property", "value", "current", "same", "classify"],
                    "rows": classify_rows(state, blocks),
                },
                "use_item": {"columns": ["current", "use_fixes_it", "item_to_hold"], "rows": use_rows},
                "click_gives": {"fractions": list(FRACS), "faces": click},
                "half_of_double_vs": {
                    cur: bp._half_of_double(state, cur)
                    for cur in ("minecraft:oak_slab[type=bottom,waterlogged=false]",
                                "minecraft:oak_slab[type=top,waterlogged=false]",
                                "minecraft:oak_slab[type=bottom,waterlogged=true]",
                                "minecraft:birch_slab[type=bottom,waterlogged=false]")
                } if props.get("type") == "double" else None,
            }
        )
    write(
        "states",
        "states",
        {
            "block_facts_source": "knowledge/26.3-446ec6bbd497/blocks.json via companion_jobs.load_vanilla_pack().blocks "
            "(the pack run-build.py uses); 'facts' keeps only the keys the planner reads",
            "constants": {
                "AIR": sorted(bp.AIR),
                "FLUIDS": sorted(bp.FLUIDS),
                "REPLACEABLE": sorted(bp.REPLACEABLE),
                "WATER_PLANTS": sorted(bp.WATER_PLANTS),
                "POT": bp.POT,
                "TOOL_USES": bp.TOOL_USES,
                "TOOL_BASES": sorted(bp.TOOL_BASES),
                "SCAFFOLD_ITEMS": list(bp.SCAFFOLD_ITEMS),
                "FILL_ITEM": bp.FILL_ITEM,
                "DETAIL_WORDS": list(bp.DETAIL_WORDS),
                "DEFAULT_IGNORE": [[sfx, sorted(p)] for sfx, p in bp.DEFAULT_IGNORE],
                "ORDERS": list(bp.ORDERS),
                "MAX_SCAFFOLD_DEPTH": bp.MAX_SCAFFOLD_DEPTH,
                "MAX_TOWER": bp.MAX_TOWER,
                "ZONE": bp.ZONE,
                "RING": bp.RING,
                "FLOOR_SHARE": bp.FLOOR_SHARE,
                "WORK_REACH": bp.WORK_REACH,
                "GLAZING_RISE": bp.GLAZING_RISE,
                "EXIT_DROP": bp.EXIT_DROP,
                "schematic._NO_ITEM": dict(sch._NO_ITEM),
                "schematic._ITEM_OF": dict(sch._ITEM_OF),
                "schematic._COUNT_PROP": dict(sch._COUNT_PROP),
                "schematic._POTTED_PLANT": dict(sch._POTTED_PLANT),
                "schematic._HOW": dict(sch._HOW),
                "schematic._WALL_ITEM_regex": sch._WALL_ITEM.pattern,
                "schematic._LOWER_HALF_regex": sch._LOWER_HALF.pattern,
            },
            "functions": [
                "mclab.build_plan.is_structure(state)", "is_detail(state)", "_is_door(state)", "_glazing(state)",
                "is_wet(state)", "_is_solid(state, blocks)", "_sturdy_up(state, blocks)",
                "_template_passable(state, blocks)", "_support_kind(ident, props, facts)",
                "_support_cell(kind, props, pos)", "item_for_state(state, blocks)", "_cost(state, blocks)",
                "_place_state(state)", "_ignored(ident, ignore)", "_same(target, current, ignore)",
                "_use_item(target, current, ignore)", "_classify(target, current, ignore, keep_existing)",
                "_half_of_double(target, current)", "mclab.schematic.state_materials(state, blocks)",
                "mclab.place_state.click_gives(state, face, frac_y)",
            ],
            "rows": rows,
        },
        depth=2,
    )


def main():
    blocks = c.blocks_pack().blocks
    template_topic(blocks)
    states_topic(blocks)


if __name__ == "__main__":
    main()
