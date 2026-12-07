"""An in-memory stand-in for the body's team book, for the Python tests.

The real book is Java (mcb-core/combat ``TeamBook``, tested there). This keeps just
enough of its observable behaviour (the ``GET /teams`` shapes and the team ops'
refusals) for the fleet, coordinator and API tests to run against it.
``install(monkeypatch)`` points the ``jobs_client`` team helpers at one hub.
"""

from __future__ import annotations

from mclab import jobs_client
from mclab.companion_intents import STRATEGY_MODES
from mclab.jobs_client import JobError

STACK = {"mode": "stack", "focus": None, "leader": None}


class FakeTeams:
    def __init__(self) -> None:
        self.arena: str | None = None
        self.mode: str | None = None
        self.match_id: str | None = None
        self.members: dict[str, list[str]] = {}
        self.solo: set[str] = set()
        self.roles: dict[str, str] = {}
        self.plans: dict[str, tuple[str, str | None]] = {}
        self.strategies: dict[str, dict] = {}
        self.messages: dict[str, list[dict]] = {}
        self.claims: dict[str, str] = {}  # member -> target uuid
        self.calls: list[tuple] = []
        self.strategy_writes = 0

    # --- reads ---------------------------------------------------------------------
    def snapshot_of(self, name: str) -> dict:
        plan, plan_by = self.plans.get(name, ("", None))
        members = self.members[name]
        return {
            "team": name,
            "arena": self.arena,
            "mode": self.mode,
            "match_id": self.match_id,
            "members": list(members),
            "plan": plan,
            "plan_by": plan_by,
            "solo": name in self.solo,
            "roles": {
                m: r
                for m, r in self.roles.items()
                if m.lower() in map(str.lower, members)
            },
            "strategy": self.strategies.get(name, dict(STACK)),
            "bot_states": {},
            "recent_messages": list(self.messages.get(name, [])),
        }

    def snapshot_all(self) -> dict:
        return {
            "arena": self.arena,
            "mode": self.mode,
            "match_id": self.match_id,
            "teams": {name: self.snapshot_of(name) for name in self.members},
        }

    def team_of(self, name: str) -> str | None:
        for team, members in self.members.items():
            if name.lower() in (m.lower() for m in members):
                return team
        return None

    # --- the jobs_client surface -----------------------------------------------------
    def teams(self, bridge, *, team=None, bot=None) -> dict:
        self.calls.append(("teams", team, bot))
        if team is not None:
            if team not in self.members:
                raise JobError("teams", "unknown_team", team)
            return self.snapshot_of(team)
        if bot is not None:
            mine = self.team_of(bot)
            reply = self.snapshot_of(mine) if mine else {"team": None}
            mates = {m for m in self.members.get(mine, []) if m.lower() != bot.lower()}
            reply["claims"] = {m: u for m, u in self.claims.items() if m in mates}
            return reply
        return self.snapshot_all()

    def team_set(
        self,
        bridge,
        teams,
        *,
        arena=None,
        mode=None,
        match_id=None,
        solo=(),
        roles=None,
    ) -> dict:
        self.calls.append(("team_set", teams))
        if not teams:
            raise JobError("team_set", "bad_request", "teams")
        seen: set[str] = set()
        for members in teams.values():
            for member in members:
                if member.lower() in seen:
                    raise JobError("team_set", "bad_request", f"{member} on two teams")
                seen.add(member.lower())
        for name in solo:
            if name not in teams:
                raise JobError("team_set", "bad_request", f"{name} is not a team")
        self.members = {name: list(members) for name, members in teams.items()}
        self.arena, self.mode, self.match_id = arena, mode, match_id
        self.solo, self.roles = set(solo), dict(roles or {})
        self.plans, self.strategies, self.messages, self.claims = {}, {}, {}, {}
        return self.snapshot_all()

    def team_clear(self, bridge, match_id=None) -> dict:
        self.calls.append(("team_clear", match_id))
        if match_id is not None and match_id != self.match_id:
            return {"cleared": False, "snapshot": self.snapshot_all()}
        self.members = {}
        self.arena = self.mode = self.match_id = None
        self.solo, self.roles = set(), {}
        return {"cleared": True, "snapshot": self.snapshot_all()}

    def team_note(
        self,
        bridge,
        team,
        *,
        plan=None,
        strategy=None,
        message=None,
        sender=None,
        channel=None,
        by=None,
    ) -> dict:
        self.calls.append(("team_note", team))
        if team not in self.members:
            raise JobError("team_note", "not_found", team)
        if plan is None and strategy is None and message is None:
            raise JobError("team_note", "bad_request", "plan, strategy or message")
        reply: dict = {}
        if plan is not None:
            self.plans[team] = (" ".join(plan.split()), by)
        if strategy is not None:
            if strategy.get("mode") not in STRATEGY_MODES:
                raise JobError("team_note", "bad_request", "strategy")
            leader = strategy.get("leader")
            if leader is not None:
                found = [m for m in self.members[team] if m.lower() == leader.lower()]
                if not found:
                    raise JobError("team_note", "bad_request", "leader")
                leader = found[0]
            kept = {
                "mode": strategy["mode"],
                "focus": strategy.get("focus"),
                "leader": leader,
            }
            self.strategies[team] = kept
            self.strategy_writes += 1
            reply["strategy"] = dict(kept)
        if message is not None:
            self.messages.setdefault(team, []).append(
                {"sender": sender, "text": message, "channel": channel or "team"}
            )
        return reply


def install(monkeypatch) -> FakeTeams:
    hub = FakeTeams()
    for name in ("teams", "team_set", "team_clear", "team_note"):
        monkeypatch.setattr(jobs_client, name, getattr(hub, name))
    return hub
