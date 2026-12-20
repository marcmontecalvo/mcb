"""The dashboard's ``/api/kits*`` routes: thin proxies to the mod's ``arena_kits`` op.

The mod owns the kit library (catalog, validation, power score, give list, storage in
``runtime/arena-kits.json``); this module only maps a route to an op and the mod's
answer or refusal to the status and JSON the kit builder (``ui/src/kits.ts``) reads.
With the arena server down the routes answer 503 and say why: there is no Python copy
of the kit rules to fall back on.
"""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

from mclab.arena.client import ArenaClient, ArenaError
from mclab.arena_kit_directory import default_client

Reply = tuple[int, dict[str, Any]]

# The mod's refusal reasons that are not a 400: a built-in kit is read-only (403), an
# unknown kit is not found (404), an id already taken is a conflict (409).
_STATUS = {"readonly_builtin": 403, "not_found": 404, "duplicate_id": 409}
# The bridge could not be reached, or did not answer: the arena server is not running.
_DOWN = frozenset({"server_not_running", "unreachable", "timeout"})


def _failure(error: ArenaError) -> Reply:
    if error.reason in _DOWN or error.reason.startswith("http_"):
        return 503, {
            "error": f"the arena server is not answering ({error})",
            "code": "arena_unavailable",
        }
    if error.issues:
        return 400, {
            "error": error.detail or error.reason,
            "code": error.reason,
            "errors": error.issues,
        }
    return _STATUS.get(error.reason, 400), {
        "error": error.detail or error.reason,
        "code": error.reason,
    }


def _run(client_factory: Callable[[], ArenaClient] | None, call) -> Reply:
    try:
        return 200, call((client_factory or default_client)())
    except ArenaError as error:
        return _failure(error)


def list_kits(client_factory: Callable[[], ArenaClient] | None = None) -> Reply:
    """``GET /api/kits``: ``{"kits", "catalog"}``."""

    def call(client: ArenaClient) -> dict:
        answer = client.list_kits(catalog=True)
        return {"kits": answer["kits"], "catalog": answer["catalog"]}

    return _run(client_factory, call)


def catalog(client_factory: Callable[[], ArenaClient] | None = None) -> Reply:
    """``GET /api/kits/catalog``."""
    return _run(client_factory, lambda client: client.kit_catalog()["catalog"])


def get_kit(
    kit_id: str, client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``GET /api/kits/<id>``."""
    return _run(client_factory, lambda client: client.get_kit(kit_id)["kit"])


def create_kit(
    kit: dict, client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``POST /api/kits``."""
    return _run(client_factory, lambda client: client.create_kit(kit)["kit"])


def check_kit(
    kit: dict, client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``POST /api/kits/validate``: ``{"valid", "kit", "power", "compiled"}``."""
    return _run(client_factory, lambda client: client.check_kit(kit))


def update_kit(
    kit_id: str,
    kit: dict,
    client_factory: Callable[[], ArenaClient] | None = None,
) -> Reply:
    """``PUT /api/kits/<id>``."""
    return _run(client_factory, lambda client: client.update_kit(kit_id, kit)["kit"])


def delete_kit(
    kit_id: str, client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``DELETE /api/kits/<id>``: ``{"deleted": id}``."""
    return _run(client_factory, lambda client: client.delete_kit(kit_id))


def duplicate_kit(
    kit_id: str,
    request: dict,
    client_factory: Callable[[], ArenaClient] | None = None,
) -> Reply:
    """``POST /api/kits/<id>/duplicate``: the body's ``name``, ``id`` (the copy's id),
    ``description`` and, from a caller that has one, ``tweak``."""
    return _run(
        client_factory,
        lambda client: client.duplicate_kit(
            kit_id,
            name=request.get("name"),
            new_id=request.get("id"),
            description=request.get("description"),
            tweak=request.get("tweak"),
        )["kit"],
    )
