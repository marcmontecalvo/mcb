"""Goldens for the lobby's menu, signs, floating board and sidebar (arena/lobby_menu.json.gz):
what mclab.arena_lobby_menu and ArenaLobby.board_rows draw for seeded lobby states.

Run: uv run --locked python mcb-core/golden/generators/gen_arena_lobby.py
"""

from __future__ import annotations

import tempfile
from pathlib import Path

import common
from conftest import FakeKitClient

from mclab import arena_kit_directory
from mclab import arena_lobby_menu as lm
from mclab.arena_lobby import ArenaLobby

CASES = 160
PEOPLE = ("Ann", "bob_the_builder", "Cy", "DeeDee", "Eve_1234567890ab", "fay", "Gus")
MOBS = ("minecraft:zombie", "minecraft:iron_golem", "minecraft:wither_skeleton")
REASONS = (
    "Waiting for Ann to be ready",
    "Teams must be even: Red has 2, Blue has 1",
    "Bot Rusty is still connecting",
    "A reason so long that it has to be cut short on the board above the spawn " * 4,
)
EXTRA_MAPS = {
    "twin_peaks-2": ["attackers", "defenders"],
    "six_way": ["red", "blue", "green", "yellow", "north_side", "light_purple"],
    "solo": ["players"],
}


def kit_sets() -> list[list[dict]]:
    base = FakeKitClient().kits
    healer = {
        "id": "Healer",
        "name": "Healer of the Very Long Name that Goes On and On",
        "description": "",
        "builtin": False,
        "items": [
            {"item": "minecraft:splash_potion", "count": 3},
            {"item": "minecraft:golden_apple", "count": 1},
        ],
    }
    empty = {
        "id": "bare",
        "name": "Bare",
        "description": "",
        "builtin": False,
        "items": [],
    }
    many = [
        {
            "id": f"kit-{n}",
            "name": f"Kit {n}",
            "description": "",
            "builtin": False,
            "items": [{"item": f"minecraft:item_{i}", "count": i} for i in range(1, n)],
        }
        for n in range(1, 27)
    ]
    return [base, [*base, healer, empty], [], many]


def recap(rng, teams):
    players = {
        "Ann": {"player_kills": 1, "deaths": 0},
        "Cy": {"kills": 3, "deaths": 1},
        "Zed": {"deaths": 2},
        "Nix": {},
        "Bad": 4,
        "Tim": {"kills": True, "deaths": 1},
        "A": {"kills": 0},
        "B": {"kills": 0},
        "C": {"kills": 0},
    }
    names = [n for n in players if rng.random() < 0.7]
    listed = [dict(players[n], name=n) for n in names if isinstance(players[n], dict)]
    out = {
        "winner": rng.choice([None, "", "draw", "Tie", *teams]),
        "outcome": rng.choice([None, "won", "lost", "Victory", "defeat", "stopped"]),
        "seconds": rng.choice([None, 0, 7, 59.5, 60.5, 61.5, 754.2, True, "x"]),
        "players": rng.choice([None, {n: players[n] for n in names}, listed]),
    }
    if rng.random() < 0.5:
        out["kit_assignment"] = rng.choice(
            [None, {}, {"recap_summary": "Ann: Tank, Cy: Archer"}, {"recap_summary": 3}]
        )
    return out


def state(rng, base, kits):
    snap = dict(base)
    maps = dict(base["maps"])
    for name, teams in EXTRA_MAPS.items():
        maps[name] = {
            "name": name,
            "teams": teams,
            "per_team": rng.choice([1, 2, 4]),
            "max_players": 4,
            "max_mobs": rng.choice([0, 1, 12, 40]),
            "compatible_modes": ["teams", "waves", "race"]
            if len(teams) > 1
            else ["waves"],
        }
    name = rng.choice(list(maps))
    info = maps[name]
    people = list(PEOPLE)
    rng.shuffle(people)
    ids = [str(k["id"]).lower() for k in kits]
    any_kit = [*ids, "random", "iron", "Custom"]
    teams, bots, groups, humans = {}, {}, [], []
    listed = list(info["teams"])
    if rng.random() < 0.15:
        listed.append("old_team")
    revision = rng.randint(1, 60)
    ready = {}
    for t in listed:
        mine = [
            people.pop() for _ in range(rng.choice([0, 0, 1, 1, 2])) if len(people) > 1
        ]
        humans += mine
        for n in mine:
            if rng.random() < 0.6:
                ready[n.lower()] = revision - rng.choice([0, 0, 0, 1])
        crew = []
        for _ in range(rng.choice([0, 0, 1, 2])):
            n = len(bots) + 1
            status = rng.choice(["connected", "connected", "connecting", "failed"])
            bot = {
                "bot_id": f"bot-{n}",
                "name": rng.choice(["Rusty", "Patch", "MCBot"]) + str(n),
                "team": t,
                "status": status,
                "error": rng.choice([None, "The server said no"])
                if status == "failed"
                else None,
            }
            bots[bot["bot_id"]] = bot
            crew.append(bot)
        mobs = []
        if rng.random() < 0.25:
            g = {
                "id": f"mob-{len(groups) + 1}",
                "team": t,
                "mob": rng.choice(MOBS),
                "count": rng.randint(1, 9),
            }
            groups.append(g)
            mobs.append(g)
        teams[t] = {
            "humans": mine,
            "bots": crew,
            "mob_groups": mobs,
            "active": bool(mine or crew or mobs),
            "player_count": len(mine) + len(crew),
            "capacity": info["per_team"] if t in info["teams"] else 0,
        }
    spectators = [
        people.pop() for _ in range(rng.choice([0, 0, 1, 2])) if len(people) > 1
    ]
    phase = rng.choice(["open", "open", "open", "countdown", "running", "recap"])
    respawn_mode = rng.choice(["elimination", "player", "team"])
    waves = rng.random() < 0.5
    snap.update(
        revision=revision,
        phase=phase,
        host=rng.choice([None, *humans, *humans, *humans]) if humans else None,
        map=name,
        maps=maps,
        mode=rng.choice(info["compatible_modes"]),
        compatible_modes=list(info["compatible_modes"]),
        hazards_enabled=waves,
        kit=rng.choice(any_kit),
        kit_mode=rng.choice(list(lm.KIT_MODE_LABELS)),
        kit_pool=rng.choice([[], [], ids[:2], [*ids[1:4], "gone"]]),
        team_kits={t: rng.choice(any_kit) for t in listed if rng.random() < 0.5},
        player_kits={n: rng.choice(any_kit) for n in humans if rng.random() < 0.6},
        kit_overrides={
            f"team:{t}": rng.choice(any_kit) for t in listed if rng.random() < 0.2
        },
        reroll_on_respawn=rng.random() < 0.4,
        respawn_mode=respawn_mode,
        respawn_count=0 if respawn_mode == "elimination" else rng.choice([1, 3, 14]),
        allow_uneven=rng.random() < 0.5,
        teams=teams,
        bots=bots,
        mob_groups=groups,
        spectators=spectators,
        queued_next=[n for n in spectators if rng.random() < 0.5],
        ready_revisions=ready,
        blocking_reasons=rng.sample(REASONS, rng.choice([0, 1, 1, 2, 3])),
        countdown_remaining_s=rng.choice([5.0, 4.01, 1.0, 0.0, None])
        if phase == "countdown"
        else None,
        last_recap=recap(rng, listed)
        if phase == "recap" or rng.random() < 0.4
        else None,
        last_start_error=rng.choice([None, None, "the arena is not built"]),
    )
    return snap


