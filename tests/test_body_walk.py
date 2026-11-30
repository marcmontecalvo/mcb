"""body_walk: one Java ``goto`` per companion walk, over a real Bridge whose
transport is a fake server (as tests/test_jobs_client.py)."""

import math

import pytest

from mclab import body_walk, bridge, jobs_client
from mclab.paths import write_json

BODY_ONLY = {"bridge_port": 18775, "supervisor_port": 18776, "lab_mod": False}
OUTCOME = {
    "end": "arrived",
    "spot": [3, 64, 4],
    "ticks": 41,
    "plans": 1,
    "replans": 0,
    "boxed_in": False,
    "placed": [[1, 64, 1], [1, 65, 1]],
    "broken": [[2, 64, 2, "minecraft:dirt"]],
}


class FakeServer:
    """Answers /admin posts from ``replies[op](payload) -> [(type, data), ...]``."""

    def __init__(self):
        self.replies: dict = {}
        self.posts: list[dict] = []
        self.events: list[dict] = []
        self.tick = 0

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


def posts(server, op):
    return [p for p in server.posts if p["op"] == op]


def test_a_walk_sends_one_goto_with_goal_and_policy_and_reads_the_outcome(server):
    server.replies["goto"] = lambda p: [
        ("goto_started", {}),
        ("goto_done", {"reason": "", "detail": "arrived", "outcome": OUTCOME}),
    ]
    goal = jobs_client.stand_on((3, 64, 4))
    walk = body_walk.walk(server.bridge, goal, {"reserve": {"minecraft:dirt": 3}})

    (sent,) = posts(server, "goto")
    assert sent["goal"] == goal and sent["policy"] == {"reserve": {"minecraft:dirt": 3}}
    assert walk.ok and walk.reason == ""
    assert walk.placed == [(1, 64, 1), (1, 65, 1)]
    assert walk.broken == {(2, 64, 2): "minecraft:dirt"}
    assert walk.boxed_in is False


def test_a_failed_walk_keeps_its_reason_and_outcome(server):
    outcome = dict(OUTCOME, end="unreachable", boxed_in=True, placed=[], broken=[])
    server.replies["goto"] = lambda p: [
        (
            "goto_failed",
            {"reason": "unreachable", "detail": "no route", "outcome": outcome},
        )
    ]
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))

    assert not walk.ok
    assert (walk.reason, walk.detail) == ("unreachable", "no route")
    assert walk.boxed_in is True and walk.placed == [] and walk.broken == {}


def test_a_refused_walk_has_no_outcome(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "body_busy", "detail": "fight"})
    ]
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert not walk.ok and walk.reason == "body_busy" and walk.outcome == {}
    assert walk.boxed_in is False


def test_a_rejected_walk_fails_with_the_rejection_reason(server):
    server.replies["goto"] = lambda p: [("rejected", {"reason": "body_in_job:j1"})]
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((9, 9, 9)))
    assert not walk.ok and walk.reason == "body_in_job:j1"


def test_a_walk_reports_the_health_it_lost(server):
    server.replies["goto"] = lambda p: [
        ("goto_done", {"outcome": dict(OUTCOME, damage=2.0)})
    ]
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3)))
    assert walk.damage == 2.0
    assert body_walk.Walk(False, "unreachable").damage == 0.0  # an outcome-less walk


def test_a_failed_walk_keeps_the_damage_it_took(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "no_progress", "outcome": {"damage": 3.5}})
    ]
    assert body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3))).damage == 3.5


def test_the_walk_never_resends_with_a_longer_drop(server):
    server.replies["goto"] = lambda p: [
        ("goto_failed", {"reason": "unreachable", "detail": "no route"})
    ]
    assert not body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3))).ok
    assert len(posts(server, "goto")) == 1  # one goto: the failure is the answer
    assert all("max_drop" not in (p.get("policy") or {}) for p in posts(server, "goto"))


def test_no_policy_sends_none(server):
    server.replies["goto"] = lambda p: [("goto_done", {"outcome": {}})]
    body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3)))
    assert "policy" not in posts(server, "goto")[0]


def test_a_walk_past_its_wall_is_cancelled_and_keeps_the_cancelled_outcome(server):
    started = {}

    def goto(p):
        started["sequence"] = p["sequence"]
        return [("goto_started", {})]

    def cancel(p):
        outcome = dict(OUTCOME, end="cancelled", placed=[[5, 64, 5]], broken=[])
        server.emit(
            "goto_failed",
            {
                "request_sequence": started["sequence"],
                "reason": "cancelled",
                "detail": "cancel_route: cancelled",
                "outcome": outcome,
            },
        )
        return []

    server.replies["goto"] = goto
    server.replies["cancel_route"] = cancel
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3)), wall=0.05)

    assert len(posts(server, "cancel_route")) == 1
    assert not walk.ok and walk.reason == "wall"
    assert walk.placed == [(5, 64, 5)]


