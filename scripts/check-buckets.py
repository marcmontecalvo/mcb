# ruff: noqa: E501
"""use_block with buckets on the lab server: pour into a cell, waterlog a block, scoop, and what is refused (#102)."""

import sys
import time

from live_common import at, call, feet_cell, finish, kit, open_bridge, results_folder, spawn_ready  # fmt: skip

from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

EMPTY, WATER, LAVA = "minecraft:bucket", "minecraft:water_bucket", "minecraft:lava_bucket"  # fmt: skip
SOURCE = "minecraft:water[level=0]"
STONE = "minecraft:stone_bricks"
STAIRS = "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged={}]"


@script_run("buckets")
def main() -> int:
    folder = results_folder()
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    with exclusive_arena():
        bridge = open_bridge(folder)
        try:
            feet = feet_cell(spawn_ready(bridge))

            def stage(blocks, *items):
                """A cleared floor with `blocks` (offset -> state) on it and `items` in the bag."""
                kit(
                    bridge,
                    clear=[7, 4, 7],
                    inventory=[{"item": i, "count": n} for i, n in items],
                    place=[
                        {"state": s, "offset": list(o)} for o, s in blocks.items()
                    ],
                )

            def bag(result):
                """The bag as the op left it: /state is taken once a tick and may still show the one before."""
                out: dict[str, int] = {}
                for s in result["inventory"]:
                    out[s["item"]] = out.get(s["item"], 0) + s["count"]
                return out

            def use(case, item, offset, after=None, reason=None, left=None):
                r = call(bridge, "use_block", pos=at(feet, *offset), item=item)
                if reason is None:
                    ok = r["type"] == "use_block_done" and r["after"] == after
                else:
                    ok = r.get("reason") == reason
                held = bag(r)
                if left is not None:
                    ok = ok and held == left
                record(case, ok, f"{r.get('after', r.get('reason'))} bag={held}")

            # a basin one deep, three long, its rim one high: the body looks down over the rim
            rim = {
                (x, 0, z): STONE
                for x in range(-2, 3)
                for z in range(1, 4)
                if (x, z) not in ((-1, 2), (0, 2), (1, 2))
            }
            stage(rim, (WATER, 1), (EMPTY, 1))
            use("pour into a basin", WATER, (-1, 0, 2), SOURCE, left={EMPTY: 2})
            use("scoop it again", EMPTY, (-1, 0, 2), "minecraft:air", left={EMPTY: 1, WATER: 1})  # fmt: skip
            time.sleep(1.5)  # what had spread dries up

            stage(rim, (WATER, 2))
            use("pour one end", WATER, (-1, 0, 2), SOURCE)
            use("pour the other end over what flowed there", WATER, (1, 0, 2), SOURCE, left={EMPTY: 2})  # fmt: skip
            time.sleep(1)
            use("the middle filled by itself and is scooped", EMPTY, (0, 0, 2), reason=None, after="minecraft:air", left={EMPTY: 1, WATER: 1})  # fmt: skip
            time.sleep(1)
            use("and has filled again", EMPTY, (0, 0, 2), "minecraft:air", left={WATER: 2})  # fmt: skip
            time.sleep(1)
            use("a source takes no more", WATER, (0, 0, 2), reason="no_effect", left={WATER: 2})  # fmt: skip

            stage({(0, 0, 2): STAIRS.format("false")}, (WATER, 1), (LAVA, 1))
            use("lava does not go into a stair", LAVA, (0, 0, 2), reason="occupied")
            use("waterlog a stair", WATER, (0, 0, 2), STAIRS.format("true"), left={EMPTY: 1, LAVA: 1})  # fmt: skip
            use("dry it again", EMPTY, (0, 0, 2), STAIRS.format("false"), left={WATER: 1, LAVA: 1})  # fmt: skip

            # over a dry stair with nothing else beside the cell: past the stair, not into it
            stage({(0, 0, 2): STAIRS.format("false")}, (WATER, 1))
            use("pour past a dry stair", WATER, (0, 1, 2), SOURCE, left={EMPTY: 1})

            stage({(0, 0, 2): "minecraft:short_grass"}, (LAVA, 1))
            use("grass is cleared for lava", LAVA, (0, 0, 2), "minecraft:lava[level=0]", left={EMPTY: 1})  # fmt: skip

            stage({(0, 0, 2): "minecraft:torch"}, (WATER, 1), (EMPTY, 1))
            use("a torch is not washed away", WATER, (0, 0, 2), reason="occupied")
            use("nothing to scoop", EMPTY, (0, 0, 3), reason="nothing_to_use")
            use("nothing to pour against", WATER, (0, 3, 1), reason="no_support_face")
            use("too far", WATER, (0, 0, 7), reason="out_of_reach")
            stage({(0, 0, 2): "minecraft:cauldron"}, (WATER, 1))
            use("a cauldron is filled", WATER, (0, 0, 2), "minecraft:water_cauldron[level=3]", left={EMPTY: 1})  # fmt: skip
        finally:
            try:
                kit(bridge, clear=[9, 4, 9])
            finally:
                try:
                    bridge.send("despawn")
                finally:
                    bridge.close()
    return finish(folder, rows, "check-buckets")


if __name__ == "__main__":
    sys.exit(main())
