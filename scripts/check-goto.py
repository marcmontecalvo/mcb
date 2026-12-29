# ruff: noqa: E501
"""Live check: the Java navigator's body-level `goto` op on the lab's flat world (development only).

Run (lab server up, body mod WITH the Java navigator installed, lab idle):
    uv run --locked python scripts/check-goto.py [--only CASE ...]

Every case is laid round one fixed origin (the body's first feet cell): the kit clears the area,
moves the body home to the origin, and lays the case's blocks along +x. Each case prints one line:
    RESULT <case> PASS ticks=<n> ... damage=<hp> wall_s=<s>   |   RESULT <case> FAIL reason=<r> ticks=<n> detail=<d>
`damage` is the goto reply's outcome field: health lost during the walk (float).

The default walk has everything on (break, place, pillar/bridge, drops by health, gaps, swim,
ladders, doors): every case sends no policy unless its name says what it restricts. A policy may
only carry protected / costly / keep_shut cells, a reserve ({item: count}) and no_fall_damage.
Cases (default policy):
- near_wide (within 8 of a cell, about level with it), near_blocked (within 1.5 of a stone column's foot),
  reach_close (reach_break from at most 2.5 blocks, less than the body's own reach);
- flat_20, steps, reach_break, reach_place, door, gap_2 (a 3x3
  island in a 2-wide, 2-deep moat), pillar_or_bridge (top of an isolated 2-high column, cobblestone held);
- iron_door_button, iron_door_lever (along two cells of dust), iron_door_plate: the door room with an iron door, which the
  body opens on its way;
- hatch_top, hatch_lid, hatch_iron: out of a stone house with no door by the ladder and the trapdoor over it (flush with the
  roof, lying on it, or iron with a lever inside and one on the roof), then back in (_down);
- crossing: two bodies swap ends of a lane, both walking at once;
- hill_walk (1-high steps up a 3-high hill, walking is the cheapest way), hill_cut (a sheer 3-high mesa,
  a pickaxe held), hill_place (a sheer 2-high mesa, cobblestone held; blocks spent == blocks placed),
  hill_water (an island in a 3-wide pool: swim, all its air back after it), hill_water_deep (a
  dive to the bottom of that pool, 3 deep, and out), hill_ladder (up a 5-high tower by its ladder) and
  hill_ladder_down (back down, drops decided by health);
- gap_3 (a moat 3 wide that nothing may be placed in: a sprint jump), wind_cliff (a sheer 6-high cliff: up on
  one wind charge, no block placed), water_landing (off a 20-high tower: onto water from the bucket, taken back);
- creeper (one stands on the line, walled in: round it, with no backing away), creeper_corridor (it is
  behind the wall of a corridor: past it);
- roof_descent: a ledge 5 above a lower roof, which is 4 above the ground; goal on the ground.
Restricted cases (the restriction is what they check):
- gap_2_no_edits: gap_2 with the moat's cells protected: only a jump gets across;
- sealed_protected: a goal cell walled in by stone, the walls protected: the walk fails fast and
  breaks nothing (unprotected, the default walk cuts its way in, bare-handed if it must);
- iron_door_far_side: the button is inside, and the room is protected: the walk fails and the door stays shut;
- hill_cut_protected: hill_cut with the mesa protected: nothing may be broken, so the walk fails;
- hill_place_reserved: hill_place with all but one cobblestone reserved: at most one block is spent;
- roof_hurt_wait: health first run down by two falls, then a sheer 6-high drop with the platform
  protected, nothing to place and bread held: the walk waits for health (eating once it is hungry;
  with no food a body whose food falls under 18 stops healing and the walk ends too_hurt_to_drop),
  takes the drop and keeps 3 hearts.
Exit 0 only if no case failed.
"""

import argparse
import math
import sys
import time

from live_common import (
    feet_cell,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
    spawn_ready,
)  # fmt: skip

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

