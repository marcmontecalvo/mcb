"""Adapters for the local UI; existing runners and files remain authoritative."""

import json
import math
import os
import re
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path
from statistics import median

from mclab import build_stats, companion_progress, companion_status, event_log
from mclab.dashboard_metrics import compare_data
from mclab.paths import ROOT

COMPANION_CHECKS = ("crafting", "placement", "animals", "containers")
COMPANION_JOBS = (*COMPANION_CHECKS, "gather", "build")
COORDINATE_LIMIT = 30_000_000
SCHEMATIC_DIRS = ("tests/fixtures/schematics", "builds")
BUILD_DIRS = (*SCHEMATIC_DIRS, "results/companion")
COMPANION_DEFAULT_START = [0, 64, 0]
KILL_GRACE_S = 120


def project_file(relative):
    """Only explicit JSON inputs inside this checkout, never secrets or archives."""
    if not isinstance(relative, str):
        raise ValueError("Select a JSON file")
    path = (ROOT / relative).resolve()
    if (
        not path.is_relative_to(ROOT.resolve())
        or path.suffix != ".json"
        or any(p in {"sources", ".git", ".venv", "node_modules"} for p in path.parts)
        or not path.is_file()
    ):
        raise ValueError("Select an existing project JSON file")
    return path


def catalog():
    from mclab import dashboard_suites

    return {
        "companion": companion_catalog(),
        "houses": houses(),
        "config_files": [
            "config/lab.json",
            "courses/profiles.json",
            "config/backends.json",
            "config/navigation_body_profile.json",
            "config/initial_body_profile.json",
        ],
        "tests": dashboard_suites.test_catalog(),
        "sections": dashboard_suites.sections(),
        "presets": dashboard_suites.presets(),
        "suites": dashboard_suites.list_suites(),
    }


def companion_files(suffix, directories):
    """Project-relative files with this suffix; results/companion is one level deep."""
    found = []
    for directory in directories:
        pattern = "*/*" if directory == "results/companion" else "*"
        found += [p for p in (ROOT / directory).glob(pattern + suffix) if p.is_file()]
    return sorted(p.relative_to(ROOT).as_posix() for p in found)


def houses():
    """Selectable build files with plain names; the value stays the repo path."""
    result = []
    for path in companion_files(".build.json", SCHEMATIC_DIRS):
        name = Path(path).name.removesuffix(".build.json").replace("_", "-")
        if name.startswith("house-"):
            name = name[6:] + " house"
        result.append({"path": path, "label": name.replace("-", " ").capitalize()})
    return result


def companion_catalog():
    return {
        "checks": [
            name
            for name in COMPANION_CHECKS
            if (ROOT / "scripts" / script_name(name)).is_file()
        ],
        "builds": companion_files(".build.json", BUILD_DIRS),
        "schematics": companion_files(".litematic", SCHEMATIC_DIRS),
    }


def companion_file(relative, suffix, directories, what):
    """A file directly inside an allowed folder (resolved: no traversal or symlinks)."""
    if not isinstance(relative, str) or not relative.endswith(suffix):
        raise ValueError(f"Select a {what}")
    path = (ROOT / relative).resolve()
    root = ROOT.resolve()
    flat = {(root / d).resolve() for d in directories if d != "results/companion"}
    nested = (root / "results/companion").resolve()
    in_nested = "results/companion" in directories and path.parent.parent == nested
    if not path.is_file() or not (path.parent in flat or in_nested):
        raise ValueError(f"Select an existing {what} from the list")
    return path


def convert_schematic(relative):
    """mclab schematic convert, in-process: builds/<name>.build.json + material list."""
    from mclab import schematic

    source = companion_file(relative, ".litematic", SCHEMATIC_DIRS, "schematic")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", source.stem):
        raise ValueError("Schematic file name has unsupported characters")
    output = ROOT / "builds" / (source.stem + ".build.json")
    output.parent.mkdir(exist_ok=True)
    try:
        built = schematic.convert(source, output)
    except (OSError, ValueError, TypeError, KeyError, LookupError) as error:
        raise ValueError(f"Conversion failed: {error}") from error
    return {
        "output": output.relative_to(ROOT).as_posix(),
        "size": built["size"],
        "materials": built["materials"],
        "flags": built["flags"],
    }


