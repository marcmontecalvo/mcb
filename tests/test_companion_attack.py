"""An owner-commanded attack: who the target is and what ends it (pure rules)."""

import pytest

from mclab import companion_attack as attack

ZOMBIE = "minecraft:zombie"
PLAYER = "minecraft:player"
BOT = "MCBot"
OVERWORLD = "minecraft:overworld"


def entity(kind, uuid, pos, name=None):
    row = {"type": kind, "uuid": uuid, "position": list(pos)}
    if name:
        row["name"] = name
    return row


def person(name, mode="survival", *, dimension=OVERWORLD, invulnerable=False, pos=None):
    return {
        "name": name,
        "uuid": f"u-{name}",
        "position": list(pos or (30.5, 64.0, 0.5)),
        "dimension": dimension,
        "mode": mode,
        "invulnerable": invulnerable,
        "fake": name == BOT,
    }


def state(*entities, at=(0.5, 64.0, 0.5)):
    return {"body": {"position": list(at)}, "visible_entities": list(entities)}


def roster(*others):
    return [person(BOT, pos=(0.5, 64.0, 0.5)), *others]


# --- a player --------------------------------------------------------------------


def test_a_visible_player_is_found_by_name_ignoring_case():
    seen = entity(PLAYER, "u-1", (5.5, 64.0, 0.5), name="FlamingChicken")
    online = roster(person("FlamingChicken"))
    found = attack.find({"player": "flamingchicken"}, state(seen), online, BOT)
    assert found == attack.Victim(
        uuid="u-1", type=PLAYER, position=(5.5, 64.0, 0.5), name="FlamingChicken"
    )
    assert found.seen


def test_a_player_out_of_sight_is_found_where_the_roster_has_them():
    found = attack.find({"player": "Alex"}, state(), roster(person("Alex")), BOT)
    assert isinstance(found, attack.Victim) and not found.seen
    assert found.uuid is None and found.position == (30.5, 64.0, 0.5)


def test_a_player_who_logged_out_is_lost():
    assert attack.find({"player": "Alex"}, state(), roster(person("Steve")), BOT) == (
        attack.LOST
    )


def test_a_player_in_another_dimension_is_lost():
    nether = person("Alex", dimension="minecraft:the_nether")
    assert attack.find({"player": "Alex"}, state(), roster(nether), BOT) == attack.LOST


@pytest.mark.parametrize(
    "other",
    [
        person("Alex", "creative"),
        person("Alex", "spectator"),
        person("Alex", invulnerable=True),
    ],
)
def test_a_player_who_cannot_be_hurt_ends_the_attack(other):
    seen = entity(PLAYER, "u-1", (5.5, 64.0, 0.5), name="Alex")
    assert attack.find({"player": "Alex"}, state(seen), roster(other), BOT) == (
        attack.INVULNERABLE
    )


def test_without_a_roster_a_seen_player_is_fought_and_an_unseen_one_is_lost():
    seen = entity(PLAYER, "u-1", (5.5, 64.0, 0.5), name="Alex")
    found = attack.find({"player": "Alex"}, state(seen), None, BOT)
    assert isinstance(found, attack.Victim)
    assert attack.find({"player": "Alex"}, state(), None, BOT) == attack.LOST


def test_the_bot_is_never_its_own_target():
    me = entity(PLAYER, "u-0", (0.5, 64.0, 0.5), name=BOT)
    assert attack.find({"player": BOT.lower()}, state(me), roster(), BOT) == attack.LOST


# --- a mob and the nearest hostile -----------------------------------------------


def test_a_mob_is_the_nearest_of_its_type():
    far = entity(ZOMBIE, "z-far", (20.5, 64.0, 0.5))
    near = entity(ZOMBIE, "z-near", (4.5, 64.0, 0.5))
    other = entity("minecraft:cow", "c", (1.5, 64.0, 0.5))
    found = attack.find({"mob": ZOMBIE}, state(far, near, other), None, BOT)
    assert found.uuid == "z-near" and found.type == ZOMBIE


