# ruff: noqa: E501
"""Block-only movement scenarios for scripts/record-move.py (docs/MOVEMENT_RECORDINGS.md, groups A to D).

A scenario is {"setup": <lab kit fields>, "play": <holds>}. Offsets are from the home feet cell (y 0 is the
body's feet, y -1 the stone floor); the body faces +z (yaw 0), so everything is laid ahead along +z.
"""

IDLE = 10


def hold(ticks, **keys):
    return {"ticks": ticks, **keys}


def cell(state, x, y, z):
    return {"state": state, "offset": [x, y, z]}


def box(state, xs, ys, zs):
    """Every cell of the box (inclusive ranges as (lo, hi))."""
    return [
        cell(state, x, y, z)
        for x in range(xs[0], xs[1] + 1)
        for y in range(ys[0], ys[1] + 1)
        for z in range(zs[0], zs[1] + 1)
    ]


def floor(state, z0=-1, z1=14, half=1):
    """The floor row (y -1) replaced by one block, a strip along +z."""
    return box(state, (-half, half), (-1, -1), (z0, z1))


def pit(depth, bottom="minecraft:stone", z0=3, z1=5):
    """A 3 wide shaft dug into the floor, `depth` cells deep, with `bottom` under it."""
    return box("minecraft:air", (-1, 1), (-depth, -1), (z0, z1)) + box(
        bottom, (-1, 1), (-depth - 1, -depth - 1), (z0, z1)
    )


def pool(depth, z0=3, z1=9, half=2):
    """A water pool replacing the floor: `depth` cells of water over stone."""
    return box("minecraft:water", (-half, half), (-depth, -1), (z0, z1)) + box(
        "minecraft:stone", (-half, half), (-depth - 1, -depth - 1), (z0, z1)
    )


def on(setup, play):
    return {"setup": setup, "play": play}


def bare(play):
    return {"setup": {}, "play": play}


WALK40 = [hold(IDLE), hold(40, forward=1), hold(IDLE)]
SPRINT30_STOP = [hold(IDLE), hold(30, forward=1, sprint=True), hold(40)]
WALK30_STOP = [hold(IDLE), hold(30, forward=1), hold(40)]


def falls():
    out = {}
    for height in (3, 4, 5, 10):
        out[f"fall-{height}"] = on(
            {"place": pit(height)}, [hold(IDLE), hold(30, forward=1), hold(40)]
        )
    out["cliff-walk-off"] = on(
        {"place": pit(6, "minecraft:stone", 3, 12)},
        # Ends within 8 ticks of the landing: after that the live game starts natural regeneration, which the simulator does not model.
        [hold(IDLE), hold(30, forward=1, sprint=True), hold(2)],
    )
    out["fall-water-1"] = on(
        {
            "place": pit(20, "minecraft:stone")
            + box("minecraft:water", (-1, 1), (-20, -20), (3, 5))
        },
        WALK40,
    )
    out["fall-water-20"] = on(
        {
            "place": pit(20, "minecraft:stone")
            + box("minecraft:water", (-1, 1), (-20, -1), (3, 5))
        },
        [hold(IDLE), hold(30, forward=1), hold(60)],
    )
    # A honey side while falling: the shaft's far wall is honey, the body sprints into it.
    out["honey-wall-slide"] = on(
        {
            "place": pit(8, "minecraft:stone", 3, 4)
            + box("minecraft:honey_block", (-1, 1), (-8, -1), (5, 5))
        },
        [hold(IDLE), hold(30, forward=1, sprint=True), hold(30)],
    )
    # Ladders fill the shaft's far column: the body falls onto them, grabs and holds on.
    out["fall-ladder"] = on(
        {
            "place": pit(8, "minecraft:stone", 3, 4)
            + box("minecraft:stone", (0, 0), (-9, 0), (5, 5))
            + [cell("minecraft:ladder[facing=north]", 0, y, 4) for y in range(-8, 0)]
        },
        [hold(IDLE), hold(40, forward=1), hold(40)],
    )
    return out


