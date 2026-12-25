"""What a companion job asks of the mod, how its state is told and how it ends: the
wire payload, the progress words and the failure sentences of every job intent."""

import json

import pytest

from mclab import companion_jobs as jobs
from mclab.companion_body import BodyDied
from mclab.companion_intents import Actor
from mclab.companion_jobs import JobFailed

API = Actor("api")
FEET = (0, 64, 0)
LOG, PLANKS, LOGS = "minecraft:oak_log", "minecraft:oak_planks", "#minecraft:logs"


def watch(spec, *states, status="DONE", feet=FEET):
    """What a host does with a job: tell every state it sees, then read the end of the
    last one. Returns (told changes, result)."""
    told, last = [], None
    for state in states:
        now = spec.telling(state)
        if now != last:
            told.append(now)
            last = now
    final = states[-1]
    why = jobs.why_ended(spec.kind, status, final)
    return told, spec.result(final, why, feet)


def fails(spec, state, status="FAILED", feet=FEET):
    why = jobs.why_ended(spec.kind, status, state)
    with pytest.raises(JobFailed) as raised:
        spec.result(state, why, feet)
    return str(raised.value)


# --- the end of a job ---------------------------------------------------------------


def test_a_job_that_is_done_has_no_reason_to_give():
    assert jobs.why_ended("goto", "DONE", {"reason": "ignored"}) is None


@pytest.mark.parametrize(
    "state, why",
    [
        ({"reason": "unreachable", "stop": "x", "error": "y"}, "unreachable"),
        ({"stop": "missing", "error": "y"}, "missing"),
        ({"error": "NullPointerException"}, "NullPointerException"),
        ({}, "failed"),
    ],
)
def test_the_reason_is_the_first_of_reason_stop_and_error(state, why):
    assert jobs.why_ended("goto", "FAILED", state) == why


@pytest.mark.parametrize("kind", ["goto", "follow", "gather", "build"])
def test_a_job_left_without_its_body_is_a_death(kind):
    with pytest.raises(BodyDied, match=f"the body left its {kind}"):
        jobs.why_ended(kind, "FAILED", {"reason": "no_bodies"})


# --- goto ---------------------------------------------------------------------------


def _goto(target, radius=2):
    return {"target": target, "radius": radius, "when": "now"}


def test_goto_a_position_tells_the_distance_once_per_change():
    spec = jobs.prepare("goto", _goto({"pos": (10, 64, 10)}), API, FEET)
    assert spec.kind == "goto"
    assert spec.payload == {"target": {"pos": [10, 64, 10]}, "radius": 2}
    told, result = watch(
        spec,
        {"stage": "walking", "gap": 12.4},
        {"stage": "walking", "gap": 12.4},
        {"stage": "arrived", "gap": 2.0},
        feet=(10, 64, 11),
    )
    assert result == {"arrived": "10 64 10", "position": [10, 64, 11]}
    assert told == [
        {"stage": "walking", "detail": "to 10 64 10, 12 blocks to go"},
        {"stage": "walking", "detail": "to 10 64 10, 2 blocks to go"},
    ]


def test_goto_before_the_first_step_names_only_the_place():
    spec = jobs.prepare("goto", _goto({"pos": (10, 64, 10)}), API, FEET)
    assert spec.telling({"stage": "walking"}) == {
        "stage": "walking",
        "detail": "to 10 64 10",
    }


def test_goto_a_failed_walk_says_where_it_stopped_and_why():
    spec = jobs.prepare("goto", _goto({"pos": (10, 64, 10)}), API, FEET)
    text = fails(spec, {"reason": "unreachable", "gap": 9.0})
    assert text == "I could not get to 10 64 10; I stopped at 0 64 0 (unreachable)"


def test_a_job_that_broke_says_its_error():
    spec = jobs.prepare("goto", _goto({"pos": (10, 64, 10)}), API, FEET)
    assert "0 64 0 (NullPointerException)" in fails(
        spec, {"error": "NullPointerException"}
    )


