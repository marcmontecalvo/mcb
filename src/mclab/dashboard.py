"""Dependency-free desktop run launcher: python -m mclab.dashboard."""

import _thread
import argparse
import json
import mimetypes
import os
import re
import secrets
import shutil
import sqlite3
import subprocess
import sys
import threading
import time
import traceback
import webbrowser
from contextlib import ExitStack
from datetime import datetime
from http.client import HTTPConnection, HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit
from uuid import uuid4

from mclab import build_stats, event_log
from mclab import dashboard_runs as runs
from mclab.paths import ROOT, read_json, write_json
from mclab.recorder import exclusive_run

SESSIONS = ROOT / "results/sessions"
UI_DIST = ROOT / "ui/dist"
WORKER_LOCK = ROOT / "runtime/dashboard-worker.lock"
ACTIVE = {"queued", "running"}
QUALIFICATION_JOBS = {
    "body-qualify": [sys.executable, "-u", "-m", "mclab.cli", "body", "qualify"],
    "body-protocol-check": [
        sys.executable,
        "-u",
        "-m",
        "mclab.cli",
        "body",
        "protocol-check",
    ],
}
# Both checks write their summaries under results/qualification (qualify.py,
# protocolproof.py); resolved against ROOT per run so tests can relocate it.
QUALIFICATION_SUMMARIES = {
    "body-qualify": "results/qualification",
    "body-protocol-check": "results/qualification",
}


def baseline_progress():
    """Observe the separately launched migration batch without controlling it."""
    from mclab.server import pid_alive

    manifest = ROOT / "runtime/java-migration-candidate-manifest.json"
    if not manifest.exists():
        return None
    value = read_json(manifest)
    log = ROOT / "runtime/java-migration-post.log"
    output = tail(log, 1_000_000)
    stages = [
        ("scripts/check-natural-ops.py", "Action smoke"),
        ("runtime/clean-baseline-chest.py", "Fixture cleanup"),
        ("runtime/requal-awareness.py", "Qualification (seven checks)"),
        ("scripts/run-gather.py", "Empty-inventory gathering"),
        ("scripts/run-build.py", "Supplied-material house"),
        ("--condition calm", "Calm routes (10 attempts)"),
        ("--condition mobs", "Safe night routes (5 attempts)"),
    ]
    jobs = [{"label": label, "status": "queued"} for _, label in stages]
    current = None
    for line in output.splitlines():
        match = re.match(r"^(START|END) (\S+): (.*)$", line)
        if not match:
            continue
        event, stamp, detail = match.groups()
        if event == "START":
            current = next(
                (i for i, (command, _) in enumerate(stages) if command in detail),
                None,
            )
            if current is not None:
                jobs[current].update(status="running", started_at=stamp)
        elif current is not None and re.fullmatch(r"exit=-?\d+", detail):
            code = int(detail.removeprefix("exit="))
            jobs[current].update(
                status="finished" if code == 0 else "failed",
                exit_code=code,
                finished_at=stamp,
            )
            current = None
    pid = value.get("runner_pid")
    alive = type(pid) is int and pid > 0 and pid_alive(pid)
    finished = sum("exit_code" in job for job in jobs)
    status = "running" if alive else "interrupted"
    if finished == len(jobs):
        status = (
            "completed with failures"
            if any(job.get("exit_code", 0) != 0 for job in jobs)
            else "completed"
        )
    finished_at = None
    if status.startswith("completed"):
        finished_times = [
            datetime.fromisoformat(job["finished_at"]).timestamp()
            for job in jobs
            if job.get("finished_at")
        ]
        finished_at = max(finished_times, default=None)
    elif status == "interrupted":
        updated = log.stat().st_mtime if log.exists() else None
        finished_at = updated
    if not alive:
        for job in jobs:
            if job["status"] == "running":
                job["status"] = "interrupted"
    started = next((job["started_at"] for job in jobs if "started_at" in job), None)
    return {
        "title": "Java migration baselines",
        "status": status,
        "jobs": jobs,
        "finished": finished,
        "total": len(jobs),
        "started_at": datetime.fromisoformat(started).timestamp() if started else None,
        "finished_at": finished_at,
        "updated_at": log.stat().st_mtime if log.exists() else None,
        "log": output[-12_000:],
        "errors": tail(ROOT / "runtime/java-migration-post-error.log", 6000),
    }


def reopen_dashboard(port, no_browser):
    """A second launcher opens the running UI, including a nondefault port."""
    state_path = ROOT / "runtime/dashboard-ui.json"
    for _ in range(15):
        try:
            state = read_json(state_path) if state_path.exists() else {}
            active_port = state.get("port", port)
            if type(active_port) is not int or not 1 <= active_port <= 65535:
                raise ValueError("Invalid dashboard port")
            connection = HTTPConnection("127.0.0.1", active_port, timeout=0.5)
            try:
                connection.request("GET", "/")
                response = connection.getresponse()
                html = response.read(4096)
                if response.status == 200 and b"<title>MCB Lab</title>" in html:
                    url = f"http://127.0.0.1:{active_port}/"
                    print(f"MCB Lab already running: {url}", flush=True)
                    if not no_browser:
                        webbrowser.open(url)
                    return True
            finally:
                connection.close()
        except (OSError, ValueError, HTTPException):
            pass  # The first launcher may still be binding its HTTP socket.
        time.sleep(0.1)
    return False


SAVE_RETRIES = 40  # x 25 ms: a reader holding the file open blocks a replace on Windows


