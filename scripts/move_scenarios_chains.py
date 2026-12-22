"""Deep swimming, pure strafe and chained scenarios for scripts/record-move.py.

docs/MOVEMENT_RECORDINGS.md. Same vocabulary as scripts/move_scenarios.py:
offsets are from the home feet cell (y -1 is the stone floor), the body faces +z.
"""

from move_scenarios import IDLE, box, cell, floor, hold, on, pit, pool
from move_scenarios_items import ELYTRA

SPRINT_JUMP = {"forward": 1, "sprint": True, "jump": True}


def swims():
    deep = {"place": pool(4, 3, 16)}
    out = {
        "water-swim-walk": on(deep, [hold(IDLE), hold(90, forward=1), hold(IDLE)]),
        "water-swim-sprint": on(
            deep, [hold(IDLE), hold(90, forward=1, sprint=True), hold(IDLE)]
        ),
        # out over the floor, which stands just above the surface
        "water-exit-jump": on(
            {"place": pool(3, 3, 7)},
            [hold(IDLE), hold(80, forward=1, jump=True), hold(IDLE)],
        ),
        # two blocks over the floor: swimming into it never gets the body out
        "water-wall-too-high": on(
            {"place": pool(3, 3, 7) + box("minecraft:stone", (-2, 2), (0, 1), (8, 12))},
            [hold(IDLE), hold(80, forward=1, jump=True), hold(IDLE)],
        ),
    }
    for name, side in (("strafe-left", 1), ("strafe-right", -1)):
        out[name] = on({}, [hold(IDLE), hold(40, strafe=side), hold(IDLE)])
    return out


def bubble_glide():
    """Up a soul sand column into the air, then press jump until the wings open."""
    column = (
        pit(6, "minecraft:soul_sand")
        + box("minecraft:bubble_column[drag=false]", (-1, 1), (-6, -1), (3, 5))
    )  # fmt: skip
    presses = [step for _ in range(30) for step in (hold(1, jump=True), hold(1))]
    return {
        "setup": {"place": column, "equip": ELYTRA},
        # coast off the lip and into the column before the first press
        "play": [hold(IDLE), hold(18, forward=1), hold(12), *presses, hold(40)],
        "script": {"elytra": True},
    }


def chains():
    ladder = "minecraft:ladder[facing=north,waterlogged={}]"
    return {
        "chain-sprint-jump-water-bank": on(
            {"place": pool(3, 4, 8)},
            [hold(IDLE), hold(70, **SPRINT_JUMP), hold(IDLE)],
        ),
        # a block over the floor: the sprint dies against it and the body floats there
        "chain-sprint-jump-water-wall": on(
            {"place": pool(3, 4, 8) + box("minecraft:stone", (-2, 2), (0, 0), (9, 14))},
            [hold(IDLE), hold(70, **SPRINT_JUMP), hold(IDLE)],
        ),
        "chain-ice-soul-sand": on(
            {
                "place": floor("minecraft:ice", -1, 4)
                + floor("minecraft:soul_sand", 5, 16)
            },
            [hold(IDLE), hold(40, **SPRINT_JUMP), hold(30)],
        ),
        # Sprint into the honey wall, slide down it and land in the water.
        "chain-honey-slide-water": on(
            {
                "place": pit(8, "minecraft:stone", 3, 4)
                + box("minecraft:honey_block", (-1, 1), (-8, -1), (5, 5))
                + box("minecraft:water", (-1, 1), (-8, -7), (3, 4))
            },
            [hold(IDLE), hold(30, forward=1, sprint=True), hold(80)],
        ),
        "chain-bubble-glide": bubble_glide(),
        # Fall into the water, swim to the far wall, climb the ladder out.
        "chain-water-ladder-out": on(
            {
                "place": pit(8)
                + box("minecraft:water", (-1, 1), (-8, -6), (3, 5))
                + box("minecraft:stone", (-1, 1), (-8, -1), (6, 6))
                + [cell(ladder.format("true"), 0, y, 5) for y in range(-8, -5)]
                + [cell(ladder.format("false"), 0, y, 5) for y in range(-5, 0)]
            },
            [
                hold(IDLE),
                hold(20, forward=1),
                hold(140, forward=1, jump=True),
                hold(20),
            ],
        ),
    }


SCENARIOS = {**swims(), **chains()}
