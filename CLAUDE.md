# MCB — Start Here

> **"Run it and let me know so I can take a look"** means: run the build with **`--inspect`** (`uv run --locked python scripts/run-build.py ... --inspect`, or `--resume <checkpoint> --stage` to show a saved attempt without building). The script prints `INSPECT <run folder>` and `progress.json` says `stage: inspection` when done; the world stays joinable at `127.0.0.1:25575`. Tell the user then, and wait: don't create `<run folder>/STOP`, stop the server, or start another run **until the user says they're done looking** (or asks for the next run). Then **you** create `STOP` and let the script exit: the user never creates it themselves; they tell you in chat, or use the lab page once it has a stop button. `STOP` wipes the arena.
> Skills: `.claude/skills/mcb-lab-run`, `mcb-qualify`, `mcb-log-query`, `mcb-planner-ab`.

## Core Working & Lab Rules

- **Commands:** Run from repo root in PowerShell via `uv run --locked ...`. Tests: `rtk test uv run --locked pytest -q <path>`. Lint: `rtk err uv run --locked ruff check <path>`; before a merge, `ruff check .` and `ruff format --check .` must pass on the whole repo. Don't use `rtk proxy` routinely.
- **State vs. policy:** Read `/state`; **never** poll `/policy` and discard the result (a served terrain batch counts as delivered and is not resent). One live job at a time.
- **Java changes:** Stop server → `scripts/build-mod.ps1` → `mclab mod-install` → start server → requalify. A dashboard restart does not install Java.
- **Evidence & logs:** `results/companion/<run>/` (`digest.json`, `summary.json`, `progress.json`, `walkthrough.md`, `checkpoints/`). Runs of every checkout: `mclab runs list|find|compare|show` (records in `results/run-records/` of the main checkout outlive the folder); per build key `mclab runs [KEY]`. `events.sqlite3` grows to gigabytes — query with `python -m mclab.event_log` or `scripts/analysis/*`, never read whole.
- **Long runs:** Run in the background and wait for exit notifications (no sleep/poll loops). Never stop a progressing run (check `progress.json` `updated_at` and the 5s stall rule).
- **Worktrees:** Do A/B work under `D:/mcb-wt/<name>`. Never `git stash` in `D:\mcb` (other sessions keep uncommitted work there). Tests write launch records to tmp (`tests/conftest.py`), not `results/launches`.
- **Killing processes:** by pid you started, never by name. `taskkill /IM java.exe` on Nov 30 took down the lab and arena servers and other agents' builds.
- **Doc precedence:** `docs/NAVIGATION.md` and `docs/ARCHITECTURE.md` describe the current design and override dated docs where they conflict. Update `docs/ROADMAP.md`, `docs/IMPLEMENTED.md`, and `docs/DECISIONS.md` / `docs/DECISION_MATRIX.md` when finishing items. Do not edit `Minecraft_AI_Technical_Handoff.md`.
- **Servers:** start play/arena servers and the dashboard detached (`Start-Process`); a server started from an agent shell dies with the session.
- **Merge, don't linger:** the repo is public on purpose. Land finished work green on `main` and push; leave nothing parked in worktrees or branches.

## Standing Rules (Marc)

- **Root cause, not safeguards:** fix the planner/body fault. No failure limits, bans or retry caps that strand the planner. Gravel is not a hazard.
- **Fail fast with a reason:** end after the 2nd identical failure and report the cause; never retry or wait forever. Loud caps are fine.
- **No blind live reruns:** diagnose from logs and change something before re-running.
- **No "flaky" verdicts:** a failed check is never written off as a flake or "pre-existing". Find the mechanism in the logs and fix it. A subagent that answers "pre-existing" or "flaky" gets the task sent back to find the cause and fix it.
- **Realistic play:** the bots play like a player (animals, eating, chests; the operator may `/give` shulkers; spawn near resources). No artificial difficulty. For behavior questions, answer "what would a player do?" instead of asking.
- **Java target:** bot logic moves to Java when touched; delete the Python copy, no fallbacks. Abilities are always on (never toggled per task or per test).
- **Python first for Java faults:** before debugging or designing a fix for any Java issue, look up how the old Python handled the same case and port that. Check both `1fcbf683` (Nov 3, before any Python was deleted) and the last tree before the file's deletion (`9b37a088^` build/gather/supply/companion jobs, `fb1f55fd^` goto/follow/defense, `18450385^` nav engine): Python both grew and was cut after Nov 3. Debug from scratch only when neither has it. Record the comparison in `docs/migration/FIX_PARITY_MATRIX_2026-12-07.md`.