def test_no_mob_of_the_type_in_sight_is_lost():
    cow = entity("minecraft:cow", "c", (1.5, 64.0, 0.5))
    assert attack.find({"mob": ZOMBIE}, state(cow), None, BOT) == attack.LOST


def test_the_nearest_hostile_skips_animals_players_and_what_is_never_engaged():
    cow = entity("minecraft:cow", "c", (1.0, 64.0, 0.5))
    friend = entity(PLAYER, "p", (2.0, 64.0, 0.5), name="Alex")
    warden = entity("minecraft:warden", "w", (3.0, 64.0, 0.5))
    zombie = entity(ZOMBIE, "z", (9.5, 64.0, 0.5))
    found = attack.find(
        {"nearest_hostile": True}, state(cow, friend, warden, zombie), None, BOT
    )
    assert found.uuid == "z"
    assert attack.find({"nearest_hostile": True}, state(cow, friend), None, BOT) == (
        attack.LOST
    )


def test_a_chosen_target_is_followed_by_its_uuid():
    near = entity(ZOMBIE, "z-near", (4.5, 64.0, 0.5))
    far = entity(ZOMBIE, "z-far", (20.5, 64.0, 0.5))
    found = attack.find({"mob": ZOMBIE}, state(near, far), None, BOT, chosen="z-far")
    assert found.uuid == "z-far"
    assert attack.find({"mob": ZOMBIE}, state(near), None, BOT, chosen="z-far") == (
        attack.LOST
    )


# --- the running tally -----------------------------------------------------------


def test_the_tally_adds_each_fight_and_reports_the_job():
    tally = attack.Tally()
    tally.add({"kills": 1, "hits": 3, "damage": 6.0, "crits": 1, "ticks": 40})
    tally.add({"hits": 2, "damage": 4.5, "ticks": 20})
    tally.add({})
    assert tally.result("killed", "Alex") == {
        "outcome": "killed",
        "target": "Alex",
        "kills": 1,
        "hits": 5,
        "damage": 10.5,
        "crits": 1,
        "fights": 3,
    }


def test_a_tally_belongs_to_one_job():
    tally = attack.Tally(job="j-1")
    tally.add({"hits": 1})
    assert attack.Tally.for_job(tally, "j-1") is tally
    fresh = attack.Tally.for_job(tally, "j-2")
    assert fresh is not tally and fresh.hits == 0 and fresh.job == "j-2"
    assert attack.Tally.for_job(None, None).job is None


# --- an arena hunt: every wave mob, wherever it is in the bounds ----------------------


def wave_mob(uuid, pos, kind="minecraft:ravager", health=100.0):
    return {"uuid": uuid, "type": kind, "position": list(pos), "health": health}


def match(*mobs, state="running", next_wave=0, **extra):
    return {
        "name": "vault",
        "match": {"mode": "waves", "state": state, "wave_index": 0, "waves": 3,
                  "next_wave_in_ticks": next_wave, "wave_mobs": list(mobs), **extra},
    }  # fmt: skip


def test_a_hunt_takes_the_nearest_wave_mob_however_far_it_is():
    far, near = wave_mob("r1", (60.5, 64, 0.5)), wave_mob("r2", (40.5, 64, 0.5))
    found = attack.hunt(match(far, near), state(), None)
    assert (found.uuid, found.type, found.position) == (
        "r2",
        "minecraft:ravager",
        (40.5, 64.0, 0.5),
    )
    assert not found.seen  # 40 blocks off: out of sight, so the job walks to it


def test_a_hunt_sees_a_wave_mob_the_body_sees():
    mob = wave_mob("r1", (6.5, 64, 0.5))
    seen = state(entity("minecraft:ravager", "r1", (6.4, 64, 0.5)))
    found = attack.hunt(match(mob), seen, None)
    assert found.seen and found.position == (6.4, 64.0, 0.5)  # the body's own sight


