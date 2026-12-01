"""The session's attack job: find the target, close in, fight, find it again (fakes)."""

import pytest
from test_companion_session import (  # noqa: F401 - fixtures
    SWORD,
    ZOMBIE,
    _day_row,
    _logged,
    _mob,
    _sword,
    guard,
    make,
)

from mclab import companion_session as cs
from mclab.build_runner import Result
from mclab.companion_defense import Action
from mclab.companion_intents import Actor
from mclab.companion_session import PLAYER

OWNER = Actor("chat", name="Marc", uuid="u-owner")
BOW = "minecraft:bow"
ARROW = "minecraft:arrow"
ROSTER_BOT = {"name": "MCBot", "dimension": "minecraft:overworld", "mode": "survival"}


def _person(name, mode="survival", **extra):
    return {
        "name": name,
        "uuid": f"u-{name}",
        "position": [40.5, 64.0, 0.5],
        "dimension": "minecraft:overworld",
        "mode": mode,
        "invulnerable": False,
        **extra,
    }


def _stack(item, count=1):
    return {"slot": 0, "item": item, "count": count}


def _foe(name="Alex", pos=(5.5, 64.0, 0.5)):
    return {"type": PLAYER, "name": name, "uuid": f"u-{name}", "position": list(pos)}


def _order(weapon=None, **target):
    return {"target": target, "weapon": weapon, "when": "now"}


def _look(bridge, *entities, health=20.0, inv=(), tick=10, **body):
    """The next observation the attack loop reads (``body``: more fields, food...)."""
    row = _day_row(*entities, health=health, inv=inv, tick=tick)
    row["body"].update(body)
    bridge.rows.append(row)


def _online(bridge, *people):
    bridge.players.append({"players": [ROSTER_BOT, *people]})


@pytest.fixture
def fighter(guard):  # noqa: F811
    session, bridge, _ = guard()
    session.reported = []
    return session, bridge


def _attack(session, weapon=None, **target):
    return session.attack(
        _order(weapon, **target), OWNER, lambda **kw: session.reported.append(kw)
    )


def test_attack_a_player_fights_them_commanded_with_the_weapon_that_suits(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [
        Result(True, None, {"kills": 1, "killed": True, "hits": 4, "damage": 18.0,
                            "crits": 2, "ticks": 50})
    ]  # fmt: skip
    result = _attack(session, player="Alex")
    assert result == {
        "outcome": "killed", "target": "Alex", "kills": 1, "hits": 4, "damage": 18.0,
        "crits": 2, "fights": 1,
    }  # fmt: skip
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["entity"] == "u-Alex" and fields["allow_player"] is True
    assert fields["weapon"] == SWORD and fields["tactic"]["style"] == "melee"
    assert fields["floor"] == session.defense_policy.floor_health
    assert fields["max_ticks"] == cs.PLAYER_LOOK_TICKS  # a player runs: look often
    assert fields.get("anchor") is None
    assert fields["radius"] >= 8  # the target is 5 blocks away: all of it in reach


def test_attack_throws_a_loyalty_trident_as_the_defence_would(fighter):
    session, bridge = fighter
    trident = {**_stack("minecraft:trident"), "enchantments": {"minecraft:loyalty": 3}}
    rows = [trident, {**_stack(SWORD), "slot": 1}]
    skeleton = _mob("s1", (12.5, 64.0, 0.5), "minecraft:skeleton")
    _look(bridge, skeleton, inv=rows)
    _look(bridge, skeleton, inv=rows)
    kill = Result(True, None, {"kills": 1, "killed": True, "hits": 1})
    session.body.fights = [kill, kill]
    assert _attack(session, mob="minecraft:skeleton")["outcome"] == "killed"
    named = _attack(session, "minecraft:trident", mob="minecraft:skeleton")
    assert named["outcome"] == "killed"
    fights = _logged(session.body, "fight")
    assert [f["tactic"]["style"] for _, f in fights] == ["throw", "throw"]


RAVAGER = "minecraft:ravager"


def _match(*mobs, state="running", next_wave=0, cleared=0):
    """An arena_status reply for the vault's waves match; a mob is (uuid, position)
    or (uuid, position, type[, velocity]), a ravager when no type is given."""
    rows = [{"uuid": m[0], "type": m[2] if len(m) > 2 else RAVAGER,
             "position": list(m[1]), "health": 100.0} for m in mobs]  # fmt: skip
    for row, m in zip(rows, mobs, strict=True):
        if len(m) > 3:
            row["velocity"] = list(m[3])
    data = {"name": "vault", "match_state": state,
            "match": {"mode": "waves", "state": state, "wave_index": cleared,
                      "waves": 2, "next_wave_in_ticks": next_wave, "killed": cleared,
                      "wave_mobs": rows}}  # fmt: skip
    return Result(True, None, data)


def _arena(session, *replies, listing=None):
    """The body answers arena_status with ``replies`` in turn (and arena_list)."""
    queue = list(replies)
    session.body.arena_status = lambda name: (
        session.body.log.append(("arena_status", name)) or queue.pop(0)
    )
    session.body.arena_list = lambda: Result(True, None, listing or {"arenas": []})


def test_an_arena_hunt_finds_every_wave_mob_wherever_it_is_and_ends_with_the_match(
    fighter,
):
    session, bridge = fighter
    far, near = ("r1", (40.5, 64.0, 0.5)), ("r1", (6.5, 64.0, 0.5))
    _arena(session, _match(far), _match(near), _match(next_wave=60, cleared=1),
           _match(state="won", cleared=2))  # fmt: skip
    _look(bridge, inv=_sword())  # 40 blocks off: out of sight, walk to it
    _look(bridge, {"type": RAVAGER, "uuid": "r1", "position": list(near[1])},
          inv=_sword())  # fmt: skip
    _look(bridge, inv=_sword())  # between waves: wait
    _look(bridge, inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 9})]

    result = _attack(session, arena="vault")

    assert result["outcome"] == "won" and result["target"] == "vault"
    assert (result["kills"], result["hits"], result["fights"]) == (1, 9, 1)
    assert result["waves_cleared"] == 2
    walks = [e for e in session.body.log if e[0] == "walk_to"]
    assert walks and walks[0][1][0] == 40  # toward the far ravager, whatever the range
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["entity"] == "r1" and not fields["allow_player"]
    assert fields["floor"] == 0  # the match is lost only by dying: no retreat from it
    assert fields["tactic"]["style"] != "avoid"


def test_an_arena_hunt_fights_a_wave_mob_in_reach_the_short_sensor_misses(fighter):
    """A pillager shoots from 15 blocks: past the body's 8-block entity sensor, but
    the arena's status places it this look and the fight op tracks it by uuid. A
    walk to where it stood would only be shot at all the way (the rung-1 deaths)."""
    session, bridge = fighter
    pillager = ("p1", (15.5, 64.0, 0.5))
    _arena(session, _match(pillager), _match(state="won", cleared=2))
    _look(bridge, inv=_sword())  # not in visible_entities
    _look(bridge, inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 3})]

    result = _attack(session, arena="vault")

    assert result["outcome"] == "won"
    assert not [e for e in session.body.log if e[0] in ("walk_far", "walk_to")]
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["entity"] == "p1" and fields["radius"] == cs.defense.FIGHT_RADIUS_MAX


