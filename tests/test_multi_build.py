"""The multi-bot build harness (mclab.multi_build): pure helpers and the thread
orchestration, with fake bodies. Nothing here touches a server."""

import threading
import time
from pathlib import Path
from types import SimpleNamespace

import pytest

from mclab import build_plan as bp
from mclab import multi_build as mb
from mclab.build_runner import BuildReport
from mclab.companion_jobs import JobReport

AIR = "minecraft:air"
STONE = "minecraft:stone"


# --- argument validation and the build key ---


def test_one_bot_is_always_valid_and_needs_nothing_else():
    assert mb.check_args(1, None, stage=False, preview=False, inspect=False) is None


@pytest.mark.parametrize("bots", [0, -1, mb.MAX_BOTS + 1])
def test_the_bot_count_is_between_one_and_the_server_cap(bots):
    assert "--bots" in mb.check_args(
        bots, None, stage=False, preview=False, inspect=False
    )


def test_the_server_cap_itself_is_allowed():
    assert (
        mb.check_args(mb.MAX_BOTS, None, stage=False, preview=False, inspect=False)
        is None
    )


@pytest.mark.parametrize("minutes", [0, -3, 0.0])
def test_max_minutes_must_be_positive(minutes):
    assert "--max-minutes" in mb.check_args(
        3, minutes, stage=False, preview=False, inspect=False
    )


def test_max_minutes_needs_more_than_one_bot():
    # a single-bot run behaves exactly as it always has: no time limit
    assert "--bots" in mb.check_args(1, 5, stage=False, preview=False, inspect=False)


@pytest.mark.parametrize("flag", ["stage", "preview", "inspect"])
def test_holds_and_references_do_not_mix_with_a_fleet(flag):
    flags = {"stage": False, "preview": False, "inspect": False, flag: True}
    assert flag in mb.check_args(2, None, **flags)


def test_a_fleet_with_a_time_limit_is_valid():
    assert mb.check_args(3, 12, stage=False, preview=False, inspect=False) is None


def test_the_build_key_suffix_only_marks_a_fleet():
    assert mb.key_suffix(1) == ""
    assert mb.key_suffix(None) == ""
    assert mb.key_suffix(3) == "+bots=3"


# --- the tools an extra bot is given ---


def test_extra_bots_get_the_tools_and_none_of_the_materials():
    inventory = {
        "minecraft:iron_pickaxe": 1,
        "minecraft:iron_shovel": 3,
        "minecraft:iron_hoe": 1,
        "minecraft:iron_axe": 1,
        "minecraft:shears": 1,
        "minecraft:scaffolding": 40,
        "minecraft:lantern": 24,
        "minecraft:cooked_beef": 16,
        "minecraft:shulker_box": 2,
    }
    stacks = mb.tool_stacks(inventory)
    assert {s["item"]: s["count"] for s in stacks} == {
        "minecraft:iron_axe": 1,
        "minecraft:iron_hoe": 1,
        "minecraft:iron_pickaxe": 1,
        "minecraft:iron_shovel": 3,
        "minecraft:shears": 1,
    }


def test_no_tools_means_no_stacks():
    assert mb.tool_stacks({"minecraft:dirt": 64}) == []


# --- where the extra bots stand ---


def flat(feet):
    """A flat world: standable anywhere at y == 64."""
    return feet[1] == 64


START = (-24, 64, 56)


def test_extra_bots_stand_beside_the_start_not_on_it():
    cells = mb.spawn_cells(START, 2, flat)
    assert len(cells) == 2
    assert START not in cells
    for c in cells:
        assert max(abs(c[0] - START[0]), abs(c[2] - START[2])) <= mb.SPAWN_RADIUS


def test_extra_bots_do_not_stand_on_each_other_or_on_the_start():
    cells = mb.spawn_cells(START, 6, flat)
    everyone = [START, *cells]
    for i, a in enumerate(everyone):
        for b in everyone[i + 1 :]:
            assert max(abs(a[0] - b[0]), abs(a[2] - b[2])) >= mb.SPAWN_GAP


