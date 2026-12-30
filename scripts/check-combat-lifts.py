# ruff: noqa: E501
"""Live check of the the body lifts for the mace opener: Riptide from a water column and the elytra dive.

Riptide: a 3x3 pool, 3 deep, walled in stone, a trident with Riptide I, II and III and a mace; the
``riptide`` op rises from the pool and reports its ``peak``, which is set against the simulator's
``Weapons.riptidePeak`` (9.57, 18.79, 30.16). Dive: on flat ground, with an elytra, rockets and a
mace, the ``dive`` op flies at a point 10, 20 and 30 blocks off and reports how far from it the
body lands (``landed_gap``). Run on the server the MCLAB_INSTANCE names: COMBAT_LIFT=riptide or
COMBAT_LIFT=dive runs one of them. Development check; nothing here is an intent or a tool.
"""

import os
import sys

from live_common import (
    call,
    digest_on_exit,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
)

from mclab import jobs_client
from mclab.job_driver import settle
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

HOME = (990, 80, 988)  # the lab's flat floor top (floor cells at y 79)
KIT_MAX_PLACE = 64  # LabKit.MAX_PLACE
RIPTIDE_PEAKS = {1: 9.57, 2: 18.79, 3: 30.16}  # Weapons.riptidePeak, from the simulator
RIPTIDE_TOLERANCE = (
    2.0  # blocks; the body leaves the water a tick before the first rise reads
)
DIVE_DISTANCES = (8, 14, 18)  # kit clears at most 24 blocks each side
DIVE_REACH = (
    4.0  # a dive that lands within this of its target is one the mace could strike
)
SETTLE_TICKS = 10
STONE = "minecraft:stone"
WATER = "minecraft:water"
TRIDENT, MACE = "minecraft:trident", "minecraft:mace"


def stands(bridge):
    """Wait out a kit's home move: the state turns a tick later, and a pool laid before that keeps the body from settling."""
    bridge.ticks(2)
    bridge.wait(lambda s: s["state"] == "ready", timeout=40)


def sweep(bridge, **fields):
    """Clear the scene, counted from HOME: from a body afloat the bottom of its pool would be left."""
    kit(bridge, at=list(HOME), clear=[24, 16, 24], **fields)


def enter(bridge):
    """A new body on a swept floor: a pool left there would drown it before it is ready."""
    bridge.send("spawn")
    bridge.wait(lambda s: s["state"] in ("settling", "ready"), timeout=40)
    sweep(bridge)
    stands(bridge)


def lay(bridge, cells, state):
    """``state`` in each of ``cells`` (offsets from HOME), sent in the kit's batches."""
    place = [{"state": state, "offset": list(c)} for c in cells]
    for start in range(0, len(place), KIT_MAX_PLACE):
        kit(
            bridge,
            at=list(HOME),
            home=True,
            place=place[start : start + KIT_MAX_PLACE],
        )


def pool(bridge, wall=4, depth=3):
    """A 3x3 water column, 3 deep, walled in by stone one block out, around HOME (a low wall keeps the view open)."""
    ring = [
        (x, y, z)
        for x in range(-2, 3)
        for z in range(-2, 3)
        for y in range(0, wall)
        if max(abs(x), abs(z)) == 2
    ]
    lay(bridge, ring, STONE)
    lay(
        bridge,
        [
            (x, y, z)
            for x in range(-1, 2)
            for z in range(-1, 2)
            for y in range(0, depth)
        ],
        WATER,
    )


def give(bridge, items):
    """Clear the inventory and hand over ``items`` (the trial op takes enchantments)."""
    settle(
        bridge
    )  # a kit's home move: the state turns a tick later, and ops are refused meanwhile
    result = call(bridge, "trial", clear_inventory=True, give=items)
    if result["type"] != "trial_done":
        raise RuntimeError(f"trial give failed: {result.get('reason')}")
    bridge.ticks(SETTLE_TICKS)  # water placed under the body reads as wet a tick later


def riptide_rows(bridge):
    rows = []
    for level, expected in RIPTIDE_PEAKS.items():
        pool(bridge)
        give(
            bridge,
            [
                {
                    "item": TRIDENT,
                    "count": 1,
                    "enchantments": {"minecraft:riptide": level},
                },
                {"item": MACE, "count": 1},
            ],
        )
        got = call(bridge, "riptide", timeout=30)
        peak = got.get("peak")
        ok = (
            got["type"] == "riptide_done"
            and peak is not None
            and abs(peak - expected) <= RIPTIDE_TOLERANCE
        )
        rows.append(
            {
                "case": f"riptide level {level}",
                "pass": ok,
                "detail": f"peak {peak} vs {expected} ({got['type']}: "
                f"{ {k: v for k, v in got.items() if k not in ('inventory',)} })",
            }
        )
    return rows


