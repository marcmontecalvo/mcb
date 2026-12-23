"""Several companions on one server: a ``Fleet`` of per-bot ``Member`` units.

Each member is one bot: its own ``Host`` (worker thread, jobs, session), its own talker
and the adapters bound to it. The fleet adds and removes members on demand (a match
puts in the bots its roster names; nothing keeps a whole team standing by) and routes
every request by bot id. It answers the same protocol as one ``Host``, plus a ``bot``
argument: without it a request reaches the first bot, so a server with one bot behaves
as it always did. ``bot="all"`` is for ``stop`` alone.

Ids: ``default`` is MCBot (``bots/default``); ``mcbot<N>`` is MCBot<N> (``N`` from 2;
its profile is derived from ``bots/default`` unless ``bots/mcbot<N>`` exists).
Docs: ARENA_RUNTIME.md, "Several bots".
"""

from __future__ import annotations

import copy
import logging
import re
import threading
import time
from collections import deque
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field

from mclab import jobs_client
from mclab.companion_host import DEFAULT_BOT, EVENT_LIMIT, MAX_WAIT_S, Host, HostError
from mclab.companion_intents import Actor, authorized
from mclab.companion_names import bot_id_for
from mclab.companion_protocol import CHAT_MODES, EVENT_TYPES
from mclab.jobs_client import JobError
from mclab.team_view import TeamsView

log = logging.getLogger(__name__)

ALL = "all"
MAX_BOTS = 16  # what the mod's body hub holds
MULTI_HANDOFF_WAIT_S = 8.0  # sequential multi-bot talker handoff budget per bot
GROUP_ADDRESS = re.compile(
    r"(?<![A-Za-z0-9_])(?:everyone|all\s+bots|both\s+of\s+you|all\s+of\s+you|team|squad|bots|guys)(?![A-Za-z0-9_])",
    re.IGNORECASE,
)


def is_group_address(text: str) -> bool:
    """Whether ``text`` addresses the whole group/team rather than one bot."""
    return bool(GROUP_ADDRESS.search(str(text)))


def _matching_events(events, after: int, type_set):
    return [
        e
        for e in events
        if e["seq"] > after and (type_set is None or e["type"] in type_set)
    ]


@dataclass
class Member:
    """One bot of the fleet. ``stop`` are the callables that wind its adapters down
    (talker, ...), run before its host is shut down."""

    id: str
    bot: dict
    host: Host
    talker: object | None = None
    stop: list[Callable[[], None]] = field(default_factory=list)
    chat_mode: str = "talker"

    def __post_init__(self) -> None:
        if self.chat_mode not in CHAT_MODES:
            allowed = ", ".join(CHAT_MODES)
            raise ValueError(
                f"chat_mode must be one of {allowed}, not {self.chat_mode!r}"
            )

    @property
    def name(self) -> str:
        return str(self.bot.get("name") or DEFAULT_BOT["name"])

    def close(self, *, stopping: bool = False) -> None:
        """Adapters first, then the host (it halts and despawns the body). ``stopping``:
        everything stops, this bot is not taken out, so its build waits for it."""
        for halt in reversed(self.stop):
            try:
                halt()
            except Exception:  # noqa: BLE001 - stop the rest anyway
                log.exception("stopping %s failed", self.id)
        self.host.shutdown(keep_builds=stopping)


