import inspect

import pytest

from mclab import body_walk, jobs_client
from mclab import companion_body as cb
from mclab.companion_body import CompanionBody

FULL = [0, 0, 0, 1, 1, 1]


class FakeMemory:
    def __init__(self):
        self.cells = {}
        for x in range(-6, 7):
            for z in range(-6, 7):
                self.cells[(x, -1, z)] = {
                    "block": "minecraft:stone",
                    "collision_boxes": [FULL],
                }
                for y in range(0, 4):
                    self.cells[(x, y, z)] = {
                        "block": "minecraft:air",
                        "collision_boxes": [],
                    }
        self.cells[(2, 0, 0)] = {
            "block": "minecraft:oak_stairs",
            "properties": {"facing": "north", "half": "bottom"},
            "collision_boxes": [FULL],
        }
        self.ingested = []
        self.recent_ticks = {}

    def ingest(self, obs):
        self.ingested.append(obs)

    def live_observed_tick(self, pos):
        return self.recent_ticks.get(pos)


class FakeBridge:
    """Answers every op with the event kind set in ``reply`` (default: done)."""

    def __init__(self):
        self.events, self.sent, self.reply = [], [], {}
        self.sequence = 0
        self.tick = None  # server tick stamped on the reply event

    def send(self, op, **fields):
        self.sequence += 1
        self.sent.append((op, fields))
        kind, data = self.reply.get(op, ("done", {}))
        if kind != "silent":
            suffix = {"done": f"{op}_done", "failed": f"{op}_failed"}.get(kind, kind)
            self.events.append(
                {"type": suffix, "data": {"request_sequence": self.sequence, **data}}
                | ({} if self.tick is None else {"tick": self.tick})
            )
        return {"sequence": self.sequence}

    def wait(self, predicate, timeout=10, **_):
        if not predicate(None):
            raise TimeoutError("fake wait")


def body(monkeypatch=None):
    bridge, memory = FakeBridge(), FakeMemory()
    b = CompanionBody(bridge, memory)
    b._obs = {
        "tick": 100,
        "body": {"position": [0.5, 0.0, 0.5], "food": 17, "inventory": []},
    }
    return b, bridge, memory


def test_op_maps_done_failed_rejected_and_timeout():
    b, bridge, _ = body()
    inv = [{"slot": 0, "item": "minecraft:dirt", "count": 3}]
    bridge.reply["place_block"] = (
        "done",
        {"placed": "minecraft:dirt", "inventory": inv},
    )
    assert b.place_block((1, 0, 1), "minecraft:dirt", "minecraft:dirt").ok
    assert b._inv == {"minecraft:dirt": 3}  # op result (inventory() re-observes)

    bridge.reply["use_block"] = ("failed", {"reason": "no_effect"})
    res = b.use_block((1, 0, 1), "minecraft:wooden_hoe")
    assert (res.ok, res.reason) == (False, "no_effect")

    bridge.reply["break_block"] = ("rejected", {"reason": "bad_pos"})
    assert b.break_block((1, 0, 1)).reason == "rejected:bad_pos"

    bridge.reply["craft"] = ("silent", {})
    assert b.craft("minecraft:stick", 1).reason == "timeout"
    assert bridge.sent[0] == (
        "place_block",
        {"pos": [1, 0, 1], "state": "minecraft:dirt", "item": "minecraft:dirt"},
    )


def test_a_body_owns_nothing_and_may_open_doors_until_a_task_says_otherwise():
    # Every movement ability is always on; a task only says what is its own.
    b, _, _ = body()
    assert b.policy_snapshot() == {"protected_positions": [], "doors_shut": False}


def test_walk_policies_are_deduplicated_when_what_the_task_owns_changes():
    b, _, _ = body()
    assert b.policy_id() == b.policy_id() == 0
    b.protected_positions = ((1, 2, 3),)
    assert b.policy_id() == 1
    assert b.policies[1] == {"protected_positions": [[1, 2, 3]], "doors_shut": False}
    b.protected_positions = ()
    assert b.policy_id() == 0
    with b.no_opening_doors():
        assert b.policy_id() == 2
    assert len(b.policies) == 3


def test_without_a_build_job_dirt_and_cobblestone_are_the_temporary_blocks():
    b, _, _ = body()
    b._set_inventory(
        [
            {"slot": 0, "item": "minecraft:cobblestone", "count": 3},
            {"slot": 1, "item": "minecraft:oak_planks", "count": 3},
        ]
    )
    b.inventory = lambda: dict(b._inv)
    assert b.temporary_items() == ["minecraft:cobblestone"]
    b._inv["minecraft:dirt"] = 1
    assert b.temporary_items() == ["minecraft:dirt", "minecraft:cobblestone"]


def test_world_is_delivered_cells_only_with_a_short_overlay():
    b, bridge, _ = body()
    assert b.world(2, 0, 0) == "minecraft:oak_stairs[facing=north,half=bottom]"
    assert b.world(50, 0, 50) is None  # never delivered: unknown, not air
    bridge.reply["break_block"] = ("done", {})
    assert b.break_block((2, 0, 0)).ok
    assert b.world(2, 0, 0) == "minecraft:air"
    b._obs["tick"] += cb.OVERLAY_TICKS + 1
    assert b.world(2, 0, 0).startswith("minecraft:oak_stairs")  # the map wins later


def test_a_newer_sensor_sample_replaces_the_overlay(monkeypatch):
    # run 20261112T032720895516Z: a door placed closed, opened by the motor,
    # still read closed from the overlay, so the door repair did nothing
    b, bridge, memory = body()
    bridge.reply["break_block"] = ("done", {})
    assert b.break_block((2, 0, 0)).ok
    assert b.world(2, 0, 0) == "minecraft:air"
    memory.recent_ticks[(2, 0, 0)] = 105  # sampled after the edit at tick 100
    monkeypatch.setattr(cb, "policy_state", lambda _: {"tick": 105, "body": {}})
    b.observe()
    assert b.world(2, 0, 0).startswith("minecraft:oak_stairs")


def test_a_sample_from_before_the_edit_keeps_the_overlay(monkeypatch):
    # run 20261112T134722151875Z: a tulip broken and dirt placed 2 ticks later, both
    # after the last observation (tick 100). The sensor's sample of the break (air)
    # was newer than that observation, dropped the dirt overlay, and site prep
    # ended "unfinished site edit" on a filled cell.
    b, bridge, memory = body()
    bridge.tick = 104  # the server applied the edit at tick 104
    bridge.reply["place_block"] = ("done", {"placed": "minecraft:dirt"})
    assert b.place_block((2, 0, 0), "minecraft:dirt", "minecraft:dirt").ok
    memory.recent_ticks[(2, 0, 0)] = 102  # sampled before the edit
    monkeypatch.setattr(cb, "policy_state", lambda _: {"tick": 103, "body": {}})
    b.observe()
    assert b.world(2, 0, 0) == "minecraft:dirt"


@pytest.mark.parametrize("operation", ["place_block", "break_block", "use_block"])
def test_edit_event_tick_controls_overlay_and_expiry(monkeypatch, operation):
    b, bridge, memory = body()
    bridge.tick = 104
    bridge.reply[operation] = (
        "done",
        {"placed": "minecraft:dirt", "after": "minecraft:dirt"},
    )
    if operation == "place_block":
        b.place_block((2, 0, 0), "minecraft:dirt", "minecraft:dirt")
    elif operation == "break_block":
        b.break_block((2, 0, 0))
    else:
        b.use_block((2, 0, 0))
    expected = "minecraft:air" if operation == "break_block" else "minecraft:dirt"
    memory.recent_ticks[(2, 0, 0)] = 104
    monkeypatch.setattr(cb, "policy_state", lambda _: {"tick": 104, "body": {}})
    b.observe()
    assert b.world(2, 0, 0) == expected  # same tick is not known to be later
    b._obs["tick"] = 104 + cb.OVERLAY_TICKS
    assert b.world(2, 0, 0) == expected
    b._obs["tick"] += 1
    assert b.world(2, 0, 0).startswith("minecraft:oak_stairs")


def test_successive_edits_keep_latest_until_newer_sample(monkeypatch):
    b, bridge, memory = body()
    bridge.tick = 102
    assert b.break_block((2, 0, 0)).ok
    bridge.tick = 104
    bridge.reply["place_block"] = ("done", {"placed": "minecraft:dirt"})
    assert b.place_block((2, 0, 0), "minecraft:dirt", "minecraft:dirt").ok
    memory.recent_ticks[(2, 0, 0)] = 103
    monkeypatch.setattr(cb, "policy_state", lambda _: {"tick": 105, "body": {}})
    b.observe()
    assert b.world(2, 0, 0) == "minecraft:dirt"
    memory.recent_ticks[(2, 0, 0)] = 105
    b.observe()
    assert b.world(2, 0, 0).startswith("minecraft:oak_stairs")


