"""Squad micro-tactics: the team's shared call, from the match status alone."""

import pytest

from mclab import companion_squad as squad

PLAYER = "minecraft:player"
VINDICATOR = "minecraft:vindicator"
PILLAGER = "minecraft:pillager"


def fighter(name, team, pos, health=20.0, alive=True):
    row = {"uuid": f"u-{name}", "name": name, "alive": alive, "position": list(pos)}
    if team:
        row["team"] = team
    if health is not None:
        row["health"] = health
    return row


def teams(*people, mobs=()):
    return {
        "mode": "teams",
        "state": "running",
        "participants": list(people),
        "wave_mobs": list(mobs),
    }


def waves(*people, mobs=()):
    return {
        "mode": "waves",
        "state": "running",
        "participants": list(people),
        "wave_mobs": list(mobs),
    }


def mob(uuid, pos, kind=VINDICATOR, health=24.0):
    return {"uuid": uuid, "type": kind, "position": list(pos), "health": health}


ME = fighter("MCBot", "red", (0.5, 64, 0.5))
MATE = fighter("MCBot2", "red", (3.5, 64, 0.5))


# --- the shared focus: one enemy for the whole squad ---------------------------------


def test_the_squad_calls_the_enemy_nearest_the_whole_team():
    near = fighter("Ann", "blue", (10.5, 64, 0.5))
    far = fighter("Bob", "blue", (30.5, 64, 0.5))
    assert squad.team_focus(teams(ME, MATE, near, far), "MCBot") == "u-Ann"
    assert squad.team_focus(teams(ME, MATE, far, near), "MCBot2") == "u-Ann"


def test_both_teammates_make_the_same_call_from_their_own_side():
    # Ann is the nearer one to MCBot, Bob to MCBot2: the call is one for the team,
    # whoever reads the status
    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    mate = fighter("MCBot2", "red", (12.5, 64, 0.5))
    ann = fighter("Ann", "blue", (-4.5, 64, 0.5))
    bob = fighter("Bob", "blue", (14.5, 64, 0.5))
    match = teams(me, mate, ann, bob)
    assert squad.team_focus(match, "MCBot") == squad.team_focus(match, "MCBot2")


def test_a_hurt_enemy_is_called_before_a_somewhat_nearer_healthy_one():
    healthy = fighter("Ann", "blue", (10.5, 64, 0.5), health=20.0)
    hurt = fighter("Bob", "blue", (13.5, 64, 0.5), health=4.0)
    assert squad.team_focus(teams(ME, MATE, healthy, hurt), "MCBot") == "u-Bob"
    # ... not one far across the arena, however hurt
    far_hurt = fighter("Bob", "blue", (40.5, 64, 0.5), health=1.0)
    assert squad.team_focus(teams(ME, MATE, healthy, far_hurt), "MCBot") == "u-Ann"


def test_the_call_is_kept_until_another_enemy_is_clearly_better():
    ann = fighter("Ann", "blue", (11.5, 64, 0.5))
    bob = fighter("Bob", "blue", (10.5, 64, 0.5))  # a step nearer: not a reason
    assert squad.team_focus(teams(ME, MATE, ann, bob), "MCBot", "u-Ann") == "u-Ann"
    bob_close = fighter("Bob", "blue", (4.5, 64, 0.5))
    assert (
        squad.team_focus(teams(ME, MATE, ann, bob_close), "MCBot", "u-Ann") == "u-Bob"
    )


def test_a_dead_or_gone_call_is_replaced_at_once():
    ann = fighter("Ann", "blue", (5.5, 64, 0.5), alive=False)
    bob = fighter("Bob", "blue", (30.5, 64, 0.5))
    assert squad.team_focus(teams(ME, MATE, ann, bob), "MCBot", "u-Ann") == "u-Bob"
    assert squad.team_focus(teams(ME, MATE, bob), "MCBot", "u-Zed") == "u-Bob"


def test_a_bot_alone_makes_no_call():
    ann = fighter("Ann", "blue", (5.5, 64, 0.5))
    dead_mate = fighter("MCBot2", "red", (3.5, 64, 0.5), alive=False)
    assert squad.team_focus(teams(ME, ann), "MCBot") is None
    assert squad.team_focus(teams(ME, dead_mate, ann), "MCBot") is None
    assert squad.team_focus(teams(ME, MATE), "MCBot") is None  # no enemy left
    assert squad.team_focus(teams(MATE, ann), "MCBot") is None  # not in the match


