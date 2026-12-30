# ruff: noqa: E501
"""Puts a deck of the world eater over a piece of a server's world and starts it.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/world-eater.py X0 Z0 --length 96 --lanes 16 --height 84 [--wiper] [--clear]

The lanes run east and west from X0, side by side from Z0 to the south. Every lane is a machine of its own: one that
makes TNT and drops it, there and back until somebody stops it, or (``--wiper``) one that goes along a layer once and
leaves no water or lava in it.
"""

import argparse
import itertools
import re
import time

from rcon import Rcon

from mclab.paths import SERVER

PITCH = 6
SLIME, HONEY = "minecraft:slime_block", "minecraft:honey_block"
STONE = "minecraft:smooth_stone"
FIRM = "minecraft:crying_obsidian"  # no piston moves it, and no slime takes it along
TURN = {"east": "west", "west": "east", "north": "south", "south": "north"}


def observer(facing: str) -> str:
    return f"minecraft:observer[facing={facing},powered=false]"


def half(inward: str, side: str) -> dict[tuple, str]:
    """One of the two sections, as (blocks outward from the middle, up, to the other section's side)."""
    outward = TURN[inward]
    post = ",".join(f"{s}={'tall' if s == inward else 'none'}" for s in TURN)
    return {
        (0, 0, 0): SLIME,
        (1, 0, 0): SLIME,
        (2, 0, 0): "minecraft:detector_rail[powered=true,shape=east_west]",
        (1, -1, 0): SLIME,
        (2, -1, 0): SLIME,
        (3, -1, 0): f"minecraft:cobblestone_wall[{post},up=true]",
        (1, -2, 0): STONE,
        (2, -2, 0): SLIME,
        (2, -1, -1): "minecraft:tnt",
        (
            2,
            -2,
            -1,
        ): f"minecraft:dead_tube_coral_wall_fan[facing={side},waterlogged=false]",
        (0, 0, 1): f"minecraft:sticky_piston[extended=false,facing={inward}]",
        (1, 0, 1): observer(outward),
    }


def station(outward: str) -> dict[tuple, str]:
    """The seven observers a lane turns round at, as (blocks outward from the machine's observer, up, to the rail's side).

    The first looks down on where the rail arrives. They stand one over the other, so that a lane needs no more room
    than the machine itself, and all of it stays inside the outline of the hole. A section that has lost its TNT
    could push one more block, so the last observer has one behind it that no piston moves.
    """
    side = "south" if outward == "east" else "north"  # from the rail to the observer
    return {
        (1, 1, 1): observer("down"),
        (1, 2, 1): observer("down"),
        (1, 3, 1): observer("down"),
        (1, 3, 0): observer(TURN[side]),
        (1, 2, 0): observer("up"),
        (1, 1, 0): observer("up"),
        (1, 0, 0): observer("up"),
        (2, 0, 0): FIRM,
    }


def lane(length: int) -> tuple[dict[tuple, str], list[tuple], tuple]:
    """Blocks, minecarts and the observer that goes in last. The first TNT falls at x 0, the last at ``length`` - 1."""
    x = 1  # of the western section's piston
    blocks, carts = {}, []
    for (d, h, w), state in half("west", "north").items():
        blocks[(x + 1 + d, h, w)] = state
    for (d, h, w), state in half("east", "south").items():
        blocks[(x - d, h, 1 - w)] = state
    carts += [(x + 3, 0, 0), (x - 2, 0, 1)]
    for (d, h, w), state in station("east").items():
        blocks[(x + 2 + length + d, h, 1 - w)] = state
    for (d, h, w), state in station("west").items():
        blocks[(x - 1 - d, h, w)] = state
    return blocks, carts, (x - 2, 0, 0)


WIDE = 8  # the widest a wiper gets


