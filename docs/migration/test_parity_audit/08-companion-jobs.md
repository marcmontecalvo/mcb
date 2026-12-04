# 08-companion-jobs: companion job bridge, gather-then-build orchestration, Java work hand-off, parity checks

Python files: tests/test_companion_jobs.py, test_companion_java.py, test_companion_java_work.py, test_companion_parity.py (+ src/mclab/companion_jobs.py, companion_java.py, companion_session.py gather/build) | Java searched: mcb-core/{base job, companion, gather, building, supply} src+test, mcb-body McbCommand/ServerJobs/BuildJobs | Tests audited: 77
Counts: COVERED 14, PARTIAL 21, MISSING-TEST 5, MISSING-BEHAVIOR 7, OBSOLETE 1, STILL-PYTHON 6, PLUMBING 23

Method note: first pass matched by method name; see Verification below for what the second pass corrected.

## Gaps (P1 first)

### P1 Gather-then-build hand-off has no Java owner and no Java test
- Verified: confirmed (companion_session.build/_gather loop drives the Java build and gather jobs; the loop, `gather_failed` and scaffold hand-off exist only in Python; GatherJob.java:143,157 uses protected_cells but no gather test passes protected_cells or keep). The end-to-end and partial-gather rows were STILL-PYTHON and are now MISSING-BEHAVIOR (rule 4).
- Python: `tests/test_companion_jobs.py::test_the_job_hands_its_scaffolds_set_to_the_build`, `test_a_stalled_gather_ends_the_job_before_building`, `test_refill_skips_gather_when_chests_cover_wanted_and_only_gathers_missing`; `tests/test_companion_java_work.py::test_a_build_that_runs_out_gathers_and_goes_on`, `test_a_build_goes_on_with_whatever_could_be_had`, `test_a_build_that_ends_short_says_why` (all current). Build `blocked` + shortfall -> gather (protected_cells = house, keep) -> rebuild with the scaffolds; a gather that gets nothing ends `gather_failed`.
- Java today: the build kind only reports `shortfall` and `scaffolds` (BuildBenchTest.java:39, SupplyCasesTest#whenTheLastOfItIsGoneTheJobSaysWhatItIsShortOfAndNobodyRunsToEmptyChests) and ends `blocked`. Gather accepts `protected_cells`/`keep` (GatherRequest) but no Java test passes them (grep of gather/building tests: none). `gather_failed` exists nowhere in Java. The loop is Python `companion_session.build`; when `build_job` is deleted the loop is the only thing left, and it is client glue with no job-level rule in Java.
- Status: MISSING-BEHAVIOR (loop, stop reasons) + MISSING-TEST (`protected_cells`/`keep` honoured by gather).
- Proposed Java test: `gather/GatherJobTest#protectedCellsAreNeverBrokenAndKeptItemsAreNeverDelivered` - a want whose only source sits in a protected cell ends `missing`, nothing broken; items in `keep` are not given away. And `building/BuildHandoffTest#aBlockedBuildThatGetsWhatItLackedFinishesOnTheSecondRun` - shortfall -> gather request -> rebuild with the reported scaffolds; `gatheredNothing -> gather_failed` (or whichever Java orchestrator owns it).

### P2 Mid-build food top-up not wired; scaffold top-up lacks a building test
- Verified: changed (was P1 MISSING-TEST: the claim that no Java test names topup is wrong. Rules are tested: SupplyRulesTest, SupplyRulesGoldenTest refill_helpers.json, SupplyLedgerTest.java:495 topupsAreCarryTargetsFoodFirst. Scaffold top-up is wired at ScaffoldMoves.java:93, so PARTIAL (no building-level test). Food top-up: `SupplyLedger.topups` (:394) is called only from tests, so the Java build never tops up food: MISSING-BEHAVIOR, P2, since a build can finish without it unless the body starves; whether the session eats during a build was not checked.)
- Python: `test_the_body_carries_food_from_the_supply_chest_into_the_build`, `test_a_food_only_refill_takes_food_and_never_gathers`, `test_scaffolding_spent_mid_build_is_taken_back_from_the_chests`, `test_a_refill_gather_never_puts_the_builds_scaffolding_or_blocks_away` (current). Without them a long build runs out of food/scaffolding and stalls.
- Java today: `SupplyLedger.topups` exist (mcb-core/supply API.md) but no test in supply/ or building/ names topup/food/scaffold quantities (grep: no `void *topup*`/`*food*`). StowTest#depositsJunkAndKeepsToolsFoodScaffoldingAndWhatTheJobNeeds covers keeping only.
- Status: MISSING-BEHAVIOR (food wiring), PARTIAL (scaffold, building-level test).
- Proposed Java test: `supply/SupplyLedgerTest#topupsAskForFoodUpToTheKeepAndScaffoldingUpToTheCarry` and `building/SupplyCasesTest#aBuilderThatUsedItsScaffoldingTakesMoreFromTheChest`; `...#aFoodOnlyRefillNeverStartsAGather`.

### P1 Halt has no Java test
- Verified: changed (goto `not_seen`, `left_dimension` and last-seen are covered: GotoJobTest.java:166, 185, 156 and FollowJobTest.java:217, 172. Cancel is covered: GotoJobTest.java:127. Only halt remains: JobHub.halt exists at JobHub.java:485, called at :173 and :467, no Java test asserts it or the release of the body's controls.)
- Python: `test_companion_java.py::test_an_unseen_player_fails`, `test_goto_a_failed_walk_says_where_it_stopped_and_why`, `test_a_job_somebody_else_stopped_is_cancelled`, `test_halt_ends_whatever_the_body_does_and_lets_go`.
- Java today: `not_seen` only for follow (FollowJobTest:217) - no goto not_seen test found; unreachable is covered (GotoJobTest:62). Halt/release semantics live in JobHub*Test, not confirmed to include "lets go of the motors".
- Status: MISSING-TEST.
- Proposed Java test: `base/JobHubTest#haltCancelsEveryJobAndReleasesTheBodysControls`.

### P2 Half-built house needs only what is left; build order option
- Verified: confirmed.
- Python: `test_a_half_built_house_needs_only_what_is_left_to_place`, `test_a_build_job_builds_in_the_order_it_was_given`. Java: board counts what matches (BuildJobTest#correctBlockBySomeoneElseIsAccepted) but no needs-total test; order "storeys" has no Java option passthrough assertion found.
- Status: PARTIAL. Proposed: `building/BuildJobTest#aHalfBuiltHouseSaysItNeedsOnlyTheRest`, `#theOrderOptionIsPassedToTheBoard`.

### P2 Sealed attic cavities
- Verified: confirmed.
- Python: `test_protect_keeps_sealed_attic_cavities_out_of_build_air`. Java: sealed handling exists (`build/scaffold/PropsSealedCleanupGoldenTest`, build/order sealed rules) but it tests scaffold cleanup, not protected house cells. Status: PARTIAL. Proposed: `building/BuildJobTest#sealedAtticAirIsNotATargetToClear`.

### P2 Refill planning (_load/_make_room/_take) vs Java Fetch/Stow
- Verified: changed (structure-before-decor and no-decor-while-structure-unfinished are done in Java by the `later` flag, Assignment.java:30-31,136-158 and WorkProfile, with no test: MISSING-TEST. Fragmented-slot counting stays PARTIAL. Sample Java test: `building/AssignmentTest#decorIsNotLoadedWhileTheStructureIsUnfinished`.)
- Java FetchTest (makesRoomByDepositing..., keptItemsAreNeverDeposited, wantIsATotalNotADelta, severalItemsInPriorityOrder, firstItemsAreLoadedBeforeTheRest, fullInventoryOfEssentialsEndsShortWithoutAShortfall) covers the core. Not asserted: fragmented-slot counting, structure-before-decor priority, decor suppressed while structure is unfinished, put-back of waiting blocks (see table).

### P3 Phase clock
- Verified: confirmed.
- Java PhaseAccountTest covers site/structure/details/cleanup; Python buckets chests_setup/refills are not asserted. Status: PARTIAL.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_companion_jobs.py::test_a_half_built_house_needs_only_what_is_left_to_place | current | materials bill counts only unplaced cells | PARTIAL | BuildJobTest.java:272 correctBlockBySomeoneElseIsAccepted | no needs-total assertion | P2 |
| tests/test_companion_jobs.py::test_the_job_hands_its_scaffolds_set_to_the_build | current | scaffolds from gather phase go to next build | MISSING-BEHAVIOR | Snapshot reports scaffolds; no Java hand-off | see P1 hand-off | P1 |
| tests/test_companion_jobs.py::test_empty_inventory_to_a_finished_small_template | current | end to end gather then build | MISSING-BEHAVIOR | companion_session.build / future Java orchestrator | Java gather and build jobs run, but the loop joining them is Python glue (companion_session.build); no Java owner or test | P1 |
| tests/test_companion_jobs.py::test_a_midway_shortfall_refills_through_on_need_materials | current | build asks for refill mid-way | PARTIAL | SupplyCasesTest.java:60 aChestEmptiedBySomeoneElse... | callback path itself is Python | P2 |
| tests/test_companion_jobs.py::test_remembered_containers_are_withdrawn_before_gathering | current | chests first, gather after | PARTIAL | FetchTest#singleChestFetch; SupplyLedgerTest#addContainer... | no "before gather" order test | P2 |
| tests/test_companion_jobs.py::test_a_supply_chest_is_read_first_shulkers_taken_scaffolding_kept_until_building | current | chest peek, shulker, keep scaffolding | PARTIAL | StowTest.java:35 keeps scaffolding; SupplyLedgerTest#containerKindsAndUnloadedCellsAreKept | shulker take not asserted | P2 |
| tests/test_companion_jobs.py::test_a_precise_stance_needs_the_body_out_of_the_target_cell | current | stance outside target cell | PARTIAL | build/OwnedWalksTest, LiveNoStandTest | not confirmed same assertion | P2 |
| tests/test_companion_jobs.py::test_a_walking_body_is_kept_out_of_the_template | current | walk avoids template cells | PARTIAL | build/OwnedWalksTest |  | P2 |
| tests/test_companion_jobs.py::test_a_stalled_gather_ends_the_job_before_building | current | stalled gather -> gather_failed, no build | MISSING-BEHAVIOR | no `gather_failed` in Java | see P1 hand-off | P1 |
| tests/test_companion_jobs.py::test_junk_is_what_the_build_does_not_want_and_never_tools_or_scaffolding | current | junk set definition | COVERED | StowTest.java:35 depositsJunkAndKeepsToolsFoodScaffoldingAndWhatTheJobNeeds |  |  |
| tests/test_companion_jobs.py::test_site_prep_dirt_goes_to_the_chests_and_two_scaffolding_stacks_come_out | current | dirt stowed only when scaffolding carried | PARTIAL | StowTest.java:56 dirtGoesOnlyWhenScaffoldingIsCarried | two-stack withdraw not asserted | P2 |
| tests/test_companion_jobs.py::test_a_refill_records_what_was_asked_gained_and_still_short | current | refill report | PARTIAL | FetchTest#fullInventoryOfEssentialsEndsShortWithoutAShortfall; BuildBenchTest.java:39 |  | P3 |
| tests/test_companion_jobs.py::test_the_body_carries_food_from_the_supply_chest_into_the_build | current | food kept 16 | MISSING-BEHAVIOR | SupplyLedger.topups | rules tested (SupplyRulesTest, SupplyLedgerTest.java:495 topupsAreCarryTargetsFoodFirst) but SupplyLedger.topups (:394) is called only from tests, not wired into build | P2 |
| tests/test_companion_jobs.py::test_a_food_only_refill_takes_food_and_never_gathers | current | food refill no gather | MISSING-BEHAVIOR | SupplyLedger.topups | same: food top-up not wired into Java build | P2 |
| tests/test_companion_jobs.py::test_a_refill_gather_never_puts_the_builds_scaffolding_or_blocks_away | current | refill gather keeps build stock | MISSING-TEST | GatherRequest keep; no test passes keep | GatherJob.java:143,157 honours protected_cells; GatherRequest keep; no gather/building test passes either | P1 |
| tests/test_companion_jobs.py::test_scaffolding_spent_mid_build_is_taken_back_from_the_chests | current | scaffold top-up 128 | PARTIAL | SupplyLedger.topups | wired in ScaffoldMoves.java:93 (SupplyRules.scaffoldTopup), rule tested in SupplyRulesTest; no building-level test | P2 |
| tests/test_companion_jobs.py::test_a_full_refill_puts_waiting_blocks_back_to_take_what_it_needs | current | make room by deposit | COVERED | FetchTest.java:140 makesRoomByDepositingWhatIsNeitherWantedNorEssential |  |  |
| tests/test_companion_jobs.py::test_a_refill_of_the_whole_bill_carries_the_structure_first | current | structure before decor | MISSING-TEST | FetchTest.java:118,127 priority order | Assignment.java:30-31,136-158 later flag does it; no test | P2 |
| tests/test_companion_jobs.py::test_refill_load_and_delta_withdraw_top_up_instead_of_reusing_total_target | current | delta withdraw | COVERED | FetchTest.java:94 wantIsATotalNotADelta |  |  |
| tests/test_companion_jobs.py::test_load_and_make_room_count_fragmented_slots_and_prioritize_missing_structure | current | slot counting | PARTIAL | FetchTest.java:190 | fragmented slots not asserted | P2 |
| tests/test_companion_jobs.py::test_load_does_not_evict_already_held_wanted_details_for_other_details | current | no eviction of wanted | COVERED | FetchTest.java:173 keptItemsAreNeverDeposited | close match; PARTIAL if strict |  |
| tests/test_companion_jobs.py::test_refill_skips_gather_when_chests_cover_wanted_and_only_gathers_missing | current | gather only the missing | PARTIAL | FetchTest.java:84 alreadyCarryingTheWant...; no gather leg | Python loop | P2 |
| tests/test_companion_jobs.py::test_a_refill_while_the_structure_is_unfinished_carries_no_decor | current | no decor early | MISSING-TEST | not found in building/supply tests |  | P2 |
| tests/test_companion_jobs.py::test_a_decor_only_request_mid_structure_is_still_served | current | decor-only served | MISSING-TEST | not found |  | P2 |
| tests/test_companion_jobs.py::test_phase_clock_tracks_phases_and_stages | current | phase buckets | PARTIAL | PhaseAccountTest.java:34-75 | chests_setup/refills buckets | P3 |
| tests/test_companion_jobs.py::test_protect_keeps_sealed_attic_cavities_out_of_build_air | current | protected cells | PARTIAL | PropsSealedCleanupGoldenTest | scaffold cleanup only | P2 |
| tests/test_companion_jobs.py::test_a_build_job_builds_in_the_order_it_was_given (x2) | current | order option | PARTIAL | NextActionsSequenceGoldenTest | option passthrough unasserted | P2 |
| tests/test_companion_jobs.py::test_a_digging_body_is_kept_out_of_the_template | removed f6675557 | digging stance avoids template | OBSOLETE | f6675557 removed per-run movement/terrain code; Java OwnedWalksTest | design replaced |  |
| tests/test_companion_java.py::test_a_job_is_started_on_the_bots_body_and_watched_until_it_ends | current | Python client start/watch | PLUMBING | HTTP job client |  |  |
| tests/test_companion_java.py::test_every_start_has_its_own_id | current | id per start | PLUMBING | client ids |  |  |
| tests/test_companion_java.py::test_a_refused_start_is_raised | current | refused start raises | PLUMBING | client error | JobHubErrorsTest |  |
| tests/test_companion_java.py::test_goto_a_position | current | goto position | COVERED | GotoJobTest.java:37 walksThePlaceAndIsDone |  |  |
| tests/test_companion_java.py::test_goto_before_the_first_step_names_only_the_place | current | detail wording | PLUMBING | report text |  | P3 |
| tests/test_companion_java.py::test_goto_a_failed_walk_says_where_it_stopped_and_why | current | failed walk reason+end pose | COVERED | GotoJobTest.java:62 aFailedWalkEndsItWithTheNavigatorsReason |  |  |
| tests/test_companion_java.py::test_a_job_that_broke_says_its_error | current | error text | PARTIAL | JobHubErrorsTest |  | P3 |
| tests/test_companion_java.py::test_goto_a_place_goes_to_its_position_under_its_name | current | named place resolve | PLUMBING | Python place lookup |  |  |
| tests/test_companion_java.py::test_goto_an_unknown_place_lists_the_known_ones | current | unknown place | PLUMBING | Python place lookup |  |  |
| tests/test_companion_java.py::test_goto_a_player_is_found_by_the_job | current | player target | COVERED | GotoJobTest.java:143 aPlayerOnTheMoveIsMetWhereTheyAre |  |  |
| tests/test_companion_java.py::test_the_asking_players_own_position_is_the_hint | current | hint | PLUMBING | Python request building |  |  |
| tests/test_companion_java.py::test_goto_a_player_remembers_where_they_were | current | last seen | COVERED | GotoJobTest.java:156; FollowJobTest.java:140 | GotoJobTest.java:156 aPlayerWhoWalkedOnWhileItArrivedIsWalkedAfter; FollowJobTest.java:140 |  |
| tests/test_companion_java.py::test_an_unseen_player_fails (goto and follow) | current | not_seen | COVERED | FollowJobTest.java:217 | GotoJobTest.java:166 aPlayerNobodySeesIsAFailureWithoutAHint; FollowJobTest.java:217 |  |
| tests/test_companion_java.py::test_a_player_who_left_the_dimension_is_named_with_where (goto and follow) | current | target_left_dimension | COVERED | FollowJobTest.java:172,181; FollowSimTest.java:103 | GotoJobTest.java:185 aPlayerWhoLeftTheDimensionIsNotThere; FollowJobTest.java:172,181 |  |
| tests/test_companion_java.py::test_follow_tells_what_the_job_does_until_it_is_stopped | current | follow state | COVERED | FollowJobTest.java:40 walksToWithinTheDistance |  |  |
| tests/test_companion_java.py::test_follow_that_breaks_says_so | current | follow error | PARTIAL | FollowJobTest.java:118 |  | P3 |
| tests/test_companion_java.py::test_a_rerun_after_a_defence_knows_where_the_player_was | current | rerun last seen | STILL-PYTHON | defence/combat not ported |  |  |
| tests/test_companion_java.py::test_the_session_looks_after_itself_while_a_job_runs | current | session upkeep | STILL-PYTHON | chat/eat/defence loop |  |  |
| tests/test_companion_java.py::test_a_body_gone_while_its_job_runs_is_a_death (x GONE_STATES) | current | body gone = death | PLUMBING | Python state mapping |  |  |
| tests/test_companion_java.py::test_a_job_left_without_its_body_is_a_death | current | no body = death | PARTIAL | GotoJobTest.java:118 theOnlyBodyLeavingEndsIt; FollowJobTest no_bodies:290 | death label Python | P2 |
| tests/test_companion_java.py::test_a_job_somebody_else_stopped_is_cancelled | current | external stop = cancelled | COVERED | GotoJobTest.java:127 cancelStopsTheWalk | GotoJobTest.java:127 cancelStopsTheWalk; Python state mapping is plumbing |  |
| tests/test_companion_java.py::test_halt_ends_whatever_the_body_does_and_lets_go | current | halt | MISSING-TEST | JobHubTest | JobHub.halt (JobHub.java:485) exists; no Java test of halt or motor release | P1 |
| tests/test_companion_java_work.py::test_gather_runs_the_java_kind_and_says_what_it_got | current | gather start/report | PLUMBING | client |  |  |
| tests/test_companion_java_work.py::test_gather_what_is_held_already_ends_at_once | current | held = done | PARTIAL | GatherJobTest.java:70 inventoryCraftsAndCancelsASecondJob (partial) | GatherJobTest.java:70 only crafts and cancels; held-already-done not asserted | P3 |
| tests/test_companion_java_work.py::test_gather_short_says_why | current | missing reasons | COVERED | GatherJobTest.java:82 unavailableWantEndsWithReason |  |  |
| tests/test_companion_java_work.py::test_gather_that_stalled_has_no_reason_of_its_own | current | stalled wording | PLUMBING | report |  |  |
| tests/test_companion_java_work.py::test_a_group_is_gathered_as_the_group | current | group payload | PLUMBING | payload shape |  |  |
| tests/test_companion_java_work.py::test_what_a_group_holds_is_the_jobs_to_say | current | group holdings | PLUMBING |  |  |  |
| tests/test_companion_java_work.py::test_work_stopped_on_the_server_is_cancelled (gather and build) | current | server stop = cancelled | PARTIAL | GatherJobTest.java:70 cancels | build leg | P2 |
| tests/test_companion_java_work.py::test_a_gather_without_its_body_is_a_death | current | no body | PLUMBING | state mapping |  |  |
| tests/test_companion_java_work.py::test_build_runs_the_java_kind | current | build start | PLUMBING | client |  |  |
| tests/test_companion_java_work.py::test_build_defaults_the_origin_next_to_the_feet | current | default origin | PLUMBING | client |  |  |
| tests/test_companion_java_work.py::test_a_build_that_runs_out_gathers_and_goes_on | current | blocked -> gather -> rebuild | MISSING-BEHAVIOR | none in Java | see P1 hand-off | P1 |
| tests/test_companion_java_work.py::test_a_build_goes_on_with_whatever_could_be_had | current | partial gather continues | MISSING-BEHAVIOR | companion_session.build | Java job runs; continue-after-partial-gather loop is Python glue; see P1 hand-off | P1 |
| tests/test_companion_java_work.py::test_a_build_that_ends_short_says_why (x3) | current | short reasons | PARTIAL | BuildBenchTest.java:39,51; SupplyCasesTest.java:73,87 | reason strings per case | P2 |
| tests/test_companion_java_work.py::test_a_build_of_a_broken_job_says_its_error | current | error text | PLUMBING |  |  |  |
| tests/test_companion_java_work.py::test_a_build_waiting_on_another_job_says_which_and_where | current | wait names job | PARTIAL | OwningJob / JobHubOwnersTest |  | P3 |
| tests/test_companion_java_work.py::test_a_wait_names_a_few_cells_and_counts_the_rest | current | wording | PLUMBING |  |  | P3 |
| tests/test_companion_java_work.py::test_an_unknown_group_starts_nothing | removed b1788cc5 | unknown #tag | COVERED | GatherJobTest.java:90 unknownGroupEndsWithReason | commit moved check to mod |  |
| tests/test_companion_parity.py::test_every_intent_has_an_mcp_tool_with_the_same_schema | current | MCP schema | PLUMBING | Python MCP |  |  |
| tests/test_companion_parity.py::test_a_trusted_chat_model_gets_every_intent_a_stranger_only_the_safe_ones | current | chat tool access | STILL-PYTHON | future chat unit |  |  |
| tests/test_companion_parity.py::test_the_combat_actions_are_intents_a_job_or_a_setting | current | intents table | STILL-PYTHON | combat unit |  |  |
| tests/test_companion_parity.py::test_hunting_is_a_gather_of_a_drop_and_every_surface_says_so | current | description | PLUMBING | text |  |  |
| tests/test_companion_parity.py::test_the_mcp_instructions_list_attack_among_the_job_tools | current | MCP text | PLUMBING | text |  |  |
| tests/test_companion_parity.py::test_trial_is_on_no_surface | current | no trial | PLUMBING | McbCommand has no trial (grep) | surface list |  |
| tests/test_companion_parity.py::test_every_mcb_subcommand_is_handled_by_the_ingress | current | /mcb subs handled | PLUMBING | ingress not ported | command routing |  |
| tests/test_companion_parity.py::test_mcb_ready_is_left_to_the_waiting_match | current | ready silent | PLUMBING | McbCommand.java:59 | command routing; McbCommand.java:59 |  |
| tests/test_companion_parity.py::test_the_mcb_attack_command_takes_a_target_and_an_optional_weapon | current | /mcb attack args | STILL-PYTHON | McbCommand.java:88 reads fine; no Java test |  | P3 |
| tests/test_companion_parity.py::test_the_mcb_defense_command_maps_onto_the_defense_intent_arguments | current | /mcb defense args | STILL-PYTHON | McbCommand.java:98 |  | P3 |

## Verification
Checked by: second pass. Gaps checked: 7 (confirmed 4, changed 3, refuted 0). COVERED rows checked: 14 (wrong: 1).
OBSOLETE rows checked: 1 (reclassified: 0; cited f6675557 removed the dig switch and this test together, title says it dropped the per-run movement switches, accepted). STILL-PYTHON reclassified: 8 (3 to MISSING-BEHAVIOR, 5 to PLUMBING). Names fixed: 77 (grouped rows such as "(x2)" keep a single entry for the parametrised family).
Changes:
- test_empty_inventory_to_a_finished_small_template STILL-PYTHON -> MISSING-BEHAVIOR P1: the Java jobs are live, the joining loop is Python glue with no Java owner.
- test_a_build_goes_on_with_whatever_could_be_had STILL-PYTHON -> MISSING-BEHAVIOR P1: same.
- test_the_body_carries_food_from_the_supply_chest_into_the_build MISSING-TEST P1 -> MISSING-BEHAVIOR P2: rules tested, topups never called by Java main code.
- test_a_food_only_refill_takes_food_and_never_gathers MISSING-TEST P1 -> MISSING-BEHAVIOR P2: same.
- test_scaffolding_spent_mid_build_is_taken_back_from_the_chests MISSING-TEST P1 -> PARTIAL P2: wired in ScaffoldMoves.java:93, rule tested.
- test_a_refill_of_the_whole_bill_carries_the_structure_first PARTIAL -> MISSING-TEST P2: Assignment `later` flag, no test.
- test_halt_ends_whatever_the_body_does_and_lets_go PARTIAL -> MISSING-TEST P1: JobHub.halt has no test.
- test_goto_a_player_remembers_where_they_were, test_an_unseen_player_fails, test_a_player_who_left_the_dimension_is_named_with_where, test_a_job_somebody_else_stopped_is_cancelled PARTIAL -> COVERED: GotoJobTest.java:156, 166, 185, 127 exist.
- test_gather_what_is_held_already_ends_at_once COVERED -> PARTIAL P3: GatherJobTest.java:70 does not assert it.
- test_mcb_ready_is_left_to_the_waiting_match, test_every_mcb_subcommand_is_handled_by_the_ingress, test_trial_is_on_no_surface STILL-PYTHON -> PLUMBING: command routing and surface lists.
- test_a_refill_gather_never_puts_the_builds_scaffolding_or_blocks_away stays MISSING-TEST P1 (note now cites GatherJob.java:143,157).
- All 21 remaining PARTIAL rows reviewed: stance, template-walk, midway shortfall, chest/shulker, site-prep, refill report, slot counting, skip-gather, phase clock, sealed, order, broke-error, follow-broke, no-body death, cancelled gather/build leg, build-ends-short x3, waiting-on-job, held-done: all kept PARTIAL (the unproven case is named in the Note column).
