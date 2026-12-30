"""The combat trial runner (scripts/combat-trial.py) against a fake control API."""

import json

import pytest

from mclab import combat_trial as ct
from mclab import paths

M = "minecraft:"


def test_kits_hold_one_weapon_and_a_bow_gets_arrows():
    assert ct.kit("sword") == [{"item": M + "iron_sword", "count": 1}]
    assert ct.kit("axe", tier="diamond") == [{"item": M + "diamond_axe", "count": 1}]
    assert ct.kit("spear") == [{"item": M + "iron_spear", "count": 1}]
    assert ct.kit("bow") == [
        {"item": M + "bow", "count": 1},
        {"item": M + "arrow", "count": 64},
    ]
    assert ct.kit("fist") == []
    with pytest.raises(ValueError, match="weapon"):
        ct.kit("club")


def test_a_kit_may_carry_several_weapons():
    # the spear's charge hands over to the sword: measured as its own cell
    assert ct.kit("spear+sword") == [
        {"item": M + "iron_spear", "count": 1},
        {"item": M + "iron_sword", "count": 1},
    ]
    assert ct.kit("bow+sword") == ct.kit("bow") + ct.kit("sword")
    for bad in ("spear+club", "spear+spear", "fist+sword", "+sword"):
        with pytest.raises(ValueError, match="weapon"):
            ct.kit(bad)


def test_a_kit_may_carry_food_and_potions_one_per_entry_as_potions_never_stack():
    food = ct.kit("food")
    assert {"item": M + "cooked_beef", "count": 16} in food
    assert {"item": M + "golden_apple", "count": 2} in food
    potions = ct.kit("potions")
    assert all(g["count"] == 1 and g["potion"].startswith(M) for g in potions)
    kinds = {(g["item"], g["potion"]) for g in potions}
    assert (M + "potion", M + "strong_healing") in kinds  # drunk
    assert (M + "splash_potion", M + "strong_healing") in kinds  # splashed on itself
    assert (M + "splash_potion", M + "strong_harming") in kinds  # thrown at mobs
    assert {M + "strength", M + "swiftness", M + "regeneration",
            M + "fire_resistance", M + "weakness", M + "slowness",
            M + "poison"} <= {p for _, p in kinds}  # fmt: skip
    # the raid kit fits the trial op's 36 give entries
    assert len(ct.kit("all+armor+shield+trident+food+potions")) <= 36


def test_scene_clears_heals_arms_and_summons_at_a_distance():
    spec = ct.scene("sword", "zombie", distance=9, time=6000)

    assert spec == {
        "surface": True,  # out of a hole or a cave: trials are fought in the open
        "clear": ct.CLEAR,
        "natural_spawns": "off",  # only the summoned mobs fight
        "clear_inventory": True,
        "heal": True,
        "time": 6000,
        "give": [{"item": M + "iron_sword", "count": 1}],
        # the kit's armor and shield are on before the mob is: the session only
        # dresses an idle bot, and the summon sets the guard off at once
        "wear": True,
        # anywhere about 9 blocks off, in sight, on ground level with the bot
        "summon": [{"type": M + "zombie", "distance": 9, "helmet": True}],
    }


def test_only_undead_that_burn_get_a_helmet():
    assert ct.scene("axe", "skeleton")["summon"][0]["helmet"] is True
    assert ct.scene("axe", "creeper")["summon"][0]["helmet"] is False
    assert ct.scene("axe", "pig")["summon"][0]["helmet"] is False


def test_unknown_mob_names_are_refused():
    with pytest.raises(ValueError, match="mob"):
        ct.scene("sword", "Zombie!")


def _event(seq, type, **data):
    return {"seq": seq, "at": 0, "type": type, "data": data}


def test_summary_adds_the_steps_and_keeps_the_order_of_actions():
    events = [
        _event(1, "defense", action="fight", reason="fighting the zombie"),
        _event(2, "defense_step", action="fight", ok=True, kills=0, hits=2, crits=1,
               ticks=40, health=18.0, damage=12.5, flees=1, closest=3.4),
        _event(3, "chat_out", text="hi"),
        _event(4, "defense_step", action="fight", ok=True, kills=1, hits=1, crits=1,
               ticks=25, health=17.0, end="clear", damage=7.5, flees=1, closest=4.1,
               raises=3, block_ticks=40),
    ]  # fmt: skip

    s = ct.summarize(events)

    assert s == {
        "actions": ["fight"],
        "steps": 2,
        "kills": 1,
        "hits": 3,
        "crits": 2,
        "shots": 0,
        "damage": 20.0,
        "jumps": 0,
        "ticks": 65,
        "flees": 2,
        "raises": 3,  # the shield: times raised, and ticks up
        "block_ticks": 40,
        "closest": 3.4,  # the nearest any step let its target come
        "health": 17.0,
        "ends": ["clear"],
        "failures": [],
    }


def test_summary_keeps_the_charges_evidence():
    # a lance fight reports its moves (ticks each) and its first charge hits
    hit = {"tick": 31, "eye": 3.9, "dealt": 8.0, "speed": 5.6, "after": "charge"}
    events = [
        _event(1, "defense", action="fight", reason="engage"),
        _event(2, "defense_step", action="fight", ok=False, reason="low_health",
               lance={"back": 20, "charge": 9}, charge_log=[hit]),
        _event(3, "defense", action="fight", reason="engage"),
        _event(4, "defense_step", action="fight", kills=1,
               lance={"charge": 5, "melee": 12}, charge_log=[hit]),
    ]  # fmt: skip

    s = ct.summarize(events)

    assert s["lance"] == {"back": 20, "charge": 14, "melee": 12}
    assert s["charge_log"] == [hit, hit]
    assert "lance" not in ct.summarize(events[:1])  # only a lance fight has one


def test_summary_records_failed_steps_and_escape_jumps():
    events = [
        _event(1, "defense", action="escape", reason="running"),
        _event(2, "defense_step", action="escape", ok=False, reason="cornered",
               jumps=3, ticks=30),
        _event(3, "defense", action="walk_away", reason="walking"),
        _event(4, "defense_step", action="walk_away"),
    ]  # fmt: skip

    s = ct.summarize(events)

    assert s["actions"] == ["escape", "walk_away"]
    assert s["failures"] == ["escape: cornered"]
    assert (s["jumps"], s["ticks"], s["health"]) == (3, 30, None)
    assert s["closest"] is None  # no fight step reported one


def _status(job=None, queue=(), active=None, resting=0.0, position=None):
    return {"job": job, "queue": list(queue), "position": position,
            "defense": {"active": active, "resting": resting}}  # fmt: skip


QUIET = _status()


class FakeClock:
    def __init__(self):
        self.now = 0.0

    def __call__(self):
        return self.now


class FakeClient:
    """Plays back a scripted event feed; each events() call is one wait."""

    def __init__(self, clock, feed=(), job=None, trial_ok=True, statuses=()):
        self.clock = clock
        self.feed = list(feed)  # [(at_time, event)]
        self.job = job
        self.trial_ok = trial_ok
        self.armor = 0
        self.statuses = list(statuses)  # each status call takes the next; then quiet
        self.trials, self.calls, self.waits = [], [], []
        self.status_at, self.trial_at = [], None
        self.order = []  # trial and call requests, in the order sent

    def trial(self, spec):
        self.order.append("clear" if set(spec) == {"clear"} else "scene")
        if set(spec) == {"clear"}:
            self.trials.append(spec)
            return {"ok": True, "result": {"cleared": 2}}
        if spec == {"scene": "none"}:
            self.order[-1] = "restore"
            self.trials.append(spec)
            return {"ok": True, "result": {"scene": {"restored": 7}}}
        self.trial_at = self.clock.now
        self.trials.append(spec)
        if not self.trial_ok:
            return {"ok": False, "error": "trial failed: unknown_entity"}
        return {"ok": True, "result": {"summoned": [{"type": "x", "uuid": "u1"}],
                                       "wear": {"armor": self.armor}}}  # fmt: skip

    def events(self, after=0, wait=0.0):
        ready = [e for at, e in self.feed if at <= self.clock.now + wait]
        out = [e for e in ready if e["seq"] > after]
        if not out:
            self.clock.now += wait
        else:
            self.clock.now = max(self.clock.now, max(
                at for at, e in self.feed if e in out))  # fmt: skip
        latest = max([after] + [e["seq"] for e in ready])
        return {"latest": latest, "events": out}

    def call(self, intent, args=None, key=None, source="mcp"):
        if intent == "status":
            self.status_at.append(self.clock.now)
            state = self.statuses.pop(0) if self.statuses else QUIET
            return {"ok": True, "result": state}
        self.order.append(intent)
        self.calls.append((intent, args, source))
        return {"ok": True, "result": {"job": {"id": "j1", "state": "queued"}}}

    def wait_job(self, job_id, wait=0.0):
        self.waits.append((job_id, wait))
        self.clock.now += 3.0
        return self.job


def test_a_hostile_trial_ends_at_the_kill():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight", reason="fighting the zombie")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=1, hits=3,
                     crits=2, ticks=50, health=19.0, end="clear")),
        (9.0, _event(3, "defense_step", action="fight", ok=True, kills=0)),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie", timeout=60, clock=clock)

    assert client.trials == [ct.scene("sword", "zombie")]
    assert out["weapon"] == "sword" and out["mob"] == "zombie"
    assert out["killed"] is True and out["end"] == "killed"
    assert (out["kills"], out["crits"], out["steps"]) == (1, 2, 1)
    assert out["seconds"] == pytest.approx(2.0)
    assert out["armor"] == 0


def test_a_trial_row_and_its_cell_carry_the_armor_worn():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight", reason="fighting the zombie")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=1, hits=3)),
    ])  # fmt: skip
    client.armor = 15  # a full iron set on: what the ravager trials lacked

    out = ct.run_one(client, "sword+armor", "zombie", timeout=60, clock=clock)

    assert out["armor"] == 15
    assert ct.summary([out])["sword+armor/zombie"]["armor"] == 15


def test_a_defence_that_ended_early_says_who_was_left():
    clock = FakeClock()
    left = [{"type": "minecraft:vindicator", "distance": 17.2, "seen": True}]
    client = FakeClient(clock, feed=[
        (1.0, _event(1, "defense", action="fight", reason="fighting the vindicator")),
        (3.0, _event(2, "defense_step", action="fight", ok=True, kills=1)),
        (3.1, _event(3, "defense_end", end="clear", steps=1, job=None, left=left)),
    ])  # fmt: skip

    out = ct.run_one(client, "spear", "vindicator*2", timeout=60, clock=clock)

    assert out["end"] == "defense_clear" and out["left"] == left


def test_a_hostile_trial_ends_with_the_defence_when_nothing_is_killed():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (1.0, _event(1, "defense", action="escape", reason="running")),
        (3.0, _event(2, "defense_step", action="escape", ok=True, end="clear",
                     jumps=6)),
        (3.1, _event(3, "defense_end", end="clear", steps=1, job=None)),
    ])  # fmt: skip

    out = ct.run_one(client, "bow", "zombie", timeout=60, clock=clock)

    assert out["killed"] is False and out["end"] == "defense_clear"
    assert out["actions"] == ["escape"] and out["jumps"] == 6
    assert out["seconds"] == pytest.approx(3.1)


def test_a_mob_left_alive_is_cleared_at_once():
    # live: a skeleton a spear escaped from shot the bot dead during the next
    # trial's walk back to the arena
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (1.0, _event(1, "defense", action="fight")),
        (3.0, _event(2, "defense_end", end="clear", steps=1, job=None)),
    ])  # fmt: skip

    out = ct.run_one(client, "spear", "skeleton", timeout=60, clock=clock)

    assert client.trials == [ct.scene("spear", "skeleton"), {"clear": ct.CLEANUP}]
    assert out["cleanup"] == {"cleared": 2}


def test_a_trial_past_its_time_clears_its_mobs_after_the_stop():
    clock = FakeClock()
    client = FakeClient(clock)

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert client.order == ["scene", "stop", "clear"]
    assert out["cleanup"] == {"cleared": 2}


def test_a_cleanup_the_body_refuses_is_recorded():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_end", end="died", steps=0, job=None)),
    ])  # fmt: skip
    scene = client.trial
    client.trial = lambda spec: (
        {"ok": False, "error": "trial failed: body_not_ready"}
        if set(spec) == {"clear"}
        else scene(spec)
    )

    out = ct.run_one(client, "sword", "creeper", timeout=60, clock=clock)

    assert out["cleanup"] == {"error": "trial failed: body_not_ready"}


def test_a_kill_reported_in_the_last_step_wins_over_the_defence_end():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (1.0, _event(2, "defense_step", action="fight", ok=True, kills=1)),
        (1.0, _event(3, "defense_end", end="clear", steps=1, job=None)),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie", timeout=60, clock=clock)

    assert out["killed"] is True and out["end"] == "killed"


def test_a_death_in_the_trial_is_its_end_at_once():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_end", end="died", steps=0, job=None)),
        (8.0, _event(3, "defense", action="fight")),  # never waited for
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "creeper", timeout=60, clock=clock)

    assert out["end"] == "defense_died" and out["killed"] is False
    assert out["seconds"] == pytest.approx(2.0) and clock.now == pytest.approx(2.0)


def test_the_end_of_a_defence_begun_before_the_trial_is_not_its_end():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.2, _event(1, "defense_end", end="clear", steps=3, job=None)),
        (6.0, _event(2, "defense", action="fight")),  # a later poll than the end
        (7.0, _event(3, "defense_step", action="fight", ok=True, kills=1)),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "skeleton", timeout=60, clock=clock)

    assert out["end"] == "killed" and out["actions"] == ["fight"]


def test_a_defence_taken_up_again_after_its_end_is_followed_to_the_kill():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=0, shots=4)),
        (2.1, _event(3, "defense_end", end="clear", steps=1, job=None)),
        (3.0, _event(4, "defense", action="fight")),  # the mob came back in sight
        (6.0, _event(5, "defense_step", action="fight", ok=True, kills=1, shots=3)),
    ])  # fmt: skip

    out = ct.run_one(client, "bow", "zombie", timeout=60, clock=clock)

    assert out["end"] == "killed" and out["actions"] == ["fight", "fight"]
    assert out["shots"] == 7 and out["seconds"] == pytest.approx(6.0)


