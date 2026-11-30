---
name: mcb-planner-ab
description: Use when comparing two MCB planner, motor or cost variants (two commits, branches or flag settings) — offline Java planner and navigator fixtures first, then a same-seed live A/B — and when judging whether a planner change made routes better or worse.
---

# Planner / motor A/B

Java plans and Python asks: the production planner is `mcb-core/route` (`RoutePlanner.java`,
`TerrainPlanner.java`), driven by the navigator in `mcb-core/nav`. A/B work compares Java
variants. There is no Python planner to compare with.

## Setup: one worktree per arm

```powershell
git -C D:/mcb worktree add D:/mcb-wt/ab-base origin/main
git -C D:/mcb worktree add D:/mcb-wt/ab-change <branch>
```

- **Never `git stash` in `D:\mcb`.** Other sessions keep uncommitted work there.
- Each arm is pinned to a commit. Record `git rev-parse --short HEAD` per arm, and for live
  arms the installed source hash in `runtime/mod-build.json`.

## 1. Offline first (no server needed)

Pick the decision that motivated the change: a run folder, its start and goal, and how the
search went. Find them with skill `mcb-log-query` (`event_log show --type plan_accepted`,
`python -m mclab.search_caps <run>`). The navigator plans on the live world inside each
`goto` walk and no recorded log holds that world, so an old run cannot be replayed block
for block: rebuild the shape that mattered as a fixture.

- Write the terrain as a case next to the existing ones and run it in **both** arms:
  planner routes in `mcb-body/src/verification/.../RoutePlannerTest.java`
  (`mcb-body/gradlew.bat -p mcb-body verifyRoutePlanner`), whole walks (plan, follow,
  replan, edits) in `mcb-core/nav/src/test/.../Navigator*Test.java`
  (`mcb-core/gradlew.bat -p mcb-core :nav:test`).
- Several bodies at once: `mcb-core/gradlew.bat -p mcb-core :sim:bench
  --args="clear-far 1,2,3 --json"`.
- Reference outputs that must not move are the goldens under `mcb-core/golden/`
  (`mcb-core/gradlew.bat -p mcb-core check` replays them). A changed golden is a finding to
  explain, not a file to refresh.
- Compare: found/not found, route length, tick cost, nodes expanded, ms searched, edit
  count. Use several decisions, including the one that motivated the change and at least
  two unrelated ones as regression guards.

## 2. Live A/B (only if offline looks right)

1. Q1 in each worktree (skill `mcb-qualify`).
2. Arm A: `scripts/build-mod.ps1`, stop the server, `uv run --locked mclab mod-install`,
   start the server, run the Q2 subset for the touched paths, then the target scenario.
3. Arm B: the same steps from the other worktree. Run arms **one after the other**, never
   at the same time: there is one server and one arena.
4. Same scenario, seed and start for both arms (e.g. a battery `--only` list, or
   `run-build.py --start … --seed …`). Run each arm at least as many times as the noise
   needs. One run each is an anecdote.
5. Compare with `mclab runs <key> --last N` and the digests: outcome, duration, stalls,
   replans, search caps (`python -m mclab.search_caps RUN`), idle gaps.

## Rules

- Don't pool earlier configurations into a new denominator. Count only runs of this
  arm's exact commit and mod hash.
- If a run started without its Q2, it is diagnostic and doesn't count.
- After native changes, legacy scored admission needs source-bound requalification
  (Q4: `mclab body qualify`, `docs/gates.json`).
- Reinstall arm A's mod before you return the lab to main. Leave the server running the
  main build.
- Report a table per arm (commit, mod hash, n, pass/fail/unsure, median duration, stalls),
  then a verdict and its confidence. Cite the run ids in `docs/` if the result matters:
  cited runs keep their raw logs.
