"""What stands in or hangs on a build without being a block: a schematic's item frames,
paintings, armor stands and minecarts as the build file's ``entities``
(docs/KNOWLEDGE_PACK_FORMAT.md, "Build file").

One entity is a dict with ``type``, ``cell`` (the index of the cell it is in) and
``facing``   the side a frame or painting looks to: the block behind it is opposite;
``item``     the key of the item in a frame, ``turns`` how often it was turned (1-7);
``variant``  a painting's picture;
``yaw``      which of eight ways an armor stand looks (0 is south, 90 west);
``worn``     an armor stand's armor: ``{"head"/"chest"/"legs"/"feet": item key}``;
``slots``    a minecart's contents, as a container's (mclab.block_data);
``alive``    true for an animal or a golem: ``cell`` is where it was, it walks about.
             Its ``item`` is what is used on it once it is there: a sheep's dye, a bone.
"""

import math
from collections import Counter
from collections.abc import Callable, Iterable

from mclab.block_data import item_key, renamed_key

_FRAMES = ("item_frame", "glow_item_frame")
_FRAME_SIDES = ("down", "up", "north", "south", "west", "east")
_PAINTING_SIDES = ("south", "west", "north", "east")
_ARMOR = ("feet", "legs", "chest", "head")
_CARTS = {
    "minecart",
    "chest_minecart",
    "furnace_minecart",
    "hopper_minecart",
    "tnt_minecart",
}
# Neither built nor alive: what lay about or flew when the schematic was saved.
_LOOSE = {
    "item",
    "experience_orb",
    "arrow",
    "spectral_arrow",
    "falling_block",
    "tnt",
    "firework_rocket",
    "marker",
    "interaction",
    "area_effect_cloud",
    "lightning_bolt",
}
# What a player keeps on purpose, and brings, breeds, hatches or builds. Monsters and
# passers-by (bats, a wandering trader) were only near when the schematic was saved.
_ANIMALS = set(
    """allay armadillo axolotl bee camel cat chicken cod copper_golem cow dolphin donkey
    fox frog glow_squid goat happy_ghast horse iron_golem llama mooshroom mule nautilus
    ocelot panda parrot pig polar_bear pufferfish rabbit salmon sheep skeleton_horse
    sniffer snow_golem squid strider tadpole tropical_fish turtle villager
    wolf""".split()
)
_TAMED_WITH = {"wolf": "minecraft:bone", "cat": "minecraft:cod"}
_TO_TAME = 8
_WHITE = "minecraft:white_dye"
_DYES = """white orange magenta light_blue yellow lime pink gray light_gray cyan purple
blue brown green red black""".split()
_LEAD = "minecraft:lead"
# Those no lead brings: built on the spot, or left to the owner or to the water.
_GOLEMS = {
    "minecraft:snow_golem": {"minecraft:snow_block": 2, "minecraft:carved_pumpkin": 1},
    "minecraft:iron_golem": {"minecraft:iron_block": 4, "minecraft:carved_pumpkin": 1},
}
_LED = {
    f"minecraft:{kind}"
    for kind in """bee camel cat chicken cow donkey fox goat horse llama mooshroom mule
    ocelot pig rabbit sheep wolf""".split()
}
_HOW = {
    "invisible": "only a command makes a frame invisible: a plain one is hung",
    "posed": "a stand's pose, size and arms need commands: a plain one is placed",
    "no_arms": "a stand without arms holds nothing",
    "no_rail": "a cart is placed on a rail, and this one is off it",
    "not_kept": "a monster or a passer-by: none is brought",
    "plain_animal": "its name, saddle, armor or chest is yours to add",
    "outside": "it stood outside the box of the schematic",
    "not_built": "no builder places this",
    "old_item_data": "saved before 1.20.5: open and save it in a current version",
}


def _key(stack: dict | None, lose: Callable[[str], None]) -> str | None:
    if not stack or stack.get("id") in (None, "minecraft:air"):
        return None
    if "count" not in stack:
        lose("old_item_data")
        return None
    return item_key(stack)


def _frame(tile: dict, lose) -> dict:
    out = {"facing": _FRAME_SIDES[tile["Facing"]]}
    if tile.get("Invisible"):
        lose("invisible")
    if item := _key(tile.get("Item"), lose):
        out["item"] = item
        if turns := tile.get("ItemRotation", 0) % 8:
            out["turns"] = turns
    return out


def _stand(tile: dict, lose) -> dict:
    yaw = tile.get("Rotation", [0.0])[0] % 360
    out = {"yaw": round(yaw / 45) % 8 * 45}
    odd = ("Small", "ShowArms", "NoBasePlate", "Invisible", "Marker", "Pose")
    if abs(yaw - round(yaw / 45) * 45) > 1 or any(tile.get(k) for k in odd):
        lose("posed")
    gear = tile.get("equipment") or {}
    if any(gear.get(hand) for hand in ("mainhand", "offhand")):
        lose("no_arms")
    worn = {slot: _key(gear.get(slot), lose) for slot in _ARMOR}
    if worn := {slot: item for slot, item in worn.items() if item}:
        out["worn"] = worn
    return out


