"""Team state, live tactical directives, and per-team isolated blackboards.

Pure data and thread-safe state shared across ``Fleet``, ``Host``, ``Session``,
``companion_attack`` and ``companion_coordinator``. Every team has its own isolated
blackboard (members, plan, per-bot combat claims, recent team messages), so opposing
teams in a PvP match never see each other's directives, target claims or private
team chat.
"""

from __future__ import annotations

import threading
import time
from collections import deque
from collections.abc import Callable, Mapping
from dataclasses import dataclass

from mclab.arena_roles import ROLES

# A team's strategy (``set_strategy``), read by every bot's squad rules
# (companion_squad): ``stack`` fights around the leader, ``spread`` divides the foes
# between the bots, ``kite`` keeps the squad at range around the leader.
STRATEGY_MODES = ("stack", "spread", "kite")

TACTIC_MODES = (
    "auto",
    "focus",
    "protect",
    "regroup",
    "split",
    "kite",
    "hold",
    "flank",
)
TACTIC_MODE_SET = frozenset(TACTIC_MODES)
DEFAULT_TTL_S = 25.0
MAX_TTL_S = 300.0
CLAIM_TTL_S = 15.0
MESSAGE_LIMIT = 40


@dataclass(frozen=True)
class TacticDirective:
    """A live tactical order steering a bot's combat/team behavior without cancelling
    its running job. Expires back to ``auto`` when ``expires_at`` elapses."""

    mode: str = "auto"
    target: str | None = None
    ally: str | None = None
    position: tuple[int, int, int] | None = None
    weapon: str | None = None
    reason: str | None = None
    issued_by: str | None = None
    created_at: float = 0.0
    expires_at: float | None = None

    def __post_init__(self) -> None:
        if self.mode not in TACTIC_MODE_SET:
            allowed = ", ".join(TACTIC_MODES)
            raise ValueError(f"mode must be one of {allowed}, not {self.mode!r}")

    def active(self, now: float | None = None) -> bool:
        if self.expires_at is None:
            return True
        current = time.time() if now is None else now
        return current < self.expires_at

    def to_dict(self, now: float | None = None) -> dict:
        current = time.time() if now is None else now
        is_active = self.active(current)
        out: dict = {
            "mode": self.mode,
            "active": is_active,
        }
        if self.target is not None:
            out["target"] = self.target
        if self.ally is not None:
            out["ally"] = self.ally
        if self.position is not None:
            out["position"] = list(self.position)
        if self.weapon is not None:
            out["weapon"] = self.weapon
        if self.reason is not None:
            out["reason"] = self.reason
        if self.issued_by is not None:
            out["issued_by"] = self.issued_by
        if self.expires_at is not None:
            out["remaining_s"] = round(max(0.0, self.expires_at - current), 1)
        return out

    @classmethod
    def from_args(
        cls,
        args: Mapping[str, object],
        *,
        issued_by: str | None = None,
        now: float | None = None,
    ) -> TacticDirective:
        current = time.time() if now is None else float(now)
        mode = str(args.get("mode") or "auto")
        ttl_raw = args.get("ttl_s")
        if mode == "auto":
            expires_at = None
        elif ttl_raw is None:
            expires_at = current + DEFAULT_TTL_S
        else:
            ttl = float(ttl_raw)
            expires_at = None if ttl <= 0 else current + ttl
        pos = args.get("pos") if "pos" in args else args.get("position")
        pos_tuple = (
            tuple(int(v) for v in pos)
            if isinstance(pos, (list, tuple)) and len(pos) == 3
            else None
        )
        return cls(
            mode=mode,
            target=args.get("target") if isinstance(args.get("target"), str) else None,
            ally=args.get("ally") if isinstance(args.get("ally"), str) else None,
            position=pos_tuple,
            weapon=args.get("weapon") if isinstance(args.get("weapon"), str) else None,
            reason=args.get("reason") if isinstance(args.get("reason"), str) else None,
            issued_by=issued_by,
            created_at=current,
            expires_at=expires_at,
        )


DEFAULT_DIRECTIVE = TacticDirective()


@dataclass(frozen=True)
class BotCombatState:
    """One bot's live tactical status on its own team's blackboard."""

    bot_id: str
    bot_name: str
    target_uuid: str | None = None
    target_label: str | None = None
    health: float | None = None
    position: tuple[float, float, float] | None = None
    directive_mode: str = "auto"
    arena: str | None = None
    updated_at: float = 0.0

    def to_dict(self) -> dict:
        out: dict = {
            "bot_id": self.bot_id,
            "bot_name": self.bot_name,
            "directive_mode": self.directive_mode,
            "updated_at": self.updated_at,
        }
        if self.target_uuid is not None:
            out["target_uuid"] = self.target_uuid
        if self.target_label is not None:
            out["target_label"] = self.target_label
        if self.health is not None:
            out["health"] = self.health
        if self.position is not None:
            out["position"] = [round(float(v), 1) for v in self.position]
        if self.arena is not None:
            out["arena"] = self.arena
        return out