def test_a_hunt_keeps_its_mob_while_it_lives_then_takes_the_next_nearest():
    a, b = wave_mob("a", (5.5, 64, 0.5)), wave_mob("b", (9.5, 64, 0.5))
    assert attack.hunt(match(a, b), state(), "b").uuid == "b"
    assert attack.hunt(match(a), state(), "b").uuid == "a"


PILLAGER, WITCH, EVOKER = (f"minecraft:{k}" for k in ("pillager", "witch", "evoker"))


def test_a_hunt_goes_for_the_casters_first():
    # Vault raid 20261124T044539Z: three deaths in wave 4, sniping the nearest pillager
    # while two witches' harming and poison (100 of the damage) and an evoker's vexes
    # and fangs went on.
    pillager = wave_mob("p", (8.5, 64, 0.5), PILLAGER)
    witch = wave_mob("w", (12.5, 64, 0.5), WITCH)
    evoker = wave_mob("e", (-15.5, 64, 0.5), EVOKER)
    assert attack.hunt(match(pillager, witch), state(), None).uuid == "w"
    assert attack.hunt(match(pillager, evoker), state(), None).uuid == "e"


def test_a_brute_already_on_the_bot_comes_before_a_far_caster():
    vindicator = wave_mob("v", (2.5, 64, 0.5), "minecraft:vindicator")
    evoker = wave_mob("e", (-15.5, 64, 0.5), EVOKER)
    assert attack.hunt(match(vindicator, evoker), state(), None).uuid == "v"


def test_a_chosen_mob_gives_way_only_to_a_worse_threat_nearer_by_its_weight():
    pillager = wave_mob("p", (8.5, 64, 0.5), PILLAGER)
    witch = wave_mob("w", (12.5, 64, 0.5), WITCH)
    assert attack.hunt(match(pillager, witch), state(), "p").uuid == "w"
    near = wave_mob("p2", (4.5, 64, 0.5), PILLAGER)
    assert attack.hunt(match(near, witch), state(), "w").uuid == "w"  # kept


def test_a_brute_in_the_bots_face_takes_the_fight_from_the_caster_being_shot():
    # Raid series 20261128T214146Z: six of nine deaths were a bot shooting an evoker
    # (chosen, and kept until dead) with a vindicator hitting it from a block away.
    evoker = wave_mob("e", (5.5, 64, 0.5), EVOKER)
    brute = wave_mob("v", (2.0, 64, 0.5), "minecraft:vindicator")
    assert attack.hunt(match(evoker, brute), state(), "e").uuid == "v"
    ravager = wave_mob("r", (-2.0, 64, 0.5), "minecraft:ravager")
    assert attack.hunt(match(evoker, ravager), state(), "e").uuid == "r"
    # the nearest of two in its face
    assert attack.hunt(match(evoker, ravager, brute), state(), "e").uuid == "v"


def test_a_mob_that_is_not_yet_in_the_bots_face_leaves_the_caster_to_be_shot():
    evoker = wave_mob("e", (5.5, 64, 0.5), EVOKER)
    coming = wave_mob("v", (4.5, 64, 0.5), "minecraft:vindicator")
    assert attack.hunt(match(evoker, coming), state(), "e").uuid == "e"


def test_an_archer_beside_the_bot_does_not_take_the_fight_from_the_caster():
    # it shoots as well from 10 blocks: nothing is gained by turning on it first
    evoker = wave_mob("e", (5.5, 64, 0.5), EVOKER)
    archer = wave_mob("p", (2.0, 64, 0.5), PILLAGER)
    assert attack.hunt(match(evoker, archer), state(), "e").uuid == "e"


def test_the_mob_being_fought_in_reach_is_not_left_for_another_as_near():
    first = wave_mob("v1", (2.5, 64, 0.5), "minecraft:vindicator")
    second = wave_mob("v2", (-1.5, 64, 0.5), "minecraft:vindicator")
    assert attack.hunt(match(first, second), state(), "v1").uuid == "v1"