CASE_TIMEOUT_S = 60
TOWER = 20
CHARGE, WATER_BUCKET = "minecraft:wind_charge", "minecraft:water_bucket"
REFILL_TICKS = 80  # 300 air at 4 a tick
UNREACHABLE_WALL_S = 15
UNREACHABLE_TICKS = 300
DESPAWN_S = 10  # the despawned event comes within a few server ticks
CLEAR = [
    24,
    12,
    9,
]  # kit clear box round the origin (the lab kit's limits: 24 wide, 16 high); the roof cases stand 9 up
HURT_FALL = 10  # blocks the body is dropped from to lose 7 HP (roof_hurt_wait's setup)
HURT_BELOW = 8.0  # roof_hurt_wait starts at or below this many HP
KEEP_HEALTH = 6.0  # the navigator keeps three hearts
KIT_BATCH = 64  # place entries per kit call
REACH = 4.5  # how far a reach goal may end from the target's centre (eyes)
CLOSE_REACH = 2.5  # reach_close's own limit
STONE = "minecraft:stone"
COBBLE = "minecraft:cobblestone"
WATER = "minecraft:water"
AIR = "minecraft:air"
LADDER = "minecraft:ladder[facing=west]"
PICKAXE = {"item": "minecraft:diamond_pickaxe", "count": 1}
CASES = (
    "flat_20", "near_wide", "near_blocked", "steps", "reach_break", "reach_close", "reach_place", "gap_2", "gap_2_no_edits", "gap_3", "pillar_or_bridge",
    "door", "iron_door_button", "iron_door_lever", "iron_door_plate", "iron_door_far_side",
    "hatch_top", "hatch_lid", "hatch_iron", "sealed_protected", "crossing", "hill_walk", "hill_cut", "hill_cut_protected", "hill_place",
    "hill_place_reserved", "hill_water", "hill_water_deep", "hill_ladder", "wind_cliff", "water_landing", "creeper", "creeper_corridor", "roof_descent", "roof_hurt_wait",
)  # fmt: skip
REFUSED = (
    "unreachable",
    "no_spot",
    "no_progress",
    "stuck",
)  # a walk that may not edit what it needs


