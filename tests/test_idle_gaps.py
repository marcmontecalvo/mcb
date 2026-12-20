"""Synthetic-event tests for scripts/analysis/idle_gaps.py."""

import importlib.util
import json
from pathlib import Path

spec = importlib.util.spec_from_file_location(
    "idle_gaps",
    Path(__file__).resolve().parents[1] / "scripts" / "analysis" / "idle_gaps.py",
)
ig = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ig)

T0 = 1000.0
ROOT = Path(__file__).resolve().parents[1]


def ev(typ, tick, data=None):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "server_event",
        "payload": {"type": typ, "tick": tick, "data": data or {}},
    }


def sample(tick, x):
    return ev("policy_sample", tick, {"body": {"position": [x, 64.0, 0.0]}})


def observation(tick, x):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "observation",
        "payload": {"tick": tick, "body": {"position": [x, 64.0, 0.0]}},
    }


def run(tmp_path, events, min_s=5.0):
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(json.dumps(e) for e in events), encoding="utf8")
    return [r for r in ig.analyse(f, min_s, 0.5) if r["kind"] != "META"]


def still(a, b, x=0.0):
    return [sample(t, x) for t in range(a, b)]


def test_violation_detected(tmp_path):
    r = run(tmp_path, [ev("course_started", 0)] + still(0, 200))
    assert [w["kind"] for w in r] == ["VIOLATION"] and r[0]["unjustified_s"] > 9


def test_observations_alone_show_idle(tmp_path):
    r = run(tmp_path, [observation(t, 0) for t in range(110)])
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["wall_s"] > 5


def test_mixed_samples_deduplicate_and_keep_sparse_gaps(tmp_path):
    f = tmp_path / "events.jsonl"
    events = [
        observation(0, 2),
        sample(0, 0),
        observation(1, 0),
        observation(200, 0),
        sample(200, 1),
    ]  # a 10 s hole: cannot be judged
    f.write_text("\n".join(json.dumps(e) for e in events), encoding="utf8")
    body = ig.load(f)[(None, None, "b", 0)]
    assert [s[0] for s in body["samples"]] == [0, 0, 1, 200, 200]
    meta = next(r for r in ig.analyse(f, 5, 0.5) if r["kind"] == "META")
    assert len(meta["unknown"]) == 1


def test_overlapping_anchor_finds_idle_after_subthreshold_drift(tmp_path):
    events = [ev("course_started", 0)]
    for tick in range(181):
        x = 0 if tick < 80 else 0.49 if tick == 80 else 0.51
        events.append(observation(tick, x))
    result = run(tmp_path, events)
    assert any(r["kind"] == "VIOLATION" and r["start"] >= 4 for r in result)


def test_policy_and_observation_delivery_order_do_not_mingle(tmp_path):
    events = [ev("course_started", 0)]
    for tick in range(120):
        events.append(observation(tick, tick))
        policy = sample(tick, tick)
        policy["monotonic_ns"] += 25_000_000
        events.append(policy)
    events.append(ev("stopped", 119))
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    meta = next(r for r in ig.analyse(f, 5, 0.5) if r["kind"] == "META")
    assert meta["stream"] == "policy"
    assert not meta["incomplete"]


def test_same_timestamp_different_stream_follower_states_sort(tmp_path):
    a = observation(0, 0)
    b = sample(0, 0)
    b["payload"]["data"]["route_follower"] = {"state": "idle"}
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, [a, b])), encoding="utf8")
    assert len(next(iter(ig.load(f).values()))["samples"]) == 2


def test_no_samples_cli_is_inconclusive(tmp_path, monkeypatch, capsys):
    import sys

    import pytest

    (tmp_path / "events.jsonl").write_text(json.dumps(ev("course_started", 0)))
    monkeypatch.setattr(sys, "argv", ["idle_gaps.py", str(tmp_path)])
    with pytest.raises(SystemExit) as result:
        ig.main()
    assert result.value.code == 2
    assert "INCONCLUSIVE" in capsys.readouterr().err


def test_reused_ticks_are_separate_per_episode_and_run(tmp_path):
    events = []
    for run_id, episode_id in (("r1", "e1"), ("r1", "e2"), ("r2", "e1")):
        for tick in (0, 1):
            e = observation(tick, len(events))
            e.update(run_id=run_id, episode_id=episode_id)
            events.append(e)
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    assert sorted(len(b["samples"]) for b in ig.load(f).values()) == [2, 2, 2]


def test_server_launch_change_separates_reused_ticks(tmp_path):
    events = []
    for launch in ("one", "two"):
        e = ev("body_state", 0, {"state": "ready"})
        e["payload"]["launch_id"] = launch
        events.extend([e, observation(0, 0), observation(1, 0)])
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    assert [len(b["samples"]) for b in ig.load(f).values()] == [2, 2]


def test_complete_ready_and_stop_cli_passes(tmp_path, monkeypatch):
    import sys

    import pytest

    events = [ev("body_state", 0, {"state": "ready"})]
    events += [
        {
            "body_id": "b",
            "monotonic_ns": int(T0 * 1e9),
            "type": "request",
            "payload": {"op": "follow_route"},
        }
    ]
    events += [observation(t, t) for t in range(3)]
    events += [ev("stopped", 2)]
    (tmp_path / "events.jsonl").write_text("\n".join(map(json.dumps, events)))
    monkeypatch.setattr(sys, "argv", ["idle_gaps.py", str(tmp_path)])
    with pytest.raises(SystemExit) as result:
        ig.main()
    assert result.value.code == 0