def test_a_hunt_waits_between_waves_and_ends_with_the_match():
    assert attack.hunt(match(next_wave=80), state(), None) == attack.WAITING
    assert attack.hunt(match(state="won"), state(), None) == "won"
    assert attack.hunt(match(state="lost"), state(), None) == "lost"
    assert attack.hunt(match(state="stopped"), state(), None) == "stopped"
    assert attack.hunt({"name": "vault"}, state(), None) == attack.NO_MATCH
    odd = match()
    odd["match"]["mode"] = "tag"
    assert attack.hunt(odd, state(), None) == attack.NO_MATCH


def fighter(name, team, pos, alive=True):
    return {"uuid": f"u-{name}", "name": name, "team": team, "alive": alive,
            "position": list(pos)}  # fmt: skip


def contest(*people, mobs=(), mode="teams"):
    status = match(*mobs, participants=list(people))
    status["match"]["mode"] = mode
    return status


def test_a_team_match_hunts_the_nearest_live_enemy_never_a_teammate():
    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    mate = fighter("Ann", "red", (2.5, 64, 0.5))
    far = fighter("Bob", "blue", (30.5, 64, 0.5))
    near = fighter("Cat", "blue", (10.5, 64, 0.5))
    dead = fighter("Dan", "blue", (3.5, 64, 0.5), alive=False)
    found = attack.hunt(contest(me, mate, far, near, dead), state(), None, "MCBot")
    assert (found.uuid, found.type, found.name) == ("u-Cat", PLAYER, "Cat")
    assert not found.seen


def test_a_team_match_with_waves_weighs_enemies_and_mobs_together():
    me = fighter("mcbot", "red", (0.5, 64, 0.5))  # names match in any case
    enemy = fighter("Bob", "blue", (20.5, 64, 0.5))
    mob = wave_mob("z", (5.5, 64, 0.5), "minecraft:zombie")
    match = contest(me, enemy, mobs=[mob])
    assert attack.hunt(match, state(), None, "MCBot").uuid == "z"
    seen = state(entity(PLAYER, "u-Bob", (19.5, 64, 0.5), name="Bob"))
    found = attack.hunt(contest(me, enemy), seen, None, "MCBot")
    assert found.seen and found.position == (19.5, 64.0, 0.5)


def test_a_race_or_a_bot_outside_the_teams_hunts_only_wave_mobs():
    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    rival = fighter("Bob", "blue", (2.5, 64, 0.5))
    mob = wave_mob("z", (30.5, 64, 0.5), "minecraft:zombie")
    race = contest(me, rival, mobs=[mob], mode="race")
    assert attack.hunt(race, state(), None, "MCBot").uuid == "z"
    assert attack.hunt(contest(rival, mobs=[mob]), state(), None, "MCBot").uuid == "z"
    mate = fighter("Ann", "red", (1.5, 64, 1.5))
    assert attack.hunt(contest(me, mate), state(), None, "MCBot") == attack.WAITING


def test_the_foes_of_a_match_are_its_wave_mobs_and_live_enemies():
    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    enemy = fighter("Bob", "blue", (9.5, 64, 0.5))
    offline = {"uuid": "x", "name": "Eve", "team": "blue", "alive": True}
    mob = wave_mob("z", (5.5, 64, 0.5), "minecraft:zombie")
    rows = attack.foes(contest(me, enemy, offline, mobs=[mob])["match"], "MCBot")
    assert [r["uuid"] for r in rows] == ["z", "u-Bob"]
    assert rows[1]["type"] == PLAYER and rows[1]["name"] == "Bob"
    assert attack.foes({"mode": "waves", "wave_mobs": [mob]}, "MCBot") == [mob]


