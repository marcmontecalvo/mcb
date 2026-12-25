"""The companion host as its adapters see it (control API, MCP, talker, /mcb).

``call`` is the only way to make the bot do anything. Shapes:

- ``call(...)`` returns ``{"ok": True, "result": {...}}`` or
  ``{"ok": False, "error": "<message a model can act on>"}``; never raises for a
  bad request. A job intent's result is ``{"job": <job>}``.
- a job: ``{"id", "intent", "args", "actor", "key", "state", "created_at",
  "started_at", "finished_at", "progress": {"stage", "done", "total", "detail"},
  "result", "error"}``; ``state`` in JOB_STATES; times are UNIX seconds or None.
- ``events(after, wait)`` returns ``{"latest": n, "events": [{"seq", "at", "type",
  "data"}]}`` with ``type`` in EVENT_TYPES, oldest first, ``seq`` > ``after``.
- A server with several bots answers through a ``Fleet`` (companion_fleet.py): the
  same calls plus ``bot=<id>`` (none: the first bot; ``"all"``: ``stop`` only).

Docs: COMPANION.md.
"""

from typing import Protocol

from mclab.companion_intents import Actor

JOB_STATES = ("queued", "running", "succeeded", "failed", "cancelled")
TERMINAL_STATES = frozenset({"succeeded", "failed", "cancelled"})
CHAT_MODES = ("talker", "external", "off")
EVENT_TYPES = (
    "job_queued",
    "job_started",
    "job_progress",
    # one body step of a job (an attack's fight): {"id", "intent", "step": {"action",
    # "weapon", "target_type", "ok", "reason", and the fight op's scalars}}
    "job_step",
    "job_finished",  # data: the job (state succeeded / failed / cancelled)
    "chat_in",  # data: {"actor": {...}, "text": ...}  a player's or bot's line seen
    "chat_out",  # data: {"text": ..., "to": name | None}  what the bot said
    "chat_mode",  # data: {"mode": "talker" | "external" | "off"}
    "tactic",  # data: the body's directive snapshot  live tactical directive changed
    "team_update",  # data: team roster / plan update
    "team_chat",  # data: {"team": ..., "sender": ..., "text": ...}  team-scoped chat
    "player_join",  # data: {"player": name}
    "player_leave",  # data: {"player": name}
    "session",  # data: {"state": "starting" | "ready" | "died" | "lost", "detail"}
    "defense",  # data: {"action": "fight" | "burrow" | ..., "reason", "job": id | None}
    # after each defence step: {"action", "job", "ok"?, "reason"?, and for fight and
    # escape their scalars: "kills", "hits", "crits", "shots", "end", "jumps", ...}
    "defense_step",
    # once a defence is over: {"end": "clear" | "stopped" | "died" | "error",
    # "steps": n, "job": id | None}
    "defense_end",
    # the body goes to bed: {"at": the bed's head, "carried": it brought the bed, "job"}
    "sleep",
    # up again: {"end": "morning" | "person_up" | "threat" | "new_order" | "stopped" |
    # "died" | the reason it could not sleep, "carried", "job"}
    "sleep_end",
    # with no job it looks after a farm nearby: {"do": "empty", or "deliver" when it
    # goes on with a round that was cut short, "device", "title", "origin", "job"}
    "chore",
    # the same with {"end": "done" | "threat" | "new_order" | "stopped" | "died",
    # "outcome": what it took out, "" when the chest was not full yet}
    "chore_end",
)


class HostError(Exception):
    """A request the host cannot serve now; the message is for the caller."""


class Host(Protocol):
    def call(
        self, intent: str, args: dict | None, actor: Actor, *, key: str | None = None
    ) -> dict: ...

    def wait_job(self, job_id: str, timeout: float) -> dict | None:
        """The job once terminal or when ``timeout`` (s) ends; None if unknown."""
        ...

    def events(self, after: int = 0, wait: float = 0.0) -> dict: ...

    def note(self, type: str, data: dict) -> None:
        """Append an adapter's event (``chat_in``) to the host event log."""
        ...
