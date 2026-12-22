"""The arena-hunt and combat-trial scripts: kit materials reach the run."""

import json
import runpy
from pathlib import Path

import pytest

from mclab import arena_series as ah
from mclab import combat_trial as ct
from mclab.arena import client as arena

ROOT = Path(__file__).resolve().parents[1]


class FakeApi:
    """The companion host with one bot running; ``add_bot`` puts the others in."""

    @classmethod
    def from_runtime(cls, *args, **kwargs):
        return cls()

    hosted = [{"id": "default", "name": "MCBot"}]

    def __init__(self):
        self.added = []
        self.rows = list(self.hosted)

    def events(self, *args, **kwargs):
        return {"latest": 0}

    def bots(self):
        return list(self.rows)

    def add_bot(self, bot_id=None):
        self.added.append(bot_id)
        return {"ok": True, "bot": {"id": bot_id}}


def _script(name: str) -> dict:
    namespace = runpy.run_path(str(ROOT / "scripts" / name))
    namespace["main"].__globals__["ApiClient"] = FakeApi
    return namespace


class FakeAdmin:
    def __init__(self, outdated=False):
        self.outdated = outdated
        self.checked = 0
        self.prepared = []

    def require_protocol(self):
        self.checked += 1
        if self.outdated:
            raise arena.ArenaError("mod_outdated", "run `mcarena mod-install`")
        return {"arenas": [], "protocol": arena.PROTOCOL}

    def prepare(self, name, *, echo, **kwargs):
        self.prepared.append(name)
        return {"arena": name, "origin": (1, 2, 3), "spawn": (0, 102, 0), "built": []}


def _hunt(tmp_path, monkeypatch, admin=None, error=None):
    seen = {}

    def series(api, admin, name, waves, **kwargs):
        if error:
            raise error
        seen.update(kwargs, api=api, waves=waves)
        path = tmp_path / "hunt.json"
        path.write_text(json.dumps({"summary": {}}), "utf-8")
        return path

    admin = admin or FakeAdmin()
    monkeypatch.setattr(ah, "run_series", series)
    monkeypatch.setattr(arena.ArenaClient, "from_state", classmethod(lambda c: admin))
    main = _script("arena-hunt.py")["main"]
    # The instance's files (its name book) are in the test's folder, not runtime/.
    main.__globals__["runtime_file"] = (
        lambda: tmp_path / "instance" / "companion-host.json"
    )
    return main, seen, admin


def test_a_hunt_hands_out_its_kit_in_the_materials_asked(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)

    code = main(["--arena", "vault", "--waves", "mixed-10", "--kit", "sword+armor",
                 "--tier", "diamond", "--armor", "netherite"])  # fmt: skip

    assert code == 0
    assert seen["kit"] == ct.kit("sword+armor", tier="diamond", armor="netherite")


def test_a_hunt_waits_for_its_players_before_the_first_match(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)

    code = main(["--arena", "vault", "--waves", "mixed-10",
                 "--players", "MCBot", "Ann", "--ready-timeout", "120"])  # fmt: skip

    assert code == 0
    assert seen["participants"] == ["MCBot", "Ann"]
    assert seen["wait_first"] is True and seen["ready_timeout"] == 120


@pytest.mark.parametrize(
    "error",
    [
        ah.SeriesNotPlayed("players_not_ready: Ann has not joined"),
        arena.ArenaError("series_running", "Ann has not joined the other one"),
    ],
)
def test_a_hunt_that_plays_no_match_says_why(tmp_path, monkeypatch, capsys, error):
    main, _, _ = _hunt(tmp_path, monkeypatch, error=error)

    code = main(["--arena", "vault", "--waves", "mixed-10", "--players", "Ann"])

    out, err = capsys.readouterr()
    assert code == 2 and "HUNTS" not in out
    assert "Ann has not joined" in err


def test_a_hunt_on_an_older_mod_stops_before_anyone_is_asked_to_ready(
    tmp_path, monkeypatch, capsys
):
    main, seen, admin = _hunt(tmp_path, monkeypatch, FakeAdmin(outdated=True))

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=MCBot,Ann",
                 "--team", "blue=Bob", "--world"])  # fmt: skip

    assert code == 2 and seen == {} and admin.prepared == []
    assert "mod-install" in capsys.readouterr().err


def test_an_older_mod_is_reported_before_any_bot_is_put_in(
    tmp_path, monkeypatch, capsys
):
    main, seen, _ = _hunt(tmp_path, monkeypatch, FakeAdmin(outdated=True))
    monkeypatch.setattr(FakeApi, "add_bot", lambda *a, **k: pytest.fail("put in"))

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=MCBot,Ann",
                 "--team", "blue=MCBot2,Bob"])  # fmt: skip

    assert code == 2 and seen == {}
    assert "mod-install" in capsys.readouterr().err


