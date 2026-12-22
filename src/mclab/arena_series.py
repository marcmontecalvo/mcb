"""Arena matches, measured (scripts/arena-hunt.py, a lobby match): one series of the
same match, played by the mod.

The mod's series driver (``core.arena.series``, the ``arena_series`` op) waits for the
players, dresses everyone, starts each match, sends the bots ``attack {arena}``,
follows them through their respawns and measures it all once a second. This module
asks for the series, says what the mod notes, and keeps its results in
``<out_dir>/<UTC stamp>.json``: what was played, ``runs`` (a row per match) and the
``summary``. Docs: docs/ARENA_RUNTIME.md "Series".

What stays here is what the mod cannot know: which names are the companion host's bots,
putting the missing ones in, and a kit written as combat-trial weapons.
"""

from __future__ import annotations

import copy
import json
import time
from collections.abc import Callable, Iterable
from datetime import UTC, datetime
from pathlib import Path

from mclab.arena.client import ArenaClient, ArenaError, match_request
from mclab.companion_names import BotNames

POLL_S = 1.0  # one look at the series per second
MATCH_S = 86_400.0  # the longest a match may take (the mod's limit): nobody times it
READY_S = 900.0  # humans respawn and type /mcb ready before each match
BOT = "MCBot"
COOP_TEAM = "coop"  # the one team of a match without sides (waves), on the fleet
ROLE_NAMES = ("vanguard", "striker", "medic")  # the bundled presets' roles (the mod's)
DEFAULT_ROLE_PRESET = "raid"
CAPTAIN_MODES = {"on": "talker", "off": "off"}  # --captain -> a bot's chat mode


class BotsUnavailable(RuntimeError):
    """A bot the match needs is not on the server and could not be put there."""


class SeriesNotPlayed(RuntimeError):
    """The series ended before its first match; the text says why."""


# -- the roster


def resolve_bots(
    api,
    people: Iterable[str],
    extra: Iterable[str] = (),
    *,
    names: BotNames | None = None,
) -> dict[str, str]:
    """Which of ``people`` are bots, name -> fleet id (in the roster's spelling): the
    ones running on the host, then the names in the book (``names``: a renamed bot,
    or ``MCBot`` / ``MCBot<N>``; put in by ``ensure_bots``). ``extra`` names bots the
    operator says are there (a profile with another name); one that is not running
    is an error, not a human."""
    running = {r["name"].lower(): r["id"] for r in api.bots() if r.get("name")}
    names = names or BotNames()
    wanted = {n.lower() for n in extra}
    found: dict[str, str] = {}
    for person in people:
        key = person.lower()
        bot_id = running.get(key) or names.id_for(person)
        if bot_id is None and key in wanted:
            here = ", ".join(sorted(running.values())) or "none"
            raise BotsUnavailable(f"no bot named {person}; running: {here}")
        if bot_id is not None:
            found[person] = bot_id
    return found


def ensure_bots(api, bots: dict[str, str]) -> list[str]:
    """Put in every bot of the match that is not on the host yet; the ids it added."""
    have = {r["id"] for r in api.bots()}
    added = []
    for bot_id in dict.fromkeys(bots.values()):
        if bot_id in have:
            continue
        reply = api.add_bot(bot_id)
        if not reply.get("ok"):
            raise BotsUnavailable(f"could not put in {bot_id}: {reply.get('error')}")
        added.append(bot_id)
    return added


def roster(participants, teams) -> list[str]:
    """Everyone in the match: the teams' members in order, else the participants."""
    if teams:
        return [n for names in teams.values() for n in names]
    return list(participants or ())


def parse_role_specs(specs) -> dict[str, str]:
    """``["MCBot=vanguard", ...]`` as ``{name: role}``; a name given twice (in any
    case) or no ``=`` is refused. The mod checks the role against the preset."""
    out: dict[str, str] = {}
    seen: set[str] = set()
    for spec in specs or ():
        name, eq, role = str(spec).partition("=")
        name, role = name.strip(), role.strip().lower()
        if not eq or not name or not role:
            raise ValueError(f"a role is NAME=ROLE, not {spec!r}")
        if name.lower() in seen:
            raise ValueError(f"{name} is given a role twice")
        seen.add(name.lower())
        out[name] = role
    return out


def parse_kit_specs(specs, *, what: str) -> dict[str, str]:
    """``["red=tank", ...]`` as ``{team: kit id}`` (``what`` is "team" or "player");
    a name given twice (in any case) or no ``=`` is refused. The mod checks the kit
    against its library."""
    out: dict[str, str] = {}
    seen: set[str] = set()
    for spec in specs or ():
        name, eq, kit = str(spec).partition("=")
        name, kit = name.strip(), kit.strip().lower()
        if not eq or not name or not kit or "," in kit:
            raise ValueError(f"a {what} kit is {what.upper()}=KIT, not {spec!r}")
        if name.lower() in seen:
            raise ValueError(f"{name} is given a kit twice")
        seen.add(name.lower())
        out[name] = kit
    return out