def test_frozen_tick_with_sparse_wall_gap_is_inconclusive(
    tmp_path, monkeypatch, capsys
):
    import sys

    import pytest

    a, b, c = observation(0, 0), observation(0, 0), observation(1, 1)
    b["monotonic_ns"] = int((T0 + 9) * 1e9)
    c["monotonic_ns"] = int((T0 + 10) * 1e9)
    end = ev("stopped", 1)
    end["monotonic_ns"] = c["monotonic_ns"]
    events = [ev("course_started", 0), a, b, c, end]
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    body = ig.load(f)[(None, None, "b", 0)]
    assert [s[0] for s in body["samples"]] == [0, 0, 1]
    monkeypatch.setattr(sys, "argv", ["idle_gaps.py", str(tmp_path)])
    with pytest.raises(SystemExit) as result:
        ig.main()
    assert result.value.code == 2
    assert "sparse sample gaps" in capsys.readouterr().err


def test_unconfirmed_stop_request_is_inconclusive(tmp_path, monkeypatch, capsys):
    import sys

    import pytest

    events = [ev("course_started", 0)] + [observation(t, t) for t in range(3)]
    events += [
        {
            "body_id": "b",
            "monotonic_ns": int((T0 + 0.1) * 1e9),
            "type": "request",
            "payload": {"op": "stop"},
        }
    ]
    (tmp_path / "events.jsonl").write_text("\n".join(map(json.dumps, events)))
    monkeypatch.setattr(sys, "argv", ["idle_gaps.py", str(tmp_path)])
    with pytest.raises(SystemExit) as result:
        ig.main()
    assert result.value.code == 2
    assert "active interval boundaries unavailable" in capsys.readouterr().err


def test_incomplete_coverage_cli(tmp_path, monkeypatch, capsys):
    import sys

    import pytest

    for events in (
        [observation(0, 0), observation(1, 0)],
        [
            ev("body_state", 0, {"state": "ready"}),
            observation(0, 0),
            observation(1, 0),
            ev("stopped", 1),
        ],
        [
            ev("course_started", 0),
            observation(0, 0),
            observation(100, 0),
            ev("stopped", 100),
        ],
        [
            ev("course_started", 0),
            observation(20, 0),
            observation(21, 0),
            ev("stopped", 21),
        ],
    ):
        (tmp_path / "events.jsonl").write_text("\n".join(map(json.dumps, events)))
        monkeypatch.setattr(sys, "argv", ["idle_gaps.py", str(tmp_path)])
        with pytest.raises(SystemExit) as result:
            ig.main()
        assert result.value.code == 2
        assert "INCONCLUSIVE" in capsys.readouterr().err


def test_completed_interactions_exempt_bounded_time(tmp_path):
    evs = (
        [ev("course_started", 0)]
        + still(0, 200)
        + [
            ev("received", 10, {"op": "attack_entity", "request_sequence": 1}),
            ev("attack_entity_done", 110, {"request_sequence": 1}),
            ev("received", 110, {"op": "eat", "request_sequence": 2}),
            ev("eat_done", 150, {"request_sequence": 2}),
        ]
    )
    result = run(tmp_path, evs)[0]
    assert result["kind"] == "EXEMPT"
    assert result["wall_s"] > 9
    assert result["evidence"] == {"attack_entity": 1, "eat": 1}


def test_chest_transfers_that_move_items_are_work(tmp_path):
    # run 20261201T052400778482Z: nine chests emptied from one place, 5.2 s "still"
    def transfers(moved):
        out = []
        for n, tick in enumerate(range(20, 180, 20)):
            out += [
                ev("received", tick, {"op": "container", "request_sequence": n}),
                ev(
                    "container_done",
                    tick + 2,
                    {"request_sequence": n, "moved": [{"count": moved}]},
                ),
            ]
        return out

    start = [ev("course_started", 0)]
    result = run(tmp_path, start + still(0, 120) + transfers(64)[:12])[0]
    assert result["kind"] == "EXEMPT"
    assert result["evidence"]["container"] >= 5
    # opening chests again and again for nothing is standing still
    result = run(tmp_path, start + still(0, 120) + transfers(0)[:12])[0]
    assert result["kind"] == "VIOLATION"


def test_the_build_marks_where_its_setup_ends():
    source = (ROOT / "scripts/run-build.py").read_text(encoding="utf-8")
    assert source.index('"job_started"') < source.index('"job_finished"')


def test_incomplete_or_slow_interactions_do_not_hide_idle(tmp_path):
    evs = (
        [ev("course_started", 0)]
        + still(0, 300)
        + [
            ev("received", 0, {"op": "attack_entity", "request_sequence": 1}),
            ev("attack_entity_done", 290, {"request_sequence": 1}),
            ev("received", 290, {"op": "eat", "request_sequence": 2}),
        ]
    )
    result = run(tmp_path, evs)[0]
    assert result["kind"] == "VIOLATION"
    assert result["unjustified_s"] > 9


def test_break_in_progress_exempt(tmp_path):
    evs = (
        [ev("course_started", 0)]
        + still(0, 200)
        + [
            ev(
                "dig_packet",
                5,
                {"action": "START_DESTROY_BLOCK", "position": [1, 1, 1]},
            ),
            ev("block_broken", 195, {"position": [1, 1, 1]}),
        ]
    )
    assert [w["kind"] for w in run(tmp_path, evs)] == ["EXEMPT"]


def test_movement_resets(tmp_path):
    evs = [ev("course_started", 0)] + [sample(t, t * 0.05) for t in range(0, 300)]
    assert run(tmp_path, evs) == []