def save(path, value):
    temporary = path.with_suffix(".tmp")
    write_json(temporary, value)
    for attempt in range(SAVE_RETRIES):
        try:
            temporary.replace(path)
            return
        except PermissionError:
            # session 20261117T035133-00db9af7 died here, WinError 5, while the
            # sessions API was reading session.json
            if attempt == SAVE_RETRIES - 1:
                raise
            time.sleep(0.025)


def tail(path, size=100_000):
    try:
        with path.open("rb") as stream:
            stream.seek(0, 2)
            length = stream.tell()
            stream.seek(max(0, length - size))
            data = stream.read()
        return data.decode("utf-8", errors="replace")
    except FileNotFoundError:
        return ""


def latest_summary(directory, started_at):
    candidates = [
        path
        for path in directory.glob("*/summary.json")
        if path.stat().st_mtime >= started_at - 1
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda path: path.stat().st_mtime_ns)


def live_events(directory):
    """Read a bounded tail; no extra policy requests or heartbeat interference."""
    paths = [
        p
        for pattern in ("events.sqlite3", "events.jsonl")
        for p in (*directory.glob(pattern), *directory.glob("*/" + pattern))
    ]
    if not paths:
        return {}
    path = max(paths, key=lambda p: p.stat().st_mtime_ns)
    latest = {}
    try:
        newest = event_log.tail(path, 1, types=["observation"])
    except (OSError, ValueError, sqlite3.Error):
        return {}  # an in-progress append or a store not yet readable
    for event in newest:
        payload = event["payload"]
        course = (
            payload.get("episode")
            or payload.get("course_episode")
            or payload.get("natural")
            or {}
        )
        # Older and split bridge observations use 'course' for evaluator state.
        course = course or payload.get("course", {})
        now_ns = time.monotonic_ns()
        seen = event_log.seen_ns(event)
        latest = {
            "phase": payload.get("state", "working"),
            "episode": event.get("episode_id"),
            "sample_age_s": max(
                0,
                (now_ns - (seen if seen is not None else now_ns)) / 1e9,
            ),
        }
        if isinstance(course, dict) and course.get("status") == "running":
            tick, deadline = event_log.seen_tick(event), course.get("deadline_tick")
            if type(tick) is int and type(deadline) is int:
                latest["remaining_ticks"] = max(0, deadline - tick)
                latest["game_seconds_left"] = latest["remaining_ticks"] / 20
    return latest


def run_directories(job):
    return sorted(
        p for p in (ROOT / "results" / runs.folder(job)).glob("*") if p.is_dir()
    )


def new_directories(job):
    before = set(job.get("before", []))
    return [
        p for p in run_directories(job) if p.relative_to(ROOT).as_posix() not in before
    ]


def new_artifacts(job):
    return [
        p / "summary.json"
        for p in new_directories(job)
        if (p / "summary.json").is_file()
    ]


KILL_GRACE_S = 180  # natural_world cleanup stops the server: up to ~120 s


def watch_kill(path, done):
    """Kill-now: raise KeyboardInterrupt in the runner so its finally blocks
    restore the lab world; hard-exit only if cleanup itself hangs."""
    flag = path.with_name("kill-now")
    while not flag.exists():
        if done.wait(0.5):
            return
    print("Kill requested; interrupting the runner and restoring the lab", flush=True)
    _thread.interrupt_main()
    if not done.wait(KILL_GRACE_S):
        print(f"Cleanup exceeded {KILL_GRACE_S}s; forcing exit", flush=True)
        os._exit(3)


def job_outputs(job):
    """Result directories a job wrote (recorded at job end; older sessions fall
    back to their artifacts, killed workers to directory creation time)."""
    if "outputs" in job:
        return job["outputs"]
    found = {Path(a).parent.as_posix() for a in job.get("artifacts", [])}
    if "before" in job and job.get("started_at"):
        end = job.get("finished_at") or time.time()
        found.update(
            p.relative_to(ROOT).as_posix()
            for p in new_directories(job)
            if job["started_at"] - 1 <= p.stat().st_ctime <= end + 1
        )
    return sorted(found)


def needs_lab_server(job):
    """Every world run needs the lab server; setup jobs manage it themselves and
    a battery restarts it unless told to use it as it is."""
    if job.get("kind") == "setup" or play_server(job):
        return False
    if job.get("kind") == "battery":
        return bool(((job.get("run_config") or {}).get("run") or {}).get("no_restart"))
    return True


def play_server(job) -> str | None:
    """The game server an arena or combat run drives (mclab.play_runs), else None."""
    from mclab.play_runs import server_for

    return server_for(job.get("kind"))


def play_servers(jobs) -> list[str]:
    """The game servers a session's jobs drive, in the order first needed."""
    return list(dict.fromkeys(filter(None, map(play_server, jobs))))


def start_line(job) -> str:
    """The log line a job starts with: its label, else entrant / course or kind."""
    if job.get("label"):
        return f"Starting {job['label']}"
    return f"Starting {job['entrant']} / {job.get('course') or job['kind']}"


