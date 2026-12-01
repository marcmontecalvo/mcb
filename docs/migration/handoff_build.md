# Build unit handoff (ROADMAP step 4: several bots, one house)

Branch `t3/java-build-unit-job`. Goal: 3 bodies finish in about a third of one-body time, under half at worst.
Work lives in `mcb-core/building` (package `com.vulpine.mcb.core.build`), job kind in `mcb-body`, driver `scripts/run-build.py`.

## Done
- `site/Fell.java` + `FellTest` (commit 7596cf1): public task, one body fells one tree whole. Brief item 5 done.
- Supply (09f6e88, green): `Stow(ledger, body, give)` stows named items; `SupplyLedger.stow(body, give)`. Additive only.
- WIP (03daeb7, not green):
  - `Assignment.java` (+`AssignmentTest`, 13): a cell is assigned whole, with every item it costs, to one body.
    Passes: owner carries -> owner fetches -> any body carries -> carries some + fetches -> handover. `load(id, ahead, fits)`.
  - `Regions.java` (+`RegionsTest`, 10): site columns cut into contiguous parts by recursive bisection; re-cut on
    member/phase change or when a body's part falls under 1/4 of its fair share.
  - `Supplies.java`: issues loads only when chests can fill them (slot fit), remembers futile loads per store state,
    re-looks at unopened/old chests (LOOK_AGAIN 200), crafts only once all chests are known, stows leftovers.
  - `Crew`/`Scout`/`Worker`/`BuildJob`/`Snapshot`/`WorkerStats`/`Edits`/`WayOut`/`LocalOrder` rewired to it;
    per-body stats now carry `fetches`, `empty_fetches`, `waits{reason->ticks}`, per-phase `phases{}`; `WorkProfile.java` new.
  - `mcb-body/.../BuildJobs.java` (job factory) registered in `BodyHub` next to `ScriptJob`. mcb-body build NOT re-checked.
  - `scripts/run-build.py` rewritten thin (1063 -> 442 lines): starts `job_start kind=build`, watches the snapshot,
    writes digest/progress. Flags: --bots --build --coal --dx --dz --from --inspect --margin --max-minutes --preview
    --preview-offset --resume --rotation --scaffolding --seed --show-markers --stage --start --supply --until.
    Helpers in new `src/mclab/build_lab.py` (+`tests/test_build_lab.py`). pytest on build tests: 64 passed.
    ruff: one E501 at `scripts/run-build.py:177`.
  - Tests: `SupplyCasesTest` (7), `HumanBuildTest`, `CellItemsTogetherTest` (both former `@Disabled` enabled).

## Failing now (`:building:test`: 268 run, 4 failed, 8 skipped)
1. `HumanBuildTest.theBoardAcceptsCorrectEditsAndRepairsWrongAndPreviouslyFinishedCells`: ends `site_blocked` at tick 103 with 1/20.
2. `BuildBenchTest.structureFromSiteReady`: 849/1227 after 120000 ticks (structure regression, body walking).
3. `BuildSimTest.oneAndThreeBodiesBuildTheSameHut` (line 74).
4. `SiteBenchTest.threeBodiesPrepareTheSiteInWellUnderHalfTheOneBodyTime`: 3 bodies 964 vs 1 body 1699 (needs < 850).
Fix 2 and 3 first: they are regressions from the rewiring; compare with 7596cf1 behaviour.

## Left of step 4, in order
1. Green the four tests above; check every snapshot key the tests read exists.
2. Stalled body stows its load before it is removed (`BuildJob.dropStalled`); waiting body woken by a ledger change, not a timer.
3. Stalled site cell raised again later; Fell used in the site phase; structure zones with stands/towers set early.
4. mcb-body: payload parsing, bounded snapshot, stage saves via `region_dump`; build mcb-body and its tests.
5. SimHuman scenarios: correct blocks ahead, wrong blocks, broken finished blocks, person in doorway, emptied chest.
6. Test equipment: SimReach/FaceBody/ClimbWalk allow drops from roofs; FaceBody pots take a plant (details bench needs it).
7. Equal-work benches site/structure/details x 1,2,3 bodies; list Python build modules now unused (companion `build` still uses them; do not delete).
8. Docs: `mcb-core/building/API.md`, `docs/BODY_ACTION_OPS.md`, `docs/migration/build_design.md`; merge main (fbe3d78).

## Design decisions and why
- Whole cells to one body: a pot and its plant split across bodies never got placed (measured).
- Readiness per body, not by ceil(need/members) shares: 4,569 idle body-ticks waited for items another body held.
- No load the chests cannot fill: 19 of 32 fetches came back empty under the 200-tick backoff.
- Contiguous site regions: site walking dominated 3-body time.
- No caps/bans/retry limits: a body standing 5 s without a declared wait is a fault to explain.

## Baseline bench (before rewiring; ticks for 1/2/3 bodies)
site 1704/1007/738 (2.31x); structure 10688/5598/3828 (2.79x; fetch 33%, walk 45-50%);
details stalled/blocked (one oak_slab short; sim walker cannot drop from roofs; sim pots take no plant).
Order-only upper bound for 3 hands: site 2.97x, structure 2.97x, details 2.66x.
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
