# MCB: Minecraft companion bots

MCB runs companion bots (gather, build, follow, fight) on a local, isolated Minecraft Java 26.3
server, and a lab around them for qualifying and comparing their behaviour. The bots are Carpet
bodies driven by a Fabric mod. Their decision logic lives in a plain-Java library, and a small
Python layer (`mclab`) runs the server, the dashboard, the companion host and the run tooling.
The original design is in [the technical handoff](Minecraft_AI_Technical_Handoff.md), which is
kept as written and is history, not a spec.

## Layout

| Path | What it is |
|---|---|
| `mcb-core/` | Plain Java 25 library, no Minecraft types: the units `base`, `route`, `reach`, `nav`, `supply`, `trees`, `building`, `gather`, `combat`, `companion`, `arena` and the `sim` test harness. See [mcb-core/README.md](mcb-core/README.md); each unit has an `API.md` beside its code. |
| `mcb-body/` | The Fabric mod: Carpet bodies, sensing, motors, the job hub, the companion keeper. Consumes `mcb-core` as a composite build and ships it in one jar. |
| `mcb-lab/` | The Fabric mod for the lab world, natural sessions, kits and the death proof. |
| `src/mclab/` | The Python that is left: server supervisor and instances, dashboard, companion host and MCP server, event log, arena and combat run tooling. |
| `scripts/` | Everyday entry points (`mclab.ps1`, `build-mod.ps1`, `run-build.py`, `run-gather.py`, `run-battery.py`, the `check-*.py` live checks). |
| `arenas/`, `builds/`, `knowledge/`, `config/` | Arena definitions and waves, build schematics, knowledge packs, lab configuration. |
| `ui/` | The React lab dashboard. |
| `docs/` | Design, operations and status docs. Start with [docs/INDEX.md](docs/INDEX.md). |

Where to read first: [docs/ROADMAP.md](docs/ROADMAP.md) (what is next; GitHub issues are the
tracker), [docs/IMPLEMENTED.md](docs/IMPLEMENTED.md) (what is verified and its limits),
[docs/ARCHITECTURE_CONTRACTS.md](docs/ARCHITECTURE_CONTRACTS.md) (what Java owns and what Python
owns), [docs/DECISIONS.md](docs/DECISIONS.md) and [docs/DECISION_MATRIX.md](docs/DECISION_MATRIX.md)
(rules the code follows), and [docs/LAB_OPERATIONS.md](docs/LAB_OPERATIONS.md) (running the lab).
Agents working here also read [CLAUDE.md](CLAUDE.md).

## Setup

Run from the repository root in PowerShell with Git and uv installed:

```powershell
powershell -NoProfile -File scripts/setup.ps1
powershell -NoProfile -File scripts/build-mod.ps1
uv run --locked mclab mod-install
uv run --locked mclab server start
uv run --locked mclab server status
```

The first start needs Minecraft's EULA accepted: after reading
[the EULA](https://aka.ms/MinecraftEULA), `server start --accept-eula` records the acceptance in
ignored local runtime files. Join **127.0.0.1:25575** from an authenticated Java 26.3 client on the
same machine (no client mods needed). The lab mod builds its world on the first start; the lab
origin and ports are in [config/lab.json](config/lab.json). Install mods only with the server
stopped. `build-mod.ps1` builds `mcb-core`, `mcb-body` and `mcb-lab` with their own checks and sets
the JDK and Gradle cache paths for its own process. Dependency pins live in `uv.lock`, each Gradle
project's lockfiles and `config/dependencies.lock.json`.

Several servers can run side by side with `MCLAB_INSTANCE`; see "Several servers at once" in
[docs/LAB_OPERATIONS.md](docs/LAB_OPERATIONS.md).

## Everyday commands

```powershell
# The dashboard (build the UI once: cd ui; npm ci; npm run build), then http://127.0.0.1:8770/
powershell -NoProfile -File scripts/lab-ui.ps1

# Gather and build runs; each writes results/companion/<run>/ (summary.json, digest.json, ...)
uv run --locked python scripts/run-gather.py --start X Y Z --iron --seed 42424242
uv run --locked python scripts/run-build.py --start X Y Z --empty --seed 31415926 [--build FILE]

# Qualify a change: the fast battery, then compare runs
uv run --locked mclab qual --fast
uv run --locked mclab runs

# Tests and lint (Python); Java: .\mcb-core\gradlew.bat -p mcb-core :<unit>:check
uv run --locked pytest -q
uv run --locked ruff check .
uv run --locked ruff format --check .
```

[docs/LAB_QUICKSTART.md](docs/LAB_QUICKSTART.md) covers setup, readiness, stopping and
troubleshooting; [docs/LAB_UI.md](docs/LAB_UI.md) the dashboard. The skills under `.claude/skills/`
(`mcb-lab-run`, `mcb-qualify`, `mcb-log-query`, `mcb-planner-ab`, `mcb-companion`) hold the
step-by-step procedures for live runs, qualification and log queries.

## Boundaries

- `runtime/` (the disposable lab world, dependencies, logs) and `results/` are ignored by Git.
- The supervisor exposes only token-authenticated status and stop on loopback port 8766; port 8765
  hosts the `mcb-body` bridge and 8768 the `mcb-lab` bridge ([bridge protocol](docs/BRIDGE_PROTOCOL.md)).
  The game interface binds loopback only.

## Model backends

`config/backends.json` lists explicitly configured endpoints; probe them with
`uv run --locked mclab models probe`. Probes use one bounded request at a time, zero retries and a
deadline. Remote calls need a configured cost ceiling and request-cost cap. Keys belong in the
ignored `.env` (see `.env.example`) and are loaded explicitly with
`uv run --env-file .env --locked ...`: `ATOM_API_KEY` for the private-LAN Atom route,
`OPENROUTER_API_KEY` for OpenRouter (`mclab models probe --backend openrouter-jev`). Private HTTP
needs an explicit LAN scope and a private IP literal, and the inference must be declared local.
Probe evidence: [Atom](docs/G4_ATOM_PROBE.json), [Jev](docs/G4_JEV_PROOF.json).

## History

The October gate harness (courses C0-C5, body qualification, human-reference fixtures, the model
screens) is deleted; its results are kept as history in
[G4 live integration](docs/G4_LIVE_INTEGRATION.md),
[the synthetic tactical screen](docs/G4_SCREENING.md),
[the gpu-docker comparison](docs/G4_GPU_DOCKER_PROOF.json),
[the experiment queue](docs/EXPERIMENT_QUEUE.md),
[Baritone reference](docs/BARITONE_REFERENCE.md),
[natural-terrain comparison](docs/NATURAL_TERRAIN_COMPARISON.md) and
[the G1 human-reference comparison](docs/G1_HUMAN_INTERACTION_PROOF.json). The tested SemIf
container build sources are under [experiments/qwen35-direct](experiments/qwen35-direct/README.md).