def worker(path):
    session = read_json(path)
    done = threading.Event()
    threading.Thread(target=watch_kill, args=(path, done), daemon=True).start()
    try:
        with exclusive_run(WORKER_LOCK):
            session.update(status="running", started_at=time.time())
            save(path, session)
            for job in session["jobs"]:
                if path.with_name("stop-after-batch").exists():
                    session["status"] = "stopped"
                    break
                job.update(
                    status="running",
                    started_at=time.time(),
                    before=[
                        p.relative_to(ROOT).as_posix() for p in run_directories(job)
                    ],
                )
                save(path, session)
                print(start_line(job), flush=True)
                try:
                    result = runs.execute(job)
                    if job["kind"] == "setup":
                        print(json.dumps(result), flush=True)
                    found = []
                    for artifact in new_artifacts(job):
                        if job["kind"] == "companion":
                            found.append(artifact.relative_to(ROOT).as_posix())
                            continue
                        value = read_json(artifact)
                        if (
                            result.get("run_id")
                            and value.get("run_id") == result["run_id"]
                        ) or value == result:
                            found.append(artifact.relative_to(ROOT).as_posix())
                    job.update(
                        artifacts=found, result_status=result.get("status", "returned")
                    )
                    # Task failures are results; runner/cleanup errors stop the queue.
                    broken = result.get("status") in {
                        "invalid",
                        "interrupted",
                        "running",
                    } or any(
                        result.get(k)
                        for k in (
                            "error",
                            "cleanup_error",
                            "stop_error",
                            "recording_error",
                        )
                    )
                    if broken:
                        raise RuntimeError(
                            result.get("error")
                            or result.get("cleanup_error")
                            or f"Runner returned {result.get('status')}"
                        )
                    job["status"] = "completed"
                except KeyboardInterrupt:
                    job.update(status="killed", error="Killed from the dashboard")
                    session["status"] = "killed"
                except Exception as error:
                    job.update(status="error", error=str(error))
                    traceback.print_exc()
                    session["status"] = "error"
                finally:
                    job["finished_at"] = time.time()
                    job["outputs"] = [
                        p.relative_to(ROOT).as_posix() for p in new_directories(job)
                    ]
                    save(path, session)
                if session["status"] in {"error", "killed"}:
                    break
            else:
                session["status"] = "completed"
    except KeyboardInterrupt:
        session["status"] = "killed"
    except Exception as error:
        session.update(status="error", error=str(error))
        traceback.print_exc()
    finally:
        for job in session["jobs"]:
            if job["status"] == "queued":
                job["status"] = "not run"
        session["finished_at"] = time.time()
        save(path, session)
        done.set()


def qualification_worker(path):
    """Run supported body checks serially and persist visible per-command status."""
    session = read_json(path)
    done = threading.Event()
    current_process = None
    threading.Thread(target=watch_kill, args=(path, done), daemon=True).start()
    try:
        with exclusive_run(WORKER_LOCK):
            session.update(status="running", started_at=time.time())
            save(path, session)
            for job in session["jobs"]:
                if path.with_name("stop-after-batch").exists():
                    session["status"] = "stopped"
                    break
                job.update(status="running", started_at=time.time())
                save(path, session)
                print("Starting qualification: " + job["label"], flush=True)
                try:
                    current_process = subprocess.Popen(
                        QUALIFICATION_JOBS[job["id"]],
                        cwd=ROOT,
                        stdin=subprocess.DEVNULL,
                        stdout=subprocess.PIPE,
                        stderr=subprocess.STDOUT,
                        creationflags=(
                            subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0
                        ),
                    )
                    job["pid"] = current_process.pid
                    save(path, session)
                    output_path = path.with_name("console.log")
                    with output_path.open("a", encoding="utf-8") as output:
                        for line in iter(current_process.stdout.readline, b""):
                            output.write(line.decode("utf-8", errors="replace"))
                            output.flush()
                    job["exit_code"] = current_process.wait()
                    current_process = None
                    summary_path = latest_summary(
                        ROOT / QUALIFICATION_SUMMARIES[job["id"]], job["started_at"]
                    )
                    if summary_path is not None:
                        summary = read_json(summary_path)
                        job["result_status"] = summary.get("status", "unknown")
                        job["evidence"] = summary_path.relative_to(ROOT).as_posix()
                    else:
                        job["result_status"] = "missing_summary"
                    passed = job.get("result_status") in {
                        "passed",
                        "passed_development_subset",
                    }
                    job["status"] = (
                        "passed"
                        if passed and job["exit_code"] == 0
                        else "failed"
                        if job["exit_code"] != 0
                        or job.get("result_status")
                        in {"failed", "invalid", "missing_summary"}
                        else "completed"
                    )
                    if job["status"] == "failed":
                        session["status"] = "failed"
                except KeyboardInterrupt:
                    if current_process is not None and current_process.poll() is None:
                        current_process.terminate()
                        try:
                            current_process.wait(timeout=10)
                        except subprocess.TimeoutExpired:
                            current_process.kill()
                            current_process.wait()
                    current_process = None
                    job.update(status="killed", error="Killed from the dashboard")
                    session["status"] = "killed"
                except Exception as error:
                    if current_process is not None and current_process.poll() is None:
                        current_process.terminate()
                        current_process.wait(timeout=10)
                    current_process = None
                    job.update(status="error", error=str(error))
                    session.update(status="error", error=str(error))
                finally:
                    job["finished_at"] = time.time()
                    save(path, session)
                if session["status"] in {"failed", "error", "killed"}:
                    break
            else:
                session["status"] = "completed"
    except KeyboardInterrupt:
        session["status"] = "killed"
    except Exception as error:
        session.update(status="error", error=str(error))
        traceback.print_exc()
    finally:
        for job in session["jobs"]:
            if job["status"] == "queued":
                job["status"] = "not run"
        session["finished_at"] = time.time()
        save(path, session)
        done.set()


def worker_busy():
    try:
        with exclusive_run(WORKER_LOCK):
            return False
    except RuntimeError:
        return True


def session_path(session_id):
    if not isinstance(session_id, str) or not re.fullmatch(
        r"[0-9T]{15}-[0-9a-f]{8}", session_id
    ):
        raise ValueError("Unknown session")
    path = SESSIONS / session_id / "session.json"
    if not path.is_file():
        raise ValueError("Unknown session")
    return path


