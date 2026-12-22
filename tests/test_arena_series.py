"""A series asked of the mod: the request, following it, and the file it leaves. The
matches themselves are the mod's (``core.arena.series`` and its tests)."""

import json
import re

import pytest
from fake_wire import over_the_wire

from mclab import arena_series as runs
from mclab.arena import client as arena
from mclab.companion_names import BotNames

ZOMBIE = [{"mobs": {"minecraft:zombie": 1}, "delay_ticks": 40}]
TEAMS = {"red": ["MCBot", "Ann"], "blue": ["mcbot2"]}


def look(state="running", *, playing=True, notes=(), rows=(), error=None, summary=None):
    """One status answer; the cursors are filled in by ``Mod``."""
    return {
        "state": state,
        "playing": playing,
        "notes": list(notes),
        "rows": list(rows),
        "error": error,
        "summary": summary or {},
    }


class Mod:
    """The arena client a series is asked of: a script of status answers. An
    exception in the script is raised by that look."""

    def __init__(self, *looks, refuse=None):
        self.looks, self.refuse = list(looks), refuse
        self.started, self.asked, self.stopped = None, [], []
        self.note = self.row = 0

    def series(self, do, **fields):
        if do == "start":
            if self.refuse:
                raise self.refuse
            self.started = fields
            return {}
        if do == "stop":
            self.stopped.append(fields)
            return {}
        self.asked.append(fields)
        now = self.looks.pop(0)
        if isinstance(now, BaseException):
            raise now
        self.note += len(now["notes"])
        self.row += len(now["rows"])
        return over_the_wire({"next_note": self.note, "next_row": self.row, **now})


class Host:
    """The companion host's API: its bots and their chat modes."""

    def __init__(self, *ids, refuse=False):
        self.known = {"default": "MCBot", "mcbot2": "MCBot2", "mcbot3": "MCBot3"}
        self.running = list(ids)
        self.refuse, self.modes, self.added = refuse, [], []

    def bots(self):
        return [{"id": i, "name": self.known.get(i)} for i in self.running]

    def add_bot(self, bot_id):
        if bot_id not in self.known:
            return {"ok": False, "error": f"No bot profile {bot_id}"}
        self.added.append(bot_id)
        self.running.append(bot_id)
        return {"ok": True}

    def set_chat_mode(self, bot_id, mode):
        if self.refuse:
            raise RuntimeError("busy")
        self.modes.append((bot_id, mode))


def play(mod, tmp_path, *, api=None, waves=ZOMBIE, lines=None, **kwargs):
    kwargs = {"repeat": 1, "timeout": 60, "participants": ["MCBot"], **kwargs}
    return runs.run_series(
        api,
        mod,
        "vault",
        waves,
        out_dir=tmp_path / "out",
        echo=(lines if lines is not None else []).append,
        sleep=lambda _s: None,
        **kwargs,
    )


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


# ---- asking


def test_a_series_is_asked_for_whole_and_its_bots_are_named(tmp_path):
    mod = Mod(look("finished", rows=[{"outcome": "won"}]))
    path = play(
        mod,
        tmp_path,
        waves=[],
        participants=None,
        mode="teams",
        teams=TEAMS,
        exit=(0, 102, 0),
        ops={"Ann": True},
        bots={"MCBot": "default", "MCBot2": "mcbot2", "Pal": "pal"},
        repeat=3,
        timeout=120,
        wait_first=True,
        ready_timeout=30,
        kit=[{"item": "minecraft:bow", "count": 1}],
        solo=["blue"],
        roles={"MCBot": "medic"},
        role_preset="raid",
        respawn_mode="team",
        respawn_count=2,
        respawn_delay_ticks=40,
        team_mobs={"red": [{"type": "minecraft:wolf", "count": 1}]},
        team_mob_kits={"red": {"give": [{"item": "minecraft:bow", "count": 1}]}},
    )
    asked = dict(mod.started)
    assert re.fullmatch(r"\d{8}T\d{6}Z", asked["id"]) and path.stem == asked.pop("id")
    assert asked == {
        "match": {
            "name": "vault",
            "mode": "teams",
            "teams": TEAMS,
            "exit": [0, 102, 0],
            "respawn_mode": "team",
            "respawn_count": 2,
            "respawn_delay_ticks": 40,
            "team_mobs": {"red": [{"type": "minecraft:wolf", "count": 1}]},
            "team_mob_kits": {"red": {"give": [{"item": "minecraft:bow", "count": 1}]}},
            "roles": {"preset": "raid", "players": {"MCBot": "medic"}},
        },
        "kit": [{"item": "minecraft:bow", "count": 1}],
        "solo": ["blue"],
        "bots": ["MCBot", "mcbot2"],
        "ops": {"Ann": True},
        "matches": 3,
        "wait_first": True,
        "ready_timeout_s": 30,
        "timeout_s": 120,
    }
    record = read(path)
    assert record["bots"] == {"MCBot": "default", "mcbot2": "mcbot2"}
    assert record["participants"] == ["MCBot", "Ann", "mcbot2"]
    assert record["kit"] == ["minecraft:bow"] and record["role_preset"] == "raid"
    assert record["roles"] == {"MCBot": "medic"} and record["solo"] == ["blue"]
    assert (record["respawn_mode"], record["respawn_count"]) == ("team", 2)
    assert record["team_mobs"] and record["team_mob_kits"]


