"""Live check: the Java gather job (job kind ``gather``), one case or several per call.

Usage: uv run --locked python scripts/check-gather-job.py [--only CASE ...]
       [--start X Y Z] [--seed N] [--timeout S]
Defaults: the battery's iron entry (seed 42424242, start 68 71 -64), every case.
Each case kits the body at the start, starts one gather job, reads its snapshot
with the state until it ends (or cancels it at the time limit), then reads the
body inventories or the chest itself: a case passes when the job ended DONE and
the items really are there. ``<case>.json`` keeps the final snapshot, the job's
events and the inventories. The world is a fresh copy per call, but cases in one
call share it: the battery runs each case on its own.
"""

import argparse
import sys
import time

from live_common import (
    at,
    call,
    feet_cell,
    finish,
    kit,
    parse_state,
    record_crash,
    results_folder,
)

from mclab import job_driver, jobs_client
from mclab.awareness import Awareness
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    start_session,
)
from mclab.companion_progress import write_progress
from mclab.job_driver import held, judge, settle
from mclab.multi_build import Bot, live_standable
from mclab.multi_build_session import close_extras, join_session, spawn_extras
from mclab.paths import write_json
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

M = "minecraft:"
ORES = {M + "iron_ore", M + "deepslate_iron_ore"}
IRON_KIT = [
    {"item": M + "stone_pickaxe", "count": 2},
    {"item": M + "oak_log", "count": 16},
]
CHEST = (3, 0, 0)  # a case with a chest: where it stands, from the start
DEEP_KIT = [
    {"item": M + "iron_pickaxe", "count": 1},
    {"item": M + "stone_pickaxe", "count": 2},
    {"item": M + "oak_log", "count": 16},
    {"item": M + "iron_sword", "count": 1},
    {"item": M + "shield", "count": 1},
    {"item": M + "cooked_beef", "count": 16},
]
CHEST_REACH = 5  # feet this far under a chest still reach it
REACH = 4  # vision below this would leave even the reach blind
SCAN = 16  # the blind case's widest vision; one dump of 33x97x33 cells covers it
SHIFT = 8  # the blind case starts on the blindest ground this near the start
AIR = {"air", "cave_air"}
GROUND = {
    "andesite", "clay", "coarse_dirt", "deepslate", "diorite", "dirt", "granite",
    "grass_block", "gravel", "podzol", "sand", "sandstone", "stone", "tuff",
}  # fmt: skip
MAX_PLACE = 64  # what one kit places at most (LabKit)
DROP = 5  # drop_op: of a kitted stack of 16 cobblestone
# Seed 42424242's wood is oak (at most 37 oak logs within 40 blocks of a chunk):
# 64 logs makes two bodies walk for them.
VEIN_KIT = [{"item": M + "stone_pickaxe", "count": 1}]
# Who mines ore sets out with a table too, and would fell a tree for one.
ORE_KIT = [
    {"item": M + "stone_pickaxe", "count": 1},
    {"item": M + "crafting_table", "count": 1},
]
BARE = {"starter_tools": False, "spare_pickaxes": 0, "carry_logs": 0}  # no outfit
CASES = {
    "stone_pickaxe": {"want": {"stone_pickaxe": 1}, "timeout": 300},
    "iron_pickaxe": {"want": {"iron_pickaxe": 1}, "timeout": 900},
    "raw_iron": {"want": {"raw_iron": 8}, "timeout": 900, "kit": IRON_KIT},
    "raw_iron_blind": {"want": {"raw_iron": 8}, "timeout": 1200, "kit": IRON_KIT},
    # step 4's sides, live: bodies seat round the vein and mine their own side,
    # a joiner enters from the far end (seed 42424242's ore lies near the start)
    "raw_iron_two": {
        "want": {"raw_iron": 8},
        "timeout": 900,
        "kit": IRON_KIT,
        "bodies": 2,
        "extra_kit": VEIN_KIT,
    },
    "raw_iron_three": {
        "want": {"raw_iron": 8},
        "timeout": 1200,
        "kit": IRON_KIT,
        "bodies": 3,
        "extra_kit": VEIN_KIT,
    },
    "oak_log_two": {"want": {"oak_log": 64}, "timeout": 600, "bodies": 2},
    "deliver_chest": {"want": {"cobblestone": 32}, "timeout": 400, "chest": True},
    # A starving body beside a ripe field: it harvests, eats and sows again (#63).
    "ripe_field": {
        "want": {"cobblestone": 8},
        "timeout": 400,
        "kit": [{"item": M + "stone_pickaxe", "count": 1}],
        "food": 2,
        "extra": BARE,
    },
    # Three uses left: a new pickaxe is made before the iron is mined (#66).
    "worn_pickaxe": {
        "want": {"raw_iron": 6},
        "timeout": 900,
        "kit": [
            {"item": M + 'stone_pickaxe{"minecraft:damage":128}', "count": 1},
            {"item": M + "oak_log", "count": 16},
        ],
    },
    # A vein of 24, bigger than one walk takes, shared from its sides (#65).
    "vein_two": {
        "want": {"raw_iron": 24},
        "timeout": 600,
        "kit": ORE_KIT,
        "bodies": 2,
        "extra_kit": ORE_KIT,
        "extra": {**BARE, "grab_ores": False},
        "share": 6,
    },
    "vein_three": {
        "want": {"raw_iron": 24},
        "timeout": 600,
        "kit": ORE_KIT,
        "bodies": 3,
        "extra_kit": ORE_KIT,
        "extra": {**BARE, "grab_ores": False},
        "share": 4,
    },
    # Flat ground: a layer off the top and no pit; ore passed on the way (#65).
    "flat_dirt": {"want": {"dirt": 24}, "timeout": 400},
    "ore_on_the_way": {
        "want": {"coal": 4},
        "timeout": 400,
        "kit": ORE_KIT,
        "extra": BARE,
    },
    # ores out of sight from the surface: down to their height (GamePack.ores), and
    # back up to the chest. "below": the body was at or under this height.
    "diamond_deep": {
        "want": {"diamond": 3},
        "timeout": 1800,
        "kit": DEEP_KIT,
        "chest": True,
        "below": 16,  # diamonds begin there
    },
    "redstone_deep": {
        "want": {"redstone": 8},
        "timeout": 1500,
        "kit": DEEP_KIT,
        "chest": True,
        "below": 15,  # redstone begins there; gold shows from the surface on this seed
    },
    # ThrowAway (mcb-core/gather/ThrowAway.java) throws only what came in since the
    # body joined, never what it brought, and only where that frees a slot. So a
    # body full of kitted dirt would have nothing it may throw: the kit leaves one
    # slot free and walls the body in dirt (dirt_shell). Its first dig is dirt,
    # which takes that slot; the first cobblestone then has room only once the
    # dug dirt is thrown. No spare pickaxes or logs: they would want slots too.
    "full_inventory": {
        "want": {"cobblestone": 16},
        "timeout": 400,
        "extra": BARE,
    },
    "drop_op": {"want": {}, "timeout": 60},
}


