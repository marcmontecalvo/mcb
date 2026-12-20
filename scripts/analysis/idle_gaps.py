"""Independent "the bot stood still" detector. Does not read the STALL watchdog.

    python scripts/analysis/idle_gaps.py RUN_DIR [RUN_DIR ...] [--min-seconds 5.0] [--move 0.5] [--json]

Data: events.jsonl[.gz] holds a server_event/policy_sample for every game tick
(body position, ~20 Hz) stamped with monotonic_ns (receive time, ~0.1 s steps).
A window is a maximal stretch of wall time >= --min-seconds in which every
sample stays < --move blocks (3D) from the window's first sample. It is EXEMPT
only if the longest stretch NOT covered by evidence of allowed activity is
shorter than --min-seconds. Evidence (wall time):
  break  : dig_packet START_DESTROY_BLOCK until block_broken / STOP_DESTROY_BLOCK /
           break_block_done|failed for that block, or a later START elsewhere (cap 10 s)
  place  : place_block_done, or growth of step_progress.placed_positions; +-0.5 s each (chained if < 1 s apart)
  craft  : craft/furnace request received until its *_done / *_failed (same request_sequence)
  heal   : a walk waiting for health: from walk_healing until the body's next plan_accepted /
           walk_finished / goto_done / goto_failed; each walk_healing covers at most 6 s past
           itself (the walk re-reports every 100 ticks), so a wait that stops reporting is not excused
  others : bounded actions (attack_entity, eat, drop_wait, smelt_wait, and a container
           transfer that moved items), capped per kind
  furnace_cooking : a job's declared wait for the body's own smelt (job_wait, a shared job
           event naming its body): from the declaration to its end tick (or the next
           declaration), only when that body collects from a furnace (furnace_done with
           `collected`) by end + 40 ticks, or declares the same wait again and keeps that one
  share_done : a team job's word (job_wait, no end) that the body it names holds its share and
           has nothing to take over while another is at work: only if a job_joined names another
           body; until that body's first later walk, plan, break, place, craft or job_wait, or the
           job's job_ended, or until every other joined body has declared its own share_done or
           is gone (job_body_gone)
A body counts as having active work when its own client asked for some (any request
but spawn/despawn/stop/heartbeat/kit), a course started, or a job_joined names it (a
team job another body's client started; read by data.body, in any body's log). A body
whose only work is that join is active from its first join until its job ends or it
leaves it (job_ended / job_left, matched by job_id); its standstills inside that span are
judged like any body's, by its own evidence, and neither before the join nor after the
end is judged. A job that never ends in the log leaves the body's own end.
Thinking, planning, map uploads, rejected routes, retries are never evidence.
A hole between samples shorter than --min-seconds is bridged (the body counts as
standing still across it); a hole that long or longer is "unknown" and cuts windows.
Exit code 1 if any VIOLATION.
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from bisect import bisect_left, bisect_right
from collections import Counter
from pathlib import Path

from mclab import event_log

PARSE = {
    "server_event",
    "observation",
    "request",
    "job_started",
    "job_finished",
    "controller_error",
    "native_route_edge_rejected",
    "native_route_finished",
    "native_step_confirmed",
    "python_silence",
    "python_silence_end",
    "gather_note",
}
NOISE = {
    "route_progress",
    "planner_map_accepted",
    "route_policy_accepted",
    "req:planner_map",
    "req:route_policy",
    "dig_packet",
    "step_progress",
    "req:cancel_plan",
    "req:cancel_route",
    "plan_accepted",
    "plan_finished",
    "route_prefetch_started",
    "route_prefetch_adopted",
    "route_prefetch_dropped",
    "plan_cancelled",
    "route_cancelled",
    "route_accepted",
    "req:plan_route",
    "req:follow_route",
    "planner_request_accepted",
    "req:planner_request",
}
COUNTED = (
    "req:planner_request",
    "req:plan_route",
    "req:planner_map",
    "req:route_policy",
    "native_route_edge_rejected",
    "rejected",
    "route_cancelled",
    "route_stopped",
    "break_block_failed",
    "place_block_failed",
    "controller_error",
)
# Seconds one action may cover. A container op counts only if it moved items.
ACTION_CAP = {"attack_entity": 5.0, "eat": 2.5, "container": 2.5}
ACTION_DONE = {f"{op}_done" for op in ACTION_CAP}
ACTION_FAILED = {f"{op}_failed" for op in ACTION_CAP}
END_EVENTS = ("stopped", "despawned", "course_episode_complete")
PLACE_PAD, BREAK_CAP, SPARSE_TICKS, SPARSE_WALL = 0.5, 10.0, 5, 1.0
# Healing.REPORT_EVERY (100 ticks) plus a second of slack: how far one walk_healing reaches.
HEAL_COVER = 100 / 20 + 1.0
# The walk planning again, or ending, ends its wait for health.
HEAL_END = ("plan_accepted", "walk_finished", "goto_done", "goto_failed")
# The declared job wait with an end that is excused, and how many ticks past its end the collect may come.
FURNACE_WAIT, FURNACE_COLLECT_TICKS = "furnace_cooking", 40
# A body of a team job with its share done and nothing to take over: it may stand until it works again.
SHARE_DONE = "share_done"
# The body's own events that show it at work again: walks, plans, breaks, places, crafts.
WORK_SIGNS = (
    "walk_",
    "goto_",
    "plan_",
    "route_",
    "native_route_",
    "req:plan_route",
    "req:follow_route",
    "req:planner_request",
    "dig_packet",
    "block_broken",
    "break_block_",
    "place_block_",
    "craft_",
    "furnace_",
    "req:break_block",
    "req:place_block",
    "req:craft",
    "req:furnace",
)
PEER_SIGN_KINDS = tuple(
    s.removeprefix("req:") if s.startswith("req:") else s + "%" for s in WORK_SIGNS
)


def short(d: dict) -> str:
    keys = (
        "op",
        "gather",
        "item",
        "why",
        "pos",
        "position",
        "blocker",
        "reason",
        "status",
        "recipe",
        "state",
        "start",
        "goal",
        "target",
        "source",
        "error",
        "duration_s",
        "stack",
    )
    return " ".join(f"{k}={json.dumps(d[k])[:60]}" for k in keys if k in d)[:150]


def _tick_at(b, w):
    """The body's tick at wall time ``w``: inside the span of the merged row read last,
    the tick its reports had reached by then (they come about once a tick), else the
    last tick read. A marker logged while a still body's reports were being merged
    happened before that row's last report (run 20261220T050251272720Z took tick 554
    for a job_started 2.9 s earlier)."""
    span = b.get("span")
    if span is not None:
        tick0, w0, tick1, w1 = span
        if w0 <= w < w1:
            return tick0 + (tick1 - tick0) * (w - w0) / (w1 - w0)
    return b["last_tick"]


def _append_sample(b, e, tick, pos, rf, sf, pref):
    """Record a sample, expanding repeat-merged rows into checkpoints at most 0.5 s and
    SPARSE_TICKS apart: the row says the body reported this same state all along."""
    w0 = e["monotonic_ns"] / 1e9
    seen = event_log.seen_ns(e)
    w1 = seen / 1e9 if isinstance(seen, int) else w0
    last_tick = event_log.seen_tick(e)
    repeats = e.get("repeats", 1)
    b["samples"].append((tick, w0, pos, rf, sf, pref))
    b["span"] = None
    if w1 > w0 or (isinstance(last_tick, (int, float)) and last_tick > tick):
        t1 = last_tick if isinstance(last_tick, (int, float)) else tick + (w1 - w0) * 20
        steps = max(
            1,
            math.ceil((w1 - w0) / (SPARSE_WALL * 0.5)),
            math.ceil((t1 - tick) / SPARSE_TICKS),
        )
        if w1 > w0:
            b["span"] = (tick, w0, t1, w1)
        for i in range(1, steps + 1):
            if i == steps:
                ti, wi = t1, w1
            else:
                frac = i / steps
                ti = tick + (t1 - tick) * frac
                wi = w0 + (w1 - w0) * frac
            b["samples"].append((ti, wi, pos, rf, sf, pref))
        b["last_tick"] = t1
        if (
            pref == 1
            and repeats > 1
            and type(tick) is int
            and type(t1) is int
            and t1 > tick
        ):
            b["still_spans"].append((tick, t1, repeats - 1))
    else:
        b["last_tick"] = tick


def load_peer_signs(path: Path) -> dict[str, list[tuple[object, float, float]]]:
    """(launch, tick, wall) of work signs in sibling bot dirs, keyed by body_id."""
    resolved = event_log.resolve(path)
    base = resolved.parent.resolve()
    root = (
        base.parent
        if base.name.startswith("bot-") and event_log.locate(base.parent) is not None
        else base
    )
    if not root.is_dir():
        return {}
    peers = [root] + sorted(
        d for d in root.iterdir() if d.is_dir() and d.name.startswith("bot-")
    )
    peer_signs: dict[str, list[tuple[object, float, float]]] = {}
    for d in peers:
        if d.resolve() == base or event_log.locate(d) is None:
            continue
        last_tick: dict[tuple[object, object], float] = {}
        for e in event_log.records(
            d, types=["server_event", "request"], kind_like=PEER_SIGN_KINDS
        ):
            body_id = e.get("body_id")
            if body_id is None:
                continue
            p = e.get("payload") or {}
            launch = e.get("launch_id") or p.get("launch_id")
            w = e["monotonic_ns"] / 1e9
            t = e["type"]
            if t == "server_event":
                k = p.get("type") or ""
                tick = p.get("tick")
                if isinstance(tick, (int, float)):
                    last_tick[(body_id, launch)] = tick
                if k.startswith(WORK_SIGNS) and isinstance(tick, (int, float)):
                    peer_signs.setdefault(body_id, []).append((launch, tick, w))
            elif t == "request":
                k = "req:" + (p.get("op") or "")
                if k.startswith(WORK_SIGNS):
                    tick = e.get("tick")
                    if not isinstance(tick, (int, float)):
                        tick = last_tick.get((body_id, launch))
                    if isinstance(tick, (int, float)):
                        peer_signs.setdefault(body_id, []).append((launch, tick, w))
    return peer_signs


def load(path: Path) -> dict:
    """-> {body_id: dict(samples, events, ready, end, craft, breaks, places, heals)}; wall in seconds."""
    bodies: dict = {}
    launches: dict = {}
    # (launch, body named, tick, reason, end) -> first wall seen: every bridge records a job event
    job_waits: dict = {}
    jobs_ended: dict = {}  # (launch, tick) -> first wall seen
    gone: dict = {}  # (launch, body) -> first wall a job lost the body
    # (launch, body named): a job_joined names the body the server added to a job, whichever
    # body's client started it and whichever body's log records it
    joined: set = set()
    # (launch, body, job_id) -> (tick, first wall seen) of the body joining / leaving that job;
    # (launch, job_id) -> the same for the job's end. Each is recorded in every body's log.
    joins: dict = {}
    lefts: dict = {}
    job_ends: dict = {}
    for e in event_log.records(path, types=sorted(PARSE)):
        identity = (e.get("run_id"), e.get("episode_id"), e.get("body_id"))
        launch = e.get("launch_id") or (e.get("payload") or {}).get("launch_id")
        previous, generation = launches.get(identity, (None, 0))
        if launch is not None and previous is not None and launch != previous:
            generation += 1
        launches[identity] = (launch or previous, generation)
        b = bodies.setdefault(
            (*identity, generation),
            dict(
                samples=[],
                still_spans=[],
                events=[],
                ready=None,
                course_started=False,
                end=None,
                ready_wall=None,
                end_wall=None,
                active_request=False,
                open_craft={},
                craft=[],
                open_actions={},
                actions=[],
                open_smelt=None,
                breaks=[],
                places=[],
                heals=[],
                open_heal=None,
                seq_op={},
                last_tick=0,
                span=None,  # (tick, wall, last tick, last wall) of the merged row read last
                placed_n=0,
                open_break=None,
                collects=[],
                launch=None,
            ),
        )
        b["launch"] = launch or b["launch"]
        w, p, t = e["monotonic_ns"] / 1e9, e["payload"], e["type"]
        if t == "observation":
            bd, tick = p.get("body") or {}, p.get("tick")
            if bd.get("position") and isinstance(tick, (int, float)):
                _append_sample(
                    b,
                    e,
                    tick,
                    tuple(bd["position"]),
                    (p.get("route_follower") or {}).get("state"),
                    (p.get("step_follower") or {}).get("state"),
                    0,
                )
            continue
        if t == "request":
            op = p.get("op")
            if op not in (None, "spawn", "despawn", "stop", "heartbeat", "kit"):
                b["active_request"] = True
            b["seq_op"][p.get("sequence")] = op
            if op != "heartbeat":
                b["events"].append((w, _tick_at(b, w), "req:" + op, short(p)))
            continue
        if t != "server_event":
            if t == "job_started":
                # the harness finished setting the world up: the body's window starts here
                b["ready"], b["ready_wall"] = _tick_at(b, w), w
            if t == "job_finished" and b["end"] is None:
                b["end"], b["end_wall"] = _tick_at(b, w), w
            if (
                t == "gather_note"
                and p.get("gather") == "drop_wait"
                and isinstance(p.get("ticks"), (int, float))
                and 0 < p["ticks"] <= 200
            ):
                # collect_drops waits in place for items to fall: bounded active work
                b["actions"].append((w, w + p["ticks"] / 20 + 0.5, "drop_wait"))
            if (
                t == "gather_note"
                and p.get("gather") == "smelt_wait"
                and isinstance(p.get("ticks"), (int, float))
                and 0 < p["ticks"] <= 200
                and p.get("why")
            ):
                b["open_smelt"] = (w, _tick_at(b, w), int(p["ticks"]))
            b["events"].append((w, _tick_at(b, w), t, short(p)))
            continue
        k, d = p["type"], p.get("data", {})
        tick = p["tick"] if "tick" in p else _tick_at(b, w)
        b["last_tick"] = tick
        if k == "policy_sample":
            bd = d.get("body", {})
            if bd.get("position"):
                _append_sample(
                    b,
                    e,
                    tick,
                    tuple(bd["position"]),
                    (d.get("route_follower") or {}).get("state"),
                    (d.get("step_follower") or {}).get("state"),
                    1,  # prefer the policy sample when both report a tick
                )
            continue
        if k == "received":
            op, rs = d.get("op"), d.get("request_sequence")
            if op in ("craft", "furnace"):
                b["open_craft"][rs] = (w, op)
            if op in ACTION_CAP:
                b["open_actions"][rs] = (w, tick, op)
            continue
        if k == "course_started" and not b["course_started"]:
            b["ready"] = tick
            b["ready_wall"] = w
            b["course_started"] = True
        if k == "course_started":
            b["active_request"] = True
        if k == "body_state" and d.get("state") == "ready" and b["ready"] is None:
            b["ready"] = tick
            b["ready_wall"] = w
        if k in END_EVENTS and b["end"] is None:
            b["end"] = tick
            b["end_wall"] = w
        rs = d.get("request_sequence")
        if rs in b["open_actions"] and k in ACTION_DONE:
            w0, tick0, op = b["open_actions"].pop(rs)
            moved = op != "container" or any(
                m.get("count", 0) > 0 for m in d.get("moved") or []
            )
            if k == op + "_done" and moved and isinstance(tick, (int, float)):
                # the server moves a chest's items within the tick it answers in
                ticks = max(tick - tick0, 1) if op == "container" else tick - tick0
                duration = max(0, min(w - w0, ticks / 20, ACTION_CAP[op]))
                b["actions"].append((w0, w0 + duration, op))
        elif rs in b["open_actions"] and k in ACTION_FAILED:
            b["open_actions"].pop(rs)
        if k == "furnace_done" and b["open_smelt"] is not None:
            w0, tick0, wait_ticks = b["open_smelt"]
            b["open_smelt"] = None
            if (
                isinstance(tick, (int, float))
                and 0 <= tick - tick0 <= wait_ticks + 40
                and w - w0 <= wait_ticks / 20 + 2.5
            ):
                duration = max(
                    0, min(w - w0, (tick - tick0) / 20, wait_ticks / 20 + 0.5, 10.5)
                )
                b["actions"].append((w0, w0 + duration, "smelt_wait"))
        elif k == "furnace_failed":
            b["open_smelt"] = None
        if k == "furnace_done" and "collected" in d and isinstance(tick, (int, float)):
            b["collects"].append(tick)
        end = d.get("end")
        if (
            k == "job_wait"
            and isinstance(tick, (int, float))
            and (end is None or isinstance(end, (int, float)))
        ):
            key = (p.get("launch_id"), d.get("body"), tick, d.get("reason"), end)
            job_waits[key] = min(w, job_waits.get(key, w))
        if k == "job_joined" and d.get("body") is not None:
            joined.add((p.get("launch_id"), d["body"]))
            if isinstance(tick, (int, float)):
                first_seen(
                    joins, (p.get("launch_id"), d["body"], d.get("job_id")), tick, w
                )
        if (
            k == "job_left"
            and d.get("body") is not None
            and isinstance(tick, (int, float))
        ):
            # the body left this job (a gone body leaves it too): it works for it no more
            first_seen(lefts, (p.get("launch_id"), d["body"], d.get("job_id")), tick, w)
        if k == "job_ended" and isinstance(tick, (int, float)):
            first_seen(job_ends, (p.get("launch_id"), d.get("job_id")), tick, w)
        if k == "job_body_gone" and d.get("body") is not None:
            key = (p.get("launch_id"), d["body"])
            gone[key] = min(w, gone.get(key, w))
        if k == "job_ended" and isinstance(tick, (int, float)):
            key = (p.get("launch_id"), tick)
            jobs_ended[key] = min(w, jobs_ended.get(key, w))
        if rs in b["open_craft"] and k.split("_")[-1] in ("done", "failed"):
            w0, op = b["open_craft"].pop(rs)
            b["craft"].append((w0, w, op))
        pos = d.get("position") or d.get("pos")
        if k == "dig_packet" and d.get("action") == "START_DESTROY_BLOCK":
            ob = b["open_break"]
            if ob and ob[1] != d.get("position"):
                b["breaks"].append((ob[0], w))
            b["open_break"] = (w, d.get("position"))
        elif b["open_break"] and (
            (k in ("block_broken", "break_block_done") and pos == b["open_break"][1])
            or (
                k == "dig_packet"
                and d.get("action") == "STOP_DESTROY_BLOCK"
                and pos == b["open_break"][1]
            )
            or k == "break_block_failed"
        ):
            b["breaks"].append((b["open_break"][0], w))
            b["open_break"] = None
        heal = b["open_heal"]  # (opened at, latest walk_healing)
        if k == "walk_healing":
            if heal is not None and w - heal[1] > HEAL_COVER:
                # the reports stopped for a while: only the reach of the last one counts
                b["heals"].append((heal[0], heal[1] + HEAL_COVER))
                heal = None
            b["open_heal"] = (w if heal is None else heal[0], w)
        elif k in HEAL_END and heal is not None:
            b["heals"].append((heal[0], min(w, heal[1] + HEAL_COVER)))
            b["open_heal"] = None
        if k == "place_block_done":
            b["places"].append(w)
        elif k == "step_progress":
            n = len(d.get("placed_positions") or [])
            if n > b["placed_n"]:
                b["places"].append(w)
            b["placed_n"] = n
        b["events"].append((w, tick, k, short(d)))
    for b in bodies.values():
        if b["open_break"]:
            b["breaks"].append((b["open_break"][0], b["open_break"][0] + BREAK_CAP))
        b["breaks"] = [(a, min(z, a + BREAK_CAP)) for a, z in b["breaks"]]
        if b[
            "open_heal"
        ]:  # still waiting when the log ends: covered as far as the last report reaches
            b["heals"].append((b["open_heal"][0], b["open_heal"][1] + HEAL_COVER))
        for w0, op in b[
            "open_craft"
        ].values():  # never finished: covers until run end only
            b["craft"].append((w0, w0, op))
        # Only collapse records within the same stream, tick and wall time.
        # Later observations of a frozen tick still carry coverage evidence.
        by_tick_and_time = {}
        for sample in b["samples"]:
            key = (*sample[:2], sample[5])
            old = by_tick_and_time.get(key)
            if old is None or sample[5] > old[5]:
                by_tick_and_time[key] = sample
        b["samples"] = sorted(
            by_tick_and_time.values(), key=lambda s: (s[0], s[1], s[5])
        )
        b["events"].sort(key=lambda x: x[0])
    streams = {}
    for (*_, body_id, _generation), b in bodies.items():
        streams.setdefault(body_id, []).append(b)
    peer_signs = load_peer_signs(path)
    for (*_, body_id, _generation), b in bodies.items():

        def ours(launch, b=b):
            return None in (launch, b["launch"]) or launch == b["launch"]

        if any(body == body_id and ours(launch) for launch, body in joined):
            # a job the server put this body in is its work, though its own client asked for none
            if not b["active_request"]:
                # and only while it is in the job: its own evidence is judged inside that span
                clip_to_jobs(
                    b,
                    [
                        (at, left_or_end(lefts, job_ends, launch, body, job))
                        for (launch, body, job), at in joins.items()
                        if body == body_id and ours(launch)
                    ],
                )
            b["active_request"] = True

        own = sorted(
            (tick, w, reason, end)
            for (launch, body, tick, reason, end), w in job_waits.items()
            if body == body_id and ours(launch)
        )
        ended = sorted(
            (tick, w) for (launch, tick), w in jobs_ended.items() if ours(launch)
        )
        b["actions"] += furnace_waits(b, [x for x in own if x[3] is not None])
        b["actions"] += share_waits(
            b,
            own,
            ended,
            others_done(
                body_id, ours, job_waits, joined, gone, streams, ended, peer_signs
            ),
        )
    return bodies


def first_seen(table, key, tick, w):
    """Record the earliest (tick, wall) seen for ``key``: every bridge logs a job event."""
    table[key] = min(table.get(key, (tick, w)), (tick, w))


def left_or_end(lefts, job_ends, launch, body, job):
    """(tick, wall) at which ``body`` stopped working for ``job``: it left, or the job ended,
    whichever came first; None if neither is in the log."""
    seen = [
        x for x in (lefts.get((launch, body, job)), job_ends.get((launch, job))) if x
    ]
    return min(seen, default=None)


def clip_to_jobs(b, spans):
    """Cut the active interval of a body whose only work is the jobs it joined to them.

    ``spans``: for each job joined, ((tick, wall) of the join, (tick, wall) of its leaving or
    end, or None). The body is active from its first join to the last of those ends, never
    beyond its own start and end; one job that never ends in the log leaves its own end.
    """
    start = min(at for at, _ in spans)
    if b["ready"] is None or start[0] > b["ready"]:
        b["ready"], b["ready_wall"] = start
    if all(end for _, end in spans):
        end = max(end for _, end in spans)
        if b["end"] is None or end[0] < b["end"]:
            b["end"], b["end_wall"] = end


def work_signs(streams, waits):
    """(tick, wall) of a body's signs of work: a walk, plan, break, place or craft in its
    own streams (``bodies`` entries), and each of its job_wait declarations (tick, wall, ...)."""
    return [
        (tick, w)
        for b in streams
        for w, tick, k, _ in b["events"]
        if k.startswith(WORK_SIGNS) and isinstance(tick, (int, float))
    ] + [(tick, w) for tick, w, *_ in waits]


def furnace_waits(b, waits):
    """(wall from, wall to, kind) of the body's declared furnace waits it kept its word on.

    ``waits``: the body's job_wait declarations as (tick, wall, reason, end), in tick order.
    A wait is kept when, by its end + FURNACE_COLLECT_TICKS, the body collects from a furnace
    or declares the furnace wait again (a re-decision with a nearer end) and keeps that one.
    It covers its declaration to its end tick's first sample, cut at the next declaration.
    """
    ticks = [s[0] for s in b["samples"]]
    out, next_kept = [], False
    for i in range(len(waits) - 1, -1, -1):
        tick, w, reason, end = waits[i]
        after = waits[i + 1] if i + 1 < len(waits) else None
        by = end + FURNACE_COLLECT_TICKS
        kept = reason == FURNACE_WAIT and (
            any(tick <= c <= by for c in b["collects"])
            or (after is not None and next_kept and after[0] <= by)
        )
        next_kept = kept
        if not kept:
            continue
        k = bisect_left(ticks, end)
        until = b["samples"][k][1] if k < len(ticks) else w + (end - tick) / 20
        if after is not None:
            until = min(until, after[1])
        out.append((w, max(w, until), FURNACE_WAIT))
    return out


def others_done(
    body_id, ours, job_waits, joined, gone, streams, ended=(), peer_signs=None
):
    """(bodies, their done spans) of the job's other bodies, for ``share_waits``.

    A body is done from each ``share_done`` it declares until its first later sign of work
    (takeOver can hand a settled body more) or an ending of that job, whichever comes first,
    and for good once the job loses it. Its spans are merged (wall from, wall to) pairs; the
    job's ``share_done`` is re-declared on every settle, so only a declaration with no later
    work or job end counts as done for the rest of the run.
    """
    others = {body for launch, body in joined if body != body_id and ours(launch)}
    spans = []
    for other in others:
        waits = sorted(
            (tick, w, reason, end)
            for (launch, body, tick, reason, end), w in job_waits.items()
            if body == other and ours(launch)
        )
        signs = work_signs(
            [s for s in streams.get(other, ()) if ours(s["launch"])], waits
        ) + [
            (tick, w)
            for launch, tick, w in (peer_signs or {}).get(other, ())
            if ours(launch)
        ]
        done = [
            (
                w,
                max(
                    w,
                    min(
                        [x for t, x in signs if t > tick]
                        + [x for t, x in ended if t >= tick],
                        default=math.inf,
                    ),
                ),
            )
            for tick, w, reason, end in waits
            if reason == SHARE_DONE and end is None
        ] + [
            (w, math.inf)
            for (launch, body), w in gone.items()
            if body == other and ours(launch)
        ]
        spans.append(merge(done))
    return others, spans


def all_done_from(spans, w):
    """The first wall at or after ``w`` at which every body is in one of its done ``spans``
    (one merged list per body), or None if that never happens."""
    common = [(w, math.inf)]
    for body in spans:
        common = [
            (max(a, c), min(z, d))
            for a, z in common
            for c, d in body
            if max(a, c) < min(z, d)
        ]
    return min((a for a, _ in common), default=None)


def share_waits(b, waits, ended, others):
    """(wall from, wall to, kind) of the body's ``share_done`` declarations.

    ``waits``: the body's job_wait declarations as (tick, wall, reason, end), in tick order;
    ``ended``: its launch's job_ended as (tick, wall). One covers its declaration until the
    body's first later sign of work (a walk, plan, break, place or craft of its own, or its
    next declaration) or the job's end, whichever comes first; with neither, to its last sample.
    The word is true only while another body of the job is still at work: with no other body
    recorded it excuses nothing, and it ends at the first moment from its declaration on at
    which ``others`` (their bodies, their done spans from ``others_done``) are all done.
    """
    bodies, spans = others
    if not bodies:
        return []
    signs = work_signs([b], waits)
    last = max((s[1] for s in b["samples"]), default=None)
    out = []
    for tick, w, reason, end in waits:
        if reason != SHARE_DONE or end is not None:
            continue
        later = [x for t, x in signs if t > tick] + [x for t, x in ended if t >= tick]
        until = min(later, default=w if last is None else last)
        all_done = all_done_from(spans, w)
        if all_done is not None:
            until = min(until, all_done)
        out.append((w, max(w, until), SHARE_DONE))
    return out


def find_windows(samples, min_s, move):
    """Find non-contained anchored windows, flagging gaps and bounded work."""
    out, n = [], len(samples)
    # A hole shorter than the limit is bridged: the body is taken as standing still
    # across it, so it can lengthen a standstill but not hide one. Only a hole as
    # long as the limit itself cannot be judged.
    hole = max(min_s, SPARSE_WALL)
    unknown = [
        (a[1], b[1], a[0], b[0])
        for a, b in zip(samples, samples[1:], strict=False)
        if b[1] - a[1] >= hole
    ]
    checks = 0
    for i in range(n):
        j, p0 = i, samples[i][2]
        while j + 1 < n:
            a, b = samples[j], samples[j + 1]
            if b[1] - a[1] >= hole:
                break
            checks += 1
            if checks > 2_000_000:
                unknown.append(
                    (samples[i][1], samples[-1][1], samples[i][0], samples[-1][0])
                )
                return out, unknown
            if math.dist(p0, b[2]) >= move:
                break
            j += 1
        if samples[j][1] - samples[i][1] >= min_s and (not out or j > out[-1][1]):
            out.append((i, j))
        if j == n - 1:
            break
    return out, unknown


def choose_stream(samples, b):
    """Choose a single independently recorded stream with the fewest coverage gaps."""

    def rank(stream):
        if len(stream) < 2:
            return (float("inf"), 0)
        gaps = sum(
            z[1] - a[1] > SPARSE_WALL or z[1] < a[1]
            for a, z in zip(stream, stream[1:], strict=False)
        )
        for bound, sample, sign in (
            (b["ready_wall"], stream[0][1], 1),
            (b["end_wall"], stream[-1][1], -1),
        ):
            if bound is not None and sign * (sample - bound) > SPARSE_WALL:
                gaps += 1
        return (gaps, -len(stream))

    ordinary = [s for s in samples if s[5] == 0]
    policy = [s for s in samples if s[5] == 1]
    if not policy:
        return ordinary, "observation"
    if not ordinary:
        return policy, "policy"
    if rank(policy)[0] <= rank(ordinary)[0]:
        return policy, "policy"
    return ordinary, "observation"


def merge(iv):
    res = []
    for a, z in sorted(iv):
        if res and a <= res[-1][1]:
            res[-1][1] = max(res[-1][1], z)
        else:
            res.append([a, z])
    return res


def classify(b, w0, w1):
    ev = (
        [(a, z, "break") for a, z in b["breaks"]]
        + [(w - PLACE_PAD, w + PLACE_PAD, "place") for w in b["places"]]
        + [(a, max(z, a), "craft") for a, z, _ in b["craft"]]
        + [(a, z, op) for a, z, op in b["actions"]]
        + [(a, z, "heal") for a, z in b["heals"]]
    )
    ev = [(max(a, w0), min(z, w1), k) for a, z, k in ev if z > w0 and a < w1]
    cov = merge([(a, z) for a, z, _ in ev])
    gaps, cur = [], w0
    for a, z in cov:
        gaps.append((a - cur, cur))
        cur = z
    gaps.append((w1 - cur, cur))
    longest, start = max(gaps)
    return longest, sum(z - a for a, z in cov), Counter(k for *_, k in ev), start


def analyse(path: Path, min_s, move, bodies=None):
    """``bodies``: an earlier ``load(path)``, so a caller that also reads the
    samples (mclab.run_digest) parses the log once."""
    bodies, res = (load(path) if bodies is None else bodies), []
    for bid, b in bodies.items():
        s = [
            x
            for x in b["samples"]
            if (b["ready"] is None or x[0] >= b["ready"])
            and (b["end"] is None or x[0] <= b["end"])
        ]
        s, stream = choose_stream(s, b)
        reasons = []
        if b["ready"] is None or b["end"] is None:
            reasons.append("active interval boundaries unavailable")
        if not b["active_request"]:
            reasons.append("no active work observed")
        if len(s) < 2:
            res.append(
                dict(
                    body=bid,
                    kind="META",
                    samples=len(s),
                    unknown=[],
                    incomplete=reasons + ["fewer than two usable samples"],
                    median_step=None,
                    hiccups=0,
                    tick_span=None,
                )
            )
            continue
        t0, ws, unknown = s[0][1], *find_windows(s, min_s, move)
        if b["ready"] is not None and s[0][0] - b["ready"] > SPARSE_TICKS:
            reasons.append("unobserved start of active interval")
        if b["end"] is not None and b["end"] - s[-1][0] > SPARSE_TICKS:
            reasons.append("unobserved end of active interval")
        if b["ready_wall"] is not None and s[0][1] - b["ready_wall"] > SPARSE_WALL:
            reasons.append("unobserved time after active start")
        if b["end_wall"] is not None and b["end_wall"] - s[-1][1] > SPARSE_WALL:
            reasons.append("unobserved time before active end")
        if any(a[1] > z[1] for a, z in zip(s, s[1:], strict=False)):
            reasons.append("samples received out of tick order")
        if unknown:
            reasons.append("sparse sample gaps")
        wall = sorted(x[1] for x in s)
        steps = sorted(y - x for x, y in zip(wall, wall[1:], strict=False))
        ev_w = [e[0] for e in b["events"]]
        for i, j in ws:
            a, z = s[i], s[j]
            unj, active, ev, gap_at = classify(b, a[1], z[1])
            lo, hi = bisect_left(ev_w, a[1]), bisect_right(ev_w, z[1])
            inside, dist = (
                b["events"][lo:hi],
                [e for e in b["events"] if e[2] not in NOISE],
            )
            dlo, dhi = (
                bisect_left([e[0] for e in dist], a[1]),
                bisect_right([e[0] for e in dist], z[1]),
            )
            din = dist[dlo:dhi]
            res.append(
                dict(
                    body=bid,
                    kind="VIOLATION" if unj >= min_s else "EXEMPT",
                    start=a[1] - t0,
                    end=z[1] - t0,
                    wall_s=z[1] - a[1],
                    unjustified_s=unj,
                    active_work_s=active,
                    ticks=[a[0], z[0]],
                    pos=[round(c, 2) for c in a[2]],
                    evidence=dict(ev),
                    followers=dict(route=a[3], step=a[4]),
                    counts={
                        k: v
                        for k, v in Counter(e[2] for e in inside).items()
                        if k in COUNTED
                    },
                    last_op=next(
                        (
                            (e[2], e[3])
                            # the request in flight when the longest unexplained gap began
                            for e in reversed(b["events"][: bisect_right(ev_w, gap_at)])
                            if e[2].startswith("req:") and e[2] not in NOISE
                        ),
                        None,
                    ),
                    before=[
                        (e[0] - t0, e[1], e[2], e[3])
                        for e in dist[max(0, dlo - 3) : dlo]
                    ],
                    inside=[
                        (e[0] - t0, e[1], e[2], e[3])
                        for e in (din if len(din) <= 6 else din[:3] + din[-3:])
                    ],
                    after=[(e[0] - t0, e[1], e[2], e[3]) for e in dist[dhi : dhi + 3]],
                )
            )
        res_meta = dict(
            median_step=(wall[-1] - wall[0]) / (len(wall) - 1),
            unknown=unknown,
            incomplete=reasons,
            hiccups=sum(1 for x in steps if x > 1.0),
            observed_wall_s=wall[-1] - wall[0],
            stream=stream,
        )
        res.append(
            dict(
                body=bid,
                kind="META",
                **res_meta,
                samples=len(s),
                tick_span=[s[0][0], s[-1][0]],
            )
        )
    return res


def show(r):
    def fmt(e):
        return f"      {e[0]:8.2f}s t{e[1]:<6} {e[2]} {e[3]}"

    print(
        f"  {r['kind']:9} {r['start']:8.2f}s..{r['end']:8.2f}s  wall={r['wall_s']:.1f}s active_work={r['active_work_s']:.1f}s max_unexplained={r['unjustified_s']:.1f}s "
        f"ticks={r['ticks'][0]}..{r['ticks'][1]} ({r['ticks'][1] - r['ticks'][0]}t) pos={r['pos']}"
    )
    print(
        f"    followers={r['followers']} evidence={r['evidence']} counts={r['counts']} last_op={r['last_op']}"
    )
    for tag in ("before", "inside", "after"):
        print(f"    {tag}:")
        for e in r[tag]:
            print(fmt(e))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+", type=Path)
    ap.add_argument("--min-seconds", type=float, default=5.0)
    ap.add_argument("--move", type=float, default=0.5)
    ap.add_argument("--json", action="store_true")
    a = ap.parse_args()
    bad, inconclusive, dump = False, False, {}
    for run in a.runs:
        f = next(
            (
                run / n
                for n in ("events.sqlite3", "events.jsonl", "events.jsonl.gz")
                if (run / n).exists()
            ),
            None,
        )
        if f is None:
            print(f"RUN {run.name}: no events.sqlite3/jsonl[.gz]", file=sys.stderr)
            inconclusive = True
            continue
        res = analyse(f, a.min_seconds, a.move)
        wins = [r for r in res if r["kind"] != "META"]
        meta = [r for r in res if r["kind"] == "META"]
        dump[run.name] = res
        if not meta:
            print(
                f"RUN {run.name}: INCONCLUSIVE (fewer than two usable samples)",
                file=sys.stderr,
            )
            inconclusive = True
            continue
        for m in meta:
            if m["incomplete"]:
                inconclusive = True
                print(
                    f"RUN {run.name} body {m['body']}: INCONCLUSIVE "
                    f"({', '.join(m['incomplete'])})",
                    file=sys.stderr,
                )
        v = [r for r in wins if r["kind"] == "VIOLATION"]
        bad |= bool(v)
        if not a.json:
            for m in meta:
                if m["median_step"] is None:
                    continue
                print(
                    f"{run.name} body {m['body']}: {m['samples']} samples, ticks {m['tick_span']}, mean step "
                    f"{m['median_step']:.3f}s, {m['hiccups']} steps >1s, "
                    f"observed active span {m['observed_wall_s']:.2f}s, "
                    f"stream={m['stream']}"
                )
                for u in m["unknown"]:
                    print(
                        f"  UNKNOWN (sparse samples) wall {u[0]:.1f}..{u[1]:.1f} ticks {u[2]}..{u[3]}"
                    )
            for r in wins:
                show(r)
        res_s = max(
            (m["median_step"] for m in meta if m["median_step"] is not None),
            default=float("nan"),
        )
        unk = sum(len(m["unknown"]) for m in meta)
        line = (
            f"RUN {run.name}: {len(v)} violations (max {max((r['unjustified_s'] for r in v), default=0):.1f} s), "
            f"{len(wins) - len(v)} exempt, sample resolution {res_s:.3f} s"
            + (f", {unk} UNKNOWN sparse gaps" if unk else "")
        )
        print(line, file=sys.stderr if a.json else sys.stdout)
    if a.json:
        print(json.dumps(dump, default=list))
    sys.exit(1 if bad else 2 if inconclusive else 0)


if __name__ == "__main__":
    main()