DEFAULT_LIBRARY_KIT = "fighter"  # what the mod hands out when no kit is asked


def kits_request(team_specs, player_specs, teams, participants=None) -> dict | None:
    """The match's ``kits`` for ``--team-kit`` / ``--player-kit`` specs: one library
    kit per team (``per_team``) or per player (``class_picker``), the rest dressed in
    the mod's default fighter; None when neither is given. ``teams``: team -> names;
    ``participants``: who plays a match without teams."""
    by_team = parse_kit_specs(team_specs, what="team")
    by_player = parse_kit_specs(player_specs, what="player")
    if by_team and by_player:
        raise ValueError("dress teams or players, not both")
    if by_team:
        if not teams:
            raise ValueError("a team kit needs a match played on teams")
        known = {t.lower(): t for t in teams}
        asked = {}
        for team, kit in by_team.items():
            if team.lower() not in known:
                raise ValueError(f"{team} is not a team of this match")
            asked[known[team.lower()]] = kit
        return {
            "mode": "per_team",
            "team_kits": {t: asked.get(t, DEFAULT_LIBRARY_KIT) for t in teams},
        }
    if by_player:
        people = roster(participants, teams)
        known = {p.lower(): p for p in people}
        asked = {}
        for name, kit in by_player.items():
            if name.lower() not in known:
                raise ValueError(f"{name} is not in the match")
            asked[known[name.lower()]] = kit
        return {
            "mode": "class_picker",
            "player_choices": {p: asked.get(p, DEFAULT_LIBRARY_KIT) for p in people},
        }
    return None


def parse_wave(text: str, delay: int) -> dict:
    """``pillager*2+vindicator`` as one wave: mobs by full id, after `delay` ticks."""
    mobs: dict[str, int] = {}
    for part in (p.strip() for p in text.split("+")):
        kind, _, count = part.partition("*")
        if not kind or (count and not count.isdigit()) or count == "0":
            raise ValueError(f"a wave is type*count+type, got {text!r}")
        full = kind if ":" in kind else f"minecraft:{kind}"
        mobs[full] = mobs.get(full, 0) + (int(count) if count else 1)
    return {"mobs": mobs, "delay_ticks": delay}


# -- the series


def follow(
    arena: ArenaClient,
    series_id: str,
    *,
    echo: Callable[[str], None],
    sleep: Callable[[float], None] = time.sleep,
    seen: Callable[[dict], bool | None] = lambda _now: None,
) -> dict:
    """Look at a series once a second until it is over, or ``seen`` (called with every
    answer) returns True; the last answer. Its notes go to ``echo``. One look the
    server does not answer is taken again; the second in a row ends it. A field the
    mod has nothing for (``error``, a row's ``winner``) is not in the answer."""
    note = row = 0
    missed = False
    while True:
        try:
            now = arena.series("status", id=series_id, next_note=note, next_row=row)
        except ArenaError as error:
            if missed or not error.server_down:
                raise
            missed = True
            sleep(POLL_S)
            continue
        missed = False
        note, row = now["next_note"], now["next_row"]
        for line in now["notes"]:
            echo(line)
        if seen(now) or now["state"] != "running":
            return now
        sleep(POLL_S)


