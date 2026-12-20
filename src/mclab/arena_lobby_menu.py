"""What the arena lobby's players see: the game menu, the signs and the floating board.

Pure builders over a lobby snapshot (``menu_for``, ``sign_lines``,
``display_lines``) and ``LobbyPublisher``, which sends only what changed to the
mod as ``arena_lobby_view``.
Every word here is plain English for kids on stock clients: no revision numbers, no ids,
no jargon.  The wire shapes, limits and station layout are in ``docs/LOBBY_MENU.md``.
"""

from __future__ import annotations

import json
import logging
import math
import threading
from collections.abc import Callable, Iterable, Mapping, Sequence
from typing import Any

log = logging.getLogger(__name__)

# The colours a team can wear; the mod draws a match's own the same way
# (core.arena.standings.Palette), so the lobby and the match read alike.
COLORS = frozenset({
    "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
    "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
    "yellow", "white",
})  # fmt: skip
TEAM_PALETTE = (
    "red",
    "blue",
    "green",
    "yellow",
    "light_purple",
    "aqua",
    "gold",
    "white",
)

MODE_LABELS = {"teams": "Team Battle", "waves": "Co-op Waves", "race": "Kill Race"}
KIT_MODE_LABELS = {
    "uniform": "Same kit for everyone",
    "per_team": "Kit per team",
    "class_picker": "Choose your own",
    "everyone_random": "Everyone random",
    "random_shared": "One random kit for all",
}
MODE_TIPS = {
    "teams": "Teams fight until one team is left standing",
    "waves": "Everybody works together against waves of mobs",
    "race": "Teams race to defeat the most mobs",
}
# how kits are handed out, as the settings say it (uniform names its kit instead)
KIT_CHOICES = {
    "class_picker": (
        "Everyone picks their own",
        "Each player picks a kit on the Pick My Kit screen",
    ),
    "everyone_random": (
        "Random kit for each player",
        "Everybody gets a different surprise kit",
    ),
    "random_shared": (
        "Same random kit for everyone",
        "One surprise kit, the same for everybody",
    ),
    "per_team": ("Each team gets its own kit", "Pick a kit for each team"),
}
RANDOM = "random"
CURRENT = "current"  # "the lobby's own kit", for one that is not in the library
AUTO = "auto"  # the bot form's id for "any team with room"
TEAM_KIT_KEY = "team_kit_"  # settings keys team_kit_<team> (arena_lobby.TEAM_KIT_KEY)
SETTING_FLAGS = ("reroll", "waves", "uneven")
SIDED_MODES = ("teams", "race")
HOME_BUTTON_WIDTH, SETTINGS_BUTTON_WIDTH = 100, 250
RESPAWN_SLIDER_MAX, MAX_RESPAWNS = 10, 99
MOBS = (
    ("zombie", "Zombie"),
    ("husk", "Husk"),
    ("skeleton", "Skeleton"),
    ("stray", "Stray"),
    ("spider", "Spider"),
    ("creeper", "Creeper"),
    ("iron_golem", "Iron Golem"),
    ("wither_skeleton", "Wither Skeleton"),
    ("blaze", "Blaze"),
    ("pillager", "Pillager"),
    ("vindicator", "Vindicator"),
    ("witch", "Witch"),
)
STATION_TEAMS = ("red", "blue", "green", "yellow")
# the contract's limits (docs/LOBBY_MENU.md)
MAX_BODY, MAX_INPUTS, MAX_BUTTONS = 12, 8, 24
MAX_TITLE, MAX_LINE, MAX_LABEL, MAX_TIP = 64, 200, 40, 200
MAX_NAME = 16
SIGN_CHARS, SIGN_LINES = 15, 4
DISPLAY_CHARS, DISPLAY_LINES = 64, 8
MAX_BOTS, MAX_PICKS = 20, 22
NOTICE_CHARS, TITLE_CHARS, SUBTITLE_CHARS = 200, 40, 80


def cut(text: Any, limit: int) -> str:
    """``text`` shortened to ``limit`` characters (no ellipsis: kids read this)."""
    return str(text)[:limit].rstrip()


# --- words ----------------------------------------------------------------------


def mode_label(mode: str) -> str:
    return MODE_LABELS.get(mode, str(mode).replace("_", " ").title())


def map_label(name: str) -> str:
    return str(name).replace("_", " ").replace("-", " ").title()


def team_label(team: str) -> str:
    return f"{str(team).replace('_', ' ').title()} Team"


def lives_id(mode: str, count: int) -> str:
    return "elimination" if mode == "elimination" else f"{mode}:{count}"


def parse_lives(text: Any) -> tuple[str, int] | None:
    """("player", 3) for "player:3", ("elimination", 0); None for anything else."""
    value = str(text or "").strip().lower()
    if value == "elimination":
        return "elimination", 0
    mode, _, count = value.partition(":")
    if mode in ("player", "team") and count.isdigit():
        n = int(count)
        if 1 <= n <= MAX_RESPAWNS:
            return mode, n
    return None


def _plural(n: int, word: str) -> str:
    return f"{n} {word}{'' if n == 1 else 's'}"


def respawn_value(mode: str, count: int) -> str:
    """The respawn setting, short: "None", "3 each", "5 per team, shared"."""
    if mode == "player":
        return f"{count} each"
    if mode == "team":
        return f"{count} per team, shared"
    return "None"


def respawn_label(mode: str, count: int) -> str:
    """The respawn setting in a sentence: "No respawns", "3 respawns each"."""
    if mode == "player":
        return f"{_plural(count, 'respawn')} each"
    if mode == "team":
        return f"{_plural(count, 'respawn')} per team, shared"
    return "No respawns"


def rules_text(snap: Mapping[str, Any]) -> str:
    """ "No respawns · no mobs": the rules that matter to the current mode."""
    parts = []
    if snap["mode"] == "teams":
        parts.append(respawn_label(snap["respawn_mode"], snap["respawn_count"]))
    parts.append("mob waves" if snap["hazards_enabled"] else "no mobs")
    return " · ".join(parts)


def item_label(item: str) -> str:
    return item.rsplit(":", 1)[-1].replace("_", " ").title()


def _mob_text(group) -> str:
    return f"{group['count']} {str(group['mob']).removeprefix('minecraft:')}"


def kit_items_text(kit: Mapping[str, Any]) -> str:
    parts = []
    for entry in kit.get("items") or []:
        name = item_label(str(entry.get("item", "")))
        count = int(entry.get("count") or 1)
        parts.append(f"{name} x{count}" if count > 1 else name)
    return ", ".join(parts)


def _kit_names(kits: Iterable[Mapping[str, Any]]) -> dict[str, str]:
    return {str(k["id"]).lower(): str(k["name"]) for k in kits}


def kit_name(kit_id: str | None, names: Mapping[str, str]) -> str:
    """A kit id as a player reads it: a name, "a random kit" or "the usual kit"."""
    key = str(kit_id or "").strip().lower()
    if key == RANDOM:
        return "a random kit"
    return names.get(key, "the standard loadout")


def kit_choice_label(kit_mode: str, kit: str | None, names: Mapping[str, str]) -> str:
    """How kits are handed out: "Everyone picks their own", "Everyone gets Tank"."""
    if kit_mode in KIT_CHOICES:
        return KIT_CHOICES[kit_mode][0]
    return f"Everyone gets {kit_name(kit, names)}"


def seconds_text(n: int) -> str:
    return f"{n} second{'' if n == 1 else 's'}"


