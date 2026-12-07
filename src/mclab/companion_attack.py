"""An owner-commanded attack: which entity is the target, and what ends the job.

Pure rules over the observation's ``visible_entities`` and the body's ``/players``
roster (every online player: name, position, dimension, game mode, invulnerable).
The session's ``attack`` job loops: find the target, close in, fight with the
tactic ``companion_combat`` picks, find it again.
Docs: COMPANION_COMBAT_PLAN_2026-11-23.md ("Commanded attack").
"""

import math
from dataclasses import dataclass, replace

from mclab import companion_combat as combat
from mclab.companion_combat import HOSTILE
from mclab.companion_defense import PLAYER

LOST = "lost"  # logged out, in another dimension, or nothing of that type in sight
INVULNERABLE = "invulnerable"  # creative, spectator or invulnerable: it cannot be hurt
KILLED = "killed"
LOW_HEALTH = "low_health"  # the health floor: the fight ends, the guard takes over

UNHURTABLE_MODES = frozenset({"creative", "spectator"})


@dataclass(frozen=True)
class Directive:
    """The order the body holds for this bot (the ``directive`` op's reply): the mode
    and what it names. The team book, its expiry and its rules live in Java."""

    mode: str = "auto"
    target: str | None = None
    ally: str | None = None
    position: tuple[int, int, int] | None = None
    weapon: str | None = None

    @classmethod
    def from_wire(cls, data: dict | None) -> "Directive":
        data = data or {}
        position = data.get("position")
        return cls(
            mode=data.get("mode") or "auto",
            target=data.get("target"),
            ally=data.get("ally"),
            position=tuple(int(v) for v in position) if position else None,
            weapon=data.get("weapon"),
        )


AUTO = Directive()


@dataclass(frozen=True)
class Victim:
    uuid: str | None  # None: a player out of sight, known only from the roster
    type: str
    position: tuple[float, float, float]
    name: str | None = None
    in_sight: bool = True  # False: an arena's wave mob the body does not see

    @property
    def seen(self) -> bool:
        return self.uuid is not None and self.in_sight

    @property
    def label(self) -> str:
        return self.name or self.type.removeprefix("minecraft:")


def hurtable(entry: dict) -> bool:
    return entry.get("mode") not in UNHURTABLE_MODES and not entry.get("invulnerable")


def _entry(roster, name: str) -> dict | None:
    wanted = name.lower()
    return next(
        (e for e in roster or () if str(e.get("name", "")).lower() == wanted), None
    )


def _position(row) -> tuple | None:
    at = row.get("position") if isinstance(row, dict) else None
    if isinstance(at, (list, tuple)) and len(at) == 3:
        return tuple(float(v) for v in at)
    return None


def _nearest(entities, here, wanted) -> Victim | None:
    best, best_distance = None, math.inf
    for row in entities or ():
        at = _position(row)
        if at is None or not wanted(row):
            continue
        distance = math.dist(at, here) if here is not None else 0.0
        if distance < best_distance:
            best = Victim(str(row.get("uuid")), row["type"], at, row.get("name"))
            best_distance = distance
    return best


def _player(name: str, state: dict, roster, bot: str):
    if name.lower() == bot.lower():
        return LOST  # the bot is never its own target
    me = _entry(roster, bot)
    entry = _entry(roster, name)
    if roster is not None and entry is None:
        return LOST  # logged out
    if entry is not None:
        if me is not None and me.get("dimension") != entry.get("dimension"):
            return LOST
        if not hurtable(entry):
            return INVULNERABLE
    wanted = name.lower()
    for row in state.get("visible_entities") or ():
        at = _position(row)
        if (
            row.get("type") == PLAYER
            and str(row.get("name", "")).lower() == wanted
            and at is not None
        ):
            return Victim(str(row.get("uuid")), PLAYER, at, row.get("name"))
    at = _position(entry)
    if at is None:
        return LOST
    return Victim(None, PLAYER, at, entry.get("name"))


