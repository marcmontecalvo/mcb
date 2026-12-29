# ruff: noqa: E501
"""Item movement scenarios for the move recorder (docs/MOVEMENT_RECORDINGS.md groups C, F, G and the item combos of H).

Covers elytra glides, rockets mid-glide, Riptide, wind charges (including thrown down plus a jump), knockback
and explosions. An entry is

    {"setup": <lab kit fields>, "script": <MoveScript header Setup>, "pitch": <Start.pitch>, "lift": <blocks>, "play": <holds>}

- ``setup``: the lab kit (place, equip, effects, inventory ...) exactly as in ``scripts/record-move.py``. Offsets are
  from the home feet cell (y 0 is the feet, y -1 the stone floor); the body faces +z (yaw 0).
- ``script``: the MoveScript header ``Setup`` (elytra, depthStrider, riptide, featherFalling, food, fallDistance,
  effects, crawling) the replay applies. Only keys the replay knows are used.
- ``pitch``: ``Start.pitch`` in degrees (positive looks down); absent means 0.
- ``lift``: the body starts this many blocks above the home feet cell (a tower scene); absent means 0. The
  scenario's own ``place`` builds the platform under it.
- ``play``: holds. A hold has ``ticks`` and any of forward, strafe, turn, jump, sprint, sneak, use, ``tilt`` (pitch
  change per tick, positive looks down) and ``act`` (one item action on the first tick of the hold).

``act`` strings use offsets from the home feet cell for positions (``wind_burst:x,y,z`` and
``explosion:x,y,z,r,m[,res]``); ``absolute_act`` turns them into the world coordinates the replay reads once the
start is known. The others carry no position: ``wind_charge`` and ``ender_pearl`` (thrown along the look), ``rocket:<lifetime ticks>``, ``riptide:<level>``,
``knockback:<strength>,<dx>,<dz>[,<resistance>]``, ``lunge:<level>`` (a spear jab with that Lunge level) and
``smash`` (a mace blow on a target that is put there for that tick).
"""

IDLE = 10
ELYTRA = [{"slot": "chest", "item": "minecraft:elytra"}]
POSITION_ACTS = {"wind_burst": (0, 1, 2), "explosion": (0, 1, 2)}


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


def pool(depth, z0=3, z1=9, half=2):
    """A water pool replacing the floor: `depth` cells of water over stone."""
    return box("minecraft:water", (-half, half), (-depth, -1), (z0, z1)) + box(
        "minecraft:stone", (-half, half), (-depth - 1, -depth - 1), (z0, z1)
    )


def scene(setup=None, play=(), script=None, pitch=None, lift=None, radius=None):
    out = {"setup": setup or {}, "play": list(play)}
    if script:
        out["script"] = script
    if pitch is not None:
        out["pitch"] = pitch
    if lift:
        out["lift"] = lift
    if radius:
        out["radius"] = radius
    return out


def absolute_act(act, home):
    """The act with its position offsets moved to world coordinates (`home` is the feet cell x, y, z)."""
    name, _, args = act.partition(":")
    slots = POSITION_ACTS.get(name)
    if not slots:
        return act
    parts = args.split(",")
    for slot, base in zip(slots, home, strict=True):
        parts[slot] = f"{float(parts[slot]) + base:g}"
    return f"{name}:{','.join(parts)}"


# A 3x3 stone platform `lift` blocks up, so the glide scenes start high.
def tower(lift):
    return box("minecraft:stone", (-1, 1), (lift - 1, lift - 1), (-1, 1))


GLIDE_LIFT = 30
# Walk off the platform edge, fall a few ticks, then press jump in the air: the rising edge opens the wings.
DEPLOY = [
    hold(IDLE),
    hold(14, forward=1, sprint=True),
    hold(6, forward=1),
    hold(1, jump=True, forward=1),
]


def glide_setup(*extra, lift=GLIDE_LIFT):
    return {"place": tower(lift) + list(extra), "equip": ELYTRA}


def glide(play, *extra, pitch=0, lift=GLIDE_LIFT):
    return scene(
        glide_setup(*extra, lift=lift),
        DEPLOY + play,
        script={"elytra": True},
        pitch=pitch,
        lift=lift,
    )


def rockets(entry, flight):
    entry["setup"]["inventory"] = [
        {"item": "minecraft:firework_rocket", "count": 8, "flight": flight}
    ]
    return entry