def fluids():
    out = {}
    # A sealed channel with explicit flow levels: the recorded world is a start-of-run snapshot, so water
    # that would spread during play must already be placed, and the walls keep it from spreading elsewhere.
    channel = (
        box("minecraft:stone", (-1, -1), (0, 1), (-3, 6))
        + box("minecraft:stone", (1, 1), (0, 1), (-3, 6))
        + box("minecraft:stone", (0, 0), (0, 1), (-3, -3))
        + box("minecraft:stone", (0, 0), (0, 1), (6, 6))
    )
    # flows toward +z: the source at z=-2, one level thinner every cell
    out["flowing-water-with"] = on(
        {
            "place": channel
            + [cell("minecraft:water", 0, 0, -2)]
            + [cell(f"minecraft:water[level={z + 2}]", 0, 0, z) for z in range(-1, 6)]
        },
        [hold(50), hold(60, forward=1), hold(IDLE)],
    )
    # flows toward -z: the source at z=5
    out["flowing-water-against"] = on(
        {
            "place": channel
            + [cell("minecraft:water", 0, 0, 5)]
            # source outward: a flowing cell placed before its feeder drains on the first fluid tick
            + [
                cell(f"minecraft:water[level={5 - z}]", 0, 0, z)
                for z in range(4, -3, -1)
            ]
        },
        [hold(50), hold(60, forward=1), hold(IDLE)],
    )
    # The body starts inside a pool with a stone ceiling two cells over the floor: eyes under water.
    out["water-eyes-under"] = on(
        {
            "place": box("minecraft:stone", (-3, 3), (-4, -4), (-2, 9))
            + box("minecraft:stone", (-3, 3), (2, 2), (-2, 9))
            + box("minecraft:stone", (-3, -3), (-3, 1), (-2, 9))
            + box("minecraft:stone", (3, 3), (-3, 1), (-2, 9))
            + box("minecraft:stone", (-2, 2), (-3, 1), (-2, -2))
            + box("minecraft:stone", (-2, 2), (-3, 1), (9, 9))
            + box("minecraft:water", (-2, 2), (-3, 1), (-1, 8))
        },
        [hold(IDLE), hold(40, forward=1), hold(30, jump=True), hold(IDLE)],
    )
    out["powder-snow-out"] = on(
        {"place": box("minecraft:powder_snow", (-1, 1), (-3, 0), (-1, 3))},
        [hold(IDLE), hold(40, forward=1, jump=True), hold(IDLE)],
    )
    out["water-walk-in"] = on(
        {"place": pool(3)}, [hold(IDLE), hold(60, forward=1), hold(IDLE)]
    )
    out["water-sprint-in"] = on(
        {"place": pool(3)}, [hold(IDLE), hold(60, forward=1, sprint=True), hold(IDLE)]
    )
    out["water-sink"] = on(
        {"place": pool(5, 2, 8)}, [hold(IDLE), hold(30, forward=1), hold(40)]
    )
    out["water-surface"] = on(
        {"place": pool(5, 2, 8)},
        [hold(IDLE), hold(30, forward=1), hold(30), hold(40, jump=True)],
    )
    out["water-sneak"] = on(
        {"place": pool(5, 2, 8)},
        [hold(IDLE), hold(30, forward=1), hold(30, sneak=True)],
    )
    out["water-shallow"] = on(
        {"place": pool(1)}, [hold(IDLE), hold(60, forward=1, sprint=True), hold(IDLE)]
    )
    out["water-bank-jump"] = on(
        {"place": pool(3, 3, 7) + box("minecraft:stone", (-2, 2), (0, 0), (8, 12))},
        [hold(IDLE), hold(60, forward=1, jump=True), hold(IDLE)],
    )
    return out


