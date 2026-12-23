"""The companion's thin client of its Java body, over ``Bridge``.

The body (mcb-body) plans, walks, edits and reads the live world; Python asks. This
class holds only what the host and the lab scripts read from the body's own state
(``observe``, ``position``, ``inventory``, ``food``, ``health``, ``entities``) and the
one generic op call (``op``; ``wear`` and ``trial`` are named ones). A walk is one
``goto`` (``mclab.jobs_client.walk``), a task is one job (``mclab.jobs_client``),
and a read of the world is ``mclab.jobs_client.world_states``: nothing here remembers
a block.

Assumptions (the coordinator verifies them live)
1. A companion session is a ``natural_start`` episode (``start_session``): ``/policy``
   state is ``running``, a far goal and a huge tick limit keep it open. Body ops are
   accepted while it runs, and the lab ``kit`` op works in it.
2. Op ``_failed`` events map to ``Result(False, reason, data)``; a ``rejected`` event
   maps to ``Result(False, "rejected:<reason>")``; a wall timeout to
   ``Result(False, "timeout")``. ``bridge.wait`` heartbeats while waiting.
3. Entities come from ``visible_entities`` (``uuid``, ``type``, ``position``, items with
   ``item``/``count``), food from ``body.food``, inventory from ``body.inventory``.
"""

from __future__ import annotations

import math
import time
from collections.abc import Callable
from contextlib import contextmanager
from pathlib import Path
from typing import NamedTuple

from mclab.awareness import Awareness
from mclab.bridge import REJECTIONS
from mclab.paths import SERVER
from mclab.recorded_bridge import RecordedBridge, new_identity, policy_state

Pos = tuple[int, int, int]

OP_TIMEOUT_S = 20.0
OP_TIMEOUTS = {
    "break_block": 45.0,
    "attack_entity": 30.0,
    "eat": 20.0,
    "wind_lift": 30.0,  # a run-up, the throw, the cooldown and the landing
}
# The lab episode a companion job runs in: the mod's companion cap (NaturalRun,
# ~16.7 h). 100 000 ticks (83 min) ended run 20261117T200337044791Z mid-roof, and
# every plan after it was cancelled.
COMPANION_TICK_LIMIT = 1_200_000


class Result(NamedTuple):
    ok: bool
    reason: str | None = None
    data: dict = {}  # noqa: RUF012 - never mutated


class BodyDied(RuntimeError):
    """The body is dead: its observation carries no position. ``result`` is what its
    job had done by then (None: its kind doesn't say)."""

    result: dict | None = None


