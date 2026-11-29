"""Squad micro-tactics: what a team's bots agree on with no word between them.

Pure rules over an arena's match status (docs/ARENA_RUNTIME.md: arena_status), which
every bot of a team reads on each look of its attack job. The same status gives the
same answer to each of them, so the squad acts as one on the look after a health
drop or a kill, where a call from the LLM coordinator lands four seconds and a fight
slice later (docs/TEAM_COORDINATION.md, the symmetric 2v2 series of 2026-11-28).

A plan never names a target outright. It weighs foes, and ``companion_attack`` divides
a foe's distance by its weight as it does for a caster (``THREAT``), then applies its
own rules: an enemy in the bot's face comes before any call.

 - the call (``team_focus``), team against team: one enemy player for the whole
   squad, the one nearest the team as a whole, a hurt one before a healthy one;
 - the peel: the foes on a badly hurt teammate, for the one healthy teammate nearest.

A raid squad (any mode without enemy players) whose bots have roles (``arena_roles``,
on the team's board) plays them, under the team's strategy (``TeamBoard``
``set_strategy``, the captain's to change; ``stack`` while none is set):

 - roles weigh the foes their kit is for (``ROLE_WEIGHTS``): the vanguard the
   brutes, and any foe on a teammate; the striker the casters and archers, and the
   strikers share one caster (the raid's call, kept as the team's call is); the
   medic shoots the brutes from range (its first arrows weaken them);
 - a leader (the strategy's, else the first live vanguard): under ``stack`` the
   others fight within a leash of it and walk back when far; ``kite`` does the same
   at range, everyone shooting; ``spread`` lets each bot go its own way and leaves
   a foe a teammate claimed to that teammate (divide and conquer);
 - the medic throws healing at a hurt teammate in reach (``Heal``), regeneration at
   a sore one, and runs to a hurt one out of reach;
 - a strategy ``focus`` (a mob type) is everyone's first.
"""

from __future__ import annotations

import math
from collections.abc import Mapping
from dataclasses import dataclass, field

PLAYER_HEALTH = 20.0
# A foe's weight divides its distance, as THREAT does (a witch is 2.5, an evoker 3.0).
FOCUS_WEIGHT = 2.0  # the squad's call: taken unless another enemy is twice as near
PEEL_WEIGHT = 3.0  # a foe on a badly hurt teammate, for the one who peels it
# An enemy at no health counts as half as far: a kill within reach is worth a few
# blocks of walk, not a run across the arena.
HEALTH_FLOOR = 0.5
# The call moves to another enemy only when that one scores this much better, so it
# does not flip as two enemies circle (the commit rule of a single bot, for a team).
FOCUS_SWITCH = 0.7
# A teammate at or under this is one hit from death: a vindicator's axe takes 8.6 to
# 11.4 (raid series 20261128T214146Z)
PEEL_HEALTH = 10.0
PEEL_REACH = 5.0  # a foe this near the hurt teammate is on it

M = "minecraft:"
VANGUARD, STRIKER, MEDIC = "vanguard", "striker", "medic"
CASTERS = {M + "evoker": 3.0, M + "witch": 2.5}  # the raid's call: THREAT's casters
# What each role is for, as weights on a foe's type (THREAT already weighs casters).
ROLE_WEIGHTS = {
    VANGUARD: {M + "vindicator": 2.0, M + "ravager": 2.0, M + "vex": 1.5},
    STRIKER: {M + "evoker": 1.5, M + "witch": 1.5, M + "pillager": 1.5},
    MEDIC: {M + "vindicator": 1.5, M + "ravager": 1.5},
}
GUARD_WEIGHT = 1.5  # the vanguard: a foe within PEEL_REACH of a teammate
STACK_LEASH = 10  # stack: a follower fights within this of the leader
MEDIC_LEASH = 8  # the medic keeps nearer, in the squad's middle
KITE_LEASH = 14  # kite: everyone shoots from around the leader
STACK_RETURN = 12.0  # a follower this far from the leader walks back to it...
FACE = 4.0  # ...unless a foe is this near it: it fights that first
STACK_ENGAGE = 16.0  # a foe farther than this from the leader (or, for the leader,
FAR_WEIGHT = 0.5  # from the squad's middle) counts as twice as far
SPLIT_PENALTY = 1.8  # spread: a foe a teammate claimed counts as this much farther
HEAL_AT = 12.0  # the medic throws healing at a teammate at or under this
REGEN_AT = 16.0  # and regeneration at one at or under this
HEAL_REACH = 5.0  # a throw at a teammate this near (a lob reaches about 5.5)
MEDIC_RUN = 24.0  # the medic runs to a hurt teammate within this, out of reach
STRATEGIES = ("stack", "spread", "kite")


