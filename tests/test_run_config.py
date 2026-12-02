import json
from dataclasses import asdict

import pytest

from mclab.gather_options import GatherOptions
from mclab.memory_policy import MemoryPolicy
from mclab.run_config import config_schema, policies, resolve_config


def test_defaults_are_effective_companion_policies_and_json_safe():
    config = resolve_config("gather")
    run = config["run"]
    assert (run["vision_radius"], run["spare_pickaxes"], run["carry_logs"]) == (
        32,
        3,
        16,
    )
    # the build's gathering still runs the Python options, until the build unit
    assert resolve_config("build")["run"]["gather"] == asdict(GatherOptions())
    actual = policies(config)
    assert set(actual) == {"awareness", "memory_policy"}
    assert actual["memory_policy"] == MemoryPolicy()
    assert actual["awareness"].preset == "sections"
    assert json.loads(json.dumps(config)) == config


@pytest.mark.parametrize("test", ["gather", "build"])
def test_no_run_setting_switches_a_movement_ability(test):
    assert set(resolve_config(test)["planner"]) == {"memory"}
    planner = config_schema()["properties"]["planner"]["properties"]
    assert set(planner) == {"memory"}
    for gone in ("movement", "terrain"):
        with pytest.raises(ValueError, match="Unknown field"):
            resolve_config(test, overrides={"planner": {gone: {}}})


@pytest.mark.parametrize("layer", ["base", "defaults", "overrides"])
def test_a_config_of_the_old_schema_is_refused_by_its_version(layer):
    # It also carries sections this schema no longer has: the version is the reason
    # to show, not whichever field happens to be unknown first.
    old = {"schema_version": 1, "planner": {"movement": {"max_gap": 1}}}
    with pytest.raises(ValueError, match="schema version"):
        resolve_config("gather", **{layer: old})
    assert resolve_config("gather")["schema_version"] == 2


def test_base_preset_overrides_precedence(tmp_path):
    directory = tmp_path / "config" / "presets"
    directory.mkdir(parents=True)
    (directory / "test.json").write_text(
        json.dumps(
            {"run": {"seed": 2}, "planner": {"memory": {"active_map_budget_mb": 64}}}
        )
    )
    config = resolve_config(
        "build",
        root=tmp_path,
        preset="test",
        base={"run": {"seed": 1}},
        overrides={
            "run": {"seed": 3},
            "planner": {"memory": {"active_map_budget_mb": 32}},
        },
    )
    assert config["run"]["seed"] == 3
    assert policies(config)["memory_policy"].active_map_budget_mb == 32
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
        {"run": {"gather": {"tool_choice": "invalid"}}},
        {"planner": {"memory": {"active_map_budget_mb": 0}}},
        {"planner": {"memory": {"memory_mode": "forever"}}},
        {"schema_version": 3},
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
        {"gather": {"vision_radius": 8}},  # the build's, not the gather job's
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


def test_schema_exposes_nested_fields_and_unsupported_memory():
    schema = config_schema()["properties"]
    assert "tool_choice" in schema["run"]["properties"]["gather"]["properties"]
    assert schema["run"]["properties"]["gather"]["supported_tests"] == ["build"]
    assert schema["run"]["properties"]["vision_radius"]["maximum"] == 64
    planner = schema["planner"]["properties"]
    assert "memory_mode" in planner["memory"]["properties"]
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

    for good in ("site_ready", "structure_done", "band_0", "band_11"):
        assert re.fullmatch(props["start_from"]["pattern"], good)
    for good in ("site", "structure", "band_2"):
        assert re.fullmatch(props["until"]["pattern"], good)
    assert not re.fullmatch(props["until"]["pattern"], "site_ready")
    assert not re.fullmatch(props["start_from"]["pattern"], "band_")
    assert props["until"]["supported_tests"] == ["build"]


