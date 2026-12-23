# ruff: noqa: E501
"""Live check of the fill op (#106): single slots of every kind of block that holds items."""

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
    "dirt": 64,
    "stone": 20,
    "diamond": 3,
    "raw_iron": 8,
    "coal": 2,
    "glass_bottle": 1,
    "nether_wart": 5,
    "book": 4,
    "enchanted_book": 1,
    "written_book": 1,
    "wheat": 6,
    "music_disc_cat": 1,
    "apple": 2,
}
# block, offset from the bot's feet, what goes in as (slot, item, count)
CASES = [
    ("chest[facing=south]", (0, 0, -3), [(0, "dirt", 5), (13, "stone", 7), (26, "diamond", 1)]),
    ("chest[facing=north,type=left]", (-1, 0, 3), [(2, "dirt", 3)]),
    ("chest[facing=north,type=right]", (0, 0, 3), [(2, "stone", 4)]),
    ("hopper[facing=down]", (3, 0, 0), [(0, "dirt", 1), (4, "diamond", 2)]),
    ("furnace[facing=west]", (3, 0, -1), [(0, "raw_iron", 8), (1, "coal", 1)]),
    ("brewing_stand", (3, 0, 1), [(1, "glass_bottle", 1), (3, "nether_wart", 5)]),
    ("chiseled_bookshelf[facing=east]", (-3, 1, 0), [(0, "book", 1), (2, "book", 1), (4, "enchanted_book", 1)]),
    ("lectern[facing=east]", (-3, 0, -1), [(0, "written_book", 1)]),
    ("decorated_pot[facing=east]", (-3, 0, 1), [(0, "wheat", 6)]),
    ("jukebox", (-2, 0, 2), [(0, "music_disc_cat", 1)]),
    ("oak_shelf[facing=west]", (2, 1, 2), [(1, "apple", 2)]),
]  # fmt: skip


def rows_of(slots) -> list[dict]:
    return [{"slot": s, "item": f"minecraft:{i}", "count": n} for s, i, n in slots]


def held(reply: dict) -> list[tuple]:
    return sorted(
        (s["slot"], s["item"].split(":")[1], s["count"])
        for s in reply.get("inside", [])
    )


@script_run("fill")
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
                    for state, offset, _ in CASES
                ],
            )
            bridge.ticks(5)
            spent: dict[str, int] = {}
            for state, offset, slots in CASES:
                r = call(bridge, "fill", pos=at(feet, *offset), slots=rows_of(slots))
                for _, item, n in slots:
                    spent[item] = spent.get(item, 0) + n
                bag = {
                    i: count(r.get("inventory", []), f"minecraft:{i}") for i in ITEMS
                }
                left = {i: ITEMS[i] - spent.get(i, 0) for i in ITEMS}
                record(
                    f"fill {state}",
                    r["type"] == "fill_done"
                    and held(r) == sorted(slots)
                    and bag == left,
                    r.get("reason", "") + f" {held(r)}" + ("" if bag == left else f" bag {bag} expected {left}"),
                )  # fmt: skip

            chest = at(feet, 0, 0, -3)
            r = call(bridge, "fill", pos=chest, slots=[])
            record("no slots only looks", held(r) == sorted(CASES[0][2]), held(r))
            r = call(bridge, "fill", pos=chest, slots=rows_of([(0, "dirt", 9)]))
            record("a short slot is topped up", (0, "dirt", 9) in held(r), held(r))
            r = call(bridge, "fill", pos=chest, slots=rows_of([(0, "dirt", 2)]))
            record("a fuller slot stays", (0, "dirt", 9) in held(r), held(r))
            r = call(bridge, "fill", pos=chest, slots=rows_of([(13, "coal", 1)]))
            record(
                "what does not belong comes out first",
                (13, "coal", 1) in held(r)
                and count(r["inventory"], "minecraft:stone")
                == ITEMS["stone"] - spent["stone"] + 7,
                held(r),
            )
            r = call(
                bridge,
                "fill",
                pos=chest,
                slots=rows_of([(1, "emerald", 1), (2, "dirt", 1)]),
            )
            record(
                "one missing item does not keep the others out",
                r.get("reason") == "missing_item" and (2, "dirt", 1) in held(r),
                f"{r.get('reason')} {held(r)}",
            )
            r = call(
                bridge, "fill", pos=at(feet, 3, 0, 1), slots=rows_of([(0, "dirt", 1)])
            )
            record(
                "a slot that does not take the item says so",
                r.get("reason") == "slot_refused"
                and count(r["inventory"], "minecraft:dirt") > 0,
                r.get("reason"),
            )
            r = call(bridge, "fill", pos=at(feet, 1, 0, -3), slots=[])
            record(
                "air is no container", r.get("reason") == "not_a_container", r["type"]
            )
        finally:
            try:
                kit(bridge, clear=[6, 3, 6])  # block entities fail the next arena reset
            finally:
                try:
                    bridge.send("despawn")
                finally:
                    bridge.close()
    return finish(folder, rows, "check-fill")


if __name__ == "__main__":
    sys.exit(main())
