"""Schematic files -> the MCB build file (docs/KNOWLEDGE_PACK_FORMAT.md, "Build file").

Litematica (.litematic) is read today. Sponge .schem and vanilla structure .nbt
can be added as further ``_read_*`` functions that return a ``Schematic``.
"""

import base64
import gzip
import json
import math
import re
from collections import Counter
from dataclasses import dataclass, field, replace
from pathlib import Path

from mclab import block_data, entity_data, nbt, tend, terrain, tree_shapes

AIR = "minecraft:air"
_AIR_IDS = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"}
PLAIN_CELLS = 32_768  # a build file with more has its blocks packed (schema 2)
TREES = ("grown", "drawn")  # how close the trees of a build are to the schematic's


@dataclass(frozen=True)
class Schematic:
    """size is (x, y, z); cells[(y * size_z + z) * size_x + x] indexes palette."""

    name: str
    source: str
    data_version: int | None
    size: tuple[int, int, int]
    palette: tuple[str, ...]  # state strings, entry 0 is minecraft:air
    cells: tuple[int, ...]
    # cell index -> what it holds, says or shows beyond its state (mclab.block_data)
    data: dict[int, dict] = field(default_factory=dict)
    # frames, paintings, stands and carts (mclab.entity_data)
    entities: tuple[dict, ...] = ()
    lost: tuple[dict, ...] = ()  # flags for what cannot be carried over
    # what a survival build grows instead of copying (mclab.tree_shapes)
    trees: tuple[dict, ...] = ()

    def state_at(self, x: int, y: int, z: int) -> str:
        sx, sy, sz = self.size
        if not (0 <= x < sx and 0 <= y < sy and 0 <= z < sz):
            raise IndexError((x, y, z))
        return self.palette[self.cells[(y * sz + z) * sx + x]]


# ---------------------------------------------------------------- states


def format_state(name: str, properties: dict | None) -> str:
    if not properties:
        return name
    inner = ",".join(f"{k}={properties[k]}" for k in sorted(properties))
    return f"{name}[{inner}]"


def parse_state(state: str) -> tuple[str, dict[str, str]]:
    name, _, rest = state.partition("[")
    props = dict(p.split("=", 1) for p in rest.rstrip("]").split(",") if p)
    return name, props


# ------------------------------------------------------------ litematica


def unpack_bits(longs: list[int], bits: int, count: int) -> list[int]:
    """LitematicaBitArray: entries are packed back to back and may span two longs."""
    mask = (1 << bits) - 1
    words = [v & 0xFFFFFFFFFFFFFFFF for v in longs]
    out = []
    for i in range(count):
        start = i * bits
        first, shift = start >> 6, start & 63
        value = words[first] >> shift
        if shift + bits > 64:
            value |= words[first + 1] << (64 - shift)
        out.append(value & mask)
    return out


def _vec(tag: dict) -> tuple[int, int, int]:
    return tag["x"], tag["y"], tag["z"]


def _read_region(region: dict):
    """Return (min_corner, abs_size, palette_states, indices) for one region."""
    pos, size = _vec(region["Position"]), _vec(region["Size"])
    # A negative size extends from Position toward negative coordinates.
    corner = tuple(p + (s + 1 if s < 0 else 0) for p, s in zip(pos, size, strict=True))
    dims = tuple(abs(s) for s in size)
    palette = [
        format_state(e["Name"], e.get("Properties"))
        for e in region["BlockStatePalette"]
    ]
    bits = max(2, math.ceil(math.log2(len(palette)))) if len(palette) > 1 else 2
    count = dims[0] * dims[1] * dims[2]
    return corner, dims, palette, unpack_bits(region["BlockStates"], bits, count)


def _canonical(state: str) -> str:
    return AIR if parse_state(state)[0] in _AIR_IDS else state