def integer(value, low, high, name):
    if type(value) is not int or not low <= value <= high:
        raise ValueError(f"{name} must be {low}..{high}")
    return value


def _plan(request):
    """A setup action, or one companion script from the form's own fields."""
    kind = request.get("kind")
    if kind == "setup":
        operation = request.get("operation")
        if operation not in {"server-start", "play-start", "arena-start"}:
            raise ValueError("Unknown setup action")
        return {
            "kind": kind,
            "operation": operation,
            "entrant": operation,
            "expected": 0,
        }
    if kind == "companion":
        return companion_job(request)
    raise ValueError("Unknown run type")


def plan(request):
    """Freeze one shared config per batch while retaining legacy admissions."""
    from mclab.run_config import resolve_config
    from mclab.run_launch import validate_launch

    if not isinstance(request, dict):
        raise ValueError("Expected a run selection")
    shared = request.get("run_config")
    if shared is not None and (
        not isinstance(shared, dict) or not isinstance(shared.get("run", {}), dict)
    ):
        raise ValueError("Run config must be an object with a run object")
    family = (shared or {}).get("run", {}).get("test", request.get("kind"))
    if family == "companion" and request.get("job") in {"gather", "build"}:
        family = request["job"]
    if family in {"gather", "build"} and (shared is not None or request.get("preset")):
        request = {**request, "kind": "companion", "job": family}
    given = shared is not None or request.get("preset")
    if family == "courses" or (given and family not in {"gather", "build", "setup"}):
        explicit = {
            key: request[key] for key in ("seed", "count", "course") if key in request
        }
        if family == "companion" and "job" in request:
            explicit["check"] = request["job"]
        config = resolve_config(
            family,
            preset=request.get("preset"),
            base=shared,
            overrides={"run": explicit},
            root=ROOT,
        )
        validate_launch(config)
        if family == "battery":
            output = (ROOT / config["run"]["output"]).resolve()
            if not output.is_relative_to((ROOT / "results").resolve()):
                raise ValueError("Battery output must be inside results")
        return [
            {
                "kind": family,
                "run_config": config,
                "expected": 1,
                "entrant": family,
                "course": config["run"].get("course"),
                "shared_launch": True,
                "input_files": preset_input(request),
            }
        ]
    job = _plan(request)
    if job["kind"] != "setup":
        job["run_config"] = config_for_job(job)
        job["input_files"] = preset_input(request)
    return [job]


def preset_input(request):
    """The preset file a request named, as launch_record's input reference."""
    name = request.get("preset")
    if not name:
        return {}
    return {"preset": "config/presets/" + name.removesuffix(".json") + ".json"}


def config_for_job(job):
    from mclab.run_config import resolve_config

    if "run_config" in job:
        return job["run_config"]
    return resolve_config(
        "companion",
        overrides={"run": {"check": job["companion"], "arguments": job["args"]}},
    )


def script_name(name):
    if name == "gather":
        return "run-gather.py"
    return "run-build.py" if name == "build" else f"check-{name}.py"


