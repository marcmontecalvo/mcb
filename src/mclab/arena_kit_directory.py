"""The lobby's view of the kit library: the mod's ``arena_kits`` op, briefly cached.

The kit library (catalog, validation, storage) lives in the arena mod. The lobby only
needs to know which kits exist (to check a pick, a pool or a setting) and to ask the
mod for a copy with edits; this module asks, and keeps the answer for a few seconds
so a menu that checks ten kits asks once. With the arena server down it raises
``KitDirectoryError`` (code ``arena_unavailable``): there is no local copy to fall
back on.
"""

from __future__ import annotations

import threading
import time
from collections.abc import Callable
from typing import Any

from mclab.arena.client import ArenaClient, ArenaError

CACHE_SECONDS = 2.0
# The mod could not be reached or did not answer.
_DOWN = frozenset({"server_not_running", "unreachable", "timeout"})

RANDOM_SENTINEL = "random"  # a kit id that means "roll one" (KitJson.RANDOM_SENTINEL)
KIT_MODES = ("uniform", "per_team", "class_picker", "everyone_random", "random_shared")


def default_client() -> ArenaClient:
    """A client for the arena server's body bridge (its own instance, not the lab's)."""
    from mclab import play_runs

    return play_runs._arena_client()


class KitDirectoryError(Exception):
    """The mod refused a kit request or could not be asked: ``code`` is its reason."""

    def __init__(self, message: str, *, code: str, issues: list[str] | None = None):
        super().__init__(message)
        self.code = code
        self.issues = list(issues or ())


def _error(error: ArenaError) -> KitDirectoryError:
    code = "arena_unavailable" if error.reason in _DOWN else error.reason
    detail = error.detail or error.reason
    if code == "arena_unavailable":
        detail = f"the arena server is not answering ({error})"
    return KitDirectoryError(detail, code=code, issues=error.issues)


class KitDirectory:
    """The kits the arena mod knows, for the lobby."""

    def __init__(
        self,
        client_factory: Callable[[], ArenaClient] | None = None,
        *,
        ttl: float | None = None,
        clock: Callable[[], float] = time.monotonic,
    ):
        self._client_factory = client_factory
        self._ttl = CACHE_SECONDS if ttl is None else ttl
        self._clock = clock
        self._lock = threading.Lock()
        self._cached: tuple[float, list[dict[str, Any]]] | None = None

    def _client(self) -> ArenaClient:
        return (self._client_factory or default_client)()

    def list_kits(self, *, include_compiled: bool = False) -> list[dict[str, Any]]:
        """Every kit (``include_compiled`` adds each one's give list: not cached)."""
        if include_compiled:
            return self._ask(
                lambda c: c.list_kits(include_compiled=True)["kits"],
            )
        with self._lock:
            now = self._clock()
            if self._cached is not None and now < self._cached[0]:
                return [dict(kit) for kit in self._cached[1]]
        kits = self._ask(lambda c: c.list_kits(include_compiled=False)["kits"])
        with self._lock:
            self._cached = (self._clock() + self._ttl, kits)
        return [dict(kit) for kit in kits]

    def has_kit(self, kit_id: str) -> bool:
        wanted = str(kit_id).strip().lower()
        return any(str(kit.get("id", "")).lower() == wanted for kit in self.list_kits())

    def clone_and_tweak(
        self,
        source_id: str,
        new_name: str,
        *,
        new_id: str | None = None,
        description: str | None = None,
        add_items: list[dict[str, Any]] | None = None,
        remove_items: list[str] | None = None,
        replace_items: dict[str, dict[str, Any]] | None = None,
        enchant_tweaks: dict[str, dict[str, int | None]] | None = None,
    ) -> dict[str, Any]:
        """A saved copy of ``source_id`` named ``new_name`` with the edits applied; the
        mod validates the result and refuses it when it breaks the rules."""
        edits = {
            "add_items": add_items,
            "remove_items": remove_items,
            "replace_items": replace_items,
            "enchant_tweaks": enchant_tweaks,
        }
        tweak = {k: v for k, v in edits.items() if v}
        made = self._ask(
            lambda c: c.duplicate_kit(
                source_id,
                name=new_name,
                new_id=new_id,
                description=description,
                tweak=tweak or None,
            )["kit"]
        )
        self.forget()
        return made

    def forget(self) -> None:
        """Drop the cached list (a kit was made or changed)."""
        with self._lock:
            self._cached = None

    def _ask(self, call: Callable[[ArenaClient], Any]) -> Any:
        try:
            return call(self._client())
        except ArenaError as error:
            raise _error(error) from error