@dataclass(frozen=True)
class Heal:
    """A splash for a teammate: ``kind`` heal (instant health) or regen."""

    mate: str
    position: tuple[float, float, float]
    kind: str


@dataclass(frozen=True)
class Plan:
    """What the squad's rules say to one bot, this look."""

    focus: str | None = None  # the team's call: an enemy player's (a caster's) uuid
    peel: str | None = None  # the hurt teammate this bot peels for
    weights: dict[str, float] = field(default_factory=dict)  # foe uuid -> weight
    role: str | None = None
    leader: str | None = None  # the teammate the squad forms on
    anchor: tuple[float, float, float] | None = None  # fight within ``leash`` of it
    leash: int | None = None
    walk_to: tuple[float, float, float] | None = None  # walk there before fighting
    heal: Heal | None = None  # the medic's throw this look
    ranged: bool = False  # fight from range where the kit allows
    # Look again soon (TEAM_LOOK_TICKS, not a solo bot's full fight slice): enemy
    # players, a peel or a teammate one hit from needing one (PEEL_HEALTH), or, for
    # the medic, a teammate it would heal (REGEN_AT: at that cue for every role, the
    # ladder squads fought 61-tick slices against 201, series 20261129T063251Z).
    # A raid squad that looked
    # every 60 ticks regardless fought 52-tick slices against a solo bot's 111 to 126,
    # dealt 10 to 20% less damage a tick and took a fifth longer over raid-gauntlet
    # (series 20261129T054506Z against 20261129T052949Z).
    urgent: bool = False


NO_PLAN = Plan()


def _at(row) -> tuple[float, float, float] | None:
    at = row.get("position") if isinstance(row, dict) else None
    if isinstance(at, (list, tuple)) and len(at) == 3:
        return tuple(float(v) for v in at)
    return None


def _health(row) -> float:
    value = row.get("health")
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return float(value)
    return PLAYER_HEALTH  # not reported: weighed as unhurt


def _people(match) -> list[dict]:
    if not isinstance(match, dict):
        return []
    return [
        p
        for p in match.get("participants") or ()
        if isinstance(p, dict) and p.get("name")
    ]


def _sides(match, bot: str | None):
    """``(me, squad, enemies)``: the bot's own row, its live placed side (the bot
    among them) and the live placed enemy players; None when the bot is not alive
    in the match. Team against team a side is a team; in any other mode every
    participant is on the bot's side and no player is an enemy."""
    people = _people(match)
    lower = (bot or "").lower()
    me = next((p for p in people if str(p["name"]).lower() == lower), None)
    if me is None or not me.get("alive") or _at(me) is None:
        return None
    live = [p for p in people if p.get("alive") and _at(p) is not None]
    if match.get("mode") != "teams":
        return me, live, []
    side = me.get("team")
    if not side:
        return me, [me], []
    squad = [p for p in live if p.get("team") == side]
    enemies = [p for p in live if p.get("team") and p["team"] != side]
    return me, squad, enemies


def _score(enemy, squad) -> float:
    """How good a call ``enemy`` is: lower is better. The mean distance from the
    squad, shortened for a hurt enemy."""
    at = _at(enemy)
    mean = sum(math.dist(_at(p), at) for p in squad) / len(squad)
    hurt = min(1.0, max(0.0, _health(enemy) / PLAYER_HEALTH))
    return mean * (HEALTH_FLOOR + (1.0 - HEALTH_FLOOR) * hurt)


def _focus(squad, enemies, previous: str | None) -> str | None:
    if len(squad) < 2 or not enemies:
        return None  # a bot alone has nobody to agree with
    best = min(enemies, key=lambda e: (_score(e, squad), str(e.get("uuid"))))
    kept = next((e for e in enemies if str(e.get("uuid")) == previous), None)
    if kept is not None and _score(best, squad) >= FOCUS_SWITCH * _score(kept, squad):
        best = kept
    return str(best.get("uuid"))


def team_focus(match, bot: str | None, previous: str | None = None) -> str | None:
    """The uuid of the enemy player the bot's whole team goes for, or None (no
    teams, no teammate alive, no enemy alive). ``previous``: the call so far."""
    sides = _sides(match, bot)
    if sides is None:
        return None
    _, squad, enemies = sides
    return _focus(squad, enemies, previous)