def find(target: dict, state: dict, roster, bot: str, chosen: str | None = None):
    """The ``Victim`` to attack now, or LOST / INVULNERABLE. ``target`` is the
    validated one of ``{"player": name}``, ``{"mob": type}``, ``{"nearest_hostile":
    True}``. ``roster`` is the ``/players`` list, None when it could not be read.
    ``chosen``: the uuid picked for a mob or hostile target on an earlier look (the
    same one is followed, not whichever is nearest now)."""
    if "player" in target:
        return _player(target["player"], state, roster, bot)
    here = _position({"position": (state.get("body") or {}).get("position")})
    entities = state.get("visible_entities") or ()
    if chosen is not None:
        found = _nearest(entities, here, lambda row: str(row.get("uuid")) == chosen)
    elif "mob" in target:
        found = _nearest(entities, here, lambda row: row.get("type") == target["mob"])
    else:
        found = _nearest(
            entities,
            here,
            lambda row: row.get("type") in HOSTILE
            and not combat.never_engaged(row["type"]),
        )
    return found if found is not None else LOST


# --- an arena hunt (docs/ARENA_RUNTIME.md: arena_status) --------------------------

WAITING = "waiting"  # no foe is alive yet (between waves)
NO_MATCH = "no_match"  # the arena runs no match
MATCH_OVER = frozenset({"won", "lost", "stopped"})
MODES = frozenset({"waves", "teams", "race"})  # co-op, team against team, kill race


def foes(match: dict, bot: str | None) -> list[dict]:
    """A match's foes, as status rows: every placed neutral wave mob, then, in
    the teams mode (the only one where teams fight teams), each live participant
    and each live allied team mob of another team than the bot's. Allied mobs on
    the bot's own team are strictly excluded. A bot on no team has no enemies
    among players or team mobs."""
    rows = [m for m in match.get("wave_mobs") or () if _position(m) is not None]
    if match.get("mode") != "teams" or not bot:
        return rows
    people = match.get("participants") or ()
    me = next(
        (p for p in people if str(p.get("name", "")).lower() == bot.lower()), None
    )
    side = (me or {}).get("team")
    if not side:
        return rows
    for p in people:
        if p.get("alive") and p.get("team") and p["team"] != side:
            if _position(p) is not None:
                rows.append(
                    {
                        "uuid": p.get("uuid"),
                        "type": PLAYER,
                        "position": p["position"],
                        "name": p.get("name"),
                    }
                )
    for m in match.get("team_mobs") or ():
        if not isinstance(m, dict):
            continue
        team = m.get("team")
        if not team or team == side:
            continue
        if m.get("alive", True) and _position(m) is not None and m.get("type"):
            row = {
                "uuid": m.get("uuid"),
                "type": m["type"],
                "position": m["position"],
            }
            if m.get("name"):
                row["name"] = m["name"]
            rows.append(row)
    return rows


def hunt(
    status: dict,
    state: dict,
    chosen: str | None = None,
    bot: str | None = None,
    held: int | None = None,
    stuck: frozenset[str] | set[str] = frozenset(),
    *,
    directive=None,
    team_claims=None,
):
    """The foe to fight now (a ``Victim``), WAITING, NO_MATCH, or how the match ended
    (won, lost, stopped). Every live wave mob counts, wherever it is in the arena
    (a waves match is won only when all are dead), and in the teams mode every
    live enemy of ``bot``'s team. The foe already chosen is kept while it lives;
    else the nearest. Where the body sees it, its own sighting is used (fresher
    than the status); ``seen`` is then only how the job reports it, since the
    fight op tracks a foe in reach by uuid either way. ``held``: ticks since
    ``chosen`` was picked (None: no record); ``stuck``: the foes the bot found no
    way to, for now (``companion_pursuit``): see ``_threat``.
    ``directive``: optional active ``Directive`` (focus, protect, split, hold,
    flank, regroup, kite, auto). ``team_claims``: optional ``{teammate: target_uuid}``
    for other bots on the same team."""
    match = status.get("match")
    if not isinstance(match, dict) or match.get("mode") not in MODES:
        return NO_MATCH
    if match.get("state") in MATCH_OVER:
        return match["state"]
    if match.get("state") != "running":
        return NO_MATCH
    mobs = foes(match, bot)
    if not mobs:
        return WAITING
    here = _position({"position": (state.get("body") or {}).get("position")})
    pick = _threat(
        mobs,
        here,
        chosen,
        held,
        frozenset(stuck),
        match=match,
        directive=directive,
        team_claims=team_claims,
    )
    sighted = _nearest(
        state.get("visible_entities") or (),
        here,
        lambda row: str(row.get("uuid")) == pick.uuid,
    )
    return sighted or replace(pick, in_sight=False)


