"""Runs side by side: what was set differently first, then what came out."""

from mclab import run_compare


def record(run="20261119T133618892664Z", *, outcome="pass", task="t", **over):
    value = {
        "run": run,
        "name": None,
        "label": "tower",
        "task": task,
        "key": task,
        "task_source": "recorded",
        "checkout": "mcb",
        "folder": "/nowhere",
        "config": {"run.bots": 3, "run.supply": True},
        "cases": [
            {"case": "built", "pass": outcome == "pass", "numbers": {"ticks": 100}}
        ],
        "digest": {
            "run": run,
            "outcome": outcome,
            "started_at": "2026-11-19T13:36:18Z",
            "duration_s": 100.0,
            "phases_s": {"site": 10.0, "building": 80.0},
            "progress": {"placed": 50, "total": 50, "wrong": 0, "missing": 0},
            "stalls": {"watchdog": {"count": 0, "total_s": 0.0}, "standstills": None},
            "git": {"commit": "a" * 40, "dirty": False},
            "failure": None,
        },
    }
    digest = over.pop("digest", {})
    value.update(over)
    value["digest"].update(digest)
    return value


def rows(result, title):
    (section,) = [s for s in result["sections"] if s["title"] == title]
    return {r["label"]: r["cells"] for r in section["rows"]}


def test_setup_differences_come_before_results_and_same_settings_are_only_counted():
    other = record(config={"run.bots": 5, "run.supply": True})
    result = run_compare.compare([record(), other])
    assert [s["title"] for s in result["sections"]][:2] == ["Setup", "Result"]
    setup = rows(result, "Setup")
    assert [c["text"] for c in setup["bots"]] == ["3", "5"]
    assert "supply" not in setup
    assert (
        result["same_settings"] == 3
    )  # supply, the commit, and that nothing was uncommitted


def test_off_unset_and_not_recorded_are_three_things():
    a = record(config={"run.x": False, "run.y": None, "run.z": 0})
    b = record(config={"run.x": True, "run.y": 0})
    setup = rows(run_compare.compare([a, b]), "Setup")
    assert [c["text"] for c in setup["x"]] == ["no", "yes"]
    assert [c["text"] for c in setup["y"]] == ["not set", "0"]
    assert [c["text"] for c in setup["z"]] == ["0", "not recorded"]


def test_a_run_without_recorded_settings_is_said_not_listed_line_by_line():
    result = run_compare.compare([record(), record(config={})])
    assert set(rows(result, "Setup")) == {"settings"}
    assert rows(result, "Setup")["settings"][1]["text"] == "not recorded"


def test_a_change_of_ten_percent_is_marked_and_less_is_not():
    result = run_compare.compare(
        [
            record(),
            record(digest={"duration_s": 80.0}),
            record(digest={"duration_s": 105.0}),
        ]
    )
    cells = rows(result, "Time")["whole run"]
    assert cells[0] == {"text": "1:40"}
    assert cells[1] == {"text": "1:20", "note": "-0:20, -20%", "tone": "better"}
    assert cells[2] == {"text": "1:45", "note": "+0:05, +5%"}


def test_a_failed_run_is_not_faster():
    failed = record(outcome="fail", digest={"duration_s": 10.0})
    result = run_compare.compare([record(), failed])
    assert "tone" not in rows(result, "Time")["whole run"][1]
    assert rows(result, "Result")["outcome"][1]["tone"] == "worse"


def test_zero_is_a_result_and_missing_is_not_zero():
    other = record(digest={"stalls": {"watchdog": None, "standstills": None}})
    result = run_compare.compare([record(), other])
    cells = rows(result, "Result")["stalls"]
    assert [c["text"] for c in cells] == ["0", "not recorded"]
    assert "note" not in cells[1]
    assert "stood still" not in rows(result, "Result")  # neither run knows


def test_different_tasks_get_no_better_or_worse():
    other = record(task="u", digest={"duration_s": 10.0})
    result = run_compare.compare([record(), other])
    assert not result["same_task"] and "different tasks" in result["why_not"]
    assert "tone" not in rows(result, "Time")["whole run"][1]


def test_a_task_that_is_not_known_matches_nothing():
    result = run_compare.compare([record(task=None), record(task=None)])
    assert not result["same_task"] and "not recorded" in result["why_not"]


def test_a_guessed_task_is_said():
    result = run_compare.compare([record(), record(task_source="guessed")])
    assert result["same_task"] and any("guess" in n for n in result["notes"])


def test_cases_show_what_differs_and_a_case_only_one_run_has():
    a = record(
        cases=[{"case": "built", "pass": True, "numbers": {"ticks": 100, "n": 1}}]
    )
    b = record(
        cases=[
            {"case": "built", "pass": False, "numbers": {"ticks": 140, "n": 1}},
            {"case": "lit", "pass": True, "numbers": {}},
        ]
    )
    cases = rows(run_compare.compare([a, b]), "Cases")
    assert [c["text"] for c in cases["built"]] == ["pass", "fail"]
    assert [c["text"] for c in cases["built: ticks"]] == ["100", "140"]
    assert "built: n" not in cases
    assert [c["text"] for c in cases["lit"]] == ["no such case", "pass"]


def test_the_text_has_one_column_per_run():
    lines = run_compare.text(run_compare.compare([record(), record(name="mine")]))
    assert any("mine" in line for line in lines)
    assert any(line.startswith("Time") for line in lines)
