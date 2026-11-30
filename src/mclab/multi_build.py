"""Several bodies running today's single-bot build in one world (a baseline).

``scripts/run-build.py --bots N`` puts N bodies at the same site and runs the
unmodified ``build_job`` for each, one thread per bot, against the same template,
origin, chests and order. Nothing coordinates them: the point is to record where it
fails (a cell already placed, a stance taken, a chest emptied) and where it works.
This module holds what is not live I/O: argument checks, spawn cells, per-bot metrics,
rows and the thread orchestration. ``multi_build_session`` opens the extra bodies.

How a bot's job ends is the single-bot code's own business (done, milestone, stalled,
blocked, died, a crash); the run ends when every job has. ``--max-minutes`` cancels the
rest through ``bridge.cancel_check``, which every ``state()`` poll runs first.
"""

from __future__ import annotations

import contextlib
import logging
import math
import threading
import time
import traceback as traceback_module
from collections import Counter
from collections.abc import Callable, Iterable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from mclab import build_plan as bp

log = logging.getLogger(__name__)

MAX_BOTS = 16  # mcb-body's BodyRegistry cap
# One process, several bodies: each bot's map-admission lane shares the interpreter with
# the others, and a lane held up past SUBMIT_WAIT (5 s) ends that bot's map. The first
# live smoke lost two bots to it ("in recall for 5.9 s"), so a fleet waits longer.
FLEET_SUBMIT_WAIT = 60.0
SPAWN_RADIUS = 6  # extra bots stand within this many blocks of the start
SPAWN_GAP = 2  # and never closer than this to the start or to each other
TOOL_SUFFIXES = ("_pickaxe", "_axe", "_shovel", "_hoe")
TOOL_ITEMS = frozenset({"minecraft:shears"})
# Build failures that mean a cell was already as wanted: another bot's work.
WASTED_REASONS = frozenset({"occupied", "nothing_to_break"})
# How a job stops that counts against it in the rows. `blocked` and `need_materials`
# are ordinary ends of a build the others may have starved or finished.
FAILED_STOPS = frozenset({"stalled", "crashed", "died", "cancelled", "gather_failed"})


class Cancelled(BaseException):
    """Raised from a bot's ``cancel_check`` once the time limit is reached. A
    BaseException, like the companion host's JobCancelled, so no ``except Exception``
    in the bot's code swallows it."""


# --- arguments and keys ---


def check_args(
    bots: int | None,
    max_minutes: float | None,
    *,
    stage: bool,
    preview: bool,
    inspect: bool,
) -> str | None:
    """Why the fleet settings are invalid, or None."""
    n = 1 if bots is None else bots
    if not 1 <= n <= MAX_BOTS:
        return f"--bots must be between 1 and {MAX_BOTS}"
    if max_minutes is not None and max_minutes <= 0:
        return "--max-minutes must be positive"
    if n == 1:
        return "--max-minutes needs --bots of 2 or more" if max_minutes else None
    for flag, on in (("stage", stage), ("preview", preview), ("inspect", inspect)):
        if on:
            return f"--bots of 2 or more does not mix with --{flag}"
    return None


def key_suffix(bots: int | None) -> str:
    """Appended to the build key: ``mclab runs`` never compares fleets with one bot."""
    return f"+bots={bots}" if bots and bots > 1 else ""


# --- the extra bots' start ---


def tool_stacks(inventory: dict[str, int]) -> list[dict]:
    """The tools in ``inventory`` as kit stacks: what an extra bot starts with. The
    building materials stay in the chests, shared."""
    return [
        {"item": item, "count": count}
        for item, count in sorted(inventory.items())
        if item.endswith(TOOL_SUFFIXES) or item in TOOL_ITEMS
    ]


def all_stacks(inventory: dict[str, int]) -> list[dict]:
    """Everything in ``inventory`` as kit stacks. A stage holds part of its materials
    in bot 1's hands, not the chests: an extra bot given tools alone finds a shortfall
    and goes gathering, so each one starts a stage with a copy of what bot 1 holds."""
    return [{"item": item, "count": count} for item, count in sorted(inventory.items())]


def footprint_columns(template: bp.Template, margin: int = 1) -> frozenset:
    """Every (x, z) column of the template's bounding box plus ``margin``: nobody
    spawns in the house (its floor is standable) or in its wall line."""
    xs = [p[0] for p in template.cells]
    zs = [p[2] for p in template.cells]
    return frozenset(
        (x, z)
        for x in range(min(xs) - margin, max(xs) + margin + 1)
        for z in range(min(zs) - margin, max(zs) + margin + 1)
    )


