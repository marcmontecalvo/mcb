"""scripts/run-build.py: stage labs, its supply fixture and the pass rule."""

import hashlib
import runpy
from collections import Counter
from pathlib import Path

import pytest

from mclab import build_checkpoint as ck
from mclab.build_lab import passed

ROOT = Path(__file__).parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/house-large.build.json"
START, SEED = [-24, 64, 56], 31415926
KEY = "build:house-large@-24,64,56#31415926"


@pytest.fixture(scope="module")
def program():
    import sys

    sys.path.insert(0, str(ROOT / "scripts"))
    try:
        return runpy.run_path(str(ROOT / "scripts/run-build.py"))
    finally:
        sys.path.remove(str(ROOT / "scripts"))


def _sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def test_a_run_from_a_stage_finds_it_by_the_whole_builds_key(program, tmp_path):
    saved = {"version": 2, "stage": "site_ready", "build_sha256": _sha(HOUSE)}
    ck.save(ck.stage_path(KEY, "site_ready", tmp_path), saved)

    path, data = program["stage_start"](HOUSE, START, SEED, "site_ready", tmp_path)

    assert path == ck.stage_path(KEY, "site_ready", tmp_path)
    assert data["stage"] == "site_ready"


def test_a_stage_of_an_edited_build_file_is_refused(program, tmp_path):
    saved = {"version": 2, "stage": "site_ready", "build_sha256": "0" * 64}
    ck.save(ck.stage_path(KEY, "site_ready", tmp_path), saved)

    with pytest.raises(ValueError, match="another version"):
        program["stage_start"](HOUSE, START, SEED, "site_ready", tmp_path)


@pytest.mark.parametrize(
    "saved_furnaces, at_details",
    [
        (
            {
                "structure": [[-10, 65, 0], [-12, 65, 0]],
                "details": [[-10, 65, 0]],
            },
            [[-10, 65, 0], [-12, 65, 0]],
        ),
        ({}, []),  # a checkpoint from before furnaces were saved
    ],
)
def test_the_crews_furnaces_go_from_the_stage_to_each_phase_as_its_chests_do(
    program, tmp_path, monkeypatch, saved_furnaces, at_details
):
    import argparse

    from mclab import build_lab, jobs_client

    started = []
    monkeypatch.setattr(
        build_lab, "phases", lambda *_a, **_kw: ("structure", "details")
    )
    monkeypatch.setattr(build_lab, "job_id", lambda _b, phase: phase)
    monkeypatch.setattr(
        build_lab,
        "watch",
        lambda _b, job_id, *_a, **_kw: {"status": "DONE", "state": {"job": job_id}},
    )
    monkeypatch.setattr(build_lab, "passed", lambda *_a: True)
    monkeypatch.setattr(build_lab, "report", lambda *_a, **_kw: {})

    def checkpoint(_bridge, _bodies, _chests, _box, _metadata, state, *, stage):
        data = {"scaffolds": [], "crafting_table": None}
        if state["job"] in saved_furnaces:
            data["furnaces"] = saved_furnaces[state["job"]]
        return data

    monkeypatch.setattr(build_lab, "checkpoint", checkpoint)
    monkeypatch.setattr(ck, "site_box", lambda *_a, **_kw: [[0, 0, 0], [1, 1, 1]])

    def start_job(_bridge, _job_id, _kind, _bodies, *, phase, **payload):
        started.append((phase, payload["furnaces"]))

    monkeypatch.setattr(jobs_client, "start_job", start_job)
    (tmp_path / "provenance.json").write_text("{}", encoding="utf-8")
    args = argparse.Namespace(
        build=HOUSE,
        start=START,
        seed=SEED,
        rotation=0,
        margin=0,
        max_minutes=None,
        until=None,
        bots=2,
        resume=None,
        creative=False,
        animals=False,
    )
    resumed = {"scaffolds": [], "furnaces": [[-14, 65, 0]]}

    program["drive"](
        object(),
        [],
        ["a", "b"],
        tmp_path,
        None,
        args,
        [0, 64, 0],
        {},
        None,
        [],
        resumed,
    )

    assert started == [
        ("structure", [[-14, 65, 0]]),
        ("details", at_details),
    ]


