"""What the live checks call the block that was drawn."""

import importlib.util
import json
import os
from pathlib import Path

import pytest

from mclab import run_records

SPEC = importlib.util.spec_from_file_location(
    "live_common", Path(__file__).resolve().parents[1] / "scripts/live_common.py"
)
live = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(live)


def test_a_rail_that_lies_another_way_does_not_match():
    drawn = "minecraft:powered_rail[powered=true,shape=ascending_east]"
    assert live.state_matches(drawn, drawn.replace("true", "false"))
    assert not live.state_matches(drawn, drawn.replace("ascending_east", "east_west"))


def test_the_shape_of_stairs_comes_by_itself():
    stairs = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight]"
    assert live.state_matches(stairs, stairs.replace("straight", "inner_left"))
    assert not live.state_matches(stairs, stairs.replace("east", "west"))


@pytest.fixture
def checkout(tmp_path, monkeypatch):
    monkeypatch.setattr(live, "ROOT", tmp_path)
    monkeypatch.setattr(live, "_FOLDERS", [])
    argv = ["scripts/check-redstone.py", "kelp_farm"]
    monkeypatch.setattr(live.sys, "argv", argv)
    return tmp_path


def test_a_run_folder_says_from_the_start_what_it_was_started_with(checkout):
    folder = live.results_folder()

    origin = json.loads((folder / "origin.json").read_text("utf-8"))
    assert origin["script"] == "check-redstone" and origin["argv"] == ["kelp_farm"]
    assert origin["pid"] == os.getpid() and origin["instance"]
    assert run_records.build(folder)["digest"]["outcome"] == "running"


def test_a_finished_run_is_kept_at_once(checkout):
    folder = live.results_folder()
    live.finish(folder, [{"case": "built", "pass": True, "detail": "ok"}], "x")

    (record,) = run_records.load_all(checkout)
    assert record["task"] == "check-redstone kelp_farm"
    assert record["digest"]["outcome"] == "pass"


def test_a_record_that_cannot_be_kept_does_not_change_the_result(checkout, monkeypatch):
    def full(run):
        raise OSError("disk full")

    monkeypatch.setattr(live.run_records, "save", full)
    folder = live.results_folder()
    assert live.finish(folder, [{"case": "a", "pass": True, "detail": ""}], "x") == 0