@pytest.mark.parametrize("encoding", ["sparse", "uniform", "dense"])
def test_overlay_uses_actual_compact_sample_tick(tmp_path, monkeypatch, encoding):
    from mclab.awareness import Awareness
    from mclab.spatial_memory import MapArchive, MapIdentity, SpatialMemory
    from mclab.terrain_transport import expand_terrain

    awareness = Awareness.resolve("sections")
    identity = MapIdentity("w", "g", "minecraft:overworld", awareness)
    memory = SpatialMemory(MapArchive(tmp_path / "map.db", identity), "session")
    b, bridge, _ = body()
    b.memory = memory
    bridge.tick = 104
    bridge.reply["place_block"] = ("done", {"placed": "minecraft:dirt"})
    assert b.place_block((2, 0, 0), "minecraft:dirt", "minecraft:dirt").ok
    state = {
        "block": "minecraft:air",
        "fluid": "minecraft:empty",
        "replaceable": True,
        "properties": {},
        "collision_boxes": [],
    }

    def observation(captured, sample):
        terrain = {
            "schema_version": 1,
            "encoding": "sparse_section_palette",
            "unknown_is_air": False,
            "sample_tick": sample,
            "palette": [state],
            "sections": [],
            "known_cells": 0,
            "bulk_cells": 0,
            "dense_sections": [],
            "uniform_sections": [],
            "encoding_ms": 0.1,
        }
        if encoding == "sparse":
            terrain["sections"] = [
                {"section": [0, 0, 0], "cells": [[512, 0, captured]]}
            ]
            terrain["known_cells"] = 1
        else:
            entry = {"section": [0, 0, 0], "tick": captured}
            entry.update(
                {"state": 0} if encoding == "uniform" else {"states": [0] * 4096}
            )
            terrain[f"{encoding}_sections"] = [entry]
            terrain["bulk_cells"] = 4096
        return expand_terrain(
            {
                "tick": sample + 3,
                "sensor_profile": "awareness-v1",
                "body": {},
                "awareness": {
                    "config": awareness.payload(),
                    "revision": "r",
                    "coverage": {"sample_tick": sample},
                },
                "terrain_sections": terrain,
            }
        )

    try:
        monkeypatch.setattr(cb, "policy_state", lambda _: observation(102, 105))
        b.observe()
        assert b.world(2, 0, 0) == "minecraft:dirt"
        monkeypatch.setattr(cb, "policy_state", lambda _: observation(106, 106))
        b.observe()
        assert b.world(2, 0, 0) == "minecraft:air"
    finally:
        memory.close()


def test_flip_flop_guard_is_gone():
    assert not hasattr(cb, "FLIP_S") and not hasattr(cb, "FLIP_GAIN")


def test_the_python_navigation_is_gone():
    """A walk is one Java goto: no stance search, controller or stuck guard here."""
    for name in (
        "StuckGuard",
        "_GotoController",
        "dead_end",
        "GOTO_WALL_S",
        "stance_eye",
    ):
        assert not hasattr(cb, name), name
    for name in ("stances", "_navigate", "get_down", "escape_hole", "plan_ahead"):
        assert not hasattr(CompanionBody, name), name


# --- walking: one Java goto per walk (mclab.body_walk) ---------------------------


class WalkLog:
    """Stands in for ``body_walk.walk``: records each goto and answers ``walked``."""

    def __init__(self, walked=None):
        self.calls = []
        self.walked = walked if walked is not None else body_walk.Walk(True)

    def __call__(self, bridge, goal, policy=None, *, wall=None):
        self.calls.append({"goal": goal, "policy": policy, "wall": wall})
        return self.walked

    @property
    def goal(self):
        return self.calls[-1]["goal"]

    @property
    def policy(self):
        return self.calls[-1]["policy"]


def walking(monkeypatch, walked=None):
    b, bridge, memory = body()
    b.observe = lambda: {}
    log = WalkLog(walked)
    monkeypatch.setattr(body_walk, "walk", log)
    return b, log


def _cells(*cells):
    return jobs_client.stand_on(*cells)["stand_on"]


TOP_SLAB = "minecraft:oak_slab[type=top,waterlogged=false]"
BOTTOM_SLAB = "minecraft:oak_slab[type=bottom,waterlogged=false]"
ON_FLOOR = (3, 0, 3)  # its one support is the floor: a click there is a bottom half


def test_a_placement_stance_asks_the_navigator_to_reach_the_cell_with_its_state(
    monkeypatch,
):
    b, log = walking(monkeypatch)
    b.precise_stance, b.placing_state = True, BOTTOM_SLAB
    assert b.goto_stance(ON_FLOOR, 4.5) is True
    assert log.goal == jobs_client.reach(ON_FLOOR, "place", state=BOTTOM_SLAB)
    assert log.goal["purpose"] == "place" and log.goal["state"] == BOTTOM_SLAB
    # the state is the click's: another half is another goal
    b.placing_state = TOP_SLAB
    b.goto_stance(ON_FLOOR, 4.5)
    assert log.goal["state"] == TOP_SLAB


@pytest.mark.parametrize(
    "occupant", [None, "minecraft:air", "minecraft:water", "minecraft:short_grass"]
)
def test_an_empty_or_replaceable_cell_is_placed_into(monkeypatch, occupant):
    b, log = walking(monkeypatch)
    memory = b.memory
    b.precise_stance, b.placing_state = True, BOTTOM_SLAB
    target = (3, 0, 0)
    if occupant is None:
        memory.cells.pop(target)  # unknown
    else:
        memory.cells[target] = {"block": occupant, "collision_boxes": []}
    assert b._placing(target)
    b.goto_stance(target, 4.5)
    assert log.goal["purpose"] == "place"


def test_a_cell_holding_a_block_is_reached_for_breaking(monkeypatch):
    b, log = walking(monkeypatch)
    assert b.goto_stance((2, 0, 0), 4.5) is True  # the stairs
    assert log.goal == jobs_client.reach((2, 0, 0), "break")
    # also while building: a solid target is broken, whatever state is set
    b.precise_stance, b.placing_state = True, BOTTOM_SLAB
    b.goto_stance((2, 0, 0), 4.5)
    assert log.goal["purpose"] == "break" and "state" not in log.goal


def test_a_flower_cell_is_broken_not_placed_into(monkeypatch):
    """A flower is no cell to place into (the server refuses "occupied"), so its
    stance is a break's (run 20261120T075123420431Z, site prep stopped "blocked" on
    16 tulips)."""
    b, log = walking(monkeypatch)
    b.precise_stance, b.placing_state = True, BOTTOM_SLAB
    target = (3, 0, 0)
    b.memory.cells[target] = {"block": "minecraft:orange_tulip", "collision_boxes": []}
    assert not b._placing(target)
    b.goto_stance(target, 4.5)
    assert log.goal == jobs_client.reach(target, "break")


def test_a_target_that_is_neither_placed_into_nor_a_block_is_stood_near(monkeypatch):
    b, log = walking(monkeypatch)
    # air, not building: the radius goal, cells within STAND_RADIUS of it
    assert b.goto_stance(ON_FLOOR, 4.5) is True
    assert log.goal == jobs_client.stand_on(
        *body_walk.cells_around(ON_FLOOR, cb.STAND_RADIUS)
    )
    # a smaller reach shrinks the radius
    b.goto_stance(ON_FLOOR, 1.0)
    assert log.goal == jobs_client.stand_on(*body_walk.cells_around(ON_FLOOR, 1.0))
    # unknown cell, building without a state: still a radius goal
    b.memory.cells.pop(ON_FLOOR)
    b.precise_stance = True
    b.goto_stance(ON_FLOOR, 4.5)
    assert "stand_on" in log.goal


def test_avoided_cells_are_left_out_of_the_goal(monkeypatch):
    b, log = walking(monkeypatch)
    avoid = {(3, 0, 2), (9, 0, 9)}
    b.goto_stance(ON_FLOOR, 4.5, avoid=avoid)
    assert log.goal == jobs_client.stand_on(
        *body_walk.cells_around(ON_FLOOR, cb.STAND_RADIUS, avoid)
    )
    assert _cells((3, 0, 2))[0] not in log.goal["stand_on"]
    # a reach goal carries them sorted nearest the target first
    b.goto_stance((2, 0, 0), 4.5, avoid={(9, 0, 9), (2, 0, 1)})
    assert log.goal == jobs_client.reach(
        (2, 0, 0), "break", avoid=[(2, 0, 1), (9, 0, 9)]
    )


def test_a_failed_walk_is_a_failed_stance(monkeypatch):
    b, log = walking(monkeypatch, body_walk.Walk(False, "unreachable", "no route"))
    assert b.goto_stance(ON_FLOOR, 4.5) is False


def test_walk_to_stands_within_the_radius_of_the_cell(monkeypatch):
    # One region, one plan. As a list of cells the navigator planned each in turn:
    # 29 capped searches, 191 s of standing (run 20261201T013615057221Z, plan:210-238).
    b, log = walking(monkeypatch)

    def around(pos, radius):
        x, y, z = pos
        stand = b._stand_y(x, y, z)
        return jobs_client.near((x, y if stand is None else stand, z), radius, height=1)

    assert b.walk_to((3, 0, 3), 2.0) is True
    assert log.goal == around((3, 0, 3), 2.0)
    b.walk_to((3, 0, 3))
    assert log.goal == around((3, 0, 3), 1.5)
    # under a block of radius: the one cell named, at its standing height
    b.walk_to((3, 0, 3), 0.5)
    assert log.goal == jobs_client.stand_on((3, b._stand_y(3, 0, 3), 3))
    # a far walk is the same one goto
    assert b.walk_far((50, 0, 50), 3.0) is True
    assert log.goal == around((50, 0, 50), 3.0)
    assert len(log.calls) == 4
    # no wider than the body's own limit
    assert b.walk_to((3, 0, 3), 50.0) is True
    assert log.goal == around((3, 0, 3), jobs_client.MAX_NEAR_RADIUS)