def companion_job(request):
    name = request.get("job")
    if name not in COMPANION_JOBS:
        raise ValueError("Unknown companion job")
    if not (ROOT / "scripts" / script_name(name)).is_file():
        raise ValueError(f"scripts/{script_name(name)} does not exist yet")
    resolved = None
    if name in {"gather", "build"} or "run_config" in request or "preset" in request:
        from mclab.run_config import resolve_config

        if name not in {"gather", "build"}:
            raise ValueError("Shared configuration is supported for gather/build only")
        # Explicit legacy form values take precedence over preset/config values.
        explicit = {
            key: request[key]
            for key in (
                "start",
                "seed",
                "iron",
                "build",
                "dx",
                "dz",
                "rotation",
                "margin",
                "supply",
                "coal",
                "inspect",
            )
            if key in request
        }
        resolved = resolve_config(
            name,
            defaults={
                "run": {
                    "start": COMPANION_DEFAULT_START,
                    "seed": 1337 if name == "gather" else None,
                }
            },
            preset=request.get("preset"),
            base=request.get("run_config"),
            overrides={"run": explicit},
        )
        if resolved["run"]["resume"]:
            from mclab.run_launch import prepare_config

            project_file(resolved["run"]["resume"])
            resolved = prepare_config(resolved)
        request = {**request, **resolved["run"]}
        if request["start"] is None:
            request["start"] = COMPANION_DEFAULT_START
            resolved["run"]["start"] = request["start"]
    job = {"kind": "companion", "companion": name, "entrant": name, "expected": 0}
    args = []
    if name in {"gather", "build"}:
        start = request.get("start", COMPANION_DEFAULT_START)
        if not isinstance(start, list) or len(start) != 3:
            raise ValueError("Enter start X Y Z")
        job["start"] = [
            integer(v, -COORDINATE_LIMIT, COORDINATE_LIMIT, "Start coordinate")
            for v in start
        ]
        args += ["--start", *map(str, job["start"])]
    if name == "gather":
        iron = request.get("iron", False)
        if type(iron) is not bool:
            raise ValueError("Iron must be true or false")
        job["iron"] = iron
        args += ["--iron"] if iron else []
        # The lab world is flat: gathering runs in a saved natural world.
        seed = request.get("seed", 1337)
        if seed is not None:
            job["seed"] = natural_seed(seed)
            args += ["--seed", str(job["seed"])]
    if name == "build":
        path = companion_file(request.get("build"), ".build.json", BUILD_DIRS, "build")
        dx = integer(request.get("dx", 3), -1000, 1000, "dx")
        dz = integer(request.get("dz", 2), -1000, 1000, "dz")
        rotation = request.get("rotation", 0)
        if type(rotation) is not int or rotation not in {0, 90, 180, 270}:
            raise ValueError("Rotation must be 0, 90, 180 or 270")
        job.update(
            build=path.relative_to(ROOT.resolve()).as_posix(),
            dx=dx,
            dz=dz,
            rotation=rotation,
        )
        args += ["--build", job["build"], "--dx", str(dx), "--dz", str(dz)]
        args += ["--rotation", str(rotation)]
        args += build_options(request, job)
    job["args"] = args
    if resolved is not None:
        job["run_config"] = resolved
    return job


def natural_seeds():
    """Seeds that have a saved natural world a gather or build can run in."""
    from mclab import natural_world

    found = []
    for path in natural_world.SNAPSHOTS.glob("natural-*/level.dat"):
        try:
            found.append(int(path.parent.name.removeprefix("natural-")))
        except ValueError:
            continue
    return sorted(found)


def natural_seed(value):
    from mclab.natural_world import SNAPSHOTS, level

    seed = integer(value, -(2**63), 2**63 - 1, "Seed")
    if not (SNAPSHOTS / level(seed) / "level.dat").is_file():
        raise ValueError(f"No saved natural world for seed {seed}")
    return seed


def build_options(request, job):
    """run-build.py's own options, refused here the way its parser refuses them."""
    args = []
    seed = request.get("seed")  # None: build in the flat lab world
    if seed is not None:
        job["seed"] = natural_seed(seed)
        args += ["--seed", str(job["seed"])]
    margin = integer(request.get("margin", 1), 0, 16, "Margin")
    flags = {}
    for name in ("supply", "inspect"):
        flags[name] = request.get(name, False)
        if type(flags[name]) is not bool:
            raise ValueError(f"{name.capitalize()} must be true or false")
    coal = request.get("coal", "item")
    if coal not in ("item", "block", "ore"):
        raise ValueError("Coal must be item, block or ore")
    if coal != "item" and not flags["supply"]:
        raise ValueError("A coal form needs supply chests")
    job.update(margin=margin, coal=coal, **flags)
    args += ["--margin", str(margin)]
    if flags["supply"]:
        args += ["--supply", "--coal", coal]
    return args + (["--inspect"] if flags["inspect"] else [])