def test_each_fight_of_an_attack_is_reported_as_a_step(fighter):
    """Which weapon met which mob, and what hurt the bot: the job's tally sums the
    fights, and a death leaves no result at all, so each fight is a step of its own."""
    session, bridge = fighter
    pillager = ("p1", (10.5, 64.0, 0.5))
    _arena(session, _match(pillager), _match(state="won", cleared=2))
    _look(bridge, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [Result(True, None, {
        "kills": 1, "killed": True, "hits": 3, "style": "melee", "health": 14.0,
        "hurt_by": {"minecraft:arrow": 6.0}, "inventory": [{"item": "x"}],
    })]  # fmt: skip

    _attack(session, arena="vault")

    steps = [r["step"] for r in session.reported if "step" in r]
    assert steps == [
        {
            "action": "fight",
            "weapon": SWORD,
            "target_type": RAVAGER,
            "ok": True,
            "reason": None,
            "kills": 1,
            "hits": 3,
            "style": "melee",
            "health": 14.0,
            "hurt_by": {"minecraft:arrow": 6.0},
        }
    ]  # fmt: skip - never the inventory


def _potion(slot, name, effect, item="splash_potion", amplifier=1):
    return {"slot": slot, "item": "minecraft:" + item, "count": 1,
            "potion": "minecraft:" + name,
            "effects": [{"id": "minecraft:" + effect, "amplifier": amplifier,
                         "duration": 1}]}  # fmt: skip


SPLASH_HEAL = _potion(5, "strong_healing", "instant_health")
HARM = _potion(6, "strong_harming", "instant_damage")
KILL = Result(True, None, {"kills": 1, "killed": True, "hits": 3})


def _uses(session):
    return [use for _, use in _logged(session.body, "consume")]


def test_a_hurt_hunter_splashes_healing_on_itself_then_fights_on(fighter):
    session, bridge = fighter
    v = ("v1", (2.5, 64.0, 0.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=[*_sword(), SPLASH_HEAL], health=8.0)
    _look(bridge, seen, inv=_sword(), health=15.0)
    _look(bridge, inv=_sword())
    session.body.fights = [KILL]

    assert _attack(session, arena="vault")["outcome"] == "won"

    (use,) = _uses(session)
    assert (use.op, use.at, use.reason) == ("throw", "self", "heal")
    steps = [r["step"] for r in session.reported if "step" in r]
    assert [s["action"] for s in steps] == ["throw", "fight"]
    assert steps[0]["ok"] is True and steps[0]["potion"] == "minecraft:strong_healing"


def test_a_hunt_does_not_heal_again_before_its_health_shows_the_first(fighter):
    session, bridge = fighter
    v = ("v1", (2.5, 64.0, 0.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=[*_sword(), SPLASH_HEAL, SPLASH_HEAL], health=8.0)
    _look(bridge, seen, inv=[*_sword(), SPLASH_HEAL], health=8.0)  # not shown yet
    _look(bridge, inv=_sword())
    session.body.fights = [KILL]

    _attack(session, arena="vault")

    assert [u.reason for u in _uses(session)] == ["heal"]


def test_a_hunt_holding_a_heal_breaks_off_at_the_heal_floor_and_heals(fighter):
    """No floor in an arena means fighting to the death only once nothing heals:
    with a heal held the fight stops at HEAL_AT, the bot heals, the hunt goes on."""
    session, bridge = fighter
    v = ("v1", (2.5, 64.0, 0.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=[*_sword(), SPLASH_HEAL], health=20.0)
    _look(bridge, seen, inv=[*_sword(), SPLASH_HEAL], health=9.0)
    _look(bridge, seen, inv=_sword(), health=17.0)
    _look(bridge, inv=_sword())
    session.body.fights = [Result(False, "low_health", {"ticks": 40}), KILL]

    assert _attack(session, arena="vault")["outcome"] == "won"

    floors = [f["floor"] for _, f in _logged(session.body, "fight")]
    assert floors == [cs.consumables.HEAL_AT, 0]
    assert [u.reason for u in _uses(session)] == ["heal"]


def test_a_hunt_splashes_harming_on_a_group_at_range_before_closing_in(fighter):
    session, bridge = fighter
    a = ("a", (6.5, 64.0, 0.5), "minecraft:pillager")
    b = ("b", (7.0, 64.0, 1.5), RAVAGER, (0.0, 0.0, 0.0))  # standing: the status says
    _arena(session, _match(a, b), _match(a, b), _match(state="won", cleared=2))
    _look(bridge, inv=[*_sword(), HARM])
    _look(bridge, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [KILL]

    _attack(session, arena="vault")

    (use,) = _uses(session)
    assert (use.op, use.reason, use.potion) == (
        "throw",
        "harm",
        "minecraft:strong_harming",
    )
    assert set(use.targets) == {"a", "b"}
    assert "position" in use.fields()["at"]  # a point short of them: out of its reach


def test_a_hunt_throws_no_harming_at_a_ravager_the_status_shows_charging(fighter):
    session, bridge = fighter
    a = ("a", (6.5, 64.0, 0.5), "minecraft:pillager")
    b = ("b", (7.0, 64.0, 1.5), RAVAGER, (-6.0, 0.0, -1.0))  # on the bot in 0.6 s
    _arena(session, _match(a, b), _match(state="won", cleared=2))
    _look(bridge, inv=[*_sword(), HARM])
    _look(bridge, inv=_sword())
    session.body.fights = [KILL]

    _attack(session, arena="vault")

    assert _uses(session) == []


def test_a_use_the_body_refuses_is_not_tried_again_at_once(fighter):
    session, bridge = fighter
    still = (0.0, 0.0, 0.0)
    a = ("a", (6.5, 64.0, 0.5), RAVAGER, still)
    b = ("b", (7.0, 64.0, 1.5), RAVAGER, still)
    _arena(session, _match(a, b), _match(a, b), _match(state="won", cleared=2))
    _look(bridge, inv=[*_sword(), HARM])
    _look(bridge, inv=[*_sword(), HARM])
    _look(bridge, inv=_sword())
    session.body.uses = [Result(False, "out_of_range", {})]

    _attack(session, arena="vault")

    assert len(_uses(session)) == 1
    assert len(_logged(session.body, "fight")) == 2  # it fought on both looks


def test_a_hunt_walks_toward_an_unreachable_mob_only_briefly(fighter):
    # Live run 20261124T040230Z: after an unreachable fight the walk toward the
    # vindicator ran 29 s while arrows took the bot from 10.6 to dead, no heal tried.
    session, bridge = fighter
    v = ("v1", (2.5, 64.0, 0.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=_sword())
    _look(bridge, seen, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [Result(False, "unreachable", {}), KILL]

    _attack(session, arena="vault")

    names = [entry[0] for entry in session.body.log]
    at = names.index("walk_to")
    assert session.body.log[at - 1] == ("walk_wall", cs.ARENA_WALK_S)
    assert names[at + 1] == "walk_wall_end"
    assert cs.ARENA_WALK_S <= 5.0  # the next look comes in seconds: heal, fight back


def test_a_hunt_chases_a_far_mob_in_short_walks(fighter):
    session, bridge = fighter
    far = ("p1", (30.5, 64.0, 0.5))
    _arena(session, _match(far), _match(state="won", cleared=2))
    _look(bridge, inv=_sword())
    _look(bridge, inv=_sword())

    _attack(session, arena="vault")

    names = [entry[0] for entry in session.body.log]
    assert "walk_far" not in names  # its legs would add up past the wall
    at = names.index("walk_to")
    assert session.body.log[at - 1] == ("walk_wall", cs.ARENA_WALK_S)


def test_between_waves_a_hungry_hunter_eats(fighter):
    session, bridge = fighter
    bread = {"slot": 3, "item": "minecraft:bread", "count": 8}
    _arena(session, _match(next_wave=60, cleared=1), _match(state="won", cleared=2))
    _look(bridge, inv=[*_sword(), bread], food=9)
    _look(bridge, inv=[*_sword(), bread])

    _attack(session, arena="vault")

    (use,) = _uses(session)
    assert (use.op, use.item, use.reason) == ("eat", "minecraft:bread", "feed")


def test_the_guard_heals_before_it_fights_and_breaks_off_to_heal(guard):  # noqa: F811
    session, bridge, _ = guard()
    zombie = _mob(pos=(2.5, 64.0, 0.5))
    bridge.samples.append(_day_row(zombie, inv=[*_sword(), SPLASH_HEAL], health=7.0))
    out = session.defend(session.threat())
    assert (out["action"], out["purpose"], out["ok"]) == ("throw", "heal", True)
    assert not _logged(session.body, "fight")

    bridge.samples.append(
        _day_row(zombie, inv=[*_sword(), SPLASH_HEAL], health=20.0, tick=11)
    )
    session.defend(session.threat())
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["floor"] == max(
        cs.consumables.HEAL_AT, int(session.defense_policy.floor_health)
    )


def test_an_arena_hunt_stands_down_the_guard_while_its_match_runs(fighter):
    session, bridge = fighter
    seen = []
    _arena(session, _match(("r1", (6.5, 64.0, 0.5))), _match(state="lost"))
    _look(bridge, {"type": RAVAGER, "uuid": "r1", "position": [6.5, 64.0, 0.5]},
          inv=_sword(), health=3.0)  # fmt: skip
    _look(bridge, inv=_sword(), health=3.0)

    def fight(**fields):
        seen.append(session.threat().kind)  # a guarded poll mid-fight
        return Result(True, None, {"ticks": 200})

    session.body.fight = fight
    assert _attack(session, arena="vault")["outcome"] == "lost"
    assert seen == ["none"]  # the hunt is the defence: no escape, shelter or burrow
    assert not session.hunting  # the guard is back once the job ends


def test_an_arena_hunt_with_no_arena_named_takes_the_one_the_bot_stands_in(fighter):
    session, bridge = fighter
    box = {"name": "duel", "dimension": "minecraft:overworld", "match_state": "running",
           "bounds": {"min": [-10, 60, -10], "max": [10, 70, 10]}}  # fmt: skip
    _arena(session, _match(state="won"), listing={"arenas": [box]})
    _look(bridge, inv=_sword())
    assert _attack(session, arena=True)["target"] == "duel"
    assert ("arena_status", "duel") in session.body.log


def test_an_arena_hunt_outside_any_arena_or_match_fails_plainly(fighter):
    session, bridge = fighter
    _arena(session)
    _look(bridge, inv=_sword())
    with pytest.raises(cs.JobFailed, match="not in an arena"):
        _attack(session, arena=True)
    _arena(session, Result(True, None, {"name": "vault", "match_state": "none"}))
    _look(bridge, inv=_sword())
    with pytest.raises(cs.JobFailed, match="runs no match"):
        _attack(session, arena="vault")
    _arena(session, Result(False, "unknown_arena", {}))
    _look(bridge, inv=_sword())
    with pytest.raises(cs.JobFailed, match="unknown_arena"):
        _attack(session, arena="vault")


def _contest(*people, state="running", winner=None):
    """An arena_status reply for a teams match (no waves); a person is (name, team,
    position)."""
    rows = [{"uuid": f"u-{n}", "name": n, "team": t, "alive": True,
             "position": list(at)} for n, t, at in people]  # fmt: skip
    match = {"mode": "teams", "state": state, "participants": rows}
    if winner:
        match["winner"] = winner
    return Result(True, None, {"name": "duel", "match_state": state, "match": match})


def test_a_team_match_hunts_the_enemy_players_and_only_them(fighter):
    session, bridge = fighter
    people = [("MCBot", "red", (0.5, 64.0, 0.5)), ("Ann", "red", (1.5, 64.0, 0.5)),
              ("Bob", "blue", (5.5, 64.0, 0.5))]  # fmt: skip
    _arena(session, _contest(*people), _contest(*people[:2], state="won", winner="red"))
    bob = {"type": PLAYER, "uuid": "u-Bob", "name": "Bob", "position": [5.5, 64, 0.5]}
    _look(bridge, bob, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 4})]

    result = _attack(session, arena="duel")

    assert result["outcome"] == "won" and result["kills"] == 1
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["entity"] == "u-Bob" and fields["allow_player"]


def test_attack_a_mob_never_allows_a_player_target(fighter):
    session, bridge = fighter
    _look(bridge, _mob(), inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 2})]
    assert _attack(session, mob=ZOMBIE)["outcome"] == "killed"
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["entity"] == "z1" and not fields["allow_player"]


def test_attack_the_nearest_hostile_picks_it_and_follows_that_one(fighter):
    session, bridge = fighter
    near, far = _mob("near", (4.5, 64.0, 0.5)), _mob("far", (9.5, 64.0, 0.5))
    cow = _mob("cow", (1.5, 64.0, 0.5), "minecraft:cow")
    _look(bridge, far, cow, near, inv=_sword())
    _look(bridge, far, near, inv=_sword())
    session.body.fights = [
        Result(True, None, {"hits": 1, "ticks": 200}),
        Result(True, None, {"kills": 1, "killed": True, "hits": 1}),
    ]
    assert _attack(session, nearest_hostile=True)["outcome"] == "killed"
    assert [f["entity"] for _, f in _logged(session.body, "fight")] == ["near", "near"]


def test_attack_walks_to_a_player_out_of_sight_and_closes_in_before_it_fights(fighter):
    session, bridge = fighter
    _look(bridge, inv=_sword())  # nobody in sight: the roster says where they are
    _online(bridge, _person("Alex"))
    _look(bridge, _foe(pos=(40.5, 64.0, 0.5)), inv=_sword())  # in sight, far
    _look(bridge, _foe(pos=(6.5, 64.0, 0.5)), inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    assert _attack(session, player="Alex")["outcome"] == "killed"
    walks = _logged(session.body, "walk_far")
    assert [w[1] for w in walks] == [(40, 64, 0), (40, 64, 0)]
    assert len(_logged(session.body, "fight")) == 1


def test_attack_chases_again_when_a_fight_ends_with_the_target_alive(fighter):
    session, bridge = fighter
    for _ in range(3):
        _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [
        Result(True, None, {"hits": 2, "damage": 4.0, "ticks": 200}),
        Result(False, "timeout", {"hits": 1, "damage": 2.0}),
        Result(True, None, {"kills": 1, "killed": True, "hits": 3, "damage": 12.0}),
    ]
    result = _attack(session, player="Alex")
    assert (result["outcome"], result["hits"], result["damage"], result["fights"]) == (
        "killed", 6, 18.0, 3,
    )  # fmt: skip


def test_attack_a_player_who_logs_out_ends_lost(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _look(bridge, inv=_sword())
    _online(bridge, _person("Alex"))
    _online(bridge)  # gone
    session.body.fights = [Result(True, None, {"hits": 2})]
    result = _attack(session, player="Alex")
    assert (result["outcome"], result["hits"]) == ("lost", 2)


@pytest.mark.parametrize("mode", ["creative", "spectator"])
def test_attack_a_player_who_cannot_be_hurt_ends_without_a_fight(fighter, mode):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex", mode))
    assert _attack(session, player="Alex")["outcome"] == "invulnerable"
    assert not _logged(session.body, "fight")


def test_attack_ends_invulnerable_when_the_body_says_so(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(False, "invulnerable", {"hits": 1})]
    result = _attack(session, player="Alex")
    assert (result["outcome"], result["hits"]) == ("invulnerable", 1)


def test_attack_ends_at_the_health_floor_and_never_starts_below_it(fighter):
    session, bridge = fighter
    floor = session.defense_policy.floor_health
    _look(bridge, _foe(), inv=_sword(), health=floor)
    _online(bridge, _person("Alex"))
    assert _attack(session, player="Alex")["outcome"] == "low_health"
    assert not _logged(session.body, "fight")
    _look(bridge, _foe(), inv=_sword())
    session.body.fights = [Result(False, "low_health", {"hits": 3, "damage": 6.0})]
    result = _attack(session, player="Alex")
    assert (result["outcome"], result["hits"]) == ("low_health", 3)


def test_attack_ends_when_the_bodys_fight_was_cancelled_by_stop(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(False, "cancelled:player_stop", {})]
    with pytest.raises(cs.JobCancelled):
        _attack(session, player="Alex")


def test_attack_with_a_named_weapon_that_is_not_held_fails_plainly(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    with pytest.raises(cs.JobFailed, match="bow"):
        _attack(session, BOW, player="Alex")
    _look(bridge, _foe(), inv=[_stack(BOW)])  # a bow with no arrows is no weapon
    with pytest.raises(cs.JobFailed, match="arrows"):
        _attack(session, BOW, player="Alex")
    assert not _logged(session.body, "fight")


def test_attack_with_a_named_bow_snipes(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=[_stack(BOW), _stack(ARROW, 8), _stack(SWORD)])
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    _attack(session, BOW, player="Alex")
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["tactic"]["style"] == "snipe" and fields["weapon"] == BOW
    assert fields["tactic"]["melee"] == SWORD


def test_attack_with_nothing_to_wield_uses_the_fists(fighter):
    session, bridge = fighter
    _look(bridge, _foe())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    _attack(session, player="Alex")
    ((_, fields),) = _logged(session.body, "fight")
    assert fields["tactic"] == {"style": "melee", "crit": False, "sweep": False}
    assert fields["weapon"] is None


def test_attack_refuses_a_target_that_is_never_engaged(fighter):
    session, bridge = fighter
    _look(bridge, _mob("w1", kind="minecraft:warden"), inv=_sword())
    with pytest.raises(cs.JobFailed, match="warden"):
        _attack(session, mob="minecraft:warden")
    assert not _logged(session.body, "fight")


def test_attack_a_mob_not_in_sight_ends_lost(fighter):
    session, bridge = fighter
    _look(bridge, inv=_sword())
    assert _attack(session, mob=ZOMBIE)["outcome"] == "lost"
    _look(bridge, inv=_sword())
    assert _attack(session, nearest_hostile=True)["outcome"] == "lost"


def test_attack_fails_plainly_when_the_body_may_not_hit_that(fighter):
    session, bridge = fighter
    _look(bridge, _mob("v1", kind="minecraft:villager"), inv=_sword())
    session.body.fights = [Result(False, "not_allowed", {})]
    with pytest.raises(cs.JobFailed, match="may not"):
        _attack(session, mob="minecraft:villager")


def test_attack_without_a_roster_still_fights_a_player_it_can_see(fighter):
    session, bridge = fighter
    bridge.players = RuntimeError("no /players on this body")
    _look(bridge, _foe(), inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    assert _attack(session, player="Alex")["outcome"] == "killed"
    _look(bridge, inv=_sword())
    assert _attack(session, player="Alex")["outcome"] == "lost"


def test_attack_keeps_trying_when_no_walk_reaches_the_target(fighter):
    # no failure counter ends it: only a kill, a stop, the floor or losing them does
    session, bridge = fighter
    for _ in range(6):
        _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(False, "unreachable", {})] * 5 + [
        Result(True, None, {"kills": 1, "killed": True})
    ]
    assert _attack(session, player="Alex")["outcome"] == "killed"
    assert len(_logged(session.body, "fight")) == 6


def test_a_defence_in_the_middle_does_not_reset_the_jobs_tally(fighter):
    session, bridge = fighter
    session.current_job = "j-1"
    for _ in range(3):
        _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(True, None, {"hits": 2, "damage": 4.0})]
    real = session.body.fight

    def interrupted(**fields):
        if len(_logged(session.body, "fight")) == 1:
            session.body.log.append(("fight", fields))
            raise cs.Defend(Action("fight", "a zombie"))
        return real(**fields)

    session.body.fight = interrupted
    with pytest.raises(cs.Defend):
        _attack(session, player="Alex")
    session.body.fight = real
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 3})]
    result = _attack(session, player="Alex")
    assert (result["hits"], result["fights"]) == (5, 2)
    session.current_job = "j-2"  # the next job starts from nothing
    _look(bridge, _foe(), inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True, "hits": 1})]
    assert _attack(session, player="Alex")["hits"] == 1