def countdown_seconds(snap: Mapping[str, Any]) -> int | None:
    remaining = snap.get("countdown_remaining_s")
    if snap["phase"] != "countdown" or remaining is None:
        return None
    return max(0, math.ceil(remaining))


def duration_text(seconds: Any) -> str | None:
    if isinstance(seconds, bool) or not isinstance(seconds, (int, float)):
        return None
    total = max(0, int(round(seconds)))
    minutes, rest = divmod(total, 60)
    return f"{minutes}m {rest}s" if minutes else f"{rest}s"


def result_text(snap: Mapping[str, Any]) -> str | None:
    """How the last match ended, in a few words (None before the first one)."""
    recap = snap.get("last_recap")
    if recap is None:
        return None
    winner = recap.get("winner")
    if isinstance(winner, str) and winner:
        if winner.lower() in ("draw", "tie", "none"):
            return "It was a draw"
        return f"{team_label(winner)} won"
    outcome = str(recap.get("outcome") or "").lower()
    if outcome in ("won", "win", "victory"):
        return "You beat the waves!"
    if outcome in ("lost", "lose", "failed", "defeat"):
        return "The waves won this time"
    return "Match over"


# --- the snapshot, read -----------------------------------------------------------


def _ci(a: str | None, b: str | None) -> bool:
    return a is not None and b is not None and a.lower() == b.lower()


def seat_of(snap: Mapping[str, Any], player: str) -> tuple[str, str | None]:
    """("team", team) for a seated player, ("spectator", None) or ("none", None)."""
    for team, info in snap["teams"].items():
        if any(_ci(h, player) for h in info["humans"]):
            return "team", team
    if any(_ci(s, player) for s in snap["spectators"]):
        return "spectator", None
    return "none", None


def _humans(snap: Mapping[str, Any]) -> list[str]:
    return [h for info in snap["teams"].values() for h in info["humans"]]


def _ready_names(snap: Mapping[str, Any]) -> set[str]:
    rev = snap["revision"]
    return {n for n, r in snap["ready_revisions"].items() if r == rev}


def _others(snap: Mapping[str, Any], player: str) -> list[str]:
    people = _humans(snap) + list(snap["spectators"])
    seen: set[str] = set()
    out = []
    for name in people:
        if not _ci(name, player) and name.lower() not in seen:
            seen.add(name.lower())
            out.append(name)
    return out


def _map_teams(snap: Mapping[str, Any]) -> list[str]:
    info = snap["maps"].get(snap["map"]) or {}
    return list(info.get("teams") or snap["teams"])


def _team_index(snap: Mapping[str, Any], team: str) -> int:
    names = list(snap["teams"])
    return names.index(team) if team in names else 0


def color_for(team: str, index: int) -> str:
    """A team named for a colour wears it; any other takes the palette's colour
    for its place in the plan."""
    lower = team.lower()
    return lower if lower in COLORS else TEAM_PALETTE[index % len(TEAM_PALETTE)]


def team_color(snap: Mapping[str, Any], team: str) -> str:
    return color_for(team, _team_index(snap, team))


def _members(info: Mapping[str, Any]) -> list[str]:
    return list(info["humans"]) + [f"{b['name']} (bot)" for b in info["bots"]]


def _status_words(bot: Mapping[str, Any]) -> str:
    if bot["status"] == "connected":
        return "Ready"
    if bot["status"] == "failed":
        return "Could not connect"
    return "Connecting"


# --- builders -------------------------------------------------------------------


def _line(
    text: str, color: str | None = None, bold: bool = False, limit: int = MAX_LINE
):
    out: dict[str, Any] = {"text": cut(text, limit)}
    if color:
        out["color"] = color
    if bold:
        out["bold"] = True
    return out


def _act(action: str, **extra: Any) -> dict[str, Any]:
    out: dict[str, Any] = {"action": action}
    for key, value in extra.items():
        out[key] = cut(value, 64) if isinstance(value, str) else value
    return out


def _btn(
    label: str,
    *,
    go: str | None = None,
    action: dict | None = None,
    submit: dict | None = None,
    tip: str | None = None,
    color: str | None = None,
    width: int | None = None,
) -> dict[str, Any]:
    out: dict[str, Any] = {"label": cut(label, MAX_LABEL)}
    if tip:
        out["tooltip"] = cut(tip, MAX_TIP)
    if color:
        out["color"] = color
    if width:
        out["width"] = width
    if go is not None:
        out["go"] = go
    if action is not None:
        out["action"] = action
    if submit is not None:
        out["submit"] = submit
    return out


def _back(to: str = "home") -> dict[str, Any]:
    return {"label": "Back", "go": to}


def _dropdown(key, label, options, initial):
    opts = [{"id": cut(i, 48), "label": cut(lbl, 64)} for i, lbl in options]
    return {
        "key": key,
        "kind": "dropdown",
        "label": cut(label, 64),
        "options": opts[:32],
        "initial": initial,
    }


def _toggle(key, label, initial):
    return {
        "key": key,
        "kind": "toggle",
        "label": cut(label, 64),
        "initial": bool(initial),
    }


def _text_input(key, label, initial=""):
    return {
        "key": key,
        "kind": "text",
        "label": cut(label, 64),
        "initial": cut(initial, MAX_NAME),
        "max_length": MAX_NAME,
    }


def _screen(
    title: str,
    body: Sequence[dict] = (),
    *,
    inputs: Sequence[dict] = (),
    buttons: Sequence[dict] = (),
    exit: dict | None = None,
    columns: int | None = None,
) -> dict[str, Any]:
    out: dict[str, Any] = {"title": cut(title, MAX_TITLE) or "MCB Arena"}
    if body:
        out["body"] = [dict(x, text=cut(x["text"], MAX_LINE)) for x in body[:MAX_BODY]]
    if inputs:
        out["inputs"] = list(inputs)[:MAX_INPUTS]
    if buttons:
        out["buttons"] = list(buttons)[:MAX_BUTTONS]
    if columns:
        out["columns"] = columns
    if exit is not None:
        out["exit"] = exit
    return out


# --- screens ----------------------------------------------------------------------


def _status_lines(snap: Mapping[str, Any]) -> list[tuple[str, str]]:
    """What the game is waiting for, as (text, colour) lines for the current phase."""
    phase = snap["phase"]
    if phase == "countdown":
        n = countdown_seconds(snap) or 0
        return [(f"Starting in {seconds_text(n)}", "green")]
    if phase == "running":
        return [("A match is in progress", "gold")]
    if phase == "recap":
        return [(f"Last match: {result_text(snap) or 'Match over'}", "aqua")]
    if not _humans(snap):
        return [("Waiting for players to join", "yellow")]
    reasons = list(snap["blocking_reasons"])
    if not reasons:
        return [("Everyone is ready", "green")]
    return [(r, "yellow") for r in reasons[:2]]