class CompanionBody:
    def __init__(self, bridge):
        self.bridge = bridge
        self._obs: dict = {}
        self._inv: dict[str, int] = {}
        self._inv_at = -math.inf  # how fresh _inv is (_set_inventory)
        self.log: list[dict] = []  # one row per op, for the results folder

    # --- observation -------------------------------------------------------
    def observe(self) -> dict:
        """Fetch one policy observation and keep its inventory."""
        obs = policy_state(self.bridge)
        self._obs = obs
        self._set_inventory(obs.get("body", {}).get("inventory"), obs.get("tick"))
        return obs

    def _set_inventory(self, stacks, tick=None, *, op=False) -> None:
        """Keep the newest inventory. Snapshots (/state, /policy) are published at
        the end of the tick they are stamped with, but the body runs ops at the
        start of the next one, before the server bumps its count, so an op stamped
        T happened after the snapshot stamped T: an op ranks half a tick later.
        Run 20261122T142224546926Z replanned from the snapshot stamped with its
        craft's own tick and crafted planks again from logs it had used up.
        Unstamped stacks (offline fakes) always apply."""
        if stacks is None:
            return
        if tick is not None:
            at = float(tick) + (0.5 if op else 0.0)
            if at < self._inv_at:
                return
            self._inv_at = at
        inv: dict[str, int] = {}
        for stack in stacks:
            inv[stack["item"]] = inv.get(stack["item"], 0) + stack["count"]
        self._inv = inv

    def position(self) -> Pos:
        """The feet cell, fresh from the small /state (an observation kept from the
        last observe() goes stale the moment the body walks); /policy only when the
        bridge has no /state. A body with no position is dead."""
        body = self._state_body()
        if body is None:
            body = self.observe()["body"]
        pos = body.get("position")
        if pos is None:
            raise BodyDied("the body has no position: it is dead")
        x, y, z = pos
        return (math.floor(x), math.floor(y + 1e-6), math.floor(z))

    def _state_body(self) -> dict | None:
        """The body block of the bridge's small /state: it carries the held inventory,
        food and health already, so the gather loop's many reads of them need no
        /policy round trip (run 20261116T181120247153Z: ~1 s each, 12-75 s standstills).
        None when the bridge has no /state or it holds no body."""
        state = getattr(self.bridge, "state", None)
        return (state().get("body") or None) if state is not None else None

    def inventory(self) -> dict[str, int]:
        """Fresh from the body: an op result's inventory predates the pickup of its
        own drop, so a stale count made each replan ask for more stone (run
        20261102T042713034884Z: five stone passes, 102 cobblestone), unless that
        /state predates the last op (_set_inventory)."""
        state = getattr(self.bridge, "state", None)
        snap = state() if state is not None else {}
        body = snap.get("body") or None
        if body is None or body.get("inventory") is None:
            self.observe()
        else:
            self._set_inventory(body["inventory"], snap.get("tick"))
        return dict(self._inv)

    def food(self) -> int:
        body = self._state_body()
        if body is None or body.get("food") is None:
            body = self.observe()["body"]
        return int(body.get("food", 20))

    def health(self) -> float:
        body = self._state_body()
        if body is None or body.get("health") is None:
            body = self.observe()["body"]
        return float(body.get("health", 20.0))

    def entities(self) -> list[dict]:
        """From the small /state (it carries visible_entities); /policy only when
        it does not."""
        state = getattr(self.bridge, "state", None)
        found = state().get("visible_entities") if state is not None else None
        if found is None:
            found = self.observe().get("visible_entities")
        return list(found or ())

    def wait_ticks(self, ticks: int) -> None:
        self.bridge.ticks(ticks)

    # --- ops ---------------------------------------------------------------
    def _await(self, op: str, payload: dict, timeout: float):
        sequence = payload["sequence"]
        kinds = {f"{op}_done", f"{op}_failed"} | REJECTIONS

        def find():
            for event in reversed(self.bridge.events):
                if (
                    event["type"] in kinds
                    and int(event["data"].get("request_sequence", -1)) == sequence
                ):
                    return event
            return None

        self.bridge.wait(lambda _state: find() is not None, timeout=timeout)
        return find()

    def op(
        self, name: str, /, **fields
    ) -> Result:  # positional-only: arena ops carry a ``name`` field
        payload = self.bridge.send(name, **fields)
        try:
            event = self._await(name, payload, OP_TIMEOUTS.get(name, OP_TIMEOUT_S))
        except TimeoutError:
            result = Result(False, "timeout")
        else:
            data = dict(event["data"])
            self._set_inventory(data.get("inventory"), event.get("tick"), op=True)
            if event["type"] == f"{name}_done":
                result = Result(True, None, data)
            elif event["type"] == f"{name}_failed":
                result = Result(False, str(data.get("reason", "failed")), data)
            else:
                result = Result(False, f"rejected:{data.get('reason')}", data)
        self.log.append({"op": name, "ok": result.ok, "reason": result.reason})
        return result

    def trial(self, **spec) -> Result:
        """Operator combat trials only (BODY_ACTION_OPS ``trial``): clear the area and
        the inventory, give, heal, set the time, summon. Never an intent or a tool."""
        return self.op("trial", **spec)

    def boss_scene(self, **spec) -> Result:
        """Operator boss fights only, on the play instance (BODY_ACTION_OPS
        ``boss_scene``): build the boss scene and the boss itself. Never an intent."""
        return self.op("boss_scene", **spec)

    def wind_lift(
        self, method: str = "jump", throw_after_jump: int | None = None
    ) -> Result:
        """Operator measurement only (BODY_ACTION_OPS ``wind_lift``): launch the body
        once on flat ground by a wind charge at its feet, ``method`` ``stand``, ``jump``
        or ``sprint_jump``, and report the ``peak`` rise, the ``cooldown_ticks`` and
        the ``air_ticks`` of that one throw. ``throw_after_jump`` asks for another
        timing than the body's own, in ticks (negative: the throw goes first). Never
        an intent or a tool."""
        timing = {}
        if throw_after_jump is not None:
            timing["throw_after_jump"] = throw_after_jump
        return self.op("wind_lift", method=method, **timing)

    def wear(self) -> Result:
        """Put on the best armor carried in each slot and a shield in the off hand
        (BODY_ACTION_OPS ``wear``); data: ``put_on``, ``worn`` by slot, ``armor``."""
        return self.op("wear")


# --- live session helpers (scripts) ---------------------------------------------


def open_bridge(folder, budget: int = 100000, log_level=None) -> RecordedBridge:
    """The recorded bridge of a run folder. ``log_level`` (lab or live) is explicit,
    else MCB_LOG_LEVEL, else lab: lab scripts keep today's full detail."""
    bridge = RecordedBridge(folder / "events.sqlite3", log_level)
    bridge.budget = budget
    bridge.synchronize()
    return bridge


