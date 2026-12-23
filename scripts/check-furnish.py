# ruff: noqa: E501
"""Live check of the furnish op (#109): item frames, paintings, armor stands and minecarts, and what goes in or on them."""

import sys

from live_common import (
    at,
    call,
    count,
    feet_cell,
    finish,
    kit,
    open_bridge,
    results_folder,
    spawn_ready,
)  # fmt: skip

from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

ITEMS = {
    "item_frame": 4,
    "glow_item_frame": 1,
    "painting": 1,
    "armor_stand": 2,
    "hopper_minecart": 1,
    "clock": 2,
    "compass": 1,
    "iron_helmet": 1,
    "leather_boots": 1,
    "coal": 7,
}
WALL = [("stone_bricks", (x, y, -2)) for x in range(-2, 3) for y in range(3)]
THINGS = [
    ("stone_button[face=wall,facing=south]", (-1, 1, -1)),
    ("smooth_stone_slab[type=bottom]", (0, 0, 2)),
    ("rail[shape=north_south]", (2, 0, 1)),
    ("barrel[facing=south]", (-2, 0, -1)),
]


@script_run("furnish")
def main() -> int:
    folder = results_folder()
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    with exclusive_arena():
        bridge = open_bridge(folder)
        try:
            feet = feet_cell(spawn_ready(bridge))
            kit(
                bridge,
                clear=[6, 3, 6],
                inventory=[
                    {"item": f"minecraft:{i}", "count": n} for i, n in ITEMS.items()
                ],
                place=[
                    {"state": f"minecraft:{state}", "offset": list(offset)}
                    for state, offset in WALL + THINGS
                ],
            )
            bridge.ticks(5)

            def furnish(case, kind, where, why=None, there=None, **want):
                """`there`: what the reply says is there (default: exactly what was asked)."""
                cell = at(feet, *where)
                fixture = {"type": f"minecraft:{kind}", "cell": cell, **want}
                r = call(bridge, "furnish", pos=cell, fixture=fixture)
                got = r.get("fixture")
                wanted = {**fixture, **(there or {})} if there is not False else None
                ok = r.get("reason") == why and got == wanted
                record(case, ok, f"{r['type']} {r.get('reason')} {got}")
                return r

            mid = (0, 1, -1)
            clock, compass = "minecraft:clock", "minecraft:compass"
            furnish(
                "a frame with its item, turned",
                "item_frame",
                mid,
                facing="south",
                item=clock,
                turns=3,
            )
            furnish(
                "asked again nothing changes",
                "item_frame",
                mid,
                facing="south",
                item=clock,
                turns=3,
            )
            furnish("turned on", "item_frame", mid, facing="south", item=clock, turns=1)
            furnish(
                "another item takes its place",
                "item_frame",
                mid,
                facing="south",
                item=compass,
            )
            furnish(
                "a glow frame on the floor",
                "glow_item_frame",
                (1, 0, -1),
                facing="up",
                item=clock,
                turns=2,
            )
            furnish(
                "an empty frame over a button",
                "item_frame",
                (-1, 1, -1),
                facing="south",
            )
            furnish(
                "an empty frame on the front of a barrel",
                "item_frame",
                (-2, 0, 0),
                facing="south",
            )
            r = furnish(
                "a painting, whatever its picture",
                "painting",
                (2, 1, -1),
                facing="south",
                variant="minecraft:kebab",
                there={"variant": None},
            )
            picture = (r.get("fixture") or {}).get("variant")
            rows.pop()
            record(
                "a painting, whatever its picture",
                r["type"] == "furnish_done" and picture,
                picture,
            )
            worn = {"head": "minecraft:iron_helmet", "feet": "minecraft:leather_boots"}
            furnish(
                "a stand with helmet and boots, looking west",
                "armor_stand",
                (-2, 0, 1),
                yaw=90,
                worn=worn,
            )
            furnish("on a slab, looking north-east", "armor_stand", (0, 0, 2), yaw=225)
            bridge.ticks(20)
            furnish(
                "the one on the slab is found again", "armor_stand", (0, 0, 2), yaw=225
            )
            furnish(
                "without its chestplate the rest stays",
                "armor_stand",
                (-2, 0, 1),
                "missing_item",
                {"worn": worn},
                yaw=90,
                worn={**worn, "chest": "minecraft:iron_chestplate"},
            )
            slots = [
                {"slot": 0, "item": "minecraft:coal", "count": 5},
                {"slot": 3, "item": "minecraft:coal", "count": 1},
            ]
            furnish(
                "a cart on its rail, loaded", "hopper_minecart", (2, 0, 1), slots=slots
            )
            furnish(
                "a look tells its load",
                "hopper_minecart",
                (2, 0, 1),
                there={"slots": slots},
            )
            furnish(
                "nothing to hang it on",
                "item_frame",
                (0, 1, 1),
                "no_support_face",
                False,
                facing="south",
            )
            furnish(
                "a cart needs a rail",
                "hopper_minecart",
                (-1, 0, 2),
                "no_support_face",
                False,
            )
            furnish(
                "too far off",
                "item_frame",
                (0, 0, 5),
                "out_of_reach",
                False,
                facing="up",
            )
            furnish(
                "no second painting in the bag",
                "painting",
                (-2, 1, -1),
                "missing_item",
                False,
                facing="south",
                variant="minecraft:kebab",
            )
            bag = {i: count(r.get("inventory", []), f"minecraft:{i}") for i in ITEMS}
            r = call(bridge, "equip", item="minecraft:coal")
            bag = {i: count(r.get("inventory", []), f"minecraft:{i}") for i in ITEMS}
            left = {**dict.fromkeys(ITEMS, 0), "item_frame": 1, "coal": 1}
            (
                bag.pop("clock"),
                left.pop("clock"),
            )  # the one knocked out may be picked up again
            record("each thing is used once", bag == left, bag)
        finally:
            try:
                kit(bridge, clear=[6, 3, 6])
            finally:
                try:
                    bridge.send("despawn")
                finally:
                    bridge.close()
    return finish(folder, rows, "check-furnish")


if __name__ == "__main__":
    sys.exit(main())