def _home(snap, player, *, host: bool, kits: Mapping[str, str]) -> dict[str, Any]:
    """A short status block (the mod draws it as one block of text) over rows of three
    short buttons: everything fits without scrolling."""
    phase = snap["phase"]
    kind, team = seat_of(snap, player)
    rules = rules_text(snap)
    if host:
        rules += " · You are the host"
    elif snap["host"]:
        rules += f" · Host: {snap['host']}"
    body = [_line(rules[:1].upper() + rules[1:], "gray")]
    if kind == "team":
        text = f"You are on the {team_label(team)}"
        if phase in ("open", "countdown"):
            ready = player.lower() in _ready_names(snap)
            text += " · Ready" if ready else " · Not ready"
        body.append(_line(text, team_color(snap, team)))
    elif kind == "spectator":
        body.append(_line("You are watching", "aqua"))
    else:
        body.append(_line("You have not joined a team yet", "gray"))
    failed = snap.get("last_start_error")
    if failed and phase == "open":
        body.append(_line(f"The last match could not start: {failed}", "red"))
    body.extend(_line(text, color) for text, color in _status_lines(snap))

    b: list[dict[str, Any]] = []
    join = _btn("Join a Team", go="teams", tip="Pick the team you want to fight for")
    leave = _btn("Leave Game", action=_act("leave"), color="red")
    watch = _btn("Watch", action=_act("watch"), tip="Watch without playing")
    if phase == "open":
        if kind == "team":
            if player.lower() in _ready_names(snap):
                b.append(_btn("Not Ready", action=_act("ready_toggle"), color="gold"))
            else:
                b.append(
                    _btn(
                        "I'm Ready",
                        action=_act("ready_toggle"),
                        color="green",
                        tip="The game starts when everyone is ready",
                    )
                )
            b += [
                _btn("Switch Team", go="teams"),
                _btn("Pick My Kit", go="kits"),
                watch,
                leave,
            ]
        elif kind == "spectator":
            b += [join, leave]
        else:
            b += [join, watch]
    elif phase == "countdown":
        if kind == "team":
            b += [
                _btn(
                    "Not Ready",
                    action=_act("unready"),
                    color="gold",
                    tip="Stop the countdown",
                ),
                leave,
            ]
        elif kind == "spectator":
            b.append(leave)
        else:
            b.append(watch)
    elif phase == "running":
        if kind == "spectator":
            b.append(leave)
        elif kind == "none":
            b.append(
                _btn(
                    "Watch",
                    action=_act("watch"),
                    tip="A match is running. Watch it and join the next round.",
                )
            )
    else:  # recap
        if kind == "team":
            b += [
                _btn("Play Again", action=_act("play_again"), color="green"),
                _btn("Switch Team", go="teams"),
                _btn("Pick My Kit", go="kits"),
                watch,
                leave,
            ]
        elif kind == "spectator":
            b += [join, leave]
        else:
            b.append(join)
        b.append(_btn("See Results", go="recap"))
    b.append(_btn("Game Info", go="info"))

    if host:
        if phase in ("open", "recap"):
            b += [
                _btn("Game Settings", go="settings", tip="Mode, lives, kits and more"),
                _btn("Choose Map", go="maps"),
                _btn("Bots", go="bots", tip="Add computer players"),
            ]
            if _mobs_shown(snap):
                b.append(
                    _btn("Allied Mobs", go="mobs", tip="Mobs that fight on a team")
                )
        if phase == "countdown":
            b.append(
                _btn(
                    "Reopen Lobby",
                    action=_act("reopen"),
                    color="gold",
                    tip="Stop the countdown so settings can change",
                )
            )
        if _others(snap, player):
            b.append(_btn("Give Host", go="host", tip="Let someone else run the game"))
    for button in b:
        button["width"] = HOME_BUTTON_WIDTH
    title = f"{map_label(snap['map'])} · {mode_label(snap['mode'])}"
    return _screen(title, body, buttons=b, columns=3)


def _teams(snap, player) -> dict[str, Any]:
    kind, mine = seat_of(snap, player)
    if snap["phase"] in ("countdown", "running"):
        return _screen(
            "Choose a Team",
            [_line("Teams are locked while a match is starting or running.", "gray")],
            exit=_back(),
        )
    buttons = []
    for team in _map_teams(snap):
        info = snap["teams"].get(team) or {"humans": [], "bots": [], "player_count": 0}
        cap = (snap["maps"].get(snap["map"]) or {}).get("per_team", 0)
        count = info.get("player_count", 0)
        label = f"{team_label(team)} ({count}/{cap})"
        members = ", ".join(_members(info)) or "Nobody yet"
        if team == mine:
            buttons.append(
                _btn(
                    f"{label} - you are here",
                    go="home",
                    color=team_color(snap, team),
                    tip=f"You are on this team: {members}",
                )
            )
        elif cap and count >= cap:
            buttons.append(
                _btn(
                    label, go="teams", color="gray", tip=f"This team is full: {members}"
                )
            )
        else:
            buttons.append(
                _btn(
                    label,
                    action=_act("join", team=team, then="home"),
                    color=team_color(snap, team),
                    tip=members,
                )
            )
    return _screen(
        "Choose a Team",
        [_line("Pick the team you want to fight for.")],
        buttons=buttons,
        exit=_back(),
        columns=1,
    )


def _kits(snap, player, kits: Sequence[Mapping[str, Any]]) -> dict[str, Any]:
    names = _kit_names(kits)
    mode = snap["kit_mode"]
    kind, _ = seat_of(snap, player)
    body: list[dict[str, Any]] = []
    buttons: list[dict[str, Any]] = []
    if mode == "class_picker":
        if kind != "team":
            body.append(_line("Join a team first to pick your kit."))
        else:
            mine = next(
                (v for k, v in snap["player_kits"].items() if _ci(k, player)), None
            )
            body.append(_line("Pick the kit you want to fight with."))
            pick = kit_name(mine, names) if mine else "none yet"
            body.append(_line(f"Your pick: {pick[:1].upper()}{pick[1:]}", "gold"))
            by_id = {str(k["id"]).lower(): k for k in kits}
            pool = [str(x).lower() for x in snap["kit_pool"]] or list(by_id)
            for kid in pool[:MAX_PICKS]:
                kit = by_id.get(kid)
                if kit is None:
                    continue
                mark = "✔ " if mine and mine.lower() == kid else ""
                buttons.append(
                    _btn(
                        f"{mark}{kit['name']}",
                        action=_act("kit_pick", kit=kid, then="home"),
                        tip=kit_items_text(kit),
                    )
                )
            mark = "✔ " if mine and mine.lower() == RANDOM else ""
            buttons.append(
                _btn(
                    f"{mark}Random",
                    action=_act("kit_pick", kit=RANDOM, then="home"),
                    tip="Get a surprise kit when the match starts",
                )
            )
    else:
        body.append(
            _line(f"Kits: {kit_choice_label(mode, snap['kit'], names)}", "gold")
        )
        if mode == "uniform":
            body.append(
                _line(f"Everyone gets the same kit: {kit_name(snap['kit'], names)}.")
            )
        elif mode == "per_team":
            body.append(_line("Each team gets its own kit."))
            for team in _map_teams(snap):
                if team in snap["team_kits"]:
                    chosen = kit_name(snap["team_kits"][team], names)
                    body.append(
                        _line(f"{team_label(team)}: {chosen}", team_color(snap, team))
                    )
        elif mode == "everyone_random":
            body.append(
                _line("Everybody gets their own random kit when the match starts.")
            )
        elif mode == "random_shared":
            body.append(
                _line("One random kit is picked for everyone when the match starts.")
            )
        if snap["reroll_on_respawn"]:
            body.append(_line("You get a new random kit every time you respawn."))
        body.append(_line("The host can change how kits are chosen.", "gray"))
    return _screen("Kits", body, buttons=buttons, exit=_back(), columns=2)