def spawn_cells(
    start: tuple,
    count: int,
    is_standable: Callable[[tuple], bool],
    *,
    reserved: Iterable = (),
    radius: int = SPAWN_RADIUS,
) -> list[tuple]:
    """``count`` standable feet cells beside ``start``, nearest first, each at least
    SPAWN_GAP from the start and from each other. ``reserved``: (x, z) columns to
    keep clear (chests, the footprint). A cell may be one block up or down from the
    start's level. RuntimeError when the ground gives too few."""
    x0, y0, z0 = start
    blocked = set(reserved)
    ring = sorted(
        (
            (dx, dz)
            for dx in range(-radius, radius + 1)
            for dz in range(-radius, radius + 1)
            if max(abs(dx), abs(dz)) >= SPAWN_GAP
        ),
        key=lambda d: (max(map(abs, d)), sum(map(abs, d)), d),
    )
    chosen: list[tuple] = []
    for dx, dz in ring:
        if len(chosen) == count:
            break
        x, z = x0 + dx, z0 + dz
        if (x, z) in blocked or any(
            max(abs(x - c[0]), abs(z - c[2])) < SPAWN_GAP for c in chosen
        ):
            continue
        for y in (y0, y0 + 1, y0 - 1):
            if is_standable((x, y, z)):
                chosen.append((x, y, z))
                break
    if len(chosen) < count:
        raise RuntimeError(
            f"only {len(chosen)} of {count} standable cells within {radius} blocks "
            f"of {list(start)}"
        )
    return chosen


@contextlib.contextmanager
def patient_admission(seconds: float = FLEET_SUBMIT_WAIT):
    """Let the map-admission queue back up this long before it counts as a gap."""
    from mclab import observation_worker

    before = observation_worker.SUBMIT_WAIT
    observation_worker.SUBMIT_WAIT = seconds
    try:
        yield
    finally:
        observation_worker.SUBMIT_WAIT = before


# --- one bot ---


@dataclass(eq=False)
class Bot:
    """One body of the fleet and everything its run leaves behind."""

    k: int  # 1 is the session the run opened; the rest are spawned beside it
    bridge: Any
    body: Any
    memory: Any
    folder: Path
    state: Any = None  # its own GatherState
    name: str | None = None
    report: Any = None  # the newest BuildReport its job published
    job: Any = None  # the JobReport, when build_job returned
    error: str | None = None
    traceback: str = ""
    cancelled: bool = False
    started: float | None = None
    ended: float | None = None
    relay: Callable[[Any, bool], None] | None = None  # bot 1's checkpoint recorder
    kept: float = field(default=-math.inf, repr=False)  # last keep-alive poll

    def note(self, report, final: bool) -> None:
        """``on_progress`` of this bot's job."""
        self.report = report
        if self.relay is not None:
            self.relay(report, final)


def failure_counts(failures: Iterable) -> dict[str, int]:
    """Build failures (cell, reason, stance, detail) by reason, most common first."""
    return dict(Counter(str(f[1]) for f in failures).most_common())


def wasted(counts: dict[str, int]) -> int:
    """Attempts that failed because the cell was already as wanted."""
    return sum(n for why, n in counts.items() if why in WASTED_REASONS)


def _build_report(bot: Bot):
    if bot.job is not None and bot.job.build is not None:
        return bot.job.build
    return bot.report


def _stop(bot: Bot, report) -> str:
    if bot.error is not None:
        return "crashed"
    if bot.cancelled:
        return "cancelled"
    if bot.job is not None and bot.job.build is None:
        return bot.job.stop or "unknown"
    return (report.stop if report is not None else "") or "unknown"


def bot_metrics(bot: Bot) -> dict:
    """What one bot did, from its job's report or, when the job never returned
    (a crash, a cancel), the last progress report it published."""
    report = _build_report(bot)
    counts = failure_counts(report.failures) if report is not None else {}
    long_stops = list(report.long_stops) if report is not None else []
    wall = (
        0.0
        if bot.started is None or bot.ended is None
        else round(bot.ended - bot.started, 1)
    )
    return {
        "bot": bot.k,
        "body": bot.name,
        "stop": _stop(bot, report),
        "job_stop": bot.job.stop if bot.job is not None else None,
        "stall_reason": report.stall_reason if report is not None else "",
        "ticks": dict(bot.job.ticks) if bot.job is not None else {},
        "wall_s": wall,
        "placed": len(report.placed) if report is not None else 0,
        "broken": len(report.broken) if report is not None else 0,
        "steps": report.steps if report is not None else 0,
        "failures": counts,
        "wasted": wasted(counts),
        "stalls": len(report.stalls) if report is not None else 0,
        "long_stops": len(long_stops),
        "slow_ops": sum(1 for s in long_stops if s.get("kind") == "slow_op"),
        "refills": len(bot.job.refills) if bot.job is not None else 0,
        "container_ops": sum(
            1 for row in (bot.body.log or ()) if row.get("op") == "container"
        ),
        "error": bot.error,
        "cancelled": bot.cancelled,
        **_supply(bot),
    }


