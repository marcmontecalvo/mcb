# 01-gather-run: Python gather runner and fixes, container/fetch/stow, stations, stalls, collection

Python files: tests/test_gather_runner.py, test_gather_fixes.py, test_check_containers_cleanup.py, test_run_build_supply.py, test_run_gather.py | Java searched: mcb-core/gather, supply, reach, trees, sim, building (SupplyCasesTest), mcb-body BodyContainer | Tests audited: 93 (parametrized tests counted once)
Counts: COVERED 11, PARTIAL 35, MISSING-TEST 7, MISSING-BEHAVIOR 5, OBSOLETE 18, STILL-PYTHON 8, PLUMBING 8 (92 rows)

Caveat: the second half of the audit (hunt, smelt, collect, state tests) was done by method-name inventory and targeted greps; the second pass re-read the Java for the gaps, the COVERED rows and the decision citations. Companion's own gather command: JAVA today. `src/mclab/companion_session.py:1790` `gather()` calls `_gather()`, which calls `self._java_job("gather", payload, progress, telling)` (dispatch table at :1240; the docstring says "Run the Java ``gather``"). The module still imports `gather_runner` only for `GatherState`, `hydrate_containers` and `flush_containers` (container-memory state), so the Python `_Exec` runner these tests exercise is no longer the companion's gather path.

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first

### P1 A chest that will not open is not retried (lid clearing, other stance)
- Python: `tests/test_gather_runner.py::test_a_table_on_the_chest_is_broken_and_put_down_elsewhere` (:377, current, run 20261117T013027902540Z) - chest with the crafting table on its lid: withdraw gets cannot_open, the table is broken and re-placed elsewhere, the withdraw is retried and the run ends done.
- Python: `tests/test_gather_runner.py::test_a_chest_out_of_sight_from_one_stance_is_opened_from_another` (:399, current, both params no_line_of_sight / out_of_reach, run 20261121T171016886377Z) - the first container call is refused, the second from a different stance succeeds.
- Java today (each line re-read in the second pass):
  - `mcb-core/supply/src/main/java/com/vulpine/mcb/core/supply/ContainerRun.java:162` settle() default branch: `return end(Kind.BLOCKED, done.reason(), false); // out_of_reach, no_line_of_sight, cannot_open, ...`. A WALK-phase failure ends BLOCKED at :135 (busy/hindered are deferred); PEEK missing_item/inventory_full/container_full ends BLOCKED at :154. No lid or stance logic anywhere in supply/gather main.
  - `supply/.../Fetch.java:264` run() case BLOCKED: `blocked.putIfAbsent`, `skipped.add(cell)`, so the chest is never retried; `markUnreachable` (:209-221) adds it to `unreachable`; :192-195 `String why = markUnreachable(missing); if (why != null && gained().isEmpty()) { finish(Status.FAILED, why);`. Correction to the first pass: the FAILED reason is the container's own reason (e.g. cannot_open), not the literal "unreachable", and only when nothing was gained; otherwise the shortfall is reported (:197-199).
  - `supply/.../Stow.java:143-163` settle(): `if (r.kind() != OK || tookNothing) excluded.add(cell);`.
  - `mcb-core/gather/src/main/java/com/vulpine/mcb/core/gather/Delivery.java:94` only `not_a_container` is forgotten (`supply.forget(cell)`); :96-97 `if (phase == Phase.WALK && Action.hindered(result.reason())) defer(...); else fail(result.reason());`.
  - `mcb-body/src/main/java/com/vulpine/mcb/body/BodyContainer.java:44` `BodyBuild.nearestHit(player, pos)` raises out_of_reach / no_line_of_sight; :51 `if (menu == player.inventoryMenu) throw new BodyActions.Fail("cannot_open");` with no unblocking.
  - Simulator: `mcb-core/sim/.../BodyOps.java:129-141` simulates cannot_open for a full cube above a chest, so the case can be scripted.
  - Only prevention exists: `mcb-core/reach/.../FreeSpot.java:42,58` (lidBelow) and `FreeSpotTest#aChestShulkerOrEnderChestBelowKeepsItsLidClear`. No supply/gather test asserts cannot_open, BLOCKED, no_line_of_sight or out_of_reach at container level; the gather test rig `ActingBody.java` only refuses with out_of_reach, for a far cell.
- Status: MISSING-BEHAVIOR (both), P1.
- Verified: confirmed
- Proposed Java test: `supply/ScriptedOutcomesTest#aTableOnTheChestIsBrokenAndReplacedBeforeTheWithdrawIsRetried` - chest with a block on the lid, first open returns cannot_open; expect the lid block broken, the table put down elsewhere, the open retried and the item fetched, not FAILED.
- Proposed Java test: `supply/ScriptedOutcomesTest#aChestRefusedNoLineOfSightIsOpenedFromAnotherStance` (parameterize no_line_of_sight / out_of_reach) - the second attempt is made from a different stance and succeeds; the job does not skip the chest. Add the same pair for `gather/DeliveryTest` (the deposit trip) and `supply/StowTest`.

