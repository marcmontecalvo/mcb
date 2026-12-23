# ruff: noqa: E501
"""Live check of the write op (#106): sign text on both sides, dye, ink and wax, and signs placed at any turn."""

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
    "orange_dye": 2,
    "white_dye": 1,
    "glow_ink_sac": 2,
    "ink_sac": 1,
    "honeycomb": 2,
    "oak_sign": 2,
    "oak_hanging_sign": 2,
    "skeleton_skull": 1,
}
SOUTH = (0, 0, -3)  # rotation 0 looks south, at the bot
EAST = (3, 0, 0)  # rotation 12 looks east, its back is to the bot
WALL = (3, 1, 2)
BESIDE = (-3, 1, 0)
PLACED = [
    ("oak_sign[rotation=0]", SOUTH),
    ("oak_sign[rotation=12]", EAST),
    ("oak_planks", (4, 1, 2)),
    ("oak_wall_sign[facing=west]", WALL),
    ("oak_planks", (-3, 1, -1)),
    ("oak_wall_hanging_sign[facing=east]", BESIDE),
    ("oak_planks", (-1, 2, 3)),
    ("oak_planks", (1, 2, 3)),
]


def side(*lines: str, color: str = "black", glow: bool = False) -> dict:
    return {"lines": [*lines, "", "", "", ""][:4], "color": color, "glow": glow}


@script_run("signs")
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
                    for state, offset in PLACED
                ],
            )
            bridge.ticks(5)

            def write(where, front=True, text=None):
                extra = {} if text is None else {"text": text}
                return call(bridge, "write", pos=at(feet, *where), front=front, **extra)

            def wrote(case, where, front, text, says, why=None):
                r = write(where, front, text)
                ok = r.get("sign") == says and r.get("reason") == why
                record(case, ok, f"{r['type']} {r.get('reason')} {r.get('sign')}")
                return r

            blank = {"waxed": False}
            ores = side("", "Ores", color="orange", glow=True)
            back = side("Exit", color="white")
            wrote("a look reads it", SOUTH, True, None, blank)
            wrote(
                "words alone",
                WALL,
                True,
                {"front": side("Hall", "2")},
                {"front": side("Hall", "2"), "waxed": False},
            )
            both = {"front": ores, "back": back, "waxed": True}
            wrote(
                "words, dye and glow; no wax before the back",
                SOUTH,
                True,
                both,
                {"front": ores, "waxed": False},
            )
            wrote(
                "the far side is refused",
                SOUTH,
                False,
                both,
                {"front": ores, "waxed": False},
                "wrong_side",
            )
            wrote(
                "the back from behind",
                EAST,
                False,
                {"back": back},
                {"back": back, "waxed": False},
            )
            wrote(
                "a wall hanging sign, waxed",
                BESIDE,
                True,
                {"front": side("Bar"), "waxed": True},
                {"front": side("Bar"), "waxed": True},
            )
            wrote(
                "a waxed sign says so",
                BESIDE,
                True,
                {"front": side("Pub")},
                {"front": side("Bar"), "waxed": True},
                "waxed",
            )
            wrote(
                "asked again nothing changes",
                BESIDE,
                True,
                {"front": side("Bar"), "waxed": True},
                {"front": side("Bar"), "waxed": True},
            )
            wrote(
                "ink takes the glow away",
                SOUTH,
                True,
                {"front": side("", "Ores", color="orange")},
                {"front": side("", "Ores", color="orange"), "waxed": False},
            )
            r = wrote(
                "without its dye the words are there",
                WALL,
                True,
                {"front": side("Hall", color="lime")},
                {"front": side("Hall"), "waxed": False},
                "missing_item",
            )
            bag = {i: count(r.get("inventory", []), f"minecraft:{i}") for i in ITEMS}
            left = {
                **ITEMS,
                "orange_dye": 1,
                "white_dye": 0,
                "glow_ink_sac": 1,
                "ink_sac": 0,
                "honeycomb": 1,
            }
            record("each dye, ink and comb is used once", bag == left, bag)
            r = write((0, 0, 1))
            record("air is no sign", r.get("reason") == "not_a_sign", r.get("reason"))

            for state, where in [
                ("oak_sign[rotation=3]", (-2, 0, 2)),
                ("skeleton_skull[rotation=6]", (2, 0, -2)),
                ("oak_hanging_sign[attached=false,rotation=8]", (-1, 1, 3)),
                ("oak_hanging_sign[attached=true,rotation=9]", (1, 1, 3)),
            ]:
                r = call(
                    bridge,
                    "place_block",
                    pos=at(feet, *where),
                    item="minecraft:" + state.split("[")[0],
                    state=f"minecraft:{state}",
                )
                record(
                    f"placed {state}",
                    r["type"] == "place_block_done",
                    r.get("reason") or r.get("placed"),
                )
            wrote(
                "a sign it placed itself is closed and can be written",
                (-1, 1, 3),
                True,
                {"front": ores},
                {"front": ores, "waxed": False},
            )
        finally:
            try:
                kit(bridge, clear=[6, 3, 6])  # block entities fail the next arena reset
            finally:
                try:
                    bridge.send("despawn")
                finally:
                    bridge.close()
    return finish(folder, rows, "check-signs")


if __name__ == "__main__":
    sys.exit(main())
