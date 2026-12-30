"""Runs side by side, from their records (``mclab.run_records``).

``compare`` gives sections of rows for the command line and the lab page alike: what
was set differently first, then what came out. The first run is the one the others are
held against. Better and worse are marked only between runs of the same task that both
passed, from 10% on. A value nobody recorded says so and is never counted as 0.
"""

from __future__ import annotations

from mclab import run_records

MISSING = "not recorded"
NOTABLE = 0.10


def clock(seconds) -> str:
    if seconds is None:
        return "-"
    seconds = int(round(seconds))
    hours, rest = divmod(seconds, 3600)
    minutes, secs = divmod(rest, 60)
    return f"{hours}:{minutes:02}:{secs:02}" if hours else f"{minutes}:{secs:02}"


def _plain(value) -> str:
    if value is None:
        return "not set"
    if isinstance(value, bool):
        return "yes" if value else "no"
    if isinstance(value, float):
        return f"{value:,.2f}".rstrip("0").rstrip(".")
    if isinstance(value, int):
        return f"{value:,}"
    if isinstance(value, list):
        return " ".join(map(str, value)) or "none"
    return str(value)


def _settings(record: dict) -> dict:
    """Config by its short name; the code it ran with is a setting too."""
    out = {k.removeprefix("run."): v for k, v in record["config"].items()}
    git = record["digest"].get("git") or {}
    if git.get("commit"):
        out["code"] = git["commit"][:8]
        if git.get("dirty") is not None:
            out["uncommitted changes"] = git["dirty"]
    return out


CODE = {"code", "uncommitted changes"}


def _setup(records: list[dict]) -> tuple[list[dict], int]:
    """(rows that differ, how many settings are the same)."""
    each = [_settings(r) for r in records]
    silent = [not (s.keys() - CODE) for s in each]
    rows, same = [], 0
    if any(silent):
        rows.append(
            {
                "label": "settings",
                "cells": [
                    {"text": MISSING if quiet else f"{len(s.keys() - CODE)} recorded"}
                    for s, quiet in zip(each, silent, strict=True)
                ],
            }
        )
    for name in dict.fromkeys(k for s in each for k in s):
        # a run without any settings has said so above
        heard = [
            s
            for s, quiet in zip(each, silent, strict=True)
            if name in CODE or not quiet
        ]
        values = [_plain(s[name]) if name in s else MISSING for s in heard]
        if name in CODE and MISSING in values and name != "code":
            continue
        if len(set(values)) < 2:
            same += len(values) == len(records)
            continue
        rows.append(
            {
                "label": name,
                "cells": [
                    {"text": _plain(s[name]) if name in s else MISSING} for s in each
                ],
            }
        )
    return rows, same


def _signed(change: float, show) -> str:
    return ("+" if change >= 0 else "-") + show(abs(change))


def _amounts(label, values, show, wins=None, judge=False) -> dict | None:
    """One row of numbers against the first; None when no run recorded it."""
    if all(v is None for v in values):
        return None
    base = values[0]
    cells = []
    for i, value in enumerate(values):
        if value is None:
            cells.append({"text": MISSING})
            continue
        cell = {"text": show(value)}
        if i and base is not None and show(value) != show(base):
            change = value - base
            share = change / abs(base) if base else None
            cell["note"] = _signed(change, show) + (
                f", {100 * share:+.0f}%" if share is not None else ""
            )
            big = share is None or abs(share) >= NOTABLE
            if judge and wins and big:
                better = (change < 0) == (wins == "less")
                cell["tone"] = "better" if better else "worse"
        cells.append(cell)
    return {"label": label, "cells": cells}


def _at(record: dict, *path):
    value = record["digest"]
    for key in path:
        value = value.get(key) if isinstance(value, dict) else None
    return value


def _result(records, same_task, judge) -> list[dict | None]:
    outcomes = [_at(r, "outcome") for r in records]
    first = {"label": "outcome", "cells": [{"text": o} for o in outcomes]}
    if same_task:
        for outcome, cell in zip(outcomes[1:], first["cells"][1:], strict=True):
            if "running" not in (outcome, outcomes[0]) and (
                (outcome == "pass") != (outcomes[0] == "pass")
            ):
                cell["tone"] = "better" if outcome == "pass" else "worse"
    rows: list[dict | None] = [first]
    reasons = [_at(r, "failure", "reason") for r in records]
    if any(reasons):
        rows.append(
            {"label": "why", "cells": [{"text": reason or "-"} for reason in reasons]}
        )
    checked = [r["cases"] for r in records]
    if any(checked):
        rows.append(
            {
                "label": "cases passed",
                "cells": [
                    {"text": f"{sum(c['pass'] for c in cases)} of {len(cases)}"}
                    if cases
                    else {"text": MISSING}
                    for cases in checked
                ],
            }
        )

    def row(name, *path, wins=None, show=_plain):
        values = [_at(r, *path) for r in records]
        return _amounts(name, values, show, wins, judge)

    rows += [
        row("done", "progress", "placed"),
        row("of", "progress", "total"),
        row("wrong blocks", "progress", "wrong", wins="less"),
        row("missing blocks", "progress", "missing", wins="less"),
        row("stalls", "stalls", "watchdog", "count", wins="less"),
        row("stood still", "stalls", "standstills", "count", wins="less"),
    ]
    return rows