def test_the_arena_here_is_the_one_whose_bounds_hold_the_bot():
    def summary(name, lo, hi, match_state="running"):
        return {"name": name, "dimension": OVERWORLD, "match_state": match_state,
                "bounds": {"min": list(lo), "max": list(hi)}}  # fmt: skip

    listing = {"arenas": [summary("duel", (100, 60, 100), (132, 72, 138)),
                          summary("vault", (-20, 60, -20), (20, 74, 26))]}  # fmt: skip
    assert attack.arena_here(listing, (0.5, 64.0, 0.5)) == "vault"
    assert attack.arena_here(listing, (20.9, 64.0, 0.5)) == "vault"  # the max cell
    assert attack.arena_here(listing, (21.5, 64.0, 0.5)) is None
    assert attack.arena_here({"arenas": []}, (0.5, 64.0, 0.5)) is None


# --- two enemy players: commit to one, leave it only for a clear reason ---------------
# Live series 20261124T164259Z: the dad and son on red against the bot. The bot held the
# one it first picked for the whole match (a kiter it never reached) while the other, 4
# to 9 blocks off, did the damage; nothing in the pick could ever say "leave it".


def duo(ann, bob, held_pick=None, *, held=None, stuck=frozenset(), me=(0.5, 64, 0.5)):
    """A teams match with the bot on blue and Ann and Bob on red, ``ann`` and ``bob``
    blocks off along the x axis; the foe found, by uuid."""
    people = [
        fighter("MCBot", "blue", me),
        fighter("Ann", "red", (me[0] + ann, 64, 0.5)),
        fighter("Bob", "red", (me[0] - bob, 64, 0.5)),
    ]
    found = attack.hunt(
        contest(*people), state(at=me), held_pick, "MCBot", held=held, stuck=stuck
    )
    return found.uuid


def test_with_nothing_chosen_the_nearer_enemy_is_picked():
    assert duo(10, 14) == "u-Ann" and duo(14, 10) == "u-Bob"


def test_a_slightly_nearer_enemy_does_not_take_the_target():
    assert duo(12, 10, "u-Ann", held=200) == "u-Ann"
    assert duo(10, 12, "u-Bob", held=200) == "u-Bob"


def test_the_pick_does_not_flip_flop_as_the_nearer_enemy_changes_every_look():
    chosen = "u-Ann"
    for look in range(40):  # two players circling: first one nearer, then the other
        ann, bob = (9.0, 11.0) if look % 2 else (11.0, 9.0)
        chosen = duo(ann, bob, chosen, held=look * 60)
    assert chosen == "u-Ann"


def test_an_enemy_pressing_in_comes_before_a_chosen_one_further_than_keep_far():
    # the same rule as the fight op's for a hostile mob: the one in the body's face
    assert duo(14, 3.5, "u-Ann", held=0) == "u-Bob"
    assert duo(14, 5.5, "u-Ann", held=0) == "u-Ann"  # near, not yet pressing
    assert duo(5.0, 3.5, "u-Ann", held=0) == "u-Ann"  # the chosen one is close too


def test_a_much_nearer_enemy_takes_the_target_after_the_hold():
    assert duo(20, 8, "u-Ann", held=attack.HOLD_TICKS) == "u-Bob"
    assert duo(20, 11, "u-Ann", held=attack.HOLD_TICKS) == "u-Ann"  # not twice as near


def test_a_target_just_picked_is_held_for_a_while():
    assert duo(20, 8, "u-Ann", held=attack.HOLD_TICKS - 1) == "u-Ann"
    assert duo(20, 8, "u-Ann", held=None) == "u-Bob"  # no record of the pick: free


def test_a_chosen_enemy_the_bot_cannot_get_at_is_left_for_the_other():
    assert duo(20, 40, "u-Ann", held=0, stuck={"u-Ann"}) == "u-Bob"
    # both out of reach: stay with the one it has rather than swap between them
    assert duo(20, 40, "u-Ann", held=0, stuck={"u-Ann", "u-Bob"}) == "u-Ann"


