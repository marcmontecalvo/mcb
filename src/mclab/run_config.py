"""Versioned, JSON-safe run settings shared by launchers and the lab UI."""

from __future__ import annotations

import json
import math
import re
import types
from dataclasses import asdict, dataclass, fields, is_dataclass
from pathlib import Path
from typing import get_args, get_origin, get_type_hints

from mclab import build_checkpoint as ck
from mclab import multi_build, play_runs
from mclab.awareness import Awareness
from mclab.companion_body import DIG_TERRAIN, NATURAL_MOVEMENT
from mclab.gather_options import GatherOptions
from mclab.memory_policy import MemoryPolicy
from mclab.movement_policy import MovementPolicy
from mclab.paths import ROOT
from mclab.terrain_steps import TerrainPolicy

SCHEMA_VERSION = 1


@dataclass
class RosterEntry:
    """One player in an arena match: who, on which team (None in a waves match)
    and whether the match makes them an operator."""

    name: str = ""
    team: str | None = None
    op: bool = False


@dataclass
class RunSettings:
    test: str = ""
    start: list[int] | None = None
    seed: int | None = None
    build: str = "tests/fixtures/schematics/small-house.build.json"
    resume: str | None = None
    dx: int = 3
    dz: int = 2
    rotation: int = 0
    margin: int = 1
    inspect: bool = False
    preview: bool = False
    preview_offset: list[int] | None = None
    empty: bool = False
    supply: bool = False
    coal: str = "item"
    stage: bool = False
    start_from: str | None = None  # a library stage (build_checkpoint.is_stage)
    until: str | None = None  # end the build at a milestone (build_checkpoint.is_until)
    order: str = "zones"  # the build order (build_plan.ORDERS)
    bots: int = 1  # bodies building the same house at once (multi_build)
    max_minutes: float | None = None  # with bots > 1: cancel every job after this
    scaffolding: int | None = None
    iron: bool = False
    raw_iron: int | None = None
    gather: GatherOptions = None  # initialized in defaults
    course: str | None = None
    show_markers: bool = False
    count: int = 1
    checks: list[str] | None = None
    output: str | None = None
    timeout: int | None = None
    check: str | None = None
    operation: str = "execute"
    arguments: list[str] | None = None
    no_restart: bool = False
    development: bool = False
    origin: list[int] | None = None
    # play and arena server runs (mclab.play_runs): arena matches and tools, combat
    arena: str | None = None
    arena_action: str | None = None
    game: str | None = None
    waves: str | None = None
    custom_waves: str | None = None
    respawn_mode: str | None = None
    respawn_count: int | None = None
    kit: str | None = None
    weapon_material: str | None = None
    armor_material: str | None = None
    roster: list[RosterEntry] | None = None
    corner: list[int] | None = None
    restore: bool = False
    weapons: str | None = None
    mobs: str | None = None
    spot: list[int] | None = None


@dataclass
class BodySettings:
    awareness: Awareness = None


TESTS = (
    "gather",
    "build",
    "courses",
    "battery",
    "companion",
    *play_runs.FAMILIES,
)
# Families that carry planner and awareness policies.
_POLICIES = ("gather", "build")
_NO_POLICIES = tuple(t for t in TESTS if t not in _POLICIES)