def test_a_team_match_on_the_arena_server_readies_its_world_and_roster(
    tmp_path, monkeypatch
):
    main, seen, admin = _hunt(tmp_path, monkeypatch)

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=MCBot,Ann",
                 "--team", "blue=Bob", "--op", "Ann", "--deop", "Bob",
                 "--world"])  # fmt: skip

    assert code == 0 and admin.prepared == ["duel"] and admin.checked == 1
    assert seen["mode"] == "teams"
    assert seen["teams"] == {"red": ["MCBot", "Ann"], "blue": ["Bob"]}
    assert seen["ops"] == {"Ann": True, "Bob": False}
    assert seen["exit"] == (0, 102, 0)


def test_a_hunt_names_its_one_bot_by_the_fleet_id(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)

    assert main(["--arena", "vault", "--waves", "mixed-10"]) == 0
    assert seen["bots"] == {"MCBot": "default"} and seen["api"].added == []


def test_a_match_of_two_bots_puts_the_missing_one_in_before_the_series(
    tmp_path, monkeypatch, capsys
):
    main, seen, _ = _hunt(tmp_path, monkeypatch)
    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=MCBot,Ann",
                 "--team", "blue=MCBot2,Bob"])  # fmt: skip

    assert code == 0
    assert seen["bots"] == {"MCBot": "default", "MCBot2": "mcbot2"}
    assert seen["api"].added == ["mcbot2"]
    assert "put in mcbot2" in capsys.readouterr().out


def test_a_renamed_bot_in_a_roster_is_put_in_under_its_slot(tmp_path, monkeypatch):
    from mclab.companion_names import BotNames

    main, seen, admin = _hunt(tmp_path, monkeypatch)
    BotNames({"mcbot2": "Rex"}).save(tmp_path / "instance")

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=Ann",
                 "--team", "blue=Rex"])  # fmt: skip

    assert code == 0
    assert seen["bots"] == {"Rex": "mcbot2"} and seen["api"].added == ["mcbot2"]


def test_a_bot_the_host_cannot_put_in_stops_the_hunt_before_it_starts(
    tmp_path, monkeypatch, capsys
):
    main, seen, admin = _hunt(tmp_path, monkeypatch)
    monkeypatch.setattr(
        FakeApi, "add_bot", lambda self, i=None: {"ok": False, "error": "no profile"}
    )

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=MCBot,Ann",
                 "--team", "blue=MCBot2,Bob"])  # fmt: skip

    assert code == 2 and seen == {}
    assert "mcbot2" in capsys.readouterr().err


def test_a_player_named_as_a_bot_must_be_one_the_host_runs(
    tmp_path, monkeypatch, capsys
):
    main, seen, _ = _hunt(tmp_path, monkeypatch)
    monkeypatch.setattr(
        FakeApi,
        "hosted",
        [{"id": "default", "name": "MCBot"}, {"id": "pal", "name": "Pal"}],
    )

    code = main(["--arena", "vault", "--waves", "mixed-10", "--players", "MCBot",
                 "Pal", "--bot", "Pal"])  # fmt: skip
    assert code == 0 and seen["bots"] == {"MCBot": "default", "Pal": "pal"}

    code = main(["--arena", "vault", "--waves", "mixed-10", "--players", "Ghost",
                 "--bot", "Ghost"])  # fmt: skip
    assert code == 2 and "Ghost" in capsys.readouterr().err


def test_a_match_without_the_bot_needs_no_companion(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)
    apis = []
    main.__globals__["ApiClient"] = type(
        "Counted", (FakeApi,), {"from_runtime": classmethod(lambda c: apis.append(1))}
    )

    code = main(["--arena", "duel", "--mode", "teams", "--team", "red=Ann",
                 "--team", "blue=Bob"])  # fmt: skip

    assert code == 0 and apis == [] and seen["api"] is None and seen["waves"] == []


def test_a_match_refuses_a_roster_its_mode_cannot_hold(capsys):
    main = _script("arena-hunt.py")["main"]
    for argv, says in [
        (["--mode", "race", "--team", "red=Ann", "--team", "blue=Bob"], "--waves"),
        (["--waves", "mixed-10", "--team", "red=Ann"], "--team"),
        (["--mode", "teams", "--players", "Ann"], "--team"),
    ]:
        with pytest.raises(SystemExit):
            main(["--arena", "duel", *argv])
        assert says in capsys.readouterr().err


