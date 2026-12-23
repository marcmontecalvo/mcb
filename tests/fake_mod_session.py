"""A companion session as the host sees it, with the mod's job queue faked.

The real session forwards to the Java mod: ``start_job`` hands a job to the mod's
``JobQueue`` (``replace`` for ``now``, queued for ``next``), ``job_snapshot`` reads the
mod's view of it, ``take_notices`` returns what the mod's keeper reported (a respawn).
This fake keeps the same one-job-at-a-time queue, and a test plays the mod: it ends a
job (``end``), tells the progress a job reports (``tell``) or kills the body.
"""

import threading
import time

from mclab.companion_jobs import JobSpec

ACTIVE = ("QUEUED", "RUNNING")
_VALID_WEAPONS = frozenset(
    {
        "minecraft:bow",
        "minecraft:trident",
        *(
            f"minecraft:{tier}_{kind}"
            for tier in (
                "wooden",
                "golden",
                "stone",
                "copper",
                "iron",
                "diamond",
                "netherite",
            )
            for kind in ("sword", "axe", "spear")
        ),
    }
)


class FakeBridge:
    """Only the events a session's bridge keeps, each with its own sequence."""

    body_id = "mcbot"

    def __init__(self):
        self.events = []
        self.sequence = 0

    def trim(self, keep):
        """The real bridge drops its oldest events."""
        self.events = self.events[-keep:] if keep else []


class FakeJob:
    """A job as the mod holds it."""

    def __init__(self, java_id, spec, when):
        self.java_id, self.spec, self.when = java_id, spec, when
        self.status = "QUEUED"
        self.state: dict = {}
        self.late: list[tuple[str, dict]] = []  # events of its last tick, unsent

    @property
    def args(self) -> dict:
        return self.spec.payload["args"]


def _telling(state: dict) -> dict:
    return dict(state.get("tell") or {})


