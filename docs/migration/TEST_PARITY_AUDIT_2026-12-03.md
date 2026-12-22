# Python → Java test-parity audit (December 3, 2026)

What this is: every Python test that ever covered bot behavior, current or deleted, checked against the Java that
replaces it. For each one: does a Java test assert the same outcome in the same situation, and if not, does the Java
code even do it? This was a read-only audit. Nothing was implemented, no tests were written, and nothing was run.
Code references are as of `89749e92` (main on December 3).

Why: two live failures turned out to be Python recovery behavior that was lost in the port without anyone noticing,
because the Python test was deleted or never carried across:
- the chest on whose lid a block stood (Python `22c8f7f8` broke the block and retried; Java gives the chest up);
- a tree whose only stand is through a log (`fee4ad14`).

This audit looks for the rest of them.

Per-piece reports with the full row-by-row tables are in [test_parity_audit/](test_parity_audit/). Start with this
file. Go to a piece report for the exact Python test list, the Java evidence for each row, and the verification notes.

---

## 1. Bottom line

- **1,663 Python tests audited** in 17 pieces, each checked twice: an audit pass, then an adversarial verification pass.
- **Of the 979 rows that need Java parity** (excluding plumbing, still-Python and deliberately dropped behavior):
  - 445 (45%) are fully covered by a Java test;
  - 395 (40%) are partly covered;
  - 70 (7%) are behavior that Java has but no test asserts;
  - 69 (7%) are behavior Java does not have at all.
- **13 P1 gaps remain.** A P1 can end, stall or strand a live run. They are listed in section 4. Five of them are in
  the Java build unit, which has not gone live yet, so they will bite at the switch, not today.
- **One pattern explains most of them.** Python recovered from a refusal: it cleared the cause, moved or retried. The
  Java port either gives up after the first refusal (chests, refused routes) or never gives up (a site break with the
  wrong tool, an unreachable scaffold at cleanup, a geometry-unknown loop bounded only by the stall clocks). See
  section 7.
- **Test names alone are not evidence of coverage.** When COVERED rows were re-read, 20 of 318 were wrong; in one
  piece, 9 of 20. Some Java tests that were cited don't exist. The coverage claim in `py_nav_delete_plan.md` does not
  hold for several planner rules (section 7.3).
- **Every expected outcome is settled by one rule: do what a human player would do in that spot.** Eat when hungry,
  ask a teammate, punch out by hand, clear the lid, open the trapdoor, go get more stone. On any failure, find
  what blocked it, remove that, and carry on. Stop and name the cause only when the blocker can't be removed and it
  fails again. Section 5 applies the rule to each open point. None of them needs a separate subsystem.

## 2. Method

**Inputs**
- Every test function in `tests/` today.
- Every test function ever removed from `tests/`: 771, found from `git log -p tests/`, each tagged with the commit that
  removed it. Removed tests were read from `git show <commit>^:tests/<file>`, and the Python code under test was read
  where the test alone wasn't clear.

**Pieces**
- 17 pieces by area: gather (01–03), trees (04), the Python body wrapper (05–06), the companion session and jobs
  (07–08), build (09–12), navigation (13a–15).
- Each piece was audited against the Java that replaces it: `mcb-core/<unit>`, the mod in `mcb-body`, and goldens
  under `mcb-core/golden`.
- Build behavior was audited against the Java build unit, not the live Python runner. The Java build unit is the
  replacement, and its gaps must be known before the switch.

**Status, one per Python test**

| Status | Meaning |
|---|---|
| COVERED | A Java test asserts the same outcome in the same situation (cited `path:line`, `Class#method`) |
| PARTIAL | A Java test covers part of it; the report says which case is not asserted |
| MISSING-TEST | Java does it (code cited) but no Java test asserts it |
| MISSING-BEHAVIOR | Java has neither the behavior nor a test; the report cites what Java does instead |
| OBSOLETE | Dropped or replaced on purpose, with a cited decision doc line, delete-plan stage or commit |
| STILL-PYTHON | No Java unit exists yet (combat, consumables, LLM, arena, dashboard, lab tooling) |
| PLUMBING | Python-only mechanics: HTTP and bridge, JSON shape, CLI, file IO, fakes |

**Priority (gaps only)**
- P1: can end, stall or strand a live run.
- P2: wrong result or wasted work, but the run finishes.
- P3: reporting, events or wording.

**Verification pass.** A second agent re-checked each report on these rules:
- Every gap was confirmed against the Java code and tests. The behavior was grepped by words, events and reasons,
  not only by the cited class.
- COVERED rows were opened and compared. Pieces with more than 25 were sampled at 25 rows spread across the table.
- Every OBSOLETE row needs a citation. "The Python engine was deleted" alone did not count: behavior the Java
  navigator should still have is a gap.
- STILL-PYTHON was allowed only where no Java unit exists. Behavior the Java build or gather job will need when it
  goes live was moved to MISSING-BEHAVIOR.

**Results of the verification pass**
- 102 gaps checked. 20 of 318 COVERED rows were wrong.
- 7 OBSOLETE rows were reclassified.
- About 30 STILL-PYTHON rows were reclassified.
- 11 P1s were refuted or downgraded (section 4.2).

**Limits**
- Nothing was run. Every finding comes from reading code and tests.
- 127 COVERED rows were not re-read. At the observed error rate (about 6%), a handful more are probably wrong.
- Parametrised tests count once.
- In pieces 02, 04 and 10, some removed-test rows give the function name and removing commit but not the file.
- The verifier for 03, 07 and 08 had a context reset mid-run. The 03 and 08 figures come from before it, and those
  two files were not re-opened afterwards.
- Failures that no Python test ever covered can't be found by this method. The two companion P1s (P1-9, P1-10) came
  from live findings, not from a Python test.

## 3. Totals by piece