def test_a_creative_run_is_one_job_of_the_creative_builder(
    program, tmp_path, monkeypatch
):
    import argparse

    from mclab import build_lab, jobs_client

    started = []
    state = {"stop": "done", "counts": dict(wrong=0, missing=0, unknown=0)}
    done = {"status": "DONE", "state": state}
    monkeypatch.setattr(build_lab, "job_id", lambda _b, phase: phase)
    monkeypatch.setattr(build_lab, "watch", lambda *_a, **_kw: done)
    monkeypatch.setattr(
        build_lab,
        "checkpoint",
        lambda *_a, **_kw: {"scaffolds": [], "crafting_table": None},
    )
    monkeypatch.setattr(ck, "site_box", lambda *_a, **_kw: [[0, 0, 0], [1, 1, 1]])
    monkeypatch.setattr(
        jobs_client,
        "start_job",
        lambda _b, job_id, kind, bodies, **_kw: started.append((job_id, kind, bodies)),
    )
    (tmp_path / "provenance.json").write_text("{}", encoding="utf-8")
    args = argparse.Namespace(
        build=HOUSE,
        start=START,
        seed=SEED,
        rotation=0,
        margin=0,
        max_minutes=None,
        until=None,
        bots=1,
        resume=None,
        creative=True,
        animals=False,
    )

    rows = program["drive"](
        object(), [], ["a"], tmp_path, None, args, [0, 64, 0], {}, None, [], None
    )

    assert started == [("creative", "creative_build", ["a"])]
    assert [(row["case"], row["pass"]) for row in rows] == [("creative job", True)]


def test_whole_build_needs_a_terminal_empty_live_diff():
    state = {"stop": "done", "counts": dict(wrong=0, missing=0, unknown=0)}
    assert passed("details", {"status": "DONE", "state": state})
    assert not passed("details", {"status": "RUNNING", "state": state})
    state["counts"]["missing"] = 1
    assert not passed("details", {"status": "DONE", "state": state})


def test_a_stage_lab_passes_at_its_own_milestone():
    state = {
        "milestones": {"site_ready": 9},
        "counts": dict(wrong=0, missing=40, unknown=0),
    }
    assert passed("site", {"status": "DONE", "state": state})
    assert not passed("structure", {"status": "DONE", "state": state})
    assert not passed("site", {"status": "FAILED", "state": state})


def test_stages_and_until_milestones_are_the_native_ones(program):
    import argparse

    assert program["stage_arg"]("site_ready") == "site_ready"
    assert program["until_arg"]("structure") == "structure"
    for bad, parse in (
        ("roof", "stage_arg"),
        ("band_2", "stage_arg"),
        ("site_ready", "until_arg"),
        ("band_0", "until_arg"),
    ):
        with pytest.raises(argparse.ArgumentTypeError):
            program[parse](bad)


def _resume_args(**fields):
    import argparse

    run = {"start": START, "seed": SEED, "rotation": 0, "origin": [-21, 64, 58]}
    run["build"] = "tests/fixtures/schematics/house-large.build.json"
    base = dict(
        empty=False,
        coal="item",
        until=None,
        resume=None,
        start_from=None,
        stage=False,
        bots=1,
    )
    return argparse.Namespace(**(base | fields)), {"run": run}


@pytest.mark.parametrize(
    "fields", [{"empty": True}, {"coal": "ore"}, {"until": "structure"}]
)
def test_empty_and_coal_ore_runs_are_accepted(program, fields):
    import argparse

    args, config = _resume_args(**fields)
    origin, data = program["read_resume"](args, config, argparse.ArgumentParser())
    assert origin == (-21, 64, 58) and data is None


