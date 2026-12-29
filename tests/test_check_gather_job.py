"""Offline tests for scripts/check-gather-job.py: the case table, kits and verdicts."""

from __future__ import annotations

import importlib.util
import sys

import pytest

from mclab.paths import ROOT


def _load(name: str):
    scripts_dir = str(ROOT / "scripts")
    if scripts_dir not in sys.path:
        sys.path.insert(0, scripts_dir)
    spec = importlib.util.spec_from_file_location(
        name.replace("-", "_").removesuffix(".py"), ROOT / "scripts" / name
    )
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


gj = _load("check-gather-job.py")
rb = _load("run-battery.py")

NAMES = (
    "stone_pickaxe",
    "iron_pickaxe",
    "raw_iron",
    "raw_iron_blind",
    "raw_iron_two",
    "raw_iron_three",
    "oak_log_two",
    "deliver_chest",
    "ripe_field",
    "worn_pickaxe",
    "vein_two",
    "vein_three",
    "flat_dirt",
    "ore_on_the_way",
    "diamond_deep",
    "redstone_deep",
    "full_inventory",
    "drop_op",
)


def event(type_, tick, **data):
    return {"type": type_, "data": {"job_id": "g", "job_tick": tick, **data}}


# -- options and case table ----------------------------------------------------


def test_defaults_are_the_battery_iron_entry_and_every_case():
    args = gj.options([])
    assert args.start == [68, 71, -64]
    assert args.seed == 42424242
    assert args.timeout is None
    assert gj.chosen(args.only) == list(NAMES)


def test_only_runs_the_named_cases_in_table_order():
    args = gj.options(["--only", "drop_op", "raw_iron", "--timeout", "30"])
    assert gj.chosen(args.only) == ["raw_iron", "drop_op"]
    assert args.timeout == 30.0


def test_an_unknown_case_is_refused():
    with pytest.raises(SystemExit):
        gj.options(["--only", "diamonds"])


def test_every_case_has_a_timeout_and_the_job_cases_a_want():
    assert tuple(gj.CASES) == NAMES
    for name, case in gj.CASES.items():
        assert case["timeout"] > 0
        if name != "drop_op":
            assert case["want"]
    assert gj.CASES["stone_pickaxe"]["want"] == {"stone_pickaxe": 1}
    assert gj.CASES["iron_pickaxe"]["want"] == {"iron_pickaxe": 1}
    assert gj.CASES["raw_iron"]["want"] == {"raw_iron": 8}
    assert gj.CASES["raw_iron_two"]["want"] == {"raw_iron": 8}
    assert gj.CASES["raw_iron_two"]["bodies"] == 2
    assert gj.CASES["raw_iron_three"]["want"] == {"raw_iron": 8}
    assert gj.CASES["raw_iron_three"]["bodies"] == 3
    assert gj.CASES["oak_log_two"]["want"] == {"oak_log": 64}
    assert gj.CASES["oak_log_two"]["bodies"] == 2
    assert gj.CASES["deliver_chest"]["want"] == {"cobblestone": 32}
    assert gj.CASES["full_inventory"]["want"] == {"cobblestone": 16}


def test_the_pickaxe_cases_start_empty_handed():
    assert gj.kit_inventory("stone_pickaxe") == []
    assert gj.kit_inventory("iron_pickaxe") == []


def test_the_iron_cases_bring_two_stone_pickaxes_and_sixteen_logs():
    for name in ("raw_iron", "raw_iron_blind", "raw_iron_two", "raw_iron_three"):
        assert gj.kit_inventory(name) == [
            {"item": "minecraft:stone_pickaxe", "count": 2},
            {"item": "minecraft:oak_log", "count": 16},
        ]


def test_the_iron_multi_body_cases_kit_each_joiner_with_a_stone_pickaxe():
    # the simulator and the live body both refuse a bare-handed iron ore: every
    # body joins the vein already able to mine it
    for name in ("raw_iron_two", "raw_iron_three"):
        assert gj.extra_kit(name) == [{"item": "minecraft:stone_pickaxe", "count": 1}]


def test_the_log_case_joiners_stay_empty_handed():
    assert gj.extra_kit("oak_log_two") == []


