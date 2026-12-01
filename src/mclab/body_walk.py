"""A companion walk is one ``goto`` on the body's Java navigator
(docs/BODY_ACTION_OPS.md ``goto``; mcb-core/nav/API.md): the goal and the policy go
out, the walk runs on the server until ``goto_done`` or ``goto_failed``, and the
reply's outcome says what it did.

Nothing here decides a route, a stance or an edit: those are nav's. The navigator's own
clocks end every walk (stuck after 200 ticks without movement, no progress after 1200
without gain), so a caller waits for the reply; ``wall`` is only for a caller that
wants the body back sooner (a fight's look), and the lost-reply bound is a safety
for a reply that never comes, not a walk limit.
"""

from __future__ import annotations

import math
from collections.abc import Collection
from dataclasses import dataclass, field

from mclab import jobs_client
from mclab.jobs_client import GotoError, JobError

Pos = tuple[int, int, int]

MAX_GOAL_CELLS = 64  # a stand_on goal's cell limit (GotoRequest)
MAX_BAND = 6  # cells_around: at most this far above and below the centre
LOST_REPLY_S = (
    1800.0  # no reply this long: the reply was lost (a walk has ended long before)
)
CANCEL_REPLY_S = 5.0  # the cancelled reply comes the next server tick


@dataclass(frozen=True)
class Walk:
    """One goto's end: ``ok`` on arrival; ``reason`` is the server's failure code
    (``unreachable``, ``no_spot``, ``no_progress``, ``stuck``, ``cancelled``,
    ``refused``, a refusal such as ``body_busy``), ``wall`` when the caller's wall
    cancelled it, ``no_reply`` when not even the cancel was answered."""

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
        """Health the body lost during the walk (the outcome's ``damage``): the
        navigator takes a drop by health, so a caller reads what it cost here
        instead of asking for a different drop."""
        return float(self.outcome.get("damage") or 0.0)


def _pos(cell) -> Pos:
    return (int(cell[0]), int(cell[1]), int(cell[2]))


def walk(
    bridge, goal: dict, policy: dict | None = None, *, wall: float | None = None
) -> Walk:
    """Send one ``goto`` and wait for its end. ``policy`` is the caller's own
    restrictions only (``jobs_client.walk_policy``: protected, costly, keep_shut,
    reserve, no_fall_damage); none is the default walk with everything on, and a
    failed walk is never sent again with a wider one: the navigator already widens
    by itself. ``wall``: cancel the walk after that many seconds (``cancel_route``)
    and keep what the cancelled walk did."""
    sequence = jobs_client.send_goto(bridge, goal, policy=policy)
    try:
        data = jobs_client.wait_goto(
            bridge, sequence, timeout=LOST_REPLY_S if wall is None else wall
        )
    except GotoError as failed:
        return Walk(False, failed.reason, failed.detail, failed.outcome)
    except JobError as rejected:
        return Walk(False, rejected.reason, rejected.detail)
    except TimeoutError:
        return _cancel(bridge, sequence)
    return Walk(True, "", str(data.get("detail", "")), data.get("outcome") or {})


def _cancel(bridge, sequence: int) -> Walk:
    bridge.send("cancel_route")
    try:
        data = jobs_client.wait_goto(bridge, sequence, timeout=CANCEL_REPLY_S)
    except GotoError as failed:
        return Walk(False, "wall", failed.detail, failed.outcome)
    except JobError as rejected:
        return Walk(False, "wall", rejected.detail)
    except TimeoutError:
        return Walk(False, "no_reply")
    # it arrived in the tick the cancel was sent
    return Walk(True, "", str(data.get("detail", "")), data.get("outcome") or {})


def cells_around(
    centre: Pos, radius: float, avoid: Collection[Pos] = (), *, band: int | None = None
) -> list[Pos]:
    """A ``stand_on`` goal for "within ``radius`` of ``centre``": every column whose
    centre is that close horizontally, in a height band round ``centre`` (``band``
    either way; by default as tall as the goal's cell limit allows, at most
    MAX_BAND), nearest height first. The navigator ranks the cells it can stand on
    now first, then the nearest to the body, so a caller who knows the height gives
    a narrow band.

    For a walk that must keep out of ``avoid``; one that need not sends a ``near``
    goal, which is one plan instead of one per cell."""
    cx, cy, cz = (int(v) for v in centre)
    r = math.ceil(radius)
    columns = sorted(
        (
            (dx, dz)
            for dx in range(-r, r + 1)
            for dz in range(-r, r + 1)
            if math.hypot(dx, dz) <= radius
        ),
        key=lambda c: (math.hypot(*c), c),
    ) or [(0, 0)]
    columns = columns[:MAX_GOAL_CELLS]
    fits = min(MAX_BAND, (MAX_GOAL_CELLS // len(columns) - 1) // 2)
    band = fits if band is None else max(0, min(band, fits))
    heights = sorted(range(-band, band + 1), key=lambda dy: (abs(dy), dy))
    avoid = {tuple(a) for a in avoid}
    return [
        cell
        for dy in heights
        for dx, dz in columns
        if (cell := (cx + dx, cy + dy, cz + dz)) not in avoid
    ]
