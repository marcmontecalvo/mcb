"""A bridge that records every event and observation of a live attempt.

The writer thread owns its own SQLite connection, so a recording never delays the
controls. ``new_identity`` moves a bridge to a fresh episode and body between attempts.
"""

import gc
import json
import queue
import threading
import time
from contextlib import nullcontext
from uuid import uuid4

from mclab.bridge import Bridge
from mclab.recorder import EpisodeRecorder


class RecordedBridge(Bridge):
    recorder: EpisodeRecorder | None = None
    policy_memory = None
    last_resource_tick = -20

    def __init__(self, output, log_level=None):
        super().__init__(output, log_level)
        # One native poll can return the entire 2048-event ring. Leave another
        # 256 slots for in-flight writes and local request/observation records.
        self.record_queue = queue.Queue(maxsize=2304)
        self.writer_error = None
        self.writer_stage = "starting"
        self.writer_progress = time.monotonic()
        self.writer = threading.Thread(target=self._write_records, daemon=True)
        self.writer.start()

    def _write_records(self):
        database = None
        try:
            while True:
                value = self.record_queue.get()
                batch = [value]
                try:
                    if value is None:
                        return
                    if self.recorder is not None:
                        if database is None:
                            self.writer_stage = "opening_database"
                            database = EpisodeRecorder(self.recorder.path)
                    # Drain only already queued work; never delay controls to
                    # fill a batch. Shutdown is submitted after a flush.
                    while len(batch) < 128:
                        try:
                            batch.append(self.record_queue.get_nowait())
                        except queue.Empty:
                            break
                    self.writer_stage = "writing_batch"
                    with database.batch() if database is not None else nullcontext():
                        for record in batch:
                            if record is None:
                                raise RuntimeError("Recorder stopped before flush")
                            payload_json = json.dumps(
                                record["payload"],
                                allow_nan=False,
                                separators=(",", ":"),
                            )
                            self.stream.add(record, payload_json)
                            if database is not None:
                                database._insert_event(
                                    record["run_id"],
                                    record["sequence"],
                                    record["episode_id"],
                                    record["type"],
                                    record["monotonic_ns"],
                                    payload_json,
                                )
                        self.stream.flush()
                        self.writer_stage = "committing_batch"
                    self.writer_progress = time.monotonic()
                    self.writer_stage = "waiting"
                except Exception as error:
                    # Publish failure before task_done makes the queue empty.
                    self.writer_error = error
                    raise
                finally:
                    for _ in batch:
                        self.record_queue.task_done()
        except Exception as error:
            self.writer_error = error
        finally:
            if database is not None:
                database.close()
            try:
                self.stream.close()
            except Exception as error:
                self.writer_error = error

    def record(self, kind, payload):
        if self.writer_error is not None:
            raise RuntimeError("Episode recording failed") from self.writer_error
        if not self.writes(kind, payload):  # the level leaves it out of the log
            return
        with self._record_lock:  # the silence watchdog records too
            self.record_sequence += 1
            sequence = self.record_sequence
        # Transport payloads are immutable after enqueue. Assign identities and
        # capture time here; the writer owns its own SQLite connection.
        value = {
            "schema_version": 1,
            "run_id": self.run_id,
            "episode_id": self.episode_id,
            "body_id": self.body_id,
            "sequence": sequence,
            "monotonic_ns": time.monotonic_ns(),
            "type": kind,
            "payload": payload,
        }
        try:
            self.record_queue.put_nowait(value)
        except queue.Full:
            self.writer_error = RuntimeError(
                "Critical recorder queue overflow; "
                f"kind={kind}, writer_stage={self.writer_stage}, "
                f"seconds_since_commit={time.monotonic() - self.writer_progress:.3f}"
            )
            raise RuntimeError(f"{self.writer_error}; attempt invalid") from None

    def flush_recording(self):
        deadline = time.monotonic() + 10
        while self.record_queue.unfinished_tasks:
            if self.writer_error is not None:
                raise RuntimeError("Episode recording failed") from self.writer_error
            if time.monotonic() >= deadline:
                raise RuntimeError("Episode recording flush deadline exceeded")
            time.sleep(0.005)
        if self.writer_error is not None:
            raise RuntimeError("Episode recording failed") from self.writer_error

    def close(self):
        failure = None
        started = time.perf_counter()
        try:
            self.flush_recording()
        except Exception as error:
            failure = error
        if self.writer.is_alive():
            try:
                self.record_queue.put(None, timeout=1)
            except queue.Full:
                failure = RuntimeError("Recorder shutdown queue remained full")
            self.writer.join(timeout=10)
        if self.writer.is_alive():
            raise RuntimeError("Recorder writer did not stop; recording invalid")
        print(f"bridge.close: recorder stopped {time.perf_counter() - started:.2f}s")
        super().close()
        if failure or self.writer_error:
            raise RuntimeError("Episode recording failed during shutdown") from (
                failure or self.writer_error
            )