def test_a_plain_series_asks_and_records_only_what_it_was_given(tmp_path):
    mod = Mod(look("finished", rows=[{"outcome": "won"}]))
    record = read(play(mod, tmp_path, label="base", kits={"mode": "same"}))
    assert mod.started["match"] == {
        "name": "vault",
        "mode": "waves",
        "waves": ZOMBIE,
        "participants": ["MCBot"],
        "kits": {"mode": "same"},
    }
    assert "kit" not in mod.started and mod.started["wait_first"] is False
    assert record["label"] == "base" and record["kits"] == {"mode": "same"}
    assert record["kit"] is None and record["exit"] is None and record["teams"] is None
    assert (record["respawn_mode"], record["respawn_count"]) == ("elimination", 0)
    for absent in ("roles", "role_preset", "team_mobs", "error", "respawn_delay_ticks"):
        assert absent not in record


def test_a_match_the_mode_cannot_hold_is_refused_before_anything_is_asked(tmp_path):
    mod = Mod()
    with pytest.raises(arena.ArenaError, match="team_mobs"):
        play(mod, tmp_path, team_mobs={"red": [{"type": "minecraft:wolf", "count": 1}]})
    assert mod.started is None and not (tmp_path / "out").exists()


# ---- following


def test_every_match_is_written_as_it_ends_and_every_note_said_once(tmp_path):
    seen = []

    class Watching(Mod):
        def series(self, do, **fields):
            if do == "status":
                seen.extend(
                    len(read(p)["runs"]) for p in (tmp_path / "out").glob("*.json")
                )
            return super().series(do, **fields)

    mod = Watching(
        look(notes=["Ann: operator on"]),
        look(rows=[{"outcome": "won"}], notes=["run 1/2: won"], summary={"runs": 1}),
        look(),
        look("finished", rows=[{"outcome": "lost"}], summary={"runs": 2}),
    )
    lines = []
    record = read(play(mod, tmp_path, lines=lines, repeat=2))
    assert [r["outcome"] for r in record["runs"]] == ["won", "lost"]
    assert record["summary"] == {"runs": 2}
    assert lines == ["Ann: operator on", "run 1/2: won"]
    assert seen == [1, 1]  # there after the first match, while the second was on
    assert [(a["next_note"], a["next_row"]) for a in mod.asked] == [
        (0, 0),
        (1, 0),
        (2, 1),
        (2, 1),
    ]
    assert mod.stopped == []


def test_a_series_cut_short_keeps_its_matches_and_says_why(tmp_path):
    mod = Mod(
        look(rows=[{"outcome": "won"}]),
        look("failed", playing=False, error="players_not_ready: Ann has not joined"),
    )
    record = read(play(mod, tmp_path, repeat=2))
    assert len(record["runs"]) == 1
    assert record["error"] == "players_not_ready: Ann has not joined"


@pytest.mark.parametrize("error", ["MCBot is not ready", None])
def test_a_series_without_a_match_leaves_no_file(tmp_path, error):
    mod = Mod(look("stopped", playing=False, error=error))
    with pytest.raises(runs.SeriesNotPlayed, match=error or "stopped"):
        play(mod, tmp_path)
    assert list((tmp_path / "out").iterdir()) == []


def test_a_series_the_mod_refuses_is_not_stopped(tmp_path):
    mod = Mod(refuse=arena.ArenaError("series_running", "s1 plays in vault"))
    with pytest.raises(arena.ArenaError, match="s1 plays"):
        play(mod, tmp_path)
    assert mod.stopped == []


DOWN = arena.ArenaError("server_not_running", "no answer")


def test_one_look_the_server_misses_is_taken_again(tmp_path):
    assert DOWN.server_down
    mod = Mod(DOWN, look(), DOWN, look("finished", rows=[{"outcome": "won"}]))
    assert len(read(play(mod, tmp_path))["runs"]) == 1


