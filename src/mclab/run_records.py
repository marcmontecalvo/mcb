"""One small record per run, kept after the run's folder is gone.

A run folder (``results/companion/<run>/``) lives in the checkout it was made in, and
goes with it: a worktree is removed, a session is deleted. Its record stays, in one
place for the whole computer: ``results/run-records/<run>.json`` of the main checkout
(``MCLAB_RUN_RECORDS`` overrides). ``sync`` reads the run folders of every checkout
and writes what is new or changed; it runs before each ``mclab runs`` command, at the
end of a run (``live_common``), before a prune and before a session is deleted. It
reads the small files only, never an event log.

A record holds the run's digest (``mclab.run_digest``), every case with the numbers
in its detail, all settings, and:

- ``key``: what the attempts are listed under; ``task``: the key without the crew's
  size, so that three bots compare with one. ``None`` when the run does not say.
- ``task_source``: ``recorded``, or ``guessed`` from the cases of an old run.
- ``name`` and ``note``: given by a person, kept when the run is read again.

A value nobody recorded is ``None`` or absent, never 0.
"""

from __future__ import annotations

import ast
import json
import os
import re
import sys
from collections import Counter
from pathlib import Path

from mclab import run_digest
from mclab.companion_progress import read_json_file
from mclab.paths import INSTANCE, ROOT, shared_runtime
from mclab.run_provenance import _git as git
from mclab.server import pid_alive

SCHEMA = 1
FAMILY = "results/companion"
ENV = "MCLAB_RUN_RECORDS"
ORIGIN = "origin.json"  # written at the start by live_common: script, argv, commit
CREW = re.compile(r"\+bots=\d+")
DETAIL_CHARS = 300
NUMBERS = 16  # kept per case
PARSED_CHARS = 20_000
MOMENT = re.compile(r"(_at|_ns|sequence|tick)$")  # a point in time, not an amount
LIVE_BUILD = "live-build"


# ---- where -----------------------------------------------------------------


def main_checkout(root: Path = ROOT) -> Path:
    return shared_runtime(Path(root), env={}).parent


def home(root: Path = ROOT) -> Path:
    given = os.environ.get(ENV)
    return Path(given) if given else main_checkout(root) / "results" / "run-records"


def checkouts(root: Path = ROOT) -> list[Path]:
    """The main checkout and every linked worktree that still exists."""
    main = main_checkout(root)
    found = [main]
    for link in sorted((main / ".git" / "worktrees").glob("*/gitdir")):
        try:
            text = link.read_text(encoding="utf-8").strip()
        except OSError:
            continue
        tree = (link.parent / text).parent  # an absolute path replaces link.parent
        if tree.is_dir():
            found.append(tree)
    if Path(root).resolve() not in {p.resolve() for p in found}:
        found.append(Path(root))
    return found


def folders(root: Path = ROOT) -> list[Path]:
    return [run for tree in checkouts(root) for run in run_digest.runs(tree / FAMILY)]


# ---- which task ------------------------------------------------------------


def _after(argv: list[str], flag: str, n: int = 1) -> list[str] | None:
    if flag not in argv:
        return None
    at = argv.index(flag) + 1
    return argv[at : at + n] if len(argv) >= at + n else None


def _live_build(argv: list[str]) -> tuple[str, dict]:
    build = (_after(argv, "--build") or ["?"])[0].replace("\\", "/")
    start = _after(argv, "--origin", 3)
    bots = _after(argv, "--bots")
    survival = "--survival" in argv
    key = f"{LIVE_BUILD}:{Path(build).name.removesuffix('.build.json')}"
    key += "+survival" if survival else ""
    for part in ("go-on", "again"):  # the rest of a build, not a whole one
        key += f"+{part}" if f"--{part}" in argv else ""
    crew = int(bots[0]) if bots else 10  # live-build.py's own default
    config = {
        "build": build,
        "origin": [int(v) for v in start] if start else None,
        "survival": survival,
        "bots": crew,
        "stop_at": (_after(argv, "--stop-at") or [None])[0],
        "kill_at": (_after(argv, "--kill-at") or [None])[0],
    }
    return f"{key}+bots={crew}", config


