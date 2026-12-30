"""Lab transport and evidence for a build owned by the Java job hub."""

import time
from collections import Counter

from mclab import build_checkpoint as ck
from mclab import jobs_client

PHASES = ("site", "structure", "details")
STAGES = {"site": "site_ready", "structure": "structure_done"}
LABELS = {
    "site": "site prep",
    "structure": "placing",
    "details": "placing details",
    "cleanup": "cleanup",
    "done": "done",
}
# A creative build is one job from first block to last (job kind creative_build).
CREATIVE = "creative"


def job_id(bridge, phase: str) -> str:
    """The id of the run's job for one phase."""
    return f"{bridge.episode_id}-{phase}"


def release(bridge) -> list[str]:
    """Lets go of the builds this run finished (a finished build's cells stay owned
    until released): the run's arena is wiped after it, and the next run builds there
    again. The ids released; a phase that kept nothing is skipped."""
    released = []
    for phase in (*PHASES, CREATIVE):
        try:
            jobs_client.release_job(bridge, job_id(bridge, phase))
        except jobs_client.JobError as error:
            if error.reason != "no_kept_job":
                raise
            continue
        released.append(job_id(bridge, phase))
    return released


TIMING_KEYS = {
    "site": "clearing_and_site_prep",
    "structure": "building_structure",
    "details": "placing_details",
    CREATIVE: "building_creative",
}


def phases(restored: dict | None, until: str | None) -> tuple[str, ...]:
    start = 0
    if restored:
        stage = restored.get("stage")
        phase = restored.get("phase")
        if stage == "structure_done" or phase in ("details", "cleanup", "done"):
            start = 2
        elif (stage and ck.is_stage(stage)) or phase == "structure" or phase is None:
            # A version-1 checkpoint (no phase) was taken after site prep.
            start = 1
    end = PHASES.index(until) + 1 if until else len(PHASES)
    if start >= end:
        raise ValueError("The checkpoint already reached the requested milestone")
    return PHASES[start:end]


def scaffold_cells(snapshot: dict) -> list[list[int]]:
    return [
        list(map(int, row["cell"].split(","))) for row in snapshot.get("scaffolds", [])
    ]


def passed(phase: str, snapshot: dict) -> bool:
    if snapshot["status"] != "DONE":
        return False
    state = snapshot["state"]
    if phase in STAGES:
        return STAGES[phase] in state.get("milestones", {})
    counts = state.get("counts", {})
    # A block that takes a special item nobody has is left for the owner, not missed.
    return (
        state.get("stop") == "done"
        and counts.get("wrong") == counts.get("unknown") == 0
        and counts.get("missing") == counts.get("left_out", 0)
    )


def checkpoint(bridge, bodies, chests, box, metadata, snapshot, *, stage=None):
    scaffolds = scaffold_cells(snapshot)
    standing = snapshot.get("scaffolds_count", len(scaffolds))
    if stage and standing != len(scaffolds):
        # A resumed job would never take the missing ones down.
        raise RuntimeError(
            f"Cannot save {stage}: {len(scaffolds)} of {standing} scaffolds listed"
        )
    low, high = box
    expanded = [
        [
            min(low[i], *(cell[i] for cell in scaffolds)) if scaffolds else low[i]
            for i in range(3)
        ],
        [
            max(high[i], *(cell[i] for cell in scaffolds)) if scaffolds else high[i]
            for i in range(3)
        ],
    ]
    station = snapshot.get("crafting_table")
    furnaces = snapshot.get("furnaces", [])
    extra = [*chests, *([station] if station else []), *furnaces]
    dump = jobs_client.region_dump(bridge, expanded, containers=extra)
    if stage and dump["unloaded"]:
        raise RuntimeError(f"Cannot save {stage}: {dump['unloaded']} unloaded cells")
    return {
        **metadata,
        "version": ck.VERSION,
        "stage": stage,
        "phase": snapshot.get("phase"),
        "stop": snapshot.get("stop"),
        "inventory": bodies[0].inventory(),
        "crew_inventories": [body.inventory() for body in bodies[1:]],
        "cells": dump["cells"],
        "containers": dump["containers"],
        "scaffolds": scaffolds,
        "crafting_table": station,
        "furnaces": furnaces,
        "unloaded": dump["unloaded"],
    }


