"""``mclab runs``: the saved runs of every checkout on this computer.

    mclab runs list [WORDS] [--last N]         newest first; WORDS as in find
    mclab runs find WORDS                      name, note, build, result, commit, ...
    mclab runs save [RUN] [--name N] [--note T] [--deep]   keep a run, and name it
    mclab runs compare RUN [RUN ...]           side by side, against the first
    mclab runs show RUN                        one run's record, as JSON
    mclab runs [KEY] [--last N] [--unknown]    table per build key
    mclab runs backfill [RUN ...] [--shallow] [--force]  write missing digest.json

RUN is a run id or a part of it (``1229-165236``), the name it was given, or
``last``. ``compare`` with one run takes the run of the same task before it. Runs of
different tasks are only shown side by side with ``--anyway``. Every command takes
``--json``. Runs are kept by themselves (``mclab.run_records``); ``save`` is for giving
one a name, and ``--deep`` reads its event log for the standstills.

KEY is any part of a build key (``build:house-large@-24,64,56#31415926``). A run
without digest.json shows "?" for its standstills; ``backfill`` writes the digest.
Attempt 1 is the oldest run of a key. Columns: outcome, wall duration, phases
(longest first, under 5 s left out), stalls (the build's own stall watchdog:
count/time), still (idle_gaps standstills: count/time), progress (cells correct
of the template, or targets met), commit (* = dirty tree).
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from collections import defaultdict
from pathlib import Path

from mclab import run_compare, run_digest, run_records
from mclab.paths import ROOT
from mclab.run_compare import clock

FAMILY = "results/companion"
PHASE_NAMES = {
    "setup_arena": "setup",
    "teardown_arena": "teardown",
    "chests_setup": "chests",
    "gathering": "gather",
    "clearing_and_site_prep": "site",
    "building_structure": "struct",
    "placing_details": "detail",
    "refills": "refill",
    "building": "build",
    "stone-pickaxe": "stone",  # gather targets (gather-<target>.json)
    "iron-pickaxe": "iron",
    "raw-iron": "raw_iron",
}
MIN_PHASE_S = 5.0
MAX_PHASES = 5


def phases_cell(phases) -> str:
    if not phases:
        return "-"
    shown = [
        (PHASE_NAMES.get(name, name[:6]), s)
        for name, s in phases.items()
        if isinstance(s, (int, float)) and s >= MIN_PHASE_S
    ]
    shown = sorted(shown, key=lambda p: -p[1])[:MAX_PHASES]
    order = list(phases)  # back into run order
    names = {PHASE_NAMES.get(n, n[:6]): i for i, n in enumerate(order)}
    shown.sort(key=lambda p: names.get(p[0], 0))
    return " ".join(f"{name} {clock(s)}" for name, s in shown) or "-"


def stops_cell(stops) -> str:
    if stops is None:
        return "?"
    if not stops.get("count"):
        return "0"
    return f"{stops['count']}/{clock(stops.get('total_s'))}"


def progress_cell(progress) -> str:
    placed, total = progress.get("placed"), progress.get("total")
    if placed is None or not total:
        text = "-"
    else:
        text = f"{placed}/{total} {100 * placed // total}%"  # 100 only when all are
    last = progress.get("stop") or progress.get("stage")
    return f"{text} {last}" if last else text


def commit_cell(git) -> str:
    sha = (git or {}).get("commit")
    return "-" if not sha else sha[:7] + ("*" if git.get("dirty") else "")


def row(attempt: int, d: dict) -> list[str]:
    stalls = d.get("stalls") or {}
    started = (d.get("started_at") or "")[5:16].replace("T", " ")
    return [
        str(attempt),
        started or d["run"][:13],
        d.get("outcome") or "?",
        clock(d.get("duration_s")),
        phases_cell(d.get("phases_s")),
        stops_cell(stalls.get("watchdog")) if d.get("job") != "gather" else "-",
        stops_cell(stalls.get("standstills")),
        progress_cell(d.get("progress") or {}),
        commit_cell(d.get("git")),
    ]


HEADER = [
    "#",
    "started",
    "outcome",
    "dur",
    "phases",
    "stalls",
    "still",
    "progress",
    "commit",
]


def table(rows: list[list[str]], header: list[str] = HEADER) -> list[str]:
    widths = [max(len(r[i]) for r in [header, *rows]) for i in range(len(header))]
    return [
        "  "
        + "  ".join(cell.ljust(w) for cell, w in zip(r, widths, strict=True)).rstrip()
        for r in [header, *rows]
    ]


def digests(records: list[dict]) -> list[dict]:
    """The records' digests as the table wants them, under the record's key."""
    return [{**r["digest"], "build_key": r["key"]} for r in records]


def listing(values: list[dict], key: str | None, last: int, unknown: bool) -> list[str]:
    groups: dict[str | None, list[dict]] = defaultdict(list)
    for d in values:
        groups[d.get("build_key")].append(d)
    lines = []
    keyed = [k for k in groups if k is not None and (key is None or key in k)]
    keyed.sort(key=lambda k: groups[k][-1]["run"], reverse=True)  # recent first
    for k in keyed:
        runs = groups[k]
        shown = runs[-last:] if last else runs
        first = len(runs) - len(shown) + 1
        lines.append(
            f"{k}  ({len(runs)} runs"
            + (f", last {len(shown)}" if len(shown) < len(runs) else "")
            + ")"
        )
        lines += table([row(first + i, d) for i, d in enumerate(shown)])
        lines.append("")
    loose = groups.get(None, [])
    if loose and key is None:
        if unknown:
            lines.append("(no build key: run_config/argv/checkpoint do not say)")
            lines += table([row(i + 1, d) for i, d in enumerate(loose[-last:])])
        else:
            lines.append(f"{len(loose)} runs have no build key (--unknown lists them)")
    return lines


def backfill(runs: list[Path], *, deep: bool, force: bool) -> int:
    written = 0
    for run in runs:
        if run_digest.may_be_running(run):
            print(f"skip  {run.name}: may still be running")
            continue
        old = run_digest.load(run)
        if old is not None and not force and (old.get("deep") or not deep):
            continue
        started = time.perf_counter()
        try:
            value = run_digest.write(run, deep=deep)
        except Exception as error:  # noqa: BLE001 - one bad folder must not stop the rest
            print(f"FAIL  {run.name}: {error!r}", file=sys.stderr)
            continue
        written += 1
        print(
            f"wrote {run.name}: {value['outcome']} {value['build_key']}"
            f" ({time.perf_counter() - started:.1f}s)",
            flush=True,
        )
    return written


# ---- list, find, save, compare, show -----------------------------------------


LIST_HEADER = ["run", "what", "outcome", "dur", "progress", "where", "name"]


def list_row(r: dict, shown: str) -> list[str]:
    d = r["digest"]
    progress = d["progress"]
    done = progress_cell({k: progress.get(k) for k in ("placed", "total")})
    name = r["name"] or ""
    if r["note"]:
        name = f"{name} ({r['note']})".strip()
    return [
        shown,
        r["label"],
        d["outcome"],
        clock(d.get("duration_s")),
        done,
        r["checkout"],
        name,
    ]


def synced(root: Path) -> list[dict]:
    """Every record, after a look for new and changed runs."""
    for line in run_records.sync(root)["unreadable"]:
        print(f"could not read {line}", file=sys.stderr)
    return run_records.load_all(root)


def _list(args) -> int:
    records = synced(args.root)
    found = run_records.find(records, args.words)
    shown = found[: args.last] if args.last else found
    if args.json:
        print(json.dumps(shown))
        return 0
    if not shown:
        print("no run has all of these words" if args.words else "no runs yet")
        return 0
    names = run_records.shorts(records)
    rows = [list_row(r, names[r["run"]]) for r in shown]
    print("\n".join(table(rows, LIST_HEADER)))
    if len(shown) < len(found):
        print(f"  ... {len(found) - len(shown)} older ones (--last 0 lists all)")
    return 0


def _save(args) -> int:
    records = synced(args.root)
    if args.run is None:
        if args.name is not None or args.note is not None or args.deep:
            raise ValueError("Say which run: `mclab runs save last --name ...`")
        print(f"{len(records)} runs are kept in {run_records.home(args.root)}")
        return 0
    record = run_records.resolve(records, args.run)
    if args.deep:
        folder = Path(record["folder"])
        if not run_records.files_here(record):
            raise ValueError("Its files are gone; only the record is left")
        if run_digest.may_be_running(folder):
            raise ValueError("It may still be running")
        run_digest.write(folder)
        record = run_records.save(folder)
    record = run_records.mark(args.root, record["run"], name=args.name, note=args.note)
    if args.json:
        print(json.dumps(record))
    else:
        row = list_row(record, run_records.shorts(records)[record["run"]])
        print("\n".join(table([row], LIST_HEADER)))
    return 0


def _compare(args) -> int:
    records = synced(args.root)
    chosen = [run_records.resolve(records, ref) for ref in args.runs]
    if len(chosen) == 1:
        earlier = run_records.before(records, chosen[0])
        if earlier is None:
            raise ValueError(
                f"No earlier run of the same task ({chosen[0]['label']}); name two runs"
            )
        chosen.insert(0, earlier)
    if len({r["run"] for r in chosen}) < len(chosen):
        raise ValueError("The same run is named twice")
    result = run_compare.compare(chosen)
    if not result["same_task"] and not args.anyway:
        raise ValueError(f"{result['why_not']} (--anyway shows them side by side)")
    lines = [json.dumps(result)] if args.json else run_compare.text(result)
    print("\n".join(lines))
    return 0


def _show(args) -> int:
    run = Path(args.run)
    record = (
        run_records.build(run)
        if run.is_dir()
        else run_records.resolve(synced(args.root), args.run)
    )
    print(json.dumps(record, indent=1))
    return 0


def _command(name: str, root_parser) -> tuple:
    parser = argparse.ArgumentParser(prog=f"mclab runs {name}", parents=[root_parser])
    if name in ("list", "find"):
        parser.add_argument(
            "words", nargs="+" if name == "find" else "*", help="all must be there"
        )
        parser.add_argument("--last", type=int, default=20, help="how many (0: all)")
        run = _list
    elif name == "save":
        parser.add_argument("run", nargs="?", help="id, part of it, name or last")
        parser.add_argument("--name", help="a name for it (empty: none)")
        parser.add_argument("--note", help="a line about it (empty: none)")
        parser.add_argument(
            "--deep", action="store_true", help="read its event log as well"
        )
        run = _save
    elif name == "compare":
        parser.add_argument("runs", nargs="+", help="id, part of it, name or last")
        parser.add_argument(
            "--anyway", action="store_true", help="also runs of different tasks"
        )
        run = _compare
    else:
        parser.add_argument("run", help="id, part of it, name, last or a folder")
        run = _show
    if name != "show":
        parser.add_argument("--json", action="store_true")
    return parser, run


COMMANDS = ("list", "find", "save", "compare", "show")


def main(argv: list[str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    root_parser = argparse.ArgumentParser(add_help=False)
    root_parser.add_argument(
        "--root", type=Path, default=ROOT, help="repo root holding results/"
    )
    if argv[:1] == ["backfill"]:
        parser = argparse.ArgumentParser(
            prog="mclab runs backfill", parents=[root_parser]
        )
        parser.add_argument("runs", nargs="*", type=Path)
        parser.add_argument(
            "--shallow", action="store_true", help="skip the event-log pass"
        )
        parser.add_argument(
            "--force", action="store_true", help="rewrite existing digests"
        )
        args = parser.parse_args(argv[1:])
        runs = args.runs or run_digest.runs(args.root / FAMILY)
        written = backfill(runs, deep=not args.shallow, force=args.force)
        print(f"{written} digests written")
        return 0
    if argv[:1] and argv[0] in COMMANDS:
        parser, run = _command(argv[0], root_parser)
        try:
            return run(parser.parse_args(argv[1:]))
        except ValueError as error:
            print(error, file=sys.stderr)
            return 2
    parser = argparse.ArgumentParser(
        prog="mclab runs",
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
        parents=[root_parser],
    )
    parser.add_argument("key", nargs="?", help="part of a build key")
    parser.add_argument(
        "--last", type=int, default=10, help="attempts per key (0: all)"
    )
    parser.add_argument(
        "--unknown", action="store_true", help="list runs without a key"
    )
    parser.add_argument(
        "--json", action="store_true", help="the digests as one JSON list"
    )
    args = parser.parse_args(argv)
    values = digests(synced(args.root))
    if args.json:
        chosen = [
            d
            for d in values
            if args.key is None or args.key in (d.get("build_key") or "")
        ]
        print(json.dumps(chosen))
        return 0
    print("\n".join(listing(values, args.key, args.last, args.unknown)).rstrip())
    return 0


if __name__ == "__main__":
    sys.exit(main())
