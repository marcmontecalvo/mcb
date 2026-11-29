"""Tests for companion_team: tactical directives and per-team isolated blackboards."""

import pytest

from mclab import companion_team as ct

# --- TacticDirective ----------------------------------------------------------------


def test_default_directive_is_auto_and_never_expires():
    d = ct.TacticDirective()
    assert d.mode == "auto"
    assert d.active(1000.0) is True
    assert d.to_dict(1000.0)["mode"] == "auto"
    assert d.to_dict(1000.0)["active"] is True


def test_directive_validates_mode_and_expiry():
    d = ct.TacticDirective(
        mode="focus",
        target="Bob",
        reason="low HP",
        issued_by="Ann",
        created_at=100.0,
        expires_at=125.0,
    )
    assert d.active(110.0) is True
    assert d.active(125.0) is False
    snap = d.to_dict(110.0)
    assert snap["mode"] == "focus"
    assert snap["target"] == "Bob"
    assert snap["remaining_s"] == pytest.approx(15.0)
    assert snap["active"] is True
    assert d.to_dict(130.0)["active"] is False

    with pytest.raises(ValueError, match="mode"):
        ct.TacticDirective(mode="yolo")


def test_directive_from_validated_args_sets_ttl():
    d = ct.TacticDirective.from_args(
        {
            "mode": "protect",
            "ally": "Ann",
            "target": None,
            "pos": None,
            "weapon": None,
            "reason": "peel zombie",
            "ttl_s": 20,
        },
        issued_by="coordinator",
        now=50.0,
    )
    assert d.mode == "protect"
    assert d.ally == "Ann"
    assert d.created_at == 50.0
    assert d.expires_at == 70.0
    assert d.issued_by == "coordinator"

    sticky = ct.TacticDirective.from_args(
        {"mode": "hold", "pos": (10, 64, 5), "ttl_s": 0},
        issued_by="Marc",
        now=50.0,
    )
    assert sticky.expires_at is None
    assert sticky.position == (10, 64, 5)


# --- TeamBoard ----------------------------------------------------------------------


def test_team_board_tracks_teams_case_insensitively_and_isolates_sides():
    now = [100.0]
    board = ct.TeamBoard(clock=lambda: now[0])
    board.set_teams(
        {"red": ["MCBot", "Ann"], "blue": ["MCBot2", "Bob"]},
        arena="crossroads",
        mode="teams",
        match_id="m-1",
    )

    assert board.team_of("mcbot") == "red"
    assert board.team_of("ANN") == "red"
    assert board.team_of("mcbot2") == "blue"
    assert board.team_of("Spectator") is None
    assert board.same_team("MCBot", "ann") is True
    assert board.same_team("MCBot", "MCBot2") is False
    assert board.teammates_of("MCBot") == ["Ann"]
    assert board.teammates_of("MCBot", include_self=True) == ["MCBot", "Ann"]
    assert board.enemies_of("MCBot") == ["MCBot2", "Bob"]


def test_team_board_isolates_claims_plans_and_messages_between_teams():
    now = [100.0]
    board = ct.TeamBoard(clock=lambda: now[0])
    board.set_teams(
        {"red": ["MCBot", "MCBot3", "Ann"], "blue": ["MCBot2", "Bob"]},
        arena="crossroads",
        mode="teams",
        match_id="m-1",
    )

    board.set_plan("red", "Focus Bob, protect Ann", by="coordinator")
    board.set_plan("blue", "Split pressure on Red", by="coordinator")
    board.record_message("red", "MCBot", "Focusing Bob now!")
    board.record_message("blue", "MCBot2", "Flanking left!")
    board.update_bot_state(
        "default",
        "MCBot",
        target_uuid="u-Bob",
        target_label="Bob",
        health=18.0,
        position=(1.0, 64.0, 2.0),
        directive_mode="focus",
        arena="crossroads",
    )
    board.update_bot_state(
        "mcbot2",
        "MCBot2",
        target_uuid="u-Ann",
        target_label="Ann",
        health=20.0,
        position=(20.0, 64.0, 2.0),
        directive_mode="flank",
        arena="crossroads",
    )

    # Red teammate sees MCBot's claim, NOT Blue's claim
    assert board.claims_for("MCBot3") == {"MCBot": "u-Bob"}
    assert board.claims_for("MCBot") == {}  # excludes self
    assert board.claims_for("MCBot2") == {}  # Blue has no other bot claims

    red_view = board.snapshot_for("MCBot3")
    assert red_view["team"] == "red"
    assert red_view["plan"] == "Focus Bob, protect Ann"
    assert [m["text"] for m in red_view["recent_messages"]] == ["Focusing Bob now!"]
    assert list(red_view["bot_states"]) == ["MCBot"]

    blue_view = board.snapshot_for("MCBot2")
    assert blue_view["team"] == "blue"
    assert blue_view["plan"] == "Split pressure on Red"
    assert [m["text"] for m in blue_view["recent_messages"]] == ["Flanking left!"]
    assert list(blue_view["bot_states"]) == ["MCBot2"]

    # Stale claims expire after CLAIM_TTL_S
    now[0] += ct.CLAIM_TTL_S + 1.0
    assert board.claims_for("MCBot3") == {}