# High enough to open the wings and level off, low enough to be a few blocks over the floor at the boost:
# glide-flat has dropped SETTLE_DROP blocks by GLIDE_SETTLE ticks after the wings open, which leaves about 5
# at LOW_LIFT, and about 3 and 7 at the other two LOW_LIFTS.
# (At a lift of 5 the body reached the floor before the wings could open: recording 20261222T024612Z.)
LOW_LIFT = 18
LOW_LIFTS = (15, 16, LOW_LIFT, 20)
SETTLE_DROP = 13
GLIDE_SETTLE = 13


def ground_charge(down, lift):
    """Look ``down`` degrees, throw, look back: the charge keeps the body's speed, so it bursts underneath."""
    return glide(
        [
            hold(GLIDE_SETTLE - 1, forward=1),
            hold(1, forward=1, tilt=down),
            hold(1, forward=1, act="wind_charge"),
            hold(1, forward=1, tilt=-down),
            hold(45, forward=1),
        ],
        lift=lift,
    )


CHARGE_COOLDOWN = 10


def behind_charges(down, lift, count):
    """Flick round, throw down behind, flick back: the burst then lands behind the body and pushes it on."""
    steps = [hold(GLIDE_SETTLE, forward=1)]
    for _ in range(count):
        steps += [
            hold(1, forward=1, turn=180.0, tilt=down, act="wind_charge"),
            hold(1, forward=1, turn=-180.0, tilt=-down),
            hold(CHARGE_COOLDOWN - 1, forward=1),
        ]
    used = sum(s["ticks"] for s in steps)
    return glide([*steps, hold(GLIDE_SETTLE + 47 - used, forward=1)], lift=lift)


SKIM_THROWS = (52, 95)  # the glide is back about 0.5 blocks over the floor
SKIM_TICKS = 140


def skim():
    """Low throws behind, each timed to the glide skimming the floor, which is when the burst pushes."""
    steps, at = [], sum(s["ticks"] for s in DEPLOY)
    for tick in SKIM_THROWS:
        steps += [
            hold(tick - at, forward=1),
            hold(1, forward=1, turn=180.0, tilt=60, act="wind_charge"),
            hold(1, forward=1, turn=-180.0, tilt=-60),
        ]
        at = tick + 2
    return glide([*steps, hold(SKIM_TICKS - at, forward=1)], lift=15)


def glide_boosts():
    """A wind charge used while gliding, against a rocket and against nothing, from the same start."""
    out = {}
    # In open air a charge thrown ahead outruns the body and has nothing to burst on.
    out["glide-windcharge-open"] = glide(
        [hold(6, forward=1), hold(1, act="wind_charge"), hold(69, forward=1)]
    )
    settle = hold(GLIDE_SETTLE, forward=1)
    out["glide-low"] = glide([settle, hold(47, forward=1)], lift=LOW_LIFT)
    out["glide-low-rocket"] = rockets(
        glide(
            [settle, hold(1, forward=1, act="rocket:22"), hold(46, forward=1)],
            lift=LOW_LIFT,
        ),
        1,
    )
    for lift in LOW_LIFTS:
        tag = "" if lift == LOW_LIFT else f"-{lift - SETTLE_DROP}"
        out.setdefault(
            f"glide-low{tag}", glide([settle, hold(47, forward=1)], lift=lift)
        )
        out[f"glide-low{tag}-windcharge"] = ground_charge(90, lift)
        out[f"glide-low{tag}-windcharge-60"] = ground_charge(60, lift)
    for lift in (15, 16):
        name = f"glide-low-{lift - SETTLE_DROP}"
        out[f"{name}-behind-45"] = behind_charges(45, lift, 1)
        out[f"{name}-behind-60"] = behind_charges(60, lift, 1)
        out[f"{name}-chain-60"] = behind_charges(60, lift, 3)
    out["glide-low-2-skim"] = skim()
    return out


def strafing():
    """Forward plus strafe with the look turned 45 degrees, against going straight, and strafe in a glide."""
    out = {}
    for gait, keys in (
        ("walk", {}),
        ("sprint", {"sprint": True}),
        ("sprint-jump", {"sprint": True, "jump": True}),
    ):
        out[f"strafe-straight-{gait}"] = scene(
            {},
            [hold(IDLE), hold(1), hold(40, forward=1, **keys), hold(IDLE)],
        )
        # Forward and left strafe together head 45 degrees left of the look, so the look turns 45 right.
        out[f"strafe-45-{gait}"] = scene(
            {},
            [
                hold(IDLE),
                hold(1, turn=45.0),
                hold(40, forward=1, strafe=1, **keys),
                hold(IDLE),
            ],
        )
    out["strafe-45-air-sprint-jump"] = scene({}, air_strafe_jumps(40))
    out["glide-strafe"] = glide([hold(80, forward=1, strafe=1)])
    return out


