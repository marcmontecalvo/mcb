# ruff: noqa: E501
"""Potion, enchantment, fluid, climbing and soft-landing scenarios for scripts/record-move.py.

docs/MOVEMENT_RECORDINGS.md. Same vocabulary as scripts/move_scenarios.py: offsets are from the home
feet cell (y -1 is the stone floor) and the body faces +z. The recorder reads effects and enchantments
off the player, so no scenario writes a script header of its own.
"""

from move_scenarios import IDLE, WALK30_STOP, WALK40, box, cell, floor, hold, pit, pool

# Long enough for any playlist here to end with the effect still on.
EFFECT_TICKS = 1200
SPRINT = [hold(IDLE), hold(30, forward=1, sprint=True), hold(40)]
SPRINT_JUMP = [hold(IDLE), hold(30, forward=1, sprint=True, jump=True), hold(40)]
SNEAK = [hold(IDLE), hold(40, forward=1, sneak=True), hold(IDLE)]
JUMPS = [hold(IDLE), hold(40, jump=True), hold(40)]
# Off the edge of a shaft that starts three blocks ahead.
DROP = [hold(IDLE), hold(30, forward=1), hold(60)]


def effect(name, level=1, ticks=EFFECT_TICKS):
    return {"effect": f"minecraft:{name}", "amplifier": level - 1, "ticks": ticks}


def enchanted(slot, item, enchantment, level):
    return {
        "slot": slot,
        "item": f"minecraft:{item}",
        "enchantments": {f"minecraft:{enchantment}": level},
    }


def scene(play, place=None, equip=None, effects=None):
    setup = {
        key: value
        for key, value in (("place", place), ("equip", equip), ("effects", effects))
        if value
    }
    return {"setup": setup, "play": play}


def potions():
    out = {
        "speed-1": scene(SPRINT, effects=[effect("speed", 1)]),
        "speed-2": scene(SPRINT, effects=[effect("speed", 2)]),
        "speed-sprint-jump": scene(SPRINT_JUMP, effects=[effect("speed", 2)]),
        "jump-boost-sprint-jump": scene(SPRINT_JUMP, effects=[effect("jump_boost", 2)]),
        "slow-falling": scene(
            [hold(IDLE), hold(30, forward=1), hold(120)],
            place=pit(12),
            effects=[effect("slow_falling")],
        ),
        "levitation-1": scene(
            [hold(IDLE), hold(40), hold(20, forward=1)],
            effects=[effect("levitation", 1)],
        ),
        "levitation-2": scene(
            [hold(IDLE), hold(40), hold(20, forward=1)],
            effects=[effect("levitation", 2)],
        ),
        "levitation-then-slow-falling": scene(
            [hold(200)],
            effects=[effect("levitation", 2, 60), effect("slow_falling", 1, 600)],
        ),
        "blindness-sprint": scene(SPRINT, effects=[effect("blindness")]),
        # these three change digging or sight only; the recordings pin that down
        "haste-sprint-jump": scene(SPRINT_JUMP, effects=[effect("haste", 2)]),
        "mining-fatigue-sprint-jump": scene(
            SPRINT_JUMP, effects=[effect("mining_fatigue", 3)]
        ),
        "nausea-sprint-jump": scene(SPRINT_JUMP, effects=[effect("nausea")]),
        "jump-boost-slime": scene(
            JUMPS,
            place=floor("minecraft:slime_block", -1, 3),
            effects=[effect("jump_boost", 2)],
        ),
    }
    for level in (1, 2, 4, 7):
        out[f"slowness-{level}"] = scene(WALK40, effects=[effect("slowness", level)])
    for level in (1, 2, 5):
        out[f"jump-boost-{level}"] = scene(JUMPS, effects=[effect("jump_boost", level)])
    return out


def enchantments():
    out = {}
    soul = floor("minecraft:soul_sand", -1, 14)
    swim = pool(3, z0=2, z1=14)
    for level in (1, 2, 3):
        out[f"swift-sneak-{level}"] = scene(
            SNEAK, equip=[enchanted("legs", "iron_leggings", "swift_sneak", level)]
        )
        out[f"soul-speed-{level}"] = scene(
            WALK30_STOP,
            place=soul,
            equip=[enchanted("feet", "iron_boots", "soul_speed", level)],
        )
        out[f"depth-strider-{level}"] = scene(
            [hold(IDLE), hold(60, forward=1, jump=True), hold(20)],
            place=swim,
            equip=[enchanted("feet", "iron_boots", "depth_strider", level)],
        )
    out["soul-speed-jump-to-ice"] = scene(
        [hold(IDLE), hold(40, forward=1, sprint=True, jump=True), hold(40)],
        place=floor("minecraft:soul_sand", -1, 6)
        + floor("minecraft:packed_ice", 7, 18),
        equip=[enchanted("feet", "iron_boots", "soul_speed", 3)],
    )
    out["dolphins-grace"] = scene(
        [hold(IDLE), hold(60, forward=1, jump=True), hold(30)],
        place=swim,
        effects=[effect("dolphins_grace")],
    )
    return out