_TUPLE_TYPES = {
    "material_allowlist": list[str],
    "scaffold_materials": list[str],
    "protected_blocks": list[str],
    "protected_positions": list[list[int]],
    "costly_positions": list[list[int]],
}
_ENUMS = {
    "operation": ["execute", "reset", "episodes"],
    "coal": ["item", "block", "ore"],
    "order": ["zones", "storeys"],
    "tool_choice": ["lowest_sufficient", "best"],
    "ore_collect": ["greedy", "specific"],
    "preset": ["legacy", "visible", "chunk", "sections"],
    "entity_visibility": ["visible", "unoccluded"],
    "memory_mode": ["current", "session", "persistent"],
}
# Stage names (build_checkpoint): band_N stages make these open-ended.
_PATTERNS = {
    "start_from": ck.STAGE_PATTERN,
    "until": ck.UNTIL_PATTERN,
}
_METADATA = {
    (MovementPolicy, "max_drop"): {"minimum": 0, "maximum": 3, "units": "blocks"},
    (MovementPolicy, "max_gap"): {"minimum": 0, "maximum": 2, "units": "blocks"},
    (GatherOptions, "vision_radius"): {"minimum": 1, "maximum": 64, "units": "blocks"},
    (RunSettings, "margin"): {"minimum": 0, "units": "blocks"},
    (Awareness, "horizontal_radius_blocks"): {
        "minimum": 1,
        "maximum": 64,
        "units": "blocks",
    },
    (Awareness, "update_interval_ticks"): {
        "minimum": 1,
        "maximum": 20,
        "units": "ticks",
    },
    (MemoryPolicy, "active_map_budget_mb"): {
        "minimumExclusive": 0,
        "maximum": 4096,
        "units": "MB",
    },
    (MemoryPolicy, "persistence_queue_budget_mb"): {
        "minimumExclusive": 0,
        "maximum": 4096,
        "units": "MB",
    },
}


def _json(value):
    return json.loads(json.dumps(value, allow_nan=False))


def _defaults(test: str) -> dict:
    awareness = None
    if test in _POLICIES:
        awareness = json.loads(
            (ROOT / "config/stepc/awareness-sections-64.json").read_text(
                encoding="utf-8"
            )
        )
    run = asdict(RunSettings(test=test))
    if test == "build":
        # watched in game: the route, the stance it heads for and the block it works on
        run["show_markers"] = True
    run["gather"] = asdict(GatherOptions())
    return _json(
        {
            "schema_version": SCHEMA_VERSION,
            "run": run,
            "body": {"awareness": awareness},
            "planner": {
                "terrain": asdict(DIG_TERRAIN),
                "movement": asdict(NATURAL_MOVEMENT),
                "memory": asdict(MemoryPolicy()),
            }
            if test in _POLICIES
            else None,
        }
    )


def _merge(target: dict, source: dict, path: str = "config") -> None:
    if type(source) is not dict:
        raise ValueError(f"{path} must be an object")
    for key, value in source.items():
        if key not in target:
            raise ValueError(f"Unknown field {path}.{key}")
        if type(target[key]) is dict:
            _merge(target[key], value, f"{path}.{key}")
        else:
            target[key] = value


def _check(value, annotation, path):
    origin, args = get_origin(annotation), get_args(annotation)
    if origin in (types.UnionType,):
        for arg in args:
            try:
                _check(value, arg, path)
                return
            except ValueError:
                pass
        raise ValueError(f"Invalid type for {path}")
    if annotation is type(None):
        if value is None:
            return
    elif origin is list:
        if type(value) is list:
            for item in value:
                _check(item, args[0], path + "[]")
            return
    elif origin is dict:
        if type(value) is dict:
            for key, item in value.items():
                _check(key, args[0], path + ".<key>")
                _check(item, args[1], path + "." + key)
            return
    elif is_dataclass(annotation):
        _validate_fields(value, annotation, path)
        return
    elif annotation is float:
        if type(value) in (int, float) and math.isfinite(value):
            return
    elif type(value) is annotation:
        return
    raise ValueError(f"Invalid type for {path}")


def _validate_fields(value, cls, path):
    if type(value) is not dict:
        raise ValueError(f"{path} must be an object")
    hints = get_type_hints(cls)
    names = {f.name for f in fields(cls)}
    if value.keys() != names:
        raise ValueError(f"Invalid fields in {path}")
    for name, item in value.items():
        annotation = (
            _TUPLE_TYPES.get(name, hints[name]) if cls is TerrainPolicy else hints[name]
        )
        _check(item, annotation, f"{path}.{name}")
        if name in _ENUMS and item not in _ENUMS[name] and item is not None:
            raise ValueError(f"Invalid value for {path}.{name}")
        if (
            name in _PATTERNS
            and item is not None
            and not (isinstance(item, str) and re.fullmatch(_PATTERNS[name], item))
        ):
            raise ValueError(f"Invalid value for {path}.{name}")