def air_strafe_jumps(ticks, period=12):
    """Sprint jumps that take off facing straight ahead and strafe at 45 degrees only in the air, so the jump's push stays along the path."""
    play = [hold(IDLE), hold(1)]
    run = {"sprint": True, "jump": True, "forward": 1}
    for first in range(0, ticks, period):
        play.append(hold(1, turn=-45.0 if first else 0.0, **run))
        air = min(period - 1, ticks - first - 1)
        if air:
            play.append(hold(1, turn=45.0, strafe=1, **run))
        if air > 1:
            play.append(hold(air - 1, strafe=1, **run))
    return [*play, hold(IDLE)]


def gliding():
    out = {}
    out["glide-flat"] = glide([hold(80, forward=1)])
    # Dives pull up to 18 degrees above level: held at 45 degrees from this height the body dies.
    out["glide-dive"] = glide(
        [
            hold(9, tilt=5, forward=1),
            hold(12, forward=1),
            hold(9, tilt=-7, forward=1),
            hold(60, forward=1),
        ]
    )
    out["glide-climb"] = glide(
        [
            hold(9, tilt=5, forward=1),
            hold(40, forward=1),
            hold(15, tilt=-5, forward=1),
            hold(60, forward=1),
        ],
        # The 40 tick dive at 45 degrees drops further than GLIDE_LIFT leaves room for.
        lift=70,
    )
    out["glide-land"] = glide(
        [hold(8, tilt=1.25, forward=1), hold(300, forward=1), hold(IDLE)]
    )
    out["glide-wall"] = glide(
        [hold(9, tilt=3, forward=1), hold(60, forward=1), hold(IDLE)],
        *box("minecraft:stone", (-3, 3), (-1, GLIDE_LIFT + 6), (36, 36)),
    )
    out["glide-water"] = glide(
        [hold(8, tilt=3.75, forward=1), hold(200, forward=1), hold(IDLE)],
        *pool(4, z0=20, z1=70, half=3),
    )
    return out


def rocketing():
    out = {}
    # Lifetimes: 10 * (flight + 1) plus a fixed middle of the random 0..5 (the replay takes the number as given).
    boost = {1: 22, 2: 32, 3: 42}
    for name, flight, steer, after in (
        ("rocket-flat", 1, [], [hold(70, forward=1)]),
        ("rocket-up", 2, [hold(10, tilt=-3, forward=1)], [hold(70, forward=1)]),
        (
            "rocket-dive",
            3,
            [hold(9, tilt=5, forward=1)],
            [hold(9, tilt=-7, forward=1), hold(61, forward=1)],
        ),
    ):
        out[name] = rockets(
            glide(steer + [hold(6, forward=1, act=f"rocket:{boost[flight]}")] + after),
            flight,
        )
    # On the ground a rocket does nothing.
    out["rocket-ground"] = scene(
        {"equip": ELYTRA},
        [hold(IDLE), hold(1, act="rocket:22"), hold(30)],
        script={"elytra": True},
    )
    out["rocket-then-wind-charge"] = glide(
        [
            hold(6, forward=1, act="rocket:22"),
            hold(20, forward=1),
            hold(1, forward=1, tilt=90),
            hold(1, forward=1, act="wind_charge"),
            hold(1, forward=1, tilt=-90),
            hold(48, forward=1),
        ],
        lift=LOW_LIFT,
    )
    return out


def riptiding():
    out = {}
    water = pool(3, z0=-2, z1=12, half=3)
    for level in (1, 2, 3):
        out[f"riptide-{level}"] = scene(
            {"place": water},
            [
                hold(IDLE),
                hold(1, act=f"riptide:{level}"),
                hold(40, forward=1),
                hold(IDLE),
            ],
            script={"riptide": level},
        )
    # From a pool out onto the floor: a grounded body is lifted 1.2 first.
    out["riptide-ground"] = scene(
        {"place": pool(2, z0=-2, z1=1, half=3)},
        [hold(IDLE), hold(1, act="riptide:3"), hold(40, forward=1), hold(IDLE)],
        script={"riptide": 3},
    )
    # Riptide out of the water into a glide: pitch up a little, fire, then open the wings.
    out["riptide-into-glide"] = scene(
        {"place": pool(2, z0=-2, z1=4, half=3), "equip": ELYTRA},
        [
            hold(IDLE),
            hold(1, act="riptide:3"),
            hold(12, forward=1),
            hold(1, jump=True, forward=1),
            hold(60, forward=1),
        ],
        script={"riptide": 3, "elytra": True},
        pitch=-15,
    )
    return out