def test_the_full_inventory_kit_leaves_exactly_one_slot_free():
    kit = gj.kit_inventory("full_inventory")
    assert kit[0] == {"item": "minecraft:stone_pickaxe", "count": 1}
    dirt = [s for s in kit if s["item"] == "minecraft:dirt"]
    assert all(s["count"] == 64 for s in dirt)
    assert 1 + len(dirt) == 35  # 36 slots: one pickaxe, 34 dirt stacks, one free


def test_the_scenes_lie_on_a_floor_with_air_over_it():
    for name in gj.SCENES:
        cells = {tuple(p["offset"]): p["state"] for p in gj.scene(name)}
        assert len(cells) == len(gj.scene(name)), "each cell once"
        # the body stands in the scene and its own cells are not named
        assert (0, 0, 0) not in cells and (0, 1, 0) not in cells
        assert (0, -1, 0) in cells
        assert {s for (_, y, _), s in cells.items() if y == 2} == {"minecraft:air"}
        # from the ground up: a crop laid before its soil drops off
        heights = [y for _, y, _ in cells]
        assert heights == sorted(heights)
    assert gj.scene("raw_iron") == []


def test_the_vein_of_the_sharing_cases_is_more_than_one_walk_takes():
    for name in ("vein_two", "vein_three"):
        ore = [p for p in gj.scene(name) if p["state"] == "minecraft:iron_ore"]
        assert len(ore) == gj.CASES[name]["want"]["raw_iron"] == 24


def test_a_shared_vein_needs_work_of_every_body():
    def state(*mined):
        return {"bodies": {str(i): {"mined": n} for i, n in enumerate(mined)}}

    assert gj.judge_shares(state(7, 9, 8), 4)[0]
    assert not gj.judge_shares(state(22, 2), 4)[0]


def test_a_field_passes_when_the_body_ate_and_sowed_again():
    ripe = "minecraft:carrots[age=7]"
    before = [[0, 0, 0, ripe], [1, 0, 0, ripe]]
    sown = [[0, 0, 0, "minecraft:carrots[age=0]"], [1, 0, 0, ripe]]
    bare = [[0, 0, 0, "minecraft:air"], [1, 0, 0, ripe]]
    assert gj.judge_field(before, sown, 2, 8)[0]
    assert not gj.judge_field(before, bare, 2, 8)[0], "not sown again"
    assert not gj.judge_field(before, before, 2, 8)[0], "ate something else"
    assert not gj.judge_field(before, sown, 2, 2)[0], "still starving"


def test_a_layer_is_no_pit_and_a_hole_is():
    dirt = "minecraft:dirt"
    flat = [[x, y, z, dirt] for x in range(5) for y in (-1, 0, 1) for z in range(5)]
    layer = [c for c in flat if not (c[1] == 1 and c[0] in (1, 2, 3) and c[2] == 2)]
    assert gj.judge_ground(layer)[0]
    hole = [c for c in flat if not (c[0] == c[2] == 2 and c[1] >= 0)]
    assert not gj.judge_ground(hole)[0]


def test_a_grab_passes_on_the_ore_and_the_event():
    told = [event("job_ore_grabbed", 9, item="minecraft:raw_iron", count=3)]
    held = [{"minecraft:raw_iron": 3}]
    assert gj.judge_grab(told, held)[0]
    assert not gj.judge_grab([], held)[0]
    assert not gj.judge_grab(told, [{}])[0]


def test_the_worn_pickaxe_has_three_uses_left():
    kit = gj.kit_inventory("worn_pickaxe")
    assert kit[0]["item"] == 'minecraft:stone_pickaxe{"minecraft:damage":128}'


def test_the_full_inventory_case_walls_the_body_in_dirt():
    place = gj.dirt_shell()
    offsets = {tuple(p["offset"]) for p in place}
    assert all(p["state"] == "minecraft:dirt" for p in place)
    assert {(1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1)} <= offsets
    assert {(1, 1, 0), (-1, 1, 0), (0, 1, 1), (0, 1, -1), (0, 2, 0)} <= offsets
    assert (0, 0, 0) not in offsets and (0, 1, 0) not in offsets


def test_the_job_payload_carries_want_and_case_extras():
    assert gj.payload("stone_pickaxe", None) == {"want": {"minecraft:stone_pickaxe": 1}}
    chest = gj.payload("deliver_chest", [70, 71, -64])
    assert chest["deliver"] == {"container": [70, 71, -64]}
    full = gj.payload("full_inventory", None)
    assert full["starter_tools"] is False
    assert gj.payload("raw_iron_blind", None, vision=7)["vision_radius"] == 7