def _info(snap, names: Mapping[str, str]) -> dict[str, Any]:
    mp = snap["maps"].get(snap["map"]) or {}
    teams = mp.get("teams") or []
    kits_note = kit_choice_label(snap["kit_mode"], snap["kit"], names)
    body = [
        _line(
            f"Map: {map_label(snap['map'])} ({len(teams)} team"
            f"{'' if len(teams) == 1 else 's'}, up to {mp.get('per_team', 0)} each)"
        ),
        _line(f"Mode: {mode_label(snap['mode'])}"),
        _line(
            "Respawns: "
            + (
                respawn_value(snap["respawn_mode"], snap["respawn_count"])
                if snap["mode"] == "teams"
                else "None"
            )
        ),
        _line("Mobs: Mob waves on" if snap["hazards_enabled"] else "Mobs: No mobs"),
        _line(f"Kits: {kits_note}"),
        _line(
            "Balance: Uneven teams are allowed"
            if snap["allow_uneven"]
            else "Balance: Teams must be even"
        ),
        _line(f"Host: {snap['host'] or 'nobody yet'}", "gold"),
    ]
    for team, info in snap["teams"].items():
        members = _members(info)
        if members:
            body.append(
                _line(
                    f"{team_label(team)}: {', '.join(members)}", team_color(snap, team)
                )
            )
    if snap["spectators"]:
        body.append(_line(f"Watching: {', '.join(snap['spectators'])}", "aqua"))
    return _screen("Game Info", body, exit=_back(), columns=1)


def _player_line(entry: Any, name: str | None = None) -> str | None:
    if not isinstance(entry, Mapping):
        return None
    who = name or entry.get("name")
    if not who:
        return None
    bits = []
    kills = entry.get("player_kills", entry.get("kills"))
    if isinstance(kills, int) and not isinstance(kills, bool):
        bits.append(f"{kills} kill{'' if kills == 1 else 's'}")
    deaths = entry.get("deaths")
    if isinstance(deaths, int) and not isinstance(deaths, bool):
        bits.append(f"{deaths} death{'' if deaths == 1 else 's'}")
    return f"{who}: {', '.join(bits)}" if bits else None


def _recap(snap, player) -> dict[str, Any]:
    recap = snap.get("last_recap")
    kind, _ = seat_of(snap, player)
    if recap is None:
        body = [_line("No match has finished yet.")]
    else:
        body = [_line(result_text(snap) or "Match over", "gold", True)]
        length = duration_text(recap.get("seconds"))
        if length:
            body.append(_line(f"Length: {length}", "gray"))
        players = recap.get("players")
        rows: list[str | None] = []
        if isinstance(players, Mapping):
            rows = [_player_line(v, str(k)) for k, v in players.items()]
        elif isinstance(players, list):
            rows = [_player_line(v) for v in players]
        body.extend(_line(r) for r in [r for r in rows if r][:6])
        summary = (recap.get("kit_assignment") or {}).get("recap_summary")
        if isinstance(summary, str) and summary:
            body.append(_line(f"Kits: {summary}", "gray"))
    b = []
    if kind == "team":
        b = [
            _btn("Play Again", action=_act("play_again", then="home"), color="green"),
            _btn("Switch Team", go="teams"),
            _btn("Watch", action=_act("watch", then="home")),
        ]
    else:
        b = [_btn("Join a Team", go="teams")]
    return _screen("Match Results", body, buttons=b, exit=_back(), columns=2)


# --- settings: a list of the settings, a picker for each, and the host's draft ----
#
# The host edits a draft (kept by the publisher, never by the lobby): each picker click
# is a ``settings_draft`` action holding just what it changes, and only Save applies
# the lot in one lobby revision, so players ready up again once, not once per click.


def _flag(value: Any) -> bool | None:
    if isinstance(value, bool):
        return value
    if isinstance(value, (int, float)):
        return value != 0
    if isinstance(value, str):
        text = value.strip().lower()
        if text in ("true", "1", "yes", "on"):
            return True
        if text in ("false", "0", "no", "off"):
            return False
    return None


def _whole(value: Any) -> int | None:
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, float) and value.is_integer():
        return int(value)
    if isinstance(value, str) and value.strip().isdigit():
        return int(value.strip())
    return None


def _word(value: Any) -> str | None:
    if isinstance(value, str) and value.strip():
        return value.strip().lower()[:64]
    return None


def draft_changes(payload: Mapping[str, Any]) -> dict[str, Any]:
    """The settings a ``settings_draft`` click changes, in ``apply_settings`` keys:
    the respawn screen's ``respawns`` count and ``shared`` switch become ``lives``.
    Everything else in the click (its action, screen, station) is dropped."""
    out: dict[str, Any] = {}
    for key in ("mode", "kit_mode", "kit"):
        word = _word(payload.get(key))
        if word is not None:
            out[key] = word
    for key in SETTING_FLAGS:
        flag = _flag(payload.get(key))
        if flag is not None:
            out[key] = flag
    count = _whole(payload.get("respawns"))
    if count is not None and 0 <= count <= MAX_RESPAWNS:
        shared = bool(_flag(payload.get("shared")))
        out["lives"] = (
            "elimination" if count == 0 else f"{'team' if shared else 'player'}:{count}"
        )
    for key, value in payload.items():
        team = str(key).removeprefix(TEAM_KIT_KEY)
        if str(key).startswith(TEAM_KIT_KEY) and team.isalpha():
            word = _word(value)
            if word is not None:
                out[key] = word
    return out


def _modes(snap) -> list[str]:
    return list(
        (snap["maps"].get(snap["map"]) or {}).get("compatible_modes")
        or snap["compatible_modes"]
    )


def _team_kit(snap, team: str) -> str | None:
    kit = snap["team_kits"].get(team) or snap["kit_overrides"].get(f"team:{team}")
    return str(kit).strip().lower() if kit else None


def _effective(snap, draft: Mapping[str, Any] | None, names) -> dict[str, Any]:
    """The settings as the host's draft would leave them; a draft value the lobby
    could not take (a mode this map cannot play, a kit that is gone) is ignored."""
    d = dict(draft or {})
    modes = _modes(snap)
    mode = d.get("mode") if d.get("mode") in modes else snap["mode"]
    respawn = parse_lives(d.get("lives")) or (
        snap["respawn_mode"],
        snap["respawn_count"],
    )
    kit_mode = d.get("kit_mode") if d.get("kit_mode") in KIT_MODE_LABELS else None
    kit = d.get("kit") if d.get("kit") in (*names, RANDOM, CURRENT) else CURRENT
    team_kits = {}
    for team in _map_teams(snap):
        pick = d.get(f"{TEAM_KIT_KEY}{team}")
        if pick not in (*names, RANDOM):
            pick = _team_kit(snap, team) or RANDOM
        team_kits[team] = pick
    return {
        "mode": mode,
        "respawn": respawn,
        "kit_mode": kit_mode or snap["kit_mode"],
        "kit": kit,
        "team_kits": team_kits,
        "reroll": bool(d.get("reroll", snap["reroll_on_respawn"])),
        "waves": bool(d.get("waves", snap["hazards_enabled"])),
        "uneven": bool(d.get("uneven", snap["allow_uneven"])),
    }


def _uniform_kit(snap, eff) -> str:
    """The kit everyone gets in the same-kit mode: the draft's, else the lobby's."""
    return str(snap["kit"]).strip().lower() if eff["kit"] == CURRENT else eff["kit"]