# Casters first: what they do goes on all the while they live (an evoker's vexes and
# fangs, a witch's harming and poison and the heals she throws her side). A hunt
# weighs a mob's distance by this, so a witch at 12 comes before a pillager at 8 and a
# vindicator already at 2 before an evoker at 15. Vault raid 20261124T044539Z: three
# deaths in wave 4 sniping the nearest pillager, the witches' splashes and poison 100
# of the damage taken.
THREAT = {"minecraft:evoker": 3.0, "minecraft:witch": 2.5}


# An enemy player, once chosen, is left only for a clear reason (live series
# 20261124T164259Z: the bot held the farther of two players, one it never reached,
# for a whole match while the other did the damage; a pick that flips with every
# nearer-by-a-step is as bad). The reasons, each with a margin so that the new
# target is not itself left at once:
#  - it is gone (dead, out of the match): the next nearest, at once;
#  - the bot found no way to it (``stuck``: it keeps out of melee and nothing held
#    reaches it): another, at once, unless that one is stuck too;
#  - another is pressing in (within PRESS_GAP) while it is farther than KEEP_FAR:
#    the fight op's rule for a hostile mob (FightLogic.pick), at once;
#  - another is much nearer (under SWITCH_RATIO of its distance), once the pick has
#    been held HOLD_TICKS.
HOLD_TICKS = 40  # two seconds: a fresh pick is not weighed against the others
PRESS_GAP = 4.5  # an enemy this near is in the body's face
KEEP_FAR = 6.0  # the chosen one is farther than this: the one pressing in comes first
MELEE_PRESS = 3.0  # a hand-to-hand mob this near is hitting the bot (FightLogic.PRESS)
SWITCH_RATIO = 0.5  # as near as half the chosen one's distance is "much nearer"
# A target an order calls weighs like a caster: its distance is divided by this.
FOCUS_WEIGHT = 2.5
SPLIT_CLAIM_PENALTY = 1.8  # per teammate already targeting a foe in split mode
HOLD_ENGAGE_RADIUS = 16.0  # hold mode prefers enemies within this distance of anchor


def ally_position(
    match: dict | None, ally_name: str | None
) -> tuple[float, float, float] | None:
    """Live position of a named teammate in ``match['participants']``, or None."""
    if not isinstance(match, dict) or not ally_name:
        return None
    wanted = ally_name.lower()
    for p in match.get("participants") or ():
        if (
            isinstance(p, dict)
            and p.get("alive")
            and str(p.get("name", "")).lower() == wanted
        ):
            return _position(p)
    return None


def teammate_positions(
    match: dict | None, bot: str | None
) -> list[tuple[float, float, float]]:
    """Live positions of teammates on the same side as ``bot``."""
    if not isinstance(match, dict) or not bot:
        return []
    people = match.get("participants") or ()
    lower = bot.lower()
    me = next(
        (
            p
            for p in people
            if isinstance(p, dict) and str(p.get("name", "")).lower() == lower
        ),
        None,
    )
    mode = match.get("mode")
    side = (me or {}).get("team")
    out: list[tuple[float, float, float]] = []
    for p in people:
        if not isinstance(p, dict) or not p.get("alive"):
            continue
        if str(p.get("name", "")).lower() == lower:
            continue
        if mode == "teams" and (not side or p.get("team") != side):
            continue
        if (at := _position(p)) is not None:
            out.append(at)
    return out