def test_the_nearest_ring_is_used_first():
    (cell,) = mb.spawn_cells(START, 1, flat)
    assert max(abs(cell[0] - START[0]), abs(cell[2] - START[2])) == mb.SPAWN_GAP


def test_reserved_columns_are_never_chosen():
    chests = {(START[0] + 2, START[2]), (START[0], START[2] + 2)}
    cells = mb.spawn_cells(START, 8, flat, reserved=chests)
    assert all((c[0], c[2]) not in chests for c in cells)


def test_a_cell_one_step_up_or_down_is_found():
    # the ground is a block higher east of the start
    def ground(feet):
        return feet[1] == (65 if feet[0] > START[0] else 64)

    cells = mb.spawn_cells(START, 5, ground)
    assert {c[1] for c in cells} <= {64, 65}
    assert any(c[1] == 65 for c in cells)


def test_too_little_standable_ground_is_an_error():
    with pytest.raises(RuntimeError, match="standable"):
        mb.spawn_cells(START, 2, lambda feet: False)


def test_the_template_footprint_is_reserved_with_its_margin():
    template = bp.Template(
        {(0, 64, 0): STONE, (3, 64, 3): STONE}, (4, 1, 4), (0, 64, 0)
    )
    reserved = mb.footprint_columns(template, margin=1)
    assert (-1, -1) in reserved and (4, 4) in reserved and (2, 2) in reserved
    assert (5, 5) not in reserved


# --- failure counting ---


FAILS = [
    ((1, 64, 1), "occupied", (0, 64, 0), {}),
    ((1, 64, 2), "occupied", (0, 64, 0), {}),
    ((1, 64, 3), "nothing_to_break", (0, 64, 0), {}),
    ((1, 64, 4), "no_stance", (0, 64, 0), {}),
    ((1, 64, 5), "out_of_reach", (0, 64, 0), {}),
]


def test_failures_are_counted_by_reason_most_common_first():
    counts = mb.failure_counts(FAILS)
    assert counts == {
        "occupied": 2,
        "nothing_to_break": 1,
        "no_stance": 1,
        "out_of_reach": 1,
    }
    assert next(iter(counts)) == "occupied"


def test_wasted_is_what_someone_else_had_already_done():
    assert mb.wasted(mb.failure_counts(FAILS)) == 3
    assert mb.wasted({}) == 0


# --- a bot's metrics ---


def report(**fields):
    base = BuildReport(
        placed=[(0, 64, 0)] * 4,
        broken=[(1, 64, 1)] * 2,
        steps=9,
        stop="done",
        failures=list(FAILS),
        stalls=[{"op": "walk_to"}],
        long_stops=[
            {"kind": "stall", "duration_s": 6.0},
            {"kind": "slow_op", "duration_s": 5.5},
        ],
    )
    for k, v in fields.items():
        setattr(base, k, v)
    return base


def bot(k=1, *, job=None, latest=None, error=None, cancelled=False, ops=()):
    b = mb.Bot(
        k=k,
        bridge=None,
        body=SimpleNamespace(log=list(ops)),
        memory=None,
        folder=Path("."),
    )
    b.job, b.report, b.error, b.cancelled = job, latest, error, cancelled
    b.started, b.ended = 100.0, 142.5
    return b


def finished_job(job_stop="built", **fields):
    job = JobReport(stop=job_stop, ticks={"gather": 10, "build": 90})
    job.build = report(**fields)
    job.refills = [SimpleNamespace(stop="done")]
    return job