def test_the_trial_waits_for_a_quiet_bot_before_setting_the_scene():
    clock = FakeClock()
    client = FakeClient(clock, statuses=[
        _status(job={"id": "j0", "state": "running"}),
        _status(active="fighting the zombie"),
        _status(resting=4.0),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert len(client.status_at) == 4  # three busy, then quiet
    assert client.trial_at == client.status_at[-1] > client.status_at[2] + 3.9
    assert out["settled"] is True and out["settle"] == pytest.approx(client.trial_at)


def test_the_trial_waits_for_a_dead_bot_to_respawn():
    # live: the scene after a lost fight was refused (the body was respawning)
    clock = FakeClock()
    respawning = {**QUIET, "body_state": "spawning"}
    client = FakeClient(clock, statuses=[respawning, respawning])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert len(client.status_at) == 3 and out["settled"] is True


def test_a_dead_bot_is_waited_for_though_its_last_snapshot_says_ready():
    # status merges the last published body snapshot ("ready") with the session
    # state, which turns "died" at once and "ready" only once the body is back
    clock = FakeClock()
    dead = {**QUIET, "body_state": "ready", "session": "died"}
    client = FakeClient(clock, statuses=[dead, dead, {**QUIET, "session": "ready"}])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert len(client.status_at) == 3 and out["settled"] is True


def test_a_bot_that_will_not_settle_is_stopped_once_then_the_trial_goes_on():
    clock = FakeClock()
    busy = _status(job={"id": "j0", "state": "running"})
    client = FakeClient(clock, statuses=[busy] * 1000)

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert client.calls[0] == ("stop", {}, "api")
    assert out["settled"] is False and client.trials  # measured, flagged


def test_a_hostile_trial_with_no_reaction_times_out():
    clock = FakeClock()
    client = FakeClient(clock)

    out = ct.run_one(client, "sword", "zombie", timeout=20, clock=clock)

    assert out["end"] == "timeout" and out["steps"] == 0
    assert clock.now >= 20


def test_events_before_the_trial_are_not_counted():
    clock = FakeClock()
    old = _event(7, "defense_step", action="fight", ok=True, kills=5)
    client = FakeClient(clock, feed=[
        (-1.0, old),
        (0.5, _event(8, "defense", action="fight")),
        (1.0, _event(9, "defense_step", action="fight", ok=True, kills=1)),
    ])  # fmt: skip

    out = ct.run_one(client, "axe", "skeleton", timeout=30, clock=clock)

    assert out["kills"] == 1


def test_an_animal_trial_hunts_through_gather():
    clock = FakeClock()
    job = {"id": "j1", "state": "succeeded", "result": {"gathered": 1},
           "error": None, "started_at": 10.0, "finished_at": 14.5}  # fmt: skip
    client = FakeClient(clock, job=job)

    out = ct.run_one(client, "axe", "pig", timeout=60, clock=clock)

    assert client.calls == [("gather", {"item": M + "porkchop", "count": 1}, "api")]
    assert client.waits == [("j1", 60)]
    assert out["killed"] is True and out["end"] == "succeeded"
    assert out["seconds"] == pytest.approx(4.5)
    assert out["job"] == {"state": "succeeded", "result": {"gathered": 1},
                          "error": None}  # fmt: skip


def test_an_animal_trial_that_fails_reports_the_error():
    clock = FakeClock()
    job = {
        "id": "j1",
        "state": "failed",
        "result": None,
        "error": "I can't find a pig",
        "started_at": 1.0,
        "finished_at": 2.0,
    }
    client = FakeClient(clock, job=job)

    out = ct.run_one(client, "sword", "cow", timeout=60, clock=clock)

    assert client.calls[0][1] == {"item": M + "beef", "count": 1}
    assert out["killed"] is False and out["end"] == "failed"
    assert out["job"]["error"] == "I can't find a pig"
    assert client.trials == [ct.scene("sword", "cow")]  # an animal left is harmless
    assert "cleanup" not in out


def test_a_hunt_past_its_time_is_stopped():
    clock = FakeClock()
    client = FakeClient(clock, job={"id": "j1", "state": "running"})

    out = ct.run_one(client, "sword", "pig", timeout=10, clock=clock)

    assert out["end"] == "timeout" and out["killed"] is False
    assert [w for _, w in client.waits] == [10, 7, 4, 1]
    assert client.calls[-1] == ("stop", {}, "api")


def test_a_hostile_trial_past_its_time_is_stopped():
    clock = FakeClock()
    client = FakeClient(clock)

    ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert client.calls == [("stop", {}, "api")]


def test_a_refused_hunt_reports_why():
    clock = FakeClock()
    client = FakeClient(clock)
    client.call = lambda *a, **k: {"ok": False, "error": "busy"}

    out = ct.run_one(client, "axe", "cow", timeout=10, clock=clock)

    assert (out["end"], out["error"]) == ("refused", "busy")


def test_a_hunt_whose_job_vanished_says_so():
    clock = FakeClock()
    client = FakeClient(clock, job=None)

    assert ct.run_one(client, "axe", "sheep", timeout=10, clock=clock)["end"] == (
        "lost_job"
    )


def test_a_bot_away_from_the_arena_walks_back_before_the_scene():
    clock = FakeClock()
    far = _status(position=[110.4, 64.0, -20.7])
    client = FakeClient(clock, job={"state": "succeeded"}, statuses=[far, far])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    gotos = [c for c in client.calls if c[0] == "goto"]
    # queued, not "now": a bot the scene op just brought home from the End is not
    # ready for a tick or more, and a job that replaces the running one is refused
    assert gotos == [("goto", {"x": 100, "y": 64, "z": -20, "when": "next"}, "api")]
    # measured across, from the arena block's centre; any trial mob still about
    # is cleared before the walk, so none shoots the bot on the way
    assert out["arena"] == {"from": pytest.approx(9.97, abs=0.01),
                            "end": "succeeded", "cleared": 2}  # fmt: skip
    # the last fight's craters are filled first: a blasted column has no ground to
    # walk back to
    assert client.order[:3] == ["clear", "restore", "goto"]
    assert client.trial_at is not None and client.trial_at >= 3.0  # after the walk


def test_a_bot_in_a_hole_at_the_arena_climbs_out_before_the_scene():
    # a bot that burrowed after the last fight is on the spot but sees no mob from it
    clock = FakeClock()
    down = _status(position=[100.5, 61.0, -19.5])
    client = FakeClient(clock, job={"state": "succeeded"}, statuses=[down, down])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert [c[1] for c in client.calls if c[0] == "goto"] == [
        {"x": 100, "y": 64, "z": -20, "when": "next"}
    ]
    assert out["arena"]["end"] == "succeeded"


def test_a_bot_within_the_arena_slack_stays_where_it_is():
    clock = FakeClock()
    near = _status(position=[101.5, 64.0, -18.5])
    client = FakeClient(clock, statuses=[near, near])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert [c for c in client.calls if c[0] == "goto"] == []
    assert out["arena"] == {"from": pytest.approx(1.41, abs=0.01), "end": "there"}


def test_a_bot_that_cannot_reach_the_arena_fights_no_trial():
    clock = FakeClock()
    far = _status(position=[130.0, 64.0, -20.0])
    client = FakeClient(clock, job={"state": "failed", "error": "no_path"},
                        statuses=[far, far])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert out["arena"]["end"] == "failed" and out["arena"]["error"] == "no_path"
    assert out["end"] == "arena_unreached" and out["killed"] is False
    assert out["error"] == "arena_unreached: no_path"
    assert "scene" not in client.order


def test_a_crew_with_a_bot_short_of_the_arena_fights_no_trial():
    clock = FakeClock()
    far = _status(position=[130.0, 64.0, -20.0])
    fleet = FakeFleet(clock, present=["trial1", "trial2"],
                      jobs={"j1": {"state": "failed", "error": "no_path"}},
                      statuses=[far] * 6)  # fmt: skip

    out = ct.run_one(fleet, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20), stage=ct.Stage(crew=2))  # fmt: skip

    assert out["end"] == "arena_unreached" and out["killed"] is False
    assert out["fail_reason"] == "arena_unreached: trial1: no_path"
    assert out["arena"]["end"] == "failed"
    assert fleet.teams_set == [] and "scene" not in fleet.order


def test_a_walk_back_past_its_time_is_stopped():
    clock = FakeClock()
    far = _status(position=[130.0, 64.0, -20.0])
    client = FakeClient(clock, job={"state": "running"}, statuses=[far, far])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert out["arena"]["end"] == "timeout"
    assert out["error"] == "arena_unreached: timeout"
    assert ("stop", {}, "api") in client.calls
    assert clock.now >= ct.ARENA_WAIT


def test_a_bot_with_no_known_position_is_not_walked():
    clock = FakeClock()
    client = FakeClient(clock)

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert [c for c in client.calls if c[0] == "goto"] == []
    assert out["arena"] == {"from": None, "end": "unknown"}


def test_without_an_arena_the_trial_never_walks():
    clock = FakeClock()
    client = FakeClient(clock, statuses=[_status(position=[500.0, 64.0, 0.0])])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock)

    assert [c for c in client.calls if c[0] == "goto"] == []
    assert "arena" not in out


def test_the_arena_is_the_bots_position_when_none_is_named():
    clock = FakeClock()
    client = FakeClient(clock, statuses=[_status(position=[12.7, 70.0, -3.2])])

    assert ct.locate(client) == (12, 70, -4)
    assert ct.locate(FakeClient(clock)) is None


def test_a_bot_left_in_the_end_goes_home_before_its_spot_becomes_the_arena():
    """The last dragon fight leaves the bot on the End island. "scene none" takes it
    back to the overworld, so an End position is no arena: every later repeat would
    walk to those numbers in the wrong world."""

    class LeftInTheEnd(FakeClient):
        def call(self, intent, args=None, key=None, source="mcp"):
            home = {"scene": "none"} in self.trials
            self.statuses = [
                _status(position=[1024.5, -60.0, 1029.5] if home else [13, 65, -4])
            ]
            return super().call(intent, args, key, source)

    client = LeftInTheEnd(FakeClock())

    assert ct.locate(client) == (1024, -60, 1029)
    assert client.trials == [{"scene": "none"}]


def test_an_operator_names_the_arena_as_three_whole_numbers():
    assert ct.parse_arena("12,64,-3") == (12, 64, -3)
    assert ct.parse_arena(" 12, 64 ,-3 ") == (12, 64, -3)
    for bad in ("12,64", "a,b,c", "1.5,64,2", "1,2,3,4", ""):
        with pytest.raises(ValueError):
            ct.parse_arena(bad)


def test_the_matrix_passes_its_arena_and_records_it(tmp_path):
    seen = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None):
        seen.append(arena)
        return {"weapon": weapon, "mob": mob, "end": "killed"}

    path = ct.run_matrix(object(), ["sword"], ["zombie"], out_dir=tmp_path,
                         timeout=5, run_one=one, arena=(1, 2, 3))  # fmt: skip

    import json

    assert seen == [(1, 2, 3)]
    assert json.loads(path.read_text(encoding="utf-8"))["arena"] == [1, 2, 3]


def test_the_matrix_echoes_a_header_once_then_rows(tmp_path):
    printed = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None):
        return {"weapon": weapon, "mob": mob, "end": "killed"}

    ct.run_matrix(object(), ["sword"], ["zombie", "skeleton"], out_dir=tmp_path,
                  timeout=5, run_one=one, echo=printed.append)  # fmt: skip

    assert [len(p.splitlines()) for p in printed] == [3, 1]


def test_a_refused_scene_is_reported_and_nothing_is_watched():
    clock = FakeClock()
    client = FakeClient(clock, trial_ok=False)

    out = ct.run_one(client, "sword", "zombie", timeout=60, clock=clock)

    assert out["end"] == "scene_refused"
    assert out["error"] == "trial failed: unknown_entity"
    assert client.calls == [] and clock.now == 0


def test_the_matrix_runs_every_pair_and_writes_one_file(tmp_path):
    clock = FakeClock()
    seen = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None):
        seen.append((weapon, mob))
        return {"weapon": weapon, "mob": mob, "end": "killed", "killed": True}

    path = ct.run_matrix(
        object(),
        ["sword", "bow"],
        ["zombie", "pig"],
        out_dir=tmp_path,
        timeout=5,
        clock=clock,
        run_one=one,
    )

    assert seen == [("sword", "zombie"), ("sword", "pig"), ("bow", "zombie"),
                    ("bow", "pig")]  # fmt: skip
    import json

    data = json.loads(path.read_text(encoding="utf-8"))
    assert [r["weapon"] + "/" + r["mob"] for r in data["trials"]] == [
        "sword/zombie", "sword/pig", "bow/zombie", "bow/pig"
    ]  # fmt: skip
    assert path.parent == tmp_path


def test_the_table_has_a_row_per_trial():
    rows = [
        {"weapon": "sword", "mob": "zombie", "end": "killed", "killed": True,
         "actions": ["fight"], "kills": 1, "hits": 3, "crits": 2, "shots": 0,
         "health": 18.0, "seconds": 4.2},
        {"weapon": "bow", "mob": "pig", "end": "failed", "killed": False,
         "seconds": 1.0},
    ]  # fmt: skip

    text = ct.table(rows)

    lines = text.splitlines()
    assert len(lines) == 4  # header, rule, two rows
    assert "sword" in lines[2] and "fight" in lines[2] and "4.2" in lines[2]
    assert "failed" in lines[3]


# --- groups of mobs, repeats, the per-cell summary and the baseline compare


def test_a_group_names_each_mob_and_counts():
    assert ct.group("zombie") == ["zombie"]
    assert ct.group("zombie*3") == ["zombie"] * 3
    assert ct.group("zombie*2+skeleton") == ["zombie", "zombie", "skeleton"]
    for bad in ("zombie*0", "zombie*9", "+zombie", "zombie**2", "Zombie"):
        with pytest.raises(ValueError):
            ct.group(bad)


def test_a_group_scene_summons_each_a_block_further_off():
    spec = ct.scene("sword", "zombie*2+creeper")
    assert spec["summon"] == [
        {"type": M + "zombie", "distance": ct.DISTANCE, "helmet": True},
        {"type": M + "zombie", "distance": ct.DISTANCE + 1, "helmet": True},
        {"type": M + "creeper", "distance": ct.DISTANCE + 2, "helmet": False},
    ]


def test_a_mob_in_the_lava_ring_stands_inside_it_with_the_bot():
    ring = ct.Stage(scene="lava-ring")
    assert ct.scene("sword", "zombie", stage=ring)["summon"][0]["distance"] == 3
    other = ct.scene("sword", "zombie", stage=ct.Stage(scene="corridor"))
    assert other["summon"][0]["distance"] == ct.DISTANCE
    asked = ct.scene("sword", "zombie", distance=5, stage=ring)
    assert asked["summon"][0]["distance"] == 5


def test_an_animal_is_hunted_alone():
    with pytest.raises(ValueError, match="alone"):
        ct.scene("sword", "pig+zombie")


def test_a_group_trial_ends_when_every_mob_is_killed():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=1)),
        (2.1, _event(3, "defense_end", end="clear", steps=1, job=None)),
        (2.5, _event(4, "defense", action="fight")),
        (6.0, _event(5, "defense_step", action="fight", ok=True, kills=1)),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie*2", timeout=60, clock=clock)

    assert out["killed"] is True and out["kills"] == 2
    assert out["seconds"] == pytest.approx(6.0)
    # timed when its batch of events arrives, as the last kill is
    assert 2.0 <= out["first_kill"] < out["seconds"]