### P2 A refused break is not retried at once from another stance; a named blocker is not broken
- Python: `tests/test_gather_runner.py::test_a_wrong_stance_retries_another_stance` (:91), `tests/test_gather_runner.py::test_a_mob_in_the_way_retries_the_same_block_from_another_stance` (:765), `tests/test_gather_fixes.py::test_a_solid_blocker_named_by_no_line_of_sight_is_broken_not_waited_out` (:154) (all current).
- Java today: `gather/.../MineBlocks.java:112-141` settled(): missing_tool calls `toolGone()` (:135); any other break failure calls `targets.reject(target)` (:139); no entity_in_way / no_line_of_sight blocker handling. `Rejected.java` (AGAIN_TICKS=600, SAME_PLACE=4; class comment "From another place, or a while later, the answer may be another") lets the block come back once the body has moved 4 cells or 600 ticks passed, so the block is retried later, not dropped forever. Absent: the immediate other-stance retry and breaking the named blocker. A sole remaining block (last ore of a vein) refused once costs a 600-tick wait. Trees do retry per place (`trees/.../FellTest.java:295 aLogRefusedForEverIsTriedFromEachPlaceAndThenReported`); `MineAnyTest#aBlockThatCannotBeBrokenIsPassedOverAlone` (:136) asserts only the pass-over.
- Status: PARTIAL (was MISSING-BEHAVIOR P1 in the first pass), P2.
- Verified: changed (P1 MISSING-BEHAVIOR -> P2 PARTIAL: the rejection expires, so it delays rather than strands)
- Proposed Java test: `gather/MineBlocksRetryTest#aBreakRefusedOutOfReachIsTriedAgainFromAnotherStance`, `#anEntityInTheWayRetriesTheSameBlockFromAnotherStance`, `#aSolidBlockerNamedByNoLineOfSightIsBrokenFirst`.

### P1 No open-sky escape for a body buried with no tools (sightings and surface bound reclassified)
- Python: `tests/test_gather_runner.py::test_buried_without_tools_climbs_a_staircase_to_open_sky` (:936), `tests/test_gather_fixes.py::test_only_a_missing_tool_runs_the_escape` (:41) (current).
- Java today: no staircase / escape in gather or trees. `docs/migration/handoff_gather.md:95`: "No staircase/Digger/escape and no MAX_DIGS: the navigator edits through stone; revisit after the iron battery" (also :114, :161); `gather_port_spec.md:27,47,61,136` describe the Staircase Task but none was ported. A deliberate but deferred drop, not a permanent one. The navigator's cut route (`route/CutRule`, NAVIGATION_DIRECTION_2026-10-28.md:133 D4: cut-step and staircase are search edges) may cover part of it; the building unit has its own `Openings`/`BreakOut`/`Crew`, a different path. MissingTool ends the item, so a body buried with no tools has no way out.
- Status: MISSING-BEHAVIOR, P1 (buried, no tools). `test_only_a_missing_tool_runs_the_escape` P2.
- Verified: changed (sightings x4 -> OBSOLETE, `gather_port_spec.md:87`; SURFACE_BELOW -> PARTIAL P3; escape confirmed, decision citation added)
- Sightings detail: `gather_port_spec.md:87` "`places.note_sightings/nearest_sighting` (world archive of sightings): live world read" (:85 for explored rings): a documented drop. `Candidates.seenNear` (:26) is used only by `CandidatesTest#pythonRanges`.
- SURFACE_BELOW detail: `Candidates.near(pos, home)` = `inRange(pos, home, 24, 6, 12)` (12 below), used by `DepositBook:164`, golden-tested by `CandidatesTest#pythonRanges` (golden `gen_gather.py:637-650`); Python `SURFACE_BELOW = 12` (`gather_runner.py:100`, fix 340fe881). The bound exists; no gather-flow test.
- Proposed Java test: `gather/EscapeTest#aBodyBuriedWithNoToolsClimbsToOpenSky` (or a navigator cut-route test for the same case); `gather/CandidatesTest#aSurfaceGatherNeverTargetsLogsFarBelowTheFeet`.