class FakeBridge:
    def __init__(self):
        self.kits: list[dict] = []


def _kit_program(program, monkeypatch, planner=None):
    bridge = FakeBridge()
    monkeypatch.setitem(
        program["kit_stock"].__globals__,
        "kit",
        lambda b, **fields: b.kits.append(fields),
    )
    if planner is not None:
        monkeypatch.setitem(
            program["kit_stock"].__globals__,
            "jobs_client",
            type("J", (), {"gather_plan": staticmethod(planner)}),
        )
    return bridge


def test_an_empty_run_starts_with_nothing_but_the_builders_kit_chest(
    program, monkeypatch
):
    """--empty (M5): empty hands, the job gathers every material; one chest beside
    the start holds the scaffolding and the shulker boxes."""
    import argparse
    import json

    from mclab.knowledge import load_vanilla_pack

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(
        empty=True,
        supply=False,
        creative=False,
        animals=False,
        coal="item",
        scaffolding=None,
        disturb=None,
        start=START,
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    chests, tools = program["kit_stock"](bridge, args, build, load_vanilla_pack())

    (fields,) = bridge.kits
    assert fields["inventory"] == [] and tools == []
    assert "clear" not in fields  # a natural world comes fresh from its snapshot
    (chest,) = fields["place"]
    assert chest["contents"] == program["BIN_TOOLS"]
    assert chests == [[START[0] - 2, START[1], START[2]]]


def test_a_run_without_scaffolding_finds_dirt_to_climb_on(program, monkeypatch):
    """--scaffolding 0: none in hand and none in the chests, a stack of dirt instead."""
    import argparse
    import json

    from mclab.knowledge import load_vanilla_pack

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(
        empty=False,
        supply=False,
        creative=False,
        animals=False,
        scaffolding=0,
        start=START,
    )
    pillars = ROOT / "tests/fixtures/schematics/two-pillars.build.json"
    build = json.loads(pillars.read_text(encoding="utf-8"))
    program["kit_stock"](bridge, args, build, load_vanilla_pack())

    (fields,) = bridge.kits
    given = fields["inventory"] + [
        stack for chest in fields["place"] for stack in chest["contents"]
    ]
    items = {stack["item"]: stack["count"] for stack in given}
    assert "minecraft:scaffolding" not in items
    assert items["minecraft:dirt"] == 64


def test_a_creative_run_lays_no_chests(program, monkeypatch):
    """A creative body needs no stock, and a mansion's would not fit the chests."""
    import argparse
    import json

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(creative=True, start=START)
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    assert program["kit_stock"](bridge, args, build, None) == ([], [])
    assert bridge.kits == [{"inventory": []}]


SHUT_IN = ROOT / "tests/fixtures/schematics/shut-in.build.json"
FLAT_START = [0, -60, 0]


def _shut_in_template():
    import json

    from mclab import build_plan

    schematic = json.loads(SHUT_IN.read_text(encoding="utf-8"))
    return schematic, build_plan.Template.from_build(schematic, (-1, -60, -1), 0)


def test_the_flat_world_clear_covers_the_site_and_the_chests(program):
    """Nothing restores the flat lab world between runs (run 20261206T232908463432Z
    started inside the last run's room, over its dug-out site), so a run there
    clears a box round the start that holds the site and every chest cell."""
    from mclab import build_plan

    _, template = _shut_in_template()
    dx, dy, dz = program["arena_clear"](template, 0, FLAT_START)

    site = build_plan.site_area(template, 0)
    for x in (site.x0, site.x1):
        assert abs(x - FLAT_START[0]) <= dx
    for z in (site.z0, site.z1):
        assert abs(z - FLAT_START[2]) <= dz
    for ox, _, oz in program["OFFSETS"]:
        assert abs(ox) <= dx and abs(oz) <= dz
    assert FLAT_START[1] + dy > site.top_y  # a body on the roof is cleared too
    assert (dx, dz) == (9, 3)


def test_a_site_past_the_lab_kits_reach_is_refused(program):
    """The lab kit clears at most 24 out and 16 up: a bigger site belongs on a
    natural seed, whose snapshot is fresh, and the run says so."""
    _, template = _shut_in_template()
    with pytest.raises(ValueError, match="--seed"):
        program["arena_clear"](template, 0, [-30, -60, 0])


@pytest.mark.parametrize("mode", ["empty", "supply", "bill"])
def test_a_flat_world_run_clears_before_it_lays_the_chests(program, monkeypatch, mode):
    import argparse

    from mclab.knowledge import load_vanilla_pack

    def planner(bridge, want, inventory):
        return {"tasks": [], "missing": []}

    bridge = _kit_program(program, monkeypatch, planner)
    args = argparse.Namespace(
        empty=mode == "empty",
        supply=mode == "supply",
        creative=False,
        animals=False,
        coal="item",
        scaffolding=None,
        disturb=None,
        start=FLAT_START,
    )
    schematic, _ = _shut_in_template()
    kit_stock = program["kit_stock"]
    kit_stock(bridge, args, schematic, load_vanilla_pack(), clear=[9, 4, 3])

    (fields,) = bridge.kits
    assert fields["clear"] == [9, 4, 3]  # the lab kit clears, then places
    assert fields["place"]
    # round the start, not the body: run 20261206T233445307787Z spawned over the
    # last run's dug-out column, fell to bedrock and cleared from there
    assert fields["at"] == FLAT_START and fields["home"] is True


def test_a_natural_world_run_with_the_bill_is_not_flattened(program, monkeypatch):
    import argparse
    import json

    from mclab.knowledge import load_vanilla_pack

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(
        empty=False,
        supply=False,
        creative=False,
        animals=False,
        coal="item",
        scaffolding=None,
        disturb=None,
        start=START,
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    program["kit_stock"](bridge, args, build, load_vanilla_pack())

    (fields,) = bridge.kits
    assert "clear" not in fields


def test_a_supply_run_stocks_what_the_mods_planner_still_wants(program, monkeypatch):
    """--supply sizes the chests with the mod's gather planner, so every coal form
    (ore included) is stocked with what crafting the lanterns takes."""
    import argparse
    import json

    from mclab.knowledge import load_vanilla_pack

    asked = []

    def planner(bridge, want, inventory):
        asked.append(dict(inventory))
        short = inventory.get("minecraft:iron_ingot", 0) < 3
        task = {"type": "Gather", "item": "minecraft:iron_ingot", "item_count": 3}
        return {"tasks": [task] if short else [], "missing": []}

    bridge = _kit_program(program, monkeypatch, planner)
    args = argparse.Namespace(
        empty=False,
        supply=True,
        creative=False,
        animals=False,
        coal="ore",
        scaffolding=None,
        disturb=None,
        start=START,
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    chests, tools = program["kit_stock"](bridge, args, build, load_vanilla_pack())

    assert asked[0]["minecraft:coal_ore"] == 32
    (fields,) = bridge.kits
    stocked = Counter()
    for chest in fields["place"]:
        for row in chest["contents"]:
            stocked[row["item"]] += row["count"]
    assert stocked["minecraft:coal_ore"] == 32
    assert stocked["minecraft:iron_ingot"] >= 3
    assert "minecraft:lantern" not in stocked
    assert len(chests) == len(fields["place"])
    assert any(t["item"] == "minecraft:iron_pickaxe" for t in tools)


def test_the_supply_bins_hold_the_stock_in_stack_chunks(program):
    import json

    from mclab.knowledge import load_vanilla_pack
    from mclab.schematic import materials_of

    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    knowledge = load_vanilla_pack()
    stock = materials_of(build, knowledge)
    bins = program["supply_bins"](stock, knowledge, reserved=4)
    assert len(bins[0]) <= 23 and all(len(b) <= 27 for b in bins)
    total: dict = {}
    for row in (row for b in bins for row in b):
        total[row["item"]] = total.get(row["item"], 0) + row["count"]
    assert total == stock
    with pytest.raises(ValueError, match="more than"):
        program["supply_bins"]({"minecraft:stone": 64 * 27 * 20}, knowledge)


def _run_timing_harness(
    program,
    monkeypatch,
    tmp_path,
    *,
    inspect=False,
    crash_session=False,
    show_markers=False,
    sessions=None,
):
    import argparse
    import json
    from contextlib import contextmanager
    from types import SimpleNamespace

    from mclab import build_lab, jobs_client

    run_dir = tmp_path / "run"
    stage_dir = tmp_path / "stages"

    class FakeClock:
        def __init__(self):
            self.now = 100.0

        def advance(self, delta: float):
            self.now += delta

        def monotonic(self) -> float:
            return self.now

    clock = FakeClock()

    @contextmanager
    def fake_exclusive():
        yield

    @contextmanager
    def fake_companion_world(_seed):
        clock.advance(20.0)
        try:
            yield
        finally:
            clock.advance(17.5)

    def fake_record_run(folder, *_a, **_kw):
        (folder / "provenance.json").write_text(
            '{"git": {"commit": "deadbeef"}}', encoding="utf-8"
        )

    def fake_watch(_bridge, _job_id, _progress, **_kw):
        clock.advance(12.5)
        return {
            "status": "DONE",
            "state": {
                "stop": "until_site",
                "elapsed_ticks": 100,
                "done": 0,
                "total": 9,
                "milestones": {"site_ready": 100},
                "counts": {"wrong": 0, "missing": 9, "unknown": 0},
                "bodies": {"b0": {"placed": 0, "broken": 2, "failed": {}}},
                "long_stops": [],
            },
        }

    g = program["run"].__globals__
    monkeypatch.setitem(
        g, "time", SimpleNamespace(monotonic=clock.monotonic, sleep=lambda _: None)
    )
    monkeypatch.setitem(g, "STAGE_LIBRARY", stage_dir)
    monkeypatch.setitem(g, "results_folder", lambda: run_dir)
    monkeypatch.setitem(g, "record_run", fake_record_run)
    monkeypatch.setitem(g, "invocation", lambda: [])
    monkeypatch.setitem(g, "policies", lambda _cfg: {"awareness": None})
    monkeypatch.setitem(
        g, "Progress", lambda *_a, **_kw: SimpleNamespace(write=lambda **_kw2: None)
    )
    monkeypatch.setitem(g, "load_vanilla_pack", lambda: SimpleNamespace(items={}))
    monkeypatch.setitem(g, "exclusive_arena", fake_exclusive)
    monkeypatch.setitem(g, "companion_world", fake_companion_world)
    monkeypatch.setitem(
        g,
        "open_bridge",
        lambda _f: SimpleNamespace(
            episode_id="ep",
            body_id="b0",
            record=lambda *_a, **_kw: None,
            close=lambda: None,
            state=lambda: {},
        ),
    )
    if crash_session:
        monkeypatch.setitem(
            g,
            "start_session",
            lambda *_a, **_kw: (_ for _ in ()).throw(RuntimeError("boot failed")),
        )
    else:

        def start_session(*a, **kw):
            if sessions is not None:
                sessions.append((a, kw))
            return SimpleNamespace(position=lambda: (0, -60, 0), inventory=dict)

        monkeypatch.setitem(g, "start_session", start_session)
    monkeypatch.setitem(g, "kit_stock", lambda *_a, **_kw: ([[-2, -60, 0]], []))
    monkeypatch.setitem(g, "end_session", lambda *_a, **_kw: None)
    monkeypatch.setitem(g, "hold", lambda *_a, **_kw: clock.advance(300.0))
    monkeypatch.setitem(
        g,
        "finish",
        lambda _f, rows, _n: 0 if all(r["pass"] for r in rows) else 1,
    )
    monkeypatch.setattr(build_lab, "phases", lambda *_a, **_kw: ("site",))
    monkeypatch.setattr(build_lab, "watch", fake_watch)
    monkeypatch.setattr(
        build_lab,
        "checkpoint",
        lambda *_a, **_kw: {"scaffolds": [], "crafting_table": None, "furnaces": []},
    )
    monkeypatch.setattr(build_lab, "release", lambda *_a, **_kw: [])
    monkeypatch.setattr(jobs_client, "start_job", lambda *_a, **_kw: None)

    args = argparse.Namespace(
        start=[0, -60, 0],
        seed=123,
        build=SHUT_IN,
        dx=-1,
        dz=-1,
        rotation=0,
        margin=0,
        resume=None,
        start_from=None,
        until="site",
        stage=False,
        inspect=inspect,
        show_markers=show_markers,
        creative=False,
        animals=False,
        bots=1,
        max_minutes=None,
        supply=False,
        coal="item",
        empty=False,
        scaffolding=None,
        disturb=None,
        preview=False,
        preview_offset=None,
    )
    config = {
        "run": {
            "test": "build",
            "start": [0, -60, 0],
            "seed": 123,
            "rotation": 0,
            "origin": [-1, -60, -1],
            "build": "tests/fixtures/schematics/shut-in.build.json",
        }
    }
    rc = program["run"](args, config, argparse.ArgumentParser())
    build_path = run_dir / "build.json"
    data = (
        json.loads(build_path.read_text(encoding="utf-8"))
        if build_path.exists()
        else None
    )
    return rc, data


def test_run_records_setup_and_teardown_arena_timings_in_build_json(
    program, monkeypatch, tmp_path
):
    rc, build_json = _run_timing_harness(program, monkeypatch, tmp_path)
    assert rc == 0
    assert build_json["job_duration_s"] == 12.5
    assert list(build_json["phases_s"].items()) == [
        ("setup_arena", 20.0),
        ("clearing_and_site_prep", 12.5),
        ("teardown_arena", 17.5),
    ]


def test_inspect_hold_time_is_excluded_from_teardown_arena(
    program, monkeypatch, tmp_path
):
    rc, build_json = _run_timing_harness(program, monkeypatch, tmp_path, inspect=True)
    assert rc == 0
    assert build_json["phases_s"]["teardown_arena"] == 17.5


@pytest.mark.parametrize("on", [True, False])
def test_the_run_folders_markers_switch_follows_show_markers(
    program, monkeypatch, tmp_path, on
):
    sessions = []
    rc, _ = _run_timing_harness(
        program, monkeypatch, tmp_path, show_markers=on, sessions=sessions
    )
    assert rc == 0
    ((_, kwargs),) = sessions
    assert kwargs["markers"]() is on  # the session follows <run folder>/MARKERS
    assert (tmp_path / "run" / "MARKERS").exists() is on


def test_teardown_skips_build_json_when_crash_happens_before_any_phase(
    program, monkeypatch, tmp_path
):
    rc, build_json = _run_timing_harness(
        program, monkeypatch, tmp_path, crash_session=True
    )
    assert rc == 1
    assert build_json is None


def test_a_start_inside_the_ground_is_refused(program):
    """Minecraft 26.4 raised the ground at the reference start by a block: the chests
    stood round the body, the job looked for them a block below."""
    program["stands_at_start"]([-157.5, 76.0, 172.5], [-158, 76, 172])
    with pytest.raises(RuntimeError, match="not on the ground"):
        program["stands_at_start"]([-23.5, 65.0, 56.5], [-24, 64, 56])