def test_a_finished_bot_reports_what_it_did():
    m = mb.bot_metrics(bot(2, job=finished_job()))
    assert m["bot"] == 2
    assert m["stop"] == "done"
    assert m["job_stop"] == "built"
    assert m["stall_reason"] == ""
    assert m["ticks"] == {"gather": 10, "build": 90}
    assert m["wall_s"] == 42.5
    assert (m["placed"], m["broken"], m["steps"]) == (4, 2, 9)
    assert m["failures"]["occupied"] == 2
    assert m["wasted"] == 3
    assert (m["stalls"], m["long_stops"], m["slow_ops"]) == (1, 2, 1)
    assert m["refills"] == 1
    assert m["error"] is None and m["cancelled"] is False


def test_a_stalled_bot_says_why():
    job = finished_job("not_built", stop="stalled", stall_reason="trapped at (1,2,3)")
    m = mb.bot_metrics(bot(job=job))
    assert m["stop"] == "stalled"
    assert m["stall_reason"] == "trapped at (1,2,3)"


def test_container_ops_count_as_chest_trips():
    ops = [
        {"op": "container", "ok": True},
        {"op": "container", "ok": False},
        {"op": "place_block", "ok": True},
    ]
    assert mb.bot_metrics(bot(job=finished_job(), ops=ops))["container_ops"] == 2


def test_a_crashed_bot_keeps_what_it_did_before_it_died():
    m = mb.bot_metrics(bot(latest=report(stop=""), error="RuntimeError: boom"))
    assert m["stop"] == "crashed"
    assert m["error"] == "RuntimeError: boom"
    assert (m["placed"], m["broken"]) == (4, 2)
    assert m["job_stop"] is None


def test_a_crash_before_any_progress_has_zero_counts():
    m = mb.bot_metrics(bot(error="boom"))
    assert (m["placed"], m["broken"], m["steps"], m["wasted"]) == (0, 0, 0, 0)
    assert m["failures"] == {} and m["ticks"] == {}


def test_a_cancelled_bot_is_marked_cancelled():
    m = mb.bot_metrics(bot(latest=report(stop=""), cancelled=True))
    assert m["stop"] == "cancelled" and m["cancelled"] is True


def test_a_gather_failure_has_a_job_stop_and_no_build_report():
    job = JobReport(stop="gather_failed")
    m = mb.bot_metrics(bot(job=job))
    assert m["stop"] == "gather_failed"
    assert m["placed"] == 0


def test_a_bot_that_never_started_has_no_wall_time():
    b = bot()
    b.started = b.ended = None
    assert mb.bot_metrics(b)["wall_s"] == 0.0


# --- rows ---


@pytest.mark.parametrize(
    "stop,ok",
    [
        ("done", True),
        ("until_structure", True),
        ("blocked", True),
        ("need_materials", True),
        ("stalled", False),
        ("crashed", False),
        ("died", False),
        ("cancelled", False),
        ("gather_failed", False),
    ],
)
def test_a_bot_job_passes_unless_it_stalled_or_crashed(stop, ok):
    row = mb.bot_row({"bot": 2, "stop": stop, "stall_reason": "x", "placed": 3})
    assert row["case"] == "bot 2 job"
    assert row["pass"] is ok
    assert stop in row["detail"]


def test_the_world_row_passes_when_the_world_reached_the_target():
    rows = mb.world_rows(
        reached=True,
        until=None,
        diff={"breaks": 0, "places": 0, "unknown": 0, "uses": 0},
        time_limit=None,
    )
    assert [r["case"] for r in rows] == [
        "world reached target",
        "no unknown cells",
    ]
    assert all(r["pass"] for r in rows)
    assert "empty" in rows[0]["detail"]


def test_the_world_row_fails_and_says_what_is_left():
    rows = mb.world_rows(
        reached=False,
        until=None,
        diff={"breaks": 2, "places": 7, "unknown": 1, "uses": 0},
        time_limit=None,
    )
    assert rows[0]["pass"] is False and "places=7" in rows[0]["detail"]
    assert rows[1]["pass"] is False


def test_a_milestone_run_names_its_milestone():
    rows = mb.world_rows(
        reached=True,
        until="structure",
        diff={"breaks": 0, "places": 40, "unknown": 0, "uses": 0},
        time_limit=None,
    )
    assert "structure" in rows[0]["detail"]


