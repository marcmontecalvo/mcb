"""The companion's thin client of its Java body: state reads, one generic op call and
the lab session helpers. Walking, placing and reading the world are Java's
(``mclab.jobs_client``); nothing here remembers a block."""

import inspect

import pytest

from mclab import bridge as bridge_module
from mclab import companion_body as cb
from mclab.awareness import Awareness
from mclab.bridge import BODY_OPS
from mclab.companion_body import BodyDied, CompanionBody, Result
from mclab.paths import write_json


class FakeBridge:
    """Answers every op with the event kind set in ``reply`` (default: done)."""

    def __init__(self):
        self.events, self.sent, self.reply = [], [], {}
        self.sequence = 0
        self.tick = None  # server tick stamped on the reply event
        self.ticked = []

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

    def ticks(self, n):
        self.ticked.append(n)


def body():
    bridge = FakeBridge()
    return CompanionBody(bridge), bridge


def no_policy(monkeypatch, what):
    monkeypatch.setattr(
        cb, "policy_state", lambda client: pytest.fail(f"{what} must not call /policy")
    )


# --- ops ------------------------------------------------------------------------


def test_op_maps_done_failed_rejected_and_timeout():
    b, bridge = body()
    inv = [{"slot": 0, "item": "minecraft:dirt", "count": 3}]
    bridge.reply["place_block"] = (
        "done",
        {"placed": "minecraft:dirt", "inventory": inv},
    )
    assert b.op("place_block", pos=[1, 0, 1], state="minecraft:dirt").ok
    assert b._inv == {"minecraft:dirt": 3}  # op result (inventory() re-reads state)

    bridge.reply["use_block"] = ("failed", {"reason": "no_effect"})
    res = b.op("use_block", pos=[1, 0, 1])
    assert res == Result(
        False, "no_effect", {"request_sequence": 2, "reason": "no_effect"}
    )

    bridge.reply["break_block"] = ("rejected", {"reason": "bad_pos"})
    assert b.op("break_block", pos=[1, 0, 1]).reason == "rejected:bad_pos"

    bridge.reply["craft"] = ("silent", {})
    assert b.op("craft", recipe="minecraft:stick", times=1).reason == "timeout"
    assert bridge.sent[0] == (
        "place_block",
        {"pos": [1, 0, 1], "state": "minecraft:dirt"},
    )
    assert [row["op"] for row in b.log] == [
        "place_block",
        "use_block",
        "break_block",
        "craft",
    ]


def test_an_op_takes_a_name_field_as_a_field_not_as_its_own_name():
    b, bridge = body()
    assert b.op("arena_stop", name="vault").ok
    assert bridge.sent[-1] == ("arena_stop", {"name": "vault"})


def test_wear_asks_the_body_to_dress():
    b, bridge = body()
    bridge.reply["wear"] = ("done", {"put_on": ["minecraft:iron_chestplate"],
                                     "worn": {"chest": "minecraft:iron_chestplate"},
                                     "armor": 6})  # fmt: skip
    result = b.wear()
    assert result.ok and result.data["armor"] == 6
    assert bridge.sent[-1] == ("wear", {})


def test_trial_sends_the_scene_as_given():
    b, bridge = body()
    bridge.reply["trial"] = ("done", {"given": 1, "summoned": []})
    spec = {
        "clear": 24,
        "heal": True,
        "summon": [{"type": "minecraft:pig", "offset": [3, 0, 0]}],
    }
    assert b.trial(**spec).ok
    assert bridge.sent[-1] == ("trial", spec)


def test_wait_ticks_asks_the_bridge_for_that_many():
    b, bridge = body()
    b.wait_ticks(5)
    assert bridge.ticked == [5]


def test_every_named_op_is_routed_to_the_body_mod():
    # An op missing from BODY_OPS goes to /lab/admin, which the play server (no
    # mcb-lab) refuses: the first armed fight on play would have raised.
    import re
    from pathlib import Path

    source = Path(cb.__file__).read_text(encoding="utf-8")
    sent = set(re.findall(r'self\.op\(\s*"(\w+)"', source))
    assert {"wear", "trial"} <= sent
    assert sent - BODY_OPS == set()


def test_the_lift_ops_are_served_by_the_body_mod():
    # dive and riptide are body tasks (DiveTask, RiptideTask); the live check sends them
    # through the bridge, and an op outside BODY_OPS would go to the lab mod instead.
    assert {"dive", "glide_boost", "riptide", "wind_lift"} <= BODY_OPS