def test_a_body_nowhere_is_said_so():
    spec = jobs.prepare("goto", _goto({"pos": (1, 64, 1)}), API, FEET)
    assert "stopped at an unknown place" in fails(spec, {"reason": "stuck"}, feet=None)
    assert watch(spec, {}, feet=None)[1]["position"] is None


def test_goto_a_place_sends_its_name_the_job_looks_it_up():
    spec = jobs.prepare("goto", _goto({"place": "camp"}), API, FEET)
    assert spec.payload["target"] == {"place": "camp"}
    assert watch(spec, {})[1]["arrived"] == "camp"
    assert "could not get to camp; I stopped at" in fails(spec, {"reason": "stuck"})


def test_goto_an_unknown_place_says_what_the_job_says():
    told = "I don't know a place called 'shop'; known: home"
    spec = jobs.prepare("goto", _goto({"place": "shop"}), API, FEET)
    assert fails(spec, {"reason": "unknown_place", "detail": told}) == told


def test_goto_a_player_is_found_by_the_job():
    spec = jobs.prepare("goto", _goto({"player": "Steve"}), API, FEET)
    assert spec.payload["target"] == {"player": "Steve"}
    assert "hint" not in spec.payload
    assert watch(spec, {})[1]["arrived"] == "Steve"


def test_the_asking_players_own_position_is_the_hint():
    actor = Actor("chat", name="Steve", uuid="u", position=(20.5, 70, 3.5))
    mine = jobs.prepare("goto", _goto({"player": "STEVE"}), actor, FEET)
    other = jobs.prepare("goto", _goto({"player": "Alex"}), actor, FEET)
    assert mine.payload["hint"] == [20, 70, 3] and "hint" not in other.payload


def test_a_hint_needs_a_position_to_give():
    actor = Actor("chat", name="Steve", uuid="u")
    spec = jobs.prepare("follow", {"player": "Steve", "distance": 3}, actor, FEET)
    assert "hint" not in spec.payload


@pytest.mark.parametrize("intent", ["goto", "follow"])
def test_an_unseen_player_fails(intent):
    spec = _walker(intent)
    assert fails(spec, {"reason": "not_seen"}) == "I can't see Steve"


@pytest.mark.parametrize("intent", ["goto", "follow"])
def test_a_player_who_left_the_dimension_is_named_with_where(intent):
    spec = _walker(intent)
    state = {
        "reason": "target_left_dimension",
        "target_dimension": "minecraft:the_nether",
    }
    assert fails(spec, state) == "Steve went to the nether; I am at 0 64 0"
    state = {"reason": "target_left_dimension"}
    assert "Steve went to another dimension" in fails(spec, state)


def _walker(intent):
    if intent == "goto":
        return jobs.prepare("goto", _goto({"player": "Steve"}), API, FEET)
    return jobs.prepare("follow", {"player": "Steve", "distance": 3}, API, FEET)


# --- follow -------------------------------------------------------------------------


def test_follow_tells_what_the_job_does():
    spec = jobs.prepare("follow", {"player": "Steve", "distance": 3}, API, FEET)
    assert spec.kind == "follow"
    assert spec.payload == {"player": "Steve", "distance": 3}
    told, _ = watch(
        spec,
        {"stage": "following", "detail": "20 blocks from Steve"},
        {"stage": "waiting", "detail": "near Steve"},
        {"stage": "lost sight", "detail": "where Steve was"},
        {"stage": "following", "detail": "9 blocks from Steve"},
    )
    assert [t["stage"] for t in told] == [
        "following",
        "waiting",
        "lost sight",
        "following",
    ]
    assert told[0]["detail"] == "20 blocks from Steve"


def test_guard_sends_its_ward_and_tells_what_the_job_does():
    args = {"target": {"player": "Steve"}, "distance": 3}
    spec = jobs.prepare("guard", args, API, FEET)
    assert spec.kind == "guard"
    assert spec.payload == {"target": {"player": "Steve"}, "distance": 3}
    told, _ = watch(spec, {"stage": "waiting", "detail": "near Steve"})
    assert told[0] == {"stage": "waiting", "detail": "near Steve"}
    assert fails(spec, {"reason": "not_seen"}) == "I can't see Steve"
    asker = Actor("chat", name="Steve", uuid="u", position=(20.5, 70.0, 3.5))
    assert jobs.prepare("guard", args, asker, FEET).payload["hint"] == [20, 70, 3]