def test_prespawn_and_after_stop_ignored(tmp_path):
    evs = (
        still(0, 200)
        + [ev("course_started", 200)]
        + [sample(t, t * 0.05) for t in range(200, 300)]
        + [ev("stopped", 300)]
        + still(300, 600, 50.0)
    )
    assert run(tmp_path, evs) == []


def test_a_short_sample_gap_does_not_make_the_run_inconclusive(tmp_path):
    # wading r10 (20261112T180101456799Z): one 1.2 s hole between two samples made
    # a 5 s run UNSURE. A hole shorter than the limit cannot hide a standstill of
    # the limit on its own: the body is taken as standing still across it.
    moving = [sample(t, t * 0.2) for t in range(0, 40)]
    after = [sample(t, t * 0.2) for t in range(70, 110)]  # 1.5 s hole, body moved
    f = tmp_path / "events.jsonl"
    events = [ev("course_started", 0)] + moving + after
    f.write_text("\n".join(json.dumps(e) for e in events), encoding="utf8")
    rows = ig.analyse(f, 5.0, 0.5)
    meta = next(r for r in rows if r["kind"] == "META")
    assert meta["unknown"] == [] and "sparse sample gaps" not in meta["incomplete"]
    assert [r for r in rows if r["kind"] == "VIOLATION"] == []


def test_a_standstill_across_a_short_sample_gap_is_still_a_violation(tmp_path):
    events = [ev("course_started", 0)] + still(0, 60) + still(90, 150)  # 7.5 s
    r = run(tmp_path, events)
    assert [w["kind"] for w in r] == ["VIOLATION"] and r[0]["unjustified_s"] > 7


def _smelt_note(tick, ticks=200, why="no_open_face_blocks_within_24_or_drops"):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "gather_note",
        "payload": {
            "gather": "smelt_wait",
            "item": "minecraft:iron_ingot",
            "ticks": ticks,
            "why": why,
        },
    }


def test_corroborated_smelt_wait_is_exempt(tmp_path):
    evs = sorted(
        [ev("course_started", 0)]
        + still(0, 220)
        + [
            _smelt_note(5),
            ev("received", 205, {"op": "furnace", "request_sequence": 1}),
            ev("furnace_done", 206, {"request_sequence": 1}),
        ],
        key=lambda e: e["monotonic_ns"],
    )
    result = run(tmp_path, evs)[0]
    assert result["kind"] == "EXEMPT"
    assert result["evidence"].get("smelt_wait") == 1


def test_uncorroborated_or_missing_reason_smelt_wait_is_violation(tmp_path):
    # No furnace_done after smelt_wait: still a violation.
    evs = sorted(
        [ev("course_started", 0)] + still(0, 220) + [_smelt_note(5)],
        key=lambda e: e["monotonic_ns"],
    )
    assert [w["kind"] for w in run(tmp_path, evs)] == ["VIOLATION"]
    # Missing why reason: not exempt.
    evs2 = sorted(
        [ev("course_started", 0)]
        + still(0, 220)
        + [_smelt_note(5, why=""), ev("furnace_done", 206, {"request_sequence": 1})],
        key=lambda e: e["monotonic_ns"],
    )
    assert [w["kind"] for w in run(tmp_path, evs2)] == ["VIOLATION"]


def _drop_note(tick, ticks=40):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "gather_note",
        "payload": {"gather": "drop_wait", "ticks": ticks},
    }


def _req(tick, op):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "request",
        "payload": {"op": op, "sequence": tick},
    }


def test_drop_wait_is_work_and_last_op_is_request_in_flight(tmp_path):
    base = [ev("course_started", 0), _req(1, "kit"), _req(5, "break_block")]
    base += still(0, 240)
    # 12 s still; the drop wait at 1-3.5 s leaves 8.5 s (12 s without the note)
    r = run(tmp_path, base + [_drop_note(20)])[0]
    assert r["evidence"].get("drop_wait") == 1 and r["unjustified_s"] < 10
    # a later request does not relabel a gap that began before it
    r = run(tmp_path, base + [_req(200, "craft"), _drop_note(20)])[0]
    assert r["last_op"][0] == "req:break_block"


def test_job_finished_ends_the_window(tmp_path):
    # run-build.py's sensor waits after the job returns are not the body standing
    # still (run 20261117T005024785972Z: 6 s idle after the build was done)
    moving = [sample(t, t * 0.2) for t in range(0, 40)]
    done = {
        "body_id": "b",
        "monotonic_ns": int((T0 + 40 / 20) * 1e9),
        "type": "job_finished",
        "payload": {"job": "build", "stop": "done"},
    }
    r = run(tmp_path, [ev("course_started", 0), *moving, done, *still(40, 200, 7.8)])
    assert r == []


def _roof_heal_window(with_healing=True):
    # battery roof, run 20261130T190508187163Z: too hurt to drop off the roof, the Java
    # walk waited for health, ate and walked on; 13 s standing, flagged as a violation.
    healing = [
        ev(
            "walk_healing",
            1340,
            {"food": 20, "needed": 9.0, "health": 2.5, "eating": False},
        ),
        ev("walk_healing", 1440, {"health": 6.17, "needed": 9.0}),
        ev("walk_healing", 1540, {"health": 7.17, "needed": 9.0}),
    ]
    events = (
        [ev("course_started", 1300)]
        + still(1300, 1600)
        + [sample(t, (t - 1600) * 0.2) for t in range(1600, 1640)]
        + [
            ev("goto_started", 1340),
            ev("plan_finished", 1340, {"status": "unreachable"}),
            ev(
                "eat_done",
                1403,
                {"request_sequence": -1, "item": "minecraft:bread", "ticks": 33},
            ),
            ev("plan_accepted", 1596),
            ev("plan_finished", 1596, {"status": "reached"}),
            ev(
                "eat_failed",
                1596,
                {"reason": "cancelled:replaced", "request_sequence": -2},
            ),
            ev("walk_finished", 1629, {"ok": True, "why": "arrived"}),
        ]
        + (healing if with_healing else [])
    )
    return sorted(events, key=lambda e: e["monotonic_ns"])