def test_the_client_walks_edits_and_remembers_nothing():
    """A walk is a goto and a read of the world a region_dump (jobs_client); a body
    that planned, placed or remembered cells in Python was the fault this removed."""
    names = {n for n in dir(CompanionBody) if not n.startswith("__")}
    assert not names & {
        "walk_to",
        "walk_to_feet",
        "goto_stance",
        "place_block",
        "break_block",
        "find_blocks",
        "world",
        "memory",
        "protected_positions",
    }
    assert "memory" not in inspect.signature(CompanionBody).parameters


def test_no_body_or_session_takes_a_switch_for_a_movement_ability():
    for call in (cb.CompanionBody, cb.start_session):
        names = set(inspect.signature(call).parameters)
        assert not names & {"movement_policy", "terrain_policy", "dig"}, call


# --- state reads ------------------------------------------------------------------


def test_position_is_the_feet_cell_of_the_state_not_a_stale_observation(monkeypatch):
    b, bridge = body()
    no_policy(monkeypatch, "position()")
    bridge.state = lambda: {"tick": 9, "body": {"position": [3.7, 64.0, -0.2]}}
    assert b.position() == (3, 64, -1)
    bridge.state = lambda: {"tick": 10, "body": {"position": [4.5, 63.99999999, 1.5]}}
    assert b.position() == (4, 64, 1)  # a float a hair under the feet cell


def test_position_without_a_state_falls_back_to_one_observation(monkeypatch):
    b, _ = body()
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda _bridge: {"tick": 3, "body": {"position": [1.5, 5.0, 2.5]}},
    )
    assert b.position() == (1, 5, 2)


def test_position_of_a_dead_body_raises_bodydied(monkeypatch):
    b, bridge = body()
    no_policy(monkeypatch, "position()")
    bridge.state = lambda: {"tick": 5, "body": {"food": 17, "position": None}}
    with pytest.raises(BodyDied):
        b.position()


def test_observe_keeps_the_policy_observation_and_its_inventory(monkeypatch):
    b, _ = body()
    obs = {
        "tick": 7,
        "body": {
            "position": [0.5, 1.0, 0.5],
            "inventory": [{"slot": 0, "item": "minecraft:stick", "count": 2}],
        },
    }
    monkeypatch.setattr(cb, "policy_state", lambda _bridge: obs)
    assert b.observe() is obs
    assert b._inv == {"minecraft:stick": 2}


def test_inventory_food_and_health_read_state_not_policy(monkeypatch):
    b, bridge = body()
    dirt = {"slot": 0, "item": "minecraft:dirt", "count": 2}
    more = {"slot": 1, "item": "minecraft:dirt", "count": 3}
    state = {
        "tick": 100,
        "body": {"inventory": [dirt, more], "food": 14, "health": 9.5},
    }
    bridge.state = lambda: state
    no_policy(monkeypatch, "inventory()/food()/health()")
    assert b.inventory() == {"minecraft:dirt": 5}
    assert b.food() == 14
    assert b.health() == 9.5
    state["body"]["inventory"] = []  # emptied: still a read, not a fallback
    assert b.inventory() == {}


def test_food_and_health_fall_back_to_one_observation_without_a_state(monkeypatch):
    b, _ = body()
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda _bridge: {"tick": 1, "body": {"food": 3, "health": 4.0}},
    )
    assert (b.food(), b.health()) == (3, 4.0)


def test_entities_read_state_not_policy(monkeypatch):
    b, bridge = body()
    cow = {"uuid": "u1", "type": "minecraft:cow", "position": [1.0, 0.0, 2.0]}
    bridge.state = lambda: {"tick": 100, "visible_entities": [cow]}
    no_policy(monkeypatch, "entities()")
    assert b.entities() == [cow]


def _crafted_then_state(state_tick: int):
    """A craft done at server tick 190, then an inventory() read of a /state
    stamped ``state_tick`` that still holds the logs the craft used up."""
    b, bridge = body()
    logs = [{"slot": 0, "item": "minecraft:birch_log", "count": 3}]
    planks = [{"slot": 0, "item": "minecraft:birch_planks", "count": 12}]
    bridge.state = lambda: {"tick": state_tick, "body": {"inventory": logs}}
    bridge.tick = 190
    bridge.reply["craft"] = ("done", {"inventory": planks})
    assert b.op("craft", recipe="minecraft:birch_planks", times=3).ok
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
    b, bridge = body()
    bridge.tick = 190
    bridge.reply["craft"] = (
        "done",
        {"inventory": [{"slot": 0, "item": "minecraft:stick", "count": 4}]},
    )
    assert b.op("craft", recipe="minecraft:stick", times=1).ok
    obs = {"tick": 190, "body": {"position": [0.5, 0.0, 0.5], "inventory": []}}
    monkeypatch.setattr(cb, "policy_state", lambda _bridge: obs)
    b.observe()
    assert b._inv == {"minecraft:stick": 4}
    obs["tick"] = 191
    b.observe()
    assert b._inv == {}