# -- pure helpers (tests/test_check_gather_job.py) -----------------------------


def options(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", nargs="+", choices=list(CASES), metavar="CASE")
    parser.add_argument("--start", nargs=3, type=int, default=[68, 71, -64])
    parser.add_argument("--seed", type=int, default=42424242)
    parser.add_argument(
        "--timeout", type=float, help="seconds per case (default: the case's own)"
    )
    return parser.parse_args(argv)


def chosen(only):
    return [name for name in CASES if not only or name in only]


def kit_inventory(name):
    if name == "full_inventory":
        dirt = [{"item": M + "dirt", "count": 64}] * 34
        return [{"item": M + "stone_pickaxe", "count": 1}, *dirt]
    if name == "drop_op":
        return [{"item": M + "cobblestone", "count": 16}]
    return list(CASES[name].get("kit", []))


def extra_kit(name):
    """What each body joining the case's job is kitted with (beside body 1)."""
    return list(CASES[name].get("extra_kit", []))


def dirt_shell():
    """Walls, roof and floor round the body's two cells: every way out is dug."""
    sides = [(1, 0), (-1, 0), (0, 1), (0, -1)]
    cells = [(dx, dy, dz) for dx, dz in sides for dy in (0, 1)]
    cells += [(0, 2, 0), (0, -1, 0)]
    return [{"state": M + "dirt", "offset": list(c)} for c in cells]


def _box(state, xs, ys, zs):
    return {(x, y, z): M + state for x in xs for y in ys for z in zs}


VEIN = _box("iron_ore", range(8, 14), range(2), range(2))
SCENES = {  # what the floor is of, how deep, and what stands on it
    "ripe_field": (
        "stone",
        2,
        _box("farmland[moisture=7]", range(4, 7), [-1], range(1, 4))
        | _box("carrots[age=7]", range(4, 7), [0], range(1, 4))
        | {(5, -1, 2): M + "water", (5, 0, 2): M + "air"},
    ),
    "vein_two": ("stone", 1, VEIN),
    "vein_three": ("stone", 1, VEIN),
    "flat_dirt": ("dirt", 3, {}),
    "ore_on_the_way": (
        "stone",
        1,
        _box("coal_ore", range(12, 16), [0], [0])
        | _box("iron_ore", range(6, 9), [0], [4]),
    ),
}


def scene(name):
    """What is laid round the body before the case: an even floor with air over it,
    so the terrain of the start decides nothing, and the case's own blocks on it."""
    if name not in SCENES:
        return []
    floor, deep, blocks = SCENES[name]
    xs, zs = range(-6, 17), range(-5, 8)
    cells = _box("air", xs, range(3), zs) | _box(floor, xs, range(-deep, 0), zs)
    cells |= blocks
    del cells[0, 0, 0], cells[0, 1, 0]
    upward = sorted(cells.items(), key=lambda cell: cell[0][1])
    return [{"state": s, "offset": list(c)} for c, s in upward]


def judge_shares(state, least):
    """Goes by the blocks each body mined: a drop goes to whoever stands nearest."""
    mined = [b["mined"] for b in state["bodies"].values()]
    return min(mined) >= least, f"mined={mined} least={least}"


def judge_field(before, after, food_before, food_after):
    """The body ate of the field and left none of it bare."""
    crop = M + "carrots"
    now = {tuple(c[:3]): c[3] for c in after}
    cut = [c for c in before if c[3].startswith(crop) and now.get(tuple(c[:3])) != c[3]]
    bare = [c for c in cut if not now.get(tuple(c[:3]), "").startswith(crop)]
    ok = bool(cut) and not bare and food_after > food_before
    return ok, (
        f"harvested={len(cut)} not_sown={len(bare)} food={food_before}->{food_after}"
    )


def judge_ground(cells):
    """No column lies two or more under all four round it: nothing to fall into."""
    top = ground(cells)
    pits = [
        [x, y, z]
        for (x, z), y in top.items()
        if all(
            top.get((x + dx, z + dz), y) - y >= 2
            for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))
        )
    ]
    return not pits, f"pits={pits}"


