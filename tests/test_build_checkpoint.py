from pathlib import Path

from test_build_plan import make_build

from mclab import build_checkpoint as ck
from mclab import build_plan as bp

PLANKS = "minecraft:oak_planks"
COBBLE = "minecraft:cobblestone"


def test_stage_names_rank_from_the_site_to_the_structure():
    assert ck.is_stage("site_ready") and ck.is_stage("structure_done")
    assert not ck.is_stage("band_0") and not ck.is_stage("band_")
    assert not ck.is_stage("../evil") and not ck.is_stage("roof")
    ranks = [ck.stage_rank(s) for s in ("site_ready", "structure_done")]
    assert ranks == sorted(ranks) and len(set(ranks)) == 2
    assert ck.until_stage("site") == "site_ready"
    assert ck.until_stage("structure") == "structure_done"
    assert ck.is_until("site") and ck.is_until("structure")
    assert not ck.is_until("band_3") and not ck.is_until("band_x")
    assert not ck.is_until("site_ready")  # until names the milestone, not the stage
    for bad in ("band_3", "site_ready"):
        try:
            ck.until_stage(bad)
        except ValueError:
            pass
        else:
            raise AssertionError("an unknown milestone must be refused")
    try:
        ck.stage_rank("band_0")
    except ValueError:
        pass
    else:
        raise AssertionError("an unknown stage must be refused")


def test_restore_sets_inventory_then_cells_in_chunks_skipping_the_body(tmp_path):
    cells = [[x, 0, 0, PLANKS] for x in range(-70, 0)]  # 70 cells
    cells += [[0, 0, 0, PLANKS], [0, 1, 0, PLANKS]]  # the body's own cells
    calls = []

    n = ck.restore(
        {"cells": cells, "inventory": {PLANKS: 5}},
        (0, 0, 0),
        lambda **f: calls.append(f) or {},
    )

    assert n == 70
    assert calls[0] == {"inventory": [{"item": PLANKS, "count": 5}]}
    sizes = [len(c["place"]) for c in calls[1:]]
    assert sizes == [64, 6]
    assert calls[1]["place"][0] == {"state": PLANKS, "offset": [-70, 0, 0]}


def test_site_box_spans_the_site_area_below_and_above_the_template():
    template = bp.Template.from_build(
        make_build({(0, 0, 0): PLANKS}, (1, 1, 1)), (0, 0, 0), 0
    )
    site = bp.site_area(template, 2)

    low, high = ck.site_box(template, margin=2, depth=4, above=1)

    assert low == (site.x0, site.ground_y - 4, site.z0)
    assert high == (site.x1, site.top_y + 1, site.z1)


def test_restore_refills_the_chests_in_stacks():
    calls = []
    data = {
        "cells": [[3, 0, 0, "minecraft:chest[facing=east]"], [4, 0, 0, PLANKS]],
        "inventory": {},
        "containers": [{"pos": [3, 0, 0], "contents": {COBBLE: 70}}],
    }

    ck.restore(data, (0, 0, 0), lambda **f: calls.append(f) or {}, stack=lambda i: 64)

    placed = {tuple(p["offset"]): p for c in calls[1:] for p in c["place"]}
    assert placed[(3, 0, 0)]["contents"] == [
        {"item": COBBLE, "count": 64},
        {"item": COBBLE, "count": 6},
    ]
    assert "contents" not in placed[(4, 0, 0)]


def test_scaffolds_of_reads_the_saved_list_or_falls_back_to_the_cells():
    saved = {"scaffolds": [[1, 1, 0], [2, 1, 0]]}
    assert ck.scaffolds_of(saved) == {(1, 1, 0), (2, 1, 0)}
    assert ck.scaffolds_of({"version": 1}) == set()
    # a stage saved before the list: the scaffolding in its site box is the build's
    older = {
        "cells": [
            [0, 1, 0, "minecraft:scaffolding[bottom=false,distance=0]"],
            [1, 1, 1, PLANKS],
        ]
    }
    assert ck.scaffolds_of(older) == {(0, 1, 0)}


def test_chests_of_lists_the_container_positions():
    data = {"containers": [{"pos": [-9, 0, 0], "contents": {COBBLE: 3}}]}
    assert ck.chests_of(data) == [[-9, 0, 0]]
    assert ck.chests_of({}) == []


def test_furnaces_of_lists_the_crews_furnaces_and_none_for_an_older_stage():
    assert ck.furnaces_of({"furnaces": [[-10, 65, 0], [-12, 65, 0]]}) == [
        [-10, 65, 0],
        [-12, 65, 0],
    ]
    assert ck.furnaces_of({"furnaces": None}) == []
    assert ck.furnaces_of({"version": 1}) == []


def test_the_stage_library_path_is_a_safe_folder_per_build_key(tmp_path):
    path = ck.stage_path("build:house-large@-24,64,56#31415926", "site_ready", tmp_path)
    assert path == tmp_path / "build_house-large@-24,64,56#31415926/site_ready.json"
    try:
        ck.stage_path("build:x@0,0,0", "../evil", tmp_path)
    except ValueError:
        pass
    else:
        raise AssertionError("a stage name must be one of the known stages")


def test_find_stage_names_what_the_library_holds_when_the_stage_is_missing(
    tmp_path,
):
    key = "build:house@0,0,0#1"
    ck.save(ck.stage_path(key, "site_ready", tmp_path), {"version": 2})

    assert ck.find_stage(key, "site_ready", tmp_path).name == "site_ready.json"
    try:
        ck.find_stage(key, "structure_done", tmp_path)
    except FileNotFoundError as error:
        assert "site_ready" in str(error)
        assert "a run with --until structure" in str(error)
    else:
        raise AssertionError("a missing stage must say how to make it")
    try:
        ck.find_stage("build:other@0,0,0#1", "site_ready", tmp_path)
    except FileNotFoundError as error:
        assert "nothing" in str(error) and "a run with --until site" in str(error)
    else:
        raise AssertionError("a missing stage must say how to make it")


def test_a_stage_of_another_version_of_the_build_file_is_refused():
    data = {"build_sha256": "a" * 64, "stage": "site_ready"}
    ck.check_build(data, "a" * 64)
    ck.check_build({"stage": "site_ready"}, "b" * 64)  # older snapshots: no hash
    try:
        ck.check_build(data, "b" * 64)
    except ValueError as error:
        assert "site_ready" in str(error)
    else:
        raise AssertionError("a changed build file must not reuse a stage")


def test_version_one_checkpoints_still_load(tmp_path: Path):
    old = tmp_path / "old.json"
    old.write_text('{"version": 1, "cells": [], "inventory": {}}', encoding="utf-8")
    assert ck.load(old)["cells"] == []


def test_unknown_checkpoint_versions_are_refused(tmp_path: Path):
    bad = tmp_path / "bad.json"
    bad.write_text('{"version": 99}', encoding="utf-8")
    try:
        ck.load(bad)
    except ValueError as error:
        assert "99" in str(error)
    else:
        raise AssertionError("expected ValueError")