def test_a_raid_trial_counts_kills_by_type_so_vexes_do_not_stand_in():
    # an evoker's vexes die too: two vex kills are not the evoker's
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=2,
                     kill_types={M + "vex": 2})),
        (7.0, _event(3, "defense_step", action="fight", ok=True, kills=1,
                     kill_types={M + "evoker": 1})),
    ])  # fmt: skip

    out = ct.run_one(client, "all", "evoker", timeout=60, clock=clock)

    assert out["killed"] is True and out["seconds"] == pytest.approx(7.0)
    assert out["kill_types"] == {"evoker": 1, "vex": 2}
    assert out["kills"] == 3


def test_a_raid_trial_ends_only_when_every_kind_summoned_is_down():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=2,
                     kill_types={M + "pillager": 2})),
        (3.0, _event(3, "defense_end", end="died", steps=1, job=None)),
    ])  # fmt: skip

    out = ct.run_one(client, "all", "pillager+vindicator", timeout=60, clock=clock)

    # two pillager kills (one a stray from outside the scene) leave the vindicator
    assert out["killed"] is False and out["end"] == "defense_died"


def test_kills_a_body_reports_without_types_count_toward_any_kind():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=1,
                     kill_types={M + "pillager": 1})),
        (4.0, _event(3, "defense_step", action="fight", ok=True, kills=1)),
    ])  # fmt: skip

    out = ct.run_one(client, "all", "pillager+vindicator", timeout=60, clock=clock)

    assert out["killed"] is True and out["seconds"] == pytest.approx(4.0)


def test_summary_records_which_weapon_and_style_met_which_mob():
    events = [
        _event(1, "defense", action="fight"),
        _event(2, "defense_step", action="fight", target_type=M + "pillager",
               weapon=M + "bow", style="snipe", kills=1,
               kill_types={M + "pillager": 1}),
        _event(3, "defense_step", action="fight", target_type=M + "pillager",
               weapon=M + "bow", style="snipe", kills=0),
        _event(4, "defense_step", action="fight", target_type=M + "vindicator",
               weapon=M + "iron_sword", style="melee", kills=1,
               kill_types={M + "vindicator": 1}),
    ]  # fmt: skip

    s = ct.summarize(events)

    assert s["picks"] == {"pillager bow snipe": 2, "vindicator iron_sword melee": 1}
    assert s["kill_types"] == {"pillager": 1, "vindicator": 1}
    assert "picks" not in ct.summarize(events[:1])  # no fight step, no picks


def test_summary_adds_the_damage_taken_by_source_and_what_killed_the_bot():
    events = [
        _event(1, "defense_step", action="fight", ok=False, reason="low_health",
               hurt_by={M + "evoker_fangs": 12.0, M + "vex": 3.5}),
        _event(2, "defense_step", action="fight", ok=False, reason="died",
               hurt_by={M + "evoker_fangs": 6.0}, killed_by=M + "evoker_fangs"),
    ]  # fmt: skip

    s = ct.summarize(events)

    assert s["hurt_by"] == {"evoker_fangs": 18.0, "vex": 3.5}
    assert s["killed_by"] == "evoker_fangs"
    assert "hurt_by" not in ct.summarize([]) and "killed_by" not in ct.summarize([])


def test_the_all_kit_carries_every_weapon_the_bot_can_choose_between():
    assert ct.kit("all") == (
        ct.kit("sword") + ct.kit("axe") + ct.kit("spear") + ct.kit("bow")
    )
    with pytest.raises(ValueError, match="weapon"):
        ct.kit("all+sword")


def test_a_kit_may_add_a_loyal_trident_a_shield_and_a_set_of_armor():
    assert ct.kit("trident") == [{"item": M + "trident", "count": 1,
                                  "enchantments": {M + "loyalty": 3}}]  # fmt: skip
    assert ct.kit("sword+shield") == ct.kit("sword") + [
        {"item": M + "shield", "count": 1}
    ]
    assert ct.kit("armor", tier="diamond") == [
        {"item": M + f"diamond_{piece}", "count": 1}
        for piece in ("helmet", "chestplate", "leggings", "boots")
    ]
    # the cell name says what it carried: compared apart from the bare kit
    assert ct.kit("all+armor+shield") == ct.kit("all") + ct.kit("armor") + ct.kit(
        "shield"
    )
    with pytest.raises(ValueError, match="weapon"):
        ct.kit("fist+armor")


def test_a_group_trial_with_one_left_alive_is_not_a_kill():
    clock = FakeClock()
    client = FakeClient(clock, feed=[
        (0.5, _event(1, "defense", action="fight")),
        (2.0, _event(2, "defense_step", action="fight", ok=True, kills=1)),
        (2.1, _event(3, "defense_end", end="died", steps=1, job=None)),
    ])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie+skeleton", timeout=60, clock=clock)

    assert out["killed"] is False and out["end"] == "defense_died"
    assert out["kills"] == 1


def test_repeats_go_round_the_whole_matrix_each_time(tmp_path):
    seen = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None):
        seen.append((weapon, mob))
        return {"weapon": weapon, "mob": mob, "end": "killed", "killed": True,
                "seconds": 3.0}  # fmt: skip

    path = ct.run_matrix(object(), ["sword", "bow"], ["zombie"], out_dir=tmp_path,
                         timeout=5, run_one=one, repeat=2)  # fmt: skip

    import json

    assert seen == [("sword", "zombie"), ("bow", "zombie")] * 2
    data = json.loads(path.read_text(encoding="utf-8"))
    assert [r["repeat"] for r in data["trials"]] == [1, 1, 2, 2]
    assert data["repeat"] == 2
    assert data["summary"]["sword/zombie"]["n"] == 2


def _row(weapon, mob, killed=True, seconds=3.0, health=20.0, **more):
    end = "killed" if killed else "timeout"
    return {"weapon": weapon, "mob": mob, "killed": killed, "seconds": seconds,
            "health": health, "end": end, **more}  # fmt: skip


@pytest.mark.parametrize("end", ["arena_unreached", "scene_refused"])
def test_a_trial_never_fought_is_no_loss(end):
    unfought = {**_row("E", "wither", killed=False), "end": end}
    won = _row("E", "wither", seconds=40.0, health=12.0)

    cell = ct.summary([won, unfought])["E/wither"]
    assert (cell["n"], cell["killed"], cell["kill_rate"]) == (2, 1, 1.0)
    assert cell["ends"][end] == 1  # still listed

    none = ct.summary([{**unfought, "stopped_identical": "twice"}])
    assert none["E/wither"]["kill_rate"] is None
    assert none["E/wither"]["stopped_identical"] == "twice"
    base = ct.summary([won])
    assert ct.compare(none, base) == [] and ct.compare(base, none) == []
    assert "E/wither" in ct.summary_table(none)


def test_a_cell_summary_has_the_rates_and_spreads():
    rows = [
        _row("sword", "zombie", seconds=s, health=h, hits=4, crits=c, flees=0)
        for s, h, c in ((2.0, 20, 4), (3.0, 18, 2), (4.0, 16, 3), (10.0, 12, 0))
    ] + [_row("sword", "zombie", killed=False, seconds=90.0, health=4.0,
              failures=["fight: unreachable"])]  # fmt: skip

    cell = ct.summary(rows)["sword/zombie"]

    assert (cell["n"], cell["killed"]) == (5, 4)
    assert cell["kill_rate"] == pytest.approx(0.8)
    # time to kill, over the kills only
    assert cell["seconds"]["median"] == pytest.approx(3.5)
    assert cell["seconds"]["min"] == 2.0 and cell["seconds"]["max"] == 10.0
    assert cell["seconds"]["p90"] == pytest.approx(10.0)
    assert cell["health"]["min"] == 4.0
    assert cell["crit_rate"] == pytest.approx(9 / 16)
    assert cell["ends"] == {"killed": 4, "timeout": 1}
    assert cell["failures"] == {"fight: unreachable": 1}
    assert "hurt_by" not in cell and "killed_by" not in cell


def test_a_cell_summary_has_the_damage_taken_per_trial_and_the_killers():
    rows = [
        _row("all", "evoker", killed=False, hurt_by={"evoker_fangs": 18.0},
             killed_by="evoker_fangs"),
        _row("all", "evoker", killed=False, hurt_by={"evoker_fangs": 6.0, "vex": 4.0},
             killed_by="vex"),
        _row("all", "evoker"),
    ]  # fmt: skip

    cell = ct.summary(rows)["all/evoker"]

    # per trial, over every trial of the cell
    assert cell["hurt_by"] == {"evoker_fangs": 8.0, "vex": pytest.approx(4 / 3)}
    assert cell["killed_by"] == {"evoker_fangs": 1, "vex": 1}


def test_a_regression_is_flagged_against_the_baseline():
    base = ct.summary([_row("sword", "zombie", seconds=s) for s in (2.0, 2.0, 2.0)]
                      + [_row("bow", "pig", seconds=5.0)] * 3)  # fmt: skip
    now = ct.summary(
        [_row("sword", "zombie", seconds=s) for s in (4.0, 4.0, 4.0)]
        + [_row("bow", "pig", killed=False, seconds=90.0)] * 3
    )

    flagged = {(r["cell"], r["metric"]) for r in ct.compare(now, base)}

    assert ("sword/zombie", "seconds.median") in flagged
    assert ("bow/pig", "kill_rate") in flagged
    # within the noise: nothing
    same = ct.summary([_row("sword", "zombie", seconds=s) for s in (2.0, 2.2, 2.1)])
    assert ct.compare(same, base) == []


def test_the_summary_table_has_a_row_per_cell():
    text = ct.summary_table(ct.summary([_row("sword", "zombie"), _row("bow", "pig")]))

    assert len(text.splitlines()) == 4 and "sword" in text and "pig" in text


# --- materials, the kit catalog and the mob list (the dashboard's checkboxes) ---


def test_weapons_and_armor_take_their_own_material():
    assert ct.kit("sword+armor", tier="diamond", armor="netherite") == [
        {"item": M + "diamond_sword", "count": 1},
        *({"item": M + f"netherite_{p}", "count": 1} for p in ct.ARMOR),
    ]
    assert ct.kit("spear+axe", tier="wooden") == [
        {"item": M + "wooden_spear", "count": 1},
        {"item": M + "wooden_axe", "count": 1},
    ]
    assert ct.kit("armor", armor="leather")[0] == {
        "item": M + "leather_helmet",
        "count": 1,
    }
    # bow, trident and shield have no material
    assert ct.kit("bow+trident+shield", tier="golden") == ct.kit("bow+trident+shield")


def test_the_labs_kits_are_the_lobbys_loadouts():
    """The mod makes its own (core.arena.lobby.Loadout); LoadoutTest reads this file."""
    recorded = paths.ROOT / "mcb-core/golden/arena/loadouts.json"
    for case in json.loads(recorded.read_text(encoding="utf-8"))["cases"]:
        asked = {"tier": case["tier"], "armor": case["armor"]}
        if "give" in case:
            assert ct.kit(case["parts"], **asked) == case["give"], case["parts"]
        else:
            with pytest.raises(ValueError) as refusal:
                ct.kit(case["parts"], **asked)
            assert str(refusal.value) == case["refused"]


def test_a_material_the_item_does_not_come_in_is_refused():
    with pytest.raises(ValueError, match="weapon material"):
        ct.kit("sword", tier="leather")
    with pytest.raises(ValueError, match="armor material"):
        ct.kit("armor", tier="wooden")  # no wooden armor: the armor follows the tier
    with pytest.raises(ValueError, match="armor material"):
        ct.kit("armor", armor="stone")
    assert ct.kit("sword+armor", tier="wooden", armor="leather")  # both named: fine
    assert ct.kit("sword", tier="wooden")  # no armor asked for: no armor material


def test_every_material_is_one_the_bot_fights_with():
    import re

    from mclab.paths import ROOT

    weapons_java = (
        ROOT / "mcb-core/combat/src/main/java/com/vulpine/mcb/core/combat/Weapons.java"
    ).read_text(encoding="utf-8")
    for kind in ("sword", "axe", "spear"):
        match = re.search(
            rf"Object\[\]\[\]\s+{kind}s\s*=\s*\{{(.*?)\}};",
            weapons_java,
            flags=re.DOTALL,
        )
        assert match, f"{kind}s table not found in Weapons.java"
        tiers = set(re.findall(r'\{"([a-z]+)"', match.group(1)))
        assert set(ct.WEAPON_TIERS) <= tiers
    assert ct.WEAPON_TIERS[ct.WEAPON_TIERS.index("iron")] == ct.DEFAULT_TIER
    assert set(ct.ARMOR_TIERS) >= {
        "leather",
        "chainmail",
        "iron",
        "diamond",
        "netherite",
    }


def test_the_kit_catalog_is_every_part_but_the_fist():
    assert ct.WEAPONS == (*ct.KIT_PARTS, "fist")
    for part, (label, group, text) in ct.KIT_PARTS.items():
        assert ct.kit(part), part
        assert label and text and group in ct.KIT_GROUPS
    assert ct.kit("+".join(ct.KIT_PARTS))  # every part at once is one kit


def test_every_listed_mob_sets_a_scene_and_animals_are_grouped_apart():
    for mob, group in ct.MOBS.items():
        ct.scene("fist", mob)
        assert (group == ct.ANIMALS) == (mob in ct.ANIMAL_DROPS)
    assert set(ct.ANIMAL_DROPS) <= set(ct.MOBS)


def test_the_matrix_hands_its_gear_to_every_trial_and_records_it(tmp_path):
    seen = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None):
        seen.append(gear)
        return {"weapon": weapon, "mob": mob, "end": "killed"}

    gear = {"tier": "diamond", "armor": "netherite"}
    path = ct.run_matrix(
        object(),
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        gear=gear,
    )

    import json

    assert seen == [gear]
    assert json.loads(path.read_text(encoding="utf-8"))["gear"] == gear


def test_a_trial_dresses_the_bot_in_its_gear():
    clock = FakeClock()
    client = FakeClient(clock)

    ct.run_one(
        client,
        "sword+armor",
        "zombie",
        timeout=60,
        clock=clock,
        gear={"tier": "diamond", "armor": "iron"},
    )

    assert client.trials[0] == ct.scene(
        "sword+armor", "zombie", tier="diamond", armor="iron"
    )
    assert {"item": M + "diamond_sword", "count": 1} in client.trials[0]["give"]


