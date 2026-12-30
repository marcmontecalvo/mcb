"""Records of runs that outlive the run folder and the checkout it was made in."""

import json
import os
import shutil
import subprocess
import sys
import time

import pytest
from run_fixtures import START, age, make_run, write_json

from mclab import prune, run_digest, run_history, run_records

A, B, C = "20261119T133618892664Z", "20261120T133618892664Z", "20261121T133618892664Z"
KEY = "build:house-large@-24,64,56#31415926"


def worktree(main, name):
    """A linked git worktree beside ``main``, as git lays it out."""
    tree = main.parent / name
    tree.mkdir(parents=True)
    link = main / ".git" / "worktrees" / name
    link.mkdir(parents=True)
    (link / "gitdir").write_text(f"{tree / '.git'}\n", encoding="utf-8")
    (tree / ".git").write_text(f"gitdir: {link}\n", encoding="utf-8")
    return tree


def folder(root, stamp, files):
    run = root / "results" / "companion" / stamp
    run.mkdir(parents=True)
    for name, value in files.items():
        write_json(run / name, value)
    age(run, 3 * 86400)
    return run


def done(**numbers):
    return {"case": "the build is done", "pass": True, "detail": str(numbers)}


@pytest.fixture
def main(tmp_path):
    root = tmp_path / "main"
    (root / ".git").mkdir(parents=True)
    return root


def test_every_checkout_of_the_computer_keeps_its_records_in_the_main_one(main):
    tree = worktree(main, "tree")
    make_run(main, A, result="fail")
    make_run(tree, B, result="pass")

    assert run_records.sync(tree)["saved"] == 2

    assert run_records.home(tree) == main / "results" / "run-records"
    found = run_records.load_all(main)
    assert [r["run"] for r in found] == [A, B]
    assert [r["checkout"] for r in found] == ["main", "tree"]
    assert {r["key"] for r in found} == {KEY}


def test_a_record_outlives_its_worktree(main):
    tree = worktree(main, "tree")
    make_run(tree, A, result="fail")
    run_records.sync(main)
    shutil.rmtree(tree)

    assert run_records.sync(main)["saved"] == 0
    (kept,) = run_records.load_all(main)
    assert kept["digest"]["outcome"] == "fail"
    assert not run_records.files_here(kept)


def test_a_second_sync_reads_nothing_that_did_not_change(main):
    make_run(main, A, result="pass")
    run_records.sync(main)
    assert run_records.sync(main) == {"saved": 0, "unreadable": []}


def test_reading_the_log_later_does_not_make_a_run_longer(main):
    run = make_run(main, A, result="pass")
    before = run_records.save(run)["digest"]["duration_s"]
    os.utime(run / "events.jsonl")
    assert run_records.save(run)["digest"]["duration_s"] == before


def test_a_copied_run_is_one_run_and_as_long_as_it_was(main):
    run = make_run(main, A, result="pass", age_s=None)
    run_digest.write(run, ended=True)
    took = run_digest.load(run)["duration_s"]
    copy = worktree(main, "tree") / "results" / "companion" / A
    shutil.copytree(run, copy)
    for path in (*run.iterdir(), *copy.iterdir()):
        os.utime(path, (time.time() + 60, time.time() + 60))

    run_records.sync(main)

    assert run_records.sync(main)["saved"] == 0
    (record,) = run_records.load_all(main)
    assert record["checkout"] == "main" and record["digest"]["duration_s"] == took


def test_all_cases_and_the_whole_config_are_kept(main):
    run = make_run(main, A, result="pass")
    cases = [
        {"case": f"case {n}", "pass": True, "detail": "x" * 900} for n in range(40)
    ]
    write_json(run / "summary.json", cases)
    age(run, 3 * 86400)

    record = run_records.save(run)

    assert len(record["cases"]) == 40
    assert record["config"]["run.supply"] is True
    assert record["config"]["run.iron"] is False  # off is not the same as not recorded
    assert record["config"]["run.raw_iron"] is None
    assert record["config"]["body.awareness.preset"] == "sections"


def test_numbers_in_a_case_are_kept_and_moments_are_not(main):
    rows = [done(done=0, total=50, failed=0, minutes=1.5, created_at=1.7e9, id="j")]
    run = folder(main, A, {"summary.json": rows, "wrong.json": {}})

    (case,) = run_records.save(run)["cases"]

    assert case["numbers"] == {"done": 0, "total": 50, "failed": 0, "minutes": 1.5}


def test_a_killed_run_and_one_still_going_are_kept_as_what_they_are(main):
    make_run(main, A, result="killed")
    going = make_run(main, B, result="running", age_s=None)
    run_records.sync(main)
    assert [r["digest"]["outcome"] for r in run_records.load_all(main)] == [
        "aborted",
        "running",
    ]

    age(going, 3 * 86400)
    write_json(going / "progress.json", {"stage": "placing", "done": 1, "total": 5})
    age(going, 3 * 86400)
    run_records.sync(main)
    assert run_records.load_all(main)[1]["digest"]["outcome"] == "aborted"


