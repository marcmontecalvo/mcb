"""Size-capped rotation for the append-only runtime logs.

``server-console.log``, ``companion-host.log`` and ``supervisor.log`` are opened in
append mode by the supervisor, the host runner and the launcher, and nothing ever
truncated them (the arena's ``companion-host.log`` reached 117 MB). ``rotate`` is
called just before such a log is opened: past ``MAX_BYTES`` it becomes ``<name>.1``,
older copies shift up, and only ``KEEP`` of them stay. ``prune.plan_runtime`` ages
out the copies of an instance that stopped running. A log a live process holds
open cannot be renamed on Windows; it is left alone and tried again next time.
Kept free of other mclab imports: the supervisor loads this.
"""

from __future__ import annotations

from pathlib import Path

MAX_BYTES = 20_000_000
KEEP = 3


def rotate(path: Path, max_bytes: int = MAX_BYTES, keep: int = KEEP) -> bool:
    """Move ``path`` aside when it is over ``max_bytes``; True when it was moved.
    Never raises: a log must not stop its process from starting."""
    try:
        if path.stat().st_size <= max_bytes:
            return False
        (path.with_name(f"{path.name}.{keep}")).unlink(missing_ok=True)
        for n in range(keep - 1, 0, -1):
            older = path.with_name(f"{path.name}.{n}")
            if older.exists():
                older.replace(path.with_name(f"{path.name}.{n + 1}"))
        path.replace(path.with_name(f"{path.name}.1"))
    except OSError:  # missing, or held open by a live process
        return False
    return True
