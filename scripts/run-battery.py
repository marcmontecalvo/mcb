"""Run the live regression checks one at a time and write one verdict per check.

    uv run --locked mclab qual [--fast] [--only NAME ...] [--keep-all]  (one command)
    uv run --locked python scripts/run-battery.py [--out results/battery/<stamp>]
    uv run --locked python scripts/run-battery.py --out <dir> --only iron-xray iron-mine
    uv run --locked python scripts/run-battery.py --list

Clean passes (no standstill, no search-cap finding, under 75 % of the timeout) have
their log and run folder deleted; everything else is kept. ``--keep-all`` keeps all.
``<out>/summary.json`` has verdict, seconds and kept/discarded per check.

HOW TO READ THE OUTPUT. Each check prints exactly one line starting with RESULT:

    RESULT <name>: PASS   | check: PASS | standstill: NONE | <run folder>
    RESULT <name>: FAIL   | check: FAIL (...) | standstill: VIOLATION ... | <run folder>
    RESULT <name>: UNSURE | check: PASS | standstill: UNSURE (...) | <run folder>

  PASS    good. The check passed and the bot never stood still for 5 s or more.
          Each RESULT line also carries ``search cap: NONE`` or ``VIOLATION``: the
          Java planner hit its node cap toward a goal within 64 blocks (see
          mclab.search_caps). Far cap hits are listed but do not fail.
  FAIL    bad. The check failed, timed out, or the bot stood still for 5 s or more
          while not breaking, placing or crafting. The lines under it say which.
  UNSURE  not proven. The check passed but the recording has holes, so a standstill
          cannot be ruled out. Report it as UNSURE; it is neither a pass nor a fail.

The last line is ``BATTERY: n PASS, n FAIL, n UNSURE``. The exit code is 0 only when
every check is PASS. The same lines are in ``<out>/SUMMARY.md``; ``<out>/<name>.log``
is the check's full output and ``<out>/<name>.idle.txt`` the standstill analysis.
Nothing else needs to be read to report the result.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
from pathlib import Path

from mclab import qualification_battery as qb

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / "results"
IRON = ["scripts/run-gather.py", "--start", "68", "71", "-64", "--iron"]
IRON += ["--seed", "42424242"]
# the small house on its natural seed, on flat ground
SMALL_HOUSE = ["scripts/run-build.py", "--start", "-158", "76", "172", "--supply"]
SMALL_HOUSE += ["--seed", "31415926"]
# the same world, at the edge of a pond the site job fills
POND_SITE = ["scripts/run-build.py", "--start", "-29", "64", "56", "--supply"]
POND_SITE += ["--seed", "31415926"]

# name: (arguments after ``python``, timeout in seconds). The modes are fixed here
# because a small house run without --supply is a different, unscaffolded job.
CHECKS: dict[str, tuple[list[str], int]] = {
    "wading": (["scripts/check-companion-wading.py"], 300),
    "wading-trapped": (["scripts/check-companion-wading.py", "--trapped"], 300),
    "vine-escape": (["scripts/check-companion-vine-escape.py"], 300),
    "scaffold": (["scripts/check-companion-scaffold.py"], 300),
    "scaffold-challenges": (["scripts/check-scaffold-challenges.py"], 2400),
    "hill-default": (
        ["scripts/check-goto.py", "--only", "hill_walk", "hill_cut", "hill_place"],
        600,
    ),
    # the restricted walks: protected cells, a reserve
    "hill-restricted": (
        [
            "scripts/check-goto.py",
            "--only",
            "gap_2",
            "gap_2_no_edits",
            "hill_cut_protected",
            "hill_place_reserved",
        ],
        600,
    ),
    # off the ground: a long gap, a wind charge, a landing on water; and past a creeper
    "leaps": (
        [
            "scripts/check-goto.py",
            "--only",
            "gap_3",
            "wind_cliff",
            "water_landing",
            "creeper",
            "creeper_corridor",
        ],
        600,
    ),
    # drops by health (roof_hurt_wait leaves the body hurt: it runs last)
    "roof": (
        ["scripts/check-goto.py", "--only", "roof_descent", "roof_hurt_wait"],
        900,
    ),
    "hill-water": (
        ["scripts/check-goto.py", "--only", "hill_water", "hill_water_deep"],
        600,
    ),
    # hill_ladder also runs hill_ladder_down (back down) when the climb passed.
    "hill-ladder": (["scripts/check-goto.py", "--only", "hill_ladder"], 600),
    "animals": (["scripts/check-animals.py"], 600),
    "natural-ops": (["scripts/check-natural-ops.py"], 300),
    # the mod's site job alone: clear, fill and level the site, then stop
    "site-fill": ([*POND_SITE, "--until", "site"], 900),
    # Same seed and start: the full vision radius against a short one, which has to
    # go looking for ore. The limit is the two jobs' own plus five minutes.
    "iron-xray": (IRON, 1500),
    "iron-mine": ([*IRON, "--vision-radius", "8"], 1500),
    # Mining only: stone pickaxes, no smelting or iron tools.
    "iron-raw": ([a for a in IRON if a != "--iron"] + ["--raw-iron", "3"], 1500),
    "small-house": (SMALL_HOUSE, 900),
}
# The Java gather job, a case per check (scripts/check-gather-job.py): the case's
# own time limit plus five minutes for the fresh world copy and the restore.
GATHER_JOB = {
    "stone_pickaxe": 300,
    "iron_pickaxe": 900,
    "raw_iron": 900,
    "raw_iron_blind": 1200,
    "raw_iron_two": 900,
    "raw_iron_three": 1200,
    "oak_log_two": 600,
    "deliver_chest": 400,
    "ripe_field": 400,
    "worn_pickaxe": 900,
    "vein_two": 600,
    "vein_three": 600,
    "flat_dirt": 400,
    "ore_on_the_way": 400,
    "diamond_deep": 1800,
    "redstone_deep": 1500,
    "full_inventory": 400,
    "drop_op": 60,
}
CHECKS |= {
    f"gather-job-{case}": (["scripts/check-gather-job.py", "--only", case], s + 300)
    for case, s in GATHER_JOB.items()
}

ENV = os.environ | {
    "MCLAB_NO_PRUNE": "1",  # keep the evidence of every run
    "PYTHONUNBUFFERED": "1",
    "PYTHONUTF8": "1",
    "PYTHONIOENCODING": "utf-8",
}
UV = ["uv", "run", "--locked"]


def run(cmd: list[str], log: Path, timeout: int) -> int | None:
    """Exit code of ``cmd`` with its output in ``log``; None when it timed out."""
    with log.open("w", encoding="utf-8", errors="replace") as out:
        out.write(f"COMMAND: {' '.join(cmd)}\n")
        out.flush()
        proc = subprocess.Popen(cmd, cwd=ROOT, env=ENV, stdout=out, stderr=out)
        try:
            return proc.wait(timeout)
        except subprocess.TimeoutExpired:
            subprocess.run(  # the whole tree: uv's python child holds the body
                ["taskkill", "/T", "/F", "/PID", str(proc.pid)],
                capture_output=True,
                check=False,
            )
            proc.wait()
            return None


def run_folders() -> set[Path]:
    return {
        p.parent
        for depth in ("*/*", "*/*/*")
        for name in ("events.sqlite3", "events.jsonl")
        for p in RESULTS.glob(f"{depth}/{name}")
    }


def server(*words: str) -> str:
    done = subprocess.run(
        [*UV, "mclab", "server", *words],
        cwd=ROOT,
        env=ENV,
        capture_output=True,
        text=True,
        check=False,
    )
    return done.stdout + done.stderr


def restart_server() -> bool:
    server("stop")
    for _ in range(60):
        if '"state": "stopped"' in server("status"):
            break
        time.sleep(2)
    server("start")
    for _ in range(60):  # the status says "running" some seconds after the start
        if '"state": "running"' in server("status"):
            return True
        time.sleep(2)
    return False


def check_verdict(code: int | None, log: Path, timeout: int) -> tuple[str, list[str]]:
    """(``PASS`` or ``FAIL (...)``, the log lines that explain a failure)."""
    lines = log.read_text(encoding="utf-8", errors="replace").splitlines()
    if code == 0:
        return "PASS", []
    why = [ln.strip() for ln in lines if ln.lstrip().startswith("FAIL")]
    why += [ln.strip() for ln in lines[-3:] if ln.strip() and ln.strip() not in why]
    if code is None:
        return f"FAIL (TIMEOUT: still running after {timeout} s, killed)", why[-6:]
    return f"FAIL (exit code {code})", why[-6:]


def standstill_verdict(folders: list[Path], out: Path) -> tuple[str, list[str]]:
    """(``NONE``, ``VIOLATION ...`` or ``UNSURE (...)``, detail lines)."""
    if not folders:
        return "UNSURE (the check recorded no run folder)", []
    done = subprocess.run(
        [*UV, "python", "scripts/analysis/idle_gaps.py", "--json", *map(str, folders)],
        cwd=ROOT,
        env=ENV,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    out.write_text(done.stderr + done.stdout, encoding="utf-8")
    try:
        runs = json.loads(done.stdout)
    except json.JSONDecodeError:
        return "UNSURE (the standstill analysis crashed; see the .idle.txt file)", []
    return standstill(runs, done.returncode)


def standstill(runs: dict, code: int) -> tuple[str, list[str]]:
    """The verdict for idle_gaps.py's ``--json`` output and exit code."""
    gaps = [
        (name, r)
        for name, rows in runs.items()
        for r in rows
        if r["kind"] == "VIOLATION"
    ]
    if gaps:
        longest = max(r["unjustified_s"] for _, r in gaps)
        detail = [
            f"stood still {r['unjustified_s']:.1f} s at {r['start']:.1f} s into run "
            f"{name}, position {r['pos']}, last request {r['last_op']}"
            for name, r in sorted(gaps, key=lambda g: -g[1]["unjustified_s"])[:5]
        ]
        return f"VIOLATION {len(gaps)} standstills, longest {longest:.1f} s", detail
    if code != 0:
        holes = sorted(
            {
                why
                for rows in runs.values()
                for r in rows
                if r["kind"] == "META"
                for why in r["incomplete"]
            }
        ) or ["a run had no usable recording"]
        return f"UNSURE ({'; '.join(holes)})", []
    return "NONE", []