### P2 Station recovery cases (downgraded from P1)
- Python: `tests/test_gather_runner.py::test_station_returns_to_worksite_from_one_wide_mine_staircase` (:592), `::test_station_fails_closed_if_worksite_is_unreachable` (:618), `::test_station_scans_table_base_when_body_is_on_top_of_worksite` (:632), `::test_station_gives_the_stance_search_the_block_it_will_place` (:647), `::test_station_retains_item_if_known_worksite_has_no_reachable_stance` (:669) (current).
- Java today: `gather/.../GatherStation.java` claims spots through `supply.spots().near(feet, feet, tried)`; a failed non-hindered spot joins `tried`; niche dig for a wall. `GatherStationNicheTest#aWallWithNothingSafeToDigLeavesTheStationUnplaced` (:175-186) asserts FAILED "no_free_spot", `asked("break")==0` and `count(FURNACE)==1`, so item retention IS asserted. `#anOpenFloorWithNoSpotAndNoWallFailsWithoutDigging` (:277). `#withNoFreeSpotTheUpperWallBesideItIsDugAndTheStationPlacedThere` (:76) covers the one-wide staircase via a niche dig. `HinderedWalkTest#aStationWalkThatWasHinderedKeepsItsSpot` (:150), `#aStationWalkThatGotNowhereStillFails` (:158). `gather_port_spec.md:89` drops `reach_and_do` retry, `precise_stance`, `SPOT_TRIES`, `dig_skip` because "nav Goal.Reach ranks spots and retries itself" (so precise-stance and next-spot rows are OBSOLETE); `:99` drops `PLACE_ROTATE_REASONS` as "Unknown reason, not ported" (a gap, not a decision).
- Status: fails-closed and item retained PARTIAL; return from staircase PARTIAL (niche design); table base scan MISSING-BEHAVIOR (P3); precise stance and next-spot OBSOLETE.
- Verified: changed (P1 -> P2; line numbers corrected; item retention is asserted)
- Proposed Java test: `gather/GatherStationNicheTest#aBodyOnTopOfItsWorksiteScansTheBaseCells`.