def test_a_run_whose_folder_went_while_it_ran_did_not_go_on_for_ever(main):
    going = make_run(main, A, result="running", age_s=None)
    run_records.sync(main)
    shutil.rmtree(going)
    assert run_records.load_all(main)[0]["digest"]["outcome"] == "aborted"


def test_a_run_whose_process_is_gone_is_over_at_once(main):
    going = make_run(main, A, result="running", age_s=None)
    gone = subprocess.Popen([sys.executable, "-c", ""])
    gone.wait()
    write_json(going / "origin.json", {"script": "run-build", "pid": gone.pid})
    assert run_records.save(going)["digest"]["outcome"] == "aborted"
    write_json(going / "origin.json", {"script": "run-build", "pid": os.getpid()})
    assert run_records.save(going)["digest"]["outcome"] == "running"


def test_a_name_and_a_note_stay_when_the_run_is_read_again(main):
    run = make_run(main, A, result="fail")
    run_records.sync(main)
    run_records.mark(main, A, name="before the fix", note="stalls at the roof")
    run_digest.write(run)

    run_records.sync(main)

    (record,) = run_records.load_all(main)
    assert (record["name"], record["note"]) == ("before the fix", "stalls at the roof")
    assert record["digest"]["stalls"]["standstills"]["count"] == 1


def test_one_name_is_for_one_run(main):
    make_run(main, A)
    make_run(main, B)
    run_records.sync(main)
    run_records.mark(main, A, name="Best")
    with pytest.raises(ValueError, match="already"):
        run_records.mark(main, B, name="best")


def test_what_only_the_log_knew_stays_after_a_prune(main):
    run = make_run(main, A, result="fail")
    run_digest.write(run)
    before = run_records.save(run)
    for name in ("events.jsonl", "digest.json"):
        (run / name).unlink()

    after = run_records.save(run)

    assert after["digest"]["stalls"] == before["digest"]["stalls"]
    assert after["digest"]["phases_s"] == before["digest"]["phases_s"]


def test_a_live_build_is_known_by_its_plan_and_crew(main):
    argv = "--build plans/tower.build.json --origin 0 64 0 --bots 10 --survival".split()
    origin = {"script": "live-build", "argv": argv, "git": {"commit": "b" * 40}}
    run = folder(
        main, A, {"origin.json": origin, "summary.json": [done(done=9, total=9)]}
    )

    record = run_records.save(run)

    assert record["key"] == "live-build:tower+survival+bots=10"
    assert record["task"] == "live-build:tower+survival"
    assert record["task_source"] == "recorded"
    assert record["label"] == "tower, survival, 10 bots"
    assert record["digest"]["progress"]["placed"] == 9
    assert record["digest"]["git"]["commit"] == "b" * 40
    assert record["config"]["origin"] == [0, 64, 0]


@pytest.mark.parametrize(
    ("argv", "task"),
    [
        (["--go-on", "live-1"], "live-build:tower+go-on"),
        (["--again", "live-1"], "live-build:tower+again"),
    ],
)
def test_the_rest_of_a_build_is_another_task_than_the_whole(main, argv, task):
    argv = ["--build", "tower.build.json", "--origin", "0", "64", "0", *argv]
    run = folder(main, A, {"origin.json": {"script": "live-build", "argv": argv}})
    assert run_records.save(run)["task"] == task


def test_a_check_is_known_by_its_script_and_what_it_was_asked(main):
    origin = {"script": "check-redstone", "argv": ["kelp_farm"]}
    run = folder(main, A, {"origin.json": origin, "summary.json": []})
    assert run_records.save(run)["task"] == "check-redstone kelp_farm"


def test_an_old_run_that_does_not_say_is_guessed_from_its_cases(main):
    rows = [{"case": "kelp_farm: built", "pass": True, "detail": "{'done': 4}"}]
    device = folder(main, A, {"summary.json": rows, "devices.json": {}})
    built = folder(main, B, {"summary.json": [done(done=5, total=7)], "wrong.json": {}})
    silent = folder(main, C, {"circuits.json": {}})

    assert run_records.save(device)["task"] == "kelp_farm"
    assert run_records.save(device)["task_source"] == "guessed"
    assert run_records.save(built)["task"] == "live-build:7 blocks"
    assert run_records.save(silent)["task"] is None


def test_an_empty_folder_is_no_run(main):
    (main / "results" / "companion" / A).mkdir(parents=True)
    assert run_records.sync(main)["saved"] == 0


def test_one_unreadable_run_does_not_hide_the_others(main, monkeypatch):
    make_run(main, A)
    make_run(main, B)
    real = run_digest.build

    def build(run, **options):
        if run.name == A:
            raise OSError("bad disk")
        return real(run, **options)

    monkeypatch.setattr(run_digest, "build", build)
    result = run_records.sync(main)
    assert result["saved"] == 1 and result["unreadable"][0].startswith(A)


def test_a_prune_keeps_the_record_of_a_run_first(main):
    run = make_run(main, A, result="crash", checkpoints=0)
    (run / "run_config.json").unlink()  # nothing left that says which build
    verdicts = prune.plan_superseded(main)
    assert verdicts[0].verdict == "unknown"

    prune.apply_superseded(verdicts)

    assert not (run / "events.jsonl").exists()
    assert run_records.load_all(main)[0]["run"] == A