def test_a_wave_match_has_no_player_to_call():
    assert squad.team_focus(waves(ME, MATE, mobs=[mob("v1", (5, 64, 0))]), "MCBot") is (
        None
    )


@pytest.mark.parametrize("match", [None, {}, {"mode": "teams"}, "nonsense"])
def test_a_status_with_no_match_makes_no_plan(match):
    plan = squad.plan(match, "MCBot")
    assert plan.focus is None and plan.weights == {}


def test_an_enemy_with_no_health_or_position_reported_is_still_weighed():
    unknown = fighter("Ann", "blue", (10.5, 64, 0.5), health=None)
    nowhere = {"uuid": "u-Bob", "name": "Bob", "team": "blue", "alive": True}
    assert squad.team_focus(teams(ME, MATE, unknown, nowhere), "MCBot") == "u-Ann"


# --- the plan: this bot's weights on the foes ----------------------------------------


def test_the_plan_weighs_the_called_enemy_for_every_teammate():
    ann = fighter("Ann", "blue", (10.5, 64, 0.5))
    bob = fighter("Bob", "blue", (30.5, 64, 0.5))
    match = teams(ME, MATE, ann, bob)
    for bot in ("MCBot", "MCBot2"):
        plan = squad.plan(match, bot)
        assert plan.focus == "u-Ann"
        assert plan.weights == {"u-Ann": squad.FOCUS_WEIGHT}


def test_the_plan_keeps_the_previous_call():
    ann = fighter("Ann", "blue", (11.5, 64, 0.5))
    bob = fighter("Bob", "blue", (10.5, 64, 0.5))
    plan = squad.plan(teams(ME, MATE, ann, bob), "MCBot", "u-Ann")
    assert plan.focus == "u-Ann" and plan.weights == {"u-Ann": squad.FOCUS_WEIGHT}


# --- peeling: the mob on a badly hurt teammate ---------------------------------------


def test_the_nearest_healthy_teammate_peels_the_mob_off_a_badly_hurt_one():
    hurt = fighter("MCBot2", None, (10.5, 64, 0.5), health=5.0)
    me = fighter("MCBot", None, (6.5, 64, 0.5))
    far = fighter("MCBot3", None, (30.5, 64, 0.5))
    on_hurt = mob("v1", (11.5, 64, 0.5))
    elsewhere = mob("p1", (25.5, 64, 0.5), PILLAGER)
    match = waves(me, hurt, far, mobs=[on_hurt, elsewhere])
    assert squad.plan(match, "MCBot").weights == {"v1": squad.PEEL_WEIGHT}
    assert squad.plan(match, "MCBot").peel == "MCBot2"
    # one peeler: the third bot keeps to its own fight, and the hurt one to its own
    assert squad.plan(match, "MCBot3").weights == {}
    assert squad.plan(match, "MCBot2").weights == {}


def test_nothing_is_peeled_for_a_healthy_teammate_or_one_with_no_mob_on_it():
    fine = fighter("MCBot2", None, (10.5, 64, 0.5), health=14.0)
    me = fighter("MCBot", None, (6.5, 64, 0.5))
    v = mob("v1", (11.5, 64, 0.5))
    assert squad.plan(waves(me, fine, mobs=[v]), "MCBot").weights == {}
    hurt = fighter("MCBot2", None, (10.5, 64, 0.5), health=5.0)
    far_mob = mob("v1", (25.5, 64, 0.5))
    assert squad.plan(waves(me, hurt, mobs=[far_mob]), "MCBot").weights == {}


def test_a_hurt_bot_does_not_peel_for_another():
    hurt = fighter("MCBot2", None, (10.5, 64, 0.5), health=5.0)
    me_hurt = fighter("MCBot", None, (6.5, 64, 0.5), health=6.0)
    fine = fighter("MCBot3", None, (30.5, 64, 0.5))
    v = mob("v1", (11.5, 64, 0.5))
    match = waves(me_hurt, hurt, fine, mobs=[v])
    assert squad.plan(match, "MCBot").weights == {}
    assert squad.plan(match, "MCBot3").weights == {"v1": squad.PEEL_WEIGHT}