def test_real_host_relay_settle_and_defend_end_to_end(tmp_path, monkeypatch):
    import threading
    import time
    from collections import Counter
    from types import SimpleNamespace

    from mclab import companion_session as cs
    from mclab.companion_host import Host
    from mclab.companion_intents import Actor

    monkeypatch.setattr(cs, "await_sampled_stream", lambda bridge, timeout: {})
    monkeypatch.setattr(cs, "KEEP_EVENTS", 2)

    class Bridge:
        def __init__(self):
            self.body_id = "body-1"
            self.events = []
            self.samples = []
            self._seq = 0
            self._req_seq = 0
            self._lock = threading.Lock()
            self._pending = []
            self.resting_ticks = 0
            self.rest_until = 0.0
            self.active = None
            self.closed = False

        def queue_guard(self, kind, **data):
            with self._lock:
                self._seq += 1
                self._pending.append(
                    {"type": kind, "data": data, "sequence": self._seq}
                )

        def send(self, op, **fields):
            self._req_seq += 1
            if op == "spawn":
                self.events.append(
                    {
                        "type": "spawn_requested",
                        "data": {"request_sequence": self._req_seq},
                    }
                )
            elif op == "despawn":
                self.events.append(
                    {"type": "despawned", "data": {"request_sequence": self._req_seq}}
                )
            return {"op": op, "sequence": self._req_seq}

        def acknowledge(self, request, kind, timeout=None):
            return next(e for e in reversed(self.events) if e["type"] == kind)

        def desk(self, bot, intent, args, actor, key=None):
            """The mod's order desk, as far as a trial goes: its guard's status, and a
            stop, after which the guard rests."""
            if intent == "stop":
                self.resting_ticks = 6
                self.rest_until = time.monotonic() + 0.15
                self.queue_guard("defense_end", end="stopped", steps=0)
                self.active = None
                return {"ok": True, "result": {"stopped": None, "cancelled": []}}
            assert intent == "status"
            guard = {"active": self.active, "resting": self.resting_ticks / 20}
            return {"ok": True, "result": {"bot": bot, "defense": guard}}

        def wait(self, predicate, timeout=None):
            assert predicate(self.state())

        def http(self, path):
            return {"state": "running"}

        def state(self):
            with self._lock:
                if self.resting_ticks > 0 and time.monotonic() >= self.rest_until:
                    self.resting_ticks = 0
                batch = self._pending[:2]
                del self._pending[:2]
                self.events.extend(batch)
                resting = self.resting_ticks
            row = {
                "tick": 1,
                "state": "running",
                "body_state": "ready",
                "body": {
                    "position": [0.5, 64.0, 0.5],
                    "health": 20.0,
                    "food": 20,
                    "inventory": [],
                },
                "visible_entities": [],
                "defense": {"defending": None, "resting_ticks": resting},
            }
            self.samples.append(row)
            return row

        def trim(self, keep):
            if len(self.events) > keep:
                del self.events[:-keep]

        def close(self):
            self.closed = True

    class Body:
        def __init__(self, bridge):
            self._pos = (0, 64, 0)

        def position(self):
            return self._pos

    bridges = []

    def make_session():
        bridge = Bridge()
        bridges.append(bridge)
        return cs.Session(
            "MCBot",
            folder=tmp_path / "run",
            open_bridge=lambda _folder: bridge,
            make_body=Body,
            awareness=SimpleNamespace(payload=lambda: {"radius": 64}),
            spawn_point=lambda: (0, 64, 0),
        )

    class HostClient:
        def __init__(self, host):
            self.host = host

        def call(self, intent, args=None, key=None, source="api"):
            return self.host.call(intent, args or {}, Actor(source), key=key)

        def events(self, after=0, wait=0.0):
            return self.host.events(after=after, wait=wait)

        def trial(self, spec):
            return self.host.trial(spec)

        def wait_job(self, job_id, wait=0.0):
            return self.host.wait_job(job_id, wait)

    def order(*args):
        return bridges[0].desk(*args)

    host = Host(make_session, bot={"name": "MCBot"}, order=order, idle_s=0.01)
    host.start()
    try:
        assert host.wait_ready(5)
        bridge = bridges[0]
        client = HostClient(host)

        # 1. stop_defense sets resting_ticks -> status().defense.resting > 0;
        # settle() waits until resting reaches 0
        bridge.active = "fighting the zombie"
        assert host.status()["defense"]["active"] == "fighting the zombie"
        host.call("stop", {}, Actor("api"))
        assert host.status()["defense"]["resting"] == pytest.approx(0.3)
        settled, waited = ct.settle(client)
        assert settled is True and waited >= 0.1
        assert host.status()["defense"] == {"active": None, "resting": 0.0}

        # 2. Full trial feed through Host relay with bridge.trim(2)
        hit1 = {"tick": 12, "eye": 3.5, "dealt": 8.0, "speed": 5.5, "after": "charge"}
        hit2 = {"tick": 48, "eye": 3.1, "dealt": 9.0, "speed": 6.0, "after": None}
        after = client.events(0, wait=0)["latest"]
        started = time.monotonic()

        bridge.queue_guard("defense", action="fight", reason="fighting the evoker")
        bridge.queue_guard(
            "defense_step",
            action="fight",
            ok=True,
            weapon=M + "iron_spear",
            target_type=M + "evoker",
            style="lance",
            kills=2,
            kill_types={M + "vex": 2},
            hits=3,
            crits=1,
            shots=1,
            damage=12.0,
            ticks=30,
            flees=1,
            raises=2,
            block_ticks=25,
            health=15.0,
            hurt_by={M + "vex": 5.0},
            lance={"charge": 6},
            charge_log=[hit1],
        )

        result_box = {}
        done_ev = threading.Event()

        def run_defend():
            result_box["out"] = ct._defend(
                client, after, started, 5.0, time.monotonic, Counter(["evoker"])
            )
            done_ev.set()

        t = threading.Thread(target=run_defend)
        t.start()

        # Vexes alone must NOT finish the evoker trial
        vex_deadline = time.monotonic() + 2.0
        while not any(
            e["type"] == "defense_step" for e in host.events(after=after)["events"]
        ):
            assert time.monotonic() < vex_deadline
            time.sleep(0.005)
        time.sleep(0.05)
        assert not done_ev.is_set(), "evoker trial ended early on vex kills"

        # Next sub-batches (triggering bridge.trim(2) across polls)
        bridge.queue_guard("defense", action="escape", reason="low_health")
        bridge.queue_guard(
            "defense_step",
            action="escape",
            ok=True,
            end="clear",
            jumps=4,
            ticks=20,
            distance=10.5,
            nearest=14.0,
            health=15.0,
        )
        time.sleep(0.04)
        bridge.queue_guard("defense", action="fight", reason="fighting the evoker")
        bridge.queue_guard(
            "defense_step",
            action="fight",
            ok=False,
            reason="died",
            weapon=M + "iron_sword",
            target_type=M + "evoker",
            style="melee",
            kills=1,
            kill_types={M + "evoker": 1},
            hits=4,
            crits=1,
            shots=0,
            damage=24.0,
            ticks=40,
            flees=1,
            raises=1,
            block_ticks=15,
            health=0.0,
            hurt_by={M + "evoker_fangs": 15.0},
            killed_by=M + "evoker_fangs",
            lance={"charge": 4, "melee": 8},
            charge_log=[hit2],
        )
        bridge.queue_guard("defense_end", end="died", steps=3)

        t.join(5.0)
        assert done_ev.is_set()
        out = result_box["out"]
        assert out["killed"] is True and out["end"] == "killed"
        assert out["steps"] == 3 and out["kills"] == 3
        assert out["actions"] == ["fight", "escape", "fight"]
        assert out["kill_types"] == {"evoker": 1, "vex": 2}
        assert out["health"] == 0.0
        assert out["jumps"] == 4
        assert out["flees"] == 2
        assert out["raises"] == 3
        assert out["block_ticks"] == 40
        assert out["hurt_by"] == {"evoker_fangs": 15.0, "vex": 5.0}
        assert out["killed_by"] == "evoker_fangs"
        assert out["lance"] == {"charge": 10, "melee": 8}
        assert out["charge_log"] == [hit1, hit2]
    finally:
        host.shutdown(timeout=5)


# --- the mob ladder harness (L0): crews, staging, the ladder file ----------------
# docs/design/MOB_LADDER_2026-12-18.md section 5


def _bot_event(seq, bot, type, **data):
    return {"seq": seq, "type": type, "bot": bot, "bot_name": bot, "data": data}


class FakeFleet(FakeClient):
    """A host with several bots: the fleet event feed names the bot of each event."""

    def __init__(self, clock, feed=(), present=(), jobs=None, **kw):
        super().__init__(clock, feed=feed, **kw)
        self.present = list(present)
        self.added, self.removed, self.teams_set = [], [], []
        self.scenes = []  # (bot, spec) of every trial op
        self.bot_calls = []  # (bot, intent, args) of every call but status
        self.jobs = jobs or {}

    def bots(self):
        return [{"id": b, "name": b} for b in self.present]

    def add_bot(self, bot_id=None):
        self.present.append(bot_id)
        self.added.append(bot_id)
        return {"ok": True, "bot": {"id": bot_id, "name": bot_id}}

    def remove_bot(self, bot_id):
        self.present.remove(bot_id)
        self.removed.append(bot_id)
        return {"ok": True, "bot": {"id": bot_id}}

    def set_teams(self, teams, **kw):
        self.teams_set.append(teams)
        return {"ok": True, "teams": teams}

    def trial(self, spec, bot=None):
        self.scenes.append((bot, spec))
        return super().trial(spec)

    def call(self, intent, args=None, key=None, source="mcp", bot=None):
        if intent != "status":
            self.bot_calls.append((bot, intent, args))
        reply = super().call(intent, args, key, source)
        if intent == "attack":
            return {
                "ok": True,
                "result": {"job": {"id": f"job-{bot}", "state": "queued"}},
            }
        return reply

    def events(self, after=0, wait=0.0, bot=None, **kw):
        return super().events(after, wait)

    def wait_job(self, job_id, wait=0.0, bot=None):
        self.waits.append((job_id, wait))
        self.clock.now += 3.0
        return self.jobs.get(job_id)


def _two_bot_feed():
    return [
        (0.5, _bot_event(1, "trial1", "defense", action="fight")),
        (0.6, _bot_event(2, "trial2", "defense", action="fight")),
        (
            6.0,
            _bot_event(
                3,
                "trial1",
                "defense_step",
                action="fight",
                ok=True,
                kills=0,
                hits=2,
                health=17.0,
                hurt_by={M + "zombie": 3.0},
            ),
        ),
        (
            12.0,
            _bot_event(
                4,
                "trial2",
                "defense_step",
                action="fight",
                ok=True,
                kills=1,
                hits=4,
                health=20.0,
                end="clear",
            ),
        ),
    ]


def test_crew_sizes_are_one_to_eight_and_listed_with_commas():
    assert ct.parse_crews("1,2,4,8") == (1, 2, 4, 8)
    assert ct.parse_crews("4") == (4,)
    for bad in ("0", "9", "x", "", "2,,4", "1,1"):
        with pytest.raises(ValueError, match="crew"):
            ct.parse_crews(bad)


def test_every_scene_name_is_accepted_and_the_built_ones_come_first():
    names = (
        "flat step-4 pool alcove corridor lava-ring nether-flat fortress "
        "end-island end-city water-box pit warden-box end-fight"
    ).split()
    assert set(ct.SCENES) == set(names)
    for name in names:
        ct.Stage(scene=name).validate(["zombie"])
    assert ct.BUILT_SCENES == (
        "flat",
        "step-4",
        "pool",
        "alcove",
        "corridor",
        "lava-ring",
        "pit",
    )
    with pytest.raises(ValueError, match="scene"):
        ct.Stage(scene="moat").validate(["zombie"])


def test_the_other_staging_names_are_checked_too():
    ct.Stage(
        dimension="the_nether",
        time="midnight",
        weather="thunder",
        difficulty="hard",
        tactic="flank",
        crew=8,
    ).validate(["zombie"])
    for bad in (
        dict(dimension="mars"),
        dict(time="dusk"),
        dict(weather="fog"),
        dict(difficulty="peaceful"),
        dict(tactic="rush"),
        dict(crew=9),
        dict(crew=0),
    ):
        with pytest.raises(ValueError):
            ct.Stage(**bad).validate(["zombie"])


def test_a_boss_mob_needs_an_ordered_trial():
    for boss in ("ender_dragon", "wither", "warden", "guardian", "elder_guardian"):
        with pytest.raises(ValueError, match="--ordered"):
            ct.Stage().validate([boss])
        ct.Stage(ordered=True).validate([boss])
    ct.Stage().validate(["zombie", "skeleton*2"])  # an ordinary mob needs no order
    with pytest.raises(ValueError, match="--ordered"):
        ct.Stage().validate(["zombie*2+warden"])


def test_an_ordered_trial_takes_one_mob_alone():
    with pytest.raises(ValueError, match="one mob"):
        ct.Stage(ordered=True).validate(["zombie*2"])
    with pytest.raises(ValueError, match="hunted"):
        ct.Stage(ordered=True).validate(["pig"])


def test_the_scene_carries_the_staging_and_the_default_is_hard_and_nothing_else():
    # the owner always plays on hard: a stage with no difficulty named is hard
    assert ct.Stage().difficulty == "hard" and ct.DIFFICULTIES[0] == "hard"
    assert ct.scene("sword", "zombie", stage=ct.Stage()) == {
        **ct.scene("sword", "zombie"),
        "difficulty": "hard",
    }
    spec = ct.scene(
        "sword",
        "zombie",
        stage=ct.Stage(
            scene="pool",
            time="midnight",
            dimension="the_nether",
            weather="rain",
            difficulty="hard",
        ),
    )
    assert spec["scene"] == "pool" and spec["time"] == 18000
    assert (spec["dimension"], spec["weather"], spec["difficulty"]) == (
        "the_nether",
        "rain",
        "hard",
    )
    plain = ct.scene("sword", "zombie", stage=ct.Stage(time="noon"))
    assert "scene" not in plain and "dimension" not in plain
    assert plain["time"] == ct.DAY


def test_kit_I_is_the_iron_kit_and_E_the_endgame_one():
    iron = {g["item"] for g in ct.kit("I")}
    assert iron == {
        M + n
        for n in (
            "iron_sword iron_axe bow arrow shield iron_helmet iron_chestplate "
            "iron_leggings iron_boots cooked_beef golden_apple"
        ).split()
    }
    assert {"item": M + "arrow", "count": 64} in ct.kit("I")
    end = ct.kit("E")
    items = {g["item"] for g in end}
    for item in (
        "netherite_sword",
        "netherite_axe",
        "mace",
        "wind_charge",
        "water_bucket",
        "ender_pearl",
        "golden_apple",
        "netherite_chestplate",
        "shield",
    ):
        assert M + item in items
    assert any(g.get("potion") == M + "fire_resistance" for g in end)
    assert len(end) <= 36  # the trial op's give cap
    for g in end:
        assert len(g.get("enchantments", {})) <= 4
        assert all(1 <= lvl <= 10 for lvl in g.get("enchantments", {}).values())
    sword = next(g for g in end if g["item"] == M + "netherite_sword")
    assert sword["enchantments"][M + "sharpness"] == 5
    ct.scene("E", "zombie")  # a preset is a weapon cell like any other


def test_crew_bots_are_named_ones_then_trial_n():
    assert ct.crew_names(ct.Stage(), 3) == ["trial1", "trial2", "trial3"]
    assert ct.crew_names(ct.Stage(bots=("ann", "bob")), 4) == [
        "ann",
        "bob",
        "trial3",
        "trial4",
    ]
    assert ct.crew_names(ct.Stage(bots=("ann", "bob", "cy")), 2) == ["ann", "bob"]


