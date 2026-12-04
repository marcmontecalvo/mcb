# 11-site-scaffold: site preparation, scaffolding, temporary blocks, scaffold challenge/course fixtures, shut-in fixture

Python files: tests/test_site_prep.py, test_scaffolding.py, test_temporary_blocks.py, test_scaffold_challenges.py, test_scaffold_course.py, test_shut_in_fixture.py (+ removed tests) | Java searched: mcb-core/building (SiteTasks, site/*, Deferrals, Worker, Scaffold*, scaffold/*, Egress, BreakOut*, ShutIn), mcb-core/base StallWatch, mcb-core/golden/{site,scaffold}, mcb-lab | Tests audited: 103
Counts: COVERED 33, PARTIAL 29, MISSING-TEST 1, MISSING-BEHAVIOR 4, OBSOLETE 2, STILL-PYTHON 29, PLUMBING 5

Abbreviations. B = mcb-core/building/src/test/java/com/vulpine/mcb/core/build. SJ = B/SiteJobTest.java, ST = B/SiteTasksTest.java, SP = B/site/SitePlanTest.java, FG = B/site/FillGoldenTest.java, PG = B/site/PlanSiteGoldenTest.java (golden/site/plan_site.json.gz, 47 cases), SAG = B/site/SiteAreaGoldenTest.java, SW = mcb-core/base/src/test/java/com/vulpine/mcb/core/job/StallWatchTest.java. Line numbers are the method signature line. Note: golden/site/prepare_site.json (10 end-to-end cases: protected_chest, insufficient_fill, unknown_terrain, forbidden_edit, fill_grows_outward, early_no_stance_retried, skipped_fill_retried_bottom_up, leaf_in_house_cell ...) is NOT read by any Java test (grep of "prepare_site" in all Java finds only the SiteTasks.java:31 javadoc and golden/README.md:55). The Python end-to-end site outcomes therefore have no replayed Java counterpart; only plan_site, round_plan, fill_*, hill_dirt, site_area goldens are replayed.

## The three known Dec 3 Java gaps

(a) Wrong-tool site break retried forever: CONFIRMED in Java, and no Python test covered it either (Python: a failing break is skipped after MAX_TRIES and the final audit in prepare_site, site_prep.py:424-441, ends the site "blocked" with "unfinished site edit", so Python did end; no test asserted a tool-less break). Java: mcb-body BreakTask.java:63 throws Fail("wrong_tool"); the building unit has no "wrong_tool" or tool-needed handling at all (grep of mcb-core/building/src: no match). Deferrals.failed (Deferrals.java:52) sets a cell aside after 2 failures with a backoff that doubles to a 3200 tick cap (Deferrals.java:23-25,57) and active() drops the expired deferral (Deferrals.java:107-110), so the cell comes back forever. The site audit reports a set-aside cell as not ready (ST#aSetAsideCellKeepsTheSiteFromBeingReady:197), so nothing ends the job with a stated reason. StallWatch does not help: it is checked after working ops, not while a body waits for a deferral to expire.
(b) Protected cell or container in the margin ends site_blocked at once: CONFIRMED. SitePlan.plan marks protected cells and any ident mentioning a container as blocked "protected" (site/SitePlan.java), SiteTasks.audit returns Stop.BLOCKED whenever blocked is non-empty (SiteTasks.java:134), BuildJob.java:367 turns it into "site_blocked". Python test_protected_cells_survive_and_are_reported asserted exactly the same outcome (site_not_ready, blocked, "protected"), so Python tests did not cover a wait or retry; this is a design shortfall in both, not a lost behavior. Java covers the plan level via golden case protected_chest/chest_unprotected; the job-level stop is untested for protected (SJ#aCellNoBodyCanReachEndsTheSiteBlocked:212 uses an unreachable stone cell).
(c) Scaffold course leg "7 take down" fails because pickup is unported: CONFIRMED by docs/migration/HANDOFF_2026-12-02.md:56. The Python test that holds the leg-7 rule is tests/test_scaffold_course.py::test_edit_problems (lab verdict code, STILL-PYTHON). Java Cleanup.actions (scaffold/Cleanup.java:23) breaks only the roots; no Java code in mcb-core/building collects the dropped scaffolding (no pickup/collect in Scaffolder, CleanupTasks, Cleanup).

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first

### P1 A site break that needs a tool no body carries is retried forever (known gap a)
- Verified: confirmed (a wrong_tool deferral is not NO_STANCE, so Deferrals.onlyNoStance:132 is false while it is live and the BuildJob.java:363 site-ends condition never fires; every expiry brings the cell back).
- Python: no test. Nearest: `tests/test_site_prep.py::test_forbidden_edit_is_reported_blocked` (current) and removed `test_fill_movement_without_edits_is_bounded_and_retains_stance_failures` (7e95a6d7): failed cells end up in the final audit as blocked.
- Java today: see (a) above. Deferrals.java:52-60,107-110 retry with backoff and never give a reason.
- Status: MISSING-BEHAVIOR (nothing in mcb-core/building names or counts wrong_tool or ends the site on it).
- Proposed Java test: `building/SiteJobTest#aSiteBreakNoBodyHasTheToolForEndsTheSiteBlockedWithTheReason` - an obsidian block in the footprint, two bodies with no pickaxe: the job ends FAILED, stop site_blocked, the snapshot names the cell with reason wrong_tool, within a bounded number of ticks.

### P2 A stalled fill cell is given up, not fatal (current test_stalled_fill_cell_is_given_up_not_fatal)
- Verified: changed (P1 -> P2: traced StallWatch.check:95-164 through Worker.judgeOp:700-707. One STALL does not end a worker; a stop reason needs 3 stalls on the same op@target, 4 failed WALK stalls at one cell, or 30 s dead. An edit failing on one cell is set aside by Deferrals after TRIES=2 failures, before a 3-streak forms, and edit stalls never count toward the spot trap. Any successful op resets both counters. This is the same trapped rule Python applies, so the body goes on to other cells; only a body whose walks all fail ends, as SW:170 and BuildJobTest#stalledWorkerLeavesAndAnotherFinishes:200 cover. Remaining gap is only the missing job-level assertion.)
- Python: `tests/test_site_prep.py::test_stalled_fill_cell_is_given_up_not_fatal` (current): a StallError on one fill cell records it skipped and moves on; only more than MAX_CELL_STALLS stalls re-raise (site_prep.py:501-513).
- Java today: Worker.java:701-704 ends the WORKER (stopReason, "stalled") on a STALL/STOP verdict; BuildJob.java:285-291 drops it and the job is FAILED when the last worker stalls out (BuildJob.java:361). No Java site test makes a fill cell stall and asserts that the body goes on to other cells. The per-cell give-up (Deferrals) happens on failures, not on a StallWatch stall. A stall on one cell does not end a worker that has other cells (traced, see Verified).
- Status: PARTIAL (the stall rule itself is covered by SW; the site-level "give up the cell, go on" is not asserted).
- Proposed Java test: `building/SiteJobTest#aFillCellABodyStallsOnIsSetAsideAndTheRestIsFilled` - one fill cell whose placement never succeeds (walk stalls past 5 s), other cells fillable: the body sets the cell aside, fills the rest, the cell is deferred after 2 failures and the rest is filled; the worker is not stopped stalled, and the site ends site_blocked naming that cell once nothing else is left.

### P2 Temporary blocks: Java scaffolds with scaffolding only (3 tests, test_temporary_blocks.py)
- Verified: confirmed (grep of building main for eligible/spare/temporar finds only Assignment.canSpare:115 and BreakOut spares, which are material and break-out spares, not the temporary-block order; no Java unit replaces temporary_blocks.py; the future unit is the build unit's scaffold/ScaffoldPlans).
- Python: `test_only_plain_blocks_that_come_back_as_themselves_are_temporaries`, `test_scaffolding_then_dirt_then_cobblestone_then_the_most_spare`, `test_the_builds_own_blocks_are_not_spare` (current): which held blocks may be put down to climb or bridge, their order, and what is spare after the build's own bill.
- Java today: `ScaffoldPlans.ITEM = ItemIds.SCAFFOLDING` (ScaffoldPlans.java:27) is the only item a plan places; there is no eligibility, order or spare computation (grep of building main for eligible/spare/temporary finds none for this). A body without scaffolding asks for it (B/HardCellsTest#withoutATemporaryBlockTheJobAsksForOne, #aJobBlockedForScaffoldingSaysHowMuch:103; ScaffoldingTest#aBodyWithoutScaffoldingDoesNotRuleTheTowerOutForOneThatHasIt:83) and stops need_materials if none. docs/migration/py_inventory.md:167 lists temporary_blocks.py as PORT-BUILD; no decision drops it. A body that holds dirt or cobblestone but no scaffolding stalls where Python would build a pillar.
- Status: MISSING-BEHAVIOR.
- Proposed Java test: `building/ScaffoldingTest#aBodyWithOnlyDirtAndCobblestoneBuildsTheTowerFromDirtFirst` and `building/scaffold/TemporaryBlocksTest#eligibleOrderAndSpareMatchThePythonModel` (recorded rows from tests/test_temporary_blocks.py: eligible set, order scaffolding, dirt, cobblestone, then most spare, build bill subtracted).

### P2 Site stop reasons at job level (protected / unknown / need_materials)
- Verified: confirmed (SiteTasks.audit and BuildJob.siteEnds:363-368 give site_blocked/site_unknown; the cited ST tests assert the audit only, golden prepare_site is read by no Java test).
- Python: `test_protected_cells_survive_and_are_reported`, `test_insufficient_fill_is_not_success`, `test_unknown_terrain_is_not_success` (current): the site report stops blocked / need_materials / unknown, cells named.
- Java today: SiteTasks.audit (SiteTasks.java:134) and BuildJob.java:367 produce site_blocked / site_unknown; need_materials comes from the supply layer (a stop string built in building main, line 91). Plan-level cases are replayed by PG (protected_chest, unknown_cell); ST#anUnloadedCellMakesTheAuditUnknown:206 and ST#theAuditReportsBlockedForACellNoOneMayEdit:188 assert the audit. Not asserted at job level: stop site_blocked with reason "protected" for a chest in the margin; stop site_unknown for an unloaded cell; stop need_materials when fill is nowhere (golden prepare_site is not replayed).
- Status: PARTIAL.
- Proposed Java test: `building/SiteJobTest#aChestInTheMarginEndsTheSiteBlockedAsProtected`, `#anUnloadedCellEndsTheSiteUnknown`, `#noFillAnywhereEndsTheSiteNeedingMaterials`.

### P2 Low leaves over a fill column cleared before the fill (test_leaf_in_future_house_cell_is_cleared_before_filling_below_it)
- Verified: confirmed (SiteTasks.java:52,144 implements it; ST#leavesGoLastAfterTheFills uses no fill-column leaf).
- Java today: SiteTasks.java:52 `LOW_LEAVES = 2` and :144 do it. ST#leavesGoLastAfterTheFills:100 uses a leaf away from any fill column, so the rule is not asserted.
- Status: MISSING-TEST.
- Proposed Java test: `building/SiteTasksTest#aLowLeafRoofingAHoleIsCutBeforeTheHoleIsFilled`.

### P2 Unknown cells approached once; unreachable reported (test_unreachable_unknown_cell_is_tried_once_and_reported, test_different_unreachable_targets_do_not_escalate_to_a_stall_failure, test_an_unknown_cell_over_a_pond_is_approached_from_dry_footing)
- Verified: confirmed (no Java test names an unknown-cell approach; ST:206 asserts only the audit).
- Java today: Scout.java does the survey; no Java test asserts "approach once, then report unreachable, no stall for different targets" for unknown site cells. SJ#aCellNoBodyCanReachEndsTheSiteBlocked:212 covers a reachable-by-nobody known cell.
- Status: PARTIAL.
- Proposed Java test: `building/SiteJobTest#anUnloadedCellNoBodyCanApproachIsTriedOnceAndReportedUnreachable`.

### P2 Body-level site mechanics with no Java assertion (sweep in reach, fill sweep, borrow hill, no hops, pit walk, perimeter/ponds at sweep level)
- Verified: confirmed (no job-level Java test asserts batching in reach, borrow-hill walk-down or blind placement; SJ:194 only asserts the mound is cut and used).
- Python: tests 383, 398, 420, 438, 478, 548, 572, 607, 860, 922, 1058, 1069, 1173, 1208, 1220, 1234 plus removed `test_fill_can_descend_from_borrow_hill_before_locking_work_surface` and `test_fill_movement_without_edits_is_bounded_and_retains_stance_failures`.
- Java today: the plan side (what to break/place, order, rings, workable, hill dirt) is replayed by goldens and ST/SP; the Python sweep/stance mechanics were replaced by the task pool + Worker + reach unit (SiteTasks.java:31 javadoc "reshaped for any number of bodies"; docs/migration/build_flow.md:53, part_site_materials.md:81-82). No doc or decision says these behaviors were dropped, so each stays PARTIAL; no Java test asserts batching of all in-reach edits without walking, the one-climb overhead leaf, a cell filled by someone else counting as filled, the walk off a borrow hill, the pit-escape placement, no blind placements without a visible face, or sweep-walks-to-pond-plant.
- Status: PARTIAL (varies, see table).
- Proposed Java test: `building/SiteJobTest#aBodyBreaksEverythingInReachBeforeItWalksOn`, `#aBodyOnABorrowHillWalksDownToFillWithoutADropLimit`, `#aFillWithNoVisibleFaceWaitsForItsNeighbourAndIsNeverClickedBlind`, `#aPondPlantNoFaceShowsThroughIsWalkedToAndBroken`.

### P2 Fill order from the body (test_fill_grows_outward_from_the_body)
- Verified: confirmed (ST:112 and FG:79 assert plan order only).
- Java today: ST#aHoleIsFilledLowestCellFirst:112 and FG#ringsCountInwardFromThePerimeter:79 assert plan order, not "nearest column to the body first". Python run 20261109T234059916010Z (12 s stalls) is the reason for the rule (site_prep.py:468-471).
- Status: PARTIAL.
- Proposed Java test: `building/SiteJobTest#aBodyFillsTheColumnNearestItFirstAndGrowsOutward`.

### P2 Scaffold take-down pickup (known gap c; tests/test_scaffold_course.py::test_edit_problems)
- Verified: changed (reclassified from STILL-PYTHON: rule 4, the Java build unit replaces the Python build and lacks collecting the dropped scaffolding after Cleanup.actions:23; the verdict code stays in Python lab tooling).
- Status: MISSING-BEHAVIOR (future unit: scaffold/Cleanup plus a pickup task in CleanupTasks).
- Proposed Java test: `building/ScaffoldingTest#aTowerTakenDownIsPickedUpAgain` - after the tower comes down the body holds the scaffolding again (count restored) and no scaffolding item lies in the world.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_site_prep.py::test_site_covers_footprint_plus_margin | current | area = footprint plus margin | COVERED | SAG#everyRowMatchesPython (golden site_area.json, 52 rows); SP#theAreaIsEveryColumnFromJustAboveTheGroundToTheTop:95 | | |
| tests/test_site_prep.py::test_rotation_swaps_footprint_axes | current | rotation swaps x and z extents | COVERED | SAG#everyRowMatchesPython (rows at 0/90/180/270, 13 each) | | |
| tests/test_site_prep.py::test_invalid_margin_rejected | current | negative margin refused | COVERED | SAG#negativeMarginIsRefusedWithPythonsMessage:31 | | |
| tests/test_site_prep.py::test_site_retries_early_no_stance_after_surrounding_ground_is_ready | current | no-stance cell retried once ground around is ready | PARTIAL | SJ#aCellSetAsideIsRaisedAgainWhenTheWorldChangedFarFromIt:228; Deferrals.java:63,97 | trigger differs (world change, not "surrounding ground ready"); golden prepare_site case not replayed | P3 |
| tests/test_site_prep.py::test_a_skipped_fill_is_never_buried_and_is_retried_bottom_up | current | skipped fill holds its column, retried bottom up | COVERED | SP#aDeferredFillHoldsItsColumnBottomUp:82 | | |
| tests/test_site_prep.py::test_leaf_in_future_house_cell_is_cleared_before_filling_below_it | current | low leaf over fill column cut first | MISSING-TEST | SiteTasks.java:52,144 (LOW_LEAVES) | ST:100 uses a leaf outside any fill column | P2 |
| tests/test_site_prep.py::test_mixed_site_becomes_level | current | mixed terrain made level | COVERED | SJ#twoBodiesClearTwoTreesFillAHoleAndTheSiteIsReady:88; PG case test_mixed_site_becomes_level | | |
| tests/test_site_prep.py::test_protected_cells_survive_and_are_reported | current | protected cell kept, site blocked "protected" | PARTIAL | PG case protected_chest/chest_unprotected (plan level); SiteTasks.java:134; BuildJob.java:367 | job-level stop and reason not asserted; same as Python outcome (gap b) | P2 |
| tests/test_site_prep.py::test_insufficient_fill_is_not_success | current | no fill anywhere: need_materials, not ready | PARTIAL | SJ#withNoDirtAMoundOutsideTheSiteIsCutAndUsedAsFill:194; HardCellsTest#withoutATemporaryBlockTheJobAsksForOne | site-fill shortage stop not asserted; prepare_site golden unread | P2 |
| tests/test_site_prep.py::test_unknown_terrain_is_not_success | current | unloaded cell: stop unknown | PARTIAL | ST#anUnloadedCellMakesTheAuditUnknown:206; BuildJob.java:367 | job-level site_unknown not asserted | P2 |
| tests/test_site_prep.py::test_forbidden_edit_is_reported_blocked | current | unbreakable cell reported blocked | COVERED | ST#theAuditReportsBlockedForACellNoOneMayEdit:188; SJ#aCellNoBodyCanReachEndsTheSiteBlocked:212 | tool-less break is a separate gap (a) | |
| tests/test_site_prep.py::test_site_then_build_finishes | current | site then build runs to done | COVERED | SJ#aLevelSiteIsReadyAtOnceAndTheStructureStarts:247 | | |
| tests/test_site_prep.py::test_stall_over_five_seconds_is_logged_then_fails_visibly | current | 5 s no progress is a logged stall, failing visibly | COVERED | SW#aLongFailedWalkIsNotProgressJustBecauseTheFeetMoved:49, #failedLongWalksInARowStopTheRunInsteadOfHidingAsSlowOps:58 | StallWatch is the port (companion_port_spec.md:74) | |
| tests/test_site_prep.py::test_one_thirty_second_pause_stops_the_run | current | 30 s standing still is dead | COVERED | SW#standingStillThirtySecondsIsDeadUnlessRecovered:150 | | |
| tests/test_site_prep.py::test_vines_in_margin_are_required_site_work | current | vines in margin are broken | COVERED | PG case vine_in_margin | plan level | |
| tests/test_site_prep.py::test_seagrass_under_a_pond_is_filled_through_not_built_on | current | seagrass under pond is filled through | COVERED | PG cases seagrass_pond_by_name / _with_face; ST#pondPlantsAreWhackedBeforeAnyFill:142 | | |
| tests/test_site_prep.py::test_short_wait_or_progress_is_not_a_stall | current | short wait or progress resets | COVERED | SW#aSuccessfulOpIsProgressAndResetsTheClock:95 | | |
| tests/test_site_prep.py::test_unreachable_unknown_cell_is_tried_once_and_reported | current | unknown cell approached once, "unreachable" | PARTIAL | Scout.java; SJ:212 (known cell) | unknown-cell approach-once not asserted | P2 |
| tests/test_site_prep.py::test_different_unreachable_targets_do_not_escalate_to_a_stall_failure | current | different unreachable targets are no stall streak | PARTIAL | SW#hinderedWalksFromOneSpotAreNeitherATrapNorAStreak:222 | site-level unknown-cell version not asserted | P2 |
| tests/test_site_prep.py::test_fill_grows_outward_from_the_body | current | nearest column first | PARTIAL | ST#aHoleIsFilledLowestCellFirst:112; FG:79 | nearest-to-body order not asserted | P2 |
| tests/test_site_prep.py::test_stalled_fill_cell_is_given_up_not_fatal | current | a stalled fill cell is given up | PARTIAL | SW (stall rule); Worker.java:701-704; BuildJob.java:285-291 | a single stall does not end a worker (StallWatch streak 3 / spot 4); Deferrals sets the cell aside after 2 failures; job-level test missing | P2 |
| tests/test_site_prep.py::test_site_cutter_cuts_in_slices_without_filling | current | cut-only slices, no fill | PARTIAL | ST#groundAwayFromTheTreesIsCutWhileTheyStand:89 | no cut-only mode asserted | P3 |
| tests/test_site_prep.py::test_sweep_breaks_everything_in_reach_without_moving_between_blocks | current | break pass without walking | PARTIAL | ST (order only) | batching in reach not asserted | P2 |
| tests/test_site_prep.py::test_overhead_leaf_is_reached_by_one_climb_not_a_stance_search | current | overhead leaf by one climb | PARTIAL | SiteTasks.java:144 | climb not asserted | P3 |
| tests/test_site_prep.py::test_fill_sweep_places_all_in_reach_without_moving_between_blocks | current | place all in reach in one stance | PARTIAL | SJ:184 (hole filled) | batching not asserted | P2 |
| tests/test_site_prep.py::test_a_cell_the_leak_plug_filled_counts_as_filled_not_refused | current | externally filled cell counts as done | PARTIAL | SJ#noCellIsEditedTwiceAndNoEditFails:104 | the leak-plug case not asserted | P2 |
| tests/test_site_prep.py::test_fill_does_not_build_walls_from_below_the_working_surface | current | no fill walls below working surface | COVERED | FG#mayFillFromNeverWallsInTheBodysOwnLevel:108 | | |
| tests/test_site_prep.py::test_fill_walks_from_a_borrow_hill_with_no_drop_limit_of_its_own | current | walk off borrow hill | PARTIAL | SJ#withNoDirtAMoundOutsideTheSiteIsCutAndUsedAsFill:194 | the walk down not asserted | P2 |
| tests/test_site_prep.py::test_fill_movement_without_edits_is_bounded_and_hands_over_to_stance_search | current | bounded plain walks then stance search | PARTIAL | reach unit stance search; Worker.java:628-634 | bound not asserted (nav_port_spec.md:550 maps it) | P2 |
| tests/test_site_prep.py::test_a_deep_pond_cell_in_face_reach_is_filled_from_the_rim | current | deep pond cell from the rim | PARTIAL | FG#workableIsTheLowestCellOfEachColumn...:94; FG:79 | sweep-level not asserted | P2 |
| tests/test_site_prep.py::test_fill_never_caps_a_column_after_its_lower_cell_failed | current | no cap over a failed cell | COVERED | SP#aDeferredFillHoldsItsColumnBottomUp:82 | | |
| tests/test_site_prep.py::test_hill_dirt_is_raised_ground_outside_the_area_nearest_first | current | hill dirt selection | COVERED | FG#hillDirtMatchesPython:58 (hill_dirt.json) | | |
| tests/test_site_prep.py::test_a_flower_in_a_ground_level_hole_is_a_hole_to_fill | current | flower in hole is a hole | COVERED | SP#aFlowerInTheGroundHoleIsAHoleNotSupport:61; PG flower_in_ground_hole | | |
| tests/test_site_prep.py::test_stalls_at_one_spot_on_different_targets_stop_as_trapped | current | spot stalls end trapped | COVERED | SW#stallsAtOneSpotWithDifferentTargetsEndTrapped:170 | | |
| tests/test_site_prep.py::test_a_tree_log_in_a_cell_the_house_wants_is_still_cleared | current | log in house cell cleared | COVERED | PG tree_log_in_house_cell; ST#aTreeInTheFootprintIsFelledWholeBeforeAnythingElse:58 | | |
| tests/test_site_prep.py::test_site_prep_runs_logs_then_cuts_then_fills_then_leaves | current | phase order | COVERED | ST:58,89,100; SJ#treesGoFirstAndEachIsFelledWhole:120 | | |
| tests/test_site_prep.py::test_a_leafless_trunk_in_the_site_is_felled_whole_before_any_cut | current | leafless trunk felled whole first | PARTIAL | SJ:120; ST:58 | leafless trunk case not seen asserted | P3 |
| tests/test_site_prep.py::test_cutting_a_hill_is_worked_through_without_back_and_forth_hops | current | hill cut without hops | PARTIAL | SJ:194 | hop count not asserted | P3 |
| tests/test_site_prep.py::test_fill_stock_is_any_dug_up_solid_beyond_what_the_house_places | current | fill stock rule | COVERED | FG#fillStockKeepsFillersOrderAndSparesTheHouse:33; ST#theHouseCobblestoneIsNeverSpentOnFill:176 | | |
| tests/test_site_prep.py::test_fill_puts_stone_low_and_dirt_on_top | current | fill_item by height | COVERED | FG#fillItemPrefersSoilOnTheGroundLayerAndStoneBelow:44 | | |
| tests/test_site_prep.py::test_a_pond_is_filled_with_stone_below_and_dirt_at_the_ground_layer | current | pond fill items | PARTIAL | FG:44 | pond cases in fill_item.json not checked | P3 |
| tests/test_site_prep.py::test_fill_walk_from_a_pit_may_place_blocks_to_get_out | current | pit walk may place blocks | PARTIAL | MaroonedOutsideRoomTest#aBodyInAPitThatStepsOutIsNotMarooned:89 | fill-walk case not asserted | P2 |
| tests/test_site_prep.py::test_an_unknown_cell_over_a_pond_is_approached_from_dry_footing | current | approach from dry footing | PARTIAL | Scout.java | not asserted | P2 |
| tests/test_site_prep.py::test_ground_standing_where_the_house_goes_is_cut_for_fill_not_left_to_the_builder | current | ground in house cells is cut | COVERED | PG ground_where_house_goes | plan level | |
| tests/test_site_prep.py::test_a_stall_after_the_lab_episode_ended_says_so_at_once | current | stall after episode end says so | STILL-PYTHON | mcb-lab CourseEpisode (future) | lab episode harness | |
| tests/test_site_prep.py::test_a_fill_without_a_visible_support_face_waits_for_its_neighbour | current | no-face fill waits | PARTIAL | PG seeded face=names/none cases; Deferrals no_stance | job-level wait not asserted | P2 |
| tests/test_site_prep.py::test_fills_with_no_visible_face_from_any_stance_are_not_attempted_blindly | current | no blind attempts | PARTIAL | FaceTest; reach unit | not asserted | P2 |
| tests/test_site_prep.py::test_a_two_deep_pond_is_filled_lower_layers_first_without_a_refused_click | current | two-deep pond order | PARTIAL | ST#theRimOfAHoleIsFilledBeforeItsInside:133; FG:79 | refused-click absence not asserted | P2 |
| tests/test_site_prep.py::test_pond_plants_in_reach_are_broken_before_any_fill | current | plants before fill | COVERED | ST#pondPlantsAreWhackedBeforeAnyFill:142 | | |
| tests/test_site_prep.py::test_flowers_in_fill_cells_in_reach_are_broken_by_the_sweep_then_filled | current | flower in fill cell broken then filled | PARTIAL | SP:61 | sweep-level not asserted | P3 |
| tests/test_site_prep.py::test_the_sweep_walks_to_a_pond_plant_no_face_shows_through_and_breaks_it | current | walk to pond plant | PARTIAL | ST:142 | walk not asserted | P3 |
| tests/test_site_prep.py::test_a_flower_beside_the_fill_is_left_standing | current | flower outside fill left | PARTIAL | SP:61 | not asserted | P3 |
| tests/test_site_prep.py::test_the_perimeter_is_placed_before_the_inside | current | perimeter first | COVERED | ST#theRimOfAHoleIsFilledBeforeItsInside:133; FG:79 | | |
| tests/test_site_prep.py::test_a_lily_pad_on_a_pond_is_no_support_for_the_house | current | lily pad is no support | COVERED | PG lily_pad_by_name / _with_face | | |
| tests/test_site_prep.py::test_stall_over_five_seconds_recovers_then_fails_visibly | removed c94c9c12 | stall recovered then fails visibly | COVERED | SW#aStallMayBeRecoveredWhileTheStreakIsShort:119, #aDeadStallThatCannotBeRecoveredStops:162 | | |
| tests/test_site_prep.py::test_successful_escape_resets_stall_streak_and_records_outcome | removed c94c9c12 | escape resets streak, outcome recorded | COVERED | SW#progressBetweenStallsClearsTheStreak:193, #aFailedRecoveryIsRecorded:133 | | |
| tests/test_site_prep.py::test_fill_can_descend_from_borrow_hill_before_locking_work_surface | removed c94c9c12 | fill descends from borrow hill | PARTIAL | BreakOutTest#aBodyOnAHighPlaceDropsDownWhenItSurvivesTheFall:717 | fill-from-hill not asserted | P2 |
| tests/test_site_prep.py::test_fill_movement_without_edits_is_bounded_and_retains_stance_failures | removed 7e95a6d7 | bounded plain walks, stance failures kept | PARTIAL | Deferrals.java:45-47 (failures, avoid) | bound not asserted | P2 |
| tests/test_site_prep.py::test_fill_stock_is_any_dug_up_solid_the_house_does_not_use | removed 76a5b6c2 | fill stock rule | COVERED | FG:33; ST:176 | | |
| tests/test_scaffolding.py::test_a_tower_stands_on_the_ground_and_is_one_root | current | tower is one root | COVERED | B/scaffold/ScaffoldGameGoldenTest#allRowsMatch:18 (scaffolding.json source names this test) | | |
| tests/test_scaffolding.py::test_breaking_the_root_brings_down_the_whole_tower | current | root break drops tower | COVERED | ScaffoldGameGoldenTest#allRowsMatch:18 (row present) | | |
| tests/test_scaffolding.py::test_a_bridge_hangs_from_its_column_up_to_six_blocks | current | six-block reach, can_place | COVERED | ScaffoldGameGoldenTest:18 (rows incl. too long, can_place 6); B/scaffold/ScaffoldHandTest#scaffoldingHangsSixSidewaysAndNoMore:64 | | |
| tests/test_scaffolding.py::test_the_bridge_falls_with_its_column | current | bridge falls with column | COVERED | ScaffoldGameGoldenTest:18 | | |
| tests/test_scaffolding.py::test_a_second_support_keeps_the_bridge_up | current | second support keeps bridge | COVERED | ScaffoldGameGoldenTest:18 | | |
| tests/test_temporary_blocks.py::test_only_plain_blocks_that_come_back_as_themselves_are_temporaries | current | eligible temporaries | MISSING-BEHAVIOR | should live beside ScaffoldPlans.java:27; Java uses scaffolding only | py_inventory.md:167 PORT-BUILD | P2 |
| tests/test_temporary_blocks.py::test_scaffolding_then_dirt_then_cobblestone_then_the_most_spare | current | temporary order | MISSING-BEHAVIOR | same; HardCellsTest asks for scaffolding instead | | P2 |
| tests/test_temporary_blocks.py::test_the_builds_own_blocks_are_not_spare | current | spare after build bill | MISSING-BEHAVIOR | same | | P2 |
| tests/test_scaffold_challenges.py::test_the_set_runs_basic_to_advanced | current | challenge set order | STILL-PYTHON | mcb-lab scaffold challenges (future) | py_inventory.md:151-153,230-239 KEEP lab tooling | |
| tests/test_scaffold_challenges.py::test_a_challenge_starts_on_clear_ground_and_fits_the_lab_kit | current | start clear, fits kit | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_restoring_returns_the_flat_spot | current | restore flat spot | STILL-PYTHON | mcb-lab CourseReset covers nav courses only | | |
| tests/test_scaffold_challenges.py::test_the_goal_is_off_the_start_and_needs_scaffolding_or_stairs | current | goal needs scaffolding | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_climb_is_a_ledge_five_up | current | climb geometry | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_descend_is_a_shaft_too_deep_to_drop | current | descend geometry | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_reach_out_hovers_four_from_every_rim | current | reach-out geometry | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_bridges_need_their_turns_within_scaffold_distance | current | bridge turns within distance | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_a_bridge_course_is_closed_and_the_bridge_is_the_only_way | current | course is closed | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_the_roof_leaves_room_to_step_up_onto_the_bridge_root | current | roof headroom | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_a_bridge_that_stands_to_the_island_is_the_bridge | current | bridge verdict | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_a_jump_is_not_a_bridge | current | jump is no bridge | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_a_bridge_that_touches_the_island_at_a_corner_is_walked_off | current | corner touch | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_the_bridge_verdict_needs_the_bridge_standing | current | verdict needs standing bridge | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_pits_are_walled_and_floored_in_laid_stone | current | pit walls | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_open_space_finds_a_leak | current | leak finder | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_stairs_reach_the_upper_floor_and_the_ceiling_is_solid_under_the_goal | current | stairs geometry | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_bridge_turns_reads_blocking_glass_and_ground | current | turn counting | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_absolute_positions_follow_the_origin | current | origin offset | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_the_kit_is_scaffolding_alone | current | kit contents | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_built_cells_are_the_laid_cells_that_are_not_air | current | built-cells rule | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_the_verdict_needs_the_goal_and_no_damage_where_asked | current | goal and damage verdict | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_challenges.py::test_the_stairs_verdict_rejects_edits_to_the_house_and_scaffolding | current | stairs edit verdict | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_fixture_geometry | current | course hole/tower/span cells | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_foreign_and_verdict | current | foreign blocks and verdict | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_pose_and_height_checks | current | never crouched / stayed up | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_edit_problems | current | edit problems incl. leg 7 take down | MISSING-BEHAVIOR | mcb-lab (future); Java pickup absent (gap c) | known-gap c: Cleanup.java:23 breaks roots, no pickup | P2 |
| tests/test_scaffold_course.py::test_event_stats_and_standstills | current | event stats, standstills | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_finish_folds_in_caps_and_standstills | current | finish report | STILL-PYTHON | mcb-lab (future) | | |
| tests/test_scaffold_course.py::test_live_scaffold_course_holds_and_allows_dirt | current | script source string check | PLUMBING | scripts/check-companion-scaffold-course.py | source-text assertion | |
| tests/test_scaffold_course.py::test_pillar_followed_by_bridge_keeps_pillar_target_as_exit | removed 18450385 | SegmentedController pillar then bridge exit | OBSOLETE | 18450385 "S6, delete the Python navigation engine"; mcb-core/route ScaffoldPlanningTest | engine deleted | |
| tests/test_shut_in_fixture.py::test_the_fixture_is_a_roofed_room_with_an_air_column_at_its_centre | current | fixture room data | PLUMBING | no Java test loads shut-in.build.json; EgressTest/MaroonedOutsideRoomTest build rooms in code | fixture file shape check | |
| tests/test_shut_in_fixture.py::test_one_block_stays_outside_the_room_out_of_reach_from_inside | current | outside block, 26 cobblestone | PLUMBING | same | fixture file shape check | |
| tests/test_shut_in_fixture.py::test_the_materials_bill_is_the_whole_template | current | materials bill | PLUMBING | same | fixture file shape check | |
| tests/test_shut_in_fixture.py::test_the_fixture_round_trips_through_the_loader | current | loader round trip | PLUMBING | Python schematic loader | Python loader round trip | |
| tests/test_shut_in_fixture.py::test_the_fixture_is_a_walled_room_with_an_air_column_at_its_centre | removed 4a3d2a0b | unroofed 9x2x3 room | OBSOLETE | 4a3d2a0b "the shut-in room gets a roof" replaced it by the roofed test above | superseded | |

## Verification
Checked by: second pass. Gaps checked: 9 (confirmed 7, changed 2 [stalled fill cell P1 -> P2; take-down pickup STILL-PYTHON -> MISSING-BEHAVIOR], refuted 0). COVERED rows checked: 25 of 33, spread across the table (area, fill, golden plan_site cases, scaffolding goldens, StallWatch rows; wrong: 0). Golden names (vine_in_margin, tree_log_in_house_cell, lily_pad_*, seagrass_pond_*, flower_in_ground_hole, ground_where_house_goes, mixed_site_becomes_level, protected_chest) all present in plan_site.json.gz; scaffolding.json sources match the five scaffolding tests.
OBSOLETE rows checked: 2 (reclassified: 0; 18450385 and 4a3d2a0b are cited commits). STILL-PYTHON reclassified: 1 (all 30 judged against rule 4: challenge, course and episode rows are lab geometry and verdict code with no Java build behavior; only test_edit_problems hides a missing Java build behavior). Names fixed: all table rows now tests/test_<file>.py::test_<name>.
Changes:
- tests/test_site_prep.py::test_stalled_fill_cell_is_given_up_not_fatal P1 PARTIAL -> P2 PARTIAL: StallWatch needs 3 same-target stalls, 4 failed-walk stalls at one cell or 30 s dead; Deferrals sets a failing cell aside after 2 failures, so the body goes on.
- tests/test_scaffold_course.py::test_edit_problems STILL-PYTHON -> MISSING-BEHAVIOR P2: no Java pickup of dropped scaffolding.
- Gap (a) wrong_tool: confirmed P1 (Deferrals.onlyNoStance:132 blocks BuildJob.siteEnds:363 while a wrong_tool deferral is live).
