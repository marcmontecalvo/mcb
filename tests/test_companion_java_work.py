"""The companion's gather and build run as Java jobs: what is asked of them, what is
told meanwhile, and how they end (fakes). A build that runs out gathers the rest."""

import json
from types import SimpleNamespace

import pytest
from test_companion_java import _starts, ready  # noqa: F401 - fixture
from test_companion_session import _progress, make  # noqa: F401 - fixture

from mclab import companion_session as cs
from mclab.companion_intents import Actor
from mclab.progress_watch import BodyDied

API = Actor("api")
LOG, PLANKS, LOGS = "minecraft:oak_log", "minecraft:oak_planks", "#minecraft:logs"


def _job(status="RUNNING", **state):
    return {"id": "j", "status": status, "state": state}


def _gathering(have, phase="gathering", item=LOG, steps=2, status="RUNNING", **state):
    plan = [{"status": "pending"}] * steps
    return _job(status, phase=phase, have={item: have}, plan=plan, **state)


def _gather(item=LOG, count=4):
    return {"item": item, "count": count, "when": "now"}


# --- gather -------------------------------------------------------------------------


def test_gather_runs_the_java_kind_and_says_what_it_got(ready):  # noqa: F811
    session, bridge, _ = ready(
        _gathering(1, "planning", steps=0),
        _gathering(1),
        _gathering(1),
        _gathering(3),
        _gathering(4, "done", status="DONE", stop="done"),
    )
    calls, progress = _progress()
    assert session.run("gather", _gather(), API, progress) == {
        "item": LOG,
        "held": 4,
        "gathered": 3,
        "tasks": 2,
    }
    (start,) = _starts(bridge)
    assert start["kind"] == "gather" and start["want"] == {LOG: 4}
    # told once per change: an unchanged job ages, which is how a stall shows
    assert calls == [
        {"stage": "planning", "done": 1, "total": 4, "detail": "0 tasks"},
        {"stage": "gathering", "done": 1, "total": 4, "detail": "2 tasks"},
        {"stage": "gathering", "done": 3, "total": 4, "detail": "2 tasks"},
        {"stage": "done", "done": 4, "total": 4, "detail": "2 tasks"},
    ]


def test_gather_what_is_held_already_ends_at_once(ready):  # noqa: F811
    session, *_ = ready(_gathering(9, "done", status="DONE", steps=0, stop="done"))
    result = session.run("gather", _gather(), API, _progress()[1])
    assert result == {"item": LOG, "held": 9, "gathered": 0, "tasks": 0}


def test_gather_short_says_why(ready):  # noqa: F811
    session, *_ = ready(
        _gathering(
            1,
            status="FAILED",
            stop="missing",
            missing=[{"item": LOG, "reason": "no_source_in_view"}],
        )
    )
    with pytest.raises(cs.JobFailed) as raised:
        session.run("gather", _gather(), API, _progress()[1])
    assert str(raised.value) == (
        "I have 1/4 oak log; gathering stopped (missing: no_source_in_view)"
    )


def test_gather_that_stalled_has_no_reason_of_its_own(ready):  # noqa: F811
    session, *_ = ready(_gathering(1, status="FAILED", stop="stalled"))
    with pytest.raises(cs.JobFailed, match=r"gathering stopped \(stalled\)"):
        session.run("gather", _gather(), API, _progress()[1])


def test_a_group_is_gathered_as_the_group(ready):  # noqa: F811
    session, bridge, _ = ready(
        _gathering(4, "done", item=LOGS, status="DONE", stop="done")
    )
    assert session.run("gather", _gather(LOGS), API, _progress()[1])["held"] == 4
    assert _starts(bridge)[0]["want"] == {LOGS: 4}


def test_what_a_group_holds_is_the_jobs_to_say(ready):  # noqa: F811
    unknown = "#minecraft:no_such_tag"
    why = "no member of this group can be got"
    session, bridge, _ = ready(
        _gathering(
            0,
            item=unknown,
            status="FAILED",
            stop="missing",
            missing=[{"item": unknown, "reason": why}],
        )
    )
    with pytest.raises(cs.JobFailed) as raised:
        session.run("gather", _gather(unknown), API, _progress()[1])
    assert str(raised.value) == (
        f"I have 0/4 no such tag; gathering stopped (missing: {why})"
    )
    assert _starts(bridge)[0]["want"] == {unknown: 4}


