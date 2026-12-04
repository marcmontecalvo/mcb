# 13b-nav-planner-session: planner session, plan sets, background planning, map transport, grid cache, collision geometry, waypoints, pathing grid

Python files: tests/test_plan_sets.py, test_planner_session.py, test_planning_worker.py, test_production_planner_boundary.py, test_production_planner_integration.py, test_background_navigation.py, test_grid_cache.py, test_collision_geometry.py, test_planner_map_transport.py, test_pathing_grid.py, test_waypoints.py | Java searched: mcb-core/nav (Navigator*, PlanRequests, Progress, RouteFeed, StartNode, NavClock, EdgeMemory, TerrainBlocks, Arrival), mcb-core/route (PartialRoute*, RouteGeometry), mcb-core/companion (GotoJob), mcb-body (PlanSets, PlannerMap, RouteMotor tests) | Tests audited: 110
Counts: COVERED 16, PARTIAL 26, MISSING-TEST 4, MISSING-BEHAVIOR 7, OBSOLETE 36, STILL-PYTHON 0, PLUMBING 21

Context that decides many rows. The Python planner client (planner_session, planner_map_transport, plan_sets, planner_set/plan_route framing) was deleted in S6 (18450385); the Java body side (PlanSets, PlannerMap, the `planner_set`/`planner_map` ops in BodyRuntime) has no sender and is itself marked for deletion in S7 (docs/migration/py_nav_delete_plan.md:220 (S6), :226 (S7 note), :268; docs/ROADMAP.md:66 and :114). Live navigation plans in-process (Navigator, PlanRequests, Progress, RouteFeed, a per-tick PlanBudget slice) and the Python background-planning engine went with 11ce5bf0 ("Java is the only planner"). So client-side wire tests are OBSOLETE or PLUMBING, and only the server-side semantics that Java kept (PlanSets resolve/delta/refuse, PlannerMap snapshots/abort) are compared. The Python world-memory modules (pathing_grid, grid_cache flags, collision_geometry.standable, place_graph) still exist because companion_body, multi_build_session, build_runner and gather_dig use them, but navigation has no Python left and they are not STILL-PYTHON: the second pass reclassified them. pathing_grid, section_codec and spatial memory are REPLACED by the Java LiveWorld (docs/migration/combat_world_port_spec.md:113-115, delete plan :149), so their tests are OBSOLETE; named places move to a Java PlaceBook (combat_world_port_spec.md:117, ROADMAP.md:129), so those rows are MISSING-BEHAVIOR with that future unit; grid_cache and collision_geometry predicates are needed by the Java build stance and reach checks and become MISSING-TEST, PARTIAL or MISSING-BEHAVIOR.

No P1 gap was found: every recovery path that ends or strands a walk (unreachable vs incomplete, no_progress, stuck clocks, boxed-in) has a Java assertion. The Gaps below are P2/P3.

## Gaps

### P2 Waiting for the landing before planning is not asserted
- Verified: confirmed (no nav test drives a walk while airborne; Planning.java:56-57 returns without planning)
- Python: `tests/test_background_navigation.py::test_controller_waits_for_the_start_cell_before_planning` (removed in 11ce5bf0) - a body in the air (no start cell yet) does not send a plan; it plans once it has a start cell.
- Java today: `mcb-core/nav/src/main/java/com/vulpine/mcb/core/nav/Planning.java:56-57` sets `w.airborne` and returns without planning; the comment says the stuck clocks keep running so a body that never lands is a real stall. Also Walk.java:157. No Java test drives a walk while the pose is airborne (grep of nav tests: `ArrivalTest#airborneIsNotArrival` is about arrival only).
- Status: MISSING-TEST
- Proposed Java test: `nav/NavigatorWalkTest#aBodyInTheAirPlansOnlyOnceItHasLanded` - start a goto with the pose airborne for N ticks over solid ground and assert no `plan_started` event until the body is on the ground, then that the walk finishes; second case: never lands, ends `stuck` at the clock limit rather than planning from the air.

### P2 Partial route that starts with an edit, and thin-wall cut partials, at walk level
- Verified: confirmed (NavigatorReachTest:119/:144, PartialRouteProtectedTest:79, RouteFeedTest:93 checked; no edit-first partial at walk level)
- Python: `test_wall_cut_partial_that_starts_with_an_edit_keeps_searching`, `test_thin_wall_cut_walking_partial_keeps_searching`, `test_wall_cut_dead_end_search_resumes_until_unreachable` (all removed in 11ce5bf0) - a cut-short search whose route is walled off (edit first, or a thin wall) keeps searching instead of declaring the walk done or unreachable; a true dead end resumes until unreachable.
- Java today: dead end to unreachable is asserted (`nav/NavigatorReachTest.java:119` `#aBlockInABedrockBoxEndsUnreachableAfterABoundedWalk`), several partial routes for a long climb (`NavigatorReachTest.java:144`), legality of cut-short searches (`route/PartialRouteProtectedTest.java:79`), and the feed asks for an edit at the start (`RouteFeedTest.java:93`). Not asserted: a Navigator walk whose first accepted partial route begins with an edit edge (Progress.accepts, Progress.java:48-55, rejects a partial that gains less than GAIN 17.815 and then the walk ends unreachable via Planning.java:149-).
- Status: PARTIAL (no Navigator-level case with an edit-first or thin-wall partial)
- Proposed Java test: `nav/NavigatorReachTest#aPartialRouteThatStartsWithABreakIsWalkedAndPlansAgain` - a thin wall in front of a goal far beyond the node limit, edits allowed: the walk breaks through, takes at least two partial routes, ends DONE (not unreachable, not no_progress).

