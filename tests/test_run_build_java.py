"""scripts/run-build-java.py: stage labs, its supply fixture and the pass rule."""

import hashlib
import runpy
from collections import Counter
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


def _resume_args(**fields):
    import argparse

    run = {"start": START, "seed": SEED, "rotation": 0, "origin": [-21, 64, 58]}
    run["build"] = "tests/fixtures/schematics/house-large.build.json"
    base = dict(
        empty=False,
        order="zones",
        coal="item",
        until=None,
        resume=None,
        start_from=None,
        stage=False,
        bots=1,
    )
    return argparse.Namespace(**(base | fields)), {"run": run}


@pytest.mark.parametrize(
    "fields",
    [{"order": "storeys"}, {"until": "band_2"}],
    ids=["storeys", "band_until"],
)
def test_the_storey_order_is_refused_before_the_arena(program, capsys, fields):
    """Storeys tied zones in the Nov 22 A/B and was never ported (DECISIONS.md)."""
    import argparse

    args, config = _resume_args(**fields)
    with pytest.raises(SystemExit):
        program["read_resume"](args, config, argparse.ArgumentParser())
    assert "storey" in capsys.readouterr().err


@pytest.mark.parametrize(
    "fields", [{"empty": True}, {"coal": "ore"}, {"until": "structure"}]
)
def test_empty_and_coal_ore_runs_are_accepted(program, fields):
    import argparse

    args, config = _resume_args(**fields)
    origin, data = program["read_resume"](args, config, argparse.ArgumentParser())
    assert origin == (-21, 64, 58) and data is None


class FakeBridge:
    def __init__(self):
        self.kits: list[dict] = []


def _kit_program(program, monkeypatch, planner=None):
    bridge = FakeBridge()
    monkeypatch.setitem(
        program["kit_stock"].__globals__,
        "kit",
        lambda b, **fields: b.kits.append(fields),
    )
    if planner is not None:
        monkeypatch.setitem(
            program["kit_stock"].__globals__,
            "jobs_client",
            type("J", (), {"gather_plan": staticmethod(planner)}),
        )
    return bridge