def test_the_time_limit_is_a_failing_row_with_its_reason():
    rows = mb.world_rows(
        reached=True,
        until=None,
        diff={"breaks": 0, "places": 0, "unknown": 0, "uses": 0},
        time_limit=12,
    )
    limit = rows[-1]
    assert limit["case"] == "time limit" and limit["pass"] is False
    assert "time_limit" in limit["detail"] and "12" in limit["detail"]


# --- the world judged against the target ---


def house():
    return bp.Template(
        {
            (0, 64, 0): STONE,
            (1, 64, 0): STONE,
            (0, 65, 0): "minecraft:lantern",  # a detail, not structure
        },
        (2, 2, 1),
        (0, 64, 0),
    )


def world_of(cells):
    return lambda x, y, z: cells.get((x, y, z), AIR)


def test_the_structure_milestone_ignores_details():
    t = house()
    world = world_of({(0, 64, 0): STONE, (1, 64, 0): STONE})
    assert mb.world_reached("structure", t, world) is True


def test_the_structure_milestone_is_not_reached_with_a_block_missing():
    t = house()
    assert mb.world_reached("structure", t, world_of({(0, 64, 0): STONE})) is False


def test_without_a_milestone_the_whole_template_must_stand():
    t = house()
    world = world_of({(0, 64, 0): STONE, (1, 64, 0): STONE})
    assert mb.world_reached(None, t, world) is False
    world = world_of(
        {(0, 64, 0): STONE, (1, 64, 0): STONE, (0, 65, 0): "minecraft:lantern"}
    )
    assert mb.world_reached(None, t, world) is True


def test_the_site_milestone_cannot_be_read_from_the_blocks():
    # site_ready has no block signature: the caller falls back to the bots' stops
    assert mb.world_reached("site", house(), world_of({})) is None


def test_a_band_milestone_needs_its_bands_in():
    t = house()
    full = {(0, 64, 0): STONE, (1, 64, 0): STONE}
    assert mb.world_reached("band_0", t, world_of(full)) is True
    assert mb.world_reached("band_0", t, world_of({})) is False


# --- the summary ---


def metrics(k, stop, placed, broken, wasted_n=0, **extra):
    return {
        "bot": k,
        "stop": stop,
        "placed": placed,
        "broken": broken,
        "wasted": wasted_n,
        "stalls": extra.pop("stalls", 0),
        "failures": {"occupied": wasted_n},
        **extra,
    }


def test_the_summary_adds_the_fleet_up():
    ms = [
        metrics(1, "done", 30, 2, 1),
        metrics(2, "stalled", 10, 0, 4, stalls=3),
        metrics(3, "done", 5, 1, 0),
    ]
    s = mb.multi_summary(
        ms,
        wall_s=321.456,
        diff={"breaks": 0, "places": 3, "unknown": 0, "uses": 0},
        reached=False,
        time_limit=None,
    )
    assert s["bots"] == 3
    assert s["wall_s"] == 321.5
    assert s["placed"] == 45 and s["broken"] == 3
    assert s["wasted"] == 5
    assert s["stopped"] == {"done": 2, "stalled": 1}
    assert s["stalls"] == 3
    assert s["failures"] == {"occupied": 5}
    assert s["world"] == {
        "reached": False,
        "breaks": 0,
        "places": 3,
        "unknown": 0,
        "uses": 0,
    }
    assert s["time_limit"] is False


def test_the_summary_records_a_time_limit():
    s = mb.multi_summary(
        [metrics(1, "cancelled", 1, 0)],
        wall_s=720,
        diff={},
        reached=False,
        time_limit=12,
    )
    assert s["time_limit"] is True and s["max_minutes"] == 12


def test_progress_detail_lists_each_bots_placed_count():
    a, b = bot(1, latest=report()), bot(2)
    assert mb.done_counts([a, b]) == "bots placed 4/0"


