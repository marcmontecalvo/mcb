"""The lab page's view of the saved runs (``mclab.run_records``)."""

from __future__ import annotations

from pathlib import Path

from mclab import run_compare, run_records

MOST = 4  # columns the page has room for


def _row(record: dict, short: str) -> dict:
    digest = record["digest"]
    return {
        **{k: record[k] for k in ("run", "name", "note", "label", "task", "checkout")},
        "short": short,
        "outcome": digest["outcome"],
        "started_at": digest.get("started_at"),
        "duration_s": digest.get("duration_s"),
        "placed": digest["progress"].get("placed"),
        "total": digest["progress"].get("total"),
    }


def listing(root: Path, words: str = "", last: int = 40) -> dict:
    unreadable = run_records.sync(root)["unreadable"]
    records = run_records.load_all(root)
    found = run_records.find(records, [words])
    shorts = run_records.shorts(records)
    shown = found[:last] if last > 0 else found
    return {
        "runs": [_row(r, shorts[r["run"]]) for r in shown],
        "total": len(found),
        "unreadable": unreadable,
    }


def comparison(root: Path, refs: list[str]) -> dict:
    """The runs side by side; one run alone is held against the one before it."""
    records = run_records.load_all(root)
    if not 1 <= len(refs) <= MOST:
        raise ValueError(f"Choose one to {MOST} runs")
    chosen = [run_records.resolve(records, ref) for ref in refs]
    if len(chosen) == 1:
        earlier = run_records.before(records, chosen[0])
        if earlier is None:
            raise ValueError("No earlier run of the same task; tick a second run")
        chosen.insert(0, earlier)
    return run_compare.compare(chosen)


def mark(root: Path, request: dict) -> dict:
    words = {k: request[k] for k in ("name", "note") if k in request}
    if not all(isinstance(v, str) and len(v) <= 200 for v in words.values()):
        raise ValueError("A name or a note is a text of at most 200 characters")
    run = request.get("run")
    if run not in {r["run"] for r in run_records.load_all(root)}:
        raise ValueError("Unknown run")
    record = run_records.mark(root, run, **words)
    return {k: record[k] for k in ("run", "name", "note")}
