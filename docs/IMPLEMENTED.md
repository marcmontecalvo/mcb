# Implemented behavior and verified scope

This page summarizes capabilities backed by repository evidence. It separates
code availability, automated checks, development/live runs, and qualification.
Evidence is source-bound where the artifact records a source hash; recheck that
hash against the installed code before relying on qualification. Detailed
attempts and historical provenance remain in their linked proof files and run
records.

For a short summary read [STATUS.md](STATUS.md). Proof files from October and November, and the
migration specs and handoffs, were removed on December 22, 2026; where this page names one, read it with
`git show 33cf79c6:docs/<name>`.

## Lab foundation and qualification

On the lab server running `ba53f56`, all 48 placement checks passed
(`results/companion/20261201T011934897743Z/summary.json`). The body broke dirt with
all 36 slots full of dirt. With nine wooden pickaxes in the hotbar and 27 dirt stacks
behind them, it swapped dirt into slot zero, broke the block and retained all nine
undamaged pickaxes. The run exercised the live inventory and break operation.

Two arena smoke matches used the same mod. The vault raid ended after four of six
waves with 22 kills (`results/companion/arena/20261201T012031Z.json`). In the
Crossroads duel, MCBot2 defeated MCBot in 19.7 s
(`results/companion/arena/20261201T012306Z.json`).

On `fbe3d78` the full live battery passed 15 of 18 (`results/battery/qual-fbe3d78/full`), the
Python suite 3,767 of 3,767 and all three Java builds. `scaffold` failed on blocks left by
check-placement and passed after the check cleaned up (`553872c`,
`results/battery/qual-553872c`).

On `79bc623` nine battery checks ran live (`results/battery/qual-79bc623/subset`): eight passed,
including `iron-xray` (run `20261201T044119731533Z`). `small-house` placed 84 of 84 blocks with no
search-cap hit and failed on a 5.8 s standstill (run `20261201T045312165965Z`).

On `8a48c44` (scaffold routes: the dig estimate no longer builds or climbs from mid-air) 14 of 16
battery checks passed live (`results/battery/qual-8a48c44/20261201T134515Z`; `iron-xray` and
`iron-raw` in `iron-rerun` beside it, both without a standstill, after a T3 restart ended the first
run). `scaffold-challenges` met its objective and failed on a 7.4 s standstill: one `descend`
search of 8,576 nodes (8,578 before the branch). `scaffold-course` failed on leg 7, in the Python
pickup of dropped scaffolding. Neither comes from the branch. `small-house` was not in this set.

| Capability | Verified scope | Evidence and limits |
|---|---|---|
| Local Minecraft 26.3 bootstrap | G0 passed: generated C1 geometry was checked across 98,441 blocks with zero mismatches; human join and inspection were recorded. | [gates.json](gates.json), [SETUP_STATUS.md](SETUP_STATUS.md). G0 is bootstrap evidence, not body qualification. |
| Initial C1 body profile | G1 passed for `initial-c1-survival-v1`: movement, aiming, log mining, and pickup within the frozen profile. Automated mechanics 39/39 and supplementary protocol checks 24/24. | [gates.json](gates.json), [G1 capability review](G1_CAPABILITY_REVIEW.json), [G1 body proof](G1_BODY_PROOF.json). Entity attack, combat knockback, construction, and dimension travel remain outside this initial profile. |
| Reset, episode recording, and execution | G2/G3 records cover the frozen initial C1 scope and deterministic perception-goal attempts. | [gates.json](gates.json), [G2 reset proof](G2_RESET_PROOF.json), [G2 episode proof](G2_EPISODE_PROOF.json), [G3 execution proof](G3_EXECUTION_PROOF.json). Gate evidence applies to its recorded source/configuration only. |

## Navigation and planner

| Capability | Verified scope | Evidence and limits |
|---|---|---|
| Java navigation planner and body motor | Java is the only planner and walker. The Python navigation engine and its delivered-map parity tool are deleted (S3-S6, Nov 30: [migration/py_nav_delete_plan.md](migration/py_nav_delete_plan.md) section 7; about 11,900 source lines and 9,900 test lines). | See the dated implementation record in [ROADMAP_HISTORY_2026-11-15.md](ROADMAP_HISTORY_2026-11-15.md) and the authoritative [navigation direction](NAVIGATION_DIRECTION_2026-10-28.md). Recheck source and gate hashes before treating any historical pass as current. |
| Deterministic C2-C5 development navigation | A frozen development cohort is recorded as 80/80. This is deterministic development evidence, not model performance or a fresh qualification of later body edits. | [G5 navigation proof](G5_NAVIGATION_PROOF.json), [gates.json](gates.json). Consult the proof's source/config hashes and acceptance scope. |
| House-large speed fixes (Nov 19, 2026) | RouteMotor follows routes over any collision-box top when shapes are on and uses the request's arrival radius for centre-only climbable arrivals. Bridge route refusals ban the route's edges and stop as `stuck` after a refusal storm; refused centrings are not requested again. Plan requests reference uploaded protected/costly sets by sha256 (`planner_set`, `plan_set_unknown` retry); route plan 47,956 B to 5,423 B, terrain plan 42,848 B to 1,318 B. Prefetch and dry-terrain verdicts compare snapshot cells (`map_change.py`) instead of revision numbers. Build: path-aware `on_pass`, 8-block zones, scaffold teardown only when short or the zone is done. Goto: per-candidate progress budget, failed-stance memory, polled drop pickup; `ProgressWatch` no longer counts far failures as progress. Site prep skips fills out of reach. | Unit and Java verification only (1678 Python tests; RouteMotor 207, RoutePlanner 107, PlanSets 21 checks). Needs mod rebuild, `mclab mod-install` and live requalification; zone size 8 and the 180-tick candidate budget are untested live. Source: run 20261119T133618892664Z analysis. |
| Water and vine escape (Nov 19, 2026) | `RoutePlanner.noGoalStance` no longer proves a goal over still water unreachable when swimming is on (the swim stance is the cell above the water); this was the `wading-trapped` regression (0-node unreachable). RouteMotor keeps a rising climber within 0.15 of the column centre (`CLIMB_CENTRE`) so its head does not catch leaves in the next column, and holds jump on a climb edge while in water below the target (a level swim-stance-to-vine edge used to sink the body). Failed route edges are remembered for the body's session (`native_driver.EdgeFailures`): each repeat doubles the ban up to 6,400 ticks and a new walk starts with them banned, but a ban holds only while every block in the edge's footprint (both ends' box, one cell wider, floor to one above head) reads as it did when it failed; a changed block forgets the edge and its count, an unknown cell does not. | Python tests; RouteMotor 211, RoutePlanner 108 checks. Live: battery `wading-trapped` PASS; new battery check `vine-escape` (`scripts/check-companion-vine-escape.py`, pond and vine column from run 20261119T202232979013Z) reached its goal but stood still 9.6 s in run 20261119T212820324510Z (the wet climb edge), fixed after. |
| Companion walks on the Java `goto` (Nov 30, 2026) | Every `CompanionBody` walk (`goto_stance`, `walk_to`/`walk_far`, `dig_to`, `pillar_to`) is one `goto` round trip (`mclab.body_walk.walk`); the Python stance search, `_GotoController`, `StuckGuard`, dead ends, failed-stance memory, `on_pass`, `plan_ahead`, `escape_hole`, `get_down` and bridge stances are gone, and the navigator's own clocks end a walk. Policy carries materials (temporaries the build needs none of, or scaffolding only when the build carries it), break costs/tools, protected cells, built breakable cells as new `costly` cells at `BUILD_BREAK_COST`, doors kept shut and reserve; the walk-narrowing switches (`no_placing`, `walking_with_edits`, the hurt-drop retry, a fixed `max_drop`) were deleted (see the abilities row below). About 1,600 lines of Python navigation left `companion_body.py` and 376 left `build_runner.py`. The Python route engine files (`native_driver`, `control_loop`, `navigation_segmented` and the rest) still exist, are unused by companion walking, and are scheduled for deletion ([migration/py_nav_delete_plan.md](migration/py_nav_delete_plan.md) S3-S6). A radius of 1 or more is one `near` goal, so one plan (iron-xray run 20261201T013615057221Z sent 29 cells and planned each); `body_walk.cells_around` (a `stand_on` list, ≤64) is left for walks that must avoid cells. nav: scaffolding counts as supply only when the policy lists it; stand_on tries cells standable now first; arrival accepts wading on the bed of shallow water and a floating body bobbing up to 0.25 under its surface stance (battery `wading`/`wading-trapped` ended `unreachable` on `route_center_not_grounded` in runs 20261130T124630118993Z / 20261130T124720047186Z). Battery hill checks moved to `check-goto.py --only hill_*`. | Python tests; nav/route `check`, mcb-body build and `GotoOpTest`. Live: check-goto 15/15 (20261130T125839684454Z), check-jobs 16/16 (20261130T125923458712Z); battery `results/battery/java-walk/20261130T125935Z` wading, wading-trapped, scaffold, site-fill PASS; hill-default/water/ladder and natural-ops PASS in `20261130T130604Z` once check-goto and `end_session` waited for `despawned` (their UNSURE standstill verdicts in the first round were a missing end of the active interval). One-bot house-large on the Java walk: see the "Java `goto`" row below. The reserve is per material since Dec 1 ("Reserve kept item by item" below). |
| `mcb-core` Java project (Nov 30, 2026) | New plain-Java Gradle project (Java 25, JUnit 5, JaCoCo with an 80% line gate per package, golden data under `mcb-core/golden/` recorded from the Python). Units and tests: `base` (world view and change feed, `Body` port with action handles, `Goal`, jobs `Job`/`JobHub`, short claims `ClaimTable`, `StallWatch`, task helpers, test fixtures) 128 tests. `route` (route planner, motor and geometry moved out of `mcb-body`, same package name; fall damage priced from the body's health, damage summed along a route, a 6-health floor, one shared rule `StepShape` for what an edit step may look like). `reach` (one implementation of where a body can stand to break, place or use a block: shapes, sight lines, attachment rules, walk flood, batching) 184 tests. `nav` (the navigator: plan, follow, replan, edits, arrival) 204 tests. `supply` (shared materials ledger with reservations, fetch trips, crafting, station placement, stowing) 329 tests. `sim` (fast simulator: world, bodies, scripted human, bench CLI) 241 tests. `building` (build order and rules, `BuildJob`; see its row). | `mcb-core/gradlew.bat -p mcb-core :<unit>:check`; [mcb-core/README.md](../mcb-core/README.md), [ARCHITECTURE.md](ARCHITECTURE.md). Offline only; live evidence is in the rows below. Limits: `sim` defaults to the stand-in `BasicRules` (it can run on the real `ReachRules`) and its walker is its own with no drops, so simulator timings are not live timings. Supply found four stow/withdraw faults when its tests moved onto the shared simulator, and a Python fault: deposit asked the emptiest chest to take everything. |
| `building` unit (Nov 30, 2026) | Build order and rules match the Python goldens: given_up 44/44, house-large 320/320, small-house 216/216, floating-bridge 56/56. `BuildJob` with a shared board, zones, towers and bridges, scaffold cleanup, the site phase as tasks, and a production reach adapter (`ReachWork`, `BuildContext.live`). Simulator benches (1/2/3 bodies): site phase on a hand-built pre-site world 1,755 / 1,044 / 785 ticks (2.24x with three, same 271 cells); structure 10,691 / 6,346 / 4,310 ticks (1.68x, 2.48x) but with unequal work left undone (267 cells with one body, 178 with three), so not yet a fair figure. | Offline and simulator only. Details-and-cleanup stalls in the simulator because its walker cannot drop from a roof; three bodies were slower than two on details and the cause is not known. Not done: materials through the supply ledger, `BuildJob` as a job kind in the mod, scripted-human scenarios, benches on a faithful simulator. The Python build runner still does every live build. |
| Job ops and `region_dump` (Nov 30, 2026) | `mcb-body` bundles the core units and adds a live world adapter and block-change feed, `LiveBody`, the job ops `job_start`, `job_join`, `job_leave`, `job_cancel` and `GET /jobs`, and `region_dump`. A body in a job or a goto refuses direct ops. Tick order: body heads, inbox, world changes, jobs, walks, body tails. | `scripts/check-jobs.py` 16/16 live (20261130T125923458712Z, before the descent/abilities change). Python client: `src/mclab/jobs_client.py`. No job kind for building exists yet. |
| Java `goto` (Nov 30, 2026) | The `goto` op drives the Java navigator in `mcb-core/nav`. Every walk has every ability on by default; a caller may add only protected cells, costly cells, doors to keep shut, reserved items and an explicit no-fall-damage flag. A walk whose break/place goal already holds ends done. `no_spot` failures carry refusal counts. Python entry: `src/mclab/body_walk.py`. | Before the descent/abilities change (fixed 3-block drop limit): `check-goto.py` 15/15 and `check-jobs.py` 16/16; battery `hill-default hill-water hill-ladder wading wading-trapped scaffold site-fill natural-ops` all PASS (`results/battery/java-walk/`). Cases now in `check-goto.py`: the default-policy cases plus `gap_2_no_edits`, `sealed_protected`, `hill_cut_protected`, `hill_place_reserved`, `roof_descent`, `roof_hurt_wait`; battery names `hill-default`, `hill-water`, `hill-ladder` run the Java walk, plus `hill-restricted` and `roof`. One-bot house-large on the Java walk, same setup as the Nov 29 baseline: site 513 s PASS (baseline 538-570 s); structure FAILED at 735 s (baseline 1,154-1,343 s): the bot stood on the roof at y 73.5 and could not get to y 69 because the drop was 4 against a limit of 3 and the planner's dig-down step was refused by the step motor (`native_downward_plan`), run `results/companion/20261130T132046947761Z`; until then it placed 132/110/93 blocks per minute to 300/600/735 s against 93/72/67 for the Python walk. Details FAILED at 548 s (baseline 533-596 s) with one wall sign unplaced, run `results/companion/20261130T133257608468Z`; the cause was the reach attachment rule (next rows). |
| One plan over all stands, partial routes (Dec 1, 2026) | A reach, reach-any or stand-on walk is one search over every acceptable stand, including stands it can dig out beside a buried block. `goto` takes `reach_any` (1-64 cells) and answers which `targets` the stand serves ([BODY_ACTION_OPS.md](BODY_ACTION_OPS.md)). A search at the node cap is followed as long as each part gets strictly nearer. The per-spot ranking (`SpotChoice`) is deleted. | Offline only: mcb-core and mcb-body `build`. Recorded iron-xray climb, three stands: 1,626 nodes in one search against 6,413 in three; single goals search the same nodes as before. Thirty targets with 29 sealed in bedrock: one plan under 10,000 nodes. A 45-block climb through solid rock: two partial routes, then reached. No live run yet. Limits: 64 targets take about 29 ms of stand search in the tick; where the dig field runs out of budget the search has only the straight line to go by; callers still send one walk per target. Live since Dec 1 through the house runs in the reserve row below. |
| Java gather job (Dec 1, 2026) | `job_start kind=gather` gathers, crafts, smelts, hunts and delivers with one or more bodies; trees are felled whole, a full body without a chest throws away what its work brought in, drops are followed by uuid, and a drop that sank in water is fetched once it floats up. A body done with its share takes more work (4 items or more) or declares `job_wait share_done`, which the idle check excuses only while another body of the job is still at work, and a declared furnace wait only when the body collects from the furnace soon after the wait's declared end. Contract: `mcb-core/gather/API.md`. | Live on `7de07758`, `check-gather-job.py`: `stone_pickaxe iron_pickaxe raw_iron raw_iron_blind deliver_chest full_inventory drop_op` PASS and two-body `oak_log_two` check PASS (68/64, 5,573 ticks, shares 27 and 41), no standstill, no search cap (`results/battery/qual-7de07758/gather`). The battery printed UNSURE for `oak_log_two`: the idle check did not count work a body does under a server job. Fixed in `dec805ce`; the same recording (`20261201T182707240328Z`) then reads 0 violations for both bodies, and the 8.2 s violation of the run before (`20261201T175246006629Z`) still shows. In that run a log sank at tick 2,380 and was fetched from the surface at 5,165. Other checks on `247a9e90` (before the gather-only drop fix): `hill-default hill-water hill-ladder wading wading-trapped scaffold animals natural-ops site-fill` 9 PASS. Limits: [handoff_gather.md](migration/handoff_gather.md); no Python caller uses the job yet. |
| Reserve kept item by item (Dec 1, 2026) | A step order names how many of each item stay in the inventory; both step motors (mod and simulator) check each material against its own count with `StepRules.spendable`. Before, the order carried one total, capped at 128 by the motor, and a builder holding more than 128 reserved blocks was refused every cut and placement (`step_integer`). Scaffolding keeps its reserve in the step motor too. | Live on `1dfc6d3`: structure PASS (run `20261201T114021057135Z`, 16,783 build ticks, job 841 s) and details PASS (run `20261201T115833746429Z`, 1,227/1,227, empty diff, job 415 s). The run before (`ff2fa19`, `20261201T063154336954Z`) had 168 refusals; these have none. Battery `hill-default hill-water hill-ladder wading wading-trapped scaffold site-fill` 7 PASS (`results/battery/qual-1dfc6d3/a`). Limits: details job time is above the Nov 30 runs (341-361 s), and Java builds were running alongside; standstills of 5 s or more remain (structure 3, 28.8 s; details 2, 20.3 s; the Nov 30 passes had 1-3 per stage, 14-40 s). **Combined with the simulator rebuild and gather felling (`8c62ae1`):** battery `qual --fast` 12 PASS (`results/battery/qual-8c62ae1/fast`), `check-goto.py` 23/23 (`20261201T123837406743Z`), `check-jobs.py` 16/16 (`20261201T124020918369Z`), site PASS (`20261201T124039138923Z`, job 498 s), structure PASS (`20261201T125009827607Z`, 14,382 build ticks, job 721 s), details PASS (`20261201T130714579695Z`, 1,227/1,227, empty diff, job 392 s); no `step_integer` in any stage. One run each. Standstills of 5 s or more: site 1 (7.7 s), structure 2 (10.1 and 6.9 s), details 2 (11.2 and 9.1 s). |
| Companion jobs and crew memory in Java (Dec 1, 2026) | `goto` and `follow` are Java jobs (`mcb-core/companion`); companion gather and build run as the Java jobs; `/mcb stop` takes a name or `all`. Crew memory part 1 ([CREW_MEMORY.md](CREW_MEMORY.md)): bodies of one crew share what each holds and what each known chest holds. Gather, build, `goto` and follow walks leave cells owned by another job in the same dimension alone. | Offline at `d4725f7f`: full `mcb-core check`, `mcb-body build`, pytest 3911 passed. Live Dec 7: `check-companion-jobs.py` 22/22 (run 20261207T161206530536Z). Still owed live: a companion gather and build, and the first chest write (`BodyContainer`). |
| FOUND.md pass (Dec 2, 2026) | Hindered walks (`Action.hindered`: another body, another job's cells, the clock) are deferred or retried, never blamed on the target, are no stall evidence and no progress, so the useful-work rule ends a body held up for good. A tree is one unit for the felling elbow and the walk goal (`MineTargets`). `DropWatch` searches only as far as a drop can have moved; a cancelled task's drops go to a pool of strays. A build whose only way to a chest or stand crosses another running job's cells waits (`job_waiting {on, stamp, cells}`, snapshot `waits`) and retries when that job ends or its cells change (`Job.cellsVersion`, `JobHub.ownersOf`); while nobody has other work (snapshot `held`) the companion's stage is the quiet `waiting` with "on job X for cells", said once in chat per wait; a chest unreachable for any other reason still reports `job_chest_unreachable` and withholds its shortfall while unread. `SimInventory` has a selected slot and an offhand. Full list: [migration/HANDOFF_2026-12-01.md](migration/HANDOFF_2026-12-01.md) 5.3. | Offline only: `mcb-core check` green, new tests per item (`HinderedWalkTest`, `TreeUnitTargetsTest` and others); G3 logs with 3 bodies 8679 to 8019 ticks. Live checks owed (handoff 5.2). |
| Abilities on by default and health-priced descent (Nov 30, 2026) | Walks never switch abilities off; the default allows everything ([DECISIONS.md](DECISIONS.md) "Java migration, first wave"). A body high up gets down by dropping, priced by exact fall damage against its health (damage summed along a route, a 6-health floor), in stages where possible, without scaffolding; a hurt body eats and waits to heal before a drop. Planner and motors share `StepShape`, so the planner no longer offers a dig-down step the motor refuses. | Offline: nav and route unit tests, `check` per unit. **Live (Nov 30, mod source hash 88a07fcc…):** `check-goto.py` 20/20 (18/20 in run `20261130T164710714920Z`, then the two corrected cases 3/3 in `20261130T165036274956Z`): `roof_descent` takes the two-stage drop for 3.0 damage; `roof_hurt_wait` waits, eats and drops keeping three hearts. The two first-run failures were faults in the check, both now fixed in the script: `unreachable` expected a stone-sealed goal to fail, but the default walk now cuts in bare-handed (the case is now `sealed_protected`, with the walls protected: fails in 32 ticks, nothing broken); `roof_hurt_wait` gave the body no food, and with saturation spent its food fell from 20 to 17 while healing 6 → 8 HP, so healing stopped and the walk correctly ended `too_hurt_to_drop` (the case now holds bread). `check-jobs.py` 16/16 (`20261130T165104939902Z`). Battery `hill-default hill-water hill-ladder wading wading-trapped scaffold site-fill natural-ops` 8 PASS (`results/battery/java-descent/`). One-bot house-large, same setup as the Nov 29 baseline: structure PASS in 1,096 s (baseline 1,154-1,343 s; 1,114 cells, run `results/companion/20261130T165516287741Z`), details PASS in 437 s (baseline 533-596 s; 1,227/1,227, empty diff, run `results/companion/20261130T171408008074Z`). One run each, so the speed-up is an indication, not a measured figure. Open: `hill_water` does not check air recovery; the reach goal uses the server's reach distance and ignores the caller's. The step motor's cut list (`base` `TerrainBlocks`) is now wider than the Python planner's; `mcb-core/golden/nav/python_breakable.json` pins the Python table as a subset from both sides. |
| Simulated effects, lava and soft landings (Dec 21, 2026) | The movement simulator has lava travel, soul speed, swift sneak, blindness, bed and shelf-mushroom bounce, berry-bush hold and the Jump Boost safe fall. Scenarios for these and for bubble columns and climbing are written (`scripts/move_scenarios_effects.py`) and not yet recorded live, so the numbers are read from the 26.3 game code, not measured. | `BlockEffectsTest`, `LavaPhysicsTest`, `MoveReplayTest`, `tests/test_move_scenarios_effects.py` |
| Worn-tool replacement (Dec 2, 2026) | The Java gather planner replaces a worn tool before the work that would break it when the tool cannot supply the replacement's material, and otherwise lets it mine until it breaks ([DECISIONS.md](DECISIONS.md) "Replacing a worn tool", `mcb-core/gather/API.md`). A kit spare no longer counts the worn tool in place of the new copy the work needs. Work the plan puts after a replacement is held in the body until it is made, and the mining of a replacement's material without the worn tool never wears it (`GatherStep.Hold`). A tool that mines only its own material counts the replacements' share in that gather. A replacement whose material the search finds nowhere is given up: the worn tool spends its remaining uses on the waiting work and the job reports the material (`missing` rows with `replaces`, also on a `done` job). Station-room digs and crafting-table recovery spare the barred tools (by hand: `"tool":"hand"` in `break_block`, mod and simulator). Fixed: an axe's own logs, broken by hand, dropped out of its replacement's material, so planks were planned with no log gather. | Offline only: `ReplacementPlanTest`, `ReplacementWaitTest` (simulator), `GatherStationNicheTest`, `WrapUpTest`, `:gather:check`, `mcb-body check`; goldens `cobble_300_worn`, `house_mid_job`, `diamond_worn` and `seeded_5` hold Java output. No live run. |
| Chains measured (Dec 29, 2026) | The wind jump smash with a Wind Burst mace beats the sword on a ravager (121 ticks against 201, no damage) and on a bot (9 of 10 against 5 of 10); [COMBAT.md](COMBAT.md) "Chains against single moves". With no shield a ravager is smashed only when the smashes alone kill it (`TacticsTest`). |
| Mace strike off a wind charge, its weak points (Dec 30, 2026) | Bot against bot: a runner is hit by the first launch in 26 of 30 duels (0 of 44 before), a raised shield is taken down with an axe first (12 of 12 won), and the fight's clock no longer cuts a launch off in the air (9 of 9 hit). [COMBAT.md](COMBAT.md) "Measuring a fight"; `WindLogicTest`, `ShieldLogicTest`; parity rows 265 to 267. |
| Pearl out of a crowd (Dec 29, 2026) | Five awake zombies round a bot with bare hands: 10 of 10 clear for the pearl's 5 health (`COMBAT_LIFT=pearl-crowd`, run `20261230T015508427266Z`). A body settling after a teleport is no longer taken for dead by its guard, and a throw comes down within 70 ticks (`GuardLayerTest`). |
| The guard as an urgent stop (Dec 29, 2026) | Defending, eating, sleeping and chores take a body through its agenda (`Urgency.DANGER`, `NOW`, `WHEN_IDLE`); the hub has no second way to lend a body. A stop always gets a body whose last action is cancelled, `defense_stop` gives the body back to its job, and a dead body is not handed to its job (`GuardLayerTest`, `BodyAgendaTest`, `JobHubTest`). |
| Dive smash series (Dec 29, 2026) | A vindicator, awake and with its axe, 18 blocks off, against iron armor, an elytra, rockets, a mace and a water bucket: 10 of 10 killed by the dive blow, no deaths (`COMBAT_LIFT=dive-series`, run `20261230T004735004475Z`). Before, 5 of 10: the bucket for a miss was poured a tick before the blow was due (`SmashLogic.coming`, `Cushion.place`). |
| Closing in on a Riptide trident (Dec 29, 2026) | In rain or water a fight with a foe 6 blocks off or more is opened with a Riptide throw into it: `Surge` flies every pitch over the terrain and takes the quickest that hits and whose miss is safe, `Surger` draws, looks again and lets go, and the fight goes on by hand. In the simulator it meets foes 7 to 26 blocks off on the tick it said. Live with Riptide II and an iron sword, foes awake and armed: a skeleton with its bow across a pond in the rain 10 of 10 killed in 36 to 72 ticks for an arrow at most, a husk from the water in the dry 3 of 3 (`COMBAT_LIFT=surge`, run `20261230T004851214775Z`). |
| Walks that ride a Riptide trident (Dec 29, 2026) | Straight open water is crossed on throws of a Riptide trident: `TideMotor` draws while it glides and lets go down the stretch, `Riding` picks the stretches of the route. Live at sea 3.2, 3.7 and 3.8 times the swim for levels I to III (`check-ride.py`). With it: a long swim keeps the head out (it drowned bots after 120 blocks), a goal past the loaded chunks is planned toward at once, and a floating body keeps its route and its arrival while it bobs. |
| Walks that fly (Dec 29, 2026) | A walk of 128 blocks or more is flown with an elytra and rockets when that is faster: `FlightPlanner` prices it, `GlideMotor` launches, climbs over what stands in the way and lands, in the mod and in the simulator ([NAVIGATION.md](NAVIGATION.md) "Flying"). A stop in mid-air lands first. | `GlideMotorTest`, `GlideRealGroundTest` (60 flights and 40 stops over a generated world), `FlightPlannerTest`, `NavigatorFlightTest`, `FlightWalkTest`. Live on 26.4.1, `check-flight.py`: five of five 1,000-block flights within 0.9 blocks, unhurt, in 35 s and 3 rockets each; two of two over the natural world 1337 and a stop in mid-air. |
| Walks that leave the ground (Dec 29, 2026) | Route edges for a sprint jump over 3 open cells, a wind charge up a ledge of 2 to 11 blocks, and a landing on water poured from a bucket after a drop of 4 to 20. One `LeapMotor` on plain types in the route unit replaces the mod's `GapMotor` and the simulator's copy ([NAVIGATION.md](NAVIGATION.md)). | `LeapPlanningTest`, `LeapMotorTest`, `LeapWalkTest`. Live on 26.4.1, `check-goto.py --times 10 --only gap_3 wind_cliff water_landing`: 10 of 10 each, no damage, no block placed, the water back in the bucket. Battery: 14 checks pass, the site fill and the small house among them; the iron, scaffold-challenge and long gather checks were not run. |
| Wall signs and banners hang on any solid block (Nov 30, 2026) | `reach` accepts a wall sign or banner on any solid block, including a bed foot. Found from the live details run `20261130T133257608468Z` (one sign unplaced). | Offline: `reach` tests, 184. Live: the one-bot details rerun placed every cell (1,227/1,227, run `results/companion/20261130T171408008074Z`). The chain at [-6,75,63] that failed `no_spot` live was refused rightly: the four spots of the offline reconstruction are on scaffolding that had fallen in the game (`GoldenRunSpotsTest`), and the job hangs it from scaffolding of its own (`HardCellsTest`). |
| One-command qualification (Nov 19, 2026) | `mclab qual [--fast] [--only ...] [--keep-all]` (or `scripts/qualify.ps1`) runs the battery back to back and prints one table and a `QUAL:` line; exit 0 only if every check passes. Clean passes have their log and run folders deleted; failures, UNSURE, standstills, search-cap hits and checks over 75% of their timeout keep everything; runs cited in docs are never deleted. | `src/mclab/qualification_battery.py`, `tests/test_qualification_battery.py`; [LAB_OPERATIONS.md](LAB_OPERATIONS.md). |
| Spatial recall and live terrain | Spatial-memory and navigation proofs describe bounded memory and planner/motor boundaries. Live plans and uploaded-map replays have different evidence semantics. | [SPATIAL_NAVIGATION_PROOF.json](SPATIAL_NAVIGATION_PROOF.json), [AWARENESS_MODES.md](AWARENESS_MODES.md), [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md), [NAVIGATION_DIRECTION_2026-10-28.md](NAVIGATION_DIRECTION_2026-10-28.md). Never treat delivered batches as the complete map for a `terrain: live` plan. |

## Gather, build, and lab UI

| Capability | Verified scope | Evidence and limits |
|---|---|---|
| Versioned run config | Shared strict resolution supports presets and explicit CLI precedence for gather, build, natural routes, courses, tactical/tandem model runs, battery checks, and companion checks. Effective settings and input/provenance identity are recorded for every launch family before arena/world work. | [RUN_CONFIG.md](RUN_CONFIG.md), [PHASE1_SETTINGS_INVENTORY.md](PHASE1_SETTINGS_INVENTORY.md), [run_config.py](../src/mclab/run_config.py), [run_launch.py](../src/mclab/run_launch.py). Config resolution does not qualify Minecraft behavior. |
| Generated typed settings schema | `GET /api/schema` is generated from typed settings metadata and includes family capabilities. Server-side validation rejects unknown, invalid, or unsupported values before arena acquisition. | [RUN_CONFIG.md](RUN_CONFIG.md), [PHASE1_SETTINGS_INVENTORY.md](PHASE1_SETTINGS_INVENTORY.md). A schema field is not proof of consumption by a runner unless its policy path is wired. |
| Policy propagation | `Awareness`, `MovementPolicy`, `TerrainPolicy`, and `MemoryPolicy` are resolved and consumed by supported companion/session paths. Build `GatherOptions` reach planning, refill, and chest/storage paths. Tactical/tandem model settings include backend, request limits, and typed planner profile overrides. | [RUN_CONFIG.md](RUN_CONFIG.md), [run_config.py](../src/mclab/run_config.py). Other behavior still requires its own live qualification. |
| Run provenance | Immutable launch config/source records are written under `results/launches/` and the same snapshot is attached to native result folders. Outcomes retain completed, failed, startup-error, and interrupted states. Battery launch records precede its restart boundary. | [RUN_CONFIG.md](RUN_CONFIG.md), [run_launch.py](../src/mclab/run_launch.py). Unknown evidence remains unknown; recorded identity does not itself prove a source-to-installed-mod match. |
| Build travel (Nov 20, 2026, branch fix/build-travel) | Placement uses a server-equivalent sight test (`place_sight`: 19 face points from the real eye) and the click that yields the template state (`place_state`: slab type, stair/trapdoor half, facing, axis); stances are ranked by upcoming cells covered (`stance_cover`) and re-chosen on arrival; plan sets travel as deltas; mid-build scaffold reclaim runs only when the new tower is short and evaluates whole connected scaffolding structures (`sc.roots`/`sc.survivors`, breaking all removable roots and adopting step-placed `stray_footholds` before ranking). Pillar edits follow StepMotor's exit contract (straight up while a tower goes on, the tower's own top, or a stair/slab/climbable side exit); refused route edits are logged as `terrain_step_refused`. Scaffold bridges: when no stance or tower reaches a cell, `bridge_cells` plans a straight, L or U run of scaffolding out from a supported column within scaffold distance 6, and the body extends it by clicking the run's top face ([BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md)). Towers pick the shortest sound column height whose top can actually click/reach the target (`tower_cells(..., can_reach=...)`, `CompanionBody.can_reach_from_tower`), keeping headroom clear and rejecting wrong-side/unreachable roof lifts. When no solid neighbour can produce the target state (e.g. mutually facing hoppers, top slabs over a bare floor), upfront prop planning (`bp.prop_cells`, `CompanionBody.prop_stances`/`goto_prop_stance`) places a temporary block, places against it, and reclaims it from a single stance. Hanging `above`-supported blocks (e.g. hanging lanterns) require seeing the `down` face of the support above. Sealed interior air cavities (`bp.sealed_air`) stay protected out of `build_air` and break any foothold before closing. Failed tower climbs, reclaims, and cleanup wait `COLLAPSE_TICKS` for scaffolding drops, collect under `no_placing`, and cleanup re-adopts footholds placed during cleanup walks every round. Glass, panes and bars wait while a detail within two layers and work reach of them is still to place, so a window does not close on the details behind it. A structure cell short of its item gives up its layer but still holds its column (`next_actions` `short_below`), so a floor never closes over a foundation cell awaiting a refill; cleanup takes planner-placed steps back only after every target above them (`_sweep_cleanup(steps=...)`). | Unit tests in `tests/test_place_sight.py`, `test_place_state.py`, `test_build_runner.py`, `test_build_plan.py`, `test_companion_body.py`, `test_companion_jobs.py`, `test_pillar_steps.py`; Java `PlacementLogicTest`. Live: run 20261120T113050800552Z (59:32, 1225/1230) found the pillar refusal; run 20261120T141244368734Z (a55dfa1, 51:28, 1227/1227) ran the pillar fix and showed the ceiling tower and the outside glazing; run 20261120T175636584118Z (49defd6, 3371 s, blocked 1223/1227, 4 wrong, 4 missing) exposed upfront prop planning, click-aware tower height, bridged-structure reclaim, cleanup foothold adoption, tower-abort drop collection, hanging-lantern `above` support, and sealed attic cavities — all verified offline against the run's final map; run 20261121T154048852669Z (7981436, 44:16 job, blocked 1225/1228) ran them live and exposed the short-cell column seal and the stairwell step re-placement, both fixed with unit tests; run 20261121T171016886377Z (3db6ff0) ran them live and ended need_materials at 1215/1242 on one supply chest seen from a single blocked stance: container opens now retry other stances and a materials stop still cleans up (unit tests, not yet rerun live). |
| Scaffold challenges and markers (Nov 20, 2026) | `check-scaffold-challenges.py` lays seven courses (climb, descend, reach-out; bridge, bridge-l, bridge-u, stairs) at a flat lab spot for the bot or a named person, gives scaffolding only, shows the goal, scores reach / damage / scaffolding / changed course cells (read back with the kit's `probe`), and restores the spot even when an attempt fails part way. The lab `kit` op takes a fixed origin (`at`), moves the subject there first (`home`) and reads cells (`probe`); `natural_start` takes a `kit` and `goal_dy` (standing required). Builds can show the in-game markers (`--show-markers`, flip with `<run>/MARKERS`; since Dec 19 the Java bodies publish where, see "In-game markers are back"). | `tests/test_scaffold_challenges.py` (geometry: each course needs its scaffolding; bridge turn counts 0/1/2 and lengths; bridge courses closed under a roof with a pit deeper than their scaffolding; pits walled in laid stone; the stairs are walkable), `test_markers.py`, `test_run_launch.py`, `test_bridge.py`; Java `LabKitTest`. Not yet run live. |
| Stage labs (Nov 21, 2026, branch feat/mcb-replies) | `run-build.py --until site\|structure` ends a build at the `site_ready` / `structure_done` milestone; every build run saves those stages (site box, inventory, chests and their contents; checkpoint v2) to `<run>/checkpoints/` and the library `results/stages/<build key>/`; `--from site_ready\|structure_done` restores the newest one into a fresh world and builds from there (chests read, withdrawals as a supply run); `--from <stage> --stage` shows it. A stage of an edited build file is refused; stage-lab runs have their own build key (`+from=…+until=…`); prune skips the library. | [LAB_OPERATIONS.md](LAB_OPERATIONS.md) "Stage labs", [build_checkpoint.py](../src/mclab/build_checkpoint.py), `tests/test_build_checkpoint.py`, `tests/test_run_build_stages.py`. Live (Nov 21): site lab 20261121T213140807838Z 4/4 in 8:48 (10307 cells, 3 chests); structure lab 20261121T214103968881Z 5/5 in 22:43 (restore 11 s); details lab 20261121T231028051450Z 5/5 in 9:55, 1227/1227, nothing skipped. Fixes found by the details lab: only the materials left are fetched (`materials_left`), the stage's standing scaffolding is the run's own (`scaffolds`, kept by site prep), no scaffolding on leaves (Python towers and the Java route planner), mutually facing hoppers propped with a solid block under `scaffold_only`. Per-storey `band_N` stages came with the storey build order (row below). |
| Storey build order and band stages (Nov 22, 2026, branch feat/storey-order) | `--order storeys` (run config `order`; zones stays the default) builds each floor as its own band and the walls in bands of three layers (`bp.storey_bands`), nearest column first, each column bottom up from one stance; nothing goes over a failed cell. `band_N` stages (with their footholds) are saved when bands 0..N are in, and `--from band_N` / `--until band_N` run one band alone. Batch cells wait for the batch cells they are clicked against (`_waiting`) or stand beside (floating gate, no try counted). `on_need_materials` asks are totals to hold (`_hold_more`). While structure is left, a refill carries only structure (`companion_jobs.phase_left`), asked-for items first. Skipped structure cells get their retry rounds before `structure_done`. Cleanup restores dug ground in the same nearest-first sweep as its breaks. Bodies get out: a scaffolding top carries only a body already above it; a body shut in (whole region searched, no move off it, any size) gets down first when the goal is below and after a tower otherwise (b98da15); no scaffolding is placed from inside a scaffolding column (Java `RoutePlanner.planEdit`); a body shut in on its own unbuilt cell pillars that cell's block (StepMotor clicks a top stair or slab's top face). `mclab.build_view` draws a live build's layers every N seconds with a progress verdict. `mclab.build_order_sim` drives the real runner with a sim body. | [DECISIONS.md](DECISIONS.md) "Storey build order and band stages", `tests/test_build_runner.py`, `test_build_plan.py`, `test_companion_jobs.py`, `test_build_order_sim.py`, `test_build_view.py`; Java `RoutePlanner` / `StepMotor` tests. Live structure labs (house-large, from site_ready): zones 20261122T060550689437Z 23:08 job / 20:10 structure; storeys 20261122T081253390045Z (0139f61) 5/5, 18:50 job / 16:10 structure / 2:23 cleanup, 0 skipped, band_0..band_6 saved, 0 wrong, 0 temporaries left, every 5-minute look progressing. Cleanup alone from `band_5` (61 standing temporaries): 20261122T083424512642Z 5/5, cleanup 78 s, no failures. Same code (b98da15): zones 20261122T131804981949Z 21:51 / 18:29, storeys 20261122T134204587491Z 19:02 / 16:27, both 5/5, 0 skipped, 0 wrong (zones on d3b27a1 ended trapped on a roof slope: 20261122T125350762344Z). Not yet run as a whole build. |
| Held inventory freshness (Nov 22, 2026, branch fix/inventory-freshness) | `CompanionBody` keeps the newest held inventory by server tick. The body runs ops at the start of a tick, before the server bumps its count, while `/state` and `/policy` are published at the end of the tick they carry, so an op stamped T ranks after a snapshot stamped T (`_set_inventory`). Before this, a replan straight after a craft could read the snapshot stamped with the craft's own tick and craft again from used-up ingredients: site labs 20261122T142224546926Z (planks, `missing_ingredients`) and 20261122T144210171062Z (sticks twice). | Offline: `tests/test_companion_body.py` (same-tick /state, later /state, older observation). Live (b02b1a2): site lab 20261122T151804484862Z 4/4 in 8:31, no repeated craft; every later structure lab ran clean. |
| Scaffold-only foothold asks (Nov 22, 2026, branch fix/scaffold-only-asks) | A build that carries scaffolding climbs on nothing else (`scaffold_only`), so a cell with no scaffolding tower site no longer falls back to a dirt pillar, and a climb short of footholds asks for scaffolding and counts the scaffolding held (`_Runner._footholds`). Before this, the ask was dirt but held dirt never counted, so each refill's gain grew the next ask: run 20261122T152815791116Z asked for 1 to 346 dirt over all 40 refills (about 10 minutes) and dug pits 2-4 deep beside the house. Builds that climb on dirt keep the dirt asks. | Offline: `tests/test_build_runner.py` (`scaffold_only_build`). Live (d07edfc): six structure labs from `site_ready`, all 5/5 with no dirt asks or pits: storeys 20261122T163308723728Z 23:59, 20261122T172716055930Z 24:41, 20261122T182906280327Z 18:59; zones 20261122T170052910305Z 24:00, 20261122T180636433203Z 20:24, 20261122T185137031693Z 23:53 (left 23 scaffolding standing: #11, #12). |
| Shut-in drop to the goal and cleanup retries (Nov 22, 2026, branch fix/pocket-escape; #11, #12) | A body shut in above its goal first walks to the goal's own stance with hurting drops allowed (`_Runner._drop_to`, KEEP_HEALTH kept); `get_down` stays the fallback and skips spots the body could walk to anyway, which are in the same region. A stance probed while shut in is not barred for `STANCE_RETRY_S`, because the region failed, not the stance. Cleanup gives every temporary a fresh try in its first round, including those skipped during the build (`_forget_failures`), and tries failed cells again after any round that took something down or put ground back. A tower with no scaffolding held no longer runs a cleanup nested in cleanup. Before this, run 20261122T185137031693Z got shut in on the upper floor and barred the ground stances for the scaffolding roots. Once down, it walked back into the pocket, skipped three roots for good, and left 23 blocks standing. | Offline: `tests/test_build_runner.py` (`drops_to_the_goal`, `no_drop_to_it`, `cleanup_retries`, `stops_retrying`, `skipped_during_the_build`), `tests/test_companion_body.py` (`walks_to_anyway`, `held_against`). Q2 b3717f6: 7/7 (site-fill UNSURE once: the log closed before the server's `stopped`; PASS on rerun). Live: details labs 20261122T212004328372Z (b3717f6, 11:02 job), 20261122T215704799669Z (7e34f1b, 8:29 job), 20261122T220712351331Z (7e34f1b, 10:10 job) from that `structure_done` stage — all 3/3 passed 5/5, 1227/1227, empty diff, nothing skipped. |
| Route-progress guard for detours (Nov 22, 2026, branch fix/route-progress; #13) | `native_driver.drive_native` measures progress along the active route (`next_index` advancing while `route_follower.state` is `following` or `done`, plus confirmed terrain steps and gap jumps) in addition to straight-line distance to the goal, so valid detours that first walk away from the goal (around the house or up scaffolding) are not cut off at `CANDIDATE_PROGRESS_TICKS` (180 ticks / 9 s). Standing still on a route or repeatedly replanning at `next_index == 1` still triggers `goal_no_progress`. | Offline: 5 new tests in `tests/test_native_driver.py` (detour advancing, standing still on a route, resubmitting at index 1, short 2-node routes, confirmed vs failed terrain steps; 2137 passed, ruff clean); replay across 6 runs showed 51/56 `goal_no_progress` cutoffs were active detours while all 5 real standstills stayed cut off. Q2 532e0d4: 7/7 PASS (`hill-default`, `hill-water`, `hill-ladder`, `wading`, `wading-trapped`, `scaffold`, `site-fill`, 0 standstills, 0 search caps). Same-seed live A/B on `structure_done` details (mod hash `4e4f849c7f44`): Arm A (`b3717f6`/`7e34f1b`, n=3) mean 9:54 job, 9/7/7 `goal_no_progress`, 4/2/3 watchdog stalls vs Arm B (`532e0d4`, n=2, 20261122T222920754771Z 7:40 and 20261122T223831364743Z 7:29) mean 7:35 (-2:19 / -23.4%), 0/0 `goal_no_progress`, 0/0 watchdog stalls, all 5/5 empty diff. Structure lab (`--from site_ready --until structure --order storeys`): 20261122T224723178689Z (`532e0d4`) 5/5 in 20:15 job, 0 `goal_no_progress`, 2 watchdog stalls, 0 mid-build standstills (vs d07edfc mean 22:33, 6–17 `goal_no_progress`). |
| Gather callers on the mod (Dec 2, 2026, branch t3/gather-java-cutover) | `run-gather.py` runs the mod's `gather` job per target (`stone_pickaxe`, then `iron_pickaxe` or `raw_iron N`) through `job_driver.py`, which `check-gather-job.py` shares; `run.vision_radius`, `run.spare_pickaxes` and `run.carry_logs` are its settings. `run-build.py --supply` plans its chest with the read-only bridge op `gather_plan` (the mod's planner, [BODY_ACTION_OPS.md](BODY_ACTION_OPS.md)). The companion no longer asks the Python planner about an item group. The Python gather planner stays for the Python build runner and the companion's container memory ([spec section 8](migration/gather_port_spec.md)). `mcb-body build` passes again: since Dec 1 (15f507dc) a mod check had reached the live block registry through the build job, so `scripts/build-mod.ps1` failed; `BuildJobs` is now given reach's block shapes. | `tests/test_job_driver.py`, `test_run_gather.py`, `test_run_build_supply.py`, `test_jobs_client.py`, `test_run_config.py`; Java `PlanQueryTest`, `GatherJobTest`, mod `GatherPlanOpTest`. Not run live; the new op needs `mclab mod-install`. |
| Gather deposits and sides (Dec 2, 2026; pool steps 1-4) | The Java gather job keeps a book of the veins and trees its scans find and seats bodies on them. Unworked deposits are taken first; with only worked ones in view a body joins a vein, comes in from its far end and takes the blocks nearer its own anchor than any other's (its side), claimed one walk at a time; a tree has one seat. A started side that runs empty ends the mining step. A seat lasts while its body mines or eats. | [GATHER_POOL_DESIGN_2026-12-02.md](GATHER_POOL_DESIGN_2026-12-02.md) (section 9.1), [API.md](../mcb-core/gather/API.md), `DepositSeatsTest`, `DepositBookTest`, `TreeUnitTargetsTest`. Simulator only (G3 ore/logs/stone at 1-3 bodies within 1.1% of step 3 or faster; ore with 3 bodies 3130 to 3007 ticks). Not run live. The work pool and the stop rule (steps 5, 6) are not built. |
| Gather work pool (Dec 3, 2026; pool step 5) | A raw want (logs, ore, stone, sand) is the team's, not split into counts. Each free body is given a piece (`WorkPool`: a deposit's side, blocks dug anywhere, or the search for more) in the design's order: an unworked deposit known anywhere, the search only while the known deposits do not cover what is short, a vein others dig (ranked by what is left per body and distance), else a declared wait. No body begins a new deposit while those others work are to give what is short. Plans are sized to the piece; the want stops when the team holds the count (a break or tree under way finishes, so one over per body is possible), and every body delivers what it holds. `job_piece`, `job_deposit_done`; `share_done` now means "nothing to take while another holds a piece", once per idle stretch. Takeover, share division of raw wants and `MIN_MORE` are gone. | [GATHER_POOL_DESIGN_2026-12-02.md](GATHER_POOL_DESIGN_2026-12-02.md) (section 9.2), [API.md](../mcb-core/gather/API.md), `DepositSeatsTest`, `TeamTest`, `ClaimedWorkTest`. Simulator G3 (1/2/3 bodies, against main): ore 6809/3360/2575 (main 4444/3007 at 2/3), stone level, logs 2-3% slower (open). Not run live. |
| Gather finishing (Dec 3, 2026; pool step 6) | `finish_deposits` (default true): when the team holds the count of a raw want, a body that has broken a block of the vein or tree it is seated on keeps its side, re-splits within the deposit and mines it out; a body seated but not started is unseated and settles; bulk, search and animal pieces wrap up at once. With it false everything stops at the count (a tree begun still comes down whole). One rule, `WorkPool.finishing`, read by size, wrap-up, reassignment and the mining step. | [GATHER_POOL_DESIGN_2026-12-02.md](GATHER_POOL_DESIGN_2026-12-02.md) (section 9.3), [API.md](../mcb-core/gather/API.md), `DepositSeatsTest`, `TeamTest`, `GatherRequestTest`, `GatherScenariosTest`. Simulator G3 ticks at 1/2/3 bodies: logs 23381/11765/8067, ore 6809/3360/2575 (unchanged), stone 7590/3871/2747; every started vein mined out. Not run live. |
| Crafted want split (Dec 3, 2026; pool step 7) | `CraftSplit` replaces `WantSplitter`: a crafted want (furnaces, sticks) is split in whole crafts among the bodies whose plan for one unit has nothing missing, each keeping what it owns, cheapest plans taking the larger parts (5 furnaces/2 bodies: 3 and 2; 64 sticks: 32/32). No 32 minimum; one item is never split. | [GATHER_POOL_DESIGN_2026-12-02.md](GATHER_POOL_DESIGN_2026-12-02.md) (section 9.4), [API.md](../mcb-core/gather/API.md), `CraftSplitTest`, `GatherScenariosTest` (g5 now 2/2/2, `g5HelpForOneFurnace`). Not run live. |
| Gather re-offering (Dec 3, 2026) | A body done while the team still has crafted work not begun is offered it: the crafted rest is split again, giving the free body at least one whole craft, never what another owns or is making (a craft under way now counts as owned). `job_reoffer`; a body that takes work says `share_done` again only when done again. Raw wants need nothing added: a body waiting for a piece is not settled. | [GATHER_POOL_DESIGN_2026-12-02.md](GATHER_POOL_DESIGN_2026-12-02.md) (section 9.5), `ReofferTest`, `CraftSplitTest`. Simulator: 6 furnaces, 2 bodies, one slow to begin: 2159 to 410 ticks; G3 and G5 unchanged. Live (qual-ca619ff8/reoffer): gather battery 7/7 PASS with `oak_log_two`, after a fix: a body leaving a free tree because the deposits others sit on cover the shortage says `share_done` once (`MineTargets` `IN_HAND`), no longer `candidate_claimed` every retry (10.1 s unexcused standstill in qual-d8ece628), and a body felling a tree in reach holds it as its pool piece (`TeamTest.aBodyHoldingOffATreeTheOthersCoverSaysItsShareIsDone`). |
| A shut-in Java build bot breaks out through its own block (Dec 2, 2026, branch t3/shut-in-build-breakout) | A shut-in body gets out: door, survivable drop, scaffold column, whatever its planner finds, and last at most two blocks its own job placed (all but the column wait until nothing is left to do in there), held out of the plan until it is out and then put back by the board's audit ([DECISIONS.md](DECISIONS.md) December 2). Amended the same day (branch t3/build-shut-in-breakout-gaps): a job is not done with a body shut in and ends `shut_in` when nothing gets it out; failed break-outs are retried when the job would otherwise end; a body in the breaker's way breaks the block or makes room; a failed drop or planner walk falls through to the next way out; ground that ends at the site shuts nobody in. The per-body stand exclusion for boxed-in walks and the planner expansion count are gone. The walk flood no longer goes through a shut iron door. `TerrainBlocks` moved from `nav` to `base`. | Offline only: `BreakOutTest`, `FailedWalkTest`, `WalkFloodTest`, `NavigatorBoxedInTest`, `ReachWorkTest`; `mcb-core check`. No live run. Blocks placed by an earlier attempt at the same build are not broken. |
| Gather planner and held items (Dec 2, 2026, branch t3/gather-planner-held-items) | What is held counts first toward the wants that name it, `#tag` wants included; only the excess is consumed. Free stock that a recipe can turn into a want is a source priced like any other: held coal, iron and copper ore is smelted as far as it goes, so `run-build.py --supply --coal ore` no longer needs its coal workaround. Fixed with it: a tool used to get its own material; demand that arrived after an item's turn was dropped silently (now covered from stock or reported missing); a batch of a tool counted one copy's material; logs waited for a worn axe's replacement, which needs the logs. Java (`HeldStock`, `PlanGraph`) and Python (`gather_stock.py`, `gather_graph.py`) give the same plans. Known gaps: walking digs may still wear a tool the plan bars for a step; Python has no worn-tool replacement; golden `seeded_13` still reports birch planks with no source. A worn tool's replacement material now counts as on hand only if it is held over what the wants keep and what earlier replacements take, so cobble a want claims no longer lifts the bar on a worn pickaxe (Java only). | `tests/test_gather_plan_real.py`, `test_run_build_supply.py`; Java `HeldStockPlanTest`, `ReplacementPlanTest`, `ReplacementWaitTest`, `GatherPlannerGoldenTest`; `golden/gather/plan.json`. Not run live. |
| Tree felling retries a passing refusal; fastest axe (Dec 4, 2026) | A cut refused with `entity_in_way` (a mob on the ray) or `timeout` (a covering leaf) is tried once more from the same stand before that stand is refused for the target; a second identical refusal there is final, and a successful break clears the record (`Fell.retried`). The body digs with the correct-for-drops item that digs fastest, whatever its slot (`BreakTask.bestOf`: iron axe over stone, a stone pickaxe on iron ore over a faster golden one). | `FellTest` (3 new), mcb-body `BreakTaskTest`; also pinned without a fix: `DropWatchTest` (a drop last seen falling is forgotten, a landed drop ends the wait). Not run live. |
| Build pickups deferred (Dec 18, 2026, branch t3/pickup-tour) | A build body keeps working what is in reach. Between cells it picks up a drop within 4 blocks on its own level (`Fallen.claimBetweenCells`). Once out of work it goes for the nearest drop anywhere, then the next (`Worker.decideOrPickUp`). A drop within 1200 ticks of despawning comes first (`Fallen.claimDue`, `DropWatch.ticksLeft`). | [DECISIONS.md](DECISIONS.md) December 18, parity matrix #29; `FallenTest`, `DropWatchTest` (3 new), `BuildJobTest` (4 new). Baseline on `a003dd22`: 3 bots 768.4 s, 1.89× (`20261218T061250090623Z`). Live on `18f71461`: 790.1 s (`20261218T072522348765Z`) and 709.1 s (`20261218T074000556359Z`), both 1227/1227 with 0 standstills; details 269 → 243 / 226 s, details pickup walking 101 → 21 / 36 bot-seconds. Qual `--fast` 16/16. |
| A stand a teammate filled with a stair is refused at once; a partial route is cut where a change breaks it (Dec 18, 2026, branch t3/nav-edge-replan) | `RoutePlanner.headroomOk` checks the support's own cell too (it skipped it when edits were on), so a bottom stair whose back step fills the cell centre is no stand: the goal set is empty and the planner answers `unreachable` in 0 expansions, where it had burned the 10000-node limit on a goal its own search could never stand on (the scaffolding place edits turn off `provablyUnreachable`). The worker's `ABOUT_STAND` then picks another stand. `Planning.follow` no longer throws a partial route away because a heard cell lies in the 3x3 of a remaining node: `RouteFeed.firstBreak` runs the follower's own per-edge `holds` check over the live world. A change that breaks nothing keeps the route; a break past the first edge cuts it there (`RouteFeed.cutAt`, status `cut`, `plan_stale cut=<edge>`) and the body walks the valid prefix, replanning from its end (`Following.end`); a break on the first edge replans at once. A route that reached its goal keeps the old rule (plan again): applied to those too it cost ticks in the multi-bot structure bench. | [FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md) #46; `WallTopStairStandTest` (3, on the fixture `house-large-wall-top-stairs.txt` read off run `20261218T232742729399Z`), `NavigatorStalePlanTest` (4), `RouteFeedTest` (2 new). PhaseAccountTest bench unchanged (site 1633/946/786, structure 9754/5551/4350, details 6561/4142/4010). |
| The next route is planned while the body walks this one; a break past the motor's stretch cuts the route there (Dec 19, 2026, branch t3/build-tails-batch) | A route that ends short of its goal (partial, cut, or at the loaded edge) with at least 3 nodes and no edit left to make has its next plan searched from its last node while the body walks it (`Prefetching`, `route_prefetch_started`), in the 10 ms slice a walking body left unused. At the route's end the walk takes that search up where it got to (`route_prefetch_adopted`) if the body stands on the route's end and every stand it aimed at is still a stand; otherwise it is dropped (`route_prefetch_dropped`, with why) and the walk plans afresh. Cells heard while it searched go through `Planning.follow` as for any plan (`plan_stale`, cut where broken). A redirect, a replan, a cut or the walk's end drops it. A block heard past the stretch the motor holds no longer cancels the motor: the route is cut at the first broken edge (`route_change cut=<edge>`) and the rest is planned on the way; a break inside the stretch still stops the motor. | [FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md) #49 (Python `_start_prefetch` / adoption at `18450385^`); `NavigatorPrefetchTest` (8), `RouteFeedTest` (2 new), `test_search_caps.py` (2 new: a cap hit searched on the way is reported as such). `NavigatorEditTest` (the stop test is now the cut test). With it, a teammate on the ray is waited for, not given up (`MineBlocks.waitFor`, `InTheWay`; `InTheWayTest` 6, `MineBlocksRetryTest` 3 new; parity matrix #50). A walk keeps only the terms of a finished search (`PlanRequests.Terms`), not the planner: held beside the search on the way, two planners' rise fields and cell caches ran `NavigatorPartialRouteTest` out of heap. Live at `4a438c8` (`house-large` seed 31415926): 2 bots `14:09 / 12:28`, 3 bots `11:06 / 11:46`, all pass with no stand-still (`20261219T061521265440Z`, `…062951034296Z`, `…064240799653Z`, `…065407622297Z`); qual 27/27. |
| Planning never freezes a tick; a redirected walk turns without stopping (Dec 22, 2026, #62) | The reachability flood (256 cells) and the estimate's dig and rise fields (`RoutePlanner.FIELD_STRIDE`, 4,096 cells) look at the plan deadline as the search does, so a plan's pricing is spread over ticks; the fields settle what one call would, in the same order, so routes are unchanged. `CellNumbers` and `CellMap` replace boxed maps in the fields (150,000 cells: 1,043 to 391 ms in the test JVM). A 35-block open walk prices about 37,000 cells, about 9 ticks before its first step instead of one frozen tick. A walk sent elsewhere keeps its feet moving: its route is cut where it comes nearest the new place (`RouteFeed.junction`, 8 nodes) and the rest is searched from there on the way (`route_turned`); only a place behind the body is planned from where it stands. | [FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md) #106; `PartialRouteTest`, `CellNumbersTest`, `CellMapTest`, `NavigatorRedirectTest`, `GotoSimTest`. |
| Dashboard launch integration | Dashboard gather/build stores run config and original input references. Legacy natural-route/backend references are resolved at batch start, then the effective config is frozen. Existing host/origin/token, arena, worker, stop, and kill boundaries are retained. | [RUN_CONFIG.md](RUN_CONFIG.md), [LAB_UI.md](LAB_UI.md), [dashboard.py](../src/mclab/dashboard.py). |

## React lab UI and queue

| Capability | Verified scope | Evidence and limits |
|---|---|---|
| Static React app | React/TypeScript, Vite, Tailwind and pinned portable `@homenet/ui` are built into `ui/dist`, served by the Python dashboard at `/` with `/assets`; `/legacy` serves the previous page and `/` falls back to it when no build exists. | [LAB_UI.md](LAB_UI.md), [ui/README.md](../ui/README.md), [dashboard.py](../src/mclab/dashboard.py). The Python server remains API and worker owner. |
| Dynamic run catalog and forms | Catalog currently contains 46 entries across gather, build, natural, courses, models, battery, and companion families. Schema-generated forms, partial presets, saved suite references, override matrices, seeds/repetitions, and resolved-config preview are implemented. Batches are capped at 60 jobs. | [LAB_UI.md](LAB_UI.md), [ui/README.md](../ui/README.md). Suite files reference presets/overrides; they do not duplicate the configuration registry. |
| Durable queue and live updates | The existing detached worker/session queue is retained. Authenticated SSE sends an `event: snapshot` containing full durable state at connect/reconnect and bounds listeners to eight. Page refresh/reconnect resynchronizes from the server. | [LAB_UI.md](LAB_UI.md), [dashboard.py](../src/mclab/dashboard.py). Browser tests do not launch Minecraft. |
| Lifecycle and request boundaries | Stop-after-batch, current-job cancellation, and dashboard shutdown have distinct effects; shutting down the dashboard does not stop Minecraft. Existing loopback, exact Host/Origin checks, query-token SSE authentication, POST authorization, arena ownership, and worker boundaries remain in force. | [LAB_UI.md](LAB_UI.md), [ui/README.md](../ui/README.md). |

## Models and companion

| Capability | Verified scope | Evidence and limits |
|---|---|---|
| Provider adapters and experiments | Deleted Dec 23, 2026 (#137): the model endpoint tester (`backends.py`, `mclab models probe`) and the Qwen3.5 scorer. Chat keeps its own client, `llm_chat.py`. | Code: `git show b1dd8e2:src/mclab/backends.py`, `git show b1dd8e2:experiments/qwen35-direct/scorer.py`. Proofs: `git show 33cf79c6:docs/G4_SCREENING.md`. |
| Optional tandem harness | Independent role requests, expiry/revision checks, provenance, and request caps are implemented and locally tested. | [TANDEM_HARNESS_PROOF.json](TANDEM_HARNESS_PROOF.json), [DECISIONS.md](DECISIONS.md). No real two-model Minecraft run or winning architecture is claimed. |
| Play instance and companion host (Nov 23, 2026) | `MCLAB_INSTANCE` / `mcplay` select a server instance (`config/instances/<name>.json`, `runtime/instances/<name>/`); the lab is unchanged. The play instance runs mcb-body only; its supervisor starts the companion host after Minecraft is up, restarts it with backoff (gives up after 5 exits in 10 min) and stops it over `POST /shutdown` before Minecraft (terminate, then kill, as fallbacks). The host owns one body by a stable name (spawn `keep_state`: the saved inventory stays), a worker running one job at a time (goto/follow/gather/build; `when` now/next; idempotency keys), cancel from every `Bridge.state()` poll, a 250 ms idle heartbeat, death respawn with the place `death`, persistent places and world memory, and a status snapshot with a one-line explanation. | Unit tests only (`tests/test_instances.py`, `test_companion_host.py`, `test_companion_session.py`, `test_bridge_companion.py`); not yet run live. [COMPANION_LLM_PLAN_2026-11-23.md](COMPANION_LLM_PLAN_2026-11-23.md). |
| Intents, control API and MCP (Nov 23, 2026) | One intent contract (`companion_intents.py`: status, say, list_places, remember_place, job_status, stop, goto, follow, gather, build) validated for every adapter; owner/allowlist authority for players, operator authority for MCP and the API. Loopback control API with a bearer token (`/call`, `/jobs/<id>?wait`, `/events`, `/shutdown`). `mcb-mcp`: stdio JSON-RPC MCP server (intents plus `wait_job`; job tools take a `key`; tool calls answered concurrently so `stop` never waits behind `wait_job`). Example client config `.mcp.json.example`; skill `.claude/skills/mcb-companion`. | Unit tests (`test_companion_intents.py`, `test_companion_api.py`, `test_mcb_mcp.py`, including a subprocess MCP round trip against a fake host). No live agent session yet. |
| In-game chat with a local model (Nov 23, 2026) | mcb-body: `player_chat` events with sender position, `POST /say`, `/mcb ask`, `body_died`, spawn `keep_state`. Talker: lines that name the bot (or `/mcb ask`) go to an OpenAI-compatible model (`bots/default/bot.json` `roles.talker` = `atom-qwen-chat`) with the intents as tools under the speaker's own authority; a line of only stop words stops the bot in code before any model; unauthorized speakers get `status` and `list_places` only; turns logged to `results/companion-talker/`. | Java verification (`verifyCompanionChat`) and Python unit tests (`test_llm_chat.py`, `test_companion_talker.py`, `test_companion_ingress.py`). Not yet run against the live model or server. Voice and multi-bot remain planned. |
| Group gather targets (Nov 23, 2026) | `gather` accepts a tag (`#minecraft:logs`, `#minecraft:planks`, ...; "wood", "logs", "planks" map to tags). `gather_plan.plan` plans a tag as one member with the others as stand-ins (searched together, nearest taken), counts held members of any kind, and crafts a group from any member's ingredients (planks from whatever log is held). Unit tests: `tests/test_gather_groups.py`, intents and session tests. | Not yet verified live; the Nov 23 spruce-biome `oak_log` sweep is the case it fixes. See [DECISIONS.md](DECISIONS.md) "Wood is any log". |
| Companion auto-defence (Nov 23, 2026) | mcb-body: `fight` op (per-tick melee: nearest hostile in sight within `radius`, swing at full cooldown, safe single steps, `leash` to an `anchor`, ends `low_health` at `floor`, `avoid` near a creeper or warden, `timeout`); `attack_entity` accepts hostile mobs; the observation carries `time_of_day`. Python: `companion_defense.decide` (fight, arm, regroup, shelter, burrow, avoid, flee), `companion_burrow` (plan from known cells, dig in three, seal, dig out), `Session.threat/defend/defense_settings`, the host guard (`Defend` from the bridge poll, defence loop, job rerun, idle check, `defense` event and chat line, `status.defense`), and the `defense` intent (`floor_hearts`, radii; saved in `companion-defense.json`). Unit tests: `FightLogicTest`, `ActionLogicTest`, `tests/test_companion_defense.py`, `test_companion_burrow.py`, session, host and intent tests (96% line coverage over those modules). | Not yet verified live (the new jar is not installed on the play instance). Plan and open items: [COMPANION_DEFENSE_PLAN_2026-11-23.md](COMPANION_DEFENSE_PLAN_2026-11-23.md). |
| Companion combat technique (Nov 23, 2026) | Python: `companion_combat` (weapon stats from the 26.3 bytecode; per-target tactics: `melee`, `poke`, `hit_and_back`, `snipe`, `hunt`, `avoid`; weapon choice by damage per second or biggest hit); `companion_defense` splits a calm `walk_away` from a sprinting `escape` and fights an `unreachable` mob only from range for 30 s. mcb-body: jump-crit timing at full cooldown, the sweep guard, spear jab, creeper hit-and-back, bow snipe with drop and lead, the `escape` op (sprint-jumps, steers by every hostile's field, new spawns included), the fight's chase path round ledges (`FightLogic.chase`; `unreachable`), the fight radius widened to the bow's keep band, `damage` and `at` in receipts, and the operator-only `trial` op (`distance` summons on level ground in sight). `scripts/combat-trial.py` runs the weapon × mob matrix on the play instance. Unit tests: `CombatLogicTest`, `FightLogicTest`, `EscapeLogicTest`, `TrialLogicTest`, `tests/test_companion_combat.py`, `test_combat_trial.py`, defence, session, host and gather-runner tests. | Two live matrices (16 trials each) ran. The first one's faults (mobs out of sight, a skeleton on a ledge, a bow fight ending early, a hunt missing its drop) and the second one's (trials drifting onto rough ground, a hunt killing its spare animal, a zombie walking up left `unreachable`, chase and escape steps checked facing the wrong way, failures without evidence) are fixed and unit-tested. A third, on a fixed arena (`--arena`), killed every zombie and skeleton in melee with every sword and axe hit a crit; its faults (arrow kills not counted, a hunt striking in place at a pig that walked on) are fixed: kills count by kill credit, and the gather hunt fights with `fight` (tactic `hunt`), chasing per tick. A fourth killed in 15 of 16 trials (a spear walks away from a creeper by design); a drop sunk in snow went unseen, so development awareness presets now also sight an entity by its box top. A fifth showed a lone spear walking away from a creeper: it now pokes one from a band past its fuse (`outreach`, led by the closing rate), a jab's swell flicker no longer counts as lit, every flee steers round mobs as the escape op does, an explosion is no kill, and the fight reports `flees`, `closest` and `flee_log`. A sixth killed in all 16 trials; its one stall (8.9 s in sqlite while the guard looked the base up on a poll) is fixed by keeping places in memory (`PlaceGraph`). The owner's second round:
- `CritForecast` (mod, pure) aims each jump crit at where the mob will be.
- `LanceLogic` (mod, pure) is the spear's charge, with the lone spear's jab up close. A charge opens before a swing weapon only when `companion_combat.charge_first` says it kills sooner; no current pair passes, since the swap was measured slower.
- The hunt follows the owner's rule: the bow while there are arrows, else the quickest kill that does not break the weapon.
- The matrix runs N trials per cell and group cells (`zombie*2+skeleton`), and writes JSON with per-cell medians and regressions against a baseline.
- A trial's surviving mobs are cleared, anywhere loaded.
- The settle waits on the session's state.
- An archer is a threat out to 16 blocks, and the fight's radius widens to the farthest threat.

Two 10x matrices measured one-on-one fights (`20261123T230049Z`, `20261123T235754Z`): no cell regressed; a lone spear went from 7.2 to 6.3 s against a zombie and from 10.3 to 6.0 s against a skeleton. A 10x group matrix (`20261124T002512Z`): sword, axe and sword-with-spear killed 38 to 40 of 40 scenes; a lone spear 11 of 40. Open: a lone spear against a group. Design: [COMBAT.md](COMBAT.md). |
| Companion commanded attack (Nov 23, 2026) | The `attack` job intent (`player` / `mob` / `nearest_hostile`, optional `weapon` and `when`; trusted callers only, and a player target needs the operator or a config-listed name, never the bot itself): `companion_attack` (find the target from the observation and the `/players` roster; end on killed, lost, invulnerable, low_health), `Session.attack` (walk, one `fight` op with the tactic or the named weapon's, fists as the fallback, look again; the job's tally survives a defence), `body.fight(allow_player)`, `Host` checks and `session.current_job`. mcb-body: `allow_player` on `fight` and `attack_entity` (`ActionLogic.allowedTarget`/`refusal`/`hurtable`, `FightLogic.allowPlayer`; the fight rechecks each step), `GET /players`, and `/mcb attack <target> [weapon]` (tab-completes online names) and `/mcb defense [floor <hearts> \| radius <blocks>]`. Ingress resolves the `/mcb attack` word to an online player, `hostile` or a mob type. `tests/test_companion_parity.py` pins that every intent is an MCP tool, every `/mcb` sub is handled and `trial` is on no surface. Unit tests: `ActionLogicTest`, `FightLogicTest`, `tests/test_companion_attack.py`, `test_companion_attack_job.py`, intents, host, ingress, body, service and parity tests. | Not yet verified live (the new jar is not installed on the play instance). Open: the `guard` job. Design: [COMBAT.md](COMBAT.md#ordered-fights). |
| Arena hunt, food and potions (Nov 24, 2026) | `attack {arena}` hunts a waves match: casters first (`THREAT`), 4 s walks, every wave mob in the bounds. `companion_consumables` eats, drinks (healing, strength, swiftness) and throws splashes: heals at 10 health, harming at groups only along lines no foe would catch it on near the bot, led by `velocity`, never near a vex or phantom; in-flight marks stop double throws and double heals. mcb-body: `drink`, `throw_potion` (`ThrowLogic` ballistics; refuses `blocked` when the arc would break on a block within 4.75 of the body). | Vault rung 2: 5/5 won (`results/companion/arena/20261124T042619Z.json`; 1/5 before). Full 6-wave vault raid 0/3, 3.7 waves on average (`20261124T051504Z.json`): slow heals in reach of two vindicators are fatal. [ARENA_RUNTIME.md](ARENA_RUNTIME.md), [COMBAT.md](COMBAT.md#shields-and-armor). |
| Arenas and combat in the lab dashboard (Nov 24, 2026) | `mclab.play_runs`: the dashboard's `arena` (hunt, start, stop, build, remove) and `combat` families run `arena-hunt.py`, `mcplay arena` and `combat-trial.py` on the play instance. Arenas, wave presets and weapons are read from `arenas/`, `arenas/waves/` and `combat_trial`, so new ones appear without code. Sessions boot the play server first when needed; header badge and **Start play server**; hunts and trials land in History via `results/{arena,combat}/<stamp>/summary.json`. Schema positions are `format: position`. | Unit and API tests (`tests/test_play_runs.py`, 92% of the module); UI tests, typecheck and build. [LAB_UI.md](LAB_UI.md) "Arenas and combat". |
| Dashboard you can use without reading the code (Nov 24, 2026) | **Run something** is a wizard: pick what to test (sections from the catalog), then a mission card, then its settings, then add it to **Your run list** and **Start**. The fields are built from schema hints (`mclab.play_runs.decorate_schema`): a help line per enum value, checkboxes for the kit, weapons, mobs and players (from `combat_trial.KIT_PARTS` / `MOBS`), a wave builder for custom waves, weapon and armor material dropdowns (wooden to netherite, default iron; `--tier` / `--armor`), and a label and placeholder per kind of run. The header names both servers and their join addresses; **Live activity** says where to watch (`/api/where`: server address and the arena's `/tp` spectator command, or "not built yet"). **History & builds** lists results and house builds as tables with details on click. Sessions are named after their missions, not the setup step. Fixed: every tab but the first went blank (an effect returned `scrollTo`'s Promise as its cleanup). | Unit tests: `ui/src/forms.test.ts`, `model.test.ts`, `effects.test.ts` (the blank-page guard), `tests/test_play_runs.py`, `test_combat_trial.py`, `test_dashboard.py`; Playwright `ui/e2e/suite.spec.ts` (desktop and mobile). Live: a crash_site hunt (mixed-10, 1 match) started from the wizard won in 30.9 s. A mace needs `CombatLogic` support before it can be a kit part. [LAB_UI.md](LAB_UI.md) "Choosing a mission". |
| Matches wait for their players; the play server on the LAN (Nov 24, 2026) | `ArenaClient.wait_ready`: a start (`mcplay arena start --ready-timeout`, 900 s from the dashboard) and every `arena-hunt.py` series wait for each named player to be online and each human to type `/mcb ready` (or `ready` in chat), whispering instructions on join and naming who is missing on timeout (`players_not_ready`). mcb-body: `/mcb ready` answers "Ready."; the ingress leaves it to the match. `"lan": true` (play instance) binds Minecraft's game port on every interface (`paths.game_bind`); all other ports stay loopback. The dashboard shows the LAN address (`paths.lan_ip`) next to each server and, for a match naming people, the `/mcb ready` step. | Unit tests: `tests/test_arena_ready.py`, `test_instances.py`, `test_server.py`, `test_play_runs.py`, `test_play_scripts.py`, `test_companion_parity.py`, `CompanionChatTest`, `ui/src/forms.test.ts`. [ARENA_RUNTIME.md](ARENA_RUNTIME.md) "Waiting for players". |
| Arena server, team games and the arena wizard (Nov 24, 2026) | A third instance `arena` (`config/instances/arena.json`, `mcarena`; a void flat world via `generator_settings` / `generate_structures` / `max_players` in bootstrap). `mclab.arena.world.prepare`: builds the `lobby` design at spawn, sets `arena_spawn`, builds the chosen arena in the first free slot (or reuses, rebuilds a half-built one, refuses one clearing). mcb-body: `arena_spawn`, `arena_op` (`operator`), `arena_kit`, `start` with `exit`, the scoreboard in `arena_status` (per-player `mob_kills` / `player_kills`, `team_kills`). `arena-hunt.py --mode waves\|teams\|race --team --op --deop --world`; a match without the bot needs no companion. The bot hunts other teams' players in `teams` (`companion_attack.foes`, `allow_player`). Dashboard: **Arena** (game, roster with teams and Op) on the arena server, **Combat trials** on the play server, **Arena tools** advanced; per-server badges, `arena-start` setup and `/api/status.arena`. | Unit tests: `tests/test_play_runs.py`, `test_arena_world.py`, `test_arena_hunt.py`, `test_play_scripts.py`, `test_companion_attack*.py`, `test_instances.py`, `ArenaLogicTest`; `ui/src/forms.test.ts` (roster); Playwright (PvP then PvE). Live (Nov 24): the bot joins on the lobby (built first, `companion.spawn: "lobby"`; before, it fell out of the void world at every retry); `arena-hunt.py --arena vault --world --wave zombie*2` built the vault at slot 0 `(308, 100, -12)`, won in 14.5 s at full health, and sent the bot back to `(0, 102, 0)`. Team games with humans not yet checked live. [ARENA_RUNTIME.md](ARENA_RUNTIME.md) "The arena server", [LAB_UI.md](LAB_UI.md). |
| Arena lobby game menu (Nov 27, 2026) | The coloured-block lobby stations are gone. Players use a vanilla server-sent dialog menu ([LOBBY_MENU.md](LOBBY_MENU.md)), opened with the Game Menu compass, G (Quick Actions), the Esc screen's Arena Menu button or `/mcb menu`. Host-only screens (settings form saved in one revision, maps, bots, allied mobs, host transfer) appear only for the host. Team-join and READY sign booths and a help sign carry live text, a floating text display shows the game state, and the sidebar is in plain words. Python (`arena_lobby_menu`, `LobbyPublisher`) owns every word, and the mod (`ArenaLobby`, `ArenaLobbyDialogs`, `ArenaLobbyMenu`, protocol 7 `arena_lobby_view`) draws it (since December 20 the mod owns the words too: arena slice 4). | Unit tests both sides (`tests/test_arena_lobby_menu.py`, `ArenaLobbyMenuTest`). Not yet played on two stock clients. |
| Arena lobby menu playtest fixes (Nov 28, 2026) — **live check pending** | From the first playtest ([LOBBY_MENU.md](LOBBY_MENU.md), protocol 8 `arena_lobby_view` adds `strip` and `actionbar`). Home is one text block (the mod merges body lines into one `plain_message`) with three columns of buttons. Host settings are a list of settings, each opening a picker, drafted per host (`settings_draft` / `settings_cancel`, no revision) and saved in one `settings` action. Lives became **respawns**: 0–10, each player's own or shared per team, counted only in Team Battle. Kit choices are spelled out ("Players choose their own kit", "Everyone gets Archer", "Each team gets its own kit" with a per-team picker, required before start). An empty kit pool means every library kit, so a kit saved in the dashboard appears in game live (the publisher republishes on a library change; the old four-starter pool is migrated). A match that never started (`not_started` / `refused` / `error`) reopens the lobby with the reason on home instead of an empty "Match over". Sign and G Ready clicks answer on the action bar, and a click that starts the countdown closes the menu. Players' match gear is stripped in the lobby after a match. The Game Menu compass can't be stacked or duplicated through the crafting grid. Allied mobs stay reachable in every mode. G's static dialog has four shortcuts (`ArenaLobbyMenu.quick`). After the first deploy: a server reboot starts a fresh lobby (`ArenaLobby.new_server`, keyed on the supervisor's launch id), and seated bots missing from the fleet are spawned again (`BOT_RESPAWN_S`), so a restart no longer leaves the start waiting on bots that never return. | `tests/test_arena_lobby_menu.py`, `tests/test_arena_lobby.py`, `tests/test_companion_ingress.py`, `tests/test_arena.py` (300 pass; 91–97% line coverage of `arena_lobby`, `arena_lobby_menu` and `companion_ingress`); `verifyArenaLobbyMenu`, `verifyArenaLogic`. Not yet deployed or played. |
| Arena kit sets for the move gear (Dec 22, 2026) — live-checked | Arena kits may carry elytra, firework rockets (≤64), ender pearls (≤16) and a Lunge spear (`lunge` enchant). Six more built-in kits beside the four classes: aeronaut (elytra + rockets), breacher (Density/Wind Burst mace + wind charges), diver (Riptide trident), blinker (pearls), lancer (Lunge 3 diamond spear) and paladin (every armor piece Protection 4 / Unbreaking 3 / Mending). Role preset `raid-mobility` (vanguard: enchanted diamond, mace, wind charges, pearls; striker: elytra, rockets, Lunge spear, Riptide trident, pearls). | `CatalogTest`, `KitRulesTest`, `KitValidatorTest`, `KitLibraryTest`, `KitResolverTest`, `KitPlanTest`, `RolesTest`, `PowerAndCompileTest`; mod `verifyArenaKits`, `verifyTrialLogic`. [ARENA_RUNTIME.md](ARENA_RUNTIME.md) "Kits and roles". Live (arena instance, `duel`, `raid-mobility` striker vs vanguard): the server accepted every enchant including `lunge`, the roles resolved to the preset, the vanguard fought with its diamond sword, the striker picked the Riptide trident and used healing splash. Bot behavior with elytra, pearls and Lunge is not exercised here. |
| Arena boards, recaps and damage stats (Nov 24, 2026) | The live match sidebar is drawn as a table (`ArenaBoard`, fixed-format values): the waves and mobs left, each team in its colour with how many are up and its kills, its players by kills, the downed greyed out, fit to 15 lines ("+n more"). It stays up with how the match ended. After every match an after-action table goes to chat (`ArenaRecap`). Its columns are Kills, Downs, Dealt, Taken and Healed, pixel-aligned in the default font. In team games, team rows of totals come first with their players indented. Numbers are whole and colour-coded, the top damage is gold with a ★ after the row, and the exact figures are on hover. The series end uses the same table (`arena_recap`). Damage is health and absorption really lost (`LivingStatsMixin`); instant health is credited to the drinker or thrower (`HealEffectMixin`). A series (`arena-hunt.py --repeat N`, N > 1) puts its standings on the lobby sidebar after each match (`arena_board`: team wins, series kills) and sends its totals at the end as the same after-action table (`arena_recap`, protocol 3). Rows keep `players` stats, the summary each player's totals and wins. Scoreboard teams wear their colour. Before a match starts, the dashboard's Start and `arena-hunt.py` check the mod's arena protocol (`arena_list` reports `protocol`). An older mod fails at once with `mod_outdated` and the install steps, instead of a match that ends after `/mcb ready`. | `ArenaLogicTest` (`stats`, `board`, `recap`, the new requests); `tests/test_arena_hunt.py`, `tests/test_arena.py` (protocol check, plus the Python and Java numbers kept equal), `tests/test_play_runs.py`, `tests/test_play_scripts.py` (`mclab.arena.standings` 100% covered). Live check pending at install. |
| Arena wizard roster: pick, don't retype (Nov 24, 2026) | `mclab.arena_roster` keeps player names (label, pin, use count) and the last match's setup in `runtime/arena-roster.json` (atomic write, damaged file set aside, case-insensitive names, names only). `play_runs.online_players` reads who is online from the arena bridge's `/players` (the bot marked; a stopped server is an empty list and a note), `remember_match` saves every name when a match starts, and the dashboard serves `GET /api/roster`, `GET /api/roster/online`, `POST /api/roster`, `POST /api/roster/remove`. The wizard's **Who's here** offers the online and saved people (team buttons, Op, pin, label, forget, Refresh), preselects the last match and has **Same as last time**. | Unit tests: `tests/test_arena_roster.py`, `test_play_roster.py`; `ui/src/roster.test.ts`, `forms.test.ts`; Playwright (picking, labelling, last match). Not yet checked against a live arena server with people on it. [LAB_UI.md](LAB_UI.md) "Arena". |
| Several bots in an arena match (Nov 24, 2026) — **live check pending** | `feat/multi-bot`: the mod's body hub holds several bodies, each routed and tagged by body id; `companion_fleet.Fleet` keeps one host, session and talker per bot (`MCBot` = `default`, then `MCBot2`…`MCBot99` = `mcbotN`; `companion_names`); `ApiClient` routes by `bot=` (`bots()`, `add_bot`). `arena_hunt` plays every roster bot (`resolve_bots`, `ensure_bots`; `--bot` repeatable): each is kitted, sent at the other teams' live players and measured on its own (`bots{name: …}` in the row, per-bot summary); a bot that cannot be put in or is not ready stops the series. The Arena roster has "+ Add a bot"; `play_runs` refuses a bot as operator. Tests: `test_companion_names`, `test_companion_fleet`, `test_arena_hunt`, `test_play_scripts`, `test_play_runs`, `forms.test.ts`, the Playwright arena test, Gradle `verifyArenaLogic`. Not live-checked; the MCP tools still drive the first bot only. |
| Bot renames and team name marks (Nov 24, 2026) — **live check pending** | `companion_names.BotNames` (the arena instance's `bot-names.json`) renames a bot without changing its slot; the host builds each bot under its book name, `Fleet.restart` / `POST /bots/<id>/restart` / `ApiClient.restart_bot` bring it back in place, `play_runs.rename_bot` / `POST /api/bots/rename` refuse a non-bot, a saved player's or another bot's name and a busy bot; `/api/roster`, `/api/roster/online` and `/api/where` serve `bots`; the roster check, the saved roster and `arena-hunt.py` tell bots by the book. The wizard's bot rows have a ✎ rename. In team games each name gets a `■` in the team colour while the name keeps its own colour (`ArenaLogic.nameTag`). | Unit tests: `tests/test_companion_names.py`, `test_companion_fleet.py` (restart in place, restarting, failed rebuild), `test_companion_host.py`, `test_companion_api.py`, `test_play_roster.py`, `test_play_scripts.py`, `test_arena_hunt.py`, `test_arena_roster.py`; `ArenaLogicTest.nameTag`; UI `forms.test.ts`, `roster.test.ts` and the e2e rename (desktop and mobile). Not done: skins (they need Mojang-signed textures). |
| Team skins (Dec 23, 2026) — **not yet seen in a real client** | `TeamSkins` dresses a bot in its team's signed skin (`mcb/team-skins.json`) when it enters a match and after each respawn, and gives it its own skin back when it leaves; `skins/verify_skins.py` checks the signatures against Mojang's keys | `TeamSkinsTest`. Live on a test arena server: crossroads, red against blue, one respawn each (`20261223T143815Z`, blue won in 48.5 s): the log shows both skins put on, put back after each death and taken off at the end, with no errors |
| `crash_site` arena (Nov 24, 2026) | A fifth generated arena: a broken airliner on an island 83 across (fuselage halves with walk-through cabins and roofs, crater, wings, fin, shacks, giant trees), red west and blue east, four mob portals. Validates cleanly; built live on the play server (491,381 cells in 103 ticks). | Two waves hunts won 2/2 (`results/companion/arena/20261124T053218Z.json`). Not yet played team against team. [ARENAS.md](ARENAS.md). |
| The bot fights players that run (Nov 24, 2026) | `companion_pursuit` measures the gap to a player foe every 60 ticks and, when it holds (a kiter, or the bot slowed), `combat.ranged_tactic` picks the bow or a Loyalty trident's throw before the sword; `companion_attack._commit` keeps a chosen player until it is gone, unreachable, a nearer one presses in, or a much nearer one appears after a 2 s hold. | **Live check pending.** 254 offline tests; `companion_pursuit` 100%, `companion_attack` / `companion_combat` 98%, `companion_session` 95% covered. Evidence from series 20261124T164259Z; no per-attacker damage in the logs. [ARENA_RUNTIME.md](ARENA_RUNTIME.md). |
| Multi-bot team coordination and communication (Nov 28, 2026) | `companion_team.py`: live `TacticDirective` (`auto`, `focus`, `protect`, `regroup`, `split`, `kite`, `hold`, `flank` with optional target/ally/anchor/weapon/TTL) and per-team isolated `TeamBoard` blackboards (members, plans, target claims, recent team messages). `companion_attack.py` & `companion_session.py`: team-aware target selection and live directive movement/positioning inside `Session._attack_loop` without cancelling a running arena job, plus `combat.WEAPONS` validation guard. `companion_intents.py` / `companion_host.py` / `companion_fleet.py` / `companion_api.py` / `mcb_mcp.py`: instant `tactic`, `team_status`, and team-scoped `team_say` intents; `GET/POST/DELETE /teams` and `POST /teams/match-snapshot`; fleet-mode MCP `set_teams`; sequential multi-bot talker handoff on group addressing (`everyone`, `team`, or multiple named bots). `companion_coordinator.py` (`prompts/team-coordinator-v1.md`): built-in per-team LLM tactician triggered on first live arena snapshot, human teammate chat, low-health alerts, casualties, waves, and periodic beats — respects `chat_mode` (never overrides `"external"` or `"off"` bots) and keeps opposing teams strictly isolated. `arena_hunt.py` registers match teams, streams live snapshots, and clears teams on match end. | Automated: 656 tests pass (`test_companion_team.py`, `test_companion_coordinator.py`, `test_companion_attack*.py`, `test_companion_session.py`, `test_companion_fleet.py`, `test_companion_api.py`, `test_mcb_mcp.py`, `test_companion_talker.py`, `test_arena_hunt.py`, `test_companion_parity.py`); `ruff` clean; 85–97% coverage across touched modules. Live `mcarena` A/B runs (`atom-qwen-chat`, median 3.3–4.7s/turn) fixed 3 live bugs (lobby-snapshot gate, float/out-of-bounds anchor sanitization, non-weapon `golden_apple`/`shield` guard) and measured current baseline vs LLM coordination: symmetric 180° `crossroads` Red-vs-Green 2v2 (`20261128T223323Z`, `20261128T223508Z`, `20261128T223642Z`) coordinated won 1/6 vs uncoordinated 5/6; 3-bot `vault-raid` (`20261128T214146Z` vs `20261128T221757Z`) cleared 4.00/6 vs 4.33/6 waves (91 vs 94 kills, 445.7 vs 165.1 dmg taken). Root cause identified: hard `focus` override bypasses `PRESS_GAP` melee self-defense + 3.5–5s LLM latency. Full analysis & optimization roadmap in [TEAM_COORDINATION.md](TEAM_COORDINATION.md). |
| Team coordination optimization pass: squad reflexes and captain v2 (Nov 28–29, 2026) | `companion_squad.py`: the team's call and the peel as pure rules over `arena_status`, applied as distance weights in `companion_attack` (an enemy in the bot's face still comes first); teammate health from `TeamBoard.healths`. `companion_coordinator.py` with `prompts/team-coordinator-v2.md`: the captain answers humans and changes the plan, no target calls, no turn for a solo team. `scripts/arena-hunt.py --solo TEAM` as the A/B control. Faults fixed on the way: the team board never reached a bot before its first death (`companion_host._open_session`), a fight that reached nothing repeated forever (`_stalled`, `RETRY_WALK_RADIUS`), bounded recall built every record it read (`spatial_archive.recall`), a map gap named no cause (`observation_worker`). `TEAM_LOOK_TICKS` tried at 30 and set back to 60. | Automated: full suite run Nov 28 (see TEAM_COORDINATION.md section 9); `ruff` clean on touched files; coverage not measured (`pytest-cov` absent). Live `mcarena`: captain median 828 ms a turn (was 3.3–5.0 s), 0 errors. 2v2 `crossroads` squad vs solo: 4–8 and 5–6 at 30-tick looks, 7–4 at 60 with the captain (`20261129T013357Z`, `20261129T013943Z`). 3-bot `vault-raid`: solo 4.33 waves, squad 3.67 at 30 ticks, 4.67 and 4.33 at 60, with less damage taken (262 and 357 against 421). Small samples: level with solo, not proven better. Open: map gap after a death, enemy health in `arena_status` (Java), fight preemption. |
| Raid squads: roles, captain strategy, per-wave mob caps (Nov 29, 2026) | `arena_roles.py` and `arenas/kits/raid*.json`: `--role NAME=ROLE --role-kits PRESET` (vanguard, striker, medic; netherite, diamond and iron sets with every weapon kind). `companion_squad._raid`: leader and leash, role weights, the strikers' caster call, the vanguard's guard, the peel, the medic's heals (`consumables.mate_heal`, `Session._support`); `Plan.urgent` cuts a look to 60 ticks only for a peel, a teammate at `PEEL_HEALTH` or less, or the medic's heal. `TeamBoard.set_strategy` with `prompts/team-coordinator-v3.md`: the captain sets `stack`/`spread`/`kite`, a focus type and a leader. Arena protocol 9: a wave's `mob_cap` (1..128) in place of the arena's cap; `arenas/waves/raid-ladder.json` (10 to 100 mobs). `arena_arms.py`: arms by label prefix, table, captain turns. `arena-hunt.py` sets the captain only once the bots are ready. | Automated: `test_companion_squad`, `test_companion_attack_job`, `test_arena_arms`, `test_arena_hunt`, `test_arena`; mod verification `ArenaLogicTest` (mob caps), gradle build green. Live `mcarena` (TEAM_COORDINATION.md section 10): `raid-gauntlet` with a medic, all won, solo fastest (456.9 s against 593.9 and 600.4). `raid-ladder`, all lost: one bot 4.0 waves, three solo bots 8.0, squad 7.33 to 7.5, squad + Qwen captain 7.0 to 8.0; solo dealt the most damage. Verdict: three bots on auto do better; 2 to 4 matches an arm. |
| Companion goto and follow in Java (Dec 1, 2026; live Dec 7) | `mcb-core/companion` job kinds `goto` and `follow`, the `Players` port, `Body.redirect` (a running walk turned to a moved goal), `JobQueue`, `JobHub.replace`/`stop`; bridge ops `job_stop`, `job_start` with `replace` and `when:"queue"`. `companion_java.run_job` starts a Java job and reads its snapshots; `follow.py` and the Python goto and follow loops are deleted. Goto and follow neither cut nor build in cells another running job owns (`WalkRules.others`). `/mcb stop` reaches companions only, one by name or `all`. Gather and build run as the Java kinds too: a build that ends short gathers the rest with a Java `gather` and goes on. | Automated: mcb-core `companion` unit tests and simulator scenarios (a walking, jumping, teleporting, leaving player; water, ladders, doors; two followers; stop mid-walk and mid-edit; a build that starts or ends before, during and after a cut), mcb-body verification, `test_companion_java`. Live: `scripts/check-companion-jobs.py` 22/22 on Dec 7 (run 20261207T161206530536Z, #74). [Handoff](migration/handoff_companion.md). |
| A finished build's cells stay owned (Dec 3, 2026) | `JobHub` kept entries (`Job.keeps()`, `BuildJob`), `job_kept` / `job_released`, `job_release` op, `kept` in `GET /jobs`, `mcb-kept.json` (`ServerKept`); walks use doors, a door-less build is walked around; `release_job` in `src/mclab/jobs_client.py`. A walk with no stand under its own rules is probed with other jobs' cells allowed too (`Planning.noStand`, `Ends.withoutOthers`), so a chest whose only stand is dug out of another job's wall is a wait (`others_cells`), not `no_spot`. | `JobHubKeptTest`, `BuildKeptTest`, `NavigatorKeptBoxTest`, `OwnedCellsSimTest`, `ServerKeptTest`, `ServerJobsTest`, `NavigatorOthersTest`, `BuildWaitsTest`. Live: `scripts/check-build-kept.py` 14/14 (`results/companion/20261203T145337145745Z`, after Q2 7/7): a build waits on a running house for a chest behind its wall, keeps waiting once the house is kept, the wall stands, a second build fetches through the house's door without editing it, `job_release` lets it go. |
| Log levels `lab` and `live` (Dec 18, 2026) | `mclab.log_level`, `com.vulpine.mcb.core.log.LogLevel`: `live` (the play host's default) drops Java `policy_sample` at the source, thins `observation` to one per 10 s and drops progress-detail kinds when writing; `lab` (default of the bridge and every lab script) writes all. Set by `log_level=`, `MCB_LOG_LEVEL`, a job's `log: "lab"` or the `log_level` tool / body op (job-safe), no restart. Behavior is unchanged: only `emit` and `record` are gated. | `test_log_level`, intents, host and session tests; mcb-core `LogLevelTest`. mcb-body wiring (`BodyRuntime`) was not compiled in the worktree (no `runtime/`): build and requalify before relying on it. [LOGGING_LEVELS.md](LOGGING_LEVELS.md). |

## Verification freshness

This page records the evidence currently cited by repository docs; it is not a
live-machine check. Check [gates.json](gates.json), the linked proof artifacts,
installed mod identity, and the associated run artifacts before a scored run or
release. Phase 1 completed local verification on November 15, 2026:
**1,349 tests passed**, Ruff checks and formatting passed for the changed Python
files, and local documentation links and `git diff --check` passed. Config-only
CLI resolution was also checked across all seven run families without launching
Minecraft. The phase 1 implementation and automated acceptance are complete.
No live Minecraft qualification was run for this configuration slice.

Phase 2 completed local verification on November 15, 2026: **1,382 Python tests**,
**6 UI unit tests**, and **4 desktop/390px browser tests** passed. TypeScript,
production build, changed-file Ruff/format checks, and documentation links passed.
The browser fixture exercises real static serving, API validation, suite storage,
and SSE with simulated launches and cancellation; it never starts Minecraft or
calls model providers. Shipped JavaScript is about **84 KB gzip**, CSS **10 KB**.
These checks do not advance live Minecraft qualification.
A review pass the same day fixed an SSE slot leak on early disconnect, added UI
stream reconnect after a refused stream, kept one corrupt `session.json` from
hiding all sessions, stopped redacting `*_tokens` counts, showed stop/cancel
requests per session, and rejected planner model settings without a planner
backend (**1,386 Python tests** afterwards). Still open: no inspection-wait
state exists, and the per-second snapshot reads every session under the
dashboard lock.

## Java parity P1 gaps (Dec 4, 2026)

All thirteen P1 gaps from `docs/migration/TEST_PARITY_AUDIT_2026-12-03.md` are closed or pinned on main
(`04ff8b91`). Section 4.0 of that audit has a row for each gap. Evidence is automated only: mcb-core and mcb-body
checks are green, and so are 4,000 Python tests. Nothing has run live yet. Each item needs mod-install and requalify
before a live run.

- Chest recovery: a block on the lid is broken and replaced, and the chest is tried from another stance.
- Dig-out by hand.
- The route planner keeps cuts open, so stairs no longer stand on cut cells.
- Wooden doors, gates and trapdoors are opened instead of broken.
- Refusals: the bot routes around, or ends REFUSED naming the spot.
- Surfacing on a route.
- Scaffold leftovers are reported.
- Tools are fetched for breaks.
- A builder restocks through a real gather errand, and towers come down on abandon.

- Hunger (P1-5): a hungry builder or gatherer eats, fetches food from a crew chest or a teammate, else ends `no_food` on the 2nd miss. A gatherer with no animal in view and no food to fetch also searches ring by ring for game, then hunts (#63). It harvests ripe fields in view as well, the cheapest food first, and sows them again (`HarvestTest`, Dec 29). An idle body standing on another's stand or route steps aside.
- Food along (#23, Dec 6): a builder at the chests for materials also takes food up to 16, as a player would. Food never starts or lengthens a trip and never counts as a shortfall. The dead `SupplyLedger.topups` was removed (scaffolding top-ups live in `ScaffoldMoves`).

- Goto a walking player (P1-9, #20, Dec 6): beside a seen player counts once they have stayed there a second (`GotoJob.SETTLE_TICKS`), so a player who sets off as the body gets there is walked after to where they stop. Places and a last-seen spot still count at once. Live: end gap 2.9, furthest 4.3 (run 20261206T130958925415Z). Since Dec 22 (#55) the second starts again whenever the player changes cell: one setting off slowly stayed within reach for the whole second, and the bot stopped 16.7 blocks short (run 20261222T213646700257Z). Live after the fix: end gap 2.9, furthest 4.3 (run 20261222T220528797395Z).

P1-10 (follow after a relog) was a fault in the check, not the bot; it passes live (run 20261222T220528797395Z, followed again at gap 3.1).

- Break refused (#24, Dec 6): a gather break refused `out_of_reach`, `entity_in_way` or `no_line_of_sight` is tried once more at once from another side of the same block. A blocker the body names (`data.blocker`) is broken first when it is breakable, not kept and not claimed, then the block is broken from the same stance. A second refusal, or no other stance, gives the block up. Tests: `gather/MineBlocksRetryTest`, `OpOutcomeTest`.
- Died stop (#94, Dec 6): a gather job whose last body died ends `died`, not `stalled`; the job ends with whatever took its last body out. Tests: `GatherJobTest`.
- Nav redirect and unload (#46, #95, Dec 6): a search that finishes after the walk was redirected is dropped and the walk plans for the new place. An unloaded cell no longer lifts an excluded edge or a dropped stand, and a block that changes beside a route while it was searched replans before the route is followed. Tests: `nav/NavigatorRedirectTest`, `NavigatorReplanTest`.
- Worker errors (#39, Dec 6): a build worker whose own code throws drops out loudly (`job_worker_error` event, the error listener logs the stack trace, `worker_errors` in the report) and the rest of the crew picks up its share; the job fails `worker_error` only when nobody is left. Tests: `WorkerErrorTest`, `JobHubErrorsTest`.
- Staircase stacks (#53, Dec 6): a support stack is laid bottom-up, each layer standing before the next is aimed, sneaking at the edge for the low layers; a body leaning over a layer at or above its feet steps back first. A cell over an unseen base with no wall to click ends `native_edit_geometry_unknown` (it stalled as `native_step_no_progress`), and a wall anchor below the feet is clicked leaning out from the edge, where it is in sight. Same in `StepMotor` and the sim. Tests: `mcb-core/sim/.../motor/StepDriverTest` (four stack cases), `TerrainPlannerTest` stack limit and unseen base.
- Animal in the way (#48, Dec 6): when the route motor stalls against a farm animal nobody owns (cow, sheep, pig, chicken, rabbit, goat, horse, donkey, mule; not named, tamed, a pet, a villager or a person), the walk hits the nearest one once, sprinted so it never sweeps, and replans; the animal runs off or dies. A landed hit counts as the walk acting. A refused hit, or anyone in the way who may not be hit, leaves the walk hindered `body_in_way` as before. Event `nav_shove`. Tests: `nav/NavigatorBlockerTest`, `CrowdTest`, `sim/AnimalTest`.
- Failed edges across walks (#47, Dec 6): each body keeps an `EdgeHistory` of the edges it failed on. Every plan pays a price for them (40 ticks, doubling per failure up to 1280), so a cheaper way round is taken and the edge is tried again only when nothing else gets there. Walking the edge or a block change next to it forgives it; one way only; a body in the way is not held against the edge. `plan_accepted` reports `remembered`. Tests: `EdgeHistoryTest`, `EdgeMemoryTest`, `RememberedEdgeTest`, `NavigatorWalkPolicyTest`, `PlanRequestsTest`.
- Build walk rules (#34, Dec 6): leaves grown into a template cell are cut like any leaves; the template's own leaves, the caller's protected cells and every block of the house, laid or not, stay protected (a walled-in body breaks out only via `BreakOut`). New rules are handed out only when what they protect changes. Tests: `BuildWalkRulesTest`.
- Doors shut behind (#33, Dec 6): the body shuts each door it opened once it is through and out, or once it walks by without using it; the rule is `HandOpened.behind`, read by `BuildingMoves.closeBehind`. Finalization walks open and shut doors as a player does rather than keeping them shut. Tests: `HandOpenedTest`.
- Crew chests for arming (#30, Dec 6): with something in sight, the defence reads its crew's containers from `GET /crews` (Java gathers and every container op feed them) and fetches a weapon from a base chest only the crew has seen. The crew's record of a chest wins over the bot's own. Tests: `test_companion_session.py`.
- Underground explore (#25, Dec 6): a body below the surface explores the ring points at its own depth, not from the surface. Tool change (#26): a follower re-plans when the body's tools change, so a body in a shaft whose tool broke climbs out once it has a new one. Tests: `gather/GatherScenariosTest`, `nav/NavigatorAbilitiesTest`.
- Full inventory (Dec 6): a body with no room for what it dug does not walk to the drop. What lies from its breaks is handed to the job, it fails `inventory_full`, room is made (what came in unwanted is put away or thrown; the kit it brought is kept), then it picks up what lies near it of what is still short. Strays under water go to the body that keeps what sank. Tests: `gather/ProgressTest#aDropThereIsNoRoomForIsMadeRoomForNotWalkedTo`, `SunkDropTest`.
- Motion parity tests (#51, #52, Dec 6): pit, flowing-water, swim-ceiling and eye-ray route cases, and pillar jump-window and changed-precondition failures, are pinned in mcb-body tests. Live only: eye-ray aim/jump oscillation, the gap runway slow-down, pillar in-air timing.
- Held-stock planning (#27, Dec 6): an equipped tool counts as held; a held tool's mining no longer orders a cycle that left planks without a source (`seeded_13`, corrected by hand); the starter shovel is crafted once its table is placed and its ingredients are made; an ingredient is chosen for the whole count it takes, so held logs make all the planks a chest needs instead of one held plank plus fresh logs. An option made out of another option of the same slot (oak wood from oak logs) is never the bulk choice. Tests: `gather/HeldStockPlanTest`, goldens `stone_pickaxe_starter*`, `seeded_13`, `seeded_16`.
- Building flowing fluids (#43, Dec 6): flowing water or lava in a schematic has no placing item and costs nothing. Tests: `build/rules/MaterialsTest`, golden `states.json`.
- Gather at depth (#25, Dec 6): a body down a mine with no ore in view explores the search ring points at its own depth, not from the surface round home. Test: `gather/GatherScenariosTest#aBodyUndergroundLooksForIronAtItsOwnDepth`.

## The lab builds only on the Java build job (December 7, #57)

- **Driver.** `scripts/run-build.py` is the Java build driver (it was `run-build-java.py`): it seeds the lab,
  starts the Java build job (`mcb-core/building`) for one or more bodies, follows its phases, writes `build.json`
  (`build_lab.report`) and the `site_ready` / `structure_done` / `final` checkpoints, and supports `--until site|structure`,
  `--resume`, `--stage`, `--preview` and `--inspect`. The battery's `site-fill` check is `run-build.py --until site`.
- **Deleted Python.** The build runner and its job wrapper (`build_runner.py`, `companion_jobs.py`), site prep, the
  scaffolding planner, the order simulator, placement sight and state, the progress watch, the temporary-block list,
  the scaffold course and its scripts (`check-companion-scaffold-course.py`, `check-site-fill.py`), their tests, and
  the golden generators that ran them. The golden JSON stays as frozen fixtures for the Java tests
  (`mcb-core/golden/README.md`). `build_plan.py` keeps templates, the site box and block classes. (`body_ops.py`, which held
  the few body ops the companion still sent, was deleted Dec 19, 2026; the companion sends them through `CompanionBody.op`.)
- **Kept tests.** Template, site box, checkpoint, preview and run-build argument tests; the Java unit and golden tests
  cover the deleted logic.

## House-large, small-house and shut-in pass on the Java build driver (December 7, #59)

- **Result.** On one mod (Q2 11/11), `scripts/run-build-java.py` (now `scripts/run-build.py`, #57) passed every build the driver was held to, live:
  - house-large from bare ground, `--supply --seed 31415926 --start -24 64 56`: site, structure and details in
    1,757 s (run 20261207T122532593915Z): site 503 s, structure 430 s, details 785 s; 1227/1227 details, 0 wrong,
    0 missing; 2 standstills (36 s in all, max 22 s).
  - house-large details from `structure_done`: 1227/1227 in 828 s (run 20261207T120905061720Z).
  - shut-in room, `--supply --margin 0 --start 0 -60 0 --dx -1 --dz -1`: all three phases in 11 s, no standstill
    (run 20261207T122513899099Z). Its first attempt (Dec 3) stalled on 227 identical walks.
  - small-house (run 20261206T232610025123Z, Dec 6).
  The 24 lanterns are crafted by the build's restock errand from the chests' raw iron and coal.
- **Known slow spot.** Short of lanterns, the body re-reads chests it knows lack them every `Supplies.LOOK_AGAIN`
  (200 ticks) and idles between, and the restock craft starts only once the whole job has been blocked 60 ticks:
  about 85 s from shortfall to craft in run 20261207T122532593915Z. Tracked in #99.
- **What the runs on the way changed** (each with its run id and tests in DECISIONS.md "House-large on the Java build
  driver"): doors to shut sit beside the places; the placer judges a block by the build's own table; broken build
  materials are picked up; a walking body fights a hostile that closes in; a build whose last body died fails naming
  it; an unfetchable cooked batch fails `furnace_not_emptied`; a restock gather drops the build's bodies itself; lily
  pad and vine swim starts; scaffolding reaches the chimney and the attic chain; a body walks under a hanging
  scaffold; a failed step-off is not asked for again unchanged; a stall stop names the walk's failure.
- **Not yet run on the Java driver:** house-large site and structure phases, and more than one bot.

## A build carries footholds and walks over to a site it cannot see (December 6, #38)

- **Footholds.** A player who is building carries a stack of dirt or cobble to stand on.
  - The crew takes 32 from the chests with its first load (`Supplies.FOOTHOLD_STOCK`).
  - It tops the stack up once it is down to 8: on the next chest trip, or on a trip of its own when nothing else sends
    it to the chests.
  - It takes dirt before cobble, and never the build's own block while dirt is there. It takes none when it holds
    scaffolding.
  - Tests: `build/FootholdStockTest`.
- **A site out of sight.** The server reports block changes, not chunks loading.
  - The job now reads its unknown cells again each tick (`BuildBoard.recheck`).
  - A body far from a site it cannot see walks toward the nearest unseen cell, 16 blocks at a time (`Scout.survey`),
    until the cell loads.
  - Only a cell that stays unseen with the body within 24 blocks ends the job `site_unknown`.
  - Tests: `build/SiteSurveyTest`, `SiteJobTest#aSiteCellThatNeverLoadsEndsTheSiteUnknown`.

## Fallen scaffolding is picked up; an idle tower feeds the next (December 6, #37)

- **What a player does.** Scaffolding whose foot is taken out falls as items. A player walks over and picks it up
  before calling the job done, and when a new tower is short, takes down a tower they no longer need rather than
  fetching dirt. The crew now does both.
- **Following the fall.** Whenever scaffolding gives (a tower taken down, a block broken out of reach, a failed
  climb), `Fallen` follows each item from the cell it gave out of to where it comes to rest. One body goes for each
  drop (`PickUp`, standing on it); a drop two walks could not bring in is left. Cleanup does not end while anything
  lies about or may still appear.
- **The idle tower.** A tower short of scaffolding defers its target; once only that set-aside work is left, cleanup
  takes the idle towers down, their blocks are picked up, and the waiting tower goes up with them. The cells of a live
  plan (a bridge's own root) are held and never taken. Tests: `build/ScaffoldingTest#aShortTowerTakesTheIdleTowerDown`,
  `#aTowerThatFellIsPickedUpBeforeTheJobIsDone`, `reach/drops/DropWatchTest`.

## Ground a job's walks dug out round the house is filled in cleanup (December 6, #36)

- **What a player does.** A player who tunnels or steps down through the yard to get about fills those holes before
  calling the house done. Every walk a build job sends a body on now reports the cells it broke and what they were
  (`Action.broken()`), and the job watches each walk (`TracedBody`) and collects the holes once the walk settles
  (`Restores`).
- **What goes back.** Only ground: whole blocks that stand on their own, inside the job's box, outside the house, at
  or below the house's ground line. A way a walk cut through a wall or hillside above that line (to a supply chest,
  say) is a passage and stays open, as a player leaves the doorway they cut. Leaves, logs and plants a walk cut
  through stay cut. A hole is filled with the block it was, else with what that block drops (stone comes back as
  cobblestone), else, for natural ground, with fill the crew holds: soil above the ground line, stone below. A built
  block (stone bricks) is never replaced by filler. Holes are ranked bottom first.
- **What cannot go back is named.** With nothing held that fits, the house is still done: the job ends `done`, emits
  `job_unrestored` with each hole and its reason (`not held: minecraft:stone`), and the snapshot carries
  `unrestored`.

## Blocks a walk put down to fell a tree come down again (December 6, #31)

- **What a player does.** A player who piles dirt beside a trunk to reach the top logs takes that dirt back once the
  tree is down. Every walk now reports the blocks it put down (`Action.placed()`, from the navigator's
  `NavOutcome.placed`, whether the walk arrived or not), and `Fell` (shared by gather and the build's tree clearing)
  keeps those within 6 blocks of the tree's logs.
- **How.** Once no log is left, `Fell` breaks the pillar under its feet, then each foothold highest first, walking
  once to each it cannot break from where it stands. Protected cells are never broken. A block placed farther out (a
  bridge on the way to the tree) is a way, not a foothold, and stays.
- **What cannot come down is named.** A foothold the body cannot get at does not fail the fell: the tree is still
  `done`, and `Fell.leftStanding()` names what stayed.
- Tests: `trees/FellTest` (`*Foothold*`, `aBlockAWalkPutDownFarFromTheTreeIsLeftWhereItIs`),
  `trees/FellSightSimTest#logsBehindLeavesAreNeverProbedTheLeafInTheWayIsCutFirst` (the sim walk's two footholds),
  `nav/GoToActionTest`, `body/BodyTypesTest#aWalkReportsTheBlocksItPlacedInOrder`.

## Fixes brought level with the old Python (December 7, #71)

Each Java fix since Nov 28 was compared with the Python it replaced
([migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md)).

- **Scaffolding rides every chest visit (A1).** `Supplies.footholds` and `ScaffoldMoves.load` top each body up to an
  even share of the crew's scaffolding (`SupplyRules.scaffoldShare`, at most 128) once it holds under half, as
  Python's `_scaffold_topup` rode the restock and the scaffolding stage. There is no trip for scaffolding alone. With
  scaffolding in stock, no dirt is fetched for footholds. Tests: `FootholdStockTest`, `SupplyRulesTest`.
- **Surface targets are looked for on the surface (A3).** A body underground looks at its own depth only for a step
  whose every source is underground; trees and animals are looked for round home, and the walk climbs out. Tests:
  `GatherScenariosTest.aBodyUndergroundLooksForTreesOnTheSurface`, `aBodyUndergroundLooksForIronAtItsOwnDepth`.
- **A fall the body survives is a way out (A7).** `WayOut.keeps` refused every stand for an eave stair that capped
  the scaffold column a body had climbed: the only walk down had drops of 3 at most. It now also takes the fall
  `ShutIn` already uses (`dropOut`, at the body's health), as Python's navigator did. Test:
  `WayOutTest.aFallTheBodySurvivesIsAWayOut`.
- **Dead ports deleted (A4, A5).** `SupplyRules.keeping` and `Plan.heldBack` had no production caller.
- **The Python drop pickup and gather loop are deleted (#60, A8).** The Java `DropWatch` already follows each item
  to where it comes to rest, for the build (`Fallen`) and gather (`CollectDrops`). Deleted: `companion_body`
  `collect_drops` / `walk_to_drop`, the Python gather loop (`run_gather`, `_Exec`), `tree_removal.py`,
  `gather_dig.py`, `gather_strip.py`, `gather_fake.py` and their tests.
- **The Python gather planner is deleted (#73).** Gather planning is the mod's `gather_plan` op. Deleted:
  `gather_plan`, `gather_check`, `gather_graph`, `gather_kit`, `gather_stock`, `gather_storage`, `gather_options`,
  `gather_tasks`, `gather_runner` and their tests, and the run config's unused `gather` section. `item_stack` moved to
  `knowledge.py`; the companion's container memory is `companion_places.CompanionPlaces` (containers only; the
  station and dig fields had no reader) until the Java place book (#75).
- **A cell that keeps failing ends the job naming it.** `BuildJobTest.aCellThatAlwaysFailsEndsTheJobNamingIt`. One
  crafting table per crew: `SupplyCasesTest`.

## The Java ops only the old Python used are deleted (December 7, #72)

- **Deleted (S7 of `migration/py_nav_delete_plan.md`).** Body ops `route_policy`, `follow_route`, `follow_step`,
  `follow_gap`, `plan_route`, `cancel_plan`, `planner_request`, `planner_set` and `planner_map`, with the
  `BodyRuntime` planner slots, the bridge-order motor path and the threat reflex that only ran on those routes;
  `PlanSets`, `PlanData`, `PlannerMap`, `LiveTerrain`, `RoutePermissions` and their tests; lab ops `natural_path` and
  `natural_probe`. `goto` is the one walk op; `cancel_route` stays. `RouteMotor`, `StepMotor`, `GapMotor`,
  `RouteReflex` (fight and escape) and both planners stay.
- **Same walks.** The motors now run only the navigator's orders; fight and escape read the cells as the old
  defaults did (doors shut, vines climbable). Live: `mclab qual --fast` 16/16 on the installed mod.

## Named places live in the mod (December 7, #75)

- **Place book.** `PlaceBook` (`mcb-core/companion`) holds home and death per body and shared named places per
  dimension; `ServerBook` saves it to `mcb-places.json` on every change and with the world. The mod files a
  companion's home on its first ready spawn and its death spot on death. Ops `places`, `place_set`, `place_remove`
  (`docs/BODY_ACTION_OPS.md`); `goto {place}` resolves the name in the job and fails `unknown_place` with the known
  names. Tests: `PlaceBookTest`, `GotoJobTest` (place cases), `PlaceOpsTest`, `ServerBookTest`, `test_jobs_client`.
- **Deleted.** `place_graph.py`, `companion_places.py`, the Python station records and their tests
  (`test_place_graph`, `test_waypoints`, `test_world_facts`).

## The Python world memory and the fat body are gone (December 19, #75 slice 4, #77)

- **Deleted (Python).** `spatial_memory`, `spatial_archive`, `section_codec`, `pathing_grid`, `grid_cache`,
  `collision_geometry`, `memory_policy`, `terrain_transport`, `observation_worker`, `interaction_goal`, `body_ops`,
  `body_walk`, `markers` and their tests (plus `tests/maps.py`, `test_awareness_sections`, `test_phase1_companion_policies`).
  Run config schema 3 had no `planner` section and no `show_markers`; the dashboard lost the `Memory` column.
- **In-game markers are back, drawn from Java (Dec 19, branch `migrate/markers-java`).** Run config schema 4 restores
  `run.show_markers` (build default on) and `run-build.py` / `check-scaffold-challenges.py` take `--show-markers`; the
  run folder's `MARKERS` file flips them while a run goes. The harness only sends `natural_markers show` when the file
  appears or goes (`companion_body.MarkerSwitch`, polled by `Bridge.watchers` on every state read). Each body publishes
  its stance and work block as player tags (`BodyMarks`, `BodyHub.publishMarks`, fed by `Navigator.stance()/workBlock()`
  and `LiveBody.workBlock()`); `NaturalRun` draws every player's tags (`NaturalMarks`). Raw bridge ops outside a job do
  not publish marks. Tests: `NavigatorMarksTest`, `BodyMarksTest`, `NaturalMarksTest`, `test_companion_body`,
  `test_run_build`, `test_run_config`.
- **Deleted (Java).** `ServedTerrain`, `TerrainBatch`, `SectionScheduler` and their tests. `/policy` returns the latest
  snapshot and consumes nothing; observations carry `visible_blocks` only; `spawn` no longer reads `terrain_encoding`.
  The `sections` awareness preset stays and samples like `chunk` (near refresh, spine, incremental sweep).
- **Thin body.** `CompanionBody(bridge)`: `observe`, `position` (fresh `/state`, `BodyDied` when dead), `inventory`,
  `food`, `health`, `entities`, `wait_ticks`, `op`, `trial`, `wear`, `log`; `start_session`/`end_session`. Walks are
  `jobs_client.walk` (result `Walk`: `ok`, `reason`, `placed`, `broken`, `boxed_in`, `damage`); world reads are
  `jobs_client.world_states(bridge, box)`; `multi_build.live_standable` reads the start cell live.
- **Check scripts moved to Java ops.** `check-companion-scaffold.py`, `check-companion-vine-escape.py`,
  `check-companion-wading.py`, `check-natural-ops.py`, `check-scaffold-challenges.py` keep their assertions and drive
  `jobs_client`. Offline only: unit and import tests pass; the live runs are the parent's to do.

## Teams and directives live in the mod (December 7, #75 slice 2)

- **Team book.** `TeamBook` (`mcb-core/combat`, a new core unit) holds the teams (members, solo, roles), each team's
  plan, strategy, recent messages and target claims, and each bot's `Directive` (mode, target, ally, position,
  weapon, expiry). In memory only, one per server. Ops `team_set`, `team_clear`, `team_note`, `directive`
  (`TeamOps`) and `GET /teams[?team=|?bot=]` (`docs/BODY_ACTION_OPS.md`). Python reads a snapshot
  (`team_view.TeamsView`). The transitional `team_claim` op was removed in slice 3: the Java attack job writes its
  target into the book itself.
- **Deleted.** `companion_team.py` (the Python team board) and `companion_squad.py` (the squad reflexes and raid
  roles, which return in Java with the fight, slice 3), with their tests and `consumables.mate_heal`.
- **Tests.** `DirectiveTest`, `TeamBookTest` (20 JUnit), `TeamOpsTest` (mod verification), `test_team_view`,
  `test_jobs_client` (team ops), and the fleet, host, coordinator and attack tests on a fake team book.

## Combat, the attack job and the guard live in the mod (December 8, #75 slice 3; merged to main)

- **Combat core** (`mcb-core/combat`): `Weapons`, `Profiles`, `Tactics` (the weapon and per-mob tactic tables),
  `UsePicker` and `Marks` (food and potions in a fight), `Pursuit` (a player foe that runs), `TargetPicker` (with the
  squad directives: focus, split, protect, flank, hold, kite, regroup), `Tally`, `MatchView`. Ported from
  `companion_combat`, `companion_consumables`, `companion_pursuit` and `companion_attack`.
- **Attack job** (`AttackJob`, `mcb-core/companion`, kind `attack`): a mob type, a player, the nearest hostile or a
  whole arena match; heals and buffs mid-fight (`Medic`), stops at the body's health floor outside an arena, claims
  its target in the team book, emits Python's `job_step` fight steps. Registered in the mod with the live arenas.
- **Guard** (`Guard`, `DefensePolicy`, `Burrow`, `Defender`, `GuardLayer`): each tick, before the jobs, the mod
  decides for every ready body (fight, arm from a base chest, regroup, shelter, burrow, walk away, escape) and carries
  it out; a running job lends its body and takes it back (`Job.suspend`), an arena attack stands the guard down.
  Events `defense`, `defense_step`, `defense_end` keep the Python host's shapes with full fight/escape telemetry
  (`FightReport.Details`, `EscapeReport`, `OpOutcome`, death-step flush in `BodyRuntime`/`GuardLayer` before
  `bodyGone`, `#101`). Ops `defense_set` and `defense_stop`; `/state` carries `defense`. A `directive` naming a
  weapon nothing can wield strips `"weapon"` before `Directive.parse` and answers `weapon_dropped: true`.
- **Threats in sight only** (Dec 18, parity #31): the guard weighs a mob only when the bot can see it, the game's
  `hasLineOfSight` rule (`ReachWorld.sees`: a COLLIDER line from the bot's eye to the mob's eye; grass and water hide
  nothing, an unloaded cell hides). A spider in a cave under the floor no longer pulls a gathering bot off its work
  (Python fed the guard sight-filtered `visible_entities`). `defense` events name the `threat` (type, at, distance),
  the `threats` count and the bot's `at`.
- **Tests.** `WeaponsTest`, `TacticsTest`, `ProfilesTest`, `UsePickerTest`, `MarksTest`, `PursuitTest`,
  `TargetPickerTest`, `TallyTest`, `AttackJobTest`, `AttackSimTest` (sim zombies that strike back), `GuardTest`,
  `DefensePolicyTest`, `BurrowTest`, `DefenderTest`, `MedicTest`, `GuardLayerTest`, `TeamOpsTest` (93 checks),
  `BodySurfaceTest`, `OpOutcomeTest` (45 checks), and full `pytest` (2875 passed at `#101`).
- **Known gap (closed offline Dec 18).** A Loyalty trident was never treated as loyal (`Inventory.Stack` carried no
  enchantments), so it was not thrown and recalled as Python did; slice 0 of the combat abilities fixed that (see "Combat
  slice 0" at the end; `docs/migration/FIX_PARITY_MATRIX_2026-12-07.md` A9; `#100` closes with its live trial). `#101` (trial `defense_step` and `job_step` fields) is closed (`a28a74db`).
- **The companion cut-over and Python deletion (3.5b + 3.5c, `6cb1ae1e`, `958c3f2c`, `a28a74db`):** the session sends
  `defense_set` at every spawn and drives the mod's `attack` job and guard; `Host.status().defense` carries
  `{"active": ..., "resting": ...}` and `_stop_guard` relays pending guard events immediately after `defense_stop`.
  The Python guard/attack loops, Python combat modules (`companion_{combat,defense,attack,pursuit,consumables,burrow}.py`
  and tests), `CompanionBody` combat wrappers and `eat_when_needed`, `jobs_client.team_claim`, `/teams?bot=` `claims`,
  and `FakeBridge.crews` are deleted (`Directive` and `AUTO` moved to `companion_session.py`).
- **Live verification (Dec 8, `mcb-body-0.1.0.jar` sha256 `29c0d1c685fdfe4210c5edf4f214cbe3368ea46898e2dadb83f59f13bf45aca7`):**
  `mclab qual --fast` **16/16 PASS** (0 FAIL, 0 UNSURE, no standstills/search caps; `results/battery/20261208T145406Z`);
  `scripts/check-companion-jobs.py` **22/22** (`results/companion/20261208T150902073619Z`);
  `scripts/combat-trial.py --weapons sword+shield,spear,bow --mobs zombie,skeleton,creeper,evoker --repeat 1` on `play`
  **12/12 killed** (100%, `results/companion/trials/20261208T151047Z.json`) with populated `kill_types`
  (`evoker: 1, vex: 2`), `hurt_by`, `raises`/`block_ticks`, `flees`, `lance`, `charge_log`, `health`, and `picks`.

## Dec 2 review follow-ups (#92)

- **World-aware stray expiry (`P13`):** `Drop.ticksLeft` and `DropView.despawnTicks` feed `Strays` (`mcb-core/reach/drops`),
  expiring entries on pickup, chunk despawn, or `min(MAX_LIFETIME (6000), despawnTimer)` across `SimDrops`, `LiveEntities`,
  `LiveWorlds`, and `GatherJob` (`StraysTest`, `ItemEntityTest`, `CancelledCollectionTest`, `LiveObservationTest`).
- **Unified enclosure check (`P19`):** `RoutePlanner.ENCLOSED_BLOCKS` (9) replaces duplicated constants across `Planning`,
  `WalkFlood`, and `Egress.shut` (`PartialRouteTest`, `WalkFloodTest`, `MaroonedOutsideRoomTest`).
- **Tool conservation in builds (`P18`):** `BlockTable.lowestTool` (`BlockTable.foothold` shared with `nav` `Abilities`)
  drives `Tools.breakTool`, `Feller`, `ContainerRun`, and `Delivery` (`BlockTableTest`, `FellerToolTest`).
- **Targeted idle wakes (`P21b`):** `Crew.around()` checks `Deferrals.allAvoided` on the exact `(cell, stand)` pairings hit by
  an idle worker (`IdleAvoidExpiryTest`).
- **Split double-chest invalidation (`P24`):** `CrewStock.split` drops stale reservations on both halves; `ContainerRun.act`
  switches stale `WITHDRAW`s to `PEEK` (`CrewStockTest`, `ScriptedOutcomesTest`).
- **Clean walk cancellation on gather reassign (`P4`/`P4b`):** `Fetch.walking`/`wrapUp`/`wrappedUp` and `ContainerRun.stopIfClean`
  let `ChestTrip` abort clean chest walks without marking `fruitless` (`ReassignWalkTest`, `ScriptedOutcomesTest`).
- **Chest reachability & unconditional shortfalls (`P20`/`P20b`):** Double-chest lid clearing across `BodyOps`, `ChestLids`,
  `ContainerRun`, and `Delivery`; floating-chest pillar stands in `StandSearch` (`Spots.stands` 4-arg, `Ends.reach`);
  `FootholdGrab` harvesting nearby dirt/cobble when empty-handed hits `unreachable`/`no_spot`; `Peek` (`SupplyLedger.peek`)
  replacing raw `WalkThenAct` in `Worker.survey` (preserving `Action.OTHERS_CELLS` waits); and unconditional `job_shortfall`
  reporting alongside `job_chest_unreachable` (`StandSearchTest`, `ChestLidsAndFootholdGrabTest`, `ChestReachTest`, `OwnedWalksTest`).

## Underwater swimming, diving, and submerged chest looting (December 9)

- **3D diving & oxygen budgeting (`:route`):** `Breath`, `RouteGeometry` (`submergedStance`, `diveSafe`,
  `airEscapeTicks`, `surfacePath`), depth-aware `RouteMotor.drowning` and 3D `dive` steering, and `RoutePlanner`
  underwater move expansion, 2-slot Pareto frontier, `airShortfall()` / `diveTooDeep()`, and breathable-only
  `partial()` (`DivePlanningTest`).
- **Swimmable stands & wet escape (`:reach`):** `ReachWorld.swimmable`, `Stand.UNDERWATER` (+15 cost), `StandSearch`
  submerged `USE`/`BREAK` stands, and `WalkFlood` wet-only `swimMoves` (`ReachWorldTest`, `StandSearchTest`,
  `WalkFloodTest`).
- **Pre-dive refill, mid-dive abort & underwater settlement (`:nav`):** `Condition` 9-arg `Breath.Body` overload,
  `Breathing` (`BREATHE` phase, `plannedAir` check, surface refill, `too_deep_to_dive` / `no_air`), `Following` mid-dive
  abort, `Planning`, and `Arrival` underwater settlement (`ArrivalTest`, `NavigatorDiveTest`).
- **Sim & chest supply underwater (`:sim`, `:supply`, `:building`):** `SimBody` / `BodyHealth` vanilla air refill,
  `breath_of_the_nautilus` pause, `oxygenBonus` scaling, and `SimMotors` / `SimReasons.DROWNING` (`SimVitalsTest`);
  `ChestLids` ignoring liquid blocks and `ContainerRun` handling `too_deep_to_dive` and `drowning` retries
  (`ChestLidsAndFootholdGrabTest`); end-to-end submerged/shipwreck/trench chest tests (`UnderwaterChestTest`).
- **Live Fabric bridge parity (`mcb-body`):** `LiveSense.breathBody`, depth-aware `BodyRuntime` drowning checks,
  `BodyHub.owns`, and Carpet `goDownInWater` downward impulse in `ActionPackTraceMixin` (`BodyRuntimeTreadTest`,
  `RouteMotorTest`).

## The nine faults of house-large run `20261212T161806024778Z` (December 15)

The one-bot run died at tick 45701 after 9.9 minutes of empty chest trips and 3:40 standing at a furnace. All nine
faults are fixed, covered offline, and verified live on the 1/2/3-bot `house-large` qualification series below. The
Python comparison for each is in [FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md).

- **Eats when hurt (#1):** `Hunger.due` eats below full health while food < 18 (`HungerTest`, `SupplyCasesTest`
  `aHurtBuilderEatsAndHeals`).
- **No sideways drops onto scaffolding (#2):** scaffolding is priced as a landing, drops through its plate are
  refused, and `RouteMotor` checks every drop over 1 block (`RouteGeometryTest`, `RoutePlannerTest`, `RouteMotorTest`).
- **Chests and missed stands (#3):** chests are re-read together on an interval that doubles to 1,600 ticks
  (`SupplyCasesTest` `chestsThatStayEmptyAreLookedIntoLessAndLessOftenAndTogether`,
  `aRefillLongAfterTheChestsRanOutIsStillFound`: the other builder takes the cells of a body out gathering, which is
  called back once the refill covers what it went for); repeated avoids double and the 2nd repeat fails the cell
  `missed_stand` (`DeferralsTest`, `FailedWalkTest` `aCellMissedFromTheSameStandsAgainIsSetAsideAsMissed`);
  `Batch` prefers sound place stands (`BatchTest`); restock runs while avoids are live (`BuildHandoffTest`
  `aBuilderShortOfMaterialGetsItWhileSomeStandIsStillBeingAvoided`).
- **Gather setup (#4):** delivery chest only when delivering, no mining kit for a build errand, crew-shared
  stations, chest stock priced in the gather plan (`:gather`, `:supply` tests).
- **Smelting while building (#5):** crew furnaces on `CrewStock`, `SmeltPlan`/`StartSmelt`/`FinishSmelt`, and the
  build's `Smelting` component; furnaces are guarded, listed in the snapshot and checkpoint, and handed from
  `until_structure` to `details` (`BuildSmeltingTest`: glass cooks while the wall goes up, a batch split over two
  furnaces, three builders load once, the details phase collects what structure started; `ServerJobsTest`
  `furnaces` payload; `test_build_lab.py`, `test_build_checkpoint.py`, `test_run_build.py`).
- **Detail towers survive cleanup (#6):** `CleanupTasks.indoorStrays` prunes cleared strays and skips tower-owned
  cells (`CleanupTasksTest`).
- **Drowned tree bases (#7):** `Fell` tries a tree base once and only when it is dry (`FellTest`).
- **Seagrass is not a leak (#8):** only blocks that were dry are plugged; logs and planks are never spent as plugs
  (`LeakPlug`, `BodyRuntime`).
- **Wall signs and banners (#9):** they face the clicked side (`ClickRules`, `ReachCheckPlaceTest`,
  `GoldenRunSpotsTest`).

## Multi-bot `house-large` qualification and standstill elimination (December 15–17)

Live 2-bot and 3-bot `house-large` (`--supply --seed 31415926`) runs uncovered and drove fixes for 16 additional
coordination, navigation, crafting, cleanup, and telemetry defects ([FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md)
"Dec 15: the faults of the 2-bot `house-large` details run", #10 and #1–#25):

- **Body AABB occupancy & vacate (#10):** `BuildContext.occupied` / `Crew.bodyIn` and `Scout.vacate` use the 0.6 x 1.8
  body box (with 0.005 margin) instead of the feet cell alone; `Worker` wakes idle teammates when cells overlapped by a
  body's box change (`VacateEdgeClipTest`).
- **Crew furnace craft, reserve & cooking waits (Dec 15 #1–#4):** `Crafting.spareCarried` and uncapped non-share
  crafting fetches craft/reuse crew furnaces (`StartSmelt`), `SmeltPlan.craftingReserve` keeps furnace cobblestone out
  of `SITE` pond fill, `Smelting.cookingFor` / `Supplies.cooked` prevent premature restock while teammates smelt toward
  needed lanterns, and `BreakRules` keeps deferred scaffolds in sealed-air checks (`PlaceRulesTest`).
- **Door coordination, sound towers & abandoned cleanup (Dec 15 #5–#10):** live door rereads (`Worker.edit`),
  `Crew.doorwayBusy`, `BuildJob.onlyHandDoors` (`DoorPingPongTest`), sound tower ranking & first-miss `no_stance`
  (`WorkReachTest`, `SoundStandTest`), `ScaffoldPlans.abandon` (`AbandonedCleanupTest`), and `Scout.Idle.shareDone` /
  `BuildJob.reportShareDone` (`idle_gaps.py` exempted `job_wait reason=share_done`).
- **1x1 shaft anti-bounce & budget planning (#11–#13):** `RouteMotor.climb` gap progress toward target,
  `RoutePlanner.potentialStances` scaffolding top stands, `Following.replanAfter` `clearedScaffoldShaft` (`deadEnd`
  keeping `BODY_IN_WAY`), `StepMotor` downward settling; `!w.later()` `DETAILS` filtering on chest re-peeks and
  `share_done`, free-slot/craft-slot budgeting (`Supplies.fits`, `Worker.load(..., SPARE_SLOTS)`, `TripPlan.next`),
  and exact 4-arg `Body.craft(recipe, times, table, uses)` per-ingredient budgets (`ActionLogic.chooseCraftItems`).
- **Towers, idle gap analysis & movement/raycast polish (#14–#20):** `Towers.highTowerCells` + `ScaffoldPlans.changed`
  `towered` invalidation; `idle_gaps.py` peer `job_ended` & sibling `bot-*` work signs (`test_idle_gaps.py`);
  `RouteMotor` trapdoor diagonal overshoot removal & single-`bend` per-step guard; `Worker.startPickUp` / detour
  `reached` clearing & `movedFrom` guard; `StrikeSlot` unholding scaffolding before `BreakTask`/`BodyBuild.use`/
  `BodyContainer.run` raycasts; and `Planning.deadEnd` `touchedOthers` skipping spurious 10,000-node probes.
- **Landing watchdog, active-walk protection, overhead site towers & cleanup convergence (#21–#25):**
  `StepMotor`/`StepDriver` post-edit `deadTicks` + `native_pillar_landing_changed`; `Crew.walkScaffolds`/`scaffoldBusy`
  protecting teammate-used scaffolding; `SiteTasks.stancelessBreaks` + `ScaffoldPlans.Kind.CLEAR` overhead site
  clearing + cleanup (`Phase.SITE`); decoupling `reportShareDone` from background `DETAILS` cooking; skipping settled
  unstandable drops in `Fallen.open` & clearing resolved needs in `SupplyLedger.setNeed`; and Fix 25 (`Worker.decide`
  `more` ignoring deferred/guarded cells, `ScaffoldPlans.changed` removing dead `ways`, `Scout.unreached` checking
  `heldByOther(Scout.cover)` and peer `markPeerReached` before global `no_stance`, plus bounded `MAX_TOWER_RETRIES = 2`
  via `ScaffoldPlans.retryFallen` / `BuildJob.raiseAgain`; `RoofCleanupTest`, `ScaffoldingTest`).
- **Live verification on Fix 25 (`mcb-body-0.1.0.jar`, `source_hash: 7a46cf65d810bfef95b6758127dffb983fee440cb231aedd0e4babf082e3d940`):**
  - `mclab qual --fast`: **16 PASS, 0 FAIL, 0 UNSURE** (`standstill: NONE`, `search cap: NONE`).
  - `house-large` (`--supply --seed 31415926`, `idle_gaps.py` + `events.sqlite3` fault scan):
    - **1-bot** (`20261215T162148945462Z`): **3/3 PASS**, `1227/1227`, `0` wrong/missing, `0` violations,
      `job_s: 1484.16 s` (`site: 447.53 s / 8947t`, `structure: 516.00 s / 10315t`, `details: 520.62 s / 10407t`).
    - **2-bot** (`20261217T234811387894Z`): **3/3 PASS**, `1227/1227`, `0` wrong/missing/scaffolds/leftover,
      `final_diff: {breaks: 0, places: 0, unknown: 0}`, `"built"` at tick `19636`, `0` violations on both bots,
      `0` fault signals (`search_cap`, `body_died`, `craft_failed`, `native_step_deadline`, `job_leftover`,
      `job_worker_stalled`), `job_s: 983.50 s` (**1.51×** vs 1-bot; `site: 304.92 s / 6096t` [**1.47×**],
      `structure: 312.53 s / 6247t` [**1.65×**], `details: 366.05 s / 7320t` [**1.42×**]).
    - **3-bot** (`20261217T233231740225Z`): **3/3 PASS**, `1227/1227`, `0` wrong/missing/scaffolds/leftover,
      `final_diff: {breaks: 0, places: 0, unknown: 0}`, `"built"` at tick `15638`, `0` violations on all 3 bots,
      `0` fault signals on all 3 bots, `job_s: 793.16 s` (**1.87×** vs 1-bot; `site: 225.83 s / 4517t` [**1.98×**],
      `structure: 275.48 s / 5462t` [**1.87×**], `details: 291.84 s / 5836t` [**1.78×**]).

## A block change near a route is checked, not replanned on sight (December 17)

Next-sprint item 1, corridor-scoped `world_changed`
([FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md) #26). A block change near the route ahead used to cancel
the walk and plan it again (`18 → 98 → 181` `world_changed` stops over 1/2/3 bots). Now `Following.changedAhead` asks
`RouteFeed.stale` which route edges the change touches, from where the body is, and re-reads each with
`RoutePlanner.holds(from, to)`, the planner's own move generation from one node with no edit in front of it. The route
is kept (`route_change kept=true why=holds`) unless the change freed a given-up edge or stand (`freed`), touches a step
that is an edit or lies past an edit still to make (`edit`), breaks a plain step (`edge`), touches no edge (`node`), or
the walk has no plan input (`unplanned`). `EdgeMemory.lift` and `Ends.lift` now report whether they freed anything.
Tests: `RouteEdgeHoldsTest`, `RouteFeedTest`, `NavigatorReplanTest`, `NavigatorEditTest`.

## Walks say why they were made, and a swept stop says where it failed (December 17)

Next-sprint items 1 (walk-purpose telemetry) and 2 (water-edge swept stops, diagnosis first). Every walk is made under
`WalkRules` that carry a `purpose` (`WalkPurpose`: `build`, `escape`, `pickup`, `chest`, `craft`, `smelt`, `station`,
`fell`, `gather`, `attack`, `defend`, `feed`, `discard`, `explore`, `goto`, `follow`), and the navigator adds it to
every event of that walk, so a run's walk time can be split by why the bot walked. When the route motor refuses a
step on its swept-box check (`route_swept_geometry_unknown_or_unsafe`) it records which check refused it (`site`:
`walk`, `bend_hold`, `bend_leg`, `dive`, `swim`, `recentre`), the step's ends, and the body's position, velocity,
ground and water state; `native_route_finished` logs it as `detail`. Any other stop, and every new order, carries
none. The mod (`MotorOrders`) and the simulator (`SimMotors`) pass it through `MotorStatus.detail`. Tests:
`RouteMotorStopDetailTest`, `NavigatorReplanTest`, `SimMotorsTest`, `MotorOrdersTest`, `WalkRulesTest`,
`NavigatorWalkTest`, `BuildJobTest`, `FellTest`.

## Wading is walked, not dived (December 18)

Next-sprint item 2. A stance with water at the feet, a standable floor under it and air at the head is wading
(`RouteMotor.Geometry.wading`, `RouteGeometry.wading`). The route motor walks any edge between a bank and a wading
stance, or between two wading stances, as a player wades; it dives (3D swim, the dive sweep) only when an end of the
edge has its head under water, and recentres in 3D only there. Before, every bank ↔ wading step was taken as a dive and
the dive sweep refused the bank block, which made 148 of the 151 swept stops in the 1-bot `house-large` run
`20261218T031832897825Z`. Tests: `RouteMotorWadingTest` (down into wading water, up out of it onto the bank, a round
trip with no swept stop, and a step from wading down into deep water still dives).

## A body on a slab roof walks off; no scaffold wall along the ridge (December 18)

In the 1-bot `house-large` run `20261218T031832897825Z` the body stood on the roof ridge (full blocks at y 77) with
bottom slabs on both sides. The reach walk flood (`WalkFlood`) only walked floors topped at a cell bottom, so it could
not step down onto a slab and `WayOut.marooned` called the body shut in, while `Egress.climb` accepted a one-block
scaffold column by geometry alone. Each column went up, freed nothing in the reach model and was dropped, and the next
went up beside it: 36 scaffolds along the ridge, 15 leftovers and about 1,000 s of cleanup, and the run failed in
details. Now the flood walks partial-height floors (slab, path, carpet) with at most a one-block rise
(`ReachWorld.walkable` / `floor`, `RouteGeometry.floorIn`), and a column is raised only when the reach walk with the
column placed finds a way out (`Egress.frees`). Tests: `WalkFloodTest` (off a ridge down the slabs beside it and back
up, a rise of at most a block, no stance on a slab with no head room) and `EgressTest.aColumnIsOnlyOneTheBodyWalksOutFrom`.
Parity matrix #28.

## A body skips cells a standing teammate does before its walk arrives (December 18)

In multi-bot builds a body walked to a stand whose cells a teammate standing right there took first, and
`Worker.walkPointless` cancelled the walk under it (bench: site_3 8, structure_3 10 cancelled walks). When `Scout`
ranks stands it now drops the cells a standing teammate will do before the walk arrives (`Scout.peersTake`): the
teammate's own cells (its share or unpaid help) only when its other work there takes less time than this body's walk
(places 1 tick, breaks their mining time plus 6; walk time is route cost / 0.21 blocks a tick), and cells it would
trade for only when it has no work of its own left anywhere, since it walks to that first. The first attempt dropped
every cell a standing teammate could reach and left dense walls to one body (structure_2 +17%, structure_3 +28%).
Bench ticks / cancelled walks: site_3 793/8 → 803/5, structure_3 4360/10 → 4350/5, details_cleanup_3 3376/21 →
2804/9, the rest level. Tests: `PeerInPlaceTest`. Parity matrix #30.
## One owner per body: the hub agenda, give and take stops (December 18, slice 1)

- **What a player does.** A player asked for food or blocks finishes the block in hand, walks over or waits, throws
  the stack, and goes back to what they were doing, deciding afresh. Nobody else grabs the stack off the ground.
- **What the code does.** `JobHub` gives every body a `HubAgenda` (`mcb-core/base`, `job/`), ticked before the jobs.
  A job's worker is its `Route` (`Job.route(bodyId)`; `Worker` in build and `GatherWorker` in gather): it reports
  `pause()` (BUSY, BREAK, IDLE), gives the body up in `yieldBody`, gives back claims it alone held in `letGo`, and
  decides afresh in `rejoin`. A plain walk is a break (`atBreak`, A1); placing, breaking, climbing and laying a
  foothold are not. Other code posts a `StopRequest` (`give`, `take`, urgency NOW, AT_BREAK, WHEN_IDLE; stops of at
  most `BodyAgenda.SHORT_TICKS` = 600 keep the claims). The job holds a guarded `Body` view (`GuardedBody`): while a stop
  holds the body its actions fail `body_on_stop`. `GiveStop` and `TakeStop` meet on a `HandoffRendezvous` (food at
  the giver, materials at a working receiver) and reserve the thrown drop for the receiver (`Handoffs`,
  `DropView.withReserved`: build `Fallen`, site drops, gather and strays never see it). `TeammateFood.bring` posts the
  `give` stop; the inline `TeammateFood.Ask` protocol is gone. Events: `stop_requested`, `stop_started`, `stop_ended`,
  `stop_starved`, `body_on_stop`. Preemption is never a failure (A2).
- **One driver at a time.** The guard holds the agenda while it defends (`JobHub.suspend`, or `guardHolds` for an idle
  body): the running stop ends `preempted:guard` and none starts until the defence ends. A job that breaks, or a
  body that leaves a job that cannot tidy up, does not cancel an action a stop owns. A body that leaves the server
  leaves its agenda (`JobHub.depart`). The agenda reads a route's `pause()` and `guarded()` through the same crash
  guard as its other calls, so a throwing route ends its own job and the other agendas still tick. Once something is
  thrown, the food hand-off ends only when the take has every item; the give then ends DONE on its own.
- **Tests.** `BodyAgendaTest`, `GiveTakeStopTest`, `RendezvousTest`, `HandoffsTest`, `JobHubHandoffTest`, `JobHubAgendaTest`, `JobHubDepartTest`, `DelegatingRouteTest`, `GuardedBodyTest`, `RouteTest`, `TeammateFoodTest` (base); `BuildRouteTest`;
  `GatherRouteTest`, `FoodTripStopTest` (gather); `GuardLayerTest` (companion); `HandoffSimTest` (reach, on simulator bodies: nothing thrown stays lying, no `body_conflict`).
  Parity matrix #32. Meals, pickups and the guard move onto the agenda in later slices.

## No walk foothold in air the house seals in (December 18)

- **What a player does.** A player crossing a half-built roof does not drop a dirt block into the attic gap under the
  ridge: once the gables go up it is shut in for good.
- **What the code does.** `Crew.walkRules` protects the template's sealed air (`SealedAir.of`, worked out once): air
  with no path through passable template cells to the outside, such as a 1-high channel under a roof ridge. Leaves
  grown into it are still cut, and the site still clears natural blocks out of it (it is not in `reserved`). Job
  scaffolds already kept out of it (`PlaceRules`); walks did not, so 3-bot `house-large` `20261218T163307282653Z`
  left a walk's scaffold at (-11, 75, 63) that no stance could reach once the channel ends closed.
- **Tests.** `BuildWalkRulesTest.noFootholdGoesInAirTheHouseSealsIn`, `leavesGrownIntoSealedAirAreCutLikeAnyLeaves`.
  Parity matrix #33 (Python's `build_air`, `9b37a088^` `companion_jobs.py:944`).

## One restock visit takes the finished and the crafted (December 18)

- **The fault.** 3-bot `house-large` `20261218T181149967756Z`: bot 1 spent 878 ticks on 14 `chest` walks in the
  details job, each moving 1-2 items. `Supplies.load` asked the ledger for what the chests could pay as finished goods
  (`Assignment.load`) and worked out the crafted blocks (cells nobody could pay, only the table could make) only when
  that was empty, so the crafting inputs came on a second trip after the first was spent. The crafted want had no slot
  bound either.
- **What the code does.** One visit takes the whole bill the remaining claimed or likely work needs: the finished goods
  and, on top of them, the crafted cells, grouped by cost, as many of each as the pool can still make
  (`SupplyLedger.cannotGet`) and the free slots hold (`Supplies.fits`; the first cell is always taken). `Fetch` and
  `Crafting` then take the raw inputs in the same walk. `share`, claims and ledgers are untouched, so a teammate's
  carried items and reservations still cap what one body takes.
- **Bench.** `PhaseAccountTest` ticks are unchanged (site 1633/990/803, structure 9754/5551/4350, details
  6561/4486/4060, details_cleanup_2 3661, details_cleanup_3 2804): it stocks finished goods, so it models the chest
  trips (`fetches=N mean=T ticks`) but not crafting-ingredient trips.
- **Tests.** `RestockVisitTest.theFinishedAndTheCraftedComeInOneVisit`, `twoBodiesShareTheOneVisitEachWithoutHoarding`.
  Parity matrix #35 (Python's `build_job.refill` / `phase_left`, `9b37a088^` `companion_jobs.py`).
## A pond is filled in an order that does not move under the bodies (December 18)

- **What a player does.** A player fills a pond rim first and works inward; filling a block never makes the next
  block they were walking to stop being placeable.
- **What the code does.** `SiteTasks.fills` offers the rim of a hole before its inside. The ring is the order of
  release, not a filter: once a hole's inside has been offered (`SiteTasks.released`) the rim does not hold those
  columns back again, so a rim top that opens later is one more ready cell and a placement only ever adds cells to
  the pool. The old gate (`ring == holeFloor`) recomputed the floor from the columns still to fill every tick: a
  placement beside the rim opened a rim top and the floor fell to 1 (inside gone from the pool), then the placed rim
  tops split the hole, the stranded top became its own hole and the floor rose to 2 (inside back), so bodies walked
  for cells that had left the pool and `Worker.walkPointless` cancelled the walks. Python worked its `_rings` out once
  per sweep and used them only to rank the cells in reach.
- **Evidence.** Live stage `house-large-live_site_pond`, 3 bodies: cancelled walks 21 → 3, ticks about 2120 → 1780,
  cells that left the pool unfilled many → 0. The 3 cancels left are single-cell break walks, not the pool. Phase
  bench (`PhaseAccountTest`): site 1633/946/786 (3 bodies were 803 before the pond change, 852 with it), structure
  9754/5551/4350, details 6561/4486/4060, details_cleanup 4982/3661/2804. The 852 was not the fill order (the fills
  end at tick 667 both ways) but `Regions`: five leaves at x=-20 were one body's, five cells from it, when its share
  fell under `LITTLE` and the ground was cut again; the cut gave them to the body with most work in that slab and the
  first body a part 15 cells off, so they waited until all three were done in the east and each walked 46 ticks
  back. Now (`Regions.finishing`, `FINISH_NEAR` 8, site phase only) the cells of a body with little left that lie
  within 8 columns of it stay its own and are left out of the cut: it finishes what is beside it, then goes on to its
  new part, as a player does. `SiteBenchTest` (3 bodies in under half the 1-body ticks, 816) passes at 786, bound unchanged.
- **Tests.** `PondOrderTest`, `SiteWalkChurnTest`, `RegionsTest` (building). Parity matrix #34.
## Idle bodies take a share of what a teammate carries (December 18)

- **What a player does.** On a build where one player holds the stacks for the rest of the wall and the others stand
  about, the idle ones ask for a stack and place it, as long as that finishes the wall sooner than the one with the
  stacks working alone. They do not ask for two blocks, and nobody hands a stack back.
- **What the code does.** `Shares` (`Scout.Share`, `Worker`): a body with nothing to place asks the body with the
  longest queue for part of what it carries. The queue is levelled over the bodies that will share
  (`level = (Q + Σ others) / (m + 1)`), the receiver takes the cells nearest to it, and the plan is taken only when
  `m × (walk + HANDOFF_TICKS) + kept × pace` ends the job sooner than `Q × pace` by at least
  `max(HANDOFF_TICKS, WORTH × Q × pace)` (100 ticks, 25 %; pace is each body's measured ticks a cell,
  `WorkerStats.ticksPerCell`, 15 before it has measured). The hand-off is a `give` stop on the carrier's agenda and a
  `take` stop on the receiver's (body agenda slice 1; event `job_share`). Cells on their way count for both bodies, so
  the next body to ask takes its own share. A hand-off that fails twice for the same reason is not tried again between
  the pair until the giver has placed more, and a stack that was thrown and not taken is put on the crew's drop watch
  (`Fallen.lying`) so the build picks it up. The fixed `GIVE_WORTH` of 24 cells and the strict `Assignment.broke` rule
  are gone; `Supplies.gift` is only the chest handover. This closed the 3-bot `house-large` tail of
  `20261218T182437780023Z` (2,865 ticks, bot 1 placing 85 cells and walking 2,291 ticks while bots 2 and 3 stood in
  `share_done`).
- **Hand-off cost, measured** in the details phase: the giver's stop took 48-164 ticks, about 130 on average with the
  receiver walking to meet.
- **Bench** (`:building:bench`, `PhaseAccountTest`). Default world, which refuses throws (every hand-off fails
  `not_simulated` and is given up after two): site 1633/990/803, structure 9754/5551/4350, details_cleanup_2/3 3661/2804
  (all equal to base), details 6561/4142/4010 (base 6561/4486/4060), no_pots 6496/3991/3248. Entity-drop world
  (`MCB_BENCH_DROPS=entities`, `StageBench.yard`), ticks base → new: details_3 3439 → 3203, no_pots_2 3761 → 3507,
  details_2 3968 → 4005, site_4 613 → 640 (a 3-cell share); all others equal. The benches stock their
  stages from chests, so they rarely show the live "one body carries it all" tail; that tail is `ShareTailTest`
  (3 bodies, one carrying 49 cells: the crew ends in 1119 ticks against 1631 for the carrier alone).
- **Tests.** `SharesTest` (the rule: thirds for two idle bodies, nearest cells, short queue kept, slow carriers shared
  sooner, levelling, pending hand-offs, no ping-pong), `ShareTailTest`, `AssignmentTest`, `SupplyCasesTest`,
  `BuildSmeltingTest`. Parity matrix #36 (Python shared stock through chests only; no body-to-body share).
- **A hand-off pays for itself (December 18, parity matrix #42).** The first version credited every plan with the whole
  crew's gain: in 3-bot `house-large` `20261218T231124247999Z` a share of one cell with 41 of the same item already in the
  receiver's bag was posted with `gain` 234. The plan is still chosen by the crew's gain (`Plan.crew`, same 25 % bar), but
  is posted only when its own cells save the carrier at least `HANDOFF_TICKS` net of the walk and the hand-off
  (`Plan.gain`, what `job_share` reports; `crew_gain` beside it), and cells whose items the receiver holds beyond its own
  (`Assignment.spare`) are not thrown: the receiver does them as any idle body does another's (`Supplies.canTrade`). Bench
  identical (its world refuses throws); `ShareTailTest` 1154 ticks both ways. Tests: `SharesTest`, `AssignmentTest`.
- **The third body gets a share (December 18, parity matrix #44).** In `ShareTailTest` (3 bodies, `a` carries 49 cells)
  `c` placed 0 and `b` 22. Two causes, both in the numbers `Shares.ask` plans with: the carrier's tail was priced at its
  measured pace (9–20 ticks/cell early, while the true pace of a scattered tail is about 43), so the three-way plan
  looked worth nothing and `b` took half; and `pending()` counted a hand-off against both sides until both stops ended,
  although the throw had already emptied the giver's bag and the pickup filled the receiver's, so `c` saw `b` as a
  carrier of 43 and asked it for cells it had just been handed. Now the pace is the larger of the measured one and the
  tour walk of the queue (`Shares.pace`), and a side's pending change ends when its bag shows the cells
  (`Shares.Flight`). `ShareTailTest`: a 27 / b 22 / c 0, 1154 ticks → a 18 / b 16 / c 15, 879 ticks (alone 1631). Bench
  identical (1-bot 1633/9754/6561/4982/6496, 2-bot 946/5551/4142/3661/3991, 3-bot 786/4350/4010/2804/3248: site, structure,
  details, details_cleanup, no_pots). Tests: `ShareTailTest`, `SharesTest`.

## Why a body waits is in the log (December 18)

- **What was missing.** A build body's idle reason (`no_stand_or_items`, `waiting_for_stock`, `nothing_ready`,
  `shut_in`, ...) lived only in its stats. In 2-bot `house-large` `20261218T185506533489Z` bot 1 sat 150 ticks with the
  last three cells set aside as `no_stance` and the log could not say why it did not leave or what it waited on.
- **What the code does.** `Worker.waiting` emits `job_idle` (`body`, `why`, `cells` left in the plan, `deferred` cells,
  `marooned`) through `IdleNote`: once per change of any of those, and again after the body worked. It is a `live`-level
  detail event (`mclab.log_level.DETAIL_EVENTS`, `docs/LOGGING_LEVELS.md`): raise a bot with the `log_level` tool or
  `log: "lab"` on the job to see it.
- **Why that body idled at 14558 (fixed the same day).** The tower for cells no stance reaches was planned at the end of
  `Scout.next`, after the body's trip for stock; only the body holding the scaffolding can plan it, and it was away on a
  chest and craft errand, so the other body waited for the 400-tick deferral lapse (`raiseAgain` runs only when every
  body is idle) and then took its `ShutIn` escape. When no other work is ready, `Scout.next` now calls
  `ScaffoldMoves.plan(look, inv, true)` before the stock trip: the holder raises the tower when it next decides, for the
  cells a body of the crew carries the item for, and makes no opening. Called while other work is ready it cost the
  structure and cleanup benches (the trip is for that work, and a floor may reach those cells), so it waits for the
  plan to run dry, as Python's `_tower` did.
- **Tests.** `IdleNoteTest`, `JobIdleEventTest`, `IdleStancelessTest` (the holder plans the tower the tick it decides
  with the cell stanceless and planks waiting in a chest; without the early call it planned 305 ticks later). The
  `PhaseAccountTest` bench is unchanged against its baselines. Parity matrix #37.

## A body with no way out but through a teammate asks the teammate to move (December 18)

- **What went wrong.** `IdleStancelessTest.theCrewFinishesThePillar` ended RUNNING with 6 pillar planks missing (leave-one-out
  at the batch tip: with `Shares.ask` bypassed the test passes, so the share commit exposed it). Body 1 (holding the
  planks) stood on top of a one-wide scaffold column at `(-2,73,0)`. Body 0 had planned the next scaffold for exactly
  that cell. At tick 1657 idle body 0 asked body 1 for a share (`job_share cells=3`); its `take` stop walked it up the
  column to `(-2,71,0)`, and the sim's drop mode refuses the throw (`not_simulated`), so both stops failed. Body 0 was
  left in the column under body 1. Body 1's `Scout.vacate` found every way down blocked by body 0's feet and head
  (`Crew.taken`) and returned nothing without telling anyone; body 0 cannot place into a cell body 1 occupies. Both
  idled `waiting_for_body` from tick 1740 to the end.
- **What a player does.** Says "move" to the one in the way. The code already had that for walks (`Crew.want`,
  `wantedByOthers`, read by `Scout.vacate`), but `vacate` only used it for the cell a body had to leave, not for a body
  that had to leave and could not.
- **What the code does.** When `vacate` has no route out, `askToStepAside` finds the way out as if teammates were not
  there, takes the teammates on it (`Crew.bodiesOn`: any body whose feet or head lies on the route, asked by its feet,
  which is what `vacate` tests) and wants those cells. The teammate steps off, the body leaves, and the scaffold is
  placed. This is general: a successful live share leaves the receiver in the same column. Shares are not forbidden and
  the sim's drop mode is unchanged.
- **Tests.** `IdleStancelessTest.aBodyInTheColumnBelowStepsAsideForOneOnTopOfTheTower` (fails without the call, passes
  with it; it also makes `theCrewFinishesThePillar` pass). Parity matrix #38.

## A hand-off is sized against the receiver's real bag, and a full receiver throws junk to take it (December 18)

- **What went wrong.** 3-bot `house-large` `20261218T232742729399Z`, tick 7062: a `job_share` gave bot-2 40 cells' items
  (six kinds). Its bag had 32 of 36 slots used, mostly junk, 4 free slots for 4 new kinds, and two stray pickups then
  filled it. The owed oak stairs lay 0.36 blocks from its feet and both stops ended `no_pickup` after about 27 s. The share
  was sized by `Supplies.canTake`, which counted only the kept stock plus fragmentation, so junk counted as free. That is
  right for a chest trip (junk is stowed first) and wrong for a hand-off (there is no chest).
- **What a player does.** Looks at the bag before agreeing to take a load, and with the bag full and the thing on the
  ground at their feet, drops a junk stack and picks the thing up.
- **What the code does.** `Supplies.canHold(body, items)` sizes a hand-off by everything the receiver holds now plus what it
  is given, within `INVENTORY_SLOTS - SPARE_SLOTS` (`canTake` is gone; `Scout` asks `canHold`). `TakeStop` takes an optional
  `Spare` (the job's knowledge of junk, `Shares` passes `Supplies.junk` and a callback). At the stack, `RoomMaker` checks
  that the owed count fits the free slots and partial stacks; if not it throws the junk stack that costs the fewest items,
  at least 4 blocks from the owed one, never an owed item, and waits for the pickup. No junk gives `no_room`; a throw that
  fails twice ends with its reason. `TakeStop` stays a thin shell (the decision about what is junk stays with the job).
  `Fallen.discard` (on `crew.fallen` and `crew.siteDrops`) leaves the thrown kind within 3 blocks of the toss for
  `DropWatch.APPEAR_TICKS`, so the build never claims it back as a site drop.
- **Tests.** `TakeStopRoomTest` (full bag throws the cheapest junk and ends DONE, far from the stack, partial stacks,
  nothing thrown with room, `no_room`, owed never thrown, two failed throws, no `Spare`), `HandoffRoomTest` (`canHold`
  slot arithmetic, `Shares.plan` trimmed to what fits, `Fallen.discard` keeps thrown junk from `claim`, a legitimate drop is
  still claimed, the leave lapses). Parity matrix #43.
- **The food hand-off makes room the same way.** `TeammateFood` takes a required `Spare`, so a hungry body with a full bag
  throws its cheapest junk stack to take the bread (before: the stack lay at its feet until `no_pickup`). The job says what
  is junk: the build passes `Crew.handoffSpare()` (`Supplies.junk`, never food or a tool, with `Fallen.discard`; `Shares`
  uses the same one), gather passes `Deliveries.unwanted(plan.steps())`, its throw-away rule (what came in unwanted since
  the job began, never what the body brought along). No junk gives `no_room`. Tests `TeammateFoodTest`, `HandoffRoomTest`,
  `GatherScenariosTest`. Parity matrix #45.

## Combat slice 0: enchantments on the bag, the Loyalty trident thrown (December 18)

- **What a player does.** A player with a Loyalty trident throws it from range at what keeps away (a skeleton across a
  ravine, a pillager) and swings the sword at what closes in while it flies home; one without Loyalty is never thrown.
- **What the code does.** `Inventory.Stack` carries `enchantments` (registry id to level, immutable, empty when absent,
  `level(id)`); the mod writes them in the observation's inventory rows and, since `LiveBody.inventory` reads the player
  directly, `BodyEnchantments.describe` adds the same `enchantments` to the rows `LiveBody.stack` turns into stacks (one
  helper for both, `CarpetBodyAdapter.observe` included). `Tactics.loyal(Inventory)` reads a carried trident's Loyalty
  (the duplicate `Tactics.Stack` is gone). `AttackJob` (the directive weapon, the named weapon, the ordered tactic, the
  kiting check) and `GuardLayer` (its threat read and both `Guard.Situation`s) pass the real flag instead of `false`;
  `Defender` carries out the guard's action, so it needed none.
- **Tests.** `InventoryTest`, `TacticsTest` (`aLoyalTridentInTheInventoryIsThrownAtASkeleton`, the port of Python's
  `test_a_loyal_trident_in_the_inventory_is_thrown_at_a_skeleton`), `AttackJobTest` and `GuardLayerTest` (Loyalty in the
  bag: `THROW`; plain: `MELEE`), `LiveObservationTest` (rows read back; a real Loyalty trident `ItemStack` through
  `BodyEnchantments.describe`). Parity matrix A9. **Live Dec 22:** the `combat-trial.py` trident cell
  against one skeleton, 10 of 10 won.

## Combat: one avoid list (December 18)

- **What a player does.** Knows a guardian, a warden, the dragon and the wither are not fights to pick: once the mob it
  was fighting is dead it looks for the next zombie, not the guardian beside it. A creeper is different: the bot keeps
  clear of it, or hits it and backs away when ordered to.
- **What the code does.** `Profiles.neverEngagedTypes()` is the one set (warden, guardian, elder guardian, ender dragon,
  wither), read off the profiles that have no step. `OpRequest.fight` adds it to every fight request as `never_engage`
  (the orders are built in units that cannot see `Profiles`); `FightLogic.parse` reads it into `Params.neverEngage` and
  refuses a request without it. The op's nearest-fightable pick skips those types and the creeper; any of them within
  3.5 blocks ends the fight with `avoid`, except that a hit-and-back fight does not end for a creeper (it targets it).
  The creeper is `FightLogic.CREEPER`: avoided at a distance, never in the carried set. `FightLogic.avoidType`'s own
  creeper-and-warden list is gone.
- **Tests.** `FightLogicTest` (each of the five never picked once the target is dead), `OpRequestTest` (the order carries
  the set for a guard's, a hunt's and a player attack's order), `ProfilesTest`. Parity matrix #39 (Python had the same
  set in `companion_combat.py`; the gap was the op's own list, which Python never had to match).

## Combat damage: enchantments, armor and Breach, fall protection (December 18)

- **What a player does.** A player picks the sword that really hurts the thing in front of them: a Sharpness V sword over a
  plain axe, a Smite axe against zombies, the axe's heavier swing against a bare target but the sword against one in
  diamond. A player in Feather Falling boots knows a drop that would break their legs is a scratch.
- **What the code does.** `Weapons.hit(weapon, enchantments, Foe)` returns the damage of a swing: Sharpness (0.5 x level +
  0.5), Smite (2.5 x level vs the undead tag), Bane of Arthropods (2.5 x level vs the arthropod tag), then the armor and
  toughness reduction of `CombatRules`, Breach (mace only, subtracted from the blocked fraction, 0.15 per level), then
  Protection EPF (cap 20, 4% each). Density is only a hook (`densityBonus`). `Entity.armor` (points, toughness, EPF) is new
  in the observation (`LiveEntities` reads it from the game) and reaches `Tactics` through `Sighting`/`Victim`/`Threat`
  as a `Foe`; `Tactics` ranks weapons, counts hits and `killTicks` through it, and uses the best-enchanted stack of each item.
  `FallDamage.protection(worn)` and `Body.withArmor` turn the body's own worn armor (Feather Falling 3 per level on falls,
  Protection 1 per level, EPF cap 20) into the fall estimate. `Profiles.UNDEAD` now equals the vanilla `#undead` tag and
  `SENSITIVE_TO_BANE` is `#arthropod`.
- **Tests.** `WeaponsTest`, `TacticsTest`, `FallDamageTest`, `ArmorTest`, `ProfilesTest`, `GuardTest`, `TargetPickerTest`
  (hand-computed numbers). Parity matrix A11 (Python never computed any of this). **Not yet live:** `LiveEntities.armor`
  is compile-checked only; the sim's worn armor has no enchantments, so the sim fall estimate is unchanged.

## Mace opener on a wind-charge launch (December 18-21, combat slice 2+3)

- **What a player does.** A player with a mace and wind charges stops a few blocks short of the mob, throws a charge at
  their own feet as they jump, rises twelve blocks, comes down on the mob and lands the mace just before the ground: that
  blow kills most mobs and, because it lands, the fall costs nothing. Then they swap to the sword or axe to finish what is
  left. They do not walk to a ledge or build a pillar to do it (two axe crits are faster), nor launch with a friend
  standing where the blast lands, nor under a ceiling, nor with the mob already in their face.
- **Whether.** `Weapons.smash` is the damage table of the design (4 a block to 3, 2 to 8, then 1; needs a fall over 1.5
  blocks; Density 0.5 a block a level). `Tactics.step(SMASH)` plans the opener only when opener plus finisher kills sooner
  than the best ground weapon, charges are held, the rise has headroom, the fall is survivable against the health floor
  by `FallDamage`, and no teammate is within 3.5 of the impact. So a stone axe fights a zombie or a vindicator on the
  ground, and a stone sword opens on the vindicator with the mace. `WindLift` reads the measured self-launch table
  (`knowledge/measured/wind_lift-26.3.json`: standing 6.07 blocks, jumping 12.09, cooldown 10 ticks). `FightOrder.Lift` is
  `WIND` or `WIND_STAND` (a lower ceiling). `Scenes` builds the `Scene` for every caller (`AttackJob`,
  `GuardLayer`/`Guard`, `Defender`), so a defending bot opens with the mace too.
- **How, on foot.** `WindLogic.go` decides each tick of the approach: step, hold or launch. It launches within
  `LAUNCH_GAP` (4.5), or sooner when one more step would leave the mob time to hit the body before it is off the ground. A
  step up is a hop, and there is no launch in the air: a hop that would carry it over the gap is not made (launch from
  this side), and while a fast mob walks in under it the body stands and lets it come. It launches only where the charge
  bursts under its feet: near a ledge's lip it stops short (a charge thrown past the lip lifted 4 blocks instead of 12).
  A hop keeps the forward key held until the body is over the step (`FightLogic.Climb`); before that a body standing
  against a step hopped in place.
- **How, in the air.** `WindLogic.Launch` throws one tick before the jump, so the burst meets the body as it leaves the
  ground, from a stand. `SmashLogic` drifts toward the target and swings as late as it can, but before the mob's own reach
  gets to the falling body; then the finisher comes out.
- **Said loudly.** The report carries `smashes`, `smash_damage`, `fall_taken`, `launches`, `smash_log` (one row a launch:
  gap, rise, fall, damage dealt and taken, how far off it ended, swings refused and why; `SmashFlight`) and
  `smash_given_up` (`no_mace`, `no_charge`, `launch_late`, `pressed`, `no_room`, `unsurvivable_drop`, ...); a smash given up is
  the melee weapon's fight.
- **Measuring.** `scripts/combat-trial.py --measure wind-lift` rewrites the table with the medians; `--measure wind-timing`
  sweeps the throw's tick. **Kit:** the mace is a kit part, wind charges a utility item (`ui/src/kits.ts`,
  `src/mclab/arena_kits.py`, cap 16).
- **Live (play server, a snowy hillside of one-block steps, December 21).** Hard difficulty, stone tier, no armor, a mace,
  8 charges and a finisher, one mob on flat snow. With a stone sword, the vindicator died to a single smash in 16 of 16
  fights (launched 4.1-5.4 blocks off, 12.1 up, 24 dealt, no damage taken, no fall damage); the zombie is quicker with the
  sword, 16 of 16. With a stone axe the axe is the quicker weapon against both: zombie 16 of 16, vindicator 15 of 16, the
  one loss before the melee fix below. Before the footing check and the climb fix, launches from a ledge's lip rose 4
  blocks and missed.
- **Tests.** `WeaponsTest`, `ProfilesTest`, `TacticsTest`, `WindLiftTest`, `ScenesTest`, `GuardTest`, `GuardLayerTest`,
  `DefenderTest`, `AttackJobTest`, `SmashFightTest` and `PlayerPhysicsTest` (sim), `BodySurfaceTest`; mod `SmashLogicTest`,
  `SmashFlightTest`, `WindLogicTest`, `LiftMeterTest`, `CombatLogicTest`, `FightLogicTest`, `OpRequestTest`,
  `OpOutcomeTest`, `CritForecastTest`; `tests/test_combat_trial.py`, `tests/test_arena_kits.py`, `ui/src/kits.test.ts`. Parity matrix #47. The
  elytra dive is the next lift (slice 9).

## Ender pearl: simulator and pricing (December 22, combat slice 9, first part)

- **What a player does.** A player with a pearl crosses a gap the walk would take long over, or throws one away from a chaser
  that keeps up, and accepts the 5 damage for it.
- **Simulator.** `EnderPearls` (sim) flies the pearl by the game's numbers (power 1.5, drag .99, gravity .03), arrives the body
  at the hit, takes 5 damage that is not a landing, and holds the 20 tick cooldown. Verified by the `pearl-wall/floor/ledge/long-arc` recordings (arrival at the pearl's pre-step position, ticked at the end of the body's tick)
- **Pricing.** `Pearls` (combat, pure) gives the flight, the farthest throw, `close` (a gap crossed in at least 100 fewer ticks
  than the walk, 5 s, counting a foe that is coming toward the body: `AttackJob` measures its closing speed between looks) and `escape` (at least 8 blocks more lead on a chaser that keeps up); both refuse a pearl that would leave the
  body under the health floor.
- **Flight numbers.** `Pearls.flight` follows the recorded pearl: it starts .1 under the eye, each tick takes gravity, then drag, then the hit check, and the body arrives at the pearl's position before that last step.
- **Escape.** `Guard` chooses `Pearls.escape` at its three escape sites; `EscapeOrder.PEARLED` reaches the mod as `"pearl": true`, and `EscapeTask` throws (`PearlThrow` aims and times it). Not yet checked live (the MacBook thread runs the chase check); `Pearls.close` (gap crossing) is not wired.
- The wind-jump into smash chain is already priced by `Tactics.smash`.
- **Escape pearl settling (December 22).** After the pearl lands the body is `settling`; `EscapeTask` did not declare itself a teleport, so the runtime ended every pearl escape with `body_not_ready`. It now returns `teleports()` once pearled and reports `pearled` in its result. Live rows (`COMBAT_LIFT=pearl-edge`): a pearl escape from an awake husk 4 blocks away ends `escape_done` with `pearled` and 17.7 blocks of lead; `pearl_close` into a roofed box refuses with `no_landing`.
- **Attack job and the pearl, live limit.** The attack job senses entities within 8 blocks, so a mob target farther than that ends `lost`; the pearl hop only fires for player and arena foes (positions come from the roster and the match). The single-body lab has no second player, so the hop is proven by `AttackJobTest` and the direct `pearl_close` rows, not by a live attack job. **Seen live (December 22, two bots on a flat instance).** A standing foe 41 blocks off is pearled once and killed; one 22 blocks off is walked (at 20 ticks saved the first rule pearled 22 to 26 block gaps, which is 5 health for under 3 s, so the bar is now 5 s); two bots attacking each other do not use `pearl_close` at all, and their throws there are the guard's escapes when hurt. Not pearling is a fine outcome: a held pearl is never a reason to throw.

## Wind-charge push and Wind Burst (December 21, combat slice 3b)

- **What a player does.** A player with wind charges uses one to throw a creeper off that is about to blow with no way to run,
  or to knock a mob into lava or over an edge it already stands beside. On open ground they just back away from the
  creeper. With Wind Burst on the mace they ride the bounce of the first blow into a second, much harder one.
- **Push.** `WindPush` (pure) reckons the shot, both knocks (the hit's own and the burst's), the foe's flight and where it
  ends, from the numbers in `COMBAT_MECHANICS_26.3.md` section 16. `WindPusher` throws in a fight and in an escape: at a lit creeper
  when the body cannot run out of its blast before the fuse is down (`EscapeTask.outruns`), and at any other foe within
  4.5 blocks when the flight surely ends in the void, lava or a deadly fall. It holds back when a block or someone else is in the
  way, when the burst would work a door or button, or when the foe would land by another player.
- **Wind Burst.** `Weapons.bounce` gives the height of a bounce by level; `Tactics.smash` counts the further blows, so the
  planner launches from a stand (6 blocks) with Wind Burst where a plain mace takes the jump (12). `SmashFlight` follows each bounce.
- **Footing.** A back step sweeps the whole body for lava, fire and the like (`RouteGeometry.footing`), and a hop is flown to
  its landing before the jump (`SafeHop`). Before this the body backed or hopped into lava in every fight in a lava ring.
- **Ice.** `Ground` reckons drag, thrust and stopping from the block's friction. The body brakes with the opposite key
  before a launch and launches as much sooner as it needs; on ice it used to slide 15 to 20 ticks and launch late or not at all.
- **A foe struck and knocked off is finished.** The foe last struck stays the target to 16 blocks in view, past the
  fight's 12; a creeper that slid away on ice used to end the fight `clear`, alive.
- **Said loudly.** `pushes` and `push_log` in the fight's and the escape's result, `waited` and `bounces` in a `smash_log`
  row (`BODY_ACTION_OPS.md`). Trial scenes `corridor` and `lava-ring`, weapon part `burst_mace`.
- **Live (play server, hard difficulty, stone tier, no armor, spots partly on ice, December 21).** Creeper on open ground: sword,
  axe, and sword with charges 12 of 12, 20 health left, no charge wasted. Creeper in a dead-end corridor: 5 of 5, no damage; the
  6 creepers pushed in the trials before flew 5.6 to 7.0 blocks and none blew up near the body. Zombie in a lava
  ring: 8 of 8, 20 health left, two charges thrown and both put the zombie into the lava.
  Vindicator: mace and Wind Burst mace 3 of 3 each, one smash. Ravager with a Wind Burst mace (level III):
  3 of 3 in 5 seconds, unhurt: 26 dealt, a bounce of 23.8 blocks (23.6 computed), 74 dealt.
- **Ravager behind a shield (Dec 22, #82).** Sword, shield and iron armor on hard: 4 of 4, median 20 s, lowest health 12.4 (was 0 of 2). The bot
  keeps the shield up until the bite lands and strikes in the opening after it. The shield is found on the off hand as well as
  in the bag. Three zombies with the same kit: 3 of 3, lowest health 18.6.
- **Open.** A ravager with a plain mace and a stone sword, no armor: 0 of 2. The smash takes 42.6 of its 100 health and
  the bot loses the sword fight after it (no armor: a bite does 18 of its 20 health, so the second one kills). That is the ravager rung of the mob ladder (L3).
- **Tests.** `WindPushTest`, `GroundTest`, `SafeHopTest`, `WindLogicTest`, `SmashFlightTest`, `SmashLogicTest`,
  `FightLogicTest`, `EscapeLogicTest`, `CritForecastTest`, `OpOutcomeTest`, `TrialLogicTest`; `RouteGeometryTest`,
  `WeaponsTest`, `TacticsTest`, `BodySurfaceTest`; `tests/test_combat_trial.py`. Parity matrix #76-79.

## An axe through its cooldown (December 21, melee forecast)

- **What a player does.** A player with an axe hits, steps back out of the mob's reach while the axe recovers (25 ticks for
  stone), and jumps in again when it is ready. They do not stand in front of a vindicator waiting for the swing.
- **What went wrong.** A stone axe lost four of seven fights with a vindicator, each to one blow of 19.5 in the axe's
  cooldown. The trace showed four causes: a mob knocked into the air was forecast to coast away for good, so the body
  stood and waited; the forecast stopped at the strike, so a hop at the mob carried the body on into its arms; a chase
  path left over from the way in kept the forecast off even in reach; and a step up behind cost the backing body a hop on the spot.
- **Now.** `CritForecast` lands a knocked-up mob (`airTicks`) and walks it in again, and follows the body from the strike
  to the ground (`knocked`, `recoil`: the back key goes down on the strike). A strike that leaves it in the mob's reach
  is taken only when no other lands (a golem is not knocked back). `Ways` says which ways are open. With no level cell
  behind, the body turns and runs round it, as it does from a creeper (`EscapeTask.look`); a flee in the air keeps facing
  its heading. A chase path is dropped as soon as the walk straight in is open (`FightLogic.open`).
- **Live (play server, hard difficulty, stone tier, no armor, December 21).** Axe against a vindicator: 10 of 10, not one hit taken
  (3 of 7 before). Then axe and sword against zombie, husk, vindicator, spider, creeper and skeleton, 5 each: 60 of 60; only
  the skeletons' arrows did damage. The few zombie fights over 7 s are the reinforcements zombies call on hard
  difficulty (64-88 damage dealt where one zombie has 20 health).
- **Tests.** `CritForecastTest` (with a tick-by-tick axe duel from seven starting gaps), `FightLogicTest`. Parity matrix #75.

## A hand-off stack floating on water is fetched (December 18)

- **What a player does.** A player handed something over onto a pond wades in and picks it up, and waits for what is
  still in the air to land; and throws it onto ground the other can stand on, not into the water.
- **What it does now.** `Drop` carries `inWater` (the live observation reads `ItemEntity.isInWater()`, the simulator
  `ItemPhysics.inWater()`) and `Drop.settled()` is on the ground or floating. `TakeStop` and `GiveStop` use it: the
  receiver walks to a floating stack, one still falling is waited for. `HandoffSite.aim` aims the giver's level throw at
  the nearest cell around the receiver whose landing stretch (3 to 4.5 blocks ahead) is dry standable ground, when the
  direct throw would land in water or lava (`ReachWorld.liquid`). Cause: house-large `20261218T231124247999Z`, a 1-dirt
  share floated in the pond 1.46 blocks past the receiver for 15.6 s and ended `no_pickup`.
- **Tests.** `GiveTakeStopTest` (floating beyond range -> DONE, falling -> waited for, toss off a pond / kept when dry),
  `DropTest`, `ItemEntityTest`, `ReachWorldTest`, `LiveObservationTest`. Parity matrix #40. **Not yet live.**
- **A stack a block below is walked down to.** `HandoffSite.within` now reaches as the game's pickup does, from 0.75
  under the feet to 2.3 over them (it took 1.5 under to 2.5 over). Cause: house-large `20261218T232742729399Z`, the
  receiver stood a block above a 57-cell share, 0.66 off flat, and waited 10.2 s until `no_pickup`. Tests
  `GiveTakeStopTest.aStackLyingABlockBelowTheReceiverIsWalkedDownTo`, `theReachIsTheGamesPickupBoxNotJustTheFlatDistance`.
  Parity matrix #41.

## Mob ladder L0: the trial harness (December 18)

- **What it is for.** Marc's goal is every mob from the zombie to the Warden, one bot and then 2, 4 and 8 against one,
  measured the same way every time (`docs/design/MOB_LADDER_2026-12-18.md`). L0 is the measuring stick only: no tactic or
  profile changed.
- **Trial runner.** `scripts/combat-trial.py` and `mclab.combat_trial` gain `--crew 1,2,4,8` (a matrix axis: the run adds
  `trial1..N` through the host's add-bot route, or takes `--bots`, and removes only the bots it added, even on an error;
  `set_teams` plus the `--tactic` directive go out before each trial, `focus` by default, the lead summons the mob last),
  `--ordered` (an `attack` job at the mob instead of waiting for the guard; a boss mob needs it), `--scene`, `--dimension`,
  `--time`, `--weather`, `--difficulty`, `--kit I|E` (the ladder's iron and endgame kits) and `--stop-after-identical 2`
  (a cell ends after two trials that fail the same way, with the reason printed and kept in the cell). A row now carries
  `crew`, `bots[]` (`died`, `health_end`, `damage_taken`, `hits`, `items_used`), `deaths`, `ttk_s`, `scene`, `dimension`,
  `difficulty`, `ordered`, `boss_phases` and `fail_reason`; a cell summary carries `wins`, `trials`, `ttk_median_s`,
  `ttk_p90_s`, `deaths_total`, `deaths_per_trial`, `damage_taken_median` and `stopped_identical`. A run without any of the new
  flags runs and records exactly as before.
- **Ladder file.** `mclab.combat_ladder` merges each run into `results/companion/ladder.json` (`--ladder PATH`; schema 1, one
  cell per `mob|crew=N|kit=K|scene=S` with `tier`, `status` passing/failing/untried/blocked, `best`, `last`, `blocked_by`
  and `history`). A cell passes at 10 or more trials with 90% wins and no death. A drop in win rate, more deaths per trial or a
  slower median than `best` prints `REGRESSION`, as `--baseline` does. `mclab ladder [--tier N]` prints the table by tier and
  crew.
- **Host.** `TrialLogic` accepts `scene`, `dimension`, `weather` and `difficulty`. `TrialScene` builds the presets `flat`,
  `step-4`, `pool` and `alcove` around the body's feet (flat grass under open air, 29 by 29 by 9; a four-high step; a 3 by 3
  pool; a roof two blocks up on four pillars) and a per-body ledger puts every cell back when the next trial op or
  `scene:"none"` arrives (cells two bots' scenes share come back with the last scene over them; a block entity in the way
  refuses the scene). The other eight scene names and a non-overworld dimension are named but refused with
  `scene_not_built_yet`, never ignored. `weather` (clear, rain, thunder) and `difficulty` (hard, normal) are applied the
  operator's way: the host runs the server's own `weather <name> 1000000` and `difficulty <name>` commands as the console
  (`TrialLogic.command`, built from a fixed word list, never request text) before the summon, then checks the world holds
  it (`weather_not_set`, `difficulty_not_set`). The harness stages hard by default (`--difficulty`, `Stage.difficulty`),
  records it and the weather in each row, and puts a staged rain or thunder back to clear after each cell. The new `boss_scene` op is refused with `not_allowed` unless the server
  is the play instance (`-Dmclab.instance=play`) and answers `scene_not_built_yet` for a named scene that is not built. The `pit` (Wither) and the End's own island (Ender Dragon) exist.
- **Tests.** `tests/test_combat_trial.py` (120: crew rows and maths, ordered fights, the ladder merge, the identical-failure
  stop, every scene name, the script's flags; 96% of `combat_trial` and `combat_ladder`), `TrialLogicTest` (each preset's plan,
  build and restore on a model world, overlapping scenes, unbuilt names, `boss_scene` off play). **Not yet live:** no
  trial has run on a server. There is no bot cap below 8 on the trial path: `Fleet.add` refuses past `Fleet.limit`
  (`companion_fleet.py:356`, default `MAX_BOTS` 16 at `:38`; the host builds `Fleet` with the default) and the mod's
  `BodyRegistry.MAX_BODIES` is 16 (`BodyRegistry.java:23`). The `focus` directive is posted after the lead's summon
  (the mob exists), and a refused one clears the mob and stops the crew.

## The mod keeps a companion in the world (December 19, chunk C of the host migration)

- **What moved.** The Python host and session no longer decide anything about a body. The mod owns four things the host
  did: **dressing** (`GearWatch`: armour or a shield in the main inventory is put on once per set of gear, a refused
  wear is due again), the **safe spot and lifecycle** (mcb-core `SafeSpot`, `SpawnSpot`, `CompanionBook`; mcb-body
  `CompanionKeeper`, `CompanionTender`, `ServerCompanions`: spawn spot, respawn at the safe spot, the "I died at ..."
  line, the `death` place), the **job queue** (the mod's `JobQueue`; the host sends `job_start` and watches `/jobs`) and
  the **defence settings** (kept in `mcb-companions.json` beside the world, validated when a start carries `defense`).
- **Python is a forwarder.** `companion_session.py` and `companion_host.py` shrank to forwarding intents, relaying the
  job's progress and reading the mod's respawn events. `companion_jobs.py` builds each intent's `job_start` payload.
  `companion_gear.py`, `companion_java.py`, the state and defence files and `bridge.cancel_check` are deleted.
  `silence_watch.py` stayed until December 23 (#141): a diagnostic of the Python process that decided nothing about a body.
- **Wire.** `spawn` carries `spawn_point` (cell, optional) and `defense` and no `position`. `job_start` takes
  `when:"queue"` (an intent's `when:"next"`) or `replace:true` (`now`). New bridge events: `body_respawned {position,
  death?, text}`, `companion_respawn_failed {reason}`, `body_dressed {put_on, worn, armor}`, `body_dress_failed
  {reason}`.
- **Tests.** mcb-core `companion` package 29 JUnit tests; mcb-body `GearWatchTest`, `ServerCompanionsTest` (9),
  `CompanionKeeperTest` (47); Python `test_companion_jobs.py` (47), `test_companion_host.py` with
  `test_companion_host_process.py` (101), `test_companion_session.py` (65), `test_companion_fleet.py` (60) over
  `tests/fake_mod_session.py`; whole suite 3,023. **Not covered offline:** the `CompanionTender` wiring in the hub tick.
  **Not yet live:** respawn after a death, dressing after a pickup and a defence setting surviving a restart, after
  `mclab mod-install` (parity matrix #51-55).
- **Data.** Old `companion-state.json` and `companion-defense.json` are not read. A companion's first start after this
  change uses the world spawn (or `spawn_point`) and its defence settings fall back to `bot.json`.

## The companion keeper passes live (December 19)

- **Check.** `scripts/check-companion-keeper.py` drives one companion on the lab server through four cases: start at
  the spawn point, dress (armour in the inventory is worn), guard (a `defense_set` floor survives a logout and the next
  login comes back at the logged-out cell), and death (a fatal fall gives `body_died`, then `body_respawned` with the
  "I died at ..." line and the `death` place, then ready again). 7/7 PASS at `results/companion/20261219T212900451978Z`.
- **Bridge.** A companion spawn names no position: `Bridge._spawn` no longer reads the `/lab/state` fixture for one,
  so the mod picks the kept cell, `spawn_point` or the world spawn (`test_bridge_companion.py`).
- **Vanilla mechanic.** `ServerPlayer.isInvulnerableTo` is true while `connection.hasClientLoaded()` is false. A
  Carpet fake body never sends "loaded", so after every login and respawn it takes no damage until the 60-tick
  timeout. The death case waits 60 ticks before the fall. Arena and combat slices must allow for this window after a
  respawn.
- **Run config.** `docs/RUN_CONFIG.md` describes schema 4 (`run`, `body`; `run.show_markers` is a viewing switch) and
  the `sections` awareness preset, which scans no cells.

## The October harness is gone; the lab world is built in Java (December 19, chunk D1)

- **What went.** The October C1/G1/G2 harness: Python `tactical`, `screening`, `experiments`, `qualify`,
  `protocolproof`, `referenceproof`, `reference`, `resetcheck`, `episodeproof`, `navigation_runner`, `courses`, `gates`,
  `evidence` and their tests; the mcb-lab course, episode and human-reference Java (`SubjectCourse`, `CourseEpisode`,
  `CourseReset`, `HumanReferenceFixture`, the episode mixins); `config/qualification.json`, the body profiles and
  `courses/profiles.json`; the BodyRuntime course limits. The qualifier ladder ends at Q3 (Q4 only re-ran the
  harness). A run config with `test: courses` is refused by name; the schema stays 4.
- **What took its place.** mcb-lab `LabWorld` builds the lab platform at `-Dmclab.origin` (1000,80,1000) when the
  server starts and writes `runtime/server/world/mcb-lab-world.json`; the generated `mclab` course datapack is not
  written any more. `NaturalBreakMixin` and `NaturalPickupMixin` keep the two marks the natural check reads.
- **Live fault, fixed.** The first start crashed: `time set noon` and the frozen gamerules throw in 26.3 when the world
  already holds the value, and the old datapack function stepped past that. `LabWorld` accepts exactly those three
  "already set" refusals and still stops on any other (`LabWorldTest`, parity matrix #56).
- **File swaps.** Every atomic JSON swap goes through `paths.replace_file` (40 tries, 20 ms apart), after a Windows
  scanner handle failed `test_arena_roster` with WinError 5 during the mod build.
- **Evidence.** mcb-lab jar `452bacfa…139b`, mcb-body jar `333a5f22…3c7e`. Log line "MCB lab world at 1000,80,1000:
  built". Full battery 27 PASS, 0 FAIL, 0 UNSURE (`results/battery/qual-d1/20261219T223837`); natural reporting passed
  (`results/natural_reporting/20261220T043315749070Z/summary.json`); Python suite 2,746 passed; `verifyLab` and all
  three mod builds green.

## One awareness: the presets and the cell sensor are gone (December 20, chunk D2)

- **What went.** The `legacy`, `visible`, `chunk` and `sections` awareness presets and the run config's preset field
  (schema 5); `config/stepc/*.json`; Java `AwarenessSensor`, `AwarenessVolume`, `SensorVerification`,
  `PolicySensor.visible` and its occlusion, `ActionPackTraceMixin`, `CarpetBodyAdapter.commandProof` and
  `BodyHub.trace`; the bridge ops `sensor_check`, `awareness_check`, `command_proof` and `trace`; the `mclab awareness`
  subcommand and Python's `PolicyMapRecorder`. The observation no longer carries `visible_blocks`, `sensor_profile`,
  `coverage` or `map_update`.
- **What is left.** One standard awareness, schema 2 (`AwarenessConfig` 64/48/64/64, terrain by section): every body
  gets it, and a bare `spawn` too. The observation's `awareness` is `{config, revision, sample_tick}`. A natural start
  without a carpet body is refused (`awareness_requires_carpet_body`).
- **Fault the battery found, fixed.** With the 64-block awareness, bot 2 of `gather-job-raw_iron_two`/`_three` felled
  an acacia and pillared up the emptied trunk column with the logs it had just cut. `Fell.left()` took that pillar for
  the tree and broke it, and the same climb was planned again for 270 s. `left()` now leaves out what the task's walks
  put down, and the pillar comes down after the tree (`FellTest`, parity matrix #58).
- **Idle-gap reader.** The observation lost its per-tick fields, so the event log now merges idle rows, and
  `scripts/analysis/idle_gaps.py` read a merged row's last tick for markers inside it. It now interpolates the tick
  within the row's span and puts checkpoints at most 5 ticks apart (`tests/test_idle_gaps.py`).
- **Evidence.** First battery `results/battery/qual-d2`: 24 PASS, 0 FAIL, 3 UNSURE (the two gather checks above, and
  scaffold-challenges descend through the idle-gap reader). After the two fixes, mcb-body jar `dfc7f976…0b0a` (mcb-lab
  `452bacfa…139b` unchanged): the three re-run 3 PASS, 0 FAIL, 0 UNSURE (`results/battery/qual-d2b`), with no
  standstill or search cap. Natural reporting passed (`results/natural_reporting/20261220T063027926164Z/summary.json`).
  The Python suite passed 2,747, and mcb-core passed 4,709 tests (FellTest 36). The mcb-body build is green.

## The large mansion estate as a build fixture (December 19)

- **Fixture.** `tests/fixtures/schematics/large-mansion-estate-3d0eda02.litematic` ("Mansion #3", Litematica V6,
  DataVersion 4671, one region 169 x 40 x 142) converted with `mclab schematic convert ... --knowledge
  knowledge/26.3-446ec6bbd497` into `mansion-large.build.json`. Only the name was set by hand ("Large mansion
  estate"). Nothing is swapped: 125 palette entries, all vanilla, 81,985 blocks, no flags. Its water stays (499
  sources, 499 `water_bucket` in the materials), and so do its 3 infested stone bricks. Largest materials:
  grass_block 20,395, sandstone 20,120, spruce_planks 10,196.
- **Java takes it whole.** `Template.load` gives 959,920 cells (195 ms, about 67 MB), and a build job on flat ground
  starts with 81,985 targets (1.2 s, about 250 MB). Its water is poured since December 23 (below); the whole build has
  not been run yet (ROADMAP "Big builds").
- **Column hash.** `site.Column`'s record hash (31x + z) put (x, z) and (x + 1, z - 31) in one bucket, and
  `PlaceRules` keyed its columns by `(x << 32) ^ z`, whose `Long.hashCode` is x ^ z: on the mansion's 24k columns,
  `Map.copyOf` probing and treeified `HashMap` buckets were the hottest frames. `Column` now mixes like `Cell`, and
  `PlaceRules` keys by `Column`. With one body, over 600 ticks, p95 tick time went from 640 to 312 ms and p99 from
  758 to 421 ms. The rest of the time was the full replan per placement, gone since December 22
  ("The build plan follows the blocks that change").
- **Tests.** `tests/test_schematic.py::test_real_mansion_is_its_litematic_as_is` (the file equals a fresh conversion
  apart from the name, block count against the litematic's `TotalBlocks`, the water and the bricks),
  `build/MansionTemplateTest` (cells, blocks, sources; a job takes all 81,985), `build/site/ColumnTest`.

## The survival base dome and the tower as build fixtures (December 19)

- **Fixtures.** `survival-base-dome-26fd94ff.litematic` ("BASE SHULKERCRAFT V2", 240 x 65 x 240, DataVersion 4325)
  into `dome-base.build.json` ("Survival base dome": 844,297 blocks, 1,236 palette states, 10,503 water sources and
  18 lava, mostly terrain: stone 440,616, dirt 103,352), and `avengers-tower-5f824946.litematic` (157 x 273 x 87)
  into `tower-large.build.json` ("Avengers tower": 337,464 blocks, 615 states, no water; white concrete 111,700). Both
  use only `minecraft:` blocks of the 26.3 pack; only the names were set by hand.
- **Renames upgraded, unknown blocks flagged.** Both files are from 1.21.5 (DataVersion 4325) and use `minecraft:chain`, which 1.21.9
  renamed `minecraft:iron_chain`. The converter used to count an unknown id as an item of its own name, so it asked
  for `minecraft:chain` items that no longer exist. Now, with a pack, `upgrade_ids` renames an id the game renamed
  (to one the pack has), merges the palette and records `renamed`; any other id the pack lacks is flagged
  `unknown_block` and counts nothing (KNOWLEDGE_PACK_FORMAT). The dome's 71 and the tower's 126 chains are
  `iron_chain`.
- **Flags kept as they are.** Dome: dirt_path 2,754, bubble_column 76, tall_seagrass 48, nether_portal 40, piston
  heads, fire 4, weeping_vines_plant 4. Tower: piston heads, bamboo_sapling 1. They are placed by the player's way
  (shovel on dirt, soul sand under water, flint and steel), not swapped.
- **Not carried:** tile entities and entities (dome: 6,863 tile entities, chests and hoppers mostly, and 496
  entities, item frames mostly; tower: 359 and 48). Chest contents, sign text, banner patterns, item frames and armor
  stands are not in the build format.
- **Tests.** `test_real_big_builds_are_their_litematics_with_ids_upgraded` (each file equals a fresh conversion apart
  from the name; blocks against `TotalBlocks`, the renames, chains, sources, no unknown blocks),
  `test_ids_the_game_renamed_are_upgraded_to_the_packs`, `test_an_id_the_pack_still_has_is_not_renamed`,
  `test_a_block_the_pack_does_not_have_is_flagged_not_counted`.

## Arena slice 2: designs, plans and the lobby live in Java (December 20, branch `arena/slice2-plans`)

Verified live on the arena server: the lobby is built at start, and a crossroads teams match (`--team red=MCBot --team
blue=MCBot2`, `20261220T161458Z`) ends with blue winning in 12.4 s. Its record now matches the arena's own: MCBot `deaths 1`,
`killed_by minecraft:player`, a `died` step `during: drink`; MCBot2 `bot_kills 1`. The live check found four faults, fixed
in the slice (parity rows 60-63):

- **Core.** `mcb-core/arena`: `core.arena.plan` (`Plan`, `PlanJson`, `PlanValidator`, `Grid`, `Reach`, `Light`, `Walker`,
  `PlanLimits`) is the one validator; `core.arena.design` (`Builder`, `Vault`, `Duel`, `Hall`, `Crossroads`, `CrashSite`,
  `LobbyRoom`, `LobbyStations`, `Slots`, `Designs`) builds the five arenas and the lobby. Every output matches the recorded
  Python goldens (`mcb-core/golden/arena`, 13 design and 83 validator cases) byte for byte.
- **Mod.** `arena_build {design, params?, at?}` and `arena_plan {design, params?}`; every build, from a design or a plan
  file, goes through the validator, and without a cell takes the first free slot. The lobby is built at server start on the
  arena instance and the world spawn is set there (`mcb_arena_lobby.json` holds its version). Protocol 10.
- **Python.** `ArenaClient.build_design`, `plan`, `prepare`, `lobby_spawn`; `mcplay arena plan` asks the mod and draws the
  previews. `arenas/*.json` are generated from the Java designs (`:arena:generateArenaPlans`, `DesignFilesTest`).
  Deleted: `arena/plan.py`, `designs.py`, `world.py`, their tests and the station mirror test, `ArenaPlan.java`.
- **Faults the live check found.**
  - **Teams found no foes.** `AttackJob` gave the picker and the team book the body id where they key by player name. It now
    reads the player name once.
  - **Steps were never relayed.** The host relays the mod's `job_step` events, including the last tick's, before the job ends.
  - **A fake player's death never counted as a kill.** Carpet resets the health inside `die()`, so a health read missed it.
    Kills now come from the `AFTER_DEATH` hook with the kill credit.
  - **A death outside a fight went unrecorded.** A body's death is told to its job (`Job.died`, `JobHub.died`,
    `ServerJobs.bodyDied`) before it leaves. `AttackJob` adds a `died` step with `killed_by` and `during`, and
    `arena_hunt` counts it.

## Arena slice 1: kits and roles are the mod's (December 20)

- **What it does.** The arena mod owns the kit library: `arena_kits {action}` lists, gets, checks, creates, updates,
  deletes and duplicates kits (four read-only classes plus saved ones in `runtime/arena-kits.json`), with the
  catalog, the survival-legal rules, the power score and the compiled give list. `arena_start` and `arena_kit` take
  `kits` (uniform, team kits, class picker, everyone random, player choice; seed, pool, reroll on respawn) and
  `roles` (vanguard, striker, medic from a bundled preset) and dress humans and bots in one step; a returning player
  is dressed in a new kit when `reroll_on_respawn` is set. The match status carries `kits` and `kit_rerolls`.
  Protocol 11.
- **Where.** `mcb-core/arena` package `kit` (27 classes, no Minecraft types), mcb-body `ArenaKits`, `ArenaMatch`,
  `KitGive`. The dashboard's `/api/kits*` routes (`arena_kit_api`) and the lobby (`arena_kit_directory`) ask the mod;
  with the arena server down the routes answer 503 `arena_unavailable`.
- **Deleted.** `arena_kits.py`, `arena_roles.py` and their tests, `KitPolicy.java`, the hunt's respawn kit roller and
  human re-kit, the lobby's kit resolution.
- **Tests.** Core `kit` package, `ArenaKitsTest`, `ArenaLogicTest` (14 ops, protocol 11), `TrialLogicTest`;
  `test_arena_kit_api`, `test_arena_kit_directory`, `test_arena`, `test_arena_lobby*`, `test_arena_hunt`,
  `test_dashboard_arena_apis`, `test_instances`. Decisions and the Python comparison:
  [migration/ARENA_PORT_2026-12-20.md](migration/ARENA_PORT_2026-12-20.md), parity row 64.
- **Checked live (Dec 20, arena server).** Through the dashboard's routes, Fighter was duplicated and saved with
  Sharpness 5 and Fire Aspect 2; Sharpness 9 was refused with the mod's reason (`minecraft:sharpness level must be 1 to
  5`) and the saved kit stayed as it was; editing a built-in answered 403. A role match dressed a vanguard from the
  `raid` preset (`20261220T235209Z`). A 1v1 on duel with `everyone_random`, seed 7 and reroll on respawn
  (`20261221T005049Z`) rolled a new kit for all three respawns, and each life fought with its kit's weapon: MCBot
  Skirmisher (trident), Archer (stone sword), Fighter (iron sword); MCBot2 Fighter (iron sword), Tank (iron axe).

## The mod keeps a series and its standings (December 20, arena slice 3)

Checked live on the arena server (`20261221T011815Z`, a three-match duel of MCBot and MCBot2, blue 3-0): the board read
"1 of 3 played", "2 of 3 played" and "final", the standings went to both players' chat, and the results file's totals
are the mod's. The bots waited 8 s between matches, as people readying up do: the next start clears a board still to come.

- **What the mod does.** `arena_start`'s `series` is `{id, match, of}` (protocol 12). The mod keeps one record per id
  (`SeriesRecord`), adds each finished match to it with every player's tally, puts the series board on the lobby
  sidebar 5 s after a match ends (more than one match), and writes the final standings to chat when the series is done
  or a series match ended `stopped`. `arena_status`'s `match.series` and the match-end event report the record: teams,
  wins, draws, runs and each player's totals.
- **Where it lives.** `mcb-core/arena`, package `com.vulpine.mcb.core.arena.standings` (`Fit`, `Palette`,
  `MatchBoard`, `Recap`, `SeriesRecord`, `SeriesBoard`, `SeriesStandings`): no Minecraft types, one `fit` for every
  board. 66 JUnit tests, 100% of the package's lines (gate 80%).
- **What Python lost.** `mclab/arena/standings.py`, the hunt's board and recap calls, `ArenaClient.recap`, the
  `arena_recap` op and `ArenaRecap`/`ArenaRecapTest`. `arena_board` stayed for the lobby's sidebar and takes
  `sections`. The hunt's results file reads `summary.players` and each row's `series` from the mod.
- **Found by the live check.** A bot's killing blow was missing from damage dealt and taken in every match: Carpet sets
  a fake player's health back to 20 inside `die`, before the hit returns, so the hit looked like a gain (40.5 dealt over
  three kills; 64.5 now, the bots' own count). `LivingStatsMixin` notes the death, `ArenaLogic.healthLost` does the sum.
  `arena_status` also counted a winner who had left the arena as `eliminated`; now they are in neither count. The server
  log keeps each series board and the standings as text (`PlainText`).
- **Evidence.** `ArenaLogicTest` (request shapes, lost health, the counts), `PlainTextTest`, `SeriesRecordTest`, `SeriesBoardTest`, `SeriesStandingsTest`,
  `test_arena_hunt`, `test_arena`. Parity row 65 in `migration/FIX_PARITY_MATRIX_2026-12-07.md`.

## The mod draws the lobby from its state (December 20, arena slice 4)

- **What it does.** `arena_lobby_view {state}` (protocol 13) carries the lobby's whole state and the mod words and draws
  everything a player sees from it: the menus, the team, ready and help signs, the floating board, the sidebar and the
  titles. Settings drafts are answered in the mod: a picker click changes nothing until Save Settings.
- **Where.** `mcb-core/arena`, package `core.arena.lobby` (no Minecraft types) and `core.arena.design.LobbyPads`;
  mcb-body `ArenaLobby`, `ArenaLobbyDialogs`. `arena_lobby_view.py` (93 lines) sends the state.
- **Deleted.** `arena_lobby_menu.py` (1,779 lines) and its tests, the `arena_board` op, and the menu wire format with
  its validator.
- **Tests.** 160 recorded lobby states with every viewer's menus, signs and boards (`golden/arena/lobby_menu.json.gz`),
  `MenuContractTest`, `LobbyDeskTest`, `LobbyEventsTest`, `LobbyWordsTest`, `LobbyPadsTest`, `ArenaLogicTest`,
  `test_arena_lobby_view`, `test_arena_lobby`, `test_companion_ingress`.
- **Checked live (December 20) with two real clients.** On an offline, loopback-only copy of the arena server (the
  arena server itself needs signed-in accounts): the menus at 1920x1080 (the main menu and the kit list
  also at 854x480), the signs, a 3v3 with bots, a 1v1 to the
  death, a player who quit mid-match and came back, settings, kit picks, giving the host away.
- **Found by joining.** Nine faults no test had shown, all fixed (parity row 67): the sidebar showed only its title
  (clients hide score holders that start with `#`; the match and series boards had it too); bots stood where players
  arrive; button labels were cut; mobs were shown by id; a late bot stayed "Connecting" and the game never started; a
  dead player kept the death screen over the results; whoever left mid-match came back stranded in the arena in match
  gear; two announcements read badly.

## The lobby lives in the mod (December 20, arena slice 5)

- **What it does.** Seats, host, settings, ready check, countdown and results are kept and decided by the arena mod. A
  click, a sign or `/mcb lobby` is answered in the same tick; the dashboard can be closed. The companion host is needed only
  for its bots (the match moved into the mod on December 28, see the last section).
- **Where.** `core.arena.lobby.Lobby` and its parts, `LobbyHost` (the exchange with the companion host), `LobbyCalls` (the
  op `arena_lobby`, protocol 14); mcb-body `ArenaLobby`. Python: `arena_lobby_link.py` (reports bots, carries out
  orders), `arena_lobby_api.py` (the dashboard's proxy). The exchange is in
  [ARENA_RUNTIME.md](ARENA_RUNTIME.md#the-lobby).
- **Deleted.** `arena_lobby.py` (3,107 lines), `arena_lobby_view.py`, `arena_kit_directory.py`, their tests, the op
  `arena_lobby_view`, and the ingress's lobby wiring.
- **Tests.** `LobbyRulesGoldenTest` replays 4,517 recorded steps of the Python lobby and compares the state and the
  answer after each; `LobbyHostTest`, `LobbyCallsTest`, `LobbyAnswerTest`, `BotNamesTest`; `test_arena_lobby_link`,
  `test_arena_lobby_api`. Parity row 68.
- **Checked live (December 20) with two real clients** on the offline copy of the arena server, no dashboard running: menus,
  signs and ready answered at once; a duel to the death, results, Play Again; two bots added from the menu; a 2v2 with
  them. The companion host was killed in the lobby: seats and ready were kept, the menu said which bot it waited for, and
  both bots were back nine seconds later.
- **Found by killing the host.** A restarted host's first spawn for a bot still in the world was refused
  (`name_already_registered`) and worked on the retry. Carpet queues a killed fake player's removal; the body now leaves
  in the same call (parity row 69). `scripts/check-companion-keeper.py` has the case, 8/8 at
  `results/companion/20261221T043906424699Z`.
- **Mod builds.** A changed file in `arenas/kits` or `arenas/waves` now counts as a changed mod source, since both
  ship inside the jar.

## The match driver runs in the mod (December 21, arena slice 6)

- **What it does.** The mod plays a whole series: it waits for the players, dresses them, starts each match, sends the
  bots in, ends it, and starts the next. A script or the dashboard starts a series and writes its results file.
- **Where.** `core.arena.series` (`SeriesDesk`, `SeriesDriver`, `MatchRun`, `ReadyCheck`, `SeriesSummary`), mcb-body
  `ArenaField`, the op `arena_series` (protocol 15). Python: `arena_series.py` (starts, follows, writes) and
  `arena_match_follower.py` (tells the bots' team captain about the match). The contract is in
  [ARENA_RUNTIME.md](ARENA_RUNTIME.md#series).
- **Deleted.** `arena_hunt.py` (1,240 lines), `test_arena_hunt.py`, `test_arena_ready.py` and `POST /teams/match-snapshot`.
- **Tests.** `SeriesGoldenTest` replays recorded Python rows and summaries; `SeriesDriverTest`, `SeriesDeskTest`,
  `SeriesSpecTest`, `ReadyCheckTest`, `FieldJobTest`; `test_arena_series`, `test_arena_match_follower`. Parity rows 70-74.
- **Checked live (December 21)** on the offline copy of the arena server, each read from its file in `results/companion/arena`:
  a vault raid with two bots (`20261221T054922Z`, lost at wave 4 of 6); a 2v2 series on crossroads, two matches
  (`20261221T055608Z`, damage dealt and taken agree); a series with two real clients, which waited for each by name
  (`20261221T060228Z`) and gave up with a reason when both dropped out (`20261221T055901Z`); a lobby match; a human who
  survived came back with only the menu compass (`20261221T062306Z`).
- **Found by those checks,** each fixed at the cause: bots sent in before their move had settled, `damage_taken` that
  stuck after a refused friendly hit, match gear kept in the lobby with players able to kill each other there, and
  `arena_stop` that could not end a waiting series (parity rows 71-74).
- **Match variation.** Each match of a series seats a side from a pad shifted by series id, side and match number (`PadShift`), replayable from the series file; confirmed live on a 3-match series (#117).

## Shared move script (issue #118, slice A)

- One JSON-lines move format (`MoveScript`), a live recorder (`move_record` op, `scripts/record-move.py`) and a simulator replayer (`:sim:replay`); details and the replay command in `docs/MOVEMENT_RULES.md`.
- **Found by the first live replay:** the server scales a body's keys by 0.98 again (`LivingEntity.applyInput`), so the body walked 0.98 too slow; `InputStage.beforeServerScale` feeds the keys back divided by 0.98. All eight recorded scenarios (walk, sprint, sneak, back, jump, sprint-jump, turn, stand-jump) now replay with zero diffs at 0.001.

## Block movement effects in the simulator (issue #118)

`BlockEffects` (mcb-core/sim) holds the block rules; `PlayerPhysics` calls it through small hooks and `Mover.bounced` carries the slime bounce. Ice, packed ice, frosted ice and blue ice change the ground grip (the push falls with the cube of the grip); slime bounces a landing body and slows a grounded step; soul sand and honey slow by 0.4 (Soul Speed lifts it and adds speed on soul sand and soil); honey halves the jump and brakes a fall along its side; bubble columns lift and pull; flowing water pushes by 0.014 per overlapped cell. Numbers are from the 26.3 game code; formulas are in [MOVEMENT_RULES.md](MOVEMENT_RULES.md). `VanillaShapes` gained honey's 14 x 15 x 14 collision box so a wall slide is reachable. `BlockEffectsTest` has 29 tests. Not yet compared with a live recording of these blocks.

## Gliding, rockets and Riptide in the simulator (issue #118)

- `Gliding` (mcb-core/sim) behind the `PlayerPhysics` hook: elytra start on a jump press, the 26.3 `updateFallFlyingMovement` step, wall damage `(before - after) * 10 - 3`, the 1-block fall cap while the dive is shallow, firework-rocket pull (`look*0.1 + (look*1.5 - v)*0.5` per tick of its life) and Riptide (impulse 0.75*(1+level), 1.2 lift from the ground, 20-tick spin). Numbers read from the 26.3 jar, formulas in `docs/MOVEMENT_RULES.md`; `GlidingTest` covers each. `PlayerPhysics` gained `pitch`, `gliding()` and a `take` damage hook.

## Knockback, explosion and wind-burst impulses (issue #118, slice knockback)

- `Impulses` (mcb-core/sim) is the simulator's push hook: hit knockback with knockback resistance, explosions (distance falloff, the seen-share ray grid, explosion resistance) and the wind-charge burst (radius 1.2, multiplier 1.22, forgives the fall above the burst like the game's wind-charge-only `setIgnoreFallDamageFromCurrentImpulse`). Numbers read from the 26.3 game code; formulas in `docs/MOVEMENT_RULES.md`. `ImpulsesTest` covers every formula.

## Powder snow and freezing (thread powder-snow)

- `PowderSnow` (mcb-core/sim) behind the `PlayerPhysics` hook: stuck scale, leather-boot floor, 2.5-block sink, climb-out jump, freeze ticks and freeze damage, numbers from the 26.3 game code (`docs/MOVEMENT_RULES.md`). `PowderSnowTest` and `PowderSnowWalkTest` cover them. Live-recorded (bare and boots) and replayed with 0 diffs; the recorder writes header `gear` and per-row `frozen`; powder snow has no ladder fall cap; the freeze counter takes +2 on a tick that reaches another powder snow cell.
- Route and nav: `PowderSnowFloor` (boots make powder snow a floor; a body inside wades out), `Frost` on `Condition`, `LiveSense.frost` reads the live ticks, boots and armour.

## Movement recordings, every movement and chain (Dec 22)
- 220 live recordings under `tests/data/moves` replay exactly (`Tolerance.EXACT`): on foot, strafe and crawl, item use, falls, fluids, surfaces, potions and enchantments, gliding, rockets, Riptide, wind charges, knockback, TNT, pearls, mace smash, spear lunge and chains. Scenes: `scripts/move_scenarios*.py`.
- Body faults the recordings found, both fixed: a sprint outlived the water flag by a tick, and the jump key was let go in mid air, so a ladder was not climbed on arrival.
- `scripts/movement_tables.py` writes the measured speeds, arcs and distances to `docs/MOVEMENT_MEASUREMENTS.md`.

## Movement recordings, block-only (Dec 21)
- 49 live recordings of vanilla 26.3 under `tests/data/moves` (walk, sprint, jump, ice family, slime, honey, head bump, step up, falls, water, powder snow, cobweb) replay with 0 diffs at 0.001; `MoveReplayTest` replays every file. Scenarios: `scripts/move_scenarios.py`, driver `scripts/record-move.py` (one recorder for every scene since December 29), catalogue `docs/MOVEMENT_RECORDINGS.md`; mechanisms in `docs/MOVEMENT_RULES.md`.
- Site prep: the build's own scaffolding in a ground cell is not support, and a scaffolding top-up rides a chest visit the job makes, never one of its own.

## Crawling, item use and combos in the simulator (Dec 21)
- `PlayerPhysics` picks the pose from what fits, as vanilla does: crouch (box 1.5, eye 1.27), else crawl (box 0.6, eye 0.4), and stands again when there is room. Crawling scales input like sneaking; item use scales it by 0.2 and blocks sprinting. `PlayerPhysicsTest` covers each; `MoveReplayTest` covers wind burst plus jump, sprint-jump into a burst and a rocket mid-glide. Offline only: crawl and item use have no live recording yet.

## Several lab servers at once (Dec 22)
- `mclab instance create|list|remove` makes named lab-mod instances with their own ports, world, mods and locks; worktrees share one runtime (`paths.shared_runtime`, `MCLAB_SHARED_RUNTIME`), so `build-mod.ps1` and mcb-body compile in a fresh worktree. Two servers ran side by side with different mcb-body builds and `record-move.py` recorded on each at once (see docs/LAB_OPERATIONS.md, "Several servers at once"). Parallel launch and recording folders no longer collide (`run_launch.new_run_folder`).

## Elytra dive, body technique (December 22, combat slice 10, first part)

- **What a player does.** Wears the elytra, rockets up over the target, dives at it, takes the elytra off where the fall lands on it and
  falls with the mace in hand. A miss is lethal, so the choice layer will price it only with a cushion.
- **Decisions.** `DiveLogic` (pure, `DiveLogicTest`): rocket flight from the climb table (44.1/58.9/73.7 blocks), the dive pitch from height over gap, the
  release when the fall predicted by `drop(...)` (the game's gravity and drag) lands within a block of the target, and a named give-up for each stuck state (`no_room`, `no_elytra`, `no_rocket`, `takeoff_late`, `glide_lost`, `climb_late`, `dive_late`, `too_low`, `drop_late`).
- **Body.** The `dive` op (`DiveTask`, request `x`, `y`, `z`, optional `drop`) wears the elytra, jumps, lights the rocket with a real item use, aims,
  swaps the elytra for a carried chestplate (else into the pack) to end the glide and holds the mace. The reply says where it came down (`landed_gap`, `released_height`, `released_fall`, `health_lost`).
- **Not yet live.** The choice layer (`Lift`, `Tactics.smash`) does not price the dive until it has worked live; the strike itself is `SmashLogic`'s.

## Riptide launch from water, body technique (December 22, combat slice 10, second part)

`RiptideLogic` (pure: `refuse`, `Launch` state machine CHARGE, SPIN, RISE, DONE; give-ups `not_wet`, `no_launch`, `launch_late`) and `RiptideTask` (op `riptide`, no request fields). In water or rain with a Riptide trident and a mace carried, the body picks the trident up, looks straight up, charges 12 ticks, releases, rides the spin and takes the mace out once it ends. The reply carries `level, peak, spin_ticks, ticks, health_lost`, to set against `Weapons.riptidePeak` (9.57 / 18.79 / 30.16). Not yet priced by the choice layer: that waits for a live run. Checked by `RiptideLogicTest`; no live run yet.

## Mace strike and water cushion after the dive and Riptide (December 22, combat slice 10, third part)

`AirStrike` (body) gives the `dive` and `riptide` ops an optional `"mob"` request field (an entity type id). With it, once the lift is over the body finds the nearest such mob, drives `SmashLogic` (drift, brake, strike) at it, swings the mace through `BodyEntity.strike`, and reports `struck, dealt, fell, poured, mob_alive`. `Cushion` (pure, `CushionTest`) decides the miss exit: if the blow has not landed, the fall left is lethal for the body's `FallDamage.Body`, it is falling, and the ground is within 4 blocks, the body takes the water bucket and pours it straight down. Live on `combat-1` (`scripts/check-combat-lifts.py`, `COMBAT_LIFT=dive-strike|riptide-strike`): dive hit and Riptide hit kill a cow with no health lost; dive miss and Riptide miss pour the bucket and lose no health. The lifts stay out of the choice layer until the bots' decider gets a cushion held rule.

## Dive and Riptide in the fight, with the reach rule (December 22, combat slice 10, fourth part)

The choice layer now offers `DIVE` (elytra, rocket, a bucket carried, not in the Nether, `Weapons.DIVE_MIN`..`DIVE_MAX` of room) and `RIPTIDE` (wet, a Riptide trident, a bucket carried, clear space) as smash launches, each only when `Scene.survivesMiss` holds (a water bucket for the fall). A Riptide rises straight up and comes down near where the body stood, so `Tactics.smash` offers it only when the target is within `Weapons.RIPTIDE_GAP` (4) of the body, and `BodyEntity.takeFlight` refuses a farther one with `smash_given_up: too_far` and goes on with the melee. The fight task holds its flight target through the lift (`fly_log`). Live (`scripts/check-combat-lifts.py`, `COMBAT_LIFT=dive-fight|riptide-fight`): dive 2/2 against a husk (hit landed, cushion poured, health 20); Riptide near husk killed, far husk refused `too_far`, health 20.

Also fixed: `CarpetBodyAdapter.pollReady` took a lift's own speed for a teleport and reported `body_not_ready`; `teleported(movedSqr, speed)` now allows what the speed carries (`TeleportTest`).

## The spear's Lunge on the jab (December 22, combat slice 10, fifth part)

A lone spear with the Lunge enchant now jabs with its push in mind (`LungeLogic`, pure, `LungeLogicTest`). The push carries the
body 1.0 / 2.01 / 3.02 blocks at levels 1 to 3 (`docs/MOVEMENT_MEASUREMENTS.md`) and does nothing while food is under 7, in water,
gliding or riding. `BodyEntity.poke` reads the level off the held spear. Against a creeper only, it pushes the keep band out past
the carry (`LungeLogic.band`) and withholds a jab whose push would end less than 3.0 from it. Other targets are always jabbed. The fight reply carries `lunges` and `lunges_held`.
Live (`COMBAT_LIFT=lunge`, instance `combat-1`): a level-2 spear against a husk 9 blocks off killed it with 8 lunges at full
health; a level-3 spear against a husk 3 blocks off held back 8 jabs that would have carried it through, then killed it at full health.
Those two runs predate the change below; the check's close row now expects the push to be used. Rerun after it: 2 of 2, both husks
killed in 8 hits at full health (8 lunges from 9 blocks, 1 from 3 blocks, none held).
A lone spear with Lunge always jabs this way. With a sword or axe carried too, see "Lunging in" below.

Arena fights showed the first version withheld jabs from every target: lancer against skirmisher on `crossroads`, 6 fights, 7 lunges
and 127 held. Holding back is now for creepers only, and the lancer lunges in every fight (1 to 5 times). **It still loses**: 0 of 8 since
the fix, 0 of 6 before. It lands 1 to 5 hits a fight to the trident's 5 to 8, and has no sidearm. The arena tally now carries
`lance_<move>` ticks and `charge_hits`, which showed 2 held-charge hits in 4 fights; why the charge rarely lands on a sprinting player is open.

**Lunging in (December 23).** With a swing weapon carried too, a Lunge spear jabs once from past a sword's reach, the push ends beside the
target, and the swing weapon takes over until the target is 6 blocks off again (`LungeLogic.open`, `Tactics.lungeFirst`; `LungeLogicTest`,
`TacticsTest`). The shield, which the lance style lowered on every tick, now stays usable once the swing weapon is out.
Lancer against skirmisher on `crossroads`, 1v1:

| Lancer kit and rule | Wins | Spear used |
|---|---|---|
| Spear only (label `p3-lancer`) | 0 of 6 | yes |
| Sword added, fought with alone (`p4-lancersword`) | 9 of 10 | never |
| Lunge, then the sword (`p5-lungein`) | 5 of 10 | 8 of 10 fights |
| The same with the shield fix (`p6-shield`) | 4 of 10 | every fight |

The shield fix did not show in the wins.

## Glide boost: wind charges thrown behind while gliding (December 22, combat slice 10, sixth part)

`glide_boost` (`GlideBoostLogic` pure, `GlideBoostTask`; tests `GlideBoostLogicTest`) takes off as the dive does (a rocket at a steep
pitch, wings opened by `DiveTask.openWings`), climbs to 12+ blocks, then throws wind charges behind and low in a chain 11 ticks
apart. One throw gains almost nothing (18.7 m/s against 21.0 plain); a chain of three reaches 26 m/s at about 57 blocks in the
recordings (`docs/MOVEMENT_MEASUREMENTS.md`), and live it peaked near 50 m/s. It refuses with `no_wind_charge`, `too_low` and the
dive's other take-off reasons, steers down once the ground is more than 24 blocks away and flares at 10, and lands with no damage.
The wings now open again: the jump key is held in mid air (row 89), so the task asks the player to start the glide itself
(parity row 93); this restored the dive and Riptide strikes.
Live (`COMBAT_LIFT=glide`, `combat-1`): chain, single and no-charge rows pass twice; dive 8/14/18, strikes (hit and miss), fights
against a moving husk and the lunge rows pass. The bots now choose it as an escape only (see below): `Glides.escape`.

### Glide escape: the guard flies off on wind charges when hurt in melee (December 22)

`Glides.escape` (pure, `GlidesTest`) prices `glide_boost` as an escape only: a threat within `MELEE_RANGE`, health at or under the
policy floor, wings worn, at least `MIN_CHARGES` wind charges and `MIN_ROCKETS` rocket (the climb to 12 blocks needs the rocket;
wings alone rise about a metre), and open sky above (`SKY_ROOM`, `Scenes.room`). `Guard` tries it before the pearl, so a bot holding
both glides (the rule is one method; change `Glides` to change the pricing). `GuardLayer` fills `Situation.glide`; the escape op's
`glide` flag makes `EscapeTask` hand the flight to `GlideBoostTask` away from the nearest hostile. Chasing with it is left out.
Live (`COMBAT_LIFT=glide-escape`, `combat-1`): hurt by one potion beside a husk, the defender glides off, survives the takeoff and
reaches the end of the escape alive; with two ender pearls also held it still chooses the glide.

## Pearl close: an ender pearl thrown to close on a foe too far to walk to (December 22, combat slice 10, seventh part)

`pearl_close` (`PearlCloseLogic` pure, `PearlCloseTask`, `PearlLanding.close`; test `PearlCloseLogicTest`) throws a held pearl at the
landing nearest a 4-block standoff from the foe, provided it gains at least `MIN_GAIN` (8) blocks and the landing is safe. It refuses with a
reason: `no_pearl`, `cooldown`, `low_health` (the pearl's 5 damage would leave the body under the floor), `too_close` (under 16 blocks, walking
is cheaper) and `too_far` (past the farthest flat throw, about 51 blocks, plus the standoff). The body's own teleport trips the runtime's
readiness guard, so a `Task` may now say `teleports()` and `tickAction` allows the `settling` state that follows its arrival.
Live (`COMBAT_LIFT=pearl-close`, `combat-1`): a husk 26 blocks off is closed to 2.8 blocks in 22 ticks for 5 health; `too_close` and `no_pearl`
refuse; an awake husk that walks at the body and fights back (`"awake": true` in a `LabKit` summon keeps its AI) is closed 26.0 to 3.25 blocks for
4.5 health and the body, with defense on, is alive at 15 health 100 ticks later. The `no_landing` refusal is not exercised live.

**Chosen by the attack job.** A foe farther than the chase distance, or out of sight, used to be walked to. `AttackJob` now prices the hop first
(`Pearls.close`: a pearl held, at least `MIN_HOP` 16 blocks, the body able to pay 5 health above its fight floor, at least 20 ticks saved over the
walk at the body's own pace) and calls `Body.pearlClose(x, z)`. A hop the body refuses or loses falls back to walking, and the pearl is not thrown
at again for 200 ticks. The ability is always on and priced, not toggled.

## Escape from inside a solid block (December 22)

- **What a player does.** A player stuck in a wall walks out through any open side, else digs the cheapest way: the head cell first (the eye is what suffocates), then the feet cell, then onward through the wall.
- **Where.** `EntombedLogic` (pure: `decide` over a small voxel view, a cost search over columns, open 1, solid 10, radius 12) and `BodyRuntime.escapeSolid`, which runs each tick the body has no route, task or scheduled order, and starts a `BreakTask` or a walk. The dig request carries the `pos` array the break op reads.
- **Why feet before the wall.** A neighbour dig from inside stone has no line of sight (the body's own feet cell lies between the eye and the neighbour), so the feet cell is cleared first.
- **Verified.** `EntombedLogicTest`; live `scripts/check-companion-entombed.py`: a body beside open air walks out, a body in solid stone digs out and lives at 20 health.

## The build plan follows the blocks that change (December 22)

- **What changed.** A placed or broken block used to rebuild the whole plan and everything the crew derives from it.
  Now `LiveRows` reads the world again only round the changed cells, `PlaceTable` holds what never changes in arrays by
  row, and a plan is one pass over those arrays. What the crew reads from the plan is kept by row in the same way: the want list and the work per column (`WantKeeper`), the zones (`ZoneKeeper`), the first of each open
  cell (`PlaceList`), and the board's cell lookup (`CellIndex`, plain arrays instead of a hash map of boxed numbers).
- **Same answers.** `PlanUpdateTest` and `KeepersTest` take whole builds step by step and compare every updated plan,
  want list and zone list with one worked out from nothing. `CellIndexTest` covers the lookup.
- **Timing, one body on the mansion (81,985 blocks), 3,000 ticks, 1,015 blocks placed** (`CrewTimingTest`, no
  profiler): p95 went from 265 to 44 ms, p99 from 351 to 103 ms, median from 0.66 to 0.19 ms. The slowest tick is still
  376 ms, and the first ten ticks together take 3.2 s, because the first plan is worked out whole. A tick has 50 ms, so
  about one tick in twenty is still near or over it. What is left is spread over the walk search, the load
  assignment and the local order. The timings are printed, never asserted.
- **The plan alone** (`PlanTimingTest`, mansion, 20 blocks a change): median 7.6 ms, p95 10.9 ms, against 1,101 ms from
  nothing in the same run.
- **Not run live.** These are simulator and unit tests; no live mansion build has been made with it.

## The live map, and the end of /legacy (December 29, B6, #83)

- **The live map.** Live activity shows the ground from above with every player on it, for the lab, play and arena server (it was dots on an empty square, for the arena server only). The mod's `GET /surface` paints the loaded chunks in the game's map colours (`SurfaceMap`, `LiveSurface`); `mclab.dashboard_live` serves `/api/live` and `/api/surface`. See LAB_UI.md "The live map".
- **Use my position** on every position field: the start of a gather or build run, an arena's corner, a combat spot.
- **`/legacy` is gone.** What only it could do is on the History page: two to four runs side by side, and a house build against an earlier run (`ui/src/compare.ts`).
- **Found on the way.** The header gave the default lab's address when the dashboard ran on another instance. On a phone the eight team buttons under Who's here ran off the screen, and three browser tests still expected two teams of two (since `c6e5a944`).
- **Verified.** `SurfaceMapTest`, `tests/test_dashboard_live.py`, `ui/src/live.test.ts`, `ui/src/compare.test.ts`, all browser tests on both screen sizes. Live on an instance of its own: the placement mission followed on the map, a natural world (256 x 256 blocks in 13 ms) and the Nether.

## Lab dashboard parity with /legacy (B6)

- **Stop an inspection hold.** A run started with `--inspect` or `--stage` holds the world until `<run folder>/STOP` exists. The live view shows "Stop and release the world" while the run's stage is `staged` or `inspection`; it posts `/api/release`, which accepts only a folder directly under `results/companion` whose progress is in a hold stage, and writes `STOP`.
- **Schematic convert and run delete.** The History tab converts a `.litematic` through `/api/convert` and shows size, materials and flags; an opened recent run has "Delete this run" (`/api/delete`; folders cited in docs are kept).
- **Verified.** `tests/test_dashboard.py -k release_hold`, `ui/src/model.test.ts`, `ui/src/forms.test.ts`; live: Arena duel started from the React UI on its own instance, red won in 13.9 s.
- **Arena designer in the run form (December 22).** Under the Arena picker, "Design a new arena..." opens a form (name, size, players per team, mobs, cover, floor, walls, ...). `POST /api/arenas` writes `arenas/<name>.json`, the arena list reloads and the new arena is selected. Since December 23 the mod lays it out (`core.arena.design.CustomArena`, design `custom`; needs the arena server running) and only a plan `PlanValidator` passes is saved. The form refuses a roster larger than the arena holds ("Team red has 3 players; this arena holds 2 a team"). Tests: `CustomArenaTest`, `tests/test_arena_design_api.py`, `ui/src/*.test.ts`.
- **Live proof (December 22, arena instance, from the 8770 dashboard).** Designed arenas `dash_pit`, `dash_open`, `dash_big` (60x40x24, 12 a team), `dash_pill`, `dash_walls` all accepted by the game; `dash_pill` PvP 3v3 from the React UI ended `passed` (blue won, 13.3 s); `lagoon` (41 high) PvP 2v2 from the UI ended `passed` (blue won, 18.5 s).

## Enchantments in combat and gear choice (December 22)

- **Own gear.** `Weapons.landed` prices Sharpness, Smite, Bane of Arthropods, Breach, Density, Wind Burst and now Fire Aspect
  (4 s of burn a level at 1 damage a second, past armor, nothing on `Profiles.FIRE_IMMUNE`). `GearLogic` (the armor dresser)
  ranks pieces by threat-aware protection (Protection, Fire, Blast, Projectile, Feather Falling) and Unbreaking.
- **An opponent's gear.** The body reads another's armor as a player does: points and toughness from the bars, and the enchant
  glint of each worn piece, not its levels. `Armor.seen` assumes Protection IV (4) for each glinting piece, so a bot weighs
  a glinting diamond foe as heavier than a plain one without knowing the exact enchant. Tests: `ArmorTest`, `WeaponsTest`.
- Bow and trident: `Weapons.landed` prices Power (arrow base 2 + 0.5 a level + 0.5, at full-draw speed 3), Flame (a 5 s burn past armor,
  none on fire-immune mobs) and Impaling (+2.5 a level on `Profiles.AQUATIC` mobs), so weapon choice, `best(kit, BOW)`, hunting
  and sniping see them. Tests: `WeaponsTest`.
- Feather Falling: `Body.fallProtection()` (live: `EnchantmentHelper.getDamageProtection` against the fall source) flows through
  `Scenes.Gear` into `Scenes.fallBody`, so a smash is planned with the worn boots' protection, as the live body already
  re-checked it. Tests: `ScenesTest`, `FallDamageTest`.
- Not yet priced: crossbow (Multishot, Quick Charge, Piercing), Punch, Knockback, Infinity, Channeling.
- Live proof (December 22, own instance, hard difficulty, `scripts/combat-trial.py --kit E`, enchanted netherite kit with a Power 5 bow): zombie killed in 2.2 s with 2 crits and no damage taken; skeleton killed by one bow shot in 1.3 s; blaze killed by one shot in 3.1 s; drowned ended `defense_clear` with 0 hits both runs, because the bot's deliberate "drop" push knocked it off the platform (not a pricing fault). Trials `results/companion/trials/20261222T1803*Z.json` and `20261222T180412Z.json` (git-ignored). Arena duels (December 22, shared `arena` instance, `arena-hunt.py --team-kit`): paladin beat fighter in 5.3 s (30.3 dealt, 2.3 taken), so the Sharpness V and Protection IV kit wins against a glinting foe. The foe-armor price itself is not in any event payload, so only the outcome is proven live; the pricing is unit-tested (`ArmorTest`) and wired through `LiveEntities.armor`. Skirmisher (Loyalty II trident) lost to fighter in 6.5 s (21.3 dealt, 31.5 taken): the foe closed in, so the trident was swung in melee (`shots` 0), as `Tactics` throws a Loyalty trident only at a foe that keeps out of melee. A live Loyalty throw therefore stays unproven (needs a ranged-keeping foe) and no plain-diamond control was run. Role presets one by one were not run live.
- Boss combat tooling (December 22): `BossPlan` phases a wither fight (wait out the build and its blast from 16+ blocks for 280 ticks, bow while at least half health, melee once powered). An api-only `boss` attack order lifts the never-engage set for that one order (`AttackJob` senses a boss from 32 blocks). The operator-only `boss_scene` op (play instances only, never an MCP tool) stages the `pit` scene and builds the wither in it; `scripts/combat-trial.py --mobs wither --scene pit --kit E --crew N` runs it. `mcplay`/`mcarena` force their own instance, so a separate body-only instance (`mclab instance create`) is needed for boss trials.
- Live Wither result (December 22): one bot, kit E, Hard, pit scene, 10 repeats (trial `20261222T220010Z`): 9 fights started, **8 killed the Wither** (38.6 to 54.3 s, median 47.3 s), 1 ended `lost` with 334.8 damage dealt (cause not established), and 1 repeat never set up (`scene_blocked_by_block_entity`). The first runs that day won 0; the bow's steep arc and healing under fire changed that. The bot died of the lingering wither effect after at least two of the wins; it now drinks milk to clear it (kit E carries two buckets), seen live in the next trial. Crews of 2 and 4 are not measured with the new code.
- Wither recheck with the pit's ground relaid between repeats (December 22, trial `20261222T231439Z`): one bot, kit E, Hard, 4 repeats on the same spot: **4 of 4 killed the Wither**, no deaths, 87.6 to 91.2 s (median 87.8 s). Slower than the 47.3 s above because the bot now shoots first (10 to 12 arrows, where that trial fired none), and each bow phase ends in a retreat at low health to heal and drink milk before it rejoins. The milk was drunk live; one drink was followed by a fresh Wither effect. Faster again needs fewer skull hits while shooting. The trial figures now leave out repeats that never started a fight.

## The Ender Dragon on the real End island (December 23, 2026)

- **Result.** One bot, kit E, Hard, the game's own island (`end-island` scene), four fights on one build (trial `20261223T081602Z`, commit `89cbf0d7`): **4 of 4 killed the dragon**, no deaths, 217.9 to 297.8 s (median 271 s), 1.1 to 7.3 damage taken in a whole fight, 20 health at the end of each. It shot 10 of 10 crystals in three fights and 9 in the fourth. One more fight after merging main won in 194.0 s on 20 health (trial `20261223T085322Z`, commit `f59e9530`).
- **How it got there.** Earlier builds the same day won 1 of 3 (`20261223T064208Z`), 1 of 2 (`20261223T071209Z`), 2 of 3 (`20261223T072103Z`) and 2 of 4 (`20261223T074332Z`), and one timed out (`20261223T065835Z`). Each loss had a cause that was fixed before the next run: rows 121 to 136 of the [fix parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md). How the fight is played is in [COMBAT.md](COMBAT.md).
- **Not covered.** The fight starts on the island, so the obsidian platform and the bridge across are not played. One bot only, and four fights are a small sample. A bot knocked into the void is not rescued, although it carries pearls. Seen once and not explained: a bot stood boxed in on a caged pillar for about 700 ticks (it won that fight).
- One reporting fault was fixed after those four fights, tested offline: a dragon that died as an attack ran out of time was reported as `lost` by the job (three of the four). The trial counted it as killed from `kill_types`.
- Tests: `BossPlanTest`, `AttackJobTest`, `CrystalCageTest`, `AttackSimTest`, `CloudLogicTest`, `CombatLogicTest`, `TrialLogicTest`, `RouteGeometryTest`, `CrowdTest`, `NavigatorReplanTest`, `tests/test_combat_trial.py`.

## Arena abilities live pass (December 22, 2026)

- **Fight clock waits for a flight.** Arena attack ops carry a 60-tick budget; a Riptide launch (charge, spin, rise, ~23 descent ticks) used it up, so `FightLogic.endReason` returned `timeout` mid-flight and the mace never struck (12 launches, ~49 damage). The clock now waits while a launch or dive is in the air (`endReason(..., inFlight)`); health still ends the fight. `fly_log` shows an `ended: interrupted` row when a flight was still going at the end. Checked in `FightLogicTest`; live on `lagoon`: a diver launch reaches the strike phase with `struck: true`.
- **Loyalty live-verified** (hall, skirmisher vs `skeleton*2`, 3 runs): 3/3 wins, 22 throws, 17 returns, 120 damage dealt, 23 taken.
- **Spear:** iron 83% kill, stone 67%, wooden 0% by fight; a hit-and-back-off step cut stone to 20% and was rejected and reverted. The bot stays in melee range with a spear.
- **Pearl and glide escapes** are gated by the fight (blinker vs lancer 3/3 and crash_site blinker vs archer 2/2 took no hop): a bot does not use an ability merely because it holds the item.
- **Arena `lagoon`:** sealed pool deck for the Riptide diver; water bucket in kits; rain counts as wet.

- **Dive strike over water (2026-12-22):** the dive's landing forecast (`SmashLogic.clearance`) now stops at the first water the body will enter, because entering water resets the fall and the one-tick strike window used to pass unused above a pool (lagoon: 8 launches, 0 strikes). Live lagoon diver vs archer: 3 of 3 launches struck and won (kill-ending strikes show as `interrupted`, `dealt 0` in the fly log because the fight ends before the flight settles).

## Guard job, beds and night fights (December 23, #82)

- **Guard:** live, from 16 blocks off the bot went for a husk near the guarded player and returned to its post.
- **Creepers:** two at once won 8 of 8 and three at once 3 of 3, all at full health (before: 2 deaths in 4 fights).
- **Nights on hard, about 70 to 90 monsters counted:** two armed bots stood in the open for 240 s and ended at 18.6 and 20 health. Walking
  between two points for 200 s they killed 47 and died once (21 kills and 7 deaths before the fixes, 35 and 2 without the eating fix).
  A bot that died came back empty-handed and hid, so the counts after a death are not like for like. Unarmed, both lived by digging in.
  These are single runs, not a qualification.
- **Beds:** two bots slept side by side and the night was skipped. A husk woke a sleeper, which killed it at full health, walked back and
  picked its bed up. A gathering bot turned to a husk and then finished 40 of 40.
- **Beds with a real person** (December 30): Marc slept near four bots. The guard and the idle ones went to bed too, and all got up in the morning.

## The build job pours water and lava (December 23, #102)

- **What it does.** Water and lava sources are poured, and a waterlogged block is placed and then filled. A cell whose target
  is waterlogged is done only when it is. How it goes about it: [BUILDING.md](BUILDING.md#water-and-lava).
- **Offline.** `BucketsTest`, `PourRulesTest`, `PourSimTest`, `ReachCheckPlaceTest`. `MansionTemplateTest` plans all 499 of the
  mansion's sources and fills them from two buckets.
- **Live ops.** `scripts/check-buckets.py`: 17 of 17 (`results/companion/20261223T050026770493Z`): pour, waterlog, scoop, and
  each refusal.
- **Live build.** `tests/fixtures/schematics/pool.build.json` (15 water cells, two waterlogged stairs, one lava cell) with two
  water buckets and one lava bucket in the chests: 120 of 120 blocks right in 33 s, none wrong
  (`results/companion/20261223T050244425784Z`).
- **Known limit.** When a template's wet cells never touch (the tower's 43 waterlogged stairs), the job asks for one water
  bucket per cell: it does not look for water in the world.
- **Not run live.** The mansion and the dome, and bubble columns over soul sand or magma.

## The build job hangs frames and paintings, dresses armor stands and sets minecarts (December 23, #109)

- **What it does.** The build file carries what hangs and stands (dome: 417 frames, 20 armor stands, 4 hopper minecarts;
  tower: 23 frames, 15 armor stands, 10 paintings) and the crew puts each up with its item, armor or load. How:
  [BUILDING.md](BUILDING.md#frames-paintings-armor-stands-and-minecarts).
- **Live op.** `scripts/check-furnish.py` 19 of 19 (`results/companion/20261223T074326969554Z`).
- **Live build.** `tests/fixtures/schematics/gallery.build.json` (four frames, a glow frame, a painting, two armor stands, a chest
  minecart, a minecart) by two bots: ten of ten in 26 s, each at the first try (`results/companion/20261223T074333724152Z`).
- **Known limits.** The dome's fifth hopper minecart stands off its rail and is left out (flag `no_rail`). The picture of a painting is chance in survival. A stand has no arms, pose or held items: a player cannot give them.
- **Not run live.** The dome's and the tower's own.

## A build stops in the wrong place and lists its special items (December 23)

- **Wrong place.** A protected cell or somebody's container anywhere in a build's area ends the job in its first tick, naming
  each cell and what is on it. Live: `results/companion/20261223T164736714060Z`, two supply containers in the margin.
- **Special items.** Named at the start, used when the chests hold them, else left out and listed at the end by cell; the
  build is `DONE`. Live: `storeroom` with none in stock, 97 of the 97 other blocks right, the pot, the banner and three
  named stones listed (`results/companion/20261223T165655570071Z`).
- **Blocks that face the player's look** (barrel, dispenser, dropper, piston, observer, crafter) are placed from where that look
  makes the drawn facing. A barrel facing up had held up the first live run until its time limit.
- **The large house's file** now has the drawing's item frame and four paintings. Both builders hang them.
- **Known limits.** A finished build stays protected, so a second order for the same house is refused: a special item left out
  is added by hand.

## The build job fills containers and writes signs (December 23, #106)

- **What it does.** The build file carries what containers hold, what signs say and which exact item a block is placed from;
  the crew fetches it, fills slot by slot and writes both sides of signs with dye, ink and wax. How:
  [BUILDING.md](BUILDING.md#contents-and-signs).
- **Live ops.** `scripts/check-fill.py` 18 of 18, `scripts/check-signs.py` 17 of 17.
- **Live build.** `tests/fixtures/schematics/storeroom.build.json` (double chest, barrel, hopper with named filter items,
  lectern, chiseled bookshelf, furnace, jukebox, pot with a sherd, patterned banner, four signs) by two bots: 99 of 99 blocks
  right in 26 s with no refused placement, and every slot and every sign as in the file
  (`results/companion/20261223T065938845612Z`).
- **Known limits.** Patterned banners, sherd pots, named and enchanted items must be in the chests: nobody makes them. A sign
  waxed with other words is not taken down. Two single chests already standing where a double one is drawn stay single.
- **Not run live.** The dome's 1,702 containers and the tower's 13.
- **A fighting bot no longer drowns (2026-12-23):** a fight steers the body, so the runtime's tread-water hold never ran and
  both bots of lagoon match 20261223T090458026962Z took 34 drowning damage on the pool's bed. The fight now keeps the body
  afloat in water over its head and swims at its target or out onto the bank (`FightSwim`, shared with the simulator's fight).
  `PoolFightTest` drowns without it. Live, on the arena server: twelve lagoon matches with no drowning damage; in the three
  sword matches of `results/companion/arena/20261223T094833Z.json` MCBot was in the pool in 310 of 645 samples and its head was
  never under for more than 0.8 s. Not seen live: a long bow fight from inside the pool, as in the original match.
- **A team's rules run in the Java fight (2026-12-23):** `Squad` (`SquadTest`) gives every bot the same call, help for a dying mate, role
  preferences and the medic's heals; `AttackJob` asks it. Live matches and what they do and do not show are in
  [TEAM_COORDINATION.md](TEAM_COORDINATION.md): raid ladder 12 matches, 2v2 34, two bots against `vault-raid` won 3 of 3.

## A build goes on after a restart (December 23, #80)

- **What it does.** A survival or a creative build asked with `survives_restart` is saved with the world and goes on when a bot of
  its crew is back. A companion's build always is. How: [BUILDING.md](BUILDING.md#after-a-restart).
- **Tests.** `ResumeSimTest` and `CreativeResumeTest` cut builds short again and again and end with the same house as an
  uninterrupted one; `verifyServerProjects` and `verifyLastingJobs` cover the files and the waiting.
- **Live.** `scripts/check-build-resume.py`, 12 of 12 (`results/companion/20261223T161105038193Z`): `small-house` in survival and in
  creative, a stop about a third in and a killed server past half way. Both ended complete with nothing temporary standing.
- **Through a companion.** The same house ordered over the control API: the server stopped at 34 of 84, the host took the build up
  again when the bot was back, and it ended complete (one run, December 23).
- **Found live.** A bot always came back in survival mode, which ended its creative build. With `keep_state` it now keeps creative.
- **Not run live.** A crew of several bots over a restart, a build with chests to fetch from, and
  anything the size of the mansion.

## Templates of millions of cells (December 23, #104)

- **What it does.** The dome, the tower and the mansion load and start a survival build job in 512 MB (`BigTemplatesTest`). How the
  template is stored: `TemplateCells`, `BoxCells`, `FixedCells`. What the converter leaves out: [BUILDING.md](BUILDING.md#the-template).
- **Measured** with `BigTemplateBenchTest` (`:building:bench`, simulator, one body, MacBook, each build in its own JVM; before is main of
  December 23, all three in one JVM). "Plan" is the plan after 20 changed blocks, median; "job" is the heap held after 400 ticks.

| Build | File | Load | Template | Plan | Job |
|---|---|---|---|---|---|
| Mansion | 2.6 to 0.05 MB | 106 to 25 ms | 74 to 2 MB | 2.6 to 2.6 ms | 211 to 50 MB |
| Tower | 10.0 to 0.2 MB | 340 to 67 ms | 277 to 9 MB | 9.7 to 10.3 ms | 782 to 197 MB |
| Dome with its hill | 10.9 to 1.2 MB | 340 to 99 ms | 280 to 11 MB | 149 to 31 ms | 1,074 to 388 MB |
| Dome alone | 1.2 MB | 109 ms | 9 MB | 14 ms | 131 MB |

- **Ticks.** The first ten together take 1.0 s (mansion), 1.4 s (tower) and 2.3 s (dome, with or without its hill): the server stands
  still that long once. After that p95 is 10.6, 0.3, 108 and 4.6 ms, the slowest 84, 179, 130 and 126 ms. The body
  mostly fetched and walked in those 400 ticks, so a tick that places blocks costs more than the median says. The dome with its hill
  goes over 50 ms whenever a block changes.
- **What stood in the way besides the template.** Walk rules, every step order and every gather errand copied the template's blocks (an
  errand of more than 32,768 was refused); the site plan read the whole box again for each block dug (now `SiteKeeper`, by column); cells not
  loaded were all read every tick (now one a chunk); a request was limited to 256 KB and a template to 32,768 cells and 256 a side.
- **After a restart.** The request with its template is written once per build. The progress written with each world save was 0.2 kB
  right after a start; it grows with a bit per template cell for the blocks placed, before gzip.
- **The creative builder** no longer copies the template. With the crews' layers its ticks fit (`BigCreativeBenchTest`, simulator, 1,500
  ticks after the first block; they were 173 ms on the dome alone and 274 on the tower with one bot):

| Build | Bots | Height standing at the start | Median | p95 | Slowest |
|---|---|---|---|---|---|
| Dome alone | 1 | none | 0.3 ms | 1.0 ms | 41 ms |
| Dome alone | 10 | none, 40%, 80% | 2.4, 1.7, 1.3 ms | 6.4, 4.6, 3.1 ms | 32, 12, 60 ms |
| Tower | 1 | none | 0.6 ms | 2.4 ms | 19 ms |
| Tower | 10 | none, 50%, 90% | 5.0, 3.5, 1.5 ms | 24.8, 5.7, 4.6 ms | 45, 26, 31 ms |

  Before that the job takes 1.2 to 1.7 s to start, in one tick, and reads the box for 16 to 44 s of game time with single ticks of up to
  281 ms. It holds 73 to 169 MB.
- **Not run live.** All of this is the simulator and unit tests: no server has been given one of these files yet.

## Creative crews (December 23)

- **What it does.** Any number of creative bodies build one plan together, with no roles, and never touch. How:
  [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#crews). `scripts/run-build.py --creative --bots N`.
- **Tests.** `CrewTest`, `LayersTest`, `HouseTest` (the large house with 1, 2, 3, 5 and 10 bodies, failing when two touch) and
  `CreativeResumeTest` (a crew over restarts). The mansion offline: `:creative:crewBench`.
- **Live.** The large house in 67 s with ten bodies against 277 s with one. Times, tick times and what was left out:
  [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#proven-live).
- **Found live.** A look along the exact edge of a block counted as clear, and a flower was aimed at in the middle of its block
  though the game shifts it. Two lab servers with natural worlds at once swapped their settings files.
- **Not run live.** The mansion, and a crew over a restart.

## The creative builder does what the survival builder does (December 23)

- **What it does.** Water, lava, waterlogged blocks and cauldrons, container contents, sign text, exact items (a patterned banner), item
  frames, paintings, armor stands and minecarts. How: [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#water-and-lava).
- **Shared.** `Contents` and `CellData` moved from the building unit to `mcb-core/base`; both builders keep what is done with them.
- **Live.** `fitted-room` has all of it: one body in 62 s, two and three as well. The one-body run's contents, signs and entities were read
  back from the saved world with `scripts/analysis/check_fittings.py`. `house-large` with its frame and paintings:
  2, 5 and 10 bodies, every cell right; the last run (`20261223T173231070886Z`, five bodies) with the very pictures that are drawn.
- **Found live with crews, and fixed for both builders.** A ray exactly along the edge of a block counted as sight (`Sight`). A dig on the
  rim of a flower hit the block behind it, over and over (`BreakTask`).
- **Not run live.** Contents and carts over a restart, and a pool deeper than three layers.

## Portals, fire, candles, plants and trees in both builders (December 23, #107, #108)

- **What it does.** Both builders stack and light candles, light fires and nether portals last, and grow crops, tall plants, columns
  and plants under water with bone meal (`core.tend`). The survival builder grows a schematic's natural trees from saplings
  (`mclab schematic convert --trees drawn` has it copy them). How: [BUILDING.md](BUILDING.md#fire-portals-candles-and-plants) and
  [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md).
- **Offline.** `TendTest`, `TendSimTest`, `GardenSimTest` (one and three bodies), `TendedBuildTest`, `ResumeSimTest` and
  `CreativeResumeTest` (a fire that was lit and went out is not lit again after a restart), `tests/test_tree_shapes.py`.
- **Live build.** `tests/fixtures/schematics/garden.build.json` (portal, fire, candles, candle cake, crops, tall grass, a vine, a pond
  with kelp and seagrass, an oak). Two bots in survival: 349 of 349 in 112 s (`results/companion/20261223T181813442177Z`). One bot in
  creative: 418 of 418 in 43 s (`results/companion/20261223T181715592377Z`). What differs from the file is meant to: the grown
  oak's crown in survival, ages nobody can see, and two lengths of vine that hang free, which nobody can put up.
- **Known limits.** In survival, plants on the floor of a straight-walled pool three or more deep end as `no_stance`. A tree
  somebody shaped by hand, and every spruce, acacia, dark oak, cherry and mangrove, is copied block by block.
- **Not run live.** The dome with its 117 trees to grow, and an end portal (the eyes have a rule; no test builds a whole one).

## The mansion, live in creative (December 23)

- **Result.** Ten bodies, 81,981 of 81,981 blocks, 19:13 (`20261223T190332544345Z`). Numbers: [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#proven-live).
- **Wide sites.** A job holds its site's chunks (`JobContext.hold`, `SiteChunks`: tickets that run out by themselves), and reads a chunk
  that loads late (`Away`). Before, what was not loaded at the start failed the build at its end. `region_dump` is asked for in parts, so
  the final snapshot has the whole site. A creative run lays no chests and is not bound to the lab kit's clear.
- **Found by the first run** (`20261223T181517586604Z`, 80,650 blocks): covered grass was put back again and again (`Turf`), buttons and
  torches were clicked on the wrong wall (`ClickRules.held`), a door's hinge was left to chance (`DoorHinge.made`), wrong door halves in the
  file (`Halves`), and creative bodies plugged their own pools with dirt (`LeakPlug`). A block refused because a body was in it is
  now `entity_in_way`, which is waited for.
- **Found by the simulator.** A body flew to one stand over and over because another hovered in its view, and all waited for it. The
  recessed step of a stair counted as something to place against. What failed is now tried once more at the end: the live run's last block needed it.
- **Tests.** `CrewTest`, `CreativeBuildJobTest`, `TurfTest`, `HalvesTest`, `ReachCheckPlaceTest`, `JobHubKindsTest`, `test_jobs_client.py`; `:creative:crewBench`.
- **Not done.** The survival builder does not hold its site's chunks, accept covered grass or mend door halves.

## The bots chat from the mod (December 23, #141)

- **What it does.** What the Python talker did: a named or engaged bot answers, a stop word stops at once, the model works through the
  intents as tools with the speaker's permissions, group calls are answered in turn, a job from chat is reported when it ends. How:
  [COMPANION.md](COMPANION.md#chat).
- **Where.** `mcb-core/chat` (`ChatDesk`, `Talker`, `OpenAiChat`, no Minecraft types, no threads), mcb-body `ServerChat` and
  `HttpChatModel`, and the host's half `companion_chat.py`. Wire: `POST /chat` and the events `chat_tool`, `chat_turn`, `bot_said`.
- **Deleted.** `companion_talker.py`, the fleet's routing and hand-off between talkers, and the log of when the Python process sent the
  body nothing (`silence_watch.py`, `silence_gaps.py`, the digest's `silences`). `llm_chat.py` keeps only which backends there are.
- **Tests.** `ChatDeskTest`, `ChatWordsTest`, `OpenAiChatTest`, `JobNewsTest`, `ServerChatTest`, `HttpChatModelTest`, `tests/test_companion_chat.py`.
- **Live.** On an own offline server with two bots and two scripted players (a small protocol client): a question, "follow me", a walk with
  its "I'm there!" at the end, `/mcb ask` to both bots answered in turn, an `external` bot left alone, a stranger who got no job and could
  not stop anyone. The usual model server was down that day, so the bot said it could not think, and "stop" still ended a walk in
  the same tick; the rest ran on `gpu-docker-qwen3`.
- **Found live.** "Stop" while the model was still working on "come to me" was answered "Stopped.", and then the bot set off. The Python did the
  same. A stop now drops the orders a bot is still thinking about.
- **Not run live.** Teams and the captain, and the usual model.

## Python the mod already covers, deleted (December 23)

Every Python item left was compared with the Java; what had a Java twin or no user is gone, with its tests:

- **Arena requests.** Waves, respawns and team mobs are checked by the mod alone (`WaveSpec`, `ArenaRespawns.Config`,
  `ArenaAlliedMobs`), covered by `WaveSpecTest`, `WavePresetsTest` and `ArenaLogicTest`. `arena-hunt.py`, `mcplay arena` and the
  dashboard pass them on and print the mod's refusal. A wave with a mob that is not allowed is now refused when the match
  starts, not when the dashboard form is checked.
- **Game data.** `knowledge.py` keeps items, blocks and ore heights; recipes, drops, tags, mobs and foods are `GamePack`'s.
- **Lab code nobody ran.** The last golden data generator, the episode ledger writer, the dashboard's migration batch panel, the
  launch record cleanup, `build_plan`'s block lists, and helpers without a caller. `prune` still trims old ledgers.
- **Kept, though only tests call them:** `scaffold_challenges.bridge_turns` / `bridge_length` (they prove a challenge can be
  solved), and constants the tests check against the mod or the catalog (`GIVE_CAP`, `KIT_GROUPS`, `INSTANT_INTENTS`).

## Creative builds of any size (December 23, #105)

- **Result.** The tower's 337,464 blocks come out right in the simulator with ten bodies, in two runs of about 86,000 ticks.
  So do all 206,176 cells of the dome without its hill, in about 104,600 ticks.
- **A crew over restarts**, live: `scripts/live-build.py`, `house-large` with ten bodies, the server stopped once and killed once.
- **The air as a map** (`Spaces`), cells without a stand remembered (`Hopeless`), the last plots shared, a buried room worked in one visit,
  planning cut off after 20 ms a tick (`within`). How and why: [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#crews), [DECISIONS.md](DECISIONS.md).
- **Set by hand.** `Dials`: repeaters, comparators, notes, levers and the like are clicked until they match. Gates, shulker boxes,
  coral and lanterns that are whole blocks were wrong before; `scripts/analysis/sample_board.py` makes a board with one of every kind.
- **The hill's trees, closed caves and hollow slopes** go with the hill (`terrain.py`), and sand that stays keeps what it lies on.
- **Found by the simulator.** Digs that took out what only filler brings back, filler of one body used by another, idle bodies in a room
  about to be closed, and two bodies in each other's way each kept a crew busy for good over a few blocks.
- **The simulator** breaks both halves of a door, and sand stays on a rail or a torch, as in the game.
- **Tests.** `SpacesTest`, `HopelessTest`, `DialsTest`, `CrewTest`, `FittedBuildTest`, `ReachCheckPlaceTest`, `SimWorldTest`, `test_terrain.py`.

## Creative bodies place while they fly (December 23)

- **Result.** In the simulator ten bodies build the tower in 49 minutes instead of 72, twenty in 29, every block right. Numbers for all plans:
  [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#measured-offline); how: [Little flying, much placing](CREATIVE_BUILDING.md#little-flying-much-placing).
- **Live**, ten bodies: the mansion in 11:47 instead of 19:13, `house-large` in 34 s instead of 67.
- **Slower on purpose.** Bodies climbed at .5 blocks a tick, faster than a player can. They now climb at .375 (`FlySpeed`).
- **Found by the simulator.** A body on its way home turned back for a cell it had aimed at long before. Crops went on dirt that was still to be tilled.
  Water that was given up was waited for until the job broke. A dig opened the way for a body but not its view, so the back of a sign in a present stayed blank.
- **Tests.** `CrewTest`, `CreativeFlightTest`, `TallyTest`, `FlySpeedTest`, `BasinsTest`, `FittedBuildTest`, `TendedBuildTest`; `:creative:crewBench` prints where the ticks went.

## Ore at its own height (December 23, #138)

- **Result.** A bot that sees none of the ore it needs digs down to the height where that ore is most common, takes what comes into view
  on the way, and climbs back out. The rule and the heights are in [GATHERING.md](GATHERING.md#ore-that-is-out-of-sight). It replaces
  `best_y` in Python, which is deleted.
- **Checked against the game.** All 40 ore entries of `ores.json` are the ones in the 26.3 server jar.
- **Live, survival, seed 42424242** (`20261224T005800621550Z`): from the surface at 66 down to -15, three diamonds, back up, and into the
  chest beside the start, in 10,844 ticks (9 minutes) at full health. It opened the chest from the top of its own staircase, 5 below.
- **Five trips before it found diamonds and did not get home**, each for a cause that is now fixed or filed: a stand-off with a spider while unarmed
  ([#147](https://github.com/marcmontecalvo/mcb/issues/147), open), ways home through caves and streams, and a straight climb given
  up after one failed step. What each taught is in the parity matrix, from "A bot that saw none of the ore".
- **Tests.** `OreHeightsTest`, `OreDepthTest`, `NavigatorPartialRouteTest`, `NavigatorStalePlanTest`; live cases `diamond_deep` and `redstone_deep` of
  `scripts/check-gather-job.py`. They are in the battery.
- **Known limits.** Overworld only. No torches are placed. A climb takes about 5 seconds a block.

## A cornered bot does not stand there (December 24, #147)

A bot with no weapon that cannot get away from a monster fights it with the tool in its hand, and goes on with its job when neither can
reach the other ([rules](COMPANION.md#self-defence)). Live in `results/companion/20261224T031837547896Z`, by
`scripts/check-companion-jobs.py --only cornered cornered_apart`: in a stone dead end, and with iron bars between the two, the bot
killed the cave spider with its pickaxe and finished its walk both times. In `20261224T033900989369Z`, the merged build, it dug out,
passed the spider and finished its walk without a fight. That run also has the first live pass of `guard_player` and `guard_post` (#82):
their setup put the husk out of the guard's range, and on top of the leader. The other cases passed in `20261224T033424391678Z`. Not
seen live: the last stand at the health floor.

## The giant base, live in creative (December 24)

- **Result.** Ten bodies, 206,166 of 206,169 cells of the survival base dome without its hill, with its redstone, farms, portal and filled
  containers. Numbers and passes: [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#proven-live).
- **Fixed on the way** (parity matrix, rows 176 to 188): double chests beside an ender chest or under a whole block, chorus and cave plants,
  paths and hanging signs clicked on the right side, banners and water on signs, torches over a cave, a crew that a redstone clock kept
  waiting, and a job that never ended because vines grow and machines move.
- **The job says what it waits for** (`waits` in its snapshot) once 5,000 cells or fewer are left.
- **Tests.** `CrewTest`, `TendedBuildTest`, `FittedBuildTest`, `BasinsTest`, `ReachCheckPlaceTest`, `BlockTableTest`, `SimWorldTest`, `tests/test_terrain.py`.
- **Known limits.** In [ROADMAP.md](ROADMAP.md#big-builds).

## The tower and the dome from an empty world again (December 24)

- **Result.** The tower: 337,464 of 337,464 in one pass of 55 minutes. The dome without its hill: 206,164 of 206,169 in four passes. Numbers:
  [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#proven-live).
- **Copper keeps its color.** The converter builds bare copper waxed (`schematic.wax_copper`); copper that has aged in a plan with bare copper is left alone.
- **Fixed on the way** (parity matrix, rows 189 to 193): one cell that never has its turn no longer costs the hoppers and levers theirs, a block that a
  piston pushes away is put back twice at most, and what is lost while the failed cells are tried again has its turn too.
- **Tests.** `PatinaTest`, `CrewTest`, `FittedBuildTest`, `ReachCheckPlaceTest`, `tests/test_schematic.py`.

## Redstone devices that are proven to work (December 24, #112)

- **Result.** One bot built a repeater clock and a button dispenser in creative, used their switches and saw them work
  (`20261224T192023757595Z`, 10 of 10): the lamp turned 11 times in 200 ticks and stopped with the lever, each press gave one loaf.
  Then an iron door with buttons and a two by two piston door (`20261224T192830870166Z`, 10 of 10), and an item sorter that put
  every item of two mixed loads into the right chest (`20261224T193503663967Z`).
- **GameTest harness** in `mcb-lab` (`runGametest`, part of its build): the game's own test server, headless, in seconds.
- **One trial for all.** A device's drawing says how to tell that it works; the GameTest and the bot run the same steps. [REDSTONE.md](REDSTONE.md).
- **Fixed on the way.** A creative body that had flown could not walk (parity matrix, row 194). The first piston door stuck at some places in
  the world and not at others; the new one does not ([REDSTONE.md](REDSTONE.md#the-same-trial-three-times)).
- **Tests.** `DevicesTest`, `TrialTest`, `TryDeviceJobTest`, `DeviceTests`, `RedstoneBasics`; live `scripts/check-redstone.py`.

## The survival builder sets a circuit by hand (December 24, #111)

- **Result.** All five devices built in survival from a chest, each tried by the bot and working (`20261224T194746461875Z` for the clock,
  `20261224T194821995838Z` for the others, 20 of 20). The clock takes 132 ticks, the piston door 602.
- **What was missing.** The builder asked for a repeater with a delay of four in one click, which no click gives, and left out levers that are
  drawn on. It now uses the creative builder's rules (`Dials`), throws levers last, and leaves lamps and piston arms to their power. Matrix row 195.
- **Tests.** `StatesTest`, `RedstoneSimTest`; the simulator now refuses such a click from a survival body as well.

## Sorting systems (December 24, #115)

- **Result.** A sorting system for three items, built in survival in 914 ticks and in creative in 116, sorted two mixed loads with every item in its
  chest (`20261224T200508425940Z`, `20261224T200644633538Z`). A sorter for gold ingots in place of iron, turned a quarter, did the same
  (`20261224T200738531354Z`).
- **Devices take items.** A job's `with` names them; one that does not stack to 64 is refused, since a sorter counts on how full its hopper is.
- **By name.** `/mcb build repeater_clock` and the `build` tool know the devices. Offline tests only.

## Asked for by name, and a sugar cane farm (December 24, #115)

- **By name, live.** The companion host was asked for `repeater_clock` (`POST /call`): the bot built it from what it carried, tried it and
  answered `works: true`. The same as a typed `/mcb build repeater_clock` came through the game and the host, and was refused, since the
  player who typed it was not the owner. No owner has typed it yet.
- **Sugar cane farm**, built in survival (80 of 80 blocks, 1,225 ticks), cut its cane and stored it (`20261224T203831694647Z`). For the check
  cane grew a hundred times faster than usual (`random_tick_speed` 300); at the usual speed the first cut takes about half an hour.
- **Fixed on the way.** Cane, cactus or bamboo that grows while a build goes on was cut as wrong (matrix row 196). A trial's way round a
  device never digs in it.
- **Tests.** `BuildAndTryJobTest`, `TrialTest`, `TryDeviceJobTest`, `BuildBoardTest`, `DeviceTests.sugarCaneFarm`.

## What walls close in, and a kelp farm (December 24)

- **Survival builder.** Hoppers and other details went in last, so one under a floor could not be reached any more. Whatever has a block of the
  build on every side now goes in with the walls, together with what it is put against, and a lid waits for the water under it. The first
  drawing of the sugar cane farm, which had stopped at 92 of 98 blocks, stands complete: 100 of 100.
- **Kelp farm**, built in survival (73 of 73 blocks, 740 ticks), cut its kelp and stored it (`20261224T215222025173Z`), with plants growing a
  hundred times faster than usual.
- **Tests.** `RedstoneSimTest`, `BuildBoardTest`, `DeviceTests.kelpFarm`. Matrix rows 197 and 198.

## Bots run the devices they built (December 24, #116)

- **Result.** Asked by its name, a bot turned the clock on and off, opened and shut the doors, loaded the dispenser and both sorters, emptied the sorters into
  a chest with every item accounted for, and emptied both farms (creative `20261224T224117235540Z`, `20261224T224614803806Z`, `20261224T224923408930Z`;
  an iron door and a sorter in survival, `20261224T225020874553Z`). Farm growth was a hundred times faster than usual.
- **Remembered.** The devices are in `mcb-devices.json` beside the world, and were found again after a server restart.
- **By name.** The companion host was asked for `device` (`POST /call`) and switched a clock it had built. `/mcb device` was not typed by an owner.
- **Fixed on the way.** The `container` op opened no hopper or dispenser (matrix row 199).
- **Tests.** `RunDeviceJobTest`, `DeviceBookTest`, `BuildAndTryJobTest`, `BodyOpsTest`, `ServerBookTest`, `test_companion_*`; live `scripts/check-redstone.py --run`.

## A smelter, a lock, a push-button door and an elevator (December 25, #115)

- **Result.** All four built, tried and run by name, in creative (`20261225T001833188094Z`, `20261225T001939368412Z`) and in survival, 42 of 42
  (`20261225T002229877803Z`). The door took the longest, 1,111 ticks. Each drawing passed 224 of 224 GameTest trials, turned all four ways.
- **Running them.** A drawing can now give a lock's code, what shows that a button left something on, and where fuel goes.
- **Tests.** `DeviceTests`, `DevicesTest`, `RunDeviceJobTest`.

## Walks go through iron doors (December 25, #113)

- **Result.** A bot on its way presses a button, throws a lever (here two cells of dust away) or steps on a plate, and goes through in the same 45 ticks as
  through a wooden door. With the button on the far side the walk ends `unreachable` after 19 ticks (`20261225T003836082179Z`, 5 of 5).
- **How.** [NAVIGATION.md](NAVIGATION.md#iron-doors). The old Python never opened iron doors; they were walls there, too.
- **Not done.** Iron trapdoors.
- **Tests.** `DoorSwitchesTest`, `WalkFloodTest`, `IronDoorWalkTest`, `SimMotorsTest`; live `scripts/check-goto.py --only iron_door_button iron_door_lever iron_door_plate iron_door_far_side`.

## A schematic's redstone beside its drawing (December 25, #111)

- **Result.** On copies of the finished worlds of December 24 the giant base had 94 of 96 machines as drawn (`20261225T010437357301Z`) and the tower 16 of
  17 (`20261225T010550108365Z`; a copper bulb is off that was drawn lit). [REDSTONE.md](REDSTONE.md#the-redstone-of-a-schematic).
- **Found with it.** Both machines of the base had a locked repeater that remembered the wrong signal. In one of them that held two pistons out, which
  had pushed two observers off their cells. The creative builder now sets that memory as drawn (matrix row 200).
- **Built anew** by four bots, that part of the base (5,577 cells) has both observers in place (`20261225T011551821552Z`). The machine then runs, with its
  minecarts on their way, and is not in the position of the drawing; one cell in which a piston moves a slime block is reported as failed. Whether it does its
  work nobody has tried.
- **Tests.** `CircuitsTest`, `BuildAndTryJobTest`, `LatchesTest`, `CreativeBuildJobTest`; live `scripts/check-circuits.py`.

## Bots use a schematic's switches (December 25, #111)

- **Result.** In a part of the giant base (965 cells) four bots used 9 of its 14 levers and buttons, and all 9 made their machine react. The other 5, and all 7 in a
  part of the tower, are where no body gets without digging, and are reported as unreached.
- **Copper bulbs.** That part of the tower, 3,304 cells, was built with both of its bulbs lit, and all 9 of its machines rest as drawn (`20261225T013408227204Z`).
- **Tests.** `SwitchTrialsTest`, `CreativeBuildJobTest`; live `scripts/check-circuits.py --use`.

## Creative bots fly to the switches (December 25, #111)

- **Result.** On the same two pieces all 7 switches of the tower (`20261225T014906786398Z`) and all 14 of the base (`20261225T014936791492Z`) were used. All 14
  react; in the tower 3 do, and nothing near the other 4 levers changes.
- **What was wrong.** The bodies walked, and the switches are floors above the ground (matrix row 201). They also were in survival mode in the check.
- **Survival builder.** It sets locked repeaters as the creative one does; live one that is off and one that is on (`20261225T020148476639Z`).
- **Tests.** `FlyThenUseTest`, `RedstoneSimTest.aLockedRepeaterRemembersWhatIsDrawn`.

## A machine does not go off while it is built (December 25, #111)

- **Result.** Four creative bots built that part of the giant base (5,577 cells) anew: all blocks done in 6.6 minutes, nothing given up (`20261225T030814841977Z`). There are as many
  observers, slime blocks, rails and so on as in the drawing; one piston rests in that is drawn out, with its column. Before, three cells were given up and three
  columns had a block too many (`20261225T024149759529Z`). Whether the wall opens and shuts when somebody uses it nobody has tried.
- **What was wrong.** Power went in with its layer. The machine, a wall that slides, moved while it was built; the crew put its columns "right", which left a
  block too many in each, and eight observers found slime in their cells (matrix row 202).
- **TNT** goes in last of all, and not where power would set it off at once (row 203). Live in creative (`20261225T021453965900Z`, `20261225T021502359335Z`) and
  survival (`20261225T031511512894Z`).
- **The four dead levers of the tower** are door handles: a lever, an iron chain and a lever on a block of concrete, twice, with nothing near that hears them. The check
  now counts such switches as `for_looks`.
- **Not done.** See the [ROADMAP](ROADMAP.md#redstone).
- **Tests.** `MachinesTest`, `StrokesTest`, `PowerTest`, `CreativeBuildJobTest`, `RedstoneSimTest`, `BuildBoardTest`.

## Piston doors, 3 x 3 to 8 x 8 (December 25)

- **Result.** Four doors without flying machines, of our own design. In the game they shut in 6, 11, 13 and 25 ticks and are clear in 4, 10, 14 and 30. One creative bot built them in 21, 71, 129 and 305
  seconds, and all four work. A survival bot built the 3 x 3 in 111 seconds. [REDSTONE.md](REDSTONE.md#piston-doors).
- **In survival, from chests.** One bot built the 5 x 5 in 10 min 33 s (`20261225T224848094619Z`), and on the final code in 7 min 9 s (`20261226T004300974944Z`), and the 6 x 6 in 23 min 26 s (`20261225T225957318101Z`), four bots the 8 x 8 in 11 min 44 s
  (`20261226T002953796308Z`). Each has every block right, no scaffolding left, and shut and opened when tried. Before, the 5 x 5 stopped at 159 of 427 blocks and then at 237, out of
  scaffolding that stood about idle; what else was in the way is in rows 211 to 216 of the [fix parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md). A first 8 x 8 had all its blocks and failed on
  one block of obsidian that a bot had used as a step. One bot alone built the 8 x 8 only in the simulator, in 54 minutes of game time. Tests: `BigDoorSimTest` (the 8 x 8 with `bench`).
- **Creative bots fly to a device** (`ToDevice`). They used to walk, and the lever of the 8 x 8 stands on a platform with no way up.
- **No jams.** In 216 runs of 18 uses each, in 168 places and turned all four ways, none jammed. The first 8 x 8 did, in 9 of 48 places.
- **Tests.** `DeviceTests.pistonDoor3x3` to `8x8`, `DoorSpeed`; live `scripts/check-redstone.py --only piston_door_8x8`.

## A piston door in the floor, 6 x 14 (December 25)

- **Result.** `floor_door_6x14`: a hole in the floor six wide and fourteen long, with a button on the floor and one on the ceiling below; either shuts or opens it. It shuts in
  14 ticks and is clear in 14 (0.7 s), our own design, no flying machine. [REDSTONE.md](REDSTONE.md#the-door-in-the-floor).
- **Live** (`20261225T225956682393Z`, 9 of 9). One creative bot built it into a pit in 247 seconds and used both buttons. The pit had been dug before: a single bot
  takes some seven ticks for each block it digs.
- **No jams.** 60 doors in 60 places, turned all four ways, whose buttons were pressed in random order for a minute each, also while they moved. With two ticks less
  between the strokes all of them jammed.
- **Tests.** `DeviceTests.floorDoor6x14`, `DoorSpeed.aDoorInTheFloorInHaste1` to `3`, `PurposeTests.floorDoor6x14`; live
  `scripts/check-redstone.py --only floor_door_6x14 --origin X Y Z --feet X Y Z`, where `--feet` is above the ground: beside the origin the bot would start inside it.

## The "wall that slides" of the giant base makes fuel (December 25, #111)

- **Result.** It is no door. When the fuel hopper of its furnaces runs low, it pushes carpets back and forth until that is full again. Both halves run when their hopper is
  emptied and stop when it is filled. No lever or button in that part moves it.
- **What was wrong.** After a build it stood still: the sticky pistons that are drawn out held none of their blocks (matrix row 206). A new copy ran by itself when it was
  done, and was at rest with fuel in its hopper later (`20261225T150300865282Z`).
- **Two more ways for a machine to go off early** are closed (rows 204 and 205): water beside an observer, and a survival crew that is short of a part.
- **Tests.** `MachinesTest`, `CreativeBuildJobTest`, `RedstoneSimTest`, `BuildHandoffTest`.

## Walks climb through trapdoors over ladders (December 25, #113)

A walk goes up and down through a trapdoor over a ladder, flush with the floor or lying on it, and shuts a wooden one behind it. An iron one is opened with a
lever or button that is in reach on the body's side; without one it is a wall. A body that only crosses a trapdoor leaves it shut. In the simulator
`HatchWalkTest` covers each of these. On the server (`results/companion/20261225T162827713926Z`) a body left a stone house with no door through its roof
and came back in, for all three kinds, in 70 to 74 ticks a way with nothing broken or placed; the other 27 walking checks of `check-goto.py` passed as well.

## A survival crew gives a machine its pulses (December 25)

A copper bulb that is drawn lit without power and a sticky piston that is drawn out get one pulse each when all is built, as from the creative builder. The crew
uses a block of redstone or a redstone torch, leaves it until the bulb has turned or the piston is all the way out, and takes it back. On the server one survival bot
built a small machine with both in some 15 seconds, with either item: the bulb is lit, the piston holds its block, nothing is left standing. In the simulator crews of one and of three do
(`RedstoneSimTest`). No large survival build with such machines was tried.

## Idle bots empty farms (December 25)

A survival bot with nothing to do opens the chests of the farms within 64 blocks now and then and empties one from three quarters full ([REDSTONE.md](REDSTONE.md#running-one)). Live on
`builds`: a bot had been told once to empty a kelp farm into a chest. Its farm was then filled with 1,344 kelp by the test. Five minutes later, unasked, it took them all to that chest, then looked into the
second farm, which was not full, and walked back.

**Farms that fill up by growing, and bots that are interrupted.** `scripts/check-farm-chores.py`, 16 of 16 (`20261225T220659577044Z`): three kelp farms and a sugar cane farm, each with a survival bot, all at once. Nobody put anything
into a farm's chest; plants grew with 3,000 random ticks instead of 3. Each bot was told once where the harvest goes. All looked twice, five minutes apart. The second time the kelp was ready, 1,447 to 1,471 pieces, ten
minutes after the start; the cane was at 1,214 and got a third look, which took 1,450. One bot met a husk with the kelp in its bag, killed it and took all 1,447 to the store; another was sent
elsewhere with 1,471 and took those there afterwards. Before, both would have kept them. Not tried: growth at the game's own pace, and a restart of the server in between, which forgets the delivery. Tests: `FarmChoresTest`, `HandymanTest`, `RunDeviceJobTest`, `DeviceBookTest`.

## Bots tell what a schematic's machines are for, and whether they do it (December 25, #111)

- **Read from the blocks.** All 16 of our devices are told right without their names, turned and mirrored too. In the giant base bots see six storage halls (the largest
  sorts 118 items), a smelter with 88 furnaces and the machine that makes its fuel, farms, lights and doors; in the tower two hidden doors. What fits nothing they know is `unknown`: in the base four machines, in the tower three.
- **Tried in GameTests.** All 16 devices work, and twelve machines with one part missing are found out, each with what is wrong. Of the giant base, pieces of a storage hall, the fuel maker, the flower farm and lights
  work, and of the tower both hidden doors. The sea pickle farm works once it has a first pickle and its coral in place, which the drawing lacks; the moss farm lacks its moss and was not seen running.
- **Tried by bots** on their own server, in creative: doors, lights, the smelter and the flower farm (`20261225T222902157546Z`), three lanes of the storage hall (`20261225T223849128192Z`) and a whole fuel maker of 4,814 blocks, which ran until its hopper was full again (`20261225T224420069489Z`).
- **A broken one found.** The first copy of the fuel maker did not stop. Its edge was cut open, and water had washed out a repeater.
- **Not tried by a bot:** machines in a survival world, and a whole base; of a hall only three lanes are tried. Machines for shulker boxes are not known.
- **Tests.** `PurposesTest`, `ProofsTest`, `PurposeTrialsTest`, `PurposeTests`, `FlyThenUseTest`; live `scripts/check-circuits.py --prove`.

## A railgun (December 26)

- **Result.** `railgun`: a button, ten lamps that count down, and one block of TNT leaves the barrel at some 98 blocks a tick (1,950 m/s), level. It can fire again after 5.75 seconds and breaks nothing of
  itself. [REDSTONE.md](REDSTONE.md#the-railgun).
- **In GameTests** 16 guns in 16 places, turned all four ways, whose buttons were hammered on: 176 shots, each with all 120 charges, none slower than 97.6 blocks a tick, and 0.35 blocks to the side in a hundred
  at the most. Every block stood as before.
- **Live** one creative bot built its 1,667 blocks in 107 seconds, none given up (`20261226T151305804961Z`). It shot through the middle of walls 250 and 400 blocks from the muzzle, at the height it left the barrel
  (`20261226T151525077738Z`; the one failure there is the check's own: it looked for a new crater, and the second slug went off in the first one's). With nothing in its way a slug goes off some 440 blocks from the muzzle.
- **What was wrong on the way.** Rows of dispensers that stayed silent after a shot, since nothing told them that their power was gone; an end rod that water washed away; rods along the barrel that no
  player can place that way, which the first live build found.
- **Not tried:** a survival crew (it takes 7,728 blocks of TNT to fill), and other settings of the dial.
- **Bots** run it with `/mcb device railgun fire`. A machine whose dispensers all hold TNT is read as a `dispenser`, not as a door for the piston in it.
- **Tests.** `RailgunShots`, `DeviceTests.railgun`, `PurposeTests.railgun`, `PurposesTest`; live `scripts/check-redstone.py --only railgun` and `scripts/check-railgun.py`.

## A world eater digs 1,000 by 1,000 down to bedrock (December 26)

Flying machines that copy their own TNT, in vanilla 26.3, worked out from the game's code ([REDSTONE.md](REDSTONE.md#the-world-eater)). In a test world without buried lakes 83 lanes took away 98.9 % of 26.6 million blocks in 259,000 ticks. A line of falling
water round the outline kept the walls whole. In an ordinary world, 98 by 98 blocks with half a lake inside the outline went down to bedrock as well, in 146,000 ticks, and so did 500 by 500 with a sea in it, in 730,000. Commands put it up, dig the line and move it down; no bot has built it. Since then the wipers start on the bank, which takes far less digging by command; two patches of 98 by 98 were dug that way, and then 1,000 by 1,000 in an ordinary world: 99.2 % of 115 million blocks. Tests: `FlyingMachines` (GameTest), `test_region_blocks.py`, `test_dig_perimeter.py`.

## Bots hunt a player as a pack, and nobody leads (December 28, #126)

- **What.** Bots of one team that hunt the same player each come from a side of their own, already from far off, and only the farthest
  third stop to shoot. A person calls out to the team in chat ("focus Bob", "on me", "spread out") and every bot of the side acts at
  once. How: [TEAM_COORDINATION.md](TEAM_COORDINATION.md).
- **Where.** `Pack`, `Kite`, `TargetPicker` (`mcb-core/combat`), `AttackJob` (`mcb-core/companion`), `TeamWord`, `ChatDesk` (`mcb-core/chat`),
  `BodyEntity`, `BodyHub.ChatGame`.
- **Deleted.** `companion_coordinator.py`, its prompts, the captain in the fleet, the arena scripts (`--captain`) and the chat setup, and
  the requests in `llm_chat.py`.
- **The opponent.** One bot on `kite` with a bow: it runs from everyone at once, turns to shoot when there is room, and sees a corner coming.
- **Live.** Eight hunters with swords and shields against that runner on normal arenas, December 28. The time is the chase, from the first hunter within 14
  blocks to the runner's end. The open arc is the widest gap between hunters round the runner. "On their own" is `--solo`, where bots
  also do not leap.

| Arena | | Matches | Median chase | Longest | Open arc, median |
|---|---|---|---|---|---|
| `crash_site` (89 x 97) | pack | 8 | 9.0 s | 14.5 s | 217 to 229 degrees |
| | on their own | 8 | 14.9 s | 31.0 s | 338 to 342 degrees |
| `crossroads` (63 x 63) | pack | 4 | 4.5 s | 6.6 s | 290 degrees |
| | on their own | 4 | 6.5 s | 8.1 s | 329 degrees |

- **Calls, live.** One of eight hunters, its chat off, sent `/mcb ask` as a person would: "everyone focus MCBot9" and "spread out" reached the
  other seven at once, one answered, and the orders ended with the match. The first try found that a line naming a bot of the other side
  went to that bot as talk.
- **Found on the way.** Arena walks were cut off after 4 s even while they were still being planned. A shield left up after a won fight made a
  bot crawl through the next matches (row 217 of the [parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md)).
- **Not shown.** Every match was won by the hunters, so this says how fast, not whether. No person has played against the pack yet. The runner hits
  little with its bow.
- **Tests.** `PackTest`, `KiteTest`, `TargetPickerTest`, `TeamBookTest`, `AttackJobTest`, `TeamWordTest`, `ChatDeskTest`, `test_companion_fleet.py`.

## Orders to the bots, in the mod (December 28)

- **What it does.** `/mcb`, the chat models' tools, the control API and MCP order at one desk: who may, the arguments, the job, its record,
  its progress, its end in words, what the bot says of it, and the lines a bot says to its team alone. How:
  [COMPANION.md](COMPANION.md#intents), [orders API](../mcb-core/orders/API.md).
- **Where.** `mcb-core/orders` (`OrderDesk`, `Commands`, `Arguments`, `Authority`, `JobPlans`, `BuildPlans`; the list of intents is
  `mcb/intents.json`), mcb-body `ServerOrders`, `SavedBuilds`, `BodyLook`. Wire: `POST /order` and the event `order`.
- **Deleted.** `companion_jobs.py`, `special_items.py`, `team_view.py`, the checks in `companion_intents.py`, the allowlist in
  `companion_service.py`, the job records in `companion_host.py`, the `/mcb` half of `companion_ingress.py`, the tools and news of
  `companion_chat.py`, and the ops `places`, `place_set`, `place_remove` and `directive`.
- **Tests.** `ArgumentsTest`, `AuthorityTest`, `JobPlansTest`, `OrderDeskTest`, `CommandsTest`, `BodyLookTest`, `SavedBuildsTest`, `ChatDeskTest`;
  `test_companion_host.py`, `test_companion_orders.py`.
- **Live.** On an own server with two scripted players, one of them on the allowlist: every `/mcb` command from both, chat orders with the usual
  model from both, the control API, a zombie fought off in the middle of a job, a companion host killed while a build ran, and that build going
  on after the server was stopped and started. Then a two against two arena match, with a team call and a tactic given meanwhile.
- **Found live.** A host that had just been restarted did not know the build under way and ended it when the server stopped. It asks now.

## The mod starts the lobby's match (December 28)

- **What it does.** From the countdown to the results screen a lobby match needs no Python: the mod builds the arena if it does not
  stand yet, plays a series of one match and writes the record to the instance's `matches` folder. The companion host is asked for bots
  only, and the dashboard's Start is the same action as the one in the game. How: [ARENA_RUNTIME.md](ARENA_RUNTIME.md#the-lobby).
- **Where.** `core.arena.lobby`: `LobbyMatch`, `LobbySeries`, `Loadout`, `MatchStage`; mcb-body `ArenaStage`. Protocol 16.
- **Deleted.** `arena_lobby_match.py`, its tests, the match half of `arena_lobby_link.py`, and `arena_lobby`'s `complete` and `fail`.
- **Tests.** `LobbyMatchTest`, `LoadoutTest`, `LobbyHostTest`, `LobbyCallsTest`, `ArenaStageTest`; `test_arena_lobby_link`,
  `test_the_labs_kits_are_the_lobbys_loadouts`. Parity row 220.
- **Live (December 28),** on an own arena server, started from its dashboard: a duel of two bots on `crossroads` and mob waves on `vault`,
  both arenas built for the match; a match with a library kit whose companion host was killed after 4 s and which still ended with its results;
  and a match with nobody but players in the lobby's seats (two idle bodies stood in for them), started with the host down.
- **Not shown.** No person has played one yet. A host that comes back in the middle of a match takes its bots up anew, which takes them
  out of that match, as before.

## Minecraft 26.4.1 (December 29)

- **What it is.** The lab, the mod, the simulator and the data pack are on 26.4.1. What the game changed for the bots:
  [MINECRAFT_26.4.md](MINECRAFT_26.4.md).
- **Upgrade.** `mclab bootstrap` takes an older Carpet, Fabric API and Gradle away before it puts the new ones in
  (`tests/test_bootstrap_upgrade.py`).
- **Simulator.** All 220 movement scenes were recorded again on a 26.4.1 server and replay exactly. One recorder plays every scene.
- **Bots.** They hold jump until they are out of the water, fight a Frostbite as a zombie, and know that icicles hurt like dripstone and
  brittle ice is slippery.
- **Data pack** `26.4.1-100311144da6`. The dump rolls each loot table 200 times, 2000 when the rolls differ, from one seed. It took 20 equal
  rolls for proof before and so lost flint from gravel and saplings from leaves by chance.

## Gathering: crops, worn tools, ore on the way, helping (December 29)

- **Crops (#63).** A hungry body with no animal closer harvests a ripe field, sows it again and eats. Sweet berries, glow berries and hay
  bales are not taken for food.
- **Worn tools (#66).** What is at hand for a replacement is counted after the wants and the plan's other crafts, a replacement whose
  material is held is made before the worn tool works on, a job does not end between the two, and the chat says what could not be replaced.
- **Flat ground (#65).** Dirt and the like come from a bank or off the top in a layer, never as a pit, and grass counts as dirt.
- **Ore on the way (#65).** Taken along by default (`grab_ores`), only where a face of it shows, and only near where the body left its work.
- **Helping (#65).** A piece of the pool, given last, also to a body that comes free in the middle of a job.
- **Tests.** `HarvestTest`, `ReplacementPlanTest`, `ReplacementWaitTest`, `WrapUpTest`, `SurfaceDigTest`, `GrabOreTest`, `HelpPieceTest`,
  `DepositSeatsTest`; for the reports `WorkerStatsTest` (#90).
- **Live**, on an own 26.4.1 server, `check-gather-job.py`: `ripe_field` (food 2 to 17, two crops cut and sown again), `worn_pickaxe`, `flat_dirt` (24, no
  pit), `ore_on_the_way`, `vein_two` (24 ore, mined 12 and 12) and `vein_three` (8, 7 and 9;
  the share is counted in blocks mined, since a drop goes to whoever stands nearest). The standard
  cases passed too: stone and iron pickaxe, raw iron with one, two and three bots and out of sight, 64 logs, the chest, the full pack.
- **Found live.** A body off for ore went on from vein to vein and stayed away from its iron for two minutes. One vein no longer leads to the
  next. In another run two bots waited 100 s for the last iron while the third took copper and coal: that ore is now left while others wait.
- **Not shown live.** Helping: the simulator has it, no live case does.

## A walled-in bot does not wait for one that left (December 29, #67)

- **The breaker leaves.** A bot behind another's break-out goes on with it when the other leaves the job, or finds a way of its own when it
  cannot break those blocks. It used to wait until the whole job had nothing to do.
- **A second try.** A fall or a walk out that failed is tried once more before the job ends for it, as a break-out was already.
- **Where.** `BreakOuts.handOver`, `ShutIn.retry`, `BuildJob.retryWaysOut`. **Tests.** `BreakOutTest` (five new). Parity rows 227 and 228.

## Towers of dirt or cobble where there is no scaffolding (December 29, #96)

- **What it does.** A bot with no scaffolding to be had pillars up on spare dirt, cobble or netherrack, works from the top and digs itself
  down again. How: [SCAFFOLDING.md](SCAFFOLDING.md). A cell above the navigator's own footholds ended the job for want of scaffolding.
- **Why it holds now.** An earlier try placed the pillar like scaffolding, from beside it, and had no way to take it down. Here the bot
  that went up takes it down from under itself, so the clean-up only sees what the ground reaches.
- **Also fixed.** Cobble was put beside a floating block by a crew without a pickaxe, which then stood before it until the stall rule ended the job.
- **Where.** `Pillars`, `Scaffolder.solid`, `ScaffoldPlans.Plan.solid`, `Stock.takenBack`. **Tests.** `PillarTowerTest`,
  `SiteJobTest.aHighFloatingLeafIsClearedFromADirtPillarWhereThereIsNoScaffolding`. Parity row 229.
- **Live.** `two-pillars` with two bots and `--scaffolding 0`: 24 of 24, in 69 s, nothing left standing (`20261229T154125012053Z`).

## Large house: details from the whole house, and a build that gave up (December 29, #58)

- **Details.** A bot picks its next stand for furniture and clean-up from the whole house. In the simulator, over eight starts: one bot 5,320 → 4,358
  ticks, three bots 3,639 → 3,011. What else was tried: [DECISIONS.md](DECISIONS.md).
- **A temporary block is not given up for the block that comes in its place.** Of two hoppers face to face, one goes in against a block of dirt in the
  other's cell. A teammate that found no stand for the other hopper ended that plan, twice, and the job ended short of dirt it had in hand.
- **The reference site moved** to `-158 76 172`: Minecraft 26.4 raised the ground at `-24 64 56`, the bots stood one block above the start, and the job
  looked for every chest one block too low and went mining instead. `run-build.py` now refuses a start that is not on the ground.
- **New event** `job_tower`: every tower, pillar or temporary block a bot plans, with what it is for.
- **Tests.** `HardCellsTest.aTemporaryBlockIsNotGivenUpForTheBlockThatComesInItsPlace`, `test_a_start_inside_the_ground_is_refused`; bench `SpreadTest`.
- **Live**, house-large at the new site, all 1,227 blocks right each time:

  | Bots | Code | Seconds | Site / structure / details (ticks) | Run |
  |---|---|---|---|---|
  | 1 | before | 1,047 | 2,623 / 9,204 / 9,119 | `20261229T163847666875Z` |
  | 1 | after | 958 | 2,623 / 9,196 / 7,348 | `20261229T160510237522Z` |
  | 3 | after | 623 | 1,033 / 6,104 / 5,266 | `20261229T160510237529Z` |
  | 3 | after | 554 | 1,033 / 5,270 / 4,677 | `20261229T165236820303Z` |

  The three-bot run of the code before ended in its clean-up when the server stopped (next section), so whether three bots got faster
  is shown in the simulator only. The two hoppers' fix is in the last run alone.

## A crew does not think the server to death (December 29)

- **The fault.** In a clean-up of a three-bot house-large (`20261229T163847666931Z`) the server stopped itself. No search was endless, as was first
  written here and in the roadmap: every tick took some 280 ms from tick 10,340 on, and the game's watchdog ends a server that has fallen 60 s behind
  its clock, which at that rate takes 73 s. The search in the crash report was the one that happened to run then.
- **The cause.** A body with nothing to do decides again when something around it changes, and a teammate's step was such a change. With 16 cells
  nobody could reach, each of those decisions searched the whole house.
- **The limit.** `Pace`: a decision is paid for before the next one, at 220,000 cells read a tick for the whole crew (130,000 until December 30). A body that comes
  from its work may owe 40 ticks of it; one that only waits may owe nothing. It counts cells and not time, so a run is the same on every machine.
  The job counts a body as idle only once it has looked, and has each look once more before it gives up.
- **Tower plans.** `Walks` finds out once what a walk leads to, for all the columns a plan asks of. One plan asked of 249 columns with a full
  search for each: the longest tick in the simulator went from 4.9 s to 0.5 s.
- **Tests.** `PaceTest` (without the limit its crew reads 316,000 cells a tick, with it 47,000, and the job ends either way),
  `WalksTest.aHundredColumnsInOpenCountryCostLittleMoreThanOne`, `.aHundredColumnsWithNoWayUpCostLittleMoreThanOne`. `SpreadTest`: three bots take
  7,129 ticks for the house, 7,039 before, over eight starts that differ by 1,900 among themselves. Parity row 231.
- **Live** (`20261229T175844351534Z`, house-large, three bots, 26.4.1): all 1,227 blocks placed, 49.9 ms a tick from start to end, and no 100 to 200 ticks
  in a row slower than 52 ms, clean-up included. The job then did not end: a book for the chiseled bookshelf at `-147 81 182` found no line of sight
  from any stand the search named, in this run as in the three before it, only there the last try had worked (next section).

## A shelf is filled from where its slots are in view (December 29)

- **The fault.** A click on a chiseled bookshelf fills the slot it lands on, a sixth of the front. The builders asked for a stand from which any part of the
  shelf is in view, went from one to the next when the click for a slot failed, and in one run (`20261229T175844351534Z`) none was left: the finished house
  waited for one book. The creative builders already asked for each slot (`ReachCheck.fillFrom`).
- **Now** a fill asks for the slots it still has to fill (`Goal.Purpose.FILL`), and the simulator refuses a slot that is not in view, as the game does.
- **A job does not wait for a cell that keeps failing.** Set aside for the third time (`Deferrals.LAST_ASIDE`) it is tried again only while there is other
  work. With nothing else left the job ends `stalled` and names the cell and the failure.
- **Tests.** `FillSimTest.aShelfIsFilledFromAStandThatSeesTheSlotsThatAreLeft`,
  `DeferralsTest.aCellSetAsideForTheSameFailureAgainAndAgainDoesNotKeepTheJobWaiting`, `BuildJobTest.aCellThatAlwaysFailsEndsTheJobNamingIt`. Parity row 232.
- **Live**, house-large, three bots (`20261229T182715064941Z`): all four shelves filled at the first try (3 or 4 failed clicks in each run before), 1,227 of
  1,227 blocks, 512 s.

## A bot in a cave beside the site comes back to it (December 29)

- **The fault** (`20261229T183715397551Z`, one bot, 26.4.1). With all 1,227 blocks placed the bot dug into a cave under the lawn for a dropped block, and put the grass
  back over itself. The cave was wide enough to walk about in, so it did not count as shut in. It planned one tower on the lawn after the other, some forty,
  and got to the foot of none. Each foot is set aside for 400 ticks; since decisions are paid for (above) a round of them takes longer than that, and
  the job never ended.
- **A tower is planned only where the bot can walk to.** Where all its own walks were followed to their ends, `Walks.reaches` answers by them. It used to
  answer "too far to say" for any open country the search from the other side ran into.
- **Shut in** is also a body outside the site's room that has walked to the end of every walk and come to none that leads to the room (`Egress.cutOff`). It
  leaves as any shut-in body does.
- **A tower nobody gets to the foot of** is not planned again until a block changes (`ScaffoldPlans.unstarted`).
- **Tests.** `WalksTest.openCountryIsOutOfReachForABodyThatHasSeenAllOfItsCave`,
  `MaroonedOutsideRoomTest.aBodyThatCanWalkAboutButNotToTheSiteIsMaroonedAndComesOut`,
  `SoundStandTest.aTowerNobodyGotToTheFootOfIsNotPlannedAgainWhileNoBlockChanges`. Parity row 233.
- **Live**, house-large with this code, 1,227 of 1,227 blocks each time and every job ended by itself:

  | Bots | Seconds | Site / structure / details (ticks) | Run |
  |---|---|---|---|
  | 1 | 966 | 2,623 / 9,168 / 7,251 | `20261229T191209224517Z` |
  | 3 | 527 | 1,045 / 5,437 / 4,010 | `20261229T193058238976Z` |
  | 3, before the cave fix | 512 | 1,033 / 4,596 / 4,590 | `20261229T182715064941Z` |

## Bots judge boxes, potions, minecarts and mob farms (December 29, #111)

- **What bots can judge now, too.** Machines that empty shulker boxes and machines that fill them, brewers, minecart lines, and farms that kill mobs. Each is told from its blocks alone and tried for its real job:
  a box has to come back empty or full, water has to become potions, what goes into a cart has to come out at the other end, and what mobs drop has to come into the chest
  ([REDSTONE.md](REDSTONE.md#what-a-machine-is-for)).
- **Our own test machines.** Five small ones of our own design, drawn by `scripts/draw-machines.py`. All five worked in the first GameTest they were put into, and are told right turned and mirrored.
- **Broken ones.** Ten GameTests take a part out of one of them; each is found out, with what is wrong: "but 2 shulker box with 1 of its 27 slots filled", "but 3 potion of water".
- **The giant base.** Its two box packers and two box unpackers work. Its two long tracks do not, as drawn: a powered rail lies across one, and on the other the cart stands on a flat rail where it needs a slope. With
  those two rails put right both carts run and feed the furnaces. The GameTests `baseCarts` and `baseCartsOnWholeTracks` hold both.
- **Fixed on the way.** A cart that a detector rail is pasted under is noticed only after the rail looks again, as in a saved world. A switch that is gone makes a machine broken, where it was "could not be used" before.
- **Live, creative** (instance `judge`, 26.4.1). Two bots built each of our five machines and one bot found that it works: box emptier `20261229T185727807857Z`, box filler `20261229T201452410824Z`, brewer
  `20261229T185956879139Z`, minecart line `20261229T190113293648Z`, mob grinder `20261229T185850117796Z` (six zombies, six rotten flesh). All five broken copies were called broken (`20261229T190211892093Z`, `20261229T190951277171Z` and the runs between).
- **Live, survival.** With `--carry` a walking bot found the minecart line (`20261229T201410036522Z`), the box emptier (`20261229T201858714482Z`) and the brewer (`20261229T202308435290Z`) to work.
- **Live, the giant base.** Four bots built its packing room, 14,490 of 14,495 blocks; water from the cut edge washes the other five away. One bot tried it (`20261229T195249144717Z`): both box packers and the smelter work, and no cart leaves on the
  two long tracks, as in the GameTests. Its fuel machine lies outside of the cut, and five of its lamp switches could not be reached.
- **Faults found by trying.** A bot looked into a full hopper again and again without end; it now stops after four tries and says so. Survival bots did not know a bottle of water or a filled box among what they carry. A lever that somebody left on was turned
  off where it should have been on. Our box filler lost one box in a hundred over its wall, and has a higher one now: 480 runs of it and the emptier without a loss.
- **The base's box elevator** jams in some places: a dropper never hears that its power is gone, and the empty box hangs in it. The GameTest `boxUnloader` holds the verdict against what hangs there.
- **The base's box packers** lose a box now and then, about one in 40 trials in GameTests: it jumps over the piston that breaks it and lies beside the hopper, as ours did. The verdict then says where it lies.
- **Left.** Farms that need animals or villagers in them, spawners, and a whole base in one go. No trial says how many mobs come to a farm by themselves.
- **Tests.** `ProofsTest`, `PurposesTest`, `PurposeTrialsTest`, `FlyThenUseTest`, `PurposeTests`; live `scripts/check-circuits.py --prove [--carry]`.

## Bots lay rails as they are drawn (December 29, #111)

How a rail lies follows from those beside it, so a builder that puts them down in any order gets bends between two tracks and flat rails where a slope is drawn. Both builders now lay them in an order worked out beforehand (`Rails`),
put a rail over a slope for a moment where a chest stands in the end, and take out and lay again what still lies wrong. How it works: [REDSTONE.md](REDSTONE.md#rails).

- Rules: `RailBed` against the game itself in `RailTests` (`mcb-lab`), 64 patches of random rails, each compared after every step. Of the 155 rails of the giant base's packing room one is drawn as no rail can lie (98 4 94).
- Simulator: `RailsTest`, `RailBedTest`, `CreativeBuildJobTest` and `RailSimTest`: tracks side by side, slopes against a chest and against nothing, wrong rails that stood there before, one and three bodies, and in survival with exactly the rails that are drawn.
- Live, creative: six bots built the packing room (28 x 15 x 50, 5,048 blocks) in 6.2 minutes. 154 of 155 rails lie as drawn, both slopes under a chest among them. `check-circuits.py --prove` then ran both long tracks: each cart left its stop, ran up to
  18 blocks and was emptied by the hoppers under the track. The build ended as failed for five torches at the edge of the cut, where the water of the next room ran out.
- Live, survival: crews of three and two bots built the two cart stops (106 and 100 blocks) and the small cart line from chests with exactly the rails that are drawn. Each rail went in once and lies as drawn, but the one that cannot. `check-circuits.py --prove`
  found the line to work.
- In a second creative room one cart stood halfway along its track. It had been put on its stop before the rest of the track lay and had power, left at once and came to a stop. Creative builders now put carts on last, as survival crews do
  (`CreativeBuildJobTest.aCartComesWhenAllElseIsDone`), and in a third room both long tracks ran again.
- Faults of the survival crew found on the way, none of them about rails alone. A temporary block that gives a face to click was forgotten when the crew looked in the tick before the board heard of it, or when its body planned the next one at once, and stood
  until the clean-up (`HardCellsTest`). Glass waited for rails behind it that waited for the rail on that glass, and the build ended as `blocked` (`RailSimTest.theCartStopsOfTheGiantBaseStand`).
- **Left.** Rails that have to come out again over a hopper fall into it, and the crew is then short of them. The order is there so that none has to.
  One crew of three did not finish the second stop: a body stood on the rim of a hopper, the walk took it to be inside and called it boxed in (`128,-59,922`, run `20261229T222835519843Z`). That is a fault of walking, not of rails, and not fixed here.
- The old Python had no rule for this: it turned a rail's shape with the building and laid it like any block.

## A full raid is cleared (December 29, #82)

- **Live on hard:** `raid-ladder`, twelve waves of 10 to 100 raiders, won 4 of 4 with four bots and 4 of 4 with five, all in `raid-stocked`,
  one bot dead in the eight. Three bots reach 10 or 11 waves (6 before). `raid-gauntlet` with three in `raid`: 3 of 3. `vault-raid` with two: 3 of 3.
  Lesser gear does not do it: four in diamond clear 4 waves. Every run: [TEAM_COORDINATION.md](TEAM_COORDINATION.md#the-full-raid-december-29-2026).
- **What changed:** sweeping hits at a crowd, evokers before their vexes, totems of undying in the off hand at low health and fetched between
  waves, golden apples eaten in time. How it goes about it: [COMBAT.md](COMBAT.md). Parity rows 234 to 238.
- **Tests:** `CrowdLogicTest`, `TotemLogicTest`, `ShieldLogicTest`, `FightLogicTest`, `TargetPickerTest`, `UsePickerTest`, `AttackJobTest`,
  `SeriesDriverTest`.
- **Limit:** totems of undying carry the wins; the lowest health was under 0.4 in all eight. Only the vault was played.

## Several bots and a person on one build (December 29, #78)

- **Orders.** "Build X with Ben", "Cid, take the roof" and `/mcb join <bot|all> [part]` put bots on one build ([COMPANION.md](COMPANION.md#intents)). The part is
  a wish: its bot does what is ready of it first (`Parts`). The bots say in chat which part they take, how far the build is and when it is done. When the
  bot that was told to build is stopped, the others finish and one of them says so.
- **Chests.** "The materials are in the chests here" lets the build use the chests within 16 blocks of the player. Without a word a bot uses only chests it has
  opened itself: one that was told to build beside two full chests went to look for trees.
- **What a person does to the build,** and what was wrong with it:
  - A wrong block took a tool nobody carried: it is fetched or made now, and no house with a wrong block in it is called finished.
  - Builders waiting for each other were taken off as stalled. Waiting is a stall only when something has failed since the last block.
  - A wrong block up a wall got no tower, and one the crew had built round stayed. It gets a tower, or comes out through a block beside it.
  - A wrong block nobody can take out held up the trapdoors and the flower pots. Nothing waits for it, and the job ends naming it and the tool.
  - An idle bot stood on the only stand for the last blocks (or had its head in it) while the one that carried them was far away. It is asked to move.
  - A tower planned on the footholds of a walk was put up after those had come down, and all scaffolding fell with it.
- **Tests.** `CrewAndPersonTest` (a person who helps, misplaces, stands in the way, takes from the chest, and a hole blown in it: one, three and four
  bodies, six seeds each), `MeddledHouseTest` (the large house, four bodies, 40 blocks broken, replaced or added on the way), `HardCellsTest`, `PartsTest`,
  `OrderDeskTest`, `JobNewsTest`. Parity rows 239 to 242.
- **Live**, house-large, four bots, 26.4.1:

  | | Seconds | Right | Run |
  |---|---|---|---|
  | `--disturb 1`, before the last four faults were fixed | 456 | 1,225 of 1,227 | `20261229T201724213980Z` |
  | `--disturb 1`, 29 blocks meddled with | 564 | 1,227 of 1,227 | `20261229T212541511951Z` |
  | undisturbed | 466 | 1,227 of 1,227 | `20261229T220842125148Z` |

  `scripts/check-build-together.py` passed 9 of 9 (`20261229T215005719390Z`).
- **With Marc in the game:** see December 30 below. The parts bots were asked for are not kept over a server restart.

## Large houses with Marc in the game (December 30, #78 and #82)

- **Setup.** `house-large`, four bots, 26.4.1, survival. Marc misplaced blocks, put the smokers up in the wrong place and moved the barrels. The bots put
  every block right.
- **Materials that move.** Barrels a person had moved were never found: three bots waited and one went mining. "The materials are in the chests here" now lets
  the build look round its site when it is short, and what a person puts into a chest there is known the moment they close it (`CrewStock.left`).
- **One in the way of another.** An idle bot stood on a ledge ahead of the one with the last block, who waited for it for two minutes. A walk that
  somebody holds up now names the rest of its way, and the crew leaves it (`Crew.askThrough`).
- **Nothing to do.** Bots stopped where their last block was, on the roof, and looked broken. Now they take down scaffolding no teammate needs: what is
  within 6 blocks of the last work stays, and so does all that a way to it, to the chests or out of the house goes over (`LastWays`). They pick up what fell, and after five seconds without work wait together by the material chest nearest the house (`Crew.meetingStand`).
- **Tests.** `SupplyCasesTest`, `ServerCrewsTest.person`, `IdleOccupantTest`, `LastWaysTest`, `MeetingPointTest`, `CleanupTasksTest`. Parity rows 317 to 321.
- **Live:**

  | House | What was done to it | Blocks | Time |
  |---|---|---|---|
  | 1 | Marc: blocks misplaced, barrels moved, before the fixes | 1,227 of 1,227 | long wait for materials |
  | 2 | nobody on; barrels moved at 505 blocks | 1,227 of 1,227 | 717 s, two minutes of them the pause |
  | 3 | Marc again, both barrels moved: known at once, with what was in them | 1,227 of 1,227 | 417 s with the clean-up |
  | 4 | nobody on; idle bots useful, then at the barrels | 1,227 of 1,227 | 410 s with the clean-up |
  | 5 | nobody on, with the door fix, while tests ran on the same machine | 1,227 of 1,227 | about 450 s with the clean-up |

- **Seen in house 4:** one bot turned back to shut the front door each time it left for the barrels. A door it goes through no longer calls it back.
- **Beds (#82).** Marc slept in a bed near the bots, and the night passed.
- **Still slow:** the last few scaffolding items lying on ledges take one bot 30 to 60 s to fetch after the house is done.

## The chests at the base and the memory of resources (December 29, #80)

- **Base chests.** What a gather delivers fills the chests at the base one after the other. A full one the crew knows of is not walked to, and a new
  one stands in the row of the others ([GATHERING.md](GATHERING.md#the-chests-at-the-base)).
- **Resources seen.** What a look shows is remembered per crew and saved in `mcb-crews.json`; a body goes there before it explores
  ([GATHERING.md](GATHERING.md#where-some-was-seen-before)). Python had this until its gatherer was deleted (parity row 245).
- **Order.** `gather` with `store: true`, `/mcb gather <item> <count> store`.
- **Also fixed.** A body standing on top of the only log in sight, with nothing under it, waited for ever as if another had claimed it.
- **Tests.** `BaseChestsTest`, `RememberedSourcesTest`, `RememberedInTheWildsTest` (simulator: a grove 100 blocks off, a vein 44 down, a haul into
  a full base), `SightingsTest`, `CrewsTest`, `OrderDeskTest`, `CommandsTest`, `JobNewsTest`.
- **Live**, 26.4.1: `scripts/check-base-chests.py` 7 of 7 (`20261229T230534347746Z`). Told to store twelve coal, the bot walked 62 blocks to a vein it had
  seen from elsewhere, came back, found the only chest full, made one beside it and put 16 coal in; the next haul went straight into that chest.
- **Limits.** Chests are not sorted by item. Animals are not remembered, they walk off. Two crews at one base do not know of each other's full chests.

## Animals and golems in a build (December 29, #110)

- **Build file.** Animals and golems of a schematic are rows of `entities` with `alive`, with the dye, bone or fish they take
  ([KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md)). An animal belongs in the pen, room or pool round its cell (`Pen`).
- **Creative.** They are hatched from spawn eggs when all else stands ([CREATIVE_BUILDING.md](CREATIVE_BUILDING.md)).
- **Survival.** One body leads or lures them in, breeds the rest, dyes, tames, and builds golems from their blocks. Whom nobody can bring is
  named with the reason and never holds up the build ([BUILDING.md](BUILDING.md#animals-and-golems)).
- **Tests.** `LivestockTest`, `PenTest`, `AnimalBuildTest`, `AnimalsSimTest`, `FarmyardSimTest`, `EmptyPoolSimTest`, `test_entity_data.py`. Parity rows 253 to 260.
- **Live**, 26.4.1, `farmyard` (four pens, a glass house, a pool; 17 animals), three bots:

  | | Animals there | Run |
  |---|---|---|
  | creative | 17 of 17, no block wrong | `20261230T010305314161Z` |
  | survival | 11: 3 cows, 3 sheep (one without its color), 3 chickens, 2 golems | `20261230T000959357663Z` |
  | survival, after the last fixes | 10: 3 cows, horse, wolf (tamed), 3 chickens, 2 golems; the wolf had eaten the sheep | `20261230T005619663011Z` |

  Never brought in survival: the squid (they come by themselves) and the bees, which had flown off.
- **The giant base's own animals**, live with ten creative bots (December 30, `20261230T053830007285Z`): all 12 came in, 9 bees, 2 snow golems and a
  sheep. At first they were given up: they waited for hoppers that are filled last, which waited for nothing else to be left.
- **Not done yet.** Bees moved in their hive with silk touch, and a pen without a gate.

## Big builds in survival, the materials carried in (December 29, #105)

- **Handed-out boxes** (`Unpack`, `BoxedItems`): a bot carries filled shulker boxes to the site, sets them down beside it and builds from them.
  What the drawing itself asks for with contents is left alone; what finds no place is reported (`job_boxes_kept`); a build that goes on after a
  restart knows its boxes. `mclab.boxed` works out how many boxes a plan takes and who carries which.
- **Wide sites** (the mansion is 169 by 142): the crew knows its ways out (`WaysOut`), the places without one, and one map of the walks
  (`SiteWalks`); a body goes through all zones before it fetches (`Scout.Round`); a tower close by comes before a walk of 48 steps or more.
  [BUILDING.md](BUILDING.md#large-sites) has the rules.
- **A railing is hopped over** by a body that slipped outside it (parity row 269).
- **`scripts/live-build.py --survival`** hands out tools, food, scaffolding and the boxes, and gives nothing after that. `--go-on` also brings back
  the bots the build had let go.
- **Tests.** `UnpackSimTest`, `BoxedItemsTest`, `WideSiteTest`, `RailingTest`, `HardCellsTest`, `BatchTest`, `test_boxed.py`; `CarriedInBench` (gradle
  task `carriedIn`) runs a whole plan in the simulator, saves it on the way and goes on from there.
- **Live**, 26.4.1, peaceful, a world of its own: `house-large`, three bots, five boxes, 7.5 minutes, 1,227 of 1,227, every block right
  (`20261230T025909667953Z`).
- **The last blocks of a wide site** (December 30): several openings at once and dig-ins, stuck cells that hold up nothing, towers for details, wells
  taken from the top of the water, a column under a log that stands over nothing, columns through running water, sheared leaves. A door's
  upper half is mended by its lower half in every template again: the search for halves had left doors out, and the crew broke each door of the
  mansion it had put in (`TemplateTest.theUpperHalfOfADoorIsMendedForTheCrew`).
- **The mansion live** (December 30), 26.4.1, peaceful, ten survival bots, everything in handed-out shulker boxes: 81,770 of 81,785 blocks. Every wall,
  floor, window and door stands, the tank and the fountain are filled. Missing are, in the main, six logs and three leaves of trees and four blocks
  between walls; eight scaffolds are left, two of them in the tank. Three of the logs were cut by a second job that began by clearing the site. The four trees grown from saplings have their own shape, and grass under a block has
  turned to dirt, as in any world. The server was started anew with fixes several times on the way; the last cells were done by a second
  job of the same bots (`--again`), with what they still carried. Runs `20261230T064001791891Z` to `20261230T100721487589Z`.

## What farms with animals, spawners and a whole base are for (December 30, #111)

- **Farms with somebody in them** (`HerdProof`): wool, honey, eggs, a field that villagers harvest, and iron golems. A bot looks who lives there, a creative
  one lets in who is missing, and somebody looks into the chest until something came. Switches are tried both ways.
- **Spawners** (`MobProof`): a bot stays near and counts the mobs that come. A drawing says which mob it is (`spawns`), and the creative builder gives
  it to the spawner with an egg when all else is done ([REDSTONE.md](REDSTONE.md#what-a-machine-is-for)).
- **A building of any size** (`Airways`): a way leads from room to room and through doors, where the search cell by cell gave up on six machines of the base.
- **Our own machines for it**: `wool_farm`, `honey_farm`, `egg_farm`, `crop_field`, `iron_farm`, `spawner_farm`, each tried whole and with a part missing.
- **Faults of the creative builder found on the way**, each with a test:
  - the crew stood still for good over water that a machine stirs, and over a look at the site that took longer than its wait;
  - animals waited for hoppers that are filled last, and the hoppers for them;
  - the full hopper that holds a machine still was filled after the power, so the machine ran while it was built;
  - where the power had to go in early, all of it went in at once, before what the pistons take along (the survival builder did that, too);
  - a block that a machine had moved was never taken out for the way to another one, which was then given up as `unreachable`;
  - a stream that somebody dug under stayed dry behind that place (`Streams`). Over other water it needs a block under it for a moment;
  - new grass was put under a sheep as often as it ate it;
  - snow was swept up behind golems that had gone more than 24 blocks from home, for good;
  - water that 26.4 freezes beside blue ice was dug out again and again (`Frost`, in the survival builder, too);
  - a carpet that had not gone along with its pistons was put where it is drawn, not onto the column that was down, and the carpet maker jammed (`Strokes.belongs`).
- **Faults of the judges**, each with a test: a double chest behind a pillar is opened by its other half; a filter that only collected what it got was called
  working, and is filled up now; the bees of the hives next door were counted, and those asleep at night were not;
  a honey farm was called broken before a hive was full; an ingot from the smelter got into the box that a loader was to fill.
- **Tests.** `HerdProofTest` (spawners, too), `ProofsTest`, `PurposesTest`, `PurposeTrialsTest`, `FlyThenUseTest`, `StrokesTest`, `FrostTest`, `CreativeBuildJobTest`; the GameTests
  `PurposeTests`.
- **Live**, 26.4.1, bots that build and then judge what they built:

  | | Result | Run |
  |---|---|---|
  | the six farms | all six work | `20261230T071249312768Z`, `20261230T073101746379Z` |
  | the honey farm under glass, two bots | 179 of 179 blocks, 3 honeycomb stored | `20261230T093718840513Z`, `20261230T093801948684Z` |
  | the giant base, ten bots | 206,169 of 206,169 blocks, nothing given up | `20261230T074057895811Z`, `20261230T075525259060Z` |
  | its machines, last judging | 86 work, 2 fail, 14 open | `20261230T084917179621Z` |

- **What fails in the base is wrong in its drawing.** A honeycomb block at 159,-46,90 cuts the redstone of the honey sorter, and the fletching tables' lane of one hall
  has no repeater at 134,-45,69, where all others have one. Both are corrected in the build files (December 30,
  [REDSTONE.md](REDSTONE.md#what-a-machine-is-for)); the two machines, built alone, are judged to work (`20261230T132531718390Z`,
  `20261230T132040764920Z`). The whole base was not built again.
- **What stays open there:** eight lamp switches that are closed in on every side; the honey farm, whose hives stand round closed cells and are drawn without bees; a moss
  farm over cobblestone; a sea pickle farm without a pickle; three things that nobody can tell what they are for (one is a pumpkin carver).
- **Not done.** A chicken cooker of our own was left out. The survival builder still puts a missing block where it is drawn, not onto a moved column.

## A lone spear against a group, and spear with bow (December 30, #82)

- **Carpet's bodies told the game half their speed.** They answered `getKnownMovement` with the velocity left after the drag, so most charges
  counted as too slow. `KnownMoveMixin` answers the move of the last tick. A spear held out no longer slows the body either (`InputStage`, `UseEffects`).
- **`LancePass`**: charge, run off, turn and charge again against mobs that press in; stay on an archer and jump at the touch (docs/COMBAT.md, "A lone spear").
- **A bow's backup spear stabs** an archer within four blocks. It was swung like a sword.
- **Tests.** `LancePassTest`, `InputStageTest`.
- **Live**, 26.4.1, hard, iron spear and armor, `scripts/combat-trial.py`:

  | Weapons | Against | Before | Now | Run |
  |---|---|---|---|---|
  | spear | three zombies | about 17 s | 5 of 5, 5.4 s, unhurt | `20261230T115318Z` |
  | spear | five zombies | 21.5 s | 3 of 3, 12 s, unhurt | `20261230T111956Z` |
  | spear | two vindicators | 1 of 4 | 5 of 5, 8.6 s, unhurt | `20261230T115318Z` |
  | spear | one skeleton | 2 of 3 (first version of the pass) | 5 of 5, 4.2 s | `20261230T115318Z` |
  | spear | two zombies and a skeleton | 1 of 3 (first version of the pass) | 5 of 5, 13 s | `20261230T115318Z` |
  | spear | two skeletons | 0 or 1 of 3 | 2 of 5 | `20261230T115318Z` |
  | spear and bow | six mixes of zombies, vindicators, skeletons, pillagers | not measured | 24 of 24 | `20261230T115937Z` |
  | spear and bow | two skeletons from three blocks | 4 of 6, one death | 5 of 6, no death | `20261230T120437Z`, `20261230T120843Z` |

- **Nothing else got worse by the corrected speed.** Mace off a wind charge 20 of 20 (`20261230T124050Z`), sword or axe against four zombies or two
  skeletons 12 of 12 (`20261230T122616Z`).

## Two vindicators by sword or axe, two skeletons by spear (December 30, #82)

- **`PushPass`**: a sword or axe bot hits the nearest of several fast mobs at a sprint, runs from them all while the weapon charges, and turns
  (docs/COMBAT.md, "A crowd"). It used to duel one while the other walked up and hit it.
- **The spear's point stays up until a touch would hurt** (`LancePass.low`). The game's contacts, logged live: 24 of 56 came too slow and spent
  the charge, now 3 of 96. A moving body also reaches on by its last move (`LancePass.touches`).
- **A mob just fought counts as a threat to 22 blocks** (`Guard.FOUGHT_RANGE`), and one that comes up mid-fight counts too (`Defender.joined`). A
  defence had ended with a vindicator 14.2 blocks off, and at a limit of 16 with one 18 off.
- **Nobody is left behind.** A spear's run of 45 ticks left the other vindicators 20 to 31 blocks off, where they gave up. It bends round them now
  (`PushPass.keeps`): against three side by side it left one alive in 4 of 10 fights before, in none of 14 after.
- **Two blows of 7.7 in one fight, the way a sword bot had lost to two** (`20261230T151659Z` on Caine), came with raiders side by side. Traced: the body
  slid on toward them from its own blow, steered at them after a blow in the air, and began its run with a slow jump. All three are mended
  (`PushPass.LET_COME`, `BodyEntity.FightTask.runOff`, `PushPass.hops`).
- **`defense_end` names who is still around** (`left`), and so does a combat trial's record.
- **Tests.** `PushPassTest`, `LancePassTest`, `GuardTest`, `DefenderTest`, `GuardLayerTest`.
- **The finished build**, 72 fights in a row at normal speed, hard, iron weapon and armor (`20261230T173143Z`, MacBook): spear, sword and axe against two
  and against three vindicators 48 of 48, at 20 health every time. Sword and axe against two skeletons 16 of 16. A spear against two skeletons
  won 7 of 8, and 9 of 10 earlier that day (`20261230T161859Z`), with one death in each run.
- **A lone spear against two skeletons, mended the same evening:** 41 of 42 at normal speed (`20261230T181340Z`), median 16 health, and it backed off alive
  at 5 from the other one. One skeleton 14 of 14, a skeleton and a zombie 14 of 14, two vindicators 14 of 14 unhurt. The jump is measured along the
  spear (`alongTo`), it steps back instead of jabbing (`LancePass.Move.BACK`), it finishes the last archer at its health floor (`LancePass.finishes`), and an
  archer just fought counts to 22 blocks too.
- **Live before that**, on Caine, 26.4.1, hard, iron weapon and armor, `scripts/combat-trial.py`. The skeleton rows were measured before the threat range
  first changed:

  | Weapons | Against | Before | Now | Run |
  |---|---|---|---|---|
  | sword | two vindicators | 0 of 2 | 5 of 5, 8.7 s | `20261230T140434Z` |
  | axe | two vindicators | 5 of 10 and 12 of 16 | 5 of 5, 7.9 s | `20261230T140434Z` |
  | sword, axe, sword and shield | three vindicators | not measured | 15 of 15, about 11 s | `20261230T140434Z` |
  | spear | two or three vindicators | 5 of 5 against two | 10 of 10 | `20261230T140434Z` |
  | spear | two skeletons | 21 of 25, 8.7 s, arrow damage 12.7 | 15 of 15, 6.0 s, arrow damage 8.9 | `20261230T132312Z`, `20261230T133105Z`; `20261230T134632Z` |
  | spear | a skeleton and a zombie | 3 of 4, before the threat range changed | 8 of 8 | `20261230T135000Z`; `20261230T141455Z` |
  | sword | four zombies, two skeletons, one vindicator | | 12 of 12 | `20261230T135233Z` |

## A world eater in the Nether, and bots that fetch the ancient debris (December 30)

- **What.** `scripts/nether-site.py` finds a place, `scripts/dig-perimeter.py --nether` digs there down to bedrock with lava round the outline, `scripts/mine-debris.py` sends bots for what was laid bare. How, and the numbers:
  [REDSTONE.md](REDSTONE.md#in-the-nether-for-ancient-debris).
- **Result.** Three holes laid 32 of 37 debris bare; five hung in the way of the machines. Two bots brought in 21 of 21 from one hole and 3 of 3 from another (`20261230T134130678998Z`, `20261230T133915196272Z`). The first try, 4 of 8 (`20261230T132553606911Z`),
  led to `seen_only` and to the draining.
- **Nothing lost any more.** Lanes fly over debris in their way, and lava that no wiper gets at is bailed out. Four holes on the MacBook, the same day: 34 of 34 laid bare, one of them flown over (`20261230T160549790855Z`). Dug once more
  (`20261230T163924058408Z`), the hole that had lost two on Caine had both flown over.
- **Nobody falls.** In one hole both bots stood on a piece 38 blocks up, dug it away under their own feet and died. A block that a body stands on over a drop of more than three blocks, or over lava, is now broken from beside it, and one that holds up a
  teammate is left to them (`Footing`). After that two bots emptied all four holes: 5, 10, 8 and 11 pieces, the last two in two goes (`20261230T164023322453Z`, `20261230T164514405143Z`, `20261230T165134326904Z`, `20261230T165543952976Z`).
- **What counts.** `mine-debris.py` looks at the pieces of the hole itself and sends the bots again for what is left. Before, it counted what they held, and pieces from the walls made up for some that still hung there. The numbers from Caine were counted that way.
- **Off the magma.** In the last of those runs a jump took a bot onto a magma block outside the hole, and it stood there until it died, with one piece on it. No way leads over magma, so one that started on it had no first step, not even on open
  ground. Now it gets off first (`HotFloor`, [NAVIGATION.md](NAVIGATION.md)): two bots set down in the middle of a patch of 7 by 7 were off it at once and had at least 18.7 of 20 health (`20261230T170658593750Z`).
- **Gathering.** Ancient debris is a source of its own, and `seen_only` keeps a gather job to blocks with an open side.
- **Limits.** Commands put the eater up and dig the line, and the bots start on the floor. One world, up to 48 by 50 blocks.
- **Tests.** `test_nether_dig.py`, `test_mine_debris.py`, `OreDepthTest`, `FootingTest`, `MagmaFloorTest`, `GatherRequestTest`, `GatherFactsTest`.

## The Nether: portals, bridges over lava, and its mobs (December 30)

- **Bridges over lava.** A walk lays its floor in the lava itself, level with the shore (`RoutePlanner.fillable`, `StepPlaces`, `LavaBridgeWalkTest`).
  Before, lava level with the shore stopped every walk.
- **Nether portals.** `goto` takes a dimension or a place in the other one; `follow` and `guard` go through after their player (`Journey`). Every
  portal used is remembered from both ends (`PortalBook`, `mcb-portals.json`). After a crossing the body stands still for six ticks before it walks on,
  for it takes no order while it settles. How: [NAVIGATION.md](NAVIGATION.md#nether-portals).
- **Ghasts.** A fireball in reach is hit back at the ghast, whatever the bot is doing (`Fireballs`, `DeflectLogic`), and a bot without a bow stands and waits for one.
- **Blazes** are met with a sword when there is no bow. **Piglins, zombified piglins and endermen** are fought once they are after a player
  (`Entity.ANGRY`), and in the Nether one worn piece is gold when the bot carries any (`GearLogic.plan`). How: [COMBAT.md](COMBAT.md#ghasts).
- **Tests.** `PortalWalkTest`, `PortalBookTest`, `JourneyTest`, `PortalFrameTest`, `DeflectLogicTest`, `GearLogicTest`, `GearWatchTest`, `GuardTest`, `GuardLayerTest`.
- **Live**, 26.4.1, hard, `scripts/check-nether.py` on a server of its own, iron armor and sword:

  | Case | Result |
  |---|---|
  | Overworld to the Nether through a portal, and home | there in 7.6 s, back in 7.1 s (`20261230T135542Z`) |
  | A second bot follows the first there and back | both times, 10.8 and 8.4 s (`20261230T140343Z`) |
  | 30 blocks of lava from shore to shore | 28 s, no health lost |
  | Ghast 20 blocks off, no bow | 5 of 5 killed with its own fireball, 3 to 7 s, unhurt (`20261230T140022Z`, `20261230T140142Z`) |
  | Blaze, no bow | 5 of 5, 3 to 5 s, at worst 4 health lost (`20261230T140148Z`, `20261230T140307Z`) |
  | Piglin with a golden sword | 4 of 4, 2 to 3 s, unhurt; 0 of 5 before the bot saw that it was after it |
  | The same piglin, a golden helmet in the bot's pack | put on, and left alone |

- **Not done.** End portals, a hoglin kept off with warped fungus, and gold ore or chests opened near piglins.

## Bots build their own Nether portals (December 30)

- **What it does.** `portal` builds and lights one beside the bot, or at a place, and `to` says where it is to lead: the other dimension (a portal at both
  ends) or another place of the same one, such as the top of a tower (four portals). `goto` builds one when none is near and the bot carries what it
  takes. `PortalLinks` is the game's rule of which portal leads where, `PortalSpot` a place for one, `PortalJob` the job. How:
  [NAVIGATION.md](NAVIGATION.md#nether-portals).
- **What the live trials found,** each now a test: in a closed cave the builder left the site before the frame was done; a portal 13 blocks over the wish
  counted as the one asked for; the bot did not walk back to the portal it had to break; a frame's side stood over a drop; a frame in solid rock was begun
  from too far off, and its corner dug out only to be filled again; spots on the Nether's roof and in the rock under the lava sea were chosen; on soul
  sand the walk was sent to a cell nobody stands in; the two portals of a tower stood so close that one was taken for the other; the game's own portal
  led to neither end, or left no room for a second (it is replaced now); and where all that would do was over a lava cave, there was no spot at all (the
  bot now bridges there and lays a floor).
- **A bot kept in the Nether comes back in the Nether** (`CompanionBook.dimension`). After a restart it came back at the same numbers in the Overworld,
  fell and died, over and over.
- **Tests.** `PortalLinksTest`, `PortalSpotTest`, `PortalJobTest`, `SetInTest`, `CompanionBookTest`, `CompanionKeeperTest`.
- **Live**, 26.4.1, hard, `scripts/check-nether.py` on a server of its own:

  | Case | Result |
  |---|---|
  | One beside the bot, there and back | 7 of 7, 16 to 18 s (`20261230T164023Z`, `20261230T172058Z`) |
  | Sent to the Nether with no portal near | 4 of 4 (`20261230T164023Z`, `20261230T172058Z`) |
  | Both ends where asked, the far one 11 blocks from where the game puts it | 13 of 14, 22 to 220 s; the long ones climb back to break the game's portal (`20261230T155550Z`, `20261230T161224Z`, `20261230T172058Z`). The miss: a floor hung 37 blocks under the roof of a cave, with no way down to it that the planner finds |
  | Bottom to top of a tower, 140 blocks | 8 of 8 on the final build, 131 to 216 s (`20261230T170807Z`, `20261230T171119Z`) |
  | The same with the Nether one cave over lava | 5 passed; 3 failed, each of which led to a fix above, and none since |
  | Restart with the bot in the Nether | back where it stood, unhurt |

## Fights with several Nether mobs (December 30)

- **An order finds its mob as far as one sees** (`AttackJob.SIGHT`, 64 blocks). "Attack the zombified piglin" looked within 8 blocks and called the
  job done, target lost. The old Python took whatever the body was aware of.
- **A blaze that shoots from afar is a threat** (`Guard.threats`). How: [COMBAT.md](COMBAT.md#blazes).
- **Known, and meant so.** An operator's `stop` in the middle of a fight has the bot rest from defending itself for ten seconds, whoever hits it.
- **Tests.** `AttackJobTest`, `GuardTest`.
- **Live**, 26.4.1, hard, iron armor, sword and shield, no bow, in a closed pen, `scripts/check-nether.py`:

  | Case | Won |
  |---|---|
  | Hoglin | 14 of 14 |
  | Hoglin and piglin | 12 of 12 |
  | Three piglins, one with a crossbow | 14 of 14 |
  | Three zombified piglins, attacked by order | 29 of 30 |
  | Zombified piglins nobody has struck | let be, unhurt |
  | Two blazes | 18 of 19; once a blaze hung three blocks up, out of the sword's reach, and the bot backed off from it, burning, until time was up |
  | Two wither skeletons and a blaze | 32 of 33 |
  | A blaze 28 blocks off | 16 of 16; 0 of 8 before |

## Saved runs, compared (December 30, #84)

- **Every run keeps a record** (`mclab.run_records`) outside its folder and its worktree, one place per computer, written when the run ends,
  before a prune or a session delete, and whenever `mclab runs` looks. Partial, crashed and killed runs are kept as such.
- **Compared by task** (`mclab.run_compare`): settings that differ first, then results, times and cases. Another task is refused without
  `--anyway`; what was not recorded says so and is never 0. The lab page draws the same (History & builds, Saved runs).
- **What a script was started with** is written at the start (`origin.json`, `live_common.results_folder`), so live builds and checks have a task too.
- **Mended on the way.** No stalls and stalls not recorded were one thing in a digest; a creative build counted the air as progress (359%);
  a reader that touched an ended run's event store made the run longer.
- **Tests.** `test_run_records.py`, `test_run_compare.py`, `test_dashboard_records.py`, `saved.test.ts`, one browser test. Tried on the 442 runs
  saved on the MacBook: 174 have a task, 268 older ones did not record one.

## The companion holds up, and the orders said all day (December 30, #81)

- **`follow` and `guard` stand** over a death and a server restart: the order is kept with the world and given again once the bot is back
  (`OrderDesk.goOn`). Before, a follower that died or logged out stood idle from then on.
- **New orders**: `give`, `store`, `resume`, `forget_place`, `gather` with `bring`, `guard` with `here`; and `/mcb` has come, follow, guard, stay,
  home, places, remember, forget, give, fetch, store, inventory, resume, help, and `bot <name|all>` before any of them.
- **The common phrases need no model** (`PlainOrder`), nor does "why are you stuck?".
- **Four faults found by playing it.** A follower stood still for as long as its player walked, wherever a search took longer than the player took
  for two blocks: each route was thrown away for the next (`Planning.overtaken`, `Following.goesOn`). A body set down in water was never `ready`, as it
  never stands (`CarpetBodyAdapter.still`). A bot's `home` was filed under an id that lasts one session, so it moved to wherever the bot was at each
  restart (`PlaceBook.owners`). Items thrown from the hole a bot had dug fell back into it (`GiveJob.aim`).
- **Tests.** `StandingOrdersTest`, `GiveJobTest`, `PlainOrderTest`, `CommandsTest`, `NavigatorRedirectTest`, `PlaceBookTest`, `TeleportTest`.
- **Live**, 26.4.1, a normal world, a scripted player, `scripts/check-companion-orders.py`. The follow course at a person's pace over hills and water, by day
  without monsters: 160 blocks, 6.4 behind on average and 17.9 at most. An earlier 240 blocks across a pond with steep banks: 15.8 and 39.4, before the fix
  about 35 and 82. With the model's address wrong: stop, stay and "why are you stuck?" answered.
- **Not covered.** Nobody has played it as a person yet. A bot does not fetch its things after a death by itself; `/mcb goto death` takes it there.
