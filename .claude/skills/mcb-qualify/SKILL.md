---
name: mcb-qualify
description: Use before any MCB live run, before a merge to main, after mod-install, or when asked whether a change is safe to run — picks the qualifier level (Q0–Q4) and the battery subset from the touched paths.
---

# MCB qualifier ladder

| Level | What | When | Cost |
|---|---|---|---|
| Q0 touched | `rtk err uv run --locked ruff check <files>` + `rtk test uv run --locked pytest -q tests/test_<module>*.py`; `npm --prefix ui run typecheck` if ui/ changed; `mcb-body/gradlew.bat -p mcb-body compileJava` if Java changed; `mcb-core/gradlew.bat -p mcb-core :<unit>:check` if mcb-core changed | every edit loop | 5–30 s |
| Q1 offline full | `rtk test uv run --locked pytest -q`, `rtk err uv run --locked ruff check .` and `rtk err uv run --locked ruff format --check .` on the whole repo (a drifted file anywhere fails it); `gradlew -p mcb-body build` if Java changed; `gradlew -p mcb-core check` if mcb-core changed; `npm --prefix ui run test` + `build` if ui changed | before ANY live run, before commit | 1–4 min |
| Q2 live baseline | battery subset (path map below) via `scripts/run-battery.py --only …` | fast subset before a run > ~15 min; full set before a merge, an overnight run, and after mod-install | 0.3–2 min per check, ~15–25 min all |
| Q3 targets | iron-xray, iron-mine, iron-raw, small-house, scaffold-challenges | these are the experiment, not a gate | ~15 min each |
| Q4 gate requalify | `mclab body qualify`, `mclab course reset-check`, `execution-check`, `docs/gates.json` hashes | scored/legacy admission after native changes | 10+ min |

Q2 command:
`uv run --locked python scripts/run-battery.py --out results/battery/qual-<short sha>/<stamp> --only <checks>`.
List the checks with `--list`. Restart the server between long Q2 sets: the lab refuses
bodies after 32 qualification spawns.

## Path map: touched paths → Q2 fast subset

- `mcb-body/**`, `mcb-core/**`, `companion_body.py`, `companion_session.py`, `jobs_client.py`, `bridge.py`
  → `hill-default hill-water hill-ladder wading wading-trapped scaffold` (the hill-* checks run `scripts/check-goto.py --only hill_walk hill_cut hill_place`,
  `hill_water`, `hill_ladder` (which also runs `hill_ladder_down`): one Java `goto` each)
- `gather_*` → `natural-ops animals` (iron-* are Q3)
- `mcb-core/gather/**`, `job_driver.py` → `gather-job-stone_pickaxe gather-job-deliver_chest gather-job-full_inventory gather-job-drop_op`
  (`scripts/check-gather-job.py --only <case>`; `gather-job-iron_pickaxe`, `-raw_iron`, `-raw_iron_blind`, `-raw_iron_two`, `-raw_iron_three`, `-oak_log_two` are Q3;
  `run-gather.py` changes need an `iron-*` case, also Q3)
- `build_*.py`, `multi_build*.py`, `scripts/run-build.py` → `scaffold site-fill` (small-house is Q3)
- `mcb-core/building/**`, `mcb-core/supply/**` → `scaffold site-fill` (small-house is Q3)
- `dashboard*`, `ui/**` → Q1 only
- `mcb-lab/**` → full Q2, plus Q4 if the evaluator or reset code changed
- docs only → nothing

Get the touched paths with `git diff --name-only origin/main...HEAD` plus `git status --short`.

## Rules

- Iterating on one subsystem: Q0 only.
- Q1 before every live run. It takes minutes, and about a third of check runs fail, so it
  isn't a formality.
- Mod change: `scripts/build-mod.ps1`, stop the server, `uv run --locked mclab mod-install`,
  start the server, then Q2. `runtime/mod-build.json` holds the installed source hash.
- If a run started without its Q2, label it **diagnostic** in reports. Don't cite it as
  evidence or compare it with a qualified run.
- Each RESULT line is PASS, FAIL or UNSURE. UNSURE is neither: report it as UNSURE. A
  near-goal `search cap: VIOLATION` is a bug.
- `uv run --locked mclab qual [--fast] [--only NAME ...] [--keep-all]` (or
  `scripts/qualify.ps1`) runs the whole battery and prints a PASS/FAIL/UNSURE table
  plus `QUAL: N PASS, M FAIL, K UNSURE`. It keeps the logs and run folders of failures
  and slow or suspicious passes (paths in the table and `summary.json`) and deletes clean
  passes. `--fast` skips the iron-*, small-house, scaffold-challenges and long gather-job-* experiments.
- Not built yet (design: `mcb-lab-tooling.md` §C): `mclab check --touched`.