def request_kill():
    """Kill the active session's current run now (the runner still restores the lab)."""
    for path in SESSIONS.glob("*/session.json"):
        if read_json(path)["status"] in ACTIVE:
            path.with_name("stop-after-batch").touch()
            path.with_name("kill-now").touch()
            return {"status": f"Kill requested for {path.parent.name}"}
    return {"status": "No active session"}


def cited_in_docs():
    texts = [
        p.read_text(encoding="utf-8", errors="replace")
        for p in (ROOT / "docs").rglob("*")
        if p.suffix in {".md", ".json"} and p.is_file()
    ]
    return lambda name: any(name in text for text in texts)


def delete_session(session_id):
    """Remove a finished session and the result directories its jobs wrote.

    Run directories cited in docs/ are evidence and are kept.
    """
    path = session_path(session_id)
    session = read_json(path)
    if session["status"] in ACTIVE:
        raise ValueError("Kill or finish the session before deleting it")
    results = (ROOT / "results").resolve()
    cited = cited_in_docs()
    deleted, kept = [], []
    for job in session["jobs"]:
        for relative in job_outputs(job):
            run = (ROOT / relative).resolve()
            # Only results/<suite>/<run> directories, never anything wider.
            if run.parent.parent != results or not run.is_dir():
                continue
            if cited(run.name):
                kept.append(relative)
                continue
            shutil.rmtree(run)
            deleted.append(relative)
    shutil.rmtree(path.parent)
    return {"deleted": deleted, "kept_cited_in_docs": kept}


class Dashboard:
    def __init__(self):
        self.lock = threading.Lock()
        self.process = None
        self.process_path = None
        self.cache = {}
        self.scanner = build_stats.Scanner()

    def sessions(self, *, include_qualification=True):
        with self.lock:
            values = []
            for path in sorted(SESSIONS.glob("*/session.json"), reverse=True):
                try:
                    value = read_json(path)
                    value["status"]
                except (OSError, ValueError, KeyError, TypeError):
                    # One truncated record must not hide every other session.
                    values.append({"id": path.parent.name, "status": "unreadable"})
                    continue
                if not include_qualification and value.get("kind") == "qualification":
                    continue
                if value["status"] in ACTIVE:
                    own_alive = (
                        self.process_path == path
                        and self.process is not None
                        and self.process.poll() is None
                    )
                    if not own_alive and not worker_busy():
                        value.update(
                            status="interrupted",
                            finished_at=time.time(),
                            error=(
                                "Worker exited before completion; "
                                "inspect the log and lab state"
                            ),
                        )
                        for job in value["jobs"]:
                            if job["status"] in ACTIVE:
                                job["status"] = (
                                    "interrupted"
                                    if job["status"] == "running"
                                    else "not run"
                                )
                        save(path, value)
                    for job in value["jobs"]:
                        if job["status"] == "running":
                            if value.get("kind") == "qualification":
                                continue
                            paths = new_directories(job)
                            if paths and job["kind"] == "companion":
                                job["live"] = runs.companion_live(paths[-1])
                            elif paths:
                                latest = paths[-1] / "summary.json"
                                try:
                                    summary = read_json(latest)
                                    job["progress"] = len(runs.outcomes(summary))
                                    job["live_artifact"] = latest.relative_to(
                                        ROOT
                                    ).as_posix()
                                except (OSError, ValueError):
                                    # Existing runners write summaries non-atomically.
                                    pass
                                job["live"] = live_events(latest.parent)
                value["log"] = tail(path.with_name("console.log"), 12_000)
                value["stop_requested"] = path.with_name("stop-after-batch").exists()
                value["kill_requested"] = path.with_name("kill-now").exists()
                values.append(value)
            return values

    def start(self, request):
        kind = request.get("kind")
        suite_entries = None
        if kind == "qualification":
            requested = request.get("checks")
            if not isinstance(requested, list) or not requested:
                raise ValueError("Select one or more Gate Evaluations")
            if len(set(requested)) != len(requested) or any(
                check not in QUALIFICATION_JOBS for check in requested
            ):
                raise ValueError("Unknown or duplicate Gate Evaluation")
            labels = {
                "body-qualify": "Body mechanics qualification (39 checks)",
                "body-protocol-check": "Body protocol qualification (24 checks)",
            }
            jobs = [
                {"id": check, "label": labels[check], "status": "queued"}
                for check in requested
            ]
            worker_target = "qualification"
        elif kind in {"courses", "companion", "setup", "session"}:
            if kind == "session":
                request = {**request, "kind": "setup"}
            jobs = runs.plan(request)
            worker_target = "session"
            suite_entries = None
        elif kind == "suite":
            from mclab import dashboard_suites
            from mclab.dashboard_events import redact

            entries = request.get("entries")
            jobs = dashboard_suites.resolve_entries(entries)
            worker_target = "session"
            allowed = {"test_id", "preset", "overrides", "seeds", "repetitions"}
            suite_entries = [
                {key: value for key, value in redact(entry).items() if key in allowed}
                for entry in entries
            ]
        else:
            raise ValueError("Unknown dashboard run type")
        if worker_target == "session" and any(map(needs_lab_server, jobs)):
            from mclab import server

            if server.status()["state"] != "running":
                # Boot the lab as the session's first job instead of refusing;
                # a failed start stops the queue before any run touches the world.
                jobs = [
                    {**job, "id": "lab-start", "label": "Start lab server"}
                    for job in runs.plan({"kind": "setup", "operation": "server-start"})
                ] + jobs
        if worker_target == "session":
            # Cheap when the server's bot is already ready; boots it otherwise.
            jobs = [
                {**job, "id": f"{name}-start", "label": f"Start {name} server"}
                for name in play_servers(jobs)
                for job in runs.plan({"kind": "setup", "operation": f"{name}-start"})
            ] + jobs
        # sessions() also reconciles workers that died unexpectedly.
        if any(s["status"] in ACTIVE for s in self.sessions()):
            raise ValueError("A session is already active")
        with self.lock:
            if (
                self.process is not None and self.process.poll() is None
            ) or worker_busy():
                raise ValueError("A session is already active")
            session_id = (
                time.strftime("%Y%m%dT%H%M%S", time.gmtime()) + "-" + uuid4().hex[:8]
            )
            path = SESSIONS / session_id / "session.json"
            value = {
                "id": session_id,
                "kind": worker_target,
                "read_only": worker_target == "qualification",
                "status": "queued",
                "created_at": time.time(),
                "jobs": [{**j, "status": "queued"} for j in jobs],
            }
            if suite_entries is not None:
                value["suite_entries"] = suite_entries
            save(path, value)
            try:
                with path.with_name("console.log").open("ab") as output:
                    self.process = subprocess.Popen(
                        [
                            sys.executable,
                            "-u",
                            "-m",
                            "mclab.dashboard",
                            "--qualification-worker"
                            if worker_target == "qualification"
                            else "--worker",
                            str(path),
                        ],
                        cwd=ROOT,
                        stdin=subprocess.DEVNULL,
                        stdout=output,
                        stderr=output,
                        creationflags=subprocess.CREATE_NO_WINDOW
                        if os.name == "nt"
                        else 0,
                    )
                self.process_path = path
            except OSError as error:
                value.update(status="error", error=str(error), finished_at=time.time())
                save(path, value)
                raise
            return {"id": session_id}

    def builds(self):
        """House-building runs, newest first, with the stats known so far; logs
        not scanned yet are queued and the row says so."""
        rows = []
        for row in build_stats.runs(ROOT / "results/companion"):
            folder = row.pop("folder")
            stats = build_stats.stats(folder)
            if folder.name in self.scanner.errors:
                stats["state"] = "unreadable"
                stats["error"] = self.scanner.errors[folder.name]
            elif stats["state"] == "pending":
                self.scanner.want(folder)
            rows.append({**row, "stats": stats})
        return rows

    def history(self):
        values = []
        with self.lock:
            for path in runs.summary_paths():
                try:
                    stamp = path.stat().st_mtime_ns
                    cached = self.cache.get(path)
                    if cached is None or cached[0] != stamp:
                        cached = (stamp, runs.result_rows(path, read_json(path)))
                        self.cache[path] = cached
                    values.extend(cached[1])
                except (OSError, ValueError, TypeError, KeyError) as error:
                    values.append(
                        {
                            "path": path.relative_to(ROOT).as_posix(),
                            "date": path.parent.name,
                            "status": "unreadable",
                            "error": str(error),
                            "body": "unknown",
                            "stage": "unknown",
                            "suite": path.parent.parent.name,
                            "statuses": {},
                        }
                    )
        return sorted(values, key=lambda row: row["date"], reverse=True)