def test_dig_to_walks_to_the_cell_digging_is_always_on(monkeypatch):
    b, log = walking(monkeypatch)
    assert b.dig_to((0, -1, 0)) is True
    assert log.goal == jobs_client.stand_on((0, -1, 0))


def test_walk_to_exact_feet_does_not_snap_and_preserves_walk_constraints(monkeypatch):
    b, log = walking(monkeypatch)
    monkeypatch.setattr(b, "_stand_y", lambda *_: 76)
    goal = (995, 82, 988)
    b.protected_positions = ((991, 79, 988),)

    assert b.walk_to_feet(goal, no_fall_damage=True)
    assert log.goal == jobs_client.stand_on(goal)
    assert log.policy == {
        "protected": [[991, 79, 988]],
        "no_fall_damage": True,
    }
    assert b.walk_to_feet(goal)
    assert log.policy == {"protected": [[991, 79, 988]]}


def test_a_walk_keeps_what_it_placed_and_broke_for_the_build(monkeypatch):
    outcome = {
        "placed": [[1, 0, 0], [2, 0, 0]],
        "broken": [[3, 0, 0, "minecraft:stone"], [4, 0, 0, "minecraft:dirt"]],
        "ticks": 41,
        "plans": 2,
    }
    b, log = walking(monkeypatch, body_walk.Walk(True, outcome=outcome))
    b.stray_breaks[(4, 0, 0)] = "minecraft:grass_block"  # an earlier walk's state wins
    assert b.walk_to((5, 0, 0)) is True
    assert b.stray_footholds == {(1, 0, 0), (2, 0, 0)} and b.edits_placed == 2
    assert b.stray_breaks == {
        (3, 0, 0): "minecraft:stone",
        (4, 0, 0): "minecraft:grass_block",
    }
    assert b.edits_broken == 2
    assert not b.boxed_in
    row = b.log[-1]
    assert row["ok"] is True and row["why"] == "arrived"
    assert (row["ticks"], row["plans"], row["placed"], row["broken"]) == (41, 2, 2, 2)
    assert row["goto"] == log.goal and row["policy_id"] == 0


def test_a_walk_that_found_no_move_is_boxed_in(monkeypatch):
    walked = body_walk.Walk(
        False, "unreachable", "boxed", {"boxed_in": True, "ticks": 3}
    )
    b, _ = walking(monkeypatch, walked)
    assert b.walk_to((5, 0, 0)) is False
    assert b.boxed_in and b.last_walk is walked
    assert b.log[-1]["ok"] is False and b.log[-1]["why"] == "unreachable"
    b.walked = None
    monkeypatch.setattr(body_walk, "walk", WalkLog())
    assert b.walk_to((5, 0, 0)) is True and not b.boxed_in  # the next walk resets it


REMOVED_KEYS = ("materials", "break_costs", "tools", "max_drop")


def test_a_walk_without_a_build_sends_the_default_policy(monkeypatch):
    # Everything on is the default walk: no restriction is sent, and none of the
    # keys the navigator now derives itself (inventory, world and health) ever is.
    b, log = walking(monkeypatch)
    b.walk_to((3, 0, 3))
    assert not log.policy
    b.protected_positions = ((0, 2, 0),)
    b.walk_to((3, 0, 3))
    assert log.policy["protected"] == [[0, 2, 0]]
    assert not any(key in log.policy for key in REMOVED_KEYS)


def test_no_walk_variant_narrows_the_policy_or_retries_with_a_longer_drop():
    for gone in (
        "no_placing",
        "walking_with_edits",
        "allowing_hurt_drops",
        "hurt_drop",
    ):
        assert not hasattr(cb.CompanionBody, gone), gone


def test_a_builds_walk_reserves_what_the_build_still_has_to_place(monkeypatch):
    b, log = walking(monkeypatch)
    monkeypatch.setattr(b, "world", lambda *p: "minecraft:air")
    b.build_cells = {
        (0, 0, 0): "minecraft:oak_planks",
        (1, 0, 0): "minecraft:oak_planks",
        (2, 0, 0): "minecraft:cobblestone",
    }
    b.walk_to((3, 0, 3))
    assert log.policy["reserve"] == {
        "minecraft:oak_planks": 2,
        "minecraft:cobblestone": 1,
    }
    assert not any(key in log.policy for key in REMOVED_KEYS)


def test_the_houses_air_cells_take_footholds(monkeypatch):
    b, _, _ = body()
    house = ((0, 2, 0), (1, 2, 0))
    monkeypatch.setattr(b, "_cells_now", lambda: {})
    b.build_air = {(1, 2, 0)}
    b.protected_positions = house
    assert b._guarded() == ([(0, 2, 0)], {})


def test_protected_cells_holding_leaves_are_breakable(
    monkeypatch,
):
    b, _, _ = body()
    leaves = {"block": "minecraft:oak_leaves", "collision_boxes": [FULL]}
    planks = {"block": "minecraft:birch_planks", "collision_boxes": [FULL]}
    cells = {(0, 2, 0): leaves, (1, 2, 0): planks}
    monkeypatch.setattr(b, "_cells_now", lambda: cells)
    house = ((0, 2, 0), (1, 2, 0), (2, 2, 0))
    b.protected_positions = house
    assert b._guarded()[0] == [(1, 2, 0), (2, 2, 0)]


def test_placed_build_blocks_are_costly_not_protected_for_the_walk(monkeypatch):
    b, log = walking(monkeypatch)
    cube = lambda name: {"block": name, "collision_boxes": [FULL]}  # noqa: E731
    cells = {
        (0, 2, 0): cube("minecraft:oak_planks"),
        (1, 2, 0): {
            "block": "minecraft:glass_pane",
            "collision_boxes": [[0.4, 0, 0, 0.6, 1, 1]],
        },
        (2, 2, 0): cube("minecraft:chest"),
        (3, 2, 0): {"block": "minecraft:air", "collision_boxes": []},
        (4, 2, 0): cube("minecraft:dirt"),  # not the template's block: stays protected
    }
    monkeypatch.setattr(b, "_cells_now", lambda: cells)
    house = tuple(sorted(cells))
    b.build_cells = {
        (0, 2, 0): "minecraft:oak_planks",
        (1, 2, 0): "minecraft:glass_pane[east=true]",
        (2, 2, 0): "minecraft:chest[facing=north]",
        (3, 2, 0): "minecraft:air",
        (4, 2, 0): "minecraft:oak_planks",
    }
    b.protected_positions = house
    protected, costly = b._guarded()
    assert costly == {(0, 2, 0): 300.0} == {(0, 2, 0): cb.BUILD_BREAK_COST}
    assert set(protected) == set(house) - {(0, 2, 0)}
    # as the walk's policy
    b.walk_to((9, 0, 0))
    assert log.policy["costly"] == [[0, 2, 0, 300.0]]
    assert [0, 2, 0] not in log.policy["protected"]
    assert [4, 2, 0] in log.policy["protected"]


def test_door_finalization_keeps_the_builds_doors_shut_and_restores_after_failure(
    monkeypatch,
):
    b, log = walking(monkeypatch)
    b.build_cells = {
        (0, 0, 0): "minecraft:oak_door[half=lower]",
        (1, 0, 0): "minecraft:oak_fence_gate[open=false]",
        (2, 0, 0): "minecraft:oak_trapdoor",
        (3, 0, 0): "minecraft:stone",
    }
    b.walk_to((3, 0, 3))
    assert "keep_shut" not in log.policy  # a walk may open them until they are final
    with pytest.raises(ValueError), b.no_opening_doors():
        assert b.doors_shut is True
        with b.no_opening_doors():  # nested: the inner one does not open them again
            pass
        b.walk_to((3, 0, 3))
        assert log.policy["keep_shut"] == [[0, 0, 0], [1, 0, 0], [2, 0, 0]]
        raise ValueError("fixture failure")
    assert b.doors_shut is False
    b.walk_to((3, 0, 3))
    assert "keep_shut" not in log.policy


def test_walk_wall_only_shortens_a_walk_and_restores_it_after(monkeypatch):
    b, log = walking(monkeypatch)
    policy = b.policy_snapshot()
    assert b.walk_wall_s is None
    b.walk_to((3, 0, 3))
    assert log.calls[-1]["wall"] is None
    with b.walk_wall(4.0):
        assert b.policy_snapshot() == policy
        b.walk_to((3, 0, 3))
        assert log.calls[-1]["wall"] == 4.0
        with b.walk_wall(9.0):  # never lengthens one
            assert b.walk_wall_s == 4.0
        with b.walk_wall(2.0):
            b.goto_stance(ON_FLOOR, 4.5)
            assert log.calls[-1]["wall"] == 2.0
        assert b.walk_wall_s == 4.0
    assert b.walk_wall_s is None
    with pytest.raises(RuntimeError), b.walk_wall(3.0):
        raise RuntimeError
    assert b.walk_wall_s is None


def test_the_wall_reaches_body_walk(monkeypatch):
    b, bridge, _ = body()
    b.observe = lambda: {}
    seen = {}

    def walk(bridge, goal, policy=None, *, wall=None):
        seen.update(goal=goal, policy=policy, wall=wall)
        return body_walk.Walk(False, "wall")

    monkeypatch.setattr(body_walk, "walk", walk)
    with b.walk_wall(2):
        assert b.walk_to((3, 0, 3)) is False
    assert seen["wall"] == 2
    assert b.log[-1]["why"] == "wall"