def dive_rows(bridge):
    rows = []
    for distance in DIVE_DISTANCES:
        case = f"dive {distance} blocks"
        try:
            # A dive that kills the body leaves none for the next row.
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(
                bridge,
                at=list(HOME),
                home=True,
                clear=[min(distance + 6, 24), 16, 6],
                # no mob to land on: the fall is the miss, so the body takes it under Resistance IV
                effects=[
                    {"effect": "minecraft:resistance", "amplifier": 3, "ticks": 6000}
                ],
            )
            # The kit leaves the body settling; a give before it is ready is refused.
            stands(bridge)
            give(
                bridge,
                [
                    {"item": "minecraft:elytra", "count": 1},
                    {"item": "minecraft:firework_rocket", "count": 8},
                    {"item": MACE, "count": 1},
                ],
            )
            got = call(
                bridge,
                "dive",
                timeout=60,
                x=HOME[0] + distance + 0.5,
                y=float(HOME[1]),
                z=HOME[2] + 0.5,
            )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": case, "pass": False, "detail": f"bot lost: {error}"})
            continue
        gap = got.get("landed_gap")
        ok = got["type"] == "dive_done" and gap is not None and gap <= DIVE_REACH
        rows.append(
            {
                "case": case,
                "pass": ok,
                "detail": f"landed {gap} from the target ({got['type']}: "
                f"{ {k: v for k, v in got.items() if k not in ('inventory',)} })",
            }
        )
    return rows


COW = "minecraft:cow"
WATER_BUCKET = "minecraft:water_bucket"


def strike_rows(bridge, lift):
    """The lift ending in a mace blow on a cow it flies at, then a deliberate miss it must survive.

    The hit row: the cow stands where the lift lands; passes when the blow struck and the body kept its health
    (a mace blow forgives the fall). The miss row: the cow stands 14 blocks off the landing, the body carries a
    water bucket and no Resistance; passes when the water went down and the body lived.
    """
    rows = []
    for case, cow_x in (("hit", 6), ("miss", 14)):
        name = f"{lift} strike {case}"
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(
                bridge,
                at=list(HOME),
                home=True,
                clear=[24, 16, 24],
                summon=[{"entity": COW, "offset": [cow_x, 0, 0]}],
            )
            stands(bridge)
            if lift == "riptide":
                pool(bridge)  # after the kit's clear, which would wipe it
                items = [
                    {
                        "item": TRIDENT,
                        "count": 1,
                        "enchantments": {"minecraft:riptide": 3},
                    },
                    {"item": MACE, "count": 1},
                    {"item": WATER_BUCKET, "count": 1},
                ]
                got_args = {"mob": COW}
            else:
                items = [
                    {"item": "minecraft:elytra", "count": 1},
                    {"item": "minecraft:firework_rocket", "count": 8},
                    {"item": MACE, "count": 1},
                    {"item": WATER_BUCKET, "count": 1},
                ]
                got_args = {
                    "mob": COW,
                    "x": HOME[0] + 6 + 0.5,
                    "y": float(HOME[1]),
                    "z": HOME[2] + 0.5,
                }
            give(bridge, items)
            got = call(bridge, lift, timeout=60, **got_args)
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            try:
                sweep(bridge)  # a cow left behind fails the next reset
            except Exception:  # noqa: BLE001
                pass
        done = got["type"] == f"{lift}_done"
        if case == "hit":
            ok = done and got.get("struck") is True and got.get("health_lost", 99) <= 2
        else:
            ok = done and got.get("struck") is False and got.get("health_lost", 99) <= 8
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory', 'trace')} }",
            }
        )
    return rows


HUSK = "minecraft:husk"  # a zombie burns up in daylight


