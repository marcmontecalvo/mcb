# 05-cbody-removed: 115 tests removed from tests/test_companion_body.py (the Python body wrapper)

Python files: tests/test_companion_body.py (removed tests, read via `git show <commit>^:`) | Java searched: mcb-core/{nav,route,reach,base,companion,building}, mcb-body/src/main | Tests audited: 115
Counts: COVERED 45, PARTIAL 26, MISSING-TEST 6, MISSING-BEHAVIOR 0, OBSOLETE 36, STILL-PYTHON 0, PLUMBING 2

Path shorthand (all under `mcb-core/`): N = `nav/src/test/java/com/vulpine/mcb/core/nav/`, R = `reach/src/test/java/com/vulpine/mcb/core/reach/`, T = `route/src/test/java/com/vulpine/mcb/body/`, B = `building/src/test/java/com/vulpine/mcb/core/build/`, S = `nav/src/main/java/com/vulpine/mcb/core/nav/`. Removing commits: c94c9c12 (Nov 30, wrapper replaced by Java goto), 0473fe7c, f6675557, 3976b8d3, b0b9e6be, a644986f, 167a0e9f, 820f265f, 3f8739ac.

OBSOLETE citations used: A = `docs/DECISIONS.md:820-824` ("Abilities are always on"; `S/Orders.java:29` always builds swim, climb and doors on) plus the commit messages of 0473fe7c and f6675557. P = `docs/migration/py_nav_delete_plan.md` S1 (lines 40-46, 134, 185-189; plan-ahead is prefetch: `nav_port_spec.md:287`, `:787-788`) (stance search, probes, hops, `plan_ahead`, `pillar_to`, `get_down`, `walking_with_edits`, `no_placing`, `allowing_hurt_drops` deleted; Java plans to the loaded edge with one search over all stands).

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first

No MISSING-BEHAVIOR was found: every recovery the Python wrapper had either has a Java counterpart or was replaced by a documented design. The gaps are tests missing, and a few cases the Java tests do not assert.

### P3 (was P1) A stand that failed from a shut-in spot stays dropped after the body breaks out
- Verified: refuted as P1 (changed to P3 MISSING-TEST). Java never drops a stand because the body is boxed in: `Ends.drop` runs only when a route ended on a stand that failed centring (`S/Following.java:146`) or went unloaded; `Planning.deadEnd` (`Planning.java:39,153`) sets `boxedIn` without touching stands; `Ends` is built per `Walk` (`Walk.java:118,165`), so the goto after a break-out starts with no dropped stands. Nothing asserts it.
- Python: `tests/test_companion_body.py::test_a_stance_tried_from_a_shut_in_region_is_not_held_against_it` (removed in c94c9c12): a stance that failed only because the body was shut in is tried again once the body is out.
- Java today: a stand that does not work is dropped until a block changes near it (`NavigatorStandsTest#aStandThatDoesNotWorkIsDroppedUntilAChangeBesideIt`, N NavigatorStandsTest.java:130). `Planning.java:153` flags `boxedIn` on the outcome, and `building/BreakOutTest#aWayThatFailedIsTriedAgainOnceTheGroundChanges` (B BreakOutTest.java:357) retries a break-out way. Nothing asserts that a stand dropped while the body was boxed in is offered again after the body leaves, since the breaking-out change is near the body, not near the stand. Risk: the goto ends unreachable right after a successful break-out.
- Status: MISSING-TEST (the clean start per goto holds by construction; a pin test is cheap)
- Proposed Java test: nav/NavigatorStandsTest#aStandDroppedWhileTheBodyWasBoxedInIsOfferedAgainOnceTheBodyIsOut: a walk whose only stand fails because the start is walled in is boxed in; after the wall cell is removed and the walk is made again, the same stand is planned and reached.

### P2 No test: failed edges must not leak past one goto (and are shared by walks within it)
- Verified: confirmed (`Walk.java:39-40` fields; NavigatorWalkTest:525 proves rules only)
- Python: `test_failed_edges_do_not_leak_past_the_goto`, `test_every_walk_shares_the_body_s_failed_edge_memory` (removed in c94c9c12).
- Java today: `EdgeMemory` and `NavClock` are fields of `Walk` (`S/Walk.java:39-40`), so a new walk starts clean by construction. `NavigatorWalkTest#theNextWalkStartsWithItsOwnRulesNotTheLastOnes` (N NavigatorWalkTest.java:525) proves rules only, not the edge memory or the clock.
- Status: MISSING-TEST (90, 32), PARTIAL (91)
- Proposed Java test: nav/NavigatorReplanTest#anEdgeTheMotorBlamedInOneWalkIsFreeInTheNextWalk and nav/NavigatorWalkTest#theNextWalkStartsWithAFreshStuckClock.

