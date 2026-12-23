"""The runner locks, and where the old episode ledgers are (prune trims them)."""

import os
import time
from contextlib import contextmanager
from pathlib import Path

from mclab.paths import INSTANCE, ROOT

# Payloads over this size in a ledger from before the event log are cut to a stub.
LEDGER_PAYLOAD_MAX = 2048


@contextmanager
def exclusive_run(path: Path):
    """OS lock protects recovery and releases automatically if the process dies."""
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a+b") as stream:
        if path.stat().st_size == 0:
            stream.write(b"\0")
            stream.flush()
        stream.seek(0)
        if os.name == "nt":
            import msvcrt

            def lock():
                msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)

            def unlock():
                stream.seek(0)
                msvcrt.locking(stream.fileno(), msvcrt.LK_UNLCK, 1)
        else:
            import fcntl

            def lock():
                fcntl.flock(stream.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)

            def unlock():
                fcntl.flock(stream.fileno(), fcntl.LOCK_UN)

        try:
            lock()
        except OSError:
            raise RuntimeError("Another execution runner is active") from None
        try:
            yield
        finally:
            unlock()


@contextmanager
def exclusive_arena():
    with exclusive_run(ROOT / "results" / INSTANCE.arena_lock_name):
        try:
            yield
        finally:
            _prune()


def _prune() -> None:
    """Old raw logs go when a session ends; never allowed to fail the session."""
    if os.environ.get("PYTEST_CURRENT_TEST") or os.environ.get("MCLAB_NO_PRUNE"):
        return  # tests must not sweep the real results
    try:
        from mclab import prune

        started = time.perf_counter()
        print("prune:", prune.auto(), f"({time.perf_counter() - started:.2f}s)")
    except Exception as error:  # noqa: BLE001 - housekeeping only
        print("prune skipped:", error)


def episode_databases(root: Path):
    """Legacy shared ledger plus isolated navigation-run ledgers."""
    legacy = root / "results/episodes.sqlite3"
    return ([legacy] if legacy.exists() else []) + sorted(
        (root / "results/navigation").glob("*/episodes.sqlite3")
    )