def test_a_walk_waiting_to_heal_is_allowed_standing(tmp_path):
    r = run(tmp_path, _roof_heal_window())
    assert [w["kind"] for w in r] == ["EXEMPT"], r
    assert r[0]["evidence"] == {"heal": 1}
    assert r[0]["wall_s"] > 12


def test_the_same_standstill_without_a_heal_wait_is_still_a_violation(tmp_path):
    r = run(tmp_path, _roof_heal_window(with_healing=False))
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["unjustified_s"] > 12 and r[0]["evidence"] == {}


def test_a_heal_wait_that_stops_reporting_is_not_excused(tmp_path):
    # One report, then 20 s of silence and nothing closes the wait: the report covers
    # 6 s past itself (100 ticks plus a second), the rest is standing still.
    events = sorted(
        [ev("course_started", 0)]
        + still(0, 520)
        + [ev("walk_healing", 10, {"health": 3.0})],
        key=lambda e: e["monotonic_ns"],
    )
    r = run(tmp_path, events)
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["evidence"] == {"heal": 1}
    assert 19 < r[0]["unjustified_s"] < 20


def test_the_walk_moving_on_closes_the_heal_wait(tmp_path):
    # plan_accepted is display noise but still ends the wait; so does the walk's end.
    for closing in ("plan_accepted", "walk_finished", "goto_done", "goto_failed"):
        events = sorted(
            [ev("course_started", 0)]
            + still(0, 200)
            + [ev("walk_healing", 10, {"health": 3.0}), ev(closing, 30)],
            key=lambda e: e["monotonic_ns"],
        )
        r = run(tmp_path, events)
        assert [w["kind"] for w in r] == ["VIOLATION"], closing
        assert r[0]["unjustified_s"] > 8, closing


def _job_wait(tick, end, body="b", reason="furnace_cooking", recorded_by="b"):
    # a job event is shared: every bridge records it, under its own body
    e = ev(
        "job_wait",
        tick,
        {
            "job_id": "g",
            "job_tick": tick,
            "body": body,
            "reason": reason,
            "end": end,
            "cell": "3 64 3",
        },
    )
    e["body_id"] = recorded_by
    return e


def _collect(tick, collected=True):
    data = {"request_sequence": 9, "furnace": {}}
    if collected:
        data.update(collected=3, collected_item="minecraft:iron_ingot")
    return ev("furnace_done", tick, data)


def _furnace_wait(*events):
    # iron_pickaxe: 19 s still beside the furnace while its own batch cooks
    return sorted(
        [ev("course_started", 0)] + still(0, 380) + list(events),
        key=lambda e: e["monotonic_ns"],
    )


def test_a_declared_furnace_wait_that_ends_in_a_collect_is_allowed_standing(tmp_path):
    r = run(tmp_path, _furnace_wait(_job_wait(10, 350), _collect(360)))
    assert [w["kind"] for w in r] == ["EXEMPT"], r
    assert r[0]["evidence"] == {"furnace_cooking": 1}
    assert r[0]["wall_s"] > 18


def test_a_wait_declared_again_and_again_counts_as_one(tmp_path):
    # each re-decision declares the wait anew with a nearer end; the last one is kept
    waits = [_job_wait(t, t + 20) for t in range(10, 350, 20)]
    r = run(tmp_path, _furnace_wait(*waits, _collect(365)))
    assert [w["kind"] for w in r] == ["EXEMPT"], r
    # a chain that never ends in a collect excuses nothing
    assert [w["kind"] for w in run(tmp_path, _furnace_wait(*waits))] == ["VIOLATION"]


def test_a_wait_recorded_in_another_bodys_stream_counts_for_the_body_it_names(tmp_path):
    r = run(
        tmp_path, _furnace_wait(_job_wait(10, 350, recorded_by="first"), _collect(360))
    )
    assert [w["kind"] for w in r] == ["EXEMPT"], r


def test_a_collect_too_late_or_no_collect_leaves_the_wait_flagged(tmp_path):
    late = run(tmp_path, _furnace_wait(_job_wait(10, 350), _collect(391)))
    assert [w["kind"] for w in late] == ["VIOLATION"]
    peek = run(
        tmp_path, _furnace_wait(_job_wait(10, 350), _collect(360, collected=False))
    )
    assert [w["kind"] for w in peek] == ["VIOLATION"]


def test_a_furnace_wait_excuses_nothing_past_its_declared_end(tmp_path):
    # declared to tick 100 and collected at 110: the rest of the 19 s standing is
    # not excused
    r = run(tmp_path, _furnace_wait(_job_wait(10, 100), _collect(110)))
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["unjustified_s"] > 12


def test_another_bodys_wait_does_not_excuse_this_one(tmp_path):
    r = run(tmp_path, _furnace_wait(_job_wait(10, 350, body="other"), _collect(360)))
    assert [w["kind"] for w in r] == ["VIOLATION"]


def test_a_wait_declared_for_another_reason_is_flagged(tmp_path):
    for reason in ("furnace_collecting", "candidate_claimed"):
        r = run(
            tmp_path, _furnace_wait(_job_wait(10, 350, reason=reason), _collect(360))
        )
        assert [w["kind"] for w in r] == ["VIOLATION"], reason


