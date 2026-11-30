"""Event timeline (requests and server events) and positions per tick.

Usage: uv run --locked python scripts/analysis/timeline.py <events.jsonl> <out.txt> <positions.pkl>
"""

import json
import sys

from mclab import event_log

p = sys.argv[1]
out = open(sys.argv[2], "w", encoding="utf-8")
SKIP_OPS = {"heartbeat"}
tick = None
pos_by_tick = {}
TYPES = ["policy_observation", "server_event", "request"]
for d in event_log.records(p, types=TYPES):
    t = d["type"]
    pl = d["payload"]
    if t == "policy_observation":
        tick = pl.get("tick")
        b = pl.get("body") or {}
        pos = b.get("position")
        pos_by_tick[tick] = (
            pos,
            pl.get("step_follower", {}).get("state"),
            pl.get("route_follower", {}).get("state"),
            pl.get("state"),
            pl.get("episode", {}).get("status"),
        )
        continue
    if t == "server_event":
        if pl.get("tick") is not None:
            tick = pl.get("tick")
        ty = pl.get("type")
        ph = pl.get("phase")
        if (
            ty in ("policy_sample", "received", "route_progress")
            and ty != "route_progress"
        ):
            if ty == "received" and pl.get("data", {}).get("op") != "heartbeat":
                out.write(
                    f"T{tick} SE recv op={pl.get('data', {}).get('op')} seq={pl.get('data', {}).get('request_sequence')}\n"
                )
            continue
        if ty == "policy_sample":
            continue
        out.write(f"T{tick} SE {ph}/{ty} {json.dumps(pl.get('data'))[:260]}\n")
        continue
    if t == "request":
        op = pl.get("op")
        if op in SKIP_OPS:
            continue
        if op == "follow_route":
            r = pl.get("route")
            out.write(
                f"T{tick} REQ follow_route id={pl.get('route_id')} len={len(r)} first={r[0]} last={r[-1]}\n"
            )
        elif op == "follow_step":
            pp = pl.get("plan", {})
            out.write(
                f"T{tick} REQ follow_step id={pl.get('step_id')} plan={json.dumps(pp)[:260]}\n"
            )
        else:
            out.write(
                f"T{tick} REQ {op} {json.dumps({k: v for k, v in pl.items() if k not in ('schema_version', 'run_id', 'episode_id', 'body_id')})[:200]}\n"
            )
        continue
out.close()
import pickle

pickle.dump(pos_by_tick, open(sys.argv[3], "wb"))
print(len(pos_by_tick), min(pos_by_tick), max(pos_by_tick))
