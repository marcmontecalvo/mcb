"""The jobs client over a real Bridge whose transport (``_raw``) is a fake server."""

import io
import urllib.error

import pytest

from mclab import bridge, jobs_client
from mclab.jobs_client import JobError
from mclab.paths import write_json

BODY_ONLY = {"bridge_port": 18775, "supervisor_port": 18776, "lab_mod": False}


class FakeServer:
    """Answers /admin posts from ``replies[op](payload) -> [(type, data), ...]``."""

    def __init__(self):
        self.replies: dict = {}
        self.posts: list[dict] = []
        self.events: list[dict] = []
        self.snapshots: dict = {}
        self.index = {"running": [], "finished": []}
        self.tick = 0
        self.team_reply: dict = {"teams": {}}
        self.team_queries: list[str] = []

    def emit(self, kind, data):
        self.tick += 1
        self.events.append(
            {
                "type": kind,
                "tick": self.tick,
                "sequence": len(self.events) + 1,
                "data": data,
            }
        )

    def raw(self, lab, path, payload):
        route, _, query = path.partition("?")
        if payload is not None:
            self.posts.append(payload)
            handler = self.replies.get(payload["op"])
            for kind, data in handler(payload) if handler else []:
                self.emit(kind, {"request_sequence": payload["sequence"], **data})
            return {"status": "queued"}
        if route == "/state":
            return {"state": "idle", "tick": self.tick}
        if route == "/events":
            after = int(query.split("=")[1])
            fresh = [e for e in self.events if e["sequence"] > after]
            return {"events": fresh, "latest_sequence": len(self.events), "gap": False}
        if route == "/teams":
            self.team_queries.append(query)
            if query == "team=ghost":
                raise urllib.error.HTTPError(
                    path, 404, "Not Found", {}, io.BytesIO(b'{"error":"unknown_team"}')
                )
            return self.team_reply
        if route == "/jobs":
            if not query:
                return self.index
            job = query.split("=", 1)[1]
            if job not in self.snapshots:
                raise urllib.error.HTTPError(
                    path, 404, "Not Found", {}, io.BytesIO(b'{"error":"unknown_job"}')
                )
            return self.snapshots[job]
        raise AssertionError(path)


@pytest.fixture
def server(tmp_path, monkeypatch):
    state = tmp_path / "supervisor.json"
    write_json(state, {"launch_id": "play-launch", "token": "private-token-1234567890"})
    monkeypatch.setattr(bridge, "STATE", state)
    monkeypatch.setattr(bridge, "config", lambda: dict(BODY_ONLY))
    client = bridge.Bridge(tmp_path / "events.jsonl")
    client.budget = None
    fake = FakeServer()
    monkeypatch.setattr(client, "_raw", fake.raw)
    fake.bridge = client
    yield fake
    client.close()


def op_posts(server, op):
    return [p for p in server.posts if p["op"] == op]


def test_start_job_posts_the_envelope_and_returns_the_done_data(server):
    server.replies["job_start"] = lambda p: [
        (
            "job_start_done",
            {"job_id": p["job_id"], "kind": p["kind"], "bodies": p["bodies"]},
        )
    ]
    done = jobs_client.start_job(
        server.bridge,
        "j1",
        "script",
        ["a", "b"],
        dimension="minecraft:overworld",
        steps={"a": []},
        hold=True,
    )
    assert done["bodies"] == ["a", "b"] and done["kind"] == "script"
    (sent,) = op_posts(server, "job_start")
    assert sent["schema_version"] == 1 and sent["job_id"] == "j1"
    assert sent["dimension"] == "minecraft:overworld" and sent["hold"] is True
    assert sent["steps"] == {"a": []}


def test_start_job_omits_dimension_when_none(server):
    server.replies["job_start"] = lambda p: [("job_start_done", {})]
    jobs_client.start_job(server.bridge, "j1", "script", ["a"])
    assert "dimension" not in op_posts(server, "job_start")[0]