def _guess(run: Path, cases: list[dict]) -> str | None:
    """The task of a run from before ``origin.json``, from what its cases say."""
    subjects = {c["case"].split(": ")[0] for c in cases if ": " in c["case"]}
    if subjects:
        return "+".join(sorted(subjects))
    ended = next((c for c in cases if c["case"] == "the build is done"), None)
    total = ended["numbers"].get("total") if ended else None
    if total is None:
        return None
    crew = len(list(run.glob("events-B[0-9]*_*-1.sqlite3")))
    return f"{LIVE_BUILD}:{total} blocks" + (f"+bots={crew}" if crew else "")


def _identity(run: Path, origin: dict, cases: list[dict]) -> tuple:
    """(key, where it is from, settings that the run's own config does not hold)."""
    key = run_digest.build_key(run_digest.identity(run))
    if key:
        return key, "recorded", {}
    script, argv = origin.get("script"), [str(a) for a in origin.get("argv") or []]
    if script == LIVE_BUILD:
        key, extra = _live_build(argv)
        return key, "recorded", extra
    if script:
        return " ".join([script, *argv]), "recorded", {}
    key = _guess(run, cases)
    return key, "guessed" if key else None, {}


def label(key: str | None) -> str:
    """A key in words: ``build:tower@0,64,0#7+bots=3`` is ``tower, 3 bots``."""
    if not key:
        return "not recorded"
    head, *parts = key.split("+")
    job, _, what = head.partition(":")
    what = what.split("@")[0] or job
    words = [f"gather {what}" if job == "gather" else what]
    for part in parts:
        name, _, value = part.partition("=")
        if name == "bots":
            words.append(f"{value} bot" + ("" if value == "1" else "s"))
        else:
            words.append(f"{name.replace('-', ' ')} {value}".strip())
    return ", ".join(words)


# ---- one record --------------------------------------------------------------


def _numbers(detail) -> dict:
    """The amounts in a case's detail (scripts write a dict as text)."""
    text = str(detail or "")
    if not text.startswith("{") or len(text) > PARSED_CHARS:
        return {}
    try:
        value = ast.literal_eval(text)
    except (ValueError, SyntaxError, MemoryError, RecursionError):
        try:
            value = json.loads(text)
        except ValueError:
            return {}
    out: dict = {}

    def walk(item, path):
        for key, child in item.items():
            name = f"{path}{key}"
            if isinstance(child, dict):
                walk(child, name + ".")
            elif (
                isinstance(child, (int, float))
                and not isinstance(child, bool)
                and child == child  # not NaN
                and abs(child) != float("inf")
                and not (MOMENT.search(str(key)) and key != "elapsed_ticks")
                and len(out) < NUMBERS
            ):
                out[name] = child

    walk(value, "")
    return out


def _cases(run: Path) -> list[dict]:
    summary = read_json_file(run / "summary.json")
    out = []
    for row in summary if isinstance(summary, list) else []:
        if not isinstance(row, dict):
            continue
        passed = bool(row.get("pass"))
        item = {
            "case": str(row.get("case")),
            "pass": passed,
            "numbers": _numbers(row.get("detail")),
        }
        if not passed:
            item["detail"] = str(row.get("detail"))[:DETAIL_CHARS]
        out.append(item)
    return out


def _flat(value: dict, path: str = "") -> dict:
    out: dict = {}
    for key, child in value.items():
        if isinstance(child, dict) and child:
            out.update(_flat(child, f"{path}{key}."))
        else:
            out[f"{path}{key}"] = child
    return out


def _fingerprint(run: Path) -> list[int]:
    """Changes when the run wrote something."""
    times = [
        p.stat().st_mtime_ns
        for p in run.iterdir()
        if p.is_file()
        and p.name != "build_stats.json"  # a reader's cache
        and not p.name.endswith(("-wal", "-shm", ".tmp"))
    ]
    return [max(times, default=0), len(times)]


def _filled(new, old):
    """``new``, with what only ``old`` knew: a pruned folder says less than it did."""
    if new is None:
        return old
    if isinstance(new, dict) and isinstance(old, dict):
        return {k: _filled(new.get(k), old.get(k)) for k in {**old, **new}}
    return new