def folder(job):
    config = job.get("run_config") or {}
    run = config.get("run", {})
    if job["kind"] == "battery":
        return str((ROOT / run["output"]).resolve().parent)
    if job["kind"] == "courses" and run.get("operation") in {"reset", "episodes"}:
        return "qualification" if run.get("course") == "C1" else "navigation"
    if job.get("shared_launch") and job["kind"] == "companion":
        return {
            "body-commands": "qualification",
            "body-protocol": "qualification",
            "reference-fixtures": "qualification",
            "awareness": "awareness",
            "companion-wading": "wading",
            "companion-scaffold": "scaffolding",
            "site-fill": "site-fill",
        }.get(run.get("check"), "companion")
    if job["kind"] == "setup":
        return "__setup_no_artifacts__"
    from mclab.play_runs import FAMILIES as PLAY

    if job["kind"] in PLAY:  # results/<family>/<stamp>/summary.json
        return job["kind"]
    return "execution" if job["kind"] == "courses" else "companion"


def setup(operation):
    from mclab import natural_world, play_runs, server
    from mclab.recorder import exclusive_arena

    if operation in ("play-start", "arena-start"):  # not the lab's arena lock
        instance = operation.partition("-")[0]
        return {
            "status": "completed_setup",
            "details": play_runs.ensure_server(instance),
        }
    with exclusive_arena():  # server-start
        state = server.status()["state"]
        if state in {"stopped", "exited"}:
            server.start()
        if state != "running":  # also covers a lab that is still booting
            natural_world.wait_state({"running"}, 300)
        return {
            "status": "completed_setup",
            "details": {"state": server.status()["state"]},
        }


def execute(job):
    from mclab.run_launch import (
        execute_config,
        launch_record,
        prepare_config,
        record_outcome,
    )

    if job["kind"] == "setup":
        return setup(job["operation"])
    config = prepare_config(config_for_job(job))
    job["run_config"] = config
    with launch_record(config, input_references=job.get("input_files")):
        if job.get("shared_launch"):
            result = execute_config(config)
            if type(result) is int:
                result = {
                    "status": "completed_" + config["run"]["test"]
                    if result == 0
                    else "failed",
                    "returncode": result,
                }
                if config["run"]["test"] == "battery":
                    result["run_id"] = Path(config["run"]["output"]).name
        else:
            result = run_companion(job)
        record_outcome(result)
        return result


# Windows: Ctrl+Break reaches the script as KeyboardInterrupt so its finally
# blocks despawn the body; elsewhere SIGINT does the same.
_SHIM = (
    "import os, runpy, signal, sys\n"
    "sig = getattr(signal, 'SIGBREAK', signal.SIGINT)\n"
    "signal.signal(sig, signal.default_int_handler)\n"
    "script = sys.argv[1]\n"
    "sys.argv = sys.argv[1:]\n"
    "sys.path.insert(0, os.path.dirname(os.path.abspath(script)))\n"
    "runpy.run_path(script, run_name='__main__')\n"
)


def stop_child(process):
    """Ask the script to unwind (it despawns its body), then force after a grace."""
    import signal

    try:
        process.send_signal(
            signal.CTRL_BREAK_EVENT if os.name == "nt" else signal.SIGINT
        )
        process.wait(KILL_GRACE_S)
    except (subprocess.TimeoutExpired, OSError):
        process.kill()
        process.wait()


def companion_result_dir(job):
    """Newest results/companion folder the job's start did not already see."""
    seen = set(job.get("before", []))
    found = [
        p
        for p in (ROOT / "results/companion").glob("*")
        if p.is_dir() and p.relative_to(ROOT).as_posix() not in seen
    ]
    return max(found, key=lambda p: p.name, default=None)


