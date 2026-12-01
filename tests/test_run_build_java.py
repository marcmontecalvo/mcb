"""scripts/run-build-java.py: stage labs, its supply fixture and the pass rule."""

import hashlib
import runpy
from pathlib import Path

import pytest

from mclab import build_checkpoint as ck
from mclab.build_lab import passed

ROOT = Path(__file__).parents[1]
HOUSE = ROOT / "tests/fixtures/schematics/house-large.build.json"
START, SEED = [-24, 64, 56], 31415926
KEY = "build:house-large@-24,64,56#31415926"


@pytest.fixture(scope="module")
def program():
    import sys

    sys.path.insert(0, str(ROOT / "scripts"))
    try:
        return runpy.run_path(str(ROOT / "scripts/run-build-java.py"))
    finally:
        sys.path.remove(str(ROOT / "scripts"))


def _sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def test_a_run_from_a_stage_finds_it_by_the_whole_builds_key(program, tmp_path):
    saved = {"version": 2, "stage": "site_ready", "build_sha256": _sha(HOUSE)}
    ck.save(ck.stage_path(KEY, "site_ready", tmp_path), saved)

    path, data = program["stage_start"](HOUSE, START, SEED, "site_ready", tmp_path)

    assert path == ck.stage_path(KEY, "site_ready", tmp_path)
    assert data["stage"] == "site_ready"


def test_a_stage_of_an_edited_build_file_is_refused(program, tmp_path):
    saved = {"version": 2, "stage": "site_ready", "build_sha256": "0" * 64}
    ck.save(ck.stage_path(KEY, "site_ready", tmp_path), saved)

    with pytest.raises(ValueError, match="another version"):
        program["stage_start"](HOUSE, START, SEED, "site_ready", tmp_path)


def test_whole_build_needs_a_terminal_empty_live_diff():
    state = {"stop": "done", "counts": dict(wrong=0, missing=0, unknown=0)}
    assert passed("details", {"status": "DONE", "state": state})
    assert not passed("details", {"status": "RUNNING", "state": state})
    state["counts"]["missing"] = 1
    assert not passed("details", {"status": "DONE", "state": state})


def test_a_stage_lab_passes_at_its_own_milestone():
    state = {
        "milestones": {"site_ready": 9},
        "counts": dict(wrong=0, missing=40, unknown=0),
    }
    assert passed("site", {"status": "DONE", "state": state})
    assert not passed("structure", {"status": "DONE", "state": state})
    assert not passed("site", {"status": "FAILED", "state": state})


def test_legacy_band_stages_can_be_restored_but_new_runs_stop_at_native_milestones(
    program,
):
    import argparse

    assert program["stage_arg"]("band_2") == "band_2"
    assert program["stage_arg"]("site_ready") == "site_ready"
    assert program["until_arg"]("structure") == "structure"
    for bad, parse in (
        ("roof", "stage_arg"),
        ("site_ready", "until_arg"),
        ("band_0", "until_arg"),
    ):
        with pytest.raises(argparse.ArgumentTypeError):
            program[parse](bad)


def test_a_legacy_option_the_java_job_lacks_is_refused_before_the_arena(
    program, capsys
):
    import argparse

    run = {"start": START, "seed": SEED, "rotation": 0, "origin": [-21, 64, 58]}
    run["build"] = "tests/fixtures/schematics/house-large.build.json"
    args = argparse.Namespace(empty=True, order="zones", coal="item", until=None)
    with pytest.raises(SystemExit):
        program["read_resume"](args, {"run": run}, argparse.ArgumentParser())
    assert "stocked builds" in capsys.readouterr().err


def test_the_supply_fixture_holds_the_bill_but_the_raw_inputs_of_lanterns(program):
    import json

    from mclab.companion_jobs import load_vanilla_pack, materials_of

    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    knowledge = load_vanilla_pack()
    bill = materials_of(build, knowledge)
    stock = program["supply_contents"](build, knowledge, "block")
    assert "minecraft:lantern" not in stock and "minecraft:coal_block" in stock
    for item, n in bill.items():
        if item not in ("minecraft:lantern", "minecraft:campfire"):
            assert stock[item] >= n, item
    bins = program["supply_bins"](stock, knowledge, reserved=4)
    assert len(bins[0]) <= 23 and all(len(b) <= 27 for b in bins)
    total: dict = {}
    for row in (row for b in bins for row in b):
        total[row["item"]] = total.get(row["item"], 0) + row["count"]
    assert total == stock
    with pytest.raises(ValueError, match="more than"):
        program["supply_bins"]({"minecraft:stone": 64 * 27 * 20}, knowledge)