# --- the lab session ---------------------------------------------------------------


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
    monkeypatch.setattr(
        natural_world, "restore", lambda seed, **_: order.append("copy")
    )
    monkeypatch.setattr(natural_world, "start", lambda: order.append("start"))
    with pytest.raises(KeyboardInterrupt), cb.companion_world(1337):
        raise KeyboardInterrupt
    assert order == ["switch", "copy", "restore", "start"]


def test_companion_world_restores_without_redundant_stop(monkeypatch):
    from mclab import natural_world

    calls = []
    ctx = __import__("contextlib").contextmanager

    @ctx
    def fake_world(seed):
        calls.append(("world", seed))
        yield

    monkeypatch.setattr(natural_world, "natural_world", fake_world)
    monkeypatch.setattr(
        natural_world, "restore", lambda seed, **kw: calls.append(("restore", seed, kw))
    )
    monkeypatch.setattr(natural_world, "start", lambda: calls.append(("start",)))
    with cb.companion_world(1337):
        calls.append(("body",))
    assert calls == [
        ("world", 1337),
        ("restore", 1337, {"stopped": True}),
        ("body",),
        ("start",),
    ]


def test_companion_world_with_no_seed_keeps_the_current_world(monkeypatch):
    from mclab import natural_world

    monkeypatch.setattr(
        natural_world, "natural_world", lambda seed: pytest.fail("no seed, no switch")
    )
    with cb.companion_world(None):
        pass


def test_await_sampled_stream_returns_the_running_sampled_state():
    states = iter(
        [
            {"state": "idle"},
            {"state": "running", "awareness": {"sample_tick": -100}},
            {"state": "running", "awareness": {"sample_tick": 4}},
        ]
    )

    class Http:
        def http(self, path):
            assert path == "/state"
            return next(states)

    got = cb.await_sampled_stream(Http(), timeout=5)
    assert got["awareness"]["sample_tick"] == 4


def test_await_sampled_stream_fails_loudly_when_it_never_samples():
    class Http:
        def http(self, path):
            return {"state": "running"}

    with pytest.raises(RuntimeError, match="sampled running state"):
        cb.await_sampled_stream(Http(), timeout=0.05)


class SessionBridge(FakeBridge):
    """What start_session and end_session ask of a bridge, recorded."""

    body_name = "MCBot"
    episode_id = "ep"

    def __init__(self):
        super().__init__()
        self.acks = []

    def acknowledge(self, request, kind, timeout=None):
        self.acks.append(kind)


def test_start_session_opens_one_long_natural_start_and_returns_the_body(monkeypatch):
    bridge = SessionBridge()
    monkeypatch.setattr(cb, "new_identity", lambda b, kind: None)
    monkeypatch.setattr(cb, "await_sampled_stream", lambda b, **_: {})
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda _b: {"tick": 1, "body": {"position": [1.5, 80.0, 2.5]}},
    )
    got = cb.start_session(bridge, (1, 80, 2))

    assert isinstance(got, CompanionBody) and not isinstance(got, tuple)
    (op, fields) = bridge.sent[0]
    assert op == "natural_start" and fields["subject"] == "carpet_body"
    assert fields["start"] == [1, 80, 2] and fields["tick_limit"] == 1_200_000
    assert fields["mobs"] is False and fields["stall_ticks"] == 0
    assert "terrain_encoding" not in fields  # nothing is served to a Python memory
    assert fields["awareness"] == Awareness().payload()  # the one standard profile
    assert bridge.acks == ["natural_accepted"]


@pytest.fixture
def server(tmp_path, monkeypatch):
    """A real Bridge over a fake server (as tests/test_jobs_client.py)."""

    class FakeServer:
        def __init__(self):
            self.replies, self.posts, self.events, self.tick = {}, [], [], 0

        def emit(self, kind, data):
            self.tick += 1
            self.events.append(
                {"type": kind, "tick": self.tick, "sequence": len(self.events) + 1,
                 "data": data}
            )  # fmt: skip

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
                return {
                    "events": fresh,
                    "latest_sequence": len(self.events),
                    "gap": False,
                }
            raise AssertionError(path)

    state = tmp_path / "supervisor.json"
    write_json(state, {"launch_id": "play-launch", "token": "private-token-1234567890"})
    monkeypatch.setattr(bridge_module, "STATE", state)
    monkeypatch.setattr(
        bridge_module,
        "config",
        lambda: {"bridge_port": 18775, "supervisor_port": 18776, "lab_mod": False},
    )
    client = bridge_module.Bridge(tmp_path / "events.jsonl")
    client.budget = None
    fake = FakeServer()
    monkeypatch.setattr(client, "_raw", fake.raw)
    fake.bridge = client
    yield fake
    client.close()


