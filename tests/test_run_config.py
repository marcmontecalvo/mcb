import json

import pytest

from mclab.awareness import Awareness
from mclab.run_config import (
    SCHEMA_VERSION,
    TESTS,
    config_schema,
    policies,
    resolve_config,
)


def test_defaults_are_effective_companion_policies_and_json_safe():
    config = resolve_config("gather")
    run = config["run"]
    assert (run["vision_radius"], run["spare_pickaxes"], run["carry_logs"]) == (
        32,
        3,
        16,
    )
    assert "gather" not in resolve_config("build")["run"]
    actual = policies(config)
    assert set(actual) == {"awareness"}  # the world is Java's: no memory policy
    assert actual["awareness"] == Awareness()
    assert "preset" not in config["body"]["awareness"]
    assert json.loads(json.dumps(config)) == config


@pytest.mark.parametrize("test", ["gather", "build"])
def test_no_run_setting_switches_a_movement_ability_or_a_world_memory(test):
    assert "planner" not in resolve_config(test)
    assert "planner" not in config_schema()["properties"]
    for gone in ("movement", "terrain", "memory"):
        with pytest.raises(ValueError, match="Unknown field"):
            resolve_config(test, overrides={"planner": {gone: {}}})


@pytest.mark.parametrize("layer", ["base", "defaults", "overrides"])
def test_a_config_of_the_old_schema_is_refused_by_its_version(layer):
    # It also carries sections this schema no longer has: the version is the reason
    # to show, not whichever field happens to be unknown first.
    for version in (1, 2, 3):
        old = {"schema_version": version, "planner": {"memory": {"memory_mode": "x"}}}
        with pytest.raises(ValueError, match="schema version"):
            resolve_config("gather", **{layer: old})
    # 4 still named an awareness preset, an update interval and a scan budget.
    old = {"schema_version": 4, "body": {"awareness": {"preset": "sections"}}}
    with pytest.raises(ValueError, match="schema version"):
        resolve_config("gather", **{layer: old})
    assert resolve_config("gather")["schema_version"] == SCHEMA_VERSION == 5


@pytest.mark.parametrize(
    "gone", ["preset", "update_interval_ticks", "extra_scan_cells_per_update"]
)
def test_awareness_takes_no_preset_interval_or_scan_budget(gone):
    with pytest.raises(ValueError, match="Unknown field"):
        resolve_config("gather", overrides={"body": {"awareness": {gone: 1}}})


def test_awareness_radii_are_validated_by_the_schema_bounds():
    config = resolve_config(
        "gather", overrides={"body": {"awareness": {"vertical_radius_blocks": -1}}}
    )
    assert policies(config)["awareness"].vertical_radius_blocks == -1
    with pytest.raises(ValueError):
        resolve_config(
            "gather", overrides={"body": {"awareness": {"vertical_radius_blocks": 0}}}
        )


def test_base_preset_overrides_precedence(tmp_path):
    directory = tmp_path / "config" / "presets"
    directory.mkdir(parents=True)
    (directory / "test.json").write_text(json.dumps({"run": {"seed": 2}}))
    config = resolve_config(
        "build",
        root=tmp_path,
        preset="test",
        base={"run": {"seed": 1}},
        overrides={"run": {"seed": 3}},
    )
    assert config["run"]["seed"] == 3
    assert (
        resolve_config(
            "build", root=tmp_path, preset="test", base={"run": {"seed": 1}}
        )["run"]["seed"]
        == 1
    )


@pytest.mark.parametrize(
    "overrides",
    [
        {"run": {"unknown": 1}},
        {"run": {"seed": True}},
        {"run": {"start": [1, 2]}},
        {"planner": {"memory": {"active_map_budget_mb": 0}}},
        {"schema_version": 6},
        {"schema_version": True},
        {"run": {"seed": 2**63}},
        {"run": {"start": [30_000_001, 0, 0]}},
        {"run": {"raw_iron": 0}},
        {"run": {"rotation": 90}},
    ],
)
def test_invalid_settings_are_rejected(overrides):
    with pytest.raises(ValueError):
        resolve_config("gather", overrides=overrides)


