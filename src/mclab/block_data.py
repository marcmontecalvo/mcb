"""What a block holds, says or shows beyond its state: a schematic's block entities
as the build file's ``data`` (docs/KNOWLEDGE_PACK_FORMAT.md, "Build file").

One cell's data is a dict with at most
``slots``  ``[[slot, item key, count], ...]``: what a player puts in, slot by slot;
``item``   the item key the block is placed from, when a plain one would not do
           (a patterned banner, a pot with sherds, a named chest);
``sign``   ``{"front"/"back": {"lines", "color", "glow"}, "waxed"}``;
``spawns`` the mob a spawner makes (``minecraft:zombie``).

An item key is the item id, followed by its data components as compact JSON when it
has any: ``minecraft:stone{"minecraft:custom_name":"Item filter"}``.
"""

import json
from collections import Counter

# Wear is what happened to an item, not what it is.
_WEAR = {"minecraft:damage", "minecraft:repair_cost"}
_BRICK = "minecraft:brick"
_FURNACES = ("furnace", "smoker", "blast_furnace")
_OUTPUT_SLOT = 2
_HOW = {
    "output_slot": "a furnace's output slot takes nothing in",
    "cooks_away": "food on a campfire cooks and drops",
    "old_item_data": "saved before 1.20.5: open and save it in a current version",
}


def make_key(item: str, components: dict) -> str:
    kept = {k: v for k, v in components.items() if k not in _WEAR}
    if not kept:
        return item
    return item + json.dumps(
        kept, sort_keys=True, separators=(",", ":"), ensure_ascii=False
    )


def item_key(stack: dict) -> str:
    return make_key(stack["id"], stack.get("components") or {})


def split_key(key: str) -> tuple[str, dict]:
    item, brace, rest = key.partition("{")
    return item, json.loads(brace + rest) if brace else {}


def item_id(key: str) -> str:
    return key.partition("{")[0]


def _words(line) -> str:
    """A text component's words; its style is not something a sign's writer types."""
    if isinstance(line, list):
        return "".join(map(_words, line))
    if isinstance(line, dict):
        own = line.get("text", line.get("fallback", line.get("translate", "")))
        return str(own) + _words(line.get("extra") or [])
    return str(line)


def _side(text: dict | None) -> dict | None:
    lines = [_words(m) for m in (text or {}).get("messages") or []]
    if not any(lines):
        return None
    return {
        "lines": [*lines, "", "", "", ""][:4],
        "color": text.get("color", "black"),
        "glow": bool(text.get("has_glowing_text")),
    }


def _sign(tile: dict) -> dict | None:
    sides = {side: _side(tile.get(f"{side}_text")) for side in ("front", "back")}
    sign = {side: text for side, text in sides.items() if text}
    if sign and tile.get("is_waxed"):
        sign["waxed"] = True
    return sign or None


def _pot_sides(sherds: list | dict) -> dict | None:
    """A pot's sides by name, as the current version stores them (older ones list them
    in this order); None for a pot of plain bricks."""
    if isinstance(sherds, list):
        sherds = dict(zip(("back", "left", "right", "front"), sherds, strict=False))
    ids = [s["id"] if isinstance(s, dict) else s for s in sherds.values()]
    return sherds if any(i != _BRICK for i in ids) else None


def _block_item(short: str, tile: dict) -> str | None:
    """The key of the item that places this block, None when a plain one does."""
    components = {}
    if tile.get("patterns"):
        components["minecraft:banner_patterns"] = tile["patterns"]
        short = short.replace("_wall_banner", "_banner")
    sides = _pot_sides(tile.get("sherds") or {})
    if sides:
        components["minecraft:pot_decorations"] = sides
    if tile.get("CustomName"):
        components["minecraft:custom_name"] = tile["CustomName"]
    return make_key(f"minecraft:{short}", components) if components else None


