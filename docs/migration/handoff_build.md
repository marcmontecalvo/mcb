# Build unit handoff (ROADMAP step 4: several bots, one house)

Branch `t3/java-build-unit-job`, then `t3/java-build-unit-green`. Goal: 3 bodies finish in about a third of one-body time, under half at worst.
Work lives in `mcb-core/building` (package `com.vulpine.mcb.core.build`), job kind in `mcb-body`, driver `scripts/run-build.py`.

Continued on `t3/java-build-unit-green` (main merged in; main's Python driver is untouched, the Java driver is
`scripts/run-build-java.py`, whose header says it replaces the Python one once it is live-qualified).

## Done
- Fell, the named stow, whole-cell assignment, regions, supplies, job kind: as built in 7596cf1, 09f6e88, 03daeb7.
- The four red tests, each a cause and not a threshold:
  - structure bench stuck: a body dropped into an unfinished attic and nothing knew. `Egress`: a stand must have a way
    out, a body shut in climbs out by scaffolding, its column (`ScaffoldPlans.ways`) comes down last.
  - hut: a cell stayed one body's while idle bodies held the same items. Like-for-like trade (`Assignment.canTrade`).
  - site bench: a fill asked for the job-wide preferred filler from a chest while bodies held dirt. Held filler first.
  - `HumanBuildTest`: its ground ended inside the site margin, so `site_blocked` was right. Ground extended; the
    snapshot now lists the blocked cells with reasons (`site_blocked`, `site_blocked_count`).
- mcb-body `BuildJobs`: every bad field refused by name and reason; `scaffolds` in the snapshot bounded
  (`BuildJob.MAX_SCAFFOLDS`, `scaffolds_count`); `build_lab.checkpoint` saves stages through `region_dump` and refuses
  one whose scaffold list was cut. Not run on a live server.
- A body the stall rule stops leaves only when nothing of its load can be put away (`Worker.retired`); what it puts
  away covers cells set aside (`Crew.unbuilt`). An idle body decides again when `Crew.around` changes, at no set time.
- Cells set aside are all looked at again before the job is called blocked, if a block changed since
  (`BuildJob.raiseAgain`), in the site phase and after it.
- Site: one body fells one tree with `Fell` (`Felling` picks, `Feller` runs it as the worker's action, claim `tree:<base>`).
  A tree a body gives up is open to others and, log by log, to the pool, until a log of it is gone. Bodies without a
  tree cut ground away from the trees.
- Scaffolding: a target is settled per body and only until the world or the scaffolding stock changes (it was banned for
  good for everybody); a shut-in body lets go of a plan it cannot carry out; the job does not wait for a tower nobody will make.

No skipped tests. The 8 of `PhaseAccountTest` (site, structure, details, detailsCleanup, siteManyBodies, fastWalking,
detailsWithoutPots, orderOnly) are minutes-long measurements that write CSV, not gates, so they are tagged `bench`:
`:building:test` leaves them out. Run them with `mcb-core\gradlew.bat -p mcb-core :building:bench [-PbenchDir=<folder>]
[--tests "*PhaseAccountTest.orderOnly"]`; the tables go to `mcb-core/building/build/bench` unless `benchDir` is given.

## Left of step 4, in order
1. Re-run every bench on the new simulator before tuning anything; the old one's limits (below) decide its numbers.
2. Structure zones with stands and towers set early.
3. SimHuman scenarios: correct blocks ahead, wrong blocks, broken finished blocks, person in doorway, emptied chest.
4. Two bodies face to face in a doorway both stand still in the old simulator (`DETAILS_NO_POTS`, 2 bodies, tick 1743):
   check on the new one, whose bodies push; if it stays, an idle body must make way for a walking one.
5. A body marooned on the roof holding all the scaffolding keeps it from the others (structure, 3 bodies).
6. List the Python build modules now unused (the companion's `build` still uses them; do not delete).
7. Live: `job_start kind=build` end to end, then replace `scripts/run-build.py`.
8. Docs: `mcb-core/building/API.md`, `docs/BODY_ACTION_OPS.md`, `docs/migration/build_design.md`.

## Design decisions and why
- Whole cells to one body: a pot and its plant split across bodies never got placed (measured).
- Readiness per body, not by ceil(need/members) shares: 4,569 idle body-ticks waited for items another body held.
- No load the chests cannot fill: 19 of 32 fetches came back empty under the 200-tick backoff.
- Contiguous site regions: site walking dominated 3-body time.
- No caps/bans/retry limits: a body standing 5 s without a declared wait is a fault to explain.

## Bench (old simulator; ticks for 1/2/3 bodies)
- site: 1683/1029/748 (3 bodies 2.25x; 1704/1007/738 before the rewiring).
- structure until `structure_done`: 6599/6013/2492 (before: 10688/5598/3828). NOT equal work: the milestone ignores cells
  no stance reaches, and 1 body finishes the roof with scaffolding (0 structure cells left) while 3 bodies reach it with
  about 100 of 1227 cells set aside and never finish them here (no drops over 3 blocks: a body stays on the roof).
  2 bodies leave 9. Equal work has not been shown to be 2x.
- details+cleanup (cap 14000): blocked at 8409/9136/13740 with 4/5/21 PLACE left (pots take no plant, no roof drops).
  Without pots: 4408 / deadlock (Left 4) / 2848 ticks to the same 7 cells (1.55x). Two bodies: 3912 before the rewiring.
- The old simulator is being replaced: do not tune to these.
Command: `--tests "*SiteBenchTest" --tests "*BuildBenchTest"` with the Gradle line below (prints per-body walk/act/fetch/idle).

## Commands that work (PowerShell, repo root)
`$env:JAVA_HOME='D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1'; $env:GRADLE_USER_HOME='D:\mcb\runtime\gradle-cache'; & .\mcb-core\gradlew.bat -p mcb-core :building:test --tests "*X" --offline --console=plain`
Full `:building:test` takes about 17 minutes: run it in the background. Failure text: `mcb-core/building/build/test-results/test/TEST-*.xml`.
`rtk test uv run --locked pytest -q tests/test_build_lab.py tests/test_run_build_stages.py`

## Traps
- Never commit `mcb-body/logs/latest.log` (`git checkout --` it). Never write under `D:\mcb`; no bare `git stash`.
- Do not edit `mcb-core/sim`, nav/route/reach, `BreakTask.java`, `StepMotor.java`; goldens under `mcb-core/golden/` must not change.
- `BodyTicks` reads `Crew.work` by reflection: renaming that field breaks it.
- Tool output over 30 KB is cut; grep the XML results instead.

## For ROADMAP / IMPLEMENTED / DECISIONS (not edited here)
- ROADMAP step 4: Fell done; supply assignment and regions in progress; job kind registered but unverified live.
- IMPLEMENTED: `Fell`; `Stow` named give.
- DECISIONS: cells assigned whole with their items; loads only when fillable; contiguous site regions.
