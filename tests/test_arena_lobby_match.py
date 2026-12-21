"""One lobby match: the mod's config as an ``arena_hunt`` series, and its recap."""

import json

import pytest

from mclab import arena_lobby_match


class Admin:
    def __init__(self, kits=("fighter", "archer")):
        self.calls, self.kits = [], kits

    def require_protocol(self):
        self.calls.append("protocol")

    def prepare(self, name, *, echo):
        echo("built")
        self.calls.append(("prepare", name))
        return {"arena": name, "spawn": (0, 102, 0), "built": []}

    def list_kits(self, *, include_compiled=True):
        return {"kits": [{"id": k} for k in self.kits]}


CONFIG = {
    "revision": 9,
    "map": "crossroads",
    "mode": "teams",
    "teams": {"red": ["Ann"], "blue": ["MCBot"]},
    "participants": ["Ann", "MCBot"],
    "bots": [{"name": "MCBot", "bot_id": "default"}],
    "waves": [],
    "waves_preset": None,
    "kit": "keep",
    "kit_mode": "uniform",
    "respawn_mode": "team",
    "respawn_count": 2,
}


@pytest.fixture
def play(tmp_path):
    """``play(admin=, runs=, **changes)`` -> the series' positional and keyword args,
    and the recap."""

    def run(*, admin=None, runs=({"outcome": "won"},), **changes):
        record = tmp_path / "record.json"
        record.write_text(json.dumps({"runs": list(runs)}), encoding="utf-8")
        calls = []

        def series(*args, **kwargs):
            calls.append((args, kwargs))
            return record

        recap = arena_lobby_match.play(
            {**CONFIG, **changes},
            runtime=tmp_path,
            admin=admin or Admin(),
            api_factory=lambda: "api",
            run_series=series,
        )
        ((args, kwargs),) = calls
        return args, kwargs, recap

    return run


def test_a_team_battle_is_prepared_and_run_with_its_teams_bots_and_respawns(
    play, tmp_path
):
    admin = Admin()
    args, kwargs, recap = play(
        admin=admin,
        runs=[
            {
                "winner": "red",
                "outcome": "won",
                "reason": "eliminated",
                "seconds": 18.4,
                "players": {"Ann": {"player_kills": 1}},
                "team_kills": {"red": 1, "blue": 0},
                "kit_assignment": {"seed": 5},
                "spectators": [],
            }
        ],
    )
    assert admin.calls == ["protocol", ("prepare", "crossroads")]
    assert args == ("api", admin, "crossroads", [])
    assert kwargs["mode"] == "teams" and kwargs["participants"] is None
    assert kwargs["teams"] == CONFIG["teams"]
    assert kwargs["bots"] == {"MCBot": "default"}
    assert kwargs["exit"] == (0, 102, 0)
    assert (kwargs["respawn_mode"], kwargs["respawn_count"]) == ("team", 2)
    assert (kwargs["repeat"], kwargs["label"]) == (1, "lobby-rev-9")
    assert kwargs["out_dir"] == tmp_path / "matches"
    assert kwargs["kit"] is None and kwargs["kits"] is None
    assert kwargs["team_mobs"] is None
    kwargs["echo"]("quiet")
    assert recap == {
        "winner": "red",
        "outcome": "won",
        "reason": "eliminated",
        "seconds": 18.4,
        "players": {"Ann": {"player_kills": 1}},
        "team_kills": {"red": 1, "blue": 0},
        "kit_assignment": {"seed": 5},
        "record_path": str(tmp_path / "record.json"),
    }


def test_only_a_team_battle_gets_respawns_and_allied_mobs(play):
    _, kwargs, _ = play(
        mode="race",
        mob_groups=[{"team": "red", "mob": "minecraft:zombie", "count": 2}],
    )
    assert kwargs["teams"] == CONFIG["teams"] and kwargs["team_mobs"] is None
    assert (kwargs["respawn_mode"], kwargs["respawn_count"]) == ("elimination", 0)


def test_a_coop_match_without_bots_needs_no_companion_api(play):
    args, kwargs, _ = play(
        mode="pve", participants=["Ann"], bots=[], waves=[{"mobs": []}]
    )
    assert args[0] is None and args[3] == [{"mobs": []}]
    assert kwargs["participants"] == ["Ann"] and kwargs["teams"] is None


def test_a_waves_preset_is_loaded(play, monkeypatch):
    monkeypatch.setattr(
        arena_lobby_match.arena_client, "load_waves", lambda ref: [{"preset": ref}]
    )
    args, _, _ = play(waves_preset="raid")
    assert args[3] == [{"preset": "raid"}]


def test_allied_mobs_are_grouped_by_team(play):
    _, kwargs, _ = play(
        mob_groups=[
            {"team": "red", "mob": "minecraft:skeleton", "count": 2},
            {"team": "blue", "mob": "minecraft:zombie", "kit": {"give": []}},
            {"team": "red", "mob": "minecraft:wolf", "count": 1},
        ]
    )
    assert kwargs["team_mobs"] == {
        "red": [
            {"type": "minecraft:skeleton", "count": 2},
            {"type": "minecraft:wolf", "count": 1},
        ],
        "blue": [{"type": "minecraft:zombie", "count": 1, "kit": {"give": []}}],
    }


def test_a_loadout_is_dressed_in_the_chosen_materials(play):
    _, kwargs, _ = play(
        kit="sword+shield", weapon_material="diamond", armor_material="iron"
    )
    assert kwargs["kits"] is None
    assert any(i["item"] == "minecraft:diamond_sword" for i in kwargs["kit"])


@pytest.mark.parametrize("kit", ["Fighter ", "random"])
def test_a_library_kit_for_everyone_is_the_mods_to_resolve(play, kit):
    _, kwargs, _ = play(kit=kit)
    assert kwargs["kit"] is None
    assert kwargs["kits"] == {"mode": "uniform", "kit": kit.strip().lower()}


def test_the_choices_of_a_kit_rule_go_to_the_mod_unrolled(play):
    _, kwargs, _ = play(
        kit="sword+shield",
        kit_mode="class_picker",
        player_kits={"Ann": "fighter", "MCBot": "random"},
        reroll_on_respawn=True,
    )
    assert kwargs["kits"] == {
        "mode": "class_picker",
        "player_choices": {"Ann": "fighter", "MCBot": "random"},
        "reroll_on_respawn": True,
    }


def test_a_team_override_fills_in_for_a_missing_team_kit(play):
    _, kwargs, _ = play(
        kit_mode="per_team",
        team_kits={"red": "fighter"},
        kit_overrides={"team:red": "tank", "team:blue": "archer", "Ann": "tank"},
        kit_pool=["fighter"],
    )
    assert kwargs["kits"] == {
        "mode": "per_team",
        "team_kits": {"red": "fighter", "blue": "archer"},
        "pool": ["fighter"],
    }


@pytest.mark.parametrize("outcome", ["not_started", "refused", "error"])
def test_a_match_that_never_started_is_an_error_with_its_reason(play, outcome):
    with pytest.raises(arena_lobby_match.MatchNotPlayed, match="the arena was busy"):
        play(runs=[{"outcome": outcome, "error": "the arena was busy"}])
    with pytest.raises(arena_lobby_match.MatchNotPlayed, match=outcome):
        play(runs=[{"outcome": outcome}])


def test_a_record_without_a_run_is_an_error(play):
    with pytest.raises(arena_lobby_match.MatchNotPlayed):
        play(runs=[])