def test_pillar_to_spends_at_most_n_of_the_item_the_rest_is_reserved(monkeypatch):
    b, log = walking(monkeypatch)
    b._set_inventory([{"slot": 0, "item": "minecraft:dirt", "count": 10}])
    own, other = (0, 5, 0), (1, 5, 0)
    b.protected_positions = (own, other)
    assert b.pillar_to((0, 6, 0), "minecraft:dirt", 4) is True
    assert log.goal == jobs_client.stand_on((0, 6, 0))
    assert log.policy["reserve"] == {"minecraft:dirt": 6}  # held 10, at most 4 may go
    assert log.policy["protected"] == [[0, 5, 0], [1, 5, 0]]
    assert not any(key in log.policy for key in REMOVED_KEYS)
    assert b.protected_positions == (own, other)  # untouched
    # held fewer than asked: nothing to keep back
    b.pillar_to((0, 6, 0), "minecraft:dirt", 40)
    assert "reserve" not in log.policy


def test_pillar_to_a_released_cell_places_exactly_the_item_there(monkeypatch):
    # The build's own block put under the body in its own template cell (build_runner
    # _climb_out): the one cell is open to the pillar, the item is the template's
    # block, never scaffolding or a temporary swapped in for it.
    b, log = walking(monkeypatch)
    b._set_inventory([{"slot": 0, "item": "minecraft:oak_planks", "count": 3}])
    own, other = (0, 5, 0), (1, 5, 0)
    b.protected_positions = (own, other)
    b.temporary_ok = frozenset({"minecraft:dirt", "minecraft:scaffolding"})
    assert b.pillar_to((0, 6, 0), "minecraft:oak_planks", 1, release=own)
    assert log.policy["protected"] == [[1, 5, 0]]
    assert log.policy["reserve"] == {"minecraft:oak_planks": 2}
    assert own in b.protected_positions  # released for this one walk only


# --- reading the map -------------------------------------------------------------


def test_roof_support_top_is_not_visible_from_recorded_floor_height():
    b, _, memory = body()
    b._obs["body"]["position"] = [-19.5, 65.0, 59.31]
    target, support = (-18, 67, 58), (-18, 66, 58)
    memory.cells[support] = {"block": "minecraft:oak_planks", "collision_boxes": [FULL]}
    assert not b.can_place_here(target, 4.5)


def _wall_beside_target():
    """A plank placed at (1, 0, 2); the next wall cell (1, 0, 3) shows the floor's top
    face past it to a body at (0, 0, 0), but the ray to the cell's centre runs through
    the plank (run 20261119T225430670386Z: 119 walks to cells the server accepted)."""
    b, _, memory = body()
    plank = {"block": "minecraft:oak_planks", "collision_boxes": [FULL]}
    memory.cells[(1, 0, 2)] = plank
    b.precise_stance = True
    return b, (1, 0, 3)


def test_a_cell_whose_centre_is_hidden_is_placed_from_a_visible_support_face():
    b, target = _wall_beside_target()
    assert not cb.interacts(b._cells_now(), (0, 0, 0), target, 4.5)  # the old test
    assert b.can_place_here(target, 4.5)


def test_placement_sight_keeps_the_required_support_face():
    # a log along x hangs on its x neighbours only: the floor under it is no face
    b, target = _wall_beside_target()
    beside = {(0, 0, 3), (2, 0, 3)}
    assert not b.can_place_here(target, 4.5, beside)


def test_placement_needs_a_click_that_gives_the_requested_state():
    """Sight alone sent the body where only the wrong half of a face showed: 20 of
    28 wrong_state failures in run 20261120T083111010944Z were stairs and slabs."""
    b, _, _ = body()
    b.precise_stance = True
    assert b.can_place_here(ON_FLOOR, 4.5, None, BOTTOM_SLAB)
    assert not b.can_place_here(ON_FLOOR, 4.5, None, TOP_SLAB)


def test_placement_sight_uses_the_real_eye_not_the_stance_centre():
    b, _, memory = body()
    target = (5, 1, 0)  # on a plank 4.6 from the cell centre's eye
    plank = {"block": "minecraft:oak_planks", "collision_boxes": [FULL]}
    memory.cells[(5, 0, 0)] = plank
    b._obs["body"]["position"] = [0.5, 0.0, 0.5]
    assert not b.can_place_here(target, 4.5)
    b._obs["body"]["position"] = [0.99, 0.0, 0.5]  # same cell, its near edge
    assert b.can_place_here(target, 4.5)


def test_find_blocks_reads_a_pathing_grid_view_by_palette(tmp_path):
    from mclab.pathing_grid import PathingGrid

    grid = PathingGrid()
    stone = {"block": "minecraft:stone", "collision_boxes": [FULL]}
    log = {"block": "minecraft:oak_log", "collision_boxes": [FULL]}
    for pos, cell in (((1, 2, 3), log), ((-20, 64, 5), log), ((0, 0, 0), stone)):
        grid.put(pos, grid.state_id(cell), grid.provenance_id(1, "s", 0))
    air = {"block": "minecraft:air", "collision_boxes": []}
    for pos in ((1, 3, 3), (-20, 65, 5)):  # an open face on each log
        grid.put(pos, grid.state_id(air), grid.provenance_id(1, "s", 0))
    buried = {(x, y, z) for x in (4, 5, 6) for y in (4, 5, 6) for z in (4, 5, 6)}
    for pos in buried:  # the middle one has no open face
        grid.put(pos, grid.state_id(log), grid.provenance_id(1, "s", 0))
    b, _, memory = body()
    memory.cells = grid.view()
    found = b.find_blocks("minecraft:oak_log")
    assert (5, 5, 5) not in found
    assert {(-20, 64, 5), (1, 2, 3)} <= set(found) < buried | {(-20, 64, 5), (1, 2, 3)}


def test_a_bounded_scan_reads_only_the_sections_near_its_centres():
    # Iron run 20261112T184523101728Z: late in the run a stone scan listed every
    # stone cell of 2,040 sections (0.6-1.1 s of silence a call, part of all three
    # standstills) before the gather kept the few within 24 blocks of home.
    from mclab.pathing_grid import PathingGrid

    grid = PathingGrid()
    stone = {"block": "minecraft:stone", "collision_boxes": [FULL]}
    cells = [(0, 0, 0), (20, 5, -20), (40, 0, 0), (0, 40, 0), (-200, 0, 300)]
    for pos in cells:
        grid.put(pos, grid.state_id(stone), grid.provenance_id(1, "s", 0))
    b, _, memory = body()
    memory.cells = grid.view()
    assert set(b.find_all("minecraft:stone")) == set(cells)
    near = b.find_all("minecraft:stone", [((0, 0, 0), 24.0)])
    # whole sections: a cell just past the radius may come back, a far one never
    assert {(0, 0, 0), (20, 5, -20)} <= set(near) <= set(cells[:3])
    two = b.find_all("minecraft:stone", [((0, 0, 0), 24.0), ((-200, 0, 300), 2.0)])
    assert (-200, 0, 300) in two and (0, 40, 0) not in two
    read = []
    scan = b._scan
    b._scan = lambda block, within=None: read.append(within) or scan(block, within)
    b.find_blocks("minecraft:stone", within=[((0, 0, 0), 24.0)])
    assert read == [[((0, 0, 0), 24.0)]]


def _eye(node):
    return (node[0] + 0.5, node[1] + cb.EYE_HEIGHT, node[2] + 0.5)


def _sees(cells, node, target, scaffold=False):
    return cb.places_from(cells, _eye(node), node, target, 4.5, scaffold=scaffold)


def test_a_stance_must_see_a_face_of_a_solid_neighbour():
    solid = {"block": "minecraft:oak_planks", "collision_boxes": [[0, 0, 0, 1, 1, 1]]}
    lattice = {"block": "minecraft:scaffolding", "collision_boxes": []}
    target = (5, 69, 5)
    cells = {(4, 69, 5): solid}  # the neighbour west of the target

    assert _sees(cells, (6, 66, 5), target)  # east of it: sees its east face
    assert not _sees(cells, (3, 66, 5), target)  # west of it: sees its back
    assert not _sees({(5, 69, 4): lattice}, (5, 66, 3), target)
    assert _sees({(5, 69, 4): lattice}, (5, 66, 6), target)  # scaffolding counts
    # the top of a scaffolding column is reached from the ground beside it
    assert _sees({(5, 68, 5): lattice}, (7, 66, 5), target, scaffold=True)
    # only when placing scaffolding itself; a plank cannot extend scaffolding sideways
    assert not _sees({(5, 68, 5): lattice}, (7, 66, 5), target)


def test_a_face_hidden_behind_a_wall_does_not_make_a_stance():
    solid = {"block": "minecraft:oak_planks", "collision_boxes": [[0, 0, 0, 1, 1, 1]]}
    target = (0, 1, 0)  # inside corner: floor below, walls west... seen past a wall
    cells = {(0, 0, 0): solid}  # the floor block under the target
    far = (3, 1, 3)

    assert _sees(cells, far, target)
    cells[(1, 1, 1)] = cells[(1, 2, 1)] = cells[(2, 2, 2)] = cells[(1, 1, 0)] = solid
    cells[(0, 1, 1)] = cells[(1, 2, 0)] = cells[(0, 2, 1)] = solid
    assert not _sees(cells, far, target)


LATTICE = {"block": "minecraft:scaffolding", "collision_boxes": []}