def _foes(match, enemies) -> list[tuple[str, tuple[float, float, float]]]:
    """Every foe that can be on a teammate: the enemy players and the wave mobs."""
    rows = [*enemies, *(match.get("wave_mobs") or ())]
    side = {str(e.get("team")) for e in enemies}
    for m in match.get("team_mobs") or ():  # the other teams' allied mobs
        if isinstance(m, dict) and m.get("alive", True) and str(m.get("team")) in side:
            rows.append(m)
    out = []
    for row in rows:
        at = _at(row)
        if at is not None and row.get("uuid"):
            out.append((str(row["uuid"]), at))
    return out


def _peel(match, me, squad, enemies) -> tuple[str | None, dict[str, float]]:
    """The teammate ``me`` peels for and the foes on it. One peeler for a hurt
    teammate, the nearest healthy one (by name where two are as near), so the rest
    of the squad keeps to its own fight."""
    if _health(me) <= PEEL_HEALTH:
        return None, {}
    foes = _foes(match, enemies)
    healthy = [p for p in squad if _health(p) > PEEL_HEALTH]
    for mate in sorted(squad, key=lambda p: (_health(p), str(p["name"]))):
        if mate is me or _health(mate) > PEEL_HEALTH:
            continue
        spot = _at(mate)
        on_it = [uuid for uuid, at in foes if math.dist(at, spot) <= PEEL_REACH]
        if not on_it:
            continue
        peeler = min(healthy, key=lambda p: (math.dist(_at(p), spot), str(p["name"])))
        if peeler is me:
            return str(mate["name"]), dict.fromkeys(on_it, PEEL_WEIGHT)
    return None, {}


def _with_health(match, health):
    """The match with each player's ``health`` filled in from ``health`` (lower-case
    name -> health) where the status row has none. A copy: the status is shared."""
    if not health or not isinstance(match, dict):
        return match
    people = []
    for row in match.get("participants") or ():
        if isinstance(row, dict) and row.get("health") is None:
            known = health.get(str(row.get("name")).lower())
            if known is not None:
                row = {**row, "health": float(known)}
        people.append(row)
    return {**match, "participants": people}


def plan(
    match,
    bot: str | None,
    previous_focus: str | None = None,
    health: Mapping[str, float] | None = None,
    *,
    roles: Mapping[str, str] | None = None,
    strategy: Mapping | None = None,
    claims: Mapping[str, str] | None = None,
) -> Plan:
    """The squad's plan for ``bot`` from the match status: the team's call (to keep
    for the next look: ``previous_focus``) and this bot's weights on the foes.
    ``health``: what the team knows of its own bots' health (lower-case name ->
    health, the team's board), for a status that reports none for players.
    ``roles`` (lower-case name -> role), ``strategy`` (the board's record) and
    ``claims`` (teammate -> the foe uuid it fights) shape a raid squad's plan."""
    match = _with_health(match, health)
    sides = _sides(match, bot)
    if sides is None:
        return NO_PLAN
    me, squad, enemies = sides
    if not enemies and len(squad) >= 2 and (roles or strategy):
        return _raid(match, me, squad, previous_focus, roles or {}, strategy, claims)
    focus = _focus(squad, enemies, previous_focus)
    weights: dict[str, float] = {}
    if focus is not None:
        weights[focus] = FOCUS_WEIGHT
    mate, peeled = (None, {}) if len(squad) < 2 else _peel(match, me, squad, enemies)
    for uuid, weight in peeled.items():
        weights[uuid] = max(weight, weights.get(uuid, 1.0))
    urgent = bool(enemies) or mate is not None
    return Plan(focus=focus, peel=mate, weights=weights, urgent=urgent)


def _role(row, roles: Mapping[str, str]) -> str | None:
    return roles.get(str(row["name"]).lower())


def _leader(squad, roles, strategy) -> dict:
    """The strategy's leader while alive, else the first live vanguard, else the
    first of the squad."""
    named = str((strategy or {}).get("leader") or "").lower()
    for row in squad:
        if named and str(row["name"]).lower() == named:
            return row
    return next((r for r in squad if _role(r, roles) == VANGUARD), squad[0])


def _middle(rows) -> tuple[float, float, float]:
    spots = [_at(r) for r in rows]
    return tuple(sum(p[i] for p in spots) / len(spots) for i in range(3))


