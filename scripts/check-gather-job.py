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

from mclab import jobs_client
from mclab.collision_geometry import standable
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    start_session,
)
from mclab.companion_progress import write_progress
from mclab.companion_session import load_awareness
from mclab.memory_policy import MemoryPolicy
from mclab.multi_build import Bot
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
CHEST = (3, 0, 0)  # deliver_chest: the chest, from the start
REACH = 4  # vision below this would leave even the reach blind
SCAN = 16  # the blind case's widest vision; one dump of 33x97x33 cells covers it
SHIFT = 8  # the blind case starts on the blindest ground this near the start
AIR = {"air", "cave_air"}
GROUND = {
    "andesite", "clay", "coarse_dirt", "deepslate", "diorite", "dirt", "granite",
    "grass_block", "gravel", "podzol", "sand", "sandstone", "stone", "tuff",
}  # fmt: skip
DROP = 5  # drop_op: of a kitted stack of 16 cobblestone
# Seed 42424242's wood is oak (at most 37 oak logs within 40 blocks of a chunk,
# docs/ROADMAP_HISTORY_2026-11-15.md): 64 logs makes two bodies walk for them.
CASES = {
    "stone_pickaxe": {"want": {"stone_pickaxe": 1}, "timeout": 300},
    "iron_pickaxe": {"want": {"iron_pickaxe": 1}, "timeout": 900},
    "raw_iron": {"want": {"raw_iron": 8}, "timeout": 900, "kit": IRON_KIT},
    "raw_iron_blind": {"want": {"raw_iron": 8}, "timeout": 1200, "kit": IRON_KIT},
    "oak_log_two": {"want": {"oak_log": 64}, "timeout": 600, "bodies": 2},
    "deliver_chest": {"want": {"cobblestone": 32}, "timeout": 400},
    # ThrowAway (mcb-core/gather/ThrowAway.java) throws only what came in since the
    # body joined, never what it brought, and only where that frees a slot. So a
    # body full of kitted dirt would have nothing it may throw: the kit leaves one
    # slot free and walls the body in dirt (dirt_shell). Its first dig is dirt,
    # which takes that slot; the first cobblestone then has room only once the
    # dug dirt is thrown. No spare pickaxes or logs: they would want slots too.
    "full_inventory": {
        "want": {"cobblestone": 16},
        "timeout": 400,
        "extra": {"starter_tools": False, "spare_pickaxes": 0, "carry_logs": 0},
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


def dirt_shell():
    """Walls, roof and floor round the body's two cells: every way out is dug."""
    sides = [(1, 0), (-1, 0), (0, 1), (0, -1)]
    cells = [(dx, dy, dz) for dx, dz in sides for dy in (0, 1)]
    cells += [(0, 2, 0), (0, -1, 0)]
    return [{"state": M + "dirt", "offset": list(c)} for c in cells]


def payload(name, chest, vision=None):
    case = CASES[name]
    out = {"want": {M + item: n for item, n in case["want"].items()}}
    out.update(case.get("extra", {}))
    if chest is not None:
        out["deliver"] = {"container": list(chest)}
    if vision is not None:
        out["vision_radius"] = vision
    return out


def ticks_taken(events, first, last):
    """Server ticks from job_started to job_ended, else between two snapshots."""
    ticks = {e["type"]: e["data"].get("job_tick") for e in events}
    if ticks.get("job_started") is not None and ticks.get("job_ended") is not None:
        return ticks["job_ended"] - ticks["job_started"]
    if first and last:
        return last["tick"] - first["tick"]
    return None


def held(inventories, item):
    bare = item.removeprefix(M)
    return sum(inv.get(bare, 0) + inv.get(M + bare, 0) for inv in inventories)


def shares(inventories, item):
    return [held([inv], item) for inv in inventories]


def judge(want, snapshot, inventories):
    """DONE and every wanted count really held across ``inventories``."""
    counts = [f"{item} {held(inventories, item)}/{n}" for item, n in want.items()]
    enough = all(held(inventories, item) >= n for item, n in want.items())
    state = snapshot.get("state") or {}
    status = snapshot.get("status")
    detail = f"{status} stop={state.get('stop')} " + " ".join(counts)
    if state.get("missing"):
        detail += f" missing={state['missing']}"
    return status == "DONE" and enough, detail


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


def settle(bridge):
    """Wait out the kit's home move: a teleport, and the server refuses jobs and ops
    (body_not_ready) until the body has settled. The state turns a tick later.
    (``state`` is the lab's: ``running`` throughout.)"""
    bridge.ticks(2)
    bridge.wait(lambda s: s["body_state"] == "ready", timeout=10)


def lay(bridge, start, place):
    """Place ``place`` round ``start``; return the kit entries that undo it."""
    cells = [[start[i] + p["offset"][i] for i in range(3)] for p in place]
    lo = [min(c[i] for c in cells) for i in range(3)]
    hi = [max(c[i] for c in cells) for i in range(3)]
    before = {
        tuple(c[:3]): c[3] for c in jobs_client.region_dump(bridge, [lo, hi])["cells"]
    }
    kit(bridge, at=start, place=place)
    return [
        {"state": before[tuple(c)], "offset": p["offset"]}
        for c, p in zip(cells, place, strict=True)
    ]


def watch(bridges, job_id, folder, name, timeout):
    """Snapshots (first, last) of the job until it ends or ``timeout`` passes."""
    deadline = time.monotonic() + timeout
    first = None
    while True:
        for b in bridges:
            b.state()  # keeps the bodies' streams read; never /policy
        snap = jobs_client.job_snapshot(bridges[0], job_id)
        first = first or snap
        state = snap.get("state") or {}
        write_progress(
            folder,
            job="gather-job",
            stage=f"{name}: {state.get('phase')}",
            detail=f"have={state.get('have')} short={state.get('short')}",
        )
        if snap["status"] != "RUNNING":
            return first, snap
        if time.monotonic() >= deadline:
            try:
                jobs_client.cancel_job(bridges[0], job_id, "time_limit")
            except jobs_client.JobError:
                pass  # it ended between the snapshot and the cancel
            snap = jobs_client.job_snapshot(bridges[0], job_id)
            return first, {**snap, "timed_out": True}
        time.sleep(0.25)


def run_job(bot_bridges, name, job_id, body_ids, folder, timeout, chest=None, **kw):
    """Start one gather job and watch it; never leave it running."""
    bridge = bot_bridges[0]
    jobs_client.start_job(
        bridge, job_id, "gather", body_ids, **payload(name, chest, **kw)
    )
    try:
        first, last = watch(bot_bridges, job_id, folder, name, timeout)
    except BaseException:
        try:
            jobs_client.cancel_job(bridge, job_id, "driver_cancelled")
        except jobs_client.JobError:
            pass
        raise
    events = jobs_client.job_events(bridge, job_id)
    return last, events, ticks_taken(events, first, last)


def run_case(name, bridge, body, memory, folder, args, started):
    """One case: (pass, detail, evidence). ``started``: job_started recorded."""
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
            body.observe()
        if name == "full_inventory":
            undo = lay(bridge, start, dirt_shell())
        if name == "deliver_chest":
            undo = lay(bridge, start, [{"state": M + "chest", "offset": list(CHEST)}])
            chest = [start[i] + CHEST[i] for i in range(3)]
        if case.get("bodies", 1) == 2:
            first = Bot(1, bridge, body, memory, folder, name=bridge.body_name)
            policy = {"awareness": load_awareness(), "memory_policy": MemoryPolicy()}
            extras = spawn_extras(
                first,
                2,
                folder=folder,
                start=tuple(start),
                reserved=set(),
                is_standable=lambda c: standable(memory.cells, c),
                tools=[],
                give=lambda who, stacks: kit(bridge, player=who, inventory=stacks),
                join=lambda k, f, cell: join_session(k, f, cell, policy=policy),
            )
            kit(bridge, player=extras[0].name, inventory=[], food=20)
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
        last, events, ticks = run_job(
            bridges, name, job_id, body_ids, folder, timeout, chest, vision=vision
        )
        for x in extras:
            x.bridge.record("job_finished", {"job": f"gather-job:{name}"})
        if chest is not None:  # the chest itself, not the job's word for it
            # the box's own cell reports the chest; naming it in containers too
            # would list it twice
            peek = jobs_client.region_dump(bridge, [chest, chest])
            found = [c["contents"] for c in peek["containers"]][:1]
        else:
            found = [body.inventory(), *(x.body.inventory() for x in extras)]
        ok, detail = judge(case["want"], last, found)
        detail += f" ticks={ticks}"
        if vision is not None:
            detail += f" vision={vision} nearest_ore={evidence['nearest_ore']}"
        if extras:
            detail += f" shares={shares(found, 'oak_log')}"
        if name == "full_inventory":
            evidence["thrown"] = thrown(bridge.events[seen:])
            detail += " " + thrown_text(evidence["thrown"])
        evidence.update(snapshot=last, events=events, ticks=ticks, inventories=found)
        return ok, detail, evidence
    finally:
        try:
            if undo:
                kit(bridge, at=start, place=undo)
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
        memory = None
        try:
            body, memory = start_session(bridge, folder, args.start, world_memory=False)
            started: list[str] = []
            for i, name in enumerate(names):
                write_progress(
                    folder, job="gather-job", stage=name, done=i, total=len(names)
                )
                began = time.monotonic()
                try:
                    ok, detail, evidence = run_case(
                        name, bridge, body, memory, folder, args, started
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
                if memory is not None:
                    end_session(bridge, memory)
            finally:
                bridge.close()
    write_progress(folder, job="gather-job", stage="done", done=len(names))
    return finish(folder, rows, "check-gather-job")


if __name__ == "__main__":
    sys.exit(main())