def test_guard_of_a_place_or_a_position():
    args = {"target": {"place": "gate"}, "distance": 3}
    spec = jobs.prepare("guard", args, API, FEET)
    assert spec.payload == {"target": {"place": "gate"}, "distance": 3}
    state = {"reason": "unknown_place", "detail": "I don't know a place"}
    assert fails(spec, state) == "I don't know a place"
    args = {"target": {"pos": (1, 64, -3)}, "distance": 3}
    spec = jobs.prepare("guard", args, API, FEET)
    assert spec.payload["target"] == {"pos": [1, 64, -3]}
    text = fails(spec, {"error": "boom"})
    assert text == "I could not guard 1 64 -3; I stopped at 0 64 0 (boom)"


def test_follow_that_breaks_says_so():
    spec = _walker("follow")
    text = fails(spec, {"error": "boom"})
    assert text == "I could not follow Steve; I stopped at 0 64 0 (boom)"


# --- attack -------------------------------------------------------------------------

ZOMBIE, SWORD = "minecraft:zombie", "minecraft:iron_sword"


def test_an_attack_on_a_mob_asks_with_the_weapon():
    spec = jobs.prepare(
        "attack", {"target": {"mob": ZOMBIE}, "weapon": SWORD}, API, FEET
    )
    assert spec.kind == "attack"
    assert spec.payload == {"target": {"mob": ZOMBIE}, "weapon": SWORD}
    assert watch(spec, {"kills": 1})[1] == {"kills": 1}


def test_an_attack_names_no_weapon_unless_given():
    spec = jobs.prepare("attack", {"target": {"player": "Steve"}}, API, FEET)
    assert spec.payload == {"target": {"player": "Steve"}}


def test_an_arena_match_tells_its_waves_as_progress():
    spec = jobs.prepare("attack", {"target": {"arena": True}}, API, FEET)
    told, _ = watch(
        spec,
        {"stage": "fighting", "detail": "wave 1", "waves": 3, "waves_cleared": 0},
        {"stage": "fighting", "detail": "wave 3", "waves": 3, "waves_cleared": 2},
        {"waves": 3, "waves_cleared": 3},
    )
    assert (told[0]["stage"], told[0]["done"], told[0]["total"]) == ("fighting", 0, 3)
    assert told[1]["detail"] == "wave 3" and told[1]["done"] == 2


def test_the_attack_result_leaves_out_the_progress_fields():
    spec = jobs.prepare("attack", {"target": {}}, API, FEET)
    state = {
        "stage": "done",
        "detail": "it fell",
        "reason": None,
        "kills": 2,
        "hits": 7,
    }
    assert watch(spec, state)[1] == {"kills": 2, "hits": 7}


def test_a_failed_attack_says_why_in_the_mods_words():
    spec = jobs.prepare("attack", {"target": {"mob": ZOMBIE}}, API, FEET)
    assert (
        fails(spec, {"detail": "it got away", "reason": "lost_target"}) == "it got away"
    )
    assert fails(spec, {"reason": "low_health"}) == "low_health"


@pytest.mark.parametrize(
    "spec",
    [
        jobs.prepare("attack", {"target": {"mob": ZOMBIE}}, API, FEET),
        jobs.started_by_the_mod("attack"),
    ],
)
def test_an_attack_that_fell_short_still_tells_what_it_did(spec):
    state = {"stage": "fight", "detail": "it got away", "reason": "x", "shots": 13}
    assert spec.spent(state) == {"shots": 13}


def test_a_walk_that_fell_short_has_nothing_to_tell():
    spec = jobs.prepare("goto", {"target": {"pos": (1, 2, 3)}, "radius": 2}, API, FEET)
    assert spec.spent is None


