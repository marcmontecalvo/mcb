"""Opening and closing the extra bodies of a multi-bot build (``multi_build``).

The lab episode (``start_session``) owns bot 1. Every further body joins the same
server the way the companion host's own spawn does: a ``spawn`` with ``coexist`` that
adds a body instead of taking over, on a body-only bridge of its own (``lab`` off, so
its ``/state`` is its body's alone) scoped to its own ``body_id``. The lab mod's kit
only accepts the episode's identity, so tools reach an extra body through bot 1's
bridge, naming the body (``kit`` with ``player``).
"""

from __future__ import annotations

import logging
from collections.abc import Callable
from pathlib import Path

from mclab.companion_body import CompanionBody, await_sampled_stream, open_bridge
from mclab.multi_build import Bot, spawn_cells
from mclab.recorded_bridge import new_identity

log = logging.getLogger(__name__)
DESPAWN_TIMEOUT_S = 20


def join_session(k: int, folder: Path, cell: tuple, *, policy: dict) -> Bot:
    """Spawn a body at feet cell ``cell`` and wrap it for the build: its own bridge
    (events in ``folder``) and the same awareness as bot 1. ``policy``:
    ``run_config.policies(config)``. The cell was read standable from the live
    world a moment ago (``multi_build.live_standable``)."""
    awareness = policy["awareness"]
    bridge = open_bridge(folder, budget=None)
    try:
        new_identity(bridge, "companion")
        bridge.policy_memory = None
        bridge.lab = False  # body-only, like the play server's clients
        bridge.scoped = True
        x, y, z = cell
        request = bridge.send(
            "spawn",
            position=[x + 0.5, y, z + 0.5],
            yaw=0.0,
            replace=True,
            coexist=True,  # add a body: don't take over the lab episode's
            stream=True,
            extended_observation=True,
            awareness=awareness.payload(),
        )
        bridge.acknowledge(request, "spawn_requested", timeout=10)
        await_sampled_stream(bridge)
        body = CompanionBody(bridge)
    except BaseException:
        _release(bridge, despawn=bridge.body_name is not None)
        raise
    return Bot(k=k, bridge=bridge, body=body, folder=folder, name=bridge.body_name)


def _release(bridge, *, despawn: bool) -> None:
    """Every step is tried: a failed despawn must not leave the bridge open."""
    steps: list[tuple[str, Callable[[], object]]] = []
    if despawn:
        steps.append(
            (
                "despawn",
                lambda: bridge.acknowledge(
                    bridge.send("despawn"), "despawned", timeout=DESPAWN_TIMEOUT_S
                ),
            )
        )
    steps.append(("bridge", bridge.close))
    for name, step in steps:
        try:
            step()
        except Exception as error:  # noqa: BLE001 - best effort, keep closing
            log.warning("extra bot close: %s failed: %s", name, error)


def spawn_extras(
    first: Bot,
    count: int,
    *,
    folder: Path,
    start: tuple,
    reserved,
    is_standable: Callable[[tuple], bool],
    tools: list[dict],
    give: Callable[[str, list[dict]], object],
    join: Callable[..., Bot],
) -> list[Bot]:
    """Bodies 2..``count`` beside bot 1. Bot 1's bridge turns ``scoped`` first, so
    its ``/state`` and ``/policy`` stay its own body's once there are others. ``give``
    hands ``tools`` to a body by name; ``join(k, folder, cell)`` opens one body."""
    first.bridge.scoped = True
    cells = spawn_cells(start, count - 1, is_standable, reserved=reserved)
    extras: list[Bot] = []
    try:
        for k, cell in enumerate(cells, start=2):
            bot = join(k, folder / f"bot-{k}", cell)
            extras.append(bot)
            if tools:
                give(bot.name, tools)
    except BaseException:
        close_extras(extras)
        raise
    first.bridge.crew = [bot.bridge for bot in extras]
    return extras


def close_extras(extras: list[Bot]) -> None:
    """Despawn the extra bodies and close their bridges."""
    for bot in extras:
        _release(bot.bridge, despawn=True)