def build(run: Path, old: dict | None = None) -> dict:
    run = Path(run)
    seen = _fingerprint(run)
    raw = read_json_file(run / ORIGIN)
    origin = raw if isinstance(raw, dict) else {}
    cases = _cases(run)
    key, source, extra = _identity(run, origin, cases)
    pid = origin.get("pid")
    ended = isinstance(pid, int) and not pid_alive(pid)
    digest = run_digest.build(run, deep=False, ended=ended)
    deep = run_digest.load(run)
    if deep:  # what only the event log knew
        for part in ("standstills", "motion"):
            digest["stalls"].setdefault(part, (deep.get("stalls") or {}).get(part))
        # written as the run ended; the files' times change when a folder is copied
        if (deep.get("ended_at") or "~") < (digest["ended_at"] or ""):
            if deep["outcome"] != "running":
                for part in ("ended_at", "duration_s"):
                    digest[part] = deep[part]
        if not digest["phases_s"]:
            for part in ("phases_s", "phase_source"):
                digest[part] = deep.get(part)
    if digest["progress"]["placed"] is None:
        for case in cases:
            if {"done", "total"} <= case["numbers"].keys():
                for part, name in (("placed", "done"), ("total", "total")):
                    digest["progress"][part] = case["numbers"][name]
                break
    if not digest["git"].get("commit"):
        digest["git"].update(origin.get("git") or {})
    for part in ("cases", "config", "identity"):  # whole, below
        digest.pop(part, None)
    config = read_json_file(run / "run_config.json")
    settings = _flat(config) if isinstance(config, dict) else {}
    if origin.get("instance"):
        settings["server"] = origin["instance"]
    same_run = bool(old) and old.get("run") == run.name
    if same_run and old["digest"]["outcome"] != "running":
        digest = _filled(digest, old["digest"])
        ends = [d.get("ended_at") or "" for d in (old["digest"], digest)]
        if ends[0] > ends[1]:  # its last file was pruned
            for part in ("ended_at", "duration_s"):
                digest[part] = old["digest"][part]
    return {
        "schema": SCHEMA,
        "run": run.name,
        "name": old.get("name") if same_run else None,
        "note": old.get("note") if same_run else None,
        "key": key,
        "task": CREW.sub("", key) if key else None,
        "task_source": source,
        "label": label(key),
        "checkout": run.parents[2].name,
        "folder": str(run),
        "script": origin.get("script"),
        "argv": origin.get("argv"),
        "config": {**settings, **extra},
        "cases": cases,
        "digest": digest,
        "fingerprint": seen,
    }