# --- gather -------------------------------------------------------------------------


def _gathering(have, phase="gathering", item=LOG, steps=2, **state):
    return {"phase": phase, "have": {item: have}, "plan": [{}] * steps, **state}


def _gather(item=LOG, count=4):
    return {"item": item, "count": count, "when": "now"}


def test_gather_asks_for_the_total_and_says_what_it_got():
    spec = jobs.prepare("gather", _gather(), API, FEET)
    assert spec.kind == "gather" and spec.payload == {"want": {LOG: 4}}
    told, result = watch(
        spec,
        _gathering(1, "planning", steps=0),
        _gathering(1),
        _gathering(1),
        _gathering(3),
        _gathering(4, "done", stop="done"),
    )
    assert result == {"item": LOG, "held": 4, "gathered": 3, "tasks": 2}
    assert told == [
        {"stage": "planning", "done": 1, "total": 4, "detail": "0 tasks"},
        {"stage": "gathering", "done": 1, "total": 4, "detail": "2 tasks"},
        {"stage": "gathering", "done": 3, "total": 4, "detail": "2 tasks"},
        {"stage": "done", "done": 4, "total": 4, "detail": "2 tasks"},
    ]


def test_gather_what_is_held_already_ends_at_once():
    spec = jobs.prepare("gather", _gather(), API, FEET)
    result = watch(spec, _gathering(9, "done", steps=0, stop="done"))[1]
    assert result == {"item": LOG, "held": 9, "gathered": 0, "tasks": 0}


def test_gather_short_says_why():
    spec = jobs.prepare("gather", _gather(), API, FEET)
    state = _gathering(
        1, stop="missing", missing=[{"item": LOG, "reason": "no_source_in_view"}]
    )
    spec.telling(state)
    assert fails(spec, state) == (
        "I have 1/4 oak log; gathering stopped (missing: no_source_in_view)"
    )


def test_gather_that_stalled_has_no_reason_of_its_own():
    spec = jobs.prepare("gather", _gather(), API, FEET)
    state = _gathering(1, stop="stalled")
    spec.telling(state)
    assert "gathering stopped (stalled)" in fails(spec, state)


def test_a_group_is_gathered_as_the_group_and_named_in_words():
    spec = jobs.prepare("gather", _gather(LOGS), API, FEET)
    assert spec.payload == {"want": {LOGS: 4}}
    unknown = "#minecraft:no_such_tag"
    why = "no member of this group can be got"
    spec = jobs.prepare("gather", _gather(unknown), API, FEET)
    state = _gathering(
        0, item=unknown, stop="missing", missing=[{"item": unknown, "reason": why}]
    )
    spec.telling(state)
    assert fails(spec, state) == (
        f"I have 0/4 no such tag; gathering stopped (missing: {why})"
    )


# --- build --------------------------------------------------------------------------

SMALL = {
    "schema": 1,
    "name": "hut",
    "size": [2, 1, 1],
    "palette": ["minecraft:air", PLANKS],
    "blocks": "",
}


@pytest.fixture
def house(monkeypatch, tmp_path):
    """Template ``hut`` in a file the job finds by name."""
    path = tmp_path / "hut.build.json"
    path.write_text(json.dumps(SMALL), encoding="utf-8")
    monkeypatch.setattr(jobs, "template_path", lambda name: path)


def _build(origin=(10, 64, 10), rotation=0):
    return {"template": "hut", "origin": origin, "rotation": rotation, "when": "now"}


def _building(done, phase="structure", **state):
    return {"phase": phase, "done": done, "total": 2, **state}


def test_build_is_one_java_job_with_the_template(house):
    spec = jobs.prepare("build", _build(rotation=90), API, FEET)
    assert spec.kind == "build"
    assert spec.payload == {
        "template": SMALL,
        "try": True,
        "origin": [10, 64, 10],
        "rotation": 90,
        "survives_restart": True,
    }
    assert spec.lasts
    told, result = watch(
        spec,
        _building(0, "site"),
        _building(1),
        _building(1),
        _building(2, "done", stop="done"),
    )
    assert result == {"template": "hut", "origin": [10, 64, 10], "placed": 2}
    assert told == [
        {"stage": "site", "done": 0, "total": 2, "detail": ""},
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {"stage": "done", "done": 2, "total": 2, "detail": ""},
    ]