def _supply(bot: Bot) -> dict:
    """Why a bot's materials phase ended as it did: the gather's failures and what
    the job was still short of. Without them a ``gather_failed`` says nothing."""
    job = bot.job
    gather = getattr(job, "gather", None)
    return {
        "gather_stop": getattr(gather, "stop", None),
        "gather_failures": [list(map(str, f)) for f in getattr(gather, "failures", ())],
        "shortfall": dict(getattr(job, "shortfall", None) or {}),
    }


def done_counts(bots: Iterable[Bot]) -> str:
    """Per-bot cells placed so far, for progress.json's detail."""
    return "bots placed " + "/".join(
        str(len(b.report.placed) if b.report is not None else 0) for b in bots
    )


def observe_world(
    bots: list[Bot], settle: Callable[[Bot], object]
) -> tuple[Bot | None, dict[int, str]]:
    """A fresh look at the world once every job has ended: bot 1's, or the next bot's
    when its map ended in a gap. ``settle(bot)`` waits for the sensor first. Returns
    the bot that saw it (None: nobody could) and why each earlier one could not."""
    errors: dict[int, str] = {}
    for bot in bots:
        try:
            settle(bot)
            bot.body.observe()
        except Exception as error:  # noqa: BLE001 - try the next bot
            errors[bot.k] = f"{type(error).__name__}: {error}"
            continue
        return bot, errors
    return None, errors


# --- rows and the fleet's summary ---


def bot_row(m: dict) -> dict:
    stop = m["stop"]
    detail = (
        f"{stop} placed={m.get('placed', 0)} broken={m.get('broken', 0)} "
        f"wasted={m.get('wasted', 0)} stalls={m.get('stalls', 0)}"
    )
    if m.get("stall_reason"):
        detail += f" ({m['stall_reason']})"
    if m.get("error"):
        detail += f" [{m['error']}]"
    return {
        "case": f"bot {m['bot']} job",
        "pass": stop not in FAILED_STOPS,
        "detail": detail,
    }


def _diff_text(diff: dict) -> str:
    return " ".join(
        f"{k}={diff.get(k, 0)}" for k in ("breaks", "places", "unknown", "uses")
    )


def world_rows(
    *, reached: bool, until: str | None, diff: dict, time_limit: float | None
) -> list[dict]:
    """The world's verdict, from a fresh look after every job ended."""
    target = "empty template diff" if until is None else f"{until} milestone"
    rows = [
        {
            "case": "world reached target",
            "pass": bool(reached),
            "detail": f"{target}: {_diff_text(diff)}",
        },
        {
            "case": "no unknown cells",
            "pass": not diff.get("unknown", 0),
            "detail": f"{diff.get('unknown', 0)} unknown",
        },
    ]
    if time_limit is not None:
        rows.append(
            {
                "case": "time limit",
                "pass": False,
                "detail": f"time_limit: {time_limit:g} min reached, jobs cancelled",
            }
        )
    return rows


def world_reached(until: str | None, template: bp.Template, world) -> bool | None:
    """Whether the world holds the target: the whole template (``until`` None), the
    structure, or the bands up to ``band_N``. None for ``site``: the cleared and
    level ground has no block signature, so the caller falls back on the bots' stops."""
    if until == "site":
        return None
    d = bp.diff(template, world)
    if until is None:
        return not (d.breaks or d.places or d.unknown or d.uses)
    if until == "structure":
        wrong = {
            *d.breaks,
            *d.unknown,
            *(p for p, _ in d.places),
            *(p for p, _ in d.uses),
        }
        return not any(bp.is_structure(template.cells[p]) for p in wrong)
    from mclab import build_checkpoint as ck
    from mclab.build_runner import _BandStages

    band = int(ck.BAND.fullmatch(until).group(1))
    stages = _BandStages(template)
    stages.finished(world)
    return stages.next > band