### P2 Superseded search and stale cancel
- Verified: confirmed (NavigatorRedirectTest only asserts the redirect waits for the running search)
- Python: `test_superseded_search_is_resubmitted_and_stale_cancel_spares_it`, `test_obsolete_blocked_search_cannot_publish_after_goal_replacement`, `test_cancel_old_goal_cannot_adopt_old_report` (removed 11ce5bf0, 11ce5bf0, 18450385) - a goal replaced mid-search must not adopt the old report, and the cancel of the old search must not cancel the new one.
- Java today: `nav/NavigatorRedirectTest.java:97` `#aSearchUnderWayIsFinishedFirst` asserts the redirect waits for the running search. Not asserted: that the old goal's result is never adopted by the new goal once the search finishes.
- Status: PARTIAL
- Proposed Java test: `nav/NavigatorRedirectTest#theOldGoalsFinishedSearchIsNotAdoptedByTheNewGoal` - redirect to a different goal while a search runs; the route followed and the final reason belong to the new goal only.

### P2 Search incomplete is retried on the changed terrain only
- Verified: confirmed (ProgressTest:99 and NavigatorReachTest:144 prove termination only)
- Python: `test_incomplete_search_retries_after_new_map_snapshot` (removed 11ce5bf0) - an incomplete (node-exhausted) search is retried when the map snapshot changed, not on the same snapshot in a loop.
- Java today: Progress bars (`nav/ProgressTest.java:99` `#whateverTheSearchesOfferTheWalkTakesFinitelyMany`) prove termination; `NavigatorReachTest.java:144` proves a far goal continues in partial routes. Not asserted: re-search after terrain changed under an incomplete result.
- Status: PARTIAL
- Proposed Java test: `nav/NavigatorReplanTest#anIncompleteSearchPlansAgainWhenTheTerrainChanged`.

### P2 Wet start stance and ledge-edge stance
- Verified: confirmed (StartNodeTest:41/:50 are slab and stair starts; no head-wet or plain ledge case)
- Python: `test_wet_route_starts_on_supported_bottom_only_when_head_is_dry`, `test_ledge_edge_stance_uses_the_supporting_cell` (removed 11ce5bf0).
- Java today: `nav/StartNodeTest.java:61` pond rim, `:73` swimming over open water, `:35/:41/:50` slab and stair starts. Not asserted: a body whose head is under water on a supported bottom does not start from the bottom; a plain (non-stair, non-slab) ledge edge starts from the supporting cell.
- Status: PARTIAL
- Proposed Java test: `nav/StartNodeTest#headUnderWaterOnTheBedDoesNotStartFromTheBed` and `#aLedgeEdgeWithTheCentreOverAirStartsFromTheSupportingCell`.

### P2 Route-motor waypoint completion on slab and stair edges
- Verified: confirmed (RouteMotorTest:135-146 and :406-425 cover other slab and stair cases)
- Python: `test_descending_waypoint_survives_trailing_edge_ground_contact`, `test_landing_on_leading_slab_edge_finishes_the_existing_waypoint`, `test_landing_on_lower_stair_half_keeps_the_upper_waypoint` (removed 11ce5bf0).
- Java today: `mcb-body/src/verification/java/com/vulpine/mcb/body/RouteMotorTest.java:406-423` (slab onto scaffolding top, stairs overhead), `:135-146` (wading onto a roofed slab), `:185,:316,:381` (arrival advances). The three specific edge-contact cases are not asserted.
- Status: PARTIAL
- Proposed Java test: `mcb-body/RouteMotorTest` new cases: descending waypoint stays active when only the trailing edge touches ground; landing on the leading edge of a slab finishes the waypoint (next_index advances); landing on a lower stair half keeps the upper waypoint active.

### P2 Bubble column hazard in the Java route geometry
- Verified: confirmed
- Python: `tests/test_grid_cache.py::test_a_bubble_column_is_a_hazard` (current).
- Java today: `mcb-core/route/src/main/java/com/vulpine/mcb/body/RouteGeometry.java:17` lists `minecraft:bubble_column` among hazards; only `reach/BlockTableTest.java:121` asserts it is a liquid.
- Status: MISSING-TEST
- Proposed Java test: `route/RouteGeometryTest#aBubbleColumnIsNeverAStance` (or in PartialRouteTest world): a route through a bubble column cell is not planned.

### P2 Placement against any wall beside the cell, top-slab floor
- Verified: confirmed
- Python: `test_a_block_is_placed_against_any_wall_beside_it`, `test_a_top_slab_or_a_stair_high_half_is_a_floor_edits_start_from` (removed 18450385).
- Java today: placement and stance live in the Java reach/build units (`reach/ReachCheckPlaceTest.java:178` top slab click, `sim/ReachRulesTest.java:112,:132` bottom slab and stairs). Not found: an assertion for "a wall beside the cell is a valid support face for any block" and for a top slab as the floor an edit starts from.
- Status: PARTIAL (not proven, cases not found)
- Proposed Java test: `reach/ReachCheckPlaceTest#aBlockIsPlacedAgainstAnyWallBesideIt` and `#aTopSlabIsAFloorToPlaceFrom`.

### P3 Hanging scaffolding stance for edits
- Verified: confirmed
- Python: `test_a_hanging_scaffolding_cell_is_a_stance_edits_start_from` (removed 18450385).
- Java today: `nav/StartNodeTest.java:102-150` covers the nav start on a hanging plate; edit-stance side not asserted separately.
- Status: PARTIAL
- Proposed Java test: `reach/SpotsTest#aHangingScaffoldingCellIsAStance`.