def judge_grab(events, inventories):
    told = [e for e in events if e.get("type") == "job_ore_grabbed"]
    got = held(inventories, "raw_iron")
    return bool(told) and got >= 3, f"grabbed={len(told)} raw_iron={got}"


def payload(name, chest, vision=None):
    case = CASES[name]
    out = {"want": {M + item: n for item, n in case["want"].items()}}
    out.update(case.get("extra", {}))
    if chest is not None:
        out["deliver"] = {"container": list(chest)}
    if vision is not None:
        out["vision_radius"] = vision
    return out


def shares(inventories, item):
    return [held([inv], item) for inv in inventories]


def dropped_near(nearby, item):
    bare = item.removeprefix(M)
    return sum(e.get("count", 0) for e in nearby if e.get("item") in (bare, M + bare))


def thrown(events):
    """{item: count} the body threw, from the server's ``drop_done`` events.

    Not from inventory counts: a block thrown and dug again nets to zero there."""
    total = {}
    for e in events:
        if e.get("type") == "drop_done":
            for item, n in (e.get("data") or {}).get("dropped", {}).items():
                total[item] = total.get(item, 0) + n
    return total


def thrown_in_log(records):
    """``thrown`` for event-log records (mclab.event_log), whose server events are
    the payloads of ``server_event`` records."""
    return thrown(r["payload"] for r in records if r.get("type") == "server_event")


