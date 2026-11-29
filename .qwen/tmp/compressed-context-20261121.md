# Compressed context — house-large build-travel (as of 2026-11-21)

Full narrative: [.qwen/tmp/neon-handoff-20261120.md](D:\mcb\.qwen\tmp\neon-handoff-20261120.md). This is the short version; verified facts marked ✓.

## Goal (unchanged)
Cut house-large (seed 31415926, 1227 blocks) from 3555 s baseline toward 10–15 min. Root-cause fixes only; never disable an ability to hide a symptom. No regressions.

## Where the work lives ✓
- Worktree `D:/mcb-wt/build-travel`, branch `fix/build-travel` (main is `bdd32d0`, PR #4 merged; nothing of this thread is on main yet).
- This thread's stacked commits: `a55dfa1` (pillar pre-check follows StepMotor exit contract; `terrain_step_refused` logging — killed the 733 silent refusals) → `5bb4812` (scaffold bridges straight/L/U, tower headroom, glazing order, `--show-markers` + live MARKERS toggle, 8 scaffold challenge courses) → `e029b74` (Neon review round 1 fixes) → `49defd6` (round-2 fixes: bridge-standing check, heartbeats, scaffold reach check, solid-only reserve, course restore, roof height).
- Best measured run: **51:28**, 1227/1227 (`20261120T141244368734Z`, on `5bb4812`+); before that 58:46 → structure phase 28:16→20:07, details regressed 13:46→24:27.
- Test state at `49defd6`: pytest 1942 ✓, ruff ✓, Java checks ✓, quick suite 10/10 ✓, challenges 6/7 (descend fails — no drop-scaffold-down-shaft move yet).

## Interrupted end of session ✓
- `--inspect` run on `49defd6` = `results/companion/20261120T175636584118Z`: **no summary.json**; progress.json stuck at `stage: inspection`. Timings never read. One `python.exe` (PID 78236) was alive at compress time — check whether that run's driver/server still holds the world at `127.0.0.1:25575` before assuming it's dead; if dead, finalize from events.sqlite3 or rerun.
- Last assistant turn (before quota) was digging into the descend drop-scaffold move / scaffold reach: grepped `native_driver.py` (pillar/downward/follow_step) and javap'd `AABB.clip` in the Minecraft 26.3 jar.

## Biggest remaining time buckets (from the 51:28 run digest)
1. ~1318 s long walks round walls — next-stance ranked by straight-line distance; rank by walking distance / inside-vs-outside floor instead.
2. Indoor leftovers (dirt/scaffolding) blocking indoor stances — the tree-climb/glaze-from-outside story; build-order cause fixed in `5bb4812`, clearing not yet implemented.
3. ~66 near-goal route-search cap hits — climbing-search problem; climb/reach-out courses reproduce it in ~5 s.
4. Slow scaffold descends (descend course failure).
5. Build decisions not logged.

## Open decisions / unresolved
- Scaffolding supply: chest holds exactly 64 for a 1227-block house — keep 1 stack or raise supply? **User never answered.**
- "staleguard test" prompt from the original handoff still unclarified; no stale-stance test exists in tests/.
- PR + merge to main only after the `49defd6` run is read clean. Docs (ROADMAP/IMPLEMENTED/SCAFFOLDING) kept current on-branch.

## Repro ✓
- `uv run --locked pytest` · `ruff check` (in worktree). Java: `set "JAVA_HOME=d:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1" && set "GRADLE_USER_HOME=d:\mcb\runtime\gradle-cache" && d:\mcb\mcb-body\gradlew.bat -p d:\mcb\mcb-body compileJava --offline` (same for mcb-lab).
- Server: `uv run --locked mclab server status/start`. Build: `uv run --locked python scripts/run-build.py --start -24 64 56 --supply --seed 31415926 --build tests/fixtures/schematics/house-large.build.json [--inspect]`. Challenges: `python scripts/check-scaffold-challenges.py [--subject human --player <name>]`.
- Mod rebuild needed after Java changes (server stop → install → start). `results/` and `runtime/` are gitignored — glob skips them; use absolute-path reads/PowerShell.
- Live-run hygiene: no new shell commands while a build run is live (console teardown kills it); on handover, check tasklist for stale run processes.