def test_a_bridge_block_is_placed_from_on_top_of_the_tower_beside_it():
    # On top of a tower the side face toward the next cell is under the feet; the
    # top face, clicked not sneaking along the heading, extends the run sideways
    # (vanilla ScaffoldingBlockItem; BodyBuild's bridge sources).
    tower = {(0, y, 0): LATTICE for y in range(6)}
    assert _sees(tower, (0, 6, 0), (1, 5, 0), scaffold=True)
    assert not _sees(tower, (0, 6, 0), (1, 5, 0))  # a plank needs that side face
    bridge = {**tower, (1, 5, 0): LATTICE}
    assert _sees(bridge, (0, 6, 0), (2, 5, 0), scaffold=True)  # past the run
    assert _sees(bridge, (1, 6, 0), (1, 5, 1), scaffold=True)  # an L turn
    assert not _sees(tower, (0, 6, 0), (8, 5, 0), scaffold=True)  # out of reach


def test_tall_scaffolding_column_is_placed_onto_from_the_ground():
    b, _, _ = body()
    scaff = {
        "block": "minecraft:scaffolding",
        "fluid": "minecraft:empty",
        "collision_boxes": [[0, 0.875, 0, 1, 1, 1]],
    }
    air = {"block": "minecraft:air", "fluid": "minecraft:empty", "collision_boxes": []}
    stone = {
        "block": "minecraft:stone",
        "fluid": "minecraft:empty",
        "collision_boxes": [[0, 0, 0, 1, 1, 1]],
    }
    cells = {}
    for x in range(-4, 5):
        for z in range(-4, 5):
            cells[(x, -1, z)] = stone
            for y in range(0, 13):
                cells[(x, y, z)] = air
    for y in range(0, 10):
        cells[(0, y, 0)] = scaff
    b._cells_now = lambda: cells
    b.precise_stance = True
    b.placing_scaffold = True
    b._obs["body"]["position"] = [2.5, 0.0, 0.5]
    assert b.can_place_here((0, 10, 0), 4.5)


def test_scaffold_top_supports_feet_but_the_column_is_not_a_stance():
    air = {"block": "minecraft:air", "fluid": "minecraft:empty", "collision_boxes": []}
    cells = {
        (0, 0, 0): {
            "block": "minecraft:scaffolding",
            "fluid": "minecraft:empty",
            "collision_boxes": [[0, 0.875, 0, 1, 1, 1]],
        },
        (0, 1, 0): air,
        (0, 2, 0): air,
    }
    assert cb.standable(cells, (0, 1, 0))
    assert not cb.standable(cells, (0, 0, 0))


def test_companion_world_restores_the_lab_on_keyboard_interrupt(monkeypatch):
    from mclab import natural_world

    order = []
    ctx = __import__("contextlib").contextmanager

    @ctx
    def fake_world(seed):
        order.append("switch")
        try:
            yield
        finally:
            order.append("restore")

    monkeypatch.setattr(natural_world, "natural_world", fake_world)
    monkeypatch.setattr(natural_world, "restore", lambda seed: order.append("copy"))
    monkeypatch.setattr(natural_world, "start", lambda: order.append("start"))
    with pytest.raises(KeyboardInterrupt), cb.companion_world(1337):
        raise KeyboardInterrupt
    assert order == ["switch", "copy", "restore", "start"]


def test_find_blocks_skips_protected_ground():
    b, _, memory = body()
    dirt = {"block": "minecraft:dirt", "collision_boxes": [FULL]}
    air = {"block": "minecraft:air", "collision_boxes": []}
    memory.cells = {(0, 0, 0): dirt, (0, 1, 0): air, (9, 0, 0): dirt, (9, 1, 0): air}
    b._scan = lambda block, within=None: [(0, 0, 0), (9, 0, 0)]
    b.protected_positions = ((0, 0, 0),)
    assert b.find_blocks("minecraft:dirt") == [(9, 0, 0)]


def test_stand_height_uses_confirmed_placements_before_the_sensor_catches_up():
    b, _, _ = body()
    b._remember((1, 0, 0), "minecraft:dirt")
    assert b._stand_y(1, 1, 0) == 1


def test_a_placed_torch_or_trapdoor_does_not_make_the_cell_above_standable():
    # Run 20261117T003035144857Z: the overlay gave every placed block a full cube.
    b, _, _ = body()
    b._remember((1, 0, 0), "minecraft:torch", None, [])
    b._remember((3, 0, 0), "minecraft:oak_trapdoor", None, [[0, 0, 0, 1, 0.1875, 1]])
    b._remember((5, 0, 0), "minecraft:dirt", None, [[0, 0, 0, 1, 1, 1]])
    assert b._stand_y(1, 1, 0) != 1
    assert b._stand_y(5, 1, 0) == 1
    cells = b._cells_now()
    assert cells[(1, 0, 0)]["collision_boxes"] == []
    assert cells[(3, 0, 0)]["collision_boxes"] == [[0, 0, 0, 1, 0.1875, 1]]
    assert not cb.standable(cells, (1, 1, 0))


def test_stand_height_does_not_snap_up_onto_an_overhang():
    # Run 20261117T011432772067Z: the ground under a tree's leaves became a
    # canopy-top goal 3 up; a solid hillside still snaps up.
    b, _, _ = body()

    def column(x, *states):
        for y, state in enumerate(states):
            boxes = [] if state == "air" else [[0, 0, 0, 1, 1, 1]]
            b._remember((x, y, 0), f"minecraft:{state}", None, boxes)

    column(7, "dirt", "oak_leaves", "air", "oak_leaves", "air", "air")
    column(9, "dirt", "dirt", "dirt", "dirt", "air", "air")
    assert b._stand_y(7, 1, 0) is None  # no stance under the leaves, none up on them
    assert b._stand_y(9, 1, 0) == 4
    # one step up onto a lone leaf over a pond is no stance either (run
    # 20261117T033515924527Z); a step onto a block that rests on the ground is
    column(11, "air", "air", "oak_leaves", "air", "air")
    column(13, "dirt", "dirt", "air", "air")
    assert b._stand_y(11, 2, 0) is None  # not up onto the leaf
    assert b._stand_y(13, 1, 0) == 2


def test_overlay_without_boxes_prefers_the_sensed_cell_of_the_same_block():
    b, _, _ = body()
    thin = [[0, 0, 0, 1, 0.1875, 1]]
    sensed = {"block": "minecraft:oak_trapdoor", "collision_boxes": thin}
    b.memory.cells[(3, 0, 0)] = sensed
    b._remember((3, 0, 0), "minecraft:oak_trapdoor[half=bottom]")
    assert b._cells_now()[(3, 0, 0)]["collision_boxes"] == thin


def test_a_placed_cell_stays_a_placing_target_only_while_it_takes_a_block():
    b, _, _ = body()
    b.precise_stance = True
    assert b._placing((3, 0, 3))
    b._remember((3, 0, 3), "minecraft:oak_planks", None, [[0, 0, 0, 1, 1, 1]])
    assert not b._placing((3, 0, 3))
    b.precise_stance = False
    assert not b._placing((4, 0, 4))


def test_free_slots_and_can_hold_come_from_the_per_slot_rows():
    b, _, _ = body()
    full = [{"slot": i, "item": "minecraft:dirt", "count": 64} for i in range(36)]
    b._set_inventory(full)
    assert b.free_slots() == 0 and not b.can_hold("minecraft:cobblestone")
    assert not b.can_hold("minecraft:dirt")  # every dirt stack is full
    b._set_inventory(full[:35] + [{"slot": 35, "item": "minecraft:dirt", "count": 10}])
    assert b.can_hold("minecraft:dirt") and not b.can_hold("minecraft:stone")
    helmet = {"slot": 36, "item": "minecraft:iron_helmet", "count": 1}
    b._set_inventory(full[:30] + [helmet])
    assert b.free_slots() == 6 and b.can_hold("minecraft:stone")  # armour is no slot


def test_position_of_a_dead_body_raises_bodydied():
    from mclab.progress_watch import BodyDied

    b, _, _ = body()
    b._obs = {"tick": 5, "body": {"food": 17}}  # a dead body reports no position
    with pytest.raises(BodyDied):
        b.position()


def test_inventory_and_food_read_state_not_policy(monkeypatch):
    b, bridge, _ = body()
    dirt = {"slot": 0, "item": "minecraft:dirt", "count": 2}
    stone = {"slot": 1, "item": "minecraft:dirt", "count": 3}
    state = {"tick": 100, "body": {"inventory": [dirt, stone], "food": 14}}
    bridge.state = lambda: state
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda client: pytest.fail("inventory()/food() must not call /policy"),
    )
    assert b.inventory() == {"minecraft:dirt": 5}
    assert b.food() == 14
    assert b.free_slots() == 34
    state["body"]["inventory"] = []  # emptied: still a read, not a fallback
    assert b.inventory() == {}


def _crafted_then_state(state_tick: int):
    """A craft done at server tick 190, then an inventory() read of a /state
    stamped ``state_tick`` that still holds the logs the craft used up."""
    b, bridge, _ = body()
    logs = [{"slot": 0, "item": "minecraft:birch_log", "count": 3}]
    planks = [{"slot": 0, "item": "minecraft:birch_planks", "count": 12}]
    bridge.state = lambda: {"tick": state_tick, "body": {"inventory": logs}}
    bridge.tick = 190
    bridge.reply["craft"] = ("done", {"inventory": planks})
    assert b.craft("minecraft:birch_planks", 3).ok
    return b


