"""Who is on whose team, read from the body's ``GET /teams`` reply.

The team book lives in the Java body (mcb-core/combat ``TeamBook``); this is only a
read-only view of one snapshot of it, for the chat paths that ask "is that my
teammate?". It owns no state: ask the fleet for a fresh one.
"""

from __future__ import annotations


class TeamsView:
    def __init__(self, snapshot: dict | None = None) -> None:
        snapshot = snapshot or {}
        self.arena = snapshot.get("arena")
        self.mode = snapshot.get("mode")
        self.match_id = snapshot.get("match_id")
        self._teams: dict[str, list[str]] = {
            name: list((row or {}).get("members") or ())
            for name, row in (snapshot.get("teams") or {}).items()
        }
        self._of = {
            member.lower(): team
            for team, members in self._teams.items()
            for member in members
        }

    def team_names(self) -> list[str]:
        return list(self._teams)

    def members_of(self, team: str) -> list[str]:
        return list(self._teams.get(team, ()))

    def team_of(self, name: str | None) -> str | None:
        return self._of.get(str(name).lower()) if name else None

    def same_team(self, a: str | None, b: str | None) -> bool:
        team = self.team_of(a)
        return team is not None and team == self.team_of(b)

    def teammates_of(self, name: str) -> list[str]:
        team = self.team_of(name)
        if team is None:
            return []
        return [m for m in self._teams[team] if m.lower() != str(name).lower()]

    def enemies_of(self, name: str) -> list[str]:
        team = self.team_of(name)
        if team is None:
            return []
        return [m for t, ms in self._teams.items() if t != team for m in ms]