def test_attack_reports_what_it_is_doing(fighter):
    session, bridge = fighter
    _look(bridge, _foe(), inv=_sword())
    _online(bridge, _person("Alex"))
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    _attack(session, player="Alex")
    first = session.reported[0]
    assert first["stage"] == "attacking" and "Alex" in first["detail"]


def test_run_dispatches_attack_as_a_job(fighter):
    session, bridge = fighter
    _look(bridge, _mob(), inv=_sword())
    session.body.fights = [Result(True, None, {"kills": 1, "killed": True})]
    result = session.run("attack", _order(mob=ZOMBIE), OWNER, lambda **kw: None)
    assert result["outcome"] == "killed"


# --- a team match against two players: who to go after, and with what -----------------
# Live series 20261124T164259Z (a dad and son on red against the bot on blue): every
# fight was a trident swing (shots 0) at a target running as fast as the bot, while the
# other player, 4 to 9 blocks off, did the damage; slowness made it worse.

LOYAL_TRIDENT = {
    **_stack("minecraft:trident"),
    "slot": 5,
    "enchantments": {"minecraft:loyalty": 3},
}
SHOOTER = [
    *_sword(),
    {"slot": 3, "item": BOW, "count": 1},
    {"slot": 4, "item": ARROW, "count": 64},
]
TIMEOUT = Result(False, "timeout", {"ticks": cs.PLAYER_LOOK_TICKS + 1, "hits": 0})