@pytest.mark.parametrize(
    ("looks", "error"),
    [
        ([look(), DOWN, DOWN], arena.ArenaError),
        ([arena.ArenaError("unknown_series", "restarted")], arena.ArenaError),
        ([look(), KeyboardInterrupt()], KeyboardInterrupt),
    ],
)
def test_a_reader_that_goes_away_ends_the_series(tmp_path, looks, error):
    mod = Mod(*looks)
    with pytest.raises(error):
        play(mod, tmp_path)
    ((stopped),) = mod.stopped
    assert stopped["id"] == mod.started["id"]


def test_a_stop_the_server_does_not_hear_leaves_the_readers_own_error(tmp_path):
    class Gone(Mod):
        def series(self, do, **fields):
            if do == "stop":
                raise arena.ArenaError("unknown_series", "gone")
            return super().series(do, **fields)

    with pytest.raises(KeyboardInterrupt):
        play(Gone(KeyboardInterrupt()), tmp_path)


# ---- the captain


def captained(tmp_path, captain, *looks, refuse=False):
    api, lines = Host("default", "mcbot2", refuse=refuse), []
    done = look("finished", rows=[{"outcome": "won"}])
    play(
        Mod(*looks, done),
        tmp_path,
        api=api,
        lines=lines,
        participants=["MCBot", "MCBot2", "Ann"],
        bots={"MCBot": "default", "MCBot2": "mcbot2"},
        captain=captain,
    )
    return api.modes, lines


def test_the_captain_is_set_once_for_every_bot(tmp_path):
    modes, _ = captained(tmp_path, "on", look(playing=False), look(), look())
    assert modes == [("default", "talker"), ("mcbot2", "talker")]
    assert captained(tmp_path, "off")[0] == [("default", "off"), ("mcbot2", "off")]
    assert captained(tmp_path, None, look())[0] == []


def test_a_series_that_never_plays_leaves_the_captain_as_it_was(tmp_path):
    api = Host("default")
    mod = Mod(look(playing=False), look("failed", playing=False, error="not ready"))
    with pytest.raises(runs.SeriesNotPlayed):
        play(mod, tmp_path, api=api, bots={"MCBot": "default"}, captain="on")
    assert api.modes == []


def test_a_captain_switch_the_host_refuses_is_said_and_the_series_goes_on(tmp_path):
    _, lines = captained(tmp_path, "on", refuse=True)
    assert lines[0] == "captain on for MCBot failed: busy"


# ---- one match on its own


def one(mod, **kwargs):
    lines = []
    runs.start_match(
        mod, {"name": "vault"}, echo=lines.append, sleep=lambda _s: None, **kwargs
    )
    return lines


def test_one_match_is_left_to_the_mod_once_it_is_on():
    mod = Mod(look(playing=False, notes=["Waiting for Ann"]), look(), look())
    assert one(mod, ready_timeout=60) == ["Waiting for Ann"]
    assert len(mod.asked) == 2 and mod.stopped == []
    assert mod.started["wait_first"] is True and mod.started["ready_timeout_s"] == 60
    assert mod.started["match"] == {"name": "vault"}
    now = Mod(look("finished", playing=False, rows=[{"outcome": "won"}]))
    assert one(now) == []  # over before it was looked at
    assert now.started["wait_first"] is False


@pytest.mark.parametrize(
    "last",
    [
        look("failed", playing=False, error="players_not_ready: Ann has not joined"),
        look(
            "finished",
            playing=False,
            rows=[
                {
                    "outcome": "not_started",
                    "error": "players_not_ready: Ann has not joined",
                }
            ],
        ),
    ],
)
def test_one_match_that_does_not_start_says_why(last):
    with pytest.raises(arena.ArenaError) as caught:
        one(Mod(last))
    assert caught.value.reason == "players_not_ready"
    assert caught.value.detail == "Ann has not joined"


def test_one_match_nobody_waits_for_any_more_is_called_off():
    mod = Mod(look(playing=False), KeyboardInterrupt())
    with pytest.raises(KeyboardInterrupt):
        one(mod, ready_timeout=60)
    assert mod.stopped[0]["id"] == mod.started["id"]


# ---- the roster


def test_the_bots_of_a_roster_are_the_running_ones_and_the_derived_names():
    api = Host("default", "mcbot3")
    people = ["Ann", "mcbot", "MCBot2", "MCBot3", "Bob"]
    assert runs.resolve_bots(api, people) == {
        "mcbot": "default",
        "MCBot2": "mcbot2",
        "MCBot3": "mcbot3",
    }
    assert runs.resolve_bots(api, ["Ann", "Bob"]) == {}