def _save_action(eff, names) -> dict[str, Any]:
    act = _act(
        "settings",
        mode=eff["mode"],
        lives=lives_id(*eff["respawn"]),
        kit_mode=eff["kit_mode"],
        kit=eff["kit"],
        reroll=eff["reroll"],
    )
    if eff["mode"] == "teams":  # the other modes always have their waves
        act["waves"] = eff["waves"]
    act["uneven"] = eff["uneven"]
    if eff["kit_mode"] == "per_team":
        for team, kit in eff["team_kits"].items():
            if kit == RANDOM or kit in names:
                act[f"{TEAM_KIT_KEY}{team}"] = kit
    act["then"] = "home"
    return act


def _pick(label: str, chosen: bool, *, tip: str, **fields: Any) -> dict[str, Any]:
    return _btn(
        f"✔ {label}" if chosen else label,
        action=_act("settings_draft", **fields),
        tip=tip,
        color="gold" if chosen else None,
    )


def _wide(buttons: list[dict[str, Any]]) -> list[dict[str, Any]]:
    for b in buttons:
        b["width"] = SETTINGS_BUTTON_WIDTH
    return buttons


def _settings(snap, draft, kits: Sequence[Mapping[str, Any]]) -> dict[str, Any]:
    names = _kit_names(kits)
    eff = _effective(snap, draft, names)
    dirty = eff != _effective(snap, None, names)
    mode = eff["mode"]
    rmode, count = eff["respawn"]

    def flip(key: str) -> dict[str, Any]:
        return _act("settings_draft", **{key: not eff[key]}, then="settings")

    kits_label = kit_choice_label(eff["kit_mode"], _uniform_kit(snap, eff), names)
    b = [_btn(f"Game mode: {mode_label(mode)}", go="set_mode", tip=MODE_TIPS.get(mode))]
    if mode == "teams":
        b.append(
            _btn(
                f"Respawns: {respawn_value(rmode, count)}",
                go="set_respawns",
                tip="How many times players come back after being knocked out",
            )
        )
    b.append(_btn(f"Kits: {kits_label}", go="set_kits", tip="How everyone gets a kit"))
    if eff["kit_mode"] == "per_team":
        b.append(_btn("Choose Each Team's Kit", go="team_kits"))
    if mode == "teams" and rmode != "elimination":
        b.append(
            _btn(
                f"New kit each respawn: {'On' if eff['reroll'] else 'Off'}",
                action=flip("reroll"),
                tip="Players get a new random kit every time they come back",
            )
        )
    if mode == "teams":
        b.append(
            _btn(
                f"Mob waves: {'On' if eff['waves'] else 'Off'}",
                action=flip("waves"),
                tip="Waves of mobs join the battle",
            )
        )
    if mode in SIDED_MODES:
        b.append(
            _btn(
                f"Uneven teams: {'Allowed' if eff['uneven'] else 'Not allowed'}",
                action=flip("uneven"),
                tip="Let a match start when the teams are not the same size",
            )
        )
    b.append(
        _btn(
            "Save Settings",
            action=_save_action(eff, names),
            color="green",
            tip="Saving makes everyone ready up again",
        )
    )
    body = [_line("Click a setting to change it, then Save.", "gray")]
    if dirty:
        body.append(_line("You have unsaved changes", "gold"))
        leave = _btn(
            "Cancel",
            action=_act("settings_cancel", then="home"),
            tip="Forget these changes",
        )
    else:
        leave = _back()
    return _screen("Game Settings", body, buttons=_wide(b), exit=leave, columns=1)


def _set_mode(snap, draft, names) -> dict[str, Any]:
    eff = _effective(snap, draft, names)
    buttons = [
        _pick(
            mode_label(m),
            m == eff["mode"],
            tip=MODE_TIPS.get(m, mode_label(m)),
            mode=m,
            then="settings",
        )
        for m in _modes(snap)
    ]
    return _screen(
        "Game Mode",
        [_line("Pick how the game is played.")],
        buttons=_wide(buttons),
        exit=_back("settings"),
        columns=1,
    )


def _set_respawns(snap, draft, names) -> dict[str, Any]:
    rmode, count = _effective(snap, draft, names)["respawn"]
    slider = {
        "key": "respawns",
        "kind": "slider",
        "label": "Respawns",
        "min": 0,
        "max": max(RESPAWN_SLIDER_MAX, count),
        "step": 1,
        "initial": count,
    }
    return _screen(
        "Respawns",
        [
            _line("How many times a player comes back after being knocked out."),
            _line("Shared: the whole team uses one pile of respawns.", "gray"),
        ],
        inputs=[slider, _toggle("shared", "Shared by the whole team", rmode == "team")],
        buttons=[
            _btn("Done", submit=_act("settings_draft", then="settings"), color="green")
        ],
        exit=_back("settings"),
        columns=1,
    )


def _set_kits(snap, draft, kits) -> dict[str, Any]:
    names = _kit_names(kits)
    eff = _effective(snap, draft, names)
    kit_mode, uniform = eff["kit_mode"], _uniform_kit(snap, eff)
    b = [
        _pick(
            KIT_CHOICES[m][0],
            kit_mode == m,
            tip=KIT_CHOICES[m][1],
            kit_mode=m,
            then="settings",
        )
        for m in ("class_picker", "everyone_random", "random_shared")
    ]
    for kit in list(kits)[:16]:
        kid = str(kit["id"]).lower()
        b.append(
            _pick(
                f"Everyone gets {kit['name']}",
                kit_mode == "uniform" and uniform == kid,
                tip=kit_items_text(kit) or "Everyone fights with this kit",
                kit_mode="uniform",
                kit=kid,
                then="settings",
            )
        )
    own = str(snap["kit"]).strip().lower()
    if own not in names:  # the lobby's kit is not a library kit: keep it on offer
        b.append(
            _pick(
                f"Everyone gets {kit_name(own, names)}",
                kit_mode == "uniform" and uniform == own,
                tip="Everyone fights with the same kit",
                kit_mode="uniform",
                kit=CURRENT,
                then="settings",
            )
        )
    b.append(
        _pick(
            KIT_CHOICES["per_team"][0],
            kit_mode == "per_team",
            tip=KIT_CHOICES["per_team"][1],
            kit_mode="per_team",
            then="team_kits",
        )
    )
    return _screen(
        "How Kits Are Chosen",
        [_line("How does everyone get their kit?")],
        buttons=_wide(b),
        exit=_back("settings"),
        columns=1,
    )


def _kit_word(kit: str, names: Mapping[str, str]) -> str:
    if kit == RANDOM:
        return "Random kit"
    return names.get(kit, "Standard loadout")


def _team_kit_screens(snap, draft, kits) -> dict[str, dict[str, Any]]:
    names = _kit_names(kits)
    eff = _effective(snap, draft, names)
    out: dict[str, dict[str, Any]] = {}
    rows = []
    for team, kit in eff["team_kits"].items():
        rows.append(
            _btn(
                f"{team_label(team)}: {_kit_word(kit, names)}",
                go=f"{TEAM_KIT_KEY}{team}",
                color=team_color(snap, team),
            )
        )
        picks = [
            _pick(
                str(k["name"]),
                kit == str(k["id"]).lower(),
                tip=kit_items_text(k) or str(k["name"]),
                **{f"{TEAM_KIT_KEY}{team}": str(k["id"]).lower()},
                then="team_kits",
            )
            for k in list(kits)[:MAX_PICKS]
        ]
        picks.append(
            _pick(
                "Random kit",
                kit == RANDOM,
                tip="A surprise kit when the match starts",
                **{f"{TEAM_KIT_KEY}{team}": RANDOM},
                then="team_kits",
            )
        )
        out[f"{TEAM_KIT_KEY}{team}"] = _screen(
            f"{team_label(team)} Kit",
            [_line(f"Pick the kit the {team_label(team)} fights with.")],
            buttons=picks,
            exit=_back("team_kits"),
            columns=2,
        )
    out["team_kits"] = _screen(
        "Team Kits",
        [_line("Pick a kit for each team. Teams without a pick get a random kit.")],
        buttons=_wide(rows),
        exit=_back("settings"),
        columns=1,
    )
    return out