def run_companion(job):
    """Run one companion script as a child process; its stdout is the session log."""
    from mclab import server
    from mclab.run_launch import active_record_folder

    if server.status()["state"] != "running":
        raise RuntimeError("The lab server is not running; use Start lab first")
    script = ROOT / "scripts" / script_name(job["companion"])
    if not script.is_file():
        raise RuntimeError(f"{script.name} not found")
    flags = (
        subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW
        if os.name == "nt"
        else 0
    )
    # Inherits the worker's stdout/stderr (console.log); -u keeps lines live.
    # The script takes the arena lock itself, so the worker must not.
    import tempfile

    # A file avoids Windows command-line limits for large protected footprints.
    temporary = tempfile.TemporaryDirectory(prefix="mcb-run-config-")
    try:
        args = job["args"]
        if "run_config" in job:
            config_path = Path(temporary.name) / "run_config.json"
            config_path.write_text(
                json.dumps(job["run_config"], allow_nan=False), encoding="utf-8"
            )
            args = ["--run-config", str(config_path)]
        process = subprocess.Popen(
            [sys.executable, "-u", "-c", _SHIM, str(script), *args],
            cwd=ROOT,
            stdin=subprocess.DEVNULL,
            creationflags=flags,
            env={**os.environ, "MCB_LAUNCH_RECORD": active_record_folder()}
            if active_record_folder() is not None
            else None,
        )
        try:
            while True:
                try:
                    code = process.wait(0.5)
                    break
                except subprocess.TimeoutExpired:
                    continue
        except KeyboardInterrupt:
            stop_child(process)
            record_launch(job)
            raise
    finally:
        temporary.cleanup()
    folder = record_launch(job)
    if folder is not None and not (folder / companion_progress.JOB).exists():
        companion_progress.write_job(folder, job["companion"])
    if folder is None or not (folder / "summary.json").is_file():
        return {"error": f"{script.name} exited with code {code} before summary.json"}
    return {"status": "completed_companion", "returncode": code}


def record_launch(job):
    """Leave what the run was started with in its folder: build.json does not say
    which build file, seed or options, and run comparison needs to know."""
    folder = companion_result_dir(job)
    if folder is not None and not (folder / build_stats.LAUNCH).exists():
        keys = ("companion", "build", "seed", "start", "args")
        companion_progress._write(
            folder / build_stats.LAUNCH, {k: job.get(k) for k in keys}
        )
    return folder


def companion_live(folder, events=12):
    """What a running companion job has produced so far (partial files tolerated)."""
    live = {"folder": folder.relative_to(ROOT).as_posix()}
    progress = companion_progress.read_progress(folder)
    if progress:
        live["progress"] = progress
    cases = companion_progress.read_json_file(folder / "summary.json")
    if isinstance(cases, list):
        live["cases"] = [
            {k: c.get(k) for k in ("case", "pass", "detail")}
            for c in cases
            if isinstance(c, dict)
        ]
    report = companion_progress.read_json_file(folder / "build.json")
    if isinstance(report, dict):
        live["report"] = {
            "stop": report.get("stop"),
            "steps": report.get("steps"),
            "counts": report.get("counts"),
            "skipped": len(report.get("skipped") or {}),
            "final_diff": report.get("final_diff"),
        }
    # a running job's logs are plain files; the names live in build_stats
    live["events"] = [
        row
        for path in build_stats.event_logs(folder)
        if path.suffix != ".gz"
        for row in companion_events(path, events)
    ][-events:]
    # one-line "what is it doing / why stalled" from the same logic as the CLI status
    tail = [
        {
            "type": f"{e['op']}_{e['result']}",
            "at": e.get("at"),
            "data": {"reason": e["reason"]},
        }
        for e in live["events"]
        if e["result"] != "rejected"
    ]
    live["explain"] = companion_status.explain(
        progress, {"status": "running"}, tail, time.time()
    )
    return live


def companion_events(path, count):
    """Last `count` op results (X_done / X_failed / rejected), however many
    policy_sample records sit between them. Each row gets `at`, the wall time
    (epoch s) it was logged, from monotonic_ns relative to the newest record and
    the log's mtime."""
    path = Path(path)
    if not path.exists():  # callers pass <run>/events.jsonl; the store is beside it
        path = event_log.resolve(path)
    kinds = ["%_done", "%_failed", "rejected%"]  # companion_event filters exactly
    rows = []
    for event in event_log.tail(
        path, count * 4, types=["server_event"], kind_like=kinds
    ):
        try:
            row = companion_event(event)
        except (AttributeError, TypeError, KeyError):
            continue
        if row:
            row["mono"] = event.get("monotonic_ns")
            rows.append(row)
    rows = rows[-count:]
    newest = event_log.tail(path, 1)
    last = newest[0].get("monotonic_ns") if newest else None
    try:
        mtime = event_log.mtime(path)
    except OSError:
        mtime = None
    for row in rows:
        mono = row.pop("mono")
        row["at"] = (
            mtime - (int(last) - mono) / 1e9
            if last and mtime and isinstance(mono, int)
            else None
        )
    return rows