def _share_done(tick, body="b", recorded_by="b", reason="share_done"):
    # oak_log_two: bot-2 held its share and stood while the other body got the rest
    e = ev(
        "job_wait",
        tick,
        {"job_id": "g", "job_tick": tick, "body": body, "reason": reason},
    )
    e["body_id"] = recorded_by
    return e


def _standing(*events):
    return sorted(
        [ev("course_started", 0)] + still(0, 380) + list(events),
        key=lambda e: e["monotonic_ns"],
    )


def _team(*bodies):
    # the server's job_joined, one per body of the job; the declared wait is only
    # true while another of these bodies has not finished its own share
    return [ev("job_joined", 5, {"body": body, "job_id": "g"}) for body in bodies]


def _standing_in_team(*events, team=("b", "other")):
    return _standing(*_team(*team), *events)


def test_a_body_whose_share_is_done_may_stand_until_the_job_ends(tmp_path):
    r = run(tmp_path, _standing_in_team(_share_done(10), ev("job_ended", 379)))
    assert [w["kind"] for w in r] == ["EXEMPT"], r
    assert r[0]["evidence"] == {"share_done": 1}
    assert r[0]["wall_s"] > 18


def test_share_done_recorded_in_another_bodys_stream_counts_for_the_body_it_names(
    tmp_path,
):
    r = run(tmp_path, _standing_in_team(_share_done(10, recorded_by="first")))
    assert [w["kind"] for w in r] == ["EXEMPT"], r


def test_the_bodys_next_work_ends_the_share_done_excuse(tmp_path):
    # given work again (a plan, a walk, a break, a place, a craft or another wait),
    # it is judged from then on
    dug = {"position": [1, 64, 1]}
    for work in (
        [ev("plan_accepted", 100)],
        [ev("walk_finished", 100)],
        [
            ev("dig_packet", 100, {"action": "START_DESTROY_BLOCK", **dug}),
            ev("block_broken", 101, dug),
        ],
        [ev("place_block_done", 100)],
        [ev("craft_done", 100)],
        [_job_wait(100, 120, reason="candidate_claimed")],
        [{**ev("job_ended", 100), "body_id": "first"}],
    ):
        r = run(tmp_path, _standing_in_team(_share_done(10), *work))
        assert [w["kind"] for w in r] == ["VIOLATION"], work
        assert r[0]["unjustified_s"] > 12, work


def test_work_of_another_body_does_not_end_the_share_done_excuse(tmp_path):
    other = ev("plan_accepted", 100)
    other["body_id"] = "other"
    r = run(tmp_path, _standing_in_team(_share_done(10), other))
    assert [w["kind"] for w in r] == ["EXEMPT"], r


def test_another_bodys_share_done_does_not_excuse_this_one(tmp_path):
    r = run(tmp_path, _standing_in_team(_share_done(10, body="other")))
    assert [w["kind"] for w in r] == ["VIOLATION"]


def test_a_wait_without_an_end_for_another_reason_excuses_nothing(tmp_path):
    r = run(tmp_path, _standing_in_team(_share_done(10, reason="candidate_claimed")))
    assert [w["kind"] for w in r] == ["VIOLATION"]


def test_share_done_without_another_body_in_the_job_is_flagged(tmp_path):
    # nobody is recorded as still at work: the declared wait has nothing behind it
    for team in ((), ("b",)):
        r = run(tmp_path, _standing_in_team(_share_done(10), team=team))
        assert [w["kind"] for w in r] == ["VIOLATION"], team
        assert r[0]["unjustified_s"] > 18, team


def test_share_done_ends_when_every_other_body_has_finished_too(tmp_path):
    # the other body declares its own share done at tick 100: from there nobody is
    # still at work, so the wait is no longer true, however long the log goes on
    other = _share_done(100, body="other")
    r = run(tmp_path, _standing_in_team(_share_done(10), other))
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["unjustified_s"] > 12


def test_share_done_ends_when_the_other_body_is_gone_from_the_job(tmp_path):
    gone = ev("job_body_gone", 100, {"body": "other", "job_id": "g"})
    r = run(tmp_path, _standing_in_team(_share_done(10), gone))
    assert [w["kind"] for w in r] == ["VIOLATION"]
    assert r[0]["unjustified_s"] > 12


def test_share_done_holds_while_one_of_three_bodies_is_still_at_work(tmp_path):
    other = _share_done(100, body="other")
    r = run(
        tmp_path,
        _standing_in_team(_share_done(10), other, team=("b", "other", "third")),
    )
    assert [w["kind"] for w in r] == ["EXEMPT"], r


def _work_of(body, tick):
    e = ev("plan_accepted", tick)
    e["body_id"] = body
    return e


def test_another_bodys_share_done_counts_only_until_it_is_given_work_again(tmp_path):
    # the other body held its share at tick 8, then takeOver gave it more and it
    # worked on (tick 20): when this body declares its share done at 50, somebody
    # is still at work
    events = (_share_done(8, body="other"), _work_of("other", 20), _share_done(50))
    r = run(tmp_path, _standing_in_team(*events))
    assert [w["kind"] for w in r] == ["EXEMPT"], r


def test_the_excuse_ends_when_the_reworked_body_declares_its_share_done_again(tmp_path):
    events = (
        _share_done(8, body="other"),
        _work_of("other", 20),
        _share_done(50),
        _share_done(200, body="other"),
    )
    r = run(tmp_path, _standing_in_team(*events))
    assert [w["kind"] for w in r] == ["VIOLATION"], r
    assert 8 < r[0]["unjustified_s"] < 10, r


