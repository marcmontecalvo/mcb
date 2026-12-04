# 02-gather-dig: digging to stone/ore, strip mining, mining kit, small trees, live gather check script

Python files: tests/test_gather_dig.py, test_gather_strip.py, test_gather_kit.py, test_gather_tree.py, test_check_gather_job.py (+ 7 removed tests) | Java searched: mcb-core/gather (MineBlocks, MineTargets, Candidates, Niche, DepositBook, Strays, DropWatch, FellTree, Rejected, ThrowAway, GatherPlanner.Kit), mcb-core/route (CutRule, RouteGeometry), mcb-core/nav, reach, sim tests, golden/gather | Tests audited: 112 (105 current + 7 removed)
Counts: COVERED 14, PARTIAL 23, MISSING-TEST 3, MISSING-BEHAVIOR 3, OBSOLETE 23, STILL-PYTHON 0, PLUMBING 46

Caveat (corrected by second pass): the Java design has no staircase/Digger/strip: the navigator edits through stone (`Goal.reachToBreakAny`, NavPolicy, route `CutRule`). The staircase is a decision, not an oversight: `docs/migration/gather_port_spec.md:240` ("Q5 strip mining dropped, Q6 staircase NOT ported") and `docs/migration/handoff_gather.md:161` ("no staircase or failure limits; ... strip mining dropped"). No DECISIONS.md entry exists; these two migration docs are the citations. Deep-ore stair-down and `_escape` (B10) are deferred, not decided: handoff_gather.md:95,114 ("revisit after the iron battery").

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first
No P1 remains in this report after verification.

### P2 Deep ore stair-down and buried-escape from a self-dug shaft
- Python: `tests/test_gather_strip.py::test_deep_ore_descends_first_then_one_short_plan`, `::test_known_deep_ore_stairs_down_before_one_plan`; `tests/test_gather_kit.py::test_wrong_tool_underground_crafts_a_pickaxe_and_retries_before_any_escape`.
- Java today: no Digger and no `_escape`; buried targets come from `Candidates.buriedTops` (Candidates.java:49) and the navigator tunnels to them. `GatherScenariosTest#p9StoneUnderSixtyBlocksOfDirtIsReached` (:318) reaches stone under 60 dirt, `#g8APickaxeThatBreaksUndergroundIsMadeAgainThere` (:328) covers craft-and-resume underground.
- Status: MISSING-BEHAVIOR for deep-ore stair-down (deferred, handoff_gather.md:114); PARTIAL for the rest.
- Proposed Java test: `gather/GatherScenariosTest#aBodyInAShaftItDugClimbsOutWhenTheToolBreaks` - body 20 blocks down loses its only pickaxe; expect craft and resume, or a named stop reason, never a stall.
- Verified: changed (P1 -> P2: the navigator reaches buried targets directly and the descent is a recorded deferral, not a loss).

### P2 Dig paths never enter lava or flooded cells
- Python: `tests/test_gather_dig.py::test_stair_stops_at_lava_without_breaking_it_but_digs_past_water` and the four other water-stance stair tests, removed `test_stair_stops_at_liquid_without_breaking_it` (3976b8d3).
- Java today: `CutRule.java:15-70` `allows()` refuses a neighbour that is unknown or would flood (a fluid below is fine); `CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter` (:64-67) asserts water; `RouteGeometry.java:15` HAZARDS (lava, fire) are kept out of route cells; ore beside water or lava is left (`g7OreBesideWaterAndLavaIsLeft` :225; `DepositBook.java:127`). Lava is not asserted by name in CutRuleTest (unproven).
- Status: PARTIAL
- Proposed Java test: `route/CutRuleTest#aWallWithLavaBehindIsNotCut`.
- Verified: changed (P1 -> P2: the rule exists and water is asserted; only the lava case lacks a test).

