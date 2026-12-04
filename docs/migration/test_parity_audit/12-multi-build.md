# 12-multi-build: multi-bot builds (arg checks, spawning, per-bot reports, run_jobs, session) and run-build-java

Python files: tests/test_multi_build.py, tests/test_multi_build_session.py, tests/test_run_build_java.py, removed tests from f6675557 | Java searched: mcb-core/building (BuildJob, Worker, WorkerStats, Snapshot, Edits, tests BuildJobTest, StructureDoneTest, SiteJobTest, FailedWalkTest), mcb-core/base JobHub/ClaimTable + JobHubErrorsTest, mcb-body BodyRegistry/ServerCrews + tests, docs/migration/build_flow.md | Tests audited: 73
Counts: COVERED 5, PARTIAL 6, MISSING-TEST 0, MISSING-BEHAVIOR 5, OBSOLETE 8, STILL-PYTHON 26, PLUMBING 23

Context: live Java builds still go through Python harness code (scripts/run-build-java.py imports multi_build.Bot, all_stacks, footprint_columns, and multi_build_session.spawn_extras/join_session/close_extras; build_lab.watch/passed/report drive and judge the job). Most of this piece is that lab harness, so it is STILL-PYTHON (future lab/arena tooling unit) or PLUMBING. The Java build is one job (BuildJob) with N workers sharing a ClaimTable, so the thread-per-bot `run_jobs` design is replaced (docs/migration/build_flow.md section 6).

No P1 gaps.

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first

### P2 One worker's exception ends the whole job
- Verified: confirmed (grep of mcb-core/building and base/job finds catch only in Template.java:48 (IOException) and JobHub.java:138,435,451,480 and JobQueue.java:80, all job-level; JobHub.broke:459 ends the entry. No per-worker catch.)
- Python: `tests/test_multi_build.py::test_one_bots_exception_does_not_kill_the_others` (current) - a bot thread that raises is recorded as crashed while the other bots finish.
- Java today: an exception in job code ends the whole job FAILED, loudly (JobHub `run()`/`broke`, covered by mcb-core/base JobHubErrorsTest). BuildJob/Worker/Crew have no per-worker catch (grepped; none). A failing worker therefore takes every other body's build down with it. May be intended fail-fast (see memory "fail fast with a reason"), but no decision is recorded and no test documents it.
- Status: MISSING-BEHAVIOR (or intended; needs a recorded decision)
- Proposed Java test: `building/BuildJobTest#aWorkerThatThrowsDoesNotEndTheOthers` - two workers, one's walker throws mid-phase; expect either the other finishes the template and the job reports the thrower failed with its reason, or (if fail-fast is the decision) a documenting test asserting FAILED with the cause named and all claims freed.

### P3 Per-body report detail not asserted (counts by reason, wasted, long stops, stall text, shortfall)
- Verified: confirmed (BuildJobTest.java:220 asserts only assertNotNull(stall_reason); no wasted aggregate or refills field in WorkerStats/Snapshot; cancel row path BuildJob.java:248-249 is cancel -> end(CANCELLED,"cancelled"))
- Python: `tests/test_multi_build.py::test_failures_are_counted_by_reason_most_common_first`, `tests/test_multi_build.py::test_wasted_is_what_someone_else_had_already_done`, `tests/test_multi_build.py::test_a_finished_bot_reports_what_it_did`, `tests/test_multi_build.py::test_a_stalled_bot_says_why`, `tests/test_multi_build.py::test_supply_reports_why_the_materials_phase_failed`, `tests/test_multi_build.py::test_supply_of_a_bot_whose_job_never_returned_is_empty`.
- Java today: WorkerStats keeps `failed` by reason; a failed edit whose cell now matches counts `already` (Edits.java:44-49, BuildJobTest:118 asserts it with failed=={}). Snapshot emits stall_reason (Snapshot.java:66), long_stops (:68), counts, milestones. No "wasted" aggregate; no refills field; stall_reason only asserted non-null (BuildJobTest:220); shortfall asserted for one case (StructureDoneTest:56-63). No gather_stop/gather_failures because gather is a separate job. Python WASTED_REASONS = occupied, nothing_to_break; Java avoids-or-not on those reasons in Edits.java ~51-62.
- Status: PARTIAL
- Proposed Java test: `building/BuildJobTest#snapshotReportsPerBodyFailuresByReasonAndStallText` - drive failures of two reasons plus a stall and assert the failed map ordering/counts, the stall_reason text, and long_stops in the snapshot.

