"""The mod as a companion host sees it: one bot's body and its order desk, faked.

The desk (``order``, the line ``Host`` sends its orders on) keeps one running job and a
queue, as the mod's does, and tells of every change with an ``order`` event on the
bridge. A test plays the rest of the mod: it ends a job (``end``), tells how far one is
(``tell``), or kills the body.
"""

import copy
import threading
import time

from mclab.companion_intents import JOB_INTENTS

OVER = ("succeeded", "failed", "cancelled")


class FakeBridge:
    """Only the events a session's bridge keeps, each with its own sequence."""

    def __init__(self):
        self.events = []
        self.sequence = 0

    def add(self, kind, data):
        self.sequence += 1
        self.events.append({"type": kind, "data": data, "sequence": self.sequence})

    def trim(self, keep):
        """The real bridge drops its oldest events."""
        self.events = self.events[-keep:] if keep else []


class FakeSession:
    def __init__(self, name="MCBot"):
        self.name = name
        self.lock = threading.RLock()
        self.bridge = FakeBridge()  # the hub-wide ops take it; the fake hub ignores it
        self.jobs: dict[str, dict] = {}
        self.keys: dict[str, str] = {}
        self.asked: list[tuple] = []  # every order: (intent, args, actor, key)
        self.refuse: dict[str, str] = {}  # intent -> why the mod does not do it
        self.down = None  # an error instead of any answer
        self.deaf = False  # the events of the desk go missing
        self.auto_end = False  # every job is done as soon as it starts
        self.body_state = "ready"
        self.notices: list[dict] = []
        self.idle_error = None
        self.idle_failures = 0
        self.started = False
        self.closed = None
        self.said = []
        self.health_value = "ok"
        self.progress_records = []
        self.log_level = "live"
        self.teams = None  # a ``fake_teams.FakeTeams``, for the orders about a team
        self.trials = []
        self.trial_result = {"summoned": []}

    # --- the order desk --------------------------------------------------------------
    def order(self, bot, intent, args, actor, key=None):
        assert bot == self.name
        with self.lock:
            self.asked.append((intent, dict(args or {}), actor, key))
            if self.down is not None:
                raise self.down
            if intent in self.refuse:
                return {"ok": False, "error": self.refuse[intent]}
            return self._answer(intent, dict(args or {}), actor, key)

    def _answer(self, intent, args, actor, key):
        if intent in JOB_INTENTS:
            job = self.jobs[self.keys[key]] if key in self.keys else None
            result = {"job": copy.deepcopy(job or self._new(intent, args, actor, key))}
        elif intent == "job_status":
            job = self.jobs.get(args["job_id"])
            if job is None:
                return {"ok": False, "error": f"No job {args['job_id']}"}
            result = {"job": copy.deepcopy(job)}
        elif intent == "status":
            runs = [job for job in self.jobs.values() if job["state"] == "running"]
            result = {
                "bot": self.name,
                "health": 20.0,
                "job": copy.deepcopy(runs[0]) if runs else None,
                "explanation": "Idle at 0 64 0.",
            }
        elif intent == "stop":
            result = self._stop()
        elif intent == "say":
            result = {"said": args["text"], "to": args.get("to")}
            self.say(args["text"], args.get("to"))
        elif intent == "team_status":
            result = self.teams.teams(None, bot=self.name)
        elif intent == "team_say":
            result = self._team_say(args["text"])
        else:
            result = {intent: args}
        return {"ok": True, "result": result}

    def _team_say(self, text):
        team = self.teams.team_of(self.name)
        self.teams.team_note(None, team, message=text, sender=self.name)
        heard = [m for m in self.teams.members[team] if m != self.name]
        self.event("team_said", name=self.name, team=team, text=text, heard=heard)
        return {"said": text, "team": team, "delivered_to": heard}

    def _new(self, intent, args, actor, key):
        if args.get("when", "now") == "now":
            self._cancel("replaced")
        job = {
            "id": f"j-{self.name}-{len(self.jobs) + 1}",
            "intent": intent,
            "args": args,
            "actor": actor.to_dict(),
            "key": key,
            "state": "queued",
            "progress": {"stage": None, "done": None, "total": None, "detail": None},
            "result": None,
            "error": None,
        }
        self.jobs[job["id"]] = job
        if key is not None:
            self.keys[key] = job["id"]
        self._tell("job_queued", job)
        self._promote()
        return job

    def _promote(self):
        if any(job["state"] == "running" for job in self.jobs.values()):
            return
        for job in self.jobs.values():
            if job["state"] == "queued":
                job["state"] = "running"
                self._tell("job_started", job)
                if self.auto_end:
                    self.end(job["id"])
                return

    def _cancel(self, error):
        ended = [job for job in self.jobs.values() if job["state"] not in OVER]
        for job in ended:
            job.update(state="cancelled", error=error)
            self._tell("job_finished", job)
        return [job["id"] for job in ended]

    def _stop(self):
        running = [i for i, job in self.jobs.items() if job["state"] == "running"]
        ended = self._cancel("stopped")
        return {
            "stopped": running[0] if running else None,
            "cancelled": [i for i in ended if i not in running],
        }

    def _tell(self, kind, job, bot=None):
        if self.deaf:
            return
        wire = {k: v for k, v in copy.deepcopy(job).items() if v is not None}
        self.event("order", bot=bot or self.name, type=kind, job=wire)

    # --- what a test does as the mod ---------------------------------------------
    def event(self, kind, **data):
        with self.lock:
            self.bridge.add(kind, data)

    def running(self) -> dict:
        """The running job, once there is one."""

        def found():
            return [j for j in self.jobs.values() if j["state"] == "running"]

        assert wait_until(found), "no job runs"
        return found()[0]

    def say(self, text, to=None):
        self.said.append((text, to))
        self.event("bot_said", name=self.name, text=text, to=to)

    def tell(self, job_id, **progress):
        with self.lock:
            job = self.jobs[job_id]
            job["progress"].update(progress)
            fields = ("id", "intent", "args", "actor", "progress")
            self._tell("job_progress", {k: job[k] for k in fields})

    def end(self, job_id, state="succeeded", *, result=None, error=None):
        with self.lock:
            job = self.jobs[job_id]
            job.update(state=state, result=result, error=error)
            self._tell("job_finished", job)
            self._promote()

    # --- the session -----------------------------------------------------------------
    def start(self):
        self.started = True

    def idle(self):
        if self.idle_error is not None:
            self.idle_failures += 1
            raise self.idle_error
        return self.body_state

    def take_notices(self):
        with self.lock:
            notices, self.notices = self.notices, []
        return notices

    def health(self):
        return self.health_value

    def log_level_is(self, level):
        self.log_level = level

    def trial(self, spec):
        self.trials.append((spec, threading.current_thread().name))
        if isinstance(self.trial_result, Exception):
            raise self.trial_result
        return self.trial_result

    def record_progress(self, job):
        self.progress_records.append((job["state"], job["progress"]))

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


__all__ = ["Clock", "FakeBridge", "FakeSession", "wait_until"]