def _cart(tile: dict, lose) -> dict:
    slots = []
    for stack in tile.get("Items") or []:
        if key := _key(stack, lose):
            slots.append([stack["Slot"], key, stack["count"]])
    return {"slots": sorted(slots)} if slots else {}


def _animal(kind: str, tile: dict, lose) -> dict:
    out = {"alive": True}
    if kind == "sheep":
        out["item"] = f"minecraft:{_DYES[tile.get('Color', 0)]}_dye"
    elif "Owner" in tile and kind in _TAMED_WITH:
        out["item"] = _TAMED_WITH[kind]
    gear = tile.get("equipment") or {}
    if tile.get("CustomName") or tile.get("ChestedHorse") or any(gear.values()):
        lose("plain_animal")
    return out


def read_entities(
    tiles: Iterable[dict],
    origin: tuple[int, int, int],
    size: tuple[int, int, int],
    state_at: Callable[[int], str],
) -> tuple[list[dict], list[dict]]:
    """One region's entities as (what to put up, flags for what cannot be carried over).

    ``origin`` is the region's Position in the box: entities count from there, unlike
    block entities, which count from the region's lowest corner. ``block_pos`` is where
    a hanging one was in the world it was saved from, and is not used."""
    sx, sy, sz = size
    placed, lost = [], Counter()
    for tile in tiles:
        kind = tile["id"].removeprefix("minecraft:")

        def lose(why: str, kind=kind) -> None:
            lost[(kind, why)] += 1

        if kind in _LOOSE:
            continue
        hanging = kind in _FRAMES or kind == "painting"
        alive = kind in _ANIMALS
        if not hanging and not alive and kind != "armor_stand" and kind not in _CARTS:
            lose("not_kept" if "Health" in tile else "not_built")
            continue
        where = (
            [tile["TileX"], tile["TileY"], tile["TileZ"]]
            if hanging
            else [math.floor(v + 1e-3) for v in tile["Pos"]]  # a stand sinks a hair
        )
        x, y, z = (w + o for w, o in zip(where, origin, strict=True))
        if not (0 <= x < sx and 0 <= y < sy and 0 <= z < sz):
            if alive:
                lose("outside")
                continue
            raise ValueError(f"{kind} at {(x, y, z)} is outside the schematic")
        cell = (y * sz + z) * sx + x
        if kind in _FRAMES:
            own = _frame(tile, lose)
        elif kind == "painting":
            own = {
                "facing": _PAINTING_SIDES[tile["facing"]],
                "variant": tile["variant"],
            }
        elif kind == "armor_stand":
            own = _stand(tile, lose)
        elif alive:
            own = _animal(kind, tile, lose)
        elif "rail" in state_at(cell).partition("[")[0]:
            own = _cart(tile, lose)
        else:
            lose("no_rail")
            continue
        placed.append({"type": f"minecraft:{kind}", "cell": cell, **own})
    placed.sort(key=lambda e: (e["cell"], e["type"], e.get("facing", "")))
    flags = [
        {"state": f"minecraft:{kind}", "count": n, "reason": why, "how": _HOW[why]}
        for (kind, why), n in sorted(lost.items())
    ]
    return placed, flags


def entity_materials(entity: dict) -> Counter:
    """The items one entity takes: itself and what is in, on or inside it.

    An animal is no item: it takes what is used on it (most sheep are white anyway),
    and a golem its blocks. The lead for the others is one for all (``lead_for``)."""
    if entity.get("alive"):
        items = Counter(_GOLEMS.get(entity["type"], {}))
        if entity.get("item", _WHITE) != _WHITE:
            tames = entity["item"] in _TAMED_WITH.values()  # one time in three
            items[entity["item"]] += _TO_TAME if tames else 1
        return items
    items = Counter([entity["type"]])
    if "item" in entity:
        items[entity["item"]] += 1
    items.update(entity.get("worn", {}).values())
    for _, key, count in entity.get("slots", ()):
        items[key] += count
    return items


def lead_for(entities: Iterable[dict]) -> Counter:
    """One lead brings all the animals, one after the other."""
    led = any(e.get("alive") and e["type"] in _LED for e in entities)
    return Counter({_LEAD: 1} if led else {})


def map_items(entity: dict, change: Callable) -> dict:
    """The entity with every item key (or index) in it put through ``change``."""
    out = dict(entity)
    if "slots" in entity:
        out["slots"] = [[slot, change(item), n] for slot, item, n in entity["slots"]]
    if "worn" in entity:
        out["worn"] = {slot: change(item) for slot, item in entity["worn"].items()}
    if "item" in entity:
        out["item"] = change(entity["item"])
    return out


def pack(entities: Iterable[dict], items: dict[str, int]) -> list[dict]:
    """The build file's ``entities``, with each item as its place in ``items``."""
    return [map_items(e, lambda k: items.setdefault(k, len(items))) for e in entities]


def unpack(build: dict, cells: int) -> tuple[dict, ...]:
    rows = build.get("entities", [])
    if any(not 0 <= row["cell"] < cells for row in rows):
        raise ValueError("build file entity outside its size")
    return tuple(map_items(row, build["items"].__getitem__) for row in rows)


def rename_entity(entity: dict, renames: dict[str, str]) -> dict:
    return map_items(entity, lambda key: renamed_key(key, renames))