def _maps(snap) -> dict[str, Any]:
    buttons = []
    for name, info in snap["maps"].items():
        teams = info.get("teams") or []
        modes = ", ".join(mode_label(m) for m in info.get("compatible_modes") or [])
        tip = (
            f"{len(teams)} team{'' if len(teams) == 1 else 's'} · up to "
            f"{info.get('per_team', 0)} each · {modes}"
        )
        mark = "✔ " if name == snap["map"] else ""
        buttons.append(
            _btn(
                f"{mark}{map_label(name)}",
                action=_act("map", map=name, then="home"),
                tip=tip,
                color="gold" if mark else None,
            )
        )
    return _screen(
        "Choose Map",
        [_line("Changing the map makes everyone ready up again.", "gray")],
        buttons=buttons,
        exit=_back(),
        columns=2,
    )


def _bot_screens(snap) -> dict[str, dict[str, Any]]:
    teams = _map_teams(snap)
    bots = list(snap["bots"].values())[:MAX_BOTS]
    team_options = [(t, team_label(t)) for t in teams]
    out: dict[str, dict[str, Any]] = {}
    buttons = [_btn("Add a Bot", go="bot_add", color="green", tip="A computer player")]
    for n, bot in enumerate(bots, 1):
        sid = f"bot_{n}"
        buttons.append(
            _btn(
                f"{bot['name']} ({team_label(bot['team'])})",
                go=sid,
                color=team_color(snap, bot["team"]),
                tip=_status_words(bot),
            )
        )
        options = list(team_options)
        if bot["team"] not in teams:
            options.append((bot["team"], team_label(bot["team"])))
        body = [
            _line(f"Team: {team_label(bot['team'])}"),
            _line(
                "This bot could not connect."
                if bot["status"] == "failed"
                else f"Status: {_status_words(bot)}",
                "red" if bot["status"] == "failed" else "gray",
            ),
        ]
        if bot["status"] == "failed" and bot.get("error"):
            body.append(_line(str(bot["error"]), "gray"))
        actions = [
            _btn(
                "Rename Bot", submit=_act("bot_rename", bot=bot["bot_id"], then="bots")
            ),
            _btn(
                "Move to Team", submit=_act("bot_move", bot=bot["bot_id"], then="bots")
            ),
        ]
        if bot["status"] == "failed":
            actions.append(
                _btn("Retry", action=_act("bot_retry", bot=bot["bot_id"], then="bots"))
            )
        actions.append(
            _btn(
                "Remove Bot",
                action=_act("bot_remove", bot=bot["bot_id"], then="bots"),
                color="red",
            )
        )
        out[sid] = _screen(
            bot["name"],
            body,
            inputs=[
                _text_input("name", "Name", bot["name"]),
                _dropdown("team", "Team", options, bot["team"]),
            ],
            buttons=actions,
            exit=_back("bots"),
            columns=2,
        )
    out["bots"] = _screen(
        "Bots",
        [
            _line(
                "Click a bot to change it."
                if bots
                else "No bots yet. Bots fill empty spots on a team."
            )
        ],
        buttons=buttons,
        exit=_back(),
        columns=1,
    )
    out["bot_add"] = _screen(
        "Add a Bot",
        inputs=[
            _dropdown(
                "team",
                "Team",
                [(AUTO, "Any team with room"), *team_options],
                AUTO,
            ),
            _text_input("name", "Name (leave empty for a default)"),
        ],
        buttons=[_btn("Add Bot", submit=_act("bot_add", then="bots"), color="green")],
        exit=_back("bots"),
        columns=1,
    )
    return out


def _mobs_allowed(snap) -> bool:
    """Allied mobs can be added: Team Battle on a map with room for them."""
    mp = snap["maps"].get(snap["map"]) or {}
    return snap["mode"] == "teams" and int(mp.get("max_mobs") or 0) > 0


def _mobs_shown(snap) -> bool:
    """The Allied Mobs screen is reachable: they can be added, or some are set up
    (then they can always be seen and removed, whatever the mode)."""
    return _mobs_allowed(snap) or bool(snap["mob_groups"])


def _mobs(snap) -> dict[str, Any]:
    mp = snap["maps"].get(snap["map"]) or {}
    groups = snap["mob_groups"]
    used = sum(int(g["count"]) for g in groups)
    room = int(mp.get("max_mobs") or 0) - used if _mobs_allowed(snap) else 0
    body = [_line(f"{_mob_text(g)} ({team_label(g['team'])})") for g in groups[:8]] or [
        _line("No allied mobs yet.")
    ]
    if snap["mode"] != "teams":
        body.append(
            _line(
                "Allied mobs only fight in Team Battle. They sit this mode out.", "gray"
            )
        )
    buttons = [
        _btn(
            f"Remove {_mob_text(g)} ({team_label(g['team'])})",
            action=_act("mob_remove", group_id=g["id"], then="mobs"),
            color="red",
        )
        for g in groups[:10]
    ]
    inputs: list[dict[str, Any]] = []
    if room >= 2:
        teams = _map_teams(snap)
        inputs = [
            _dropdown("team", "Team", [(t, team_label(t)) for t in teams], teams[0]),
            _dropdown("mob", "Mob", list(MOBS), MOBS[0][0]),
            {
                "key": "count",
                "kind": "slider",
                "label": "How many",
                "min": 1,
                "max": min(room, 20),
                "step": 1,
                "initial": 1,
            },
        ]
        buttons.insert(
            0, _btn("Add Mobs", submit=_act("mob_add", then="mobs"), color="green")
        )
    elif _mobs_allowed(snap):
        body.append(_line("The mob limit for this map is reached.", "gray"))
    return _screen(
        "Allied Mobs", body, inputs=inputs, buttons=buttons, exit=_back(), columns=1
    )


def _host(snap, player) -> dict[str, Any]:
    buttons = [
        _btn(name, action=_act("host", target=name, then="home"))
        for name in _others(snap, player)[:MAX_BUTTONS]
    ]
    return _screen(
        "Give Host",
        [_line("Pick who runs the game from now on.")],
        buttons=buttons,
        exit=_back(),
        columns=2,
    )


def _shows_in_menu(
    show: Mapping[str, Mapping[str, Any]], menus: Mapping[str, Mapping[str, Any]]
) -> dict[str, dict[str, Any]]:
    """``show`` with each screen its player's menu lacks replaced by that menu's
    home (the mod refuses a whole view naming a screen not in the menu, e.g. a
    host-only screen for a player who no longer hosts)."""
    out: dict[str, dict[str, Any]] = {}
    for who, entry in show.items():
        menu = menus.get(who.lower())
        if menu is not None and entry.get("screen") not in menu["screens"]:
            entry = {**entry, "screen": menu["home"]}
        out[who] = dict(entry)
    return out