def wind_charges():
    out = {}
    out["windcharge-down-stand"] = scene(
        {}, [hold(IDLE), hold(1, act="wind_charge"), hold(60), hold(IDLE)], pitch=90
    )
    out["windcharge-down-jump"] = scene(
        {},
        [hold(IDLE), hold(1, act="wind_charge", jump=True), hold(60), hold(IDLE)],
        pitch=90,
    )
    out["windcharge-down-sprint-jump"] = scene(
        {},
        [
            hold(IDLE),
            hold(8, forward=1, sprint=True),
            hold(1, act="wind_charge", jump=True, forward=1, sprint=True),
            hold(60, forward=1, sprint=True),
            hold(IDLE),
        ],
        pitch=90,
    )
    # Thrown at a wall two blocks off, a little downward, so it bursts beside the legs.
    out["windcharge-side"] = scene(
        {"place": box("minecraft:stone", (-2, 2), (-1, 4), (2, 2))},
        [hold(IDLE), hold(1, act="wind_charge"), hold(40), hold(IDLE)],
        pitch=30,
    )
    # Launch, then fall 15 blocks: no damage above the launch height (fall distance restarts at the apex).
    out["windcharge-fall-forgiveness"] = scene(
        {},
        [hold(IDLE), hold(1, act="wind_charge", jump=True), hold(120), hold(IDLE)],
        script={"fallDistance": 0},
        pitch=90,
    )
    # The combo: burst, then an elytra at the apex, then a rocket.
    out["windcharge-elytra-rocket"] = scene(
        {
            "equip": ELYTRA,
            "inventory": [
                {"item": "minecraft:firework_rocket", "count": 4, "flight": 2}
            ],
        },
        [
            hold(IDLE),
            hold(1, act="wind_charge", jump=True),
            # thrown; look ahead again before the wings open
            hold(1, tilt=-90),
            hold(13),
            hold(1, jump=True),
            hold(6, forward=1, act="rocket:32"),
            hold(60, forward=1),
        ],
        script={"elytra": True},
        pitch=90,
    )
    return out


def pushes():
    out = {}
    out["hit-knockback"] = scene(
        {}, [hold(IDLE), hold(1, act="knockback:0.4,0,1"), hold(30), hold(IDLE)]
    )
    out["hit-knockback-ice"] = scene(
        {"place": box("minecraft:ice", (-3, 3), (-1, -1), (-6, 8))},
        [hold(IDLE), hold(1, act="knockback:0.4,0,1"), hold(60), hold(IDLE)],
    )
    out["hit-knockback-ice-water"] = scene(
        {
            "place": box("minecraft:ice", (-3, 3), (-1, -1), (-2, 2))
            + pool(2, z0=3, z1=10, half=3)
        },
        [hold(IDLE), hold(1, act="knockback:0.4,0,1"), hold(80), hold(IDLE)],
    )
    out["hit-knockback-resisted"] = scene(
        {}, [hold(IDLE), hold(1, act="knockback:0.4,0,1,1"), hold(30), hold(IDLE)]
    )
    # Two blocks behind the body (which stands mid-cell), at the height a lit TNT block goes off.
    out["tnt-ground"] = scene(
        {},
        [hold(IDLE), hold(1, act="explosion:0.5,0.06,-1.5,4,1"), hold(40), hold(IDLE)],
    )
    # In the air at the top of a jump, the blast under and behind.
    out["tnt-air"] = scene(
        {},
        [
            hold(IDLE),
            hold(1, jump=True),
            hold(6, act="explosion:0.5,0.2,-1,4,1"),
            hold(50),
            hold(IDLE),
        ],
    )
    return out


def using_items():
    """Use held while moving: the keys are slowed and a sprint ends. Eating needs hunger to start."""
    out = {}

    def held(item, *also, **setup):
        # the kit selects the first stack it gives, so the item used comes first
        return {"inventory": [{"item": i, "count": 1} for i in (item, *also)], **setup}

    def play(**keys):
        return [hold(IDLE), hold(40, use=True, **keys), hold(20, **keys), hold(IDLE)]

    # hungry enough to eat, not so hungry that the bot starts its own meal (Hunger.EAT_AT)
    bread = held("minecraft:bread", food=15)
    out["use-eat-walk"] = scene(bread, play(forward=1))
    out["use-eat-sprint"] = scene(bread, play(forward=1, sprint=True))
    out["use-eat-jump"] = scene(bread, play(forward=1, jump=True))
    out["use-bow-walk"] = scene(
        held("minecraft:bow", "minecraft:arrow"),
        play(forward=1),
    )
    out["use-shield-walk"] = scene(held("minecraft:shield"), play(forward=1))
    return out