### P3 Per-body chest trips, wall time and counts kept through a crash are not in the Java report
- Verified: changed (reclassified from STILL-PYTHON under rule 4: WorkerStats.java and Snapshot.java have no chest-trip or wall-time field, grepped "chest|wall"; only unreachable_chests at Snapshot.java:42. These are per-bot build report fields the Python multi_build.bot_row produced and the Java build unit replaces.)
- Python: `tests/test_multi_build.py::test_container_ops_count_as_chest_trips`, `tests/test_multi_build.py::test_a_crashed_bot_keeps_what_it_did_before_it_died`, `tests/test_multi_build.py::test_a_crash_before_any_progress_has_zero_counts`, `tests/test_multi_build.py::test_a_bot_that_never_started_has_no_wall_time`
- Java today: no chest-trip count, no per-body wall time; whether a FAILED job's snapshot keeps per-body counts is untested.
- Status: MISSING-BEHAVIOR
- Proposed Java test: `building/BuildJobTest#snapshotCountsChestTripsAndKeepsCountsAfterAFailure`.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_multi_build.py::test_one_bot_is_always_valid_and_needs_nothing_else | current | one bot passes check_args | PLUMBING | - | CLI arg validation | |
| tests/test_multi_build.py::test_the_bot_count_is_between_one_and_the_server_cap | current | bot count outside 1..cap rejected | PLUMBING | mcb-body BodyRegistryTest.java:87-88 `too_many_bodies` | CLI check; mod also refuses over 16 (MAX_BODIES) | |
| tests/test_multi_build.py::test_the_server_cap_itself_is_allowed | current | cap count accepted | PLUMBING | BodyRegistry.MAX_BODIES = 16 | CLI check; same as Python MAX_BOTS | |
| tests/test_multi_build.py::test_max_minutes_must_be_positive | current | non-positive --max-minutes rejected | PLUMBING | - | CLI arg validation | |
| tests/test_multi_build.py::test_max_minutes_needs_more_than_one_bot | current | time limit only with a fleet | PLUMBING | - | CLI arg validation | |
| tests/test_multi_build.py::test_holds_and_references_do_not_mix_with_a_fleet | current | --hold/--reference refused with fleet | PLUMBING | - | CLI arg validation | |
| tests/test_multi_build.py::test_a_fleet_with_a_time_limit_is_valid | current | fleet plus limit accepted | PLUMBING | - | CLI arg validation | |
| tests/test_multi_build.py::test_the_build_key_suffix_only_marks_a_fleet | current | key suffix only for fleets | PLUMBING | - | run digest naming | |
| tests/test_multi_build.py::test_extra_bots_get_the_tools_and_none_of_the_materials | current | extras get tool stacks only | STILL-PYTHON | scripts/run-build-java.py spawn_crew | lab kit tooling; future lab/arena unit | |
| tests/test_multi_build.py::test_no_tools_means_no_stacks | current | no tools means no stacks | STILL-PYTHON | - | lab kit tooling | |
| tests/test_multi_build.py::test_extra_bots_stand_beside_the_start_not_on_it | current | spawn cells beside start | STILL-PYTHON | run-build-java spawn_crew uses spawn_cells | lab harness, still live | |
| tests/test_multi_build.py::test_extra_bots_do_not_stand_on_each_other_or_on_the_start | current | spawn cells distinct | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build.py::test_the_nearest_ring_is_used_first | current | nearest ring first | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build.py::test_reserved_columns_are_never_chosen | current | reserved columns skipped | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build.py::test_a_cell_one_step_up_or_down_is_found | current | standable cell one step off | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build.py::test_too_little_standable_ground_is_an_error | current | not enough ground raises | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build.py::test_the_template_footprint_is_reserved_with_its_margin | current | footprint_columns margin | STILL-PYTHON | run-build-java imports footprint_columns | lab harness | |
| tests/test_multi_build.py::test_failures_are_counted_by_reason_most_common_first | current | failure counts by reason, sorted | PARTIAL | WorkerStats.failed; FailedWalkTest.java:168 reads it | no multi-reason ordering asserted | P3 |
| tests/test_multi_build.py::test_wasted_is_what_someone_else_had_already_done | current | wasted = occupied + nothing_to_break | PARTIAL | Edits.java:44-49; BuildJobTest.java:118 `failedPlaceWhoseCellNowMatchesCountsAsAlready` | Java counts `already`; no wasted aggregate | P3 |
| tests/test_multi_build.py::test_a_finished_bot_reports_what_it_did | current | per-bot report fields | PARTIAL | Snapshot.java:25-68 | long_stops and per-body stats emitted, not asserted; no refills field | P3 |
| tests/test_multi_build.py::test_a_stalled_bot_says_why | current | stall reason text | PARTIAL | BuildJobTest.java:220 | only non-null asserted, not the text | P3 |
| tests/test_multi_build.py::test_container_ops_count_as_chest_trips | current | container ops counted as chest trips | MISSING-BEHAVIOR | - | see P3 gap (rule 4) | P3 | |
| tests/test_multi_build.py::test_a_crashed_bot_keeps_what_it_did_before_it_died | current | crash keeps prior counts | MISSING-BEHAVIOR | - | see P3 gap (rule 4) | P3 | |
| tests/test_multi_build.py::test_a_crash_before_any_progress_has_zero_counts | current | crash before progress gives zeros | MISSING-BEHAVIOR | - | see P3 gap (rule 4) | P3 | |
| tests/test_multi_build.py::test_a_cancelled_bot_is_marked_cancelled | current | cancel marks bot cancelled | COVERED | BuildJobTest.java:417 `cancelEndsTheJobAndFreesClaims` | job CANCELLED, claims freed; note: workers stop with reason "done", not "cancelled" | |
| tests/test_multi_build.py::test_a_gather_failure_has_a_job_stop_and_no_build_report | current | gather failure reports job_stop | OBSOLETE | docs/migration/build_flow.md section 6 | gather is a separate Java job, not a build phase | |
| tests/test_multi_build.py::test_a_bot_that_never_started_has_no_wall_time | current | unstarted bot wall time empty | MISSING-BEHAVIOR | - | see P3 gap (rule 4) | P3 | |
| tests/test_multi_build.py::test_a_bot_job_passes_unless_it_stalled_or_crashed | current | bot_row pass rule by stop | STILL-PYTHON | build_lab.passed; run-build-java rows | lab driver judging | |
| tests/test_multi_build.py::test_the_world_row_passes_when_the_world_reached_the_target | current | world row passes | STILL-PYTHON | build_lab.passed | lab driver | |
| tests/test_multi_build.py::test_the_world_row_fails_and_says_what_is_left | current | world row fail detail | STILL-PYTHON | build_lab.report | lab driver | |
| tests/test_multi_build.py::test_a_milestone_run_names_its_milestone | current | milestone row name | STILL-PYTHON | build_lab.passed reads state.milestones | lab driver | |
| tests/test_multi_build.py::test_the_time_limit_is_a_failing_row_with_its_reason | current | time limit is failing row | STILL-PYTHON | build_lab.watch deadline; tests/test_build_lab.py:116 | lab driver | |
| tests/test_multi_build.py::test_the_structure_milestone_ignores_details | current | structure milestone ignores details | COVERED | BuildJobTest.java:304 `untilStructureStopsAtTheMilestone` | lantern detail stays air, structure_done present | |
| tests/test_multi_build.py::test_the_structure_milestone_is_not_reached_with_a_block_missing | current | structure not reached with block missing | COVERED | StructureDoneTest.java:56 `aCellNobodyCanPutInWithholdsItAndNothingElse` | stop "blocked", no structure_done | |
| tests/test_multi_build.py::test_without_a_milestone_the_whole_template_must_stand | current | no milestone means whole template | COVERED | StructureDoneTest.java:45 `aJobThatEndsWithTheStructureEndsWithAllOfIt`; BuildJobTest.java:102 | DONE only with all cells | |
| tests/test_multi_build.py::test_the_site_milestone_cannot_be_read_from_the_blocks | current | site milestone not inferable from blocks | COVERED | SiteJobTest.java:88-96 `twoBodiesClearTwoTreesFillAHoleAndTheSiteIsReady`; BuildJobTest.java:290 | Java emits site_ready directly | |
| tests/test_multi_build.py::test_a_band_milestone_needs_its_bands_in | current | band_N milestone needs bands | OBSOLETE | tests/test_run_build_java.py #5; run-build-java stage_arg | new runs stop at native site/structure milestones; Java has no band logic; band_N only restorable | |
| tests/test_multi_build.py::test_the_summary_adds_the_fleet_up | current | multi_summary totals | STILL-PYTHON | build_lab.report | lab reporting | |
| tests/test_multi_build.py::test_the_summary_records_a_time_limit | current | summary records time limit | STILL-PYTHON | build_lab.report/watch | lab reporting | |
| tests/test_multi_build.py::test_progress_detail_lists_each_bots_placed_count | current | done_counts progress detail | STILL-PYTHON | - | lab progress text | |
| tests/test_multi_build.py::test_every_job_runs_in_its_own_thread_at_the_same_time | current | run_jobs parallel threads | OBSOLETE | docs/migration/build_flow.md section 6; BuildJob.java:28 | one Java job with N workers replaces thread-per-bot | |
| tests/test_multi_build.py::test_one_bots_exception_does_not_kill_the_others | current | exception isolation | MISSING-BEHAVIOR | JobHub run()/broke; JobHubErrorsTest | job ends FAILED as a whole; no per-worker catch | P2 |
| tests/test_multi_build.py::test_a_time_limit_cancels_every_running_job | current | time limit cancels jobs | STILL-PYTHON | build_lab.watch deadline; tests/test_build_lab.py:116; BuildJob.cancel :248 | lab trigger; cancel itself covered by BuildJobTest:417 | |
| tests/test_multi_build.py::test_a_job_that_ends_in_time_is_not_cancelled | current | in-time job not cancelled | STILL-PYTHON | build_lab.watch | lab driver | |
| tests/test_multi_build.py::test_the_cancel_hook_does_not_outlive_the_run | current | cancel hook cleared | OBSOLETE | build_flow.md section 6 | no per-run cancel hook; one job | |
| tests/test_multi_build.py::test_a_job_that_will_not_stop_is_abandoned_after_the_grace | current | abandon after grace | OBSOLETE | BuildJob.cancel :248 / end :438 | Java cancel is synchronous | |
| tests/test_multi_build.py::test_the_tick_hook_runs_while_jobs_work_and_keeps_finished_bots_alive | current | tick hook in run_jobs | OBSOLETE | build_flow.md section 6 | run_jobs loop replaced by build_lab.watch | |
| tests/test_multi_build.py::test_progress_reports_are_kept_per_bot | current | per-bot progress notes | PLUMBING | - | progress file IO | |
| tests/test_multi_build.py::test_extra_bots_leave_their_ops_and_crash_beside_their_events | current | ops/crash files per bot | PLUMBING | - | file IO | |
| tests/test_multi_build.py::test_the_world_is_observed_by_bot_one_when_it_can | current | bot one observes world | PLUMBING | - | Python map-observation bridge | |
| tests/test_multi_build.py::test_the_next_bot_observes_when_bot_ones_map_ended_in_a_gap | current | fallback observer | PLUMBING | - | same | |
| tests/test_multi_build.py::test_nobody_observing_is_reported_not_raised | current | no observer reported | PLUMBING | - | same | |
| tests/test_multi_build.py::test_a_fleet_waits_longer_for_map_admission_and_puts_it_back | current | patient_admission | PLUMBING | - | same | |
| tests/test_multi_build.py::test_all_stacks_copies_materials_as_well_as_tools | current | all_stacks copies kit | STILL-PYTHON | run-build-java imports all_stacks | lab kit tooling | |
| tests/test_multi_build.py::test_supply_reports_why_the_materials_phase_failed | current | _supply reports gather failure | PARTIAL | StructureDoneTest.java:63 shortfall | no gather_stop/failures; gather is a separate job | P3 |
| tests/test_multi_build.py::test_supply_of_a_bot_whose_job_never_returned_is_empty | current | supply empty when job never returned | PARTIAL | Snapshot shortfall | not asserted for a body that never reports | P3 |
| tests/test_multi_build_session.py::test_a_joining_body_is_a_scoped_body_only_bridge_that_coexists | current | join_session bridge scoped | PLUMBING | - | harness bridge session | |
| tests/test_multi_build_session.py::test_a_joining_body_gets_the_same_memory_policy_as_bot_one | current | memory policy shared | PLUMBING | - | harness session config | |
| tests/test_multi_build_session.py::test_a_spawn_that_is_refused_releases_everything | current | refused spawn releases | PLUMBING | BodyRegistryTest.java:87 for mod-side refusal | harness cleanup | |
| tests/test_multi_build_session.py::test_a_body_that_spawns_in_a_wall_is_despawned | current | wall spawn despawned | PLUMBING | - | harness cleanup | |
| tests/test_multi_build_session.py::test_extras_are_spawned_beside_the_start_and_given_the_tools | current | spawn_extras places and gives | STILL-PYTHON | run-build-java spawn_crew | lab harness | |
| tests/test_multi_build_session.py::test_no_tools_means_no_give | current | no tools no give | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build_session.py::test_a_failure_part_way_closes_the_bodies_already_open | current | spawn failure closes opened | STILL-PYTHON | same | lab harness | |
| tests/test_multi_build_session.py::test_closing_despawns_each_body_and_survives_a_failure | current | close_extras survives failure | PLUMBING | - | harness cleanup | |
| tests/test_multi_build_session.py::test_a_joining_body_gets_the_same_policies_as_bot_one | removed f6675557 | joiner gets movement/terrain policies | OBSOLETE | commit f6675557 "S5, drop the per-run movement and terrain switches" | switches deleted | |
| tests/test_multi_build_session.py::test_digging_is_the_default_terrain_policy | removed f6675557 | DIG_TERRAIN default | OBSOLETE | commit f6675557 | switch deleted | |
| tests/test_run_build_java.py::test_a_run_from_a_stage_finds_it_by_the_whole_builds_key | current | stage lookup by build key | PLUMBING | - | checkpoint file IO | |
| tests/test_run_build_java.py::test_a_stage_of_an_edited_build_file_is_refused | current | edited build refused | PLUMBING | - | checkpoint file IO | |
| tests/test_run_build_java.py::test_whole_build_needs_a_terminal_empty_live_diff | current | whole build pass rule | STILL-PYTHON | build_lab.passed | lab judging of Java stop/counts | |
| tests/test_run_build_java.py::test_a_stage_lab_passes_at_its_own_milestone | current | stage lab milestone pass | STILL-PYTHON | build_lab.passed | lab judging of Java milestones | |
| tests/test_run_build_java.py::test_legacy_band_stages_can_be_restored_but_new_runs_stop_at_native_milestones | current | band stage restore only | PLUMBING | run-build-java stage_arg/until_arg | CLI mapping | |
| tests/test_run_build_java.py::test_a_legacy_option_the_java_job_lacks_is_refused_before_the_arena | current | unsupported options refused | PLUMBING | run-build-java read_resume | CLI refusal; known feature gap: no --empty, non-zones --order, --coal ore in Java job | |
| tests/test_run_build_java.py::test_the_supply_fixture_holds_the_bill_but_the_raw_inputs_of_lanterns | current | supply fixture contents | STILL-PYTHON | run-build-java supply_contents/supply_bins | lab fixture | |