def test_a_crew_trial_has_a_row_per_bot_and_the_crews_totals():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])

    out = ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert out["crew"] == 2 and out["killed"] is True and out["end"] == "killed"
    assert out["deaths"] == 0 and out["kills"] == 1
    assert [b["name"] for b in out["bots"]] == ["trial1", "trial2"]
    one, two = out["bots"]
    assert (one["hits"], one["health_end"], one["damage_taken"]) == (2, 17.0, 3.0)
    assert (two["hits"], two["died"], one["died"]) == (4, False, False)
    assert set(one) == {
        "name",
        "role",
        "died",
        "health_end",
        "damage_taken",
        "hits",
        "items_used",
    }
    assert out["seconds"] == pytest.approx(12.0)
    assert out["ttk_s"] == pytest.approx(
        12.0 - 0.6
    )  # first engagement to the last kill
    assert (out["scene"], out["dimension"], out["ordered"]) == (
        "flat",
        "overworld",
        False,
    )
    assert (out["difficulty"], out["weather"]) == ("hard", None)
    assert out["boss_phases"] == []
    assert out["fail_reason"] is None
    assert out["health"] == 17.0  # the crew's lowest
    assert out["hurt_by"] == {"zombie": 3.0}


def test_the_lead_bot_is_summoned_for_last_and_the_rest_get_the_kit_only():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])

    ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    scenes = [(b, s) for b, s in fleet.scenes if "summon" in s or "give" in s]
    assert [b for b, _ in scenes] == ["trial2", "trial1"]  # the lead summons last
    assert scenes[0][1]["summon"] == [] and scenes[0][1]["give"] == scenes[1][1]["give"]
    assert len(scenes[1][1]["summon"]) == 1


def test_a_crew_is_a_team_with_a_focus_directive_by_default():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])

    ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert fleet.teams_set == [{"trial": ["trial1", "trial2"]}]
    tactics = [(b, a) for b, i, a in fleet.bot_calls if i == "tactic"]
    assert tactics == [
        ("trial1", {"mode": "focus", "target": "zombie"}),
        ("trial2", {"mode": "focus", "target": "zombie"}),
    ]
    # the team is set before the mob is summoned; the directive names the mob, so it
    # is posted only once every scene (the lead's summon last) has been set
    assert fleet.teams_set and fleet.order.count("scene") == 2
    last_scene = max(i for i, o in enumerate(fleet.order) if o == "scene")
    assert fleet.order.index("tactic") > last_scene


def test_the_focus_tactic_follows_the_summon_of_the_mob_it_names():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])
    log = []
    trial, call = fleet.trial, fleet.call
    fleet.trial = lambda spec, bot=None: (
        log.append(("summon" if spec["summon"] else "kit", bot)),
        trial(spec, bot),
    )[1]
    fleet.call = lambda intent, args=None, key=None, source="mcp", bot=None: (
        log.append((intent, bot)) if intent == "tactic" else None,
        call(intent, args, key, source, bot),
    )[1]

    ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert log == [
        ("kit", "trial2"),
        ("summon", "trial1"),  # the lead's summon is the mob's arrival
        ("tactic", "trial1"),
        ("tactic", "trial2"),
    ]


def test_a_refused_tactic_after_the_summon_ends_the_trial_with_the_reason():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])
    call = fleet.call
    fleet.call = lambda intent, *a, **k: (
        {"ok": False, "error": "no such mob"}
        if intent == "tactic"
        else call(intent, *a, **k)
    )

    out = ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert out["end"] == "tactic_refused" and out["killed"] is False
    assert out["error"] == "no such mob"
    # the mob is already in the world: the refusal clears it rather than leave it
    assert fleet.trials[-1].get("clear") and "cleanup" in out


def test_the_hosts_bot_cap_is_not_below_the_biggest_crew():
    # a crew of 8 is bots 1..8 of one host: the Fleet's own default cap (add_bot's
    # route, companion_fleet.Fleet.add) and the mod's BodyRegistry hold 16
    import inspect
    import re
    from pathlib import Path

    from mclab import companion_fleet

    assert companion_fleet.MAX_BOTS >= ct.MAX_CREW
    assert inspect.signature(companion_fleet.Fleet).parameters["limit"].default == (
        companion_fleet.MAX_BOTS
    )
    registry = (
        Path(__file__).resolve().parents[1]
        / "mcb-body/src/main/java/com/vulpine/mcb/body/BodyRegistry.java"
    ).read_text(encoding="utf-8")
    assert int(re.search(r"MAX_BODIES = (\d+)", registry).group(1)) >= ct.MAX_CREW


def test_a_weather_that_was_staged_is_put_back_to_clear_after_each_cell(tmp_path):
    clock = FakeClock()
    fleet = FakeFleet(clock, present=["trial1"])
    seen = []

    def run_one(client, weapon, mob, timeout, clock, **kw):
        seen.append(len(client.trials))
        return {"killed": True, "end": "killed", "seconds": 1.0, "weapon": weapon,
                "mob": mob}  # fmt: skip

    ct.run_matrix(
        fleet,
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        clock=clock,
        run_one=run_one,
        stage=ct.Stage(weather="thunder"),
        repeat=2,
    )

    assert fleet.trials.count({"weather": "clear"}) == 2  # one after each cell


def test_a_scene_is_cleared_past_the_range_a_mob_notices_from():
    # live, slimes from before the run walked in from outside a 24 block clear and the
    # bot fought them instead of the ravager; a zombie notices from 35 blocks
    assert ct.scene("sword", "ravager")["clear"] == ct.CLEANUP > 35


def test_a_trial_is_fought_with_natural_spawning_off():
    # a superflat's slimes joined the ravager trials and took the bot's swings
    assert ct.scene("sword", "ravager")["natural_spawns"] == "off"


@pytest.mark.parametrize("stopped", [False, True])
def test_natural_spawning_is_put_back_once_when_the_run_ends(tmp_path, stopped):
    clock = FakeClock()
    fleet = FakeFleet(clock, present=["trial1"])

    def run_one(client, weapon, mob, timeout, clock, **kw):
        assert {"natural_spawns": "on"} not in client.trials
        if stopped:
            raise KeyboardInterrupt
        return {"killed": True, "end": "killed", "seconds": 1.0, "weapon": weapon,
                "mob": mob}  # fmt: skip

    def run():
        ct.run_matrix(fleet, ["sword"], ["zombie"], out_dir=tmp_path, timeout=5,
                      clock=clock, run_one=run_one, repeat=2)  # fmt: skip

    if stopped:
        with pytest.raises(KeyboardInterrupt):
            run()
    else:
        run()
    assert fleet.trials.count({"natural_spawns": "on"}) == 1


def test_no_weather_staged_means_no_weather_restore(tmp_path):
    clock = FakeClock()
    fleet = FakeFleet(clock, present=["trial1"])
    ct.run_matrix(
        fleet,
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        clock=clock,
        run_one=_stub({}),
        stage=ct.Stage(),
    )
    assert {"weather": "clear"} not in fleet.trials


def test_a_named_tactic_is_posted_and_auto_names_no_target():
    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])
    ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=2, tactic="flank"),
    )
    assert {a["mode"] for _, i, a in fleet.bot_calls if i == "tactic"} == {"flank"}

    clock = FakeClock()
    fleet = FakeFleet(clock, feed=_two_bot_feed(), present=["trial1", "trial2"])
    ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=2, tactic="auto"),
    )
    assert [a for _, i, a in fleet.bot_calls if i == "tactic"] == [{"mode": "auto"}] * 2


def test_a_crew_of_one_sets_no_team_and_no_directive():
    clock = FakeClock()
    feed = [
        (0.5, _bot_event(1, "trial1", "defense", action="fight")),
        (2.0, _bot_event(2, "trial1", "defense_step", action="fight", kills=1)),
    ]
    fleet = FakeFleet(clock, feed=feed, present=["trial1"])

    out = ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=1, ordered=False, bots=("trial1",)),
    )

    assert out["crew"] == 1 and out["killed"] is True
    assert fleet.teams_set == [] and not [
        c for c in fleet.bot_calls if c[1] == "tactic"
    ]


def test_a_bot_that_dies_is_a_death_and_the_crew_may_still_win_the_fight():
    clock = FakeClock()
    feed = _two_bot_feed()
    feed.insert(3, (7.0, _bot_event(4, "trial2", "defense_end", end="died", steps=1)))
    feed[4] = (12.0, _bot_event(5, "trial1", "defense_step", action="fight", kills=1))
    fleet = FakeFleet(
        clock, feed=sorted(feed, key=lambda f: f[0]), present=["trial1", "trial2"]
    )

    out = ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert out["killed"] is True and out["deaths"] == 1
    assert [b["died"] for b in out["bots"]] == [False, True]
    assert ct.summary([out])["sword/zombie|crew=2"]["wins"] == 0  # a win has no death


def test_a_crew_that_all_fall_ends_the_trial_with_the_defence():
    clock = FakeClock()
    feed = [
        (0.5, _bot_event(1, "trial1", "defense", action="fight")),
        (0.6, _bot_event(2, "trial2", "defense", action="fight")),
        (7.0, _bot_event(3, "trial1", "defense_end", end="died", steps=1)),
        (8.0, _bot_event(4, "trial2", "defense_end", end="died", steps=1)),
    ]
    fleet = FakeFleet(clock, feed=feed, present=["trial1", "trial2"])

    out = ct.run_one(
        fleet, "sword", "zombie", timeout=60, clock=clock, stage=ct.Stage(crew=2)
    )

    assert out["killed"] is False and out["end"] == "defense_died"
    assert out["deaths"] == 2 and out["ttk_s"] is None
    assert out["fail_reason"] == "defense_died"


def test_a_crew_trial_past_its_time_stops_every_bot_and_clears():
    clock = FakeClock()
    fleet = FakeFleet(clock, present=["trial1", "trial2"])

    out = ct.run_one(
        fleet, "sword", "zombie", timeout=20, clock=clock, stage=ct.Stage(crew=2)
    )

    assert out["end"] == "timeout" and out["killed"] is False
    assert (None, "stop", {}) in fleet.bot_calls or (
        "all",
        "stop",
        {},
    ) in fleet.bot_calls
    assert out["cleanup"] == {"cleared": 2}


def test_a_refused_crew_scene_is_reported_and_nothing_is_watched():
    clock = FakeClock()
    fleet = FakeFleet(clock, present=["trial1", "trial2"], trial_ok=False)

    out = ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=2, scene="fortress"),
    )

    assert out["end"] == "scene_refused" and out["killed"] is False
    assert out["error"] == "trial failed: unknown_entity"
    assert out["fail_reason"] == "trial failed: unknown_entity"
    assert out["scene"] == "fortress"


def test_an_ordered_trial_posts_an_attack_at_the_mob_and_follows_the_jobs():
    clock = FakeClock()
    done = {"state": "succeeded", "result": {"kills": 1, "hits": 4, "crits": 1}}
    fleet = FakeFleet(
        clock,
        present=["trial1", "trial2"],
        jobs={
            "job-trial1": done,
            "job-trial2": {
                "state": "succeeded",
                "result": {
                    "kills": 0,
                    "hits": 2,
                    "damage": 7.5,
                    "damage_taken": 3.0,
                    "health_end": 17.0,
                    "fights": 3,
                },
            },
        },
    )

    out = ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=2, ordered=True),
    )
    assert [b["damage_dealt"] for b in out["bots"]] == [0.0, 7.5]
    assert [b["damage_taken"] for b in out["bots"]] == [0.0, 3.0]
    assert [b["health_end"] for b in out["bots"]] == [None, 17.0]
    assert (out["damage_dealt"], out["damage_taken"], out["health"]) == (7.5, 3.0, 17.0)
    assert [b["fights"] for b in out["bots"]] == [0, 3]

    attacks = [(b, a) for b, i, a in fleet.bot_calls if i == "attack"]
    assert attacks == [("trial1", {"mob": "zombie"}), ("trial2", {"mob": "zombie"})]
    assert out["ordered"] is True and out["killed"] is True and out["end"] == "killed"
    assert out["kills"] == 1 and out["hits"] == 6 and out["crits"] == 1
    assert [b["hits"] for b in out["bots"]] == [4, 2]


def test_a_bot_that_dies_after_its_kill_counts_as_a_death_and_a_kill():
    clock = FakeClock()
    done = {"state": "succeeded", "result": {"kills": 1, "died": True}}
    fleet = FakeFleet(clock, present=["trial1"], jobs={"job-trial1": done})

    out = ct.run_one(fleet, "sword", "wither", timeout=60, clock=clock,
                     stage=ct.Stage(ordered=True, scene="pit"))  # fmt: skip

    assert out["killed"] is True and out["deaths"] == 1
    assert out["bots"][0]["died"] is True


@pytest.mark.parametrize("state", ["succeeded", "failed"])
def test_only_the_ordered_mob_wins_an_ordered_fight(state):
    """A crystal or an enderman is a kill too, but the dragon is still alive."""
    clock = FakeClock()
    types = {"minecraft:end_crystal": 2, "minecraft:enderman": 1}
    done = {"state": state, "error": "died",
            "result": {"kills": 3, "kill_types": types, "died": True}}  # fmt: skip
    fleet = FakeFleet(clock, present=["trial1"], jobs={"job-trial1": done})

    out = ct.run_one(fleet, "E", "ender_dragon", timeout=60, clock=clock,
                     stage=ct.Stage(ordered=True))  # fmt: skip

    assert out["killed"] is False
    assert out["end"] == ("no_kill" if state == "succeeded" else "failed")
    assert out["kill_types"] == {"end_crystal": 2, "enderman": 1}


def test_the_ordered_mob_among_other_kills_wins_an_ordered_fight():
    clock = FakeClock()
    types = {"minecraft:end_crystal": 4, "minecraft:ender_dragon": 1}
    done = {"state": "succeeded", "result": {"kills": 5, "kill_types": types}}
    fleet = FakeFleet(clock, present=["trial1"], jobs={"job-trial1": done})

    out = ct.run_one(fleet, "E", "ender_dragon", timeout=60, clock=clock,
                     stage=ct.Stage(ordered=True))  # fmt: skip

    assert out["killed"] is True and out["end"] == "killed"


def test_an_ordered_wither_is_kitted_then_built_by_boss_scene():
    clock = FakeClock()
    done = {"state": "succeeded", "result": {"kills": 1, "hits": 4}}
    fleet = FakeFleet(clock, present=["trial1", "trial2"],
                      jobs={"job-trial1": done, "job-trial2": done})  # fmt: skip

    out = ct.run_one(fleet, "sword", "wither", timeout=60, clock=clock,
                     stage=ct.Stage(crew=2, ordered=True, scene="pit"))  # fmt: skip

    attacks = [a for _, i, a in fleet.bot_calls if i == "attack"]
    assert attacks == [{"mob": "wither", "boss": True}] * 2
    trials = [s for _, s in fleet.scenes]
    assert all(t.get("summon") == [] for t in trials[:-1])
    assert trials[-1] == {"boss": "minecraft:wither"}
    assert out["killed"] is True


