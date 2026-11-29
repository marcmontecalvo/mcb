"""The arms of a team-play experiment, compared (docs/TEAM_COORDINATION.md section 10).

An arm is every ``arena-hunt.py`` series whose label starts with the arm's prefix
(``arm-C-squad-1``, ``arm-C-squad-2`` ... for arm C), so an arm can be run in blocks
interleaved with the others. ``arm`` sums its matches; ``captain`` counts the LLM
captain's turns in the coordinator's log over a span of time.
"""

from __future__ import annotations

import json
import statistics
from collections.abc import Iterable, Mapping
from pathlib import Path


def _hurt(run: Mapping) -> float:
    return sum(float(v) for v in (run.get("hurt_by") or {}).values())


def _tally(runs: list[Mapping], key: str) -> float:
    return sum(
        float((p or {}).get(key) or 0)
        for r in runs
        for p in (r.get("players") or {}).values()
    )


def _steps(run: Mapping) -> Iterable[Mapping]:
    for bot in (run.get("bots") or {}).values():
        yield from (bot or {}).get("steps") or ()


def arm(runs: list[Mapping]) -> dict:
    """What an arm's matches add up to."""
    n = len(runs)
    if not n:
        return {"matches": 0}
    won = [r for r in runs if r.get("outcome") == "won"]
    deaths = sum(
        int((p or {}).get("deaths") or 0)
        for r in runs
        for p in (r.get("players") or {}).values()
    )
    steps = [s for r in runs for s in _steps(r)]
    pace: dict[int, list[float]] = {}
    for r in runs:
        for row in r.get("wave_times") or ():
            pace.setdefault(int(row["wave"]), []).append(float(row["t"]))
    return {
        "matches": n,
        "wins": len(won),
        "win_rate": round(len(won) / n, 3),
        "mean_waves": round(sum(int(r.get("waves_cleared") or 0) for r in runs) / n, 2),
        "median_won_seconds": (
            round(statistics.median(float(r["seconds"]) for r in won), 1)
            if won
            else None
        ),
        # a raid meant to be lost (raid-ladder) is scored by how far and how long
        "mean_seconds": round(sum(float(r.get("seconds") or 0) for r in runs) / n, 1),
        "deaths": deaths,
        "deaths_per_match": round(deaths / n, 2),
        "damage_taken_per_match": round(sum(_hurt(r) for r in runs) / n, 1),
        # the match's own tally of each player (vexes included), not the fight jobs'
        "kills_per_match": round(_tally(runs, "mob_kills") / n, 1),
        "damage_dealt_per_match": round(_tally(runs, "damage_dealt") / n, 1),
        "min_health": min(float(r.get("min_health") or 0.0) for r in runs),
        "support_throws": sum(
            1 for s in steps if s.get("purpose") == "support" and s.get("ok")
        ),
        "heals": sum(1 for s in steps if s.get("purpose") == "heal" and s.get("ok")),
        "wave_pace": {w: round(sum(t) / len(t), 1) for w, t in sorted(pace.items())},
    }


def load(folder: Path | str, prefixes: Mapping[str, str]) -> dict[str, dict]:
    """Each arm (name -> label prefix) summed over the series in ``folder``."""
    found: dict[str, tuple[list[Path], list]] = {}
    for path in sorted(Path(folder).glob("*.json")):
        try:
            record = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        runs = record.get("runs") if isinstance(record, dict) else None
        if not isinstance(runs, list):
            continue
        label = str(record.get("label") or "")
        for name, prefix in prefixes.items():
            if label.startswith(prefix):
                paths, rows = found.setdefault(name, ([], []))
                paths.append(path)
                rows.extend(r for r in runs if isinstance(r, dict))
    return {
        name: {**arm(rows), "series": paths}
        for name, (paths, rows) in sorted(found.items())
    }


def captain(
    log: Path | str, *, since: str | None = None, until: str | None = None
) -> dict:
    """The captain's turns in a coordinator log (``results/companion-coordinator``)
    between ``since`` and ``until`` (ISO stamps, compared as text)."""
    rows = []
    try:
        text = Path(log).read_text(encoding="utf-8")
    except OSError:
        text = ""
    for line in text.splitlines():
        try:
            row = json.loads(line)
        except ValueError:
            continue
        stamp = str(row.get("ts") or "")
        if (since and stamp < since) or (until and stamp > until):
            continue
        rows.append(row)
    fine = [r for r in rows if not r.get("error")]
    latencies = [float(r.get("latency_ms") or 0) for r in fine]
    return {
        "turns": len(rows),
        "errors": len(rows) - len(fine),
        "median_latency_ms": statistics.median(latencies) if latencies else None,
        "strategies": [r["team_strategy"] for r in rows if r.get("team_strategy")],
    }


COLUMNS = (
    ("matches", "Matches"),
    ("wins", "Wins"),
    ("mean_waves", "Mean waves"),
    ("median_won_seconds", "Median win (s)"),
    ("mean_seconds", "Mean time (s)"),
    ("deaths_per_match", "Deaths/match"),
    ("damage_taken_per_match", "Damage taken/match"),
    ("kills_per_match", "Kills/match"),
    ("damage_dealt_per_match", "Damage dealt/match"),
    ("min_health", "Min health"),
    ("support_throws", "Medic splashes"),
    ("heals", "Self-heals"),
)


def table(arms: Mapping[str, Mapping]) -> str:
    """The arms as a Markdown table."""
    head = "| Arm | " + " | ".join(title for _, title in COLUMNS) + " |"
    rule = "|---|" + "---:|" * len(COLUMNS)
    lines = [head, rule]
    for name, row in arms.items():
        cells = ["—" if row.get(k) is None else str(row.get(k)) for k, _ in COLUMNS]
        lines.append(f"| {name} | " + " | ".join(cells) + " |")
    return "\n".join(lines)


__all__ = ["arm", "captain", "load", "table"]
