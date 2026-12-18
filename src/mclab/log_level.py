"""Logging verbosity: `lab` keeps every event, `live` drops per-tick detail.

Logging only. A level never changes what a body does, what Python decides, or what
the in-memory event list (`Bridge.events`) holds; it changes what is written to
`events.sqlite3` and what the mod puts in its event ring. See docs/LOGGING_LEVELS.md.
"""

import os
import time

LAB = "lab"
LIVE = "live"
LEVELS = (LAB, LIVE)
ENV = "MCB_LOG_LEVEL"

# `live` writes at most one observation per this many seconds (the dashboard and
# build view read the newest one; the digest does not need every tick's).
OBSERVATION_EVERY_S = 10.0

# Events `live` leaves out of the log. The Java side (core/log/LogLevel.java) drops
# the same names it can without breaking a reader of its ring; a test keeps the two
# lists consistent. route_progress stays in the Java ring (/mcb status reads it for
# stall detection) and is dropped only when Python writes the log.
DETAIL_EVENTS = frozenset(
    {
        "policy_sample",
        "route_progress",
        "step_progress",
        "dig_packet",
        "native_step_confirmed",
        "job_foreign",
        "job_idle",
    }
)


def normalize(level: str) -> str:
    value = str(level).strip().lower()
    if value not in LEVELS:
        raise ValueError(
            f"unknown_log_level: {level!r} (use one of {', '.join(LEVELS)})"
        )
    return value


def resolve(explicit: str | None, default: str) -> str:
    """An explicit level, else MCB_LOG_LEVEL, else the caller's default."""
    if explicit is not None:
        return normalize(explicit)
    configured = os.environ.get(ENV, "").strip()
    if configured:
        return normalize(configured)
    return normalize(default)


def keeps_event(level: str, kind: str) -> bool:
    """True when a server event of this kind is written at this level."""
    return level == LAB or kind not in DETAIL_EVENTS


class Thinner:
    """Lets `live` write one record per OBSERVATION_EVERY_S, dropping the rest."""

    def __init__(self):
        self._last: float | None = None

    def due(self) -> bool:
        now = time.monotonic()
        if self._last is not None and now - self._last < OBSERVATION_EVERY_S:
            return False
        self._last = now
        return True


def keeps_record(level: str, kind: str, payload: dict, thinner: Thinner) -> bool:
    """The one filter both bridge writers share."""
    if level == LAB:
        return True
    if kind == "server_event":
        return keeps_event(level, payload.get("type", ""))
    if kind == "observation":
        return thinner.due()
    return True
