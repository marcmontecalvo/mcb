# Shared run configuration

Phase 1 implementation resolves a versioned run configuration for gather,
build, battery checks, companion checks, and the play-server families
`arena` and `combat`. Existing runners and dashboards retain their own launch
surfaces; each resolves or records the same typed contract. This describes local
configuration and provenance behavior, not live Minecraft qualification.

## Resolve and launch

The shared CLI accepts a test family, a JSON config, a preset, and a config-only
inspection mode:

```powershell
uv run --locked mclab run --test gather --print-config
uv run --locked mclab run --test build --run-config build.json --print-config
uv run --locked mclab run --test battery --run-config battery.json
```

`--print-config` resolves and validates without launching the runner or acquiring
the arena. To execute, omit that flag. The shared runner CLI supports all six
families: `gather`, `build`, `battery`, `companion`, `arena` and `combat`. The October
`courses` family was deleted with its harness (Dec 19, 2026): `test: courses` is refused
by name, and a config that still carries `run.course`, `run.operation` or
`run.development` fails as an unknown field. Existing direct scripts also accept `--run-config`, `--preset`, and
`--print-config` alongside their family-specific options where supported; explicit
CLI values override config values. Existing runner defaults are preserved when a
flag is omitted.

Resolution applies family defaults, then the selected preset, then the supplied
config, then explicit launch overrides. Presets are JSON files in
`config/presets/` (none is checked in). Any of these layers that states another
`schema_version` is refused. Partial config files are merged with defaults. Unknown fields,
wrong types, non-finite numbers, invalid family combinations, and unsupported
runner options fail validation before arena acquisition.

## Canonical fields

Configurations use `schema_version` (4), `run` and `body`. A file that states another
version is refused and must be rewritten:

- 2 dropped `planner.terrain` and `planner.movement` (the Java walk has every ability on
  and no per-run switch), `body.control_profile`, `body.view_distance`, `model`, and the
  natural-route fields.
- 3 dropped `planner` entirely. Its only section was `planner.memory`, the policy of the
  Python world memory, which is gone: the mod reads the live world.
- 4 brought back `run.show_markers`, a viewing switch only. The lab mod draws each
  body's stance and work block from what the body publishes; nothing the bots decide
  reads it. Build runs default it on.
- 5 (Dec 19, 2026) made `body.awareness` the one standard profile, awareness schema 2:
  `preset`, `update_interval_ticks` and `extra_scan_cells_per_update` are unknown fields
  and the `legacy`, `visible`, `chunk` and `sections` presets are gone. The four radii and
  `entity_visibility` remain, each validated against its schema bounds.

Fields
are typed and family capabilities constrain which sections are consumed. The
canonical names below match the resolver and API schema; see
[run_config.py](../src/mclab/run_config.py) and `GET /api/schema` for defaults,
constraints, and capability metadata.

```json
{
  "schema_version": 5,
  "run": {
    "test": "gather",
    "seed": 1337,
    "start": [-158, 76, 172],
    "show_markers": false,
    "vision_radius": 32
  },
  "body": {
    "awareness": {
      "schema_version": 2,
      "horizontal_radius_blocks": 64,
      "vertical_radius_blocks": 48,
      "entity_radius_blocks": 64,
      "entity_vertical_radius_blocks": 64,
      "entity_visibility": "visible"
    }
  }
}
```

The only body policy is `body.awareness`, and leaving it out gives the standard profile
above. It scans no cells: the mod reads the live world inside the radii
(`vertical_radius_blocks` -1 is the full build height). The mod's gather job settings (`vision_radius`, `spare_pickaxes`, `carry_logs`, `iron`,
`raw_iron`) sit directly under `run`.

## Dashboard and direct-run behavior

Dashboard `POST /api/start` accepts `run_config` and/or a preset for companion
gather/build jobs. It retains saved `run_config` and references to the original
input files; the effective config is frozen with the job at batch start. Dashboard
gather/build and direct CLI launches use the same resolver. Host, Origin, UI-token,
arena-lock, stop, and worker boundaries are unchanged.

Existing gather/build/battery and check-script CLIs accept shared config and
preset options alongside their own options. The common CLI exposes supported family
options such as `--start`, `--seed` and `--count`, in addition to battery selections
and companion check arguments.

## Schema and policy propagation

`GET /api/schema` is generated from typed settings and includes per-family
defaults, field metadata, constraints, and capability information. Server-side
validation remains authoritative. Memory policy is now consumed by companion
launches; build gathering overrides reach planning, refill, and chest/storage
paths. Awareness and other body policy settings are resolved and passed through
their supported bridge/session contracts.

## Run records and limits

Before arena/world work, a launch writes immutable resolved config and provenance
records under `results/launches/`. The same resolved snapshot is attached to the
runner's native result folder. Battery records are created before its restart
boundary. Status records preserve finished, failed, and interrupted outcomes,
including startup errors. Input references are retained so later edits to a
preset or source file cannot change what the run claims it used.

Provenance captures checkout/source identity, relevant dirty and untracked input
hashes, installed mod hashes, selected input references, and sanitized invocation
data. Unknown or unavailable evidence stays explicitly unknown; an installed jar
hash does not prove a match to the current source checkout.

Phase 1 completed local verification on November 15, 2026: **1,349 tests passed**,
Ruff checks and formatting passed, and local documentation links and
`git diff --check` passed. Config-only CLI resolution passed across all seven
families without launching Minecraft. No live Minecraft qualification was run
for this configuration work.