class Fleet:
    def __init__(
        self,
        factory: Callable[[str], Member | None],
        *,
        limit=MAX_BOTS,
        event_limit: int = EVENT_LIMIT,
        clock=time.time,
    ):
        """``factory(bot_id)`` builds and starts one member (or raises)."""
        self._factory = factory
        self.limit = limit
        self._clock = clock
        self._lock = threading.RLock()
        self._members: dict[str, Member] = {}
        self._member_list: tuple[Member, ...] = ()
        self._unsub: dict[str, Callable[[], None]] = {}
        self._pending: set[str] = set()  # ids being built right now
        self._stopping = False
        # Unified fleet event stream: leaf lock so member host listeners never deadlock.
        self._event_cond = threading.Condition()
        self._events: deque[dict] = deque(maxlen=event_limit)
        self._seq = 0
        # The teams live in the body hub (its TeamBook); the fleet asks for them there.
        self._coordinator = None
        self._followed: str | None = None  # the arena match follow_match is in
        self._handoff_lock = threading.Lock()
        # Cross-host delivery (one bot's speech into its siblings) runs on one relay
        # thread, in order. Host listeners fire while the emitting host holds its own
        # lock, so delivering into a sibling from there would take two host locks in
        # either order (AB/BA deadlock when two bots speak at once). Leaf lock.
        self._relay_cond = threading.Condition()
        self._relay: deque[Callable[[], None]] = deque()
        self._relay_busy = False
        self._relay_thread: threading.Thread | None = None

    def attach_coordinator(self, coordinator) -> None:
        self._coordinator = coordinator

    # --- who is here ----------------------------------------------------------------
    def ids(self) -> list[str]:
        with self._lock:
            return list(self._members)

    def default_id(self) -> str | None:
        with self._lock:
            return next(iter(self._members), None)

    def member(self, bot_id: str | None = None) -> Member:
        """The named bot, or the first one. Raises ``HostError`` saying who is here."""
        with self._lock:
            if not self._members:
                raise HostError("No bot is running; add one first")
            if bot_id is None:
                bot_id = next(iter(self._members))
            if bot_id not in self._members:
                raise HostError(f"No bot {bot_id}; here: {', '.join(self._members)}")
            if bot_id in self._pending:  # only a restart has a member and is pending
                raise HostError(f"{bot_id} is restarting; ask again in a moment")
            return self._members[bot_id]

    def companions(self) -> dict[str, str]:
        """The name players know each companion by, under its id, in order."""
        return {member.id: member.name for member in self._snapshot()}

    def bots(self) -> list[dict]:
        rows = []
        with self._lock:
            restarting = set(self._pending)
        for member in self._snapshot():
            status = (
                {"session": "restarting"}
                if member.id in restarting
                else member.host.status()
            )
            job = status.get("job")
            rows.append(
                {
                    "id": member.id,
                    "name": member.name,
                    "session": status.get("session"),
                    "job": job.get("intent") if isinstance(job, dict) else None,
                    "default": False,
                    "chat_mode": member.chat_mode,
                }
            )
        if rows:
            rows[0]["default"] = True
        return rows

    def _snapshot(self) -> list[Member]:
        with self._lock:
            return list(self._members.values())

    def _sync_members_locked(self) -> None:
        self._member_list = tuple(self._members.values())

    def _attach_locked(self, member: Member) -> None:
        self._detach_locked(member.id)
        if hasattr(member.host, "attach_team"):
            member.host.attach_team(
                team_say=lambda text, bid=member.id: self.team_say(bid, text),
                team_status=lambda bid=member.id: self.team_status(bid),
            )
        if member.talker is not None and hasattr(member.talker, "_fleet_summary"):
            if member.talker._fleet_summary is None:
                member.talker._fleet_summary = self.bots
        if member.talker is not None and hasattr(member.talker, "_team_status"):
            if member.talker._team_status is None:
                member.talker._team_status = lambda bid=member.id: self.team_status(bid)
        if hasattr(member.host, "subscribe"):
            self._unsub[member.id] = member.host.subscribe(
                lambda event, m=member: self._on_member_event(m, event)
            )

    def _detach_locked(self, bot_id: str) -> None:
        unsub = self._unsub.pop(bot_id, None)
        if unsub is not None:
            unsub()

    def _emit_fleet(
        self,
        kind: str,
        data: dict,
        *,
        bot: str | None = None,
        bot_name: str | None = None,
    ) -> None:
        with self._event_cond:
            self._seq += 1
            event = {
                "seq": self._seq,
                "at": self._clock(),
                "type": kind,
                "data": data,
            }
            if bot is not None:
                event["bot"] = bot
            if bot_name is not None:
                event["bot_name"] = bot_name
            self._events.append(event)
            self._event_cond.notify_all()

    def _on_member_event(self, member: Member, event: dict) -> None:
        """Forward a member's host event into the fleet stream and mirror bot speech."""
        kind = event.get("type")
        if kind == "chat_in":
            return  # Fleet.hear already emits player chat once; bot speech is chat_out
        data = copy.deepcopy(event.get("data") or {})
        self._emit_fleet(kind, data, bot=member.id, bot_name=member.name)
        if kind == "chat_out":
            # Never touch a sibling host from here: this runs under member's host lock.
            self._enqueue_relay(lambda: self._mirror_bot_speech(member, data))
        if (
            member.chat_mode == "talker"
            and member.talker is not None
            and hasattr(member.talker, "on_event")
        ):
            try:
                member.talker.on_event(event)
            except Exception:  # noqa: BLE001
                log.exception("talker event handler failed for %s", member.id)

    def _enqueue_relay(self, deliver: Callable[[], None]) -> None:
        """Queue a cross-host delivery for the relay thread (started on first use)."""
        with self._relay_cond:
            if self._stopping:
                return
            self._relay.append(deliver)
            if self._relay_thread is None:
                self._relay_thread = threading.Thread(
                    target=self._relay_loop, name="fleet-relay", daemon=True
                )
                self._relay_thread.start()
            self._relay_cond.notify_all()

    def _relay_loop(self) -> None:
        while True:
            with self._relay_cond:
                self._relay_cond.wait_for(lambda: self._relay or self._stopping)
                if self._stopping:
                    self._relay.clear()
                    self._relay_cond.notify_all()
                    return
                deliver = self._relay.popleft()
                self._relay_busy = True
            try:
                deliver()
            except Exception:  # noqa: BLE001 - the relay outlives one bad delivery
                log.exception("fleet relay delivery failed")
            finally:
                with self._relay_cond:
                    self._relay_busy = False
                    self._relay_cond.notify_all()

    def flush_relay(self, timeout: float = 5.0) -> bool:
        """Wait until every queued cross-host delivery has run; False on timeout."""
        with self._relay_cond:
            return self._relay_cond.wait_for(
                lambda: (not self._relay and not self._relay_busy) or self._stopping,
                timeout=max(0.0, float(timeout)),
            )

    def _mirror_bot_speech(self, speaker: Member, data: dict) -> None:
        """Deliver one bot's speech to sibling bots' event streams (never back to
        itself, and never auto-triggering another bot's LLM talker). Team-channel
        messages are delivered directly by ``team_say`` and skipped here. Runs on the
        relay thread, never under a host lock."""
        if data.get("channel") == "team":
            return
        text = data.get("text")
        if not isinstance(text, str) or not text:
            return
        to = data.get("to")
        actor = Actor("bot", name=speaker.name).to_dict()
        for other in self._member_list:
            if other.id == speaker.id:
                continue
            if to is None:
                channel = "bot"
            elif isinstance(to, str) and to.lower() in (
                other.name.lower(),
                other.id.lower(),
            ):
                channel = "bot_whisper"
            else:
                continue
            try:
                other.host.note(
                    "chat_in",
                    {
                        "actor": actor,
                        "text": text,
                        "channel": channel,
                        "from_bot": speaker.id,
                        "to": to,
                    },
                )
            except Exception:  # noqa: BLE001 - one sibling never breaks another
                log.exception("mirroring %s speech to %s failed", speaker.id, other.id)
            talker = other.talker
            if talker is not None and hasattr(talker, "observe_room"):
                try:
                    talker.observe_room(speaker.name, text, channel=channel)
                except Exception:  # noqa: BLE001
                    log.exception("room observe for %s failed", other.id)

    # --- add and remove -----------------------------------------------------------
    def next_id(self) -> str:
        """The lowest id not in use: a gap a departed bot left is filled first."""
        with self._lock:
            taken = set(self._members) | self._pending
            number = 1
            while bot_id_for(number) in taken:
                number += 1
            return bot_id_for(number)

    def add(self, bot_id: str | None = None) -> dict:
        """Put a bot in (the next free one by default); one already here stays as is."""
        with self._lock:
            if self._stopping:
                raise HostError("The fleet is stopping")
            if bot_id is not None and bot_id in self._members:
                return self._described(self._members[bot_id])
            if len(self._members) + len(self._pending) >= self.limit:
                raise HostError(f"A server holds at most {self.limit} bots")
            if bot_id is None:
                bot_id = self.next_id()
            elif bot_id in self._pending:
                raise HostError(f"{bot_id} is being added")
            self._pending.add(bot_id)
        try:
            member = self._factory(bot_id)
        except BaseException:
            with self._lock:
                self._pending.discard(bot_id)
            raise
        with self._lock:
            self._pending.discard(bot_id)
            if member is not None and not self._stopping:
                self._members[bot_id] = member
                self._sync_members_locked()
                self._attach_locked(member)
                return self._described(member)
        if member is not None:  # the fleet began stopping while this one was built
            member.close()
        raise HostError("The fleet is stopping")

    def remove(self, bot_id: str) -> dict:
        with self._lock:
            if bot_id not in self._members:
                here = ", ".join(self._members) or "none"
                raise HostError(f"No bot {bot_id}; here: {here}")
            self._detach_locked(bot_id)
            member = self._members.pop(bot_id)
            self._sync_members_locked()
        member.close()
        return self._described(member)

    def restart(self, bot_id: str) -> dict:
        """Take a bot out and build it again in the same place (its profile read
        anew, so a rename shows): it stays the fleet's first if it was. Meanwhile a
        request to it says it is restarting. One that cannot be built again is gone."""
        with self._lock:
            if self._stopping:
                raise HostError("The fleet is stopping")
            if bot_id in self._pending:
                raise HostError(f"{bot_id} is restarting")
            if bot_id not in self._members:
                here = ", ".join(self._members) or "none"
                raise HostError(f"No bot {bot_id}; here: {here}")
            self._detach_locked(bot_id)
            old = self._members[bot_id]
            self._pending.add(bot_id)
        try:
            old.close()
            member = self._factory(bot_id)
        except BaseException:
            with self._lock:
                self._pending.discard(bot_id)
                self._members.pop(bot_id, None)
                self._sync_members_locked()
            raise
        carried_mode = old.chat_mode
        with self._lock:
            self._pending.discard(bot_id)
            if member is not None and not self._stopping and bot_id in self._members:
                # Who answers its chat survives the rebuild (set_chat_mode's choice).
                member.chat_mode = carried_mode
                self._members[bot_id] = member  # an existing key keeps its place
                self._sync_members_locked()
                self._attach_locked(member)
                rebuilt = True
            else:
                rebuilt = False
        if rebuilt:
            if carried_mode != "talker":
                member.host.note("chat_mode", {"mode": carried_mode})
            return self._described(member)
        if member is not None:  # the fleet began stopping while it was rebuilt
            member.close()
        raise HostError("The fleet is stopping")

    @staticmethod
    def _described(member: Member) -> dict:
        return {"id": member.id, "name": member.name}

    def shutdown(self) -> None:
        """Stop every bot, in parallel (each halts and despawns its body)."""
        if self._coordinator is not None and hasattr(self._coordinator, "stop"):
            try:
                self._coordinator.stop()
            except Exception:  # noqa: BLE001
                log.exception("stopping team coordinator failed")
        with self._lock:
            self._stopping = True
            for bot_id in list(self._unsub):
                self._detach_locked(bot_id)
            members, self._members = list(self._members.values()), {}
            self._sync_members_locked()
        with self._event_cond:
            self._event_cond.notify_all()
        with self._relay_cond:
            self._relay_cond.notify_all()
        if not members:
            return
        with ThreadPoolExecutor(max_workers=len(members)) as pool:
            list(pool.map(lambda member: member.close(stopping=True), members))

    # --- the protocol, routed ------------------------------------------------------
    def call(self, intent, args, actor, *, key=None, bot=None) -> dict:
        if bot == ALL:
            if intent != "stop":
                return {"ok": False, "error": f'Only stop may name every bot ("{ALL}")'}
            return self._stop_all(args, actor)
        try:
            member = self.member(bot)
        except HostError as error:
            return {"ok": False, "error": str(error)}
        reply = member.host.call(intent, args, actor, key=key)
        if (
            intent == "status"
            and reply.get("ok")
            and isinstance(reply.get("result"), dict)
        ):
            reply["result"]["chat_mode"] = member.chat_mode
        return reply

    def _stop_all(self, args, actor) -> dict:
        members = self._snapshot()
        if not members:
            return {"ok": False, "error": "No bot is running; add one first"}
        with ThreadPoolExecutor(max_workers=len(members)) as pool:
            replies = list(
                pool.map(lambda m: m.host.call("stop", args, actor), members)
            )
        for reply in replies:
            if not reply.get("ok"):
                return reply
        results = {m.id: r["result"] for m, r in zip(members, replies, strict=True)}
        return {
            "ok": True,
            "result": {
                "stopped": [r["stopped"] for r in results.values() if r["stopped"]],
                "cancelled": [j for r in results.values() for j in r["cancelled"]],
                "bots": results,
            },
        }

    def status(self, bot=None) -> dict:
        member = self.member(bot)
        result = member.host.status()
        result["chat_mode"] = member.chat_mode
        return result

    def chat_mode(self, bot=None) -> str:
        return self.member(bot).chat_mode

    def set_chat_mode(self, bot_id: str | None, mode: str) -> dict:
        """Set who answers chat for ``bot_id``: talker, external or off."""
        if not isinstance(mode, str) or mode not in CHAT_MODES:
            raise ValueError(
                f"chat_mode must be one of {', '.join(CHAT_MODES)}, not {mode!r}"
            )
        member = self.member(bot_id)
        with self._lock:
            member.chat_mode = mode
        member.host.note("chat_mode", {"mode": mode})
        return {"id": member.id, "name": member.name, "chat_mode": mode}

    def note(self, kind: str, data: dict) -> None:
        """Record a server-wide event (e.g. player join/leave) on fleet and bots."""
        if kind not in EVENT_TYPES:
            raise ValueError(f"Unknown event type {kind!r}")
        payload = dict(data)
        self._emit_fleet(kind, payload)
        for member in self._snapshot():
            try:
                member.host.note(kind, dict(payload))
            except Exception:  # noqa: BLE001
                log.exception("recording %s on %s failed", kind, member.id)

    def events(
        self,
        after: int = 0,
        wait: float = 0.0,
        *,
        bot=None,
        types=None,
        limit: int | None = None,
    ) -> dict:
        if bot == ALL:
            return self._fleet_events(after, wait, types=types, limit=limit)
        host = self.member(bot).host
        kwargs = {}
        if types is not None:
            kwargs["types"] = types
        if limit is not None:
            kwargs["limit"] = limit
        return host.events(after, wait, **kwargs)

    def _fleet_events(
        self, after: int, wait: float, *, types=None, limit: int | None = None
    ) -> dict:
        wait = max(0.0, min(float(wait), MAX_WAIT_S))
        type_set = frozenset(types) if types is not None else None
        with self._event_cond:
            if wait > 0:
                self._event_cond.wait_for(
                    lambda: bool(_matching_events(self._events, after, type_set))
                    or self._stopping,
                    timeout=wait,
                )
            found = _matching_events(self._events, after, type_set)
            if limit is not None and limit > 0:
                found = found[-int(limit) :]
            return {
                "latest": self._seq,
                "events": [copy.deepcopy(e) for e in found],
            }

    def wait_job(self, job_id: str, timeout: float, *, bot=None) -> dict | None:
        """The job from the named bot, or from whichever bot has it."""
        if bot is not None:
            return self.member(bot).host.wait_job(job_id, timeout)
        for member in self._snapshot():
            if member.host.knows(job_id):
                return member.host.wait_job(job_id, timeout)
        return None

    def trial(self, spec, *, bot=None) -> dict:
        try:
            return self.member(bot).host.trial(spec)
        except HostError as error:
            return {"ok": False, "error": str(error)}

    # --- teams & team-scoped comms ------------------------------------------------
    def set_teams(
        self,
        teams: dict[str, list[str]],
        *,
        arena: str | None = None,
        mode: str | None = None,
        match_id: str | None = None,
        solo: list[str] | tuple[str, ...] = (),
        roles: dict[str, str] | None = None,
    ) -> dict:
        """``solo``: the teams that play as individuals (no squad rules, no
        coordinator): the control arm of an A/B. ``roles``: member -> squad role."""
        snap = self._hub(
            lambda bridge: jobs_client.team_set(
                bridge,
                teams,
                arena=arena,
                mode=mode,
                match_id=match_id,
                solo=solo,
                roles=roles,
            )
        )
        self._teams_changed(snap)
        return snap

    def clear_teams(self, *, match_id: str | None = None) -> dict:
        done = self._hub(lambda bridge: jobs_client.team_clear(bridge, match_id))
        snap = done["snapshot"]
        if done["cleared"]:
            self._teams_cleared(snap)
        return snap

    def follow_match(self, hunting: dict | None) -> None:
        """The match an arena series is playing, or None (``MatchFollower`` calls
        this with every look). The mod teams the bots up and clears the teams itself;
        here the coordinator and the event stream hear of it. Raises when the teams of
        a new match cannot be read: the next look tries again."""
        if hunting is None:
            if self._followed is None:
                return
            try:
                snap = self.teams()
            except HostError:  # no bot is left to ask through, and none to direct
                snap = {"teams": {}}
            self._followed = None
            if not snap.get("teams"):  # else somebody has teamed them up since
                self._teams_cleared(snap)
            return
        if hunting["match_id"] != self._followed:
            snap = self.teams()
            self._followed = hunting["match_id"]
            self._teams_changed(snap)
        self.push_match_snapshot(hunting["arena"], hunting["match"])

    def _teams_changed(self, snap: dict) -> None:
        # A new match starts clean: no directive (ttl_s=0 never expires) carries over,
        # and the coordinator below sets fresh ones on top of the reset.
        self._reset_directives()
        self._emit_fleet("team_update", snap)
        if self._coordinator is not None and hasattr(
            self._coordinator, "on_teams_changed"
        ):
            try:
                self._coordinator.on_teams_changed(snap)
            except Exception:  # noqa: BLE001
                log.exception("coordinator on_teams_changed failed")

    def _teams_cleared(self, snap: dict) -> None:
        self._reset_directives()
        self._emit_fleet("team_update", snap)
        if self._coordinator is not None and hasattr(
            self._coordinator, "on_teams_cleared"
        ):
            try:
                self._coordinator.on_teams_cleared()
            except Exception:  # noqa: BLE001
                log.exception("coordinator on_teams_cleared failed")

    def _hub(self, fn):
        """Run ``fn(bridge)`` against the body hub, which holds the teams whichever
        bot asks: the first bot that can answer does. A bot whose body identity the
        hub no longer holds (``wrong_identity``) is skipped like one with no session;
        any other refusal is the hub's own answer and is raised. Raises ``HostError``
        when none can (no bot, or none with a session), or the last
        ``wrong_identity`` when every bot was refused that way."""
        problem = "No bot is running; add one first"
        stale: JobError | None = None
        for member in self._snapshot():
            on_bridge = getattr(member.host, "on_bridge", None)
            if on_bridge is None:
                continue
            try:
                return on_bridge(fn)
            except HostError as error:
                problem = str(error)
            except JobError as error:
                if error.reason != "wrong_identity":
                    raise
                stale = error
        if stale is not None:
            raise stale
        raise HostError(problem)

    def _reset_directives(self) -> None:
        """Every bot back to the default (auto) directive."""
        for member in self._snapshot():
            give = getattr(member.host, "give_tactic", None)
            if give is None:
                continue
            try:
                give({"mode": "auto"}, "fleet")
            except Exception:  # noqa: BLE001
                log.exception("resetting directive for %s failed", member.id)

    def teams(self) -> dict:
        return self._hub(lambda bridge: jobs_client.teams(bridge))

    def team_view(self) -> TeamsView:
        """Who is on which team right now; empty while the body cannot say."""
        try:
            return TeamsView(self.teams())
        except (HostError, JobError):
            log.warning("the teams could not be read; treating as none", exc_info=True)
            return TeamsView()

    def team_snapshot(self, team: str) -> dict | None:
        """One team's snapshot, or None when there is no such team."""
        try:
            return self._hub(lambda bridge: jobs_client.teams(bridge, team=team))
        except JobError as error:
            if error.reason == "unknown_team":
                return None
            raise

    def team_status(self, bot: str | None = None) -> dict:
        member = self.member(bot)
        return self._hub(lambda bridge: jobs_client.teams(bridge, bot=member.name))

    def team_plan(self, team: str, text: str, *, by: str | None = None) -> None:
        self._hub(lambda bridge: jobs_client.team_note(bridge, team, plan=text, by=by))

    def team_strategy(
        self, team: str, strategy: dict, *, by: str | None = None
    ) -> dict:
        return self._hub(
            lambda bridge: jobs_client.team_note(bridge, team, strategy=strategy, by=by)
        )

    def team_record(
        self, team: str, sender: str, text: str, *, channel: str = "team"
    ) -> None:
        """Write a line to the team's blackboard; a refusal is logged, not raised."""
        try:
            self._hub(
                lambda bridge: jobs_client.team_note(
                    bridge, team, message=text, sender=sender, channel=channel
                )
            )
        except (HostError, JobError):
            log.warning(
                "recording a %s line for %s failed", channel, team, exc_info=True
            )

    def push_match_snapshot(self, arena: str, match: dict) -> None:
        """Feed live match status into the active coordinator."""
        if self._coordinator is not None and hasattr(
            self._coordinator, "on_match_snapshot"
        ):
            try:
                self._coordinator.on_match_snapshot(arena, match)
            except Exception:  # noqa: BLE001
                log.exception("coordinator on_match_snapshot failed")

    def team_say(
        self,
        bot_id: str | None,
        text: str,
        *,
        public_if_spectated: bool = True,
    ) -> dict:
        """Speak ONLY to ``bot_id``'s team: whispers human teammates, delivers private
        ``channel='team'`` chat_in to same-team bots, never leaks to enemy teams.
        In co-op or spectated all-bot matches (no opposing humans), speaks publicly."""
        speaker = self.member(bot_id)
        view = self.team_view()
        team = view.team_of(speaker.name)
        if team is None:
            reply = speaker.host.call("say", {"text": text, "to": None}, Actor("api"))
            if not reply.get("ok"):
                raise HostError(reply.get("error") or "say failed")
            return {"said": text, "team": None, "delivered_to": ["public"]}

        self.team_record(team, speaker.name, text, channel="team")
        self._emit_fleet(
            "team_chat",
            {"team": team, "sender": speaker.name, "text": text},
            bot=speaker.id,
            bot_name=speaker.name,
        )
        speaker.host.note(
            "chat_out",
            {"text": text, "to": None, "channel": "team", "team": team},
        )
        if speaker.talker is not None and hasattr(speaker.talker, "observe_room"):
            try:
                speaker.talker.observe_room(speaker.name, text, channel="team")
            except Exception:  # noqa: BLE001
                log.exception("team room observe for %s failed", speaker.id)

        delivered: list[str] = []
        actor = Actor("bot", name=speaker.name).to_dict()
        bot_names_lower = {m.name.lower() for m in self._member_list}
        for other in self._member_list:
            if other.id == speaker.id:
                continue
            if not view.same_team(speaker.name, other.name):
                continue
            try:
                other.host.note(
                    "chat_in",
                    {
                        "actor": actor,
                        "text": text,
                        "channel": "team",
                        "team": team,
                        "from_bot": speaker.id,
                        "to": team,
                    },
                )
                delivered.append(other.name)
            except Exception:  # noqa: BLE001
                log.exception(
                    "delivering team chat from %s to %s failed", speaker.id, other.id
                )
            if other.talker is not None and hasattr(other.talker, "observe_room"):
                try:
                    other.talker.observe_room(speaker.name, text, channel="team")
                except Exception:  # noqa: BLE001
                    log.exception("team room observe for %s failed", other.id)

        human_teammates = [
            m
            for m in view.teammates_of(speaker.name)
            if m.lower() not in bot_names_lower
        ]
        opposing_humans = [
            m for m in view.enemies_of(speaker.name) if m.lower() not in bot_names_lower
        ]
        # Co-op only with a single team: two or more teams are opponents whatever the
        # mode says, so speaking publicly would hand the plan to the enemy.
        is_coop = len(view.team_names()) <= 1
        if is_coop:
            speaker.host.say_raw(text, None)
            delivered.append("public")
        elif human_teammates:
            tagged = f"[{team}] {text}"
            for human in human_teammates:
                speaker.host.say_raw(tagged, human)
                delivered.append(human)
        elif not opposing_humans and public_if_spectated:
            speaker.host.say_raw(f"[{team}] {text}", None)
            delivered.append("public")

        return {"said": text, "team": team, "delivered_to": delivered}

    # --- chat ----------------------------------------------------------------------
    def _dispatch_talker(
        self, member: Member, actor, text: str, *, engaged: bool
    ) -> None:
        from mclab.companion_talker import Talker

        talker = member.talker
        if talker is None:
            return
        try:
            if isinstance(talker, Talker):
                talker.hear(actor, text, engaged=engaged, record=False)
            else:
                talker.hear(actor, text, engaged=engaged)
        except Exception:  # noqa: BLE001 - one bot's failure is not the others'
            log.exception("%s could not hear a line", member.id)

    def _handoff_multi_talkers(self, targets: list[Member], actor, text: str) -> None:
        """Run multiple engaged Talkers sequentially so bot 2 sees bot 1's started job
        and spoken reply before picking its own work."""
        with self._handoff_lock:
            for member in targets:
                if self._stopping:
                    return
                self._dispatch_talker(member, actor, text, engaged=True)
                wait = getattr(member.talker, "wait_idle", None)
                if callable(wait):
                    try:
                        wait(timeout=MULTI_HANDOFF_WAIT_S)
                    except Exception:  # noqa: BLE001
                        pass

    def hear(self, actor, text, *, channel: str | None = None) -> None:
        """A line of chat: recorded unconditionally on the fleet and every bot, then
        dispatched to talkers in ``talker`` mode (or the active team coordinator for
        in-match teammate callouts). A stop line always cancels authorized bots even
        when chat is handled externally or without a talker."""
        from mclab.companion_talker import is_stop_phrase, mentions

        text = str(text)
        channel = channel or ("ask" if actor.source == "command" else "public")
        members = self._snapshot()
        view = self.team_view()
        speaker_team = view.team_of(actor.name)
        mentioned = [m.id for m in members if mentions(text, m.name)]
        named = list(mentioned)
        group_call = not named and len(members) > 1 and is_group_address(text)
        if group_call:
            # A teamed speaker's "team"/"everyone" is for their own side only.
            named = [
                m.id
                for m in members
                if speaker_team is None or view.same_team(actor.name, m.name)
            ]
        named_set = set(named)
        # A teamed group call with no bot on the speaker's side engages nobody, not
        # the fleet's first bot (which may be an enemy).
        first = members[0].id if members and not group_call else None
        if speaker_team is not None:
            self.team_record(
                speaker_team, actor.name or actor.source, text, channel=channel
            )
        self._emit_fleet(
            "chat_in",
            {
                "actor": actor.to_dict(),
                "text": text,
                "channel": channel,
                "addressed": named,
                **({"team": speaker_team} if speaker_team else {}),
            },
        )
        coordinator_handled = False
        # The coordinator takes group calls and un-addressed teammate callouts; a line
        # naming bots goes to those bots' talkers.
        if (
            speaker_team is not None
            and not mentioned
            and self._coordinator is not None
            and hasattr(self._coordinator, "on_team_chat")
            and not any(is_stop_phrase(text, m.name) for m in members)
        ):
            try:
                coordinator_handled = bool(
                    self._coordinator.on_team_chat(speaker_team, actor, text)
                )
            except Exception:  # noqa: BLE001
                log.exception("coordinator on_team_chat failed")

        multi_engaged: list[Member] = []
        for member in members:
            engaged = member.id in named_set if named_set else member.id == first
            try:
                member.host.note(
                    "chat_in",
                    {
                        "actor": actor.to_dict(),
                        "text": text,
                        "channel": channel,
                        "addressed": engaged,
                        **({"team": speaker_team} if speaker_team else {}),
                    },
                )
            except Exception:  # noqa: BLE001
                log.exception("recording chat_in on %s failed", member.id)
            talker = member.talker
            if (
                coordinator_handled
                and speaker_team is not None
                and view.same_team(actor.name, member.name)
            ):
                if talker is not None and hasattr(talker, "observe_room"):
                    try:
                        talker.observe_room(
                            actor.name or actor.source, text, channel="team"
                        )
                    except Exception:  # noqa: BLE001
                        pass
                continue
            if member.chat_mode == "talker" and talker is not None:
                if (
                    engaged
                    and len(named_set) > 1
                    and not is_stop_phrase(text, member.name)
                ):
                    multi_engaged.append(member)
                else:
                    self._dispatch_talker(member, actor, text, engaged=engaged)
                continue
            # External or silent mode: deterministic stop still protects the bot.
            if is_stop_phrase(text, member.name) and authorized(actor):
                try:
                    member.host.call("stop", {}, actor)
                except Exception:  # noqa: BLE001
                    log.exception("deterministic stop for %s failed", member.id)

        if multi_engaged:
            has_async_talker = any(
                callable(getattr(m.talker, "wait_idle", None)) for m in multi_engaged
            )
            if has_async_talker:
                threading.Thread(
                    target=self._handoff_multi_talkers,
                    args=(multi_engaged, actor, text),
                    name="fleet-multi-talker",
                    daemon=True,
                ).start()
            else:
                for member in multi_engaged:
                    self._dispatch_talker(member, actor, text, engaged=True)


__all__ = [
    "ALL",
    "Fleet",
    "MAX_BOTS",
    "Member",
]