def terminal_event(client: Bridge) -> dict | None:
    return next(
        (
            event
            for event in reversed(client.events)
            if event["type"] == "course_episode_complete"
            and event.get("run_id") == client.run_id
            and event.get("episode_id") == client.episode_id
            and event.get("body_id") == client.body_id
        ),
        None,
    )


class PolicyMapRecorder:
    """Replayable observed-cell memory; absent cells remain unknown, never air."""

    def __init__(self):
        self.cells = {}
        self.observations = 0
        self.awareness_key = None

    def update(self, observation: dict) -> tuple[str, dict]:
        awareness = observation.get("awareness", {})
        key = (
            observation.get("sensor_profile"),
            awareness.get("revision"),
            json.dumps(awareness.get("config", {}), sort_keys=True),
        )
        if key != self.awareness_key:
            self.cells.clear()
            self.observations = 0
            self.awareness_key = key
        self.observations += 1
        changes = []
        for block in observation.get("visible_blocks", []):
            cell = {
                **block,
                "observed_tick": block.get("observed_tick", observation["tick"]),
            }
            key = tuple(block["position"])
            if self.cells.get(key) != cell:
                self.cells[key] = cell
                changes.append(cell)
        full = self.observations == 1 or self.observations % 20 == 0
        return ("policy_map_full" if full else "policy_map_delta"), {
            "tick": observation["tick"],
            "unknown_is_air": False,
            "sensor_profile": observation.get("sensor_profile"),
            "awareness": awareness,
            "cells": list(self.cells.values()) if full else changes,
        }


def new_identity(client: Bridge, prefix: str) -> None:
    """Move a bridge to a fresh episode and body, releasing the last one's history."""
    # Historical payloads already live in JSONL/SQLite. Retaining their objects
    # across episodes grows the heap and makes event searches/GC progressively
    # slower. Flush before releasing them, while policy admission is closed.
    client.flush_recording()
    client.events.clear()
    client.samples.clear()
    started = time.monotonic_ns()
    gc.unfreeze()  # the silence watchdog freezes survivors; this one walks all
    collected = gc.collect()
    client.record(
        "between_episode_gc",
        {
            "collected_objects": collected,
            "duration_ms": (time.monotonic_ns() - started) / 1_000_000,
        },
    )
    client.episode_id = prefix + "-" + uuid4().hex[:12]
    client.body_id = "body-" + uuid4().hex[:12]
    client.policy_memory = PolicyMapRecorder()
    client.last_resource_tick = -20


def policy_state(client: Bridge, *, record=True) -> dict:
    client.state()  # Heartbeat and evaluator event recording never reach decide().
    started = time.perf_counter_ns()
    observation = client.http("/policy")
    latency_ms = (time.perf_counter_ns() - started) / 1_000_000
    for key in ("run_id", "episode_id", "body_id"):
        if observation.get(key) != getattr(client, key):
            raise RuntimeError("Policy observation belongs to another attempt")
    client.pending_policy = (observation, latency_ms, time.monotonic_ns())
    if record:
        record_pending_policy(client)
    return observation


def record_pending_policy(client: Bridge):
    pending = getattr(client, "pending_policy", None)
    if pending is None:
        return
    observation, latency_ms, captured_ns = pending
    client.pending_policy = None
    client.record(
        "policy_observation", {**observation, "captured_monotonic_ns": captured_ns}
    )
    memory = getattr(client, "policy_memory", None)
    if memory is not None:
        kind, payload = memory.update(observation)
        client.record(kind, payload)
    if observation["tick"] - getattr(client, "last_resource_tick", -20) >= 20:
        client.record(
            "resource_sample",
            {
                "tick": observation["tick"],
                "policy_http_latency_ms": latency_ms,
                "policy_wire_bytes": getattr(client, "last_policy_wire_bytes", None),
                "timing_clock": "perf_counter_ns",
                "server": observation.get("resources", {"status": "unavailable"}),
            },
        )
        client.last_resource_tick = observation["tick"]