class FakeSession:
    def __init__(self):
        self.lock = threading.RLock()
        self.jobs: list[FakeJob] = []
        self.refuse: dict[str, Exception] = {}  # job kind -> why the mod refuses it
        self.outcomes: dict = {}  # job kind -> fn(snapshot) -> result, or raises
        self.spent: dict = {}  # job kind -> fn(state) -> what a job cut short had done
        self.snapshot_error = None
        self.lost: set[str] = set()  # mod ids the mod has no record of
        self.auto_end = False  # every job is done as soon as it starts
        self.body_state = "ready"
        self.notices: list[dict] = []
        self.idle_error = None
        self.idle_failures = 0
        self.halt_error = None
        self.started = False
        self.closed = None
        self.halts = 0
        self.said = []
        self.places = {"home": [0, 64, 0]}
        self.position = [0.5, 64.0, 0.5]
        self.health_value = "ok"
        self.place_threads = []
        self.progress_records = []
        self.defense = {"floor_health": 6, "threat_radius": 12}
        self.defense_stops = []
        self.log_level = "live"
        self.job_levels = []  # what job_log_level was given, and restores as "restore"
        self.trials = []
        self.trial_result = {"summoned": []}
        self.bridge = FakeBridge()  # the hub-wide ops take it; the fake hub ignores it
        self.undrained: list[tuple[str, dict]] = []  # sent by the mod, not yet read
        self.drains = 0
        self.orders = []

    # --- the mod's job queue ---------------------------------------------------------
    def prepare(self, intent, args, actor):
        spent = self.spent.get(intent)
        payload = {"args": args, "survives_restart": intent == "build"}
        return JobSpec(intent, payload, _telling, lambda *_: {}, spent)

    def start_job(self, java_id, spec, when):
        with self.lock:
            if spec.kind in self.refuse:
                raise self.refuse[spec.kind]
            if when == "now":  # ``replace``: the mod ends what the body has
                for job in self.jobs:
                    if job.status in ACTIVE:
                        job.status = "CANCELLED"
            job = FakeJob(java_id, spec, when)
            self.jobs.append(job)
            self._promote()
            if self.auto_end and job.status == "RUNNING":
                self.end(job)

    def _promote(self):
        if not any(j.status == "RUNNING" for j in self.jobs):
            for job in self.jobs:
                if job.status == "QUEUED":
                    job.status = "RUNNING"
                    return

    def job_snapshot(self, java_id):
        if self.snapshot_error is not None:
            raise self.snapshot_error
        with self.lock:
            for job in self.jobs:
                if job.java_id == java_id and java_id not in self.lost:
                    self.undrained += job.late  # sent while the snapshot was read
                    job.late = []
                    return {
                        "id": java_id,
                        "kind": job.spec.kind,
                        "status": job.status,
                        "state": dict(job.state),
                    }
        return None

    def finish(self, spec, snapshot):
        outcome = self.outcomes.get(spec.kind)
        if outcome is None:
            return {"kind": spec.kind}
        return outcome(snapshot)

    def halt(self):
        self.halts += 1
        if self.halt_error is not None:
            raise self.halt_error
        with self.lock:  # job_stop: the mod ends the running job and the queued ones
            for job in self.jobs:
                if job.status in ACTIVE:
                    job.status = "CANCELLED"

    # --- what a test does as the mod ---------------------------------------------
    def job(self, n=0) -> FakeJob:
        """The nth job the mod has, once the host has sent it."""
        assert wait_until(lambda: len(self.jobs) > n), f"job {n} never reached the mod"
        return self.jobs[n]

    def running(self, n=0) -> FakeJob:
        """The nth job, once the mod runs it."""
        job = self.job(n)
        assert wait_until(lambda: job.status == "RUNNING"), f"job {n}: {job.status}"
        return job

    def begin(self, java_id, kind="attack", *, body="mcbot", when="now") -> FakeJob:
        """The mod starts a job itself (an arena series sends its bots in). Its job
        events are shared, as every job's."""
        with self.lock:
            if body == self.bridge.body_id:
                self.start_job(java_id, JobSpec(kind, {}, _telling, None), when)
            data = {"job_id": java_id, "job_tick": 0}
            self._bridge_event("job_started", {**data, "kind": kind})
            self._bridge_event("job_joined", {**data, "body": body})
            return self.jobs[-1] if self.jobs else None

    def tell(self, job, **progress):
        with self.lock:
            job.state["tell"] = progress

    def step(self, job, step, *, java_id=None):
        """One body step of a job, as the mod sends it: a shared ``job_step`` event
        (``ServerJobs.sync``) on the bridge, tagged with the job's mod id. ``java_id``
        names another body's job."""
        with self.lock:
            self._bridge_event(
                "job_step", self._step_data(java_id or job.java_id, step)
            )

    @staticmethod
    def _step_data(java_id, step):
        return {"job_id": java_id, "job_tick": 1, "id": java_id, "step": step}

    def end(self, job, status="DONE", *, last_step=None, **state):
        """The mod ends the job. ``last_step``: a step from the job's final tick, sent
        after the host's last drain: it reaches the bridge only on the next drain after
        the host reads the ended snapshot."""
        with self.lock:
            job.status = status
            job.state.update(state)
            if last_step is not None:
                job.late.append(("job_step", self._step_data(job.java_id, last_step)))
            self._promote()

    def drain_events(self):
        """The bridge reads the mod's newest events."""
        with self.lock:
            self.drains += 1
            self._drain()

    def _drain(self):
        waiting, self.undrained = self.undrained, []
        for kind, data in waiting:
            self._bridge_event(kind, data)

    def _bridge_event(self, kind, data):
        self.bridge.sequence += 1
        self.bridge.events.append(
            {"type": kind, "data": data, "sequence": self.bridge.sequence}
        )

    # --- the rest of the session -------------------------------------------------
    def give_directive(self, **order):
        """The body's directive op: it answers with the order it now holds."""
        order = {k: v for k, v in order.items() if v is not None}
        self.orders.append(dict(order))
        if order.get("mode") in (None, "auto"):
            return {"mode": "auto", "active": True}
        if "weapon" in order:
            raw_w = str(order["weapon"]).strip().lower()
            norm_w = raw_w if ":" in raw_w else f"minecraft:{raw_w}"
            if norm_w not in _VALID_WEAPONS:
                order.pop("weapon", None)
        ttl = order.get("ttl_s", 60)
        pos = order.pop("pos", None)
        return {
            **order,
            **({} if pos is None else {"position": list(pos)}),
            "active": True,
            "remaining_s": None if not ttl else float(ttl),
        }

    def start(self):
        self.started = True

    def trial(self, spec):
        self.trials.append((spec, threading.current_thread().name))
        if isinstance(self.trial_result, Exception):
            raise self.trial_result
        return self.trial_result

    def defense_settings(self, changes):
        self.defense.update(changes)
        return dict(self.defense)

    def set_log_level(self, level=None):
        """The bridge's level; None reads it."""
        if level is not None:
            self.log_level = level
        return {"level": self.log_level}

    def job_log_level(self, level):
        self.job_levels.append(level)

    def restore_log_level(self):
        self.job_levels.append("restore")

    def stop_defense(self):
        self.defense_stops.append(threading.current_thread().name)
        return {"defending": False}

    def guard_event(self, kind, **data):
        """The mod's guard event, as the bridge holds it after a state() drain."""
        with self.lock:
            self._bridge_event(kind, data)

    def idle(self):
        if self.idle_error is not None:
            self.idle_failures += 1
            raise self.idle_error
        with self.lock:  # the poll drains the bridge too
            self._drain()
        return self.snapshot()

    def take_notices(self):
        with self.lock:
            notices, self.notices = self.notices, []
        return notices

    def snapshot(self):
        return {
            "tick": 1,
            "body_state": self.body_state,
            "position": list(self.position),
            "health": 20.0,
            "food": 20,
            "inventory": {"minecraft:dirt": 3},
            "players": [
                {"name": "Steve", "position": [4.5, 64.0, 2.5], "distance": 4.5}
            ],
        }

    def health(self):
        return self.health_value

    def say(self, text, to=None):
        self.said.append((text, to))

    def list_places(self):
        self.place_threads.append(threading.current_thread().name)
        return [{"name": n, "position": p} for n, p in self.places.items()]

    def remember_place(self, name, pos):
        self.place_threads.append(threading.current_thread().name)
        self.places[name] = list(pos or [0, 64, 0])
        return {"name": name, "position": self.places[name]}

    def record_progress(self, job):
        self.progress_records.append(job["progress"])

    def close(self, despawn=False):
        self.closed = {"despawn": despawn}


class Clock:
    def __init__(self):
        self.now = 1_000.0

    def __call__(self):
        return self.now


def wait_until(predicate, timeout=5):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return True
        time.sleep(0.005)
    return predicate()


__all__ = [
    "Clock",
    "FakeBridge",
    "FakeJob",
    "FakeSession",
    "wait_until",
]