def _raise_interrupt(*_):
    raise KeyboardInterrupt


@contextmanager
def companion_world(seed: int | None):
    """Run in a fresh copy of natural seed `seed` (the lab `world` is flat), then
    restore the lab world and restart the server. None: keep the current world.
    Ctrl+C, SIGTERM and Ctrl+Break unwind through the restore; a hard kill leaves a
    properties backup that the next natural_world restores."""
    if seed is None:
        yield
        return
    import signal
    import threading

    from mclab import natural_world

    saved = {}
    if threading.current_thread() is threading.main_thread():
        for name in ("SIGTERM", "SIGBREAK"):
            if (number := getattr(signal, name, None)) is not None:
                saved[number] = signal.signal(number, _raise_interrupt)
    try:
        with natural_world.natural_world(seed):
            natural_world.restore(
                seed, stopped=True
            )  # fresh snapshot copy, server started
            yield
    finally:
        try:
            natural_world.start()
        finally:
            for number, handler in saved.items():
                signal.signal(number, handler)


def _level_dir():
    for line in (SERVER / "server.properties").read_text().splitlines():
        if line.startswith("level-name="):
            return SERVER / line.split("=", 1)[1].strip()
    return SERVER / "world"


def await_sampled_stream(bridge, timeout: float = 60.0) -> dict:
    """Wait on /state (never /policy) until the stream runs and the sensor has
    sampled: before that the observation is an empty placeholder (tick -100).
    Shared by start_session (lab episode) and the companion host's own spawn."""
    deadline = time.monotonic() + timeout
    while True:
        state = bridge.http("/state")
        sampled = state.get("awareness", {}).get("sample_tick")
        if state["state"] == "running" and isinstance(sampled, int) and sampled >= 0:
            return state
        if time.monotonic() > deadline:
            raise RuntimeError("Policy stream did not reach a sampled running state")
        time.sleep(0.05)


def run_switch(folder, *, on: bool) -> Callable[[], bool]:
    """The markers' switch of a run folder: ``<folder>/MARKERS``, created when the run
    starts with its markers on. Create or delete the file to flip them while it runs."""
    flag = Path(folder) / "MARKERS"
    if on:
        flag.touch()
    return flag.exists


class MarkerSwitch:
    """Sends ``natural_markers show`` when the switch flips. The lab draws them (a green
    ring at each body's stance, a yellow outline round its work block) from what each
    body publishes, so no position is sent; nothing at all while off."""

    def __init__(self, client, switch: Callable[[], bool]):
        self.client, self.switch, self.on = client, switch, False

    def poll(self) -> None:
        on = bool(self.switch())
        if on != self.on:
            self.on = on
            self.client.send("natural_markers", show=on)


def start_session(
    bridge,
    start,
    *,
    awareness: Awareness | None = None,
    markers: Callable[[], bool] | None = None,
) -> CompanionBody:
    """Begin the long ``natural_start`` episode that keeps /policy and the follower
    open, and return the body. Needs an idle lab. ``markers``: a switch (see
    ``run_switch``) for the in-game markers, followed with every state read; None:
    never shown."""
    awareness = awareness or Awareness()
    new_identity(bridge, "companion")
    request = bridge.send(
        "natural_start",
        subject="carpet_body",
        player="",
        start=list(start),
        goal=[start[0] + 4000, start[1], start[2]],
        yaw=0,
        goal_radius=3,
        tick_limit=COMPANION_TICK_LIMIT,
        mobs=False,
        stall_ticks=0,
        awareness=awareness.payload(),
    )
    bridge.acknowledge(request, "natural_accepted", timeout=10)
    await_sampled_stream(bridge)
    if markers is not None:
        switch = MarkerSwitch(bridge, markers)
        switch.poll()  # shown from the start when switched on
        bridge.watchers.append(switch.poll)
    body = CompanionBody(bridge)
    body.observe()
    return body


END_REPLY_S = 20.0  # a despawn is answered within a few server ticks


def end_session(bridge) -> None:
    started = time.perf_counter()
    despawns = bool(bridge.body_name)  # natural_stop despawns a body it spawned
    request = bridge.send("natural_stop")  # a stop, then the despawn after it
    bridge.acknowledge(request, "received")
    # `despawned` ends the run's active interval in its log (the battery's
    # standstill check); closing the bridge on `received` could lose it
    # (battery natural-ops 20261130T130325133723Z, UNSURE).
    if despawns:
        bridge.wait(
            lambda _state: any(
                e["type"] == "despawned"
                and int(e["data"].get("request_sequence", -1)) > request["sequence"]
                for e in bridge.events
            ),
            timeout=END_REPLY_S,
            heartbeat=False,
        )
    print(f"end_session: stop acknowledged {time.perf_counter() - started:.2f}s")
