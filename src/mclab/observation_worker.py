"""Bounded admission lane for immutable observations supplied by the driver."""

import logging
import queue
import threading
import time
from dataclasses import dataclass

from mclab.terrain_transport import NATIVE_SAMPLE_LIMIT

SUBMIT_WAIT = 5.0  # seconds a full admission queue may hold up the driver

log = logging.getLogger(__name__)


@dataclass(frozen=True)
class MapView:
    revision: int
    cells: dict
    status: dict


class ObservationWorker:
    """Own/copy/account/persist observations away from control renewal.

    submit borrows the driver's parsed observation until admission finishes.
    The driver must never mutate observations after submission. Published cell
    records are owned by SpatialMemory and replaced, never edited in place.
    Distinct samples cannot be silently coalesced: they may contain unique cells.
    """

    def __init__(self, memory):
        self.memory = memory
        self.pending = queue.Queue(2)
        self.error = None
        self.closed = False
        self.last_sample = None
        # What the lane is doing and since when: a gap ends the session's map, and
        # the caller's own error is often masked, so the log must name the cause.
        self.step = ("idle", time.monotonic())
        revision, cells = memory.planning_snapshot()
        self.latest = MapView(revision, cells, memory.status())
        self.thread = threading.Thread(
            target=self._run, name="mcb-map-admission", daemon=True
        )
        self.thread.start()

    def submit(self, observation):
        self.poll()
        self.memory.validate_observation(observation)
        coverage = observation.get("awareness", {}).get("coverage", {})
        tick = coverage.get("sample_tick")
        sample = (observation.get("awareness", {}).get("revision"), tick)
        if tick is not None and sample == self.last_sample:
            return
        if len(observation.get("visible_blocks", [])) > NATIVE_SAMPLE_LIMIT:
            self.memory.gap = True
            log.warning(
                "map gap: a sample of %d cells exceeds the native bound %d",
                len(observation["visible_blocks"]),
                NATIVE_SAMPLE_LIMIT,
            )
            raise RuntimeError("Observation admission sample exceeds native bounds")
        try:
            # Backpressure, not a gap: a brief stall in the lane (archive writes, GC)
            # filled this 2-deep queue 37 minutes into large-house run
            # 20261117T114555584724Z and the gap ended the run. Waiting slows the
            # caller by a tick or two; only a lane stuck for SUBMIT_WAIT is a gap.
            self.pending.put(observation, timeout=SUBMIT_WAIT)
        except queue.Full as error:
            self.memory.gap = True
            step, since = self.step
            log.warning(
                "map gap: the admission lane has been in %s for %.1f s (queue full "
                "for %.1f s)",
                step,
                time.monotonic() - since,
                SUBMIT_WAIT,
            )
            raise RuntimeError(
                "Observation admission queue full; rescan required"
            ) from error
        self.last_sample = sample

    def poll(self):
        if self.closed:
            raise RuntimeError("Observation worker is closed")
        if self.error is not None:
            raise RuntimeError("Background map admission failed") from self.error
        self.memory._check()
        return self.latest

    def _run(self):
        while True:
            observation = self.pending.get()
            try:
                if observation is None:
                    return
                if self.error is not None:
                    continue
                self.step = ("ingest", time.monotonic())
                self.memory.ingest(observation)
                self.step = ("recall", time.monotonic())
                self.memory.recall_surroundings()
                self.step = ("snapshot", time.monotonic())
                revision, cells = self.memory.planning_snapshot()
                self.latest = MapView(revision, cells, self.memory.status())
            except Exception as error:
                # The lane's first error is the cause even when the driver flagged the
                # gap first (a full queue while this step was stuck); a later one is
                # the gap itself, repeated.
                if self.error is None and "Map observation gap" not in str(error):
                    step, since = self.step
                    log.warning(
                        "map gap: %s failed after %.1f s: %r",
                        step,
                        time.monotonic() - since,
                        error,
                    )
                self.error = error
                self.memory.gap = True
            finally:
                self.step = ("idle", time.monotonic())
                self.pending.task_done()

    def close(self):
        if self.closed:
            return
        try:
            self.pending.put(None, timeout=10)
            self.thread.join(timeout=10)
            if self.thread.is_alive():
                raise RuntimeError("Observation worker did not stop")
            if self.error is not None:
                raise RuntimeError("Background map admission failed") from self.error
        finally:
            self.closed = True