def load_litematic(path) -> Schematic:
    root = nbt.load(path)
    version = root.get("Version")
    if version not in (5, 6, 7):
        raise ValueError(f"unsupported litematic version {version}")
    tags = list(root["Regions"].values())
    regions = [_read_region(r) for r in tags]
    if not regions:
        raise ValueError("litematic has no regions")
    low = tuple(min(c[a] for c, *_ in regions) for a in range(3))
    high = tuple(max(c[a] + d[a] for c, d, *_ in regions) for a in range(3))
    sx, sy, sz = (high[a] - low[a] for a in range(3))
    palette = [AIR]
    lookup = {AIR: 0}
    cells = [0] * (sx * sy * sz)
    for corner, dims, states, indices in regions:
        remap = []
        for state in map(_canonical, states):
            remap.append(lookup.setdefault(state, len(palette)))
            if remap[-1] == len(palette):
                palette.append(state)
        ox, oy, oz = (corner[a] - low[a] for a in range(3))
        n = 0
        for y in range(dims[1]):
            for z in range(dims[2]):
                base = ((oy + y) * sz + oz + z) * sx + ox
                for x in range(dims[0]):
                    cells[base + x] = remap[indices[n]]
                    n += 1
    if len(palette) > 0xFFFF:
        raise ValueError("palette too large for uint16 indices")
    data, lost, entities, left = {}, Counter(), [], Counter()
    for (corner, *_), tag in zip(regions, tags, strict=True):
        origin = tuple(p - lo for p, lo in zip(_vec(tag["Position"]), low, strict=True))
        placed, flags = entity_data.read_entities(
            tag.get("Entities", []), origin, (sx, sy, sz), lambda c: palette[cells[c]]
        )
        entities += placed
        for flag in flags:
            left[(flag["state"], flag["reason"], flag["how"])] += flag["count"]
        for tile in tag.get("TileEntities", []):  # from the region's lowest corner
            x, y, z = (
                t + c - lo for t, c, lo in zip(_vec(tile), corner, low, strict=True)
            )
            cell = (y * sz + z) * sx + x
            entry, flags = block_data.read_tile(palette[cells[cell]], tile)
            if entry:
                data[cell] = entry
            for flag in flags:
                lost[(flag["state"], flag["reason"], flag["how"])] += flag["count"]
    meta = root.get("Metadata", {})
    return Schematic(
        name=meta.get("Name") or Path(path).stem,
        source=Path(path).name,
        data_version=root.get("MinecraftDataVersion"),
        size=(sx, sy, sz),
        palette=tuple(palette),
        cells=tuple(cells),
        data=data,
        entities=tuple(entities),
        lost=tuple(
            {"state": state, "count": n, "reason": reason, "how": how}
            for flags in (lost, left)
            for (state, reason, how), n in sorted(flags.items())
        ),
    )


def load_schematic(path) -> Schematic:
    if Path(path).suffix.lower() == ".litematic":
        return load_litematic(path)
    raise ValueError("only .litematic is supported (Sponge .schem / .nbt not yet)")


# ------------------------------------------------------------- materials

_NO_ITEM = {
    "minecraft:piston_head": "pistons are placed, not built",
    "minecraft:moving_piston": "transient block",
    "minecraft:end_portal": "no item; unbuildable",
    "minecraft:end_gateway": "no item; unbuildable",
    "minecraft:bubble_column": "created by soul sand/magma under water",
}
# Built-in fallback when no blocks.json: block id -> item id (when they differ).
_ITEM_OF = {
    "redstone_wire": "redstone",
    "tripwire": "string",
    "wheat": "wheat_seeds",
    "carrots": "carrot",
    "potatoes": "potato",
    "beetroots": "beetroot_seeds",
    "melon_stem": "melon_seeds",
    "pumpkin_stem": "pumpkin_seeds",
    "cocoa": "cocoa_beans",
    "sweet_berry_bush": "sweet_berries",
    "kelp_plant": "kelp",
    "tall_seagrass": "seagrass",
    "bamboo_sapling": "bamboo",
    "cave_vines": "glow_berries",
    "cave_vines_plant": "glow_berries",
    "weeping_vines_plant": "weeping_vines",
    "twisting_vines_plant": "twisting_vines",
    "water_cauldron": "cauldron",
    "lava_cauldron": "cauldron",
    "powder_snow_cauldron": "cauldron",
    "redstone_ore": "redstone_ore",
    "lit_redstone_ore": "redstone_ore",
    "water": "water_bucket",
    "lava": "lava_bucket",
    "farmland": "dirt",
    "dirt_path": "dirt",
}
_WALL_ITEM = re.compile(
    r"(^|_)wall_(?=(torch|sign|hanging_sign|banner|head|skull|fan)$)"
)
_LOWER_HALF = re.compile(
    r"_door$|^(tall_grass|large_fern|sunflower|lilac|rose_bush|peony|tall_seagrass|pitcher_plant)$"
)
_POTTED_PLANT = {"azalea_bush": "azalea", "flowering_azalea_bush": "flowering_azalea"}
_HOW = {
    "farmland": "use hoe on dirt",
    "dirt_path": "use shovel on grass_block or dirt",
}