def thrown_text(total):
    if not total:
        return "thrown nothing"
    return "thrown " + " ".join(
        f"{item.removeprefix(M)} {n}" for item, n in sorted(total.items())
    )


def judge_drop(inv_before, inv_after, near_before, near_after, n):
    ok = inv_before - inv_after == n and near_after - near_before == n
    return (
        ok,
        f"inventory {inv_before} -> {inv_after}, near {near_before} -> {near_after}",
    )


def judge_trip(trip, start_y, below):
    """(ok, detail) of a trip down and back: ``trip`` is [(feet y, health), ...].
    Back is within reach of the chest beside the start: the body may open it from the
    top steps of its own staircase (run 20261224T005800621550Z, 5 below)."""
    if not trip:
        return False, "trip unseen"
    lowest, end = min(y for y, _ in trip), trip[-1][0]
    worst = min(health for _, health in trip)
    ok = lowest <= below and end >= start_y - CHEST_REACH and worst > 0
    return ok, f"lowest_y={lowest} end_y={end} start_y={start_y} min_health={worst}"


def scan_box(start):
    x, y, z = start
    return [[x - SCAN, y - 48, z - SCAN], [x + SCAN, y + 48, z + SCAN]]


def blind_radius(cells, start):
    """(vision_radius, nearest ore distance): one short of the nearest iron ore.

    WorldScan sees a square of half-size vision_radius (48 up and down), so the
    widest vision that still sees no ore at the start is the nearest ore's
    horizontal Chebyshev distance less one, capped at SCAN (the dumped box). Below
    REACH the body could mine without looking: the case refuses that start."""
    near = [
        max(abs(c[0] - start[0]), abs(c[2] - start[2])) for c in cells if c[3] in ORES
    ]
    if not near:
        return SCAN, None
    d = min(near)
    if d <= REACH:
        return None, d
    return min(d - 1, SCAN), d


def ground(cells):
    """{(x, z): feet y} of the columns whose highest block can be stood on."""
    top = {}
    for x, y, z, state in cells:
        block = parse_state(state)[0].removeprefix(M)
        if block not in AIR and y >= top.get((x, z), (y, ""))[0]:
            top[(x, z)] = (y, block)
    return {column: y + 1 for column, (y, block) in top.items() if block in GROUND}


def blind_start(cells, start):
    """(feet, vision_radius, nearest ore distance) of the blindest ground by ``start``.

    The seed has iron under nearly every few columns, so the case looks for the
    ground farthest from any within SHIFT; off the middle of the dump the vision
    also stops where the dump does. Ties keep to the start; no ground, the start."""
    best = None
    for (x, z), y in ground(cells).items():
        dx, dz = abs(x - start[0]), abs(z - start[2])
        off = max(dx, dz)
        if off > SHIFT:
            continue
        vision, d = blind_radius(cells, [x, y, z])
        if vision is not None:
            vision = min(vision, SCAN - off)
        rank = (-(vision or 0), off, dx + dz, x, z)
        if best is None or rank < best[0]:
            best = (rank, ([x, y, z], vision, d))
    return best[1] if best else (list(start), *blind_radius(cells, start))


# -- live driver ----------------------------------------------------------------


def put(bridge, start, place):
    for i in range(0, len(place), MAX_PLACE):
        kit(bridge, at=start, place=place[i : i + MAX_PLACE])


def lay(bridge, start, place):
    """Place ``place`` round ``start``; return the kit entries that undo it."""
    cells = [[start[i] + p["offset"][i] for i in range(3)] for p in place]
    lo = [min(c[i] for c in cells) for i in range(3)]
    hi = [max(c[i] for c in cells) for i in range(3)]
    before = {
        tuple(c[:3]): c[3] for c in jobs_client.region_dump(bridge, [lo, hi])["cells"]
    }
    put(bridge, start, place)
    return [
        {"state": before[tuple(c)], "offset": p["offset"]}
        for c, p in zip(cells, place, strict=True)
    ]