| Piece | Scope | Tests | COV | PART | M-TEST | M-BEH | OBS | STILL-PY | PLUMB | P1 |
|---|---|---|---|---|---|---|---|---|---|---|
| [01](test_parity_audit/01-gather-run.md) | gather runner, containers, stations, stalls | 92 | 11 | 35 | 7 | 5 | 18 | 8 | 8 | 2 |
| [02](test_parity_audit/02-gather-dig.md) | digging, strip mining, kit, small trees | 112 | 14 | 23 | 3 | 3 | 23 | 0 | 46 | 0 |
| [03](test_parity_audit/03-gather-plan.md) | gather planner | 90 | 61 | 11 | 4 | 1 | 9 | 0 | 4 | 0 |
| [04](test_parity_audit/04-trees.md) | tree felling | 24 | 14 | 6 | 0 | 0 | 4 | 0 | 0 | 0 |
| [05](test_parity_audit/05-cbody-removed.md) | body wrapper, removed tests | 115 | 45 | 26 | 6 | 0 | 36 | 0 | 2 | 0 |
| [06](test_parity_audit/06-cbody-current.md) | body wrapper, current tests | 91 | 13 | 37 | 3 | 5 | 9 | 6 | 18 | 0 |
| [07](test_parity_audit/07-session.md) | companion session, follow | 110 | 9 | 4 | 0 | 1 | 4 | 41 | 51 | 2* |
| [08](test_parity_audit/08-companion-jobs.md) | companion jobs, Java work hand-off | 77 | 14 | 21 | 5 | 7 | 1 | 6 | 23 | 2 |
| [09](test_parity_audit/09-build-plan.md) | build planning, schematics, place sight | 108 | 59 | 26 | 0 | 0 | 10 | 6 | 7 | 0 |
| [10](test_parity_audit/10-build-runner.md) | build runner | 148 | 56 | 44 | 8 | 22 | 11 | 1 | 6 | 3 |
| [11](test_parity_audit/11-site-scaffold.md) | site prep, scaffolding, temporaries | 103 | 33 | 29 | 1 | 4 | 2 | 29 | 5 | 1 |
| [12](test_parity_audit/12-multi-build.md) | multi-bot builds | 73 | 5 | 6 | 0 | 5 | 8 | 26 | 23 | 0 |
| [13a](test_parity_audit/13a-nav-search.md) | route search, planner core | 87 | 32 | 20 | 17 | 0 | 15 | 0 | 3 | 0 |
| [13b](test_parity_audit/13b-nav-planner-session.md) | planner session, plan sets, waypoints, geometry | 110 | 16 | 26 | 4 | 7 | 36 | 0 | 21 | 0 |
| [14a](test_parity_audit/14a-nav-driver.md) | native driver, control loop | 81 | 21 | 16 | 0 | 6 | 6 | 0 | 32 | 2 |
| [14b](test_parity_audit/14b-nav-motion.md) | arrival, gap jumps, water, movement policy | 103 | 25 | 41 | 7 | 0 | 14 | 8 | 8 | 1 |
| [15](test_parity_audit/15-nav-terrain-lab.md) | terrain edits on the way, S4 lab flows | 139 | 17 | 24 | 5 | 3 | 72 | 0 | 18 | 0 |
| **Total** | | **1,663** | **445** | **395** | **70** | **69** | **278** | **131** | **275** | **13** |

\* The two P1s in 07 have no Python test. They are live findings, recorded here because the audit confirmed that no
Java test covers them either.

Where the large STILL-PYTHON counts come from:
- 07: combat, arming and chat in the session.
- 11 and 12: lab challenge and course geometry, verdict code and the multi-bot harness.

None of these hides build or gather behavior. The verifier checked each one against that rule.

## 4. P1 gaps

Each P1 lists:
- what Python did;
- what Java does today;
- the status;
- the Java test to write first, which should fail until the behavior exists. For MISSING-TEST, it should pass at once
  and pin the behavior.

Paths are short: `supply/` means `mcb-core/supply/src/main/java/com/vulpine/mcb/core/supply/`, and similarly for the
other units.

### 4.0 Status (Dec 4)

On main as of 04ff8b91. Nothing has run live yet; mod-install and requalify come first.