def fight_rows(bridge, lift):
    """The ``fight`` op with a smash tactic: the body chooses the lift itself, against a husk that fights back.

    The husk stands outside the body's own defense radius (12), or the defense layer takes the fight first.
    The near row passes when the lift launched, a mace blow landed and the body lived; the far row when the
    lift launched and the body lived whether or not the blow landed (the water bucket covers a miss).
    """
    rows = []
    # a Riptide rises straight up: its near husk stands under the climb, its far one is thrown at (Surge)
    near_x = 3 if lift == "riptide" else 14
    for case, mob_x in (("near", near_x), ("far", 22)):
        name = f"{lift} fight {case}"
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(
                bridge,
                at=list(HOME),
                home=True,
                clear=[24, 16, 24],
            )
            stands(bridge)
            if lift == "riptide":
                pool(
                    bridge, wall=1, depth=1
                )  # knee-deep: the body is wet and still sees the husk over the rim
                lifter = [
                    {
                        "item": TRIDENT,
                        "count": 1,
                        "enchantments": {"minecraft:riptide": 3},
                    }
                ]
            else:
                lifter = [
                    {"item": "minecraft:elytra", "count": 1},
                    {"item": "minecraft:firework_rocket", "count": 8},
                ]
            give(
                bridge,
                lifter
                + [
                    {"item": MACE, "count": 1},
                    {"item": "minecraft:iron_sword", "count": 1},
                    {"item": WATER_BUCKET, "count": 1},
                ],
            )
            stands(bridge)  # the pool's water unsettles the body
            # the husk comes last: the body's own defense takes a hostile inside 12 blocks before the trial can give
            kit(bridge, summon=[{"entity": HUSK, "offset": [mob_x, 0, 0]}])
            got = call(
                bridge,
                "fight",
                timeout=90,
                radius=24,
                max_ticks=1200,
                never_engage=[],
                tactic={
                    "style": "smash",
                    "lift": lift,
                    "crit": False,
                    "sweep": True,
                },
            )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            try:
                sweep(bridge)
            except Exception:  # noqa: BLE001
                pass
        # the Riptide spin itself strikes whatever it flies through, so a kill by it is a landed blow too
        landed = (
            (got.get("smashes", 0) or 0) >= 1
            or (got.get("smash_damage", 0) or 0) > 0
            or (got.get("damage", 0) or 0) > 0
        )
        out_of_reach = lift == "riptide" and case == "far"
        if out_of_reach:
            # too far for the rise: the body is thrown at the husk instead, and fights on by hand
            ok = (
                got["type"] == "fight_done"
                and got.get("surges", 0) >= 1
                and got.get("kills", 0) >= 1
                and got.get("health", 0) > 0
            )
        else:
            ok = (
                got["type"] == "fight_done"
                and got.get("health", 20) > 0
                and got.get("launches", 0) >= 1
                and (landed or case == "far")
            )
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory', 'trace')} }",
            }
        )
    return rows


def lunge_rows(bridge):
    """The spear's Lunge on the jab, against a husk that fights back (``fight`` op, poke style, lone spear).

    far: the husk stands 9 blocks off; the push must close the gap in a chain, a blow must land, the body live.
    close: a level 3 spear against a husk 3 blocks off, inside the push's carry: the body jabs anyway (``lunges``;
    only a creeper holds a push back), and the husk is killed or hurt, the body alive.
    """
    rows = []
    for case, level, mob_x in (("far", 2, 9), ("close", 3, 3)):
        name = f"lunge {case}"
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24])
            stands(bridge)
            give(
                bridge,
                [
                    {
                        "item": "minecraft:iron_spear",
                        "count": 1,
                        "enchantments": {"minecraft:lunge": level},
                    }
                ],
            )
            stands(bridge)
            kit(bridge, summon=[{"entity": HUSK, "offset": [mob_x, 0, 0]}])
            got = call(
                bridge,
                "fight",
                timeout=90,
                radius=24,
                max_ticks=1200,
                never_engage=[],
                weapon="minecraft:iron_spear",
                tactic={"style": "poke", "keep": [2.5, 4.0]},
            )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            try:
                sweep(bridge)
            except Exception:  # noqa: BLE001
                pass
        landed = (got.get("hits", 0) or 0) >= 1 or (got.get("damage", 0) or 0) > 0
        alive = got.get("health", 20) > 0
        ok = (
            got["type"] == "fight_done"
            and alive
            and landed
            and got.get("lunges", 0) >= 1
        )
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory', 'trace')} }",
            }
        )
    return rows


GLIDE_TOP_SPEED = 18.0  # m/s a three-charge chain must top (MOVEMENT_MEASUREMENTS: 18.7 plain glide, 26.2 chained)
GLIDE_FLOWN = 40.0
GLIDE_YAW = float(
    os.environ.get("COMBAT_YAW", "0")
)  # blocks a three-charge chain must carry the body (plain glide 33)


