"""The combat trial runner (scripts/combat-trial.py) against a fake control API."""

import pytest

from mclab import combat_trial as ct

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
    assert gotos == [("goto", {"x": 100, "y": 64, "z": -20}, "api")]
    # measured across, from the arena block's centre; any trial mob still about
    # is cleared before the walk, so none shoots the bot on the way
    assert out["arena"] == {"from": pytest.approx(9.97, abs=0.01),
                            "end": "succeeded", "cleared": 2}  # fmt: skip
    assert client.order[:2] == ["clear", "goto"]
    assert client.trial_at is not None and client.trial_at >= 3.0  # after the walk


def test_a_bot_within_the_arena_slack_stays_where_it_is():
    clock = FakeClock()
    near = _status(position=[101.5, 64.0, -18.5])
    client = FakeClient(clock, statuses=[near, near])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert [c for c in client.calls if c[0] == "goto"] == []
    assert out["arena"] == {"from": pytest.approx(1.41, abs=0.01), "end": "there"}


def test_a_walk_back_that_fails_is_recorded_and_the_trial_goes_on():
    clock = FakeClock()
    far = _status(position=[130.0, 64.0, -20.0])
    client = FakeClient(clock, job={"state": "failed", "error": "no_path"},
                        statuses=[far, far])  # fmt: skip

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert out["arena"]["end"] == "failed"
    assert client.trials[1] == ct.scene("sword", "zombie")


def test_a_walk_back_past_its_time_is_stopped():
    clock = FakeClock()
    far = _status(position=[130.0, 64.0, -20.0])
    client = FakeClient(clock, job={"state": "running"}, statuses=[far, far])

    out = ct.run_one(client, "sword", "zombie", timeout=5, clock=clock,
                     arena=(100, 64, -20))  # fmt: skip

    assert out["arena"]["end"] == "timeout"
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
            self.cancel_check = None
            self.events = []
            self.samples = []
            self._seq = 0
            self._req_seq = 0
            self._lock = threading.Lock()
            self._pending = []
            self.resting_ticks = 0
            self.rest_until = 0.0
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

        def envelope(self, op, **fields):
            self._req_seq += 1
            return {"op": op, "sequence": self._req_seq, **fields}

        def send_raw(self, payload, lab=None):
            op = payload["op"]
            reply = {"request_sequence": payload["sequence"]}
            if op == "defense_stop":
                self.resting_ticks = 6
                self.rest_until = time.monotonic() + 0.15
                self.queue_guard("defense_end", end="stopped", steps=0)
            if op in ("defense_set", "defense_stop"):
                reply["defense"] = {
                    "defending": None,
                    "resting_ticks": self.resting_ticks,
                    "policy": {"floor_health": 6, "threat_radius": 12},
                    "enabled": True,
                }
            self.events.append({"type": f"{op}_done", "data": reply})

        def wait(self, predicate, timeout=None):
            assert predicate(self.state())

        def state(self):
            if self.cancel_check is not None:
                self.cancel_check()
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
        def __init__(self, bridge, memory):
            self._pos = (0, 64, 0)

        def observe(self):
            pass

        def position(self):
            return self._pos

    class Memory:
        def close(self):
            pass

    bridges = []

    def make_session():
        bridge = Bridge()
        bridges.append(bridge)
        return cs.Session(
            "MCBot",
            folder=tmp_path / "run",
            state_file=tmp_path / "state.json",
            open_bridge=lambda _folder: bridge,
            open_memory=lambda _b, _f, _a: Memory(),
            make_body=Body,
            awareness=SimpleNamespace(payload=lambda: {"radius": 64}),
            say_client=SimpleNamespace(say=lambda text, to=None: None),
            world_spawn=lambda: (0, 64, 0),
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

    host = Host(make_session, bot={"name": "MCBot"}, idle_s=0.01)
    host.start()
    try:
        assert host.wait_ready(5)
        bridge = bridges[0]
        client = HostClient(host)

        # 1. stop_defense sets resting_ticks -> status().defense.resting > 0;
        # settle() waits until resting reaches 0
        bridge.queue_guard("defense", action="fight", reason="fighting the zombie")
        deadline = time.monotonic() + 2.0
        while host.status()["defense"]["active"] is None:
            assert time.monotonic() < deadline
            time.sleep(0.005)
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
