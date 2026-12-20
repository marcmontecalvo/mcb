# Minecraft AI laboratory

This repository implements the local laboratory foundation from
[the technical handoff](Minecraft_AI_Technical_Handoff.md). It runs an isolated,
local Minecraft Java 26.3 server with two independent Fabric mods:
`mcb-body` (Carpet bodies: sensing, control, the planner, motors and the job hub)
and `mcb-lab` (the lab world, natural sessions, kits and the death proof for any
named player). See [the bridge protocol](docs/BRIDGE_PROTOCOL.md) for the split.

The October gate harness (courses C0–C5, the C1 evaluator and resets, body
qualification, human-reference fixtures and the model screens) is deleted. Its
results stay as history: G0–G3 passed for initial C1, the final configuration
completed 10/10 scored attempts, and the frozen deterministic C2–C5 navigation
cohort passed **80/80**. See [setup status](docs/SETUP_STATUS.md) and
[implementation decisions](docs/DECISIONS.md).

**Where to start:** [docs/ROADMAP.md](docs/ROADMAP.md) has upcoming work;
[docs/IMPLEMENTED.md](docs/IMPLEMENTED.md) summarizes verified scope and limits;
[docs/DECISION_MATRIX.md](docs/DECISION_MATRIX.md) records settled and open
decisions; [docs/INDEX.md](docs/INDEX.md) routes to plans, proof, contracts, and
history. The full prior roadmap snapshot is retained as
[historical evidence](docs/ROADMAP_HISTORY_2026-11-15.md).

## Start here: everyday lab use

See [the lab quickstart](docs/LAB_QUICKSTART.md) for setup, readiness,
interaction, stopping and troubleshooting. The daily entry points are:

```powershell
# If stopped, start Minecraft; wait for status to report running.
powershell -NoProfile -File scripts/mclab.ps1 server start
powershell -NoProfile -File scripts/mclab.ps1 server status
# Open/reuse the dashboard in another terminal.
powershell -NoProfile -File scripts/lab-ui.ps1
```

Dashboard: **http://127.0.0.1:8770/**. Minecraft Java 26.3:
**127.0.0.1:25575**. Initial setup and UI build are covered in the quickstart.
[The script audit](docs/SCRIPT_AUDIT_2026-11-15.md) inventories the 37 retained scripts
and records the 19 unused diagnostics removed during cleanup.

## Companion track: gathering and building (Nov 3, 2026)

The bot gathers, crafts and builds schematics from an empty inventory
([plan](docs/BUILD_AND_GATHER_PLAN_2026-11-01.md)). M0–M4 are done: empty
inventory to iron pickaxe passed 9/9 on Nov 2, and 7/9 after the latest changes
(seed 20261026 regressed, under investigation). M5 (build from empty) is in progress:
the 84-block small house passes 4/4, and the 1,228-block large house is next.

```powershell
# Gather from empty to an iron pickaxe on a natural seed (the mod's gather job)
uv run --locked python scripts/run-gather.py --start X Y Z --iron --seed 42424242
# Build from empty (M5); omit --empty to kit the materials instead
uv run --locked python scripts/run-build.py --start X Y Z --empty --seed 31415926 [--build FILE]
# Build only, from a checkpoint of an earlier run
uv run --locked python scripts/run-build.py --resume results/companion/<run>/checkpoints/NNNN.json
# Find a site with every needed material nearby
uv run --locked python scripts/analysis/site_scan.py WORLD_DIR
```

Each run writes `results/companion/<run>/summary.json`; if the driver crashes, the
traceback is in `error.txt` and the summary has a failing "driver crashed" row.

## Local operation

**Current direction:** start with the [roadmap](docs/ROADMAP.md), then the
[documentation index](docs/INDEX.md) and [implemented scope](docs/IMPLEMENTED.md).
For navigation decisions, use the
[October 28 navigation direction](docs/NAVIGATION_DIRECTION_2026-10-28.md), which
supersedes older planning docs where they conflict. The
[October 27 handoff](docs/PAUSE_HANDOFF_2026-10-27.md) is history for latency
findings; its source hashes are out of date. Verify installed identity against
`runtime/mod-build.json` before using it.