def test_all_others_must_be_done_at_the_same_time(tmp_path):
    # "other" is done 8..20 and again from 200; "third" is done only from 100:
    # every other body is done together first at 200
    events = (
        _share_done(8, body="other"),
        _work_of("other", 20),
        _share_done(100, body="third"),
        _share_done(50),
        _share_done(200, body="other"),
    )
    r = run(tmp_path, _standing_in_team(*events, team=("b", "other", "third")))
    assert [w["kind"] for w in r] == ["VIOLATION"], r
    assert 8 < r[0]["unjustified_s"] < 10, r


def _joined(tick, body="b"):
    # oak_log_two: bot-2's client sends only spawn/kit/heartbeat; its work starts when
    # the server adds it to the job the first body's client started. The event is
    # addressed to that first body and recorded in both logs, each under its own body.
    e = ev("job_joined", tick, {"body": body, "job_id": "g"})
    e["payload"]["body_id"] = "first"
    return e


def _joined_run(tmp_path, joined, samples):
    events = [ev("body_state", 0, {"state": "ready"}), joined, *samples]
    events.append(ev("stopped", samples[-1]["payload"]["tick"]))
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    res = ig.analyse(f, 5.0, 0.5)
    meta = next(r for r in res if r["kind"] == "META" and r["body"][2] == "b")
    return meta, [r for r in res if r["kind"] != "META"]


def test_a_body_joined_to_another_bodys_job_has_active_work(tmp_path):
    moving = [sample(t, t * 0.2) for t in range(1, 200)]
    meta, _ = _joined_run(tmp_path, _joined(1), moving)
    assert "no active work observed" not in meta["incomplete"], meta


def test_a_job_joined_naming_another_body_is_no_work_of_this_one(tmp_path):
    moving = [sample(t, t * 0.2) for t in range(1, 200)]
    meta, _ = _joined_run(tmp_path, _joined(1, body="other"), moving)
    assert "no active work observed" in meta["incomplete"], meta


def test_a_joined_body_that_stands_still_is_still_a_violation(tmp_path):
    meta, wins = _joined_run(tmp_path, _joined(1), still(1, 200))
    assert "no active work observed" not in meta["incomplete"], meta
    assert [w["kind"] for w in wins] == ["VIOLATION"], wins
    assert wins[0]["unjustified_s"] > 9


def _team_run(tmp_path, *events, stop):
    """A body whose client asked for nothing: ready, the events, then its own stop."""
    events = [ev("body_state", 0, {"state": "ready"}), *events, ev("stopped", stop)]
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(map(json.dumps, events)), encoding="utf8")
    res = ig.analyse(f, 5.0, 0.5)
    meta = next(r for r in res if r["kind"] == "META" and r["body"][2] == "b")
    return meta, [r for r in res if r["kind"] != "META"]


def _job_ended(tick):
    return ev("job_ended", tick, {"job_id": "g", "status": "DONE"})


def _job_left(tick, body="b"):
    return ev("job_left", tick, {"body": body, "job_id": "g"})


def _break(tick, position=(1, 2, 3)):
    start = ev(
        "dig_packet",
        tick,
        {"action": "START_DESTROY_BLOCK", "position": list(position)},
    )
    return [start, ev("block_broken", tick + 20, {"position": list(position)})]


def test_a_joined_body_that_works_is_conclusive_with_no_violation(tmp_path):
    # bot-2 of oak_log_two: joined at the job's start, moves, then stands between breaks
    work = [e for t in range(100, 240, 40) for e in _break(t)]
    meta, wins = _team_run(
        tmp_path,
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 100)],
        *still(100, 260, 20.0),
        *work,
        _job_ended(260),
        stop=262,
    )
    assert meta["incomplete"] == [], meta
    assert [w["kind"] for w in wins] == ["EXEMPT"], wins


def test_a_joined_body_that_joins_and_then_stands_while_the_job_lives_is_flagged(
    tmp_path,
):
    meta, wins = _team_run(
        tmp_path,
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 60)],
        *still(60, 300, 8.0),
        _job_ended(300),
        stop=302,
    )
    assert [w["kind"] for w in wins] == ["VIOLATION"], wins
    assert wins[0]["unjustified_s"] > 9, wins


def test_a_joined_body_is_not_judged_after_its_job_ends(tmp_path):
    # the job ended at tick 200: the body standing from 150 on stood 2.5 s of the job
    meta, wins = _team_run(
        tmp_path,
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 150)],
        *still(150, 600, 30.0),
        _job_ended(200),
        stop=602,
    )
    assert [w for w in wins if w["kind"] == "VIOLATION"] == [], wins
    assert meta["tick_span"][1] <= 200, meta


def test_a_joined_body_is_not_judged_after_it_leaves_the_job(tmp_path):
    # the job goes on for others; this body left at tick 200, then stands to its stop
    meta, wins = _team_run(
        tmp_path,
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 150)],
        *still(150, 600, 30.0),
        _job_left(200),
        _job_ended(590),
        stop=602,
    )
    assert [w for w in wins if w["kind"] == "VIOLATION"] == [], wins
    assert meta["tick_span"][1] <= 200, meta


def test_a_joined_body_is_not_judged_before_it_joins(tmp_path):
    # ready long before the job reached it: standing then is no work it was given
    meta, wins = _team_run(
        tmp_path,
        _joined(140),
        *still(0, 140, 0.0),
        *[sample(t, (t - 140) * 0.2) for t in range(140, 300)],
        _job_ended(300),
        stop=302,
    )
    assert wins == [], wins
    assert meta["tick_span"][0] >= 140, meta


def test_a_joined_body_whose_job_never_ends_in_the_log_is_judged_to_its_own_end(
    tmp_path,
):
    meta, wins = _team_run(
        tmp_path,
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 60)],
        *still(60, 300, 8.0),
        stop=302,
    )
    assert [w["kind"] for w in wins] == ["VIOLATION"], wins


