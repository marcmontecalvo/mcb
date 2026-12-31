"""A build's materials in filled shulker boxes, as an operator hands them out.

The boxes are ordinary items: the bots of a survival crew carry them, set them down
beside the site and build from them.
"""

import json
from collections import Counter
from collections.abc import Mapping

from mclab.knowledge import item_stack
from mclab.schematic import materials_of

SLOTS = 27  # a box
BOX = "minecraft:shulker_box"
# water goes on by itself from two sources, and the emptied buckets are filled there
BUCKETS = 8
# what no plan lists: scaffolds to stand on, filler and spare tools
EXTRAS = {
    "minecraft:scaffolding": 1536,
    "minecraft:dirt": 1024,
    "minecraft:cooked_beef": 256,
    "minecraft:iron_pickaxe": 4,
    "minecraft:iron_shovel": 4,
    "minecraft:iron_axe": 4,
    "minecraft:shears": 2,
}


# leaves and glass are lost when one has to come out again, and what falls may lie where
# nobody gets to it: whoever gathers for a build takes a few more of everything
SPARE, SPARE_SHARE = 2, 20


def bill(build: dict, knowledge, extras: Mapping[str, int] = EXTRAS) -> dict[str, int]:
    """All the crew needs for ``build``, and a little over."""
    out = Counter(
        {
            item: n + max(SPARE, n // SPARE_SHARE)
            for item, n in materials_of(build, knowledge).items()
        }
    )
    if "minecraft:water_bucket" in out:
        out["minecraft:water_bucket"] = min(out["minecraft:water_bucket"], BUCKETS)
    out.update(extras)
    return dict(out)


def _stack(key: str, count: int) -> dict:
    """A stack as the game writes one in a box: its data beside its id."""
    item, brace, data = key.partition("{")
    out = {"count": count, "id": item}
    return out | {"components": json.loads(brace + data)} if data else out


def boxes(items: Mapping[str, int], knowledge, box: str = BOX) -> list[dict]:
    """The items in boxes, a stack to a slot: each box is an inventory row, with what
    is in it in the item key."""
    stacks = [
        _stack(item, min(size, total - at))
        for item, total in sorted(items.items())
        for size in [item_stack(knowledge.items, item)]
        for at in range(0, total, size)
    ]
    out = []
    for first in range(0, len(stacks), SLOTS):
        slots = [
            {"item": stack, "slot": slot}
            for slot, stack in enumerate(stacks[first : first + SLOTS])
        ]
        data = json.dumps(
            {"minecraft:container": slots}, separators=(",", ":"), sort_keys=True
        )
        out.append({"item": f"{box}{data}", "count": 1})
    return out


def shared(rows: list[dict], bots: int) -> list[list[dict]]:
    """The boxes dealt out to ``bots``, as evenly as they go."""
    return [rows[i::bots] for i in range(bots)]


def batches(boxes: list[dict], room: int) -> list[list[dict]]:
    """One bot's boxes by the bagful: it sets those down before it is handed more."""
    return [boxes[at : at + room] for at in range(0, len(boxes), room)] or [[]]


def round_the_site(low, high, bots: int, off: int = 6) -> list[list[int]]:
    """Where ``bots`` start round a site from ``low`` to ``high`` (x, z): a side each in
    turn, spread along it. They set their boxes down where they stand, and on a site 240
    long half of the walking was to boxes at one end of it."""
    per_side = [len(range(side, bots, 4)) for side in range(4)]
    out = []
    for i in range(bots):
        side, at = i % 4, (i // 4 + 1) / (per_side[i % 4] + 1)
        x, z = (round(a + (b - a) * at) for a, b in zip(low, high, strict=True))
        out.append(
            [
                [low[0] - off, z],
                [high[0] + off, z],
                [x, low[1] - off],
                [x, high[1] + off],
            ][side]
        )
    return out