def _write(path: Path, record: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(f"{path.name}.{os.getpid()}.tmp")
    temporary.write_text(json.dumps(record, indent=1) + "\n", encoding="utf-8")
    temporary.replace(path)


def write_origin(run: Path) -> None:
    """What this process was started with, for a record of the run it now makes."""
    commit = git(ROOT, "rev-parse", "HEAD")
    changes = git(ROOT, "status", "--porcelain", "--untracked-files=no")
    origin = {
        "script": Path(sys.argv[0]).stem,
        "argv": sys.argv[1:],
        "instance": INSTANCE.name,
        "pid": os.getpid(),
        "git": {"commit": commit, "dirty": None if changes is None else bool(changes)},
    }
    text = json.dumps(origin, indent=1) + "\n"
    (Path(run) / ORIGIN).write_text(text, encoding="utf-8")


def _load(path: Path) -> dict | None:
    value = read_json_file(path)
    if not isinstance(value, dict) or value.get("schema") != SCHEMA:
        return None
    if value["digest"]["outcome"] == "running" and not files_here(value):
        value["digest"]["outcome"] = "aborted"  # its folder went while it ran
    return value


def load_all(root: Path = ROOT) -> list[dict]:
    """Every record, oldest run first."""
    paths = sorted(home(root).glob("*.json"))
    return [r for p in paths if (r := _load(p)) is not None]


def files_here(record: dict) -> bool:
    return Path(record["folder"]).is_dir()


def save(run: Path) -> dict | None:
    """Read one run folder and keep its record; None for a folder that is no run."""
    run = Path(run).resolve()
    if run.parent.parent.name != "results" or not run_digest.RUN_ID.fullmatch(run.name):
        return None
    if not any(run.iterdir()):
        return None
    path = home(run.parents[2]) / f"{run.name}.json"
    record = build(run, _load(path))
    _write(path, record)
    return record


def keep(run: Path) -> dict | None:
    """``save`` for a script that is ending or about to delete the run: says so when
    it fails, and never raises."""
    try:
        return save(run)
    except Exception as error:  # noqa: BLE001 - the run's own result comes first
        print(f"no record of {Path(run).name}: {error!r}", file=sys.stderr, flush=True)
        return None


def sync(root: Path = ROOT) -> dict:
    """Records for the new and the changed runs of every checkout."""
    known = {r["run"]: r for r in load_all(root)}
    saved, unreadable = 0, []
    for run in folders(root):
        old = known.get(run.name)
        try:
            if old and old["folder"] != str(run.resolve()) and files_here(old):
                continue  # a copy in another checkout
            if (
                old
                and old["digest"]["outcome"] != "running"
                and old["folder"] == str(run.resolve())
                and old["fingerprint"] == _fingerprint(run)
            ):
                continue
            record = save(run)
            if record:
                known[run.name] = record
                saved += 1
        except Exception as error:  # noqa: BLE001 - one bad folder must not hide the rest
            unreadable.append(f"{run.name}: {type(error).__name__}: {error}")
    return {"saved": saved, "unreadable": unreadable}


# ---- a person's words for a run ----------------------------------------------


def short(run: str) -> str:
    """``20261119T133618892664Z`` as ``1119-133618``."""
    return f"{run[4:8]}-{run[9:15]}"


def exact(run: str) -> str:
    """``short`` to the microsecond: two runs can start in one second."""
    return f"{short(run)}.{run[15:21]}"


def shorts(records: list[dict]) -> dict[str, str]:
    """Each run's shortest name that is not another run's as well."""
    count = Counter(short(r["run"]) for r in records)
    return {
        r["run"]: (short if count[short(r["run"])] == 1 else exact)(r["run"])
        for r in records
    }


def mark(
    root: Path, run: str, *, name: str | None = None, note: str | None = None
) -> dict:
    """Give a run a name and a note; an empty text takes it away."""
    path = home(root) / f"{run}.json"
    record = _load(path)
    if record is None:
        raise ValueError(f"No run {run}")
    if name:
        name = " ".join(name.split())
        for other in load_all(root):
            if other["run"] != run and (other["name"] or "").lower() == name.lower():
                raise ValueError(f"{short(other['run'])} is already named {name!r}")
    if name is not None:
        record["name"] = name or None
    if note is not None:
        record["note"] = " ".join(note.split()) or None
    _write(path, record)
    return record


def resolve(records: list[dict], ref: str) -> dict:
    """The run a person means: its name, its id or part of it, or ``last``, the newest that ended."""
    ref = str(ref).strip()
    if ref.lower() == "last" and records:
        over = [r for r in records if r["digest"]["outcome"] != "running"]
        return max(over or records, key=lambda r: r["run"])
    named = [r for r in records if (r["name"] or "").lower() == ref.lower()]
    found = named or [
        r for r in records if ref and (ref in r["run"] or ref in exact(r["run"]))
    ]
    if not found:
        raise ValueError(f"No run is called {ref!r}; `mclab runs find WORDS` looks")
    if len(found) > 1:
        some = ", ".join(exact(r["run"]) for r in found[-5:])
        raise ValueError(f"{ref!r} fits {len(found)} runs: {some}")
    return found[0]


def earlier(records: list[dict], record: dict) -> dict:
    """``before``, for a comparison of one run: says why when there is none."""
    if record["task"] is None:
        run = short(record["run"])
        raise ValueError(f"{run} did not record what it was started with; name two")
    found = before(records, record)
    if found is None:
        raise ValueError(f"No earlier run of the same task ({record['label']})")
    return found


def before(records: list[dict], record: dict) -> dict | None:
    """The last run of the same task before this one."""
    earlier = [
        r
        for r in records
        if r["task"] and r["task"] == record["task"] and r["run"] < record["run"]
    ]
    return max(earlier, key=lambda r: r["run"], default=None)


def find(records: list[dict], words) -> list[dict]:
    """The runs that have every word somewhere, newest first."""

    def text(r: dict) -> str:
        digest = r["digest"]
        parts = (
            *(r[k] for k in ("run", "name", "note", "key", "label", "checkout")),
            short(r["run"]),
            r["script"],
            digest["outcome"],
            (digest["git"] or {}).get("commit"),
            (digest.get("failure") or {}).get("reason"),
        )
        return " ".join(str(p) for p in parts if p).lower()

    wanted = [w.lower() for word in words for w in str(word).split()]
    found = [r for r in records if all(w in text(r) for w in wanted)]
    return sorted(found, key=lambda r: r["run"], reverse=True)