def options(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", nargs="+", choices=CASES, help="run only these cases")
    parser.add_argument(
        "--times", type=int, default=1, help="run each single-walk case this many times"
    )
    return parser.parse_args(argv)


def box(xs, ys, zs, state=STONE):
    """Every (x, y, z) offset of the ranges as one state."""
    return [((x, y, z), state) for x in xs for y in ys for z in zs]


def moat(cx, half, width, depth, state):
    """The ring `width` wide round a square island of half-size `half` centred on x = cx, `depth` deep."""
    out = []
    reach = half + width
    for x in range(cx - reach, cx + reach + 1):
        for z in range(-reach, reach + 1):
            if max(abs(x - cx), abs(z)) > half:
                out += [((x, -h, z), state) for h in range(1, depth + 1)]
    return out


def inventory_count(state, item):
    return sum(
        s.get("count", 0)
        for s in (state.get("body") or {}).get("inventory") or []
        if s.get("item") == item
    )


@script_run("goto")
def main(argv=None) -> int:
    args = options(sys.argv[1:] if argv is None else argv)
    wanted = set(args.only or CASES)
    folder = results_folder()
    rows: list[dict] = []
    holes: list[tuple] = []  # offsets dug below the floor, refilled at the next lay

    def line(case, status, **fields):
        text = " ".join(f"{k}={v}" for k, v in fields.items())
        print(f"RESULT {case} {status} {text}".rstrip(), flush=True)
        rows.append(
            {
                "case": case,
                "pass": status != "FAIL",
                "detail": f"{status} {text}".strip(),
            }
        )

    with exclusive_arena():
        first = open_bridge(folder)
        second = None
        origin = None

        def lay(blocks, inventory=()):
            """Clears round the origin, moves the body home to it, refills old holes, lays [(offset, state)]."""
            entries = [{"state": STONE, "offset": list(c)} for c in holes]
            holes.clear()
            entries += [
                {"state": state, "offset": list(cell)} for cell, state in blocks
            ]
            holes.extend(cell for cell, _ in blocks if cell[1] < 0)
            kit(first, at=origin, home=True, clear=CLEAR)
            for start in range(0, len(entries), KIT_BATCH):
                kit(first, at=origin, place=entries[start : start + KIT_BATCH])
            kit(first, inventory=list(inventory))
            # the home move is a teleport: the body settles for a few ticks and goto refuses it meanwhile
            first.ticks(2)
            first.wait(lambda s: s["state"] == "ready", timeout=10)

        def walk(bridge, goal, **fields):
            """goto's reply carries the walk's facts under "outcome"."""
            return jobs_client.goto(bridge, goal, **fields)["outcome"]

        def wait_walk(bridge, sequence, **fields):
            return jobs_client.wait_goto(bridge, sequence, **fields)["outcome"]

        def cell(offset):
            return [origin[i] + offset[i] for i in range(3)]

        def here():
            return feet_cell(first.state())

        def fail(case, error):
            outcome = getattr(error, "outcome", None) or {}
            line(
                case, "FAIL",
                reason=getattr(error, "reason", None) or type(error).__name__,
                ticks=outcome.get("ticks"),
                detail=(getattr(error, "detail", None) or str(error)).replace("\n", " "),
            )  # fmt: skip

        def case(
            name,
            blocks,
            goal,
            *,
            inventory=(),
            policy=None,
            verify=None,
            prepare=None,
            timeout=CASE_TIMEOUT_S,
        ):
            """Lays the case, runs prepare() (a start other than home), walks to goal, then
            verify(outcome) -> problem text or None. policy None is the default walk."""
            if name.removesuffix("_down") not in wanted:
                return
            for _ in range(args.times):
                once(name, blocks, goal, inventory, policy, verify, prepare, timeout)

        def once(name, blocks, goal, inventory, policy, verify, prepare, timeout):
            try:
                lay(blocks, inventory)
                if prepare:
                    prepare()
                started = time.monotonic()
                outcome = walk(first, goal, policy=policy, timeout=timeout)
                wall = time.monotonic() - started
                problem = verify(outcome) if verify else None
                fields = {
                    "ticks": outcome.get("ticks"),
                    "replans": outcome.get("replans"),
                    "placed": len(outcome.get("placed") or []),
                    "broken": len(outcome.get("broken") or []),
                    "damage": outcome.get("damage"),
                    "wall_s": round(wall, 1),
                }
                if problem:
                    line(name, "FAIL", reason="wrong_result", detail=problem, **fields)
                else:
                    line(name, "PASS", **fields)
            except Exception as error:  # noqa: BLE001 - one case's failure must not stop the others
                fail(name, error)

        def case_refused(name, blocks, goal, *, inventory=(), policy=None):
            """The walk must end failed (REFUSED) without breaking or placing anything: its policy
            takes away the only edit that gets there."""
            if name not in wanted:
                return
            try:
                lay(blocks, inventory)
                started = time.monotonic()
                try:
                    outcome = walk(first, goal, policy=policy, timeout=CASE_TIMEOUT_S)
                    line(
                        name,
                        "FAIL",
                        reason="reached",
                        ticks=outcome.get("ticks"),
                        detail="the restricted walk arrived",
                    )
                except jobs_client.GotoError as error:
                    edited = (error.outcome or {}).get("placed") or (
                        error.outcome or {}
                    ).get("broken")
                    ok = error.reason in REFUSED and not edited
                    line(name, "PASS" if ok else "FAIL", reason=error.reason, ticks=(error.outcome or {}).get("ticks"),
                         wall_s=round(time.monotonic() - started, 1), detail=f"edited={edited}" if edited else error.detail)  # fmt: skip
            except Exception as error:  # noqa: BLE001
                fail(name, error)

        def teleport(offset):
            """Moves the body to a cell of the layout (the kit's home move) and lets it settle."""
            kit(first, at=cell(offset), home=True)
            first.ticks(2)
            first.wait(lambda s: s["state"] == "ready", timeout=10)

        def run_down_health():
            """Drops the body from HURT_FALL blocks up until it is at or below HURT_BELOW HP (the kit
            has no health field); a fall that would kill is never taken."""
            for _ in range(4):
                health = float(first.state()["body"].get("health", 20.0))
                if health <= HURT_BELOW:
                    return health
                teleport((0, HURT_FALL, 0))
                first.ticks(30)
                first.wait(lambda s: s["state"] == "ready", timeout=10)
            return float(first.state()["body"].get("health", 20.0))

        def at_goal(goal_offset, *, edits=None):
            """The body stands in the goal cell; edits=False also wants no blocks placed or broken."""

            def verify(outcome):
                now, want = here(), cell(goal_offset)
                if now != want:
                    return f"ended at {now}, goal {want}"
                if edits is False and (outcome.get("placed") or outcome.get("broken")):
                    return f"edited the world: placed={outcome.get('placed')} broken={outcome.get('broken')}"
                return None

            return verify

        def within_radius(centre_offset, radius, height):
            """The body stands within the near goal's radius and height, and edited nothing."""

            def verify(outcome):
                now, centre = here(), cell(centre_offset)
                far, rise = math.dist(now, centre), abs(now[1] - centre[1])
                if far > radius or rise > height:
                    return f"ended at {now}, {far:.2f} from {centre}"
                if outcome.get("placed") or outcome.get("broken"):
                    return f"edited the world: placed={outcome.get('placed')} broken={outcome.get('broken')}"
                return None

            return verify

        def within_reach(target_offset, limit=REACH):
            def verify(outcome):
                # vanilla's block interaction range: eyes to the nearest point of the block's cube
                x, y, z = first.state()["body"]["position"]
                eyes, t = (x, y + 1.62, z), cell(target_offset)
                nearest = [min(max(eyes[i], t[i]), t[i] + 1) for i in range(3)]
                distance = math.dist(eyes, nearest)
                return (
                    None
                    if distance <= limit
                    else f"eyes {distance:.2f} from the target"
                )

            return verify

        def stand(offset):
            return jobs_client.stand_on(cell(offset))

        try:
            spawn_ready(first)
            origin = feet_cell(first.state())

            case(
                "flat_20",
                [],
                stand((20, 0, 0)),
                verify=at_goal((20, 0, 0), edits=False),
            )

            # more cells than a stand_on list may hold (64): one goal, any of them
            case(
                "near_wide", [], jobs_client.near(cell((20, 0, 0)), 8, height=1),
                verify=within_radius((20, 0, 0), 8, 1),
            )  # fmt: skip
            # the centre is solid stone: the nearest free ground round it will do
            case(
                "near_blocked", box([10], range(3), [0]), jobs_client.near(cell((10, 0, 0)), 1.5, height=0),
                verify=within_radius((10, 0, 0), 1.5, 0),
            )  # fmt: skip

            # a 4-step staircase of full stone columns, goal on the top step
            steps = [((3 + k, h, 0), STONE) for k in range(1, 5) for h in range(k)]
            case(
                "steps", steps, stand((7, 4, 0)), verify=at_goal((7, 4, 0), edits=False)
            )

            case(
                "reach_break", [((8, 0, 0), STONE)], jobs_client.reach(cell((8, 0, 0)), "break"),
                inventory=[PICKAXE], verify=within_reach((8, 0, 0)),
            )  # fmt: skip

            # the caller's own distance, shorter than the body's reach, decides how near the walk ends
            case(
                "reach_close", [((8, 0, 0), STONE)],
                jobs_client.reach(cell((8, 0, 0)), "break", distance=CLOSE_REACH),
                inventory=[PICKAXE], verify=within_reach((8, 0, 0), CLOSE_REACH),
            )  # fmt: skip

            wall = box([8], range(3), (-1, 0, 1))
            case(
                "reach_place", wall, jobs_client.reach(cell((8, 0, 2)), "place", state=STONE),
                inventory=[{"item": STONE, "count": 4}], verify=within_reach((8, 0, 2)),
            )  # fmt: skip

            # a 3x3 island at x 9..11 in a moat 2 wide and 2 deep: nothing held to place, a jump crosses it
            moat_cells = moat(10, 1, 2, 2, AIR)
            case(
                "gap_2",
                moat_cells,
                stand((10, 0, 0)),
                verify=at_goal((10, 0, 0), edits=False),
            )
            # the same, the moat's own cells protected: nothing may be placed in them, only a jump gets across
            case(
                "gap_2_no_edits",
                moat_cells,
                stand((10, 0, 0)),
                policy=jobs_client.walk_policy(
                    protected=[cell(c) for c, _ in moat_cells]
                ),
                verify=at_goal((10, 0, 0), edits=False),
            )

            # a moat 3 wide, nothing may be placed in it: the longest sprint jump
            wide = moat(10, 1, 3, 2, AIR)
            case(
                "gap_3",
                wide,
                stand((10, 0, 0)),
                policy=jobs_client.walk_policy(protected=[cell(c) for c, _ in wide]),
                verify=at_goal((10, 0, 0), edits=False),
            )

            def placed_something(goal_offset):
                reached = at_goal(goal_offset)

                def verify(outcome):
                    return reached(outcome) or (
                        None if outcome.get("placed") else "nothing placed"
                    )

                return verify

            case(
                "pillar_or_bridge", [((6, h, 0), STONE) for h in range(2)], stand((6, 2, 0)),
                inventory=[{"item": COBBLE, "count": 32}],
                verify=placed_something((6, 2, 0)),
            )  # fmt: skip

            # a closed 3x3x3 stone room, a closed oak door in the near wall
            room = []
            door = {(5, 0, 0): "lower", (5, 1, 0): "upper"}
            for n in range(5, 10):
                for z in range(-2, 3):
                    for h in range(4):
                        if (n, h, z) in door:
                            room.append(
                                (
                                    (n, h, z),
                                    f"minecraft:oak_door[half={door[(n, h, z)]},facing=west,open=false]",
                                )
                            )
                        elif n in (5, 9) or abs(z) == 2 or h == 3:
                            room.append(((n, h, z), STONE))
            case("door", room, stand((7, 0, 0)), verify=at_goal((7, 0, 0), edits=False))

            iron = [
                (
                    c,
                    state.replace("oak_door", "iron_door").replace(
                        "facing=west", "facing=east"
                    ),
                )
                for c, state in room
            ]
            button = "minecraft:stone_button[face=wall,facing={},powered=false]"
            dust = "minecraft:redstone_wire[east=side,west=side]"
            switches = {
                "iron_door_button": [((4, 1, 1), button.format("west"))],
                "iron_door_lever": [
                    ((4, 0, 1), dust),
                    ((3, 0, 1), dust),
                    (
                        (2, 0, 1),
                        "minecraft:lever[face=floor,facing=west,powered=false]",
                    ),
                ],
                "iron_door_plate": [((4, 0, 0), "minecraft:stone_pressure_plate")],
            }
            for name, switch in switches.items():
                case(
                    name,
                    iron + switch,
                    stand((7, 0, 0)),
                    verify=at_goal((7, 0, 0), edits=False),
                )
            # one cell deep and three wide, floor and all
            far = [
                (c, state)
                for c, state in box([5, 6, 7], range(-1, 3), range(-2, 3))
                if not (c[0] == 6 and c[1] in (0, 1) and abs(c[2]) < 2)
                and c not in ((5, 0, 0), (5, 1, 0))
            ]
            far += [(c, state) for c, state in iron if "iron_door" in state]
            case_refused(
                "iron_door_far_side",
                [*far, ((6, 1, 1), button.format("east"))],
                stand((6, 0, 0)),
                policy=jobs_client.walk_policy(protected=[cell(c) for c, _ in far]),
            )

            for name, lid in (
                ("hatch_top", False),
                ("hatch_lid", True),
                ("hatch_iron", False),
            ):
                walls = [
                    (c, state)
                    for c, state in box(range(4, 9), range(-1, 4), range(-2, 3))
                    if not (c[0] in (5, 6) and 0 <= c[1] < 3 and abs(c[2]) < 2)
                    and c != (6, 3, 0)
                ]
                rungs = [((6, y, 0), LADDER) for y in range(4 if lid else 3)]
                hatch = (6, 4 if lid else 3, 0)
                kind = "iron" if name == "hatch_iron" else "oak"
                half = "bottom" if lid else "top"
                house = [
                    *walls,
                    *rungs,
                    (hatch, f"minecraft:{kind}_trapdoor[facing=west,half={half}]"),
                ]
                if kind == "iron":
                    lever = "minecraft:lever[face={},facing=west]"
                    house += [
                        ((5, 2, 0), lever.format("ceiling")),
                        ((5, 4, 0), lever.format("floor")),
                    ]
                policy = jobs_client.walk_policy(protected=[cell(c) for c, _ in house])
                inside, roof = (5, 0, 1), (4, 4, -2)
                for way, start, goal in (("", inside, roof), ("_down", roof, inside)):
                    case(
                        name + way, house, stand(goal), policy=policy,
                        prepare=lambda start=start: teleport(start),
                        verify=at_goal(goal, edits=False),
                    )  # fmt: skip

            if "sealed_protected" in wanted:
                sealed = [
                    ((n, h, z), STONE)
                    for n in (7, 8, 9) for z in (-1, 0, 1) for h in range(-1, 3)
                    if not (n == 8 and z == 0 and h in (0, 1))
                ]  # fmt: skip
                try:
                    lay(sealed)
                    started = time.monotonic()
                    try:
                        outcome = walk(
                            first,
                            stand((8, 0, 0)),
                            policy=jobs_client.walk_policy(
                                protected=[cell(c) for c, _ in sealed]
                            ),
                            timeout=UNREACHABLE_WALL_S,
                        )
                        line(
                            "sealed_protected",
                            "FAIL",
                            reason="reached",
                            ticks=outcome.get("ticks"),
                            detail="goto succeeded into a sealed cell",
                        )
                    except jobs_client.GotoError as error:
                        outcome = error.outcome or {}
                        ticks = outcome.get("ticks")
                        edited = outcome.get("placed") or outcome.get("broken")
                        elapsed = time.monotonic() - started
                        quick = elapsed < UNREACHABLE_WALL_S and (
                            ticks is None or ticks < UNREACHABLE_TICKS
                        )
                        status = (
                            "PASS"
                            if error.reason in ("unreachable", "no_spot")
                            and quick
                            and not edited
                            else "FAIL"
                        )
                        line(
                            "sealed_protected",
                            status,
                            reason=error.reason,
                            ticks=ticks,
                            wall_s=round(elapsed, 1),
                            detail=f"edited={edited}" if edited else error.detail,
                        )
                except Exception as error:  # noqa: BLE001
                    fail("sealed_protected", error)

            if "crossing" in wanted:
                try:
                    lay([])
                    far = cell((14, 0, 0))
                    second = Bridge(folder / "events-b.sqlite3")
                    second.budget = 12000
                    second.synchronize()
                    second.lab, second.scoped = False, True
                    second.send(
                        "spawn",
                        position=[far[0] + 0.5, far[1], far[2] + 0.5],
                        coexist=True,
                        replace=True,
                        stream=True,
                    )
                    second.wait(lambda s: s.get("body_state") == "ready", timeout=40)
                    sequence_a = jobs_client.send_goto(first, jobs_client.stand_on(far))
                    sequence_b = jobs_client.send_goto(
                        second, jobs_client.stand_on(origin)
                    )
                    results, spans = {}, {}
                    for who, bridge, sequence in (
                        ("a", first, sequence_a),
                        ("b", second, sequence_b),
                    ):
                        try:
                            results[who] = wait_walk(
                                bridge, sequence, timeout=CASE_TIMEOUT_S
                            )
                        except Exception as error:  # noqa: BLE001
                            results[who] = error
                        ticks = {
                            e["type"]: e["tick"] for e in bridge.events
                            if int(e["data"].get("request_sequence", -1)) == sequence
                            and e["type"] in ("goto_started", "goto_done", "goto_failed")
                        }  # fmt: skip
                        spans[who] = (
                            ticks.get("goto_started"),
                            ticks.get("goto_done", ticks.get("goto_failed")),
                        )
                    bad = {k: v for k, v in results.items() if isinstance(v, Exception)}
                    (a0, a1), (b0, b1) = spans["a"], spans["b"]
                    overlapped = None not in (a0, a1, b0, b1) and a0 < b1 and b0 < a1
                    if bad:
                        who, error = next(iter(bad.items()))
                        outcome = getattr(error, "outcome", None) or {}
                        line("crossing", "FAIL", reason=getattr(error, "reason", None) or type(error).__name__,
                             ticks=outcome.get("ticks"), detail=f"body {who}: {getattr(error, 'detail', None) or error}")  # fmt: skip
                    elif not overlapped:
                        line(
                            "crossing",
                            "FAIL",
                            reason="not_concurrent",
                            detail=f"walk ticks a={spans['a']} b={spans['b']}",
                        )
                    else:
                        line("crossing", "PASS", ticks=max(r.get("ticks", 0) for r in results.values()),
                             replans=sum(r.get("replans", 0) for r in results.values()), spans=f"a={a0}..{a1},b={b0}..{b1}")  # fmt: skip
                except Exception as error:  # noqa: BLE001
                    fail("crossing", error)
                finally:
                    if second is not None:
                        try:
                            second.acknowledge(
                                second.send("despawn"), "despawned", timeout=DESPAWN_S
                            )
                        finally:
                            second.close()
                            second = None

            # a hill over the whole lane, 1-high steps up to 3 and down again; goal on its top
            heights = {4: 1, 5: 2, 6: 3, 7: 3, 8: 3, 9: 2, 10: 1}
            hill = [
                ((x, h, z), STONE)
                for x, top in heights.items()
                for h in range(top)
                for z in range(-2, 3)
            ]
            case(
                "hill_walk",
                hill,
                stand((7, 3, 0)),
                verify=at_goal((7, 3, 0), edits=False),
            )

            # a sheer 3-high mesa with only a pickaxe held: breaking makes the steps
            mesa3 = box(range(5, 10), range(3), range(-2, 3))
            case(
                "hill_cut", mesa3, stand((7, 3, 0)), inventory=[PICKAXE],
                verify=lambda o: at_goal((7, 3, 0))(o) or (None if o.get("broken") or o.get("placed") else "arrived without editing the mesa"),
            )  # fmt: skip
            # the same mesa protected: the only edit that gets up is taken away, so the walk fails
            case_refused(
                "hill_cut_protected", mesa3, stand((7, 3, 0)), inventory=[PICKAXE],
                policy=jobs_client.walk_policy(protected=[cell(c) for c, _ in mesa3]),
            )  # fmt: skip

            # a sheer 2-high mesa with cobblestone held: placing makes a step (blocks spent == blocks placed)
            mesa2 = box(range(5, 10), range(2), range(-2, 3))

            def hill_place(name, reserve=None, most_spent=None):
                """The mesa2 climb; a reserve caps what the walk may spend."""
                if name not in wanted:
                    return
                try:
                    lay(mesa2, [{"item": COBBLE, "count": 16}])
                    before = inventory_count(first.state(), COBBLE)
                    started = time.monotonic()
                    outcome = walk(
                        first,
                        stand((7, 2, 0)),
                        policy=jobs_client.walk_policy(reserve=reserve)
                        if reserve
                        else None,
                        timeout=CASE_TIMEOUT_S,
                    )
                    wall = time.monotonic() - started
                    spent = before - inventory_count(first.state(), COBBLE)
                    placed = len(outcome.get("placed") or [])
                    problem = at_goal((7, 2, 0))(outcome)
                    if not problem and (placed < 1 or spent != placed):
                        problem = f"placed={placed} spent={spent}"
                    if not problem and most_spent is not None and spent > most_spent:
                        problem = f"spent {spent} of a reserve that left {most_spent}"
                    line(name, "FAIL" if problem else "PASS", ticks=outcome.get("ticks"), placed=placed, spent=spent,
                         damage=outcome.get("damage"), wall_s=round(wall, 1),
                         **({"reason": "wrong_result", "detail": problem} if problem else {}))  # fmt: skip
                except Exception as error:  # noqa: BLE001
                    fail(name, error)

            hill_place("hill_place")
            # one block is all the climb needs; the other 15 are reserved
            hill_place("hill_place_reserved", reserve={COBBLE: 15}, most_spent=1)

            def breathing(goal_offset):
                """At the goal unhurt, and with all its air back within the time the game takes to refill it."""
                reached = at_goal(goal_offset, edits=False)

                def verify(outcome):
                    if problem := reached(outcome):
                        return problem
                    if outcome.get("damage"):
                        return f"hurt on the way: {outcome['damage']}"

                    def air():
                        body = first.state()["body"]
                        return body["air"], body["max_air"]

                    for _ in range(REFILL_TICKS // 5):
                        now, full = air()
                        if now >= full:
                            return None
                        first.ticks(5)
                    now, full = air()
                    return f"air {now} of {full} after {REFILL_TICKS} ticks"

                return verify

            # a 3x3 island at x 10..12 in a pool 3 wide and 2 deep: too far to jump, nothing to place: swim
            case(
                "hill_water",
                moat(11, 1, 3, 2, WATER),
                stand((11, 0, 0)),
                verify=breathing((11, 0, 0)),
            )
            # the same pool 3 deep: a dive to its bottom, then the walk out from there
            case(
                "hill_water_deep",
                moat(11, 1, 3, 3, WATER),
                stand((11, 0, 0)),
                prepare=lambda: walk(first, stand((8, -3, 0)), timeout=CASE_TIMEOUT_S),
                verify=breathing((11, 0, 0)),
            )

            # a sheer 5-high tower with a ladder up its near face; up it, then back down (a 5-high drop
            # costs 2 HP, so the way down is the navigator's choice by health)
            tower = box(range(6, 9), range(5), range(-1, 2)) + [
                ((5, h, 0), "minecraft:ladder[facing=west]") for h in range(5)
            ]
            case(
                "hill_ladder",
                tower,
                stand((7, 5, 0)),
                verify=at_goal((7, 5, 0), edits=False),
            )
            if (
                "hill_ladder" in wanted
                and rows
                and rows[-1]["case"] == "hill_ladder"
                and rows[-1]["pass"]
            ):
                try:
                    outcome = walk(first, stand((2, 0, 0)), timeout=CASE_TIMEOUT_S)
                    problem = at_goal((2, 0, 0), edits=False)(outcome)
                    line("hill_ladder_down", "FAIL" if problem else "PASS", ticks=outcome.get("ticks"), replans=outcome.get("replans"),
                         damage=outcome.get("damage"),
                         **({"reason": "wrong_result", "detail": problem} if problem else {}))  # fmt: skip
                except Exception as error:  # noqa: BLE001
                    fail("hill_ladder_down", error)

            def holding(goal_offset, item, count):
                """At the goal, nothing placed or broken, unhurt, with this many of the item left."""
                reached = at_goal(goal_offset, edits=False)

                def verify(outcome):
                    if problem := reached(outcome):
                        return problem
                    if outcome.get("damage"):
                        return f"hurt on the way: {outcome['damage']}"
                    left = inventory_count(first.state(), item)
                    return None if left == count else f"{left} {item} left"

                return verify

            # a sheer 6-high cliff, wind charges and cobblestone held: one charge, no block placed
            case(
                "wind_cliff",
                box(range(6, 9), range(6), range(-2, 3)),
                stand((7, 6, 0)),
                inventory=[
                    {"item": CHARGE, "count": 3},
                    {"item": COBBLE, "count": 32},
                ],
                verify=holding((7, 6, 0), CHARGE, 2),
            )

            # off a tower 20 high with a water bucket: no damage, and the water back in the bucket
            tall = [((0, h, 0), STONE) for h in range(TOWER)]
            if "water_landing" in wanted:
                case(
                    "water_landing",
                    tall,
                    stand((8, 0, 0)),
                    inventory=[{"item": WATER_BUCKET, "count": 1}],
                    prepare=lambda: teleport((0, TOWER, 0)),
                    verify=holding((8, 0, 0), WATER_BUCKET, 1),
                )
                # higher than the kit clears: taken down by hand
                kit(first, at=cell((8, 0, 0)), home=True)
                kit(first, at=origin, place=[{"state": AIR, "offset": list(c)} for c, _ in tall])  # fmt: skip

            # a creeper on the line, walled in so that the body's guard does not see it and take over: the walk
            # goes round it far enough off that its own reflex never backs away
            def creeper(z):
                before[0] = len(first.events)
                kit(first, at=origin, summon=[{"entity": "minecraft:creeper", "offset": [8, 0, z]}])  # fmt: skip

            def undisturbed(outcome):
                if problem := at_goal((16, 0, 0), edits=False)(outcome):
                    return problem
                met = [e["type"] for e in first.events[before[0] :] if e["type"].startswith("reflex_")]  # fmt: skip
                return f"the walk was broken off: {met}" if met else None

            before = [0]
            cage = [
                c
                for c in box(range(7, 10), range(3), range(-1, 2))
                if c[0] not in ((8, 0, 0), (8, 1, 0))
            ]
            case(
                "creeper",
                cage,
                stand((16, 0, 0)),
                prepare=lambda: creeper(0),
                verify=undisturbed,
            )
            # the same one behind the wall of a corridor that leads past it: no way round, and none is needed
            lane = box(range(2, 15), range(3), (-1, 1)) + box(range(7, 10), range(3), (3,))  # fmt: skip
            lane += box((7, 9), range(3), (2,)) + [((8, 2, 2), STONE)]
            lane += box((2,), range(3), [z for z in range(-9, 10) if z])
            case(
                "creeper_corridor",
                lane,
                stand((16, 0, 0)),
                prepare=lambda: creeper(2),
                verify=undisturbed,
            )

            # a ledge 5 above a lower roof (stand y 9 and 4), the roof 4 above the ground: two drops, 4 and 5
            # blocks; the goal is on the ground past the roof. Default walk, so the cheapest safe way down
            # (a drop that costs HP is taken only while health keeps 3 hearts) is the navigator's to find.
            roof = box(range(2, 5), range(9), range(-1, 2)) + box(
                range(5, 8), range(4), range(-1, 2)
            )
            case(
                "roof_descent", roof, stand((10, 0, 0)),
                prepare=lambda: teleport((3, 9, 0)),
                verify=at_goal((10, 0, 0)),
            )  # fmt: skip

            # a sheer 6-high platform, last because it leaves the body hurt: its cells are protected and
            # nothing to place is held, so only the drop (3 HP) gets down, and with the body run down to
            # 8 HP or less that drop would leave under 3 hearts: the walk has to wait for health first.
            # Bread is held because the setup's own healing uses up the body's saturation: healing then
            # costs food, and under 18 food a body with nothing to eat never heals (live run
            # 20261130T164710714920Z: 6 -> 8 HP, food 20 -> 17, ended too_hurt_to_drop as designed).
            platform = box(range(2, 5), range(6), range(-1, 2))

            def hurt_then_climb_up():
                run_down_health()
                teleport((3, 6, 0))

            def keeps_three_hearts(outcome):
                health = float(first.state()["body"].get("health", 20.0))
                return at_goal((8, 0, 0), edits=False)(outcome) or (
                    None
                    if health >= KEEP_HEALTH
                    else f"ended with {health} HP, under {KEEP_HEALTH}"
                )

            case(
                "roof_hurt_wait", platform, stand((8, 0, 0)),
                inventory=[{"item": "minecraft:bread", "count": 4}],
                policy=jobs_client.walk_policy(protected=[cell(c) for c, _ in platform]),
                prepare=hurt_then_climb_up, verify=keeps_three_hearts, timeout=2 * CASE_TIMEOUT_S,
            )  # fmt: skip
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(folder, rows, error)
        finally:
            try:
                if origin is not None:
                    lay([])
            except Exception:  # noqa: BLE001 - cleanup must reach despawn
                pass
            if first.body_name:
                try:
                    # wait for `despawned`: it closes the run's active interval
                    # (the battery's standstill check needs it)
                    first.acknowledge(
                        first.send("despawn"), "despawned", timeout=DESPAWN_S
                    )
                finally:
                    first.close()
    return finish(folder, rows, "check-goto")


if __name__ == "__main__":
    sys.exit(main())