@pytest.fixture
def three(main):
    make_run(main, A, result="fail")
    make_run(main, B, result="pass")
    make_run(main, C, result="pass", start=[0, 64, 0])
    run_records.sync(main)
    run_records.mark(main, A, name="old planner", note="roof")
    return run_records.load_all(main)


@pytest.mark.parametrize(
    ("ref", "run"),
    [
        (A, A),
        ("Old Planner", A),
        ("1120-1336", B),
        ("20261120", B),
        ("last", C),
    ],
)
def test_a_run_is_named_by_id_short_id_name_or_last(three, ref, run):
    assert run_records.resolve(three, ref)["run"] == run


def test_a_run_id_that_fits_several_or_none_says_so(three):
    with pytest.raises(ValueError, match="3 runs"):
        run_records.resolve(three, "1336")
    with pytest.raises(ValueError, match="No run"):
        run_records.resolve(three, "nothing")


def test_two_runs_of_one_second_are_told_apart(main):
    twin = A[:-2] + "9Z"
    make_run(main, A)
    make_run(main, twin)
    run_records.sync(main)
    records = run_records.load_all(main)
    names = run_records.shorts(records)
    assert names[twin] == "1119-133618.892669"
    assert run_records.resolve(records, names[twin])["run"] == twin
    with pytest.raises(ValueError, match="1119-133618.892664"):
        run_records.resolve(records, "1119-133618")


def test_the_run_before_is_the_last_one_of_the_same_task(three):
    assert run_records.before(three, three[1])["run"] == A
    assert run_records.before(three, three[2]) is None


def test_last_is_the_newest_run_that_ended(main):
    make_run(main, A, result="pass")
    make_run(main, B, result="running", age_s=None)
    run_records.sync(main)
    assert run_records.resolve(run_records.load_all(main), "last")["run"] == A


def test_one_run_with_nothing_to_compare_it_with_says_why(three):
    with pytest.raises(ValueError, match="No earlier run"):
        run_records.earlier(three, three[2])
    with pytest.raises(ValueError, match="did not record"):
        run_records.earlier(three, {**three[2], "task": None})


def test_find_wants_every_word_somewhere(three):
    def found(*words):
        return [r["run"] for r in run_records.find(three, words)]

    assert found("roof") == [A]
    assert found("house-large", "pass") == [C, B]  # newest first
    assert found("house-large", "nether") == []


# ---- the command line -------------------------------------------------------


def cli(capsys, main, *args):
    code = run_history.main([*args, "--root", str(main)])
    out = capsys.readouterr()
    return code, out.out + out.err


def test_list_find_name_and_compare_from_the_command_line(main, capsys, three):
    code, text = cli(capsys, main, "list")
    assert code == 0 and "old planner" in text and "1119-1336" in text
    code, text = cli(capsys, main, "find", "roof")
    assert "1119-1336" in text and "1120-1336" not in text
    code, text = cli(capsys, main, "save", "1120-1336", "--name", "new planner")
    assert code == 0 and "new planner" in text
    code, text = cli(capsys, main, "compare", "old planner", "new planner")
    assert code == 0 and "fail" in text and "pass" in text


def test_compare_with_one_run_takes_the_one_before_it(main, capsys, three):
    code, text = cli(capsys, main, "compare", "1120-1336")
    assert code == 0 and "1119-1336" in text


def test_different_tasks_are_compared_only_when_asked(main, capsys, three):
    code, text = cli(capsys, main, "compare", "1119-1336", "1121-1336")
    assert code == 2 and "different tasks" in text and "--anyway" in text
    code, text = cli(capsys, main, "compare", "1119-1336", "1121-1336", "--anyway")
    assert code == 0 and "different tasks" in text


def test_an_unknown_run_is_one_line_and_no_traceback(main, capsys, three):
    code, text = cli(capsys, main, "compare", "nothing")
    assert code == 2 and text.count("\n") == 1


def test_json_for_other_programs(main, capsys, three):
    code, text = cli(capsys, main, "list", "--json")
    assert [r["run"] for r in json.loads(text)] == [C, B, A]
    code, text = cli(capsys, main, "compare", "1119-1336", "1120-1336", "--json")
    assert json.loads(text)["same_task"] is True


def test_the_table_per_key_reads_runs_whose_folder_is_gone(main, capsys, three):
    shutil.rmtree(main / "results" / "companion")
    code, text = cli(capsys, main, "house-large")
    assert f"{KEY}  (2 runs)" in text and str(START[0]) in text


def test_listing_many_runs_is_quick(main):
    make_run(main, A)
    run_records.sync(main)
    (record,) = run_records.load_all(main)
    for n in range(500):
        run = f"20261119T1336188{n:05}Z"
        write_json(run_records.home(main) / f"{run}.json", {**record, "run": run})
    started = time.perf_counter()
    assert len(run_records.load_all(main)) == 501
    assert time.perf_counter() - started < 2