### Named-place routing through recorded connections (now OBSOLETE, was MISSING-BEHAVIOR P3)
- Verified: changed (MISSING-BEHAVIOR -> OBSOLETE: docs/migration/combat_world_port_spec.md:117 says named places move to a Java PlaceBook and place_graph connections/route are DEAD; no Java behavior wanted)
- Python: `test_going_to_a_named_place_follows_and_records_walked_connections` (removed fb1f55fd), `test_body_records_useful_blocks_and_walks_to_a_named_place` walk half (removed fb1f55fd).
- Java today: `companion/GotoJob.java:143-147` walks straight to the place cell; no `put_connection`/route-through-ford logic anywhere in Java (grep PlaceGraph, Connection in mcb-core finds nothing). Python `go_to` is gone (fb1f55fd: "its follow loop, its target memory and go_to are gone"); `place_graph.put_connection` (src/mclab/place_graph.py:250) has no caller left.
- Status: OBSOLETE (dropped on purpose, combat_world_port_spec.md:117)
- Proposed Java test: only if the feature is wanted: `companion/GotoJobTest#aFarPlaceIsReachedThroughTheKnownFord`; otherwise record as an intentional drop in docs/DECISIONS.md.

### P3 Far walk ends at another height
- Verified: confirmed
- Python: `test_a_far_walk_that_ends_at_another_height_is_not_an_arrival` (removed fb1f55fd).
- Java today: `nav/ArrivalTest.java:54` `#aNeighbouringCellIsNotArrival`, `:65` feet a hair below still count; a body 5 blocks below the goal cell is not asserted to be a failed (not DONE) goto.
- Status: PARTIAL
- Proposed Java test: `companion/GotoJobTest#standingBelowTheGoalCellIsNotArrival`.

### P3 Plan-set server edge cases
- Verified: confirmed (PlanSetsTest:72-104,153 asserts union and removal, not an inline re-add of a removed cell)
- Python: `test_a_cell_removed_then_added_back_is_protected_again`, `test_a_body_that_lost_the_set_gets_it_again_before_planning` (removed 18450385) - server half only.
- Java today: `mcb-body/.../PlanSetsTest.java:82-96` removed cells, `:102` unknown reference refused. Not asserted: the same cell in `_removed` and re-added inline in one request. No Python sender remains, so this matters only until S7 deletes PlanSets.
- Status: PARTIAL
- Proposed Java test: `mcb-body/PlanSetsTest` new case `aCellRemovedAndAddedBackInlineIsProtected` (skip if PlanSets is deleted under S7).

### P3 Terrain forecast after unreachable
- Verified: confirmed
- Python: `test_unreachable_starts_terrain_forecast_with_inventory_and_protection` (removed 18450385).
- Java today: one search with edit rules replaces the Python two-stage unreachable-then-terrain plan (`PlanRequestsTest.java:96` supply cap; `NavigatorOthersTest.java:67` the second search runs only on failure). The Python `terrain_forecast` list has no Java counterpart (grep "forecast" in mcb-core/nav finds nothing).
- Status: PARTIAL
- Proposed Java test: `nav/PlanRequestsTest#theEditPlanCarriesTheInventoryAndProtectedCells` asserting inventory and protected cells reach the built request.

### P3 Named places (Java PlaceBook)
- Verified: new gap from the STILL-PYTHON reclassification (rule 4).
- Python: `tests/test_waypoints.py::test_named_places_add_rename_remove_and_look_up`, `::test_nearest_place_of_a_kind_and_remember_is_idempotent`, `::test_places_written_before_kinds_existed_still_load`, `::test_body_records_useful_blocks`.
- Java today: no place unit; combat_world_port_spec.md:117 and ROADMAP.md:129 plan a small Java PlaceBook (named places only).
- Status: MISSING-BEHAVIOR (future unit: Java PlaceBook)
- Proposed Java test: `PlaceBookTest` with add/rename/remove/lookup, nearest of a kind, idempotent remember, loading old files without kinds, and recording useful blocks.

### P3 Build stance and block-shape predicates (collision_geometry, grid_cache)
- Verified: new gap from the STILL-PYTHON reclassification (rule 4).
- Python: `tests/test_collision_geometry.py::test_off_center_body_checks_partial_side_collision_and_unknown_neighbor`, `::test_stair_support_and_waterlogged_hazard_rejection`, `::test_any_real_shape_topped_within_its_cell_is_a_floor_but_a_fence_is_not`; `tests/test_grid_cache.py::test_only_dry_cells_with_no_collision_are_empty`, `::test_only_dry_whole_boxes_are_full_cubes`.
- Java today: BlockFacts.Fact has fullCube but no test of an empty/full-cube predicate; the Java build stance checks (building/reach) have no off-centre, stair-support or fence-floor assertions. Wading and scaffolding stances are PARTIAL via ArrivalTest.java:93 and StartNodeTest.java:89.
- Status: MISSING-BEHAVIOR (future unit: Java build stance checks) for the three collision rows; MISSING-TEST for the two grid rows.
- Proposed Java test: stance and BlockFacts predicate tests in the build/reach units.