# -- verdicts ----------------------------------------------------------------


def test_two_bodies_pass_on_their_sum_and_each_share_is_recorded():
    ok, detail = gj.judge(
        {"oak_log": 64},
        {"status": "DONE"},
        [{"minecraft:oak_log": 40}, {"minecraft:oak_log": 24}],
    )
    assert ok
    assert gj.shares([{"oak_log": 40}, {"oak_log": 24}], "oak_log") == [40, 24]


def test_the_drop_passes_only_on_the_exact_count_both_ways():
    near = [{"item": "minecraft:cobblestone", "count": 5}, {"type": "pig"}]
    assert gj.dropped_near([], "cobblestone") == 0
    assert gj.dropped_near(near, "cobblestone") == 5
    assert gj.judge_drop(16, 11, 0, 5, 5)[0]
    ok, detail = gj.judge_drop(16, 12, 0, 5, 5)
    assert not ok and "inventory 16 -> 12" in detail
    ok, detail = gj.judge_drop(16, 11, 0, 4, 5)
    assert not ok and "near 0 -> 4" in detail


# -- the blind iron case -------------------------------------------------------


def test_blind_radius_is_one_short_of_the_nearest_ore():
    start = [0, 64, 0]
    cells = [
        [9, 40, -3, "minecraft:iron_ore"],
        [-12, 70, 2, "minecraft:deepslate_iron_ore"],
        [2, 64, 2, "minecraft:stone"],
    ]
    assert gj.blind_radius(cells, start) == (8, 9)


def test_blind_radius_caps_at_sixteen_when_no_ore_is_in_the_dump():
    assert gj.blind_radius([[1, 1, 1, "minecraft:stone"]], [0, 0, 0]) == (16, None)


def test_blind_radius_refuses_ore_within_reach():
    assert gj.blind_radius([[3, 0, 0, "minecraft:iron_ore"]], [0, 0, 0]) == (
        None,
        3,
    )


def test_the_scan_box_fits_one_region_dump():
    lo, hi = gj.scan_box([68, 71, -64])
    size = [h - low + 1 for low, h in zip(lo, hi, strict=True)]
    assert size == [33, 97, 33]
    assert size[0] * size[1] * size[2] <= 131072


# -- battery wiring -------------------------------------------------------------


def test_the_battery_runs_every_case_on_its_own():
    for name in NAMES:
        args, timeout = rb.CHECKS[f"gather-job-{name}"]
        assert args == ["scripts/check-gather-job.py", "--only", name]
        assert timeout > gj.CASES[name]["timeout"]


def test_fast_qualification_skips_the_long_gather_jobs():
    from mclab.qualification_battery import FAST_EXCLUDE

    slow = {
        "iron_pickaxe",
        "raw_iron",
        "raw_iron_blind",
        "raw_iron_two",
        "raw_iron_three",
        "oak_log_two",
        "worn_pickaxe",
        "vein_two",
        "vein_three",
    }
    for name in NAMES:
        assert (f"gather-job-{name}" in FAST_EXCLUDE) == (name in slow)


def test_the_launcher_takes_the_check_flags():
    from mclab.run_launch import CHECKS_WITH_FLAGS

    assert "gather-job" in CHECKS_WITH_FLAGS


def test_the_full_inventory_shell_has_a_floor():
    assert (0, -1, 0) in {tuple(p["offset"]) for p in gj.dirt_shell()}


# -- the live driver, against a fake server --------------------------------------


class FakeBridge:
    episode_id, body_id, body_name = "ep", "b1", "Bot"

    def __init__(self):
        self.records = []
        self.events = []  # the server events the bridge has read
        self.settled = False

    def state(self):
        return {}

    def ticks(self, _n):
        self.ticked = True

    def wait(self, predicate, timeout):
        assert self.ticked  # the state goes to settling a tick after the kit
        # the lab's attempt is running throughout: only body_state shows the body's
        assert not predicate({"state": "running", "body_state": "settling"})
        assert predicate({"state": "running", "body_state": "ready"})
        self.settled = True

    def record(self, kind, payload):
        self.records.append(kind)


class FakeBody:
    def __init__(self, inventory, y=71.0):
        self.inv, self.y = inventory, y

    def observe(self):
        return {"body": {"position": [68.5, self.y, -63.5]}}

    def inventory(self):
        return dict(self.inv)