def test_in_a_team_fight_the_enemy_on_a_hurt_teammate_outweighs_the_call():
    hurt = fighter("MCBot2", "red", (3.5, 64, 0.5), health=4.0)
    on_hurt = fighter("Bob", "blue", (5.5, 64, 0.5))
    called = fighter("Ann", "blue", (-4.5, 64, 0.5), health=6.0)
    plan = squad.plan(teams(ME, hurt, called, on_hurt), "MCBot", "u-Ann")
    assert plan.focus == "u-Ann"
    assert plan.weights["u-Bob"] == squad.PEEL_WEIGHT > plan.weights["u-Ann"]


# --- health the status does not carry ------------------------------------------------


def test_a_teammates_health_from_the_board_stands_in_for_the_status():
    # Live arena status rows carry no health for players (ArenaMatch participants,
    # series 20261129T003252Z and 20261129T003658Z): the peel never fired. The
    # team's board knows each bot's own health, by lower-case name.
    hurt = fighter("MCBot2", None, (10.5, 64, 0.5), health=None)
    me = fighter("MCBot", None, (6.5, 64, 0.5), health=None)
    match = waves(me, hurt, mobs=[mob("v1", (11.5, 64, 0.5))])

    assert squad.plan(match, "MCBot").weights == {}  # nothing known: nobody is hurt
    plan = squad.plan(match, "MCBot", health={"mcbot2": 5.0, "mcbot": 18.0})

    assert plan.peel == "MCBot2" and plan.weights == {"v1": squad.PEEL_WEIGHT}
    # the hurt one itself does not peel, by the same board
    assert squad.plan(match, "MCBot2", health={"mcbot2": 5.0}).weights == {}


def test_a_health_in_the_status_comes_before_the_boards():
    hurt = fighter("MCBot2", None, (10.5, 64, 0.5), health=5.0)
    me = fighter("MCBot", None, (6.5, 64, 0.5))
    match = waves(me, hurt, mobs=[mob("v1", (11.5, 64, 0.5))])

    assert squad.plan(match, "MCBot", health={"mcbot2": 20.0}).peel == "MCBot2"
    assert match["participants"][1]["health"] == 5.0  # the status is not edited


# --- a raid squad: roles, a leader, a medic --------------------------------------

WITCH = "minecraft:witch"
EVOKER = "minecraft:evoker"
RAVAGER = "minecraft:ravager"
ROLES = {"mcbot": "vanguard", "mcbot2": "striker", "mcbot3": "medic"}


def raid(*mobs, at=((0.5, 64, 0.5), (2.5, 64, 0.5), (4.5, 64, 0.5))):
    people = [
        fighter(name, None, pos, health=None)
        for name, pos in zip(("MCBot", "MCBot2", "MCBot3"), at, strict=False)
    ]
    return waves(*people, mobs=mobs)


def test_each_role_weighs_the_foes_its_kit_is_for():
    match = raid(
        mob("v1", (10.5, 64, 0.5)),
        mob("w1", (12.5, 64, 0.5), WITCH),
        mob("p1", (14.5, 64, 0.5), PILLAGER),
    )
    vanguard = squad.plan(match, "MCBot", roles=ROLES)
    striker = squad.plan(match, "MCBot2", roles=ROLES)
    medic = squad.plan(match, "MCBot3", roles=ROLES)
    assert vanguard.role == "vanguard"
    assert vanguard.weights["v1"] == squad.ROLE_WEIGHTS["vanguard"][VINDICATOR]
    assert vanguard.weights.get("w1", 1.0) == 1.0
    assert striker.weights["p1"] == squad.ROLE_WEIGHTS["striker"][PILLAGER]
    assert striker.weights["w1"] > striker.weights["p1"]  # the caster, and the call
    assert medic.weights["v1"] == squad.ROLE_WEIGHTS["medic"][VINDICATOR]
    assert medic.ranged is True and striker.ranged is False


def test_the_strikers_share_one_caster_and_keep_it_while_it_is_not_much_worse():
    near = mob("w1", (10.5, 64, 0.5), WITCH)  # 6 from the medic: on no teammate
    far = mob("w2", (8.5, 64, 12.5), WITCH)
    match = raid(near, far)
    first = squad.plan(match, "MCBot2", roles=ROLES)
    assert first.focus == "w1"
    assert first.weights["w1"] > first.weights["w2"]
    # the call stays on w2 when it was the call and w1 is not much nearer
    kept = squad.plan(raid(near, mob("w2", (10.5, 64, 2.5), WITCH)), "MCBot2",
                      "w2", roles=ROLES)  # fmt: skip
    assert kept.focus == "w2"
    # the vanguard makes the same call (it keeps it on the board) but does not chase it
    vanguard = squad.plan(match, "MCBot", roles=ROLES)
    assert vanguard.focus == "w1" and vanguard.weights.get("w1", 1.0) == 1.0