def test_a_state_stamped_with_the_ops_own_tick_predates_the_op():
    """The body runs ops at the start of a tick, before the server bumps its tick
    count, so a craft reports tick 190 while the /state stamped 190 was published
    at the end of the tick before it. Run 20261122T142224546926Z replanned from that
    snapshot and crafted planks again from logs it no longer held."""
    b = _crafted_then_state(190)
    assert b.inventory() == {"minecraft:birch_planks": 12}


def test_a_later_state_replaces_the_op_inventory():
    """A tick later the /state is the truth (the op result predates the pickup of
    its own drop)."""
    b = _crafted_then_state(191)
    assert b.inventory() == {"minecraft:birch_log": 3}


def test_an_observation_older_than_the_op_does_not_replace_it(monkeypatch):
    b, bridge, _ = body()
    bridge.tick = 190
    bridge.reply["craft"] = (
        "done",
        {"inventory": [{"slot": 0, "item": "minecraft:stick", "count": 4}]},
    )
    assert b.craft("minecraft:stick", 1).ok
    obs = {"tick": 190, "body": {"position": [0.5, 0.0, 0.5], "inventory": []}}
    monkeypatch.setattr(cb, "policy_state", lambda _bridge: obs)
    b.observe()
    assert b._inv == {"minecraft:stick": 4}
    obs["tick"] = 191
    b.observe()
    assert b._inv == {}


def test_no_body_or_session_takes_a_switch_for_a_movement_ability():
    for call in (cb.CompanionBody, cb.start_session):
        names = set(inspect.signature(call).parameters)
        assert not names & {"movement_policy", "terrain_policy", "dig"}, call


def test_entities_read_state_not_policy(monkeypatch):
    b, bridge, _ = body()
    cow = {"uuid": "u1", "type": "minecraft:cow", "position": [1.0, 0.0, 2.0]}
    bridge.state = lambda: {"tick": 100, "visible_entities": [cow]}
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda client: pytest.fail("entities() must not call /policy"),
    )
    assert b.entities() == [cow]


def test_the_water_plug_is_told_what_the_build_still_needs(monkeypatch):
    # Run 20261121T180806599463Z: the body's plug spent 21 of the house's cobblestone
    # on site-prep water and the foundation ran short.
    b, bridge, _ = body()
    cobble = "minecraft:cobblestone"
    built = set()
    monkeypatch.setattr(
        b, "world", lambda *p: cobble if p in built else "minecraft:air"
    )
    bridge.reply["break_block"] = ("done", {})
    b.break_block((9, 0, 9))
    assert [op for op, _ in bridge.sent] == ["break_block"]  # no build: no keep

    b.build_cells = {(0, 0, 0): cobble, (1, 0, 0): cobble}
    b.sync_plug_keep()
    b.break_block((9, 0, 9))
    keeps = [f for op, f in bridge.sent if op == "plug_keep"]
    assert keeps == [{"items": {cobble: 2}}]  # sent once, unchanged since

    built.add((0, 0, 0))
    b.place_block((5, 0, 5), "minecraft:dirt", "minecraft:dirt")
    keeps = [f for op, f in bridge.sent if op == "plug_keep"]
    assert keeps[-1] == {"items": {cobble: 1}}
    assert bridge.sent[-2][0] == "plug_keep" and bridge.sent[-1][0] == "place_block"


def test_a_prop_may_be_a_solid_block_while_the_build_steps_on_scaffolding_only(
    monkeypatch,
):
    # Run 20261121T222050257793Z: two hoppers facing each other each need a block
    # to click against. Scaffolding with a rail under it does not place, and under
    # scaffold_only the dirt held was no temporary, so both were skipped. A prop is
    # put down and taken back in the same placement: nothing is left behind.
    from mclab import temporary_blocks as tb
    from mclab.companion_jobs import load_vanilla_pack

    b, _, _ = body()
    held = {"minecraft:scaffolding": 64, "minecraft:dirt": 2}
    monkeypatch.setattr(b, "inventory", lambda: held)
    monkeypatch.setattr(b, "world", lambda *p: "minecraft:air")
    b.build_cells = {}
    b.temporary_ok = tb.eligible(load_vanilla_pack())
    b.scaffold_only = True
    assert b.temporary_items(scaffolding=False) == []
    assert b.temporary_items(scaffolding=False, prop=True) == ["minecraft:dirt"]


def test_plug_keep_is_a_body_op():
    from mclab.bridge import BODY_OPS

    assert "plug_keep" in BODY_OPS


def test_every_op_the_companion_sends_is_routed_to_the_body_mod():
    # An op missing from BODY_OPS goes to /lab/admin, which the play server (no
    # mcb-lab) refuses: the first armed fight on play would have raised.
    import re
    from pathlib import Path

    from mclab.bridge import BODY_OPS

    source = Path(cb.__file__).read_text(encoding="utf-8")
    sent = set(re.findall(r'self\.op\(\s*"(\w+)"', source))
    assert {"fight", "escape", "attack_entity", "break_block"} <= sent
    assert sent - BODY_OPS == set()


def test_a_hurt_body_eats_its_most_filling_food(monkeypatch):
    from mclab import build_runner as br

    b, _, _ = body()
    eaten = []
    monkeypatch.setattr(
        b, "eat", lambda item=None: eaten.append(item) or br.Result(True)
    )
    monkeypatch.setattr(
        b, "inventory", lambda: {"minecraft:bread": 2, "minecraft:cooked_beef": 1}
    )
    b.foods = {
        "minecraft:bread": {"nutrition": 5},
        "minecraft:cooked_beef": {"nutrition": 8},
    }
    monkeypatch.setattr(b, "food", lambda: 17)
    monkeypatch.setattr(b, "health", lambda: 20.0)
    assert not b.eat_when_needed() and not eaten  # not hurt
    monkeypatch.setattr(b, "health", lambda: 9.0)
    assert b.eat_when_needed() and eaten == ["minecraft:cooked_beef"]
    eaten.clear()
    monkeypatch.setattr(b, "food", lambda: 18)
    assert not b.eat_when_needed()  # hurt, but full enough to regenerate
    monkeypatch.setattr(b, "health", lambda: 20.0)
    monkeypatch.setattr(b, "food", lambda: 14)
    assert b.eat_when_needed() and eaten == ["minecraft:cooked_beef"]  # hungry
    monkeypatch.setattr(b, "food", lambda: 20)
    assert not b.eat_when_needed()  # full: cannot eat


# --- walk_to_drop and collect_drops ------------------------------------------------


def test_pickup_distance_uses_the_pose_across_a_cell_boundary():
    b, _, _ = body()
    b._obs["body"]["position"] = [88.721, 63.0, -59.677]

    assert b.drop_within_pickup_range((88.291, 63.382, -60.021))
    assert not b.drop_within_pickup_range((88.291, 63.382, -61.021))
    assert not b.drop_within_pickup_range((88.291, 62.0, -60.021))


def test_drop_pickup_does_not_snap_a_nearby_item_onto_a_tree_canopy(monkeypatch):
    b, _, _ = body()
    b._obs["body"]["position"] = [64.7, 72.0, -67.5]
    monkeypatch.setattr(b, "_stand_y", lambda *args: 76)
    monkeypatch.setattr(
        b, "walk_to", lambda *a, **k: (_ for _ in ()).throw(AssertionError)
    )
    assert b.walk_to_drop((63, 73, -66), 0.8) is False


def test_drop_pickup_still_walks_to_a_nearby_ground_stance(monkeypatch):
    b, _, _ = body()
    monkeypatch.setattr(b, "_stand_y", lambda *args: 1)
    walks = []
    monkeypatch.setattr(b, "walk_to", lambda pos, r: walks.append((pos, r)) or True)
    assert b.walk_to_drop((2, 1, 0), 0.8)
    assert walks == [((2, 1, 0), 0.8)]


def test_drop_pickup_defers_an_item_still_falling_instead_of_giving_up(monkeypatch):
    b, _, _ = body()
    b._obs["body"]["position"] = [0.5, 70.0, 0.5]
    monkeypatch.setattr(b, "_stand_y", lambda *args: 70)  # ground 5 below the log
    monkeypatch.setattr(
        b, "walk_to", lambda *a, **k: (_ for _ in ()).throw(AssertionError)
    )
    assert b.walk_to_drop((1, 75, 0), 0.8) is None  # not False: retry once it lands


def _pit(b, x: int, floor: int, top: int) -> None:
    """Column ``x`` at z 0: a stone floor at ``floor``, air up to ``top``."""
    b._remember((x, floor, 0), "minecraft:stone", None, [[0, 0, 0, 1, 1, 1]])
    for y in range(floor + 1, top + 1):
        b._remember((x, y, 0), "minecraft:air", None, [])


def test_stand_height_is_none_over_a_drop_deeper_than_the_search():
    b, _, _ = body()
    _pit(b, 1, -8, 10)  # stands at -7: 10 below 3, past STAND_SEARCH
    assert b._stand_y(1, 3, 0) is None
    assert b._stand_y(1, -5, 0) == -7


def test_walk_to_keeps_the_named_height_where_no_stance_is_known(monkeypatch):
    b, log = walking(monkeypatch)
    _pit(b, 1, -20, 40)
    b.walk_to((1, 20, 0), 0.5)
    assert log.goal == jobs_client.stand_on((1, 20, 0))