_UNKNOWN = "not a block of the pack's game version: a mod's, or a resource pack's?"

# Block ids the game itself renamed; it upgrades them when it loads an older file.
_RENAMED = {
    "minecraft:grass_path": "minecraft:dirt_path",  # 1.17
    "minecraft:grass": "minecraft:short_grass",  # 1.20.3
    "minecraft:chain": "minecraft:iron_chain",  # 1.21.9
}


def upgrade_ids(schem: Schematic, blocks: dict) -> tuple[Schematic, dict[str, str]]:
    """Rename the ids the game renamed since the schematic was saved, as the game
    does on load: only an id the pack no longer has, to one it does. Returns the
    schematic and the renames made (old id -> new id)."""
    upgraded, renamed = _rename_blocks(
        schem,
        lambda name: (
            _RENAMED.get(name)
            if name not in blocks and _RENAMED.get(name) in blocks
            else None
        ),
    )
    applies = {o: n for o, n in _RENAMED.items() if o not in blocks and n in blocks}
    data = {c: block_data.rename_items(d, applies) for c, d in schem.data.items()}
    entities = tuple(entity_data.rename_entity(e, applies) for e in schem.entities)
    return replace(upgraded, data=data, entities=entities), renamed


def wax_copper(schem: Schematic, blocks: dict) -> tuple[Schematic, dict[str, str]]:
    """Bare copper turns darker by itself, so what is to look as drawn is built of the
    waxed block. Fully oxidized copper has no further to go and stays as it is. Returns
    the schematic and what was waxed (bare id -> waxed id)."""

    def wax(name):
        waxed = "minecraft:waxed_" + name.removeprefix("minecraft:")
        done = name.startswith("minecraft:oxidized_")
        return waxed if waxed in blocks and not done else None

    used = {parse_state(schem.palette[i])[0] for i in set(schem.cells)}
    if not any(map(wax, used)):
        return schem, {}
    out, waxed = _rename_blocks(schem, wax)
    data = {
        # what a block is placed from is waxed with it, not what lies in a chest
        c: {**d, "item": block_data.renamed_key(d["item"], waxed)} if "item" in d else d
        for c, d in schem.data.items()
    }
    return replace(out, data=data), waxed


def _rename_blocks(schem: Schematic, new_name) -> tuple[Schematic, dict[str, str]]:
    """The schematic with ``new_name(id)`` for every block id that gives one, and the
    renames made."""
    renamed = {}
    lookup: dict[str, int] = {}
    remap = []
    for state in schem.palette:
        name, props = parse_state(state)
        new = new_name(name)
        if new:
            renamed[name] = new
            state = format_state(new, props)
        remap.append(lookup.setdefault(state, len(lookup)))
    if not renamed:
        return schem, {}
    cells = tuple(remap[c] for c in schem.cells)
    return replace(schem, palette=tuple(lookup), cells=cells), dict(
        sorted(renamed.items())
    )


def _item_for(name: str, blocks: dict | None) -> str | None:
    """Item id (with namespace) for a block id; None if the pack says no item."""
    short = name.removeprefix("minecraft:")
    if blocks is not None and name in blocks:
        return blocks[name].get("item")
    short = _WALL_ITEM.sub(r"\1", short)
    return "minecraft:" + _ITEM_OF.get(short, short)


def state_materials(state: str, blocks: dict | None = None):
    """Return (items: Counter, flag: dict|None) for ONE cell of this state."""
    name, props = parse_state(state)
    short = name.removeprefix("minecraft:")
    items: Counter = Counter()
    if name in _AIR_IDS or name == terrain.VOID:
        return items, None
    if blocks is not None and name not in blocks:
        return items, {"reason": "unknown_block", "how": _UNKNOWN}
    if name in _NO_ITEM:
        return items, {"reason": "no_item", "how": _NO_ITEM[name]}
    tended = tend.cost(short, props)
    if tended is not None:  # planted, stacked, lit or struck: what all of that takes
        first, more = tended
        if first is None:
            return items, None
        item = _item_for("minecraft:" + first, blocks)
        if item is None:
            return items, {"reason": "no_item", "how": "no item for this block"}
        items[item] += 1
        for other, n in more.items():
            items[item if other == first else "minecraft:" + other] += n
        return items, None
    if short in ("water", "lava"):  # only source blocks hold a bucket
        if props.get("level", "0") == "0":
            items["minecraft:" + _ITEM_OF[short]] += 1
        return items, None
    if props.get("half") == "upper" and _LOWER_HALF.search(short):
        return items, None
    if props.get("part") == "head" and short.endswith("_bed"):
        return items, None
    if short.startswith("potted_"):  # Litematica counts the pot and the plant
        plant = _POTTED_PLANT.get(short[7:], short[7:])
        items["minecraft:flower_pot"] += 1
        items["minecraft:" + plant] += 1
        return items, None
    item = _item_for(name, blocks)
    flag = None
    if item is None:
        return items, {"reason": "no_item", "how": "no item for this block"}
    if short in _HOW:  # farmland / dirt_path: counts dirt, but cannot be placed
        item = "minecraft:dirt"
        flag = {"reason": "no_item", "how": _HOW[short]}
    count = 1
    if props.get("type") == "double" and short.endswith("_slab"):
        count = 2
    items[item] += count
    return items, flag