def test_a_renamed_bot_is_found_by_its_new_name_even_before_it_runs():
    names = BotNames({"default": "Bolt", "mcbot2": "Rex"})
    assert runs.resolve_bots(Host("default"), ["bolt", "Rex", "Ann"], names=names) == {
        "bolt": "default",
        "Rex": "mcbot2",
    }


def test_a_bot_named_by_the_operator_must_be_running():
    api = Host("default", "pal")
    api.known["pal"] = "Pal"
    assert runs.resolve_bots(api, ["Pal", "Ann"], extra=["Pal"]) == {"Pal": "pal"}
    with pytest.raises(runs.BotsUnavailable, match="Ghost"):
        runs.resolve_bots(api, ["Ghost"], extra=["Ghost"])


def test_the_bots_a_match_needs_are_put_in_once():
    api = Host("default")
    both = {"MCBot": "default", "MCBot2": "mcbot2"}
    assert runs.ensure_bots(api, both) == ["mcbot2"] == api.added
    assert runs.ensure_bots(api, both) == [] == runs.ensure_bots(api, {})
    with pytest.raises(runs.BotsUnavailable, match="mcbot9.*No bot profile"):
        runs.ensure_bots(api, {"MCBot9": "mcbot9"})


def test_a_wave_is_written_as_type_count_plus_type():
    assert runs.parse_wave("pillager*2+vindicator", 40) == {
        "mobs": {"minecraft:pillager": 2, "minecraft:vindicator": 1},
        "delay_ticks": 40,
    }
    assert runs.parse_wave("minecraft:witch+witch", 5)["mobs"] == {"minecraft:witch": 2}
    for bad in ("", "pillager*x", "*2", "zombie*0"):
        with pytest.raises(ValueError):
            runs.parse_wave(bad, 1)


def test_roles_are_name_role_pairs_and_bad_ones_are_refused():
    assert runs.parse_role_specs(["MCBot=Vanguard", " Ann = medic "]) == {
        "MCBot": "vanguard",
        "Ann": "medic",
    }
    assert runs.parse_role_specs(None) == {}
    for bad, says in (
        (["MCBot"], "NAME=ROLE"),
        (["=medic"], "NAME=ROLE"),
        (["MCBot=medic", "mcbot=striker"], "twice"),
    ):
        with pytest.raises(ValueError, match=says):
            runs.parse_role_specs(bad)


def test_a_team_kit_spec_is_a_team_and_a_kit_each():
    assert runs.parse_kit_specs(["red=tank", " Blue = Archer "], what="team") == {
        "red": "tank",
        "Blue": "archer",
    }
    assert runs.parse_kit_specs(None, what="team") == {}
    for bad in ("red", "=tank", "red=", "red=tank,blue"):
        with pytest.raises(ValueError, match="team"):
            runs.parse_kit_specs([bad], what="team")
    with pytest.raises(ValueError, match="twice"):
        runs.parse_kit_specs(["red=tank", "RED=archer"], what="team")


def test_each_team_is_dressed_in_its_own_library_kit():
    kits = runs.kits_request(["red=tank", "blue=archer"], [], TEAMS)

    assert kits == {"mode": "per_team", "team_kits": {"red": "tank", "blue": "archer"}}


def test_a_team_without_a_kit_gets_the_mods_default_fighter():
    kits = runs.kits_request(["red=tank"], [], TEAMS)

    assert kits["team_kits"] == {"red": "tank", "blue": "fighter"}


def test_each_player_can_be_dressed_alone_and_the_rest_play_the_fighter():
    kits = runs.kits_request([], ["Ann=archer"], TEAMS)

    assert kits == {
        "mode": "class_picker",
        "player_choices": {"MCBot": "fighter", "Ann": "archer", "mcbot2": "fighter"},
    }


def test_no_kit_given_asks_for_no_dressing():
    assert runs.kits_request([], [], TEAMS) is None


def test_a_kit_for_a_team_or_player_not_in_the_match_is_refused():
    with pytest.raises(ValueError, match="green is not a team"):
        runs.kits_request(["green=tank"], [], TEAMS)
    with pytest.raises(ValueError, match="Bob is not in the match"):
        runs.kits_request([], ["Bob=tank"], TEAMS)
    with pytest.raises(ValueError, match="teams"):
        runs.kits_request(["red=tank"], [], None)


def test_team_kits_and_player_kits_do_not_mix():
    with pytest.raises(ValueError, match="not both"):
        runs.kits_request(["red=tank"], ["Ann=archer"], TEAMS)


def test_a_waves_match_can_dress_its_players_one_by_one():
    kits = runs.kits_request([], ["Ann=archer"], None, ["MCBot", "Ann"])

    assert kits["player_choices"] == {"MCBot": "fighter", "Ann": "archer"}