def _time(records, judge) -> list[dict | None]:
    def row(name, *path):
        values = [_at(r, *path) for r in records]
        return _amounts(name, values, clock, "less", judge)

    phases = dict.fromkeys(p for r in records for p in _at(r, "phases_s") or {})
    return [
        row("whole run", "duration_s"),
        row("the job itself", "job_s"),
        *(row(p.replace("_", " "), "phases_s", p) for p in phases),
        row("in stalls", "stalls", "watchdog", "total_s"),
        row("standing still", "stalls", "standstills", "total_s"),
    ]


def _case_rows(records) -> list[dict | None]:
    each = [{c["case"]: c for c in r["cases"]} for r in records]
    rows: list[dict | None] = []
    for name in dict.fromkeys(c for cases in each for c in cases):
        found = [cases.get(name) for cases in each]
        rows.append(
            {
                "label": name,
                "cells": [
                    {"text": "no such case"}
                    if c is None
                    else {"text": "pass" if c["pass"] else "fail"}
                    for c in found
                ],
            }
        )
        numbers = [(c or {}).get("numbers") or {} for c in found]
        for number in dict.fromkeys(n for case in numbers for n in case):
            values = [case.get(number) for case in numbers]
            if len(set(values)) > 1:
                rows.append(_amounts(f"{name}: {number}", values, _plain))
    return rows


def _why_not(records: list[dict]) -> str | None:
    tasks = {r["task"] for r in records}
    if None in tasks:
        silent = next(r for r in records if r["task"] is None)
        run = run_records.short(silent["run"])
        return f"the task of {run} was not recorded, so nothing says they did the same"
    if len(tasks) > 1:
        return "these runs did different tasks: " + "; ".join(
            f"{run_records.short(r['run'])} {r['task']}" for r in records
        )
    return None


def compare(records: list[dict]) -> dict:
    names = run_records.shorts(records)
    why_not = _why_not(records)
    passed = all(_at(r, "outcome") == "pass" for r in records)
    judge = why_not is None and passed
    setup, same = _setup(records)
    notes = []
    if any(r["task_source"] == "guessed" for r in records):
        notes.append(
            "The task is a guess from the cases: an old run did not record what it"
            " was started with."
        )
    if why_not is None and not passed:
        notes.append("Times are not judged better or worse: not every run passed.")
    sections = [
        ("Setup", setup),
        ("Result", _result(records, why_not is None, judge)),
        ("Time", _time(records, judge)),
        ("Cases", _case_rows(records)),
    ]
    return {
        "runs": [
            {
                "run": r["run"],
                "short": names[r["run"]],
                "name": r["name"],
                "note": r.get("note"),
                "label": r["label"],
                "started_at": _at(r, "started_at"),
                "outcome": _at(r, "outcome"),
                "folder": r["folder"] if run_records.files_here(r) else None,
            }
            for r in records
        ],
        "same_task": why_not is None,
        "why_not": why_not,
        "same_settings": same,
        "notes": notes,
        "sections": [
            {"title": title, "rows": [row for row in rows if row]}
            for title, rows in sections
            if any(rows) or title == "Setup"
        ],
    }


WIDEST = 44


def _cell(cell: dict) -> str:
    text = cell["text"]
    text = text if len(text) <= WIDEST else text[: WIDEST - 3] + "..."
    if cell.get("note"):
        text += f" ({cell['note']})"
    return text + {"better": " better", "worse": " WORSE"}.get(cell.get("tone"), "")


def text(result: dict) -> list[str]:
    """The comparison for a terminal, one column per run."""
    heads = [
        ["", *(r["name"] or r["label"] for r in result["runs"])],
        ["", *(r["short"] for r in result["runs"])],
    ]
    body: list[list[str] | str] = [*heads]
    for section in result["sections"]:
        title = section["title"]
        if title == "Setup":
            count = result["same_settings"]
            title += f" (what differs; {count} settings are the same)"
        body += ["", title]
        body += [
            ["  " + row["label"], *map(_cell, row["cells"])] for row in section["rows"]
        ]
        if not section["rows"]:
            body.append("  nothing differs")
    table = [line for line in body if isinstance(line, list)]
    widths = [max(len(line[i]) for line in table) for i in range(len(table[0]))]
    lines = [
        line
        if isinstance(line, str)
        else "  ".join(c.ljust(w) for c, w in zip(line, widths, strict=True)).rstrip()
        for line in body
    ]
    if result["why_not"]:
        lines = [f"Careful: {result['why_not']}", "", *lines]
    if result["notes"]:
        lines += ["", *result["notes"]]
    return lines