def wiper(wide: int = WIDE, sticky: str = SLIME) -> dict[tuple, str]:
    """A bar of stone, two to eight blocks wide, that pistons take through the water, which has to give way.

    The engine is at z 0 and 1; the bar goes from ``(1 - (wide + 1) // 2)`` on.
    """
    blocks = {
        (0, 1, 0): observer("west"),
        (1, 1, 0): "minecraft:sticky_piston[extended=false,facing=east]",
        (0, 1, 1): sticky,
        (3, 1, 0): sticky,
        (2, 1, 1): "minecraft:sticky_piston[extended=false,facing=west]",
        (3, 1, 1): observer("east"),
    }
    first = 1 - (wide + 1) // 2
    for z in range(first, first + wide):
        x = 2 if z < 1 else 1
        blocks[(x, 0, z)] = STONE
        blocks[(x, 1, z)] = sticky
    return blocks


def in_turn(lanes: list[tuple]) -> list[str]:
    """Slime or honey for each wiper (x, layer, first row, rows, ...): the two do not stick to each other, but a wiper
    of slime that passes another one of slime takes hold of it, and both jam."""
    out, last = {}, {}  # what ends at a layer and row
    for lane in sorted(set(lanes), key=lambda one: (one[1], one[2], one[0])):
        _, y, z, wide, *_ = lane
        beside = last.get((y, z), [])
        out[lane] = SLIME if beside.count(SLIME) < beside.count(HONEY) else HONEY
        last.setdefault((y, z + wide), []).append(out[lane])
    return [out[lane] for lane in lanes]