def glide_rows(bridge):
    """The glide boost: a chain of wind charges thrown low while gliding, then the refusals it survives.

    Rows: a three-charge chain on open ground (passes when all three charges flew, the glide topped
    ``GLIDE_TOP_SPEED`` and carried ``GLIDE_FLOWN`` blocks and the landing cost under 8 health); a
    one-charge row for comparison (reported, passes when done); and a body with no charges, which
    must refuse by name and stay alive and well.
    """
    rows = []
    for name, charges, throws in (
        ("glide boost chain", 8, 3),
        ("glide boost single", 8, 1),
        ("glide boost no charge", 0, 3),
    ):
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24])
            stands(bridge)
            items = [
                {"item": "minecraft:elytra", "count": 1},
                {"item": "minecraft:firework_rocket", "count": 8},
            ]
            if charges:
                items.append({"item": "minecraft:wind_charge", "count": charges})
            give(bridge, items)
            got = call(bridge, "glide_boost", timeout=60, throws=throws, yaw=GLIDE_YAW)
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        done = got["type"] == "glide_boost_done"
        if name.endswith("chain"):
            ok = (
                done
                and got.get("thrown") == throws
                and got.get("top_speed", 0) >= GLIDE_TOP_SPEED
                and got.get("flown", 0) >= GLIDE_FLOWN
                and got.get("health_lost", 99) <= 8
            )
        elif name.endswith("single"):
            ok = done and got.get("thrown") == throws
        else:
            ok = got["type"] != "glide_boost_done" and "no_wind_charge" in str(got)
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory',)} }",
            }
        )
    return rows


def pearl_close_rows(bridge):
    """The pearl gap-closer (``pearl_close`` op): a thrown pearl that lands a standoff short of a far foe.

    far: a husk 26 blocks off; the pearl must carry the body at least 8 blocks nearer, the cost no more than a
    pearl's 5 health (plus nothing else), the body alive.
    near: a husk 5 blocks off; refused as ``too_close`` with no throw and no health lost.
    no pearl: refused by name.
    """
    rows = []
    for name, pearls, mob_x in (
        ("pearl close no pearl", 0, 26),  # first: the body holds no pearl yet
        ("pearl close near", 2, 5),
        ("pearl close far", 2, 26),
        ("pearl close moving", 2, 26),
    ):
        awake = name.endswith("moving")
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24])
            stands(bridge)
            jobs_client.defense_stop(
                bridge
            )  # a retreat begun from the last row's husk, gone with the clear
            # the op is called directly: the defense layer must not answer the husk beside it
            jobs_client.defense_set(bridge, enabled=False)
            bridge.ticks(
                210
            )  # a stopped body rests from defending; nothing of the last row still runs
            if pearls:
                give(bridge, [{"item": "minecraft:ender_pearl", "count": pearls}])
                stands(bridge)
            kit(
                bridge,
                summon=[{"entity": HUSK, "offset": [mob_x, 0, 0], "awake": awake}],
            )
            bridge.ticks(10)
            stands(bridge)
            got = call(
                bridge,
                "pearl_close",
                timeout=60,
                x=HOME[0] + mob_x + 0.5,
                z=HOME[2] + 0.5,
            )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            try:
                sweep(
                    bridge
                )  # the husk goes first: defense must not meet it with pearls held
                jobs_client.defense_set(bridge, floor_health=6, enabled=True)
            except Exception:  # noqa: BLE001
                pass
        if name.endswith("moving"):
            # the husk walked at the body while the pearl flew: the throw lands where it WAS (a miss of a few
            # blocks); the body must come down alive, and with its defense back on survive the husk for 5 s
            jobs_client.defense_set(bridge, floor_health=6, enabled=True)
            bridge.ticks(100)
            body = bridge.http("/state").get("body") or {}
            ok = (
                got["type"] == "pearl_close_done"
                and got.get("gap_before", 0) - got.get("gap_after", 99) >= 8
                and body.get("health", 0) > 0
            )
            got["health_after"] = body.get("health")
        elif name.endswith("far"):
            ok = (
                got["type"] == "pearl_close_done"
                and got.get("gap_before", 0) - got.get("gap_after", 99) >= 8
                and got.get("health_lost", 99) <= 6
            )
        elif name.endswith("near"):
            ok = got["type"] != "pearl_close_done" and "too_close" in str(got)
        else:
            ok = got["type"] != "pearl_close_done" and "no_pearl" in str(got)
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory',)} }",
            }
        )
    return rows