def test_a_blocked_enemy_is_not_taken_for_being_much_nearer():
    assert duo(20, 8, "u-Ann", held=attack.HOLD_TICKS, stuck={"u-Bob"}) == "u-Ann"


def test_the_chosen_enemy_dying_hands_over_to_the_other_at_once():
    people = [
        fighter("MCBot", "blue", (0.5, 64, 0.5)),
        fighter("Ann", "red", (9.5, 64, 0.5), alive=False),
        fighter("Bob", "red", (-30.5, 64, 0.5)),
    ]
    found = attack.hunt(contest(*people), state(), "u-Ann", "MCBot", held=0)
    assert found.uuid == "u-Bob"


def test_wave_mobs_keep_the_old_rule_only_a_worse_threat_displaces_the_chosen():
    far = wave_mob("z1", (20.5, 64, 0.5), ZOMBIE)
    near = wave_mob("z2", (6.5, 64, 0.5), ZOMBIE)
    kept = attack.hunt(match(far, near), state(), "z1", held=attack.HOLD_TICKS)
    assert kept.uuid == "z1"


def test_another_bot_is_a_foe_on_the_other_team_and_never_on_mine():
    # Several bots play one match: each reads the same roster with its own name, so a
    # bot is a foe of exactly the bots across the teams, and a teammate of the rest.
    first = fighter("MCBot", "red", (0.5, 64, 0.5))
    mate = fighter("MCBot2", "red", (1.5, 64, 0.5))
    rival = fighter("MCBot3", "blue", (12.5, 64, 0.5))
    match = contest(first, mate, rival)["match"]
    assert [r["name"] for r in attack.foes(match, "MCBot")] == ["MCBot3"]
    assert [r["name"] for r in attack.foes(match, "MCBot2")] == ["MCBot3"]
    assert sorted(r["name"] for r in attack.foes(match, "MCBot3")) == [
        "MCBot",
        "MCBot2",
    ]
    found = attack.hunt(contest(first, mate, rival), state(), None, "mcbot2")
    assert (found.uuid, found.name) == ("u-MCBot3", "MCBot3")


def test_allied_team_mobs_are_excluded_while_enemy_team_mobs_and_wave_mobs_are_foes():
    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    ally_mob = {
        "uuid": "ally-1",
        "team": "red",
        "type": "minecraft:skeleton",
        "position": [1.5, 64.0, 0.5],
        "health": 20.0,
    }
    enemy_mob = {
        "uuid": "enemy-1",
        "team": "blue",
        "type": "minecraft:zombie",
        "position": [6.5, 64.0, 0.5],
        "health": 20.0,
    }
    wave = wave_mob("wave-1", (15.5, 64, 0.5), "minecraft:pillager")
    status = contest(me, mobs=[wave])
    status["match"]["team_mobs"] = [ally_mob, enemy_mob]
    rows = attack.foes(status["match"], "MCBot")
    assert [r["uuid"] for r in rows] == ["wave-1", "enemy-1"]
    found = attack.hunt(status, state(), None, "MCBot")
    assert found.uuid == "enemy-1" and found.type == "minecraft:zombie"


# --- team-aware tactical directives --------------------------------------------------


# A called target weighs like a caster: its distance is divided by FOCUS_WEIGHT. It is
# never a hard override. Live series 20261128T223508Z: both red bots were told to focus
# MCBot4 and walked past MCBot3, who killed all six of them without taking a point of
# damage.


def trio(bob, carl, chosen=None, *, held=None, stuck=frozenset(), **steer):
    """The bot on red against Bob and Carl on blue, ``bob`` and ``carl`` blocks off
    on either side of it; the foe found, by uuid."""
    people = [
        fighter("MCBot", "red", (0.5, 64, 0.5)),
        fighter("Bob", "blue", (0.5 + bob, 64, 0.5)),
        fighter("Carl", "blue", (0.5 - carl, 64, 0.5)),
    ]
    found = attack.hunt(
        contest(*people), state(), chosen, "MCBot", held=held, stuck=stuck, **steer
    )
    return found.uuid