def test_arena_hunt_script_accepts_and_validates_respawn_flags():
    script = _script("arena-hunt.py")
    parser = script["_parser"]()
    args = parser.parse_args(
        [
            "--arena",
            "duel",
            "--mode",
            "teams",
            "--team",
            "red=MCBot",
            "--team",
            "blue=Ann",
            "--respawn-mode",
            "team",
            "--respawn-count",
            "2",
        ]
    )
    assert args.respawn_mode == "team" and args.respawn_count == 2
    with pytest.raises(SystemExit) as err:
        script["main"](
            [
                "--arena",
                "vault",
                "--mode",
                "waves",
                "--wave",
                "zombie*1",
                "--respawn-mode",
                "player",
                "--respawn-count",
                "1",
            ]
        )
    assert err.value.code == 2
    with pytest.raises(SystemExit) as err2:
        script["main"](
            [
                "--arena",
                "duel",
                "--mode",
                "teams",
                "--team",
                "red=MCBot",
                "--team",
                "blue=Ann",
                "--respawn-mode",
                "elimination",
                "--respawn-count",
                "2",
            ]
        )
    assert err2.value.code == 2


def test_the_hunt_script_forwards_solo_and_captain_and_refuses_an_unknown_team(
    tmp_path, monkeypatch
):
    main, seen, _ = _hunt(tmp_path, monkeypatch)
    base = ["--arena", "crossroads", "--out", str(tmp_path)]
    teams = [*base, "--mode", "teams", "--team", "red=A,B", "--team", "green=C,D"]
    assert main([*teams, "--solo", "green"]) == 0
    assert seen["solo"] == ["green"]
    assert main(teams) == 0
    assert seen["solo"] == []
    assert main([*base, "--wave", "zombie*1", "--solo", "coop"]) == 0
    assert seen["solo"] == ["coop"]
    assert seen["captain"] is None
    assert main([*base, "--wave", "zombie*1", "--captain", "off"]) == 0
    assert seen["captain"] == "off"
    with pytest.raises(SystemExit):
        main([*teams, "--solo", "blue"])
    with pytest.raises(SystemExit):
        main([*base, "--wave", "zombie*1", "--captain", "maybe"])


def test_a_hunt_refuses_a_material_before_it_starts(capsys):
    main = _script("arena-hunt.py")["main"]

    with pytest.raises(SystemExit):
        main(["--arena", "vault", "--waves", "mixed-10", "--tier", "leather"])
    assert "weapon material" in capsys.readouterr().err


def test_combat_trials_fight_in_the_materials_asked(tmp_path, monkeypatch):
    seen = {}

    def matrix(client, weapons, mobs, **kwargs):
        seen.update(kwargs, weapons=weapons, mobs=mobs)
        path = tmp_path / "trials.json"
        path.write_text(json.dumps({"summary": {}, "regressions": []}), "utf-8")
        return path

    monkeypatch.setattr(ct, "run_matrix", matrix)
    main = _script("combat-trial.py")["main"]

    code = main(["--weapons", "sword+armor", "--mobs", "zombie", "--arena=1,2,3",
                 "--tier", "golden", "--armor", "chainmail"])  # fmt: skip

    assert code == 0
    assert seen["gear"] == {"tier": "golden", "armor": "chainmail"}
    assert seen["weapons"] == ["sword+armor"]


def test_combat_trials_refuse_a_material_before_they_start(capsys):
    main = _script("combat-trial.py")["main"]

    with pytest.raises(SystemExit):
        main(["--weapons", "armor", "--mobs", "zombie", "--armor", "stone"])
    assert "armor material" in capsys.readouterr().err


def test_a_hunt_dresses_each_team_in_its_own_library_kit(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)
    teams = ["--arena", "duel", "--mode", "teams", "--out", str(tmp_path),
             "--team", "red=MCBot,Ann", "--team", "blue=Bob"]  # fmt: skip

    assert main([*teams, "--team-kit", "red=tank", "--team-kit", "blue=archer"]) == 0

    assert seen["kits"] == {
        "mode": "per_team",
        "team_kits": {"red": "tank", "blue": "archer"},
    }
    assert seen["kit"] is None  # the mod's dressing is not dressed over afterwards
    assert main(teams) == 0
    assert seen["kits"] is None and seen["kit"] is not None


def test_a_hunt_dresses_a_player_alone(tmp_path, monkeypatch):
    main, seen, _ = _hunt(tmp_path, monkeypatch)

    base = ["--arena", "vault", "--waves", "mixed-10", "--out", str(tmp_path)]
    code = main([*base, "--players", "MCBot", "Ann", "--player-kit", "Ann=archer"])

    assert code == 0
    assert seen["kits"]["player_choices"] == {"MCBot": "fighter", "Ann": "archer"}


def test_a_hunt_refuses_a_kit_for_a_team_that_is_not_playing(
    tmp_path, monkeypatch, capsys
):
    main, _, _ = _hunt(tmp_path, monkeypatch)

    with pytest.raises(SystemExit):
        main(["--arena", "duel", "--mode", "teams", "--team", "red=Ann",
              "--team", "blue=Bob", "--team-kit", "green=tank"])  # fmt: skip
    assert "green is not a team" in capsys.readouterr().err