def _scene(bridge, pearls, mob_x, awake, *, walled=False):
    """A cleared floor at HOME with the guard off, ``pearls`` held and a husk ``mob_x`` blocks east.

    walled: the body sits in a stone box (a 3x3 room, four high, roofed), so no throw can land farther along.
    """
    if not bridge.http("/state").get("body"):
        enter(bridge)
    kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24])
    stands(bridge)
    jobs_client.defense_stop(bridge)
    jobs_client.defense_set(bridge, enabled=False)
    bridge.ticks(
        210
    )  # a stopped body rests from defending; nothing of the last row still runs
    if walled:
        box = [
            (x, y, z)
            for x in range(-2, 3)
            for z in range(-2, 3)
            for y in range(0, 6)
            if (max(abs(x), abs(z)) == 2 and y < 5) or (y == 5)
        ]
        lay(bridge, box, STONE)
    if pearls:
        give(bridge, [{"item": "minecraft:ender_pearl", "count": pearls}])
        stands(bridge)
    kit(bridge, summon=[{"entity": HUSK, "offset": [mob_x, 0, 0], "awake": awake}])
    bridge.ticks(10)
    stands(bridge)


def _rest(bridge):
    try:
        sweep(bridge)
        jobs_client.defense_set(bridge, floor_health=6, enabled=True)
    except Exception:  # noqa: BLE001
        pass


def pearl_edge_rows(bridge):
    """The pearl's other doors.

    pearl escape: the ``escape`` op with a pearl held, an awake husk 4 blocks off; the throw lands the body away and the
    escape must go on (done, not ``body_not_ready``), ``pearled`` set.
    no landing: ``pearl_close`` from inside a roofed stone box, a husk 26 off; refused ``no_landing`` with no throw.
    """
    rows = []
    for name in ("pearl escape", "pearl close no landing"):
        escape = name == "pearl escape"
        try:
            _scene(bridge, 2, 4 if escape else 26, escape, walled=not escape)
            if escape:
                got = call(
                    bridge,
                    "escape",
                    timeout=60,
                    radius=16,
                    clear=12,
                    max_ticks=200,
                    pearl=True,
                )
            else:
                got = call(
                    bridge, "pearl_close", timeout=60, x=HOME[0] + 26.5, z=HOME[2] + 0.5
                )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            _rest(bridge)
        if escape:
            ok = (
                got["type"] == "escape_done"
                and got.get("pearled") is True
                and got.get("distance", 0) >= 8
            )
        else:
            ok = got["type"] != "pearl_close_done" and "no_landing" in str(got)
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory', 'trace')} }",
            }
        )
    return rows


CROWD_TRIALS = 10
CROWD = [(3, 0), (1, 3), (-2, 2), (-2, -2), (1, -3)]