def draft(rng, kits, teams):
    ids = [str(k["id"]).lower() for k in kits]
    out = {}
    if rng.random() < 0.6:
        out["mode"] = rng.choice(["teams", "waves", "race", "chess"])
    if rng.random() < 0.6:
        out["lives"] = rng.choice(["elimination", "player:3", "team:12", "team:0", "x"])
    if rng.random() < 0.7:
        out["kit_mode"] = rng.choice([*lm.KIT_MODE_LABELS, "nope"])
    if rng.random() < 0.6:
        out["kit"] = rng.choice([*ids, "random", "current", "gone"])
    for key in lm.SETTING_FLAGS:
        if rng.random() < 0.4:
            out[key] = rng.random() < 0.5
    for t in teams:
        if t.isalpha() and rng.random() < 0.4:
            out[f"team_kit_{t}"] = rng.choice([*ids, "random", "gone"])
    return out


def payloads():
    """Clicks on the settings screens, and values no screen sends."""
    return [
        {"action": "settings_draft", "mode": " Race ", "then": "settings"},
        {"action": "settings_draft", "respawns": 0, "shared": True},
        {"action": "settings_draft", "respawns": 3, "shared": True},
        {"action": "settings_draft", "respawns": 3, "shared": False},
        {"action": "settings_draft", "respawns": 3},
        {"action": "settings_draft", "respawns": 100},
        {"action": "settings_draft", "respawns": True},
        {"action": "settings_draft", "respawns": " 7 "},
        {"action": "settings_draft", "kit_mode": "uniform", "kit": "tank"},
        {"action": "settings_draft", "kit": "", "kit_mode": 4},
        {"action": "settings_draft", "reroll": True, "waves": 0, "uneven": "off"},
        {"action": "settings_draft", "reroll": "maybe"},
        {"action": "settings_draft", "team_kit_red": "Tank", "team_kit_": "tank"},
        {"action": "settings_draft", "team_kit_north_side": "tank", "station": "x"},
    ]


def main() -> None:
    arena_kit_directory.default_client = FakeKitClient
    with tempfile.TemporaryDirectory() as tmp:
        lobby = ArenaLobby(
            state_path=Path(tmp) / "arena-lobby.json",
            runtime_dir=Path(tmp),
            clock=lambda: 1000.0,
        )
        base = lobby.snapshot()
        sets = kit_sets()
        cases = []
        for i in range(CASES):
            rng = common.rng("arena-lobby-v1", i)
            which = rng.choice([0, 0, 1, 1, 2, 3])
            kits = sets[which]
            snap = state(rng, base, kits)
            seated = [h for t in snap["teams"].values() for h in t["humans"]]
            viewers = {"Zoe"}
            if snap["host"]:
                viewers.add(snap["host"].upper())
            if seated:
                viewers.add(rng.choice(seated))
            if snap["spectators"]:
                viewers.add(snap["spectators"][0])
            edits = draft(rng, kits, list(snap["teams"])) if i % 2 else None
            title, sections = lobby.board_rows(snap)
            cases.append(
                {
                    "state": snap,
                    "kits": which,
                    "draft": edits,
                    "menus": {
                        who: lm.menu_for(snap, who, kits=kits, draft=edits)
                        for who in sorted(viewers)
                    },
                    "signs": lm.sign_lines(snap),
                    "display": lm.display_lines(snap),
                    "board": {"title": title, "sections": sections},
                }
            )
    out = {
        "kits": sets,
        "cases": cases,
        "drafts": [{"payload": p, "changes": lm.draft_changes(p)} for p in payloads()],
    }
    path = common.write("arena", "lobby_menu", out)
    print(path, path.stat().st_size)


if __name__ == "__main__":
    main()