def _spawns(tile: dict) -> str | None:
    """The mob a spawner makes next; before 1.18 it had no wrapper."""
    next_one = tile.get("SpawnData") or {}
    mob = (next_one.get("entity") or next_one).get("id")
    return mob and (mob if ":" in mob else f"minecraft:{mob}")


def _stacks(tile: dict) -> list[dict]:
    for single in ("Book", "RecordItem"):  # a lectern's, a jukebox's
        if tile.get(single):
            return [{"Slot": 0, **tile[single]}]
    return tile.get("Items") or []


def read_tile(state: str, tile: dict) -> tuple[dict | None, list[dict]]:
    """One block entity as (its data or None, flags for what cannot be carried over)."""
    short = state.partition("[")[0].removeprefix("minecraft:")
    lost: Counter = Counter()
    slots = []
    for stack in _stacks(tile):
        if "count" not in stack:
            lost["old_item_data"] += 1
        elif short.endswith("campfire"):
            lost["cooks_away"] += 1
        elif short in _FURNACES and stack["Slot"] == _OUTPUT_SLOT:
            lost["output_slot"] += 1
        else:
            slots.append([stack["Slot"], item_key(stack), stack["count"]])
    data = {}
    if slots:
        data["slots"] = sorted(slots)
    if item := _block_item(short, tile):
        data["item"] = item
    if short.endswith("sign") and (sign := _sign(tile)):
        data["sign"] = sign
    if short == "spawner" and (mob := _spawns(tile)):
        data["spawns"] = mob
    flags = [
        {"state": f"minecraft:{short}", "count": n, "reason": why, "how": _HOW[why]}
        for why, n in lost.items()
    ]
    return data or None, flags


def data_materials(data: dict) -> Counter:
    """What one cell's data uses up, besides the block itself."""
    items: Counter = Counter()
    for _, key, count in data.get("slots", ()):
        items[key] += count
    if sign := data.get("sign"):
        for side in (sign[s] for s in ("front", "back") if s in sign):
            if side["color"] != "black":
                items[f"minecraft:{side['color']}_dye"] += 1
            if side["glow"]:
                items["minecraft:glow_ink_sac"] += 1
        if sign.get("waxed"):
            items["minecraft:honeycomb"] += 1
    return items


def renamed_key(key: str, renames: dict[str, str]) -> str:
    """The key with renamed ids, inside the item's own data too."""
    item, brace, rest = key.partition("{")
    for old, new in renames.items():
        rest = rest.replace(f'"{old}"', f'"{new}"')
    return renames.get(item, item) + brace + rest


def rename_items(data: dict, renames: dict[str, str]) -> dict:
    out = dict(data)
    if "slots" in data:
        out["slots"] = [
            [slot, renamed_key(key, renames), n] for slot, key, n in data["slots"]
        ]
    if "item" in data:
        out["item"] = renamed_key(data["item"], renames)
    return out


def pack(data: dict[int, dict], items: dict[str, int]) -> list[dict]:
    """The build file's ``data``, with each item as its place in ``items``."""
    rows = []
    for cell, entry in sorted(data.items()):
        row = {"cell": cell, **entry}
        if "slots" in entry:
            row["slots"] = [
                [slot, items.setdefault(key, len(items)), n]
                for slot, key, n in entry["slots"]
            ]
        if "item" in entry:
            row["item"] = items.setdefault(entry["item"], len(items))
        rows.append(row)
    return rows


def unpack(build: dict, cells: int) -> dict[int, dict]:
    items = build.get("items", [])
    out = {}
    for row in build.get("data", []):
        entry = {k: v for k, v in row.items() if k != "cell"}
        if not 0 <= row["cell"] < cells:
            raise ValueError("build file data for a cell outside its size")
        if "slots" in entry:
            entry["slots"] = [[slot, items[i], n] for slot, i, n in entry["slots"]]
        if "item" in entry:
            entry["item"] = items[entry["item"]]
        out[row["cell"]] = entry
    return out