def test_a_body_with_requests_of_its_own_is_still_judged_after_the_job_ends(tmp_path):
    # only a body whose work is the join alone has its span cut to the job's
    meta, wins = _team_run(
        tmp_path,
        ev("course_started", 0),
        _joined(20),
        *[sample(t, t * 0.2) for t in range(20, 150)],
        *still(150, 600, 30.0),
        _job_ended(200),
        stop=602,
    )
    assert [w["kind"] for w in wins] == ["VIOLATION"], wins


def test_job_started_opens_the_window_after_the_harness_setup(tmp_path):
    # The scaffold course clears and builds its area before the body moves (run
    # 20261118T013316689139Z: 3.1 s counted against leg 0 for the kit's own work)
    started = {
        "body_id": "b",
        "monotonic_ns": int((T0 + 140 / 20) * 1e9),
        "type": "job_started",
        "payload": {"job": "scaffold-course"},
    }
    moving = [sample(t, (t - 140) * 0.2) for t in range(140, 180)]
    r = run(tmp_path, [ev("course_started", 0), *still(0, 140), started, *moving])
    assert r == []


def _write_sqlite(tmp_path, events):
    from mclab.event_log import EventWriter

    store = tmp_path / "events.sqlite3"
    writer = EventWriter(store)
    for seq, rec in enumerate(events, 1):
        writer.add({"sequence": seq, "run_id": "r", "episode_id": "e", **rec})
    writer.close()
    return store


def test_merged_policy_samples_still_detect_violation(tmp_path):
    store = _write_sqlite(
        tmp_path, [ev("course_started", 0)] + still(0, 200) + [ev("stopped", 199)]
    )
    res = ig.analyse(store, 5.0, 0.5)
    meta = next(r for r in res if r["kind"] == "META")
    wins = [r for r in res if r["kind"] != "META"]
    assert meta["unknown"] == []
    assert [w["kind"] for w in wins] == ["VIOLATION"]
    assert wins[0]["unjustified_s"] >= 9.0


def test_merged_observations_still_detect_violation(tmp_path):
    store = _write_sqlite(
        tmp_path,
        [ev("course_started", 0)]
        + [observation(t, 0.0) for t in range(120)]
        + [ev("stopped", 119)],
    )
    res = ig.analyse(store, 5.0, 0.5)
    meta = next(r for r in res if r["kind"] == "META")
    wins = [r for r in res if r["kind"] != "META"]
    assert meta["unknown"] == []
    assert [w["kind"] for w in wins] == ["VIOLATION"]
    assert wins[0]["wall_s"] >= 5.0


def test_real_gap_between_merged_rows_stays_unknown(tmp_path):
    events = (
        [ev("course_started", 0)]
        + still(0, 20)
        + still(160, 180)
        + [ev("stopped", 179)]
    )
    store = _write_sqlite(tmp_path, events)
    res = ig.analyse(store, 5.0, 0.5)
    meta = next(r for r in res if r["kind"] == "META")
    assert len(meta["unknown"]) == 1
    gap = meta["unknown"][0][1] - meta["unknown"][0][0]
    assert 6.9 <= gap <= 7.2


def _job_started(tick):
    return {
        "body_id": "b",
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "job_started",
        "payload": {"job": "scaffold-course"},
    }


def test_a_marker_inside_a_merged_row_takes_the_tick_of_its_own_time(tmp_path):
    # Run 20261220T050251272720Z (descend): the body stood still while the course was
    # set up, its observations merged into one row up to tick 554, and job_started came
    # 2.9 s before that row's last report. It took tick 554 with its own earlier wall
    # time, so the window looked unobserved for its first 2.9 s.
    events = [
        *[observation(t, 0.0) for t in range(0, 70)],
        _job_started(70),
        *[observation(t, 0.0) for t in range(70, 140)],
        *[observation(t, (t - 140) * 0.2) for t in range(140, 180)],
    ]
    store = _write_sqlite(tmp_path, events)
    body = ig.load(store)[("r", "e", "b", 0)]
    assert abs(body["ready"] - 70) <= 1, body["ready"]
    meta = next(r for r in ig.analyse(store, 5.0, 0.5) if r["kind"] == "META")
    assert "unobserved time after active start" not in meta["incomplete"], meta
    assert "unobserved start of active interval" not in meta["incomplete"], meta


def test_a_merged_still_row_covers_the_end_of_the_window_to_the_tick(tmp_path):
    # Run 20261220T053638146319Z (raw_iron_two): the body stood still to the end of the
    # job in one merged row; its checkpoints were 0.5 s (10 ticks) apart, so the last
    # one before the end lay 7 ticks short of it and the end read as unobserved.
    events = [
        ev("course_started", 0),
        *[observation(t, 0.0) for t in range(0, 200)],
        ev("stopped", 197),
    ]
    store = _write_sqlite(tmp_path, events)
    body = ig.load(store)[("r", "e", "b", 0)]
    ticks = sorted(s[0] for s in body["samples"])
    assert max(b - a for a, b in zip(ticks, ticks[1:], strict=False)) <= ig.SPARSE_TICKS
    meta = next(r for r in ig.analyse(store, 5.0, 0.5) if r["kind"] == "META")
    assert "unobserved end of active interval" not in meta["incomplete"], meta


def _ev_for(body, typ, tick, data=None, launch=None):
    payload = {"type": typ, "tick": tick, "data": data or {}}
    if launch is not None:
        payload["launch_id"] = launch
    rec = {
        "body_id": body,
        "monotonic_ns": int((T0 + tick / 20) * 1e9),
        "type": "server_event",
        "payload": payload,
    }
    if launch is not None:
        rec["launch_id"] = launch
    return rec