def test_the_vanguard_takes_the_foes_on_a_teammate_first():
    on_mate = mob("v1", (5.5, 64, 2.5))  # 2 blocks from the medic
    loose = mob("v2", (0.5, 64, 9.5))
    plan = squad.plan(raid(on_mate, loose), "MCBot", roles=ROLES)
    assert plan.weights["v1"] > plan.weights["v2"]


def test_stack_followers_stay_on_the_leader_and_walk_back_when_far():
    spots = ((0.5, 64, 0.5), (20.5, 64, 0.5), (3.5, 64, 0.5))
    match = raid(mob("v1", (1.5, 64, 30.5)), mob("v2", (0.5, 64, 6.5)), at=spots)
    far = squad.plan(match, "MCBot2", roles=ROLES)
    assert far.leader == "MCBot"
    assert far.walk_to == (0.5, 64.0, 0.5) and far.anchor is None
    near = squad.plan(match, "MCBot3", roles=ROLES)
    assert near.walk_to is None
    assert near.anchor == (0.5, 64.0, 0.5) and near.leash == squad.MEDIC_LEASH
    # a foe far from the leader counts as farther
    assert near.weights["v1"] < 1.0
    leader = squad.plan(match, "MCBot", roles=ROLES)
    assert leader.anchor is None and leader.walk_to is None


def test_a_follower_with_a_foe_in_its_face_fights_before_it_walks_back():
    spots = ((0.5, 64, 0.5), (20.5, 64, 0.5), (3.5, 64, 0.5))
    match = raid(mob("v1", (22.5, 64, 0.5)), at=spots)
    plan = squad.plan(match, "MCBot2", roles=ROLES)
    assert plan.walk_to is None and plan.anchor is None


def test_the_leader_is_the_strategys_then_the_first_live_vanguard():
    match = raid(mob("v1", (10.5, 64, 0.5)))
    picked = {"mode": "stack", "focus": None, "leader": "MCBot2"}
    assert squad.plan(match, "MCBot3", roles=ROLES, strategy=picked).leader == "MCBot2"
    assert squad.plan(match, "MCBot3", roles=ROLES).leader == "MCBot"
    match["participants"][0]["alive"] = False
    assert squad.plan(match, "MCBot3", roles=ROLES).leader == "MCBot2"


def test_spread_has_no_leash_and_leaves_a_claimed_foe_to_its_claimer():
    match = raid(mob("v1", (6.5, 64, 0.5)), mob("v2", (6.5, 64, 3.5)))
    spread = {"mode": "spread", "focus": None, "leader": None}
    plan = squad.plan(
        match, "MCBot3", roles=ROLES, strategy=spread, claims={"MCBot": "v1"}
    )
    assert plan.anchor is None and plan.walk_to is None
    assert plan.weights["v1"] < plan.weights["v2"]


def test_kite_keeps_everyone_at_range_around_the_leader():
    match = raid(mob("r1", (10.5, 64, 0.5), RAVAGER, health=100.0))
    kite = {"mode": "kite", "focus": None, "leader": None}
    plan = squad.plan(match, "MCBot2", roles=ROLES, strategy=kite)
    assert plan.ranged is True
    assert plan.anchor == (0.5, 64.0, 0.5) and plan.leash == squad.KITE_LEASH
    assert squad.plan(match, "MCBot", roles=ROLES, strategy=kite).ranged is True


def test_a_strategy_focus_makes_that_mob_type_everyones_first():
    match = raid(mob("v1", (6.5, 64, 0.5)), mob("e1", (16.5, 64, 0.5), EVOKER))
    focus = {"mode": "stack", "focus": EVOKER, "leader": None}
    for bot in ("MCBot", "MCBot2", "MCBot3"):
        plan = squad.plan(match, bot, roles=ROLES, strategy=focus)
        assert plan.weights["e1"] >= squad.FOCUS_WEIGHT