@pytest.mark.parametrize("intent", ["gather", "build"])
def test_work_stopped_on_the_server_is_cancelled(ready, house, intent):  # noqa: F811
    session, *_ = ready(_job("CANCELLED", stop="cancelled"))
    args = _gather() if intent == "gather" else _build()
    with pytest.raises(cs.JobCancelled, match="cancelled"):
        session.run(intent, args, API, _progress()[1])


def test_a_gather_without_its_body_is_a_death(ready):  # noqa: F811
    session, *_ = ready(_gathering(0, status="FAILED", stop="no_bodies"))
    with pytest.raises(BodyDied):
        session.run("gather", _gather(), API, _progress()[1])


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
    """Template ``hut``: two cells, the second one planks."""
    path = tmp_path / "hut.build.json"
    path.write_text(json.dumps(SMALL), encoding="utf-8")
    monkeypatch.setattr(cs, "template_path", lambda name: path)
    cells = {(10, 64, 10): "minecraft:air", (11, 64, 10): f"{PLANKS}[x=y]"}
    asked = []

    def from_build(build, origin, rotation):
        asked.append((build["name"], origin, rotation))
        return SimpleNamespace(cells=cells)

    monkeypatch.setattr(cs.build_plan.Template, "from_build", from_build)
    return asked


def _build(origin=(10, 64, 10), rotation=0):
    return {"template": "hut", "origin": origin, "rotation": rotation, "when": "now"}


def _building(done, phase="structure", status="RUNNING", **state):
    return _job(status, phase=phase, done=done, total=2, **state)


def test_build_runs_the_java_kind(ready, house):  # noqa: F811
    session, bridge, _ = ready(
        _building(0, "site"),
        _building(1),
        _building(1),
        _building(2, "done", "DONE", stop="done"),
    )
    calls, progress = _progress()
    result = session.run("build", _build(rotation=90), API, progress)
    assert result == {"template": "hut", "origin": [10, 64, 10], "placed": 2}
    (start,) = _starts(bridge)
    assert start["kind"] == "build" and start["template"] == SMALL
    assert start["origin"] == [10, 64, 10] and start["rotation"] == 90
    assert calls == [
        {"stage": "site", "done": 0, "total": 2, "detail": ""},
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {"stage": "done", "done": 2, "total": 2, "detail": ""},
    ]


def test_build_defaults_the_origin_next_to_the_feet(ready, house):  # noqa: F811
    session, bridge, _ = ready(_building(2, "done", "DONE", stop="done"))
    result = session.run("build", _build(origin=None), API, _progress()[1])
    assert result["origin"] == [3, 64, 2]  # the feet are at 0 64 0
    assert _starts(bridge)[0]["origin"] == [3, 64, 2]


def test_a_build_that_runs_out_gathers_and_goes_on(ready, house):  # noqa: F811
    scaffold = {"cell": "9,65,10", "owner": "b", "state": "minecraft:scaffolding"}
    session, bridge, _ = ready(
        _building(
            1,
            status="FAILED",
            stop="blocked",
            shortfall={PLANKS: 1},
            scaffolds=[scaffold],
        ),
        _gathering(3, item=PLANKS),
        _gathering(4, "done", item=PLANKS, status="DONE", stop="done"),
        _building(2, "done", "DONE", stop="done"),
    )
    session.body.inv = {PLANKS: 3}
    calls, progress = _progress()
    assert session.run("build", _build(), API, progress)["placed"] == 2
    first, gather, again = _starts(bridge)
    assert gather["kind"] == "gather"
    # what is held stays held: the want is a total to carry
    assert gather["want"] == {PLANKS: 4}
    # nobody owns the half-built house meanwhile: the gather is told what it is made of
    assert gather["protected_cells"] == [[11, 64, 10]]
    assert first["scaffolds"] == [] and again["scaffolds"] == [[9, 65, 10]]
    assert {"stage": "refilling materials", "done": 3, "total": 4} in [
        {k: c[k] for k in ("stage", "done", "total")} for c in calls
    ]