# --- running every job at once ---


class FakeBridge:
    def __init__(self):
        self.cancel_check = None
        self.polls = 0

    def state(self, **_):
        self.polls += 1
        if self.cancel_check is not None:
            self.cancel_check()
        return {}


def fake_bots(n):
    out = []
    for k in range(1, n + 1):
        b = mb.Bot(
            k=k,
            bridge=FakeBridge(),
            body=SimpleNamespace(log=[]),
            memory=None,
            folder=Path("."),
        )
        out.append(b)
    return out


def test_every_job_runs_in_its_own_thread_at_the_same_time():
    bots = fake_bots(3)
    barrier = threading.Barrier(3, timeout=5)  # only passes if all three run at once
    threads = {}

    def work(b):
        threads[b.k] = threading.get_ident()
        barrier.wait()
        return finished_job()

    timed_out = mb.run_jobs(bots, work, poll=0.01)

    assert timed_out is False
    assert len(set(threads.values())) == 3
    assert all(b.job is not None and b.error is None for b in bots)
    assert all(b.started is not None and b.ended >= b.started for b in bots)


def test_one_bots_exception_does_not_kill_the_others():
    bots = fake_bots(3)

    def work(b):
        if b.k == 2:
            raise ValueError("planner exploded")
        time.sleep(0.05)
        return finished_job()

    mb.run_jobs(bots, work, poll=0.01)

    assert bots[1].job is None
    assert "ValueError: planner exploded" in bots[1].error
    assert "Traceback" in bots[1].traceback
    assert bots[0].error is None and bots[0].job is not None
    assert bots[2].error is None and bots[2].job is not None


def test_a_time_limit_cancels_every_running_job():
    bots = fake_bots(3)
    now = [0.0]

    def clock():
        return now[0]

    def work(b):
        while True:  # a bot standing in its poll loop: cancel_check ends it
            b.bridge.state()
            now[0] += 1.0
            time.sleep(0.001)

    timed_out = mb.run_jobs(bots, work, max_seconds=30, clock=clock, poll=0.001)

    assert timed_out is True
    assert all(b.cancelled for b in bots)
    assert all(b.error is None for b in bots)  # a cancel is not a crash
    assert all(b.bridge.cancel_check is None for b in bots)  # cleared afterwards


def test_a_job_that_ends_in_time_is_not_cancelled():
    bots = fake_bots(2)
    timed_out = mb.run_jobs(bots, lambda b: finished_job(), max_seconds=60, poll=0.01)
    assert timed_out is False
    assert not any(b.cancelled for b in bots)


def test_the_cancel_hook_does_not_outlive_the_run():
    bots = fake_bots(1)
    seen = []

    def work(b):
        seen.append(b.bridge.cancel_check)
        return finished_job()

    mb.run_jobs(bots, work, poll=0.01)
    assert callable(seen[0]) and bots[0].bridge.cancel_check is None


def test_a_job_that_will_not_stop_is_abandoned_after_the_grace():
    bots = fake_bots(1)
    release = threading.Event()

    def work(b):
        release.wait(5)  # never polls the bridge: cancel cannot reach it
        return finished_job()

    now = [0.0]

    def clock():
        now[0] += 1.0
        return now[0]

    timed_out = mb.run_jobs(bots, work, max_seconds=3, grace=2, clock=clock, poll=0.001)
    release.set()
    assert timed_out is True
    assert bots[0].error == "did not stop within 2s of the time limit"


def test_the_tick_hook_runs_while_jobs_work_and_keeps_finished_bots_alive():
    bots = fake_bots(2)
    ticks = []
    proceed = threading.Event()

    def work(b):
        if b.k == 2:
            proceed.wait(5)
        return finished_job()

    def on_tick(running):
        ticks.append([b.k for b in running])
        if len(ticks) >= 3:
            proceed.set()

    mb.run_jobs(bots, work, poll=0.01, on_tick=on_tick)
    assert ticks and all(2 in t for t in ticks[:2])
    # bot 1 finished first: its bridge was polled to keep its body alive
    assert bots[0].bridge.polls > 0


