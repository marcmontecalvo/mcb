"""Print one line per interval for the newest live build run, until it ends or stalls.

Usage: watch_build.py <newest run folder name before the start> <seconds> <checks without change>
"""

import json
import sqlite3
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "results" / "companion"
RUN_WAIT_S = 180


def query(run, sql):
    try:
        db = sqlite3.connect(
            f"{(run / 'events.sqlite3').as_uri()}?mode=ro", uri=True, timeout=5
        )
        try:
            return db.execute(sql).fetchall()
        finally:
            db.close()
    except sqlite3.Error:
        return []


def last_tick(run):
    rows = query(
        run,
        "select last_tick, last_monotonic_ns from events where last_tick is not null "
        "order by last_monotonic_ns desc limit 1",
    )
    return rows[0] if rows else None


def work(run):
    return dict(
        query(
            run,
            "select kind, sum(repeats) from events where kind in "
            "('block_broken', 'block_placed', 'place_block_done') group by 1",
        )
    )


def new_run(after):
    start = time.time()
    while time.time() - start < RUN_WAIT_S:
        new = [p for p in ROOT.glob("*") if p.is_dir() and p.name > after]
        if new:
            return max(new)
        time.sleep(2)
    sys.exit("no run folder after 3 minutes")


def main():
    after, every, stall_after = sys.argv[1], float(sys.argv[2]), int(sys.argv[3])
    run = new_run(after)
    print("RUN", run, flush=True)
    start, before, last, same = time.time(), last_tick(run), None, 0
    while True:
        time.sleep(every)
        try:
            progress = json.loads((run / "progress.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            progress = {}
        now, counts, tps = last_tick(run), work(run), None
        if before and now and now[1] > before[1]:
            tps = round((now[0] - before[0]) / ((now[1] - before[1]) / 1e9), 1)
        before = now
        stage, done = progress.get("stage"), progress.get("done")
        print(
            f"{round(time.time() - start)}s {stage} {done}/{progress.get('total')} "
            f"work={counts} tps={tps} | {str(progress.get('detail'))[:230]}",
            flush=True,
        )
        if (run / "digest.json").exists() or (run / "error.txt").exists():
            print("ENDED", flush=True)
            return
        state = (stage, done, counts)
        same = same + 1 if state == last else 0
        last = state
        if same >= stall_after:
            print("STALLED", flush=True)
            return


if __name__ == "__main__":
    main()