def search_cap_verdict(folders: list[Path]) -> tuple[str, list[str]]:
    """Verdict and one line per planner node-cap hit in the runs' events."""
    from mclab.search_caps import cap_hits, verdict

    hits = [h for f in folders for h in cap_hits(f)]
    return verdict(hits)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument(
        "--out",
        type=Path,
        help="folder for logs and SUMMARY.md (default results/battery/<UTC stamp>)",
    )
    ap.add_argument("--only", nargs="+", choices=list(CHECKS), metavar="NAME")
    ap.add_argument("--list", action="store_true", help="print the checks and stop")
    ap.add_argument(
        "--keep-all",
        action="store_true",
        help="keep the logs and run folders of passing checks too",
    )
    ap.add_argument(
        "--fast",
        action="store_true",
        help="all checks except " + ", ".join(qb.FAST_EXCLUDE),
    )
    ap.add_argument(
        "--no-restart",
        action="store_true",
        help="use the lab server as it is (default: restart it first, which also "
        "clears a body left by an earlier run)",
    )
    from mclab.run_launch import parse_battery_args

    a = parse_battery_args(ap)
    if a.list:
        for name, (cmd, timeout) in CHECKS.items():
            print(f"{name:15} timeout {timeout:4} s  python {' '.join(cmd)}")
        return 0
    a.only = qb.select_checks(list(CHECKS), a.only, a.fast)
    out = a.out if a.out.is_absolute() else ROOT / a.out
    out.mkdir(parents=True, exist_ok=True)
    from mclab.run_launch import launch_record, record_outcome

    with launch_record(a.run_config, folder=out):
        result = run_battery(a, out)
        record_outcome(result)
        return result