def run_series(
    api,
    arena: ArenaClient,
    name: str,
    waves: list[dict],
    *,
    repeat: int,
    timeout: float,
    out_dir: Path | str,
    participants: list[str] | None = None,
    mode: str = "waves",
    teams: dict[str, list[str]] | None = None,
    exit=None,  # noqa: A002 - the start op's field
    ops: dict[str, bool] | None = None,
    bots: dict[str, str] | None = None,
    echo: Callable[[str], None] = print,
    sleep: Callable[[float], None] = time.sleep,
    label: str | None = None,
    kit: list[dict] | None = None,
    wait_first: bool = False,
    ready_timeout: float = READY_S,
    respawn_mode: str = "elimination",
    respawn_count: int | None = None,
    respawn_delay_ticks: int | None = None,
    team_mobs: dict[str, list[dict]] | None = None,
    team_mob_kits: dict[str, dict] | None = None,
    kits: dict | None = None,
    role_preset: str | None = None,
    solo: Iterable[str] = (),
    roles: dict[str, str] | None = None,
    captain: str | None = None,
) -> Path:
    """``repeat`` matches of the same roster and waves; the results file, written as
    each match ends. Raises ``SeriesNotPlayed`` when none was played, and
    ``ArenaError`` when the mod refuses the series or stops answering.

    ``bots``: name -> fleet id of the bots a roster may hold; the rest are humans, whom
    the mod waits for before each later match (``wait_first``: before the first too)
    up to ``ready_timeout`` seconds. ``ops``: each human's operator status, set once.
    ``kit``: what everyone the match does not dress is given afresh; None keeps what
    each carries. ``kits`` / ``roles`` with ``role_preset``: the match's own dressing.
    ``solo``: the teams whose bots play as individuals. ``captain``: "on" puts every
    bot in the talker chat mode, which the team's LLM captain steers, "off" in the off
    mode, which it leaves alone; None leaves the modes as they are. ``timeout``:
    seconds per match."""
    people = roster(participants, teams)
    named = {n.lower(): bot_id for n, bot_id in (bots or {}).items()}
    playing = {p: named[p.lower()] for p in people if p.lower() in named}
    solo = list(solo)
    match = match_request(
        name,
        mode,
        waves=waves,
        participants=None if teams else (people or None),
        teams=teams,
        exit=exit,
        respawn_mode=respawn_mode,
        respawn_count=respawn_count,
        respawn_delay_ticks=respawn_delay_ticks,
        team_mobs=team_mobs,
        team_mob_kits=team_mob_kits,
        kits=kits,
        roles={"preset": role_preset or DEFAULT_ROLE_PRESET, "players": dict(roles)}
        if roles
        else None,
    )
    stamp = _stamp()
    path = Path(out_dir) / f"{stamp}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    told = {
        "respawn_delay_ticks": respawn_delay_ticks,
        "team_mobs": team_mobs,
        "team_mob_kits": team_mob_kits,
        "kits": copy.deepcopy(kits),
        "roles": dict(roles) if roles else None,
        "role_preset": role_preset if roles else None,
    }
    record = {
        "arena": name,
        "label": label,
        "mode": mode,
        "respawn_mode": match.get("respawn_mode", "elimination"),
        "respawn_count": match.get("respawn_count", 0),
        "waves": waves,
        "participants": people,
        "teams": teams,
        "solo": solo,
        "captain": captain,
        "exit": None if exit is None else list(exit),
        "ops": ops or {},
        "kit": None if kit is None else [g["item"] for g in kit],
        "repeat": repeat,
        "bots": playing,
        **{key: value for key, value in told.items() if value is not None},
        "runs": [],
        "summary": {},
    }
    request = {
        "match": match,
        "kit": kit,
        "solo": solo,
        "bots": list(playing),
        "ops": ops or {},
        "matches": repeat,
        "wait_first": wait_first,
        "ready_timeout_s": ready_timeout,
        "timeout_s": timeout,
    }
    steered = captain is None

    def keep(now: dict) -> None:
        nonlocal steered
        if now["playing"] and not steered:
            # only once the bots are this series' own: a series refused for bots
            # another one holds turned that one's captain on (series 20261129T044755Z)
            steered = True
            _set_captain(api, playing, captain, echo)
        if now["rows"]:
            record["runs"] += now["rows"]
            record["summary"] = now["summary"]
            path.write_text(json.dumps(record, indent=1), encoding="utf-8")

    arena.series(
        "start", id=stamp, **{k: v for k, v in request.items() if v is not None}
    )
    try:
        last = follow(arena, stamp, echo=echo, sleep=sleep, seen=keep)
    except BaseException:
        _abandon(arena, stamp)
        raise
    if not record["runs"]:
        raise SeriesNotPlayed(last.get("error") or last["state"])
    if error := last.get("error"):
        record["error"] = error
        path.write_text(json.dumps(record, indent=1), encoding="utf-8")
    return path


def start_match(
    arena: ArenaClient,
    match: dict,
    *,
    ready_timeout: float = 0.0,
    echo: Callable[[str], None],
    sleep: Callable[[float], None] = time.sleep,
) -> None:
    """One match (``match_request``) on its own, left to the mod once it is on; first
    waits up to ``ready_timeout`` seconds for its players (0: starts at once).
    ``ArenaError`` with the mod's reason when it does not start."""
    series_id = f"cli-{_stamp()}"
    arena.series(
        "start",
        id=series_id,
        match=match,
        wait_first=ready_timeout > 0,
        ready_timeout_s=ready_timeout if ready_timeout > 0 else READY_S,
        timeout_s=MATCH_S,
    )
    try:
        now = follow(
            arena, series_id, echo=echo, sleep=sleep, seen=lambda now: now["playing"]
        )
    except BaseException:
        _abandon(arena, series_id)
        raise
    # a match the arena refuses is a row that says so, a wait that gives up an error
    rows = [r for r in now["rows"] if r["outcome"] == "not_started"]
    if why := now.get("error") or (rows[-1].get("error") if rows else None):
        reason, _, detail = why.partition(": ")
        raise ArenaError(reason, detail)


def _stamp() -> str:
    return datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")


def _abandon(arena: ArenaClient, series_id: str) -> None:
    """Nobody reads the series any more (Ctrl+C, a lost server): end it if it runs."""
    try:
        arena.series("stop", id=series_id, why="its reader stopped")
    except ArenaError:
        pass  # not answering, or over: the reader's own error says it


def _set_captain(api, bots: dict[str, str], captain: str, echo) -> None:
    """Every bot's chat mode for ``captain`` (CAPTAIN_MODES); a refusal is said and
    the series goes on."""
    for name, bot_id in bots.items():
        try:
            api.set_chat_mode(bot_id, CAPTAIN_MODES[captain])
        except Exception as error:  # noqa: BLE001 - the series runs without it
            echo(f"captain {captain} for {name} failed: {error}")