def _short(state: str) -> tuple[str, dict[str, str]]:
    name, props = parse_state(state)
    return name.removeprefix("minecraft:"), props


def material_list(schem: Schematic, blocks_json: dict | None = None):
    """Return (materials Counter, flags list) for the whole schematic."""
    blocks = blocks_json.get("blocks") if blocks_json else None
    uses = Counter(schem.cells)
    grown: Counter = Counter()
    for tree in schem.trees:  # a sapling and bone meal instead of its logs and leaves
        uses.subtract(schem.cells[c] for c in (tree["cell"], *tree["cells"]))
        grown[f"minecraft:{tree['kind']}_sapling[grown=true]"] += 1
    materials: Counter = Counter()
    flags = []
    for index, cells in sorted(uses.items()):
        items, flag = state_materials(schem.palette[index], blocks)
        for item, per_cell in items.items():
            materials[item] += per_cell * cells
        if flag:
            flags.append({"state": schem.palette[index], "count": cells, **flag})
    struck = sum(
        n
        for index, n in uses.items()
        if n and tend.strikes(*_short(schem.palette[index]))
    )
    if struck:
        materials[tend.FLINT] += math.ceil(struck / tend.FLINT_USES)
    for sapling, n in grown.items():
        for item, each in state_materials(sapling, blocks)[0].items():
            materials[item] += each * n
    for data in schem.data.values():
        materials.update(block_data.data_materials(data))
        if "item" in data:  # placed from this one instead of a plain one
            materials[data["item"]] += 1
            materials[block_data.item_id(data["item"])] -= 1
    for entity in schem.entities:
        materials.update(entity_data.entity_materials(entity))
    materials.update(entity_data.lead_for(schem.entities))
    return +materials, flags + list(schem.lost)


# ------------------------------------------------------------- build.json


def to_build_json(
    schem: Schematic, blocks_json: dict | None = None, renamed: dict | None = None
) -> dict:
    materials, flags = material_list(schem, blocks_json)
    raw = b"".join(c.to_bytes(2, "little") for c in schem.cells)
    # small files stay plain, so that a diff of them says something
    packed = len(schem.cells) > PLAIN_CELLS or terrain.VOID in schem.palette
    if packed:
        raw = gzip.compress(raw, 9, mtime=0)
    items: dict[str, int] = {}
    data = block_data.pack(schem.data, items)
    entities = entity_data.pack(schem.entities, items)
    extra = {"items": list(items)} if data or entities else {}
    if data:
        extra["data"] = data
    if entities:
        extra["entities"] = entities
    if schem.trees:
        extra["trees"] = [dict(t) for t in schem.trees]
    if renamed:
        extra["renamed"] = renamed
    return {
        "schema": 2 if packed else 1,
        "name": schem.name,
        "source": schem.source,
        "data_version": schem.data_version,
        "size": list(schem.size),
        "palette": list(schem.palette),
        "blocks": base64.b64encode(raw).decode("ascii"),
        "materials": dict(sorted(materials.items(), key=lambda kv: (-kv[1], kv[0]))),
        "flags": flags,
        **extra,
    }


def from_build_json(data: dict) -> Schematic:
    if data.get("schema") not in (1, 2):
        raise ValueError("unsupported build file schema")
    raw = base64.b64decode(data["blocks"])
    if data["schema"] == 2:
        raw = gzip.decompress(raw)
    sx, sy, sz = data["size"]
    if len(raw) != 2 * sx * sy * sz:
        raise ValueError("build file block data does not match its size")
    palette = tuple(data["palette"])
    if not palette or palette[0] != AIR:
        raise ValueError("build file palette entry 0 must be minecraft:air")
    cells = tuple(
        int.from_bytes(raw[i : i + 2], "little") for i in range(0, len(raw), 2)
    )
    if cells and max(cells) >= len(palette):
        raise ValueError("build file block index outside the palette")
    return Schematic(
        name=data.get("name", ""),
        source=data.get("source", ""),
        data_version=data.get("data_version"),
        size=(sx, sy, sz),
        palette=palette,
        cells=cells,
        data=block_data.unpack(data, len(cells)),
        entities=entity_data.unpack(data, len(cells)),
        trees=tuple(data.get("trees", ())),
    )