def resolve_config(
    test: str,
    *,
    preset: str | None = None,
    overrides: dict | None = None,
    base: dict | None = None,
    defaults: dict | None = None,
    root: Path | None = None,
) -> dict:
    """Resolve defaults, preset, base and explicit overrides, in that order."""
    if test not in TESTS:
        raise ValueError(f"Unsupported test: {test}")
    result = _defaults(test)
    if defaults is not None:
        _merge(result, defaults)
    if preset is not None:
        if (
            not isinstance(preset, str)
            or not preset
            or Path(preset).name != preset
            or preset in {".", ".."}
        ):
            raise ValueError("Invalid preset name")
        filename = preset if preset.endswith(".json") else preset + ".json"
        try:
            data = json.loads(
                ((root or ROOT) / "config/presets" / filename).read_text(
                    encoding="utf-8"
                )
            )
        except (OSError, json.JSONDecodeError) as exc:
            raise ValueError(f"Cannot read preset {preset}: {exc}") from exc
        _merge(result, data)
    if base is not None:
        _merge(result, base)
    if overrides is not None:
        _merge(result, overrides)
    if (
        type(result["schema_version"]) is not int
        or result["schema_version"] != SCHEMA_VERSION
    ):
        raise ValueError("Unsupported config schema version")
    _validate_fields(result["run"], RunSettings, "run")
    if result["body"]["awareness"] is not None:
        _validate_fields(result["body"], BodySettings, "body")
    if result["run"]["test"] != test:
        raise ValueError("run.test must match requested test")
    if test in _POLICIES:
        _validate_fields(result["body"]["awareness"], Awareness, "body.awareness")
        for name, cls in (
            ("terrain", TerrainPolicy),
            ("movement", MovementPolicy),
            ("memory", MemoryPolicy),
        ):
            _validate_fields(result["planner"][name], cls, "planner." + name)
        policies(result)
    if test in _POLICIES and result["body"]["awareness"]["preset"] != "sections":
        raise ValueError("Only sections awareness is supported by companion")
    run = result["run"]
    default_run = _defaults(test)["run"]
    build_fields = (
        "build",
        "resume",
        "dx",
        "dz",
        "rotation",
        "margin",
        "inspect",
        "preview",
        "preview_offset",
        "empty",
        "supply",
        "coal",
        "stage",
        "start_from",
        "until",
        "order",
        "bots",
        "max_minutes",
        "scaffolding",
        "origin",
        "show_markers",
    )
    allowed = {
        "gather": {"start", "seed", "iron", "raw_iron", "gather"},
        "build": {"start", "seed", "gather", *build_fields},
        "courses": {"course", "seed", "operation", "count", "development"},
        "battery": {"checks", "output", "timeout", "no_restart"},
        "companion": {"check", "arguments"},
        **{family: set(names) for family, names in play_runs.FIELDS.items()},
    }[test] | {"test"}
    unused = set(run) - allowed
    if any(run[name] != default_run[name] for name in unused):
        raise ValueError(f"Settings not supported by {test} runner")
    if test in play_runs.FAMILIES:
        play_runs.check(run)
    defaults_for_test = _defaults(test)
    if test not in _POLICIES and (
        result["planner"] != defaults_for_test["planner"]
        or result["body"]["awareness"] != defaults_for_test["body"]["awareness"]
    ):
        raise ValueError(f"Policies not supported by {test} runner")
    if test == "courses":
        if run["course"] not in {None, "C1", "C2", "C3", "C4", "C5"} or run[
            "operation"
        ] not in {"execute", "reset", "episodes"}:
            raise ValueError("Invalid course selection")
        if run["operation"] == "execute" and run["course"] not in {None, "C1"}:
            raise ValueError("Only course C1 can be run; C2 to C5 are reset checks")
        if run["operation"] == "episodes" and (
            run["course"] != "C1"
            or run["count"] != 1
            or run["seed"] is not None
            or run["development"]
        ):
            raise ValueError("C1 episodes uses fixed qualification settings")
    if not 1 <= run["count"] <= 20:
        raise ValueError("Count must be 1 to 20")
    if run["timeout"] is not None and run["timeout"] <= 0:
        raise ValueError("Timeout must be positive")
    if run["seed"] is not None and not -(2**63) <= run["seed"] < 2**63:
        raise ValueError("Seed must fit in a signed 64-bit integer")
    if run["rotation"] not in (0, 90, 180, 270):
        raise ValueError("Invalid build rotation")
    if run["raw_iron"] is not None and run["raw_iron"] <= 0:
        raise ValueError("raw_iron must be positive")
    if run["scaffolding"] is not None and run["scaffolding"] < 0:
        raise ValueError("scaffolding must be nonnegative")
    if test == "build" and run["origin"] is not None:
        if len(run["origin"]) != 3 or any(
            abs(value) > 30_000_000 for value in run["origin"]
        ):
            raise ValueError("Invalid build origin")
        if (
            not run["resume"]
            and run["start"] is not None
            and run["origin"]
            != [
                run["start"][0] + run["dx"],
                run["start"][1],
                run["start"][2] + run["dz"],
            ]
        ):
            raise ValueError("Build origin does not match start and offset")
    for name in ("start", "preview_offset"):
        if run[name] is not None and len(run[name]) != 3:
            raise ValueError(f"run.{name} must contain three coordinates")
        if run[name] is not None and any(abs(v) > 30_000_000 for v in run[name]):
            raise ValueError(f"run.{name} coordinates are out of bounds")
    if result["planner"] is not None and any(
        len(p) != 3 for p in result["planner"]["terrain"]["protected_positions"]
    ):
        raise ValueError("Protected positions must contain three coordinates")
    if (
        run["margin"] < 0
        or (run["stage"] and not (run["resume"] or run["start_from"]))
        or (run["stage"] and run["until"])
        or (run["supply"] and (run["empty"] or run["resume"]))
        or (run["start_from"] and (run["resume"] or run["supply"] or run["empty"]))
        # a lab ends at a milestone after the stage it starts from
        or (
            run["start_from"]
            and run["until"]
            and ck.stage_rank(ck.until_stage(run["until"]))
            <= ck.stage_rank(run["start_from"])
        )
        or (
            run["until"]
            and ck.BAND.fullmatch(run["until"])
            and run["order"] != "storeys"
        )
        or (run["coal"] != "item" and not run["supply"])
        or (run["preview_offset"] and not run["preview"])
    ):
        raise ValueError("Invalid build settings combination")
    if fleet_error := multi_build.check_args(
        run["bots"],
        run["max_minutes"],
        stage=run["stage"],
        preview=run["preview"],
        inspect=run["inspect"],
    ):
        raise ValueError(fleet_error)
    g = run["gather"]
    if (
        not 1 <= g["vision_radius"] <= 64
        or any(g[k] < 0 for k in ("spare_pickaxes", "carry_logs"))
        or any(
            g[k] is not None and g[k] <= 0 for k in ("search_radius", "strip_max_legs")
        )
        or any(g[k] <= 0 for k in ("strip_leg", "strip_turn"))
    ):
        raise ValueError("Invalid gather settings")
    return _json(result)


