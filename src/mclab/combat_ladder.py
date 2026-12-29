"""The mob ladder file: what every (mob, crew, kit, scene) cell last measured.

``scripts/combat-trial.py`` merges each run into ``results/companion/ladder.json``;
``mclab ladder`` prints it. A cell keeps its best run, its last run and a short
history, so a later change that makes a passing cell fail shows up as a
``REGRESSION`` the way ``--baseline`` flags one.
Docs: docs/design/MOB_LADDER_2026-12-18.md section 5.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import tempfile
from collections import defaultdict
from datetime import UTC, datetime
from pathlib import Path

from mclab.paths import replace_file

# a trial that ended this way never put the foe in front of the bot: no loss
NOT_FOUGHT = frozenset({"scene_refused", "arena_unreached"})

SCHEMA = 1
ROOT = Path(__file__).resolve().parents[2]
DEFAULT_LADDER = ROOT / "results" / "companion" / "ladder.json"
PASS_TRIALS = 10  # a cell is passing only on this many trials or more...
PASS_RATE = 0.9  # ...of which this share were clean wins (no death)
# A cell is worse than its best past these: a win rate this much lower, deaths per
# trial any higher, or a median time to kill this much longer (by both the share
# and the seconds).
WORSE_WIN_RATE = 0.2
WORSE_TTK = (0.25, 1.0)

# The ladder tiers of design doc section 2, by mob: 0 is a mob it does not list.
TIERS = {
    **dict.fromkeys(
        "zombie husk zombie_villager drowned frostbite skeleton stray bogged parched "
        "spider "
        "cave_spider creeper slime magma_cube witch silverfish endermite enderman "
        "phantom".split(),
        1,
    ),
    **dict.fromkeys(
        "pillager vindicator evoker vex illusioner ravager breeze creaking "
        "sulfur_cube guardian elder_guardian zombie_nautilus camel_husk".split(),
        2,
    ),
    **dict.fromkeys(
        "zombified_piglin piglin piglin_brute hoglin zoglin blaze wither_skeleton "
        "ghast".split(),
        3,
    ),
    **dict.fromkeys("shulker ender_dragon".split(), 4),
    **dict.fromkeys("wither warden".split(), 5),
}  # fmt: skip
CREWS = (1, 2, 4, 8)
BLOCKED = "blocked"


def tier_of(mob: str) -> int:
    return TIERS.get(mob, 0)


def cell_key(mob: str, crew: int, kit: str, scene: str) -> str:
    return f"{mob}|crew={crew}|kit={kit}|scene={scene}"


def empty() -> dict:
    return {"schema": SCHEMA, "cells": {}}


def load(path: Path | str) -> dict:
    """The ladder file, or an empty ladder when there is none yet."""
    path = Path(path)
    if not path.exists():
        return empty()
    ladder = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(ladder, dict) or ladder.get("schema") != SCHEMA:
        raise ValueError(f"{path} is not a schema {SCHEMA} ladder file")
    ladder.setdefault("cells", {})
    return ladder


def save(path: Path | str, ladder: dict) -> None:
    """Write the ladder by rename, so a stopped run never leaves half a file."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=path.name, suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(ladder, handle, indent=2, sort_keys=True)
        replace_file(name, path)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise


def _number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def cells_from_trials(trials: list[dict]) -> dict[str, dict]:
    """The ladder cells a trials file measured: key -> {mob, crew, kit, scene,
    wins, trials, ttk_median_s, deaths}. A win is a kill with no bot lost;
    a trial that was never fought is left out."""
    groups: dict[str, list[dict]] = defaultdict(list)
    for row in trials:
        if row.get("end") in NOT_FOUGHT:
            continue
        scene = row.get("scene")  # a legacy row holds the host's reply instead
        key = cell_key(
            str(row.get("mob")),
            int(row.get("crew") or 1),
            str(row.get("weapon")),
            scene if isinstance(scene, str) else "flat",
        )
        groups[key].append(row)
    out = {}
    for key, rows in groups.items():
        first = rows[0]
        deaths = [r.get("deaths") or 0 for r in rows]
        kills = [
            r["ttk_s"] for r in rows if r.get("killed") and _number(r.get("ttk_s"))
        ]
        if not kills:  # a legacy row has no ttk_s: its time to the kill stands in
            kills = [
                r["seconds"]
                for r in rows
                if r.get("killed") and _number(r.get("seconds"))
            ]
        out[key] = {
            "mob": first.get("mob"),
            "wins": sum(1 for r, d in zip(rows, deaths, strict=True)
                        if r.get("killed") and not d),
            "trials": len(rows),
            "ttk_median_s": statistics.median(kills) if kills else None,
            "deaths": sum(deaths),
        }  # fmt: skip
    return out