## Subagents

- Brief them with exact paths, the one question, and the output shape and size. Don't ask them to "read the docs" or explore broadly.
- Cheapest model that fits: Haiku for search and summaries, Sonnet for builds and test fixes, Opus for design, final review and really big, deep tasks. Name models by the aliases `opus` / `sonnet` / `haiku` (they follow the newest release); the defaults (main `opus`, subagents `sonnet`) are in `.claude/settings.json`. Use the lean `mcb-worker` agent (`.claude/agents/`) by default.
- Every brief that may touch processes says: kill only pids you started. Start multi-hour live runs yourself; delegate only the analysis.

## On-Demand Docs (Read Before Deep Work)

| Topic | Path |
|---|---|
| **Architecture** (Java vs. Python, units and dependencies, contracts, bridge, stall rule, working in Java) | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| **Doc index, status, roadmap, verified behavior & decisions** | [docs/INDEX.md](docs/INDEX.md), [docs/STATUS.md](docs/STATUS.md), [docs/ROADMAP.md](docs/ROADMAP.md), [docs/IMPLEMENTED.md](docs/IMPLEMENTED.md), [docs/DECISION_MATRIX.md](docs/DECISION_MATRIX.md) |
| **Navigation: decisions, limits and how a walk runs** | [docs/NAVIGATION.md](docs/NAVIGATION.md) |
| **Companion: host, intents, API, chat, self-defence** | [docs/COMPANION.md](docs/COMPANION.md) |
| **Lab operations, UI & data retention** | [docs/LAB_OPERATIONS.md](docs/LAB_OPERATIONS.md), [docs/LAB_UI.md](docs/LAB_UI.md), [docs/DATA_RETENTION.md](docs/DATA_RETENTION.md) |
| **Java migration records** (what is left to port, fix parity matrix) | [docs/migration/README.md](docs/migration/README.md) |
| **Body ops & scaffolding** | [docs/BODY_ACTION_OPS.md](docs/BODY_ACTION_OPS.md), [docs/SCAFFOLDING.md](docs/SCAFFOLDING.md) |
| **Where the migration resumes** | [docs/migration/PLAN_2026-12-19.md](docs/migration/PLAN_2026-12-19.md) |
| **Building** (phases, crew, materials) **and gathering** (work pool, deposits, owner's rules) | [docs/BUILDING.md](docs/BUILDING.md), [docs/GATHERING.md](docs/GATHERING.md) |
| **Redstone devices** (drawings, trials, GameTests) | [docs/REDSTONE.md](docs/REDSTONE.md) |
| **Combat and arena** (who decides what, weapons, shields, escapes; arena runtime, layouts, teams) | [docs/COMBAT.md](docs/COMBAT.md), [docs/ARENA_RUNTIME.md](docs/ARENA_RUNTIME.md), [docs/ARENAS.md](docs/ARENAS.md), [docs/TEAM_COORDINATION.md](docs/TEAM_COORDINATION.md) |
| **Unit APIs** (signatures and contracts per `mcb-core` unit) | `mcb-core/<unit>/API.md` |
| **Companion MCP server** (`mclab.mcb_mcp`) | `.mcp.json` (`mcb-fleet`, play instance; needs the companion host up via `mcplay server start`). Per-bot `--claim-chat` variant in `.mcp.json.example`; skill `mcb-companion` |