def watch(bridge, job_id: str, progress, *, deadline=None, meddle=None) -> dict:
    """Read snapshots and keep the lab session alive while its job runs. ``meddle`` is
    called with each state of the running job (build_disturb)."""
    while True:
        bridge.state()
        snapshot = jobs_client.job_snapshot(bridge, job_id)
        state = snapshot["state"]
        phase = state.get("phase")
        bodies = state.get("bodies", {})
        progress.write(
            stage=LABELS.get(phase, phase),
            done=state.get("done"),
            total=state.get("total"),
            detail=" | ".join(
                f"{name} {row.get('task') or row['state']}"
                for name, row in bodies.items()
            ),
        )
        if snapshot["status"] != "RUNNING":
            return snapshot
        if deadline is not None and time.monotonic() >= deadline:
            jobs_client.cancel_job(bridge, job_id, "time_limit")
            snapshot = jobs_client.job_snapshot(bridge, job_id)
            return {**snapshot, "state": {**snapshot["state"], "stop": "time_limit"}}
        if meddle is not None:
            meddle(state)
        time.sleep(0.25)


def report(
    runs: dict,
    timings: dict,
    argv: list[str],
    *,
    setup_s: float | None = None,
    teardown_s: float | None = None,
) -> dict:
    """Preserve the lab digest's summary fields alongside the job evidence."""
    last = next(reversed(runs.values()))
    state = last["state"]
    counts = state.get("counts", {})
    failures: Counter = Counter()
    fleet: dict[str, dict] = {}
    counters = (
        "placed",
        "broken",
        "walk_ticks",
        "idle_ticks",
        "fetch_ticks",
        "fetches",
        "empty_fetches",
        "stalls",
    )
    for run in runs.values():
        for body, row in run["state"].get("bodies", {}).items():
            cumulative = fleet.setdefault(
                body, {"body": body, **dict.fromkeys(counters, 0)}
            )
            for key in counters:
                cumulative[key] += row.get(key, 0)
            failures.update(row.get("failed", {}))
    phases_s = {}
    if setup_s is not None:
        phases_s["setup_arena"] = round(setup_s, 2)
    for key, value in timings.items():
        phases_s[TIMING_KEYS[key]] = round(value, 2)
    if teardown_s is not None:
        phases_s["teardown_arena"] = round(teardown_s, 2)
    return {
        "argv": argv,
        "driver": "java",
        "job_stop": state.get("stop"),
        "stop": state.get("stop"),
        "phases_s": phases_s,
        "job_duration_s": round(sum(timings.values()), 2),
        "ticks": {
            key: value["state"].get("elapsed_ticks", 0) for key, value in runs.items()
        },
        "site": {
            "stop": "ready"
            if "site_ready"
            in runs.get("site", {}).get("state", {}).get("milestones", {})
            else None
        },
        "counts": {**counts, "placed": state.get("done"), "total": state.get("total")},
        "final_diff": {
            "breaks": counts.get("wrong"),
            "places": counts.get("missing"),
            "unknown": counts.get("unknown"),
        },
        "shortfall": state.get("shortfall", {}),
        "special_items": state.get("special_items", {}),
        "special_left": state.get("special_left", []),
        "animals": state.get("animals", 0),
        "animals_left": state.get("animals_left", []),
        "site_blocked": state.get("site_blocked", []),
        "stall_reason": state.get("stall_reason"),
        "long_stops": [
            stop for run in runs.values() for stop in run["state"].get("long_stops", [])
        ],
        "failure_summary": {"build_by_reason": dict(failures)},
        "bots": list(fleet.values()),
        "java_jobs": runs,
    }