class FakeServer:
    """The job API: RUNNING for ``polls`` snapshots, then ``status``."""

    def __init__(self, monkeypatch, polls=1, status="DONE", cells=(), chest=None):
        self.polls, self.status, self.cells, self.chest = polls, status, cells, chest
        self.started, self.cancelled, self.kits = [], [], []
        jc = gj.jobs_client
        monkeypatch.setattr(jc, "start_job", self.start_job)
        monkeypatch.setattr(jc, "job_snapshot", self.snapshot)
        monkeypatch.setattr(jc, "cancel_job", self.cancel)
        monkeypatch.setattr(jc, "job_events", lambda _b, _id: self.events)
        monkeypatch.setattr(jc, "region_dump", self.dump)
        monkeypatch.setattr(gj, "kit", self.kit)
        monkeypatch.setattr(gj, "live_standable", lambda *_a, **_k: lambda _cell: True)
        monkeypatch.setattr(gj, "write_progress", lambda *_a, **_k: None)
        monkeypatch.setattr(gj.job_driver.time, "sleep", lambda _s: None)
        self.events = [event("job_started", 10), event("job_ended", 410)]

    def start_job(self, bridge, job_id, kind, bodies, **payload):
        self.started.append((job_id, kind, bodies, payload))

    def snapshot(self, _bridge, job_id):
        self.polls -= 1
        status = "RUNNING" if self.polls > 0 else self.status
        if self.cancelled:
            status = "CANCELLED"
        return {"id": job_id, "status": status, "tick": 10, "state": {"stop": "x"}}

    def cancel(self, _bridge, job_id, why):
        self.cancelled.append(why)

    def dump(self, _bridge, box, containers=None):
        if self.chest is not None and self.started:  # the chest after the job
            return {"cells": [[*box[0], "minecraft:chest"]], "containers": self.chest}
        return {"cells": [list(c) for c in self.cells], "unloaded": 0}

    def kit(self, _bridge, **fields):
        self.kits.append(fields)
        return {"type": "kit_done", "nearby": []}


def case(name, body, bridge=None, started=None, folder=None):
    return gj.run_case(
        name,
        bridge or FakeBridge(),
        body,
        folder,
        gj.options(["--only", name]),
        [] if started is None else started,
    )


def test_lay_returns_the_cells_it_replaced(monkeypatch):
    cells = [[69, 71, -64, "minecraft:air"], [70, 71, -64, "minecraft:grass_block"]]
    server = FakeServer(monkeypatch, cells=cells)
    place = [{"state": "minecraft:dirt", "offset": [2, 0, 0]}]
    undo = gj.lay(FakeBridge(), [68, 71, -64], place)
    assert undo == [{"state": "minecraft:grass_block", "offset": [2, 0, 0]}]
    assert server.kits == [{"at": [68, 71, -64], "place": place}]


def test_a_scene_goes_in_pieces_one_kit_can_place(monkeypatch):
    place = gj.scene("vein_two")
    server = FakeServer(
        monkeypatch,
        cells=[[*(p["offset"]), "minecraft:stone"] for p in place],
    )
    undo = gj.lay(FakeBridge(), [0, 0, 0], place)
    assert [c["state"] for c in undo] == ["minecraft:stone"] * len(place)
    sent = [k["place"] for k in server.kits]
    assert max(map(len, sent)) <= gj.MAX_PLACE
    assert [c for piece in sent for c in piece] == place


def test_a_pickaxe_case_starts_one_job_and_reads_the_inventory(monkeypatch):
    server = FakeServer(monkeypatch)
    bridge, started = FakeBridge(), []
    body = FakeBody({"minecraft:stone_pickaxe": 1})
    ok, detail, evidence = case("stone_pickaxe", body, bridge, started)
    assert ok, detail
    assert "ticks=400" in detail and evidence["ticks"] == 400
    ((job_id, kind, bodies, payload),) = server.started
    assert (job_id, kind, bodies) == ("ep-stone_pickaxe", "gather", ["b1"])
    assert payload == {"want": {"minecraft:stone_pickaxe": 1}}
    assert server.kits[0] == {
        "at": [68, 71, -64],
        "home": True,
        "inventory": [],
        "food": 20,
    }
    assert bridge.records == ["job_started"] and started