def test_a_walk_whose_cancel_is_never_answered_fails_without_an_outcome(
    server, monkeypatch
):
    monkeypatch.setattr(body_walk, "CANCEL_REPLY_S", 0.05)
    server.replies["goto"] = lambda p: [("goto_started", {})]
    walk = body_walk.walk(server.bridge, jobs_client.stand_on((1, 2, 3)), wall=0.05)
    assert not walk.ok and walk.reason == "no_reply" and walk.outcome == {}


class _Memory:
    closed = False

    def close(self):
        self.closed = True


def test_end_session_waits_for_the_body_to_be_despawned(server):
    # The battery's standstill check needs `despawned` in the run's log to close the
    # active interval; a script that closed the bridge on `received` lost it (battery
    # natural-ops 20261130T130325133723Z, UNSURE).
    from mclab import companion_body

    later = []  # `despawned` lands some polls after `received`, as on a live server

    def despawn(p):
        later.append([p["sequence"], 5])
        return [("received", {})]

    def raw(lab, path, payload):
        if payload is None and path.startswith("/events") and later:
            later[0][1] -= 1
            if later[0][1] == 0:
                server.emit("despawned", {"request_sequence": later.pop()[0]})
        return FakeServer.raw(server, lab, path, payload)

    server.replies["stop"] = lambda p: [("received", {}), ("stopped", {})]
    server.replies["despawn"] = despawn
    server.bridge._raw = raw
    server.bridge.lab = True  # natural sessions run on the lab server
    server.bridge.body_name = "MCBot"
    memory = _Memory()
    companion_body.end_session(server.bridge, memory)

    assert memory.closed
    assert any(e["type"] == "despawned" for e in server.bridge.events)


def test_end_session_without_a_despawned_reply_fails_loudly(server, monkeypatch):
    from mclab import companion_body

    monkeypatch.setattr(companion_body, "END_REPLY_S", 0.05)
    server.replies["stop"] = lambda p: [("received", {})]
    server.bridge.lab = True
    server.bridge.body_name = "MCBot"
    with pytest.raises(TimeoutError):
        companion_body.end_session(server.bridge, _Memory())


def test_cells_around_a_radius_fill_the_goal_nearest_height_first():
    cells = body_walk.cells_around((10, 64, -5), 1.5)
    assert len(cells) <= body_walk.MAX_GOAL_CELLS
    assert cells[0] == (10, 64, -5)
    assert all(math.hypot(x - 10, z + 5) <= 1.5 for x, _, z in cells)
    assert {(x, z) for x, _, z in cells} == {
        (10 + dx, -5 + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1)
    }
    heights = [y - 64 for _, y, _ in cells]
    assert heights == sorted(heights, key=abs)
    assert {-3, 3} <= set(heights)


def test_cells_around_a_small_radius_is_one_tall_column():
    cells = body_walk.cells_around((0, 70, 0), 0.6)
    assert {(x, z) for x, _, z in cells} == {(0, 0)}
    assert sorted(y for _, y, _ in cells) == list(range(64, 77))


def test_cells_around_a_wide_radius_stays_within_the_goal_limit():
    cells = body_walk.cells_around((0, 70, 0), 4.0)
    assert 0 < len(cells) <= body_walk.MAX_GOAL_CELLS
    assert all(y == 70 for _, y, _ in cells[: len({(x, z) for x, _, z in cells})])
    assert all(math.hypot(x, z) <= 4.0 for x, _, z in cells)


def test_cells_around_a_given_band_keeps_heights_within_it():
    assert body_walk.cells_around((0, 70, 0), 0.4, band=0) == [(0, 70, 0)]
    cells = body_walk.cells_around((0, 70, 0), 1.5, band=1)
    assert {y for _, y, _ in cells} == {69, 70, 71} and len(cells) == 27
    # never taller than the goal's cell limit allows
    wide = body_walk.cells_around((0, 70, 0), 4.0, band=3)
    assert {y for _, y, _ in wide} == {70}


def test_cells_around_drops_avoided_cells():
    cells = body_walk.cells_around((0, 70, 0), 0.6, avoid={(0, 70, 0)})
    assert (0, 70, 0) not in cells and (0, 71, 0) in cells