### P2 Placing-off cases for partial routes are not asserted
- Verified: confirmed (PartialRouteProtectedTest:49,:70 and AbilitiesTest:69 do not join)
- Python: `test_goto_stance_does_not_walk_partials_with_placing_off`, `test_probe_with_a_partial_route_becomes_the_walk_unless_placing_is_off`, `test_navigate_lets_a_probe_walk_a_partial_only_when_placing_is_on` (removed in a644986f and c94c9c12).
- Java today: `T PartialRouteProtectedTest#aPartialRouteNeverRampsUpAWallTheJobOwns` (:49) and `#aPartialRouteMayRampWhereNoCellIsKept` (:70) test kept cells; `AbilitiesTest#aBodyCarryingNothingItMayPlaceCannotPlace` (N AbilitiesTest.java:69) tests the ability. No test joins them: a body with nothing to place and a goal behind a wall must not walk a ramp partial.
- Status: PARTIAL
- Proposed Java test: route/PartialRouteTest#aBodyThatCannotPlaceTakesNoPartialThatNeedsABlockUnderIt.

### P2 No test that a goal straight up with no place supply fails fast
- Verified: confirmed (NavigatorAbilitiesTest has only supplied towers/bridges)
- Python: `test_dig_to_straight_up_fails_fast_without_place_supply` (removed in c94c9c12).
- Java today: `S/Abilities.java:109` (`solids + scaffolding > 0`) gates placing; `NavigatorAbilitiesTest` (:22, :36) only tests towers and bridges with supply.
- Status: MISSING-TEST
- Proposed Java test: nav/NavigatorAbilitiesTest#aTowerGoalWithNothingToPlaceEndsUnreachableAtOnce.

### P3 (was P2) Hotbar bring-up (stage_fill / stage_tools) has no test
- Verified: changed (P2 -> P3): `BodyActions.toHotbar` (:243-253) uses a SWAP click so no tool or fill stack is lost; only the slot pick is unasserted
- Python: `test_stage_fill_equips_dirt_that_sits_outside_the_hotbar`, `test_stage_tools_puts_the_axe_on_the_hotbar_over_neither_a_tool_nor_the_fill` (removed in 167a0e9f, "items are used from the whole inventory").
- Java today: the step motor moves the needed item to the hotbar (`mcb-body/src/main/java/com/vulpine/mcb/body/StepMotor.java:319-324`, `:493-502` via `BodyActions.toHotbar`); `StrikeSlotTest` tests the dig-slot choice only. It needs a ServerPlayer; there is no pure-logic test of which hotbar slot is overwritten (must not evict a tool or the fill stack).
- Status: MISSING-TEST
- Proposed Java test: mcb-body/HotbarChoiceTest#anItemOutsideTheHotbarTakesASlotHoldingNeitherAToolNorTheFill (extract the slot pick as a pure function first).

### P2 Foothold material order, scaffolding-only climb, house air cells
- Verified: confirmed (PlanRequestsTest has only reserve and supply tests; no dirt-before-cobblestone assertion)
- Python: `test_the_planner_footholds_are_dirt_then_cobblestone_then_spare_plain_blocks`, `test_a_build_carrying_scaffolding_climbs_on_scaffolding_only`, `test_the_houses_air_cells_take_footholds_whether_or_not_breaking_is_on` (removed in c94c9c12, f6675557).
- Java today: `S/Abilities.java:92` orders materials most-held first, then by name (`PlanRequestsTest#materialsAreMostHeldFirstThenByName`, N PlanRequestsTest.java:116); scaffolding is its own supply (`PlanRequestsTest#reservedItemsAreNotSupplyAndScaffoldingIsItsOwnSupply`, :79). The Python preference (dirt, cobblestone, spare plain) and the "only scaffolding when carried" rule are not asserted; `SiteTasksTest#theHouseCobblestoneIsNeverSpentOnFill` (B SiteTasksTest.java:176) covers only the house reserve.
- Status: PARTIAL
- Proposed Java test: building/SiteTasksTest#aBodyHoldingDirtAndCobblestoneSpendsDirtOnFootholdsFirst and #aBuildCarryingScaffoldingClimbsOnScaffoldingOnly.

### P2 Per-candidate progress budget, stands across calls, arrival re-check
- Verified: confirmed (NavClock NO_GAIN 1200 is walk-wide; no continue-after-hidden-face test)
- Python: `test_each_stance_candidate_gets_its_own_progress_budget`, `test_the_candidate_budget_reaches_the_drive_as_its_progress_limit`, `test_stances_that_failed_are_not_retried_by_the_next_call`, `test_goto_stance_rechecks_on_arrival_and_walks_on_when_the_face_is_hidden`, `test_goto_stance_keeps_the_arrival_when_no_other_stance_is_found`, `test_planning_terrain_incomplete_cycle_stops_as_stalled` (removed in c94c9c12).
- Java today: one walk clock per Walk (`NavClock` NO_GAIN 1200 ticks, `NavClockTest#aDetourThatKeepsMovingButGainsNothingEndsNoProgressAtTwelveHundred` :92); no per-spot budget, so a first bad spot can use the whole walk budget before the next spot is tried. Arrival uses `SpotsTest#arrivedNeedsTheRealEyeToWork` (R :195) but no test shows a walk continuing to another stand after a hidden-face arrival. Stand drops across calls are the caller's (no nav test).
- Status: PARTIAL
- Proposed Java test: nav/NavigatorWalkTest#aSpotThatMakesNoProgressDoesNotUseTheBudgetOfTheNextSpot and #anArrivalWhoseFaceIsHiddenWalksOnToAnotherStand.

