"""How a lab script drives one Java job: start it, watch it until it ends or its time
limit passes, never leave it running, and judge it from what the bodies really hold.

The job itself (what to do, when it is stuck) is the server's. A companion's jobs go
through the companion host (``companion_host``), which watches the mod's ``/jobs`` for
their end instead of a limit."""

import time

from mclab import jobs_client

LOOK_S = 0.25


def settle(bridge):
    """Wait out a kit's home move: a teleport, and the server refuses jobs and ops
    (body_not_ready) until the body has settled. The state turns a tick later.
    (``state`` is the lab's: ``running`` throughout.)"""
    bridge.ticks(2)
    bridge.wait(lambda s: s["body_state"] == "ready", timeout=10)


def watch(bridges, job_id, timeout, tell):
    """Snapshots (first, last) of the job until it ends or ``timeout`` seconds pass;
    then it is cancelled and ``last`` says ``timed_out``. ``tell`` gets the job's
    state at every read; the first bridge asks, every bridge's body stays read."""
    deadline = time.monotonic() + timeout
    first = None
    while True:
        for bridge in bridges:
            bridge.state()  # keeps the bodies' streams read; never /policy
        snapshot = jobs_client.job_snapshot(bridges[0], job_id)
        first = first or snapshot
        tell(snapshot.get("state") or {})
        if snapshot["status"] != "RUNNING":
            return first, snapshot
        if time.monotonic() >= deadline:
            _cancel(bridges[0], job_id, "time_limit")
            snapshot = jobs_client.job_snapshot(bridges[0], job_id)
            return first, {**snapshot, "timed_out": True}
        time.sleep(LOOK_S)


def run_job(bridges, job_id, kind, body_ids, payload, *, timeout, tell):
    """Start ``job_id`` and watch it: (final snapshot, the job's events, ticks)."""
    jobs_client.start_job(bridges[0], job_id, kind, body_ids, **payload)
    try:
        first, last = watch(bridges, job_id, timeout, tell)
    except BaseException:
        _cancel(bridges[0], job_id, "driver_cancelled")
        raise
    events = jobs_client.job_events(bridges[0], job_id)
    return last, events, ticks_taken(events, first, last)


def _cancel(bridge, job_id, why):
    try:
        jobs_client.cancel_job(bridge, job_id, why)
    except jobs_client.JobError:
        pass  # it ended before the cancel arrived


def ticks_taken(events, first, last):
    """Server ticks from job_started to job_ended, else between two snapshots."""
    ticks = {e["type"]: e["data"].get("job_tick") for e in events}
    if ticks.get("job_started") is not None and ticks.get("job_ended") is not None:
        return ticks["job_ended"] - ticks["job_started"]
    if first and last:
        return last["tick"] - first["tick"]
    return None


def held(inventories, item):
    """``item`` counted over ``inventories``, namespaced or bare."""
    bare = item.removeprefix("minecraft:")
    return sum(
        inv.get(bare, 0) + inv.get("minecraft:" + bare, 0) for inv in inventories
    )


def judge(want, snapshot, inventories):
    """(passed, detail): DONE and every wanted count really held across
    ``inventories``."""
    counts = [f"{item} {held(inventories, item)}/{n}" for item, n in want.items()]
    enough = all(held(inventories, item) >= n for item, n in want.items())
    state = snapshot.get("state") or {}
    status = snapshot.get("status")
    detail = f"{status} stop={state.get('stop')} " + " ".join(counts)
    if state.get("missing"):
        detail += f" missing={state['missing']}"
    return status == "DONE" and enough, detail