class DragonFleet(FakeFleet):
    """The End island answers "not ready" until the dragon is in the world."""

    ready_after = 3

    def trial(self, spec, bot=None):
        reply = super().trial(spec, bot)
        if "boss" not in spec:
            return reply
        asked = sum(1 for b, s in self.scenes if b == bot and "boss" in s)
        ready = asked >= self.ready_after
        step = "ready" if ready else "wait"
        return {
            "ok": True,
            "result": {"scene": "end-island", "ready": ready, "step": step},
        }


def test_an_ordered_dragon_is_fought_once_its_island_is_ready():
    clock = FakeClock()
    done = {"state": "succeeded", "result": {"kills": 1, "hits": 4}}
    fleet = DragonFleet(clock, present=["trial1", "trial2"],
                        jobs={"job-trial1": done, "job-trial2": done})  # fmt: skip

    out = ct.run_one(fleet, "sword", "ender_dragon", timeout=60, clock=clock,
                     stage=ct.Stage(crew=2, ordered=True))  # fmt: skip

    asks = [b for b, s in fleet.scenes if s == {"boss": "minecraft:ender_dragon"}]
    assert sorted(asks) == ["trial1"] * 3 + ["trial2"] * 3  # every bot is taken there
    attacks = [a for _, i, a in fleet.bot_calls if i == "attack"]
    assert attacks == [{"mob": "ender_dragon", "boss": True}] * 2
    assert out["killed"] is True and out["scene_result"]["ready"] is True


def test_a_dragon_that_never_comes_ends_the_trial_with_the_reason():
    clock = FakeClock()
    fleet = DragonFleet(clock, present=["trial1"])
    fleet.ready_after = 10**9

    out = ct.run_one(fleet, "sword", "ender_dragon", timeout=60, clock=clock,
                     stage=ct.Stage(ordered=True))  # fmt: skip

    assert "boss_not_ready" in json.dumps(out) and "wait" in json.dumps(out)
    assert not [i for _, i, _ in fleet.bot_calls if i == "attack"]


def test_the_pit_is_a_built_scene():
    assert "pit" in ct.BUILT_SCENES


def test_an_ordered_attack_that_fails_gives_the_reason():
    clock = FakeClock()
    failed = {"state": "failed", "error": "no_reach: dragon perched out of reach"}
    fleet = FakeFleet(clock, present=["trial1"], jobs={"job-trial1": failed})

    out = ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=60,
        clock=clock,
        stage=ct.Stage(crew=1, ordered=True, bots=("trial1",)),
    )

    assert out["killed"] is False and out["end"] == "failed"
    assert out["fail_reason"] == "no_reach: dragon perched out of reach"


class StoppedFleet(FakeFleet):
    """Jobs run until the crew is stopped; then each settles as ``final``."""

    def __init__(self, clock, final, **kwargs):
        super().__init__(clock, **kwargs)
        self.final = final

    def wait_job(self, job_id, wait=0.0, bot=None):
        super().wait_job(job_id, wait, bot)
        stopped = any(intent == "stop" for _, intent, _ in self.bot_calls)
        return self.final if stopped else {"state": "running"}


def _timed_out_fight(final):
    clock = FakeClock()
    fleet = StoppedFleet(clock, final, present=["trial1", "trial2"])
    return ct.run_one(
        fleet,
        "sword",
        "zombie",
        timeout=20,
        clock=clock,
        stage=ct.Stage(crew=2, ordered=True, bots=("trial1", "trial2")),
    )


def test_a_timed_out_ordered_fight_still_reports_what_was_done():
    result = {"kills": 0, "hits": 5, "shots": 64, "damage": 302.0}
    out = _timed_out_fight({"state": "cancelled", "error": "stopped", "result": result})

    assert out["end"] == "timeout" and out["killed"] is False
    assert out["fail_reason"] == "timeout"
    assert (out["shots"], out["hits"], out["damage_dealt"]) == (128, 10, 604.0)


def test_a_timed_out_fight_ends_even_when_its_job_never_settles():
    out = _timed_out_fight({"state": "running"})

    assert out["end"] == "timeout" and out["fail_reason"] == "timeout"
    assert out["shots"] == 0


def test_kit_e_carries_arrows_for_ten_crystals_and_a_dragon():
    items = ct.kit("E")

    assert sum(i["count"] for i in items if i["item"] == "minecraft:arrow") >= 256
    assert all(i["count"] <= 64 for i in items)
    assert len(items) <= ct.GIVE_CAP


def test_a_dragon_fight_brings_what_opens_the_caged_crystals():
    give = ct.scene("E", "ender_dragon")["give"]
    counts = {i["item"]: i["count"] for i in give}

    # two caged pillars, each up to 22 blocks over the island
    assert counts["minecraft:cobblestone"] >= 44
    assert "minecraft:netherite_pickaxe" in counts
    assert len(give) <= ct.GIVE_CAP
    assert ct.scene("E", "wither")["give"] == ct.kit("E"), "no other fight needs it"


def _stub(rows):
    """A run_one that plays back ``rows`` and records the stage of each trial."""
    seen = []

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None, stage=None):
        seen.append((weapon, mob, stage))
        row = rows(len(seen)) if callable(rows) else dict(rows)
        return {"weapon": weapon, "mob": mob, **row}

    one.seen = seen
    return one


def test_the_matrix_adds_the_crews_bots_once_and_removes_only_those(tmp_path):
    fleet = FakeFleet(FakeClock(), present=["trial1", "other"])
    one = _stub({"end": "killed", "killed": True, "seconds": 2.0})

    ct.run_matrix(
        fleet,
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        stage=ct.Stage(),
        crews=(1, 2, 4),
    )

    assert fleet.added == ["trial2", "trial3", "trial4"]  # trial1 was already here
    assert sorted(fleet.removed) == ["trial2", "trial3", "trial4"]
    assert fleet.present == ["trial1", "other"]
    assert [s.crew for _, _, s in one.seen] == [1, 2, 4]


def test_the_matrix_removes_its_bots_even_when_a_trial_raises(tmp_path):
    fleet = FakeFleet(FakeClock(), present=[])

    def boom(*args, **kw):
        raise RuntimeError("host went away")

    with pytest.raises(RuntimeError):
        ct.run_matrix(
            fleet,
            ["sword"],
            ["zombie"],
            out_dir=tmp_path,
            timeout=5,
            run_one=boom,
            stage=ct.Stage(),
            crews=(2,),
        )
    assert fleet.present == []


def test_a_bot_that_cannot_be_added_stops_the_run_with_the_reason(tmp_path):
    fleet = FakeFleet(FakeClock(), present=[])
    fleet.add_bot = lambda bot_id=None: {
        "ok": False,
        "error": "A server holds at most 16 bots",
    }

    with pytest.raises(RuntimeError, match="at most 16 bots"):
        ct.run_matrix(
            fleet,
            ["sword"],
            ["zombie"],
            out_dir=tmp_path,
            timeout=5,
            run_one=_stub({}),
            stage=ct.Stage(),
            crews=(8,),
        )


def test_the_matrix_records_crew_scene_and_stage_in_every_row_and_the_file(tmp_path):
    import json

    fleet = FakeFleet(FakeClock(), present=[])
    one = _stub({"end": "killed", "killed": True, "seconds": 2.0})

    path = ct.run_matrix(
        fleet,
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        stage=ct.Stage(scene="alcove"),
        crews=(1, 2),
    )

    data = json.loads(path.read_text(encoding="utf-8"))
    assert [(r["crew"], r["scene"]) for r in data["trials"]] == [
        (1, "alcove"),
        (2, "alcove"),
    ]
    assert set(data["summary"]) == {"sword/zombie", "sword/zombie|crew=2"}
    assert data["stage"]["scene"] == "alcove" and data["crews"] == [1, 2]


def _failing(reason, end="defense_clear"):
    return {"end": end, "killed": False, "fail_reason": reason, "seconds": 5.0}


