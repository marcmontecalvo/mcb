"""Find route plans that stopped at the planner's node cap.

    python -m mclab.search_caps <run dir | events.sqlite3 | events.jsonl> [...]

The Java navigator logs ``plan_accepted`` (plan_id, start and goal as "x,y,z",
node_limit, edits as a boolean, place_supply) and later ``plan_finished`` (plan_id,
status, expanded, length). A plan searched while the body walks the route it has
logs ``route_prefetch_started`` with the same fields instead of plan_accepted, and
its plan_finished when it is taken up. A plan_finished with status "incomplete"
and expanded >= its plan's node_limit is a cap hit. Hitting the cap is only
acceptable when the goal is far away; a "near" hit (Manhattan distance <=
NEAR_MANHATTAN) is a bug to investigate. Exit code 1 when any near hit is found.
"""

from __future__ import annotations

import math
import sys
from dataclasses import dataclass
from pathlib import Path

from mclab import event_log

NEAR_MANHATTAN = 64  # blocks; a cap hit at or under this distance is a violation
PREFETCH = "route_prefetch_started"
STARTED = ("plan_accepted", PREFETCH)


@dataclass(frozen=True)
class CapHit:
    plan_id: str
    seconds: float
    start: tuple
    goal: tuple
    straight: float
    manhattan: float
    expanded: int
    length: int
    node_limit: int
    edits: bool
    place_supply: int
    on_the_way: bool = False  # searched while the body walked, from its route's end

    @property
    def near(self) -> bool:
        return self.manhattan <= NEAR_MANHATTAN

    def describe(self) -> str:
        return (
            f"{self.plan_id} at {self.seconds:.1f} s: {list(self.start)} -> "
            f"{list(self.goal)}, {self.manhattan:g} Manhattan / {self.straight:.1f} "
            f"straight, expanded {self.expanded}/{self.node_limit}, route length "
            f"{self.length}, edits={'on' if self.edits else 'off'}, "
            f"place_supply={self.place_supply} ({'near' if self.near else 'far'})"
            + (", searched on the way" if self.on_the_way else "")
        )


def _point(text: str) -> tuple:
    return tuple(float(c) for c in text.split(","))


def cap_hits(events: Path) -> list[CapHit]:
    """Every plan that ended incomplete with expanded at its node cap."""
    accepted: dict[str, dict] = {}
    hits: list[CapHit] = []
    t0: int | None = None
    wanted = event_log.records(
        events,
        types=["server_event"],
        kinds=[*STARTED, "plan_finished"],
    )
    for rec in wanted:
        p = rec.get("payload", {})
        d = p.get("data", {})
        if p.get("type") in STARTED:
            accepted[d.get("plan_id")] = {**d, "_on_the_way": p.get("type") == PREFETCH}
        elif p.get("type") == "plan_finished":
            req = accepted.get(d.get("plan_id"))
            limit = req.get("node_limit", math.inf) if req else math.inf
            if (
                not req
                or d.get("status") != "incomplete"
                or d.get("expanded", 0) < limit
            ):
                continue
            if t0 is None:
                t0 = _first_ns(events)
            s, g = _point(req["start"]), _point(req["goal"])
            hits.append(
                CapHit(
                    d["plan_id"],
                    (rec.get("monotonic_ns", t0) - t0) / 1e9,
                    s,
                    g,
                    math.dist(s, g),
                    sum(abs(a - b) for a, b in zip(g, s, strict=True)),
                    d["expanded"],
                    d.get("length", 0),
                    limit,
                    bool(req.get("edits")),
                    req.get("place_supply", 0),
                    req["_on_the_way"],
                )
            )
    return hits


def _first_ns(events: Path) -> int:
    first = next(event_log.records(events, limit=1), {})
    return first.get("monotonic_ns", 0)


def verdict(hits: list[CapHit]) -> tuple[str, list[str]]:
    """(``NONE``, ``VIOLATION n near cap hits`` or ``far only``, one line per hit)."""
    near = [h for h in hits if h.near]
    detail = [h.describe() for h in sorted(hits, key=lambda h: not h.near)]
    if near:
        return f"VIOLATION {len(near)} near cap hits", detail
    if hits:
        return f"NONE ({len(hits)} far cap hits listed)", detail
    return "NONE", []


def main(argv: list[str] | None = None) -> int:
    paths = (sys.argv[1:] if argv is None else argv) or ["-h"]
    if paths[0] in ("-h", "--help"):
        print(__doc__)
        return 2
    code = 0
    for p in paths:
        text, detail = verdict(cap_hits(Path(p)))
        print(f"{p}: search cap: {text}")
        for ln in detail:
            print(f"    {ln}")
        code |= text.startswith("VIOLATION")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