def shares(wide: int) -> list[tuple[int, int]]:
    """Splits so many rows among wipers side by side, with none left over: first row and width of each."""
    lanes = -(-wide // WIDE)
    edges = [wide * i // lanes for i in range(lanes + 1)]
    return [(a, b - a) for a, b in zip(edges, edges[1:], strict=False)]


_calls = itertools.count(int(time.time()))


def play(rcon: Rcon, **functions: list[str]) -> None:
    """Has the server run lists of commands, one after another, each within one tick."""
    number = next(_calls)
    pack = SERVER / "world/datapacks/eater"
    folder = pack / "data/eater/function"
    folder.mkdir(parents=True, exist_ok=True)
    for old in folder.glob("*.mcfunction"):
        old.unlink()
    (pack / "pack.mcmeta").write_text(
        '{"pack": {"description": "world eater", "min_format": 100, "max_format": 9999}}'
    )
    parts = {}  # the game stops a function after some 65,000 commands
    for name, lines in functions.items():
        for n in range(0, max(len(lines), 1), 30_000):
            parts[f"{name}{n // 30_000 or ''}"] = lines[n : n + 30_000]
    for name, lines in parts.items():
        text = "\n".join(lines).replace("eater:close", f"eater:close_{number}")
        (folder / f"{name}_{number}.mcfunction").write_text(text + "\n")
    rcon("reload")
    for name in parts:
        if name == "close":  # that one is scheduled
            continue
        deadline = time.monotonic() + 60
        while "Unknown" in rcon(f"function eater:{name}_{number}"):
            if time.monotonic() > deadline:
                raise RuntimeError(
                    f"the server did not take {name}_{number}; see its log"
                )
            time.sleep(0.1)
        time.sleep(0.3)


def put_up(
    rcon: Rcon, x0: int, heights: list[int | None], z0: int, length: int
) -> None:
    """Puts down a deck, each lane at a height of its own (None: no lane), and starts all of them in the same tick."""
    blocks, carts, first = lane(length)
    build, start, close = [], [], ["say the lanes are closed"]
    for i, oy in enumerate(heights):
        if oy is None:
            continue
        ox, oz = x0, z0 + 1 + i * PITCH
        for (x, y, z), state in blocks.items():
            where = f"{ox + x} {oy + y} {oz + z}"
            if (x, y, z) == first:
                # the machine goes when a stone in front of it is taken away; the observer itself would set it off twice
                build.append(f"setblock {where} {STONE} strict")
                start.append(f"setblock {where} minecraft:air")
                close.append(f"setblock {where} {state} strict")
            else:
                build.append(f"setblock {where} {state} strict")
        for x, y, z in carts:
            at = f"{ox + x + 0.5} {oy + y + 0.0625} {oz + z + 0.5}"
            build.append(f"summon minecraft:minecart {at}")
    if rcon.within:  # what is scheduled runs in the overworld
        close[1:] = [f"execute in {rcon.within} run {one}" for one in close[1:]]
    start.append("schedule function eater:close 20t")
    play(rcon, build=build, start=start, close=close)


def wipe(
    rcon: Rcon, lanes: list[tuple[int, int, int, int, int | None]], way: int = 1
) -> None:
    """Sends wipers off eastward or (``way`` -1) westward: (x to start from, y of the layer, first row, rows, stop).

    The first water they take is three blocks on. At ``stop`` (x) stand blocks that no piston moves: nothing else keeps
    them from flying on over open water. One stands behind each of them, too. The machine flies either way, and water
    that changes in front of it before the start sends it backwards.
    """
    build, start = [], []
    for (x0, y0, z0, wide, stop), sticky in zip(lanes, in_turn(lanes), strict=True):
        oz = z0 + (wide + 1) // 2 - 1
        if stop is not None:
            build += [
                f"setblock {stop} {y0 + 1} {z} {FIRM} strict" for z in (oz, oz + 1)
            ]
        for (x, y, z), state in wiper(wide, sticky).items():
            if way < 0:
                state = re.sub(
                    "facing=(east|west)", lambda m: f"facing={TURN[m[1]]}", state
                )
            build.append(
                f"setblock {x0 + way * (1 + x)} {y0 + y} {oz + z} {state} strict"
            )
        build.append(f"setblock {x0} {y0 + 1} {oz} {STONE} strict")
        build.append(f"setblock {x0} {y0 + 1} {oz + 1} {FIRM} strict")
        start.append(f"setblock {x0} {y0 + 1} {oz} minecraft:air")
    play(rcon, build=build, start=start)


def clear(rcon: Rcon, *boxes: tuple[int, int, int, int, int, int]) -> None:
    """Takes away what machines there are in boxes, wherever they are in them, and nothing else."""
    machines = [*lane(9)[0].values(), *wiper().values(), HONEY]
    kinds = {state.partition("[")[0] for state in machines}
    kinds |= {"minecraft:piston_head", "minecraft:moving_piston"}
    fills = []
    for kind in ("minecraft:tnt", *sorted(kinds - {"minecraft:tnt"})):
        for x0, y0, z0, x1, y1, z1 in boxes:
            for z in range(z0, z1 + 1, 128):
                box = f"{x0} {y0} {z} {x1} {y1} {min(z + 127, z1)}"
                fills.append(f"fill {box} minecraft:air replace {kind}")
    kills = [f"kill @e[type=minecraft:{kind}]" for kind in ("minecart", "tnt", "item")]
    rcon("tick freeze")
    play(rcon, clear=[*kills, *fills, *kills])
    rcon("tick unfreeze")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("x", type=int)
    parser.add_argument("z", type=int)
    parser.add_argument("--length", type=int, default=96)
    parser.add_argument("--lanes", type=int, default=16)
    parser.add_argument("--height", type=int, required=True, help="y of the rails")
    parser.add_argument(
        "--wiper", action="store_true", help="machines that take water away"
    )
    parser.add_argument("--clear", action="store_true", help="take the deck away")
    a = parser.parse_args()
    south = a.z + a.lanes * (WIDE if a.wiper else PITCH)
    if a.clear:
        box = (
            a.x - 12,
            a.height - 2,
            a.z - 4,
            a.x + a.length + 12,
            a.height + 3,
            south + 4,
        )
        clear(Rcon(), box)
    elif a.wiper:
        rows = [a.z + i * WIDE for i in range(a.lanes)]
        wipe(Rcon(), [(a.x - 6, a.height, z, WIDE, None) for z in rows])
    else:
        put_up(Rcon(), a.x, [a.height] * a.lanes, a.z, a.length)


if __name__ == "__main__":
    main()