## Verification
Checked by: second pass. Gaps checked: 3 (confirmed 2, changed 1, refuted 0; the changed one is a new P3 gap, see Changes). COVERED rows checked: 5 of 5 (wrong: 0; note StructureDoneTest:45 asserts stop until_structure plus the structure, the full-template DONE half is BuildJobTest:102, both cited). Cancel row confirmed: BuildJobTest:417 asserts CANCELLED, claims freed, stop "cancelled" at job level (workers' own stop reason not asserted).
OBSOLETE rows checked: 8 (reclassified: 0; build_flow.md section 6, BuildJob.java:28/248/438 and commit f6675557 cited; "cancel is synchronous" holds because hub.cancel returns with status CANCELLED already set, BuildJobTest:421-422). STILL-PYTHON reclassified: 4 of 30 checked against rule 4; the other 26 are lab harness (spawn/kit, build_lab.passed/report/watch judging, time-limit trigger which calls Java cancel_job, supply fixture), not build behavior the Java build unit replaces. Names fixed: all to tests/test_<file>.py::test_<name>.
Changes:
- tests/test_multi_build.py::test_container_ops_count_as_chest_trips STILL-PYTHON -> MISSING-BEHAVIOR P3: WorkerStats/Snapshot have no chest-trip count.
- tests/test_multi_build.py::test_a_crashed_bot_keeps_what_it_did_before_it_died STILL-PYTHON -> MISSING-BEHAVIOR P3: no Java test that a failed job keeps per-body counts.
- tests/test_multi_build.py::test_a_crash_before_any_progress_has_zero_counts STILL-PYTHON -> MISSING-BEHAVIOR P3: same.
- tests/test_multi_build.py::test_a_bot_that_never_started_has_no_wall_time STILL-PYTHON -> MISSING-BEHAVIOR P3: no per-body wall time in the Java snapshot.
- Counts recounted: MISSING-BEHAVIOR 5, STILL-PYTHON 26 (rest unchanged, total 73).