def run_job(
    bot_bridges, name, job_id, body_ids, folder, timeout, chest=None, look=None, **kw
):
    """The case's gather job, watched to its end: (snapshot, events, ticks).
    ``look`` is called at every read."""

    def tell(state):
        if look is not None:
            look()
        write_progress(
            folder,
            job="gather-job",
            stage=f"{name}: {state.get('phase')}",
            detail=f"have={state.get('have')} short={state.get('short')}",
        )

    return job_driver.run_job(
        bot_bridges,
        job_id,
        "gather",
        body_ids,
        payload(name, chest, **kw),
        timeout=timeout,
        tell=tell,
    )


def run_case(name, bridge, body, folder, args, started, final=False):
    """One case: (pass, detail, evidence). ``started``: job_started recorded and not
    yet finished; ``final``: the call's last case, whose job end closes the main
    body's window."""
    case = CASES[name]
    timeout = args.timeout or case["timeout"]
    start = args.start
    job_id = f"{bridge.episode_id}-{name}"
    undo, extras, evidence = [], [], {}
    try:
        kit(bridge, at=start, home=True, inventory=kit_inventory(name), food=20)
        settle(bridge)
        # the start may be in the air (the battery's is): the scene goes where it stands
        start = feet = feet_cell(body.observe())
        if name == "drop_op":
            near = dropped_near(kit(bridge, nearby=8)["nearby"], "cobblestone")
            done = call(
                bridge,
                "drop",
                pos=at(feet, 3, 0, 0),
                items=[{"item": M + "cobblestone", "count": DROP}],
            )
            time.sleep(1.0)  # let the throw land; no pickup for 40 ticks
            after = dropped_near(kit(bridge, nearby=8)["nearby"], "cobblestone")
            inv = held([body.inventory()], "cobblestone")
            evidence = {"drop": done, "near": [near, after]}
            ok, detail = judge_drop(16, inv, near, after, DROP)
            if done.get("type") == "drop_failed":
                detail += f" drop_failed: {done.get('reason')}"
            return ok, detail, evidence
        vision, chest, bridges = None, None, [bridge]
        body_ids = [bridge.body_id]
        if name == "raw_iron_blind":
            dump = jobs_client.region_dump(bridge, scan_box(start))
            start, vision, d = blind_start(dump["cells"], start)
            evidence["start"] = start
            evidence["nearest_ore"] = d
            evidence["unloaded"] = dump.get("unloaded")
            if vision is None:
                return False, f"iron ore {d} blocks away: choose another --start", {}
            kit(bridge, at=start, home=True)
            settle(bridge)
        if name == "full_inventory":
            undo = lay(bridge, start, dirt_shell())
        if name in SCENES:
            undo = lay(bridge, start, scene(name))
        crops = [at(start, 4, 0, 1), at(start, 6, 0, 3)]
        if name == "ripe_field":
            field = jobs_client.region_dump(bridge, crops)["cells"]
        if "food" in case:
            kit(bridge, food=case["food"])
        if case.get("chest"):
            undo = lay(bridge, start, [{"state": M + "chest", "offset": list(CHEST)}])
            chest = [start[i] + CHEST[i] for i in range(3)]
        if case.get("bodies", 1) > 1:
            first = Bot(1, bridge, body, folder, name=bridge.body_name)
            policy = {"awareness": Awareness()}
            extras = spawn_extras(
                first,
                case["bodies"],
                # one call may hold several multi-body cases: their bot folders
                # belong to the case, not to the shared run folder
                folder=folder / name if folder else None,
                start=tuple(start),
                reserved=set(),
                is_standable=live_standable(bridge, tuple(start)),
                tools=[],
                give=lambda who, stacks: kit(bridge, player=who, inventory=stacks),
                join=lambda k, f, cell: join_session(k, f, cell, policy=policy),
            )
            for x in extras:
                kit(bridge, player=x.name, inventory=extra_kit(name), food=20)
            bridges += [x.bridge for x in extras]
            body_ids += [x.bridge.body_id for x in extras]
        # idle_gaps judges standstills from job_started to the first job_finished:
        # once per recording, so the main body's spans every case of the call
        if not started:
            bridge.record("job_started", {"job": "gather-job"})
            started.append(name)
        for x in extras:
            x.bridge.record("job_started", {"job": f"gather-job:{name}"})
        seen = len(bridge.events)
        trip = []

        def look():
            state = body.observe()
            trip.append((feet_cell(state)[1], state["body"]["health"]))

        last, events, ticks = run_job(
            bridges,
            name,
            job_id,
            body_ids,
            folder,
            timeout,
            chest,
            look=look if "below" in case else None,
            vision=vision,
        )
        for x in extras:
            x.bridge.record("job_finished", {"job": f"gather-job:{name}"})
        if final and started:
            # The body's work ends with the last job, not after the checks below:
            # their region dumps leave it unobserved for over a second, and idle_gaps
            # called the run UNSURE (raw_iron_three, run 20261206T044155818741Z).
            bridge.record("job_finished", {"job": "gather-job"})
            started.clear()
        if chest is not None:  # the chest itself, not the job's word for it
            # the box's own cell reports the chest; naming it in containers too
            # would list it twice
            peek = jobs_client.region_dump(bridge, [chest, chest])
            found = [c["contents"] for c in peek["containers"]][:1]
        else:
            found = [body.inventory(), *(x.body.inventory() for x in extras)]
        ok, detail = judge(case["want"], last, found)
        detail += f" ticks={ticks}"
        if "below" in case:
            back, said = judge_trip(trip, start[1], case["below"])
            ok, detail = ok and back, f"{detail} {said}"
            evidence["trip"] = trip[::8]
        if vision is not None:
            detail += f" vision={vision} nearest_ore={evidence['nearest_ore']}"
        if extras:
            detail += f" shares={shares(found, next(iter(case['want'])))}"
        more = None
        if "share" in case:
            more = judge_shares(last["state"], case["share"])
        elif name == "ripe_field":
            after = jobs_client.region_dump(bridge, crops)["cells"]
            evidence["field"] = [field, after]
            more = judge_field(
                field, after, case["food"], body.observe()["body"]["food"]
            )
        elif name == "flat_dirt":
            box = [at(start, -6, -3, -5), at(start, 16, 2, 7)]
            more = judge_ground(jobs_client.region_dump(bridge, box)["cells"])
        elif name == "ore_on_the_way":
            more = judge_grab(events, found)
        if more is not None:
            ok, detail = ok and more[0], f"{detail} {more[1]}"
        if name == "full_inventory":
            evidence["thrown"] = thrown(bridge.events[seen:])
            detail += " " + thrown_text(evidence["thrown"])
        evidence.update(snapshot=last, events=events, ticks=ticks, inventories=found)
        return ok, detail, evidence
    finally:
        try:
            if undo:
                put(bridge, start, undo)
        finally:
            close_extras(extras)