def test_the_medic_heals_a_hurt_teammate_in_reach_and_runs_to_one_out_of_it():
    match = raid(mob("v1", (10.5, 64, 0.5)))
    hurt = {"mcbot": 7.0, "mcbot2": 20.0, "mcbot3": 20.0}
    plan = squad.plan(match, "MCBot3", roles=ROLES, health=hurt)
    assert plan.heal == squad.Heal("MCBot", (0.5, 64.0, 0.5), "heal")
    far = raid(mob("v1", (10.5, 64, 0.5)),
               at=((0.5, 64, 0.5), (2.5, 64, 0.5), (14.5, 64, 0.5)))  # fmt: skip
    plan = squad.plan(far, "MCBot3", roles=ROLES, health=hurt)
    assert plan.heal is None and plan.walk_to == (0.5, 64.0, 0.5)
    sore = {"mcbot": 20.0, "mcbot2": 15.0}
    assert squad.plan(match, "MCBot3", roles=ROLES, health=sore).heal == squad.Heal(
        "MCBot2", (2.5, 64.0, 0.5), "regen"
    )
    assert squad.plan(match, "MCBot3", roles=ROLES, health={}).heal is None
    # only the medic throws heals; it never plans one for itself
    assert squad.plan(match, "MCBot", roles=ROLES, health=hurt).heal is None
    assert squad.plan(match, "MCBot3", roles=ROLES, health={"mcbot3": 3.0}).heal is None


def test_the_medic_heals_the_most_hurt_first():
    match = raid(mob("v1", (10.5, 64, 0.5)))
    plan = squad.plan(
        match, "MCBot3", roles=ROLES, health={"mcbot": 11.0, "mcbot2": 6.0}
    )
    assert plan.heal.mate == "MCBot2"


def test_a_raid_squad_looks_again_soon_only_while_a_teammate_may_need_it():
    match = raid(mob("v1", (10.5, 64, 0.5)))
    well = {"mcbot": 20.0, "mcbot2": 18.0, "mcbot3": 20.0}
    assert squad.plan(match, "MCBot2", roles=ROLES, health=well).urgent is False
    # one hit from death: a foe that reaches it is a peel
    low = {**well, "mcbot": squad.PEEL_HEALTH}
    for bot in ("MCBot2", "MCBot3"):
        assert squad.plan(match, bot, roles=ROLES, health=low).urgent is True
    # its own wound is the fight's heal floor, not the squad's
    assert squad.plan(match, "MCBot", roles=ROLES, health=low).urgent is False


def test_a_scratched_teammate_is_urgent_only_to_the_medic():
    # REGEN_AT is a medic's cue; a striker cuts its fight short for nothing at it
    # (raid-ladder series 20261129T063251Z, 20261129T065519Z: the squad's fights
    # were cut at 60 ticks against the solo bots' 200)
    match = raid(mob("v1", (10.5, 64, 0.5)))
    sore = {"mcbot": squad.REGEN_AT, "mcbot2": 20.0, "mcbot3": 20.0}
    assert squad.plan(match, "MCBot3", roles=ROLES, health=sore).urgent is True
    assert squad.plan(match, "MCBot2", roles=ROLES, health=sore).urgent is False
    no_medic = {"mcbot": "vanguard", "mcbot2": "striker", "mcbot3": "striker"}
    assert squad.plan(match, "MCBot3", roles=no_medic, health=sore).urgent is False


def test_a_peel_is_urgent_in_a_raid():
    on_hurt = mob("v1", (1.5, 64, 2.5))  # beside the vanguard
    hurt = {"mcbot": 8.0, "mcbot2": 20.0, "mcbot3": 20.0}
    plan = squad.plan(raid(on_hurt), "MCBot2", roles=ROLES, health=hurt)
    assert plan.peel == "MCBot" and plan.urgent is True


def test_a_squad_against_players_always_looks_again_soon():
    match = teams(
        fighter("MCBot", "red", (0.5, 64, 0.5)),
        fighter("MCBot2", "red", (2.5, 64, 0.5)),
        fighter("Ann", "blue", (10.5, 64, 0.5)),
    )
    assert squad.plan(match, "MCBot").urgent is True


def test_a_lone_bot_or_a_squad_with_no_roles_keeps_the_old_rules():
    alone = waves(fighter("MCBot", None, (0.5, 64, 0.5), health=None),
                  mobs=[mob("v1", (6.5, 64, 0.5))])  # fmt: skip
    assert squad.plan(alone, "MCBot", roles=ROLES) == squad.NO_PLAN
    match = raid(mob("v1", (10.5, 64, 0.5)))
    plain = squad.plan(match, "MCBot2")
    assert plain.role is None and plain.anchor is None and plain.weights == {}