def status_of(measured: dict | None, blocked_by: str | None) -> str:
    """passing (ten trials or more, nine in ten clean wins, no death), failing,
    untried (no run, or too few and every one a win) or blocked (nothing run, a
    slice still stands in the way). What a run measured beats a block."""
    if measured is None:
        return BLOCKED if blocked_by else "untried"
    wins, trials, deaths = measured["wins"], measured["trials"], measured["deaths"]
    if trials < PASS_TRIALS:
        return "untried" if wins == trials else "failing"
    clean = wins / trials >= PASS_RATE and deaths == 0
    return "passing" if clean else "failing"


def _better(new: dict, old: dict | None) -> bool:
    """Whether a run beats the best so far: win rate, then fewer deaths a trial,
    then the faster median kill."""
    if old is None:
        return True

    def rank(run):
        ttk = run["ttk_median_s"]
        return (-run["wins"] / run["trials"], run["deaths"] / run["trials"],
                math.inf if ttk is None else ttk)  # fmt: skip

    return rank(new) < rank(old)


def _regressions(key: str, best: dict, now: dict) -> list[dict]:
    out = []

    def flag(metric, was, is_):
        out.append({"cell": key, "metric": metric, "was": was, "now": is_})

    was_rate, now_rate = best["wins"] / best["trials"], now["wins"] / now["trials"]
    if was_rate - now_rate >= WORSE_WIN_RATE:
        flag("win_rate", was_rate, now_rate)
    if now["deaths"] / now["trials"] > best["deaths"] / best["trials"]:
        flag("deaths", best["deaths"], now["deaths"])
    was, is_ = best["ttk_median_s"], now["ttk_median_s"]
    if _number(was) and _number(is_):
        share, seconds = WORSE_TTK
        if is_ > was * (1 + share) and is_ - was > seconds:
            flag("ttk_median_s", was, is_)
    return out


def merge(
    ladder: dict,
    trials: list[dict],
    *,
    trials_file: str,
    sha: str | None,
    at: str | None = None,
) -> list[dict]:
    """Fold a run's trials into ``ladder`` (in place). Returns the regressions: the
    cells that did worse than their best run."""
    at = at or datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
    regressions = []
    for key, run in cells_from_trials(trials).items():
        point = {
            "wins": run["wins"], "trials": run["trials"],
            "ttk_median_s": run["ttk_median_s"], "deaths": run["deaths"],
        }  # fmt: skip
        last = {**point, "trials_file": trials_file, "sha": sha}
        cell = ladder["cells"].setdefault(
            key,
            {"tier": tier_of(run["mob"]), "status": "untried", "best": None,
             "last": None, "blocked_by": None, "history": []},
        )  # fmt: skip
        if cell["best"] is not None:
            regressions += _regressions(key, cell["best"], run)
        if _better(run, cell["best"]):
            cell["best"] = dict(last)
        cell["last"] = last
        cell["history"].append({"at": at, **point, "sha": sha})
        cell["status"] = status_of(point, cell.get("blocked_by"))
    return regressions


def _short(cell: dict | None) -> str:
    if cell is None:
        return "-"
    last = cell["last"]
    if last is None:
        return f"blocked {cell['blocked_by']}" if cell.get("blocked_by") else "-"
    word = {"passing": "PASS", "failing": "FAIL"}.get(cell["status"], "....")
    return f"{word} {last['wins']}/{last['trials']}"


def table(ladder: dict, *, tier: int | None = None) -> str:
    """The ladder as a table: a row per tier, mob, kit and scene, a column per crew."""
    rows: dict[tuple, dict[int, dict]] = defaultdict(dict)
    for key, cell in ladder.get("cells", {}).items():
        mob, crew, kit, scene = (p.split("=", 1)[-1] for p in key.split("|"))
        if tier is not None and cell.get("tier") != tier:
            continue
        rows[(cell.get("tier", 0), mob, kit, scene)][int(crew)] = cell
    if not rows:
        return "the ladder is empty: run scripts/combat-trial.py --crew 1,2,4,8"
    crews = sorted({c for by in rows.values() for c in by} | set(CREWS))
    head = ["tier", "mob", "kit", "scene", *map(str, crews)]
    body = [
        [str(t), mob, kit, scene, *(_short(by.get(c)) for c in crews)]
        for (t, mob, kit, scene), by in sorted(rows.items())
    ]
    widths = [max(len(r[i]) for r in [head, *body]) for i in range(len(head))]
    lines = [" ".join(v.ljust(w) for v, w in zip(r, widths, strict=True)).rstrip()
             for r in (head, ["-" * w for w in widths], *body)]  # fmt: skip
    return "\n".join(lines)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="mclab ladder", description=__doc__.splitlines()[0]
    )
    parser.add_argument("--ladder", default=str(DEFAULT_LADDER), help="the ladder file")
    parser.add_argument("--tier", type=int, help="only this ladder tier (1-5)")
    args = parser.parse_args(argv)
    print(table(load(args.ladder), tier=args.tier))
    return 0