@pytest.mark.parametrize("name", ["stone_pickaxe", "drop_op"])
def test_nothing_is_asked_of_the_body_before_the_home_move_settles(monkeypatch, name):
    """The kit's home move is a teleport: the server refuses a job or an op
    (body_not_ready) until the body has settled again."""
    FakeServer(monkeypatch)
    bridge, seen = FakeBridge(), []
    monkeypatch.setattr(
        gj.jobs_client, "start_job", lambda *_a, **_k: seen.append(bridge.settled)
    )
    monkeypatch.setattr(gj, "call", lambda *_a, **_k: seen.append(bridge.settled) or {})
    case(name, FakeBody({}), bridge)
    assert seen == [True]


def test_a_refused_drop_says_why(monkeypatch):
    FakeServer(monkeypatch)
    refused = {"type": "drop_failed", "reason": "no_space"}
    monkeypatch.setattr(gj, "call", lambda *_a, **_k: refused)
    ok, detail, _ = case("drop_op", FakeBody({"minecraft:cobblestone": 16}))
    assert not ok and "drop_failed: no_space" in detail


def test_the_chest_case_reads_the_chest_and_removes_it(monkeypatch):
    chest = [{"pos": [71, 71, -64], "contents": {"minecraft:cobblestone": 32}}]
    cells = [[71, 71, -64, "minecraft:air"]]
    server = FakeServer(monkeypatch, cells=cells, chest=chest)
    ok, detail, _ = case("deliver_chest", FakeBody({}))
    assert ok, detail
    assert server.started[0][3]["deliver"] == {"container": [71, 71, -64]}
    assert server.kits[-1] == {
        "at": [68, 71, -64],
        "place": [{"state": "minecraft:air", "offset": [3, 0, 0]}],
    }


def test_the_scene_is_laid_where_the_body_stands(monkeypatch):
    """The start may be in the air: the body falls, and its feet are the start."""
    chest = [{"pos": [71, 66, -64], "contents": {"minecraft:cobblestone": 32}}]
    server = FakeServer(
        monkeypatch, cells=[[71, 66, -64, "minecraft:air"]], chest=chest
    )
    ok, detail, _ = case("deliver_chest", FakeBody({}, y=66.0))
    assert ok, detail
    assert server.started[0][3]["deliver"] == {"container": [71, 66, -64]}
    assert server.kits[-1]["at"] == [68, 66, -64]


def test_blind_start_is_the_ground_farthest_from_ore():
    start = [0, 64, 0]
    floor = [
        [x, 63, z, "minecraft:grass_block"]
        for x in range(-gj.SCAN, gj.SCAN + 1)
        for z in range(-gj.SCAN, gj.SCAN + 1)
    ]
    ores = [[-2, 40, 0, "minecraft:iron_ore"], [-2, 40, 8, "minecraft:iron_ore"]]
    assert gj.blind_start(floor + ores, start) == ([7, 64, 0], 8, 9)


def test_blind_start_keeps_the_start_when_it_is_as_good():
    cells = [[x, 63, 0, "minecraft:stone"] for x in range(-8, 9)]
    assert gj.blind_start(cells, [0, 64, 0]) == ([0, 64, 0], 16, None)


@pytest.mark.parametrize(
    "top", ["oak_leaves[distance=1]", "water[level=0]", "short_grass", "lava[level=0]"]
)
def test_blind_start_stands_on_solid_ground_only(top):
    cells = [
        [0, 63, 0, "minecraft:stone"],
        [1, 63, 0, "minecraft:stone"],
        [1, 64, 0, "minecraft:air"],
        [0, 64, 0, f"minecraft:{top}"],
        [-2, 30, 0, "minecraft:iron_ore"],
    ]
    assert gj.blind_start(cells, [0, 64, 0])[0] == [1, 64, 0]


def test_blind_start_without_ground_is_the_start():
    ore = [[0, 30, 0, "minecraft:iron_ore"]]
    assert gj.blind_start(ore, [0, 64, 0]) == ([0, 64, 0], None, 0)


def test_blind_start_sees_no_farther_than_the_dump_shows():
    """Off the middle the dump shows less on one side: ore past it is unknown."""
    cells = [[4, 63, 0, "minecraft:stone"], [-16, 30, 0, "minecraft:iron_ore"]]
    assert gj.blind_start(cells, [0, 64, 0]) == ([4, 64, 0], 12, 20)


