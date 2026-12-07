# ruff: noqa: F811 - fixtures are imported, then named as arguments
"""The session's attack: the job runs in the mod; the session starts and tells it."""

import pytest
from test_companion_java import _job, _starts, ready  # noqa: F401 - fixtures
from test_companion_session import (  # noqa: F401 - fixtures
    SWORD,
    ZOMBIE,
    _progress,
    make,
)

from mclab import companion_session as cs
from mclab.companion_intents import Actor

OWNER = Actor("chat", name="Marc", uuid="u-owner")


def test_an_attack_on_a_mob_starts_the_mods_job_with_the_weapon(ready):
    session, bridge, _ = ready(_job("DONE", kills=1))
    result = session.attack(
        {"target": {"mob": ZOMBIE}, "weapon": SWORD}, OWNER, _progress()[1]
    )
    (start,) = _starts(bridge)
    assert start["kind"] == "attack" and start["bodies"] == [bridge.body_id]
    assert start["target"] == {"mob": ZOMBIE} and start["weapon"] == SWORD
    assert result == {"kills": 1}


def test_an_attack_on_a_player_names_no_weapon_unless_given(ready):
    session, bridge, _ = ready(_job("DONE"))
    session.attack({"target": {"player": "Steve"}}, OWNER, _progress()[1])
    (start,) = _starts(bridge)
    assert start["target"] == {"player": "Steve"} and "weapon" not in start


def test_an_arena_match_tells_its_waves_as_progress(ready):
    session, bridge, _ = ready(
        _job(stage="fighting", detail="wave 1", waves=3, waves_cleared=0),
        _job(stage="fighting", detail="wave 3", waves=3, waves_cleared=2),
        _job("DONE", waves=3, waves_cleared=3),
    )
    calls, progress = _progress()
    session.attack({"target": {"arena": True}}, OWNER, progress)
    (start,) = _starts(bridge)
    assert start["target"] == {"arena": True}
    assert (calls[0]["stage"], calls[0]["done"], calls[0]["total"]) == (
        "fighting",
        0,
        3,
    )
    assert calls[1]["detail"] == "wave 3" and calls[1]["done"] == 2


def test_the_result_leaves_out_the_progress_fields(ready):
    session, _, _ = ready(
        _job("DONE", stage="done", detail="it fell", reason=None, kills=2, hits=7)
    )
    assert session.attack({"target": {}}, OWNER, _progress()[1]) == {
        "kills": 2,
        "hits": 7,
    }


def test_a_failed_attack_says_why_in_the_mods_words(ready):
    session, _, _ = ready(_job("FAILED", detail="it got away", reason="lost_target"))
    with pytest.raises(cs.JobFailed, match="it got away"):
        session.attack({"target": {"mob": ZOMBIE}}, OWNER, _progress()[1])


def test_a_failed_attack_without_detail_gives_the_reason(ready):
    session, _, _ = ready(_job("FAILED", reason="low_health"))
    with pytest.raises(cs.JobFailed, match="low_health"):
        session.attack({"target": {}}, OWNER, _progress()[1])


def test_a_stopped_attack_is_cancelled(ready):
    session, _, _ = ready(_job("CANCELLED", reason="stopped"))
    with pytest.raises(cs.JobCancelled):
        session.attack({"target": {}}, OWNER, _progress()[1])