def test_team_board_clear_respects_match_id_and_unknown_member_snapshot():
    board = ct.TeamBoard()
    assert board.snapshot_for("MCBot")["team"] is None
    board.set_teams({"red": ["MCBot"]}, arena="vault", mode="waves", match_id="m-1")
    board.clear_teams(match_id="m-other")  # wrong match id: keep
    assert board.team_of("MCBot") == "red"
    board.clear_teams(match_id="m-1")
    assert board.team_of("MCBot") is None


def test_team_board_clear_bot_state_and_snapshot_all():
    board = ct.TeamBoard()
    board.set_teams(
        {"red": ["MCBot", "MCBot2"]},
        arena="vault",
        mode="waves",
        match_id="m-2",
    )
    board.update_bot_state("default", "MCBot", target_uuid="z1", target_label="zombie")
    assert board.claims_for("MCBot2") == {"MCBot": "z1"}
    board.clear_bot_state("MCBot")
    assert board.claims_for("MCBot2") == {}
    whole = board.snapshot_all()
    assert whole["arena"] == "vault"
    assert whole["mode"] == "waves"
    assert "red" in whole["teams"]


def test_a_match_ending_does_not_clear_teams_set_outside_any_match():
    # an operator's teams (no match id) are not another match's to clear
    board = ct.TeamBoard()
    board.set_teams({"red": ["MCBot"], "blue": ["MCBot2"]})
    assert board.clear_teams(match_id="m-1") is False
    assert board.team_of("MCBot") == "red"
    assert board.clear_teams() is True
    assert board.team_of("MCBot") is None


# --- the squad's shared call ---------------------------------------------------------


def test_a_teams_squad_call_is_its_own_and_shown_only_to_it():
    board = ct.TeamBoard()
    board.set_teams({"red": ["MCBot", "MCBot2"], "blue": ["MCBot3", "MCBot4"]})
    assert board.squad_focus("MCBot") is None
    board.set_squad_focus("mcbot", "u-MCBot3")
    board.set_squad_focus("MCBot4", "u-MCBot")
    assert board.squad_focus("MCBot2") == "u-MCBot3"  # the teammate reads the call
    assert board.squad_focus("MCBot3") == "u-MCBot"
    assert board.snapshot_for("MCBot2")["squad"] == {"on": True, "focus": "u-MCBot3"}
    assert board.snapshot_for("MCBot3")["squad"] == {"on": True, "focus": "u-MCBot"}
    board.set_squad_focus("MCBot", None)
    assert board.squad_focus("MCBot2") is None
    board.set_squad_focus("Nobody", "u-x")  # on no team: nothing kept
    assert board.squad_focus("Nobody") is None


def test_a_new_match_starts_with_no_call():
    board = ct.TeamBoard()
    board.set_teams({"red": ["MCBot", "MCBot2"]}, match_id="m-1")
    board.set_squad_focus("MCBot", "u-Bob")
    board.set_teams({"red": ["MCBot", "MCBot2"]}, match_id="m-2")
    assert board.squad_focus("MCBot") is None