def test_the_blind_case_moves_to_ground_out_of_reach_of_ore(monkeypatch):
    floor = [
        [x, 70, z, "minecraft:stone"] for x in range(52, 85) for z in range(-80, -47)
    ]
    server = FakeServer(
        monkeypatch, cells=[*floor, [66, 60, -64, "minecraft:iron_ore"]]
    )
    ok, detail, _ = case("raw_iron_blind", FakeBody({"minecraft:raw_iron": 8}))
    assert ok, detail
    homes = [k["at"] for k in server.kits if k.get("home")]
    assert homes[0] == [68, 71, -64] and homes[1] == [75, 71, -64]
    assert server.started[0][3]["vision_radius"] == 8


def test_the_blind_case_refuses_ground_with_ore_in_reach(monkeypatch):
    server = FakeServer(monkeypatch, cells=[[70, 60, -64, "minecraft:iron_ore"]])
    ok, detail, _ = case("raw_iron_blind", FakeBody({}))
    assert not ok and "choose another --start" in detail
    assert server.started == []


def test_the_blind_case_sends_its_vision(monkeypatch):
    server = FakeServer(monkeypatch, cells=[[78, 60, -64, "minecraft:iron_ore"]])
    ok, detail, _ = case("raw_iron_blind", FakeBody({"minecraft:raw_iron": 8}))
    assert ok, detail
    assert server.started[0][3]["vision_radius"] == 9
    assert "vision=9 nearest_ore=10" in detail


def dropped(**items):
    """A ``drop_done`` server event: what the body threw, by item."""
    return {
        "type": "drop_done",
        "data": {"dropped": {M + k: n for k, n in items.items()}},
    }


M = "minecraft:"


def test_thrown_sums_what_the_drop_events_recorded():
    events = [
        dropped(dirt=8),
        {"type": "block_broken", "data": {"position": [1, 2, 3]}},
        dropped(dirt=4, gravel=2),
        {"type": "drop_failed", "data": {"reason": "no_space"}},
        dropped(dirt=5),
    ]
    assert gj.thrown(events) == {M + "dirt": 17, M + "gravel": 2}


def test_thrown_is_empty_when_nothing_was_thrown():
    assert gj.thrown([{"type": "block_broken", "data": {}}]) == {}
    assert gj.thrown([]) == {}


def test_thrown_reads_a_recorded_event_as_the_log_holds_it():
    """The recording wraps the server event as ``payload`` of a ``server_event``."""
    log = [
        {"type": "server_event", "payload": dropped(dirt=3)},
        {"type": "server_event", "payload": dropped(dirt=4)},
        {"type": "observation", "payload": {}},
    ]
    assert gj.thrown_in_log(log) == {M + "dirt": 7}


def test_the_full_inventory_case_walls_in_and_restores(monkeypatch):
    server = FakeServer(monkeypatch)
    undo = [{"state": "minecraft:air", "offset": [0, 2, 0]}]
    monkeypatch.setattr(gj, "lay", lambda _b, _s, _place: undo)
    body = FakeBody({"minecraft:cobblestone": 16, "minecraft:dirt": 2170})
    ok, detail, _ = case("full_inventory", body)
    assert ok, detail
    assert server.started[0][3]["starter_tools"] is False
    assert server.kits[-1]["place"] == undo


def test_the_full_inventory_case_reports_the_throws_not_the_count_difference(
    monkeypatch,
):
    """A block thrown and dug again nets to zero in the counts: the throws show in
    the recorded drop events only."""
    server = FakeServer(monkeypatch)
    monkeypatch.setattr(gj, "lay", lambda _b, _s, _place: [])
    bridge = FakeBridge()
    bridge.events.append(dropped(dirt=99))  # an earlier case's: not this one's

    def run(*_a, **_k):
        bridge.events += [dropped(dirt=8), dropped(dirt=9)]
        return {"id": "g", "status": "DONE", "state": {"stop": "done"}}, [], 400

    monkeypatch.setattr(gj, "run_job", run)
    body = FakeBody({"minecraft:cobblestone": 16, "minecraft:dirt": 2176})
    ok, detail, evidence = case("full_inventory", body, bridge)
    assert ok, detail
    assert "thrown dirt 17" in detail
    assert "2176 ->" not in detail
    assert evidence["thrown"] == {M + "dirt": 17}
    del server