def test_drop_pickup_never_builds_up_to_an_item_over_a_deep_pit(monkeypatch):
    # Scaffold course 20261206T045758965375Z leg 7: a stack last seen mid-fall 7 over
    # the pit floor had no stance within the search, the stance fell back to the item's
    # own cell, and the walk pillared 4 scaffolding up into the air. A player waits for
    # it to land.
    b, _, _ = body()
    _pit(b, 1, -5, 10)
    monkeypatch.setattr(
        b, "walk_to", lambda *a, **k: (_ for _ in ()).throw(AssertionError)
    )
    assert b.walk_to_drop((1, 3, 0), 0.8) is None


def test_a_remembered_stack_over_a_deep_pit_is_forgotten_not_walked_to(monkeypatch):
    b, _, _ = body()
    _pit(b, 2, -5, 10)
    monkeypatch.setattr(b, "wait_ticks", lambda n: None)
    views = iter([[_item("m", 3.0, x=2.5)]])  # seen mid-fall, then merged away
    monkeypatch.setattr(b, "entities", lambda: next(views, []))
    monkeypatch.setattr(
        b, "walk_to", lambda *a, **k: (_ for _ in ()).throw(AssertionError)
    )
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert "m" not in b._known_drops


def test_drop_pickup_notes_why_it_did_not_walk(monkeypatch):
    b, bridge, _ = body()
    notes = []
    bridge.record = lambda kind, data: notes.append((kind, data["gather"]))
    b._obs["body"]["position"] = [0.5, 70.0, 0.5]
    monkeypatch.setattr(b, "_stand_y", lambda *args: 70)
    assert b.walk_to_drop((1, 75, 0), 0.8) is None
    assert b.walk_to_drop((1, 70 + 6, 0), 0.8) is None
    monkeypatch.setattr(b, "_stand_y", lambda *args: 80)  # out of reach, 10 up
    assert b.walk_to_drop((1, 80, 0), 0.8) is False
    assert [gather for _, gather in notes] == [
        "drop_falling",
        "drop_falling",
        "drop_out_of_reach",
    ]


def test_drops_seen_once_are_collected_even_when_out_of_sight_from_the_pit(monkeypatch):
    # Scaffold course 20261118T013316689139Z: from the pit floor a stack on its
    # steps, three up, was neither in sight nor within two blocks of height;
    # 3 of 64 scaffolding were left behind.
    b, _, _ = body()
    pos = [0.5, 0.0, 0.5]
    monkeypatch.setattr(b, "position", lambda: tuple(pos))
    monkeypatch.setattr(b, "wait_ticks", lambda n: None)
    floor = {"uuid": "a", "item": "minecraft:scaffolding", "position": [2.5, 0.0, 0.5]}
    step = {"uuid": "b", "item": "minecraft:scaffolding", "position": [4.5, 3.0, 0.5]}
    held = {"a", "b"}
    # The step stack is seen only from the rim, before the body goes down.
    views = iter([[floor, step]])
    monkeypatch.setattr(
        b,
        "entities",
        lambda: [e for e in next(views, [floor]) if e["uuid"] in held],
    )
    walked = []

    def walk(cell, radius):
        walked.append(cell)
        pos[:] = [cell[0] + 0.5, cell[1], cell[2] + 0.5]
        held.discard("a" if cell[0] == 2 else "b")
        return True

    monkeypatch.setattr(b, "walk_to_drop", walk)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert walked == [(2, 0, 0), (4, 3, 0)]


def test_drops_seen_in_an_earlier_collect_are_still_collected(monkeypatch):
    # Scaffold course 20261118T014026041814Z: the take-down calls collect_drops once per
    # round; standing on the pit's steps the floor was out of sight and 4 were left.
    b, _, _ = body()
    pos = [0.5, 0.0, 0.5]
    monkeypatch.setattr(b, "position", lambda: tuple(pos))
    monkeypatch.setattr(b, "wait_ticks", lambda n: None)
    far = {"uuid": "f", "item": "minecraft:scaffolding", "position": [6.5, 0.0, 0.5]}
    views = iter([[far], [far]])  # in view while the drop wait looks, then gone
    monkeypatch.setattr(b, "entities", lambda: next(views, []))
    walked = []

    def walk(cell, radius):
        walked.append(cell)
        if len(walked) == 1:
            return False  # the first try is cut short
        pos[:] = [cell[0] + 0.5, cell[1], cell[2] + 0.5]
        return True

    monkeypatch.setattr(b, "walk_to_drop", walk)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert walked == [(6, 0, 0), (6, 0, 0)]
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert len(walked) == 2  # reached and not seen there: gone


def test_a_remembered_drop_last_seen_falling_is_forgotten_not_waited_on(monkeypatch):
    # Scaffold course 20261118T014508840305Z: a stack remembered mid-fall (or merged
    # into
    # another) used up every pickup of each round, and 17 of 64 were left behind.
    b, _, _ = body()
    pos = [0.5, 0.0, 0.5]
    monkeypatch.setattr(b, "position", lambda: tuple(pos))
    waits = []
    monkeypatch.setattr(b, "wait_ticks", lambda n: waits.append(n))
    ghost = {"uuid": "g", "item": "minecraft:scaffolding", "position": [3.5, 3.0, 0.5]}
    real = {"uuid": "r", "item": "minecraft:scaffolding", "position": [5.5, 0.0, 0.5]}
    views = iter([[ghost]])
    monkeypatch.setattr(
        b, "entities", lambda: next(views, [] if pos[0] == 5.5 else [real])
    )
    walked = []

    def walk(cell, radius):
        if cell == (3, 3, 0):
            return None  # above its ground: "still falling"
        walked.append(cell)
        pos[:] = [cell[0] + 0.5, cell[1], cell[2] + 0.5]
        return True

    monkeypatch.setattr(b, "walk_to_drop", walk)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert walked == [(5, 0, 0)]
    assert len(waits) <= 3  # the drop wait, at most a couple of looks: not 16


def test_a_drop_resting_on_a_rim_edge_is_picked_up_from_beside_it(monkeypatch):
    # Scaffold course 20261118T015734978753Z: an item at a pit's rim rested on the next
    # block's edge; its own cell is over the pit, so it read as falling all leg.
    b, _, _ = body()
    pos = [0.5, 0.0, 0.5]
    monkeypatch.setattr(b, "position", lambda: tuple(pos))
    monkeypatch.setattr(b, "wait_ticks", lambda n: None)
    rim = {"uuid": "r", "item": "minecraft:scaffolding", "position": [3.9, 0.0, 0.5]}
    monkeypatch.setattr(b, "entities", lambda: [] if pos[0] == 4.5 else [rim])
    monkeypatch.setattr(b, "_stand_y", lambda x, y, z: -4 if x == 3 else 0)
    walked = []

    def walk(cell, radius):
        walked.append(cell)
        pos[:] = [cell[0] + 0.5, cell[1], cell[2] + 0.5]
        return True

    monkeypatch.setattr(b, "walk_to", walk)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert walked and walked[-1][0] == 4 and walked[-1][1] == 0


def _item(uuid, y, x=2.5):
    return {"uuid": uuid, "item": "minecraft:dirt", "position": [x, y, 0.5]}


def test_collect_drops_does_not_wait_when_nothing_dropped(monkeypatch):
    # Run 20261119T133618892664Z: 31 blind 40-tick waits (62 s) after breaks.
    b, bridge, _ = body()
    waits, notes = [], []
    monkeypatch.setattr(b, "wait_ticks", waits.append)
    bridge.record = lambda kind, data: notes.append(data)
    monkeypatch.setattr(b, "entities", lambda: [])
    b.collect_drops([(0, 0, 0)])
    assert waits == [] and notes == []


def test_collect_drops_ignores_items_out_of_range(monkeypatch):
    b, _, _ = body()
    waits = []
    monkeypatch.setattr(b, "wait_ticks", waits.append)
    monkeypatch.setattr(b, "entities", lambda: [_item("far", 0.0, x=50.5)])
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert waits == []


def test_collect_drops_stops_waiting_once_the_item_has_landed(monkeypatch):
    b, _, _ = body()
    waits = []
    monkeypatch.setattr(b, "wait_ticks", waits.append)
    heights = iter([3.0, 1.0, 0.0, 0.0, 0.0, 0.0])
    monkeypatch.setattr(b, "entities", lambda: [_item("a", next(heights, 0.0))])
    monkeypatch.setattr(b, "walk_to_drop", lambda cell, r: True)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert 0 < sum(waits) < cb.DROP_WAIT_TICKS


def test_collect_drops_waiting_is_bounded_when_an_item_never_settles(monkeypatch):
    b, _, _ = body()
    waits, y = [], [1000.0]

    def entities():
        y[0] -= 1.0  # falls forever
        return [_item("a", y[0])]

    monkeypatch.setattr(b, "wait_ticks", waits.append)
    monkeypatch.setattr(b, "entities", entities)
    monkeypatch.setattr(b, "walk_to_drop", lambda cell, r: True)
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert sum(waits) <= cb.DROP_WAIT_TICKS + cb.MAX_PICKUPS * 5


def test_collect_drops_stops_when_the_item_was_picked_up_meanwhile(monkeypatch):
    b, _, _ = body()
    waits = []
    monkeypatch.setattr(b, "wait_ticks", waits.append)
    views = iter([[_item("a", 1.0, x=0.9)], []])  # picked up under the body
    monkeypatch.setattr(b, "entities", lambda: next(views, []))
    monkeypatch.setattr(b, "walk_to_drop", pytest.fail)
    b._known_drops = {}
    b.collect_drops([(0, 0, 0)], radius=8.0)
    assert sum(waits) <= 5