def test_caller_defaults_precede_preset_and_explicit_null(tmp_path):
    directory = tmp_path / "config" / "presets"
    directory.mkdir(parents=True)
    (directory / "null-seed.json").write_text(json.dumps({"run": {"seed": None}}))
    defaults = {"run": {"seed": 1337, "start": [1, 2, 3]}}
    assert resolve_config("gather", defaults=defaults)["run"]["seed"] == 1337
    run = resolve_config(
        "gather", defaults=defaults, preset="null-seed", root=tmp_path
    )["run"]
    assert run["seed"] is None
    assert run["start"] == [1, 2, 3]


@pytest.mark.parametrize(
    "settings",
    [
        {"vision_radius": 0},
        {"vision_radius": 65},
        {"spare_pickaxes": -1},
        {"spare_pickaxes": 65},
        {"carry_logs": -1},
        {"carry_logs": 2305},
        {"gather": {"vision_radius": 8}},  # the section is gone
    ],
)
def test_gather_job_settings_outside_what_the_job_takes_are_rejected(settings):
    with pytest.raises(ValueError):
        resolve_config("gather", overrides={"run": settings})


@pytest.mark.parametrize("name", ["vision_radius", "spare_pickaxes", "carry_logs"])
def test_the_gather_job_settings_belong_to_the_gather_runner(name):
    assert config_schema()["properties"]["run"]["properties"][name][
        "supported_tests"
    ] == ["gather"]
    with pytest.raises(ValueError, match="not supported by build"):
        resolve_config("build", overrides={"run": {name: 7}})


def test_schema_exposes_nested_fields():
    schema = config_schema()["properties"]
    assert "gather" not in schema["run"]["properties"]
    assert schema["run"]["properties"]["vision_radius"]["maximum"] == 64
    assert schema["run"]["properties"]["iron"]["supported_tests"] == ["gather"]
    assert schema["run"]["properties"]["seed"]["defaults"]["gather"] is None


@pytest.mark.parametrize(
    "overrides",
    [
        {"run": {"rotation": 45}},
        {"run": {"scaffolding": -1}},
        {"run": {"iron": True}},
    ],
)
def test_invalid_build_settings(overrides):
    with pytest.raises(ValueError):
        resolve_config("build", overrides=overrides)


def test_a_stage_lab_starts_from_a_stage_and_stops_at_another():
    run = resolve_config(
        "build", overrides={"run": {"start_from": "site_ready", "until": "structure"}}
    )["run"]
    assert run["start_from"] == "site_ready" and run["until"] == "structure"
    shown = resolve_config(
        "build", overrides={"run": {"start_from": "structure_done", "stage": True}}
    )["run"]
    assert shown["stage"] is True  # show a saved stage without building
    props = config_schema()["properties"]["run"]["properties"]
    import re

    for good in ("site_ready", "structure_done"):
        assert re.fullmatch(props["start_from"]["pattern"], good)
    for good in ("site", "structure"):
        assert re.fullmatch(props["until"]["pattern"], good)
    assert not re.fullmatch(props["until"]["pattern"], "site_ready")
    assert not re.fullmatch(props["start_from"]["pattern"], "band_0")
    assert props["until"]["supported_tests"] == ["build"]


@pytest.mark.parametrize(
    "run",
    [
        {"start_from": "halfway"},
        {"until": "roof"},
        {"start_from": "site_ready", "resume": "x.json"},
        {"start_from": "site_ready", "supply": True},
        {"start_from": "site_ready", "empty": True},
        {"start_from": "site_ready", "until": "site"},  # already there
        {"start_from": "structure_done", "until": "structure"},
        {"until": "site", "stage": True, "resume": "x.json"},  # staging builds nothing
        {"until": "band_1"},  # band stages are gone
        {"start_from": "band_0", "until": "site"},
    ],
)
def test_impossible_stage_labs_are_refused(run):
    with pytest.raises(ValueError):
        resolve_config("build", overrides={"run": run})


