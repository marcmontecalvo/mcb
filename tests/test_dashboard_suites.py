import json

import pytest

from mclab import dashboard_runs as runs
from mclab import dashboard_suites as suites
from mclab import natural_world
from mclab.run_config import resolve_config


@pytest.fixture
def workspace(tmp_path, monkeypatch):
    monkeypatch.setattr(suites, "ROOT", tmp_path)
    monkeypatch.setattr(runs, "ROOT", tmp_path)
    (tmp_path / "scripts").mkdir()
    (tmp_path / "scripts/run-gather.py").touch()
    monkeypatch.setattr(natural_world, "SNAPSHOTS", tmp_path / "runtime/natural")
    for seed in range(20):
        saved = natural_world.SNAPSHOTS / natural_world.level(seed)
        saved.mkdir(parents=True)
        (saved / "level.dat").touch()
    presets = tmp_path / "config/presets"
    presets.mkdir(parents=True)
    (presets / "careful.json").write_text(
        json.dumps({"body": {"awareness": {"horizontal_radius_blocks": 64}}})
    )
    rows = [
        {
            "id": "crafting",
            "label": "Crafting",
            "family": "companion",
            "default_config": resolve_config(
                "companion", overrides={"run": {"check": "crafting"}}
            ),
            "locked_fields": ["run.test", "run.check"],
        },
        {
            "id": "gather",
            "label": "Gather",
            "family": "gather",
            "default_config": resolve_config(
                "gather", overrides={"run": {"start": [0, 70, 0]}}
            ),
        },
        {
            "id": "animals",
            "label": "Animals",
            "family": "companion",
            "default_config": resolve_config(
                "companion", overrides={"run": {"check": "animals"}}
            ),
            "locked_fields": ["run.test", "run.check"],
        },
    ]
    monkeypatch.setattr(suites, "test_catalog", lambda: rows)
    return tmp_path, rows


def test_mixed_queue_uses_canonical_jobs_and_expands_in_order(workspace):
    jobs = suites.resolve_entries(
        [
            {"test_id": "crafting"},
            {"test_id": "gather", "seeds": [1, 2], "repetitions": 2},
            {"test_id": "animals"},
        ]
    )
    assert [job["id"] for job in jobs] == [f"job-{i}" for i in range(1, 7)]
    assert jobs[0]["run_config"]["run"]["check"] == "crafting"
    assert [job["run_config"]["run"]["seed"] for job in jobs[1:5]] == [1, 1, 2, 2]
    assert jobs[5]["run_config"]["run"]["check"] == "animals"
    # gather and build jobs start their own script; the rest go through run_launch
    assert [job.get("shared_launch", False) for job in jobs] == [
        True,
        *[False] * 4,
        True,
    ]


def test_preset_beats_defaults_but_explicit_override_beats_preset(workspace):
    job = suites.resolve_entries([{"test_id": "gather", "preset": "careful"}])[0]
    assert job["run_config"]["body"]["awareness"]["horizontal_radius_blocks"] == 64
    job = suites.resolve_entries(
        [
            {
                "test_id": "gather",
                "preset": "careful",
                "overrides": {"body": {"awareness": {"horizontal_radius_blocks": 32}}},
            }
        ]
    )[0]
    assert job["run_config"]["body"]["awareness"]["horizontal_radius_blocks"] == 32
    assert job["input_files"]["preset"] == "config/presets/careful.json"


def test_saved_suite_keeps_references_and_changes_resolve_next_time(workspace):
    root, rows = workspace
    value = suites.save_suite(
        {"name": "My routine", "entries": [{"test_id": "gather"}]}
    )
    assert value["id"] == "my-routine"
    assert value["entries"][0]["overrides"] == {}
    rows[1]["default_config"]["body"]["awareness"]["horizontal_radius_blocks"] = 64
    loaded = suites.list_suites()[0]
    job = suites.resolve_entries(loaded["entries"])[0]
    assert job["run_config"]["body"]["awareness"]["horizontal_radius_blocks"] == 64
    assert "run_config" not in (root / "config/suites/my-routine.json").read_text()
    assert not list((root / "config/suites").glob("*.tmp"))


@pytest.mark.parametrize(
    "entry",
    [
        {"test_id": "missing"},
        {"test_id": "crafting", "seeds": [1]},
        {"test_id": "animals", "seeds": [1]},
        {"test_id": "crafting", "preset": "../private"},
        {"test_id": "crafting", "overrides": {"run": {"check": "animals"}}},
        {"test_id": "gather", "seeds": [True]},
        {"test_id": "gather", "seeds": [1, 1]},
        {"test_id": "gather", "repetitions": 0},
        {"test_id": "gather", "repetitions": True},
        {"test_id": "gather", "unknown": True},
    ],
)
def test_invalid_selection_is_rejected_before_worker_or_world(workspace, entry):
    with pytest.raises(ValueError):
        suites.resolve_entries([entry])
    assert not (workspace[0] / "results").exists()


