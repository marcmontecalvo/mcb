# Build unit handoff (ROADMAP step 4: several bots, one house)

Branch `t3/build-unit-finishes` (after `t3/java-build-unit-job` and `t3/java-build-unit-green`; main merged in up to
`917ccef`). Goal: 3 bodies finish in about a third of one-body time, under half at worst.
Work lives in `mcb-core/building` (package `com.vulpine.mcb.core.build`), job kind in `mcb-body`. The Java driver is
`scripts/run-build-java.py`; it replaces the Python `scripts/run-build.py` once it is live-qualified. What the job does
is in `mcb-core/building/API.md`; the simulator it is benched on, in `docs/migration/handoff_sim.md`.

## Done before this branch
- Fell, the named stow, whole-cell assignment, regions, supplies, job kind (7596cf1, 09f6e88, 03daeb7).
- Egress (a body shut in climbs out by its own column), like-for-like trade (`Assignment.canTrade`), held filler first,
  `site_blocked` with reasons, mcb-body `BuildJobs` field checks and bounded `scaffolds`, `build_lab.checkpoint` stages,
  `Worker.retired`, `BuildJob.raiseAgain`, one body per tree (`Felling`/`Feller`, claim `tree:<base>`), scaffolding
  targets settled per body only until the world or stock changes.

## Done on this branch (`f8bc59c..3aba69d`)
- `f8bc59c` sim: placing a bed's foot or a tall flower's lower half puts in its other half, as a door's (`BodyOps`).
- `a416443` no cell of house-large without a stand: `Walks` (reach) says whether a walk leads to a spot once given
  scaffolding stands; scaffolding only where a body gets to; a column at the edge of a floor no walk reaches; a temporary
  block for a cell that lacks a face (`PropWork`); a DOWN tower for a scaffold no stand reaches; a door is a way out;
  a walk's footholds are the job's; `job_shortfall` for scaffolding and temporary blocks. Test `HardCellsTest`.
- `ae168a1` reach: the flood and `WalkBack` drop through no block and sink out of no hanging scaffold's plate (golden
  cases that differ are re-expressed with and without the rules, `PythonWalk`).
- `6469d47` `structure_done` means every structure cell is in: the phase ends once no structure cell is open; while a
  tower is to come bodies keep off details, doors and passing scaffolds; a scaffold no tower needs goes up only when the
  stock covers its whole column. Test `StructureDoneTest`.
- `01e35dd` a body that already carries things for later loads no more of them (`Assignment`, `Supplies`).
- `ec425b1` perf: `Cell`, `RoutePlanner.key` and `Node` hash mixed; `BlockState` caches parses; virtual-cell worlds share
  the plain world's reads. Same ticks; structure wall 16.4/26.4/36.5 s -> 7.0/13.5/19.7 (commit message).
- `32f0174` reach: a step up needs head room over the take-off (`RoutePlanner` asked, the flood did not); no standing in
  a closed door's upper half; `Batch.walk`.
- `861653f` route: no fall through the plate of a hanging scaffold (`RoutePlanner`). Review it against the merged
  scaffold-route work when this branch merges.
- `4ebf4a7` a group's spots are searched with the group's blocks in (`StandPlan`); a walk another body's block cut off
  is dropped when cut (`Worker.walkCutOff`), not after the planner's full search.
- `34d952c` details are not held by the layer rule (`PlaceRules`, `PlaceStatus`).
- `2127b58` `Openings`: a cell shut in on every side gets one neighbour taken out, put in, the neighbour put back.
  `LiveNoStandTest` (1 and 3 bodies) on stage `house-large-live_no_stand.json.gz` from live run 20261201T065619414437Z.
- `3aba69d` (wip) `Crew.structureTowerToCome` counts only structure targets (`ScaffoldPlans.building(Predicate)`,
  `Openings.live(Predicate)`): a detail's temporary block held the structure phase. `Crew.work` lets
  `scaffolding.tasks` drop finished plans before the pool is built (it cached a stale pool). Bench tests split: the
  as-saved details run (one slab short) for 1-2 bodies, `detailsFromStructureDoneWithThreeBodies` alone, 180 s wall limit
  per run; details+cleanup must end `done`. New `HardCellsTest.whatTheStructureIsShortOfHoldsUpNoDetail`.

## Left, in order
1. **Red: `BuildBenchTest.detailsFromStructureDoneWithThreeBodies`** (three bodies, one slab short). It hits the 180 s
   wall limit at tick 607 with 1,147 of 1,227 cells (commit message; `MAX_TICKS` is 120,000, so it reads as a hang).
   Not an endless loop: `runtime/bench/hang.txt` (gitignored, 14 stacks 10 s apart) has every stack in
   `Worker.away` > `Scout.next` > `Scout.spot` > `ReachWork.spots`. Reported: ticks 399 -> 571 in 130 s; body b0 fails
   a walk `unreachable` about once a tick (60 -> 212), picks a new stand each time, places nothing; b1, b2 keep one walk.
   Guess, unproven: the flood calls the stands walkable and the route planner refuses each from b0's pose. Next: b0's
   pose and nav reasons from tick 400; `crew.reach().ways(feet)` against the planner there; `wayOut.marooned`; whether
   it predates `3aba69d`. A root cause to find, not a cap to add.