def test_a_build_goes_on_with_whatever_could_be_had(ready, house):  # noqa: F811
    """Short of two things, one of them cannot be had: the other is built, and the next
    gather gets nothing any more."""
    short = {PLANKS: 1, "minecraft:sponge": 1}
    session, bridge, _ = ready(
        _building(0, status="FAILED", stop="blocked", shortfall=short),
        _job(have={PLANKS: 0, "minecraft:sponge": 0}, phase="gathering", plan=[]),
        _job(
            "FAILED",
            have={PLANKS: 1, "minecraft:sponge": 0},
            phase="gathering",
            plan=[],
            stop="missing",
            missing=[{"item": "minecraft:sponge", "reason": "no way to get it"}],
        ),
        _building(
            1, status="FAILED", stop="blocked", shortfall={"minecraft:sponge": 1}
        ),
        _job(
            "FAILED",
            have={"minecraft:sponge": 0},
            phase="gathering",
            plan=[],
            stop="missing",
            missing=[{"item": "minecraft:sponge", "reason": "no way to get it"}],
        ),
    )
    with pytest.raises(cs.JobFailed) as raised:
        session.run("build", _build(), API, _progress()[1])
    assert str(raised.value) == (
        "The hut build stopped: gather_failed (short of 1 sponge)"
    )
    kinds = [s["kind"] for s in _starts(bridge)]
    assert kinds == ["build", "gather", "build", "gather"]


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
def test_a_build_that_ends_short_says_why(
    ready,  # noqa: F811
    house,
    stop,
    shortfall,
    text,
):
    session, bridge, _ = ready(
        _building(1, status="FAILED", stop=stop, shortfall=shortfall)
    )
    with pytest.raises(cs.JobFailed) as raised:
        session.run("build", _build(), API, _progress()[1])
    assert str(raised.value) == text
    assert [s["kind"] for s in _starts(bridge)] == ["build"]


def test_a_build_of_a_broken_job_says_its_error(ready, house):  # noqa: F811
    session, *_ = ready(_job("FAILED", error="NullPointerException"))
    with pytest.raises(cs.JobFailed, match="stopped: NullPointerException"):
        session.run("build", _build(), API, _progress()[1])


def test_a_build_waiting_on_another_job_says_which_and_where(ready, house):  # noqa: F811
    wait = {"for": "chests:b0", "on": "gather-7", "cells": ["8,65,0", "8,66,0"]}
    session, _, _ = ready(
        _building(1, waits=[wait], held=False),  # still working elsewhere: no wait said
        _building(1, waits=[wait], held=True),
        _building(1, waits=[wait], held=True),
        _building(1, held=False),
        _building(2, "done", "DONE", stop="done"),
    )
    calls, progress = _progress()
    session.run("build", _build(), API, progress)
    # a quiet "waiting" stage (not a stall) while held; the detail is cleared with
    # "" on resuming, since the host keeps a field that is told None
    assert calls == [
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {
            "stage": "waiting",
            "done": 1,
            "total": 2,
            "detail": "on job gather-7 for 8,65,0 8,66,0",
        },
        {"stage": "structure", "done": 1, "total": 2, "detail": ""},
        {"stage": "done", "done": 2, "total": 2, "detail": ""},
    ]


def test_a_wait_names_a_few_cells_and_counts_the_rest(ready, house):  # noqa: F811
    cells = [f"{x},65,0" for x in range(5)]
    wait = {"for": "stand:1,65,0", "on": "gather-7", "cells": cells}
    other = {"for": "chests:b0", "on": "build-2", "cells": ["9,65,0"]}
    session, _, _ = ready(
        _building(1, waits=[wait, other], held=True),
        _building(2, "done", "DONE", stop="done"),
    )
    calls, progress = _progress()
    session.run("build", _build(), API, progress)
    assert calls[0]["detail"] == (
        "on job gather-7 for 0,65,0 1,65,0 2,65,0 and 2 more; job build-2 for 9,65,0"
    )