def test_the_full_inventory_case_says_when_it_threw_nothing(monkeypatch):
    FakeServer(monkeypatch)
    monkeypatch.setattr(gj, "lay", lambda _b, _s, _place: [])
    body = FakeBody({"minecraft:cobblestone": 16, "minecraft:dirt": 2176})
    ok, detail, _ = case("full_inventory", body)
    assert ok, detail
    assert "thrown nothing" in detail


def test_the_drop_case_counts_both_ways(monkeypatch):
    FakeServer(monkeypatch)
    # the kit at the start, the count before the drop, the count after
    nearby = iter([[], [], [{"item": "minecraft:cobblestone", "count": 5}]])
    monkeypatch.setattr(
        gj, "kit", lambda _b, **_f: {"type": "kit_done", "nearby": next(nearby, [])}
    )
    sent = []
    monkeypatch.setattr(gj, "call", lambda _b, op, **f: sent.append((op, f)) or {})
    ok, detail, _ = case("drop_op", FakeBody({"minecraft:cobblestone": 11}))
    assert ok, detail
    items = [{"item": "minecraft:cobblestone", "count": 5}]
    assert sent == [("drop", {"pos": [71, 71, -64], "items": items})]


def test_three_bodies_join_one_job_and_get_their_own_kit(monkeypatch, tmp_path):
    server = FakeServer(monkeypatch)
    bridges = []
    for body_id in ("b2", "b3"):
        b = FakeBridge()
        b.body_id = body_id
        bridges.append(b)
    extras = [
        gj.Bot(2, bridges[0], FakeBody({"minecraft:raw_iron": 3}), None, name="Two"),
        gj.Bot(3, bridges[1], FakeBody({"minecraft:raw_iron": 2}), None, name="Three"),
    ]
    closed = []
    counts = []
    folders = []

    def spawn(*a, **k):
        counts.append(a[1])
        folders.append(k["folder"])
        return extras

    monkeypatch.setattr(gj, "spawn_extras", spawn)
    monkeypatch.setattr(gj, "close_extras", closed.append)
    ok, detail, _ = case(
        "raw_iron_three", FakeBody({"minecraft:raw_iron": 3}), folder=tmp_path
    )
    assert ok, detail
    assert counts == [3]  # bodies 2 and 3 beside body 1
    assert folders == [tmp_path / "raw_iron_three"]  # one call, no bot folder reused
    assert server.started[0][2] == ["b1", "b2", "b3"]
    assert "shares=[3, 3, 2]" in detail
    # each joiner is kitted by name: a pickaxe so it can mine its side of the vein
    assert [k["player"] for k in server.kits if "player" in k] == ["Two", "Three"]
    assert all(
        k["inventory"] == [{"item": "minecraft:stone_pickaxe", "count": 1}]
        for k in server.kits
        if "player" in k
    )
    assert closed == [[extras[0], extras[1]]]


def test_two_bodies_join_one_job_and_count_together(monkeypatch):
    server = FakeServer(monkeypatch)
    two = FakeBridge()
    two.body_id = "b2"
    extra = gj.Bot(2, two, FakeBody({"minecraft:oak_log": 24}), None, "Two")
    closed = []
    monkeypatch.setattr(gj, "spawn_extras", lambda *_a, **_k: [extra])
    monkeypatch.setattr(gj, "close_extras", closed.append)
    ok, detail, _ = case("oak_log_two", FakeBody({"minecraft:oak_log": 40}))
    assert ok, detail
    assert "shares=[40, 24]" in detail
    assert server.started[0][2] == ["b1", "b2"]
    assert two.records == ["job_started", "job_finished"]
    assert closed == [[extra]]


def test_a_trip_down_counts_when_the_body_was_deep_and_is_out_again_alive():
    trip = [(71, 20.0), (-40, 14.0), (70, 18.0)]
    assert gj.judge_trip(trip, 71, -20)[0]
    assert not gj.judge_trip(trip[:2], 71, -20)[0]  # still down there
    assert not gj.judge_trip([(71, 20.0), (50, 20.0), (71, 20.0)], 71, -20)[0]
    assert not gj.judge_trip([*trip, (71, 0.0)], 71, -20)[0]
    assert not gj.judge_trip([], 71, -20)[0]