def _sample_for(body, tick, x, launch=None):
    return _ev_for(
        body,
        "policy_sample",
        tick,
        {"body": {"position": [x, 64.0, 0.0]}},
        launch=launch,
    )


def _peer_join(who, target, tick, job="structure", launch="L1"):
    return _ev_for(who, "job_joined", tick, {"body": target, "job_id": job}, launch)


def _peer_share_done(who, target, tick, launch="L1"):
    return _ev_for(
        who, "job_wait", tick, {"body": target, "reason": "share_done"}, launch
    )


def _write_peer_jsonl(dir_path, events):
    (dir_path / "events.jsonl").write_text(
        "\n".join(json.dumps(e) for e in events), encoding="utf8"
    )


def test_other_bodys_share_done_in_earlier_job_ends_at_job_ended(tmp_path):
    events = [
        _ev_for("b", "course_started", 0, launch="L1"),
        _ev_for("b2", "course_started", 0, launch="L1"),
        _peer_join("b", "b", 0, "site"),
        _peer_join("b", "b2", 0, "site"),
        _peer_share_done("b", "b2", 20),
        _ev_for("b", "job_ended", 100, {"job_id": "site"}, launch="L1"),
        _peer_join("b", "b", 120),
        _peer_join("b", "b2", 120),
        _peer_share_done("b", "b", 120),
    ]
    events += [
        _sample_for("b", t, t * 0.4 if t < 120 else 48.0, launch="L1")
        for t in range(0, 301)
    ]
    events += [
        _sample_for("b2", t, 0.0 if t < 120 else (t - 120) * 0.4, launch="L1")
        for t in range(0, 301)
    ]
    events += [
        _ev_for("b", "job_ended", 300, {"job_id": "structure"}, launch="L1"),
        _ev_for("b", "stopped", 300, launch="L1"),
        _ev_for("b2", "stopped", 300, launch="L1"),
    ]
    _write_peer_jsonl(tmp_path, events)
    wins = [r for r in ig.analyse(tmp_path, 5.0, 0.5) if r["kind"] != "META"]
    assert all(w["kind"] == "EXEMPT" for w in wins), wins
    assert any(w["body"][2] == "b" for w in wins), wins


def test_other_bodys_work_in_sibling_bot_dir_ends_its_share_done(tmp_path):
    bot1 = (
        [
            _ev_for("b", "course_started", 0, launch="L1"),
            _peer_join("b", "b", 0),
            _peer_join("b", "b2", 0),
            _peer_share_done("b", "b2", 20),
            _peer_share_done("b", "b", 120),
        ]
        + [
            _sample_for("b", t, t * 0.4 if t < 120 else 48.0, launch="L1")
            for t in range(0, 321)
        ]
        + [
            _ev_for("b", "job_ended", 320, {"job_id": "structure"}, launch="L1"),
            _ev_for("b", "stopped", 320, launch="L1"),
        ]
    )
    bot2 = (
        [
            _ev_for("b2", "course_started", 0, launch="L1"),
            _peer_join("b2", "b", 0),
            _peer_join("b2", "b2", 0),
            _peer_share_done("b2", "b2", 20),
            _ev_for("b2", "place_block_done", 100, {}, launch="L1"),
        ]
        + [
            _sample_for("b2", t, 0.0 if t < 100 else (t - 100) * 0.4, launch="L1")
            for t in range(0, 321)
        ]
        + [_ev_for("b2", "stopped", 320, launch="L1")]
    )
    _write_peer_jsonl(tmp_path, bot1)
    (tmp_path / "bot-2").mkdir()
    _write_peer_jsonl(tmp_path / "bot-2", bot2)

    res = ig.analyse(tmp_path, 5.0, 0.5)
    assert {r["body"][2] for r in res} == {"b"}, res
    wins = [r for r in res if r["kind"] != "META"]
    assert [w["kind"] for w in wins] == ["EXEMPT"], wins


def test_mutual_share_done_across_bot_dirs_still_flags_violation(tmp_path):
    bot1 = (
        [
            _ev_for("b", "course_started", 0, launch="L1"),
            _peer_join("b", "b", 0),
            _peer_join("b", "b2", 0),
            _peer_share_done("b", "b2", 20),
            _peer_share_done("b", "b", 120),
        ]
        + [
            _sample_for("b", t, t * 0.4 if t < 120 else 48.0, launch="L1")
            for t in range(0, 321)
        ]
        + [
            _ev_for("b", "job_ended", 320, {"job_id": "structure"}, launch="L1"),
            _ev_for("b", "stopped", 320, launch="L1"),
        ]
    )
    bot2 = (
        [
            _ev_for("b2", "course_started", 0, launch="L1"),
            _peer_join("b2", "b", 0),
            _peer_join("b2", "b2", 0),
            _peer_share_done("b2", "b2", 20),
        ]
        + [_sample_for("b2", t, 0.0, launch="L1") for t in range(0, 321)]
        + [_ev_for("b2", "stopped", 320, launch="L1")]
    )
    _write_peer_jsonl(tmp_path, bot1)
    (tmp_path / "bot-2").mkdir()
    _write_peer_jsonl(tmp_path / "bot-2", bot2)

    res = ig.analyse(tmp_path, 5.0, 0.5)
    assert {r["body"][2] for r in res} == {"b"}, res
    wins = [r for r in res if r["kind"] != "META"]
    assert [w["kind"] for w in wins] == ["VIOLATION"], wins
