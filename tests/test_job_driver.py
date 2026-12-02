"""mclab.job_driver: how a lab script starts a Java job, watches it and judges it."""

import pytest

from mclab import job_driver, jobs_client


def event(type_, tick, **data):
    return {"type": type_, "data": {"job_id": "g", "job_tick": tick, **data}}


class FakeBridge:
    body_id = "b1"

    def __init__(self):
        self.reads = 0
        self.ticked = False
        self.settled = False

    def state(self):
        self.reads += 1
        return {}

    def ticks(self, _n):
        self.ticked = True

    def wait(self, predicate, timeout):
        assert self.ticked  # the state goes to settling a tick after the kit
        # the lab's attempt is running throughout: only body_state shows the body's
        assert not predicate({"state": "running", "body_state": "settling"})
        assert predicate({"state": "running", "body_state": "ready"})
        self.settled = True


class FakeServer:
    """The job API: RUNNING for ``polls`` snapshots, then ``status``."""

    def __init__(self, monkeypatch, polls=1, status="DONE"):
        self.polls, self.status = polls, status
        self.started, self.cancelled = [], []
        self.events = [event("job_started", 10), event("job_ended", 410)]
        monkeypatch.setattr(jobs_client, "start_job", self.start_job)
        monkeypatch.setattr(jobs_client, "job_snapshot", self.snapshot)
        monkeypatch.setattr(jobs_client, "cancel_job", self.cancel)
        monkeypatch.setattr(jobs_client, "job_events", lambda _b, _id: self.events)
        monkeypatch.setattr(job_driver.time, "sleep", lambda _s: None)

    def start_job(self, bridge, job_id, kind, bodies, **payload):
        self.started.append((job_id, kind, bodies, payload))

    def snapshot(self, _bridge, job_id):
        self.polls -= 1
        status = "RUNNING" if self.polls > 0 else self.status
        if self.cancelled:
            status = "CANCELLED"
        return {"id": job_id, "status": status, "tick": 10, "state": {"phase": "p"}}

    def cancel(self, _bridge, job_id, why):
        self.cancelled.append(why)


def test_settle_waits_for_the_body_a_tick_after_the_kit():
    bridge = FakeBridge()
    job_driver.settle(bridge)
    assert bridge.settled


def test_watch_returns_the_first_and_the_ended_snapshot(monkeypatch):
    server = FakeServer(monkeypatch, polls=3)
    told, bridges = [], [FakeBridge(), FakeBridge()]
    first, last = job_driver.watch(bridges, "g", 60, told.append)
    assert first["status"] == "RUNNING" and last["status"] == "DONE"
    assert told == [{"phase": "p"}] * 3
    assert [b.reads for b in bridges] == [3, 3]  # every body's stream stays read
    assert server.cancelled == []


def test_watch_cancels_at_the_time_limit(monkeypatch):
    server = FakeServer(monkeypatch, polls=99)
    _first, last = job_driver.watch([FakeBridge()], "g", 0, lambda _s: None)
    assert server.cancelled == ["time_limit"]
    assert last["timed_out"] and last["status"] == "CANCELLED"


def test_a_job_that_ended_before_the_cancel_arrived_is_read_as_it_ended(monkeypatch):
    FakeServer(monkeypatch, polls=99)

    def gone(*_a):
        raise jobs_client.JobError("job_cancel", "unknown_job")

    monkeypatch.setattr(jobs_client, "cancel_job", gone)
    _first, last = job_driver.watch([FakeBridge()], "g", 0, lambda _s: None)
    assert last["timed_out"]


def test_run_job_starts_one_job_and_returns_how_it_ended(monkeypatch):
    server = FakeServer(monkeypatch, polls=2)
    last, events, ticks = job_driver.run_job(
        [FakeBridge()],
        "g",
        "gather",
        ["b1"],
        {"want": {"minecraft:dirt": 1}},
        timeout=60,
        tell=lambda _s: None,
    )
    assert server.started == [("g", "gather", ["b1"], {"want": {"minecraft:dirt": 1}})]
    assert (last["status"], events, ticks) == ("DONE", server.events, 400)


@pytest.mark.parametrize("already_ended", [False, True])
def test_a_driver_crash_cancels_the_job(monkeypatch, already_ended):
    server = FakeServer(monkeypatch)

    def boom(*_a):
        raise KeyboardInterrupt

    def cancel(_bridge, _job_id, why):
        server.cancelled.append(why)
        if already_ended:
            raise jobs_client.JobError("job_cancel", "unknown_job")

    monkeypatch.setattr(jobs_client, "job_snapshot", boom)
    monkeypatch.setattr(jobs_client, "cancel_job", cancel)
    with pytest.raises(KeyboardInterrupt):
        job_driver.run_job(
            [FakeBridge()], "g", "gather", ["b1"], {}, timeout=60, tell=print
        )
    assert server.cancelled == ["driver_cancelled"]


def test_ticks_taken_come_from_the_start_and_end_events():
    events = [event("job_started", 100, kind="gather"), event("job_ended", 1300)]
    assert job_driver.ticks_taken(events, None, {"tick": 9999}) == 1200


def test_ticks_taken_fall_back_to_snapshot_ticks():
    assert job_driver.ticks_taken([], {"tick": 50}, {"tick": 450}) == 400
    assert job_driver.ticks_taken([], None, None) is None


def test_count_sums_bare_and_namespaced_ids_over_inventories():
    invs = [{"minecraft:oak_log": 40, "dirt": 3}, {"oak_log": 30}]
    assert job_driver.held(invs, "oak_log") == 70
    assert job_driver.held(invs, "minecraft:dirt") == 3


def test_done_with_the_items_really_held_passes():
    ok, detail = job_driver.judge(
        {"stone_pickaxe": 1}, {"status": "DONE"}, [{"minecraft:stone_pickaxe": 1}]
    )
    assert ok
    assert "stone_pickaxe 1/1" in detail


def test_done_but_missing_items_fails():
    ok, detail = job_driver.judge(
        {"raw_iron": 8}, {"status": "DONE"}, [{"minecraft:raw_iron": 5}]
    )
    assert not ok
    assert "raw_iron 5/8" in detail


def test_items_held_but_job_not_done_fails_with_its_stop():
    snap = {"status": "FAILED", "state": {"stop": "missing", "missing": ["x"]}}
    ok, detail = job_driver.judge({"raw_iron": 8}, snap, [{"raw_iron": 8}])
    assert not ok
    assert "FAILED" in detail and "missing" in detail