### P3 Gravel refilling a dug cell, and a plugged break
- Python: `test_gravel_falling_into_a_dug_cell_does_not_end_the_step`, `test_a_plugged_break_is_a_soft_reason_not_a_hard_failure`.
- Java today: `GatherScenariosTest#g7GravelFallsIntoTheWayDown` (:237, gravel and sand column over iron, `.done()`); `CutRule.fallingOn` prices and digs the stack above (owner ruling: gravel is no hazard); `AbilitiesTest.java:48-50` fall costs; `Rejected` expires after 600 ticks or 4 cells, so a plugged break is soft.
- Status: PARTIAL (was MISSING-TEST)
- Verified: changed (P1 MISSING-TEST -> P3 PARTIAL: g7GravelFallsIntoTheWayDown asserts the scenario).

### P2 Removed stall tests
- `test_stuck_guard_fails_a_goto_that_does_not_move` and `test_a_map_upload_in_progress_is_not_a_search_stall` (c94c9c12, "companion walks run on the Java goto"): Java goto and `StallWatch`/`UsefulWork` own this; neither situation asserted in what I read. MISSING-TEST.
- Verified: confirmed (commit citation checked).

### P2 Other partials
- Failed ore dig retried within a budget: `Rejected` exists, budget not asserted. Verified: confirmed.
- Dirt from the descent not counted as stone: staircase dropped, so OBSOLETE; reach measured from the work site stays on the `CandidatesTest` goldens (:19, :46). Verified: changed (dirt row to OBSOLETE).
- Local spare craft with a carried table: `GatherPlanner.Kit` carries spares (`GatherPlannerGoldenTest.java:52`, `ReplacementPlanTest.java:329`); field craft not asserted. Verified: confirmed.
- Resume underground (strip): Java restarts surface search rings (`Explore.java`); strip is dropped (Q5) so this only matters after a shaft dig; MISSING-BEHAVIOR P2. Verified: confirmed.
- Depth cap: stair depth cap goes with the staircase (OBSOLETE). Verified: changed (MISSING-BEHAVIOR -> OBSOLETE).
- Any tool tier digs (removed 18450385): ToolWearTest :27,35 asserts breakage, not tier choice; was COVERED, now PARTIAL P3. Verified: changed.
- Station placement asks for a precise stance: `GatherStationNicheTest` covers niches only. P3. Verified: confirmed.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_gather_dig.py::test_empty_inventory_to_stone_pickaxe_digs_down_for_cobblestone | current | no tools, digs down for cobble | PARTIAL | GatherScenariosTest p9 cobble family :277-318 | straight reach only | P2 |
| tests/test_gather_dig.py::test_stair_stops_at_lava_without_breaking_it_but_digs_past_water | current | stair stops at lava, passes water | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 | path-time refusal unasserted | P2 |
| tests/test_gather_dig.py::test_stair_never_digs_unknown_cells_or_straight_down | current | stair avoids unloaded and straight-down | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) | nav owns |  |
| tests/test_gather_dig.py::test_stair_stops_at_the_depth_cap | current | stair depth cap | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| tests/test_gather_dig.py::test_drops_out_of_reach_are_collected_by_stepping_onto_them | current | stray drops walked to | COVERED | CollectDriftTest:39-56; StraysTest |  |  |
| tests/test_gather_dig.py::test_starter_tools_plan | current | starter tools plan | COVERED | GatherPlannerGoldenTest (starterTools); HeldStockPlanTest |  |  |
| tests/test_gather_dig.py::test_stair_digs_through_gravel_until_the_dug_cells_stay_empty | current | gravel refill retried | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| tests/test_gather_dig.py::test_climb_never_breaks_a_block_under_gravel_over_its_own_head | current | climb safe under gravel | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| tests/test_gather_dig.py::test_descend_heads_for_the_target_side | current | descent direction | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| tests/test_gather_dig.py::test_dirt_broken_by_the_stair_is_not_counted_as_mined_stone | current | dirt not counted as stone | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) | stair dirt case unasserted |  |
| tests/test_gather_dig.py::test_surface_stone_touching_lava_is_never_mined | current | stone beside lava skipped | PARTIAL | g7OreBesideWaterAndLavaIsLeft :225 (ore); Candidates.java:55 | stone not asserted | P2 |
| tests/test_gather_dig.py::test_planner_digs_to_buried_stone_when_digging_is_allowed | current | buried stone reached | COVERED | GatherScenariosTest#p9StoneUnderSixtyBlocksOfDirtIsReached :318 |  |  |
| tests/test_gather_dig.py::test_buried_tops_skip_columns_under_liquid_and_far_or_deep_ones | current | buried tops filter | COVERED | CandidatesTest#pythonWorlds :19 | golden |  |
| tests/test_gather_dig.py::test_replan_crafts_the_wooden_shovel_before_mining_stone | current | shovel before stone | PARTIAL | ReplacementPlanTest; ToolWearPlanTest:39-127 | shovel case unasserted | P2 |
| tests/test_gather_dig.py::test_drops_caught_in_the_canopy_are_not_walked_to | current | canopy drops skipped | COVERED | DropWatchTest; SunkDropRulesTest |  |  |
| tests/test_gather_dig.py::test_buried_iron_is_reached_by_a_planned_dig_not_a_staircase | current | buried iron by planned dig | PARTIAL | MineAnyTest; GatherScenariosTest :418 | deep iron dig unasserted | P2 |
| tests/test_gather_dig.py::test_a_failed_ore_dig_is_retried_until_the_dig_budget_runs_out | current | retry then give up | PARTIAL | Rejected.java; MineAnyTest | budget unasserted | P2 |
| tests/test_gather_dig.py::test_ore_under_the_feet_is_not_mined_over_a_cave | current | no mining under feet over cave | MISSING-TEST | Candidates.java:46 (solid below) |  | P2 |
| tests/test_gather_dig.py::test_underground_reach_is_measured_from_the_work_site_not_the_bot | current | reach from site | PARTIAL | CandidatesTest#pythonRanges :46 |  | P2 |
| tests/test_gather_dig.py::test_buried_tops_include_ore_a_little_above_the_work_site | current | tops above site | COVERED | CandidatesTest#pythonRanges :46 | golden |  |
| tests/test_gather_dig.py::test_a_block_dug_to_is_within_mining_reach | current | dug-to block in reach | OBSOLETE | navigator reachToBreakAny replaces dig_to; gather_port_spec.md:240; handoff_gather.md:161 |  |  |
| tests/test_gather_dig.py::test_collect_stops_once_enough_is_held | current | collect stops at count | COVERED | CollectDriftTest; StopShortAccountingTest |  |  |
| tests/test_gather_dig.py::test_stair_stops_at_seagrass_and_ceiling_water | current | stop at seagrass/ceiling water | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 |  | P2 |
| tests/test_gather_dig.py::test_stair_stops_before_a_water_stance_instead_of_failing_the_walk | current | water stance soft stop | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 |  | P2 |
| tests/test_gather_dig.py::test_stair_refuses_a_stance_whose_face_is_water | current | refuse water-face stance | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 |  | P2 |
| tests/test_gather_dig.py::test_stair_does_not_walk_into_a_flooded_stance_nor_back_onto_it | current | flood avoidance | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 |  | P2 |
| tests/test_gather_dig.py::test_gravel_falling_into_a_dug_cell_does_not_end_the_step | current | gravel refill | PARTIAL | GatherScenariosTest#g7GravelFallsIntoTheWayDown :237 (gravel+sand over iron, done); CutRule.fallingOn; AbilitiesTest :48-50; Rejected expires |  | P3 |
| tests/test_gather_dig.py::test_a_plugged_break_is_a_soft_reason_not_a_hard_failure | current | plugged break soft | PARTIAL | GatherScenariosTest#g7GravelFallsIntoTheWayDown :237 (gravel+sand over iron, done); CutRule.fallingOn; AbilitiesTest :48-50; Rejected expires |  | P3 |
| removed 3976b8d3 test_stair_stops_at_liquid_without_breaking_it | removed 3976b8d3 | stair stops at liquid | PARTIAL | CutRule.java:15-70 allows() refuses unknown or flooding neighbour; CutRuleTest#nothingIsCutThatAFluidOrTheUnknownWouldEnter :64-67 (water); RouteGeometry.java:15 HAZARDS (lava) kept out of route cells; g7OreBesideWaterAndLavaIsLeft :225 |  | P2 |
| removed c94c9c12 test_stuck_guard_fails_a_goto_that_does_not_move | removed c94c9c12 | non-moving goto fails | MISSING-TEST | Java goto, StallWatch | check companion tests | P2 |
| removed 3976b8d3 test_stair_does_not_step_under_gravel_over_the_dug_column | removed 3976b8d3 | no step under gravel | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| removed 18450385 test_planner_digs_with_any_tier_of_the_tool | removed 18450385 | any tool tier digs | PARTIAL | ToolWearTest :27,35 tests breakage, not tier choice; ToolWearPlanTest:100-111 (stone pickaxe) |  | P3 |
| removed c94c9c12 test_a_map_upload_in_progress_is_not_a_search_stall | removed c94c9c12 | map upload not a stall | MISSING-TEST | UsefulWork, StallWatch |  | P2 |
| tests/test_gather_strip.py::test_target_height_and_border_helpers | current | strip helpers | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_strip_descends_tunnels_the_border_and_mines_iron_and_coal | current | strip run | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_specific_leaves_coal_and_count_stops_the_strip | current | strip count stop | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_no_pickaxe_is_missing_tool | current | no pickaxe, missing_tool | PARTIAL | ToolPolicy; planner crafts pickaxe | reason unasserted | P2 |
| tests/test_gather_strip.py::test_gravel_ceiling_is_mined_and_the_leg_continues | current | gravel ceiling in strip | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_blocked_connector_turns_the_other_way_and_legs_are_logged | current | strip connector | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_no_planned_dig_after_the_strip | current | no dig after strip | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_deep_ore_descends_first_then_one_short_plan | current | deep ore descent | MISSING-BEHAVIOR | no descent in MineBlocks/MineTargets; deferred: handoff_gather.md:114 (B10, revisit after iron battery); p9StoneUnderSixtyBlocksOfDirtIsReached :318 reaches 60 dirt |  | P2 |
| tests/test_gather_strip.py::test_failed_ore_is_tried_once_nearest_3d_first | current | nearest first, once | PARTIAL | MineTargets order; Rejected |  | P2 |
| tests/test_gather_strip.py::test_vision_off_short_descent_logs_retries_and_never_digs_to_buried_ore | current | blind: no digging to unseen ore | PARTIAL | GatherScenariosTest#ironNobodySeesIsLookedFor :418 |  | P2 |
| tests/test_gather_strip.py::test_known_deep_ore_stairs_down_before_one_plan | current | stair-down for known deep ore | MISSING-BEHAVIOR | handoff "not matched yet"; deferred: handoff_gather.md:114 (B10, revisit after iron battery); p9StoneUnderSixtyBlocksOfDirtIsReached :318 reaches 60 dirt |  | P2 |
| tests/test_gather_strip.py::test_inventory_full_is_the_real_slot_state_not_a_guess | current | real slot state | COVERED | GatherScenariosTest#aFullBodyInTheOpenThrowsAwayWhatItDigsThrough :338; ThrowAway |  |  |
| tests/test_gather_strip.py::test_floor_hole_is_bridged_not_a_leg_end | current | bridge floor hole | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_vein_cell_refused_before_its_neighbour_is_mined_is_retried | current | refused vein cell retried | PARTIAL | Rejected; MineAnyTest |  | P2 |
| tests/test_gather_strip.py::test_bridge_places_from_the_current_stance_when_no_other_stance_exists | current | bridge stance | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_failed_approach_to_the_chunk_border_still_runs_the_legs | current | strip border | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_strip_that_dug_no_tunnel_reports_its_own_stop_reason | current | strip stop reason | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_ore_touching_the_descent_staircase_is_mined | current | ore beside stair | OBSOLETE | gather_port_spec.md:240 (Q6 staircase not ported); handoff_gather.md:161 (no staircase) |  |  |
| tests/test_gather_strip.py::test_skipped_strip_underground_resumes_in_place_not_on_surface_rings | current | resume underground | MISSING-BEHAVIOR | Explore.java surface rings only |  | P2 |
| tests/test_gather_strip.py::test_step_that_arrived_without_moving_walks_to_the_cell_centre | current | arrival centring | OBSOLETE | nav Env.java:70 centring; navigator replaces the Python walker (18450385 S6) |  |  |
| tests/test_gather_strip.py::test_tunnel_does_not_loop_on_steps_that_never_advance | current | no tunnel loop | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_strip.py::test_bridge_within_reach_does_not_probe_stances | current | bridge optimisation | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_kit.py::test_plan_carries_spares_table_and_logs_before_ore | current | kit plan order | COVERED | GatherPlannerGoldenTest:52 (kit rows) |  |  |
| tests/test_gather_kit.py::test_raw_iron_goal_keeps_stone_tools_and_never_smelts | current | raw iron keeps tools | COVERED | GatherPlannerGoldenTest; HeldStockPlanTest |  |  |
| tests/test_gather_kit.py::test_pickaxe_breaks_below_and_is_crafted_with_the_carried_table | current | craft with carried table | PARTIAL | GatherScenariosTest#g8APickaxeThatBreaksUndergroundIsMadeAgainThere :328 | carried-table detail | P2 |
| tests/test_gather_kit.py::test_a_spare_is_crafted_locally_while_the_same_pickaxe_is_held | current | local spare craft | PARTIAL | ReplacementPlanTest:329 |  | P2 |
| tests/test_gather_kit.py::test_coal_is_taken_along_the_strip_only_when_the_plan_needs_it | current | coal on strip | OBSOLETE | gather_port_spec.md:230,240 (Q5 strip dropped); handoff_gather.md:161 |  |  |
| tests/test_gather_kit.py::test_kit_gathers_and_crafts_all_come_before_the_first_ore | current | kit before ore | COVERED | GatherPlannerGoldenTest |  |  |
| tests/test_gather_kit.py::test_wrong_tool_underground_crafts_a_pickaxe_and_retries_before_any_escape | current | wrong tool underground | PARTIAL | g8 :328 | no escape concept | P2 |
| tests/test_gather_kit.py::test_placing_a_station_asks_for_a_precise_stance | current | precise stance for station | PARTIAL | GatherStationNicheTest |  | P3 |
| tests/test_gather_tree.py::test_one_tree_is_felled_whole_though_three_logs_were_needed | current | whole tree felled | COVERED | FellTreeTest#theWholeTreeComesDownForAFewLogs :52 |  |  |
| tests/test_gather_tree.py::test_the_first_tree_is_cleared_before_the_second_is_touched | current | tree by tree order | COVERED | FellTreeTest#theNextTreeIsLeftWhenOneWasEnough :63 |  |  |
| tests/test_gather_tree.py::test_a_2x2_trunk_is_cut_only_to_the_need | current | giant trunk cut to need | COVERED | FellTreeTest#aGiantIsTakenLogByLog :223 |  |  |
| tests/test_check_gather_job.py::test_defaults_are_the_battery_iron_entry_and_every_case | current | live check defaults | PLUMBING | scripts/check-gather-job.py | CLI defaults |  |
| tests/test_check_gather_job.py::test_only_runs_the_named_cases_in_table_order | current | case selection | PLUMBING | same | arg parsing |  |
| tests/test_check_gather_job.py::test_an_unknown_case_is_refused | current | unknown case refused | PLUMBING | same | arg parsing |  |
| tests/test_check_gather_job.py::test_every_case_has_a_timeout_and_the_job_cases_a_want | current | case table shape | PLUMBING | same | table shape |  |
| tests/test_check_gather_job.py::test_the_pickaxe_cases_start_empty_handed | current | pickaxe case kit | PLUMBING | same | live scenario def |  |
| tests/test_check_gather_job.py::test_the_iron_cases_bring_two_stone_pickaxes_and_sixteen_logs | current | iron case kit | PLUMBING | same | live scenario def |  |
| tests/test_check_gather_job.py::test_the_iron_multi_body_cases_kit_each_joiner_with_a_stone_pickaxe | current | joiner kit | PLUMBING | same | live scenario def |  |
| tests/test_check_gather_job.py::test_the_log_case_joiners_stay_empty_handed | current | log joiner kit | PLUMBING | same | live scenario def |  |
| tests/test_check_gather_job.py::test_the_full_inventory_kit_leaves_exactly_one_slot_free | current | full-inventory kit | PLUMBING | same; Java analogue GatherScenariosTest :338 | live scenario def |  |
| tests/test_check_gather_job.py::test_the_full_inventory_case_walls_the_body_in_dirt | current | full-inventory scene | PLUMBING | same | live scenario def |  |
| tests/test_check_gather_job.py::test_the_job_payload_carries_want_and_case_extras | current | job payload | PLUMBING | same | JSON shape |  |
| tests/test_check_gather_job.py::test_two_bodies_pass_on_their_sum_and_each_share_is_recorded | current | multi-body verdict | PLUMBING | same; sharing in DepositSeatsTest | verdict maths |  |
| tests/test_check_gather_job.py::test_the_drop_passes_only_on_the_exact_count_both_ways | current | drop verdict | PLUMBING | same | verdict maths |  |
| tests/test_check_gather_job.py::test_blind_radius_is_one_short_of_the_nearest_ore | current | blind radius helper | PLUMBING | same; Java analogue :418 | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_radius_caps_at_sixteen_when_no_ore_is_in_the_dump | current | blind radius cap | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_radius_refuses_ore_within_reach | current | blind radius refusal | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_the_scan_box_fits_one_region_dump | current | scan box | PLUMBING | same | transport limit |  |
| tests/test_check_gather_job.py::test_the_battery_runs_every_case_on_its_own | current | battery wiring | PLUMBING | scripts/run-battery.py | wiring |  |
| tests/test_check_gather_job.py::test_fast_qualification_skips_the_long_gather_jobs | current | qualification wiring | PLUMBING | same | wiring |  |
| tests/test_check_gather_job.py::test_the_launcher_takes_the_check_flags | current | launcher flags | PLUMBING | same | CLI flags |  |
| tests/test_check_gather_job.py::test_the_full_inventory_shell_has_a_floor | current | full-inventory shell | PLUMBING | same | scene def |  |
| tests/test_check_gather_job.py::test_lay_returns_the_cells_it_replaced | current | scene undo | PLUMBING | same | lab helper |  |
| tests/test_check_gather_job.py::test_a_pickaxe_case_starts_one_job_and_reads_the_inventory | current | pickaxe case driver | PLUMBING | same | FakeBridge driver |  |
| tests/test_check_gather_job.py::test_nothing_is_asked_of_the_body_before_the_home_move_settles | current | home move ordering | PLUMBING | same | driver ordering |  |
| tests/test_check_gather_job.py::test_a_refused_drop_says_why | current | drop refusal message | PLUMBING | same | lab wording |  |
| tests/test_check_gather_job.py::test_the_chest_case_reads_the_chest_and_removes_it | current | chest case | PLUMBING | same; Java DeliveryChest/Deliveries tests | live scenario |  |
| tests/test_check_gather_job.py::test_the_scene_is_laid_where_the_body_stands | current | scene placement | PLUMBING | same | lab helper |  |
| tests/test_check_gather_job.py::test_blind_start_is_the_ground_farthest_from_ore | current | blind start pick | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_start_keeps_the_start_when_it_is_as_good | current | blind start keep | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_start_stands_on_solid_ground_only | current | blind start ground | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_start_without_ground_is_the_start | current | blind start fallback | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_blind_start_sees_no_farther_than_the_dump_shows | current | blind start dump limit | PLUMBING | same | scenario helper |  |
| tests/test_check_gather_job.py::test_the_blind_case_moves_to_ground_out_of_reach_of_ore | current | blind case move | PLUMBING | same | driver |  |
| tests/test_check_gather_job.py::test_the_blind_case_refuses_ground_with_ore_in_reach | current | blind case refusal | PLUMBING | same | driver |  |
| tests/test_check_gather_job.py::test_the_blind_case_sends_its_vision | current | blind vision payload | PLUMBING | same | JSON shape |  |
| tests/test_check_gather_job.py::test_thrown_sums_what_the_drop_events_recorded | current | thrown count | PLUMBING | same | event reading |  |
| tests/test_check_gather_job.py::test_thrown_is_empty_when_nothing_was_thrown | current | thrown empty | PLUMBING | same | event reading |  |
| tests/test_check_gather_job.py::test_thrown_reads_a_recorded_event_as_the_log_holds_it | current | thrown event shape | PLUMBING | same | event reading |  |
| tests/test_check_gather_job.py::test_the_full_inventory_case_walls_in_and_restores | current | full-inventory driver | PLUMBING | same | driver |  |
| tests/test_check_gather_job.py::test_the_full_inventory_case_reports_the_throws_not_the_count_difference | current | throws reported | PLUMBING | same | verdict maths |  |
| tests/test_check_gather_job.py::test_the_full_inventory_case_says_when_it_threw_nothing | current | no-throw message | PLUMBING | same | wording |  |
| tests/test_check_gather_job.py::test_the_drop_case_counts_both_ways | current | drop case driver | PLUMBING | same | driver |  |
| tests/test_check_gather_job.py::test_three_bodies_join_one_job_and_get_their_own_kit | current | three-body driver | PLUMBING | same | driver |  |
| tests/test_check_gather_job.py::test_two_bodies_join_one_job_and_count_together | current | two-body driver | PLUMBING | same | driver |  |
| removed 4bf2dc33 test_a_chest_case_reads_the_chest_not_the_body | removed 4bf2dc33 | chest case reads chest | PLUMBING | check-gather-job.py | replaced by chest-case test |  |
| removed e435b7f9 test_the_blind_case_refuses_a_start_with_ore_in_reach | removed e435b7f9 | blind case refuses start | PLUMBING | check-gather-job.py | replaced by blind_start tests |  |


## Verification
Checked by: second pass. Gaps checked: 9 (confirmed 3, changed 6, refuted 0). COVERED rows checked: 14 (wrong: 1). OBSOLETE rows checked: 23 (reclassified: 0; 7 stair rows moved in from PARTIAL/MISSING with gather_port_spec.md:240 and handoff_gather.md:161 citations, 7 strip rows now cite gather_port_spec.md:230,240). STILL-PYTHON reclassified: 0. Names fixed: 112. Changes: test_stair_* (staircase mechanics, depth cap, climb under gravel, gravel stair) MISSING/PARTIAL -> OBSOLETE: staircase not ported by decision (gather_port_spec.md:240); test_stair_stops_at_lava.. and water stance rows P1 -> P2 PARTIAL: CutRule/CutRuleTest/RouteGeometry HAZARDS; gravel refill and plugged break MISSING-TEST P1 -> PARTIAL P3: g7GravelFallsIntoTheWayDown; deep-ore stair-down P1 -> P2 deferred (handoff_gather.md:114); test_planner_digs_with_any_tier_of_the_tool COVERED -> PARTIAL: ToolWearTest asserts breakage, not tier.