## Full table
| Python test | Origin | Behavior (one sentence) | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_plan_sets.py::test_house_sized_plan_route_fits_one_frame_and_sets_upload_once | removed 18450385 | Large plan_route is framed in one frame with sets uploaded once. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 (S6 deleted client); ROADMAP.md:66 | Java plans in-process; no framing | - |
| tests/test_plan_sets.py::test_protected_cells_reach_the_planner_through_the_reference | removed 18450385 | Protected cells arrive at the planner via a set reference. | COVERED | PlanSetsTest.java:72-80 `PlanSetsTest#main` (reference plus delta union, 1500+ cells) | server half; no sender left | - |
| tests/test_plan_sets.py::test_a_removed_cell_uploads_a_new_set_rather_than_keep_protecting_it | removed 80736eb4 | A cell that left the set is no longer protected. | COVERED | PlanSetsTest.java:88-96 (removed cell not protected) | old client rule replaced by `_removed` | - |
| tests/test_plan_sets.py::test_a_body_that_lost_the_set_gets_it_again_before_planning | removed 18450385 | Set re-uploaded when the body lost it. | PARTIAL | PlanSetsTest.java:102-104 (unknown reference refused) | resend is client side, gone | P3 |
| tests/test_plan_sets.py::test_a_reference_the_body_never_resolves_fails_loudly | removed 18450385 | Unresolvable reference fails loudly, never plans unprotected. | COVERED | PlanSetsTest.java:102-104 (plan_set_unknown) | | - |
| tests/test_plan_sets.py::test_a_new_body_identity_uploads_its_own_sets | removed 18450385 | New body identity gets its own set store. | PLUMBING | n/a | client identity cache | - |
| tests/test_plan_sets.py::test_small_requests_are_sent_unchanged | removed 18450385 | Requests without references pass through unchanged. | COVERED | PlanSetsTest.java:98-100 | | - |
| tests/test_plan_sets.py::test_house_sized_terrain_plan_fits_one_frame_and_keeps_protection | removed 18450385 | Terrain plan with house-size protection keeps it. | COVERED | PlanSetsTest.java:153 (policy.protected_positions by reference) | | - |
| tests/test_plan_sets.py::test_route_and_terrain_plans_share_one_body_store | removed 18450385 | Route and terrain plans share one store per body. | PARTIAL | PlanSetsTest.java:153 uses one PlanSets for both | sharing not asserted separately | P3 |
| tests/test_plan_sets.py::test_logged_uploads_rebuild_the_request_for_offline_replay | removed 18450385 | Logged uploads rebuild the request for replay. | PLUMBING | n/a | replay tool | - |
| tests/test_plan_sets.py::test_a_removed_cell_goes_inline_and_is_no_longer_protected | removed 18450385 | Removed cell is not protected. | COVERED | PlanSetsTest.java:88-96 | | - |
| tests/test_plan_sets.py::test_a_set_that_lost_many_cells_is_uploaded_again | removed 18450385 | Heavily shrunk set is re-uploaded. | PLUMBING | n/a | client heuristic; Java uses `_removed` | - |
| tests/test_plan_sets.py::test_a_cell_removed_then_added_back_is_protected_again | removed 18450385 | Re-added cell is protected again. | PARTIAL | PlanSetsTest.java:82-96 | same-cell re-add not asserted | P3 |
| tests/test_planner_session.py::test_large_request_is_framed_without_losing_protected_cells | removed bdd32d0a | Framed request keeps protected cells. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | client framing deleted S6 | - |
| tests/test_planner_session.py::test_failed_frame_aborts_and_propagates_error | removed 18450385 | Failed frame aborts and raises. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | client deleted | - |
| tests/test_planner_session.py::test_route_policy_is_scoped_to_each_planner_session | removed 18450385 | Route policy is scoped per session. | OBSOLETE | mcb-core/nav/API.md:15 (WalkRules belong to one walk) | | - |
| tests/test_planner_session.py::test_send_and_ack_retries_on_stale_queued_request | removed 18450385 | Client retries a stale queued request. | PLUMBING | n/a | HTTP retry | - |
| tests/test_planner_session.py::test_planner_map_batches_are_pipelined_before_waiting_for_acks | removed 18450385 | Map batches are pipelined. | PLUMBING | n/a | transport pipelining | - |
| tests/test_planner_session.py::test_queue_full_429_is_retried_because_the_request_was_not_admitted | removed 18450385 | 429 queue-full retried. | PLUMBING | n/a | HTTP 429 | - |
| tests/test_planner_session.py::test_detach_skips_route_policy_reset_for_a_dead_body | removed 18450385 | Detach skips reset for a dead body. | PLUMBING | n/a | session cleanup | - |
| tests/test_planner_session.py::test_large_request_is_framed_without_losing_cells | removed 18450385 | Framed request keeps cells. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | | - |
| tests/test_planning_worker.py::test_background_search_keeps_immutable_revision_and_bounds_output | removed 11ce5bf0 | A background search keeps its snapshot revision. | PARTIAL | PlannerMapTest.java:19-22 (old reader unchanged after next generation) | output bound not asserted; worker deleted | P3 |
| tests/test_planning_worker.py::test_obsolete_blocked_search_cannot_publish_after_goal_replacement | removed 11ce5bf0 | Replaced goal's search cannot publish. | PARTIAL | NavigatorRedirectTest.java:97 | see gap | P2 |
| tests/test_planning_worker.py::test_node_exhaustion_is_incomplete_not_a_false_unreachable | removed 11ce5bf0 | Node exhaustion is incomplete, not unreachable. | COVERED | PartialRouteTest.java:91,:100 `#aSearchThatGotFarFromItsStartOrReachedItsGoalWasNotEnclosed`; NavigatorReachTest.java:144 | | - |
| tests/test_planning_worker.py::test_worker_failures_propagate_to_the_motor | removed 11ce5bf0 | Worker thread failures propagate. | OBSOLETE | 11ce5bf0 (planning_worker deleted) | no worker thread; planning runs in the tick | - |
| tests/test_planning_worker.py::test_budgets_rejected_before_worker_admission | removed 11ce5bf0 | Bad budgets refused before the worker. | PLUMBING | n/a | worker admission | - |
| tests/test_production_planner_boundary.py::test_production_imports_do_not_load_python_search_modules | removed 11ce5bf0 | Python search modules not imported. | PLUMBING | n/a | import hygiene | - |
| tests/test_production_planner_boundary.py::test_python_planner_cli_option_is_not_available | removed 11ce5bf0 | No Python planner CLI option. | PLUMBING | n/a | CLI flag | - |
| tests/test_production_planner_integration.py::test_map_ack_report_and_route_commit | removed 18450385 | Map ack, report, route commit flow. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | | - |
| tests/test_production_planner_integration.py::test_prefetch_adopted_after_movement | removed 18450385 | Prefetched plan adopted after moving. | OBSOLETE | 11ce5bf0; nav/API.md:14 (partial routes replace prefetch) | | - |
| tests/test_production_planner_integration.py::test_cancel_old_goal_cannot_adopt_old_report | removed 18450385 | Old goal cannot adopt old report. | PARTIAL | NavigatorRedirectTest.java:97 | see gap | P2 |
| tests/test_production_planner_integration.py::test_unreachable_starts_terrain_forecast_with_inventory_and_protection | removed 18450385 | Unreachable starts a terrain forecast with inventory and protection. | PARTIAL | PlanRequestsTest.java:96; NavigatorOthersTest.java:67 | forecast list gone | P3 |
| tests/test_production_planner_integration.py::test_control_profile_drives_production_planner | removed 18450385 | Control profile drives the planner. | OBSOLETE | py_nav_delete_plan.md:153 (D4 deletes control_profile) | control profile gone | - |
| tests/test_production_planner_integration.py::test_replaced_unfinished_search_cancels_its_body_plan | removed 18450385 | Replaced search cancels body plan. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | body-side plan op gone | - |
| tests/test_production_planner_integration.py::test_dry_terrain_step_holds_unreachable_instead_of_replanning_each_tick | removed 18450385 | Dry terrain step holds unreachable, not replan every tick. | COVERED | NavigatorWalkTest.java:390 `#aGoalNobodyCanWalkToFailsUnreachableAtOnceWithNoHoldTimer` | | - |
| tests/test_background_navigation.py::test_prefetch_is_created_while_moving_and_adopted_at_segment_boundary | removed 11ce5bf0 | Prefetch created while moving. | OBSOLETE | 11ce5bf0; nav/API.md:14 | | - |
| tests/test_background_navigation.py::test_blocked_worker_does_not_block_controls_or_leak_a_cancelled_goal | removed 11ce5bf0 | Blocked worker does not block controls. | OBSOLETE | 11ce5bf0; NavClockTest.java:81 (plan search time not stuck) | single-threaded | - |
| tests/test_background_navigation.py::test_straight_lookahead_stops_at_turn_or_height_change | removed 11ce5bf0 | Straight lookahead stops at turn or height change. | OBSOLETE | 11ce5bf0 (SegmentedController deleted); RouteFeedTest.java:48 windows | | - |
| tests/test_background_navigation.py::test_straight_lookahead_falls_back_when_farther_move_fails_fresh_safety | removed 11ce5bf0 | Lookahead falls back on failed safety. | OBSOLETE | 11ce5bf0 | | - |
| tests/test_background_navigation.py::test_blocked_map_admission_keeps_controls_responsive_and_uses_fresh_safety | removed 11ce5bf0 | Blocked map admission keeps controls responsive. | OBSOLETE | 11ce5bf0 | no map admission | - |
| tests/test_background_navigation.py::test_incomplete_search_retries_after_new_map_snapshot | removed 11ce5bf0 | Incomplete search retried after new snapshot. | PARTIAL | ProgressTest.java:99; NavigatorReachTest.java:144 | see gap | P2 |
| tests/test_background_navigation.py::test_native_handoff_keeps_route_when_python_motor_would_stop | removed 11ce5bf0 | Native handoff keeps route. | OBSOLETE | 11ce5bf0 (Python motor deleted) | | - |
| tests/test_background_navigation.py::test_unsafe_lookahead_cannot_turn_body_away_from_safe_near_waypoint | removed 11ce5bf0 | Unsafe lookahead cannot steer from safe near waypoint. | OBSOLETE | 11ce5bf0; RouteMotor follows waypoint order (RouteMotorTest.java:118) | | - |
| tests/test_background_navigation.py::test_ledge_edge_stance_uses_the_supporting_cell | removed 11ce5bf0 | Ledge-edge body plans from supporting cell. | PARTIAL | StartNodeTest.java:41,:50,:61 | plain ledge not asserted | P2 |
| tests/test_background_navigation.py::test_wall_cut_dead_end_search_resumes_until_unreachable | removed 11ce5bf0 | Wall-cut dead end resumes until unreachable. | COVERED | NavigatorReachTest.java:119 `#aBlockInABedrockBoxEndsUnreachableAfterABoundedWalk` | | - |
| tests/test_background_navigation.py::test_wall_cut_partial_that_starts_with_an_edit_keeps_searching | removed 11ce5bf0 | Edit-first partial keeps searching. | PARTIAL | RouteFeedTest.java:93; NavigatorReachTest.java:144 | see gap | P2 |
| tests/test_background_navigation.py::test_superseded_search_is_resubmitted_and_stale_cancel_spares_it | removed 11ce5bf0 | Superseded search resubmitted; stale cancel spares it. | PARTIAL | NavigatorRedirectTest.java:97 | see gap | P2 |
| tests/test_background_navigation.py::test_controller_waits_for_the_start_cell_before_planning | removed 11ce5bf0 | No planning until a start cell. | MISSING-TEST | Planning.java:56-57 | see gap | P2 |
| tests/test_background_navigation.py::test_thin_wall_cut_walking_partial_keeps_searching | removed 11ce5bf0 | Thin wall partial keeps searching. | PARTIAL | PartialRouteProtectedTest.java:79 | see gap | P2 |
| tests/test_background_navigation.py::test_first_search_of_an_attempt_uses_the_full_node_floor | removed 11ce5bf0 | First search uses the full node floor. | PARTIAL | PlanRequestsTest.java:66-67 (10000 with edits, 4000 without) | fixed limit replaces floor | P3 |
| tests/test_background_navigation.py::test_wet_route_starts_on_supported_bottom_only_when_head_is_dry | removed 11ce5bf0 | Wet start uses bottom only if head is dry. | PARTIAL | StartNodeTest.java:61,:73 | head-wet-on-bed case missing | P2 |
| tests/test_background_navigation.py::test_body_on_a_stairs_low_step_plans_from_the_stair_top | removed 11ce5bf0 | Stairs low step plans from stair top. | COVERED | StartNodeTest.java:50 `#sliverOfAStairOverADropStartsFromTheStairTop`, :41 | | - |
| tests/test_grid_cache.py::test_only_dry_cells_with_no_collision_are_empty | current | grid_cache.empty on dry no-collision cells. | MISSING-TEST | BlockFacts.Fact.fullCube exists; no test | see gap | P3 |
| tests/test_grid_cache.py::test_only_dry_whole_boxes_are_full_cubes | current | grid_cache.full_cube on dry whole boxes. | MISSING-TEST | BlockFacts.Fact.fullCube exists; no test | see gap | P3 |
| tests/test_grid_cache.py::test_a_bubble_column_is_a_hazard | current | Bubble column is a hazard. | MISSING-TEST | RouteGeometry.java:17 | see gap | P2 |
| tests/test_grid_cache.py::test_each_block_the_map_prices_as_diggable_names_its_tool | current | Diggable blocks name the right tool. | COVERED | TerrainBlocksTest.java:32 `#everyBlockThePythonPlannerCutsIsOnItWithTheSameTool` (golden python_breakable.json) | FALLING disjointness not asserted | - |
| tests/test_grid_cache.py::test_memoised_grid_answers_like_the_plain_dict | removed 11ce5bf0 | Memoised grid equals dict. | OBSOLETE | 11ce5bf0 (Grid/OverlayGrid memo deleted) | | - |
| tests/test_grid_cache.py::test_overlay_does_not_leak_into_the_shared_memo | removed 11ce5bf0 | Overlay does not leak. | OBSOLETE | 11ce5bf0 | | - |
| tests/test_grid_cache.py::test_the_flags_agree_with_the_predicates | removed 18450385 | Cell flags agree with predicates. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | flags deleted with engine | - |
| tests/test_collision_geometry.py::test_off_center_body_checks_partial_side_collision_and_unknown_neighbor | current | clear_body with off-centre body and unknown neighbour. | MISSING-BEHAVIOR | none | future unit: Java build stance checks; see gap | P3 |
| tests/test_collision_geometry.py::test_stair_support_and_waterlogged_hazard_rejection | current | Stair support; waterlogged hazard rejected. | MISSING-BEHAVIOR | none | future unit: Java build stance checks; see gap | P3 |
| tests/test_collision_geometry.py::test_one_deep_flowing_water_is_a_stance | current | One-deep flowing water is a stance. | PARTIAL | ArrivalTest.java:93 wading arrival | stance predicate itself not asserted | P3 |
| tests/test_collision_geometry.py::test_scaffolding_in_the_feet_cell_does_not_block_a_stance | current | Scaffolding in the feet cell is no block. | PARTIAL | StartNodeTest.java:89 nav start | build stance not asserted | P3 |
| tests/test_collision_geometry.py::test_any_real_shape_topped_within_its_cell_is_a_floor_but_a_fence_is_not | current | Any real shape is a floor, a fence is not. | MISSING-BEHAVIOR | none | future unit: Java build stance checks; see gap | P3 |
| tests/test_collision_geometry.py::test_descending_waypoint_survives_trailing_edge_ground_contact | removed 11ce5bf0 | Descending waypoint survives trailing-edge contact. | PARTIAL | RouteMotorTest.java:320,:406-423 | see gap | P2 |
| tests/test_collision_geometry.py::test_route_tracks_half_block_heights_and_rejects_missing_headroom | removed 11ce5bf0 | Route tracks half-block heights and rejects no headroom. | PARTIAL | RouteFeedTest.java:121; RouteMotorTest.java:135-146,:176 | walking headroom rejection not asserted | P3 |
| tests/test_collision_geometry.py::test_landing_on_leading_slab_edge_finishes_the_existing_waypoint | removed 11ce5bf0 | Leading slab-edge landing finishes waypoint. | PARTIAL | RouteMotorTest.java:406-423 | see gap | P2 |
| tests/test_collision_geometry.py::test_landing_on_lower_stair_half_keeps_the_upper_waypoint | removed 11ce5bf0 | Lower stair-half landing keeps upper waypoint. | PARTIAL | RouteMotorTest.java:406-423 | see gap | P2 |
| tests/test_collision_geometry.py::test_fresh_shape_motor_follows_slabs_but_rejects_changed_and_stale_geometry | removed 11ce5bf0 | Motor follows slabs, rejects changed or stale geometry. | COVERED | RouteMotorTest.java:142 (slab), :643 (stale start), :791-793 (changed destination refuses) | | - |
| tests/test_collision_geometry.py::test_a_top_slab_or_a_stair_high_half_is_a_floor_edits_start_from | removed 18450385 | Top slab or stair high half is an edit floor. | PARTIAL | ReachCheckPlaceTest.java:178; ReachRulesTest.java:132 | top-slab floor not asserted | P2 |
| tests/test_collision_geometry.py::test_a_hanging_scaffolding_cell_is_a_stance_edits_start_from | removed 18450385 | Hanging scaffolding is an edit stance. | PARTIAL | StartNodeTest.java:102-150 | nav start only | P3 |
| tests/test_collision_geometry.py::test_a_block_is_placed_against_any_wall_beside_it | removed 18450385 | Block placed against any wall beside it. | PARTIAL | ReachCheckPlaceTest.java:178 (not exact) | case not found | P2 |
| tests/test_planner_map_transport.py::test_snapshot_deltas_keep_unknown_distinct_and_publish_only_after_ack | removed 18450385 | Unknown cells stay distinct across deltas. | COVERED | PlannerMapTest.java:14-22 (unknown is null; old snapshot intact) | publish-after-ack is client side | - |
| tests/test_planner_map_transport.py::test_frozen_grid_reuses_unchanged_sections_and_sends_only_changed_section | removed 18450385 | Only changed sections are sent. | PLUMBING | n/a | client delta encoding | - |
| tests/test_planner_map_transport.py::test_transfer_acknowledges_commit_and_cancel_aborts_partial_generation | removed 18450385 | Cancel aborts a partial generation. | COVERED | PlannerMapTest.java:26,:41 (abort keeps generation) | server half | - |
| tests/test_planner_map_transport.py::test_transfer_exposes_failed_acknowledgement_and_aborts | removed 18450385 | Failed ack aborts. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | client deleted | - |
| tests/test_planner_map_transport.py::test_superseded_transfer_aborts_without_publishing_partial_map | removed 192b46b7 | Superseded transfer aborts. | COVERED | PlannerMapTest.java:23-26 | server half | - |
| tests/test_planner_map_transport.py::test_encoding_runs_off_thread_but_all_wire_frames_are_sent_by_caller | removed 18450385 | Encoding off thread. | PLUMBING | n/a | threading | - |
| tests/test_planner_map_transport.py::test_lost_commit_ack_is_reconciled_against_body_generation | removed 18450385 | Lost commit ack reconciled. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | | - |
| tests/test_planner_map_transport.py::test_lost_batch_ack_aborts_uncommitted_generation | removed 18450385 | Lost batch ack aborts. | OBSOLETE | same | | - |
| tests/test_planner_map_transport.py::test_unavailable_status_requires_explicit_reset_before_retry | removed 18450385 | Unavailable needs reset. | PLUMBING | n/a | client state | - |
| tests/test_planner_map_transport.py::test_wrong_acknowledgement_generation_fails_closed | removed 18450385 | Wrong ack generation fails closed. | PARTIAL | PlannerMapTest.java:23 (wrong base generation refused) | ack side is client | P3 |
| tests/test_planner_map_transport.py::test_superseded_unstarted_transfer_sends_nothing_and_restarts | removed 18450385 | Unstarted superseded transfer sends nothing. | PLUMBING | n/a | client | - |
| tests/test_planner_map_transport.py::test_new_owner_resumes_acknowledged_transfer_instead_of_resending | removed 18450385 | New owner resumes transfer. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | | - |
| tests/test_planner_map_transport.py::test_transfer_pipelines_batches_then_commits_alone | removed 18450385 | Batches pipelined then commit alone. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_stale_pipelined_frame_restarts_generation_from_its_base | removed 18450385 | Stale pipelined frame restarts. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_rejected_pipelined_frame_still_fails_closed | removed 18450385 | Rejected frame fails closed. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_unchanged_snapshot_commits_locally_without_any_request | removed 18450385 | Unchanged snapshot commits locally. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_close_after_body_despawned_drops_staged_transfer_without_raising | removed 18450385 | Close after despawn does not raise. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_close_still_raises_a_real_abort_failure | removed 18450385 | Close raises real abort failure. | PLUMBING | n/a | | - |
| tests/test_planner_map_transport.py::test_new_owner_restarts_when_resumed_generation_is_rejected | removed 18450385 | New owner restarts on rejected resume. | OBSOLETE | py_nav_delete_plan.md:220 (S6), :268 | | - |
| tests/test_pathing_grid.py::test_predicates_read_identically_through_the_grid | current | Predicates read the same through the grid. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_unknown_and_half_block_coordinates_never_read_as_cells | current | Unknown and half-block coords are no cells. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_flags_match_predicates | current | Flags match predicates. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_snapshots_are_copy_on_write_and_deepcopy_free | current | Copy-on-write snapshots. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_records_keep_provenance_and_position | current | Records keep provenance. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_negative_coordinates_use_their_own_sections | current | Negative coords use own sections. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_unusual_facts_use_exact_keys_or_fail_closed | current | Unusual facts fail closed. | OBSOLETE | docs/migration/combat_world_port_spec.md:113 (pathing_grid REPLACED by LiveWorld), :149 (delete plan) | dropped on purpose; Java LiveWorld replaces the grid | - |
| tests/test_pathing_grid.py::test_route_search_on_grid_matches_dict | removed 11ce5bf0 | Route search on grid equals dict. | OBSOLETE | 11ce5bf0 (route_search deleted) | | - |
| tests/test_waypoints.py::test_named_places_add_rename_remove_and_look_up | current | Named place CRUD. | MISSING-BEHAVIOR | none; combat_world_port_spec.md:117, ROADMAP.md:129 | future unit: Java PlaceBook; see gap | P3 |
| tests/test_waypoints.py::test_nearest_place_of_a_kind_and_remember_is_idempotent | current | Nearest place of kind; remember idempotent. | MISSING-BEHAVIOR | none; combat_world_port_spec.md:117, ROADMAP.md:129 | future unit: Java PlaceBook; see gap | P3 |
| tests/test_waypoints.py::test_places_written_before_kinds_existed_still_load | current | Old place files load. | MISSING-BEHAVIOR | none; combat_world_port_spec.md:117, ROADMAP.md:129 | future unit: Java PlaceBook; see gap | P3 |
| tests/test_waypoints.py::test_body_records_useful_blocks | current | Body records useful blocks as places. | MISSING-BEHAVIOR | none; combat_world_port_spec.md:117 | future unit: Java PlaceBook (companion_body.py:718 records today); see gap | P3 |
| tests/test_waypoints.py::test_a_far_walk_is_one_walk | current | A far walk is one goto round trip. | PLUMBING | n/a | Python walk_far wrapper over Java goto (c94c9c12) | - |
| tests/test_waypoints.py::test_body_records_useful_blocks_and_walks_to_a_named_place | removed fb1f55fd | Records blocks and walks to a named place. | PARTIAL | GotoJobTest.java:37 `#walksToThePlaceAndIsDone` | name lookup stays Python | P3 |
| tests/test_waypoints.py::test_a_far_walk_is_split_into_legs_inside_the_planner_horizon | removed c94c9c12 | Far walk split into legs. | OBSOLETE | c94c9c12 ("every walk is one goto round trip"); NavigatorReachTest.java:144 | partial routes replace legs | - |
| tests/test_waypoints.py::test_a_far_walk_gives_up_when_legs_stop_making_progress | removed c94c9c12 | Far walk gives up with no progress. | COVERED | NavClockTest.java:92 `#aDetourThatKeepsMovingButGainsNothingEndsNoProgressAtTwelveHundred` | | - |
| tests/test_waypoints.py::test_going_to_a_named_place_follows_and_records_walked_connections | removed fb1f55fd | Place walk routes via and records connections. | OBSOLETE | combat_world_port_spec.md:117 (connections/route DEAD); fb1f55fd | dropped on purpose; GotoJob walks straight | - |
| tests/test_waypoints.py::test_a_far_walk_that_ends_at_another_height_is_not_an_arrival | removed fb1f55fd | Different-height end is no arrival. | PARTIAL | ArrivalTest.java:54 | see gap | P3 |
| tests/test_waypoints.py::test_a_leg_over_a_hill_aims_at_the_known_ground_not_the_start_height | removed c94c9c12 | Leg aims at known ground. | OBSOLETE | c94c9c12 (no legs; planner picks heights) | | - |