def test_two_identical_failures_end_the_cell_with_a_loud_reason(tmp_path):
    printed = []
    one = _stub(_failing("no_reach: perched"))

    path = ct.run_matrix(
        object(),
        ["sword", "bow"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        repeat=6,
        stop_after_identical=2,
        echo=printed.append,
    )

    import json

    data = json.loads(path.read_text(encoding="utf-8"))
    assert [(w, m) for w, m, _ in one.seen] == [
        ("sword", "zombie"),
        ("bow", "zombie"),
    ] * 2
    last = [r for r in data["trials"] if r["weapon"] == "sword"][-1]
    assert last["stopped_identical"] == "defense_clear: no_reach: perched"
    assert (
        data["summary"]["sword/zombie"]["stopped_identical"]
        == last["stopped_identical"]
    )
    assert data["summary"]["sword/zombie"]["trials"] == 2
    assert any(
        "STOP" in p and "sword/zombie" in p and "no_reach: perched" in p
        for p in printed
    )


def test_different_failures_or_a_success_between_do_not_stop_a_cell(tmp_path):
    rows = [
        _failing("a"),
        _failing("b"),
        _failing("a"),
        {"end": "killed", "killed": True, "seconds": 1.0},
        _failing("a"),
        _failing("a", end="timeout"),
    ]
    one = _stub(lambda n: rows[n - 1])

    ct.run_matrix(
        object(),
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        repeat=6,
        stop_after_identical=2,
    )

    assert len(one.seen) == 6  # no two in a row alike


def test_the_identical_failure_stop_is_per_cell_and_can_be_switched_off(tmp_path):
    one = _stub(lambda n: _failing("x"))
    ct.run_matrix(
        object(),
        ["sword"],
        ["zombie", "creeper"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        repeat=5,
        stop_after_identical=2,
    )
    assert len(one.seen) == 4  # two each, then both cells are done

    one = _stub(lambda n: _failing("x"))
    ct.run_matrix(
        object(),
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        repeat=5,
    )
    assert len(one.seen) == 5  # no stop unless asked for


def test_a_crew_cell_stops_on_its_own_not_its_siblings(tmp_path):
    fleet = FakeFleet(FakeClock(), present=["trial1", "trial2"])

    def rows(n):
        return {"end": "killed", "killed": True, "seconds": 1.0}

    def one(client, weapon, mob, timeout, clock, arena=None, gear=None, stage=None):
        if stage.crew == 2:
            return {"weapon": weapon, "mob": mob, **_failing("slots")}
        return {"weapon": weapon, "mob": mob, **rows(0)}

    path = ct.run_matrix(
        fleet,
        ["sword"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        stage=ct.Stage(),
        crews=(1, 2),
        repeat=4,
        stop_after_identical=2,
    )

    import json

    trials = json.loads(path.read_text(encoding="utf-8"))["trials"]
    assert [r["crew"] for r in trials].count(1) == 4
    assert [r["crew"] for r in trials].count(2) == 2


def test_a_failures_reason_is_the_scene_error_or_the_first_failed_step():
    assert ct.fail_reason({"killed": True}) is None
    assert (
        ct.fail_reason({"killed": False, "end": "scene_refused", "error": "boom"})
        == "boom"
    )
    assert (
        ct.fail_reason(
            {
                "killed": False,
                "end": "defense_clear",
                "failures": ["fight: no_reach", "fight: x"],
            }
        )
        == "fight: no_reach"
    )
    assert ct.fail_reason({"killed": False, "end": "timeout"}) == "timeout"
    assert (
        ct.fail_reason({"killed": False, "end": "x", "fail_reason": "kept"}) == "kept"
    )


def _crew_row(crew=2, killed=True, ttk=4.0, deaths=0, taken=6.0, **more):
    return {
        "weapon": "sword",
        "mob": "zombie",
        "crew": crew,
        "killed": killed,
        "end": "killed" if killed else "timeout",
        "seconds": ttk,
        "ttk_s": ttk if killed else None,
        "deaths": deaths,
        "damage_taken": taken,
        **more,
    }


def test_a_crew_cell_summary_has_the_wins_ttk_deaths_and_damage():
    rows = [
        _crew_row(ttk=2.0, taken=2.0),
        _crew_row(ttk=4.0, taken=4.0),
        _crew_row(ttk=6.0, taken=6.0, deaths=1),
        _crew_row(killed=False, taken=10.0, deaths=2),
        _crew_row(ttk=10.0, taken=8.0),
    ]

    cell = ct.summary(rows)["sword/zombie|crew=2"]

    assert (cell["trials"], cell["wins"], cell["killed"]) == (
        5,
        3,
        4,
    )  # a death is no win
    assert cell["ttk_median_s"] == 5.0  # of the four kills: 2, 4, 6, 10
    assert cell["ttk_p90_s"] == 10.0
    assert (cell["deaths_total"], cell["deaths_per_trial"]) == (3, 0.6)
    assert cell["damage_taken_median"] == 6.0
    assert cell["stopped_identical"] is None


def test_a_cell_with_no_kill_has_no_ttk_and_a_legacy_row_has_no_deaths():
    cell = ct.summary([_crew_row(killed=False, taken=3.0)])["sword/zombie|crew=2"]
    assert cell["ttk_median_s"] is None and cell["ttk_p90_s"] is None
    legacy = ct.summary(
        [
            {
                "weapon": "bow",
                "mob": "pig",
                "killed": True,
                "seconds": 3.0,
                "end": "killed",
                "hurt_by": {"pig": 2.0},
            }
        ]
    )["bow/pig"]
    assert (legacy["wins"], legacy["trials"], legacy["deaths_total"]) == (1, 1, 0)
    assert legacy["ttk_median_s"] == 3.0 and legacy["damage_taken_median"] == 2.0


# --- the ladder file ----------------


def _cl():
    from mclab import combat_ladder as cl

    return cl


def _ladder_rows(
    mob="zombie", crew=2, kit="I", scene="flat", wins=10, trials=10, ttk=2.0, deaths=0
):
    rows = []
    for i in range(trials):
        won = i < wins
        rows.append(
            {
                "weapon": kit,
                "mob": mob,
                "crew": crew,
                "scene": scene,
                "killed": won,
                "end": "killed" if won else "timeout",
                "seconds": ttk,
                "ttk_s": ttk if won else None,
                "deaths": deaths if i == 0 else 0,
                "damage_taken": 4.0,
            }
        )
    return rows


def test_a_ladder_cell_key_names_mob_crew_kit_and_scene():
    cl = _cl()
    assert cl.cell_key("zombie", 2, "I", "flat") == "zombie|crew=2|kit=I|scene=flat"
    rows = _ladder_rows() + _ladder_rows(crew=4)
    assert set(cl.cells_from_trials(rows)) == {
        "zombie|crew=2|kit=I|scene=flat",
        "zombie|crew=4|kit=I|scene=flat",
    }


def test_a_ladder_cell_leaves_out_the_trials_never_fought():
    cl = _cl()
    rows = _ladder_rows(wins=2, trials=4)
    rows[2]["end"], rows[3]["end"] = "arena_unreached", "scene_refused"
    (cell,) = cl.cells_from_trials(rows).values()
    assert (cell["wins"], cell["trials"]) == (2, 2)
    assert cl.cells_from_trials(rows[2:]) == {}


def test_the_first_run_of_a_cell_is_its_best_last_and_history():
    cl = _cl()
    ladder = cl.empty()
    regressions = cl.merge(
        ladder,
        _ladder_rows(),
        trials_file="results/t1.json",
        sha="abc",
        at="2026-12-19T00:00:00Z",
    )

    cell = ladder["cells"]["zombie|crew=2|kit=I|scene=flat"]
    assert ladder["schema"] == 1 and regressions == []
    assert (
        cell["tier"] == 1 and cell["status"] == "passing" and cell["blocked_by"] is None
    )
    assert cell["best"] == {
        "wins": 10,
        "trials": 10,
        "ttk_median_s": 2.0,
        "deaths": 0,
        "trials_file": "results/t1.json",
        "sha": "abc",
    }
    assert cell["last"] == cell["best"]
    assert cell["history"] == [
        {
            "at": "2026-12-19T00:00:00Z",
            "wins": 10,
            "trials": 10,
            "ttk_median_s": 2.0,
            "deaths": 0,
            "sha": "abc",
        }
    ]


def test_a_better_run_replaces_best_and_a_worse_one_only_the_last():
    cl = _cl()
    key = "zombie|crew=2|kit=I|scene=flat"
    ladder = cl.empty()
    cl.merge(ladder, _ladder_rows(wins=8, ttk=3.0), trials_file="a", sha="1", at="t1")
    cl.merge(ladder, _ladder_rows(wins=10, ttk=2.0), trials_file="b", sha="2", at="t2")
    assert ladder["cells"][key]["best"]["trials_file"] == "b"

    regressions = cl.merge(
        ladder, _ladder_rows(wins=6, ttk=2.5), trials_file="c", sha="3", at="t3"
    )
    cell = ladder["cells"][key]
    assert cell["best"]["trials_file"] == "b" and cell["last"]["trials_file"] == "c"
    assert [h["sha"] for h in cell["history"]] == ["1", "2", "3"]
    assert cell["status"] == "failing"
    assert [(r["cell"], r["metric"], r["was"], r["now"]) for r in regressions] == [
        (key, "win_rate", 1.0, 0.6)
    ]


def test_a_slower_median_or_more_deaths_against_best_is_a_regression():
    cl = _cl()
    ladder = cl.empty()
    cl.merge(ladder, _ladder_rows(ttk=2.0), trials_file="a", sha="1", at="t1")
    slow = cl.merge(ladder, _ladder_rows(ttk=9.0), trials_file="b", sha="2", at="t2")
    assert [r["metric"] for r in slow] == ["ttk_median_s"]
    deadly = cl.merge(
        ladder, _ladder_rows(ttk=2.0, deaths=3), trials_file="c", sha="3", at="t3"
    )
    assert [r["metric"] for r in deadly] == ["deaths"]


def test_the_status_is_passing_failing_untried_or_blocked():
    cl = _cl()
    assert cl.status_of(None, None) == "untried"
    assert cl.status_of(None, "A2") == "blocked"
    good = {"wins": 9, "trials": 10, "ttk_median_s": 1.0, "deaths": 0}
    assert cl.status_of(good, None) == "passing"
    assert cl.status_of({**good, "wins": 8}, None) == "failing"
    assert cl.status_of({**good, "deaths": 1}, None) == "failing"
    assert cl.status_of({**good, "trials": 3, "wins": 3}, None) == "untried"  # too few
    assert cl.status_of({**good, "trials": 3, "wins": 2}, None) == "failing"
    assert (
        cl.status_of({**good, "wins": 5}, "L6") == "failing"
    )  # evidence beats the block


def test_a_merge_keeps_blocked_by_and_the_tier_of_the_mob():
    cl = _cl()
    ladder = cl.empty()
    key = cl.cell_key("ghast", 1, "E", "nether-flat")
    ladder["cells"][key] = {
        "tier": 3,
        "status": "blocked",
        "best": None,
        "last": None,
        "blocked_by": "L6",
        "history": [],
    }
    cl.merge(
        ladder,
        _ladder_rows(
            mob="ghast", crew=1, kit="E", scene="nether-flat", wins=2, trials=2
        ),
        trials_file="a",
        sha="1",
        at="t",
    )
    cell = ladder["cells"][key]
    assert cell["blocked_by"] == "L6" and cell["tier"] == 3
    assert cell["status"] == "untried"  # two wins of two: not yet ten trials
    assert cl.tier_of("ender_dragon") == 4 and cl.tier_of("warden") == 5
    assert cl.tier_of("zombie") == 1 and cl.tier_of("ravager") == 2
    assert cl.tier_of("nothing_known") == 0


def test_the_ladder_file_round_trips_and_a_missing_one_is_empty(tmp_path):
    cl = _cl()
    path = tmp_path / "deep" / "ladder.json"
    assert cl.load(path) == cl.empty()
    ladder = cl.empty()
    cl.merge(ladder, _ladder_rows(), trials_file="a", sha="1", at="t")
    cl.save(path, ladder)
    assert cl.load(path) == ladder
    assert not list(path.parent.glob("*.tmp"))  # written by rename, never half


def test_a_ladder_file_of_another_schema_is_refused(tmp_path):
    cl = _cl()
    path = tmp_path / "ladder.json"
    path.write_text('{"schema": 7, "cells": {}}', encoding="utf-8")
    with pytest.raises(ValueError, match="schema"):
        cl.load(path)


def test_the_ladder_prints_a_table_by_tier_and_crew():
    cl = _cl()
    ladder = cl.empty()
    for crew, wins in ((1, 10), (2, 10), (4, 6)):
        cl.merge(
            ladder, _ladder_rows(crew=crew, wins=wins), trials_file="a", sha="1", at="t"
        )
    cl.merge(
        ladder,
        _ladder_rows(mob="ghast", crew=1, kit="E", scene="nether-flat"),
        trials_file="a",
        sha="1",
        at="t",
    )
    ladder["cells"][cl.cell_key("warden", 4, "E", "warden-box")] = {
        "tier": 5,
        "status": "blocked",
        "best": None,
        "last": None,
        "blocked_by": "A2",
        "history": [],
    }

    text = cl.table(ladder)

    lines = text.splitlines()
    assert lines[0].split()[:3] == ["tier", "mob", "kit"]
    assert [c for c in ("1", "2", "4", "8") if c in lines[0].split()] == [
        "1",
        "2",
        "4",
        "8",
    ]
    zombie = next(line for line in lines if line.split()[1:2] == ["zombie"])
    assert "PASS 10/10" in zombie and "FAIL 6/10" in zombie
    assert "-" in zombie  # no crew-8 cell
    assert any("blocked A2" in line and "warden" in line for line in lines)
    tiers = [int(line.split()[0]) for line in lines[2:]]
    assert tiers == sorted(tiers)  # tier order, then mob
    assert (
        cl.table(cl.empty())
        == "the ladder is empty: run scripts/combat-trial.py --crew 1,2,4,8"
    )


def test_the_ladder_command_prints_the_file_and_filters_by_tier(tmp_path, capsys):
    cl = _cl()
    path = tmp_path / "ladder.json"
    ladder = cl.empty()
    cl.merge(ladder, _ladder_rows(), trials_file="a", sha="1", at="t")
    cl.merge(
        ladder,
        _ladder_rows(mob="warden", crew=4, kit="E", scene="warden-box"),
        trials_file="a",
        sha="1",
        at="t",
    )
    cl.save(path, ladder)

    assert cl.main(["--ladder", str(path)]) == 0
    out = capsys.readouterr().out
    assert "zombie" in out and "warden" in out
    assert cl.main(["--ladder", str(path), "--tier", "5"]) == 0
    out = capsys.readouterr().out
    assert "warden" in out and "zombie" not in out
    assert cl.main(["--ladder", str(tmp_path / "none.json")]) == 0
    assert "empty" in capsys.readouterr().out


def test_mclab_ladder_is_registered_as_a_subcommand(tmp_path, monkeypatch, capsys):
    import sys

    from mclab import cli

    path = tmp_path / "ladder.json"
    monkeypatch.setattr(sys, "argv", ["mclab", "ladder", "--ladder", str(path)])
    assert cli.main() == 0
    assert "empty" in capsys.readouterr().out


def test_a_matrix_run_updates_the_ladder_file_and_flags_regressions(tmp_path):
    import json

    cl = _cl()
    ladder_path = tmp_path / "ladder.json"
    fleet = FakeFleet(FakeClock(), present=[])
    good = _stub(
        {
            "end": "killed",
            "killed": True,
            "seconds": 2.0,
            "ttk_s": 2.0,
            "deaths": 0,
            "damage_taken": 1.0,
        }
    )
    ct.run_matrix(
        fleet,
        ["I"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=good,
        stage=ct.Stage(),
        crews=(2,),
        repeat=10,
        ladder=ladder_path,
        sha="s1",
    )
    key = "zombie|crew=2|kit=I|scene=flat"
    assert cl.load(ladder_path)["cells"][key]["status"] == "passing"

    bad = _stub({"end": "timeout", "killed": False, "seconds": 5.0, "deaths": 0})
    path = ct.run_matrix(
        fleet,
        ["I"],
        ["zombie"],
        out_dir=tmp_path,
        timeout=5,
        run_one=bad,
        stage=ct.Stage(),
        crews=(2,),
        repeat=3,
        ladder=ladder_path,
        sha="s2",
    )
    cell = cl.load(ladder_path)["cells"][key]
    assert cell["best"]["sha"] == "s1" and cell["last"]["sha"] == "s2"
    assert cell["status"] == "failing"
    record = json.loads(path.read_text(encoding="utf-8"))
    assert [r["metric"] for r in record["ladder_regressions"]] == ["win_rate"]


# --- the command line ----------------


def _script(monkeypatch):
    import importlib.util

    from mclab.paths import ROOT

    monkeypatch.setenv("MCLAB_INSTANCE", "play")
    spec = importlib.util.spec_from_file_location(
        "combat_trial_script", ROOT / "scripts/combat-trial.py"
    )
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_the_script_refuses_a_boss_without_ordered_and_an_unknown_scene(
    monkeypatch, capsys
):
    script = _script(monkeypatch)
    for argv in (
        ["--mobs", "warden", "--crew", "1"],
        ["--scene", "moat"],
        ["--crew", "3,x"],
        ["--tactic", "rush"],
        ["--kit", "Z"],
        ["--stop-after-identical", "-1"],
    ):
        with pytest.raises(SystemExit) as stop:
            script.main(argv)
        assert stop.value.code == 2


def test_the_script_hands_the_stage_crews_and_ladder_to_the_matrix(
    monkeypatch, tmp_path
):
    script = _script(monkeypatch)
    seen = {}

    class Client:
        def events(self, *a, **k):
            return {"latest": 0}

    def fake_matrix(client, weapons, mobs, **kw):
        seen.update(weapons=weapons, mobs=mobs, **kw)
        path = tmp_path / "t.json"
        path.write_text('{"summary": {}, "regressions": []}', encoding="utf-8")
        return path

    monkeypatch.setattr(
        script.ApiClient, "from_runtime", classmethod(lambda cls: Client())
    )
    monkeypatch.setattr(script.ct, "run_matrix", fake_matrix)
    monkeypatch.setattr(script.ct, "locate", lambda client: (1, 2, 3))

    code = script.main(
        [
            "--mobs",
            "zombie",
            "--kit",
            "I",
            "--crew",
            "1,2,4,8",
            "--tactic",
            "flank",
            "--scene",
            "pool",
            "--time",
            "midnight",
            "--difficulty",
            "hard",
            "--ladder",
            str(tmp_path / "l.json"),
            "--bots",
            "ann,bob",
            "--out",
            str(tmp_path),
        ]
    )

    assert code == 0
    assert seen["weapons"] == ["I"] and seen["mobs"] == ["zombie"]
    assert seen["crews"] == (1, 2, 4, 8)
    stage = seen["stage"]
    assert (stage.tactic, stage.scene, stage.time, stage.difficulty) == (
        "flank",
        "pool",
        "midnight",
        "hard",
    )
    assert stage.bots == ("ann", "bob") and stage.ordered is False
    assert str(seen["ladder"]) == str(tmp_path / "l.json")
    assert seen["stop_after_identical"] == 2  # the default: fail fast


def test_the_script_stages_hard_unless_told_otherwise(monkeypatch, tmp_path):
    script = _script(monkeypatch)
    seen = []

    class Client:
        def events(self, *a, **k):
            return {"latest": 0}

    def fake_matrix(client, weapons, mobs, **kw):
        seen.append(kw["stage"])
        path = tmp_path / "t.json"
        path.write_text('{"summary": {}, "regressions": []}', encoding="utf-8")
        return path

    monkeypatch.setattr(
        script.ApiClient, "from_runtime", classmethod(lambda cls: Client())
    )
    monkeypatch.setattr(script.ct, "run_matrix", fake_matrix)
    monkeypatch.setattr(script.ct, "locate", lambda client: (1, 2, 3))

    base = ["--mobs", "zombie", "--out", str(tmp_path)]
    assert script.main(base) == 0
    assert script.main([*base, "--difficulty", "normal", "--weather", "rain"]) == 0
    assert [s.difficulty for s in seen] == ["hard", "normal"]
    assert [s.weather for s in seen] == [None, "rain"]


def test_the_scripts_default_ladder_is_the_committed_file(monkeypatch, tmp_path):
    script = _script(monkeypatch)
    assert script.DEFAULT_LADDER.parts[-3:] == ("results", "companion", "ladder.json")
    assert script.DEFAULT_LADDER.parts[-4:-3] != ("tests",)


# --- measuring the wind-charge self-launch -------------------------------------------


def _lift_reply(peak=7.1, cooldown=10, air=16, lost=3.0):
    lift = {"method": "jump", "peak": peak, "cooldown_ticks": cooldown}
    lift |= {"air_ticks": air, "health_lost": lost}
    return {"ok": True, "result": {"lift": lift}}


class LiftClient(FakeClient):
    """Answers each measured trial with the next scripted reply."""

    def __init__(self, clock, replies):
        super().__init__(clock)
        self.replies = list(replies)

    def trial(self, spec):
        self.trials.append(spec)
        return self.replies.pop(0)


def test_a_measured_launch_scene_is_bare_ground_with_charges_only():
    spec = ct.wind_scene("sprint_jump")
    assert spec["measure"] == "wind_lift" and spec["method"] == "sprint_jump"
    assert spec["surface"] and spec["heal"] and spec["clear_inventory"]
    assert spec["give"] == [{"item": "minecraft:wind_charge", "count": ct.WIND_CHARGES}]
    assert "summon" not in spec  # no mob: the guard never takes the body from the throw
    with pytest.raises(ValueError, match="method must be one of"):
        ct.wind_scene("flying")


def test_a_launch_scene_names_its_timing_only_when_asked():
    assert "throw_after_jump" not in ct.wind_scene("jump")
    assert ct.wind_scene("jump", -2)["throw_after_jump"] == -2


def _timed(peaks):
    """A measure whose peak is by timing; the call log keeps the order."""
    calls = []

    def measure(client, method, clock, throw_after_jump=None):
        calls.append((method, throw_after_jump))
        return _sample(method, peaks[throw_after_jump])

    return measure, calls


def test_the_timing_sweep_goes_round_by_round_and_names_the_highest():
    peaks = {-1: 6.0, 0: 8.0, 1: 7.0}
    measure, calls = _timed(peaks)
    lines = []
    out = ct.sweep_wind_timing(
        None, repeat=2, timings=(-1, 0, 1), echo=lines.append, measure=measure
    )
    assert calls == [("jump", t) for t in (-1, 0, 1)] * 2
    assert {t: row["median"] for t, row in out["timings"].items()} == peaks
    assert out["timings"][0]["n"] == 2
    assert out["best"] == 0
    assert len(lines) == 6 and "throw_after_jump=0" in lines[1]


def test_the_timing_sweep_stops_on_the_same_failure_twice_running():
    def measure(client, method, clock, throw_after_jump=None):
        return {"method": method, "ok": False, "error": "launch_stuck"}

    with pytest.raises(RuntimeError, match="twice running.*launch_stuck"):
        ct.sweep_wind_timing(None, repeat=3, timings=(0, 1), measure=measure)


def test_the_script_sweeps_the_timing_and_leaves_the_table_alone(
    tmp_path, monkeypatch, capsys
):
    mod = _script(monkeypatch)
    table = tmp_path / "wind_lift.json"
    mod.WIND_TABLE = table
    replies = [_lift_reply(peak=5.0 + i) for i in range(len(ct.WIND_TIMINGS))]
    client = LiftClient(FakeClock(), replies)
    monkeypatch.setattr(mod.ApiClient, "from_runtime", classmethod(lambda cls: client))
    client.events = lambda after=0, wait=0: {"latest": 0, "events": []}
    assert mod.main(["--measure", "wind-timing", "--repeat", "1"]) == 0
    assert [t["throw_after_jump"] for t in client.trials] == list(ct.WIND_TIMINGS)
    assert f"BEST throw_after_jump={ct.WIND_TIMINGS[-1]}" in capsys.readouterr().out
    assert not table.exists()


def test_one_measured_launch_reads_the_bodys_numbers():
    client = LiftClient(
        FakeClock(), [_lift_reply(peak=6.9, cooldown=11, air=15, lost=2.5)]
    )
    row = ct.measure_one(client, "jump", client.clock)
    assert row == {"method": "jump", "ok": True, "peak": 6.9, "cooldown_ticks": 11,
                   "air_ticks": 15, "health_lost": 2.5}  # fmt: skip
    assert client.trials[0]["method"] == "jump"


def test_a_refused_launch_scene_or_a_reply_without_numbers_is_a_failed_sample():
    why = "trial failed: wind_lift no_charge"
    refused = LiftClient(FakeClock(), [{"ok": False, "error": why}])
    assert ct.measure_one(refused, "stand", refused.clock) == {
        "method": "stand",
        "ok": False,
        "error": why,
    }
    empty = LiftClient(FakeClock(), [{"ok": True, "result": {}}])
    row = ct.measure_one(empty, "stand", empty.clock)
    assert row["ok"] is False and row["error"].startswith("no measurement")


BASE = {"game": "26.3", "measured": False, "note": "UNMEASURED", "cooldown_ticks": 10,
        "peaks": {"stand": 6.0, "jump": 7.0, "sprint_jump": 7.0}}  # fmt: skip


def _sample(method, peak, cooldown=10):
    return {"method": method, "ok": True, "peak": peak, "cooldown_ticks": cooldown,
            "air_ticks": 16, "health_lost": 3.0}  # fmt: skip


def test_the_table_takes_each_methods_median_peak_and_the_median_cooldown():
    samples = [
        _sample("stand", 5.8, 11),
        _sample("stand", 6.0, 11),
        _sample("stand", 9.0, 11),
        _sample("jump", 7.4, 10),
        _sample("jump", 7.5, 12),
        _sample("sprint_jump", 7.9, 10),
        {"method": "jump", "ok": False, "error": "boom"},
    ]
    table = ct.lift_table(samples, BASE)
    assert table["peaks"] == {"stand": 6.0, "jump": 7.45, "sprint_jump": 7.9}
    assert table["cooldown_ticks"] == 11
    assert table["measured"] is True and "note" not in table
    assert (
        table["samples"]["stand"]["n"] == 3 and table["samples"]["stand"]["max"] == 9.0
    )
    assert table["game"] == "26.3"


def test_a_method_never_measured_keeps_its_estimate_and_the_table_stays_unmeasured():
    table = ct.lift_table([_sample("jump", 7.5)], BASE)
    assert table["peaks"] == {"stand": 6.0, "jump": 7.5, "sprint_jump": 7.0}
    assert table["measured"] is False and table["note"] == "UNMEASURED"
    assert ct.lift_table([], BASE)["cooldown_ticks"] == 10


def test_a_measurement_run_rewrites_the_table_after_every_round(tmp_path):
    table = tmp_path / "wind_lift.json"
    table.write_text(json.dumps(BASE), encoding="utf-8")
    rounds = iter([6.0, 6.2, 7.0, 7.2, 7.8, 8.0])
    written = []

    def measure(_client, method, _clock):
        return _sample(method, next(rounds))

    def echo(line):
        written.append(line)
        if (
            len(written) == 4
        ):  # the first round is on disk before the second's first throw
            first = json.loads(table.read_text(encoding="utf-8"))
            assert first["measured"] is True and first["peaks"]["stand"] == 6.0

    out = ct.measure_wind_lift(None, table=table, repeat=2, echo=echo, measure=measure)
    on_disk = json.loads(table.read_text(encoding="utf-8"))
    assert on_disk == out
    assert on_disk["measured"] is True
    assert on_disk["peaks"] == {"stand": 6.6, "jump": 7.0, "sprint_jump": 7.5}
    assert len(written) == 6 and written[0].startswith("stand peak=")


def test_a_launch_that_fails_the_same_way_twice_stops_the_run_with_the_reason(tmp_path):
    table = tmp_path / "wind_lift.json"
    table.write_text(json.dumps(BASE), encoding="utf-8")
    seen = []

    def measure(_client, method, _clock):
        seen.append(method)
        if method == "stand":
            return _sample(method, 6.0)
        return {
            "method": method,
            "ok": False,
            "error": "trial failed: wind_lift launch_stuck",
        }

    with pytest.raises(RuntimeError, match="twice running .*launch_stuck"):
        ct.measure_wind_lift(None, table=table, repeat=5, measure=measure)
    assert seen == ["stand", "jump", "sprint_jump"]  # no third try
    assert json.loads(table.read_text(encoding="utf-8"))["peaks"]["stand"] == 6.0


def test_one_failed_launch_is_left_out_and_the_run_goes_on(tmp_path):
    table = tmp_path / "wind_lift.json"
    table.write_text(json.dumps(BASE), encoding="utf-8")
    failed = {"method": "jump", "ok": False, "error": "x"}
    replies = iter([_sample("stand", 6.0), failed, _sample("sprint_jump", 7.5)])
    lines = []
    out = ct.measure_wind_lift(None, table=table, repeat=1, echo=lines.append,
                               measure=lambda *_: next(replies))  # fmt: skip
    assert out["peaks"]["jump"] == 7.0 and out["measured"] is False
    assert lines[1] == "jump FAILED x"


def test_the_script_measures_the_wind_lift_into_its_table(
    monkeypatch, tmp_path, capsys
):
    mod = _script(monkeypatch)
    table = tmp_path / "wind_lift.json"
    table.write_text(json.dumps(BASE), encoding="utf-8")
    mod.WIND_TABLE = table
    client = LiftClient(
        FakeClock(),
        [_lift_reply(peak=6.0), _lift_reply(peak=7.0), _lift_reply(peak=8.0)],
    )
    monkeypatch.setattr(mod.ApiClient, "from_runtime", classmethod(lambda cls: client))
    client.events = lambda after=0, wait=0: {"latest": 0, "events": []}
    assert mod.main(["--measure", "wind-lift", "--repeat", "1"]) == 0
    assert json.loads(table.read_text(encoding="utf-8"))["peaks"] == {
        "stand": 6.0, "jump": 7.0, "sprint_jump": 8.0}  # fmt: skip
    assert "TABLE" in capsys.readouterr().out
    assert mod.main(["--measure", "wind-lift", "--repeat", "0"]) == 2


def test_the_script_reports_a_repeated_launch_failure_and_a_down_host(
    monkeypatch, tmp_path, capsys
):
    mod = _script(monkeypatch)
    table = tmp_path / "wind_lift.json"
    table.write_text(json.dumps(BASE), encoding="utf-8")
    mod.WIND_TABLE = table
    bad = {"ok": False, "error": "trial failed: wind_lift not_on_ground"}
    client = LiftClient(FakeClock(), [bad, bad])
    client.events = lambda after=0, wait=0: {"latest": 0, "events": []}
    monkeypatch.setattr(mod.ApiClient, "from_runtime", classmethod(lambda cls: client))
    assert mod.main(["--measure", "wind-lift", "--repeat", "3"]) == 1
    assert "not_on_ground" in capsys.readouterr().err

    def down(cls):
        raise mod.ApiUnavailable("no host")

    monkeypatch.setattr(mod.ApiClient, "from_runtime", classmethod(down))
    assert mod.main(["--measure", "wind-lift", "--repeat", "1"]) == 2


def test_the_session_runs_the_body_lift_after_the_scene_and_returns_it():
    from types import SimpleNamespace

    from mclab import companion_session as cs

    calls = []

    class Body:
        def trial(self, **spec):
            calls.append(("trial", spec))
            return SimpleNamespace(
                ok=True, reason=None, data={"inventory": [1], "cleared": 0}
            )

        def wait_ticks(self, n):
            calls.append(("wait", n))

        def wind_lift(self, method, throw_after_jump):
            calls.append(("lift", method, throw_after_jump))
            data = {"peak": 7.1, "cooldown_ticks": 10, "inventory": [2]}
            return SimpleNamespace(ok=True, reason=None, data=data)

    session = SimpleNamespace(body=Body())
    out = cs.Session.trial(
        session, {"clear": 24, "measure": "wind_lift", "method": "stand"}
    )
    assert out == {"cleared": 0, "lift": {"peak": 7.1, "cooldown_ticks": 10}}
    assert [c[0] for c in calls] == ["trial", "wait", "lift"]
    assert calls[0][1] == {
        "clear": 24
    }  # the body's trial op never sees the measure keys
    assert calls[2] == ("lift", "stand", None)
    calls.clear()
    cs.Session.trial(session, {"measure": "wind_lift", "throw_after_jump": -1})
    assert calls[0] == ("trial", {}) and calls[2] == ("lift", "jump", -1)


def test_a_session_trial_without_a_measure_is_the_scene_and_failures_are_refusals():
    from types import SimpleNamespace

    from mclab import companion_session as cs

    class Body:
        lift_ok = False

        def trial(self, **spec):
            return SimpleNamespace(
                ok="bad" not in spec, reason="nope", data={"cleared": 1}
            )

        def wait_ticks(self, n):
            pass

        def wind_lift(self, method, throw_after_jump):
            return SimpleNamespace(ok=False, reason="no_charge", data={})

    session = SimpleNamespace(body=Body())
    assert cs.Session.trial(session, {"clear": 1}) == {"cleared": 1}
    with pytest.raises(ValueError, match="trial failed: nope"):
        cs.Session.trial(session, {"bad": 1})
    with pytest.raises(ValueError, match="wind_lift no_charge"):
        cs.Session.trial(session, {"measure": "wind_lift"})
    with pytest.raises(ValueError, match="unknown_measure"):
        cs.Session.trial(session, {"measure": "gravity"})
    with pytest.raises(ValueError, match="body_not_ready"):
        cs.Session.trial(SimpleNamespace(body=None), {})


def test_a_mace_and_wind_charges_are_kit_parts():
    assert ct.kit("mace+wind_charge+sword", tier="stone") == [
        {"item": M + "mace", "count": 1},
        {"item": M + "wind_charge", "count": 8},
        {"item": M + "stone_sword", "count": 1},
    ]


def test_a_burst_mace_is_the_endgame_kits_mace():
    assert ct.kit("burst_mace") == [
        {
            "item": M + "mace",
            "count": 1,
            "enchantments": {
                M + "density": 5,
                M + "wind_burst": 3,
                M + "unbreaking": 3,
            },
        }
    ]


def test_the_summary_counts_the_pushes_of_fights_and_escapes():
    def step(action, **data):
        return {"type": "defense_step", "data": {"action": action, **data}}

    out = ct.summarize(
        [
            step("fight", pushes=2, push_log=[{"why": "blast"}, {"why": "lava"}]),
            step("escape", pushes=1, push_log=[{"why": "void"}]),
            step("fight"),
        ]
    )
    assert out["pushes"] == 3
    assert [row["why"] for row in out["push_log"]] == ["blast", "lava", "void"]
    assert not [key for key in ct.summarize([step("fight")]) if "push" in key]


def test_the_summary_counts_the_smashes_and_says_why_one_was_given_up():
    def step(**data):
        return {"type": "defense_step", "data": {"action": "fight", **data}}

    out = ct.summarize(
        [
            step(smashes=1, smash_damage=21.5, smash_log=[{"rise": 12.1}]),
            step(smash_given_up="missed", fall_taken=2.0, smash_log=[{"rise": 6.0}]),
            step(smashes=1, smash_damage=20.0),
        ]
    )
    assert out["smashes"] == 2
    assert out["smash_damage"] == 41.5
    assert out["fall_taken"] == 2.0
    assert out["smash_given_up"] == {"missed": 1}
    assert out["smash_log"] == [{"rise": 12.1}, {"rise": 6.0}]  # launch by launch
    # a fight with no smash in it carries none of it
    assert not [
        key for key in ct.summarize([step()]) if "smash" in key or "fall" in key
    ]


def test_a_staged_run_leaves_no_boss_or_mob_behind(tmp_path):
    fleet = FakeFleet(FakeClock(), present=[])
    one = _stub({"end": "failed", "killed": False, "seconds": 2.0})

    ct.run_matrix(
        fleet,
        ["sword"],
        ["wither"],
        out_dir=tmp_path,
        timeout=5,
        run_one=one,
        stage=ct.Stage(scene="pit"),
    )

    specs = [s for _, s in fleet.scenes]
    assert specs[-1] == {"clear": ct.CLEANUP}


def test_a_run_without_a_scene_puts_back_the_ground_its_fights_dug(tmp_path):
    fleet = FakeFleet(FakeClock(), present=[])
    one = _stub({"end": "killed", "killed": True, "seconds": 2.0})

    ct.run_matrix(
        fleet, ["sword"], ["zombie"], out_dir=tmp_path, timeout=5, run_one=one
    )

    assert [s for _, s in fleet.scenes][-1] == {"scene": "none"}