def run_battery(a, out):
    if not a.no_restart and not restart_server():
        print("BATTERY: NOT RUN. The lab server did not start; no check was run.")
        return 2
    if a.no_restart and '"state": "running"' not in server("status"):
        print("BATTERY: NOT RUN. The lab server is not running; no check was run.")
        return 2
    head = subprocess.run(
        ["git", "log", "-1", "--format=%h %s"],
        cwd=ROOT,
        capture_output=True,
        text=True,
        check=False,
    ).stdout.strip()
    summary = [
        f"# Battery {out.name}",
        "",
        f"Code: `{head}`",
        "",
        "PASS = check passed, no standstill of 5 s or more, and no planner node-cap "
        "hit toward a goal within 64 blocks. FAIL = check failed, timed out, or "
        "either of those was found. UNSURE = check passed but the "
        "recording has holes, so a standstill cannot be ruled out.",
        "",
    ]
    records: list[dict] = []
    for name in a.only or CHECKS:
        cmd, timeout = CHECKS[name]
        timeout = a.timeout if a.timeout is not None else timeout
        log = out / f"{name}.log"
        before = run_folders()
        started = time.monotonic()
        code = run([*UV, "python", *cmd], log, timeout)
        duration = time.monotonic() - started
        folders = sorted(run_folders() - before)
        check, why = check_verdict(code, log, timeout)
        still, gaps = standstill_verdict(folders, out / f"{name}.idle.txt")
        cap, cap_lines = search_cap_verdict(folders)
        overall = (
            "FAIL"
            if check != "PASS"
            or still.startswith("VIOLATION")
            or cap.startswith("VIOLATION")
            else "PASS"
            if still == "NONE"
            else "UNSURE"
        )
        where = ", ".join(f.relative_to(ROOT).as_posix() for f in folders) or "no run"
        block = [
            f"RESULT {name}: {overall} | check: {check} | "
            f"standstill: {still} | search cap: {cap} | {where}",
            *(f"    check said: {ln[:200]}" for ln in why),
            *(f"    {ln}" for ln in gaps),
            *(f"    cap hit {ln}" for ln in cap_lines),
        ]
        reasons = qb.keep_reasons(
            verdict=overall,
            standstill=still,
            search_cap=cap,
            duration_s=duration,
            timeout_s=timeout,
        )
        keep = bool(reasons) or a.keep_all
        if not keep:
            qb.discard_outputs(ROOT, log, folders)
        records.append(
            {
                "name": name,
                "verdict": overall,
                "check": check,
                "standstill": still,
                "search_cap": cap,
                "duration_s": round(duration, 1),
                "timeout_s": timeout,
                "kept": keep,
                "why": reasons,
                "log": log.relative_to(ROOT).as_posix()
                if keep and log.is_relative_to(ROOT)
                else str(log)
                if keep
                else None,
                "folders": [f.relative_to(ROOT).as_posix() for f in folders],
                "block": block,
            }
        )
        print("\n".join([*block, qb.retention_line(records[-1])]), flush=True)
        qb.write_summary(out, records, keep_all=a.keep_all, header=summary)
        if code is None:  # a killed check leaves its body in the world
            restart_server()
    print(qb.battery_line(records))
    return qb.exit_code(records)


if __name__ == "__main__":
    sys.exit(main())