def companion_event(event):
    if event.get("type") != "server_event":
        return None
    payload = event["payload"]
    kind = payload.get("type", "")
    data = payload.get("data") or {}
    if kind.endswith(("_done", "_failed")):
        op, _, result = kind.rpartition("_")
    elif kind.startswith("rejected"):
        op, result = data.get("op", "?"), "rejected"
    else:
        return None
    return {
        "op": op,
        "result": result,
        "reason": data.get("reason"),
        "target": next(
            (
                str(data[k])
                for k in ("target", "block", "item", "pos", "position", "cell")
                if data.get(k) is not None
            ),
            None,
        ),
        "tick": payload.get("tick"),
    }


def summary_paths():
    # Original suite/run layout; never recurse into archived executable sources.
    return sorted((ROOT / "results").glob("*/*/summary.json"))


def arena_summary_paths():
    """Arena series artifacts inspected from the scenario comparison detail view."""
    return sorted((ROOT / "results/companion/arena").glob("*.json"))


def result_rows(path, value):
    """Separate entrants in historical natural cohorts without altering evidence."""
    if isinstance(value, list) and all(
        isinstance(c, dict) and "case" in c and "pass" in c for c in value
    ):
        value = companion_summary(value, companion_progress.job_name(path.parent))
    if not isinstance(value, dict):
        raise ValueError("Run summary must be a JSON object")
    entrants = sorted(
        {
            r["entrant"]
            for r in value.get("attempts", [])
            if isinstance(r.get("entrant"), str)
        }
    )
    if entrants:
        return [
            result_row(
                path,
                {
                    **value,
                    "entrant": entrant,
                    "attempts": [
                        r for r in value["attempts"] if r.get("entrant") == entrant
                    ],
                },
            )
            for entrant in entrants
        ]
    return [result_row(path, value)]


def companion_summary(cases, job=None):
    """Companion scripts (check-*, run-*) write a plain list of cases."""
    passed = all(c["pass"] for c in cases)
    return {
        "suite": "companion",
        "controller": "mcb",
        "course_id": job or "companion check",
        "status": "passed" if passed else "failed",
        "checks": [{**c, "status": "passed" if c["pass"] else "failed"} for c in cases],
    }


def outcomes(value):
    for key in ("attempts", "episodes", "outcomes", "checks", "resets"):
        rows = value.get(key)
        # Some summaries list check names as strings; only dict rows are outcomes.
        if isinstance(rows, list):
            rows = [r for r in rows if isinstance(r, dict)]
            if rows:
                return rows
    if isinstance(value.get("outcome"), dict):
        row = dict(value["outcome"])
        if isinstance(value.get("controller"), dict):
            row["navigation"] = value["controller"]
        return [row]
    return []


def result_row(path, value):
    rows = outcomes(value)
    statuses = Counter(
        r.get("status", "passed" if r.get("passed") else "unknown") for r in rows
    )
    ticks = []
    for row in rows:
        tick = row.get("ticks")
        if tick is None and all(
            type(row.get(k)) is int for k in ("end_tick", "start_tick")
        ):
            tick = row["end_tick"] - row["start_tick"]
        if (
            row.get("status") == "success"
            and type(tick) in (int, float)
            and math.isfinite(tick)
        ):
            ticks.append(tick)
    body = value.get(
        "entrant", value.get("controller", value.get("backend", "unknown"))
    )
    if isinstance(body, dict):
        body = body.get("name", "unknown")
    return {
        "id": path.relative_to(ROOT).as_posix() + "::" + str(value.get("entrant", "")),
        "path": path.relative_to(ROOT).as_posix(),
        "date": path.parent.name,
        "suite": value.get("suite", path.parent.parent.name),
        "body": body,
        "stage": value.get("course_id", "natural" if "routes" in value else "unknown"),
        "status": value.get("status", "not declared"),
        "scored": value.get("scored", False),
        "attempted": len(rows),
        "statuses": dict(statuses),
        "median_ticks": median(ticks) if ticks else None,
        "comparison": compare_data(value, rows),
        "configuration": {
            k: v
            for k, v in value.items()
            if k not in {"attempts", "episodes", "outcomes", "checks", "resets"}
        },
    }