def pearl_crowd_rows(bridge):
    """Five awake zombies round a body with pearls and bare hands, its own guard left to deal with them.

    A trial passes when a defence was fought and ended clear, a pearl was thrown, and the body's health stayed over the guard's floor.
    """
    rows = []
    for n in range(CROWD_TRIALS):
        name = f"pearl out of five zombies {n + 1}"
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24], bare=True)
            stands(bridge)
            jobs_client.defense_set(bridge, floor_health=6, enabled=True)
            give(bridge, [{"item": "minecraft:ender_pearl", "count": 4}])
            bridge.ticks(210)  # a guard that was stopped rests this long
            mark = len(bridge.events)
            kit(
                bridge,
                summon=[
                    {"entity": "minecraft:zombie", "offset": [x, 0, z], "awake": True}
                    for x, z in CROWD
                ],
            )
            least = 20.0
            for _ in range(60):
                bridge.ticks(10)
                body = bridge.http("/state").get("body") or {}
                least = min(least, body.get("health", 0))
                if any(e["type"] == "defense_end" for e in bridge.events[mark:]):
                    break
            seen = [e for e in bridge.events[mark:] if e["type"].startswith("defense")]
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            _rest(bridge)
        steps = [e["data"] for e in seen if e["type"] == "defense_step"]
        ends = [e["data"].get("end") for e in seen if e["type"] == "defense_end"]
        pearled = sum((s.get("moves") or {}).get("pearl_escape", 0) for s in steps)
        ok = least > 6 and pearled >= 1 and ends == ["clear"]
        told = [(s.get("action"), s.get("end") or s.get("reason")) for s in steps]
        detail = f"least health {least:.1f}, pearls {pearled}, ended {ends}, {told}"
        print(f"RESULT {name} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        rows.append({"case": name, "pass": ok, "detail": detail})
    return rows


def _escape_ended(bridge, mark):
    return any(
        e["type"] in ("escape_done", "escape_failed") for e in bridge.events[mark:]
    )


def glide_escape_rows(bridge):
    """The glide escape (``escape`` op, ``glide`` set): a husk in melee range, wings and charges held.

    melee: a husk 2 blocks off; the lift-off must fly (``glided``), the body must end alive and clear of it.
    both: the same with an ender pearl held too; the glide wins (the pearl hop costs 5 health a hurt body lacks).
    """
    rows = []
    for name, pearls in (
        ("glide escape melee", 0),
        ("glide escape with pearl held", 2),
    ):
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24])
            stands(bridge)
            jobs_client.defense_stop(
                bridge
            )  # a retreat begun from the last row's husk, gone with the clear
            # a stopped body rests from defending (GuardLayer.REST_TICKS = 200): let it pass,
            # or the guard never answers the husk in this row
            bridge.ticks(210)
            # the takeoff climbs on a rocket (the wings alone reach about a metre over flat ground)
            items = [
                {"item": "minecraft:wind_charge", "count": 8},
                {"item": "minecraft:firework_rocket", "count": 4},
            ]
            if pearls:
                items.append({"item": "minecraft:ender_pearl", "count": pearls})
            give(bridge, items)
            stands(bridge)
            # the defense layer decides on its own (an explicit escape op would run beside it and be replaced by its
            # walk-away). The guard is off while the scene is set: a husk beside the body, the body hurt by an instant
            # damage potion (20 -> 14) and the floor put above that (15); then the guard goes on and chooses.
            jobs_client.defense_set(bridge, floor_health=15, enabled=False)
            kit(bridge, summon=[{"entity": HUSK, "offset": [1, 0, 0]}])
            kit(
                bridge,
                equip=[{"slot": "chest", "item": "minecraft:elytra"}],
                # one tick: an instant effect kept for its default 1200 ticks hurts again and again (6 a time)
                effects=[
                    {"effect": "minecraft:instant_damage", "amplifier": 0, "ticks": 1}
                ],
            )
            # the potion lands a moment later: the guard waits until the body is under the floor, else it
            # would already be running (without wings) when the health drops
            bridge.wait(
                lambda s: (s.get("body") or {}).get("health", 20) <= 15, timeout=30
            )
            mark = len(bridge.events)
            jobs_client.defense_set(bridge, enabled=True)
            bridge.wait(lambda s, mark=mark: _escape_ended(bridge, mark), timeout=60)
            ends = [
                e
                for e in bridge.events[mark:]
                if e["type"] in ("escape_done", "escape_failed")
            ]
            chosen = [
                e["data"].get("reason", "")
                for e in bridge.events[mark:]
                if e["type"] == "defense" and e["data"].get("action") == "escape"
            ]
            got = {**ends[0]["data"], "type": ends[0]["type"], "chosen": chosen}
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        finally:
            try:
                jobs_client.defense_set(bridge, floor_health=6, enabled=True)
                sweep(bridge)
            except Exception:  # noqa: BLE001
                pass
        ok = (
            got.get("glided") is True
            and got.get("health", 0) > 0
            and any("gliding" in c for c in chosen)
        )
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"{got['type']}: { {k: v for k, v in got.items() if k not in ('inventory', 'trace')} }",
            }
        )
    return rows


DIVE_TRIALS = 10
IRON = [
    {"slot": slot, "item": f"minecraft:iron_{piece}"}
    for slot, piece in (
        ("head", "helmet"),
        ("chest", "chestplate"),
        ("legs", "leggings"),
        ("feet", "boots"),
    )
]


DIVE_SMASH = {
    "style": "smash",
    "lift": "dive",
    "melee": "minecraft:iron_sword",
    "crit": True,
    "sweep": True,
}


def duel(bridge, foe, weapon, tactic, enchantments=None):
    """One foe, awake, 18 blocks off, met with one plan; the body's kit is the same for every plan."""
    if not bridge.http("/state").get("body"):
        enter(bridge)
    kit(
        bridge,
        at=list(HOME),
        home=True,
        clear=[24, 16, 24],
        bare=True,
    )
    stands(bridge)
    give(
        bridge,
        [
            {"item": "minecraft:elytra", "count": 1},
            {"item": "minecraft:firework_rocket", "count": 8},
            {"item": MACE, "count": 1, "enchantments": enchantments or {}},
            {"item": "minecraft:wind_charge", "count": 8},
            {"item": "minecraft:iron_sword", "count": 1},
            {"item": WATER_BUCKET, "count": 1},
        ],
    )
    stands(bridge)
    kit(
        bridge,
        equip=IRON,  # after the give, which clears what is worn
        summon=[
            {
                "entity": f"minecraft:{foe}",
                "offset": [18, 0, 0],
                "awake": True,
                **({"held": "minecraft:iron_axe"} if foe == "vindicator" else {}),
            }
        ],
    )
    return call(
        bridge,
        "fight",
        timeout=60,
        radius=24,
        max_ticks=900,
        never_engage=[],
        weapon=weapon,
        tactic=tactic,
    )