def surfaces():
    out = {}
    for name, block in (
        ("ice", "minecraft:ice"),
        ("packed-ice", "minecraft:packed_ice"),
        ("blue-ice", "minecraft:blue_ice"),
        ("slime", "minecraft:slime_block"),
        ("soul-sand", "minecraft:soul_sand"),
        ("honey", "minecraft:honey_block"),
    ):
        # The body stands on the surface from the start: idle, move, release.
        out[f"{name}-sprint"] = on({"place": floor(block, -1, 14)}, SPRINT30_STOP)
        out[f"{name}-walk"] = on({"place": floor(block, -1, 14)}, WALK30_STOP)
        out[f"{name}-jump"] = on(
            {"place": floor(block, -1, 14)},
            [hold(IDLE), hold(30, forward=1, sprint=True, jump=True), hold(40)],
        )
    out["fall-slime"] = on(
        {"place": pit(10, "minecraft:slime_block")},
        [hold(IDLE), hold(30, forward=1), hold(120)],
    )
    out["fall-honey"] = on(
        {"place": pit(10, "minecraft:honey_block")},
        [hold(IDLE), hold(30, forward=1), hold(60)],
    )
    # Floors that change speed without ice-like slide: a block as the floor, or a thin layer on top of it.
    for name, block in (
        ("soul-soil", "minecraft:soul_soil"),
        ("mud", "minecraft:mud"),
        ("sand", "minecraft:sand"),
    ):
        out[f"{name}-walk"] = on({"place": floor(block, -1, 14)}, WALK30_STOP)
        out[f"{name}-sprint"] = on({"place": floor(block, -1, 14)}, SPRINT30_STOP)
    out["carpet-sprint"] = on(
        {"place": box("minecraft:white_carpet", (-1, 1), (0, 0), (2, 14))},
        SPRINT30_STOP,
    )
    out["snow-layers-walk"] = on(
        {"place": box("minecraft:snow[layers=8]", (-1, 1), (0, 0), (3, 14))},
        WALK30_STOP,
    )
    out["snow-layers-sprint"] = on(
        {"place": box("minecraft:snow[layers=3]", (-1, 1), (0, 0), (3, 14))},
        SPRINT30_STOP,
    )
    out["cobweb-walk"] = on(
        {"place": box("minecraft:cobweb", (0, 0), (0, 1), (3, 5))}, WALK40
    )
    out["ladder-up"] = on(
        {
            "place": box("minecraft:stone", (0, 0), (0, 5), (4, 4))
            + [cell("minecraft:ladder[facing=north]", 0, y, 3) for y in range(0, 5)]
        },
        [hold(IDLE), hold(25, forward=1), hold(30), hold(30, forward=1)],
    )
    return out


def on_foot():
    out = {
        "sprint-stop": bare(SPRINT30_STOP),
        "walk-stop": bare(WALK30_STOP),
        "sneak-stop": bare([hold(IDLE), hold(30, forward=1, sneak=True), hold(40)]),
        "sprint-jump-stop": bare(
            [
                hold(IDLE),
                hold(10, forward=1, sprint=True),
                hold(1, forward=1, sprint=True, jump=True),
                hold(40),
            ]
        ),
        "head-bump": on(
            {"place": box("minecraft:stone", (-1, 1), (2, 2), (-1, 1))},
            [hold(IDLE), hold(30, jump=True), hold(IDLE)],
        ),
        "step-up-walk": on(
            {
                "place": [cell("minecraft:stone", 0, 0, 3)]
                + [cell("minecraft:stone", -1, 0, 3), cell("minecraft:stone", 1, 0, 3)]
            },
            WALK40,
        ),
        "step-up-jump": on(
            {"place": box("minecraft:stone", (-1, 1), (0, 0), (3, 3))},
            [hold(IDLE), hold(40, forward=1, jump=True), hold(IDLE)],
        ),
        "slab-walk": on(
            {
                "place": box(
                    "minecraft:stone_slab[type=bottom]", (-1, 1), (0, 0), (3, 6)
                )
            },
            WALK40,
        ),
        "stair-walk": on(
            {
                "place": box(
                    "minecraft:stone_stairs[facing=east,half=bottom]",
                    (-1, 1),
                    (0, 0),
                    (3, 3),
                )
            },
            WALK40,
        ),
        "sneak-edge": on(
            {
                "place": box("minecraft:air", (-1, 1), (-1, -1), (3, 9))
                + box("minecraft:stone", (-1, 1), (-3, -3), (3, 9))
            },
            [hold(IDLE), hold(60, forward=1, sneak=True), hold(IDLE)],
        ),
        "walk-off-edge": on(
            {
                "place": box("minecraft:air", (-1, 1), (-1, -1), (3, 9))
                + box("minecraft:stone", (-1, 1), (-3, -3), (3, 9))
            },
            [hold(IDLE), hold(30, forward=1), hold(30)],
        ),
        "crawl": on(
            {"place": box("minecraft:stone", (-1, 1), (1, 1), (3, 8))},
            [hold(IDLE), hold(40, forward=1), hold(IDLE)],
        ),
    }
    return out


def batch_one():
    scenarios = {}
    for group in (on_foot(), falls(), fluids(), surfaces()):
        scenarios.update(group)
    return scenarios


SCENARIOS = batch_one()