def test_progress_reports_are_kept_per_bot():
    b = bot(3)
    r = report()
    b.note(r, False)
    assert b.report is r
    seen = []
    b.relay = lambda rep, final: seen.append((rep, final))
    b.note(r, True)
    assert seen == [(r, True)]


def test_extra_bots_leave_their_ops_and_crash_beside_their_events(tmp_path):
    one, two = bot(1), bot(2, ops=[{"op": "place_block", "ok": True}])
    one.folder, two.folder = tmp_path, tmp_path / "bot-2"
    two.traceback = "Traceback: boom"

    mb.write_bot_files([one, two])

    assert not (tmp_path / "ops.json").exists()  # bot 1's ops are in build.json
    assert "place_block" in (tmp_path / "bot-2" / "ops.json").read_text()
    assert (tmp_path / "bot-2" / "error.txt").read_text() == "Traceback: boom"


def test_the_world_is_observed_by_bot_one_when_it_can():
    bots = fake_bots(2)
    settled = []
    for b in bots:
        b.body = SimpleNamespace(log=[], observe=lambda: None)
    seen, errors = mb.observe_world(bots, lambda b: settled.append(b.k))
    assert seen is bots[0] and errors == {} and settled == [1]


def test_the_next_bot_observes_when_bot_ones_map_ended_in_a_gap():
    bots = fake_bots(3)

    def gap():
        raise RuntimeError("Map observation gap; start a new generation and rescan")

    bots[0].body = SimpleNamespace(log=[], observe=gap)
    bots[1].body = SimpleNamespace(log=[], observe=lambda: None)
    seen, errors = mb.observe_world(bots, lambda b: None)
    assert seen is bots[1]
    assert list(errors) == [1] and "Map observation gap" in errors[1]


def test_nobody_observing_is_reported_not_raised():
    bots = fake_bots(2)

    def gap():
        raise RuntimeError("gap")

    for b in bots:
        b.body = SimpleNamespace(log=[], observe=gap)
    seen, errors = mb.observe_world(bots, lambda b: None)
    assert seen is None and set(errors) == {1, 2}


def test_a_fleet_waits_longer_for_map_admission_and_puts_it_back():
    from mclab import observation_worker

    before = observation_worker.SUBMIT_WAIT
    with mb.patient_admission(42.0):
        assert observation_worker.SUBMIT_WAIT == 42.0
    assert observation_worker.SUBMIT_WAIT == before
    with pytest.raises(ValueError), mb.patient_admission():
        assert observation_worker.SUBMIT_WAIT == mb.FLEET_SUBMIT_WAIT
        raise ValueError
    assert observation_worker.SUBMIT_WAIT == before


def test_all_stacks_copies_materials_as_well_as_tools():
    stacks = mb.all_stacks({"minecraft:lantern": 6, "minecraft:iron_axe": 1})
    assert stacks == [
        {"item": "minecraft:iron_axe", "count": 1},
        {"item": "minecraft:lantern", "count": 6},
    ]


def test_supply_reports_why_the_materials_phase_failed():
    class Gather:
        stop = "failed"
        failures = [("PlaceStation:crafting_table", "no_free_spot")]

    class Job:
        gather = Gather()
        shortfall = {"minecraft:oak_log": 12}

    class Bot:
        job = Job()

    assert mb._supply(Bot()) == {
        "gather_stop": "failed",
        "gather_failures": [["PlaceStation:crafting_table", "no_free_spot"]],
        "shortfall": {"minecraft:oak_log": 12},
    }


def test_supply_of_a_bot_whose_job_never_returned_is_empty():
    class Bot:
        job = None

    assert mb._supply(Bot()) == {
        "gather_stop": None,
        "gather_failures": [],
        "shortfall": {},
    }