def _teams(*people, state="running"):
    """An arena_status reply for a teams match: (name, team, position) people."""
    rows = [
        {"uuid": f"u-{n}", "name": n, "team": t, "alive": True, "position": list(p)}
        for n, t, p in people
    ]
    match = {"mode": "teams", "state": state, "participants": rows}
    return Result(True, None, {"name": "duel", "match_state": state, "match": match})


def _blue(*enemies, bot=(0.5, 64.0, 0.5), state="running"):
    return _teams(("MCBot", "blue", bot), *enemies, state=state)


def _red(name, at):
    return (name, "red", at)


def _fights(session):
    return [f for _, f in _logged(session.body, "fight")]


def test_a_team_fight_against_a_player_looks_again_every_few_seconds(fighter):
    session, bridge = fighter
    _arena(session, _blue(_red("Ann", (10.5, 64.0, 0.5))), _blue(state="won"))
    _look(bridge, inv=SHOOTER, tick=0)
    _look(bridge, inv=SHOOTER, tick=60)
    session.body.fights = [TIMEOUT]

    _attack(session, arena="duel")

    (fight,) = _fights(session)
    assert fight["max_ticks"] == cs.PLAYER_LOOK_TICKS < cs.FIGHT_TICKS


def test_a_fight_that_ran_out_its_ticks_is_not_followed_by_a_pause(fighter):
    session, bridge = fighter
    _arena(session, _blue(_red("Ann", (10.5, 64.0, 0.5))), _blue(state="won"))
    _look(bridge, inv=SHOOTER, tick=0)
    _look(bridge, inv=SHOOTER, tick=60)
    session.body.fights = [TIMEOUT]

    _attack(session, arena="duel")

    assert not [e for e in session.body.log if e[0] == "wait"]