def test_a_build_tells_how_its_redstone_stands(house):
    spec = jobs.prepare("build", _build(), API, FEET)
    seen = {"machines": 3, "as_drawn": 2, "run": 0, "differ": 1, "unseen": 0}
    state = _building(
        2, "done", stop="done", circuits={**seen, "differing": [{"at": [1, 2, 3]}]}
    )
    told = spec.result(state["state"] if "state" in state else state, None, None)
    assert told["redstone"] == seen
    assert told["redstone_differs_at"] == [[1, 2, 3]]
    assert "machines" not in told

    none = _building(2, "done", stop="done", circuits={"machines": 0})
    told = spec.result(none["state"] if "state" in none else none, None, None)
    assert "redstone" not in told


def test_a_build_says_what_its_machines_are_for():
    lights = {"is": "lights", "what": "switches a lamp"}
    door = {"is": "door", "what": "opens and shuts a way through"}
    assert jobs._machines([lights, lights, door]) == [
        "door: opens and shuts a way through",
        "2 x lights: switches a lamp",
    ]


def test_build_defaults_the_origin_next_to_the_feet(house):
    spec = jobs.prepare("build", _build(origin=None), API, (0, 64, 0))
    assert spec.payload["origin"] == [3, 64, 2]


def test_a_redstone_device_is_built_by_its_name(house):
    spec = jobs.prepare("build", {**_build(), "template": "repeater_clock"}, API, FEET)
    assert spec.kind == "build"
    assert spec.payload["device"] == "repeater_clock"
    assert spec.payload["try"] is True
    state = _building(2, "done", stop="done", works=True, untried=[])
    assert spec.result(state["state"] if "state" in state else state, None, None)[
        "works"
    ]
    assert "template" not in spec.payload
    assert spec.notice is None


def _device(**given):
    return {"item": None, "count": None, "into": None, "when": "replace", **given}


def test_a_device_job_says_what_is_wanted():
    spec = jobs.prepare("device", _device(device="repeater_clock", do="on"), API, FEET)
    assert (spec.kind, spec.payload) == (
        "run_device",
        {"device": "repeater_clock", "do": "on"},
    )
    args = _device(device="kelp_farm", do="empty", item="kelp", into=(1, 64, 2))
    assert jobs.prepare("device", args, API, FEET).payload == {
        "device": "kelp_farm",
        "do": "empty",
        "items": {"minecraft:kelp": 2304},
        "into": [1, 64, 2],
    }


def test_a_device_job_tells_what_came_of_it():
    spec = jobs.prepare("device", _device(device="kelp_farm", do="empty"), API, FEET)
    state = {
        "device": "kelp_farm",
        "do": "empty",
        "origin": [5, 64, 5],
        "stage": "ended",
        "detail": "took out 9 minecraft:kelp",
        "reason": "",
        "moved": {"minecraft:kelp": 9},
        "left": {},
    }
    assert spec.telling(state) == {"stage": "ended", "detail": state["detail"]}
    assert spec.result(state, None, None) == {
        "device": "kelp_farm",
        "do": "empty",
        "detail": "took out 9 minecraft:kelp",
        "origin": [5, 64, 5],
        "moved": {"minecraft:kelp": 9},
        "left": {},
    }
    with pytest.raises(JobFailed, match="I know of no kelp_farm"):
        spec.result({"detail": "I know of no kelp_farm here"}, "unknown_device", None)