def test_placement_sight_uses_the_body_real_eye(monkeypatch):
    # the server clicks from player.getEyePosition(): the body's real position, not
    # its cell centre. Standing at the edge of its cell the body sees a face that the
    # centre does not.
    b, _, _ = body()
    full = [[0, 0, 0, 1, 1, 1]]
    cells = {(1, 0, 0): {"block": "minecraft:dirt", "collision_boxes": full}}
    for y in range(1, 4):
        for x in (0, 1, 2):
            cells.setdefault((x, y, 0), {"block": "minecraft:air"})
    monkeypatch.setattr(b, "_cells_now", lambda: cells)
    target = (2, 0, 0)  # beside the dirt: its east face at x=2 is the only support
    b._obs["body"]["position"] = [1.5, 1.0, 0.5]  # eye at x=1.5: behind that face
    assert not b.sees_placement(target)
    b._obs["body"]["position"] = [2.2, 1.0, 0.5]  # past the plane
    assert b.sees_placement(target)
    assert not b.sees_placement(target, eye=(1.5, 2.62, 0.5))


def test_markers_point_at_the_block_acted_on_and_the_stance_walked_to(monkeypatch):
    from mclab.markers import Markers

    b, log = walking(monkeypatch)
    sent = []
    client = type("C", (), {"send": lambda self, op, **f: sent.append(f)})()
    marks = Markers(client, lambda: True)
    b.markers = marks
    b.bridge.reply["place_block"] = ("done", {"placed": "minecraft:dirt"})
    b.place_block((1, 0, 1), "minecraft:dirt", "minecraft:dirt")
    assert marks.target == (1, 0, 1) and {"target": [1, 0, 1]} in sent
    b.goto_stance((2, 0, 0), 4.5)
    assert marks.target == (2, 0, 0) and {"target": [2, 0, 0]} in sent


# --- ops --------------------------------------------------------------------------


def test_fight_sends_only_the_given_fields_and_waits_long_enough():
    b, bridge, _ = body()
    bridge.reply["fight"] = (
        "done",
        {"kills": 1, "hits": 3, "ticks": 80, "end": "clear"},
    )
    result = b.fight(radius=12, floor=6, max_ticks=200, weapon="minecraft:iron_sword")
    assert result.ok and result.data["kills"] == 1
    assert bridge.sent[-1] == (
        "fight",
        {"radius": 12, "floor": 6, "max_ticks": 200, "weapon": "minecraft:iron_sword"},
    )
    b.fight(
        entity="u-1",
        radius=12,
        floor=6,
        max_ticks=200,
        anchor=(1.5, 64.0, 2.5),
        leash=6,
    )
    assert bridge.sent[-1][1]["anchor"] == [1.5, 64.0, 2.5]
    assert bridge.sent[-1][1]["entity"] == "u-1" and bridge.sent[-1][1]["leash"] == 6
    # the longest fight the body accepts (2400 ticks) must not time out the op
    assert cb.OP_TIMEOUTS["fight"] >= 2400 / 20
    b.fight(radius=12, floor=6, max_ticks=200, tactic={"style": "melee", "crit": True})
    assert bridge.sent[-1][1]["tactic"] == {"style": "melee", "crit": True}


def test_fight_lets_a_player_be_the_target_only_when_commanded():
    b, bridge, _ = body()
    bridge.reply["fight"] = ("done", {"kills": 0, "end": "clear"})
    b.fight(entity="u-1", radius=12, floor=6, max_ticks=200)
    assert "allow_player" not in bridge.sent[-1][1]
    b.fight(entity="u-1", radius=12, floor=6, max_ticks=200, allow_player=False)
    assert "allow_player" not in bridge.sent[-1][1]
    b.fight(entity="u-1", radius=12, floor=6, max_ticks=200, allow_player=True)
    assert bridge.sent[-1][1]["allow_player"] is True


def test_escape_sends_its_fields_and_waits_long_enough():
    b, bridge, _ = body()
    bridge.reply["escape"] = ("done", {"end": "clear", "ticks": 60})
    result = b.escape(radius=24, clear=16, max_ticks=200)
    assert result.ok and result.data["end"] == "clear"
    assert bridge.sent[-1] == ("escape", {"radius": 24, "clear": 16, "max_ticks": 200})
    assert cb.OP_TIMEOUTS["escape"] >= 1200 / 20


def test_wear_asks_the_body_to_dress_and_rows_keep_the_slots():
    b, bridge, _ = body()
    bridge.reply["wear"] = ("done", {"put_on": ["minecraft:iron_chestplate"],
                                     "worn": {"chest": "minecraft:iron_chestplate"},
                                     "armor": 6})  # fmt: skip
    result = b.wear()
    assert result.ok and result.data["armor"] == 6
    assert bridge.sent[-1] == ("wear", {})
    rows = [{"slot": 38, "item": "minecraft:iron_chestplate", "count": 1}]
    b._set_inventory(rows)
    assert b.rows() == rows and b.rows() is not b._rows


def test_drink_and_throw_potion_send_their_fields():
    b, bridge, _ = body()
    bridge.reply["drink"] = ("done", {"potion": "minecraft:healing"})
    assert b.drink("minecraft:healing").ok
    assert bridge.sent[-1] == ("drink", {"potion": "minecraft:healing"})
    bridge.reply["throw_potion"] = ("done", {"flight_ticks": 9})
    at = {"entity": "u-1"}
    assert b.throw_potion("minecraft:harming", at, item="minecraft:splash_potion").ok
    assert bridge.sent[-1] == ("throw_potion", {"potion": "minecraft:harming",
                                                "item": "minecraft:splash_potion",
                                                "at": at})  # fmt: skip
    assert cb.OP_TIMEOUTS["drink"] >= cb.OP_TIMEOUTS["eat"]
    # a consumables choice goes to the op it names
    from mclab.companion_consumables import Use

    bridge.reply["eat"] = ("done", {})
    b.consume(Use("eat", "minecraft:bread", "feed"))
    assert bridge.sent[-1] == ("eat", {"item": "minecraft:bread"})
    b.consume(Use("drink", "minecraft:potion", "heal", potion="minecraft:healing"))
    assert bridge.sent[-1] == ("drink", {"potion": "minecraft:healing"})
    b.consume(Use("throw", "minecraft:splash_potion", "heal",
                  potion="minecraft:healing", at="self"))  # fmt: skip
    assert bridge.sent[-1][1]["at"] == "self"


def test_trial_sends_the_scene_as_given():
    b, bridge, _ = body()
    bridge.reply["trial"] = ("done", {"given": 1, "summoned": []})
    spec = {
        "clear": 24,
        "heal": True,
        "summon": [{"type": "minecraft:pig", "offset": [3, 0, 0]}],
    }
    assert b.trial(**spec).ok
    assert bridge.sent[-1] == ("trial", spec)


def test_arena_ops_send_only_the_fields_given_and_return_the_answer():
    b, bridge, _ = body()
    plan = {"schema": 1, "name": "vault"}
    bridge.reply["arena_build"] = ("done", {"name": "vault", "state": "building"})
    result = b.arena_build(plan, (4, 64, 4), name="v2")
    assert result.ok and result.data["state"] == "building"
    assert bridge.sent[-1] == (
        "arena_build",
        {"plan": plan, "origin": [4, 64, 4], "name": "v2"},
    )
    b.arena_build(plan, [0, 0, 0], dimension="minecraft:the_nether")
    assert bridge.sent[-1] == (
        "arena_build",
        {"plan": plan, "origin": [0, 0, 0], "dimension": "minecraft:the_nether"},
    )
    b.arena_remove("vault")
    assert bridge.sent[-1] == ("arena_remove", {"name": "vault", "restore": False})
    b.arena_remove("vault", restore=True)
    assert bridge.sent[-1] == ("arena_remove", {"name": "vault", "restore": True})
    b.arena_list()
    assert bridge.sent[-1] == ("arena_list", {})
    b.arena_status("vault")
    assert bridge.sent[-1] == ("arena_status", {"name": "vault"})
    b.arena_stop("vault")
    assert bridge.sent[-1] == ("arena_stop", {"name": "vault"})
    waves = [{"mobs": {"minecraft:ravager": 5}, "delay_ticks": 100}]
    b.arena_start("vault", "waves", waves=waves, participants=["Ann"])
    assert bridge.sent[-1] == (
        "arena_start",
        {"name": "vault", "mode": "waves", "waves": waves, "participants": ["Ann"]},
    )
    b.arena_start("vault", "teams", teams={"red": ["A"], "blue": ["B"]})
    assert bridge.sent[-1] == (
        "arena_start",
        {"name": "vault", "mode": "teams", "teams": {"red": ["A"], "blue": ["B"]}},
    )


def test_arena_ops_surface_the_mods_refusals():
    b, bridge, _ = body()
    bridge.reply["arena_start"] = (
        "failed",
        {"reason": "arena_not_ready", "detail": "state is building"},
    )
    result = b.arena_start("vault", "waves", waves=[])
    assert (result.ok, result.reason) == (False, "arena_not_ready")
    assert result.data["detail"] == "state is building"
    bridge.reply["arena_build"] = ("failed", {"reason": "overlap"})
    assert b.arena_build({}, [0, 0, 0]).reason == "overlap"
