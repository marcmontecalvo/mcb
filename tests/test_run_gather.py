"""scripts/run-gather.py: one Java gather job per target, judged from the inventory."""

import json
import runpy
import sys
from contextlib import nullcontext

import pytest

from mclab import jobs_client
from mclab.paths import ROOT

M = "minecraft:"


@pytest.fixture
def program(monkeypatch):
    monkeypatch.syspath_prepend(str(ROOT / "scripts"))
    return runpy.run_path(str(ROOT / "scripts/run-gather.py"))


def resolved(program, monkeypatch, capsys, *argv):
    monkeypatch.setattr(sys, "argv", ["run-gather.py", *argv, "--print-config"])
    with pytest.raises(SystemExit) as stop:
        program["main"]()
    assert stop.value.code == 0, capsys.readouterr().err
    return json.loads(capsys.readouterr().out)["run"]


class FakeBridge:
    episode_id, body_id = "ep", "b1"

    def __init__(self):
        self.records, self.closed = [], False

    def state(self):
        return {}

    def ticks(self, _n):
        pass

    def wait(self, _predicate, timeout):
        pass

    def record(self, kind, _payload):
        self.records.append(kind)

    def close(self):
        self.closed = True


class FakeBody:
    def __init__(self):
        self.inv = {}

    def observe(self):
        return {}

    def inventory(self):
        return dict(self.inv)


class Live:
    """The arena, the session and a job API whose jobs end at once: DONE with the
    wanted items in the bag, unless the item is in ``refuse``."""

    def __init__(self, program, monkeypatch, tmp_path, refuse=()):
        self.bridge, self.body, self.refuse = FakeBridge(), FakeBody(), set(refuse)
        self.started, self.kits, self.ended = [], [], []
        self.folder = tmp_path / "run"
        globals_ = program["main"].__globals__
        fakes = {
            "results_folder": lambda: self.folder,
            "record_run": lambda *_a, **_k: None,
            "exclusive_arena": nullcontext,
            "companion_world": lambda _seed: nullcontext(),
            "open_bridge": lambda _folder: self.bridge,
            "start_session": lambda *_a, **_k: (self.body, "memory"),
            "end_session": lambda _b, memory: self.ended.append(memory),
            "kit": lambda _b, **fields: self.kits.append(fields),
        }
        globals_.update(fakes)
        monkeypatch.setattr(jobs_client, "start_job", self.start)
        monkeypatch.setattr(jobs_client, "job_snapshot", self.snapshot)
        monkeypatch.setattr(jobs_client, "job_events", lambda _b, _id: [])

    def start(self, _bridge, job_id, kind, bodies, **payload):
        self.started.append((job_id, kind, bodies, payload))

    def snapshot(self, _bridge, job_id):
        ((item, n),) = self.started[-1][3]["want"].items()
        if item in self.refuse:
            state = {"stop": "missing", "missing": [item]}
            return {"id": job_id, "status": "FAILED", "tick": 5, "state": state}
        self.body.inv[item] = n
        return {"id": job_id, "status": "DONE", "tick": 5, "state": {"stop": "done"}}

    def rows(self):
        return json.loads((self.folder / "summary.json").read_text(encoding="utf-8"))


def run(program, argv=()):
    args, config = program["options"](["--start", "1", "70", "3", *argv])
    return program["run"](args, config)


