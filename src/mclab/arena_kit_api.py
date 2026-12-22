"""The dashboard's ``/api/kits*`` routes: thin proxies to the mod's ``arena_kits`` op.

The mod owns the kit library (catalog, validation, power score, give list, storage in
``runtime/arena-kits.json``); this module only maps a route to an op and the mod's
answer or refusal to the status and JSON the kit builder (``ui/src/kits.ts``) reads.
With the arena server down the routes answer 503 and say why: there is no Python copy
of the kit rules to fall back on.
"""

from __future__ import annotations

import hashlib
import shutil
from collections.abc import Callable
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from mclab.arena.client import ArenaClient, ArenaError

Reply = tuple[int, dict[str, Any]]

# Every write keeps a dated copy of the library first (a deleted kit is otherwise gone:
# the file is untracked), the newest this many.
BACKUPS_KEPT = 50

# The mod's refusal reasons that are not a 400: a built-in kit is read-only (403), an
# unknown kit is not found (404), an id already taken is a conflict (409).
_STATUS = {"readonly_builtin": 403, "not_found": 404, "duplicate_id": 409}


def kits_file() -> Path:
    from mclab.paths import RUNTIME

    return RUNTIME / "arena-kits.json"


def backup_kits() -> Path | None:
    """Copy the kit library to ``runtime/backups/arena-kits/arena-kits-<UTC>.json``
    unless the newest backup already holds the same bytes; prune to ``BACKUPS_KEPT``."""
    source = kits_file()
    if not source.is_file():
        return None
    folder = source.parent / "backups" / "arena-kits"
    folder.mkdir(parents=True, exist_ok=True)
    existing = sorted(folder.glob("arena-kits-*.json"))
    digest = hashlib.sha256(source.read_bytes()).digest()
    if existing and hashlib.sha256(existing[-1].read_bytes()).digest() == digest:
        return existing[-1]
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
    target = folder / f"arena-kits-{stamp}.json"
    shutil.copy2(source, target)
    for old in sorted(folder.glob("arena-kits-*.json"))[:-BACKUPS_KEPT]:
        old.unlink(missing_ok=True)
    return target


def _write(client_factory: Callable[[], ArenaClient] | None, call) -> Reply:
    backup_kits()
    return _run(client_factory, call)


def default_client() -> ArenaClient:
    """The arena instance's own client, also when this process is another instance's
    (the dashboard runs as the lab)."""
    from mclab import play_runs

    return play_runs._arena_client()


def failure(error: ArenaError) -> Reply:
    if error.server_down:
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
        return failure(error)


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
    return _write(client_factory, lambda client: client.create_kit(kit)["kit"])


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
    return _write(client_factory, lambda client: client.update_kit(kit_id, kit)["kit"])


def delete_kit(
    kit_id: str, client_factory: Callable[[], ArenaClient] | None = None
) -> Reply:
    """``DELETE /api/kits/<id>``: ``{"deleted": id}``."""
    return _write(client_factory, lambda client: client.delete_kit(kit_id))


def duplicate_kit(
    kit_id: str,
    request: dict,
    client_factory: Callable[[], ArenaClient] | None = None,
) -> Reply:
    """``POST /api/kits/<id>/duplicate``: the body's ``name``, ``id`` (the copy's id),
    ``description`` and, from a caller that has one, ``tweak``."""
    return _write(
        client_factory,
        lambda client: client.duplicate_kit(
            kit_id,
            name=request.get("name"),
            new_id=request.get("id"),
            description=request.get("description"),
            tweak=request.get("tweak"),
        )["kit"],
    )