def test_end_session_waits_for_the_body_to_be_despawned(server):
    # The battery's standstill check needs `despawned` in the run's log to close the
    # active interval; a script that closed the bridge on `received` lost it (battery
    # natural-ops 20261130T130325133723Z, UNSURE).
    later = []  # `despawned` lands some polls after `received`, as on a live server

    def despawn(p):
        later.append([p["sequence"], 5])
        return [("received", {})]

    raw = server.raw

    def slow_raw(lab, path, payload):
        if payload is None and path.startswith("/events") and later:
            later[0][1] -= 1
            if later[0][1] == 0:
                server.emit("despawned", {"request_sequence": later.pop()[0]})
        return raw(lab, path, payload)

    server.replies["stop"] = lambda p: [("received", {}), ("stopped", {})]
    server.replies["despawn"] = despawn
    server.bridge._raw = slow_raw
    server.bridge.lab = True  # natural sessions run on the lab server
    server.bridge.body_name = "MCBot"
    cb.end_session(server.bridge)

    assert any(e["type"] == "despawned" for e in server.bridge.events)


def test_end_session_without_a_despawned_reply_fails_loudly(server, monkeypatch):
    monkeypatch.setattr(cb, "END_REPLY_S", 0.05)
    server.replies["stop"] = lambda p: [("received", {})]
    server.bridge.lab = True
    server.bridge.body_name = "MCBot"
    with pytest.raises(TimeoutError):
        cb.end_session(server.bridge)


# --- the in-game markers' switch ---------------------------------------------------


class Client:
    def __init__(self):
        self.sent = []

    def send(self, op, **fields):
        self.sent.append((op, fields))


def test_the_switch_sends_show_only_when_it_flips():
    client, on = Client(), [False]
    marks = cb.MarkerSwitch(client, lambda: on[0])
    marks.poll()
    assert client.sent == []  # quiet while off
    on[0] = True
    marks.poll()
    marks.poll()
    on[0] = False
    marks.poll()
    marks.poll()
    assert client.sent == [
        ("natural_markers", {"show": True}),
        ("natural_markers", {"show": False}),
    ]  # the lab draws where the bodies are: no position goes out


def test_a_run_switch_starts_as_asked_and_follows_its_file(tmp_path):
    switch = cb.run_switch(tmp_path, on=True)
    assert switch() and (tmp_path / "MARKERS").exists()
    (tmp_path / "MARKERS").unlink()
    assert not switch()
    (tmp_path / "MARKERS").touch()
    assert switch()
    other = tmp_path / "other"
    other.mkdir()
    assert not cb.run_switch(other, on=False)() and not (other / "MARKERS").exists()


def test_a_session_with_a_switch_polls_it_with_every_state_read(monkeypatch):
    bridge = SessionBridge()
    bridge.watchers = []
    monkeypatch.setattr(cb, "new_identity", lambda b, kind: None)
    monkeypatch.setattr(cb, "await_sampled_stream", lambda b, **_: {})
    monkeypatch.setattr(
        cb,
        "policy_state",
        lambda _b: {"tick": 1, "body": {"position": [1.5, 80.0, 2.5]}},
    )
    cb.start_session(bridge, (1, 80, 2), markers=lambda: True)
    assert [op for op, _ in bridge.sent] == ["natural_start", "natural_markers"]
    assert bridge.sent[1][1] == {"show": True}  # shown from the start
    assert len(bridge.watchers) == 1  # and followed while the run goes
    bridge.watchers[0]()
    assert len(bridge.sent) == 2  # unchanged: nothing more sent


def test_a_session_without_a_switch_shows_no_markers(monkeypatch):
    bridge = SessionBridge()
    bridge.watchers = []
    monkeypatch.setattr(cb, "new_identity", lambda b, kind: None)
    monkeypatch.setattr(cb, "await_sampled_stream", lambda b, **_: {})
    monkeypatch.setattr(
        cb, "policy_state", lambda _b: {"tick": 1, "body": {"position": [0, 80, 0]}}
    )
    cb.start_session(bridge, (1, 80, 2))
    assert bridge.watchers == [] and [op for op, _ in bridge.sent] == ["natural_start"]