@pytest.mark.parametrize(
    ("flags", "targets"),
    [
        ((), [("stone_pickaxe", 1)]),
        (("--iron",), [("stone_pickaxe", 1), ("iron_pickaxe", 1)]),
        (("--raw-iron", "3"), [("stone_pickaxe", 1), ("raw_iron", 3)]),
        (("--iron", "--raw-iron", "3"), [("stone_pickaxe", 1), ("raw_iron", 3)]),
    ],
)
def test_each_target_is_one_gather_job_with_the_run_settings(
    program, monkeypatch, tmp_path, flags, targets
):
    live = Live(program, monkeypatch, tmp_path)
    assert run(program, [*flags, "--vision-radius", "8", "--carry-logs", "0"]) == 0
    assert [(kind, bodies, payload) for _, kind, bodies, payload in live.started] == [
        (
            "gather",
            ["b1"],
            {
                "want": {M + item: n},
                "vision_radius": 8,
                "spare_pickaxes": 3,
                "carry_logs": 0,
            },
        )
        for item, n in targets
    ]
    assert len({job_id for job_id, *_ in live.started}) == len(targets)
    assert [(r["case"], r["pass"]) for r in live.rows()] == [
        (item.replace("_", " "), True) for item, _ in targets
    ]
    assert live.kits == [{"inventory": []}]
    assert live.bridge.records == ["job_started", "job_finished"]
    assert live.ended == ["memory"] and live.bridge.closed


def test_a_target_the_job_could_not_reach_fails_and_the_next_still_runs(
    program, monkeypatch, tmp_path
):
    live = Live(program, monkeypatch, tmp_path, refuse=[M + "stone_pickaxe"])
    assert run(program, ["--iron"]) == 1
    stone, iron = live.rows()
    assert not stone["pass"] and "missing" in stone["detail"]
    assert iron["pass"]
    kept = json.loads(
        (live.folder / "gather-stone-pickaxe.json").read_text(encoding="utf-8")
    )
    assert kept["snapshot"]["status"] == "FAILED"
    assert kept["inventory"] == {}
    assert set(kept) == {"snapshot", "events", "ticks", "inventory"}


def test_progress_names_the_target_and_ends_done(program, monkeypatch, tmp_path):
    live = Live(program, monkeypatch, tmp_path)
    seen = []
    program["main"].__globals__["write_progress"] = lambda _f, **v: seen.append(v)
    run(program)
    assert any(v["stage"].startswith("stone pickaxe") for v in seen)
    assert seen[-1] == {"job": "gather", "stage": "done", "done": 1, "total": 1}
    assert live.folder.is_dir()


def test_a_crash_is_recorded_and_the_session_still_ends(program, monkeypatch, tmp_path):
    live = Live(program, monkeypatch, tmp_path)

    def refused(*_a, **_k):
        raise jobs_client.JobError("job_start", "body_not_ready")

    monkeypatch.setattr(jobs_client, "start_job", refused)
    assert run(program) == 1
    assert "body_not_ready" in live.rows()[-1]["detail"]
    assert live.ended == ["memory"] and live.bridge.closed


@pytest.mark.parametrize("name", ["iron-xray", "iron-mine", "iron-raw"])
def test_the_battery_iron_checks_are_flags_the_launcher_takes(
    program, monkeypatch, capsys, name
):
    battery = runpy.run_path(str(ROOT / "scripts/run-battery.py"))
    (script, *argv), limit = battery["CHECKS"][name]
    assert script == "scripts/run-gather.py"
    settings = resolved(program, monkeypatch, capsys, *argv)
    assert settings["vision_radius"] == (8 if name == "iron-mine" else 32)
    assert (settings["iron"], settings["raw_iron"]) == (
        (False, 3) if name == "iron-raw" else (True, None)
    )
    # past the targets' own limits: the script cancels its job before it is killed
    args, _config = program["options"](argv)
    own = sum(program["TIMEOUTS_S"][item] for item, _ in program["targets"](args))
    assert limit == own + 300


@pytest.mark.parametrize(
    "gone",
    [["--no-ore-vision"], ["--tool-choice", "best"], ["--strip-leg", "8"]],
)
def test_the_python_gather_switches_are_gone(program, monkeypatch, capsys, gone):
    monkeypatch.setattr(
        sys, "argv", ["run-gather.py", "--start", "1", "70", "3", *gone]
    )
    with pytest.raises(SystemExit) as stop:
        program["main"]()
    assert stop.value.code == 2
    assert "unrecognized arguments" in capsys.readouterr().err