def crawling():
    """A ceiling one block up over the start: no room to stand or crouch, so the body crawls out."""
    out = {}
    ceiling = {"place": box("minecraft:stone", (-1, 1), (1, 1), (0, 5))}
    out["crawl-tunnel"] = scene(ceiling, [hold(IDLE), hold(70, forward=1), hold(IDLE)])
    out["crawl-tunnel-sprint-jump"] = scene(
        ceiling,
        [hold(IDLE), hold(70, forward=1, sprint=True, jump=True), hold(IDLE)],
    )
    return out


def pearls():
    """Ender pearl throws: the pearl lands, the body teleports there and takes 5 fall damage."""
    out = {}
    out["pearl-wall"] = scene(
        {"place": box("minecraft:stone", (-2, 2), (-1, 4), (4, 4))},
        [hold(IDLE), hold(1, act="ender_pearl"), hold(60), hold(IDLE)],
        pitch=-5,
    )
    out["pearl-floor"] = scene(
        {}, [hold(IDLE), hold(1, act="ender_pearl"), hold(60), hold(IDLE)], pitch=30
    )
    out["pearl-ledge"] = scene(
        {"place": box("minecraft:stone", (-2, 2), (0, 0), (5, 8))},
        [hold(IDLE), hold(1, act="ender_pearl"), hold(60), hold(IDLE)],
        pitch=5,
        radius=24,
    )
    out["pearl-long-arc"] = scene(
        {},
        [hold(IDLE), hold(1, act="ender_pearl"), hold(100), hold(IDLE)],
        pitch=-40,
        radius=70,
    )
    # through a pool: a pearl in water keeps 0.8 of its speed a tick, not 0.99
    out["pearl-water"] = scene(
        {"place": pool(4, z0=2, z1=9)},
        [hold(IDLE), hold(1, act="ender_pearl"), hold(80), hold(IDLE)],
        pitch=25,
    )
    return out


def lunging():
    """The spear's Lunge: a push along the look, level by level, and where the game holds it back."""
    out = {}

    def jab(level, **keys):
        return [hold(IDLE), hold(1, act=f"lunge:{level}", **keys), hold(30), hold(IDLE)]

    for level in (1, 2, 3):
        out[f"lunge-{level}"] = scene({}, jab(level))
    out["lunge-3-sprint-jump"] = scene(
        {},
        [
            hold(IDLE),
            hold(8, forward=1, sprint=True, jump=True),
            hold(1, act="lunge:3", forward=1, sprint=True),
            hold(30, forward=1, sprint=True),
            hold(IDLE),
        ],
    )
    # only the level part of the look is used
    out["lunge-3-look-down"] = scene({}, jab(3), pitch=60)
    out["lunge-3-water"] = scene({"place": pool(2, z0=-2, z1=4)}, jab(3))
    out["lunge-3-glide"] = glide([hold(10), hold(1, act="lunge:3"), hold(20)])
    out["lunge-3-hungry"] = scene({"food": 6}, jab(3), script={"food": 6})
    return out


def smashing():
    """A mace smash: the fall stops dead and is forgiven down to where the blow landed."""
    out = {}
    out["mace-smash-fall"] = scene(
        {"place": box("minecraft:stone", (-1, 1), (7, 7), (-1, 0))},
        [hold(IDLE), hold(6, forward=1), hold(9), hold(1, act="smash"), hold(40)],
        lift=8,
    )
    out["mace-smash-windcharge"] = scene(
        {},
        [
            hold(IDLE),
            hold(1, act="wind_charge", jump=True),
            hold(23),
            hold(1, act="smash"),
            hold(40),
        ],
        script={"fallDistance": 0},
        pitch=90,
    )
    # a hop never falls 1.5 blocks, so the blow is an ordinary one
    out["mace-smash-low"] = scene(
        {},
        [hold(IDLE), hold(1, jump=True), hold(8), hold(1, act="smash"), hold(30)],
    )
    return out


def batch_items():
    out = {}
    for group in (
        gliding,
        rocketing,
        riptiding,
        wind_charges,
        pearls,
        pushes,
        using_items,
        crawling,
        strafing,
        glide_boosts,
        lunging,
        smashing,
    ):
        out.update(group())
    return out


SCENARIOS = batch_items()