def materials_of(build: dict, knowledge) -> dict[str, int]:
    """A build file's own ``materials`` when it lists them, else the material list of
    its blocks over ``knowledge.blocks``."""
    if build.get("materials"):
        return dict(build["materials"])
    counts, _ = material_list(from_build_json(build), {"blocks": knowledge.blocks})
    return dict(counts)


def with_trees(schem: Schematic) -> Schematic:
    """The same with the trees listed that a survival build grows from a sapling."""
    sx, sy, sz = schem.size
    ids = [parse_state(s)[0] for s in schem.palette]
    logs = {i for i, name in enumerate(ids) if name.endswith("_log")}

    def at(x, y, z):
        if not (0 <= x < sx and 0 <= y < sy and 0 <= z < sz):
            return None
        return ids[schem.cells[(y * sz + z) * sx + x]]

    starts = (
        (i % sx, i // (sx * sz), i // sx % sz)
        for i, state in enumerate(schem.cells)
        if state in logs
    )
    return replace(schem, trees=tuple(tree_shapes.find_trees(schem.size, at, starts)))


def leave_ground(schem: Schematic, flags: str) -> Schematic:
    """The schematic with the cells ``flags`` marks (``terrain.left_out``) left as they
    are in the world, but for those that hold or carry something, and the soil a tree is
    to grow on."""
    layer = schem.size[0] * schem.size[2]
    entities, wild = [], Counter()
    for entity in schem.entities:
        # an animal on the hill was there before the build, as the hill's trees were
        own = below = entity["cell"]
        while below >= layer and (
            below == own or schem.palette[schem.cells[below]] == AIR
        ):
            below -= layer
        if entity.get("alive") and "1" in (flags[own], flags[below]):
            wild[entity["type"]] += 1
        else:
            entities.append(entity)
    held = {*schem.data, *(e["cell"] for e in entities)}
    trees = tuple(t for t in schem.trees if flags[t["cell"]] == "0")
    held |= {t["cell"] - layer for t in trees}
    void = len(schem.palette)
    cells = tuple(
        void if f == "1" and i not in held else c
        for i, (c, f) in enumerate(zip(schem.cells, flags, strict=True))
    )
    how = "it lived on the ground that is left out: --ground keep brings it"
    return replace(
        schem,
        palette=(*schem.palette, terrain.VOID),
        cells=cells,
        trees=trees,
        entities=tuple(entities),
        lost=schem.lost
        + tuple(
            {"state": kind, "count": n, "reason": "on_the_ground", "how": how}
            for kind, n in sorted(wild.items())
        ),
    )


def convert(
    path, output=None, knowledge=None, ground="auto", trees: str = "grown"
) -> dict:
    """Convert a schematic file; write the build file when output is given.

    ``ground``: "keep" builds the ground the schematic was cut out with too, "leave"
    leaves it out, "auto" leaves it out when it is a whole hill.
    ``trees``: "grown" lists the trees a survival build grows from a sapling, about as
    they are drawn; "drawn" has every one of them built block by block."""
    if trees not in TREES:
        raise ValueError(f"trees must be one of {', '.join(TREES)}")
    schem, blocks_json, renamed, waxed = load_schematic(path), None, {}, {}
    if knowledge:
        blocks_json = json.loads((Path(knowledge) / "blocks.json").read_text("utf-8"))
        schem, renamed = upgrade_ids(schem, blocks_json["blocks"])
        schem, waxed = wax_copper(schem, blocks_json["blocks"])
    if trees == "grown":
        schem = with_trees(schem)
    found = None if ground == "keep" else terrain.left_out(schem)
    if found and (ground == "leave" or terrain.is_hill(schem, *found)):
        schem = leave_ground(schem, found[0])
    else:
        found = None
    result = to_build_json(schem, blocks_json, renamed)
    if waxed:
        result["waxed"] = waxed
    if found:
        result["ground"] = found[1]
    if output:
        Path(output).write_text(json.dumps(result), encoding="utf-8")
    return result