def test_a_player_the_bot_cannot_close_on_is_shot_not_chased(fighter):
    session, bridge = fighter
    ann = _red("Ann", (20.5, 64.0, 0.5))  # the gap holds at 20 look after look
    _arena(session, *[_blue(ann)] * 3, _blue(state="won"))
    for tick in (0, 60, 120, 180):
        _look(bridge, inv=SHOOTER, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    fights = _fights(session)
    assert [f["tactic"]["style"] for f in fights] == ["melee", "snipe", "snipe"]
    assert fights[0]["weapon"] == SWORD and fights[1]["weapon"] == BOW
    assert fights[1]["tactic"]["keep"] == list(cs.combat.SNIPE_KEEP)
    assert {f["entity"] for f in fights} == {"u-Ann"}


def test_a_kited_bot_throws_a_loyalty_trident_when_it_has_no_arrows(fighter):
    session, bridge = fighter
    kit = [*_sword(), LOYAL_TRIDENT]
    ann = _red("Ann", (20.5, 64.0, 0.5))
    _arena(session, *[_blue(ann)] * 2, _blue(state="won"))
    for tick in (0, 60, 120):
        _look(bridge, inv=kit, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    styles = [f["tactic"]["style"] for f in _fights(session)]
    assert styles == ["melee", "throw"]
    assert _fights(session)[1]["weapon"] == "minecraft:trident"


def test_a_slowed_bot_goes_ranged_as_soon_as_it_sees_the_runner_outpace_it(fighter):
    session, bridge = fighter
    slow = [{"id": "minecraft:slowness", "amplifier": 0, "duration": 900}]
    _arena(session, _blue(_red("Ann", (10.5, 64.0, 0.5))),
           _blue(_red("Ann", (17.5, 64.0, 0.5))), _blue(state="won"))  # fmt: skip
    _look(bridge, inv=SHOOTER, tick=0, effects=slow)
    _look(
        bridge, inv=SHOOTER, tick=25, effects=slow
    )  # 7 blocks in 1.25 s: 5.6 a second
    _look(bridge, inv=SHOOTER, tick=50, effects=slow)
    session.body.fights = [TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    assert [f["tactic"]["style"] for f in _fights(session)] == ["melee", "snipe"]


def test_a_player_closing_in_is_met_in_melee_not_shot(fighter):
    session, bridge = fighter
    _arena(session, *[_blue(_red("Ann", (x, 64.0, 0.5))) for x in (20.5, 12.5, 6.5)],
           _blue(state="won"))  # fmt: skip
    for tick in (0, 60, 120, 180):
        _look(bridge, inv=SHOOTER, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    assert {f["tactic"]["style"] for f in _fights(session)} == {"melee"}


def test_without_a_ranged_weapon_an_unreachable_player_is_left_for_the_other(fighter):
    session, bridge = fighter
    ann, bob = _red("Ann", (20.5, 64.0, 0.5)), _red("Bob", (-21.5, 64.0, 0.5))
    _arena(session, *[_blue(ann, bob)] * 3, _blue(state="won"))
    for tick in (0, 60, 120, 180):
        _look(bridge, inv=_sword(), tick=tick)  # nothing to shoot or throw
    session.body.fights = [TIMEOUT, TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    entities = [f["entity"] for f in _fights(session)]
    assert entities[:2] == ["u-Ann", "u-Ann"]  # the verdict needs a second look
    assert entities[2] == "u-Bob"  # then the one it can try for
    assert {f["tactic"]["style"] for f in _fights(session)} == {"melee"}


def test_an_enemy_pressing_in_takes_the_fight_from_a_far_target(fighter):
    session, bridge = fighter
    far = _red("Ann", (14.5, 64.0, 0.5))
    _arena(session, _blue(far), _blue(far, _red("Bob", (-2.5, 64.0, 0.5))),
           _blue(state="won"))  # fmt: skip
    for tick in (0, 60, 120):
        _look(bridge, inv=SHOOTER, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT]

    _attack(session, arena="duel")

    assert [f["entity"] for f in _fights(session)] == ["u-Ann", "u-Bob"]


def test_a_named_weapon_is_still_the_owners_word_against_a_runner(fighter):
    session, bridge = fighter
    ann = _red("Ann", (20.5, 64.0, 0.5))
    _arena(session, *[_blue(ann)] * 2, _blue(state="won"))
    for tick in (0, 60, 120):
        _look(bridge, inv=SHOOTER, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT]

    _attack(session, SWORD, arena="duel")

    assert {f["weapon"] for f in _fights(session)} == {SWORD}
    assert {f["tactic"]["style"] for f in _fights(session)} == {"melee"}


# --- team tactical directives in Session._attack_loop --------------------------------


def test_focus_and_kite_directives_steer_live_arena_hunt_and_publish_claims(fighter):
    from mclab.companion_team import TacticDirective, TeamBoard

    session, bridge = fighter
    board = TeamBoard()
    board.set_teams(
        {"blue": ["MCBot", "MCBot2"], "red": ["Ann", "Bob"]}, arena="duel", mode="teams"
    )
    session.team_board = board

    ann = _red("Ann", (8.5, 64.0, 0.5))
    bob = _red("Bob", (18.5, 64.0, 0.5))
    _arena(session, _blue(ann, bob), _blue(ann, bob), _blue(state="won"))
    for tick in (0, 60, 120):
        _look(bridge, inv=SHOOTER, tick=tick)

    seen_claims = []
    orig_fight = session.body.fight

    def spy_fight(**kwargs):
        seen_claims.append(dict(board.claims_for("MCBot2")))
        # Switch directive after first fight from focus Bob -> kite Ann
        if len(seen_claims) == 1:
            session.set_directive(
                TacticDirective(mode="kite", reason="poke from range")
            )
        return orig_fight(**kwargs)

    session.body.fight = spy_fight
    session.body.fights = [TIMEOUT, TIMEOUT]
    session.set_directive(
        TacticDirective(mode="focus", target="Bob", reason="finish Bob")
    )

    _attack(session, arena="duel")

    fights = _fights(session)
    assert [f["entity"] for f in fights] == ["u-Bob", "u-Ann"]
    assert fights[0]["tactic"]["style"] == "melee"
    assert fights[1]["tactic"]["style"] == "snipe"  # kite forced ranged style!
    assert seen_claims[0] == {"MCBot": "u-Bob"}
    assert board.claims_for("MCBot2") == {}  # cleared when hunt ended


def test_regroup_directive_walks_toward_ally_before_fighting(fighter):
    from mclab.companion_team import TacticDirective

    session, bridge = fighter
    ally = ("Ally", "blue", (16.5, 64.0, 0.5))
    foe = _red("Ann", (8.5, 64.0, 0.5))
    _arena(session, _blue(ally, foe), _blue(state="won"))
    _look(bridge, inv=_sword(), tick=0)
    _look(bridge, inv=_sword(), tick=60)
    session.set_directive(TacticDirective(mode="regroup", ally="Ally"))

    _attack(session, arena="duel")

    walks = [e for e in session.body.log if e[0] == "walk_to"]
    assert walks and walks[0][1][0] == 16
    assert _fights(session) == []


def test_flank_directive_takes_one_flank_step_around_target(fighter):
    from mclab.companion_team import TacticDirective

    session, bridge = fighter
    ally = ("Ally", "blue", (6.5, 64.0, 0.5))
    foe = _red("Ann", (12.5, 64.0, 0.5))
    _arena(session, _blue(ally, foe), _blue(ally, foe), _blue(state="won"))
    for tick in (0, 60, 120):
        _look(bridge, inv=_sword(), tick=tick)
    session.body.fights = [KILL]
    session.set_directive(TacticDirective(mode="flank", target="Ann"))

    _attack(session, arena="duel")

    walks = [e for e in session.body.log if e[0] == "walk_to"]
    assert len(walks) == 1 and walks[0][1][0] >= 12  # flanked past target from ally
    assert len(_fights(session)) == 1 and _fights(session)[0]["entity"] == "u-Ann"


def test_hold_directive_passes_anchor_and_leash_to_fight(fighter):
    from mclab.companion_team import TacticDirective

    session, bridge = fighter
    foe = _red("Ann", (6.5, 64.0, 0.5))
    _arena(session, _blue(foe), _blue(state="won"))
    _look(bridge, inv=_sword(), tick=0)
    _look(bridge, inv=_sword(), tick=60)
    session.body.fights = [KILL]
    session.set_directive(TacticDirective(mode="hold", position=(2, 64, 0)))

    _attack(session, arena="duel")

    (fight,) = _fights(session)
    assert fight["anchor"] == (2, 64, 0)
    assert fight["leash"] is not None and fight["leash"] > 0


def test_directive_weapon_override_uses_held_weapon_and_ignores_missing(fighter):
    from mclab.companion_team import TacticDirective

    session, bridge = fighter
    foe = _red("Ann", (3.5, 64.0, 0.5))
    _arena(session, _blue(foe), _blue(foe), _blue(state="won"))
    for tick in (0, 60, 120):
        _look(bridge, inv=SHOOTER, tick=tick)
    session.body.fights = [TIMEOUT, TIMEOUT]
    # Look 1 asks for bow (held); look 2 asks for netherite_sword (missing -> ignored)
    calls = [0]
    orig_fight = session.body.fight

    def spy_fight(**kwargs):
        calls[0] += 1
        if calls[0] == 1:
            session.set_directive(
                TacticDirective(mode="auto", weapon="minecraft:netherite_sword")
            )
        return orig_fight(**kwargs)

    session.body.fight = spy_fight
    session.set_directive(TacticDirective(mode="auto", weapon="minecraft:bow"))

    _attack(session, arena="duel")

    fights = _fights(session)
    assert fights[0]["weapon"] == BOW and fights[0]["tactic"]["style"] == "snipe"
    assert fights[1]["weapon"] == SWORD  # fell back cleanly instead of failing the hunt


# --- the squad's rules in the live hunt (companion_squad) ----------------------------


def _squad_match(*enemies, state="running"):
    """Blue's MCBot and MCBot2, side by side, against red: (name, position, health)."""
    rows = [
        {"uuid": "u-MCBot", "name": "MCBot", "team": "blue", "alive": True,
         "position": [0.5, 64.0, 0.5], "health": 20.0},
        {"uuid": "u-MCBot2", "name": "MCBot2", "team": "blue", "alive": True,
         "position": [2.5, 64.0, 0.5], "health": 20.0},
    ]  # fmt: skip
    for name, at, health in enemies:
        rows.append({"uuid": f"u-{name}", "name": name, "team": "red", "alive": True,
                     "position": list(at), "health": health})  # fmt: skip
    match = {"mode": "teams", "state": state, "participants": rows}
    return Result(True, None, {"name": "duel", "match_state": state, "match": match})


def _squad_board(**kwargs):
    from mclab.companion_team import TeamBoard

    board = TeamBoard()
    board.set_teams(
        {"blue": ["MCBot", "MCBot2"], "red": ["Ann", "Bob"]},
        arena="duel",
        mode="teams",
        **kwargs,
    )
    return board


ANN_NEAR = ("Ann", (-9.5, 64.0, 0.5), 20.0)  # the nearer one to MCBot
BOB_HURT = ("Bob", (12.5, 64.0, 0.5), 8.0)  # the team's call: hurt, as near the team


def _calls_at_each_fight(session) -> list:
    """The team's call on the board (as MCBot2 reads it) when each fight began."""
    calls, fight = [], session.body.fight

    def spy(**kwargs):
        board = session.team_board
        calls.append(board.squad_focus("MCBot2") if board is not None else None)
        return fight(**kwargs)

    session.body.fight = spy
    return calls


def _one_squad_fight(session, bridge):
    _arena(session, _squad_match(ANN_NEAR, BOB_HURT), _squad_match(state="won"))
    _look(bridge, inv=_sword(), tick=0)
    _look(bridge, inv=_sword(), tick=30)
    session.body.fights = [TIMEOUT]
    calls = _calls_at_each_fight(session)
    _attack(session, arena="duel")
    (fight,) = _fights(session)
    return fight, calls[0]


def test_a_squad_bot_goes_for_the_teams_call_and_shares_it(fighter):
    session, bridge = fighter
    session.team_board = board = _squad_board()

    fight, call = _one_squad_fight(session, bridge)

    assert fight["entity"] == "u-Bob"  # not Ann, the nearer one to this bot
    assert fight["max_ticks"] == cs.TEAM_LOOK_TICKS <= cs.PLAYER_LOOK_TICKS
    assert call == "u-Bob"  # the teammate reads the same call
    assert board.squad_focus("MCBot2") is None  # the match over: no call left


def test_a_squad_bot_keeps_the_call_its_teammate_made(fighter):
    session, bridge = fighter
    session.team_board = board = _squad_board()
    board.set_squad_focus("MCBot2", "u-Ann")
    even = ("Bob", (12.5, 64.0, 0.5), 20.0)  # no better than Ann: the call stays
    _arena(session, _squad_match(ANN_NEAR, even), _squad_match(state="won"))
    _look(bridge, inv=_sword(), tick=0)
    _look(bridge, inv=_sword(), tick=30)
    session.body.fights = [TIMEOUT]
    calls = _calls_at_each_fight(session)

    _attack(session, arena="duel")

    assert _fights(session)[0]["entity"] == "u-Ann"
    assert calls == ["u-Ann"]


def test_a_solo_teams_bot_fights_on_its_own_as_before(fighter):
    session, bridge = fighter
    session.team_board = _squad_board(solo=["blue"])

    fight, call = _one_squad_fight(session, bridge)

    assert fight["entity"] == "u-Ann"  # the nearest
    assert fight["max_ticks"] == cs.PLAYER_LOOK_TICKS
    assert call is None


def test_an_order_is_followed_without_the_squads_call(fighter):
    from mclab.companion_team import TacticDirective

    session, bridge = fighter
    session.team_board = _squad_board()
    session.set_directive(TacticDirective(mode="focus", target="Ann"))

    fight, call = _one_squad_fight(session, bridge)

    assert fight["entity"] == "u-Ann"
    assert call is None  # the squad's rules made no call


def test_a_fleet_bot_on_no_team_fights_a_mob_in_full_slices(fighter):
    from mclab.companion_team import TeamBoard

    session, bridge = fighter
    session.team_board = TeamBoard()  # a fleet's board, no teams set
    _look(bridge, _mob(), inv=_sword())
    session.body.fights = [KILL]

    _attack(session, mob=ZOMBIE)

    assert _fights(session)[0]["max_ticks"] == cs.FIGHT_TICKS


def _stalled_hunt(fighter, data):
    session, bridge = fighter
    v = ("v1", (12.5, 64.0, 0.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=_sword())
    _look(bridge, seen, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [Result(False, "timeout", data), KILL]
    _attack(session, arena="vault")
    return [entry[0] for entry in session.body.log]


def test_a_fight_that_never_closed_hit_or_shot_walks_nearer(fighter):
    # Live series 20261129T002049Z run 6: three bots stood 11.6 blocks apart for
    # 150 s. Each 31-tick fight ended "timeout" with no hit, no shot and the gap
    # unchanged, shorter than the body needs to call it unreachable, so nobody walked.
    names = _stalled_hunt(
        fighter, {"ticks": 31, "hits": 0, "shots": 0, "closest": 11.6}
    )

    assert "walk_to" in names


def test_a_fight_that_closed_or_landed_something_does_not_walk(fighter):
    for data in (
        {"ticks": 31, "hits": 0, "shots": 0, "closest": 3.0},
        {"ticks": 31, "hits": 1, "shots": 0, "closest": 11.6},
        {"ticks": 31, "hits": 0, "shots": 1, "closest": 11.6},
    ):
        assert "walk_to" not in _stalled_hunt(fighter, data), data


def test_an_unreachable_target_a_few_blocks_off_is_walked_right_up_to(fighter):
    # Series 20261129T004536Z run 1: the last two bots stood 3.6 blocks apart for
    # 120 s, every fight "unreachable". The walk toward the target ended within
    # ATTACK_WALK_RADIUS (6), so from 3.6 blocks it never moved the bot.
    session, bridge = fighter
    v = ("v1", (3.5, 64.0, 2.5))
    seen = {"type": RAVAGER, "uuid": "v1", "position": list(v[1])}
    _arena(session, _match(v), _match(v), _match(state="won", cleared=2))
    _look(bridge, seen, inv=_sword())
    _look(bridge, seen, inv=_sword())
    _look(bridge, inv=_sword())
    session.body.fights = [Result(False, "unreachable", {}), KILL]

    _attack(session, arena="vault")

    (walk,) = [e for e in session.body.log if e[0] == "walk_to"]
    assert walk[2] == cs.RETRY_WALK_RADIUS < 3.6


# --- a raid squad in the live hunt (companion_squad roles and strategy) -------------

VINDICATOR = "minecraft:vindicator"
PILLAGER = "minecraft:pillager"
RAID_ROLES = {"MCBot": "vanguard", "MCBot2": "striker", "MCBot3": "medic"}
SPLASH_HEALS = {"slot": 5, "item": "minecraft:splash_potion", "count": 3,
                "potion": "minecraft:strong_healing",
                "effects": [{"id": "minecraft:instant_health", "amplifier": 1,
                             "duration": 1}]}  # fmt: skip
MEDIC_KIT = [{"slot": 0, "item": SWORD, "count": 1},
             {"slot": 1, "item": BOW, "count": 1},
             {"slot": 2, "item": ARROW, "count": 64}, SPLASH_HEALS]  # fmt: skip


def _raid_match(*mobs, mates=None, state="running"):
    """A waves match the squad fights side by side: ``mates`` name -> position (the
    session's bot among them), a mob (uuid, position, type)."""
    mates = mates or {"MCBot": (0.5, 64.0, 0.5), "MCBot2": (2.5, 64.0, 0.5),
                      "MCBot3": (-2.5, 64.0, 0.5)}  # fmt: skip
    people = [{"uuid": f"u-{n}", "name": n, "alive": True, "position": list(at)}
              for n, at in mates.items()]  # fmt: skip
    rows = [{"uuid": u, "type": k, "position": list(at), "health": 24.0}
            for u, at, k in mobs]  # fmt: skip
    match = {"mode": "waves", "state": state, "wave_index": 0, "waves": 6,
             "next_wave_in_ticks": 0, "killed": 0, "participants": people,
             "wave_mobs": rows}  # fmt: skip
    return Result(True, None, {"name": "vault", "match_state": state, "match": match})


def _raid_board(roles=RAID_ROLES):
    from mclab.companion_team import TeamBoard

    board = TeamBoard()
    board.set_teams({"red": list(roles)}, arena="vault", mode="waves", roles=roles)
    return board


def _raid(session, bridge, *matches, looks, inv=MEDIC_KIT, fights=(TIMEOUT,)):
    _arena(session, *matches, _raid_match(state="won"))
    for at in looks:
        _look(bridge, inv=list(inv), tick=0, position=list(at))
    session.body.fights = list(fights)
    return _attack(session, arena="vault")


def test_the_medic_splashes_a_hurt_teammate_then_shoots_from_beside_the_leader(
    fighter,
):
    session, bridge = fighter
    session.bot_name = "MCBot3"
    session.team_board = board = _raid_board()
    board.update_bot_state("b1", "MCBot", health=7.0, position=(3.5, 64.0, 0.5))
    mates = {"MCBot": (3.5, 64.0, 0.5), "MCBot2": (6.5, 64.0, 2.5),
             "MCBot3": (0.5, 64.0, 0.5)}  # fmt: skip
    raid = _raid_match(("v1", (12.5, 64.0, 0.5), VINDICATOR), mates=mates)
    here = (0.5, 64.0, 0.5)

    _raid(session, bridge, raid, raid, looks=(here, here, here))

    (throw,) = [u for _, u in _logged(session.body, "consume")]
    assert throw.reason == "support" and throw.at == "MCBot"
    assert throw.fields()["at"] == {"position": [3.5, 65.0, 0.5]}  # chest high
    assert any(s.get("step", {}).get("purpose") == "support" for s in session.reported)
    (fight,) = _fights(session)  # the next look: the heal is given time to show
    assert fight["weapon"] == BOW and fight["tactic"]["style"] == "snipe"
    assert fight["anchor"] == (3, 64, 0) and fight["leash"] == 8


def test_a_follower_far_from_its_leader_walks_back_before_it_fights(fighter):
    session, bridge = fighter
    session.team_board = _raid_board(
        {"MCBot": "striker", "MCBot2": "vanguard", "MCBot3": "medic"}
    )
    mates = {"MCBot": (0.5, 64.0, 0.5), "MCBot2": (20.5, 64.0, 0.5),
             "MCBot3": (21.5, 64.0, 0.5)}  # fmt: skip
    far = _raid_match(("p1", (-4.5, 64.0, 0.5), PILLAGER), mates=mates)
    near = _raid_match(
        ("p1", (-4.5, 64.0, 0.5), PILLAGER), mates={**mates, "MCBot": (17.5, 64, 0.5)}
    )

    looks = ((0.5, 64, 0.5), (17.5, 64, 0.5), (0, 64, 0))
    _raid(session, bridge, far, near, looks=looks, inv=_sword())

    names = [e[0] for e in session.body.log]
    assert names.index("walk_to") < names.index("fight")
    walk = next(e for e in session.body.log if e[0] == "walk_to")
    assert tuple(walk[1]) == (20, 64, 0)  # to the leader, not to the pillager
    (fight,) = _fights(session)
    assert fight["anchor"] == (20, 64, 0) and fight["leash"] == 10


def test_the_teams_strategy_focus_turns_a_striker_to_the_mobs_it_names(fighter):
    session, bridge = fighter
    roles = {"MCBot": "striker", "MCBot2": "vanguard", "MCBot3": "medic"}
    mobs = (("v1", (8.5, 64.0, 0.5), VINDICATOR), ("p1", (-13.5, 64.0, 0.5), PILLAGER))

    session.team_board = _raid_board(roles)
    _raid(session, bridge, _raid_match(*mobs), looks=((0.5, 64, 0.5),) * 2,
          inv=_sword())  # fmt: skip
    assert _fights(session)[0]["entity"] == "v1"  # the nearer, as a striker sees it

    session.body.log.clear()
    session.team_board = board = _raid_board(roles)
    board.set_strategy("red", "stack", focus="pillager", by="captain")
    _raid(session, bridge, _raid_match(*mobs), looks=((0.5, 64, 0.5),) * 2,
          inv=_sword())  # fmt: skip
    assert _fights(session)[0]["entity"] == "p1"


def test_a_solo_raid_team_ignores_its_roles(fighter):
    session, bridge = fighter
    session.team_board = board = _raid_board()
    board.set_teams({"red": list(RAID_ROLES)}, arena="vault", mode="waves",
                    roles=RAID_ROLES, solo=["red"])  # fmt: skip
    mates = {"MCBot": (0.5, 64.0, 0.5), "MCBot2": (30.5, 64.0, 0.5),
             "MCBot3": (31.5, 64.0, 0.5)}  # fmt: skip
    raid = _raid_match(("p1", (-6.5, 64.0, 0.5), PILLAGER), mates=mates)

    _raid(session, bridge, raid, looks=((0.5, 64, 0.5),) * 2, inv=_sword())

    assert "walk_to" not in [e[0] for e in session.body.log]
    (fight,) = _fights(session)
    assert "anchor" not in fight and fight["max_ticks"] == cs.FIGHT_TICKS


def test_a_raid_squad_fights_in_full_slices_until_a_teammate_is_hurt(fighter):
    session, bridge = fighter
    session.team_board = board = _raid_board()
    raid = _raid_match(("v1", (6.5, 64.0, 0.5), VINDICATOR))
    here = (0.5, 64.0, 0.5)

    _raid(session, bridge, raid, looks=(here, here), inv=_sword())
    assert _fights(session)[0]["max_ticks"] == cs.FIGHT_TICKS  # as a solo bot

    session.body.log.clear()
    board.update_bot_state("b3", "MCBot3", health=9.0, position=(-2.5, 64.0, 0.5))
    _raid(session, bridge, raid, looks=(here, here), inv=_sword())
    assert _fights(session)[0]["max_ticks"] == cs.TEAM_LOOK_TICKS  # looks again soon


def test_a_walk_back_that_got_no_nearer_is_not_tried_again(fighter):
    session, bridge = fighter
    session.team_board = _raid_board(
        {"MCBot": "striker", "MCBot2": "vanguard", "MCBot3": "medic"}
    )
    mates = {"MCBot": (0.5, 64.0, 0.5), "MCBot2": (20.5, 64.0, 0.5),
             "MCBot3": (21.5, 64.0, 0.5)}  # fmt: skip
    raid = _raid_match(("p1", (-4.5, 64.0, 0.5), PILLAGER), mates=mates)
    here = (0.5, 64.0, 0.5)  # the walk took the bot nowhere

    _raid(session, bridge, raid, raid, looks=(here, here, here), inv=_sword())

    names = [e[0] for e in session.body.log]
    assert names.count("walk_to") == 1 and "fight" in names
    (fight,) = _fights(session)
    assert fight["entity"] == "p1" and "anchor" not in fight  # out of the leash


def test_the_medic_heals_between_waves(fighter):
    session, bridge = fighter
    session.bot_name = "MCBot3"
    session.team_board = board = _raid_board()
    board.update_bot_state("b1", "MCBot", health=6.0, position=(3.5, 64.0, 0.5))
    mates = {"MCBot": (3.5, 64.0, 0.5), "MCBot2": (6.5, 64.0, 2.5),
             "MCBot3": (0.5, 64.0, 0.5)}  # fmt: skip
    lull = _raid_match(mates=mates)  # no mob alive: the next wave is coming
    here = (0.5, 64.0, 0.5)

    _raid(session, bridge, lull, looks=(here, here))

    (throw,) = [u for _, u in _logged(session.body, "consume")]
    assert throw.reason == "support" and throw.at == "MCBot"