2. Not run on `3aba69d`: coverage, full `mcb-core` and `mcb-body` builds. Reported: every other `:building` test passes
   (294 run, 1 failed, 8 skipped).
3. Live: none of this branch has run on a server. `job_start kind=build` end to end, then replace `scripts/run-build.py`.
4. Scaling, after item 1 (reported): structure, 3 bodies take 56% of one; walking dominates. Details, 3 bodies (3,540)
   slower than 2 (2,564); floods 1,588 against 117, ways 10,745 against 472. May share item 1's cause (guess).
5. Structure zones with stands and towers set early.
6. SimHuman scenarios: correct blocks ahead, wrong blocks, broken finished blocks, person in doorway, emptied chest.
7. List the Python build modules now unused (the companion's `build` still uses them; do not delete).
8. Docs: `docs/BODY_ACTION_OPS.md`, `docs/migration/build_design.md` (`API.md` is current as of `3aba69d`).
The doorway deadlock and the body marooned on the roof are gone on the new simulator (`handoff_sim.md`).

## Design decisions and why
- Whole cells to one body: a pot and its plant split across bodies never got placed (measured).
- Readiness per body, not by ceil(need/members) shares: 4,569 idle body-ticks waited for items another body held.
- No load the chests cannot fill: 19 of 32 fetches came back empty under the 200-tick backoff.
- Contiguous site regions: site walking dominated 3-body time.
- No caps/bans/retry limits: a body standing 5 s without a declared wait is a fault to explain.
- `structure_done` = every structure cell is in; cells only set aside no longer count as done (`6469d47`).
- A cell no stand reaches is made reachable, in order: a tower, bridge or edge column; a temporary block; a DOWN tower;
  a body's own way-out column; last, `Openings` takes one plain neighbour out, one at a time. Never left undone.
- The layer rule orders walls and floors only; details wait only on the structure and what they stand or hang on.
- Reach's flood agrees with `RoutePlanner` (head room, doors, hanging plates, no drop through blocks): a stand the flood
  offers that no route reaches sends a body on a walk that cannot succeed.
- The structure phase waits only for towers and openings of structure cells.

## Bench at `2127b58` (new simulator; ticks for 1/2/3 bodies; reported, not re-run here)
- structure until `structure_done`: 10,053 / 6,473 / 5,581, nothing left (new sim before this branch: 13,379 / 8,558 / 5,432).
- details + cleanup, slab given: 4,598 / 2,564 / 3,540, all 4,410 cells, 0 scaffolds left.
- At `3aba69d` (reported): details as saved, 2 bodies end `blocked` at 4,158 with the slab and two doors left (right);
  3 bodies: item 1.
Command: `--tests "*BuildBenchTest"` with the Gradle line below; `*SiteBenchTest` for site. 8 `PhaseAccountTest` cases
run only with `MCB_BUILD_BENCH` set: measurements that write CSV, not gates.

## Commands that work (PowerShell, worktree root)
`$env:JAVA_HOME='D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1'; $env:GRADLE_USER_HOME='D:\mcb\runtime\gradle-cache'; & .\mcb-core\gradlew.bat -p mcb-core :building:test --rerun --offline --console=plain --tests "*X"`
Patterns: `*BuildBenchTest.detailsFromStructureDoneWithThreeBodies` (red), `*HardCellsTest`, `*LiveNoStandTest`,
`*BuildBenchTest.structureFromSiteReady`, `*BuildBenchTest.detailsAndCleanupWithTheMissingSlab`.
Run full `:building:test` in the background. Failure text: `mcb-core/building/build/test-results/test/TEST-*.xml`.
`mcb-body` needs `fabric-carpet-26.3+v260915.jar` in `runtime/downloads`.
`rtk test uv run --locked pytest -q tests/test_build_lab.py tests/test_run_build_stages.py`

## Traps
- Never commit `mcb-body/logs/latest.log` (`git checkout --` it). Never write under `D:\mcb`; never `git stash`.
- Commit with `git commit -F <file>` (the rtk hook mangles multi-line `-m`). Kill only pids you started.
- This branch changed sim, reach and route (`BodyOps`, `WalkFlood`, `WalkBack`, `ReachWorld`, `RoutePlanner`), each
  with its own test; goldens under `mcb-core/golden/` did not change and must not.
- `BodyTicks` (test) reads `Crew.work` by reflection: renaming that field breaks it.
- The 3-body red test runs to its 180 s wall limit: take thread stacks before calling a slow run a hang.
- Tool output over 30 KB is cut; grep the XML results instead.

## For ROADMAP / IMPLEMENTED / DECISIONS (not edited here)
- ROADMAP step 4: every house-large cell reachable in the simulator; one 3-body case red; no live check.
- IMPLEMENTED: `Fell`; `Stow` named give; `PropWork`, `Openings`, `Walks`; `structure_done` as every structure cell.
- DECISIONS: cells assigned whole with their items; loads only when fillable; contiguous site regions; the order of
  ways to reach a cell above; flood and route planner agree.