@script_run("gather-job")
def main() -> int:
    args = options(sys.argv[1:])
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    names = chosen(args.only)
    rows: list[dict] = []
    with exclusive_arena(), companion_world(args.seed):
        bridge = open_bridge(folder)
        body = None
        try:
            body = start_session(bridge, args.start)
            started: list[str] = []
            for i, name in enumerate(names):
                write_progress(
                    folder, job="gather-job", stage=name, done=i, total=len(names)
                )
                began = time.monotonic()
                try:
                    ok, detail, evidence = run_case(
                        name,
                        bridge,
                        body,
                        folder,
                        args,
                        started,
                        final=i == len(names) - 1,
                    )
                except Exception as error:  # noqa: BLE001 - recorded, next case runs
                    ok, detail, evidence = False, f"{type(error).__name__}: {error}", {}
                evidence["seconds"] = round(time.monotonic() - began, 1)
                write_json(folder / f"{name}.json", evidence)
                rows.append({"case": name, "pass": ok, "detail": detail})
            if started:
                bridge.record("job_finished", {"job": "gather-job"})
        except Exception as error:  # noqa: BLE001 - recorded, run ends as failed
            record_crash(folder, rows, error)
        finally:
            try:
                if body is not None:
                    end_session(bridge)
            finally:
                bridge.close()
    write_progress(folder, job="gather-job", stage="done", done=len(names))
    return finish(folder, rows, "check-gather-job")


if __name__ == "__main__":
    sys.exit(main())