def flank_goal(
    target_pos: tuple[float, float, float],
    here: tuple[float, float, float],
    ally_positions: list[tuple[float, float, float]],
    offset: float = 5.0,
) -> tuple[int, int, int] | None:
    """Compute a flank block cell opposite/perpendicular to teammates around target."""
    if not ally_positions:
        return None
    cx = sum(p[0] for p in ally_positions) / len(ally_positions)
    cz = sum(p[2] for p in ally_positions) / len(ally_positions)
    dx = target_pos[0] - cx
    dz = target_pos[2] - cz
    norm = math.hypot(dx, dz)
    if norm < 1e-3:
        # Teammates are right on the target: step perpendicular to our vector
        vx, vz = here[0] - target_pos[0], here[2] - target_pos[2]
        vnorm = math.hypot(vx, vz)
        if vnorm < 1e-3:
            return None
        ux, uz = -vz / vnorm, vx / vnorm
    else:
        ux, uz = dx / norm, dz / norm
    gx = math.floor(target_pos[0] + ux * offset)
    gy = math.floor(target_pos[1])
    gz = math.floor(target_pos[2] + uz * offset)
    return (gx, gy, gz)


def _threat(
    mobs,
    here,
    chosen: str | None,
    held: int | None = None,
    stuck: frozenset[str] = frozenset(),
    *,
    match: dict | None = None,
    directive=None,
    team_claims=None,
) -> Victim:
    """The foe to fight: the least distance / weight. A foe's weight is its THREAT,
    times FOCUS_WEIGHT where an order calls it (``directive``: focus, or flank with a
    target). Protect and hold measure from the ally or the anchor instead, split from
    the ``team_claims``. Whatever steers the pick, an enemy player in the bot's face
    comes first (``_guard``)."""
    mode = getattr(directive, "mode", "auto") if directive is not None else "auto"

    def gap(row):
        return math.dist(_position(row), here) if here is not None else 0.0

    def uuid(row):
        return str(row.get("uuid"))

    called = frozenset()
    if mode in ("focus", "flank"):
        called = _called(mobs, getattr(directive, "target", None)) - stuck

    def weight(row):
        boost = FOCUS_WEIGHT if uuid(row) in called else 1.0
        return THREAT.get(row.get("type"), 1.0) * boost

    open_mobs = [m for m in mobs if uuid(m) not in stuck] or mobs

    def nearest_to(point, pool):
        return min(
            pool,
            key=lambda row: math.dist(_position(row), point)
            / THREAT.get(row.get("type"), 1.0),
        )

    # Protect: whichever foe is closest/most dangerous to the named ally
    if mode == "protect" and getattr(directive, "ally", None):
        ally_pos = ally_position(match, directive.ally)
        if ally_pos is not None:
            return _victim(_guard(nearest_to(ally_pos, open_mobs), mobs, gap))

    # Hold: the foes closest to the hold anchor (within engage radius first)
    if mode == "hold":
        anchor = getattr(directive, "position", None) or ally_position(
            match, getattr(directive, "ally", None)
        )
        if anchor is not None:
            anchor_pt = tuple(float(v) for v in anchor)
            in_ring = [
                m
                for m in open_mobs
                if math.dist(_position(m), anchor_pt) <= HOLD_ENGAGE_RADIUS
            ]
            picked = nearest_to(anchor_pt, in_ring or open_mobs)
            return _victim(_guard(picked, mobs, gap))

    # Split: a foe costs more for each teammate already on it
    claims: dict[str, int] = {}
    if mode == "split" and team_claims:
        for uid in team_claims.values():
            if uid:
                claims[str(uid)] = claims.get(str(uid), 0) + 1

    def cost(row):
        spread = SPLIT_CLAIM_PENALTY ** claims.get(uuid(row), 0)
        return gap(row) / weight(row) * spread

    best = min(open_mobs if claims else mobs, key=cost)
    kept = next((m for m in mobs if uuid(m) == chosen), None)
    # the chosen foe is left at once for one that weighs more (a caster, a call);
    # for any other only by the commit rule
    if kept is not None and not claims.get(uuid(kept)) and weight(best) <= weight(kept):
        best = _commit(kept, mobs, gap, cost, held, stuck)
    return _victim(_guard(best, mobs, gap))


def _victim(row) -> Victim:
    return Victim(str(row.get("uuid")), row["type"], _position(row), row.get("name"))