def test_a_band_lab_runs_one_storey_band_of_a_storeys_build():
    run = resolve_config(
        "build",
        overrides={
            "run": {"start_from": "band_1", "until": "band_2", "order": "storeys"}
        },
    )["run"]
    assert run["start_from"] == "band_1" and run["until"] == "band_2"
    # a band stage is a world state: a zones build may start from it too
    zones = resolve_config("build", overrides={"run": {"start_from": "band_1"}})["run"]
    assert zones["start_from"] == "band_1" and zones["order"] == "zones"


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
        {"until": "band_x", "order": "storeys"},
        {"until": "band_1"},  # a zones build has no bands to stop at
        {"start_from": "band_2", "until": "band_1", "order": "storeys"},
        {"start_from": "band_1", "until": "band_1", "order": "storeys"},
        {"start_from": "band_0", "until": "site"},
        {"start_from": "structure_done", "until": "band_3", "order": "storeys"},
    ],
)
def test_impossible_stage_labs_are_refused(run):
    with pytest.raises(ValueError):
        resolve_config("build", overrides={"run": run})


def test_a_build_can_start_with_its_markers_showing():
    config = resolve_config("build", overrides={"run": {"show_markers": True}})
    assert config["run"]["show_markers"] is True
    supported = config_schema()["properties"]["run"]["properties"]["show_markers"]
    assert supported["supported_tests"] == ["build"]


def test_a_build_shows_its_markers_unless_switched_off():
    # A build is watched in game: where the bot heads next and the route it plans
    # show without a flag.
    assert resolve_config("build")["run"]["show_markers"] is True
    off = resolve_config("build", overrides={"run": {"show_markers": False}})
    assert off["run"]["show_markers"] is False


@pytest.mark.parametrize("family", ["courses", "battery", "companion"])
def test_non_policy_families_do_not_claim_effective_policies(family):
    config = resolve_config(family)
    assert config["planner"] is None
    assert config["body"]["awareness"] is None
    with pytest.raises(ValueError):
        resolve_config(family, overrides={"run": {"iron": True}})


def test_memory_policy_comes_from_the_planner_section():
    config = resolve_config(
        "gather", overrides={"planner": {"memory": {"memory_mode": "session"}}}
    )
    assert policies(config)["memory_policy"].memory_mode == "session"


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
        resolve_config("courses", overrides=overrides)
    assert "model" not in config_schema()["properties"]


def test_only_course_one_is_run_the_others_are_reset_checks():
    for course in ("C2", "C3", "C4", "C5"):
        with pytest.raises(ValueError, match="Only course C1"):
            resolve_config("courses", overrides={"run": {"course": course}})
        run = {"course": course, "operation": "reset", "seed": 3, "count": 4}
        resolved = resolve_config("courses", overrides={"run": run})["run"]
        assert {key: resolved[key] for key in run} == run
    with pytest.raises(ValueError, match="Invalid course"):
        resolve_config("courses", overrides={"run": {"course": "C9"}})


def test_course_counts_match_runner():
    assert (
        resolve_config("courses", overrides={"run": {"count": 20}})["run"]["count"]
        == 20
    )
    with pytest.raises(ValueError):
        resolve_config("courses", overrides={"run": {"count": 21}})


def test_course_episode_qualification_has_fixed_settings():
    run = {"course": "C1", "operation": "episodes"}
    assert (
        resolve_config("courses", overrides={"run": run})["run"]["operation"]
        == "episodes"
    )
    for override in (
        {"course": "C2"},
        {"count": 2},
        {"seed": 1},
        {"development": True},
    ):
        with pytest.raises(ValueError):
            resolve_config("courses", overrides={"run": {**run, **override}})


def test_a_build_names_its_order_and_the_zone_order_is_the_default():
    assert resolve_config("build")["run"]["order"] == "zones"
    run = resolve_config("build", overrides={"run": {"order": "storeys"}})["run"]
    assert run["order"] == "storeys"
    props = config_schema()["properties"]["run"]["properties"]
    assert props["order"]["enum"] == ["zones", "storeys"]
    assert props["order"]["supported_tests"] == ["build"]
    with pytest.raises(ValueError):
        resolve_config("build", overrides={"run": {"order": "spiral"}})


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