def test_the_device_tool_names_every_device_and_all_it_can_do():
    from mclab.companion_intents import DEVICE_DOES, INTENTS

    does = set()
    for name in jobs.devices():
        assert name in str(INTENTS["device"])
        drawing = json.loads((jobs.device_folder() / f"{name}.json").read_text("utf-8"))
        controls = drawing["controls"]
        does |= {"on", "off"} if "switches" in controls else set()
        does |= {"load"} if "input" in controls else set()
        does |= {"empty"} if "outputs" in controls else set()
        does |= set(controls.get("words", {}))
    assert does == set(DEVICE_DOES)


def test_an_unknown_build_names_the_devices_too():
    with pytest.raises(jobs.JobFailed, match="repeater_clock"):
        jobs.prepare("build", {**_build(), "template": "teleporter"}, API, FEET)


def test_the_build_tool_names_every_device():
    from mclab.companion_intents import INTENTS

    assert all(name in str(INTENTS["build"]) for name in jobs.devices())


def test_build_without_feet_or_origin_says_so(house):
    with pytest.raises(JobFailed, match="don't know where I am"):
        jobs.prepare("build", _build(origin=None), API, None)


@pytest.mark.parametrize(
    "stop, shortfall, text",
    [
        ("blocked", {}, "The hut build stopped: blocked"),
        (
            "stalled",
            {PLANKS: 2},
            "The hut build stopped: stalled (short of 2 oak planks)",
        ),
        ("site_blocked", {}, "The hut build stopped: site_blocked"),
    ],
)
def test_a_build_that_ends_short_says_why(house, stop, shortfall, text):
    spec = jobs.prepare("build", _build(), API, FEET)
    assert fails(spec, _building(1, stop=stop, shortfall=shortfall)) == text


def test_a_build_in_the_wrong_place_says_what_is_in_the_way_and_where(house):
    rows = [
        {"cell": f"{x},65,3", "block": "minecraft:chest", "reason": "protected"}
        for x in range(5)
    ]
    spec = jobs.prepare("build", _build(), API, FEET)
    assert fails(
        spec, _building(0, "site", stop="site_blocked", site_blocked=rows)
    ) == (
        "I did not build the hut: its area overlaps something I must not touch "
        "(chest at 0 65 3, chest at 1 65 3, chest at 2 65 3 and 2 more)"
    )


def test_a_build_says_up_front_and_at_the_end_what_only_a_person_can_bring(
    house, monkeypatch, tmp_path
):
    relic = 'minecraft:stone{"minecraft:custom_name":"Relic"}'
    path = tmp_path / "vault.build.json"
    path.write_text(
        json.dumps({**SMALL, "materials": {PLANKS: 1, relic: 2}}), encoding="utf-8"
    )
    monkeypatch.setattr(jobs, "template_path", lambda name: path)
    spec = jobs.prepare("build", _build(), API, FEET)
    assert spec.notice == (
        'The hut needs items I can\'t make: 2 stone "Relic". '
        "Put them in a chest here or add them later; I build the rest"
    )
    left = [{"cell": "10,64,10", "item": relic, "count": 2}]
    _, result = watch(spec, _building(1, "done", stop="done", special_left=left))
    assert result["left_for_you"] == '2 stone "Relic"'
    assert result["special_left"] == left


def test_a_build_gone_on_with_after_a_restart_names_what_is_left_and_in_the_way():
    relic = 'minecraft:stone{"minecraft:custom_name":"Relic"}'
    spec = jobs.started_by_the_mod("build")
    left = [{"cell": "10,64,10", "item": relic, "count": 1}]
    _, result = watch(spec, _building(1, "done", stop="done", special_left=left))
    assert result == {
        "placed": 1,
        "left_for_you": '1 stone "Relic"',
        "special_left": left,
    }
    rows = [{"cell": "1,65,3", "block": "minecraft:chest", "reason": "protected"}]
    text = fails(spec, _building(0, "site", stop="site_blocked", site_blocked=rows))
    assert text.startswith("I did not build the house: its area overlaps")


def test_a_build_without_special_items_says_nothing_up_front(house):
    assert jobs.prepare("build", _build(), API, FEET).notice is None


def test_a_build_of_a_broken_job_says_its_error(house):
    spec = jobs.prepare("build", _build(), API, FEET)
    assert "stopped: NullPointerException" in fails(
        spec, {"error": "NullPointerException"}
    )


