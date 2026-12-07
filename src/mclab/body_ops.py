"""The body ops the Python planners call, and what they return.

A body (``companion_body.CompanionBody`` live, ``gather_fake.FakeGatherBody`` in tests)
posts each op to the Java body and waits for its ``<op>_done`` / ``<op>_failed`` event
(docs/BODY_ACTION_OPS.md):

- ``place_block`` / ``use_block`` / ``break_block`` never walk. They return
  ``Result(True, data=event data)`` on done and ``Result(False, reason, data)`` on
  failed.
- ``goto_stance(target, reach, avoid)`` walks to a cell from which ``target`` is within
  ``reach`` with a clear line from the eye, never a feet cell in ``avoid``; False when
  no such stance is reachable.
- ``position()`` is the feet cell, ``world(x, y, z)`` the state string the body was
  *delivered* (None when unknown; never poll /policy for it), and ``inventory()`` maps
  item id to count from the latest op event.
"""

from __future__ import annotations

from collections.abc import Collection
from typing import NamedTuple, Protocol

Pos = tuple[int, int, int]

REACH = 4.5
# A failed op whose reason says the stance was wrong: ask for another stance.
# entity_in_way: a mob or player on the ray that did not move off within ~1 s.
STANCE_REASONS = frozenset({"out_of_reach", "state_unreachable", "entity_in_way"})


class Result(NamedTuple):
    ok: bool
    reason: str | None = None
    data: dict = {}  # noqa: RUF012 - never mutated


class BodyDied(RuntimeError):
    """The body is dead: its observation carries no position."""


class BodyOps(Protocol):
    def place_block(self, pos: Pos, state: str, item: str) -> Result: ...

    def use_block(self, pos: Pos, item: str | None = None) -> Result: ...

    def break_block(self, pos: Pos, tool: str | None = None) -> Result: ...

    def goto_stance(
        self, target_pos: Pos, reach: float, avoid: Collection[Pos] = ()
    ) -> bool: ...

    def position(self) -> Pos: ...

    def world(self, x: int, y: int, z: int) -> str | None: ...

    def inventory(self) -> dict[str, int]: ...
