"""Sends the lobby's state to the arena mod, which words and draws everything.

The menus, signs, floating board, sidebar and "ready up again" titles are Java's
(``core.arena.lobby``, docs/LOBBY_MENU.md). Python still owns the lobby itself, so it
sends the whole state (``ArenaLobby.snapshot()``) whenever that changed."""

from __future__ import annotations

import json
import logging
import math
import threading
from collections.abc import Callable, Mapping, Sequence
from typing import Any

log = logging.getLogger(__name__)


def _key(state: Mapping[str, Any]) -> str:
    """What makes one state differ from the last sent: all of it, the countdown by
    the second the players see."""
    left = state["countdown_remaining_s"]
    seconds = None if left is None else math.ceil(left)
    return json.dumps({**state, "countdown_remaining_s": seconds}, sort_keys=True)


class LobbySender:
    """``send(**fields)`` is ``ArenaClient.lobby_view``. A failed send is logged and
    swallowed (the lobby must never be blocked by its screens) and goes out again
    with the next tick."""

    def __init__(self, send: Callable[..., Any], lobby: Any):
        self._send, self.lobby = send, lobby
        # reading the lobby and sending it are one step: an older state never follows
        # a newer one
        self._lock = threading.RLock()
        self._sent: str | None = None  # the key of the state the mod has
        self._close: list[str] = []
        self._saved: list[str] = []
        self._actionbar: dict[str, Mapping[str, Any]] = {}

    def publish(
        self,
        *,
        show: Mapping[str, Mapping[str, Any]] | None = None,
        close: Sequence[str] = (),
        actionbar: Mapping[str, Mapping[str, Any]] | None = None,
        saved: Sequence[str] = (),
    ) -> bool:
        """Send the state with an answer to a player: ``show`` (screens to open),
        ``close`` (menus to shut), ``actionbar`` (lines above the hotbar) and
        ``saved`` (hosts whose settings draft was saved, so it goes). False when it was
        not sent; all but ``show`` then go out with the next send."""
        with self._lock:
            self._close += [n for n in close if n not in self._close]
            self._saved += [n for n in saved if n not in self._saved]
            self._actionbar.update(actionbar or {})
            state = self._read()
            return state is not None and self._push(state, show)

    def tick(self) -> None:
        """Send what changed since the last send, or what that one failed to carry."""
        with self._lock:
            state = self._read()
            if state is None:
                return
            waiting = self._close or self._saved or self._actionbar
            if waiting or _key(state) != self._sent:
                self._push(state, None)

    def _read(self) -> Mapping[str, Any] | None:
        try:
            return self.lobby.snapshot()
        except Exception:  # noqa: BLE001
            log.warning("the lobby could not be read", exc_info=True)
            return None

    def _push(self, state: Mapping[str, Any], show) -> bool:
        answer = {
            "show": dict(show or {}),
            "close": list(self._close),
            "actionbar": dict(self._actionbar),
            "saved": list(self._saved),
        }
        try:
            self._send(state=state, **{k: v for k, v in answer.items() if v})
        except Exception:  # noqa: BLE001
            log.warning("lobby view not sent; will retry", exc_info=True)
            self._sent = None
            return False
        self._sent = _key(state)
        self._close, self._saved, self._actionbar = [], [], {}
        return True