def policies(config: dict) -> dict:
    """Return the policy keyword arguments accepted by start_session."""
    return {
        "awareness": Awareness.from_payload(config["body"]["awareness"]),
        "movement_policy": MovementPolicy.from_payload(config["planner"]["movement"]),
        "terrain_policy": TerrainPolicy.from_payload(config["planner"]["terrain"]),
        "memory_policy": MemoryPolicy.from_payload(config["planner"]["memory"]),
    }


def _type_schema(annotation):
    origin, args = get_origin(annotation), get_args(annotation)
    if origin is types.UnionType:
        return {"anyOf": [_type_schema(arg) for arg in args]}
    if origin is list:
        return {"type": "array", "items": _type_schema(args[0])}
    if origin is dict:
        return {"type": "object", "additionalProperties": _type_schema(args[1])}
    if is_dataclass(annotation):
        return _class_schema(annotation)
    kind = {
        str: "string",
        int: "integer",
        float: "number",
        bool: "boolean",
        type(None): "null",
    }.get(annotation)
    return (
        {"type": kind}
        if kind
        else {"type": "unsupported", "python_type": str(annotation)}
    )


def _class_schema(cls):
    hints = get_type_hints(cls)
    props = {}
    for field in fields(cls):
        typ = (
            _TUPLE_TYPES.get(field.name, hints[field.name])
            if cls is TerrainPolicy
            else hints[field.name]
        )
        spec = _type_schema(typ)
        spec.update(
            {
                "label": field.name.replace("_", " ").title(),
                "group": cls.__name__,
                "help": field.metadata.get("help", ""),
            }
        )
        if field.name in _ENUMS:
            spec["enum"] = _ENUMS[field.name]
        if field.name in _PATTERNS:
            spec["pattern"] = f"^({_PATTERNS[field.name]})$"
        spec.update(_METADATA.get((cls, field.name), {}))
        props[field.name] = spec
    return {"type": "object", "properties": props, "additionalProperties": False}


