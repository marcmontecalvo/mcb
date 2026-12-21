"""Follow the match the arena mod's series play, on any server.

The mod runs a series by itself: it teams the bots up and starts their attack jobs
(``core.arena.series``). The team coordinator lives in this process, so it has to be
told whose match is on and how it stands. ``MatchFollower`` reads the match being
played (``arena_series {do: hunting}``) and hands it to ``Fleet.follow_match``: once at
the start, whenever the mod says it changed (``arena_series_match``, through
``wake``), and every second while one is on. Between matches it asks nothing.
Docs: ARENA_RUNTIME.md, "Series".
"""

from __future__ import annotations

import logging
import threading
from collections.abc import Callable

from mclab.arena.client import ArenaClient, ArenaError
from mclab.companion_host import HostError
from mclab.jobs_client import JobError

log = logging.getLogger(__name__)

POLL_S = 1.0  # how often a running match is read


class MatchFollower:
    def __init__(
        self,
        fleet,
        *,
        client_factory: Callable[[], ArenaClient] = ArenaClient.from_state,
        poll_s: float = POLL_S,
    ):
        """``client_factory`` is called for every request: a restarted server has a
        new token."""
        self.fleet, self._client, self._poll_s = fleet, client_factory, poll_s
        self._problem: str | None = None  # the last one logged
        self._wake, self._stop = threading.Event(), threading.Event()
        self._loop = threading.Thread(
            target=self._run, name="match-follower", daemon=True
        )

    def start(self) -> None:
        self._loop.start()

    def stop(self) -> None:
        self._stop.set()
        self._wake.set()
        if self._loop.is_alive():
            self._loop.join(5.0)

    def wake(self) -> None:
        """Look now: the match being played changed."""
        self._wake.set()

    def _run(self) -> None:
        while not self._stop.is_set():
            self._wake.clear()
            again = self.step()
            self._wake.wait(self._poll_s if again else None)

    def step(self) -> bool:
        """Read the match and tell the fleet; whether to look again without being
        woken (a match is on, or the answer is still owed)."""
        try:
            hunting = self._client().series("hunting").get("hunting")
            self.fleet.follow_match(hunting)
        except (ArenaError, HostError, JobError) as error:
            # the server is not up (yet) or restarting, or no bot has a session
            self._say(f"{type(error).__name__}: {error}")
            return True
        except Exception as error:  # the next look may go better
            if (problem := repr(error)) != self._problem:
                log.exception("following the match")
            self._problem = problem
            return True
        self._problem = None
        return hunting is not None

    def _say(self, problem: str) -> None:
        if problem != self._problem:
            log.info("the match cannot be followed yet: %s", problem)
        self._problem = problem