def fluids():
    safe = [effect("fire_resistance")]
    shaft = box("minecraft:stone", (-1, 1), (-7, -7), (3, 5))
    return {
        "lava-walk": scene(
            [hold(IDLE), hold(80, forward=1), hold(IDLE)],
            place=pool_of("lava", 1),
            effects=safe,
        ),
        "lava-swim": scene(
            [hold(IDLE), hold(80, forward=1, jump=True), hold(20)],
            place=pool_of("lava", 3),
            effects=safe,
        ),
        "lava-sink": scene(
            [hold(IDLE), hold(30, forward=1), hold(60), hold(40, jump=True)],
            place=pool_of("lava", 4),
            effects=safe,
        ),
        "bubble-up": scene(
            [hold(IDLE), hold(20, forward=1), hold(80)],
            place=swap(shaft, "minecraft:soul_sand")
            + box("minecraft:bubble_column[drag=false]", (-1, 1), (-6, -1), (3, 5)),
        ),
        "bubble-down": scene(
            [hold(IDLE), hold(20, forward=1), hold(80)],
            place=swap(shaft, "minecraft:magma_block")
            + box("minecraft:bubble_column[drag=true]", (-1, 1), (-6, -1), (3, 5)),
            effects=safe,
        ),
    }


def pool_of(fluid, depth):
    return swap(pool(depth), f"minecraft:{fluid}", "minecraft:water")


def swap(cells, state, only=None):
    """The same cells holding `state` (only those that held `only`, when given)."""
    return [
        {**c, "state": state} if only is None or c["state"] == only else c
        for c in cells
    ]


def ladder_wall(state, height=5):
    """A climbable column three blocks ahead against a stone wall."""
    return box("minecraft:stone", (0, 0), (0, height), (4, 4)) + [
        cell(state, 0, y, 3) for y in range(height)
    ]


def climbing():
    ladder = ladder_wall("minecraft:ladder[facing=north]")
    up = [hold(IDLE), hold(25, forward=1), hold(30, forward=1)]
    scaffold = box("minecraft:scaffolding[distance=0]", (0, 0), (0, 4), (3, 3))
    return {
        "ladder-down": scene([*up, hold(60)], place=ladder),
        "ladder-sneak": scene([*up, hold(30, sneak=True), hold(30)], place=ladder),
        "vine-up": scene(
            [*up, hold(40)], place=ladder_wall("minecraft:vine[south=true]")
        ),
        "scaffolding-up": scene(
            [hold(IDLE), hold(17, forward=1), hold(40, jump=True), hold(30)],
            place=scaffold,
        ),
        "scaffolding-down": scene(
            [
                hold(IDLE),
                hold(17, forward=1),
                hold(40, jump=True),
                hold(40, sneak=True),
                hold(20),
            ],
            place=scaffold,
        ),
        "trapdoor-ladder": scene(
            [hold(IDLE), hold(25, forward=1), hold(60, forward=1), hold(30)],
            place=ladder
            + [
                cell(
                    "minecraft:oak_trapdoor[facing=north,half=bottom,open=true]",
                    0,
                    5,
                    3,
                )
            ],
        ),
    }


def filled(state, low=-8, high=-6):
    """A drop of 8 with the bottom cells of the shaft holding `state`."""
    return pit(8) + box(state, (-1, 1), (low, high), (3, 5))


def falls():
    boots = enchanted("feet", "iron_boots", "feather_falling", 4)
    helmet = {"slot": "head", "item": "minecraft:iron_helmet"}
    bed = "minecraft:red_bed[facing=south,part={}]"
    return {
        "fall-armor": scene(DROP, place=pit(10), equip=[helmet, boots]),
        "fall-resistance": scene(
            DROP, place=pit(10), effects=[effect("resistance", 2)]
        ),
        "fall-jump-boost": scene(DROP, place=pit(7), effects=[effect("jump_boost", 2)]),
        "fall-water-3": scene(DROP, place=filled("minecraft:water", -8, -6)),
        "fall-slime-sneak": scene(
            [hold(IDLE), hold(30, forward=1), hold(60, sneak=True)],
            place=pit(10, "minecraft:slime_block"),
        ),
        "fall-hay": scene(DROP, place=pit(8, "minecraft:hay_block")),
        "fall-cobweb": scene(DROP, place=filled("minecraft:cobweb")),
        "fall-powder-snow": scene(DROP, place=filled("minecraft:powder_snow")),
        "fall-scaffolding": scene(
            DROP, place=filled("minecraft:scaffolding[distance=0]")
        ),
        # One block wide, so the body stays against the vines on the far wall.
        "fall-vine": scene(
            [hold(IDLE), hold(20, forward=1), hold(80)],
            place=pit(8, z0=3, z1=3)
            + box("minecraft:stone", (-1, 1), (-8, -1), (4, 4))
            + box("minecraft:vine[south=true]", (-1, 1), (-8, -4), (3, 3)),
        ),
        # Age 0 bushes hold the body without hurting it.
        "fall-berries": scene(
            DROP,
            place=pit(8, "minecraft:grass_block")
            + box("minecraft:sweet_berry_bush[age=0]", (-1, 1), (-8, -8), (3, 5)),
        ),
        "berry-bush-walk": scene(
            WALK40,
            place=box("minecraft:grass_block", (0, 0), (-1, -1), (3, 5))
            + box("minecraft:sweet_berry_bush[age=0]", (0, 0), (0, 0), (3, 5)),
        ),
        # Feet first, then the head that completes each bed, so neither is dropped by an update.
        "fall-bed": scene(
            [hold(IDLE), hold(30, forward=1), hold(100)],
            place=pit(8, z0=3, z1=6)
            + [
                cell(bed.format(part), x, -8, z + dz)
                for x in (-1, 0, 1)
                for z in (3, 5)
                for part, dz in (("foot", 0), ("head", 1))
            ],
        ),
    }


SCENARIOS = {**potions(), **enchantments(), **fluids(), **climbing(), **falls()}