def test_show_markers_is_a_build_run_option_that_defaults_on():
    # The markers are drawn by the Java lab from what each body publishes; the run
    # option only starts them (a MARKERS file in the run folder flips them later).
    assert resolve_config("build")["run"]["show_markers"] is True
    assert (
        resolve_config("build", overrides={"run": {"show_markers": False}})["run"][
            "show_markers"
        ]
        is False
    )
    assert config_schema()["properties"]["run"]["properties"]["show_markers"]
    for other in ("gather", "battery"):
        assert resolve_config(other)["run"]["show_markers"] is False
        with pytest.raises(ValueError):
            resolve_config(other, overrides={"run": {"show_markers": True}})


@pytest.mark.parametrize("family", ["battery", "companion"])
def test_non_policy_families_do_not_claim_effective_policies(family):
    config = resolve_config(family)
    assert config["body"]["awareness"] is None
    with pytest.raises(ValueError):
        resolve_config(family, overrides={"run": {"iron": True}})


@pytest.mark.parametrize("family", ["natural", "models"])
def test_deleted_run_families_are_refused(family):
    with pytest.raises(ValueError, match="Unsupported test"):
        resolve_config(family)


@pytest.mark.parametrize(
    "overrides",
    [
        {"model": {"backend": "local"}},
        {"run": {"entrant": "mcb"}},
        {"run": {"seeds": [0]}},
        {"run": {"scored": True}},
        {"body": {"control_profile": "lockstep-three-tick-v1"}},
        {"body": {"view_distance": 8}},
    ],
)
def test_deleted_settings_are_unknown_fields(overrides):
    with pytest.raises(ValueError, match="Unknown field"):
        resolve_config("companion", overrides=overrides)
    assert "model" not in config_schema()["properties"]


def test_a_config_asking_for_the_removed_course_harness_is_refused_with_the_reason():
    reason = "the October obstacle-course harness was removed"
    with pytest.raises(ValueError, match=reason):
        resolve_config("courses")
    with pytest.raises(ValueError, match=reason):
        resolve_config("courses", base={"run": {"test": "courses"}})
    assert "courses" not in TESTS
    assert (
        "courses"
        not in config_schema()["properties"]["run"]["properties"]["test"][
            "supported_tests"
        ]
    )


@pytest.mark.parametrize("name", ["course", "operation", "development"])
def test_the_course_only_settings_are_gone(name):
    with pytest.raises(ValueError, match="Unknown field"):
        resolve_config("gather", overrides={"run": {name: 1}})
    assert name not in config_schema()["properties"]["run"]["properties"]


def test_a_build_runs_one_bot_unless_told_otherwise():
    run = resolve_config("build")["run"]
    assert run["bots"] == 1 and run["max_minutes"] is None
    fleet = resolve_config("build", overrides={"run": {"bots": 3, "max_minutes": 12}})[
        "run"
    ]
    assert fleet["bots"] == 3 and fleet["max_minutes"] == 12
    props = config_schema()["properties"]["run"]["properties"]
    assert props["bots"]["supported_tests"] == ["build"]
    assert props["max_minutes"]["supported_tests"] == ["build"]


@pytest.mark.parametrize(
    "run",
    [
        {"bots": 0},
        {"bots": 17},
        {"bots": 3, "max_minutes": 0},
        {"max_minutes": 5},  # a single bot has no time limit
        {"bots": 2, "stage": True, "start_from": "site_ready"},
        {"bots": 2, "preview": True},
        {"bots": 2, "inspect": True},
    ],
)
def test_impossible_fleets_are_refused(run):
    with pytest.raises(ValueError):
        resolve_config("build", overrides={"run": run})


def test_only_a_build_takes_a_fleet():
    with pytest.raises(ValueError):
        resolve_config("gather", overrides={"run": {"bots": 2}})
