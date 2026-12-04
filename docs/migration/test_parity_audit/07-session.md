# 07-session: companion session (goto, follow, gather, build, stop, status) and removed Python follow tests

Python files: tests/test_companion_session.py (current), removed parts of it, removed tests/test_follow.py | Java searched: mcb-core/companion (GotoJob, FollowJob, Target, Walker, tests), mcb-body (LivePlayers, CompanionStop, GotoRequest, verification tests listed), mcb-core/gather tests, tests/test_companion_java_work.py | Tests audited: 110
Counts: COVERED 9, PARTIAL 4, MISSING-TEST 0, MISSING-BEHAVIOR 1, OBSOLETE 4, STILL-PYTHON 41, PLUMBING 51

The two Dec 3 live failures are not in the table: no current or removed Python test covered either, and the Java tests miss both (see P1).

## Gaps

### P1 Goto to a walking player lags far behind (16.9 blocks)
- Verified: confirmed (Walker.java TURN_BLOCKS 2 / TURN_SHARE 0.25 re-read; GotoSimTest asserts only the final gap; stays P1)
- Python: none. Old goto (removed fb1f55fd) did a one-shot walk to a snapshot position of a seen player; only follow had a retarget (`test_follow_target_retargets_only_after_the_player_moves`, removed fb1f55fd), and that tested the threshold, not the gap along a walk.
- Java today: GotoJob redirects through Walker.turn only when the goal moved at least max(2, 0.25 x remaining distance) (Walker.java TURN_BLOCKS 2, TURN_SHARE 0.25); a body that ends counts as arrived only if the goal did not move or is within radius+1 (GotoJob.java ~130). A player walking steadily keeps the goal inside that threshold while the gap grows. FollowSimTest asserts a bounded max gap (furthest <= 8); GotoSimTest#toSomeoneOnTheMove asserts only the final gap <= 4.
- Status: MISSING-TEST (probably MISSING-BEHAVIOR: the threshold is share-of-remaining, which suits follow's keep-distance, not goto)
- Proposed Java test: companion/GotoSimTest#aWalkingPlayerIsKeptUpWithOnTheWay: player walks 10 -> (40,64,0) at walking speed with a body starting far behind; assert the largest gap during the walk stays within a stated bound (as `scene.furthest` in FollowSimTest) and arrival within radius.

### P1 Follow after the leader logs out and back in keeps online=False, waits at "lost sight" forever
- Verified: confirmed (no LivePlayers verification test exists; FollowJob ends only for not_seen, no_bodies, target_left_dimension; stays P1 MISSING-TEST)
- Python: none. Removed follow tests never logged a player out; the removed session test only had seen/unseen.
- Java today: Target.look (Target.java, look()) recomputes `online = players.find(asked).isPresent()` every tick, and LivePlayers.find (mcb-body LivePlayers.java:find) uses `getPlayerByName`, so the code read does not explain a stuck False. FollowJob only ends for not_seen, no_bodies, target_left_dimension, so a lost leader waits forever by design. FollowJobTest#aPlayerWhoLogsOutIsWaitedForAndFollowedAgain and FollowSimTest#someoneWhoLogsOutIsWaitedForAndFollowedAgain pass on the scripted/simulated Players, which re-register under the same name.
- Status: MISSING-TEST at the real-server level: LivePlayers has no verification test, and the failure lives between the live Players source and the job (a live player the lookup cannot see, or a stale handle/name after relogin). Not proven which.
- Proposed Java test: body verification/LivePlayersTest#aPlayerWhoRelogsIsFoundAgain (mcb-body/src/verification): a server player removed and re-added under the same name, in any case, is returned by find with the new position; plus companion/FollowJobTest#aPlayerWhoRelogsInAnotherCaseIsFoundAgain.

### P3 Dead body in a goto or follow job: server leaves it, job-level end untested
- Verified: changed (P2 PARTIAL -> P3 PARTIAL): the mod already handles it. BodyRuntime.died (:263) and retireBody (:1393) call ServerJobs.bodyGone (ServerJobs.java:113), which at the next tick emits job_body_gone and hub.leave(job, body); with no travellers left the job ends `no_bodies`, which `_java_job` turns into BodyDied. ServerJobsTest:195 asserts the leave. Only the GotoJob/FollowJob-level end with no_bodies is not asserted.
- Python: `tests/test_companion_session.py::test_follow_an_unseen_player_fails_and_a_dead_body_raises` (removed fb1f55fd): a gone body raised BodyDied, ending the job as a death.
- Java today: FollowJob.java:103-104 drops dead bodies from the step; GotoJob has no equivalent filter. Only FollowJobTest#aDeadBodyIsNotAsked.
- Status: PARTIAL (a dead body is not asked; no test of the end or of GotoJob with a dead body)
- Proposed Java test: companion/GotoJobTest#aBodyThatDiesLeavesTheJob.

### P2 Java gather and stow chest knowledge never reaches Python's weapon fetch
- Verified: new gap found in the second pass.
- Python: `test_gather_runs_the_plan_and_saves_containers` (removed 84d8c7a9): after a gather the chest contents were flushed to the places archive (`flush_containers`), and `_base_weapons`/`_arm` read containers from `gather_state.containers`, hydrated from that archive.
- Java today: the Java gather and stow jobs remember containers in the mod's ServerCrews (saved, loaded, published at GET /crews). Nothing in Python reads /crews, and `_flush` (companion_session.py:1190) runs only on the arm path, so chests filled or found by a Java gather are unknown to Python arming; a weapon stowed in a base chest is not fetched.
- Status: MISSING-BEHAVIOR (the link between the Java container memory and the Python arm path)
- Proposed Java test: tests/test_companion_java_work.py::test_arm_finds_a_weapon_in_a_chest_the_java_gather_filled (Python wrapper reads /crews into gather_state.containers); long term the arm path moves to the combat unit and reads ServerCrews directly.

### P3 Wording and bookkeeping
- Verified: confirmed (the container-save bullet below moved to the P2 gap above)
- goto failure sentence "I stopped at X" and unknown-place list stay in Python (`test_goto_a_failed_walk_says_where_it_stopped`, `test_goto_a_place`): Proposed companion/GotoJobTest#aFailedWalkSnapshotCarriesWhereItStopped.
- Slab-height cell (`test_stance_keeps_slab_heights_and_retarget_threshold`): Proposed base/PlayersTest#aPlayerOnASlabIsInTheSlabsCell.
- Chest save after a Java gather: see the P2 container-knowledge gap.

## Full table
| Python test | Origin | Behavior | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
| tests/test_companion_session.py::test_spawn_sends_the_kept_body_and_records_home | current | Python host spawn | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_spawn_position_prefers_the_saved_state_then_the_world_spawn | current | Python host spawn point | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_no_known_spawn_point_refuses_to_spawn_instead_of_guessing | current | Python host spawn refusal | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_world_spawn_reads_the_26_3_level_dat | current | level.dat file parsing | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_world_spawn_reads_the_older_level_dat | current | level.dat file parsing | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_world_spawn_is_none_when_unknown | current | level.dat file parsing | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_home_is_kept_when_already_known | current | Python session state | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_failed_start_closes_what_it_opened | current | Python host cleanup | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_bridge_polls_run_the_hosts_poll_hook | current | Python bridge poll hook | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_write_atomic_replaces_and_read_state_tolerates_garbage | current | state file IO | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_close_with_despawn_saves_and_logs_out | current | Python host close | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_close_without_despawn_leaves_the_body | current | Python host close | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_close_goes_on_when_a_step_fails | current | Python host close | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_idle_raises_body_died_once_the_body_is_gone | current | Python session idle loop | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_idle_feeds_memory_keeps_the_position_and_trims | current | Python memory/state | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_an_unsafe_position_is_not_remembered | current | Python state file | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_wet_or_airborne_position_is_not_remembered | current | Python state file | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_failed_start_from_the_saved_position_forgets_it | current | Python state file | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_failed_start_from_the_world_spawn_writes_no_state | current | Python state file | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_health_classifies_the_bridge | current | bridge health report | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_snapshot_counts_stacks_and_uses_the_latest_sample | current | Python state snapshot | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_record_progress_writes_progress_json | current | progress file IO | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_say_uses_the_say_client | current | chat say transport | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_places_list_and_remember | current | Python place memory | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_respawn_remembers_death_from_the_body_died_event | current | Python respawn host | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_body_that_left_without_dying_comes_back_where_it_was | current | Python respawn host | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_handled_death_is_not_counted_again | current | Python respawn host | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_respawn_falls_back_to_the_last_sample | current | Python respawn host | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_run_refuses_a_non_job | current | Python intent dispatch | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_template_path_finds_builds_and_lists_the_known_ones | current | build file lookup | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_say_client_posts_with_the_token | current | HTTP say client | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_no_hostile_means_no_threat | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_no_threat_while_the_body_is_not_in_the_world | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_threat_reads_the_newest_sample_and_never_polls | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_loyal_trident_in_the_inventory_is_thrown_at_a_skeleton | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_threat_is_decided_once_per_tick | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_the_spawn_home_is_no_base_but_a_named_home_or_base_is | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_low_health_burrows_where_the_ground_allows | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_threat_knows_the_day_and_whether_the_bot_can_heal | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_weapon_in_a_chest_at_the_base_is_fetched | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit; arm still reads containers from the Python places archive, not Java /crews (see P2 container-knowledge gap) | |
| tests/test_companion_session.py::test_defend_fights_with_the_policys_floor_and_radius | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_widens_the_fight_to_an_archer_past_the_radius | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_passes_the_tactic_to_the_body | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_fight_that_ends_at_once_waits_but_low_health_does_not | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_mob_the_fight_could_not_reach_is_left_alone_for_a_while | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_reports_the_fight_outcome_without_the_inventory | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_reports_a_spear_charges_evidence | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_idle_puts_on_armor_and_a_shield_the_bot_carries_once | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_idle_with_nothing_to_put_on_never_asks | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_dresses_before_the_fight | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_reports_what_a_fight_step_fought_with_what_and_killed | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_reports_the_damage_a_fight_took_and_what_killed_the_body | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defend_reports_an_escape_and_a_step_with_no_body_op | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_trial_sets_the_scene_through_the_body | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_target_the_body_refuses_is_fought_as_the_nearest_instead | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_walk_away_walks_from_the_threats_and_tries_other_headings | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_escape_runs_the_bodys_sprinting_escape | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_cornered_escape_falls_back_to_a_planned_walk | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_regroup_walks_to_the_ally_then_stays_beside_them | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_shelter_walks_home_then_waits_there | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_arm_takes_the_weapon_and_learns_what_the_chest_holds | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit; arm still reads containers from the Python places archive, not Java /crews (see P2 container-knowledge gap) | |
| tests/test_companion_session.py::test_a_failed_container_flush_does_not_hide_what_the_chest_gave | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_chest_that_failed_is_left_until_the_threat_is_gone | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_arm_that_cannot_reach_the_chest_leaves_it | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit; arm still reads containers from the Python places archive, not Java /crews (see P2 container-knowledge gap) | |
| tests/test_companion_session.py::test_burrow_waits_sealed_until_healed_and_day | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_an_armed_bot_leaves_the_hole_once_healed_even_at_night | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_bot_that_cannot_heal_leaves_at_day_anyway | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_body_that_dies_in_the_hole_raises | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_a_burrow_that_failed_is_not_planned_at_that_spot_again | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defense_settings_change_persist_and_reload | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_defense_settings_default_file_and_bad_saved_settings | current | combat/defense unit | STILL-PYTHON | - | future combat/defense unit | |
| tests/test_companion_session.py::test_spawn_shares_the_server_with_other_bodies | current | multi-session host spawn | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_say_client_can_speak_as_a_named_bot | current | chat say transport | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_session_says_as_its_own_bot | current | chat say transport | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_the_host_bridge_reads_only_its_own_body | current | per-body bridge isolation | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_session_opens_the_memory_of_its_own_root | current | memory path layout | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_each_bot_opens_its_own_world_memory | current | memory path layout | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_two_sessions_spawn_their_own_names_where_they_belong | current | multi-session host spawn | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_command_to_one_session_never_reaches_the_other | current | Python job routing per session | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_a_death_is_seen_by_the_body_it_happened_to | current | Python death routing | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_both_dying_in_the_same_moment_each_come_back_once | current | Python respawn host | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_saved_state_is_kept_per_bot | current | state file per bot | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_closing_one_session_leaves_the_other_open | current | Python host close | PLUMBING | - | no Java counterpart needed | |
| tests/test_companion_session.py::test_halt_cancels_the_route_and_releases | removed fb1f55fd | halt cancels the walk and releases the body | COVERED | GotoJobTest#cancelStopsTheWalk:127; FollowJobTest#cancelStopsTheWalk:295 | Release acks were Python bridge plumbing |  |
| tests/test_companion_session.py::test_goto_a_position_walks_far | removed fb1f55fd | goto a position walks there and reports arrived | COVERED | GotoJobTest#walksToThePlaceAndIsDone; GotoSimTest#toAPlace |  |  |
| tests/test_companion_session.py::test_goto_a_failed_walk_says_where_it_stopped | removed fb1f55fd | a failed walk fails with where the body stopped | PARTIAL | GotoJobTest#aFailedWalkEndsItWithTheNavigatorsReason (detail 'to 30 64 0: unreachable'); GotoJob.java:182 end_pose in snapshot | Java gives reason and end_pose; the 'I stopped at X' sentence is Python wording (companion_session.py:1343) and is not asserted | P3 |
| tests/test_companion_session.py::test_goto_a_place | removed fb1f55fd | goto a named place; fails 'could not get to home' | PARTIAL | GotoRequest.java:71 (place kind in mod); GotoOpTest (not checked line by line) | GotoJob takes only pos/player; named-place resolution and unknown-place list stay in Python (companion_session.py:381); no Java test of the failure wording | P3 |
| tests/test_companion_session.py::test_goto_a_visible_player_walks_to_their_feet | removed fb1f55fd | goto a seen player walks to their feet cell | COVERED | GotoJobTest#aPlayerOnTheMoveIsMetWhereTheyAre; Players.java Player.cell() |  |  |
| tests/test_companion_session.py::test_goto_the_asking_player_uses_their_own_position | removed fb1f55fd | goto the asker uses the asker's chat position | COVERED | GotoJobTest#theHintIsWhereTheAskerStands |  |  |
| tests/test_companion_session.py::test_goto_an_unseen_player_fails | removed fb1f55fd | unseen player fails 'I can't see X' | COVERED | GotoJobTest#aPlayerNobodySeesIsAFailureWithoutAHint |  |  |
| tests/test_companion_session.py::test_follow_walks_when_far_waits_when_close_and_ends_only_when_stopped | removed fb1f55fd | follow walks when far, waits when close, retries a failed walk, ends only when stopped | COVERED | FollowJobTest (walk/wait slack, retry after one second, lost sight, cancel); FollowSimTest#aWalkerIsFollowedWithoutFallingBack |  |  |
| tests/test_companion_session.py::test_follow_an_unseen_player_fails_and_a_dead_body_raises | removed fb1f55fd | unseen player fails; a gone body raises BodyDied | PARTIAL | FollowJobTest (not_seen); FollowJobTest#aDeadBodyIsNotAsked; FollowJob.java:103 | Dead body now leaves the job; no test that a dead body ends or reports; GotoJob has no alive filter and no dead-body test | P3 |
| tests/test_companion_session.py::test_gather_already_held_returns_without_planning | removed 84d8c7a9 | gather of an already-held item ends at once | PLUMBING | tests/test_companion_java_work.py::test_gather_what_is_held_already_ends_at_once | Python wrapper over Java job, replaced |  |
| tests/test_companion_session.py::test_gather_runs_the_plan_and_saves_containers | removed 84d8c7a9 | gather runs plan, returns counts, saves chest contents | MISSING-BEHAVIOR | test_companion_java_work.py::test_gather_runs_the_java_kind_and_says_what_it_got | Java gather/stow chest memory lives in the mod ServerCrews (saved, published at GET /crews); nothing in Python reads /crews, so `_base_weapons`/`_arm` (companion_session.py) see only the places archive. See P2 container-knowledge gap | P2
| tests/test_companion_session.py::test_gather_without_a_way_fails_readably | removed 84d8c7a9 | gather with no way fails with a readable reason | PLUMBING | test_companion_java_work.py::test_what_a_group_holds_is_the_jobs_to_say | Python wrapper wording, replaced |  |
| tests/test_companion_session.py::test_gather_short_and_died | removed 84d8c7a9 | gather short names the count; death raises BodyDied | PLUMBING | test_gather_short_says_why; test_a_gather_without_its_body_is_a_death | Python wrapper, replaced |  |
| tests/test_companion_session.py::test_a_failed_container_flush_does_not_hide_the_outcome | removed 84d8c7a9 | failed chest flush does not hide gather outcome | OBSOLETE | 84d8c7a9 (gather and build run as Java jobs) | Java gather does not flush containers through Python; `_flush` remains only for the arm path (companion_session.py:1190). Lost chest knowledge is the P2 gap above |
| tests/test_companion_session.py::test_build_failures_name_the_shortfall_and_death | removed 84d8c7a9 | build failure names the shortfall; death raises | PLUMBING | test_a_build_that_ends_short_says_why:271; test_a_gather_without_its_body_is_a_death | Python wrapper, replaced |  |
| tests/test_companion_session.py::test_host_body_puts_the_follow_target_on_its_walks | removed c94c9c12 | host body hands the follow target to its walks | OBSOLETE | fb1f55fd (follow is the Java FollowJob/Target) | Python follow hook deleted with the Python follow |  |
| tests/test_companion_session.py::test_retarget_moves_the_goal_without_a_new_revision | removed 18450385 | retarget moves goal, drops plan tail and search, keeps revision | OBSOLETE | 18450385 S6 deleted the Python navigation engine | Java: Walker redirect (Walker.java TURN_BLOCKS/TURN_SHARE); FollowJobTest turn threshold |  |
| tests/test_companion_session.py::test_follow_target_retargets_only_after_the_player_moves | removed fb1f55fd | retarget only after the player moved over 2 blocks; name case-insensitive | COVERED | FollowJobTest (turn threshold); Players.find 'any case' (LivePlayers.java) | Case-insensitive find is a mod claim without a verification test |  |
| tests/test_companion_session.py::test_native_driver_updates_the_follow_goal_before_the_stop_check | removed 18450385 | native driver updates follow goal before the stop check | OBSOLETE | 18450385 S6 deleted the Python driver | Java job ticks Target.look before the walk step |  |
| tests/test_companion_session.py::test_a_group_counts_every_member_held | removed 84d8c7a9 | a group counts every member held | PLUMBING | test_companion_java_work.py::test_a_group_is_gathered_as_the_group; Java WantsTest | Count is the job's snapshot now |  |
| tests/test_companion_session.py::test_a_group_is_planned_as_the_group | removed 84d8c7a9 | a group is planned as the group | PLUMBING | test_a_group_is_gathered_as_the_group (want == {LOGS: 4}) | Python wrapper, replaced |  |
| tests/test_companion_session.py::test_a_group_short_reads_as_words | removed 84d8c7a9 | short group reads as words | PLUMBING | test_what_a_group_holds_is_the_jobs_to_say | Python wrapper wording, replaced |  |
| tests/test_companion_session.py::test_an_unknown_group_fails_before_planning | removed 84d8c7a9 | unknown group fails before planning | PLUMBING | test_what_a_group_holds_is_the_jobs_to_say | Job now reports it; wording replaced |  |
| tests/test_companion_session.py::test_flee_walks_away_from_the_threats_and_tries_other_headings | removed 468660a7 | flee walks away and tries other headings | STILL-PYTHON | current test_walk_away_walks_from_the_threats_and_tries_other_headings | combat/defense unit |  |
| tests/test_follow.py::test_goal_moves_to_the_named_player_once_they_move_away | removed fb1f55fd | goal follows the named player after a 2-block move; unseen keeps going | COVERED | FollowJobTest (turn threshold, last seen); Target.java look() |  |  |
| tests/test_follow.py::test_out_of_sight_keeps_the_last_seen_goal | removed fb1f55fd | out of sight keeps the last-seen goal | COVERED | FollowJobTest (last seen plus lost sight) |  |  |
| tests/test_follow.py::test_stance_keeps_slab_heights_and_retarget_threshold | removed fb1f55fd | slab feet keep their height; threshold 2.0; empty name refused | PARTIAL | Players.java Player.cell() (FEET_EPSILON); GotoJobTest#aBadTargetIsRefused | No Java test of the slab cell rule found; threshold constant not asserted | P3 |

## Verification
Checked by: second pass. Gaps checked: 5 (confirmed 3, changed 1, refuted 0; 1 new P2 added). COVERED rows checked: 9 (wrong: 0; all 9 checked).
OBSOLETE rows checked: 3 (reclassified: 0; commits fb1f55fd, c94c9c12, 18450385 exist and match). STILL-PYTHON reclassified: 1 (see below). Names fixed: 110.
Changes:
- tests/test_companion_session.py::test_gather_runs_the_plan_and_saves_containers PARTIAL P3 -> MISSING-BEHAVIOR P2: Java container memory (ServerCrews, /crews) is never read by Python `_arm`.
- tests/test_companion_session.py::test_a_failed_container_flush_does_not_hide_the_outcome PARTIAL P3 -> OBSOLETE: gather runs as a Java job (84d8c7a9); no Python flush after gather.
- Dead-body gap P2 -> P3: ServerJobs.bodyGone already leaves the job (ServerJobsTest:195) and no_bodies maps to BodyDied.
- All 110 names now carry the tests/<file>.py:: prefix (three follow rows use tests/test_follow.py).
- STILL-PYTHON rows were checked against rule 4: all 41 are combat/defense/arm paths with no Java unit (the companion's gather and build already run Java jobs and are not in that group); three arm rows now note the container-source dependency.