def test_a_build_gone_on_with_after_a_restart_reads_like_any_build():
    spec = jobs.started_by_the_mod("build")
    assert spec.lasts and not jobs.started_by_the_mod("attack").lasts
    told, result = watch(spec, _building(1), _building(2, "done", stop="done"))
    assert told[0] == {"stage": "structure", "done": 1, "total": 2, "detail": ""}
    assert result == {"placed": 2}
    short = _building(1, stop="blocked", shortfall={PLANKS: 2})
    assert fails(spec, short) == "The build stopped: blocked (short of 2 oak planks)"


def test_a_build_waiting_on_another_job_says_which_and_where(house):
    wait = {"for": "chests:b0", "on": "gather-7", "cells": ["8,65,0", "8,66,0"]}
    spec = jobs.prepare("build", _build(), API, FEET)
    told, _ = watch(
        spec,
        _building(1, waits=[wait], held=False),  # still working elsewhere: no wait said
        _building(1, waits=[wait], held=True),
        _building(1, waits=[wait], held=True),
        _building(1, held=False),
        _building(2, "done", stop="done"),
    )
    # a quiet "waiting" stage (not a stall) while held; the detail is cleared with ""
    # on resuming, since the host keeps a field that is told None
    held = "on job gather-7 for 8,65,0 8,66,0"
    assert told == [
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {"stage": "waiting", "done": 1, "total": 2, "detail": held},
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {"stage": "done", "done": 2, "total": 2, "detail": ""},
    ]


def test_a_wait_names_a_few_cells_and_counts_the_rest(house):
    cells = [f"{x},65,0" for x in range(5)]
    wait = {"for": "stand:1,65,0", "on": "gather-7", "cells": cells}
    other = {"for": "chests:b0", "on": "build-2", "cells": ["9,65,0"]}
    spec = jobs.prepare("build", _build(), API, FEET)
    told = spec.telling(_building(1, waits=[wait, other], held=True))
    assert told["detail"] == (
        "on job gather-7 for 0,65,0 1,65,0 2,65,0 and 2 more; job build-2 for 9,65,0"
    )


# --- templates and intents ----------------------------------------------------------


def test_a_template_is_found_by_name_and_the_known_ones_are_listed():
    from mclab import paths

    known = sorted(
        p.name.removesuffix(".build.json")
        for p in (paths.ROOT / "builds").glob("*.build.json")
    )
    if known:
        assert jobs.template_path(known[0]).is_file()
    with pytest.raises(JobFailed, match="No build template called 'no-such-house'"):
        jobs.template_path("no-such-house.build.json")


def test_an_intent_that_is_no_job_is_refused():
    with pytest.raises(JobFailed, match="status is not a job"):
        jobs.prepare("status", {}, API, FEET)


def test_feet_are_the_cell_a_player_stands_in():
    assert jobs.feet_cell((1.5, 64.0, -0.5)) == (1, 64, -1)
    assert jobs.feet_cell((1.5, 63.9999995, 2.5)) == (1, 64, 2)  # a slab top


def test_a_boss_order_reaches_the_mod_and_a_plain_one_does_not():
    ordered = jobs.prepare(
        "attack", {"target": {"mob": "minecraft:wither"}, "boss": True}, API, FEET
    )
    assert ordered.payload == {"target": {"mob": "minecraft:wither"}, "boss": True}
    plain = jobs.prepare("attack", {"target": {"mob": ZOMBIE}}, API, FEET)
    assert "boss" not in plain.payload


def test_the_nearest_hostile_is_an_attack_without_a_named_target():
    """The mod takes no ``nearest_hostile`` key: it refused every such attack."""
    from mclab import companion_intents

    args = companion_intents.validate("attack", {"nearest_hostile": True})
    assert jobs.attack(args, None).payload["target"] == {}
    args = companion_intents.validate("attack", {"mob": "zombie"})
    assert jobs.attack(args, None).payload["target"] == args["target"]