def test_an_empty_run_starts_with_nothing_but_the_builders_kit_chest(
    program, monkeypatch
):
    """--empty (M5): empty hands, the job gathers every material; one chest beside
    the start holds the scaffolding and the shulker boxes."""
    import argparse
    import json

    from mclab.companion_jobs import load_vanilla_pack

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(
        empty=True, supply=False, coal="item", scaffolding=None, start=START
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    chests, tools = program["kit_stock"](bridge, args, build, load_vanilla_pack())

    (fields,) = bridge.kits
    assert fields["inventory"] == [] and tools == []
    assert "clear" not in fields  # a natural world comes fresh from its snapshot
    (chest,) = fields["place"]
    assert chest["contents"] == program["BIN_TOOLS"]
    assert chests == [[START[0] - 2, START[1], START[2]]]


SHUT_IN = ROOT / "tests/fixtures/schematics/shut-in.build.json"
FLAT_START = [0, -60, 0]


def _shut_in_template():
    import json

    from mclab import build_plan

    schematic = json.loads(SHUT_IN.read_text(encoding="utf-8"))
    return schematic, build_plan.Template.from_build(schematic, (-1, -60, -1), 0)


def test_the_flat_world_clear_covers_the_site_and_the_chests(program):
    """Nothing restores the flat lab world between runs (run 20261206T232908463432Z
    started inside the last run's room, over its dug-out site), so a run there
    clears a box round the start that holds the site and every chest cell."""
    from mclab import site_prep

    _, template = _shut_in_template()
    dx, dy, dz = program["arena_clear"](template, 0, FLAT_START)

    site = site_prep.site_area(template, 0)
    for x in (site.x0, site.x1):
        assert abs(x - FLAT_START[0]) <= dx
    for z in (site.z0, site.z1):
        assert abs(z - FLAT_START[2]) <= dz
    for ox, _, oz in program["OFFSETS"]:
        assert abs(ox) <= dx and abs(oz) <= dz
    assert FLAT_START[1] + dy > site.top_y  # a body on the roof is cleared too
    assert (dx, dz) == (9, 3)


def test_a_site_past_the_lab_kits_reach_is_refused(program):
    """The lab kit clears at most 24 out and 16 up: a bigger site belongs on a
    natural seed, whose snapshot is fresh, and the run says so."""
    _, template = _shut_in_template()
    with pytest.raises(ValueError, match="--seed"):
        program["arena_clear"](template, 0, [-30, -60, 0])


@pytest.mark.parametrize("mode", ["empty", "supply", "bill"])
def test_a_flat_world_run_clears_before_it_lays_the_chests(program, monkeypatch, mode):
    import argparse

    from mclab.companion_jobs import load_vanilla_pack

    def planner(bridge, want, inventory):
        return {"tasks": [], "missing": []}

    bridge = _kit_program(program, monkeypatch, planner)
    args = argparse.Namespace(
        empty=mode == "empty",
        supply=mode == "supply",
        coal="item",
        scaffolding=None,
        start=FLAT_START,
    )
    schematic, _ = _shut_in_template()
    kit_stock = program["kit_stock"]
    kit_stock(bridge, args, schematic, load_vanilla_pack(), clear=[9, 4, 3])

    (fields,) = bridge.kits
    assert fields["clear"] == [9, 4, 3]  # the lab kit clears, then places
    assert fields["place"]
    # round the start, not the body: run 20261206T233445307787Z spawned over the
    # last run's dug-out column, fell to bedrock and cleared from there
    assert fields["at"] == FLAT_START and fields["home"] is True


def test_a_natural_world_run_with_the_bill_is_not_flattened(program, monkeypatch):
    import argparse
    import json

    from mclab.companion_jobs import load_vanilla_pack

    bridge = _kit_program(program, monkeypatch)
    args = argparse.Namespace(
        empty=False, supply=False, coal="item", scaffolding=None, start=START
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    program["kit_stock"](bridge, args, build, load_vanilla_pack())

    (fields,) = bridge.kits
    assert "clear" not in fields


def test_a_supply_run_stocks_what_the_mods_planner_still_wants(program, monkeypatch):
    """--supply sizes the chests with the mod's gather planner, so every coal form
    (ore included) is stocked with what crafting the lanterns takes."""
    import argparse
    import json

    from mclab.companion_jobs import load_vanilla_pack

    asked = []

    def planner(bridge, want, inventory):
        asked.append(dict(inventory))
        short = inventory.get("minecraft:iron_ingot", 0) < 3
        task = {"type": "Gather", "item": "minecraft:iron_ingot", "item_count": 3}
        return {"tasks": [task] if short else [], "missing": []}

    bridge = _kit_program(program, monkeypatch, planner)
    args = argparse.Namespace(
        empty=False, supply=True, coal="ore", scaffolding=None, start=START
    )
    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    chests, tools = program["kit_stock"](bridge, args, build, load_vanilla_pack())

    assert asked[0]["minecraft:coal_ore"] == 32
    (fields,) = bridge.kits
    stocked = Counter()
    for chest in fields["place"]:
        for row in chest["contents"]:
            stocked[row["item"]] += row["count"]
    assert stocked["minecraft:coal_ore"] == 32
    assert stocked["minecraft:iron_ingot"] >= 3
    assert "minecraft:lantern" not in stocked
    assert len(chests) == len(fields["place"])
    assert any(t["item"] == "minecraft:iron_pickaxe" for t in tools)


def test_the_supply_bins_hold_the_stock_in_stack_chunks(program):
    import json

    from mclab.companion_jobs import load_vanilla_pack, materials_of

    build = json.loads(HOUSE.read_text(encoding="utf-8"))
    knowledge = load_vanilla_pack()
    stock = materials_of(build, knowledge)
    bins = program["supply_bins"](stock, knowledge, reserved=4)
    assert len(bins[0]) <= 23 and all(len(b) <= 27 for b in bins)
    total: dict = {}
    for row in (row for b in bins for row in b):
        total[row["item"]] = total.get(row["item"], 0) + row["count"]
    assert total == stock
    with pytest.raises(ValueError, match="more than"):
        program["supply_bins"]({"minecraft:stone": 64 * 27 * 20}, knowledge)