def test_expansion_cap_rejects_whole_queue(workspace):
    with pytest.raises(ValueError, match="Expanded queue"):
        suites.resolve_entries(
            [
                {"test_id": "gather", "seeds": list(range(20)), "repetitions": 3},
                {"test_id": "crafting"},
            ]
        )


def test_cap_counts_all_jobs_returned_by_planner(workspace, monkeypatch):
    monkeypatch.setattr(
        runs,
        "plan",
        lambda request: [
            {"kind": "companion", "run_config": request["run_config"]},
            {"kind": "companion", "run_config": request["run_config"]},
        ],
    )
    with pytest.raises(ValueError, match="Expanded queue"):
        suites.resolve_entries([{"test_id": "crafting"}] * 31)


def test_requested_preset_must_pass_safe_catalog_lookup(workspace, monkeypatch):
    monkeypatch.setattr(suites, "presets", lambda: [])
    with pytest.raises(ValueError, match="unsafe preset"):
        suites.resolve_entries([{"test_id": "gather", "preset": "careful"}])
    with pytest.raises(ValueError, match="unsafe preset"):
        suites.save_suite(
            {"name": "Outside", "entries": [{"test_id": "gather", "preset": "careful"}]}
        )


def test_preset_catalog_reports_consuming_families(workspace):
    [preset] = suites.presets()
    assert set(preset["supported_tests"]) == {"gather", "build"}


def test_symlinked_preset_is_not_resolved(workspace, tmp_path):
    root, _ = workspace
    outside = root.parent / (root.name + "-outside.json")
    outside.write_text('{"body":{"awareness":{"horizontal_radius_blocks":64}}}')
    link = root / "config/presets/outside.json"
    try:
        link.symlink_to(outside)
    except OSError:
        pytest.skip("Symlinks unavailable for this Windows account")
    with pytest.raises(ValueError, match="unsafe preset"):
        suites.resolve_entries([{"test_id": "gather", "preset": "outside"}])


@pytest.mark.parametrize("suite_id", ["../other", "", "a/b", "A", "x" * 65])
def test_suite_ids_cannot_escape_storage(workspace, suite_id):
    with pytest.raises(ValueError):
        suites.save_suite(
            {"id": suite_id, "name": "Routine", "entries": [{"test_id": "crafting"}]}
        )


def test_unknown_override_is_not_saved(workspace):
    with pytest.raises(ValueError):
        suites.save_suite(
            {
                "name": "Invalid",
                "entries": [
                    {
                        "test_id": "crafting",
                        "overrides": {"model": {"api_key": "never-write-this"}},
                    }
                ],
            }
        )
    assert not (workspace[0] / "config/suites").exists()


def test_preset_listing_rejects_unrecognized_content(workspace):
    root, _ = workspace
    (root / "config/presets/private.json").write_text(
        '{"password":"never-return-this"}'
    )
    with pytest.raises(ValueError, match="no supported run family"):
        suites.presets()


def test_catalog_rows_have_plain_sections_and_cover_every_plain_entry():
    rows = suites.test_catalog()
    ids = {row["id"] for row in rows}
    assert set(suites.PLAIN) <= ids
    assert all(row["section"] in suites.SECTIONS for row in rows)
    assert all(row["description"] for row in rows)
    order = [list(suites.SECTIONS).index(row["section"]) for row in rows]
    assert order == sorted(order)
    assert not any(row["advanced"] for row in rows if row["id"] == "gather")


def test_catalog_declares_basic_fields_and_large_house_validates():
    from mclab.run_launch import prepare_config, validate_launch

    rows = {row["id"]: row for row in suites.test_catalog()}
    assert all(row["basic_fields"] for row in rows.values())
    assert rows["build"]["basic_fields"][:2] == ["run.build", "run.start"]
    assert rows["battery:small-house"]["basic_fields"] == ["repetitions"]
    large = rows["build:large-house"]
    assert large["section"] == "Big jobs" and not large["advanced"]
    config = prepare_config(large["default_config"])
    validate_launch(config)
    run = config["run"]
    assert run["build"].endswith("house-large.build.json")
    assert (run["start"], run["seed"], run["supply"]) == (
        [-158, 76, 172],
        31415926,
        True,
    )
    assert rows["build"]["default_config"]["run"]["start"] == [-158, 76, 172]


def test_houses_list_small_and_large_with_friendly_names():
    labels = {h["path"]: h["label"] for h in runs.houses()}
    assert labels["tests/fixtures/schematics/small-house.build.json"] == "Small house"
    assert labels["tests/fixtures/schematics/house-large.build.json"] == "Large house"


def test_every_section_says_in_a_line_what_it_tests():
    sections = suites.sections()
    assert [s["name"] for s in sections] == list(suites.SECTIONS)
    for section in sections:
        assert section["description"]
        assert section["advanced"] is suites.SECTIONS[section["name"]]
    used = {row["section"] for row in suites.test_catalog()}
    assert used <= set(suites.SECTIONS)