### P3 Tick clocks versus wall clock, slab versus trapdoor, ranking details
- Verified: confirmed
- Python: wall-clock idle tests (3976b8d3, c94c9c12), `test_the_top_of_a_scaffolding_column_is_a_stance`, `test_walks_inside_one_op_share_the_idle_clock`, trapdoor feet, cover-versus-walkable, requested-state clicks, flood ranking around a wall.
- Java today: Java has tick clocks only (`NavClock`, `base/job/StallWatch` 5 s / 30 s); no slow-tick case exists by design but nothing asserts it. Ranking tests exist for slabs not trapdoors (`SpotsTest#aSpotWithCleanFeetOutranksOneStandingInASlab` R :106), and `WalkFloodTest` tests costs, not a wall-around versus same-side case.
- Status: PARTIAL (rows 14, 28, 38, 39, 51, 85, 97, 98, 99, 107)
- Proposed Java test: reach/SpotsTest#aCleanFeetSpotOutranksOneInATrapdoor; reach/WalkFloodTest#aStandBehindAWallIsRankedAfterOneOnTheNearSide; base/StallWatchTest#theClockCountsTicksNotWallSeconds.

## Full table

| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_companion_body.py::test_stances_exclude_avoided_cells_and_are_reached_by_interacts | removed c94c9c12 | avoided cells are never stances | COVERED | R SpotsTest.java:67 `#neverOffersTheTargetTheCellUnderItAvoidedOrOccupiedCells`; R StandSearchTest.java:156 `#avoidedAndOccupiedCellsAreNoStands` | | |
| tests/test_companion_body.py::test_goto_stance_skips_navigation_when_already_in_reach | removed c94c9c12 | in reach already: arrive without a walk | COVERED | N NavigatorWalkTest.java:194 `#aReachGoalAlreadyInReachArrivesAtOnce` | | |
| tests/test_companion_body.py::test_goto_stance_with_avoid_walks_to_another_known_stance | removed c94c9c12 | avoided stance: walk to another one | COVERED | N NavigatorWalkTest.java:213 `#aSpotThatCannotBeReachedFallsThroughToTheNextOne`; StandSearchTest:156 | | |
| tests/test_companion_body.py::test_goto_stance_replans_when_the_planned_stance_is_avoided | removed c94c9c12 | avoided planned stance triggers another plan | COVERED | StandSearchTest.java:156; NavigatorWalkTest.java:213 | one search over all stands | |
| tests/test_companion_body.py::test_goto_controller_stops_on_arrival_deadline_and_unreachable | removed c94c9c12 | goto ends on arrival, deadline, unreachable | COVERED | N NavigatorEndReasonTest (deadline, unreachable, stall reasons); NavigatorWalkTest.java:204 `#aReachGoalWithNoStandingSpotFailsNoSpot` | | |
| tests/test_companion_body.py::test_goto_stance_walks_known_stances_before_any_interaction_search | removed c94c9c12 | known stances tried before a search | OBSOLETE | P | one search over all stands | |
| tests/test_companion_body.py::test_goto_controller_gives_up_on_a_search_that_never_yields_a_move | removed c94c9c12 | no move ever: give up | PARTIAL | N NavClockTest.java:38 `#aBodyThatNeverMovesIsStuckAfterTwoHundredTicks`; NavigatorReplanTest.java:162 | NavClockTest:38 tests a motionless body, not a search that yields no move. Java ends a search that never returns only by NO_GAIN at 1200 ticks (Python 150). | P2 |
| tests/test_companion_body.py::test_goto_stance_searches_only_for_a_target_beyond_the_sensed_map | removed c94c9c12 | edit search only for far targets | OBSOLETE | P; NavigatorWorldTest.java:60 `#aGoalBeyondLoadedTerrainIsWalkedInSegmentsAsMoreLoads` | no separate search | |
| tests/test_companion_body.py::test_companion_plans_ask_for_doors_and_no_vines_and_old_requests_are_unchanged | removed 0473fe7c | per-run door/vine flags | OBSOLETE | A | | |
| tests/test_companion_body.py::test_shared_body_walk_permissions_keep_doors_and_climbing_without_edits | removed f6675557 | permission flags kept | OBSOLETE | A | | |
| tests/test_companion_body.py::test_navigation_policies_are_deduplicated_when_permissions_change | removed f6675557 | policy dedup on permission change | OBSOLETE | A | no permissions to change | |
| tests/test_companion_body.py::test_goto_stance_skips_candidates_the_planner_cannot_route | removed c94c9c12 | unroutable stance skipped | COVERED | R SpotsTest.java:93 `#whatTheBodyCannotWalkToHasNoWalkAndRanksLast`; N NavigatorWalkTest.java:226 | | |
| tests/test_companion_body.py::test_probe_drive_ends_on_the_first_planner_verdict | removed c94c9c12 | probe ends on the first verdict | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_navigation_alerts_at_five_wall_seconds_even_when_ticks_are_slow | removed 3976b8d3 | 5 wall-second idle alert | PARTIAL | base StallWatchTest (5 s in ticks) | slow-tick case not asserted | P3 |
| tests/test_companion_body.py::test_probes_cannot_restart_the_five_second_idle_clock | removed 3976b8d3 | probe cannot reset idle clock | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_successful_block_edit_resets_shared_navigation_idle_clock | removed c94c9c12 | confirmed edit resets stuck clock | COVERED | N NavClockTest.java:71 `#aConfirmedEditKeepsAStillBodyAlive`; :62 | | |
| tests/test_companion_body.py::test_exhausted_plan_without_a_move_tries_another_goal_instead_of_replanning | removed c94c9c12 | no move: try the next goal | COVERED | N NavigatorWalkTest.java:213 | | |
| tests/test_companion_body.py::test_navigation_enables_water_recovery_when_a_dry_walk_enters_deep_water | removed 0473fe7c | swim switch on demand | OBSOLETE | A | swim always on | |
| tests/test_companion_body.py::test_navigation_idle_timer_resets_on_motion_but_not_a_waiting_step | removed 3976b8d3 | motion resets idle, waiting does not | COVERED | N NavClockTest.java:62, :81 | | |
| tests/test_companion_body.py::test_probe_finishes_map_transfer_without_resetting_five_second_watch | removed c94c9c12 | probe upload keeps watch | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_companion_radius_accounts_for_actual_motor_arrival | removed c94c9c12 | near goal arrives at the radius | COVERED | N NavigatorWalkTest.java:539 `#aNearGoalEndsAtTheFirstCellInsideTheRadiusWithOnePlan`; companion GotoJobTest.java:56 | | |
| tests/test_companion_body.py::test_door_finalization_policy_restores_after_failure | removed c94c9c12 | policy restored after a failed walk | COVERED | N NavigatorWalkTest.java:525 `#theNextWalkStartsWithItsOwnRulesNotTheLastOnes` | rules per walk | |
| tests/test_companion_body.py::test_stage_fill_equips_dirt_that_sits_outside_the_hotbar | removed 167a0e9f | fill moved to hotbar | MISSING-TEST | mcb-body StepMotor.java:319-324, :493-502 | no pure test | P2 |
| tests/test_companion_body.py::test_stage_fill_leaves_hotbar_stock_and_walk_only_policies_alone | removed 167a0e9f | hotbar stock and walk-only left alone | OBSOLETE | commit 167a0e9f, f6675557 (no walk-only mode) | | |
| tests/test_companion_body.py::test_no_placing_turns_placement_off_and_restores_the_policy | removed c94c9c12 | no_placing context | OBSOLETE | P (rules replace no_placing) | | |
| tests/test_companion_body.py::test_stances_rank_walkable_cells_before_nearer_unreachable_ones | removed c94c9c12 | walkable before unreachable | COVERED | R SpotsTest.java:93 | | |
| tests/test_companion_body.py::test_no_placing_can_keep_climbing_for_scaffolding_towers | removed 0473fe7c | no_placing keeps climbing | OBSOLETE | A | | |
| tests/test_companion_body.py::test_the_top_of_a_scaffolding_column_is_a_stance | removed c94c9c12 | scaffolding top is a stance | PARTIAL | R ScaffoldSpotsTest.java:187, :116 | tower top as a walked-to stand not asserted | P3 |
| tests/test_companion_body.py::test_a_body_floating_in_water_plans_with_swimming_on | removed 0473fe7c | swim on in water | OBSOLETE | A | | |
| tests/test_companion_body.py::test_real_shallow_water_geometry_keeps_swimming_disabled | removed 0473fe7c | shallow keeps swim off | OBSOLETE | A | | |
| tests/test_companion_body.py::test_fill_walk_can_disable_drops_and_restore_the_original_policy | removed c94c9c12 | drops off for a fill walk, restored | OBSOLETE | P (allowing_hurt_drops); N NavigatorHealthTest.java:109 | | |
| tests/test_companion_body.py::test_each_navigation_op_starts_with_a_fresh_idle_clock | removed c94c9c12 | fresh idle clock per op | MISSING-TEST | S Walk.java:40 (`NavClock` per Walk) | by construction only | P3 |
| tests/test_companion_body.py::test_probe_and_walk_inside_one_op_share_the_idle_clock | removed b0b9e6be | probe and walk share clock | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_parked_probe_upload_extension_is_capped_even_while_the_body_drifts | removed b0b9e6be | probe upload cap | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_jumping_in_shallow_water_does_not_enable_swimming | removed 0473fe7c | swim switch | OBSOLETE | A | | |
| tests/test_companion_body.py::test_walk_to_plans_once_and_probes_only_when_walk_only | removed c94c9c12 | walk_only probing | OBSOLETE | P | | |
| tests/test_companion_body.py::test_probe_with_a_route_becomes_the_walk_instead_of_ending | removed c94c9c12 | probe route becomes walk | OBSOLETE | P | | |
| tests/test_companion_body.py::test_walks_inside_one_op_share_the_idle_clock | removed c94c9c12 | walks of one op share clock | PARTIAL | N NavClockTest (single walk) | clock across spots or segments not asserted | P3 |
| tests/test_companion_body.py::test_a_route_just_issued_after_a_long_wait_gets_a_grace_but_is_reported | removed 3976b8d3 | grace after a long wait | PARTIAL | N NavClockTest.java:81 | wall-clock grace not asserted | P3 |
| tests/test_companion_body.py::test_no_route_after_five_seconds_is_still_stuck | removed 3976b8d3 | no route still ends stuck | COVERED | N NavClockTest.java:38 | | |
| tests/test_companion_body.py::test_a_followed_route_that_never_moves_is_still_stuck | removed 3976b8d3 | route that never moves ends stuck | COVERED | N NavigatorReplanTest.java:162 `#aMotorThatNeverMovesEndsStuckAfterTwoHundredTicks` | | |
| tests/test_companion_body.py::test_walk_only_reuses_failed_stance_probe_until_geometry_changes | removed c94c9c12 | failed stand dropped until a change | COVERED | N NavigatorStandsTest.java:130 | | |
| tests/test_companion_body.py::test_build_runner_tries_second_walk_only_stance_when_first_fails | removed c94c9c12 | second stance after first fails | COVERED | N NavigatorWalkTest.java:213 | | |
| tests/test_companion_body.py::test_goto_stance_walks_a_partial_route_when_every_probe_ran_out_of_search | removed a644986f | partial route walked | COVERED | N NavigatorReachTest.java:144 `#aClimbTooLongForOneSearchIsWalkedInSeveralPartialRoutes` | | |
| tests/test_companion_body.py::test_goto_stance_does_not_walk_partials_with_placing_off | removed a644986f | no partial walk when placing off | PARTIAL | T PartialRouteProtectedTest.java:49, :70 | placing-off case not asserted | P2 |
| tests/test_companion_body.py::test_find_blocks_tests_open_faces_only_where_asked | removed c94c9c12 | scan performance | PLUMBING | Python scan laziness | | |
| tests/test_companion_body.py::test_probe_with_a_partial_route_becomes_the_walk_unless_placing_is_off | removed c94c9c12 | partial walked unless placing off | PARTIAL | as above | placing-off case not asserted | P2 |
| tests/test_companion_body.py::test_navigate_lets_a_probe_walk_a_partial_only_when_placing_is_on | removed c94c9c12 | partial walked only if placing on | PARTIAL | as above | placing-off case not asserted | P2 |
| tests/test_companion_body.py::test_goto_stance_far_target_uses_the_edit_search_after_probes_park | removed c94c9c12 | far target edit search | OBSOLETE | P | | |
| tests/test_companion_body.py::test_goto_stance_keeps_probing_near_targets_without_the_edit_search | removed c94c9c12 | near targets probe | OBSOLETE | P | | |
| tests/test_companion_body.py::test_wall_clock_idle_only_reports_and_never_ends_the_goto | removed c94c9c12 | wall idle only reports | PARTIAL | base StallWatchTest (ticks) | no wall clock in Java | P3 |
| tests/test_companion_body.py::test_tick_guard_still_ends_a_followed_route_that_never_moves | removed c94c9c12 | tick guard ends stuck route | COVERED | N NavClockTest.java:38; NavigatorReplanTest.java:162 | | |
| tests/test_companion_body.py::test_ticks_during_a_plan_request_or_an_edit_step_are_not_idle | removed c94c9c12 | plan or edit ticks not idle | COVERED | N NavClockTest.java:81 `#whileAPlanSearchesOrAStepEditsTheStuckClockDoesNotRun` | | |
| tests/test_companion_body.py::test_probe_follows_an_incomplete_plan_whose_first_step_is_a_dig | removed c94c9c12 | probe follows dig-first plan | OBSOLETE | P (probes deleted) | | |
| tests/test_companion_body.py::test_a_goal_beyond_the_sensed_terrain_is_reached_through_hops | removed c94c9c12 | far goal via hops | COVERED | N NavigatorWorldTest.java:60; PlanRequestsTest.java:187 | hops are segments | |
| tests/test_companion_body.py::test_walk_to_refuses_a_water_goal_when_swimming_is_off | removed 0473fe7c | swim-off refusal | OBSOLETE | A | | |
| tests/test_companion_body.py::test_look_ahead_controller_is_taken_only_by_the_navigation_it_planned | removed c94c9c12 | look-ahead controller ownership | OBSOLETE | P | | |
| tests/test_companion_body.py::test_walk_to_allows_wadeable_shallow_water_when_swimming_is_off | removed 0473fe7c | wading with swim off | OBSOLETE | A | | |
| tests/test_companion_body.py::test_planning_terrain_incomplete_cycle_stops_as_stalled | removed c94c9c12 | terrain never completes: stalled | PARTIAL | N NavigatorEndReasonTest (stall reasons); NavigatorWorldTest.java:60 | the incomplete-terrain loop is not asserted; segment_without_route (Planning.java:126-130) fails UNREACHABLE at once, untested | P2 |
| tests/test_companion_body.py::test_diagonal_hop_stays_within_sensed_radius_and_avoids_recursion | removed c94c9c12 | diagonal hop | OBSOLETE | P | | |
| tests/test_companion_body.py::test_walk_to_refuses_air_over_deep_water_when_swimming_is_off | removed 0473fe7c | swim-off refusal | OBSOLETE | A | | |
| tests/test_companion_body.py::test_dig_to_straight_up_fails_fast_without_place_supply | removed c94c9c12 | straight-up goal with no blocks fails fast | MISSING-TEST | S Abilities.java:109 | | P2 |
| tests/test_companion_body.py::test_goto_stance_skips_duplicate_distant_hops_and_fallback_when_hop_fails | removed c94c9c12 | hop dedup | OBSOLETE | P | | |
| tests/test_companion_body.py::test_walk_only_probe_walks_a_partial_that_gains_ground | removed c94c9c12 | partial walked when it gains ground | COVERED | N NavigatorReachTest.java:144; ProgressTest.java:38 | | |
| tests/test_companion_body.py::test_partial_that_moved_the_body_nowhere_is_not_walked_again | removed c94c9c12 | no-gain partial not repeated | COVERED | N ProgressTest.java:38 `#walkingAwayAgainFromThePlaceAPartialRouteEndedIsNotProgress` | | |
| tests/test_companion_body.py::test_inventory_reuses_the_observation_until_the_game_ticks | removed 820f265f | inventory read cache | PLUMBING | Python HTTP state cache | | |
| tests/test_companion_body.py::test_companion_plans_ask_for_doors_and_vines_and_old_requests_are_unchanged | removed f6675557 | door/vine flags | OBSOLETE | A | | |
| tests/test_companion_body.py::test_companion_policies_have_every_movement_ability_on | removed f6675557 | all abilities on | OBSOLETE | A; S Orders.java:29 | | |
| tests/test_companion_body.py::test_search_stall_outlasts_a_capped_planner_search | removed c94c9c12 | stall waits for a capped search | COVERED | N NavClockTest.java:81 | | |
| tests/test_companion_body.py::test_walking_with_edits_keeps_stance_filtering_and_may_break | removed c94c9c12 | walking_with_edits | OBSOLETE | P | | |
| tests/test_companion_body.py::test_goto_stance_filters_candidates_while_walking_with_edits | removed c94c9c12 | stance filter in edit walk | OBSOLETE | P | | |
| tests/test_companion_body.py::test_partial_ending_at_a_known_dead_end_is_not_walked_again_until_the_map_changes | removed c94c9c12 | dead-end partial not repeated | COVERED | N ProgressTest.java:48, :64; EdgeMemoryTest.java:38 | | |
| tests/test_companion_body.py::test_protected_cells_holding_leaves_are_breakable_for_the_planner | removed c94c9c12 | protected leaves are breakable | OBSOLETE | `docs/DECISIONS.md:829-834` (kept cells are the caller's to protect or price) | N NavigatorBoxedInTest.java:153 asserts the new rule | |
| tests/test_companion_body.py::test_placed_build_blocks_are_costly_not_protected_for_the_planner | removed c94c9c12 | build blocks priced not forbidden | COVERED | N NavigatorBoxedInTest.java:153 `#protectedCellsForbidABreakWhateverTheyAreMadeOfAndCostlyOnesOnlyPriceIt` | | |
| tests/test_companion_body.py::test_the_houses_air_cells_take_footholds_whether_or_not_breaking_is_on | removed f6675557 | house air cells take footholds | PARTIAL | B SiteTasksTest.java:176 | air-cell footholds not asserted | P2 |
| tests/test_companion_body.py::test_stage_tools_puts_the_axe_on_the_hotbar_over_neither_a_tool_nor_the_fill | removed 167a0e9f | axe brought to hotbar | MISSING-TEST | StepMotor.java:319-324, :493-502 | | P2 |
| tests/test_companion_body.py::test_stage_tools_leaves_a_walk_only_body_alone | removed 167a0e9f | walk-only body untouched | OBSOLETE | f6675557 (no walk-only mode) | | |
| tests/test_companion_body.py::test_the_planner_footholds_are_dirt_then_cobblestone_then_spare_plain_blocks | removed c94c9c12 | foothold order | PARTIAL | S Abilities.java:92; N PlanRequestsTest.java:116 | Java order is most held first; Python preference not asserted | P2 |
| tests/test_companion_body.py::test_a_hurt_drop_keeps_three_hearts_and_is_put_back | removed c94c9c12 | drop refused below three hearts | PARTIAL | T FallDamageTest.java:68 `#theFloorIsKeptInHand`; FallPlanningTest.java:69; N NavigatorHealthTest.java:109 | `theFloorIsKeptInHand` covers the floor, not the restore of the policy afterwards (Python table of hurt drops). | P3 |
| tests/test_companion_body.py::test_a_body_with_no_move_from_its_spot_stops_trying_other_stances | removed c94c9c12 | boxed-in ends the goto at once | COVERED | N NavigatorReachTest.java:130 `#aBodyInABedrockBoxEndsAtOnce`; NavigatorBoxedInTest.java:95 | | |
| tests/test_companion_body.py::test_getting_down_takes_the_shortest_drop_beside_the_body | removed c94c9c12 | shortest drop | COVERED | T FallPlanningTest.java:58; B BreakOutTest.java:717 | | |
| tests/test_companion_body.py::test_a_walk_planned_ahead_is_priced_with_what_the_body_holds | removed c94c9c12 | plan priced with held items | COVERED | N PlanRequestsTest.java:62, :79 | | |
| tests/test_companion_body.py::test_tall_scaffolding_column_is_reachable_from_ground_stances | removed c94c9c12 | column reached from ground | COVERED | R SpotsTest.java:182 | | |
| tests/test_companion_body.py::test_walk_only_keeps_climbed_scaffolding_stance_and_eye_cell_sees_past_rim | removed c94c9c12 | tower top sees past rim | COVERED | R ScaffoldSpotsTest.java:116 | | |
| tests/test_companion_body.py::test_stances_prefer_clean_feet_over_occupied_trapdoor | removed c94c9c12 | clean feet first | PARTIAL | R SpotsTest.java:106 | slab, not trapdoor | P3 |
| tests/test_companion_body.py::test_walk_only_fallback_tries_multiple_candidates_when_walk_empty | removed c94c9c12 | several candidates tried | COVERED | N NavigatorWalkTest.java:213, :226 | | |
| tests/test_companion_body.py::test_each_stance_candidate_gets_its_own_progress_budget | removed c94c9c12 | per-candidate budget | PARTIAL | N NavClockTest.java:92 | one budget per walk | P2 |
| tests/test_companion_body.py::test_stances_that_failed_are_not_retried_by_the_next_call | removed c94c9c12 | failed stances kept across calls | PARTIAL | N NavigatorStandsTest.java:130 | within a walk only | P2 |
| tests/test_companion_body.py::test_failed_edges_carry_across_the_candidates_of_one_goto | removed c94c9c12 | edge memory across candidates | COVERED | N NavigatorReplanTest.java:27; NavigatorRedirectTest.java:111 | | |
| tests/test_companion_body.py::test_failed_edges_do_not_leak_past_the_goto | removed c94c9c12 | edge memory ends with goto | MISSING-TEST | S Walk.java:39 | by construction only | P2 |
| tests/test_companion_body.py::test_every_walk_shares_the_body_s_failed_edge_memory | removed c94c9c12 | shared edge memory | PARTIAL | S Walk.java:39 | per-Walk by design, no test | P3 |
| tests/test_companion_body.py::test_the_failed_edge_memory_forgets_a_move_whose_blocks_the_body_changed | removed c94c9c12 | change frees an edge | COVERED | N EdgeMemoryTest.java:38; NavigatorReplanTest.java:146 | | |
| tests/test_companion_body.py::test_the_candidate_budget_reaches_the_drive_as_its_progress_limit | removed c94c9c12 | budget passed to drive | PARTIAL | N NavClockTest.java:92 | as per-candidate budget | P2 |
| tests/test_companion_body.py::test_goto_stance_does_not_walk_when_the_server_would_place_from_here | removed c94c9c12 | already in reach: no walk | COVERED | N NavigatorWalkTest.java:194; R SpotsTest.java:195 | | |
| tests/test_companion_body.py::test_stances_prefer_one_that_also_places_the_next_cells_of_the_sweep | removed c94c9c12 | cover ranking | COVERED | R SpotsTest.java:119 | | |
| tests/test_companion_body.py::test_a_stance_inside_a_cell_of_the_sweep_does_not_count_it_covered | removed c94c9c12 | own cell not covered | COVERED | R SpotsTest.java:131 | | |
| tests/test_companion_body.py::test_stance_cover_does_not_outrank_a_walkable_stance | removed c94c9c12 | walkable beats cover | PARTIAL | R SpotsTest.java:93, :119 | combined case not asserted | P3 |
| tests/test_companion_body.py::test_stances_need_a_click_that_gives_the_requested_state | removed c94c9c12 | click gives the state | PARTIAL | R SpotsTest.java:142, :158 | requested-state not asserted | P3 |
| tests/test_companion_body.py::test_stance_cover_counts_a_cell_only_where_its_state_can_be_made | removed c94c9c12 | cover needs makeable state | PARTIAL | R SpotsTest.java:119 | state not asserted | P3 |
| tests/test_companion_body.py::test_a_stance_that_places_only_from_its_exact_centre_ranks_after_a_sound_one | removed c94c9c12 | exact-centre last | COVERED | R StandSearchTest.java:166; SpotsTest.java:158 | | |
| tests/test_companion_body.py::test_goto_stance_rechecks_on_arrival_and_walks_on_when_the_face_is_hidden | removed c94c9c12 | re-check on arrival | PARTIAL | R SpotsTest.java:195 | walk-on not asserted | P2 |
| tests/test_companion_body.py::test_goto_stance_keeps_the_arrival_when_no_other_stance_is_found | removed c94c9c12 | keep arrival if no other stance | PARTIAL | R SpotsTest.java:195 | keep-arrival not asserted | P2 |
| tests/test_companion_body.py::test_a_cell_out_of_sight_from_the_tower_top_has_a_bridge_stance_beside_it | removed c94c9c12 | bridge stance | COVERED | R ScaffoldSpotsTest.java:34, :80 | | |
| tests/test_companion_body.py::test_a_bridge_stance_needs_room_for_the_body | removed c94c9c12 | bridge head room | COVERED | R ScaffoldSpotsTest.java:52 | | |
| tests/test_companion_body.py::test_prop_stances_and_can_place_with_prop_here_solve_hopper_room | removed c94c9c12 | prop stances | COVERED | R ScaffoldSpotsTest.java:124, :141 | | |
| tests/test_companion_body.py::test_can_reach_from_tower_rejects_eye_above_chain_down_face_and_wrong_side | removed c94c9c12 | from-tower refusals | COVERED | R ScaffoldSpotsTest.java:80, :90, :102 | | |
| tests/test_companion_body.py::test_walkable_bfs_ranks_same_side_of_wall_before_walk_around_wall | removed c94c9c12 | walk-reach ranking | PARTIAL | R WalkFloodTest.java:83 (level step costs) | wall-around ordering not asserted | P3 |
| tests/test_companion_body.py::test_pillar_to_disables_partial_walk_away_from_column | removed c94c9c12 | pillar_to partial | OBSOLETE | P (`pillar_to` deleted); T PartialRouteProtectedTest.java:49 | | |
| tests/test_companion_body.py::test_a_build_carrying_scaffolding_climbs_on_scaffolding_only | removed c94c9c12 | scaffolding-only climb | PARTIAL | N PlanRequestsTest.java:79 | only-scaffolding not asserted | P2 |
| tests/test_companion_body.py::test_a_dead_end_is_boxed_in_when_no_move_and_a_ledge_when_its_region_is_small | removed 3f8739ac | boxed-in versus ledge | COVERED | N NavigatorBoxedInTest.java:95, :118; T PartialRouteTest.java:91 | | |
| tests/test_companion_body.py::test_getting_down_clears_the_ledge_too | removed 3f8739ac | drop down from a ledge | COVERED | B BreakOutTest.java:717, :729 | | |
| tests/test_companion_body.py::test_a_dead_end_is_boxed_in_when_no_move_and_shut_in_when_its_region_ran_out | removed c94c9c12 | boxed-in versus shut-in | COVERED | T PartialRouteTest.java:91, :100; N NavigatorBoxedInTest.java:95 | | |
| tests/test_companion_body.py::test_getting_down_clears_shut_in_too | removed c94c9c12 | break-out from shut-in | COVERED | B BreakOutTest.java:158, :147 | | |
| tests/test_companion_body.py::test_getting_down_never_counts_a_spot_the_body_walks_to_anyway | removed c94c9c12 | walkable spot is no drop | PARTIAL | B BreakOutTest.java:427 | exact case not asserted | P2 |
| tests/test_companion_body.py::test_a_stance_tried_from_a_shut_in_region_is_not_held_against_it | removed c94c9c12 | stand tried while shut in is retried | MISSING-TEST | N NavigatorStandsTest.java:130; B BreakOutTest.java:357 | Verified refuted as P1: Java never drops a stand for being boxed in (Ends.drop only after a centring failure, Following.java:146, or unloaded); Ends is per Walk (Walk.java:118,165) so the next goto starts clean. Only the test is missing. | P3 |

## Verification
Checked by: second pass. Gaps checked: 8 (confirmed 6, changed 1, refuted 1). COVERED rows checked: 25 (wrong: 2). OBSOLETE rows checked: 36 (reclassified: 0). STILL-PYTHON reclassified: 0. Names fixed: 115.
Changes:
- test_a_stance_tried_from_a_shut_in_region_is_not_held_against_it PARTIAL P1 -> MISSING-TEST P3: refuted, Java never drops stands for being boxed in and Ends is per Walk.
- test_goto_controller_gives_up_on_a_search_that_never_yields_a_move COVERED -> PARTIAL P2: NavClockTest:38 tests a still body; a never-returning search ends only at NO_GAIN 1200 ticks.
- test_a_hurt_drop_keeps_three_hearts_and_is_put_back COVERED -> PARTIAL P3: policy restore not asserted.
- Hotbar gap P2 -> P3: toHotbar swaps, nothing is lost.
- All 36 OBSOLETE rows have real citations (DECISIONS.md:815-834, py_nav_delete_plan S1, commits 167a0e9f, f6675557); header citations refined to exact lines.
- Python names now carry the tests/test_companion_body.py:: prefix.
