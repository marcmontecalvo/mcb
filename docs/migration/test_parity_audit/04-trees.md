# 04-trees: tree felling (tests/test_tree_removal.py, current plus four tests removed in 1a971672)

Python files: tests/test_tree_removal.py, src/mclab/tree_removal.py | Java searched: mcb-core/trees (Fell, Trees, Tree, BreakSight, FellTest, TreesTest, FellSightSimTest), mcb-core/gather (FellTree, FellTreeTest, TreeUnitTargetsTest), mcb-core/building (Feller, Felling, SiteTasks, FellerToolTest, SiteJobTest), mcb-body BreakTask(+Test), nav NavOutcome | Tests audited: 24
Counts: COVERED 14, PARTIAL 6, MISSING-TEST 0, MISSING-BEHAVIOR 0, OBSOLETE 4, STILL-PYTHON 0, PLUMBING 0

(Verified by second pass: Q1 confirmed, see the through-a-log gap. Two further gaps below are not Python tests: the through-a-log stand and the pillar outside the trunk column. They are listed as gaps but not counted.)

## Specific questions

### Q1. fee4ad14: a walk to a tree may not break that tree's logs
- Python behavior contradicted: Python navigation (`goto_stance`/`walk_to`, including `_into_column`) was free to cut logs of the tree for headroom or a foothold, and `fell()` "just cut through". No current Python test asserts cutting through a log, so no test fails by contract. The one test in the opposite spirit is `test_fell_does_not_walk_into_a_log_it_could_not_break`. `test_tall_trunk_is_climbed_once_and_the_pillar_taken_down` is not contradicted: the Java climb is a reach walk over empty trunk cells, which log protection does not block (FellTest#aTallTreeIsClimbedByAReachWalkAndTheBodyComesDownByBreakingItsOwnPillar).
- Java when the only stand is through a log: `Fell.walkRules(left)` (Fell.java ~143) protects every standing log plus the caller's protected cells, so the navigator cannot plan through them. The walk fails (no_spot / unreachable). Fell tries each goal once (Reach, StandOn, Near(base,3); the `walked` set) and ends FAILED with `lastRefusal`, default "unreachable". In gather, FellTree passes the tree over for this step (FellTreeTest#aTreeThatCannotBeFelledIsPassedOverForThisStep); in building the crew gives it up.
- Tested: the rule itself (FellTest#walksNeverBreakALogOfTheTreeAndKeepTheCallersProtectedCells, FellTest#walksKeepToTheGivenRules) and the fail path with fake blocked walks (FellTest#aTreeNobodyCanReachFailsWithTheReasonAndSaysWhatIsLeft). NOT tested: a real scene where the only stand is through a log (FellTest uses `blockedWalks` fakes; FellSightSimTest has a stand available). No fallback exists, and the behavior is a deliberate choice, so the outcome is "tree skipped", not a stall. See gap "Through-a-log stand".

### Q2. Taking down a pillar placed outside the trunk column
- Premise is imprecise: Python `_climb` (tree_removal.py ~486-505) only pillared in the trunk column (`dig_to` (bx,.,bz)) and came down only while (x,z)==(bx,bz). Python tree_removal did not take down outside-column blocks either.
- Java: `Fell.pillarUnderfoot()` (Fell.java:265-270) breaks the block under the feet only if it is in `tree.trunk()`, not protected, and not tried from here. Tested by FellTest#aTallTreeIsClimbedByAReachWalkAndTheBodyComesDownByBreakingItsOwnPillar (dirt pillar in the column).
- Outside the column: NavOutcome documents `placed` footholds as cleaned up or adopted "by the job", but `.placed()` has no consumer in gather, trees or supply main (consumers: building Edits/WorkerStats/scaffold Cleanup/CleanupTasks, nav, route TerrainPlanner). So a foothold the navigator places on the way to a tree is left standing after gather fells it. No test. Latent, not a regression from Python. See gap "Pillar outside the trunk column".

## Gaps

### P2 Transient refusal (mob in the way, leaf break that times out) is not retried from the same stand
- Python: `test_a_mob_in_the_way_of_a_log_is_retried` (current): entity_in_way is retried once (2 break calls). `test_fell_retries_a_leaf_whose_first_break_failed` (current): a timeout on a covering leaf is retried.
- Java today: Fell records `refused[cell] = pose cell` (`triedHere`) and never re-sends the same cell from the same stand (Fell.java nextBreak ~191). The only retry for entity_in_way is the mod's 20-tick wait (mcb-body BreakTask.java:28,110; BreakTaskTest). After that Fell walks to another stand; if the same cell comes up again from it, it ends FAILED ("unreachable" or the refusal). A one-off timeout on a leaf excludes that leaf as a cover from this stand.
- Status: PARTIAL. Only permanent refusal is asserted (FellTest#aLogRefusedForEverIsTriedFromEachPlaceAndThenReported); no test of a refusal that clears.
- Verified: changed (P1 -> P2). `Fell.java:184` records `refused[target]=pose cell` and `:198` skips it from that stand, confirmed; `refused`/`walked` are cleared on the next successful break (`:174-175`), and a walk hindered by something else is retried (`:179-181`, 0847bec0). The cost is a tree passed over for this step, `rig.stop()` "missing" when it was the only one (FellTreeTest:242), not a stall. BreakTask.java:110 waits `ENTITY_WAIT_TICKS` before entity_in_way, confirmed.
- Proposed Java test: `trees/FellTest#aRefusalThatClearsIsTriedAgainFromTheSameStand` - first break of a log is refused entity_in_way (or timeout on a leaf cover), the next attempt succeeds; expect the whole tree to come down with no FAILED. Plus a decision on whether Fell should re-offer once per stand (the Python retry count was 2 total).

### P2 Through-a-log stand (fee4ad14), no real-scene test and no fallback
- Python: no direct test (Python cut through); nearest is `test_fell_does_not_walk_into_a_log_it_could_not_break`.
- Java today: Fell.java:143-147 `walkRules` protects standing logs; a stand reachable only through a log makes every walk fail and Fell ends FAILED; gather skips the tree this step (FellTreeTest#aTreeThatCannotBeFelledIsPassedOverForThisStep, generic "obstructed").
- Status: MISSING-TEST (behavior present). Not asserted: a real scene.
- Verified: confirmed behavior, changed P1 -> P2. Fell.java:143-147 `walkRules(left)` adds every standing log (`left`) to the protected set (fee4ad14); with no other route `nextWalk` (:131) returns null after each goal is in `walked`, and Fell ends FAILED with `lastRefusal` (the walk's last reason, default "unreachable", :61,183). It does not fell. Gather passes the tree over for this step; if it is the only tree the job ends "missing" (FellTreeTest:242 proves the pass-over with a refused break, not a failed walk, so the path is covered only indirectly). A fail with a reason, no stall.
- Proposed Java test: `trees/FellSightSimTest#aTreeWhoseOnlyStandIsThroughALogFailsWithoutBreakingItByWalking` - sim body with a log blocking the only approach; expect FAILED with a reason, no log broken by a walk, and no stall. A second test `gather/FellTreeTest#aTreeWithOnlyAThroughLogStandIsPassedOverAndTheRestStillGathered`.

### P2 Pillar or scaffold outside the trunk column is left standing
- Verified: confirmed (Fell.java:265-270 handles `tree.trunk()` cells only; `.placed()` has no gather/trees consumer).
- Python: not covered in tests; `_climb` dug in the trunk column only.
- Java today: Fell.java:265-270 handles trunk cells only; no `.placed()` consumer in gather/trees (see Q2).
- Status: MISSING-BEHAVIOR (latent; also absent in Python tree_removal). Should live in `gather/FellTree` (take down `NavOutcome.placed()` after the fell) or be adopted by a gather-level cleanup.
- Proposed Java test: `gather/FellTreeTest#aFootholdTheWalkPlacedOutsideTheTrunkIsTakenDownAfterTheFell` - walk places a block beside the tree; after DONE it is gone and the world has no placed blocks left.
- **Closed (#31, Dec 6).** Fixed in `trees/Fell` (shared by gather's FellTree and the build's Feller), not FellTree: walks report `Action.placed()`, and Fell takes down the blocks placed within 6 of the tree's logs after the last log, top first, walking once to each it cannot break from where it stands. Bridges farther out stay; protected cells are never broken; one it cannot take down is named by `Fell.leftStanding()` and the tree is still DONE. Tests: `trees/FellTest#aFootholdTheWalkPlacedOutsideTheTrunkIsTakenDownAfterTheFellTopFirst` and the three tests beside it.

### P3 Tool preference among axes
- Verified: confirmed (BreakTask.java:114-127 picks by destroy speed; FellerToolTest asserts axe vs none).
- Python: `test_best_axe_preference`. Java: the mod picks by destroy speed (BreakTask.java:114-127); core asserts only "axe vs none" (building FellerToolTest).
- Status: PARTIAL. Proposed: `body/BreakTaskTest#theFastestCarriedToolIsUsedForALog` - a stone and an iron axe carried; expect iron.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_tree_removal.py::test_best_axe_preference | current | pick the best axe by tier | PARTIAL | BreakTask.java:114-127; building FellerToolTest (axe vs hand) | tier order not asserted | P3 |
| tests/test_tree_removal.py::test_tree_detection | current | find the tree around a log | COVERED | TreesTest#findsTheTreeAroundASearchedLog |  |  |
| tests/test_tree_removal.py::test_clear_trees_in_footprint | current | trees in the footprint are cleared | COVERED | TreesTest#treesInTheWayNeedALogOrLeafInTheFootprintOrARootInItsColumns; SiteJobTest#twoBodiesClearTwoTreesFillAHoleAndTheSiteIsReady |  |  |
| tests/test_tree_removal.py::test_tree_feller_clears_leaves_on_no_line_of_sight | current | the leaf covering a log is cut | COVERED | FellTest#theLeafOnTheWayToAHiddenLogIsCut...; FellSightSimTest |  |  |
| tests/test_tree_removal.py::test_tree_removal_ignores_placed_template_blocks | current | template logs are not a tree | COVERED | TreesTest#keptLogsAreNeverATree; SiteTasks.java standsAsWanted |  |  |
| tests/test_tree_removal.py::test_unreachable_log_gives_up_without_a_break_retry_loop | current | no break retry loop | COVERED | FellSightSimTest (no refusals); FellTest#aLogRefusedForEverIsTriedFromEachPlaceAndThenReported | Java never probes a refused break |  |
| tests/test_tree_removal.py::test_fell_does_not_walk_into_a_log_it_could_not_break | current | a walk never cuts a log | COVERED | FellTest#walksNeverBreakALogOfTheTreeAndKeepTheCallersProtectedCells | fee4ad14; see Q1 |  |
| tests/test_tree_removal.py::test_fell_breaks_the_base_first_then_the_column_from_inside_the_trunk | current | base first, then the column from inside | COVERED | FellTest#logsOutOfReachAreBrokenFromTheTrunksOwnColumn; #walksBesideTheTrunkAndBreaksItBottomUp |  |  |
| tests/test_tree_removal.py::test_fell_breaks_the_vine_the_body_names_then_the_log | current | vine the body names is cut | PARTIAL | FellTest#theLeafOnTheWay... | sight picks the soft block; body naming not used | P3 |
| tests/test_tree_removal.py::test_fell_does_not_break_a_hard_occluder | current | chest stays | COVERED | FellTest#aHiddenLogDoesNotStopTheOnesAboveItAndWhatIsNotSoftIsNotCut |  |  |
| tests/test_tree_removal.py::test_three_trees_in_a_row_are_felled_nearest_first | current | nearest first | PARTIAL | TreesTest#fellingGoesNearestFirstTiesByBase; SiteJobTest#treesGoFirstAndEachIsFelledWhole | ordering level only | P3 |
| tests/test_tree_removal.py::test_tall_trunk_is_climbed_once_and_the_pillar_taken_down | current | climb once, pillar down | COVERED | FellTest#aTallTreeIsClimbedByAReachWalkAndTheBodyComesDownByBreakingItsOwnPillar | trunk column only; see Q2 |  |
| tests/test_tree_removal.py::test_trees_rooted_outside_the_footprint_are_left_alone | current | outside tree not touched | PARTIAL | TreesTest#treesInTheWay... far-tree assertion |  | P3 |
| tests/test_tree_removal.py::test_a_tree_rooted_outside_with_a_leaf_in_the_footprint_is_felled_whole | current | whole tree is felled | COVERED | TreesTest#treesInTheWay... first assertion; SiteTasks.java:178-181 |  |  |
| tests/test_tree_removal.py::test_fell_breaks_the_leaf_hiding_a_log_and_takes_every_log | current | leaf cut, every log taken | COVERED | FellSightSimTest#logsBehindLeavesAreNeverProbedTheLeafInTheWayIsCutFirst |  |  |
| tests/test_tree_removal.py::test_fell_retries_a_leaf_whose_first_break_failed | current | timed-out leaf retried | PARTIAL | Fell.java nextBreak `refused`/`triedHere` | no retry from the same stand; untested | P2 |
| tests/test_tree_removal.py::test_a_leafless_trunk_is_a_tree_only_when_asked | current | leafless trunk by flag | COVERED | TreesTest#aLogStandWithNoCanopyIsABuildUnlessLeafless; FellTreeTest#aLeaflessColumnIsMinedOutWhenDepositsAreFinished |  |  |
| tests/test_tree_removal.py::test_a_mob_in_the_way_of_a_log_is_retried | current | entity_in_way retried | PARTIAL | BreakTask.java:28,110 (20-tick wait); BreakTaskTest | Fell does not retry; only permanent refusal tested | P2 |
| tests/test_tree_removal.py::test_diagonal_trunk_found_from_upper_branch_anchors_on_ground_base | current | diagonal trunk anchors on base | COVERED | TreesTest#aDiagonalTrunkReanchorsOnItsLowestLog |  |  |
| tests/test_tree_removal.py::test_fell_tries_at_most_one_walk_when_no_stance_succeeds | current | one walk per goal | COVERED | FellTest#aTreeNobodyCanReachFailsWithTheReasonAndSaysWhatIsLeft; #aWalkThatMadeNoProgressIsStillNotMadeAgain | `walked` set |  |
| removed 1a971672 test_tree_feller_algorithm_standard_tree | removed 1a971672 | upper logs first, base last, axe passed | OBSOLETE | 1a971672 rewrite breaks the base first; tool part: FellTest#eachCellIsBrokenWithTheToolItsOwnerNames; 1a971672 "tree felling rewrite" (commit citation checked) | old order replaced on purpose |  |
| removed 1a971672 test_tree_feller_branching_tree | removed 1a971672 | branch felled, base last | OBSOLETE | same rewrite; TreesTest#logsAreFelledLowestFirstBranchesIncluded; 1a971672 "tree felling rewrite" (commit citation checked) | order dropped, branch felling kept |  |
| removed 1a971672 test_tree_feller_carves_corridor_through_leaves | removed 1a971672 | leaves in the approach path cut | OBSOLETE | 1a971672; FellTest#aLeafThatIsNotOnAnyLineToTheLogIsLeftStanding; 1a971672 "tree felling rewrite" (commit citation checked) | only soft on a line to a log is cut |  |
| removed 1a971672 test_tree_feller_protects_log1_if_upper_logs_remain | removed 1a971672 | base kept while upper logs stand | OBSOLETE | 1a971672; 1a971672 "tree felling rewrite" (commit citation checked) | base-first by design |  |

## Verification
Checked by: second pass. Gaps checked: 4 (confirmed 2, changed 2, refuted 0). COVERED rows checked: 14 (wrong: 0; every cited Java test name exists). OBSOLETE rows checked: 4 (reclassified: 0; all cite 1a971672, the tree felling rewrite commit). STILL-PYTHON reclassified: 0. Names fixed: 24. Changes: test_fell_retries_a_leaf_whose_first_break_failed P1 -> P2 and test_a_mob_in_the_way_of_a_log_is_retried P1 -> P2: the cost is one tree skipped for this step, not a stall or stranded run; Through-a-log stand gap P1 -> P2: Java fails with a reason (not fells), tree skipped, no stall.