def handler(dashboard):
    token = secrets.token_urlsafe(32)
    from mclab.dashboard_events import EventBroker, TooManyListeners, peer_connected

    events = EventBroker(dashboard)

    class Handler(BaseHTTPRequestHandler):
        def handle(self):
            try:
                super().handle()
            except ConnectionError:
                # Browsers can cancel a request while closing or refreshing a tab.
                pass

        def log_message(self, *_args):
            pass

        def reply(self, status, value, content_type="application/json"):
            body = (
                value
                if isinstance(value, bytes)
                else json.dumps(value, allow_nan=False).encode()
            )
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'self' 'unsafe-inline'; "
                "style-src 'self' 'unsafe-inline'; frame-ancestors 'none'",
            )
            self.end_headers()
            self.wfile.write(body)

        def trusted_host(self):
            return self.headers.get("Host") == f"127.0.0.1:{self.server.server_port}"

        def legacy_page(self):
            html = (
                Path(__file__).with_name("dashboard.html").read_text(encoding="utf-8")
            )
            return self.reply(
                200,
                html.replace("__TOKEN__", token).encode(),
                "text/html; charset=utf-8",
            )

        def static_asset(self, relative):
            try:
                dist = UI_DIST.resolve()
                root = (dist / "assets").resolve(strict=True)
                root.relative_to(dist)
                asset = (root / relative).resolve(strict=True)
                asset.relative_to(root)
                if not asset.is_file():
                    raise FileNotFoundError(relative)
                content_type = mimetypes.guess_type(asset.name)[0]
                if content_type is None:
                    content_type = "application/octet-stream"
                body = asset.read_bytes()
            except (OSError, ValueError, RuntimeError):
                return self.reply(404, {"error": "Asset not found"})
            return self.reply(
                200,
                body,
                f"{content_type}; charset=utf-8"
                if content_type.startswith(("text/", "application/javascript"))
                else content_type,
            )

        def event_stream(self):
            supplied = parse_qs(urlsplit(self.path).query).get("token", [""])[0]
            if not secrets.compare_digest(supplied, token):
                return self.reply(403, {"error": "Reload the local dashboard"})
            try:
                connection = self.connection
                subscription = events.subscribe(
                    alive=lambda: peer_connected(connection)
                )
            except TooManyListeners as error:
                return self.reply(503, {"error": str(error)})
            try:
                # Headers inside the try: a disconnect here must still free the slot.
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                self.send_header("Cache-Control", "no-store")
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("Connection", "keep-alive")
                self.send_header("X-Accel-Buffering", "no")
                self.end_headers()
                for frame in subscription.stream():
                    self.wfile.write(frame.encode("utf-8"))
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, OSError):
                # A disconnected browser is the normal end of an SSE request.
                pass
            finally:
                subscription.close()

        def do_GET(self):
            if not self.trusted_host():
                return self.reply(403, {"error": "Use the printed loopback URL"})
            parsed = urlsplit(self.path)
            try:
                if parsed.path == "/":
                    index = UI_DIST / "index.html"
                    if not index.is_file():
                        return self.reply(
                            503,
                            b"The React dashboard is not built. Run `cd ui && "
                            b"npm run build`, then restart the dashboard. "
                            b"The legacy interface remains available at /legacy.\n",
                            "text/plain; charset=utf-8",
                        )
                    html = index.read_text(encoding="utf-8")
                    return self.reply(
                        200,
                        html.replace("__TOKEN__", token).encode(),
                        "text/html; charset=utf-8",
                    )
                if parsed.path == "/legacy":
                    return self.legacy_page()
                if parsed.path.startswith("/assets/"):
                    relative = unquote(parsed.path.removeprefix("/assets/"))
                    return self.static_asset(relative)
                if parsed.path == "/api/events":
                    return self.event_stream()
                if parsed.path == "/api/schema":
                    from mclab.run_config import config_schema

                    return self.reply(200, config_schema())
                if parsed.path == "/api/catalog":
                    catalog = runs.catalog()
                    catalog["companion"]["default_start"] = runs.COMPANION_DEFAULT_START
                    catalog["companion"]["default_gather_seed"] = 42424242
                    catalog["companion"]["seeds"] = runs.natural_seeds()
                    return self.reply(200, catalog)
                if parsed.path == "/api/status":
                    from mclab import play_runs, server

                    return self.reply(
                        200,
                        {
                            "state": server.status()["state"],
                            **play_runs.server_states(),
                        },
                    )
                if parsed.path == "/api/where":
                    from mclab import play_runs

                    return self.reply(200, play_runs.where())
                if parsed.path == "/api/roster":
                    from mclab import play_runs

                    return self.reply(200, play_runs.roster_state())
                if parsed.path == "/api/roster/online":
                    from mclab import play_runs

                    return self.reply(200, play_runs.online_players())
                if parsed.path == "/api/lobby":
                    from mclab import arena_lobby

                    return self.reply(200, arena_lobby.default_lobby().snapshot())
                if parsed.path == "/api/kits":
                    from mclab import arena_kits

                    return self.reply(
                        200,
                        {
                            "kits": arena_kits.default_library().list_kits(),
                            "catalog": arena_kits.catalog_metadata(),
                        },
                    )
                if parsed.path == "/api/kits/catalog":
                    from mclab import arena_kits

                    return self.reply(200, arena_kits.catalog_metadata())
                if parsed.path.startswith("/api/kits/"):
                    from mclab import arena_kits

                    kit_id = unquote(parsed.path.removeprefix("/api/kits/"))
                    try:
                        return self.reply(
                            200, arena_kits.default_library().get_kit(kit_id)
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                if parsed.path == "/api/scenarios":
                    from mclab import arena_scenarios

                    try:
                        return self.reply(200, arena_scenarios.list_scenarios())
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if parsed.path.startswith("/api/scenarios/"):
                    from mclab import arena_scenarios

                    scenario_id = unquote(parsed.path.removeprefix("/api/scenarios/"))
                    try:
                        return self.reply(
                            200, arena_scenarios.get_scenario(scenario_id)
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if parsed.path == "/api/sessions":
                    return self.reply(200, dashboard.sessions())
                if parsed.path == "/api/baseline-progress":
                    return self.reply(200, baseline_progress())
                if parsed.path == "/api/builds":
                    return self.reply(200, dashboard.builds())
                if parsed.path == "/api/results":
                    return self.reply(200, dashboard.history())
                if parsed.path == "/api/suites":
                    from mclab import dashboard_suites

                    return self.reply(200, dashboard_suites.list_suites())
                if parsed.path == "/api/detail":
                    relative = parse_qs(parsed.query).get("path", [""])[0]
                    path = runs.project_file(relative)
                    if (
                        path not in runs.summary_paths()
                        and path not in runs.arena_summary_paths()
                    ):
                        raise ValueError("Select a run summary")
                    return self.reply(200, read_json(path))
                return self.reply(404, {"error": "Not found"})
            except (OSError, ValueError, TypeError, KeyError) as error:
                return self.reply(400, {"error": str(error)})

        def _check_mutation_auth(self):
            origin = f"http://127.0.0.1:{self.server.server_port}"
            if (
                not self.trusted_host()
                or self.headers.get("Origin") != origin
                or not secrets.compare_digest(
                    self.headers.get("X-UI-Token", ""), token
                )
            ):
                self.reply(403, {"error": "Reload the local dashboard"})
                return False
            return True

        def _read_json_body(self, *, allow_empty=False):
            length = int(self.headers.get("Content-Length", "0"))
            if length == 0 and allow_empty:
                return {}
            if not 0 < length <= 65_536:
                raise ValueError("Invalid request size")
            request = json.loads(self.rfile.read(length))
            if not isinstance(request, dict):
                raise ValueError("JSON request must be an object")
            return request

        def _reply_kit_error(self, error):
            code = getattr(error, "code", "kit_error")
            if hasattr(error, "errors"):
                return self.reply(
                    400,
                    {
                        "error": str(error),
                        "code": code,
                        "errors": list(error.errors),
                    },
                )
            status = (
                403
                if code == "readonly_builtin"
                else 404
                if code == "not_found"
                else 409
                if code == "duplicate_id"
                else 400
            )
            return self.reply(status, {"error": str(error), "code": code})

        def do_POST(self):
            if not self._check_mutation_auth():
                return
            parsed = urlsplit(self.path)
            path = parsed.path
            try:
                allow_empty = path.endswith("/duplicate") or path.endswith("/swap")
                request = self._read_json_body(allow_empty=allow_empty)
                if path == "/api/kits":
                    from mclab import arena_kits

                    try:
                        return self.reply(
                            200, arena_kits.default_library().create_kit(request)
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                if path == "/api/kits/validate":
                    from mclab import arena_kits

                    try:
                        norm = arena_kits.validate_kit(request)
                        return self.reply(
                            200,
                            {
                                "valid": True,
                                "kit": norm,
                                "power": arena_kits.score_kit(norm),
                                "compiled": arena_kits.compile_kit(norm),
                            },
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                if path.startswith("/api/kits/") and path.endswith("/duplicate"):
                    from mclab import arena_kits

                    kit_id = unquote(
                        path.removeprefix("/api/kits/").removesuffix("/duplicate")
                    )
                    try:
                        return self.reply(
                            200,
                            arena_kits.default_library().duplicate_kit(
                                kit_id,
                                request.get("name"),
                                new_id=request.get("id"),
                                description=request.get("description"),
                            ),
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                if path == "/api/scenarios":
                    from mclab import arena_scenarios

                    try:
                        return self.reply(200, arena_scenarios.save_scenario(request))
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if path == "/api/scenarios/expand":
                    from mclab import arena_scenarios

                    try:
                        return self.reply(
                            200,
                            arena_scenarios.expand_comparison_jobs(
                                request["baseline_id"],
                                request["variant_id"],
                                repetitions=request.get("repetitions", 1),
                                include_side_swap=request.get(
                                    "include_side_swap", True
                                ),
                                arena_teams=request.get("arena_teams"),
                            ),
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if path == "/api/scenarios/compare":
                    from mclab import arena_scenarios

                    try:
                        return self.reply(
                            200,
                            arena_scenarios.compare_scenarios(
                                request["baseline_id"],
                                request["variant_id"],
                                results_dir=ROOT / "results/companion/arena",
                                baseline_version=request.get("baseline_version"),
                                variant_version=request.get("variant_version"),
                                baseline_paths=request.get("baseline_paths"),
                                variant_paths=request.get("variant_paths"),
                                root=ROOT,
                            ),
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if path.startswith("/api/scenarios/") and path.endswith("/duplicate"):
                    from mclab import arena_scenarios

                    scenario_id = unquote(
                        path.removeprefix("/api/scenarios/").removesuffix("/duplicate")
                    )
                    try:
                        return self.reply(
                            200,
                            arena_scenarios.duplicate_scenario(
                                scenario_id,
                                name=request["name"],
                                factor_note=request.get("factor_note", ""),
                                edits=request.get("edits"),
                                new_id=request.get("id"),
                            ),
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if path.startswith("/api/scenarios/") and path.endswith("/swap"):
                    from mclab import arena_scenarios

                    scenario_id = unquote(
                        path.removeprefix("/api/scenarios/").removesuffix("/swap")
                    )
                    try:
                        return self.reply(
                            200,
                            arena_scenarios.create_swapped_scenario(
                                scenario_id,
                                name=request.get("name"),
                                new_id=request.get("id"),
                                arena_teams=request.get("arena_teams"),
                            ),
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                if self.path == "/api/start":
                    return self.reply(200, dashboard.start(request))
                if self.path == "/api/suites":
                    from mclab import dashboard_suites

                    return self.reply(200, dashboard_suites.save_suite(request))
                if self.path == "/api/resolve":
                    from mclab import dashboard_suites

                    return self.reply(
                        200,
                        {
                            "jobs": dashboard_suites.resolve_entries(
                                request.get("entries")
                            )
                        },
                    )
                if self.path == "/api/roster":
                    from mclab import play_runs

                    return self.reply(200, play_runs.save_player(request))
                if self.path == "/api/roster/remove":
                    from mclab import play_runs

                    return self.reply(200, play_runs.forget_player(request))
                if self.path == "/api/bots/rename":
                    from mclab import play_runs

                    return self.reply(200, play_runs.rename_bot(request))
                if self.path == "/api/lobby/action":
                    from mclab import arena_lobby

                    actor = str(request.get("actor") or "operator")
                    operator = bool(request.get("operator", False))
                    try:
                        return self.reply(
                            200,
                            arena_lobby.default_lobby().handle_action(
                                actor, request, operator=operator
                            ),
                        )
                    except (
                        arena_lobby.StaleRevisionError,
                        arena_lobby.LobbyFrozenError,
                    ) as error:
                        return self.reply(
                            409,
                            {
                                "error": str(error),
                                "code": error.code,
                                "revision": error.revision,
                            },
                        )
                    except arena_lobby.PermissionError_ as error:
                        return self.reply(
                            403,
                            {
                                "error": str(error),
                                "code": error.code,
                                "revision": error.revision,
                            },
                        )
                    except arena_lobby.LobbyError as error:
                        return self.reply(
                            400,
                            {
                                "error": str(error),
                                "code": error.code,
                                "revision": error.revision,
                            },
                        )
                if self.path == "/api/shutdown":
                    self.reply(
                        200,
                        {"status": "Dashboard stopped; active batches keep running"},
                    )
                    threading.Thread(target=self.server.shutdown, daemon=True).start()
                    return
                if self.path == "/api/stop":
                    active = next(
                        (s for s in dashboard.sessions() if s["status"] in ACTIVE), None
                    )
                    if active:
                        (SESSIONS / active["id"] / "stop-after-batch").touch()
                    return self.reply(
                        200, {"status": "Stop requested after current batch"}
                    )
                if self.path == "/api/kill":
                    return self.reply(200, request_kill())
                if self.path == "/api/convert":
                    return self.reply(200, runs.convert_schematic(request.get("file")))
                if self.path == "/api/delete":
                    with dashboard.lock:
                        selected = session_path(request.get("id"))
                        if read_json(selected).get("kind") == "qualification":
                            raise ValueError(
                                "Qualification evidence is preserved; remove it "
                                "manually after review"
                            )
                        return self.reply(200, delete_session(request.get("id")))
                return self.reply(404, {"error": "Not found"})
            except (OSError, ValueError, TypeError, KeyError) as error:
                return self.reply(400, {"error": str(error)})

        def do_PUT(self):
            if not self._check_mutation_auth():
                return
            path = urlsplit(self.path).path
            try:
                request = self._read_json_body()
                if path.startswith("/api/kits/"):
                    from mclab import arena_kits

                    kit_id = unquote(path.removeprefix("/api/kits/"))
                    try:
                        return self.reply(
                            200,
                            arena_kits.default_library().update_kit(kit_id, request),
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                return self.reply(404, {"error": "Not found"})
            except (OSError, ValueError, TypeError, KeyError) as error:
                return self.reply(400, {"error": str(error)})

        def do_DELETE(self):
            if not self._check_mutation_auth():
                return
            path = urlsplit(self.path).path
            try:
                if path.startswith("/api/kits/"):
                    from mclab import arena_kits

                    kit_id = unquote(path.removeprefix("/api/kits/"))
                    try:
                        return self.reply(
                            200, arena_kits.default_library().delete_kit(kit_id)
                        )
                    except arena_kits.KitError as error:
                        return self._reply_kit_error(error)
                if path.startswith("/api/scenarios/"):
                    from mclab import arena_scenarios

                    scenario_id = unquote(path.removeprefix("/api/scenarios/"))
                    try:
                        deleted = arena_scenarios.delete_scenario(scenario_id)
                        if not deleted:
                            return self.reply(
                                404, {"error": f"Scenario {scenario_id!r} not found"}
                            )
                        return self.reply(
                            200, {"deleted": True, "id": scenario_id}
                        )
                    except arena_scenarios.ScenarioNotFoundError as error:
                        return self.reply(404, {"error": str(error)})
                    except arena_scenarios.ScenarioError as error:
                        return self.reply(400, {"error": str(error)})
                return self.reply(404, {"error": "Not found"})
            except (OSError, ValueError, TypeError, KeyError) as error:
                return self.reply(400, {"error": str(error)})

    Handler.events = events
    Handler.token = token
    return Handler


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8770)
    parser.add_argument("--no-browser", action="store_true")
    parser.add_argument("--worker", type=Path, help=argparse.SUPPRESS)
    parser.add_argument("--qualification-worker", type=Path, help=argparse.SUPPRESS)
    parser.add_argument(
        "--sessions", action="store_true", help="List sessions and exit"
    )
    parser.add_argument(
        "--kill", action="store_true", help="Kill the active run now and exit"
    )
    parser.add_argument(
        "--delete", metavar="SESSION_ID", help="Delete a session and its results"
    )
    args = parser.parse_args()
    if args.worker:
        worker(args.worker)
        return
    if args.qualification_worker:
        qualification_worker(args.qualification_worker)
        return
    if args.sessions:
        for path in sorted(SESSIONS.glob("*/session.json")):
            value = read_json(path)
            entries = []
            for job in value["jobs"]:
                name = (
                    job.get("entrant")
                    or job.get("label")
                    or job.get("id")
                    or job.get("kind")
                    or "unknown"
                )
                entries.append(f"{name}:{job['status']}")
            jobs = ", ".join(entries)
            print(f"{value['id']}  {value['status']:<11} {jobs}")
        return
    if args.kill:
        print(request_kill()["status"])
        return
    if args.delete:
        print(json.dumps(delete_session(args.delete), indent=2))
        return
    with ExitStack() as stack:
        try:
            stack.enter_context(exclusive_run(ROOT / "runtime/dashboard.lock"))
        except RuntimeError:
            if reopen_dashboard(args.port, args.no_browser):
                return
            parser.exit(
                1,
                "MCB Lab is already starting or is not responding. "
                "Inspect runtime/dashboard.log and runtime/dashboard-error.log.\n",
            )
        with ThreadingHTTPServer(
            ("127.0.0.1", args.port), handler(Dashboard())
        ) as http:
            save(ROOT / "runtime/dashboard-ui.json", {"port": http.server_port})
            url = f"http://127.0.0.1:{http.server_port}/"
            print(
                f"MCB Lab: {url} (Ctrl+C closes the UI; active batches keep running)",
                flush=True,
            )
            if not args.no_browser:
                webbrowser.open(url)
            try:
                http.serve_forever()
            except KeyboardInterrupt:
                pass
            finally:
                http.RequestHandlerClass.events.close()


if __name__ == "__main__":
    main()