Development terrain sensing supports configurable visible, chunk and `sections`
(whole loaded sections, the current development preset) awareness modes, separate
entity settings, and native boundary checks. See
[awareness modes](docs/AWARENESS_MODES.md) for configuration.

Bots walk with the Java `goto` op (`mclab.jobs_client.walk`): the planner, the
motors and the recovery all run in the `mcb-body` mod. The Python planner, control
loop and motors are deleted, and with them the hill, spatial and natural-terrain
comparison runs; [the deletion plan](docs/migration/py_nav_delete_plan.md) records
what went. The earlier sprint checklist is
[SPRINT_ACCEPTANCE.json](docs/SPRINT_ACCEPTANCE.json), with the entries that only
the deleted code could meet marked historical. Python keeps compressed map sections
with retention, history and byte-budget controls for the gather and build jobs.

Run from this directory in PowerShell with Git and uv installed:

```powershell
powershell -NoProfile -File scripts/setup.ps1
powershell -NoProfile -File scripts/mclab.ps1 server start
powershell -NoProfile -File scripts/mclab.ps1 server status
powershell -NoProfile -File scripts/mclab.ps1 server stop
```

The initial start requires accepting Minecraft's EULA. After reading
[the EULA](https://aka.ms/MinecraftEULA), an accepting operator can use
`server start --accept-eula`. Acceptance persists only in ignored local runtime files.
Marc authorized acceptance for the current local installation on October 22, 2026.

Join **127.0.0.1:25575** from an authenticated Java 26.3 client on this desktop.
The game interface binds loopback, so this address is not accessible from another
computer. The client needs no mods.

The lab mod builds the lab world itself on the first start: around the
`config/lab.json` origin (**1000,80,1000**) it clears a 49×41×49 volume, lays a
33×33 stone platform four blocks deep under it, sets the world spawn there, and
fixes noon, clear weather and no mob spawning. It writes
`runtime/server/world/mcb-lab-world.json` and builds again only if the origin
changes. Spawned bodies stand on the platform at **990.5,80,988.5** unless a
position is given. Empty-server pausing is disabled so queued requests keep running.
`server start` acknowledges supervisor startup; `server status` reports `running`
only after a Minecraft protocol response.

## Local run launcher and results browser

```powershell
powershell -NoProfile -File scripts/lab-ui.ps1
```

Build the React interface first (`cd ui`, `npm ci`, `npm run build`, then return to
the repository root). The Python dashboard serves the static app at
**http://127.0.0.1:8770/**. It offers a dynamic catalog across the run families,
schema-generated settings, configuration preview, saved suite references, queued
batches and live status. If `ui/dist` is absent, `/` falls back to the previous page
at `/legacy`. See [the UI guide](docs/LAB_UI.md) for build, configuration, lifecycle
and verification details.

The launcher reads the original configuration files and calls the existing
runners. It writes only selections, status and logs to `results/sessions/`; runner
evidence stays in its original directories. See [the UI guide](docs/LAB_UI.md) for
supported combinations, prerequisites, shared configuration and stopping behavior.

## Configuration

[config/lab.json](config/lab.json) controls origin, memory, ports, and launch settings.
Settings initialize `server.properties` on first bootstrap. Existing properties are
preserved; startup rejects host/port drift. To change those fields, edit both files
with the lab stopped. No existing public server configuration is touched.

## Builds and verification

```powershell
powershell -NoProfile -File scripts/build-mod.ps1
powershell -NoProfile -File scripts/mclab.ps1 mod-install
uv run --locked pytest -q
uv run --locked ruff check .
uv run --locked ruff format --check .
```

The preserved direct-scoring container wrapper under
`experiments/qwen35-direct/` is checked separately with Ruff. Its Dockerfile and
README reproduce the tested SemIf service without committing weights or caches.

Install the built mods only with the server stopped. The build script builds
`mcb-core/`, `mcb-body/` and `mcb-lab/` as separate Gradle projects, each running
its own verification checks, and sets JDK and Gradle cache paths for its own
process; Java 21 remains installed and unchanged. `mod-install` copies the jars,
removes the retired `mclab-bootstrap` jar, and records one source hash over the mods.
Dependency versions/hashes are in `config/dependencies.lock.json`, `uv.lock`,
each mod's `gradle.lockfile` and `buildscript-gradle.lockfile`, and Gradle verification
metadata. The wrapper pins and verifies Gradle 9.6.0. `-UpdateLocks` is an explicit
maintainer operation, not the normal build. Keep generated wrapper files in version
control.

`scripts/discover.ps1` and `scripts/resolve-dependencies.py` are dependency-update
tools. Normal setup never resolves latest versions. Updating the lock needs review
and complete requalification.

## Artifacts and boundaries

- `runtime/server/`: disposable lab world, dependencies, properties and logs.
- `results/doctor.json`: local environment checks.
- `results/companion/<run>/`: companion build and gather runs (see
  [lab operations](docs/LAB_OPERATIONS.md)).
- `results/episodes.sqlite3`, `results/navigation/`, `results/execution/` and
  `results/reports/`: ledgers and reports of the deleted October harness, kept
  as history.

Runtime and results are ignored. Keep the handoff intact. The supervisor exposes
only token-authenticated status/stop on loopback port 8766; port 8765 hosts the
`mcb-body` bridge and port 8768 the `mcb-lab` bridge. No model service or paid request runs during setup.
Model network calls never pause simulation; the bounded transport detects event
gaps and stale actions.

## Model backends

`config/backends.json` lists explicitly configured endpoints. Probe them with
`uv run --locked mclab models probe`. Probes use one bounded request at a time,
zero retries, a deadline and validated legal Choice output. Remote calls
additionally require a configured cost ceiling and request-cost cap. Missing
credentials skip local progress without implying provider readiness.

Atom is configured as the first private-LAN chat route. Its bearer token belongs
in the Git-ignored `.env` as `ATOM_API_KEY` (see `.env.example`). Load it explicitly:

```powershell
uv run --env-file .env --locked mclab models probe
```

The configured private address was resolved from `atom`; recheck discovery before
changing it. Private HTTP requires an explicit LAN scope and private IP literal.
Inference must also be declared local to use that scope without a remote cost
budget. Other remote endpoints retain the default HTTPS/cost requirements.
The Atom short-choice profile explicitly disables thinking through the
[documented vLLM template option](https://docs.vllm.ai/en/stable/features/reasoning_outputs/).
That option is recorded in provenance; no reasoning text is interpreted as a
legal action. See [the Atom probe evidence](docs/G4_ATOM_PROBE.json) for live
readiness, the bounded choice smoke checks and retained failed attempts.

OpenRouter Jev uses `OPENROUTER_API_KEY` in the same ignored `.env`. Probe only
that route with `mclab models probe --backend openrouter-jev` under the same
`uv run --env-file .env --locked` prefix. See [Jev evidence](docs/G4_JEV_PROOF.json)
for the 23-call initial experiment and provider-reported charges.

## History

The deleted October harness and the experiments that ran on it are recorded in
[G4 live integration](docs/G4_LIVE_INTEGRATION.md),
[the synthetic tactical screen](docs/G4_SCREENING.md),
[the gpu-docker comparison](docs/G4_GPU_DOCKER_PROOF.json),
[the experiment queue](docs/EXPERIMENT_QUEUE.md),
[Baritone reference](docs/BARITONE_REFERENCE.md),
[natural-terrain comparison](docs/NATURAL_TERRAIN_COMPARISON.md) and
[the G1 human-reference comparison](docs/G1_HUMAN_INTERACTION_PROOF.json). The
tested SemIf container build sources are preserved under
[experiments/qwen35-direct](experiments/qwen35-direct/README.md).