def _raid_call(mobs, squad, previous: str | None) -> str | None:
    """The caster the strikers share: the nearest the squad as a whole, weighed as
    THREAT weighs casters, kept unless another is clearly better (FOCUS_SWITCH)."""
    casters = [(u, at, k) for u, at, k in mobs if k in CASTERS]
    if not casters:
        return None

    def score(caster) -> float:
        _, at, kind = caster
        mean = sum(math.dist(_at(p), at) for p in squad) / len(squad)
        return mean / CASTERS[kind]

    best = min(casters, key=lambda c: (score(c), c[0]))
    kept = next((c for c in casters if c[0] == previous), None)
    if kept is not None and score(best) >= FOCUS_SWITCH * score(kept):
        best = kept
    return best[0]


def _medic(me, squad) -> tuple[Heal | None, tuple | None]:
    """The medic's heal this look, or the teammate it runs to."""
    here = _at(me)
    mates = sorted(
        (p for p in squad if p is not me),
        key=lambda p: (_health(p), str(p["name"])),
    )
    for row in mates:
        if _health(row) > HEAL_AT:
            break
        gap = math.dist(here, _at(row))
        if gap <= HEAL_REACH:
            return Heal(str(row["name"]), _at(row), "heal"), None
        if gap <= MEDIC_RUN:
            return None, _at(row)
    for row in mates:
        if _health(row) <= REGEN_AT and math.dist(here, _at(row)) <= HEAL_REACH:
            return Heal(str(row["name"]), _at(row), "regen"), None
    return None, None


def _raid(match, me, squad, previous, roles, strategy, claims) -> Plan:
    strategy = strategy or {}
    mode = strategy.get("mode") if strategy.get("mode") in STRATEGIES else "stack"
    role = _role(me, roles)
    leader = _leader(squad, roles, strategy)
    here = _at(me)
    mobs = [
        (str(m["uuid"]), _at(m), str(m.get("type")))
        for m in match.get("wave_mobs") or ()
        if isinstance(m, dict) and m.get("uuid") and _at(m) is not None
    ]
    call = _raid_call(mobs, squad, previous)
    focus_kind = strategy.get("focus")
    mates = [_at(p) for p in squad if p is not me]
    centre = _at(leader) if leader is not me else _middle(squad)
    claimed: dict[str, int] = {}
    if mode == "spread":
        for uuid in (claims or {}).values():
            if uuid:
                claimed[str(uuid)] = claimed.get(str(uuid), 0) + 1
    weights: dict[str, float] = {}
    for uuid, at, kind in mobs:
        w = ROLE_WEIGHTS.get(role, {}).get(kind, 1.0)
        if role == VANGUARD and any(math.dist(at, m) <= PEEL_REACH for m in mates):
            w *= GUARD_WEIGHT
        if role == STRIKER and uuid == call:
            w *= FOCUS_WEIGHT
        if focus_kind and kind == focus_kind:
            w *= FOCUS_WEIGHT
        if mode != "spread" and math.dist(at, centre) > STACK_ENGAGE:
            w *= FAR_WEIGHT
        w /= SPLIT_PENALTY ** claimed.get(uuid, 0)
        if w != 1.0:
            weights[uuid] = round(w, 4)
    mate, peeled = _peel(match, me, squad, [])
    for uuid, weight in peeled.items():
        weights[uuid] = max(weight, weights.get(uuid, 1.0))
    anchor = leash = walk_to = heal = None
    if mode != "spread" and leader is not me:
        reach = MEDIC_LEASH if role == MEDIC else KITE_LEASH if mode == "kite" else (
            STACK_LEASH
        )
        gap = math.dist(here, _at(leader))
        if gap <= reach:
            anchor, leash = _at(leader), reach
        elif gap > STACK_RETURN and not any(
            math.dist(here, at) <= FACE for _, at, _ in mobs
        ):
            walk_to = _at(leader)
    if role == MEDIC:
        heal, run = _medic(me, squad)
        if run is not None:
            walk_to, anchor, leash = run, None, None
    return Plan(
        focus=call,
        peel=mate,
        weights=weights,
        role=role,
        leader=str(leader["name"]),
        anchor=anchor,
        leash=leash,
        walk_to=walk_to,
        heal=heal,
        ranged=role == MEDIC or mode == "kite",
        urgent=mate is not None
        or any(
            _health(p) <= (REGEN_AT if role == MEDIC else PEEL_HEALTH)
            for p in squad
            if p is not me
        ),
    )


__all__ = [
    "FOCUS_SWITCH",
    "FOCUS_WEIGHT",
    "HEALTH_FLOOR",
    "NO_PLAN",
    "PEEL_HEALTH",
    "PEEL_REACH",
    "PEEL_WEIGHT",
    "Plan",
    "plan",
    "team_focus",
]
