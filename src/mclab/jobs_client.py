"""Thin client for the mod's job API (``job_*`` ops, ``GET /jobs``, ``region_dump``)
and its walk op (``goto``).

It only moves data: it sends one op, waits for that request's reply and hands the
reply back. Which bodies join a job, when to retry and what a job's state means are
the caller's decisions, never made here.

``Bridge.send`` routes ops outside ``BODY_OPS`` to the lab mod, and the job ops are
served by the body mod, so every op goes through ``send_raw(lab=False)`` instead.
``goto`` is body-level: the envelope's run/episode/body identity names the body
that walks.
"""

import math
import urllib.error
import urllib.parse
from dataclasses import dataclass, field

from mclab.bridge import REJECTIONS, Bridge

OP_TIMEOUT_S = 20
GOTO_TIMEOUT_S = 120
# a walk's own clocks (stuck, no progress) end it long before this; it only bounds a
# reply that never comes
WALK_TIMEOUT_S = 1800.0
# the server's limit (Goal.Near.MAX_RADIUS): past this, name a nearer centre
MAX_NEAR_RADIUS = 32


class JobError(RuntimeError):
    """A ``<op>_failed`` or ``rejected`` reply; ``reason`` is the server's code."""

    def __init__(self, op: str, reason: str, detail: str = ""):
        super().__init__(f"{op} failed: {reason}" + (f" ({detail})" if detail else ""))
        self.op, self.reason, self.detail = op, reason, detail


class GotoError(JobError):
    """A ``goto_failed`` reply; ``outcome`` is its outcome dict (``{}`` if absent)."""

    def __init__(self, reason: str, detail: str = "", outcome: dict | None = None):
        super().__init__("goto", reason, detail)
        self.outcome = outcome or {}


def _send(bridge: Bridge, op: str, **fields) -> int:
    """Send ``op`` as one envelope; return its request sequence."""
    payload = bridge.envelope(op, **fields)
    bridge.send_raw(payload, lab=False)
    return payload["sequence"]


def _await(bridge: Bridge, op: str, sequence: int, timeout: float) -> dict:
    """Wait for the ``<op>_done`` / ``<op>_failed`` / rejection event of request
    ``sequence`` and return that event."""

    def find():
        for event in bridge.events:
            data = event["data"]
            if int(data.get("request_sequence", -1)) != sequence:
                continue
            if event["type"] in (f"{op}_done", f"{op}_failed", *REJECTIONS):
                return event
        return None

    bridge.wait(lambda _state: find() is not None, timeout=timeout)
    return find()


def _call(bridge: Bridge, op: str, timeout: float, **fields) -> tuple[dict, dict]:
    """Send ``op``; return (reply data, request). Failures raise ``JobError``."""
    sequence = _send(bridge, op, **fields)
    event = _await(bridge, op, sequence, timeout)
    data = event["data"]
    if event["type"] != f"{op}_done":
        raise JobError(op, str(data.get("reason", "")), str(data.get("detail", "")))
    return data, {"sequence": sequence}


def start_job(
    bridge: Bridge,
    job_id: str,
    kind: str,
    bodies: list[str],
    *,
    dimension: str | None = None,
    timeout: float = OP_TIMEOUT_S,
    **payload,
) -> dict:
    """Start ``job_id`` of ``kind`` with ``bodies``; ``payload`` is the kind's own, and
    ``replace=True`` (end the bodies' jobs first) or ``when="queue"`` (start it once the
    bodies are free) for bodies that may be busy."""
    if dimension is not None:
        payload["dimension"] = dimension
    return _call(
        bridge, "job_start", timeout, job_id=job_id, kind=kind, bodies=bodies, **payload
    )[0]


def join_job(
    bridge: Bridge, job_id: str, body: str, *, timeout: float = OP_TIMEOUT_S
) -> dict:
    """Add ``body`` to a running job."""
    return _call(bridge, "job_join", timeout, job_id=job_id, body=body)[0]


def leave_job(
    bridge: Bridge, job_id: str, body: str, *, timeout: float = OP_TIMEOUT_S
) -> dict:
    """Take ``body`` out of a job; its direct ops work again."""
    return _call(bridge, "job_leave", timeout, job_id=job_id, body=body)[0]