def focus_on(target):
    from mclab.companion_team import TacticDirective

    return TacticDirective(mode="focus", target=target)


def test_a_called_target_is_taken_from_further_off_than_the_nearer_enemy():
    carl = focus_on("carl")
    assert trio(8, 16, directive=carl) == "u-Carl"
    # the call displaces the foe already chosen, at once
    assert trio(8, 16, "u-Bob", held=0, directive=carl) == "u-Carl"
    assert trio(8, 16) == "u-Bob"  # no call: the nearer


def test_a_call_is_a_weight_not_an_order_to_cross_the_arena():
    assert trio(7, 30, directive=focus_on("carl")) == "u-Bob"
    # ... but the called one already being fought is not dropped for a nearer enemy
    assert trio(7, 30, "u-Carl", held=200, directive=focus_on("carl")) == "u-Carl"


def test_a_call_never_turns_the_bots_back_on_an_enemy_in_its_face():
    carl = focus_on("carl")
    assert trio(3.5, 14, directive=carl) == "u-Bob"
    assert trio(3.5, 14, "u-Carl", held=0, directive=carl) == "u-Bob"
    # a brawl, the called one in reach too: the call holds
    assert trio(3.5, 5.5, directive=carl) == "u-Carl"


def test_a_called_target_the_bot_cannot_get_at_is_weighed_like_any_other():
    carl = focus_on("carl")
    assert trio(8, 12, directive=carl, stuck={"u-Carl"}) == "u-Bob"


def test_a_call_for_a_mob_type_weighs_every_mob_of_it():
    z = wave_mob("z1", (8.5, 64, 0.5), ZOMBIE)
    near_z = wave_mob("z1", (4.5, 64, 0.5), ZOMBIE)
    p = wave_mob("p1", (16.5, 64, 0.5), PILLAGER)
    p2 = wave_mob("p2", (26.5, 64, 0.5), PILLAGER)
    pillager = focus_on("pillager")
    assert attack.hunt(match(z, p2, p), state(), "z1", directive=pillager).uuid == "p1"
    assert attack.hunt(match(near_z, p), state(), None, directive=pillager).uuid == "z1"


def test_a_call_for_nobody_alive_changes_nothing():
    assert trio(4, 22, directive=focus_on("Nobody")) == "u-Bob"


def test_squad_weights_steer_the_pick_as_a_call_does():
    assert trio(8, 14, weights={"u-Carl": 2.0}) == "u-Carl"
    assert trio(8, 14, "u-Bob", held=0, weights={"u-Carl": 2.0}) == "u-Carl"
    assert trio(8, 20, weights={"u-Carl": 2.0}) == "u-Bob"  # 20 / 2 is not nearer
    assert trio(3.5, 14, weights={"u-Carl": 2.0}) == "u-Bob"  # in the bot's face
    assert trio(8, 14, weights={}) == trio(8, 14, weights=None) == "u-Bob"


def test_a_squad_weight_under_one_pushes_a_foe_back():
    # a foe far from the squad's leader (companion_squad.FAR_WEIGHT) or already
    # claimed under spread counts as farther: 8 / 0.5 is farther than 14
    assert trio(8, 14, weights={"u-Bob": 0.5}) == "u-Carl"
    assert trio(8, 20, weights={"u-Bob": 0.5}) == "u-Bob"
    assert trio(3.5, 14, weights={"u-Bob": 0.25}) == "u-Bob"  # in the bot's face


def test_an_order_still_calls_a_foe_the_squad_weighs_down():
    assert trio(10, 11, directive=focus_on("carl"), weights={"u-Carl": 0.5}) == "u-Carl"