def test_a_team_named_solo_fights_with_no_squad_rules():
    # the control side of an A/B series: each bot on its own, as before teams
    board = ct.TeamBoard()
    board.set_teams(
        {"red": ["MCBot", "MCBot2"], "blue": ["MCBot3", "MCBot4"]}, solo=["blue"]
    )
    assert board.squad_on("MCBot") is True
    assert board.squad_on("MCBot3") is False
    assert board.squad_on("Nobody") is False  # on no team
    assert board.snapshot_for("MCBot3")["squad"] == {"on": False, "focus": None}
    assert board.snapshot_all()["teams"]["red"]["squad"]["on"] is True
    with pytest.raises(ValueError, match="green"):
        board.set_teams({"red": ["MCBot"]}, solo=["green"])


def test_roles_are_kept_per_team_by_lower_case_name():
    board = ct.TeamBoard()
    board.set_teams(
        {"red": ["MCBot", "MCBot2"], "blue": ["MCBot3"]},
        roles={"mcbot": "vanguard", "MCBot2": "Medic", "MCBot3": "striker"},
    )
    assert board.roles_for("MCBot2") == {"mcbot": "vanguard", "mcbot2": "medic"}
    assert board.roles_for("MCBot3") == {"mcbot3": "striker"}  # its own team only
    assert board.roles_for("Nobody") == {}
    assert board.snapshot_for("MCBot")["roles"] == {"MCBot": "vanguard",
                                                    "MCBot2": "medic"}  # fmt: skip
    with pytest.raises(ValueError, match="bard"):
        board.set_teams({"red": ["MCBot"]}, roles={"MCBot": "bard"})
    with pytest.raises(ValueError, match="Ann"):
        board.set_teams({"red": ["MCBot"]}, roles={"Ann": "medic"})
    board.set_teams({"red": ["MCBot"]})
    assert board.roles_for("MCBot") == {}  # a new match starts with no roles


def test_a_team_strategy_is_set_checked_and_cleared_by_a_new_match():
    now = [5.0]
    board = ct.TeamBoard(clock=lambda: now[0])
    board.set_teams({"coop": ["MCBot", "MCBot2"], "blue": ["MCBot3"]})
    assert board.strategy_for("MCBot") is None
    got = board.set_strategy(
        "coop", "kite", focus="minecraft:ravager", leader="mcbot2", by="captain"
    )
    assert got == {
        "mode": "kite",
        "focus": "minecraft:ravager",
        "leader": "MCBot2",
        "by": "captain",
        "at": 5.0,
    }
    assert board.strategy_for("MCBot2") == got
    assert board.strategy_for("MCBot3") is None  # the other team's own
    assert board.snapshot_for("MCBot")["strategy"]["mode"] == "kite"
    board.set_strategy("coop", "stack", focus="evoker")  # a bare type is minecraft:
    assert board.strategy_for("MCBot")["focus"] == "minecraft:evoker"
    assert board.strategy_for("MCBot")["leader"] is None
    with pytest.raises(ValueError, match="charge"):
        board.set_strategy("coop", "charge")
    with pytest.raises(ValueError, match="MCBot3"):
        board.set_strategy("coop", "stack", leader="MCBot3")  # not on this team
    with pytest.raises(LookupError):
        board.set_strategy("green", "stack")
    board.set_teams({"coop": ["MCBot", "MCBot2"]})
    assert board.strategy_for("MCBot") is None


def test_the_board_gives_a_team_its_fresh_healths_only():
    now = [100.0]
    board = ct.TeamBoard(clock=lambda: now[0])
    board.set_teams({"red": ["MCBot", "MCBot2"], "blue": ["MCBot3"]})
    board.update_bot_state("b1", "MCBot", health=18.0)
    board.update_bot_state("b2", "MCBot2", health=5.0)
    board.update_bot_state("b3", "MCBot3", health=2.0)

    assert board.healths("mcbot") == {"mcbot": 18.0, "mcbot2": 5.0}  # its team only
    assert board.healths("Nobody") == {}
    now[0] += ct.CLAIM_TTL_S + 1
    board.update_bot_state("b1", "MCBot", health=17.0)
    assert board.healths("MCBot2") == {"mcbot": 17.0}  # the stale report is dropped