def cancel_job(
    bridge: Bridge,
    job_id: str,
    why: str | None = None,
    *,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """End a running job early; ``why`` is recorded in its ``job_cancelled`` event."""
    fields = {} if why is None else {"why": why}
    return _call(bridge, "job_cancel", timeout, job_id=job_id, **fields)[0]


def release_job(bridge: Bridge, job_id: str, *, timeout: float = OP_TIMEOUT_S) -> dict:
    """Let go of a finished build's kept cells (the owner's removal of the protection
    the finished build left); the reply has ``job_id`` and ``cells``. A job that
    keeps nothing raises ``JobError`` with reason ``no_kept_job``."""
    return _call(bridge, "job_release", timeout, job_id=job_id)[0]


def stop_job(
    bridge: Bridge,
    body: str,
    why: str | None = None,
    *,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """End whatever ``body`` does (its job, queued jobs, walk and action); the reply
    has ``stopped``, the job that ended, and ``cancelled``, the queued ones."""
    fields = {} if why is None else {"why": why}
    return _call(bridge, "job_stop", timeout, body=body, **fields)[0]


def job_snapshot(bridge: Bridge, job_id: str) -> dict:
    """The job's snapshot exactly as served; an unknown id raises ``JobError``."""
    try:
        return bridge.http(f"/jobs?id={job_id}")
    except urllib.error.HTTPError as error:
        if error.code == 404:
            raise JobError("job_snapshot", "unknown_job", job_id) from error
        raise


def job_index(bridge: Bridge) -> dict:
    """``{"running": [ids], "queued": [...], "finished": [ids], "kept": [...]}``; a
    queued entry is ``{id, kind, bodies, position}``, a kept one ``{id, kind,
    dimension, cells}`` (cells is the count)."""
    return bridge.http("/jobs")


def job_events(bridge: Bridge, job_id: str) -> list[dict]:
    """The ``job_*`` events for ``job_id`` seen so far, oldest first.

    Drains the stream first, so a caller that polls this needs no other read."""
    bridge.drain()
    return [
        event
        for event in bridge.events
        if event["type"].startswith("job_") and event["data"].get("job_id") == job_id
    ]


def gather_plan(
    bridge: Bridge,
    want: dict[str, int],
    inventory: dict[str, int] | None = None,
    *,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """What the gather planner would do to hold ``want`` starting from ``inventory``:
    ``{tasks, missing, cost, surplus}``. Read-only. A task or missing entry is a dict
    with its ``type`` and snake_case fields; a null field is absent from it."""
    fields: dict = {"want": want}
    if inventory is not None:
        fields["inventory"] = inventory
    data = _call(bridge, "gather_plan", timeout, **fields)[0]
    return {key: data[key] for key in ("tasks", "missing", "cost", "surplus")}


def places(bridge: Bridge, *, timeout: float = OP_TIMEOUT_S) -> list[dict]:
    """The body's named places in its dimension, by name: each ``{name, kind,
    position, provenance}``. ``home`` and ``death`` are the body's own; the rest are
    shared by every body of the world."""
    return _call(bridge, "places", timeout)[0]["places"]


def place_set(
    bridge: Bridge,
    name: str,
    pos: list[int] | None = None,
    *,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """Name ``pos`` (the body's feet cell when None), replacing a place of that name;
    returns the stored place."""
    fields: dict = {"name": name}
    if pos is not None:
        fields["pos"] = list(pos)
    return _call(bridge, "place_set", timeout, **fields)[0]["place"]


def place_remove(bridge: Bridge, name: str, *, timeout: float = OP_TIMEOUT_S) -> bool:
    """Forget the place ``name``; whether there was one."""
    return bool(_call(bridge, "place_remove", timeout, name=name)[0]["removed"])


def teams(bridge: Bridge, *, team: str | None = None, bot: str | None = None) -> dict:
    """``GET /teams``: every team (``{arena, mode, match_id, teams: {name: team}}``),
    one team by ``team``, or the team ``bot`` is on (a bot on no team reads
    ``team: None``). An unknown team raises ``JobError`` ``unknown_team``."""
    query = (
        f"?team={urllib.parse.quote(team, safe='')}"
        if team is not None
        else f"?bot={urllib.parse.quote(bot, safe='')}"
        if bot is not None
        else ""
    )
    try:
        return bridge.http(f"/teams{query}")
    except urllib.error.HTTPError as error:
        if error.code == 404:
            raise JobError("teams", "unknown_team", team or "") from error
        raise


def team_set(
    bridge: Bridge,
    teams: dict[str, list[str]],
    *,
    arena: str | None = None,
    mode: str | None = None,
    match_id: str | None = None,
    solo: list[str] | tuple[str, ...] = (),
    roles: dict[str, str] | None = None,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """Replace every team; ``solo`` names teams whose bots fight each on its own,
    ``roles`` maps members to a role. Returns the snapshot of all teams."""
    fields: dict = {"teams": teams, "solo": list(solo), "roles": roles or {}}
    for key, value in (("arena", arena), ("mode", mode), ("match_id", match_id)):
        if value is not None:
            fields[key] = value
    return _call(bridge, "team_set", timeout, **fields)[0]["snapshot"]


def team_clear(
    bridge: Bridge, match_id: str | None = None, *, timeout: float = OP_TIMEOUT_S
) -> dict:
    """Clear teams (with ``match_id``, only that match's): ``{cleared, snapshot}``"""
    fields = {} if match_id is None else {"match_id": match_id}
    data = _call(bridge, "team_clear", timeout, **fields)[0]
    return {"cleared": bool(data["cleared"]), "snapshot": data["snapshot"]}


def team_note(
    bridge: Bridge,
    team: str,
    *,
    plan: str | None = None,
    strategy: dict | None = None,
    message: str | None = None,
    sender: str | None = None,
    channel: str | None = None,
    by: str | None = None,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """Write to ``team``'s blackboard: its ``plan`` text (blank clears), its
    ``strategy`` (``{mode, focus?, leader?}``, returned as kept), or a chat
    ``message`` from ``sender``. At least one is needed."""
    fields: dict = {"team": team}
    for key, value in (
        ("plan", plan),
        ("strategy", strategy),
        ("message", message),
        ("sender", sender),
        ("channel", channel),
        ("by", by),
    ):
        if value is not None:
            fields[key] = value
    return _call(bridge, "team_note", timeout, **fields)[0]


def directive(bridge: Bridge, *, timeout: float = OP_TIMEOUT_S, **order) -> dict:
    """The body's tactical order. With ``mode`` (and ``target``, ``ally``, ``pos``,
    ``weapon``, ``reason``, ``ttl_s``, ``issued_by``) it gives one; with none it
    reads. Either way: ``{mode, active, ...fields, remaining_s}``; past its expiry
    the order reads ``auto``. ``mode`` auto clears it."""
    fields = {key: value for key, value in order.items() if value is not None}
    return _call(bridge, "directive", timeout, **fields)[0]["directive"]


def defense_set(bridge: Bridge, *, timeout: float = OP_TIMEOUT_S, **settings) -> dict:
    """Change the guard's settings (``floor_health``, ``threat_radius``,
    ``ally_radius``, ``base_radius``: numbers; ``enabled``: bool); only the ones given
    change. Returns the guard's snapshot. A refusal raises ``JobError``."""
    return _call(bridge, "defense_set", timeout, **settings)[0]["defense"]


def defense_stop(bridge: Bridge, *, timeout: float = OP_TIMEOUT_S) -> dict:
    """End what the guard is doing now (a fight, a retreat, a rest); returns its
    snapshot."""
    return _call(bridge, "defense_stop", timeout)[0]["defense"]


DUMP_CELLS = 131_072  # what the server reads in one request (RegionDump.MAX_CELLS)


def dump_boxes(box: list[list[int]], limit: int = DUMP_CELLS) -> list[list[list[int]]]:
    """``box`` cut into boxes of at most ``limit`` cells, in x order."""
    low, high = (list(corner) for corner in box)
    size = [b - a + 1 for a, b in zip(low, high, strict=True)]
    if size[0] * size[1] * size[2] <= limit:
        return [[low, high]]
    axis = next(i for i in (0, 2, 1) if size[i] > 1)
    middle = low[axis] + size[axis] // 2
    left, right = list(high), list(low)
    left[axis], right[axis] = middle - 1, middle
    return [*dump_boxes([low, left], limit), *dump_boxes([right, high], limit)]


def region_dump(
    bridge: Bridge,
    box: list[list[int]],
    *,
    containers: list[list[int]] | None = None,
    dimension: str | None = None,
    timeout: float = OP_TIMEOUT_S,
) -> dict:
    """Dump ``box``, whatever its size, as one stage-shaped dict ``{cells,
    containers, unloaded, box, dimension}``, with the cells of every
    ``region_dump_part`` in part order.

    A part the server announced but the stream lacks raises ``JobError``, since a
    silently short dump would read as air."""
    boxes = dump_boxes(box)
    if len(boxes) > 1:
        dumps = [
            region_dump(
                bridge,
                part,
                containers=containers if i == 0 else None,
                dimension=dimension,
                timeout=timeout,
            )
            for i, part in enumerate(boxes)
        ]
        cells = {tuple(cell[:3]): cell for dump in dumps for cell in dump["cells"]}
        stores = {
            tuple(row["pos"]): row for dump in dumps for row in dump["containers"]
        }
        return {
            "cells": list(cells.values()),
            "containers": list(stores.values()),
            "unloaded": sum(dump["unloaded"] for dump in dumps),
            "box": box,
            "dimension": dumps[0]["dimension"],
        }
    fields: dict = {"box": box}
    if containers is not None:
        fields["containers"] = containers
    if dimension is not None:
        fields["dimension"] = dimension
    done, payload = _call(bridge, "region_dump", timeout, **fields)
    sequence = payload["sequence"]
    parts = {
        int(event["data"]["part"]): event["data"]["cells"]
        for event in bridge.events
        if event["type"] == "region_dump_part"
        and int(event["data"].get("request_sequence", -1)) == sequence
    }
    missing = [k for k in range(int(done["parts"])) if k not in parts]
    if missing:
        raise JobError("region_dump", "missing_part", f"parts {missing} not received")
    return {
        "cells": [cell for k in sorted(parts) for cell in parts[k]],
        "containers": done.get("containers", []),
        "unloaded": done.get("unloaded", 0),
        "box": done.get("box", box),
        "dimension": done.get("dimension", dimension),
    }


def _cell(cell) -> list[int]:
    x, y, z = cell
    return [int(x), int(y), int(z)]


def stand_on(*cells) -> dict:
    """Goal: stand with the feet in one of ``cells``."""
    return {"stand_on": [_cell(c) for c in cells]}


def near(cell, radius: float, *, height: int | None = None) -> dict:
    """Goal: stand anywhere within ``radius`` blocks of ``cell``, measured from cell to
    cell, and at most ``height`` blocks above or below it (default: the radius). The
    navigator finds the spot, so no cells are listed."""
    if not 0 <= radius <= MAX_NEAR_RADIUS:
        raise ValueError(f"near radius must be 0..{MAX_NEAR_RADIUS}: {radius}")
    if height is not None and height < 0:
        raise ValueError(f"near height must not be negative: {height}")
    goal: dict = {"near": _cell(cell), "radius": float(radius)}
    if height is not None:
        goal["height"] = int(height)
    return goal


def reach(
    target,
    purpose: str,
    *,
    state: str | None = None,
    avoid=(),
    distance: float | None = None,
) -> dict:
    """Goal: stand where ``target`` can be broken, placed into or used.

    ``state`` is required for ``place`` and forbidden otherwise. ``distance`` is how far
    from the eye the work may be (default: a player's 4.5 blocks, which the body's own
    reach also caps)."""
    if (purpose == "place") != (state is not None):
        raise ValueError(
            "state is required for purpose 'place' and forbidden otherwise"
        )
    if distance is not None and not 0 < distance < math.inf:
        raise ValueError(f"reach distance must be positive: {distance}")
    goal: dict = {"reach": _cell(target), "purpose": purpose}
    if state is not None:
        goal["state"] = state
    if avoid:
        goal["avoid"] = [_cell(c) for c in avoid]
    if distance is not None:
        goal["distance"] = float(distance)
    return goal


def walk_policy(
    *,
    protected=(),
    keep_shut=(),
    reserve: dict | None = None,
    costly: dict | None = None,
    no_fall_damage: bool = False,
) -> dict:
    """The walk policy with only the keys the caller set. ``{}`` is the default walk,
    everything on (break, place, pillar, bridge, drops by health, gaps, swim, ladders,
    doors): the navigator derives break costs, tools and placeable blocks from the
    body's inventory and the world, so a caller restricts only what it owns.

    ``protected``: cells the walk never edits. ``costly``: {cell: extra cost}, cells
    the walk may break only at that price (a built block the build puts back).
    ``keep_shut``: doors and gates left as they are. ``reserve``: {item: count} the
    task needs and the walk must not spend. ``no_fall_damage``: only for a caller that
    explicitly forbids a drop that hurts."""
    policy: dict = {}
    if protected:
        policy["protected"] = [_cell(c) for c in protected]
    if keep_shut:
        policy["keep_shut"] = [_cell(c) for c in keep_shut]
    if kept := {str(i): int(n) for i, n in (reserve or {}).items() if n > 0}:
        policy["reserve"] = kept
    if costly:
        policy["costly"] = [[*_cell(c), float(v)] for c, v in costly.items()]
    if no_fall_damage:
        policy["no_fall_damage"] = True
    return policy


def send_goto(bridge: Bridge, goal: dict, *, policy: dict | None = None) -> int:
    """Send a ``goto`` and return its request sequence for ``wait_goto``."""
    fields: dict = {"goal": goal}
    if policy:
        fields["policy"] = policy
    return _send(bridge, "goto", **fields)


def wait_goto(
    bridge: Bridge, sequence: int, *, timeout: float = GOTO_TIMEOUT_S
) -> dict:
    """The ``goto_done`` data of request ``sequence``; ``goto_failed`` raises
    ``GotoError`` and a rejection raises ``JobError``."""
    event = _await(bridge, "goto", sequence, timeout)
    data = event["data"]
    if event["type"] == "goto_done":
        return data
    reason, detail = str(data.get("reason", "")), str(data.get("detail", ""))
    if event["type"] == "goto_failed":
        raise GotoError(reason, detail, data.get("outcome"))
    raise JobError("goto", reason, detail)


def goto(
    bridge: Bridge,
    goal: dict,
    *,
    policy: dict | None = None,
    timeout: float = GOTO_TIMEOUT_S,
) -> dict:
    """Walk the envelope's body to ``goal`` and return the ``goto_done`` data."""
    return wait_goto(bridge, send_goto(bridge, goal, policy=policy), timeout=timeout)


Pos = tuple[int, int, int]


@dataclass(frozen=True)
class Walk:
    """One goto's end as a value: ``ok`` on arrival; ``reason`` is the server's
    failure code (``unreachable``, ``no_spot``, ``no_progress``, ``stuck``,
    ``cancelled``, ``refused``, a refusal such as ``body_busy``) and ``outcome`` the
    navigator's own account of the walk (``{}`` for a refusal)."""

    ok: bool
    reason: str = ""
    detail: str = ""
    outcome: dict = field(default_factory=dict)

    @property
    def placed(self) -> list[Pos]:
        """Blocks the walk put down (footholds, pillars, bridges), in order."""
        return [_pos(c) for c in self.outcome.get("placed") or ()]

    @property
    def broken(self) -> dict[Pos, str]:
        """Blocks the walk broke -> the state each held before."""
        return {_pos(c): str(c[3]) for c in self.outcome.get("broken") or ()}

    @property
    def boxed_in(self) -> bool:
        """The last plan found no move at all from where the body stands."""
        return bool(self.outcome.get("boxed_in"))

    @property
    def damage(self) -> float:
        """Health the body lost during the walk: the navigator takes a drop by
        health, so a caller reads what it cost here instead of asking for another."""
        return float(self.outcome.get("damage") or 0.0)


def _pos(cell) -> Pos:
    return (int(cell[0]), int(cell[1]), int(cell[2]))


def walk(
    bridge: Bridge,
    goal: dict,
    policy: dict | None = None,
    *,
    timeout: float = WALK_TIMEOUT_S,
) -> Walk:
    """Send one ``goto`` and wait for its end. ``policy`` is the caller's own
    restrictions only (``walk_policy``); none is the default walk with everything on.
    A failed walk is never sent again with a wider policy: the navigator already
    widens by itself. A reply that never comes raises ``TimeoutError``."""
    sequence = send_goto(bridge, goal, policy=policy)
    try:
        data = wait_goto(bridge, sequence, timeout=timeout)
    except GotoError as failed:
        return Walk(False, failed.reason, failed.detail, failed.outcome)
    except JobError as rejected:
        return Walk(False, rejected.reason, rejected.detail)
    return Walk(True, "", str(data.get("detail", "")), data.get("outcome") or {})


def world_states(
    bridge: Bridge,
    box: list[list[int]],
    *,
    dimension: str | None = None,
    timeout: float = OP_TIMEOUT_S,
) -> dict[Pos, str]:
    """The live blockstate of every loaded cell in ``box`` (``region_dump``), by
    cell: the world as the server holds it now, never a remembered copy."""
    dump = region_dump(bridge, box, dimension=dimension, timeout=timeout)
    return {(x, y, z): state for x, y, z, state in dump["cells"]}