| Gap | Status |
|---|---|
| P1-1 chest blocked | Closed. `ContainerRun`/`Delivery` break and replace a lid block (ledger table moves), retry from another stance, else end with the named reason. |
| P1-2 dig out | Closed. Nav digs out by hand. Route planner kept earlier cuts open (`RoutePlanner.addEarlierCuts`); RecordedClimb goldens re-pinned to the honest staircase. |
| P1-3 unreached scaffolds | Closed. Job ends DONE with `job_leftover` naming up to 16 cells. |
| P1-4 towers on abandon | Closed. An abandoned structure takes its towers down before it ends. |
| P1-5 consumables | Closed: hunger in mcb-core base (Consumables, Meal, FoodSource, TeammateFood); builder and gatherer eat, fetch from a chest or a teammate, else `no_food`. Tests: HungerTest, ConsumablesTest, SupplyCasesTest, GatherScenariosTest, IdleOccupantTest. |
| P1-6 tool for a break | Closed. `Tools.harvesting`; site blocked "needs <tool>" if nobody can get it. |
| P1-7 builder short of material | Closed. `Restock` (required) runs a real gather errand (`GatherErrand` in mcb-body); 2nd failure ends `gather_failed`. |
| P1-8 halt and protected cells | Pinned (tests passed at once). |
| P1-9 keep up with a walking player | Fixed Dec 6 (#20): the live 16.9 was the end gap, not lag. The goto "arrived" at once beside a player who was just setting off. A seen player now has to stay beside the body for `GotoJob.SETTLE_TICKS`. Live check 20261206T130958925415Z: end gap 2.9, furthest 4.3. Came back Dec 22 (#55, end gap 16.7) with a player setting off slowly; the wait now restarts when they change cell. Live check 20261222T220528797395Z: end gap 2.9, furthest 4.3. |
| P1-10 relog | Fixed Dec 6 (#21): a check-harness bug, not the bot. The check relogged the leader under a new random name (despawn forgets the body name), so the follower rightly waited for a player who never came back. `check-companion-jobs.py` now relogs under the same name. Live check 20261206T131347794256Z: 22/22, followed again at gap 3.1. |
| P1-11, P1-12 refusals | Closed. `Following` looks, opens (wooden doors, gates, trapdoors via `HandOpened`) or cuts the spot, else routes around, else ends REFUSED naming the spot. |
| P1-13 drowning on route | Closed. `RouteMotor.airRecovery` surfaces before progress. |

### 4.1 The thirteen

#### Chests and supply

**P1-1. A chest that will not open is given up, not cleared and retried.** Piece 01.
- **Python:**
  - `tests/test_gather_runner.py::test_a_table_on_the_chest_is_broken_and_put_down_elsewhere`: a block on the lid
    gives `cannot_open`, so the block is broken and put down elsewhere, and the withdraw is retried.
  - `::test_a_chest_out_of_sight_from_one_stance_is_opened_from_another`, parametrised over `no_line_of_sight` and
    `out_of_reach`: a second try is made from another stance.
- **Java today:**
  - `supply/ContainerRun.java:162`: any open failure ends BLOCKED.
  - `supply/Fetch.java:264`: the chest is skipped for good, and the job FAILs with the container's own reason if
    nothing was gained (:192-199).
  - `supply/Stow.java:143-163`: the chest is excluded.
  - `gather/Delivery.java:94-97`: the failure ends the deposit trip.
  - The mod (`mcb-body/.../BodyContainer.java:44,51`) raises the reason and has no unblocking.
  - Only prevention exists: `reach/FreeSpot` keeps the lid clear when the bot places a chest.
- **Status:** MISSING-BEHAVIOR.
- **Write first:**
  - `supply/ScriptedOutcomesTest#aTableOnTheChestIsBrokenAndReplacedBeforeTheWithdrawIsRetried`
  - `supply/ScriptedOutcomesTest#aChestRefusedNoLineOfSightIsOpenedFromAnotherStance` (both reasons)
  - The same pair in `gather/DeliveryTest` and `supply/StowTest`.
  - The simulator already models `cannot_open` for a full cube on a lid (`sim/BodyOps.java:129-141`), so the case can
    be scripted.

#### Gather

**P1-2. A body buried with no tools gets out the normal way, by hand.** Piece 01.
- **Python:**
  - `tests/test_gather_runner.py::test_buried_without_tools_climbs_a_staircase_to_open_sky`
  - `tests/test_gather_fixes.py::test_only_a_missing_tool_runs_the_escape` (P2)
  - Python needed a separate escape because its walk could not dig by hand.
- **Player answer:** punch the dirt and stone and walk out. The hand is the lowest tool tier, not a missing tool. No
  escape subsystem.
- **Java today:** this already holds in the navigator.
  - `nav/Abilities.java:64-74` prices every terrain block with the best carried tool, or the hand when none is
    carried. It drops a block only when it can't be broken at all.
  - `DropTable.harvestTiers` puts the bare hand first (`base/.../DropTable.java:63-68`).
  - The deferral note at `handoff_gather.md:95` is stale: no separate escape is needed.
  - What's missing is only a test that a bare-handed body walks out with its ordinary route.
- **Status:** MISSING-TEST.
- **Write first:** `nav/NavigatorWalkTest#aBodyBuriedWithNoToolsDigsOutByHand`. Bury the body under dirt and stone
  with an empty inventory, then walk to the surface: it arrives by cutting with the hand.

**P1-7. The gather-then-build hand-off has no Java owner.** Piece 08.
- **Python:**
  - `tests/test_companion_jobs.py::test_the_job_hands_its_scaffolds_set_to_the_build`
  - `::test_a_stalled_gather_ends_the_job_before_building`
  - `::test_refill_skips_gather_when_chests_cover_wanted_and_only_gathers_missing`
  - `tests/test_companion_java_work.py::test_a_build_that_runs_out_gathers_and_goes_on`
  - `::test_a_build_goes_on_with_whatever_could_be_had`
  - `::test_a_build_that_ends_short_says_why`
  - Together: a build ends `blocked` with a shortfall, a gather runs with `protected_cells` (the house) and `keep`,
    then the build runs again with the scaffolds. A gather that gets nothing ends `gather_failed`.
- **Java today:**
  - The build reports `shortfall` and `scaffolds`, then ends `blocked`.
  - The gather accepts `protected_cells` and `keep` (`GatherRequest`, used at `gather/GatherJob.java:143,157`), but no
    Java test passes them.
  - `gather_failed` exists nowhere in Java.
  - The loop lives only in Python `companion_session.build`.
- **Status:** MISSING-BEHAVIOR for the loop and its stop reasons. MISSING-TEST for `protected_cells` and `keep`.
- **Write first:**
  - `gather/GatherJobTest#protectedCellsAreNeverBrokenAndKeptItemsAreNeverDelivered`. This can be written now.
  - `building/BuildHandoffTest#aBuilderShortOfMaterialGetsItAndFinishes`. The player answer: a builder who runs out
    gets more (from a chest, from a teammate, or by gathering it), keeps the house intact, and carries on. The loop
    is Java, per port-on-touch. When the Python `build_job` goes, a Java build owns it; there's no hand-off to a
    Python client.

#### Build (Java build unit; live builds still run Python)

**P1-3. Cleanup has no give-up for a scaffold no stand reaches.** Piece 10.
- **Python:** `tests/test_build_runner.py::test_cleanup_stops_retrying_once_a_round_takes_nothing_down`. Two cleanup
  rounds, then the unreachable temporary is skipped and the build ends.
- **Java today:**
  - `building/TaskSource.java:62-67` offers cleanup only when nothing else is pending.
  - The unreachable scaffold stays a deferred `no_stance` task.
  - After `BLOCKED_TICKS`, `BuildJob.java:399-414` ends the job FAILED `blocked`, so a finished house reports as
    failed.
  - Java does try a downward tower (`HardCellsTest.java:118`), but that needs scaffolding and a reachable root.
- **Status:** MISSING-BEHAVIOR.
- **Player answer:** get to it the way you'd get to any block: pillar up, or break it from below or beside. If every
  way to it is blocked by something that can't be removed, leave it and report the house done with one named
  leftover.
- **Write first:** `building/BuildJobTest#anUnreachableScaffoldIsLeftAfterTwoCleanupRoundsAndTheJobEnds`. Expect the
  job to end with a named leftover, not `blocked`.

**P1-4. A materials stop in the STRUCTURE phase leaves the towers standing.** Piece 10.
- **Python:** `tests/test_build_runner.py::test_a_build_out_of_materials_takes_its_scaffolding_down_before_it_stops`.
- **Java today:**
  - A structure cell that is short of material gives no task but holds the phase (`BuildOrder.pool`,
    `StructureLeft.any` counts SHORT).
  - `TaskSource.java:33` gives STRUCTURE no cleanup, so the towers stay up and `BuildJob.java:414` ends the job
    `blocked`.
  - In DETAILS the short detail falls through to cleanup (`:67`), so that phase is fine.
- **Status:** MISSING-BEHAVIOR.
- **Player answer:** a builder out of stone goes and gets stone, then comes back. The towers stay up, because the
  builder is coming back to them. They come down only if the build is truly abandoned: no chest, no teammate and no
  deposit can supply it.
- **Write first:**
  - `building/BuildHandoffTest#aBuilderOutOfStoneMidWallGetsStoneAndFinishes` (this is the main case; see P1-7);
  - `building/StructureDoneTest#anAbandonedStructureTakesItsTowersDownBeforeItEnds`.

**P1-5. Hunger on a long build.** Piece 10.
- **Python:** `tests/test_build_runner.py::test_a_starving_body_with_no_food_goes_to_the_chests_once`.
- **Java today:**
  - Nothing about hunger or eating in `building` or `supply`.
  - Related P2 from piece 08: `supply/SupplyLedger.topups` (:394) computes food top-ups but is called only from tests.
- **Status:** MISSING-BEHAVIOR. It belongs to the consumables unit, and every long job needs it (build, gather,
  follow), not only the build.
- **Player answer:** when hunger is low, stop and eat. With no food: take some from a chest, or ask a teammate to toss
  some over or bring some back, or get some (an animal, a crop). Then go back to work.
- **Write first:**
  - `companion/ConsumablesTest#aHungryBodyStopsAndEats`
  - `#aHungryBodyWithNoFoodTakesSomeFromTheChest`
  - `#aHungryBodyWithNoFoodAndNoChestAsksATeammateWhoHasSome`
  - `building/SupplyCasesTest#aBuilderLowOnFoodTakesFoodFromTheChest`, which wires up `SupplyLedger.topups`.

#### Site

**P1-6. A site break that needs a tool no body carries is re-offered forever.** Piece 11.
- **Python:** no direct test. The nearest is `tests/test_site_prep.py::test_forbidden_edit_is_reported_blocked`: failed
  cells end in the audit as blocked.
- **Java today:**
  - A `wrong_tool` deferral is not `NO_STANCE`, so `Deferrals.onlyNoStance` (`building/Deferrals.java:132`) is false
    while it is live.
  - The "site ends" condition in `BuildJob.java:363` never fires.
  - `Deferrals.java:52-60,107-110` re-offers the cell on a doubling backoff, with no reason and no end.
- **Status:** MISSING-BEHAVIOR.
- **Player answer:** get the tool. Craft it if you have the inputs, or ask the teammate who has one to bring it or to
  break the block. Only if nobody can get the tool, stop with the reason: "need a diamond pickaxe for the obsidian at
  x y z".
- **Write first:**
  - `building/SiteJobTest#aSiteBreakThatNeedsAToolGetsTheToolThenBreaksIt`
  - `building/SiteJobTest#aSiteBreakNoBodyCanGetTheToolForEndsTheSiteBlockedWithTheReason`. Obsidian with no way to
    a diamond pickaxe: the job ends FAILED `site_blocked`, naming the cell and the tool, within bounded ticks.

#### Companion jobs

**P1-8. Halt has no Java test.** Piece 08.
- **Python:** `tests/test_companion_java.py::test_halt_ends_whatever_the_body_does_and_lets_go`.
- **Java today:**
  - `base/JobHub.halt` exists (`JobHub.java:485`, called at :173 and :467).
  - Nothing asserts that it cancels every job or releases the body's controls.
  - Goto `not_seen`, `left_dimension`, last-seen and cancel are covered (`GotoJobTest.java:127,156,166,185`).
- **Status:** MISSING-TEST.
- **Write first:** `base/JobHubTest#haltCancelsEveryJobAndReleasesTheBodysControls`.

**P1-9. Goto to a walking player falls far behind.** Piece 07. Live finding, no Python test.
- **Java today:**
  - `companion/Walker.turn` redirects only when the goal has moved at least max(2 blocks, 25% of the remaining
    distance).
  - A player walking steadily stays inside that threshold while the gap grows. It was seen at 16.9 blocks.
  - `GotoSimTest#toSomeoneOnTheMove` asserts only the final gap.
- **Status:** MISSING-TEST, and probably MISSING-BEHAVIOR: the share-of-remaining threshold suits follow, not goto.
- **Write first:** `companion/GotoSimTest#aWalkingPlayerIsKeptUpWithOnTheWay`. Assert the largest gap during the walk,
  as `FollowSimTest` does with `scene.furthest`.

**P1-10. Follow after the leader logs out and back in stays offline.** Piece 07. Live finding, no Python test.
- **Java today:**
  - `Target.look` recomputes `online` every tick, and `LivePlayers.find` uses `getPlayerByName`, so the code that was
    read does not explain it.
  - The scripted and simulated relog tests pass.
  - `LivePlayers` has no verification test. The fault is somewhere between the live player source and the job, and
    it is unproven where.
- **Status:** MISSING-TEST at the real-server level.
- **Write first:**
  - `mcb-body/src/verification/LivePlayersTest#aPlayerWhoRelogsIsFoundAgain`
  - `companion/FollowJobTest#aPlayerWhoRelogsInAnotherCaseIsFoundAgain`

#### Navigation

**P1-11. A geometry-unknown storm is bounded only by the stall clocks.** Piece 14a.
- **Python:** `tests/test_native_driver.py::test_unknown_geometry_storm_ends_the_goto_as_stuck`. In the live case, 29
  replans hugged one wall; six quick failures ended the goto `stuck`.
- **Java today:**
  - Each `route_swept_geometry_unknown_or_unsafe` excludes the edge and replans (`nav/Following.java:227`), with no
    counter.
  - Only the 200-tick stuck clock and the 1200-tick no-gain clock (`NavClock.java:14,76`) bound it.
  - `NavigatorReplanTest.java:25-42` tests a single failure.
- **Status:** PARTIAL.
- **Player answer:** a player who keeps bumping into one wall looks at what is actually there, then breaks it,
  climbs it, or goes another way. The walk ends naming the spot only when what is there can be neither cleared nor
  avoided.
- **Write first:**
  - `nav/NavigatorReplanTest#aSpotThatKeepsFailingIsLookedAtAndClearedOrAvoided`
  - `nav/NavigatorReplanTest#aSpotThatCanNeitherBeClearedNorAvoidedEndsTheWalkNamingIt`. A motor fails every route
    there while the body stands still, and nothing there can be broken.

**P1-12. A refused route ends the goto at once.** Piece 14a.
- **Python:**
  - `tests/test_native_driver.py::test_a_route_the_body_refuses_is_replanned_around_not_resubmitted`
  - `::test_repeated_route_refusals_end_the_goto_as_stuck`
  - The live case was house-large, a closed trapdoor refused 35 times. Python banned the route's edges, replanned,
    and ended `stuck` after 6 refusals.
- **Java today:** `nav/Following.java:97-101` `start()` calls `Walk.refused` (`Walk.java:225`), which ends REFUSED with
  no replan (asserted by `NavigatorWalkTest.java:401`).
- **Status:** PARTIAL.
- **Player answer:** open the trapdoor, or go around it. A refusal means the map was wrong about one spot, not that
  the goal can't be reached. Learn what the spot really is, clear it if it can be cleared, otherwise replan around
  it. Stop with the cause only when it can be neither cleared nor avoided.
- **Write first:**
  - `nav/NavigatorWalkTest#aClosedTrapdoorOnTheRouteIsOpenedAndWalkedThrough`
  - `nav/NavigatorWalkTest#aRefusedSpotThatCannotBeClearedIsRoutedAround`
  - `nav/NavigatorWalkTest#aGoalWhoseOnlyWayCanNeitherBeClearedNorAvoidedEndsNamingTheSpot`

**P1-13. No air recovery while a route is active.** Piece 14b.
- **Python:**
  - `tests/test_water_movement.py::test_controller_air_recovery_waits_for_breath_before_route_progress`
  - `::test_air_recovery_reflex_when_swimming_disabled_only_surfaces_or_steps`
  - `::test_air_recovery_surfaces_without_allow_swim_and_ends_with_head_out`
- **Java today:**
  - `mcb-body/.../BodyRuntime.java:770-797`: `treadWater` runs only when no route motor is active.
  - `RouteMotor.tick` has no air or head-under-water check. It has only `SWIM_STALL_TICKS=70` and a 200-tick step
    deadline (`RouteMotor.java:278`), while air lasts 300 ticks.
  - A walk-only route whose body is pushed under water can drown before it ends.
  - The helpers `afloat`, `drowning` and `surface` are tested; the runtime wiring is not.
- **Status:** MISSING-TEST for the breath wait (the behavior is unconfirmed). PARTIAL for the other two.
- **Write first:**
  - `mcb-body/RouteMotorTest#activeNonSwimRouteWithHeadUnderWaterSurfacesBeforeProgress`
  - `mcb-body/BodyRuntimeTreadTest#treadWaterHoldsJumpUntilHeadIsOutThenReleases`

### 4.2 P1s refuted or downgraded in verification (don't re-chase these)

| Claimed P1 | Piece | Now | Why |
|---|---|---|---|
| Stop after consecutive failures | 01 | OBSOLETE | `gather_port_spec.md:88` drops failure limits on purpose (consistent with the no-failure-limits rule) |
| Refused break not retried | 01 | P2 PARTIAL | `gather/Rejected` expires after 600 ticks or 4 cells moved: it delays, it doesn't strand |
| Station recovery cases | 01 | P2 | `GatherStationNicheTest:175-186` asserts fail-closed and item retention |
| Deep ore stair-down, lava/flood cut, gravel in the dug cell | 02 | P2 / P2 / P3 | The navigator tunnels to buried targets (`GatherScenariosTest#p9StoneUnderSixtyBlocksOfDirtIsReached`); `CutRule` has the fluid rule; `g7GravelFallsIntoTheWayDown` asserts gravel |
| Transient refusal of a log; through-a-log stand | 04 | P2 | `Fell` ends FAILED with a reason and gather passes the tree over; no stall |
| Stand dropped while shut in | 05 | P3 | `Ends.drop` only follows a centring failure; `Ends` is per walk |
| Build walk policy (costly, leaves); drop waits | 06 | P2 | `BreakOut` frees a walled-in body (`BreakOutTest:157`); `DropWatch.settled` is bounded (`DropWatchTest:115`) |
| Food and scaffold top-ups | 08 | P2 | Rules tested (`SupplyLedgerTest:495`, `SupplyRulesGoldenTest`); food just isn't wired |
| Goto `not_seen`, `left_dimension`, cancel | 08 | COVERED | `GotoJobTest:127,156,166,185`, `FollowJobTest:172,217` |
| Shut-in drop that hurts | 10 | COVERED | `ReachWorkTest:90-97` (accept at 20 health, refuse at 7), `BreakOutTest:717,729` |
| Stalled fill cell is fatal | 11 | P2 | One stall doesn't end a worker; `Deferrals` sets the cell aside after 2 failures before a stall streak forms |
| Boxed-in dead plan | 13a | COVERED | `NavigatorReplanTest:77-95` asserts the one-time clear, the retry and the end |
| Blocked edit step | 13a | P2 | `StepMotor` has a 60-tick no-progress give-up; `NavigatorEditTest:98,120` turn it into an exclude and replan |

## 5. Expected outcomes: what a player would do

The bots are meant to play like a capable human teammate. So when it's unclear what a test should expect, ask what a
human player would do in that exact spot. Bots can chat with each other and can see the whole loaded world, so
"ask a teammate" is always an option. They have less excuse to be stuck than two humans do.

**The default on any failure:**
1. Try to do the task (path there, open it, break it, place it).
2. If it fails, find what is blocking it and remove that. Break the block on the lid, open the trapdoor, get the
   tool, move the mob, ask a teammate.
3. Carry on with the task.
4. Only when the blocker can't be removed and the task fails again: stop, and name the cause.

A retry count on its own is not recovery. "Try twice, then stop" with no unblocking step in between is how the bots
keep ending up stuck. Never a silent give-up, never an endless retry.

None of the points below needs a new subsystem. Each is the normal toolkit (walk, break, place, craft, fetch, ask)
used in one more situation.

| # | Situation | What a player does | Gap |
|---|---|---|---|
| D1 | The body refuses a route because the world isn't what the map said (a closed trapdoor) | Open it, or go around it if it can't be opened: update the map, then replan. Stop with the cause only if nothing gets it through | P1-12 |
| D2 | One worker's code throws | That worker drops out loudly with the error in the report; the rest of the crew carries on and picks up its share | P2, 12 |
| D3 | An edge failed on an earlier walk (the vine rise that failed 25 times) | Remember it: a player doesn't climb the same broken vine 25 times. **Closed (#47, Dec 6):** `EdgeHistory`, a doubling price per failure, forgiven when walked or changed | P2, 14a |
| D4 | Buried with no tools; ore far below | Punch out by hand with the normal route (the navigator already prices hand cuts, `Abilities.java:64-74`); dig down with the normal cut route. No escape or staircase subsystem; the `handoff_gather.md:95` deferral is stale | P1-2, 02 |
| D5 | No scaffolding held, a tower is needed | Pillar with dirt or cobblestone, whatever is spare | P2, 11 |
| D6 | Was the block really placed? | Look at it: the world check is the confirmation. No separate debit counter | P3, 15 |
| D7 | Hostile mobs near the route | Route around them: pass threats to the planner, as a player keeps away from a creeper | P3, 15 |
| D8 | "Go to the base", "the mine" | Remember named places and use them; that's the planned PlaceBook unit, not a drop | 13b |
| D9 | Blocks placed to get somewhere (pillars, bridges, footholds) | Take them down when finished near home or a build, and get the blocks back; a one-off dirt pillar far out in the wild can stay. **Closed for trees (#31, Dec 6):** `Fell` takes down its footholds near the tree | P2, 04, 15 |
| D10 | Golden `seeded_13` encodes the `birch_planks` "no source" bug | **Closed (#27, Dec 6):** golden corrected by hand | P2, 03 |
| D11 | A sheep blocks a one-wide gap | Push past it or shove it aside; hit it only if it won't move and isn't someone's | P2, 14a — **closed #48** |
| D12 | Ground dug up around the build, idle towers, running out of footholds | Fill the holes, take down towers no longer used, carry a stack of dirt | P2, 10. **Done:** holes #36, towers #37, foothold stock #38 (Dec 6) |
| D13 | Builder runs out of material | Go get it (chest, teammate or gathering), leave the house alone, come back and finish. A Java job owns the loop | P1-7, P1-4 |

## 6. P2 and P3 gaps by area

One line each: the gap, then the proposed Java test. Piece numbers are in brackets. Full evidence is in the piece
report.

### 6.1 Gather, supply and trees (P2)

- **Closed (#24, Dec 6).** A refused break is not retried from another stance, and a blocker named by `no_line_of_sight` is not broken [01]
  → `gather/MineBlocksRetryTest#aBreakRefusedOutOfReachIsTriedAgainFromAnotherStance`,
  `#anEntityInTheWayRetriesTheSameBlockFromAnotherStance`, `#aSolidBlockerNamedByNoLineOfSightIsBrokenFirst`.
- `Explore.surfaceNear` (±24 y scan) has no test; the explore ring and canopy skip are unproven [01] → MISSING-TEST.
- Hunting: no bow-and-arrows test and no re-approach test; the health floor is only partly asserted [01].
- **Closed (#29, #94, Dec 6): tested; a sole body that died now ends `died`.** The "died" stop (`GatherJob.java:258-259`) has no test [01] → MISSING-TEST.
- **Still open (#94 notes).** An unreachable patch is not shown to be skipped as a whole; the second-chest placement gap is unasserted [01].
- A body down a shaft whose tool breaks: no test that it crafts and resumes or stops with a reason [02]
  → `gather/GatherScenariosTest#aBodyInAShaftItDugClimbsOutWhenTheToolBreaks`. **Closed (#26, Dec 6): a follower
  re-plans when the body's tools change (`nav/Following`, `NavigatorAbilitiesTest`).**
- ~~A lava wall is not asserted for `CutRule`; only water is [02]~~ Closed Dec 4:
  `route/CutRuleTest#aWallWithLavaBehindIsNotCut` (lava beside or above refuses the cut; lava below does not).
- A non-moving goto failing, and a map upload not counting as a stall: both MISSING-TEST [02].
- Resuming underground after a shaft dig restarts the surface rings [02] → MISSING-BEHAVIOR. **Closed (#25, Dec 6): exploring searches the ring points at the body's own depth.**
- Planner [03]:
  - ~~the hunt weapon with the biggest single hit, and sparing a nearly worn axe~~ Closed Dec 4:
    `gather/ToolPolicyTest#theHuntTakesTheWeaponThatKillsInFewestStrikes`, `#aWeaponTheKillWouldBreakIsSpared`;
  - ~~a mixed mining job crafting at most one wooden pickaxe; cobble for the furnace when two pickaxes are held~~
    **Closed (#28, Dec 6):** `gather/HeldStockPlanTest#aMixedMiningJobCraftsAtMostOneWoodenPickaxe`,
    `#twoHeldPickaxesStillMineTheCobbleForTheFurnace` (both held without a change);
  - ~~the four December 2 planner bugs (`seeded_13`, an equipped copper pickaxe not counted as held, the starter shovel
    before the table, ingredient count)~~ **Closed (#27, Dec 6):** `gather/HeldStockPlanTest` pins each, and the
    `seeded_13` golden was corrected by hand.
- Food top-up is computed (`SupplyLedger.topups`) but never called from main; scaffold top-up is wired
  (`ScaffoldMoves.java:93`) but has no building-level test [08].
- ~~Chest knowledge from the Java gather (`ServerCrews`, `GET /crews`) never reaches the Python `_arm` weapon fetch [07]
  → Python wrapper test now; the combat unit later.~~ **Closed (#30, Dec 6):** the defence reads its crew's
  containers from `GET /crews` with something in sight; the crew's record of a chest wins over the bot's own.
  Tests: `test_companion_session.py` (`*crew*`).
- Trees [04]:
  - ~~a transient refusal (a mob, or a leaf break timing out) is not retried from the same stand~~
    (closed Dec 4: `Fell` retries an `entity_in_way` or `timeout` once from the same stand; `trees/FellTest`
    `#aRefusalThatClearsIsTriedAgainFromTheSameStand`, `#aCoveringLeafThatTimesOutOnceIsCutOnTheSecondTryFromTheSameStand`,
    `#aTransientRefusalTwiceInARowFromOneStandIsRefused`);
  - **Closed (#32, Dec 6).** a through-a-log stand has no real-scene test → `trees/FellSightSimTest#aTreeWhoseOnlyStandIsThroughALogFailsWithoutBreakingItByWalking`;
  - **Closed (#31, Dec 6).** a foothold placed outside the trunk is never taken down (D9) → `Fell` takes down the blocks its walks put down near the tree, top first; `trees/FellTest#aFootholdTheWalkPlacedOutsideTheTrunkIsTakenDownAfterTheFellTopFirst`.

### 6.2 Body and walk policy (P2)

- ~~Build walks: no costly set for placed build blocks; protected leaf cells are never breakable [06].~~
  **Closed (#34, Dec 6):** leaves grown into a template cell are now cut, not protected (`Crew.walkRules`). The costly
  set for placed build blocks is closed as superseded: the Dec 2 BreakOut decision makes the house's own blocks the
  last way out, not a priced shortcut (DECISIONS). Tests: `BuildWalkRulesTest`.
- ~~`WalkRules.keepShut` is never set by any caller, so finalization walks don't keep the doors shut [06].~~ **Closed (#33, Dec 6):** not a gap. A finished house's doors are walked through and shut behind the body, as a player does (`BuildingMoves.closeBehind`, rule in `HandOpened.behind`, tested in `HandOpenedTest`); keepShut stays for doors that must never open, and finalization does not set it, which would shut a bot inside the house.
- ~~A remembered drop last seen falling is not forgotten [06]~~ (closed Dec 4: already correct; pinned by
  `gather/DropWatchTest#aRememberedDropLastSeenFallingIsForgottenNotWaitedOn` and `#aDropThatLandsEndsTheWait`).
- Failed edges and the stuck clock start fresh per walk by construction (`nav/Walk.java:39-40`), but only the rules are
  pinned by a test [05].
- No test that a body with nothing to place takes no partial route that needs a block [05].
- No test that a goal straight up with no place supply fails at once [05].
- Foothold material preference (dirt, then cobblestone, then spare blocks) and "scaffolding only when carried" are
  unasserted [05].
- One walk clock covers all candidate stands, so a bad first stand can use the whole budget. No test of walking on
  after a hidden-face arrival [05].

### 6.3 Build and site (P2)

- **Closed (#41, Dec 6).** Windows [09]: the gap under a wall above, a detail a layer up, held panes or bars not causing a fetch, an
  unplaceable detail releasing the glass.
- Rotated and mirrored house loop [09]: the sequence golden runs unrotated fixtures only.
- **Closed (#43, Dec 6); flowing water or lava now has no placing item and costs nothing.** Hand cases [09]: sand over air, hanging lanterns, bottom-up breaks, a half slab completed rather than broken, an
  unknown neighbour as no support, a door placed closed. The half-slab completion cost still counts a whole block (noted on #43).
- **Closed (#43, Dec 6).** Material special cases and flags [09] (`MaterialsTest` covers a subset).
- Python build behaviors with no Java counterpart [10] (D12):
  - **Closed (#36, Dec 6).** restoring ground the walks broke;
  - reclaiming idle towers; **Closed (#37, Dec 6).**
  - waiting for a collapse and picking up dropped scaffolding; **Closed (#37, Dec 6).**
  - spare-foothold stock;
  - the step cap;
  - the pre-build footprint survey (Java ends `site_unknown`).
- Dirt and spare-block pillar towers are left to the navigator, with no building test. No test that a door a cleanup
  walk opened gets closed [10].
- Refill [08]:
  - **Closed (#40, Dec 6); no `order` option exists, `LocalOrder` and the `PlaceRules` sort are pinned instead.** "a half-built house needs only the rest", the order option and sealed attic air are unasserted;
  - structure-before-decor is done by the `later` flag (`Assignment.java:30-31,136-158`) with no test.
- ~~One worker's exception ends the whole build job (D2) [12].~~ **Closed (#39, Dec 6):** the worker drops out through `JobHub.dropBroken` (a `job_worker_error` event and the error listener), the report lists it under `worker_errors`, and the rest of the crew carries on; with nobody left the job fails `worker_error`. Tests: `WorkerErrorTest`, `JobHubErrorsTest`.
- **Closed (#44, Dec 6), except the two MISSING-BEHAVIOR rows: `need_materials` ends `site_blocked`, and Java has no
  approach-an-unknown-cell-once step.** Site [11]:
  - A stalled fill cell is set aside, but there is no job-level test
    (`building/SiteJobTest#aFillCellABodyStallsOnIsSetAsideAndTheRestIsFilled`).
  - Temporary blocks: Java uses scaffolding only (D5).
  - Stop reasons `site_blocked` (a protected chest in the margin), `site_unknown` and `need_materials` are not
    asserted at job level. Golden `prepare_site.json` is read by no Java test.
  - A low leaf over a fill column is cut first (`SiteTasks.java:52,144`), but that's not asserted.
  - An unknown cell is approached once and then reported, but that's not asserted.
  - Body-level site mechanics are unasserted: batching edits in reach, walking off a borrow hill, no blind
    placements, walking to a pond plant.
  - The fill order nearest the body is unasserted.
  - Dropped scaffolding is not picked up after a take-down (MISSING-BEHAVIOR).

### 6.4 Navigation (P2)

**`RoutePlanner` rules with code but no test** [13a]. The delete plan said these were covered; they aren't.
- The code exists (`RoutePlanner.java:38-50, 137-141, 456, 596, 972-1015, 1580-1603, 1912`) for:
  - diagonals (dip, deep hole, unknown side, hazard);
  - the jump penalty and the octile heuristic;
  - favoured-route halving (`withHistory`, FAVOR) and the 0.9 tail cutoff;
  - edit-chain escalation;
  - swim costs and ladder gaps.
- Write: new check groups in `mcb-body/RoutePlannerTest`.

**Refusals, partial routes and replanning** — **Closed (#46, Dec 6); the redirect case found a bug (a search that
finished after a redirect was followed), fixed in `Planning.tick`.**
- Refusal matrices for dig-down, descend, pillar and water landing are partial [13a].
- A blocked edit step should recentre once, then fail. Nothing asserts that at tick level
  (`mcb-body/StepMotorTest#aBlockedEditStepRecentresOnceThenFailsWithAReason`) [13a].
- No walk-level test of a first partial route that starts with an edit, or of a thin-wall cut [13b].
- No test that an old goal's finished search is never adopted after a redirect [13b].
- No test that an incomplete search is retried when the terrain changes [13b].
- **Closed (#47, Dec 6):** edge failures are remembered across walks as a doubling price (D3). **Closed (#48, Dec 6):** an unowned farm animal that stops the walk is hit once and the walk goes on (D11) [14a].
- Smaller [14a]:
  - **Closed (#49, Dec 6); the unload and mid-search change cases found bugs, tracked in #95.** an identical resubmitted route must not reset the no-gain clock;
  - an unloaded cell must not lift an excluded edge (fixed, #95);
  - a debit adjusted for pickups;
  - look-ahead replan of a piece planned on an old map (a change during a search now replans, #95).

**Start, landing and stance cases** — **Closed (#50, Dec 6).**
- Waiting for the landing before planning (`Planning.java:56-57`) is unasserted [13b]
  → `nav/NavigatorWalkTest#aBodyInTheAirPlansOnlyOnceItHasLanded`.
- Start stance with the head under water on the bed, and a plain ledge edge [13b].
- Route-motor waypoint completion on the trailing edge of a descent, the leading edge of a slab and a lower stair
  half [13b].
- The bubble column is a hazard in `RouteGeometry.java:17`, but no route test asserts it [13b].
- Placement against any wall beside the cell; a top slab as the floor to edit from [13b].

**Motion**
- Gap jumps [14b]:
  - ~~landing on magma or cactus; the four directions; bad `max_gap` values~~ Closed Dec 4 in
    `mcb-body/GapMotorTest` (magma, cactus and bubble-column landings refused in all four directions; `max_gap` -1, 3,
    1.0 and 2.5 rejected);
  - runway slow-down is still untested: `tick()` needs a real `ServerPlayer`.
- Movement policy [14b]: a level waypoint over a pit that opens up with drops off; a zero-drop ascent keeping its
  support. **Closed (#51, Dec 6): `mcb-body/RouteMotorTest`, `RoutePlannerTest`.**
- Water [14b]: flowing water costing more than still; a lily pad or ice ceiling over a surface column. **Closed (#51).**
- Old facade [14b]: a blocked eye ray oscillating between aim and jump; look-ahead speed on corners. **Closed (#51)
  except the aim/jump oscillation itself, which needs a real `ServerPlayer` (live only), like the runway slow-down.**
- Pillar [15]: the jump window and changed preconditions are in code (`StepMotor.java:690-693,384,392-395`) but only
  the happy path is tested. **Closed (#52, Dec 6): `mcb-body/StepMotorTest` pins the failures. Live only: the
  in-air timing of the jump window, `native_material_reserve` and `native_placement_anchor_changed`.**
- Staircase stack [15]: per-layer confirmation, the sneak edge stance, the limits and the unknown base are untested.
  Retreat from a leaning body is MISSING-BEHAVIOR: the step gives up after 60 ticks instead of backing off.
  **Closed (#53, Dec 6): all covered by sim tests. The retreat already existed in both motors. Fixed: an unseen base
  with nothing to click now ends `native_edit_geometry_unknown` instead of stalling, and a wall anchor below the feet is
  clicked leaning out from the edge.**

### 6.5 P3, in short

- **Planner** [03]: ~~"needs tier" reason untested~~ (closed Dec 4: `gather/CostModelReasonTest`); unhandled recipe type not reported; `foodNeeded` is dead in both
  languages; vision radius bound; group and station reporting details.
- **Trees** [04]: ~~axe preference by destroy speed~~ (closed Dec 4: mcb-body `BreakTask.bestOf`, `BreakTaskTest`).
- **Walk** [05]: tick clocks rather than wall time; trapdoor rankings; hotbar slot choice.
- **Session** [07]:
  - goto failure wording;
  - slab-height cell;
  - a dead body in a goto or follow job (the mod already removes it via `ServerJobs.bodyGone`; only the job-level
    end is untested).
- **Build** [08, 10]: phase clock buckets.
- **Multi-build reports** [12]: failures by reason, wasted work, stall text, chest trips, wall time, counts kept after
  a crash.
- **Navigation** [13b]:
  - named places (future Java PlaceBook);
  - build stance and block-shape predicates;
  - plan-set edge cases (irrelevant once S7 deletes PlanSets);
  - a far walk ending at another height;
  - hanging-scaffolding edit stance;
  - terrain forecast.
- **Navigation** [14b]: centring with the feet off the stance level; terrain seen then unloaded is not remembered
  (`nav_port_spec.md:394`).
- **Navigation** [15]: survival cost (D7); placement confirmed from the world, not a debit (D6); `exactInt` limits;
  the `terrain_step_refused` event; a solid pillar tower starting at once; counting a head cut that hides a foot cut.

## 7. Cross-cutting findings

### 7.1 Recovery after a refusal was lost (the main pattern)

Python's recovery lived inside runner steps that were never ported as behavior. Java went one of two ways:

| Situation | Python | Java today | Shape |
|---|---|---|---|
| Chest won't open | Clear the lid, try another stance, retry | BLOCKED once, chest skipped (P1-1) | Gives up too early |
| Route refused by the body | Ban the edges, replan, stop after 6 | REFUSED at once (P1-12) | Gives up too early |
| Break refused | Retry at once from another stance, break the named blocker | Closed (#24, Dec 6): `MineBlocks` retries once from another side and breaks a named, breakable blocker first | Fixed |
| Log refusal that clears (mob, timeout) | Retry once | Never again from that stand | Gives up per stand |
| Site cell with the wrong tool | Report blocked | Re-offered forever on backoff (P1-6) | Never gives up |
| Unreachable scaffold at cleanup | Two rounds, then skip | Ends `blocked` after idle ticks (P1-3) | Wrong end |
| Geometry-unknown edge | Count, end `stuck` after 6 | Exclude and replan with no count (P1-11) | Bounded only by clocks |
| Same edge across walks | Remembered, escalating | **Closed (#47):** priced, doubling per failure (D3) | Priced, not banned |
| Staircase into a leaning body | Retreat, then place | **Closed (#53):** steps back, then places (it always did) | Same |

When writing Java tests, test the refusal path, not only the happy path. Every Java unit with a `BLOCKED`, `REFUSED`,
`reject` or `defer` should have a test that runs the refusal and asserts what happens next. What should happen next
is the default from section 5: remove what blocked it, then carry on. The job stops with the cause only when the
blocker can't be removed. A test that only checks "gives up after N tries" is testing the wrong thing.

### 7.2 Java tests prove rules; Python tests proved situations

Most of the 395 PARTIAL rows fall into one of two kinds:
- a rule in one class is tested (`CutRule`, `Rejected`, `DropWatch`, `PlaceRules`), but the end-to-end situation the
  Python test set up is not;
- a golden case checks plan output, but not what the job does with it.

The simulator (`mcb-core/sim`) can stage most of these situations. Scenario tests in `GatherScenariosTest`, `SiteJobTest`,
`BuildSimTest` and `NavigatorWalkTest` are the right home.

### 7.3 Coverage claimed by name is unreliable

The second pass re-read 318 COVERED rows; 20 were wrong. In piece 06, 9 of 20 were wrong, and 2 rows cited
`SectionScan` tests that don't exist (the real class is `WorldScanTest`). The coverage claim in
`py_nav_delete_plan.md` does not hold for the diagonal, favouring, cutoff, edit-chain and swim-cost rules (13a).
Before deleting more Python, read the Java assertion rather than matching on the method name.

### 7.4 Goldens

- ~~`seeded_13` in `golden/gather/plan.json` encodes a known planner bug~~ Closed (#27, Dec 6): corrected by hand
  (D10).
- `golden/site/prepare_site.json` and `golden/gather/helpers.json` (`food_needed`) are read by no Java test.
- A golden counts as coverage only where its data contains the case. Several "golden-covered" claims were narrowed
  for that reason (09, 11).

### 7.5 Seams between Java and Python have no owner

Three gaps sit where a Java job hands off to Python, or back. None has a test on either side:
- the gather-then-build loop (P1-7);
- ~~`ServerCrews` chest memory not reaching Python arming (07);~~ closed (#30);
- live `LivePlayers` lookup (P1-10).

### 7.6 Holes on both sides

These are not regressions: neither Python nor Java has them. They still matter for the live runs.
- Blocks that walks place outside a trunk, and pillar, staircase and bridge blocks, are never taken down.
- An unhandled recipe type is not reported.

## 8. Suggested order of work

Following the TDD rule: write each test, run it, watch it fail, then implement. MISSING-TEST rows are the exception:
the test should pass at once and pin the behavior. If one fails, the code citation was wrong, and that's a finding.
One unit per subagent issue.

1. **P1s that need no decision**, by unit:
   - supply: P1-1 (`ScriptedOutcomesTest`, plus `DeliveryTest` and `StowTest`);
   - building: P1-3, P1-4, P1-6;
   - base: P1-8;
   - companion: P1-9;
   - mcb-body: P1-10 (`LivePlayersTest`) and P1-13;
   - nav: P1-11;
   - gather: the `protected_cells`/`keep` half of P1-7.
   - nav: P1-2 (dig out by hand) and P1-12 (open or go around);
   - P1-7 and P1-4 together: the builder fetches what it lacks and finishes;
   - P1-5 eating, with the consumables unit.
   Section 5 gives each one its expected outcome.
2. **The 70 MISSING-TEST rows.** These are cheap: the behavior exists, only the pin is missing. They are listed per
   piece in the full tables.
3. **P2 MISSING-BEHAVIOR,** with the outcomes in section 5 (D2, D3, D5, D9, D11 and D12).
4. **P2 PARTIAL scenario tests** (7.2), area by area.
5. **P3** when a unit is next touched (port-on-touch).

## 9. Files

- Per-piece reports: [test_parity_audit/](test_parity_audit/). Each has a counts line, a Gaps section (P1 first, each
  with a `Verified:` line), the full table with every Python test exactly once, and a `## Verification` block listing
  every change the second pass made.
- The briefs both passes worked from: [00-BRIEF.md](test_parity_audit/00-BRIEF.md) and
  [00-VERIFY.md](test_parity_audit/00-VERIFY.md).