def test_a_failed_start_raises_with_reason_and_detail(server):
    server.replies["job_start"] = lambda p: [
        ("job_start_failed", {"reason": "body_in_job", "detail": "a is busy"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.start_job(server.bridge, "j1", "script", ["a"])
    assert raised.value.reason == "body_in_job"
    assert raised.value.detail == "a is busy"
    assert "body_in_job" in str(raised.value) and "a is busy" in str(raised.value)


def test_failure_without_detail_still_raises(server):
    server.replies["job_join"] = lambda p: [
        ("job_join_failed", {"reason": "no_running_job"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.join_job(server.bridge, "j1", "a")
    assert raised.value.reason == "no_running_job" and raised.value.detail == ""


def test_join_leave_and_cancel_send_their_fields(server):
    for name in ("join", "leave", "cancel"):
        server.replies[f"job_{name}"] = lambda p, n=name: [
            (f"job_{n}_done", {"job_id": p["job_id"]})
        ]
    jobs_client.join_job(server.bridge, "j1", "a")
    jobs_client.leave_job(server.bridge, "j1", "a")
    jobs_client.cancel_job(server.bridge, "j1", why="done looking")
    jobs_client.cancel_job(server.bridge, "j1")
    assert op_posts(server, "job_join")[0]["body"] == "a"
    assert op_posts(server, "job_leave")[0]["body"] == "a"
    first, second = op_posts(server, "job_cancel")
    assert first["why"] == "done looking" and "why" not in second


def test_stop_names_a_body_and_tells_what_ended(server):
    server.replies["job_stop"] = lambda p: [
        ("job_stop_done", {"body": p["body"], "stopped": "j1", "cancelled": ["j2"]})
    ]
    done = jobs_client.stop_job(server.bridge, "a", why="stop")
    assert done["stopped"] == "j1" and done["cancelled"] == ["j2"]
    jobs_client.stop_job(server.bridge, "a")
    first, second = op_posts(server, "job_stop")
    assert first["body"] == "a" and first["why"] == "stop" and "why" not in second


def test_release_names_the_kept_job_and_tells_its_cells(server):
    server.replies["job_release"] = lambda p: [
        ("job_release_done", {"job_id": p["job_id"], "cells": 40})
    ]
    done = jobs_client.release_job(server.bridge, "house")
    assert done["job_id"] == "house" and done["cells"] == 40
    assert op_posts(server, "job_release")[0]["job_id"] == "house"


def test_releasing_a_job_that_keeps_nothing_raises(server):
    server.replies["job_release"] = lambda p: [
        ("job_release_failed", {"reason": "no_kept_job"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.release_job(server.bridge, "nope")
    assert raised.value.reason == "no_kept_job"


def test_a_rejection_for_the_request_raises(server):
    server.replies["job_cancel"] = lambda p: [("rejected", {"reason": "bad_schema"})]
    with pytest.raises(JobError) as raised:
        jobs_client.cancel_job(server.bridge, "j1")
    assert raised.value.reason == "bad_schema"


def test_a_reply_for_another_request_is_ignored(server):
    server.emit("job_cancel_done", {"request_sequence": 999})
    server.replies["job_cancel"] = lambda p: [
        ("job_cancel_failed", {"reason": "no_running_job"})
    ]
    with pytest.raises(JobError, match="no_running_job"):
        jobs_client.cancel_job(server.bridge, "j1")


def test_no_reply_times_out(server):
    with pytest.raises(TimeoutError):
        jobs_client.cancel_job(server.bridge, "j1", timeout=0.05)


def test_snapshot_and_index_are_returned_as_read(server):
    server.snapshots["j1"] = {"id": "j1", "status": "RUNNING", "state": {}}
    server.index = {"running": ["j1"], "finished": []}
    assert jobs_client.job_snapshot(server.bridge, "j1")["status"] == "RUNNING"
    assert jobs_client.job_index(server.bridge) == {"running": ["j1"], "finished": []}


def test_an_unknown_job_snapshot_raises_unknown_job(server):
    with pytest.raises(JobError) as raised:
        jobs_client.job_snapshot(server.bridge, "nope")
    assert raised.value.reason == "unknown_job"


def test_other_http_errors_pass_through(server, monkeypatch):
    def boom(lab, path, payload):
        raise urllib.error.HTTPError(path, 500, "Boom", {}, io.BytesIO(b"{}"))

    monkeypatch.setattr(server.bridge, "_raw", boom)
    with pytest.raises(urllib.error.HTTPError):
        jobs_client.job_snapshot(server.bridge, "j1")


def test_job_events_returns_only_this_jobs_events_in_order(server):
    server.emit("job_started", {"job_id": "j1", "job_tick": 0, "kind": "script"})
    server.emit("job_started", {"job_id": "j2", "job_tick": 0, "kind": "script"})
    server.emit("job_joined", {"job_id": "j1", "job_tick": 1, "body": "a"})
    server.emit("rejected", {"reason": "body_in_job:j1"})
    server.emit("chat", {"job_id": "j1"})
    found = jobs_client.job_events(server.bridge, "j1")
    assert [e["type"] for e in found] == ["job_started", "job_joined"]
    again = jobs_client.job_events(server.bridge, "j1")
    assert [e["type"] for e in again] == ["job_started", "job_joined"]


def dump_reply(parts, *, drop=None, cells_per_part=2):
    def reply(p):
        events = []
        for k in range(parts):
            if k == drop:
                continue
            events.append(
                (
                    "region_dump_part",
                    {
                        "part": k,
                        "parts": parts,
                        "cells": [[k, 0, i, f"s{k}{i}"] for i in range(cells_per_part)],
                    },
                )
            )
        events.reverse()  # parts may arrive in any order
        events.append(
            (
                "region_dump_done",
                {
                    "box": p["box"],
                    "dimension": "minecraft:overworld",
                    "parts": parts,
                    "cells": parts * cells_per_part,
                    "unloaded": 3,
                    "containers": [
                        {"pos": [1, 2, 3], "contents": {"minecraft:stone": 4}}
                    ],
                },
            )
        )
        return events

    return reply


def test_region_dump_joins_parts_in_part_order(server):
    server.replies["region_dump"] = dump_reply(3)
    got = jobs_client.region_dump(
        server.bridge, [[0, 0, 0], [1, 1, 1]], containers=[[1, 2, 3]], dimension="d"
    )
    assert [c[3] for c in got["cells"]] == ["s00", "s01", "s10", "s11", "s20", "s21"]
    assert got["unloaded"] == 3 and got["box"] == [[0, 0, 0], [1, 1, 1]]
    assert got["dimension"] == "minecraft:overworld"
    assert got["containers"][0]["contents"] == {"minecraft:stone": 4}
    sent = op_posts(server, "region_dump")[0]
    assert sent["containers"] == [[1, 2, 3]] and sent["dimension"] == "d"


def test_region_dump_with_no_parts_and_no_optionals(server):
    server.replies["region_dump"] = dump_reply(0)
    got = jobs_client.region_dump(server.bridge, [[0, 0, 0], [1, 1, 1]])
    assert got["cells"] == []
    sent = op_posts(server, "region_dump")[0]
    assert "containers" not in sent and "dimension" not in sent


def test_a_wide_box_is_cut_into_dumps_the_server_takes():
    box = [[-5, -68, 3], [165, -17, 146]]
    parts = jobs_client.dump_boxes(box)
    size = [[b - a + 1 for a, b in zip(low, high, strict=True)] for low, high in parts]
    volumes = [x * y * z for x, y, z in size]
    assert max(volumes) <= jobs_client.DUMP_CELLS and len(parts) > 1
    assert sum(volumes) == 171 * 52 * 144  # every cell once: none left out
    assert parts[0][0] == box[0] and parts[-1][1] == box[1]
    assert jobs_client.dump_boxes([[0, 0, 0], [1, 1, 1]]) == [[[0, 0, 0], [1, 1, 1]]]


def test_a_wide_region_dump_joins_its_parts(server, monkeypatch):
    def reply(p):
        (x0, y, z), (x1, _, _) = p["box"]
        cells = [[x, y, z, "s"] for x in range(x0, x1 + 1)] + [[9, 9, 9, "chest"]]
        if x0:
            cells.pop()
        return [
            ("region_dump_part", {"part": 0, "parts": 1, "cells": cells}),
            (
                "region_dump_done",
                {
                    "box": p["box"],
                    "dimension": "minecraft:overworld",
                    "parts": 1,
                    "cells": len(cells),
                    "unloaded": 1,
                    "containers": [],
                },
            ),
        ]

    server.replies["region_dump"] = reply
    monkeypatch.setattr(jobs_client, "DUMP_CELLS", 4)
    monkeypatch.setattr(jobs_client.dump_boxes, "__defaults__", (4,))
    box = [[0, 0, 0], [7, 0, 0]]
    got = jobs_client.region_dump(server.bridge, box, containers=[[9, 9, 9]])
    assert [c[0] for c in got["cells"]] == [0, 1, 2, 3, 9, 4, 5, 6, 7]
    assert got["unloaded"] == 2 and got["box"] == box
    assert [p.get("containers") for p in op_posts(server, "region_dump")] == [
        [[9, 9, 9]],
        None,
    ]


def test_region_dump_missing_part_fails_loudly(server):
    server.replies["region_dump"] = dump_reply(3, drop=1)
    with pytest.raises(JobError) as raised:
        jobs_client.region_dump(server.bridge, [[0, 0, 0], [1, 1, 1]])
    assert raised.value.reason == "missing_part" and "1" in raised.value.detail


def test_region_dump_failure_raises(server):
    server.replies["region_dump"] = lambda p: [
        ("region_dump_failed", {"reason": "too_large", "detail": "box"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.region_dump(server.bridge, [[0, 0, 0], [999, 99, 999]])
    assert raised.value.reason == "too_large"


PLAN = {
    "tasks": [{"type": "Gather", "block": "minecraft:oak_log", "count": 1}],
    "missing": [],
    "cost": 4.5,
    "surplus": [["minecraft:oak_planks", 3]],
}


def test_gather_plan_sends_want_and_stock_and_returns_the_plan(server):
    server.replies["gather_plan"] = lambda p: [("gather_plan_done", dict(PLAN))]
    got = jobs_client.gather_plan(
        server.bridge, {"oak_planks": 1}, {"minecraft:coal": 2}
    )
    assert got == PLAN
    sent = op_posts(server, "gather_plan")[0]
    assert sent["want"] == {"oak_planks": 1}
    assert sent["inventory"] == {"minecraft:coal": 2}


def test_gather_plan_without_stock_sends_none(server):
    server.replies["gather_plan"] = lambda p: [("gather_plan_done", dict(PLAN))]
    jobs_client.gather_plan(server.bridge, {"oak_planks": 1})
    assert "inventory" not in op_posts(server, "gather_plan")[0]


def test_gather_plan_refusal_raises(server):
    server.replies["gather_plan"] = lambda p: [
        ("gather_plan_failed", {"reason": "bad_request", "detail": "want"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.gather_plan(server.bridge, {})
    assert raised.value.reason == "bad_request" and raised.value.detail == "want"


HOME = {"name": "home", "kind": "home", "position": [0, 64, 0], "provenance": "spawn"}


def test_places_returns_the_bodys_places(server):
    server.replies["places"] = lambda p: [("places_done", {"places": [HOME]})]
    assert jobs_client.places(server.bridge) == [HOME]
    assert op_posts(server, "places")


def test_place_set_names_the_given_cell_or_leaves_it_to_the_body(server):
    mine = {**HOME, "name": "mine", "kind": "place", "provenance": "named"}
    server.replies["place_set"] = lambda p: [("place_set_done", {"place": mine})]
    assert jobs_client.place_set(server.bridge, "mine", [1, 2, 3]) == mine
    jobs_client.place_set(server.bridge, "mine")
    first, second = op_posts(server, "place_set")
    assert first["name"] == "mine" and first["pos"] == [1, 2, 3]
    assert "pos" not in second


def test_place_remove_says_whether_there_was_one(server):
    server.replies["place_remove"] = lambda p: [
        ("place_remove_done", {"removed": True})
    ]
    assert jobs_client.place_remove(server.bridge, "mine") is True
    assert op_posts(server, "place_remove")[0]["name"] == "mine"


def test_place_refusal_raises(server):
    server.replies["place_set"] = lambda p: [
        ("place_set_failed", {"reason": "bad_request", "detail": "name"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.place_set(server.bridge, "")
    assert raised.value.reason == "bad_request"


def test_teams_reads_all_one_team_or_a_bots(server):
    server.team_reply = {"teams": {"red": {"members": ["Alex"]}}}
    assert jobs_client.teams(server.bridge)["teams"]["red"]["members"] == ["Alex"]
    jobs_client.teams(server.bridge, team="red")
    jobs_client.teams(server.bridge, bot="Al ex")
    assert server.team_queries == ["", "team=red", "bot=Al%20ex"]


def test_teams_unknown_team_raises(server):
    with pytest.raises(JobError) as raised:
        jobs_client.teams(server.bridge, team="ghost")
    assert raised.value.reason == "unknown_team"


def test_team_set_sends_only_what_it_was_given_and_returns_the_snapshot(server):
    snap = {"arena": "pit", "teams": {"red": {}}}
    server.replies["team_set"] = lambda p: [("team_set_done", {"snapshot": snap})]
    assert jobs_client.team_set(server.bridge, {"red": ["Alex"]}, arena="pit") == snap
    post = op_posts(server, "team_set")[0]
    assert post["teams"] == {"red": ["Alex"]} and post["arena"] == "pit"
    assert post["solo"] == [] and post["roles"] == {} and "mode" not in post
    assert "match_id" not in post


def test_team_clear_says_whether_it_cleared(server):
    server.replies["team_clear"] = lambda p: [
        ("team_clear_done", {"cleared": False, "snapshot": {"teams": {}}})
    ]
    assert jobs_client.team_clear(server.bridge, "m1") == {
        "cleared": False,
        "snapshot": {"teams": {}},
    }
    assert op_posts(server, "team_clear")[0]["match_id"] == "m1"


def test_team_note_carries_only_the_set_fields(server):
    kept = {"mode": "stack", "focus": None}
    server.replies["team_note"] = lambda p: [
        ("team_note_done", {"strategy": kept} if "strategy" in p else {})
    ]
    jobs_client.team_note(server.bridge, "red", plan="hold", by="c")
    note = jobs_client.team_note(server.bridge, "red", strategy={"mode": "stack"})
    assert note["strategy"] == kept
    first, second = op_posts(server, "team_note")
    assert first["plan"] == "hold" and first["by"] == "c" and "strategy" not in first
    assert second["strategy"] == {"mode": "stack"} and "plan" not in second


def test_directive_gives_or_reads_an_order(server):
    order = {"mode": "focus", "active": True, "target": "creeper"}
    server.replies["directive"] = lambda p: [("directive_done", {"directive": order})]
    assert jobs_client.directive(server.bridge, mode="focus", target="creeper") == order
    jobs_client.directive(server.bridge)
    first, second = op_posts(server, "directive")
    assert first["mode"] == "focus" and first["target"] == "creeper"
    assert "mode" not in second and "ttl_s" not in second


def test_directive_refusal_raises(server):
    server.replies["directive"] = lambda p: [
        ("directive_failed", {"reason": "bad_request", "detail": "mode"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.directive(server.bridge, mode="charge")
    assert raised.value.reason == "bad_request" and raised.value.detail == "mode"


def test_defense_set_sends_the_settings_and_returns_the_snapshot(server):
    snapshot = {"policy": {"floor_health": 8.0}, "enabled": True}
    server.replies["defense_set"] = lambda p: [
        ("defense_set_done", {"defense": snapshot})
    ]
    assert (
        jobs_client.defense_set(server.bridge, floor_health=8, enabled=True) == snapshot
    )
    (post,) = op_posts(server, "defense_set")
    assert post["floor_health"] == 8 and post["enabled"] is True


def test_defense_set_refusal_raises(server):
    server.replies["defense_set"] = lambda p: [
        ("defense_set_failed", {"reason": "bad_request", "detail": "floor_health"})
    ]
    with pytest.raises(JobError) as raised:
        jobs_client.defense_set(server.bridge, floor_health=-1)
    assert (
        raised.value.reason == "bad_request" and raised.value.detail == "floor_health"
    )


def test_defense_stop_returns_the_snapshot(server):
    snapshot = {"defending": False, "enabled": True}
    server.replies["defense_stop"] = lambda p: [
        ("defense_stop_done", {"defense": snapshot})
    ]
    assert jobs_client.defense_stop(server.bridge) == snapshot
    assert len(op_posts(server, "defense_stop")) == 1


OUTCOME = {
    "end": [1, 64, 2],
    "spot": [1, 64, 2],
    "ticks": 40,
    "plans": 1,
    "replans": 0,
    "last_plan": "walk",
    "motor_reason": "",
    "boxed_in": False,
    "placed": [],
    "broken": [],
}


def test_goal_builders_shape_their_payloads():
    assert jobs_client.stand_on((1, 2, 3), [4, 5, 6]) == {
        "stand_on": [[1, 2, 3], [4, 5, 6]]
    }
    assert jobs_client.reach((1, 2, 3), "break") == {
        "reach": [1, 2, 3],
        "purpose": "break",
    }
    assert jobs_client.reach(
        (1, 2, 3), "place", state="minecraft:stone", avoid=[(0, 0, 0)]
    ) == {
        "reach": [1, 2, 3],
        "purpose": "place",
        "state": "minecraft:stone",
        "avoid": [[0, 0, 0]],
    }


def test_near_names_a_centre_and_a_radius_not_cells():
    assert jobs_client.near((1, 64, -2), 12) == {"near": [1, 64, -2], "radius": 12.0}
    assert jobs_client.near([1, 64, -2], 2.5, height=1) == {
        "near": [1, 64, -2],
        "radius": 2.5,
        "height": 1,
    }
    # height 0 is a level, not "unset"
    assert jobs_client.near((1, 64, -2), 3, height=0)["height"] == 0


@pytest.mark.parametrize("radius", [-1, 33, float("nan")])
def test_near_refuses_a_radius_the_server_would(radius):
    with pytest.raises(ValueError):
        jobs_client.near((0, 64, 0), radius)


def test_near_refuses_a_negative_height():
    with pytest.raises(ValueError):
        jobs_client.near((0, 64, 0), 3, height=-1)


def test_reach_carries_the_callers_distance_when_given():
    assert jobs_client.reach((1, 2, 3), "use", distance=3) == {
        "reach": [1, 2, 3],
        "purpose": "use",
        "distance": 3.0,
    }
    for wrong in (0, -1, float("inf"), float("nan")):
        with pytest.raises(ValueError):
            jobs_client.reach((1, 2, 3), "use", distance=wrong)


def test_goto_sends_a_near_goal_as_it_is(server):
    server.replies["goto"] = lambda p: [("goto_done", {"outcome": OUTCOME})]
    jobs_client.goto(server.bridge, jobs_client.near((1, 64, 2), 4))
    (sent,) = op_posts(server, "goto")
    assert sent["goal"] == {"near": [1, 64, 2], "radius": 4.0}


def test_walk_policy_carries_only_the_keys_that_were_set():
    # no restriction is the default walk: everything on, nothing sent
    assert jobs_client.walk_policy() == {}
    assert jobs_client.walk_policy(reserve={}) == {}
    assert jobs_client.walk_policy(no_fall_damage=False) == {}
    assert jobs_client.walk_policy(
        protected=[(1, 2, 3)],
        keep_shut=[(4, 5, 6)],
        reserve={"minecraft:dirt": 8},
        no_fall_damage=True,
    ) == {
        "protected": [[1, 2, 3]],
        "keep_shut": [[4, 5, 6]],
        "reserve": {"minecraft:dirt": 8},
        "no_fall_damage": True,
    }


def test_walk_policy_has_no_keys_the_navigator_derives_itself():
    # break costs, tools, placeable materials and the drop limit come from the body's
    # inventory, the world and its health on the Java side
    for removed in ("materials", "break_costs", "tools", "max_drop"):
        with pytest.raises(TypeError):
            jobs_client.walk_policy(**{removed: 1})


def test_walk_policy_reserve_is_a_dict_of_item_counts():
    sent = jobs_client.walk_policy(reserve={"minecraft:oak_planks": 3, "x": 0})
    assert sent["reserve"] == {"minecraft:oak_planks": 3}


def test_walk_policy_carries_costly_cells_with_their_price():
    assert jobs_client.walk_policy(costly={(1, 2, 3): 300.0}) == {
        "costly": [[1, 2, 3, 300.0]]
    }
    assert "costly" not in jobs_client.walk_policy(costly={})


def test_reach_state_rules_raise_before_anything_is_sent(server):
    with pytest.raises(ValueError):
        jobs_client.reach((1, 2, 3), "place")
    with pytest.raises(ValueError):
        jobs_client.reach((1, 2, 3), "break", state="minecraft:stone")
    assert server.posts == []


def test_goto_returns_the_done_data_and_ignores_goto_started(server):
    server.replies["goto"] = lambda p: [
        ("goto_started", {"goal": p["goal"]}),
        ("goto_done", {"reason": "", "detail": "arrived", "outcome": OUTCOME}),
    ]
    done = jobs_client.goto(server.bridge, jobs_client.stand_on((1, 64, 2)))
    assert done["outcome"] == OUTCOME and done["detail"] == "arrived"
    (sent,) = op_posts(server, "goto")
    assert sent["goal"] == {"stand_on": [[1, 64, 2]]} and "policy" not in sent


def test_goto_sends_the_policy_when_given(server):
    server.replies["goto"] = lambda p: [("goto_done", {"outcome": OUTCOME})]
    policy = jobs_client.walk_policy(no_fall_damage=True)
    jobs_client.goto(server.bridge, jobs_client.stand_on((1, 64, 2)), policy=policy)
    assert op_posts(server, "goto")[0]["policy"] == {"no_fall_damage": True}


def test_goto_with_an_empty_policy_sends_none(server):
    server.replies["goto"] = lambda p: [("goto_done", {"outcome": OUTCOME})]
    goal = jobs_client.stand_on((1, 64, 2))
    jobs_client.goto(server.bridge, goal, policy=jobs_client.walk_policy())
    assert "policy" not in op_posts(server, "goto")[0]


def test_goto_failed_raises_goto_error_with_outcome(server):
    server.replies["goto"] = lambda p: [
        ("goto_started", {}),
        (
            "goto_failed",
            {"reason": "unreachable", "detail": "no route", "outcome": OUTCOME},
        ),
    ]
    with pytest.raises(jobs_client.GotoError) as raised:
        jobs_client.goto(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert isinstance(raised.value, JobError)
    assert raised.value.reason == "unreachable" and raised.value.detail == "no route"
    assert raised.value.outcome == OUTCOME


def test_goto_failed_without_outcome_has_an_empty_one(server):
    server.replies["goto"] = lambda p: [("goto_failed", {"reason": "bad_request"})]
    with pytest.raises(jobs_client.GotoError) as raised:
        jobs_client.goto(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert raised.value.outcome == {}


def test_a_goto_rejection_is_a_job_error_not_a_goto_error(server):
    server.replies["goto"] = lambda p: [("rejected", {"reason": "body_in_job:j1"})]
    with pytest.raises(JobError) as raised:
        jobs_client.goto(server.bridge, jobs_client.stand_on((1, 64, 2)))
    assert not isinstance(raised.value, jobs_client.GotoError)
    assert raised.value.reason == "body_in_job:j1"


def test_two_sent_gotos_are_waited_for_in_reverse_order(server):
    server.replies["goto"] = lambda p: [
        ("goto_done", {"detail": str(p["goal"]["stand_on"][0][0]), "outcome": {}})
    ]
    first = jobs_client.send_goto(server.bridge, jobs_client.stand_on((1, 0, 0)))
    second = jobs_client.send_goto(server.bridge, jobs_client.stand_on((2, 0, 0)))
    assert first != second
    assert jobs_client.wait_goto(server.bridge, second)["detail"] == "2"
    assert jobs_client.wait_goto(server.bridge, first)["detail"] == "1"


def test_goto_with_no_reply_times_out(server):
    with pytest.raises(TimeoutError):
        jobs_client.goto(server.bridge, jobs_client.stand_on((1, 0, 0)), timeout=0.05)


# --- walk: one goto's end as a value (what a check script asserts on) ---------

WALK_OUTCOME = {
    "end": "arrived",
    "spot": [3, 64, 4],
    "ticks": 41,
    "plans": 1,
    "replans": 0,
    "boxed_in": False,
    "placed": [[1, 64, 1], [1, 65, 1]],
    "broken": [[2, 64, 2, "minecraft:dirt"]],
}


def test_a_walk_sends_one_goto_with_goal_and_policy_and_reads_the_outcome(server):
    server.replies["goto"] = lambda p: [
        ("goto_started", {}),
        ("goto_done", {"reason": "", "detail": "arrived", "outcome": WALK_OUTCOME}),
    ]
    goal = jobs_client.stand_on((3, 64, 4))
    walked = jobs_client.walk(server.bridge, goal, {"reserve": {"minecraft:dirt": 3}})

    (sent,) = op_posts(server, "goto")
    assert sent["goal"] == goal and sent["policy"] == {"reserve": {"minecraft:dirt": 3}}
    assert walked.ok and walked.reason == "" and walked.detail == "arrived"
    assert walked.placed == [(1, 64, 1), (1, 65, 1)]
    assert walked.broken == {(2, 64, 2): "minecraft:dirt"}
    assert walked.boxed_in is False


def test_a_failed_walk_keeps_its_reason_and_outcome(server):
    outcome = dict(WALK_OUTCOME, end="unreachable", boxed_in=True, placed=[], broken=[])
    server.replies["goto"] = lambda p: [
        (
            "goto_failed",
            {"reason": "unreachable", "detail": "no route", "outcome": outcome},
        )
    ]
    walked = jobs_client.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))

    assert not walked.ok
    assert (walked.reason, walked.detail) == ("unreachable", "no route")
    assert walked.boxed_in is True and walked.placed == [] and walked.broken == {}


def test_a_refused_walk_has_no_outcome(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "body_busy", "detail": "fight"})
    ]
    walked = jobs_client.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert not walked.ok and walked.reason == "body_busy" and walked.outcome == {}
    assert walked.boxed_in is False and walked.placed == []


def test_a_rejected_walk_fails_with_the_rejection_reason(server):
    server.replies["goto"] = lambda p: [("rejected", {"reason": "body_in_job:j1"})]
    walked = jobs_client.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert not walked.ok and walked.reason == "body_in_job:j1"


def test_a_walk_reports_the_health_it_lost(server):
    server.replies["goto"] = lambda p: [
        ("goto_done", {"outcome": dict(WALK_OUTCOME, damage=2.0)})
    ]
    walked = jobs_client.walk(server.bridge, jobs_client.stand_on((1, 2, 3)))
    assert walked.damage == 2.0
    assert jobs_client.Walk(False, "unreachable").damage == 0.0  # no outcome


def test_a_failed_walk_keeps_the_damage_it_took(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "no_progress", "outcome": {"damage": 3.5}})
    ]
    walked = jobs_client.walk(server.bridge, jobs_client.stand_on((1, 2, 3)))
    assert walked.damage == 3.5


def test_a_failed_walk_is_never_sent_again_wider(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "unreachable", "detail": "no route"})
    ]
    assert not jobs_client.walk(server.bridge, jobs_client.stand_on((1, 2, 3))).ok
    assert len(op_posts(server, "goto")) == 1  # the failure is the answer


def test_no_policy_sends_none(server):
    server.replies["goto"] = lambda p: [("goto_done", {"outcome": {}})]
    jobs_client.walk(server.bridge, jobs_client.stand_on((1, 2, 3)))
    assert "policy" not in op_posts(server, "goto")[0]


def test_a_walk_with_no_reply_times_out_loudly(server):
    with pytest.raises(TimeoutError):
        jobs_client.walk(server.bridge, jobs_client.stand_on((1, 2, 3)), timeout=0.05)


# --- world_states: the live world of a box, by cell ----------------------------


def test_world_states_maps_each_cell_of_the_box_to_its_live_state(server):
    server.replies["region_dump"] = dump_reply(2)
    got = jobs_client.world_states(server.bridge, [[0, 0, 0], [1, 1, 1]])
    assert got == {
        (0, 0, 0): "s00",
        (0, 0, 1): "s01",
        (1, 0, 0): "s10",
        (1, 0, 1): "s11",
    }
    assert op_posts(server, "region_dump")[0]["box"] == [[0, 0, 0], [1, 1, 1]]