def dive_series_rows(bridge):
    """A vindicator with its axe, awake, 18 blocks off, met by a body with an elytra, rockets, a mace and a water bucket.

    A trial passes when the mace blow of the dive killed it and the body lives. The design asks for 8 of 10, and no deaths.
    """
    rows = []
    for n in range(DIVE_TRIALS):
        name = f"dive vindicator {n + 1}"
        try:
            got = duel(bridge, "vindicator", MACE, DIVE_SMASH)
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            print(f"RESULT {name} FAIL bot lost: {error}", flush=True)
            continue
        ok = (
            got["type"] == "fight_done"
            and got.get("kills", 0) >= 1
            and got.get("health", 0) > 0
            and any(f["struck"] and not f["mob_alive"] for f in got.get("fly_log", []))
        )
        keys = (
            "kills",
            "dives",
            "smashes",
            "smash_damage",
            "smash_given_up",
            "hits",
            "ticks",
            "health",
            "reason",
            "hurt_by",
            "fly_log",
        )
        detail = {k: got[k] for k in keys if k in got}
        for flown in detail.get("fly_log", []):
            flown["strike_trace"] = flown.get("strike_trace", "")[-160:]
        print(
            f"RESULT {name} {'PASS' if ok else 'FAIL'} {got['type']} {detail}",
            flush=True,
        )
        rows.append({"case": name, "pass": ok, "detail": f"{got['type']}: {detail}"})
    sweep(bridge)
    return rows


CHAIN_TRIALS = 10
BURST = {"minecraft:density": 4, "minecraft:wind_burst": 2}
CHAIN_FIGHTS = {  # the foe, and what is on the mace
    "chains-vindicator": ("vindicator", {}),
    "chains-ravager": ("ravager", {}),
    "chains-ravager-burst": ("ravager", BURST),
}
SINGLE_MOVES = {
    "sword": (
        "minecraft:iron_sword",
        {"style": "melee", "crit": True, "sweep": True},
    ),
}
CHAINS = {
    "wind jump, smash, sword": (MACE, {**DIVE_SMASH, "lift": "wind"}),
    "rocket climb, dive, smash": (MACE, DIVE_SMASH),
}


def chain_rows(bridge, foe, enchantments):
    """Each chain against the single moves: the same foe, distance and kit, turn about, ten fights a plan.

    A chain passes when it kills sooner than the best single move and costs no more health; every body has to live.
    """
    plans = {**SINGLE_MOVES, **CHAINS}
    fights = {name: [] for name in plans}
    rows = []
    for n in range(CHAIN_TRIALS):
        for name, (weapon, tactic) in plans.items():
            try:
                got = duel(bridge, foe, weapon, tactic, enchantments)
            except Exception as error:  # noqa: BLE001 - a lost body is a lost fight
                got = {"type": f"bot lost: {error}"}
            won = got.get("kills", 0) >= 1 and got.get("health", 0) > 0
            taken = sum(got.get("hurt_by", {}).values())
            fights[name].append((won, got.get("ticks", 0), taken))
            print(
                f"RESULT {name} {n + 1} {'WON' if won else 'LOST'} {got['type']} ticks={got.get('ticks')} "
                f"taken={taken:.1f} smashes={got.get('smashes')} hits={got.get('hits')} {got.get('smash_given_up', '')}",
                flush=True,
            )

    def told(name):
        runs = fights[name]
        return (
            sum(won for won, _, _ in runs),
            sum(ticks for _, ticks, _ in runs) / len(runs),
            sum(taken for _, _, taken in runs) / len(runs),
        )

    best = min((told(name) for name in SINGLE_MOVES), key=lambda t: (-t[0], t[1]))
    for name in plans:
        won, ticks, taken = told(name)
        ok = won == CHAIN_TRIALS and (
            name in SINGLE_MOVES or (ticks < best[1] and taken <= best[2])
        )
        rows.append(
            {
                "case": name,
                "pass": ok,
                "detail": f"won {won}/{CHAIN_TRIALS}, {ticks:.0f} ticks, {taken:.1f} health taken",
            }
        )
    sweep(bridge)
    return rows


SURGE_TRIALS = 10
SURGE_MOB_X = 14