def multi_summary(
    metrics: list[dict],
    *,
    wall_s: float,
    diff: dict,
    reached: bool,
    time_limit: float | None,
) -> dict:
    """The fleet in one object (build.json ``multi``)."""
    failures: Counter[str] = Counter()
    for m in metrics:
        failures.update(m.get("failures", {}))
    return {
        "bots": len(metrics),
        "wall_s": round(wall_s, 1),
        "placed": sum(m["placed"] for m in metrics),
        "broken": sum(m["broken"] for m in metrics),
        "wasted": sum(m["wasted"] for m in metrics),
        "stalls": sum(m["stalls"] for m in metrics),
        "stopped": dict(Counter(m["stop"] for m in metrics).most_common()),
        "failures": dict(failures.most_common()),
        "world": {
            "reached": bool(reached),
            **{k: diff.get(k, 0) for k in ("breaks", "places", "unknown", "uses")},
        },
        "time_limit": time_limit is not None,
        "max_minutes": time_limit,
    }


# --- running every job at once ---


def run_jobs(
    bots: list[Bot],
    work: Callable[[Bot], Any],
    *,
    max_seconds: float | None = None,
    grace: float = 60.0,
    clock: Callable[[], float] = time.monotonic,
    poll: float = 0.5,
    keepalive: float = 1.0,
    on_tick: Callable[[list[Bot]], None] | None = None,
) -> bool:
    """Run ``work(bot)`` for every bot in its own thread and wait for all of them.

    Each bot's ``job`` (the return) or ``error`` is recorded on it; one bot's
    exception never reaches the others. At ``max_seconds`` every running job is
    cancelled through its bridge's ``cancel_check`` (they end ``cancelled``); one that
    has not stopped ``grace`` seconds later is abandoned with an error. Bots whose job
    has ended are polled every ``keepalive`` seconds so their bodies stay alive for
    the others' sake. Returns whether the time limit was hit."""
    stop = threading.Event()

    def check() -> None:
        if stop.is_set():
            raise Cancelled

    def target(bot: Bot) -> None:
        bot.started = clock()
        try:
            bot.job = work(bot)
        except Cancelled:
            bot.cancelled = True
        except Exception as error:  # noqa: BLE001 - recorded for this bot only
            bot.error = f"{type(error).__name__}: {error}"
            bot.traceback = traceback_module.format_exc()
        finally:
            bot.ended = clock()

    threads = [
        threading.Thread(target=target, args=(b,), name=f"bot-{b.k}", daemon=True)
        for b in bots
    ]
    for bot in bots:
        bot.bridge.cancel_check = check
    began = clock()
    timed_out, cancelled_at = False, 0.0
    try:
        for thread in threads:
            thread.start()
        while True:
            alive = [b for b, t in zip(bots, threads, strict=True) if t.is_alive()]
            if not alive:
                break
            now = clock()
            if on_tick is not None:
                on_tick(alive)
            for bot in bots:
                if bot not in alive and now - bot.kept >= keepalive:
                    bot.kept = now
                    try:
                        bot.bridge.state()
                    except (Exception, Cancelled) as error:  # noqa: BLE001
                        log.warning("bot %d keep-alive: %s", bot.k, error)
            if not timed_out and max_seconds is not None and now - began >= max_seconds:
                timed_out, cancelled_at = True, now
                stop.set()
            if timed_out and now - cancelled_at >= grace:
                for bot in alive:
                    bot.error = f"did not stop within {grace:g}s of the time limit"
                    bot.ended = now
                break
            threads[bots.index(alive[0])].join(poll)
    except BaseException:
        stop.set()  # an interrupt: let the jobs end before it propagates
        raise
    finally:
        for thread in threads:
            if not thread.is_alive():
                thread.join()
        for bot in bots:
            bot.bridge.cancel_check = None
    return timed_out


# --- files ---


def write_bot_files(bots: Iterable[Bot]) -> None:
    """Each extra bot's op log beside its events: ``bot-K/ops.json`` (bot 1's is in
    build.json). A crash's traceback goes to ``bot-K/error.txt``."""
    import json

    for bot in bots:
        if bot.k == 1:
            continue
        bot.folder.mkdir(parents=True, exist_ok=True)
        (bot.folder / "ops.json").write_text(
            json.dumps(bot.body.log, indent=1), encoding="utf-8"
        )
        if bot.traceback:
            (bot.folder / "error.txt").write_text(bot.traceback, encoding="utf-8")