def test_squad_weights_stack_on_a_casters_threat():
    witch = wave_mob("w1", (20.5, 64, 0.5), "minecraft:witch")
    v1 = wave_mob("v1", (5.5, 64, 0.5), "minecraft:vindicator")
    v2 = wave_mob("v2", (9.5, 64, 0.5), "minecraft:vindicator")
    status = match(witch, v1, v2)
    assert attack.hunt(status, state(), None).uuid == "v1"
    # the peel: the vindicator on a hurt teammate, before the nearer one
    assert attack.hunt(status, state(), "v1", weights={"v2": 3.0}).uuid == "v2"


def test_an_order_names_the_stronger_weight_than_the_squads_call():
    # the squad calls Bob, the order says Carl: an order outweighs the squad's rule
    assert attack.FOCUS_WEIGHT > 2.0
    assert trio(10, 11, directive=focus_on("carl"), weights={"u-Bob": 2.0}) == "u-Carl"


def test_protect_directive_targets_foe_nearest_to_ally():
    from mclab.companion_team import TacticDirective

    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    ann = fighter("Ann", "red", (20.5, 64, 0.5))
    near_me = fighter("Bob", "blue", (8.5, 64, 0.5))
    on_ann = fighter("Carl", "blue", (21.5, 64, 0.5))
    status = contest(me, ann, near_me, on_ann)

    protect = TacticDirective(mode="protect", ally="Ann")
    found = attack.hunt(status, state(), "u-Bob", "MCBot", directive=protect)
    assert found.uuid == "u-Carl"


def test_no_order_turns_the_bots_back_on_an_enemy_in_its_face():
    from mclab.companion_team import TacticDirective

    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    ann = fighter("Ann", "red", (20.5, 64, 0.5))
    pressing = fighter("Bob", "blue", (3.5, 64, 0.5))
    on_ann = fighter("Carl", "blue", (21.5, 64, 0.5))
    status = contest(me, ann, pressing, on_ann)

    for order in (
        TacticDirective(mode="protect", ally="Ann"),
        TacticDirective(mode="hold", position=(24, 64, 0)),
        TacticDirective(mode="flank", target="Carl"),
        TacticDirective(mode="split"),
    ):
        found = attack.hunt(
            status, state(), None, "MCBot", directive=order, team_claims={"X": "u-Bob"}
        )
        assert found.uuid == "u-Bob", order.mode


def test_split_directive_spreads_bots_across_unclaimed_foes():
    from mclab.companion_team import TacticDirective

    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    bob = fighter("Bob", "blue", (8.5, 64, 0.5))
    carl = fighter("Carl", "blue", (11.5, 64, 0.5))
    status = contest(me, bob, carl)

    split = TacticDirective(mode="split")
    # Without claims, nearest (Bob) wins; when MCBot2 claims Bob, MCBot switches to Carl
    assert attack.hunt(status, state(), None, "MCBot", directive=split).uuid == "u-Bob"
    found = attack.hunt(
        status,
        state(),
        "u-Bob",
        "MCBot",
        directive=split,
        team_claims={"MCBot2": "u-Bob"},
    )
    assert found.uuid == "u-Carl"


def test_hold_directive_prefers_foes_near_anchor():
    from mclab.companion_team import TacticDirective

    me = fighter("MCBot", "red", (0.5, 64, 0.5))
    near_me = fighter("Bob", "blue", (8.5, 64, 0.5))
    at_anchor = fighter("Carl", "blue", (25.5, 64, 0.5))
    status = contest(me, near_me, at_anchor)

    hold = TacticDirective(mode="hold", position=(24, 64, 0))
    found = attack.hunt(status, state(), None, "MCBot", directive=hold)
    assert found.uuid == "u-Carl"


def test_flank_goal_positions_off_angle_from_teammates():
    goal = attack.flank_goal(
        target_pos=(10.5, 64.0, 0.5),
        here=(0.5, 64.0, 2.5),
        ally_positions=[(4.5, 64.0, 0.5)],
        offset=5.0,
    )
    assert goal is not None
    # Ally is west of target (-x); flank goal should be east/side of target
    assert goal[0] >= 10