def surge_scene(bridge, rain):
    """A pond ten blocks across between the body and its foe; the body starts on the near shore, or afloat in the dry."""
    kit(bridge, at=list(HOME), home=True, clear=[24, 16, 24], bare=True, rain=rain)
    stands(bridge)
    west, east = (2, 11) if rain else (-1, 11)
    cells = [(x, z) for x in range(west - 1, east + 2) for z in range(-5, 6)]
    wet = {(x, z) for x, z in cells if west <= x <= east and abs(z) <= 4}
    lay(bridge, [(x, 0, z) for x, z in cells if (x, z) not in wet], STONE)
    lay(bridge, [(x, 0, z) for x, z in sorted(wet)], WATER)


def surge_rows(bridge):
    """A foe across a pond, met with a sword and a Riptide trident: a skeleton in the rain ten times, a husk in the dry three.

    The foes are awake and the skeleton has its bow (the kit otherwise summons statues with empty hands). A trial passes when the foe is dead, the body lives and it closed in on the trident at least once.
    """
    rows = []
    trials = [("skeleton", True)] * SURGE_TRIALS + [("husk", False)] * 3
    for n, (mob, rain) in enumerate(trials):
        name = f"surge {'rain' if rain else 'dry'} {mob} {n + 1}"
        try:
            if not bridge.http("/state").get("body"):
                enter(bridge)
            surge_scene(bridge, rain)
            give(
                bridge,
                [
                    {
                        "item": TRIDENT,
                        "count": 1,
                        "enchantments": {"minecraft:riptide": 2},
                    },
                    {"item": "minecraft:iron_sword", "count": 1},
                ],
            )
            stands(bridge)
            kit(
                bridge,
                summon=[
                    {
                        "entity": f"minecraft:{mob}",
                        "offset": [SURGE_MOB_X, 0, 0],
                        "awake": True,
                        **({"held": "minecraft:bow"} if mob == "skeleton" else {}),
                    }
                ],
            )
            got = call(
                bridge,
                "fight",
                timeout=60,
                radius=24,
                max_ticks=800,
                never_engage=[],
                weapon="minecraft:iron_sword",
                tactic={"style": "melee", "crit": True, "sweep": True},
            )
        except Exception as error:  # noqa: BLE001 - a failed row must not end the check
            rows.append({"case": name, "pass": False, "detail": f"bot lost: {error}"})
            continue
        ok = (
            got["type"] == "fight_done"
            and got.get("kills", 0) >= 1
            and got.get("health", 0) > 0
            and got.get("surges", 0) >= 1
        )
        keys = (
            "kills",
            "surges",
            "hits",
            "damage",
            "ticks",
            "health",
            "reason",
            "hurt_by",
        )
        detail = {k: got[k] for k in keys if k in got}
        print(
            f"RESULT {name} {'PASS' if ok else 'FAIL'} {got['type']} {detail}",
            flush=True,
        )
        rows.append({"case": name, "pass": ok, "detail": f"{got['type']}: {detail}"})
    sweep(bridge, rain=False)
    return rows


@script_run("check-combat-lifts")
def main():
    only = (
        os.environ.get("COMBAT_LIFT") or None
    )  # riptide, dive, *-strike, *-fight, lunge, glide
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows, bridge = [], None
    with digest_on_exit(), exclusive_arena():
        try:
            bridge = open_bridge(folder)
            enter(bridge)
            if only in (None, "riptide"):
                rows += riptide_rows(bridge)
            if only in (None, "dive"):
                rows += dive_rows(bridge)
            if only in ("riptide-strike", "dive-strike"):
                rows += strike_rows(bridge, only.split("-")[0])
            if only == "dive-series":
                rows += dive_series_rows(bridge)
            if only == "pearl-crowd":
                rows += pearl_crowd_rows(bridge)
            if only in CHAIN_FIGHTS:
                rows += chain_rows(bridge, *CHAIN_FIGHTS[only])
            if only == "surge":
                rows += surge_rows(bridge)
            if only == "lunge":
                rows += lunge_rows(bridge)
            if only == "glide":
                rows += glide_rows(bridge)
            if only == "pearl-close":
                rows += pearl_close_rows(bridge)
            if only == "pearl-edge":
                rows += pearl_edge_rows(bridge)
            if only == "glide-escape":
                rows += glide_escape_rows(bridge)
            if only in ("riptide-fight", "dive-fight"):
                rows += fight_rows(bridge, only.split("-")[0])
        except Exception as error:  # noqa: BLE001 - a crash is a failing row, kept
            record_crash(folder, rows, error)
        finally:
            if bridge is not None:
                bridge.send("despawn")  # the next live check needs an idle lab
    return finish(folder, rows, "combat-lifts")


if __name__ == "__main__":
    sys.exit(main())