def menu_for(
    snapshot: Mapping[str, Any],
    player: str,
    *,
    kits: Sequence[Mapping[str, Any]] = (),
    draft: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    """The game menu for ``player``: ``{"home": "home", "screens": {...}}``.

    ``kits`` are the kit library's kits (``id``, ``name``, ``items``); ``draft`` is
    the host's unsaved settings (``draft_changes`` keys), ignored for anyone else.
    Host-only screens exist only in the host's menu."""
    snap = snapshot
    names = _kit_names(kits)
    host = _ci(snap["host"], player)
    screens: dict[str, dict[str, Any]] = {
        "home": _home(snap, player, host=host, kits=names),
        "teams": _teams(snap, player),
        "kits": _kits(snap, player, kits),
        "info": _info(snap, names),
        "recap": _recap(snap, player),
    }
    if host:
        screens["settings"] = _settings(snap, draft, kits)
        screens["set_mode"] = _set_mode(snap, draft, names)
        screens["set_respawns"] = _set_respawns(snap, draft, names)
        screens["set_kits"] = _set_kits(snap, draft, kits)
        screens.update(_team_kit_screens(snap, draft, kits))
        screens["maps"] = _maps(snap)
        screens.update(_bot_screens(snap))
        screens["mobs"] = _mobs(snap)
        if _others(snap, player):
            screens["host"] = _host(snap, player)
    return {"home": "home", "screens": screens}


# --- signs and the floating board -----------------------------------------------


def _sign(*lines: tuple[str, str | None, bool]) -> dict[str, Any]:
    out = []
    for text, color, bold in lines[:SIGN_LINES]:
        out.append(_line(text, color, bold, SIGN_CHARS))
    return {"lines": out}


def _join_sign(snap, team: str) -> dict[str, Any]:
    title = (f"{team.upper()} TEAM", team, True)
    mp = snap["maps"].get(snap["map"]) or {}
    if team not in (mp.get("teams") or []):
        return _sign(title, ("Not on", "gray", False), ("this map", "gray", False))
    info = snap["teams"].get(team) or {"player_count": 0}
    cap = mp.get("per_team", 0)
    count = info.get("player_count", 0)
    counts = (f"{count}/{cap} players", "white", False)
    if snap["phase"] in ("countdown", "running"):
        return _sign(title, counts, ("Locked", "gray", False))
    if cap and count >= cap:
        return _sign(title, ("FULL", "red", True), counts)
    return _sign(title, counts, ("Click to join", "green", False))


def _ready_sign(snap) -> dict[str, Any]:
    phase = snap["phase"]
    if phase == "countdown":
        n = countdown_seconds(snap) or 0
        return _sign(
            ("STARTING", "green", True),
            (f"in {seconds_text(n)}", "white", False),
            ("Click to cancel", "gray", False),
        )
    if phase == "running":
        return _sign(("MATCH", "gold", True), ("in progress", "white", False))
    if phase == "recap":
        return _sign(
            ("READY", "green", True),
            ("Match over", "white", False),
            ("Play again?", "gray", False),
        )
    humans = _humans(snap)
    if not humans:
        return _sign(
            ("READY", "green", True),
            ("Nobody has", "white", False),
            ("joined yet", "white", False),
        )
    ready = len(_ready_names(snap) & {h.lower() for h in humans})
    return _sign(
        ("READY", "green", True),
        (f"{ready}/{len(humans)} ready", "white", False),
        ("Click to toggle", "gray", False),
    )


def sign_lines(snapshot: Mapping[str, Any]) -> dict[str, dict[str, Any]]:
    """The text of every lobby sign, by station id."""
    signs = {f"join_{team}": _join_sign(snapshot, team) for team in STATION_TEAMS}
    signs["ready"] = _ready_sign(snapshot)
    signs["help"] = _sign(
        ("GAME MENU", "gold", True),
        ("Right-click the", "white", False),
        ("compass or", "white", False),
        ("press G", "white", False),
    )
    return signs


def display_lines(snapshot: Mapping[str, Any]) -> list[dict[str, Any]]:
    """The floating text above the spawn: map, rules, who it waits for, countdown."""
    snap = snapshot
    lines = [
        _line(map_label(snap["map"]).upper(), "gold", True, DISPLAY_CHARS),
        _line(
            f"{mode_label(snap['mode'])} · {rules_text(snap)}",
            "white",
            False,
            DISPLAY_CHARS,
        ),
    ]
    if snap["host"]:
        lines.append(_line(f"Host: {snap['host']}", "gray", False, DISPLAY_CHARS))
    phase = snap["phase"]
    if phase == "recap":
        lines.append(
            _line(result_text(snap) or "Match over", "aqua", True, DISPLAY_CHARS)
        )
    else:
        for text, color in _status_lines(snap):
            lines.append(_line(text, color, phase == "countdown", DISPLAY_CHARS))
    lines.append(
        _line(
            "Right-click the compass or press G for the game menu",
            "gray",
            False,
            DISPLAY_CHARS,
        )
    )
    return lines[:DISPLAY_LINES]


# --- the publisher --------------------------------------------------------------


def _dump(value: Any) -> str:
    return json.dumps(value, sort_keys=True, separators=(",", ":"))


class LobbyPublisher:
    """Sends what the lobby's players see to the mod, only what changed.

    ``send(**fields)`` is ``ArenaClient.lobby_view``; ``players()`` names who is online
    (None when that is unknown); ``board(name, title, rows)`` is the sidebar's
    ``arena_board``; ``skip()`` names more bots to leave out (the lobby's own bots are
    known from its snapshot).  A failed send is logged and swallowed, and what it
    carried is sent again on the next tick: nothing is marked as sent until it was."""

    def __init__(
        self,
        send: Callable[..., Any],
        players: Callable[[], Sequence[str] | None],
        lobby: Any,
        *,
        board: Callable[[str, str, list[dict]], Any] | None = None,
        kits: Callable[[], Sequence[Mapping[str, Any]]] | None = None,
        skip: Callable[[], Iterable[str]] | None = None,
        name: str = "lobby",
    ):
        self._send, self._players, self.lobby = send, players, lobby
        self._board, self._skip, self._name = board, skip, name
        self._kits = (
            kits if kits is not None else getattr(lobby, "kit_list", lambda: ())
        )
        self._lock = threading.RLock()
        self._menus: dict[str, str] = {}  # lower-cased name -> menu as last sent
        self._signs: dict[str, str] = {}
        self._display: str | None = None
        self._board_sent: str | None = None
        self._pending: dict[str, Any] = self._nothing_pending()
        self._drafts: dict[str, dict[str, Any]] = {}  # lower-cased host -> draft
        self._dirty = False
        self._last_key: Any = None
        self._prev_phase: str | None = None
        self._prev_revision: int | None = None
        self._prev_ready: set[str] = set()

    @staticmethod
    def _nothing_pending() -> dict[str, Any]:
        return {"close": [], "announce": [], "show": {}, "strip": [], "actionbar": {}}

    # -- the host's settings draft ----------------------------------------------

    def update_draft(self, name: str, changes: Mapping[str, Any]) -> None:
        """Fold ``changes`` (``draft_changes`` keys) into ``name``'s settings draft."""
        with self._lock:
            self._drafts.setdefault(name.lower(), {}).update(changes)

    def clear_draft(self, name: str) -> None:
        with self._lock:
            self._drafts.pop(name.lower(), None)

    def draft(self, name: str) -> dict[str, Any] | None:
        with self._lock:
            found = self._drafts.get(name.lower())
            return dict(found) if found is not None else None

    def _drop_drafts(self, snap: Mapping[str, Any]) -> None:
        """A draft belongs to the host: it goes when the role does."""
        for lower in list(self._drafts):
            if not _ci(lower, snap["host"]):
                del self._drafts[lower]

    # -- who is here ------------------------------------------------------------

    def _online(self, snap: Mapping[str, Any]) -> list[str] | None:
        try:
            names = self._players()
        except Exception:  # noqa: BLE001 - the bridge may be down
            log.debug("lobby publisher: could not list players", exc_info=True)
            return None
        if names is None:
            return None
        bots = {b["name"].lower() for b in snap["bots"].values()}
        try:
            bots |= {str(n).lower() for n in (self._skip() if self._skip else ())}
        except Exception:  # noqa: BLE001
            log.debug("lobby publisher: could not list bots", exc_info=True)
        seen: set[str] = set()
        out = []
        for n in names:
            if isinstance(n, str) and n and n.lower() not in bots | seen:
                seen.add(n.lower())
                out.append(n)
        return out

    # -- publishing -------------------------------------------------------------

    def publish(
        self,
        snap: Mapping[str, Any] | None = None,
        *,
        show: Mapping[str, Mapping[str, Any]] | None = None,
        close: Sequence[str] | None = None,
        actionbar: Mapping[str, Mapping[str, Any]] | None = None,
    ) -> bool:
        """Send what changed, with ``show`` (screens to open), ``close`` (menus to
        shut) and ``actionbar`` (a line above the hotbar). False when a send failed;
        a close or an action-bar line that was not sent goes out with the next one."""
        with self._lock:
            for name in close or ():
                if name not in self._pending["close"]:
                    self._pending["close"].append(name)
            self._pending["actionbar"].update(actionbar or {})
            return self._publish(snap, show)

    def _publish(self, snap, show) -> bool:
        try:
            snap = snap if snap is not None else self.lobby.snapshot()
            return self._push(snap, show)
        except Exception:  # noqa: BLE001 - the lobby must never be blocked by its screens
            log.warning("lobby publisher failed", exc_info=True)
            self._dirty = True
            return False

    def _push(self, snap, show) -> bool:
        names = self._online(snap)
        kits = list(self._kits())
        self._drop_drafts(snap)
        wanted = list(names or [])
        merged_show = {**self._pending["show"], **(show or {})}
        have = {n.lower() for n in wanted}
        wanted += [n for n in merged_show if n.lower() not in have]
        menus: dict[str, Any] = {}
        menu_keys: dict[str, str] = {}
        built: dict[str, Mapping[str, Any]] = {}
        for who in wanted:
            menu = menu_for(snap, who, kits=kits, draft=self._drafts.get(who.lower()))
            built[who.lower()] = menu
            key = _dump(menu)
            if self._menus.get(who.lower()) != key:
                menus[who] = menu
                menu_keys[who.lower()] = key
        merged_show = _shows_in_menu(merged_show, built)
        signs, sign_keys = {}, {}
        for sid, sign in sign_lines(snap).items():
            key = _dump(sign)
            if self._signs.get(sid) != key:
                signs[sid], sign_keys[sid] = sign, key
        display = display_lines(snap)
        display_key = _dump(display)
        fields: dict[str, Any] = {}
        if menus:
            fields["menus"] = menus
        if signs:
            fields["signs"] = signs
        if display_key != self._display:
            fields["display"] = display
        if merged_show:
            fields["show"] = dict(merged_show)
        if self._pending["close"]:
            fields["close"] = list(self._pending["close"])
        if self._pending["announce"]:
            fields["announce"] = list(self._pending["announce"])
        if self._pending["strip"]:
            fields["strip"] = list(self._pending["strip"])
        if self._pending["actionbar"]:
            fields["actionbar"] = dict(self._pending["actionbar"])
        ok = True
        if fields:
            try:
                self._send(**fields)
            except Exception:  # noqa: BLE001
                log.warning("lobby view not sent; will retry", exc_info=True)
                ok = False
            else:
                self._menus.update(menu_keys)
                self._signs.update(sign_keys)
                if "display" in fields:
                    self._display = display_key
                self._pending = self._nothing_pending()
        if names is not None:
            for lower in [k for k in self._menus if k not in have]:
                if lower not in {n.lower() for n in merged_show}:
                    del self._menus[lower]
        ok = self._push_board(snap) and ok
        self._dirty = not ok
        return ok

    def _push_board(self, snap) -> bool:
        if self._board is None:
            return True
        try:
            title, sections = self.lobby.board_rows(snap)
            key = _dump([title, sections])
            if key != self._board_sent:
                self._board(self._name, title, sections)
                self._board_sent = key
        except Exception:  # noqa: BLE001
            log.warning("lobby board not sent; will retry", exc_info=True)
            return False
        return True

    # -- the poll loop's hook ---------------------------------------------------

    def tick(self) -> None:
        """Republish when the lobby or who is online changed; open the recap when a
        match ends, close the menus when one starts, and tell players who must ready
        up again."""
        with self._lock:
            try:
                snap = self.lobby.snapshot()
            except Exception:  # noqa: BLE001
                log.warning("lobby publisher could not read the lobby", exc_info=True)
                return
            names = self._online(snap)
            phase, revision = snap["phase"], snap["revision"]
            ready_now = _ready_names(snap)
            self._collect_events(snap, names, phase, revision, ready_now)
            self._drop_drafts(snap)
            try:  # the dashboard edits the kit library: its kits show up live
                kits_key = _dump(list(self._kits()))
            except Exception:  # noqa: BLE001
                log.debug("lobby publisher: could not list kits", exc_info=True)
                kits_key = None
            key = (
                kits_key,
                revision,
                phase,
                countdown_seconds(snap),
                None if names is None else tuple(sorted(n.lower() for n in names)),
                tuple(sorted(ready_now)),
                tuple(
                    sorted((b["bot_id"], b["status"]) for b in snap["bots"].values())
                ),
                snap["host"],
                tuple(snap["spectators"]),
            )
            self._prev_phase, self._prev_revision = phase, revision
            self._prev_ready = ready_now
            pending = any(self._pending.values())
            if key != self._last_key or pending or self._dirty:
                self._last_key = key
                self._publish(snap, None)

    def _collect_events(self, snap, names, phase, revision, ready_now) -> None:
        prev = self._prev_phase
        if prev is None:  # the first look is not an event
            return
        online = None if names is None else {n.lower() for n in names}
        if phase == "recap" and prev != "recap":
            who = _humans(snap) + list(snap["spectators"])
            self._pending["show"].update(
                {
                    n: {"screen": "recap"}
                    for n in who
                    if online is None or n.lower() in online
                }
            )
        if phase in ("countdown", "running") and prev != phase:
            # nothing hides the countdown's titles, nor the match
            for n in names or []:
                if n not in self._pending["close"]:
                    self._pending["close"].append(n)
        if prev == "running" and phase in ("recap", "open"):
            # back in the lobby: the match's gear goes, only the compass stays
            people = (
                names if names is not None else _humans(snap) + list(snap["spectators"])
            )
            for n in people:
                if n not in self._pending["strip"]:
                    self._pending["strip"].append(n)
        if (
            revision != self._prev_revision
            and phase == "open"
            and prev != "running"
            and self._prev_ready
        ):
            lost = [
                h
                for h in _humans(snap)
                if h.lower() in self._prev_ready and h.lower() not in ready_now
            ]
            if lost:
                reason = str(snap["last_change_reason"]).strip()
                reason = (
                    reason.removesuffix("Ready up again.").strip()
                    or "The lobby changed."
                )
                self._pending["announce"].append(
                    {
                        "players": lost,
                        "title": cut("Ready up again", TITLE_CHARS),
                        "subtitle": cut(reason, SUBTITLE_CHARS),
                    }
                )
