"""What scripts/check-wind-mace.py makes of the heights and healths it reads."""

import importlib.util
import sys
from pathlib import Path

import pytest

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"


@pytest.fixture(scope="module")
def check():
    sys.path.insert(0, str(SCRIPTS))
    try:
        spec = importlib.util.spec_from_file_location(
            "check_wind_mace", SCRIPTS / "check-wind-mace.py"
        )
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    finally:
        sys.path.remove(str(SCRIPTS))
    return module


def looks(heights, foe=None, own=None):
    """One look a tick: the attacker this far over the floor, the target's health."""
    foe, own = foe or [20.0] * len(heights), own or [20.0] * len(heights)
    return [
        {"t": i * 0.05, "a": (0.0, 100 + up, 0.0, mine), "b": (3.0, 100.0, 0.0, his)}
        for i, (up, his, mine) in enumerate(zip(heights, foe, own, strict=True))
    ]


def test_a_jump_is_no_flight(check):
    assert check.flights(looks([0, 0.8, 1.25, 0.8, 0]), False) == []


def test_a_blow_in_the_air_is_timed_from_the_ground(check):
    seen = looks([0, 2, 6, 4, 2, 0], foe=[20, 20, 20, 20, 2.5, 2.5])
    (row,) = check.flights(seen, False)
    assert (row["peak"], row["dealt"], row["hit_s"]) == (6, 17.5, 0.2)
    assert row["hit_gap"] == 3.0
    assert "killed" not in row


def test_a_death_ends_the_track_and_takes_what_health_was_left(check):
    (row,) = check.flights(looks([0, 2, 6, 4, 2]), True)
    assert row["killed"] and row["dealt"] == 20 and row["hit_s"] == 0.2


def test_a_death_on_the_ground_is_not_the_flights(check):
    (row,) = check.flights(looks([0, 2, 6, 2, 0, 0]), True)
    assert row["dealt"] == 0 and row["hit_s"] is None


def test_health_lost_in_the_air_is_the_attackers(check):
    (row,) = check.flights(looks([0, 2, 6, 2, 0], own=[20, 20, 15, 15, 15]), False)
    assert row["hurt"] == 5


def test_two_launches_are_two_flights(check):
    assert len(check.flights(looks([0, 3, 0, 0, 3, 0]), False)) == 2


def test_the_summary_counts_launches_swings_and_what_landed(check):
    miss = {"action": "fight", "style": "smash", "weapon": "mace", "reason": "timeout"}
    miss |= {"smash_given_up": "missed", "smash_log": [{"threw": 1}]}
    kill = {"action": "fight", "style": "smash", "weapon": "mace", "end": "clear"}
    kill |= {"smash_log": [{"threw": 1, "fall": 10.0, "dealt": 0.0}]}
    base = {"target": "still", "shield_up": None, "foe_steps": []}
    base |= {"seconds": 5.0, "health": 20.0}
    trials = [
        base
        | {
            "steps": [miss],
            "end": "time",
            "flights": [{"dealt": 0.0, "hit_s": None, "hurt": 0.0}],
        },
        base
        | {
            "steps": [kill],
            "end": "killed",
            "flights": [{"dealt": 20.0, "hit_s": 1.7, "hurt": 1.0, "killed": True}],
        },
    ]
    row = check.summary(trials)
    assert (row["launches"], row["swung"], row["flights_hit"]) == (2, 1, 1)
    assert (row["first_flight_hit"], row["first_flight_killed"]) == (1, 1)
    assert row["given_up"] == {"missed": 1}
    assert row["launch_to_hit_s"] == [1.7, 1.7, 1.7]
    assert row["ends"] == {"time": 1, "killed": 1}


def test_a_step_is_found_in_an_events_data(check):
    assert check.step_of({"data": {"step": {"action": "fight"}}})["action"] == "fight"
    assert check.step_of({"data": {"id": "job"}}) is None


def duel(end, seconds, health):
    return {
        "target": "shield",
        "mace": "breacher",
        "end": end,
        "seconds": seconds,
        "health": health,
        "steps": [],
        "foe_steps": [],
        "shield_up": None,
        "flights": [],
    }


def test_a_case_says_how_often_how_fast_and_how_whole_it_won(check):
    row = check.summary(
        [duel("killed", 4.0, 12.0), duel("killed", 6.0, 20.0), duel("died", 3.0, 0.0)]
    )
    assert row["won"] == 2
    assert row["kill_s"] == [4.0, 5.0, 6.0]
    assert row["health_left"] == [12.0, 16.0, 20.0]


def test_the_attackers_plan_is_the_weapon_it_is_ordered(check):
    assert check.order_of("mace") == {"weapon": "mace"}
    assert check.order_of("iron_sword") == {"weapon": "iron_sword"}
    assert check.order_of("free") == {}


def test_ten_rounds_are_ten_different_duels(check):
    rounds = [check.opening(n) for n in range(10)]
    assert len(set(rounds)) == 10
    assert sum(first for _, first in rounds) == 5
    assert all(abs(apart - check.START) < 2 for apart, _ in rounds)


def test_a_body_back_at_the_worlds_spawn_has_died(check):
    centre = 1000
    assert not check.gone((1003.0, 102.0, 1000.5, 8.0), centre)
    assert check.gone((1003.0, 100.0, 1000.5, 0.0), centre)
    assert check.gone((900.0, 100.0, 1000.5, 20.0), centre)
    assert check.gone((1000.5, 80.0, 1000.5, 20.0), centre)  # the spawn is under it