### P2 Smaller gaps (grouped)
- `test_a_run_whose_walks_never_arrive_stops_stalled`, `test_arrived_but_fruitless_rings_end_the_task_not_the_watchdog`: PARTIAL. Stall covered by `ProgressTest`/`GatherJobTest#onlyABodyThatMakesNoProgressStalls`; `HinderedWalkTest#walksThatGotNowhereStillEndTheBodyStalled` and `#aBodyHinderedOnEveryExplorationWalkIsEndedByTheStallRule`. Fruitless ring ending "not_found" is `GatherScenariosTest#whereThereIsNoIronTheSearchEnds`. The 400 s bound is not asserted. Verified: confirmed
- `test_an_unreachable_patch_is_skipped_as_a_whole`: PARTIAL (`Rejected`, `MineBlocks` NO_WAY; whole-patch skip not asserted). Verified: confirmed
- `test_explore_rings_walk_the_surface_not_the_origin_plane`, `test_explore_skips_tree_canopy`: `Explore.surfaceNear` (+-24 y scan) has no test. MISSING-TEST. Verified: confirmed
- Hunt group: `HuntAnimals.java:94-95` fails "low_health" at WEAK_HEALTH; :131-134 picks `FightOrder.Tactic.snipe(6,12)` for a bow, else `hunt(tool != null)`. `GatherJobTest:193-210 eatsMostNutritiousFoodThenHunts` asserts the fight order (entity cow, floor 6), so "chases with the fight motor" is COVERED and the health floor PARTIAL. No bow/arrows test and no re-approach test exist (MISSING-TEST). Verified: changed (fight-motor row to COVERED)
- Smelt group: `test_smelt_works_instead_of_waiting_for_the_furnace` is covered by `SmeltingTest#explorationGoesOnWhileAFurnaceCooks` (:107). `idle_work`/`_gather_ahead` are dropped by `gather_port_spec.md:90` ("With several bodies the others work"), so the four pure_gather_smelt / smelt_gather / empty_smelt / partial_ahead rows are OBSOLETE. Only `test_smelt_wait_logs_item_and_reason` (note wording) stays MISSING-TEST P3. Verified: changed (rows to OBSOLETE)
- `test_a_body_that_dies_mid_run_ends_it_died_not_crashed`: `GatherJob.java:258-259` sets the stop to "died" when health <= 0, but no Java test asserts it. MISSING-TEST P2. Verified: changed (PARTIAL -> MISSING-TEST, behavior exists)
- `test_stops_after_consecutive_failures_with_a_report`, `test_only_consecutive_failures_of_one_task_stop_the_run`: `gather_port_spec.md:88` drops `max_failures`/`max_tasks` ("failure limits that strand the planner"), consistent with the user's no-failure-limits rule. OBSOLETE, no gap. Verified: refuted (not a P1 gap)
- Second chest placement gap and chest persistence: PARTIAL, no Java assertion found of a 2 to 4 cell gap. Verified: confirmed

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_gather_runner.py::test_stone_pickaxe_from_an_empty_inventory | current | empty inventory to stone pickaxe | COVERED | GatherScenariosTest#g1StonePickaxeFromNothing (:38) | | |
| tests/test_gather_runner.py::test_iron_pickaxe_smelts_in_a_placed_furnace | current | iron pickaxe via placed furnace | COVERED | GatherScenariosTest#g2IronPickaxeWithCoalAndSmelting (:46) | | |
| tests/test_gather_runner.py::test_unknown_blocks_are_found_by_expanding_rings_and_capped | current | rings 16/32/48/64 capped | PARTIAL | Explore.rings; GatherJobTest#noSourcesExploresWhenAllowed | radii and cap not asserted | P3 |
| tests/test_gather_runner.py::test_a_wrong_stance_retries_another_stance | current | out_of_reach then other stance | PARTIAL | MineBlocks.java:139 reject; Rejected 600 ticks / 4 cells | retried later, not at once | P2 |
| tests/test_gather_runner.py::test_shearing_and_hunting_collect_the_drops_and_reapproach | current | shear/hunt drops collected | PARTIAL | GatherJobTest#shearsOnlyReadyAdults; HuntTest#dropsAreCollectedWhereTheAnimalDied | re-approach unproven | P2 |
| tests/test_gather_runner.py::test_a_hunt_chases_its_animal_with_the_fight_motor | current | fight motor chase | COVERED | GatherJobTest#eatsMostNutritiousFoodThenHunts (:193-210, fight order entity cow, floor 6) | | |
| tests/test_gather_runner.py::test_a_hunt_shoots_its_animal_with_the_bow_when_it_has_arrows | current | bow with arrows | MISSING-TEST | HuntAnimals.java:131 snipe(6,12) | no test found | P2 |
| tests/test_gather_runner.py::test_a_hunt_out_of_arrows_never_swings_the_bow | current | no bow swing without arrows | MISSING-TEST | HuntAnimals.java | no test found | P2 |
| tests/test_gather_runner.py::test_a_hunt_fights_at_once_an_animal_inside_its_radius | current | fight inside radius at once | PARTIAL | HuntTest | unproven | P2 |
| tests/test_gather_runner.py::test_a_hunt_whose_animal_outran_the_fight_approaches_it_again | current | re-approach | MISSING-TEST | HuntAnimals.java | no test found | P2 |
| tests/test_gather_runner.py::test_an_unreachable_animal_is_left_for_another | current | unreachable animal skipped | PARTIAL | HuntTest#animalsThatCannotBeCaughtEndMissing | skip for another not asserted | P2 |
| tests/test_gather_runner.py::test_a_hunt_at_its_health_floor_stops | current | low_health stops hunt | PARTIAL | HuntAnimals.java:94-95; HuntTest#aWeakBodyHealsBeforeItHunts | Java heals first, different design | P2 |
| tests/test_gather_runner.py::test_a_hunt_waits_for_the_drop_of_its_kill_to_show | current | late drop waited for | PARTIAL | ProgressTest#aFallingDropIsWaitedForNotWalkedTo | not for kills | P2 |
| tests/test_gather_runner.py::test_a_hunt_collects_where_the_animal_died_not_where_it_was_seen | current | collect at kill spot | COVERED | HuntTest#dropsAreCollectedWhereTheAnimalDied (:26) | | |
| tests/test_gather_runner.py::test_a_hunt_stops_once_it_holds_what_it_was_for | current | stop at count | PARTIAL | HuntTest | unproven | P3 |
| tests/test_gather_runner.py::test_a_hunt_short_of_its_item_hunts_the_spare_animal | current | spare animal | PARTIAL | HuntTest | unproven | P2 |
| tests/test_gather_runner.py::test_eats_when_hungry_and_holding_food | current | eat when hungry | COVERED | GatherJobTest#eatsMostNutritiousFoodThenHunts; HuntTest#aWeakHungryBodyEatsFirst | | |
| tests/test_gather_runner.py::test_adds_a_food_target_when_starving_without_food | current | hunt food when starving | PARTIAL | GatherJobTest#eatsMostNutritiousFoodThenHunts | no-food case | P2 |
| tests/test_gather_runner.py::test_stops_after_consecutive_failures_with_a_report | current | consecutive failures end run | OBSOLETE | docs/migration/gather_port_spec.md:88 (max_failures/max_tasks dropped) | per-want give-up: ProgressTest#oneUnfindableWantDoesNotEndTheOthers | |
| tests/test_gather_runner.py::test_containers_record_position_and_contents | current | containers recorded | PARTIAL | supply Fetch/Stow ledger tests | persistence not asserted | P3 |
| tests/test_gather_runner.py::test_a_table_on_the_chest_is_broken_and_put_down_elsewhere | current | lid cleared, retry | MISSING-BEHAVIOR | ContainerRun.java:162 BLOCKED; Fetch.java:264 | P1 gap | P1 |
| tests/test_gather_runner.py::test_a_chest_out_of_sight_from_one_stance_is_opened_from_another | current | re-stance on refusal | MISSING-BEHAVIOR | ContainerRun.java:162; Delivery.java:96-97 fail | P1 gap | P1 |
| tests/test_gather_runner.py::test_a_run_whose_walks_never_arrive_stops_stalled | current | stall ends run | PARTIAL | ProgressTest; HinderedWalkTest#walksThatGotNowhereStillEndTheBodyStalled | 400 s bound | P2 |
| tests/test_gather_runner.py::test_arrived_but_fruitless_rings_end_the_task_not_the_watchdog | current | not_found not watchdog | PARTIAL | GatherScenariosTest#whereThereIsNoIronTheSearchEnds | | P2 |
| tests/test_gather_runner.py::test_an_unreachable_patch_is_skipped_as_a_whole | current | skip whole patch | PARTIAL | Rejected, MineBlocks NO_WAY | | P2 |
| tests/test_gather_runner.py::test_explore_rings_walk_the_surface_not_the_origin_plane | current | ring points at surface y | MISSING-TEST | Explore.surfaceNear | no test | P2 |
| tests/test_gather_runner.py::test_a_station_cell_without_support_rotates_to_the_next_free_cell | current | rotate spot | PARTIAL | GatherStation tried set; gather_port_spec.md:99 (PLACE_ROTATE_REASONS "Unknown reason, not ported") | rotation assert not found | P2 |
| tests/test_gather_runner.py::test_station_is_never_put_on_a_chest_or_shulker_box | current | not on chest | COVERED | FreeSpotTest#aChestShulkerOrEnderChestBelowKeepsItsLidClear | spot search, not placement | |
| tests/test_gather_runner.py::test_station_is_never_put_over_a_flower | current | not over flower | COVERED | FreeSpotTest#theCellBelowMustHaveAFaceToClick (poppy, short_grass) | | |
| tests/test_gather_runner.py::test_station_support_is_judged_by_the_real_collision_shape | current | collision shape | COVERED | FreeSpot.hasFace uses world.collision (:54) | by code; no collision-less block test | |
| tests/test_gather_runner.py::test_a_spot_with_no_stance_moves_on_to_the_next_spot | current | next spot on no stance | OBSOLETE | docs/migration/gather_port_spec.md:89 (SPOT_TRIES dropped; nav Goal.Reach ranks spots and retries itself) | | |
| tests/test_gather_runner.py::test_station_returns_to_worksite_from_one_wide_mine_staircase | current | worksite return | PARTIAL | GatherStationNicheTest#withNoFreeSpotTheUpperWallBesideItIsDugAndTheStationPlacedThere (:76) | niche design | P2 |
| tests/test_gather_runner.py::test_station_fails_closed_if_worksite_is_unreachable | current | no_free_spot, item kept | PARTIAL | GatherStationNicheTest#aWallWithNothingSafeToDigLeavesTheStationUnplaced (:175-186); #anOpenFloorWithNoSpotAndNoWallFailsWithoutDigging (:277) | | P2 |
| tests/test_gather_runner.py::test_station_scans_table_base_when_body_is_on_top_of_worksite | current | base scan | MISSING-BEHAVIOR | GatherStation | | P3 |
| tests/test_gather_runner.py::test_station_gives_the_stance_search_the_block_it_will_place | current | precise stance for placed block | OBSOLETE | docs/migration/gather_port_spec.md:89 (precise_stance dropped) | | |
| tests/test_gather_runner.py::test_station_retains_item_if_known_worksite_has_no_reachable_stance | current | item retained | PARTIAL | GatherStationNicheTest (:175-186 count(FURNACE)==1); HinderedWalkTest#aStationWalkThatGotNowhereStillFails (:158) | | P2 |
| tests/test_gather_runner.py::test_smelt_works_instead_of_waiting_for_the_furnace | current | idle work while smelting | COVERED | SmeltingTest#explorationGoesOnWhileAFurnaceCooks (:107) | | |
| tests/test_gather_runner.py::test_collect_waits_once_for_a_drop_already_in_pickup_range (2 params) | current | wait once | COVERED | GatherJobTest#dropInPickupRangeIsWaitedForBeforeAnyWalk (:131), #dropInPickupRangeIsWalkedToOnceTheWaitRunsOut (:159) | | |
| tests/test_gather_runner.py::test_collect_does_other_drops_first_then_retries_a_falling_one_after_a_wait | current | falling drop retried | PARTIAL | ProgressTest#aFallingDropIsWaitedForNotWalkedTo | | P2 |
| tests/test_gather_runner.py::test_collect_gives_up_on_an_item_that_never_lands | current | give up | PARTIAL | CollectDriftTest#aDropThatKeepsDriftingOutOfReachIsGivenUpAfterTwoWalksToIt | never-lands case | P2 |
| tests/test_gather_runner.py::test_a_mob_in_the_way_retries_the_same_block_from_another_stance | current | entity_in_way retry | PARTIAL | MineBlocks.java:139 reject, Rejected; FellTest:295 logs only | retried later | P2 |
| tests/test_gather_runner.py::test_pure_gather_smelt_mines_the_next_plan_item_while_waiting | current | mine next while smelting | OBSOLETE | docs/migration/gather_port_spec.md:90 (idle_work/_gather_ahead dropped: others work) | | |
| tests/test_gather_runner.py::test_pure_gather_smelt_mines_spares_when_no_plan_item_is_left | current | spares | OBSOLETE | docs/migration/gather_port_spec.md:90 | | |
| tests/test_gather_runner.py::test_smelt_gather_does_not_try_distant_known_blocks | current | near 24 | OBSOLETE | docs/migration/gather_port_spec.md:90 | | |
| tests/test_gather_runner.py::test_empty_smelt_work_is_retried_for_a_later_batch | current | retry empty | OBSOLETE | docs/migration/gather_port_spec.md:90 | | |
| tests/test_gather_runner.py::test_smelt_partial_ahead_gather_keeps_remaining_task | current | partial keeps task | OBSOLETE | docs/migration/gather_port_spec.md:90 | | |
| tests/test_gather_runner.py::test_ore_found_while_exploring_is_mined_though_far_from_the_table | current | far ore mined | PARTIAL | GatherScenariosTest | | P2 |
| tests/test_gather_runner.py::test_ore_gather_without_a_harvesting_tool_stops_instead_of_digging | current | missing_tool, no digging | PARTIAL | ToolPolicy; MineBlocks toolGone (:135) | no-dig assertion | P2 |
| tests/test_gather_runner.py::test_buried_without_tools_climbs_a_staircase_to_open_sky | current | escape staircase | MISSING-BEHAVIOR | none; docs/migration/handoff_gather.md:95 "revisit after the iron battery" | P1 group | P1 |
| tests/test_gather_runner.py::test_smelt_wait_logs_item_and_reason | current | smelt_wait note | MISSING-TEST | GatherOps | wording | P3 |
| tests/test_gather_runner.py::test_craft_far_from_the_table_crafts_where_the_body_stands | current | craft in place | PARTIAL | CraftItems; CraftSplitTest | | P2 |
| tests/test_gather_runner.py::test_craft_needing_gathered_stock_still_walks_to_the_station | current | walk to station | PARTIAL | CraftItems | | P2 |
| tests/test_gather_runner.py::test_explore_skips_tree_canopy | current | rings skip canopy | MISSING-TEST | Explore.surfaceNear | | P2 |
| tests/test_gather_runner.py::test_a_new_state_knows_the_chests_a_gather_placed | current | chest persistence | PARTIAL | DeliveryChest | | P3 |
| tests/test_gather_runner.py::test_a_second_chest_is_placed_near_the_first_but_not_touching_it | current | gap 2 to 4 | PARTIAL | DeliveryChest | gap not asserted | P3 |
| tests/test_gather_runner.py::test_a_second_gather_walks_to_the_stored_sighting_instead_of_exploring | current | sighting walk | OBSOLETE | docs/migration/gather_port_spec.md:87 (sightings archive: live world read) | | |
| tests/test_gather_runner.py::test_a_sighting_already_within_reach_is_forgotten_not_walked_to | current | sighting forgotten | OBSOLETE | docs/migration/gather_port_spec.md:87 | | |
| tests/test_gather_runner.py::test_a_gather_kept_near_a_place_ignores_sightings_outside_it | current | near bound | OBSOLETE | docs/migration/gather_port_spec.md:87 | | |
| tests/test_gather_runner.py::test_a_body_that_dies_mid_run_ends_it_died_not_crashed | current | died stop | MISSING-TEST | GatherJob.java:258-259 sets "died" at health <= 0 | no Java assertion | P2 |
| tests/test_gather_runner.py::test_noting_sightings_keeps_the_near_bound_for_the_next_scan | current | near bound kept | OBSOLETE | docs/migration/gather_port_spec.md:87 | | |
| tests/test_gather_runner.py::test_a_surface_gather_never_targets_logs_buried_far_below_the_feet | current | SURFACE_BELOW | PARTIAL | Candidates.near = inRange(.., 24, 6, 12); CandidatesTest#pythonRanges | bound golden-tested, no flow test | P3 |
| tests/test_gather_runner.py::test_dig_for_stone_steps_down_until_stone_shows | removed 8b20de6a | baritone-style dig down | OBSOLETE | 8b20de6a "empty inventory to stone tools live (Baritone-style digging)"; docs/migration/handoff_gather.md:95 (no Digger, navigator edits through stone) | | |
| tests/test_gather_runner.py::test_dig_for_never_digs_into_unknown_cells | removed 8b20de6a | no digging unknown | OBSOLETE | 8b20de6a; handoff_gather.md:95 | | |
| tests/test_gather_runner.py::test_a_run_that_collects_nothing_stops_stalled | removed 461c384f | quiet sweep not stalled | OBSOLETE | 461c384f "a gather ring the body arrived at counts as progress" | rule inverted on purpose; Java ProgressTest | |
| tests/test_gather_runner.py::test_explore_skips_tree_canopy_and_fluid_columns | removed 0473fe7c | rings skip canopy, fluid | PARTIAL | Explore.surfaceNear no test | commit message does not explain the removal | P2 |
| tests/test_gather_fixes.py::test_gravel_does_not_stop_a_stair_step_but_water_and_lava_behind_a_block_does | current | stair check for water/lava | PARTIAL | GatherScenariosTest#g7OreBesideWaterAndLavaIsLeft (:225), #g7GravelFallsIntoTheWayDown (:237) | was OBSOLETE with a weak citation | P3 |
| tests/test_gather_fixes.py::test_only_a_missing_tool_runs_the_escape | current | escape only for missing_tool | MISSING-BEHAVIOR | no escape in Java; handoff_gather.md:95 | follows the escape gap | P2 |
| tests/test_gather_fixes.py::test_explore_fails_when_the_walk_does_not_arrive | current | explore fails if no arrival | PARTIAL | ProgressTest | | P2 |
| tests/test_gather_fixes.py::test_kit_is_planned_at_every_depth | current | kit at each replan | PARTIAL | ToolPolicy; PlanQueryTest | | P2 |
| tests/test_gather_fixes.py::test_only_consecutive_failures_of_one_task_stop_the_run | current | consecutive rule | OBSOLETE | docs/migration/gather_port_spec.md:88 | | |
| tests/test_gather_fixes.py::test_any_log_counts_for_planks_so_the_near_acacia_is_cut_not_the_far_oak | current | any log for planks | PARTIAL | golden/gather/plan.json has acacia; GatherPlannerGoldenTest/PlanQueryTest assert the plan only | run-level "near acacia cut, no far walk" unproven | P2 |
| tests/test_gather_fixes.py::test_candidates_rank_by_yield_per_distance_capped_at_the_need | current | _by_yield ranking | COVERED | CandidatesTest#pythonWorlds (by_yield vs golden) | | |
| tests/test_gather_fixes.py::test_sealed_refuses_water_flowing_water_and_waterlogged_neighbours | current | sealed water check | PARTIAL | MineTargets; GatherScenariosTest#g7 | per-fluid faces not asserted | P2 |
| tests/test_gather_fixes.py::test_a_solid_blocker_named_by_no_line_of_sight_is_broken_not_waited_out | current | break blocker | PARTIAL | MineBlocks.java:139 rejects; Rejected retries later | blocker never broken | P2 |
| tests/test_check_containers_cleanup.py::test_check_clears_its_fixture_in_finally (param) | current | lab check cleanup | PLUMBING | scripts/check-*.py | lab tooling | |
| tests/test_check_containers_cleanup.py::test_enderman_grief_mixin_disables_remapping_for_multi_target_shadow | current | mixin source string | PLUMBING | EndermanGriefMixin.java | mixin metadata check | |
| tests/test_check_containers_cleanup.py::test_check_containers_clears_fixture_block_entities_in_finally | removed 553872ce | fixture cleanup | PLUMBING | 553872ce | lab check cleanup | |
| tests/test_run_build_supply.py::test_the_supply_holds_every_block_of_the_house | current | --supply stock holds house | STILL-PYTHON | scripts/run-build.py supply_contents (:112); building SupplyCasesTest tests fetch, not the stock | Python launcher logic | |
| tests/test_run_build_supply.py::test_the_supply_adds_what_the_plan_takes_on_top_of_the_house | current | plan extras added | STILL-PYTHON | same | | |
| tests/test_run_build_supply.py::test_the_plan_crafts_the_coal_consumers_without_seeing_the_house | current | coal consumers | STILL-PYTHON | same | | |
| tests/test_run_build_supply.py::test_every_coal_form_adds_what_the_plan_still_takes | current | coal forms | STILL-PYTHON | same | | |
| tests/test_run_build_supply.py::test_a_house_with_nothing_to_craft_asks_for_no_plan | current | no plan call | STILL-PYTHON | scripts/run-build.py supply_contents (:126 loop) | was PLUMBING; the same function | |
| tests/test_run_build_supply.py::test_a_plan_with_something_missing_fails_the_supply | current | missing fails supply | STILL-PYTHON | scripts/run-build.py:128-129 | was PLUMBING | |
| tests/test_run_build_supply.py::test_a_supply_that_never_converges_fails | current | loop bound | STILL-PYTHON | scripts/run-build.py:137-138 | was PLUMBING | |
| tests/test_run_build_supply.py::test_the_supply_holds_two_stacks_of_scaffolding_in_the_first_chest | current | scaffolding in chest 1 | STILL-PYTHON | scripts/run-build.py supply_tool_stacks | was PLUMBING | |
| tests/test_run_build_supply.py::test_the_ore_form_hands_over_no_coal_only_ore_and_fuel | removed 35dab3ce | ore form hand-over | OBSOLETE | 35dab3ce "held ore is a source" (HeldStock; HeldStockPlanTest) | | |
| tests/test_run_gather.py::test_each_target_is_one_gather_job_with_the_run_settings | current | launcher job settings | PLUMBING | scripts/run-gather.py | | |
| tests/test_run_gather.py::test_a_target_the_job_could_not_reach_fails_and_the_next_still_runs | current | next target still runs | PLUMBING | scripts/run-gather.py | | |
| tests/test_run_gather.py::test_progress_names_the_target_and_ends_done | current | progress file | PLUMBING | scripts/run-gather.py | | |
| tests/test_run_gather.py::test_a_crash_is_recorded_and_the_session_still_ends | current | crash recorded | PLUMBING | scripts/run-gather.py | | |
| tests/test_run_gather.py::test_the_battery_iron_checks_are_flags_the_launcher_takes | current | battery flags | PLUMBING | run-battery.py | | |
| tests/test_run_gather.py::test_the_python_gather_switches_are_gone (param) | current | removed CLI flags | OBSOLETE | 812b53ac "run-gather and --supply drive the Java gather job" | | |