def _called(mobs, target_spec: str | None) -> frozenset[str]:
    """The uuids of the live foes an order's ``target`` names: a uuid, a player's
    name, or a mob type (then every mob of it)."""
    spec = (target_spec or "").strip()
    if not spec:
        return frozenset()
    lower = spec.lower()
    mob_id = lower if ":" in lower else f"minecraft:{lower}"
    return frozenset(
        str(m.get("uuid"))
        for m in mobs
        if str(m.get("uuid") or "") == spec
        or str(m.get("name") or "").lower() == lower
        or str(m.get("type") or "").lower() == mob_id
    )


def _guard(pick, mobs, gap):
    """``pick``, or the foe in the bot's face that comes before it. No order, no
    call and no caster turns the bot's back on what is hitting it:
     - an enemy player within PRESS_GAP while ``pick`` is further than KEEP_FAR
       (series 20261128T223508Z);
     - a mob that fights hand to hand within MELEE_PRESS while ``pick`` is not that
       near. The fight op answers a mob pressing in tick by tick, but only while
       its target is further than KEEP_FAR (FightLogic.pick): an evoker shot from 5
       blocks was kept, chosen until dead, with a vindicator on the bot (raid series
       20261128T214146Z, six deaths of nine)."""
    if gap(pick) <= MELEE_PRESS:
        return pick
    brutes = [
        m
        for m in mobs
        if m is not pick
        and m.get("type") != PLAYER
        and m.get("type") not in combat.RANGED
        and gap(m) <= MELEE_PRESS
    ]
    if brutes:
        return min(brutes, key=gap)
    if gap(pick) <= KEEP_FAR:
        return pick
    pressing = [
        m
        for m in mobs
        if m is not pick and m.get("type") == PLAYER and gap(m) <= PRESS_GAP
    ]
    return min(pressing, key=gap) if pressing else pick


def _commit(kept, mobs, gap, cost, held: int | None, stuck: frozenset[str]):
    """``kept`` or the foe that takes the fight from it (see HOLD_TICKS)."""
    if kept.get("type") != PLAYER:
        return kept
    others = [m for m in mobs if m is not kept and m.get("type") == PLAYER]
    if not others:
        return kept
    open_ = [m for m in others if str(m.get("uuid")) not in stuck]
    if str(kept.get("uuid")) in stuck and open_:
        return min(open_, key=cost)
    nearest = min(others, key=gap)
    if gap(nearest) <= PRESS_GAP and gap(kept) > KEEP_FAR:
        return nearest
    if held is not None and held < HOLD_TICKS:
        return kept
    if open_:
        better = min(open_, key=cost)
        if cost(better) < SWITCH_RATIO * cost(kept):
            return better
    return kept


def arena_here(listing: dict, position) -> str | None:
    """The name of the arena whose bounds hold ``position`` (``arena_list``)."""
    cell = [math.floor(v) for v in position]
    for arena in listing.get("arenas") or ():
        box = arena.get("bounds") or {}
        lo, hi = box.get("min"), box.get("max")
        if lo and hi and all(a <= c <= b for a, c, b in zip(lo, cell, hi, strict=True)):
            return arena.get("name")
    return None


@dataclass
class Tally:
    """What an attack job did, across the fights (and defences) it was split into."""

    job: str | None = None
    kills: int = 0
    hits: int = 0
    crits: int = 0
    damage: float = 0.0
    fights: int = 0

    def add(self, data: dict) -> None:
        self.fights += 1
        self.kills += int(data.get("kills") or 0)
        self.hits += int(data.get("hits") or 0)
        self.crits += int(data.get("crits") or 0)
        self.damage = round(self.damage + float(data.get("damage") or 0.0), 1)

    @staticmethod
    def for_job(previous, job: str | None) -> "Tally":
        """The tally of ``job``: the one already running, or a fresh one."""
        if previous is not None and previous.job == job:
            return previous
        return Tally(job=job)

    def result(self, outcome: str, target: str) -> dict:
        return {
            "outcome": outcome,
            "target": target,
            "kills": self.kills,
            "hits": self.hits,
            "damage": self.damage,
            "crits": self.crits,
            "fights": self.fights,
        }