def config_schema() -> dict:
    """Describe every dataclass field, including unsupported controls."""
    schema = {
        "schema_version": SCHEMA_VERSION,
        "type": "object",
        "properties": {
            "schema_version": {"type": "integer", "enum": [SCHEMA_VERSION]},
            "run": _class_schema(RunSettings),
            "body": _class_schema(BodySettings),
            "planner": {
                "type": "object",
                "properties": {
                    "terrain": _class_schema(TerrainPolicy),
                    "movement": _class_schema(MovementPolicy),
                    "memory": _class_schema(MemoryPolicy),
                },
                "additionalProperties": False,
            },
        },
        "additionalProperties": False,
    }

    def annotate(node, values):
        node["defaults"] = values
        if node.get("type") == "object":
            node["required"] = list(node["properties"])
            for name, child in node["properties"].items():
                annotate(
                    child,
                    {
                        test: value[name] if value is not None else None
                        for test, value in values.items()
                    },
                )

    annotate(schema, {test: resolve_config(test) for test in TESTS})
    schema["properties"]["planner"]["nullable_for"] = list(_NO_POLICIES)
    schema["properties"]["body"]["properties"]["awareness"]["nullable_for"] = list(
        _NO_POLICIES
    )
    schema["properties"]["planner"]["type"] = ["object", "null"]
    schema["properties"]["body"]["properties"]["awareness"]["type"] = ["object", "null"]
    run = schema["properties"]["run"]["properties"]
    capabilities = {
        "start": ["gather", "build"],
        "seed": ["gather", "build", "courses"],
        "course": ["courses"],
        "operation": ["courses"],
        "count": ["courses", *play_runs.FAMILIES],
        "show_markers": ["build"],
        "development": ["courses"],
        "checks": ["battery"],
        "output": ["battery"],
        "timeout": ["battery", *play_runs.FAMILIES],
        "no_restart": ["battery"],
        "check": ["companion"],
        "arguments": ["companion"],
        "test": list(TESTS),
        **play_runs.field_families(),
    }
    for name, families in capabilities.items():
        run[name]["supported_tests"] = families
    # Positions are shown as X Y Z inputs. Play-run choices are read from the files
    # and catalogs each time (a new arena, wave preset or kit part shows up at once).
    for name in ("start", "origin", "preview_offset"):
        run[name]["format"] = "position"
    play_runs.decorate_schema(run)
    run["count"]["by_test"].update(
        courses={"label": "Episodes", "help": "Times through the course."},
    )
    run["timeout"]["by_test"]["battery"] = {
        "label": "Time limit per check (seconds)",
        "help": "A check not done by then fails.",
    }
    schema["properties"]["planner"]["supported_tests"] = list(_POLICIES)
    schema["properties"]["body"]["properties"]["awareness"]["properties"]["preset"][
        "enum_by_test"
    ] = {"gather": ["sections"], "build": ["sections"]}
    for name in ("gather", "iron", "raw_iron"):
        run[name]["supported_tests"] = (
            ["gather", "build"] if name == "gather" else ["gather"]
        )
    for name in (
        "build",
        "resume",
        "dx",
        "dz",
        "rotation",
        "margin",
        "inspect",
        "preview",
        "preview_offset",
        "empty",
        "supply",
        "coal",
        "stage",
        "start_from",
        "until",
        "order",
        "bots",
        "max_minutes",
        "scaffolding",
        "origin",
    ):
        run[name]["supported_tests"] = ["build"]
    return schema