## Verification
Checked by: second pass. Gaps checked: 13 (confirmed 12, changed 1, refuted 0). COVERED rows checked: 16 (wrong: 0).
OBSOLETE rows checked: 27 (reclassified: 0 of the original; 9 added from other statuses, all cited). STILL-PYTHON reclassified: 18. Names fixed: 110.
Checked: all 16 COVERED rows (cites matched NavigatorWalkTest:390, NavClockTest:81/:92, TerrainBlocksTest:32, PlanSetsTest, PlannerMapTest and others). All 27 original OBSOLETE rows cite py_nav_delete_plan.md (S6 :220/:268, D1-D4 :244-257) or a removal commit; the cite ":259-295" was refined to ":220 (S6), :268". The API.md:15 cite is design text rather than a decision; accepted. "No P1 gap" confirmed: Planning.deadEnd, NavigatorReplanTest:77-95 and the StepMotor deadlines mean no recovery path strands a run.
Changes:
- 7 tests/test_pathing_grid.py rows STILL-PYTHON -> OBSOLETE: combat_world_port_spec.md:113 pathing_grid REPLACED by LiveWorld, :149 deleted.
- tests/test_waypoints.py named-place rows (add_rename_remove, nearest_place_of_a_kind, places_written_before_kinds, test_body_records_useful_blocks) STILL-PYTHON -> MISSING-BEHAVIOR P3: future Java PlaceBook (combat_world_port_spec.md:117, ROADMAP.md:129).
- tests/test_grid_cache.py::test_only_dry_cells_with_no_collision_are_empty and ::test_only_dry_whole_boxes_are_full_cubes STILL-PYTHON -> MISSING-TEST P3: BlockFacts.Fact.fullCube has no test.
- tests/test_collision_geometry.py::test_off_center_body_checks_partial_side_collision_and_unknown_neighbor, ::test_stair_support_and_waterlogged_hazard_rejection, ::test_any_real_shape_topped_within_its_cell_is_a_floor_but_a_fence_is_not STILL-PYTHON -> MISSING-BEHAVIOR P3: Java build stance checks.
- tests/test_collision_geometry.py::test_one_deep_flowing_water_is_a_stance STILL-PYTHON -> PARTIAL P3 (ArrivalTest:93); ::test_scaffolding_in_the_feet_cell_does_not_block_a_stance STILL-PYTHON -> PARTIAL P3 (StartNodeTest:89).
- tests/test_waypoints.py::test_going_to_a_named_place_follows_and_records_walked_connections MISSING-BEHAVIOR P3 -> OBSOLETE: combat_world_port_spec.md:117 connections/route DEAD.
- tests/test_production_planner_integration.py::test_control_profile_drives_production_planner PLUMBING -> OBSOLETE: py_nav_delete_plan.md:153 (D4).
- Names: all 110 rows now tests/test_<file>.py::test_<name>.
