"""The dashboard's ``/api/lobby`` routes: thin proxies to the mod's ``arena_lobby`` op.

The lobby lives in the arena mod. ``GET /api/lobby`` answers its whole state, and
``POST /api/lobby/action`` does what a click in the game does, as the named player.
With the arena server down both answer 503 and say why.
"""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

from mclab import arena_kit_api
from mclab.arena.client import ArenaClient, ArenaError

Reply = tuple[int, dict[str, Any]]

# The lobby's refusals (LobbyRefusal) that are not a 400.
_STATUS = {"stale_revision": 409, "frozen": 409, "permission_denied": 403}


def _ask(client_factory: Callable[[], ArenaClient] | None, do: str, **fields) -> Reply:
    try:
        client = (client_factory or arena_kit_api.default_client)()
        return 200, client.lobby(do, **fields)
    except ArenaError as error:
        return arena_kit_api.failure(error)


def state(client_factory: Callable[[], ArenaClient] | None = None) -> Reply:
    """``GET /api/lobby``: the lobby's snapshot."""
    status, body = _ask(client_factory, "state")
    return status, body["lobby"] if status == 200 else body


def act(
    request: dict[str, Any], client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``POST /api/lobby/action``: ``request`` is the action with ``actor`` (a player's
    name) and ``operator`` (may do what only the host may)."""
    status, body = _ask(
        client_factory,
        "act",
        player=str(request.get("actor") or "operator"),
        payload=request,
        operator=bool(request.get("operator", False)),
    )
    if status != 200 or body["ok"]:
        return status, body
    return _STATUS.get(body["code"], 400), {
        "error": body["message"],
        "code": body["code"],
        "revision": body["revision"],
    }
