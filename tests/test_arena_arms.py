"""Comparing the arms of a team-play experiment (mclab.arena_arms)."""

import json

import pytest

from mclab import arena_arms as arms


def _run(outcome="won", waves=10, seconds=300.0, deaths=(0, 0, 0), hurt=None,
         steps=None, wave_times=None, min_health=8.0):  # fmt: skip
    names = ["MCBot", "MCBot2", "MCBot3"][: len(deaths)]
    return {
        "outcome": outcome,
        "waves_cleared": waves,
        "waves": 10,
        "seconds": seconds,
        "min_health": min_health,
        "hurt_by": hurt or {"minecraft:ravager": 30.0, "magic": 10.0},
        "wave_times": wave_times or [{"wave": 1, "t": 10.0}, {"wave": 2, "t": 30.0}],
        "players": {
            n: {"deaths": d, "mob_kills": 10, "damage_dealt": 100.0}
            for n, d in zip(names, deaths, strict=True)
        },
        "bots": {n: {"steps": (steps or {}).get(n, [])} for n in names},
    }


def _series(tmp_path, label, runs, name=None, **extra):
    path = tmp_path / (name or f"{label}.json")
    path.write_text(json.dumps({"label": label, "runs": runs, **extra}))
    return path


def test_an_arm_sums_its_matches():
    support = {"action": "throw", "purpose": "support", "ok": True}
    heal = {"action": "drink", "purpose": "heal", "ok": True}
    runs = [
        _run(),
        _run(outcome="lost", waves=7, seconds=500.0, deaths=(1, 1, 1),
             hurt={"minecraft:vindicator": 60.0}, min_health=0.0,
             steps={"MCBot3": [support, support, heal]}),
    ]  # fmt: skip
    got = arms.arm(runs)
    assert got["matches"] == 2 and got["wins"] == 1
    assert got["win_rate"] == 0.5
    assert got["mean_waves"] == 8.5
    assert got["median_won_seconds"] == 300.0
    assert got["mean_seconds"] == 400.0  # how long it lasted, won or lost
    assert got["deaths"] == 3 and got["deaths_per_match"] == 1.5
    assert got["damage_taken_per_match"] == 50.0  # (40 + 60) / 2
    assert got["support_throws"] == 2 and got["heals"] == 1
    # the match's own tally: three players, ten kills and 100 damage each
    assert got["kills_per_match"] == 30.0
    assert got["damage_dealt_per_match"] == 300.0
    assert got["min_health"] == 0.0


def test_an_arm_with_no_win_has_no_won_time():
    assert arms.arm([_run(outcome="lost")])["median_won_seconds"] is None
    assert arms.arm([])["matches"] == 0


def test_wave_pace_is_the_mean_time_each_wave_was_cleared_by():
    runs = [
        _run(wave_times=[{"wave": 1, "t": 10.0}, {"wave": 2, "t": 30.0}]),
        _run(wave_times=[{"wave": 1, "t": 20.0}]),
    ]
    assert arms.arm(runs)["wave_pace"] == {1: 15.0, 2: 30.0}


def test_series_are_grouped_into_arms_by_label_prefix(tmp_path):
    a = _series(tmp_path, "arm-B-solo-1", [_run()])
    b = _series(tmp_path, "arm-B-solo-2", [_run(outcome="lost")])
    c = _series(tmp_path, "arm-C-squad-1", [_run()])
    _series(tmp_path, "pilot-strong-solo", [_run()])
    got = arms.load(tmp_path, {"B": "arm-B-", "C": "arm-C-"})
    assert sorted(got) == ["B", "C"]
    assert [p.name for p in got["B"]["series"]] == [a.name, b.name]
    assert got["B"]["matches"] == 2 and got["C"]["series"] == [c]


def test_captain_turns_are_counted_from_the_coordinator_log(tmp_path):
    log = tmp_path / "turns.jsonl"
    rows = [
        {"ts": "2026-11-29T05:00:00.000Z", "latency_ms": 800, "error": None,
         "team_strategy": {"mode": "kite", "focus": "minecraft:evoker", "leader": None}},
        {"ts": "2026-11-29T05:00:15.000Z", "latency_ms": 1200, "error": None,
         "team_strategy": None},
        {"ts": "2026-11-29T05:00:30.000Z", "latency_ms": 0, "error": "timeout"},
        {"ts": "2026-11-29T07:00:00.000Z", "latency_ms": 900, "error": None},
    ]  # fmt: skip
    log.write_text("\n".join(json.dumps(r) for r in rows))
    got = arms.captain(log, since="2026-11-29T04:59:00Z", until="2026-11-29T06:00:00Z")
    assert got["turns"] == 3 and got["errors"] == 1
    assert got["median_latency_ms"] == 1000.0
    assert got["strategies"] == [{"mode": "kite", "focus": "minecraft:evoker",
                                  "leader": None}]  # fmt: skip


def test_a_missing_coordinator_log_is_no_turns(tmp_path):
    got = arms.captain(tmp_path / "none.jsonl")
    assert got == {"turns": 0, "errors": 0, "median_latency_ms": None,
                   "strategies": []}  # fmt: skip


def test_the_table_lists_every_arm(tmp_path):
    _series(tmp_path, "arm-B-solo-1", [_run()])
    table = arms.table(arms.load(tmp_path, {"B": "arm-B-"}))
    assert table.splitlines()[0].startswith("| Arm |")
    assert "| B |" in table and "Mean time (s)" in table
    assert "Damage dealt/match" in table


@pytest.mark.parametrize("bad", [[], {"runs": "x"}])
def test_a_record_without_runs_is_skipped(tmp_path, bad):
    (tmp_path / "x.json").write_text(json.dumps(bad))
    assert arms.load(tmp_path, {"B": "arm-B-"}) == {}
