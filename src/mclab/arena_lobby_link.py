"""The arena host's side of the lobby: what the mod cannot do itself.

The lobby (seats, settings, ready check, countdown) lives in the arena mod
(``core.arena.lobby``). Two things need this process: bots, which are fleet members
here, and the match driver (``arena_lobby_match``). ``LobbyLink`` reports to the mod
which bots are ready and what they are called, and carries out what the mod answers:
bots to add, restart or remove, and a match to run, whose results it sends back.

The mod repeats an order until a report says it is done (``done``, the last finished
order's number) and a match until a report names it, so a lost answer costs nothing.
Orders count per lobby: a restarted server is a new lobby (``lobby``) that starts from
1 again. Docs: ARENA_RUNTIME.md, "The lobby".
"""

from __future__ import annotations

import logging
import threading
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

from mclab.arena.client import ArenaClient, ArenaError
from mclab.companion_names import BotNames

log = logging.getLogger(__name__)

POLL_S = 1.0  # how often the bots are looked at; the mod's wake-up comes sooner
REPORT_S = 5.0  # a report at least this often: the mod gives a silent host up at 15 s
RESULT_TRIES, RETRY_S = 5, 2.0  # a match's results, while the server does not answer


def _thread(work: Callable[[], None], name: str) -> None:
    threading.Thread(target=work, name=name, daemon=True).start()


class LobbyLink:
    def __init__(
        self,
        fleet,
        runtime: Path,
        *,
        play: Callable[[dict[str, Any]], dict[str, Any]],
        client_factory: Callable[[], ArenaClient] = ArenaClient.from_state,
        clock: Callable[[], float] = time.monotonic,
        spawn: Callable[[Callable[[], None], str], None] = _thread,
        poll_s: float = POLL_S,
        retry_s: float = RETRY_S,
    ):
        """``play(config)`` runs a match and returns its recap; it raises when the
        match could not be played. ``client_factory`` is called for every request: a
        restarted server has a new token."""
        self.fleet, self.runtime, self.play = fleet, Path(runtime), play
        self._client, self._clock, self._spawn = client_factory, clock, spawn
        self._poll_s, self._retry_s = poll_s, retry_s
        self._lock = threading.Lock()
        self._lobby = ""  # the lobby the numbers below count for
        self._taken = 0  # the last order queued
        self._done = 0  # the last order finished
        self._queue: list[dict[str, Any]] = []
        self._working = False
        self._errors: dict[str, str] = {}  # bot id -> why its last order failed
        self._match: str | None = None
        self._sent: dict[str, Any] | None = None
        self._sent_at = 0.0
        self._wake, self._stop = threading.Event(), threading.Event()
        self._loop = threading.Thread(target=self._run, name="lobby-link", daemon=True)

    # -- lifecycle

    @property
    def running(self) -> bool:
        return self._loop.is_alive()

    def start(self) -> None:
        self._loop.start()

    def stop(self) -> None:
        self._stop.set()
        self._wake.set()
        if self.running:
            self._loop.join(5.0)

    def wake(self) -> None:
        """Report now: the mod has work, or something here is finished."""
        self._wake.set()

    def _run(self) -> None:
        while not self._stop.is_set():
            try:
                self.step()
            except Exception:  # the next look may go better
                log.exception("lobby report")
            self._wake.wait(self._poll_s)

    # -- reports

    def step(self) -> None:
        """Report when there is news, and take up what the mod answers."""
        woken = self._wake.is_set()
        self._wake.clear()
        report = self._report()
        now = self._clock()
        if not woken and report == self._sent and now - self._sent_at < REPORT_S:
            return
        self._sent, self._sent_at = report, now
        try:
            work = self._client().lobby("fleet", **report)
        except ArenaError as error:  # not up (yet), or restarting
            log.debug("the arena server did not take the report: %s", error)
            return
        self._take_up(work)

    def _report(self) -> dict[str, Any]:
        # `done` before the bots: an order must not count as done with the bots
        # of before it
        with self._lock:
            report: dict[str, Any] = {"lobby": self._lobby, "done": self._done}
            errors = dict(self._errors)
            if self._match is not None:
                report["match"] = self._match
        report["names"] = BotNames.load(self.runtime).renamed
        report["bots"] = [
            {"id": row["id"], "ready": row["session"] == "ready"}
            for row in self.fleet.bots()
            if row["id"] not in errors
        ] + [
            {"id": bot, "ready": False, "error": why}
            for bot, why in sorted(errors.items())
        ]
        return report

    def _take_up(self, work: dict[str, Any]) -> None:
        start = match = None
        with self._lock:
            if work["lobby"] != self._lobby:
                self._lobby = work["lobby"]
                self._taken = self._done = 0
                self._queue.clear()
                self._errors.clear()
            for order in work["orders"]:
                if order["seq"] > self._taken:
                    self._taken = order["seq"]
                    self._queue.append(order)
            if self._queue and not self._working:
                self._working = True
                start = self._work
            if work.get("match") and self._match is None:
                match = work["match"]
                self._match = match["id"]
        if start is not None:
            self._spawn(start, "lobby-orders")
        if match is not None:
            self._spawn(lambda: self._run_match(match), "lobby-match")

    # -- orders, one after another

    def _work(self) -> None:
        while True:
            with self._lock:
                if not self._queue:
                    self._working = False
                    return
                order, lobby = self._queue.pop(0), self._lobby
                self._errors.pop(order["id"], None)
            error = None
            try:
                self._carry_out(order)
            except Exception as failure:  # noqa: BLE001 - told to the lobby
                log.warning("lobby order %s", order, exc_info=True)
                error = str(failure) or type(failure).__name__
            with self._lock:
                if lobby == self._lobby:
                    self._done = order["seq"]
                    if error is not None:
                        self._errors[order["id"]] = error
            self.wake()

    def _carry_out(self, order: dict[str, Any]) -> None:
        bot, what = order["id"], order["do"]
        here = {row["id"]: row["name"] for row in self.fleet.bots()}
        if what == "remove":
            if bot in here:
                self.fleet.remove(bot)
            return
        # The bot's profile reads its name when it is built, so the name comes first.
        names, name = BotNames.load(self.runtime), order["name"]
        if name and names.name_for(bot) != name:
            names.rename(bot, name).save(self.runtime)
        if bot not in here:
            self.fleet.add(bot)
        elif what == "restart" or (name and here[bot] != name):
            self.fleet.restart(bot)

    # -- the match

    def _run_match(self, match: dict[str, Any]) -> None:
        try:
            answer = {"do": "complete", "recap": self.play(match["config"])}
        except Exception as failure:  # noqa: BLE001 - told to the lobby
            log.warning("lobby match %s", match["id"], exc_info=True)
            answer = {
                "do": "fail",
                "detail": str(failure) or type(failure).__name__,
            }
        self._send_results(match["id"], answer)
        # Only now: a report without the match tells the lobby that it was lost.
        with self._lock:
            self._match = None
        self.wake()

    def _send_results(self, match: str, answer: dict[str, Any]) -> None:
        for _ in range(RESULT_TRIES):
            try:
                self._client().lobby(match=match, **answer)
                return
            except ArenaError as error:
                log.warning("results of lobby match %s: %s", match, error)
                if not error.server_down:
                    return
            self._stop.wait(self._retry_s)