class _TeamSlot:
    """Private mutable state for one team (guarded by TeamBoard._lock)."""

    def __init__(self, name: str, members: list[str], *, message_limit: int) -> None:
        self.name = name
        self.members = list(members)
        self.plan: str | None = None
        self.plan_by: str | None = None
        self.plan_at: float | None = None
        self.bot_states: dict[str, BotCombatState] = {}  # lower(bot_name) -> state
        self.messages: deque[dict] = deque(maxlen=message_limit)
        # the squad's rules (companion_squad): off for a team named solo, and the
        # enemy the team's bots last agreed to go for
        self.squad_on = True
        self.squad_focus: str | None = None
        self.roles: dict[str, str] = {}  # lower(member) -> role (arena_roles)
        self.strategy: dict | None = None  # set_strategy's record


class TeamBoard:
    """Thread-safe registry of active teams and per-team isolated blackboards."""

    def __init__(
        self,
        *,
        clock: Callable[[], float] = time.time,
        message_limit: int = MESSAGE_LIMIT,
    ) -> None:
        self._clock = clock
        self._message_limit = max(1, int(message_limit))
        self._lock = threading.RLock()
        self._teams: dict[str, _TeamSlot] = {}
        self._member_team: dict[str, str] = {}  # lower(name) -> team name
        self._arena: str | None = None
        self._mode: str | None = None
        self._match_id: str | None = None

    def set_teams(
        self,
        teams: Mapping[str, list[str] | tuple[str, ...]],
        *,
        arena: str | None = None,
        mode: str | None = None,
        match_id: str | None = None,
        solo: list[str] | tuple[str, ...] = (),
        roles: Mapping[str, str] | None = None,
    ) -> dict:
        """Register the teams of a match (or a squad outside one). ``solo``: the
        teams whose bots fight each on its own, with none of the squad's rules: the
        control side of an A/B series. ``roles``: member name -> squad role
        (``arena_roles.ROLES``), any case."""
        if not isinstance(teams, Mapping) or not teams:
            raise ValueError("teams must map at least one team name to member names")
        slots: dict[str, _TeamSlot] = {}
        index: dict[str, str] = {}
        for raw_team, raw_members in teams.items():
            team = str(raw_team).strip()
            if not team:
                raise ValueError("team name must be non-empty")
            if not isinstance(raw_members, (list, tuple)):
                raise ValueError(f"team {team!r} members must be a list of names")
            clean_members: list[str] = []
            for m in raw_members:
                if not isinstance(m, str) or not m.strip():
                    raise ValueError(f"team {team!r} has an invalid member name")
                name = m.strip()
                key = name.lower()
                if key in index:
                    raise ValueError(f"{name!r} cannot belong to more than one team")
                index[key] = team
                clean_members.append(name)
            if not clean_members:
                raise ValueError(f"team {team!r} must have at least one member")
            slots[team] = _TeamSlot(
                team, clean_members, message_limit=self._message_limit
            )
        if isinstance(solo, str) or not isinstance(solo, (list, tuple)):
            raise ValueError("solo must be a list of team names")
        for raw in solo:
            name = str(raw).strip()
            if name not in slots:
                raise ValueError(f"solo names {name!r}, which is not a team")
            slots[name].squad_on = False
        if roles is not None and not isinstance(roles, Mapping):
            raise ValueError("roles must map member names to roles")
        for raw_name, raw_role in (roles or {}).items():
            key = str(raw_name).strip().lower()
            role = str(raw_role).strip().lower()
            if key not in index:
                raise ValueError(f"roles name {raw_name!r}, who is on no team")
            if role not in ROLES:
                raise ValueError(f"role {raw_role!r} is not one of {', '.join(ROLES)}")
            slots[index[key]].roles[key] = role
        with self._lock:
            self._teams = slots
            self._member_team = index
            self._arena = arena
            self._mode = mode
            self._match_id = match_id
            return self.snapshot_all()

    def clear_teams(self, *, match_id: str | None = None) -> bool:
        """Clear every team. With ``match_id``, only that match's teams: a match
        ending never clears another's, nor teams set outside any match."""
        with self._lock:
            if match_id is not None and self._match_id != match_id:
                return False
            self._teams = {}
            self._member_team = {}
            self._arena = None
            self._mode = None
            self._match_id = None
            return True

    def active(self) -> bool:
        with self._lock:
            return bool(self._teams)

    def team_names(self) -> list[str]:
        with self._lock:
            return list(self._teams)

    def metadata(self) -> dict:
        with self._lock:
            return {
                "arena": self._arena,
                "mode": self._mode,
                "match_id": self._match_id,
            }

    def team_of(self, name: str | None) -> str | None:
        if not name:
            return None
        with self._lock:
            return self._member_team.get(str(name).lower())

    def same_team(self, a: str | None, b: str | None) -> bool:
        if not a or not b:
            return False
        with self._lock:
            ta = self._member_team.get(str(a).lower())
            return ta is not None and ta == self._member_team.get(str(b).lower())

    def teammates_of(self, name: str, *, include_self: bool = False) -> list[str]:
        with self._lock:
            team = self._member_team.get(str(name).lower())
            if team is None:
                return []
            lower = str(name).lower()
            return [
                m
                for m in self._teams[team].members
                if include_self or m.lower() != lower
            ]

    def enemies_of(self, name: str) -> list[str]:
        with self._lock:
            team = self._member_team.get(str(name).lower())
            if team is None:
                return []
            return [
                m
                for other_team, slot in self._teams.items()
                if other_team != team
                for m in slot.members
            ]

    def members_of(self, team: str) -> list[str]:
        with self._lock:
            slot = self._teams.get(team)
            return list(slot.members) if slot is not None else []

    def update_bot_state(
        self,
        bot_id: str,
        bot_name: str,
        *,
        target_uuid: str | None = None,
        target_label: str | None = None,
        health: float | None = None,
        position: tuple[float, float, float] | list[float] | None = None,
        directive_mode: str = "auto",
        arena: str | None = None,
    ) -> None:
        pos = (
            tuple(float(v) for v in position)
            if isinstance(position, (list, tuple)) and len(position) == 3
            else None
        )
        with self._lock:
            team = self._member_team.get(bot_name.lower())
            if team is None:
                return
            self._teams[team].bot_states[bot_name.lower()] = BotCombatState(
                bot_id=bot_id,
                bot_name=bot_name,
                target_uuid=target_uuid,
                target_label=target_label,
                health=health,
                position=pos,
                directive_mode=directive_mode,
                arena=arena,
                updated_at=self._clock(),
            )

    def clear_bot_state(self, bot_name: str) -> None:
        with self._lock:
            team = self._member_team.get(bot_name.lower())
            if team is not None:
                self._teams[team].bot_states.pop(bot_name.lower(), None)

    def claims_for(self, bot_name: str) -> dict[str, str]:
        """Other bots' live target UUIDs on the SAME team (ignoring stale entries)."""
        now = self._clock()
        lower = bot_name.lower()
        with self._lock:
            team = self._member_team.get(lower)
            if team is None:
                return {}
            claims: dict[str, str] = {}
            for key, state in self._teams[team].bot_states.items():
                if key == lower or not state.target_uuid:
                    continue
                if now - state.updated_at <= CLAIM_TTL_S:
                    claims[state.bot_name] = state.target_uuid
            return claims

    def healths(self, member_name: str | None) -> dict[str, float]:
        """What ``member_name``'s team knows of its own bots' health (lower-case
        name -> health), from each bot's last look while that is fresh: an arena's
        status reports no health for players, and a bot knows only its own."""
        now = self._clock()
        with self._lock:
            slot = self._slot_of(member_name)
            if slot is None:
                return {}
            return {
                key: float(state.health)
                for key, state in slot.bot_states.items()
                if state.health is not None and now - state.updated_at <= CLAIM_TTL_S
            }

    def _slot_of(self, member_name: str | None) -> _TeamSlot | None:
        team = self._member_team.get(str(member_name or "").lower())
        return self._teams.get(team) if team is not None else None

    def squad_on(self, member_name: str | None) -> bool:
        """Whether ``member_name`` fights by the squad's rules: on a team, and that
        team not named solo."""
        with self._lock:
            slot = self._slot_of(member_name)
            return slot is not None and slot.squad_on

    def squad_focus(self, member_name: str | None) -> str | None:
        """The enemy uuid ``member_name``'s team last agreed to go for."""
        with self._lock:
            slot = self._slot_of(member_name)
            return slot.squad_focus if slot is not None else None

    def set_squad_focus(self, member_name: str | None, uuid: str | None) -> None:
        with self._lock:
            slot = self._slot_of(member_name)
            if slot is not None:
                slot.squad_focus = str(uuid) if uuid else None

    def roles_for(self, member_name: str | None) -> dict[str, str]:
        """The squad roles of ``member_name``'s team: lower-case name -> role."""
        with self._lock:
            slot = self._slot_of(member_name)
            return dict(slot.roles) if slot is not None else {}

    def set_strategy(
        self,
        team: str,
        mode: str,
        *,
        focus: str | None = None,
        leader: str | None = None,
        by: str | None = None,
    ) -> dict:
        """Set ``team``'s strategy (STRATEGY_MODES): ``focus`` a mob type the whole
        squad goes for first (a bare name is ``minecraft:``), ``leader`` the member
        the squad forms on (None: its rules pick one). Returns the record kept."""
        if mode not in STRATEGY_MODES:
            raise ValueError(
                f"strategy must be one of {', '.join(STRATEGY_MODES)}, not {mode!r}"
            )
        kind = str(focus).strip().lower() if focus else None
        if kind and ":" not in kind:
            kind = f"minecraft:{kind}"
        with self._lock:
            slot = self._teams.get(team)
            if slot is None:
                raise LookupError(f"no team {team!r}")
            name = None
            if leader:
                name = next(
                    (m for m in slot.members if m.lower() == str(leader).lower()), None
                )
                if name is None:
                    raise ValueError(f"leader {leader!r} is not on team {team!r}")
            slot.strategy = {
                "mode": mode,
                "focus": kind or None,
                "leader": name,
                "by": by,
                "at": self._clock(),
            }
            return dict(slot.strategy)

    def strategy_for(self, member_name: str | None) -> dict | None:
        """``member_name``'s team strategy, or None while none was set."""
        with self._lock:
            slot = self._slot_of(member_name)
            if slot is None or slot.strategy is None:
                return None
            return dict(slot.strategy)

    def set_plan(self, team: str, plan: str, *, by: str | None = None) -> None:
        text = " ".join(str(plan).split())
        with self._lock:
            slot = self._teams.get(team)
            if slot is None:
                return
            slot.plan = text or None
            slot.plan_by = by
            slot.plan_at = self._clock()

    def record_message(
        self,
        team: str,
        sender: str,
        text: str,
        *,
        channel: str = "team",
        at: float | None = None,
    ) -> None:
        line = " ".join(str(text).split())
        if not line:
            return
        with self._lock:
            slot = self._teams.get(team)
            if slot is None:
                return
            slot.messages.append(
                {
                    "at": self._clock() if at is None else float(at),
                    "sender": str(sender),
                    "text": line,
                    "channel": channel,
                }
            )

    def snapshot_team(self, team: str, *, now: float | None = None) -> dict | None:
        current = self._clock() if now is None else float(now)
        with self._lock:
            slot = self._teams.get(team)
            if slot is None:
                return None
            return {
                "team": slot.name,
                "arena": self._arena,
                "mode": self._mode,
                "match_id": self._match_id,
                "members": list(slot.members),
                "plan": slot.plan,
                "plan_by": slot.plan_by,
                "squad": {"on": slot.squad_on, "focus": slot.squad_focus},
                "roles": {
                    m: slot.roles[m.lower()]
                    for m in slot.members
                    if m.lower() in slot.roles
                },
                "strategy": dict(slot.strategy) if slot.strategy else None,
                "bot_states": {
                    state.bot_name: state.to_dict()
                    for state in slot.bot_states.values()
                    if current - state.updated_at <= CLAIM_TTL_S * 4
                },
                "recent_messages": [dict(m) for m in slot.messages],
            }

    def snapshot_for(self, member_name: str, *, now: float | None = None) -> dict:
        with self._lock:
            team = self._member_team.get(str(member_name).lower())
            if team is None:
                return {
                    "team": None,
                    "arena": self._arena,
                    "mode": self._mode,
                    "members": [],
                    "plan": None,
                    "squad": {"on": False, "focus": None},
                    "roles": {},
                    "strategy": None,
                    "bot_states": {},
                    "recent_messages": [],
                }
            return self.snapshot_team(team, now=now)

    def snapshot_all(self) -> dict:
        now = self._clock()
        with self._lock:
            return {
                "arena": self._arena,
                "mode": self._mode,
                "match_id": self._match_id,
                "teams": {
                    name: self.snapshot_team(name, now=now) for name in self._teams
                },
            }


__all__ = [
    "BotCombatState",
    "CLAIM_TTL_S",
    "DEFAULT_DIRECTIVE",
    "DEFAULT_TTL_S",
    "MAX_TTL_S",
    "MESSAGE_LIMIT",
    "STRATEGY_MODES",
    "TACTIC_MODES",
    "TACTIC_MODE_SET",
    "TacticDirective",
    "TeamBoard",
]