## Verification
Checked by: second pass. Gaps checked: 12 (confirmed 5, changed 6, refuted 1). COVERED rows checked: 11 (wrong: 1). OBSOLETE rows checked: 6 original plus 11 new, all with a decision-doc or commit citation (reclassified: 1). STILL-PYTHON reclassified: 0 (4 checked and kept; 4 PLUMBING rows moved to STILL-PYTHON). Names fixed: 92 (file path added to every row; the run_build_supply and run_gather rows had no test_ prefix or file).
Changes:
- test_a_wrong_stance_retries_another_stance, test_a_mob_in_the_way_..., test_a_solid_blocker_named_...: MISSING-BEHAVIOR P1 -> PARTIAL P2: Rejected (600 ticks / 4 cells) retries the block later.
- test_a_hunt_chases_its_animal_with_the_fight_motor: PARTIAL -> COVERED: GatherJobTest:193-210 asserts the fight order.
- test_any_log_counts_for_planks_...: COVERED -> PARTIAL: Java tests assert the plan only, not the run.
- test_gravel_does_not_stop_a_stair_step_...: OBSOLETE -> PARTIAL P3: "Digger replaced" is not a citation; g7 scenarios cover part.
- Sightings x4: MISSING-BEHAVIOR -> OBSOLETE: gather_port_spec.md:87.
- test_stops_after_consecutive_failures..., test_only_consecutive_failures...: PARTIAL P1 -> OBSOLETE: gather_port_spec.md:88.
- Five smelt idle-work rows: PARTIAL/MISSING-TEST -> OBSOLETE: gather_port_spec.md:90.
- test_a_spot_with_no_stance_moves_on_to_the_next_spot, test_station_gives_the_stance_search_...: -> OBSOLETE: gather_port_spec.md:89.
- Station group P1 -> P2; table base scan P3: item retention asserted in GatherStationNicheTest:175-186.
- test_a_body_that_dies_mid_run...: PARTIAL -> MISSING-TEST: GatherJob.java:258 has the behavior, no test.
- test_a_surface_gather_never_targets_logs_...: MISSING-BEHAVIOR -> PARTIAL P3: Candidates.near bound, golden-tested.
- Four run_build_supply PLUMBING rows -> STILL-PYTHON: they test supply_contents in scripts/run-build.py.
- Header: companion gather is Java (companion_session.py:1790 -> _java_job("gather")).
- Remaining P1: chest not retried (confirmed, both tests); buried-with-no-tools escape (confirmed, deferred by handoff_gather.md:95).
