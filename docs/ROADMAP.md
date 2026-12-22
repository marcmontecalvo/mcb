# MCB roadmap

**Phase 2 lab UI delivered (Nov 15, 2026). As of Nov 16 the order puts bot capability first: baseline battery, build reach at height, underground iron, then in-game commands.** The shared run contract is documented in
[RUN_CONFIG.md](RUN_CONFIG.md), with completed implementation and verification
in [IMPLEMENTED.md](IMPLEMENTED.md).

This is the short list of upcoming work. Product and architecture decisions live
in [DECISIONS.md](DECISIONS.md) and the authoritative
[navigation direction](NAVIGATION_DIRECTION_2026-10-28.md). Implementation
evidence and limits are summarized in [IMPLEMENTED.md](IMPLEMENTED.md). The
[index](INDEX.md) routes readers to plans, proof, reference material, and history.
The original 998-line roadmap snapshot is preserved verbatim in
[ROADMAP_HISTORY_2026-11-15.md](ROADMAP_HISTORY_2026-11-15.md); it is archive
material, not current work ordering.

## Java migration: state and next steps (November 30, 2026)

Spec: [migration/ARCHITECTURE.md](migration/ARCHITECTURE.md) (binding); plans for the units
not yet ported are in [migration/](migration/README.md). Decisions: [DECISIONS.md](DECISIONS.md)
"Java migration, first wave". This section sets the order of the build, multi-bot and
Python-navigation items below; where they disagree, this section wins.

**Leftover Python (Dec 19).** Part 1 is done: no Python world memory, `CompanionBody` is a thin client, and the
companion host forwards to the mod (spawn spot, respawn, dressing and kept guard settings live in the mod's
companion keeper, checked live by `check-companion-keeper.py`). Chunk D1 is done: the October C1/G1/G2 harness
is deleted in Python and Java, the lab world is built by mcb-lab's `LabWorld`, and the Q4 qualifier level is gone.
Chunk D2 is done: one standard awareness (schema 2), no presets, no cell sensor. The arena moved in six slices (slices 1, kits and roles, 2, designs and plans, 3, standings, 4, the lobby's menus, 5, the lobby state machine, and 6, the match driver, are all done and checked live: [migration/ARENA_PORT_2026-12-20.md](migration/ARENA_PORT_2026-12-20.md)). Next: the chat track (one Java LLM client, then the talker, `llm_chat` and the
coordinator), then combat expansion. Order and rules: [migration/PLAN_2026-12-19.md](migration/PLAN_2026-12-19.md).

**Done (live, Dec 22): bot-only matches differ.** Matches of one series now seat each side from a pad shifted by the series id, the side and the match number (`PadShift`; initial seating, respawns and allied mobs share it), so `--repeat N` is no longer one sample by construction. Confirmed on a live 3-match duel series (results/companion/arena/20261222T180620Z.json): 19.0s red, 7.5s blue, 5.5s red, so the matches are real samples (#117 closed). A thread can now run its own arena server as instance `arena-<tag>`.

**Open: a protected cell in a build's site blocks the whole job.** Decided December 3, not built: go round one in the
margin, and stop before any work for one in the footprint (DECISIONS "Protected cells in a build's site").

**State.** `mcb-core/` (plain Java 25, JUnit 5, 80% line gate per package, goldens recorded
from the Python) holds `base`, `route`, `reach`, `nav`, `supply`, `sim`, `building` and `gather`;
`mcb-body` bundles them and adds job ops, `region_dump` and the `goto` op. Companion walks run
on the Java `goto`. The mod registers the `build` and `gather` job kinds. The gather job is proven live
by `check-gather-job.py` (Dec 1, IMPLEMENTED "Java gather job") and `run-gather.py` drives it (Dec 2).
Since Dec 7 the lab's builds run on the Java build job too (`scripts/run-build.py`, below). Live on the merged mod
(Nov 30, after the descent/abilities change and the sign fix): `check-goto.py` 20/20,
`check-jobs.py` 16/16, battery subset 8/8, one-bot house-large structure PASS in 1,096 s
(baseline 1,154-1,343 s) and details PASS in 437 s (baseline 533-596 s), one run each. The
site phase passed in 513 s (baseline 538-570 s) on the mod before that change and has not
been rerun since. Runs and the two check faults found on the way: IMPLEMENTED.md "Abilities
on by default and health-priced descent".

**Java build driver (Dec 7 #59, Dec 17 multi-bot verified, done).** The Java driver passes small-house
(run `20261206T232610025123Z`), shut-in (run `20261207T122513899099Z`), and full `house-large` from bare ground
through details across 1, 2, and 3 bots on Fix 25 (`mcb-body-0.1.0.jar`, `source_hash:
7a46cf65d810bfef95b6758127dffb983fee440cb231aedd0e4babf082e3d940`):
- **Q2 fast qual:** `16 PASS, 0 FAIL, 0 UNSURE` (`standstill: NONE`, `search cap: NONE`).
- **1-bot `house-large`** (`20261215T162148945462Z`): `1484.16 s` job (`site: 447.53 s`, `structure: 516.00 s`,
  `details: 520.62 s`), `1227/1227`, `0` violations.
- **2-bot `house-large`** (`20261217T234811387894Z`): `983.50 s` job (**1.51×** vs 1-bot; `site: 304.92 s`,
  `structure: 312.53 s`, `details: 366.05 s`), `1227/1227`, `0` wrong/missing/leftover/scaffolds, `0` violations,
  `0` faults.
- **3-bot `house-large`** (`20261217T233231740225Z`): `793.16 s` job (**1.87×** vs 1-bot; `site: 225.83 s`,
  `structure: 275.48 s`, `details: 291.84 s`), `1227/1227`, `0` wrong/missing/leftover/scaffolds, `0` violations,
  `0` faults.

**Next sprint: multi-bot throughput, continuous compound plans, and peer resupply.** While 3-bot `house-large` passes
cleanly with `0` standstills, scaling sits at `1.87×` due to three measured bottlenecks across 1/2/3-bot telemetry:
1. **Compound `PickUp` drop sweeps & GPS-rerouting compound plans:** Replace stop-to-replan single-target walks with
   chained multi-drop sweeps and lookahead action staging, live mid-run plan/route patching when drops shift or peers
   claim adjacent cells, corridor-scoped `world_changed` filtering (to cut `18 → 98 → 181` `world_changed` route stops
   and `152 / 149 / 172` cancelled walks), and explicit walk-purpose tagging (`PickUp` vs chest fetch vs build) in logs.
   *Corridor-scoped `world_changed` done Dec 17:* a change near the route replans only when a step it touches no longer
   holds (`RoutePlanner.holds`, `route_change` events; parity matrix #26). Live stop counts still to measure.
   *Walk-purpose tags done Dec 17:* every walk event carries `purpose` (`pickup`, `chest`, `build`, `escape`, ...;
   `WalkPurpose`), so live runs split walk time by why the bot walked.
   *Baseline on `a003dd22` (Dec 18, seed 31415926, `--supply`):* 1 bot `1452.1 s` (`20261218T053214877376Z`), 2 bots
   `895.3 s` (`1.62×`), 3 bots `768.4 s` (`1.89×`, `20261218T061250090623Z`); target under `726 s`. Details scales
   worst (`1.69×`): 39 pickup walks cost about 147 bot-seconds of detours away from work still in reach.
   *Pickups deferred Dec 18:* work in reach first; a drop within 4 blocks on the body's level is picked up between
   cells, any drop once the body is out of work (nearest first), and drops within 1200 ticks of despawning before
   anything else (`Fallen`, `DropWatch.ticksLeft`, parity matrix #29). Live on `18f71461`, 3 bots: `790.1 s`
   (`20261218T072522348765Z`) and `709.1 s` (`20261218T074000556359Z`, `2.05×`). Details went `269 → 243 / 226 s`, and
   its pickup walking `101 → 21 / 36` bot-seconds. Structure, which this change does not touch, spread `225–277 s` on
   one commit, so totals need several samples. Site build walks were up in both runs (`202 → 271 / 255` bot-seconds,
   more walks of the same length, not walks back from pickup tours); not yet explained.
   *Planning while walking done Dec 19 (offline):* a route that ends short of its goal has its next plan searched from
   its end while the body walks it, and taken up at the end where it got to, instead of the body standing still for a
   whole 10000-node search; a block heard past the stretch the motor walks cuts the route there and the motor walks
   on, GPS-style (`Prefetching`, `route_prefetch_*` events, parity matrix #49). A teammate on the ray is waited for, not given up (`MineBlocks.waitFor`, parity matrix
   #50): the cut made two bodies share a tunnel, and a refused block stranded a begun vein offline. Live (`4a438c8`,
   `house-large` seed 31415926, all pass, no stand-still in any): 2 bots `14:09 / 12:28` (was `13:27`–`14:36`, two of
   four with a stand-still); 3 bots `11:06 / 11:46` (was `11:37`–`13:56`, two of four with one, up to `3/1:12`). The
   cut fired 1–5 times a run and the prefetch was started 1–4 times and adopted in 8 of 9 (the other two dropped):
   build routes mostly reach their goal, so it is the long partial ones it pays on.
2. **Water-edge `route_swept_geometry_unknown_or_unsafe` / `unreachable` fixes:** Fix shoreline/seagrass swept-box
   checks causing `63 → 91 → 109` (`route_swept_geometry_unknown_or_unsafe`) failures and replans.
   All 109 3-bot stops were on one shallow pond: 60 wading, 38 on the dry shore (20 facing water), 10 diving, 1 on a
   lily pad, 30 of them rapid repeats. *Dec 17:* a swept stop now logs which check refused it, the step and the body's
   pose (`native_route_finished` `detail`), so the next live run names the root cause.
   *Wading fix Dec 18:* the 1-bot run `20261218T031832897825Z` named it: 148 of 151 stops were `site=dive` on bank ↔
   wading steps. The motor took every edge touching a 1-deep wading stance (water at the feet, floor under, air at the
   head) as a 3D dive, and the dive sweep refused the bank block. Wading edges now walk, as in Python; only a stance with
   the head under water dives (`RouteGeometry.wading`, parity matrix #27). Live stop counts still to measure.
   *Ridge scaffold wall fixed Dec 18:* the same 1-bot run failed details after raising 36 scaffold columns along a
   slab-sided roof ridge: the reach walk could not step onto slabs, so the body looked shut in, and each column passed
   geometry but freed nothing. The reach walk now walks slabs and a column must free the body in that walk (matrix #28).
3. **Direct peer handoff, cost- & capacity-gated courier resupply, and proactive chest junk stowing:** Reduce
   `8 → 13 → 16` chest fetches (`1,089 → 2,141 → 2,992` fetch ticks; mean ticks/fetch `136.1 → 164.7 → 187.0`) via
   in-place teammate transfers when a peer holds spare needed blocks, courier pickups gated by both net travel savings
   and available inventory capacity past `SPARE_SLOTS = 2` (or partial-load swaps that strictly reduce crew round-trips),
   and stowing stray/junk blocks during chest visits.

**Python build runner deleted (Dec 7, #57, done).** The Java driver is now `scripts/run-build.py`; the Python
runner, its job wrapper, site prep, scaffolding planner, order simulator, placement sight/state, progress watch,
temporary-block list and the scaffold course are gone, with their tests and the golden generators that used
them (the golden JSON stays as frozen fixtures, `mcb-core/golden/README.md`). `build_plan.py` keeps only
templates, the site box and block classes. The battery's `site-fill` is `run-build.py --until site`. Next in
the port: #71, #75, #76, #77 (#60, #72, #73, #74 done Dec 7).

**Fix parity with the old Python (Dec 7, #71 verified live Dec 17).** Every Java fix since Nov 28 was compared with the
Python it replaced, at Nov 3 (`1fcbf683`) and in the last tree before each file's deletion
([migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md)). Ported: the scaffold
top-up on every chest visit (A1, an even share per body), surface explore from underground (A3), a fall the body
survives as a way out (A7), and all 25 Dec 15–17 live multi-bot findings (`house-large` 1/2/3-bot live passes above).
Two dead ports were deleted (A4, A5). The details unit bench now scales with bodies (Dec 18: 6,561 / 4,142 / 4,010
ticks for 1 / 2 / 3, cleanup 3,661 / 2,804 for 2 / 3), so the old "three slower than two" question is closed.

**Body agenda (Dec 18, design `docs/design/BODY_AGENDA_2026-12-18.md`).** Slice 1 is on `main`
(`5701b9aa`, battery 27/27): the hub agenda, the guarded body view, build and gather as routes, `give` and `take`
stops and the teammate food hand-off (matrix #32). The first live 3-bot `house-large` after it
(`20261218T163307282653Z`) failed details on a walk foothold sealed in the attic channel under the ridge; walks now
keep out of sealed template air (matrix #33), and the 2- and 3-bot runs are repeated on that fix. Next slices: meals,
pickups, the guard onto the agenda. Until the guard is a stop, it holds the
agenda (`JobHub.guardHolds`/`guardReleases`): the running stop ends `preempted:guard` and none starts until the
defence ends. Before the structure-tail materials hand-off: `Handoffs` hides every drop of the reserved item within
12 blocks of the landing cell, so a gather drop of the same item there would be hidden too. Identify the thrown stack
by its thrower (a `thrower` field on `Drop`) instead.

**Qualification update.** Before the shared-contract merge, the one-bot house passed site in
548 s, structure in 1,096 / 1,041 / 1,086 s and details in 437 / 433 / 436 s. On
`2b42fe4`, goto passed 23/23 and jobs passed 16/16. The full battery passed 13/18.
Vine escape, scaffold course and scaffold challenges failed their objectives. Iron-xray
and iron-raw achieved their objectives but exceeded the standstill threshold. Iron-raw
also hit the search cap near its goal. See the integration worktree's
`results/battery/qual-2b42fe4/q2/SUMMARY.md`. On `fbe3d78` the full battery passed 15/18:
the vine, scaffold-course, scaffold-challenges and iron-raw cases pass. `scaffold` failed on a
pillar check-placement had left behind (fixed in `553872c`, rerun PASS). `iron-xray` (191 s
standstill at the search cap) passes on `79bc623`. `small-house` built every block there, but the
run failed on a 5.8 s standstill at its end: waits for the sensor in the Python build runner ran
to their full 60 ticks. They now end when the house is seen finished. One plan over all stands of a
goal and partial routes (see [IMPLEMENTED.md](IMPLEMENTED.md)) are newer than these runs. With them,
the one-bot house failed on Dec 1 (1,208/1,227): a step order's reserve was one total capped at 128.
The reserve is now per item, and on `1dfc6d3` structure and details pass (1,227/1,227); on the combined
`8c62ae1` all three stages pass (job 498, 721 and 392 s, one run each). Open: standstills of 5 s or more
in every stage (longest 14 s), as on Nov 30. Dec 1 cases: a build approach that times out
(`native_step_no_progress`), a route step that runs to its deadline (`route_step_deadline`, 10-11 s, twice),
and a 10 s search before `unreachable`.

**Open from the scaffold merge (`8a48c44`).**
- Done (Dec 22, #61): `scaffold-challenges` `descend` now passes in 19 s with one 4,638-node search (was 8,576 and a 7.4 s stand); no standstill. The
  safe descent places up to 15 scaffolding blocks, so the honest search is large; no loose estimate left to fix.
- Done (Dec 7, #60): `companion_body.collect_drops` / `walk_to_drop` walked to scaffolding that had already
  fallen. The Java `DropWatch` (build `Fallen`, gather `CollectDrops`) follows each item to where it rests; the
  Python pickup and the dead Python gather loop are deleted (matrix A8).
- `provablyUnreachable` is now sliced by the plan deadline (#62: a resumable flood, 256 cells per look at the clock, before the search proper). The dig and rise fields behind the estimate are sliced the same way (4,096 cells per look at the clock), and an expansion waits for its next price across ticks, so the search order is unchanged. A redirected walk keeps walking while the way to the new place is searched (parity matrix #106).
- A starving gather body now looks for game ring by ring round home when no animal is in view and no chest or teammate has food (#63), and gives the hunger up when every place is searched. Still open: harvesting crops as a food source.

**Migration sequence.** On main: step 2, step 5 (S3-S7), step 4's unit and job kind,
step 6's unit and job kind, the navigation change for goals with many stands, and step 3's simulator
rebuild with gather's whole-tree felling (offline only).
Scaffold routes are on main (live: 14 of 16, [IMPLEMENTED.md](IMPLEMENTED.md)).
Also on main since Dec 1 evening, offline gates only: the build unit's finishes, step 7 (companion goto, follow, gather and
build as Java jobs) and crew memory part 1; their live checks are owed. The December 2 FOUND.md pass (hindered walks,
trees as one unit, drop range, strays, withheld shortfall, simulator inventory) is documented in handoff 5.3; its open
questions in 5.2 and the #92 follow-ups are resolved (`P4`/`P4b`, `P12`–`P14b`, `P16` dropped, `P18`–`P24`). Also Dec 2, offline only: worn-tool replacement, gather callers on the mod (`gather_plan`),
gather pool steps 1-4 (shared deposits, sides) step 5 (Dec 3: the work pool, stopping at the count) and step 6 (Dec 3: finishing started deposits, `finish_deposits`), step 7 (Dec 3: `CraftSplit`, crafted wants split in whole crafts), re-offering crafted work to a body that is done (Dec 3), the shut-in build bot's break-out, and the planner's held items; one live
qualification round is owed for all of it. Where everything stands and what comes next:
[migration/HANDOFF_2026-12-02.md](migration/HANDOFF_2026-12-02.md).

1. Finish the live requalification (site passed on the merged mod, `8c62ae1`): repeat
   structure and details twice more each so the comparison with the baseline (3 runs each:
   site 538-570 s, structure 1,154-1,343 s, details 533-596 s) is a measured figure; run the
   full Q2 battery; run a raid and a PvP round on the arena server, which got the same mod
   (its combat code did not change, but `BodyRuntime`, `StepMotor` and `BodyHub` did). Check
   that a bare-handed cut is priced at its real duration: the default walk cut into a
   stone-sealed cell by hand, 175 ticks for the first block (run `20261130T164710714920Z`).
2. (Done, #69.) Shared-contract changes in `base`: `Body.goTo(Goal, WalkRules)` with everything on by
   default (protected cells, costly cells, keep-shut doors, reserved items, no-fall-damage
   flag); a radius goal (`Goal.near`; Python walks use it, except where cells must be avoided);
   health and food on the body; break with a chosen tool; furnace action; eat a chosen item;
   job factory and per-job error isolation in `JobHub` (replacing the mod's `GuardedJob`),
   bounded snapshot retention; claim listing by kind; one shared item/block/recipe table
   (supply's `RecipeBook` and the simulator's `Recipes` overlap); make `RouteGeometry`
   public and delete reach's `RouteStanding` adapter.
3. (Done, #70.) Simulator rebuild on the real code: real reach rules as the default (delete `BasicRules`),
   the real navigator as the walker with health and fall damage, scaffold climbing and
   collapse (moving the build unit's test stand-ins `SimReach`, `ClimbWalk`, `FaceBody`,
   `ScaffoldPhysics` into `sim`), partial chest transfers as the live mod does them, the
   block pack as a simulator resource. Asked for by the build unit: pillar and terrain edits,
   plant pots, a public `setFeet`, and sim's `GoldenWorlds` in place of the copy in
   `build.testing`; `ScriptedBody` that settles by itself.
4. (Merged offline; left: [handoff](migration/handoff_build.md).) Finish the build unit: materials through the supply ledger (trips, crafting, returning
   leftovers; the three baseline cases: a chest emptied mid-trip, two bodies needing one
   crafting table, three bodies never taking more than the job needs; an idle body must get
   work when the busy ones already hold the whole need); raise a stalled site cell again
   (Python's `MAX_CELL_STALLS`, not ported); `BuildJob` as a job kind in
   the mod with walk rules from the job; a thin `run-build.py` that starts the job, watches
   its snapshot and writes the digest, with stage saves through `region_dump`; rerun the
   structure and details benches with equal work; find why three bodies were slower than two
   on details; scripted-human scenarios (correct blocks ahead, wrong blocks, breaking
   finished blocks, standing in a doorway, emptying a chest). Then live: one bot per phase
   against the baseline, then three bots. Target: three bots in about a third of the
   one-bot time, under half at worst.
5. Delete Python navigation: stages S3-S6 of
   [migration/py_nav_delete_plan.md](migration/py_nav_delete_plan.md) are done (the owner
   confirmed D1-D5 on Nov 30). S7 done Dec 7 (#72): the Java body ops only Python used are
   deleted (`follow_route`, `follow_step`, `follow_gap`, `plan_route`, `cancel_plan`, `planner_request`,
   `planner_set`, `planner_map`, `route_policy`, lab `natural_path` and `natural_probe`). Step 5 is done.
6. Gather unit ([migration/gather_port_spec.md](migration/gather_port_spec.md)): merged, proven
   on the simulator (scenarios G1-G10) and live ([handoff](migration/handoff_gather.md)). The lab
   gather runner and the `--supply` kit pricing use the mod. Done Dec 7 (#60, #73): the Python gather
   (runner, planner, options) is deleted; the named places moved to the Java place
   book (#75); the Python place graph and `companion_places.py` are deleted.
7. Companion jobs in Java ([migration/companion_port_spec.md](migration/companion_port_spec.md)):
   goto, follow, a player lookup, the job queue and per-bot stop run in Java, offline tested
   ([handoff](migration/handoff_companion.md)). Python keeps the MCP/HTTP API, intents, chat and
   a thin fleet view; the companion's gather and build run as the Java kinds. Done Dec 7 (#74): the
   live check passed 22/22 (`scripts/check-companion-jobs.py`, run 20261207T161206530536Z); the lab
   build runs on the Java kind (#57) and the Python build and gather runners are deleted (#57, #60).
   Done Dec 19 (branch `migrate/c-host-into-mod`, offline gates): the Host's own queue, the safe
   spot and respawn, the dressing and the defence settings moved into the mod (`CompanionKeeper`,
   `CompanionTender`, `GearWatch`, mcb-core `SafeSpot`/`SpawnSpot`/`CompanionBook`, `mcb-companions.json`).
   The Python host and session forward intents to the mod's `JobQueue` and watch `/jobs`;
   `companion_gear.py`, `companion_java.py` and `bridge.cancel_check` are deleted
   ([parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md) #51-55). Dec 22 (#55): the mod was
   installed and `mclab qual --fast` passed 16/16 on a fresh instance; the live job check then found
   P1-9 back (fixed, parity matrix #102) and passed 22/22 (run `20261222T220528797395Z`): P1-10 holds,
   and the longest of 64 short walk plans (18 steps at most) took 6 ticks.
8. Combat deciders in Java ([migration/combat_world_port_spec.md](migration/combat_world_port_spec.md),
   slices in [migration/COMBAT_PORT_PLAN_2026-12-07.md](migration/COMBAT_PORT_PLAN_2026-12-07.md)):
   done Dec 7: the named places (Java place book, slice 1) and the teams and directives (Java team
   book, slice 2). Done Dec 8 and merged to `main` (slice 3): the combat core, `AttackJob`, and guard run
   in the mod; the Python combat modules (`3.5c`, `958c3f2c`), `team_claim`, and `CompanionBody` fight
   wrappers are deleted; full fight/escape telemetry and death-step flush (`#101`, `a28a74db`) are in; live
   verified (`mclab qual --fast` 16/16, `check-companion-jobs.py` 22/22, `combat-trial.py` 12/12);
   `origin/port/combat-core` deleted (`#100` Loyalty trident stays open outside slice 3). Dec 19 (`#75`
   slice 4, `#77`): the Python world memory is deleted (`spatial_memory`, `spatial_archive`, `section_codec`,
   `pathing_grid`, `grid_cache`, `collision_geometry`, `memory_policy`, `terrain_transport`, `observation_worker`,
   `interaction_goal`), and with it the mod's `ServedTerrain`/`TerrainBatch`/`SectionScheduler` and the `/policy`
   `terrain_sections`; `CompanionBody` is a thin client (observe, op, trial, wear), and `body_ops`, `body_walk`
   and the Python `markers` are gone (the markers are Java now). Open: the live check scripts moved to `jobs_client.walk` (see IMPLEMENTED) are
   unrun. (The `sections` preset went in chunk D2: there is one awareness profile now.)
   Combat abilities (`design/COMBAT_ABILITIES_2026-12-18.md`, movement half `#118`): slices 0, 1a, 1b and 2+3 (mace
   opener on a wind-charge launch) and 3b (push, Wind Burst) done; next the movement measurements (distance, speed,
   acceleration and stopping for elytra, Riptide, pearls, wind charges and plain movement on each kind of ground), then
   4 (wind jump, 3-gap and water-clutch route edges) planned on those numbers.
   Movement slice A (shared move script, live recorder, simulator replay; key scale fixed) done; block effects (ice, slime,
   honey, soul sand with Soul Speed, bubble columns, currents) done (`BlockEffects`); potion effects, Depth Strider next,
   plus a swim script. Gliding, firework rockets and Riptide are in the simulator (`Gliding`, formulas in
   `MOVEMENT_RULES.md`) and recorded live. Powder snow and freezing (simulator, boots floor, wade out, frost) done (`PowderSnow`); its live trial is recorded and replays exact (bare and boots). Crawling by pose fit, item-use slowdown and combo scripts (wind jump, rocket mid-glide) are in the simulator and recorded live (`MOVEMENT_RECORDINGS.md`: every row recorded).
   Combat slice 10 (techniques before choices): Riptide and elytra dive with a mace strike (chosen in `Tactics`), the spear's Lunge on the jab, and `glide_boost` (wind charges thrown behind while gliding) are in the mod and live-checked (`scripts/check-combat-lifts.py`); the bots choose the first two, the glide boost is chosen only as an escape (`Glides.escape`), not for chasing yet. The pearl gap-closer (`pearl_close`) is live-checked against a moving foe and chosen by `AttackJob` for a far foe (`Pearls.close`, a refused hop walks).
9. People building alongside bots: simulator scenarios with the scripted human, then manual
   testing in the lab world.
10. Then delete the remaining Python build, supply, gather, companion-body and combat
    modules and their tests as each unit is live-qualified, and revisit Arena team
    coordination (already listed below).

**Known open faults.** A chain at [-6,75,63] failed `no_spot` live while the offline
reconstruction finds four spots (unresolved; the new refusal detail should explain the next
occurrence). `hill_water` does not check air recovery. The reach goal uses the server's reach
distance and ignores the caller's. (`build_stats` and the digest read the
Java `long_stops` now, and each stall exports its `recovery`: Dec 22.) Asked of `reach` by nav and the build unit and not done: the
route to a spot taken from the walk flood, and a flag saying a search hit its limit. The
details bench now scales (4,142 ticks with two bodies, 4,010 with three, Dec 18); the site
bench reaches 2.08x with three (1,633 / 786 ticks). Part of the gap was the leaf tail (`Regions.finishing`, 803 → 786);
the rest is not yet explained. The `D:\mcb` checkout's CRLF working files from before
`.gitattributes` were deleted and checked out again on Dec 22 (#91; only the `.bat` files keep CRLF, by
attribute). If `git ls-files --eol | grep w/crlf` lists more, do the same.

## Work order

Phase 2 passed Python, UI, desktop and narrow-screen checks; see
[IMPLEMENTED.md](IMPLEMENTED.md) for verification and scope. The Nov 16, 2026
review found the lab tooling ahead of the bot, so bot capability now comes first
and durable comparison moves down. Preserve single-world/body ownership and
qualification gates throughout. A UI, mock, or local test does not qualify
Minecraft behavior.

| Phase | Track | Status and next deliverable | Authority / evidence |
|---|---|---|---|
| B1 | Baseline battery | **In progress (Nov 16).** Run one full battery (`scripts/run-battery.py`) on the current commit before changing behavior; the smelt_wait livelock fix (d4710b3) and recursion fix (ad41dc0) are unproven live. Output: `results/battery/20261116-review-baseline`. | [IMPLEMENTED.md](IMPLEMENTED.md) (record the result there once run) |
| B2 | Build reach at height | **Closed for the large house (Nov 20–22).** One bot finishes the 1,227-block large house: 1227/1227 in run 20261120T141244368734Z, and again in the Nov 21–22 stage labs (details labs 5/5, 1227/1227, nothing skipped); see [IMPLEMENTED.md](IMPLEMENTED.md) "Build travel" and "Stage labs". The earlier 666/1227 (run 20261110T095528994372Z) is history. Speed work continues in B2b. Not re-recorded since: the small house without staging (last record 63/84, `state_unreachable`). | [IMPLEMENTED.md](IMPLEMENTED.md), [BUILD_AND_GATHER_PLAN_2026-11-01.md](BUILD_AND_GATHER_PLAN_2026-11-01.md) |
| B2a | House-large speed | **Closed (Nov 21, fix/build-travel merged).** Build-travel, scaffold-bridge, `riseField`/`scaffold_drop`, cleanup and materials fixes (IMPLEMENTED "Build travel"; full history in [ROADMAP_HISTORY_2026-11-15.md](ROADMAP_HISTORY_2026-11-15.md)). Job time 59:32 → 51:28 → 44:16 → 43 min (runs 20261120T113050800552Z, 20261120T141244368734Z, 20261121T154048852669Z, 20261121T171016886377Z); scaffold challenges 7/7. The 10–15 min target was not met: carried to B2b. | [IMPLEMENTED.md](IMPLEMENTED.md) |
| B2b | House-large speed, part 2 | **In progress.** **Nov 30 (multi-build worktree):** companion walks now run on the Java `goto` (IMPLEMENTED "Companion walks on the Java `goto`"); Q-battery subset passes. **Superseded Nov 30:** the one-bot house-large ran (site PASS, structure and details failed on faults since fixed offline); the next steps are now the ordered list in "Java migration: state and next steps" above (the per-material reserve and the radius goal are in its step 2). The older "next" text was: a one-bot house-large on it, then delete the unused Python engine (S3–S6), then a per-material reserve and a radius goal in base. **Where we are (Nov 22, evening, main d07edfc):** storey build order, shut-in exit (#8), inventory freshness (#9) and scaffold-only foothold asks (#10) are merged. Site labs 4/4 four times (8:28–8:34). Six structure labs on d07edfc all 5/5: storeys 23:59 / 24:41 / 18:59, zones 24:00 / 20:24 / 23:53, a tie (DECISIONS "Validation series"). **Next, in order:** (1) ~~Fix the shut-in `get_down` landing inside the same pocket (#11) and give cleanup retry rounds (#12)~~ done (7e34f1b, IMPLEMENTED "Shut-in drop to the goal and cleanup retries"). (2) ~~Run 2 more details labs from `structure_done`~~ done: 3/3 passed 5/5 on `b3717f6`/`7e34f1b` (20261122T212004328372Z 11:02, 20261122T215704799669Z 8:29, 20261122T220712351331Z 10:10; mean 9:54, empty diff, nothing skipped). (3) ~~Fix `goal_no_progress` cutting off valid detours by measuring progress along the route, with an A/B (#13)~~ done (532e0d4, IMPLEMENTED "Route-progress guard for detours"): Q2 7/7 PASS; details A/B dropped `goal_no_progress` from 9/7/7 to 0/0, watchdog stalls from 4/2/3 to 0/0, and mean job time from 9:54 to 7:35 (20261122T222920754771Z 7:40, 20261122T223831364743Z 7:29); structure lab 20261122T224723178689Z (storeys) 5/5 in 20:15 with 0 `goal_no_progress` and 0 mid-build standstills. ~~(4) Whole house-large builds, storeys vs zones, then decide the default (#14)~~ closed (superseded by the Java build unit, #59/#71). Smaller open findings are tracked in #15. Storey build order (Nov 22, feat/storey-order; IMPLEMENTED "Storey build order and band stages", DECISIONS "Storey build order and band stages"): the structure lab from site_ready went from 23:08 job / 20:10 structure (zones, 20261122T060550689437Z) to 18:50 / 16:10 (storeys, 20261122T081253390045Z, 0 skipped). On the same code (b98da15, one run each): zones 21:51 / 18:29 (20261122T131804981949Z), storeys 19:02 / 16:27 (20261122T134204587491Z); storeys runs spread 18:50–21:19, so one pair is not decisive. Per-storey `band_N` stages run one band alone. Next: a whole house-large build in storeys order against zones, then make storeys the default if it wins. Open from those labs: ridge route flapping (plans reported "reached" and cancelled again, Java motor); a route that cut the same wall cells (-18,70..72,68) more than once through `costly_positions` (`BUILD_BREAK_COST` 300; re-placed, but slow); `state_unreachable` on roof slabs and stairs (7 in the last lab, all retried in). Earlier: stage labs (Nov 21, LAB_OPERATIONS "Stage labs") let each part run alone: `--until site`, `--from site_ready [--until structure]`, `--from structure_done`; live: site 8:48, structure 22:43, details 9:55 (IMPLEMENTED "Stage labs"). First a house-large `--inspect` on main to confirm the B2a fixes live (chest stances, materials-stop cleanup). Then the time, measured in 20261121T171016886377Z: structure 23:05 and site prep 7:20 of 43 min. Open from B2a (walking-distance stance ranking and nearest-first cleanup are done, ea77416): near-goal search-cap hits (mostly `pillar_to`); `goal_no_progress` stalls; prefetches started far above adopted; site prep water leaks; slow scaffold descents; leftover temporaries crowding inside stances; Python build decisions not logged (no `build_note`, which in-game narration also needs); one stack of scaffolding from the supply. Surface digging (seen live in 20261121T180806599463Z, Nov 21): short of dirt, the bot dug it out of flat ground, leaving 1–2 deep holes, before cutting into the hillside next to it. Any dirt within `SURFACE_BELOW` (12) under the bot qualifies and the nearest wins (`gather_runner` surface `find_blocks`); prefer blocks with an open side (banks, hillsides, cut faces) and never pit walkable flat ground. Materials on hand (Nov 21, DECISIONS "Materials on hand"): the water plug and site-prep fill spare the house's blocks (`plug_keep`, `fill_stock`), fill is stone below and dirt on the ground layer, two stacks of scaffolding carried and the only climbing block (`scaffold_only`), site-prep dirt back to the chests; not yet run live. Still open from the run-10 review (20261121T180806599463Z): the first structure zone follows the last site-prep cell (`build_runner` `focus`), the zone focus holds the body in one zone to its roof, scarce blocks are not spent first on cells others wait on (log-row ends, column bases); cleanup left a dirt step on the roof and broke 4 wall cells reaching it without putting them back (a route may break built cells, but the build must re-place them, and cleanup must take down what its own routes placed). Target 10–15 min. | [ROADMAP_HISTORY_2026-11-15.md](ROADMAP_HISTORY_2026-11-15.md) |
| B3 | Underground iron | Fix `descent_failed:walk_failed`; mine at the knowledge-pack ore depth instead of surface ring walks; strip legs that reach ore. | [BUILD_AND_GATHER_PLAN_2026-11-01.md](BUILD_AND_GATHER_PLAN_2026-11-01.md) |
| 4 | One-bot companion and MCP (slim, pulled forward) | **In progress (feat/mcb-command merged; not yet used live).** In-game `/mcb status\|goto\|gather\|build\|stop` with an owner allowlist (`config/companion.json`: empty lists let every player in; ships with the operator as owner) and a deterministic stop; the lab supervisor runs the reply service for the server's whole life (`mclab companion-service` still runs it alone); `status` answers from the active dashboard session or else the newest live run (run-build.py included, an `--inspect` hold reads as finished); `goto` is not wired yet; a "why are you stalled?" answer from real state. **LLM wiring (Nov 23, feat/companion-llm; live on the play server: spawn and idle, MCP status, goto, stop mid-route and recovery from a failed start verified; the respawn-after-death fix, follow, chat and the gather that a zombie interrupted still to do):** a separate play server (`mcplay`, ports 25565/8775/8776/8777, mcb-body only) whose supervisor runs a persistent companion host: one bot (MCBot) that keeps its inventory, a job queue with cancel, an MCP stdio server (`mcb-mcp`) and in-game chat answered by Atom Qwen with stop handled in code. **Next:** the rest of [COMPANION_LLM_PLAN_2026-11-23.md](COMPANION_LLM_PLAN_2026-11-23.md) section 7 with a player in the world (follow, chat "come here", `/kill MCBot` recovery, stop with the model unreachable) and a daytime gather of a log type the biome has. | [COMPANION_LLM_PLAN_2026-11-23.md](COMPANION_LLM_PLAN_2026-11-23.md), [LAB_COMPANION_PLAN_2026-11-15.md](LAB_COMPANION_PLAN_2026-11-15.md), [DECISIONS.md](DECISIONS.md) |
| B4 | Project layer | **Planned.** Saved project record (site, template, materials remaining, progress); saved chest contents in the existing place graph; base chest cluster with capacity; resource-sightings table; resume after restart. | [IMPLEMENTED.md](IMPLEMENTED.md) (current place graph and save state) |
| B5 | Night shelter and death recovery | **In progress (feat/companion-llm).** Death recovery: the companion respawns at the world spawn and remembers the place `death`. Auto-defence built and unit-tested, not yet live: the host guard interrupts a job; the bot fights (mcb-body `fight` op) when armed above the health floor (default 3 hearts), else fetches a weapon from a base chest, stays with an ally, shelters at the `base` place, or burrows into a sealed hole until healed and armed or day; creepers and wardens are avoided. Combat technique (Nov 23): per-target tactics and weapons, forecast jump crits (every sword and axe hit a crit), bow snipe, the spear's charge with its jab up close, creeper hit-and-back, a sprint-jumping `escape` distinct from `walk_away`, chase paths round ledges, archers counted as threats out to their bow's range. Eight live matrices ran, the last two ten trials per cell, then groups (2 and 3 skeletons, 3 zombies, 2 zombies and a skeleton); their faults are fixed ([COMPANION_COMBAT_PLAN_2026-11-23.md](COMPANION_COMBAT_PLAN_2026-11-23.md) sections 6 to 13). Raid mobs (Nov 24): pillager, vindicator and witch won 10/10; evoker and ravager lost, so the evoker is now shot first and the ravager met behind an off-hand shield (live Dec 22: 4 of 4); a Loyalty trident is thrown from the bow's band (live Dec 22: 10 of 10); a fight reports damage taken by source and a death ends it `died`. Owner-commanded combat (built and unit-tested, not yet live): the `attack` job (a player by name, the nearest mob of a type or the nearest hostile; optional weapon) reachable as `/mcb attack`, MCP, the control API and the chat model, plus `/mcb defense`; hitting a player needs the operator or a name the config lists; `/mcb stop` cancels a running fight op in the mod; the mod gained `allow_player` and `GET /players` (plan section 14). Not built: the `guard` job. The shield and trident checks passed live (Dec 22). Next: the ordered attack check, then the raid ladder up to a full wave; a lone spear against a group; then test at night; later the bow after a charge, the dragon. Then beds (sleep instead of hiding). | [COMPANION_DEFENSE_PLAN_2026-11-23.md](COMPANION_DEFENSE_PLAN_2026-11-23.md) |
| B6 | Lab UI | **Mostly done.** Readable live view, history, compare, gather/build forms, schematic convert (History tab), run delete (Recent runs), the arena designer under the arena picker and the stop button for an `--inspect`/`--stage` hold (writes the run's `STOP`) are in the React app. The Live activity tab shows the arena's players, positions, a top-down map and bot gear (`/api/arena/live`, #83). Still open: the same panel for the lab and play servers, terrain/walls on the map, a "Use my position" button on the build form; then `/legacy` can retire. | [LAB_UI.md](LAB_UI.md) |
| 3 | Durable comparison | **Deferred** until enough live runs are worth comparing. Persist normalized run and per-case summaries before pruning; compare only matching tasks and show configuration/provenance differences before metric deltas. Preserve partial and killed runs and distinguish zero from missing. | [LAB_COMPANION_PLAN_2026-11-15.md](LAB_COMPANION_PLAN_2026-11-15.md) |
| 5 | Web voice | **Later.** Add browser push-to-talk, local transcription, and speech playback through the same chat and intent path, with cancellation and text fallback. Select engines after measuring latency. | [LAB_COMPANION_PLAN_2026-11-15.md](LAB_COMPANION_PLAN_2026-11-15.md) |
| B7 | Arena server and team games (ten built-in kits plus `raid-mobility` role preset for the move gear: done Dec 22) | **Phase 1 built (feat/companion-llm), live check pending.** A void-world arena instance (`mcarena`, port 25566, LAN) with a lobby at spawn; one **Arena** dashboard wizard (PvE, PvP, Kill race; roster picked from who is online and saved names, teams and an Op box, up to 8v8) and **Combat trials**; the bot hunts the other teams' players in PvP, commits to a target and ranges ones it cannot catch. Live PvP series with two people played (Nov 24). The scoreboard keeps the match (kills, downs; an after-action table in chat with damage dealt, taken and healed) and a series' standings in the lobby ([boards and recaps](ARENA_RUNTIME.md#boards-and-recaps)); the lab and mod check one protocol before a start. **Phase 2 built (merged from feat/multi-bot), live check pending:** several bots in one match (`MCBot`, `MCBot2` …, an "Add a bot" button). **Built, live check pending:** bot renames from the roster (✎) and a `■` team mark before each name in team games. **Built, unit-tested, live check pending (Nov 28):** lobby menu playtest fixes ([LOBBY_MENU.md](LOBBY_MENU.md), protocol 8): a compact home, settings as a drafted list of pickers, respawns 0–10 (each or shared per team), clearer kit choices, dashboard kits live in game, failed starts reported, station answers on the action bar, match gear stripped in the lobby, the compass dupe closed, G shortcuts. **Next:** red and blue team skins (needs Mojang-signed textures); a live PvP series on the ranged targeting; then a 2-bot PvE match, then a 2v2 with one person and one bot a team. | [ARENA_RUNTIME.md](ARENA_RUNTIME.md#the-arena-server), [LAB_UI.md](LAB_UI.md) |
| B8 | Boss fights | **In progress (December 22).** Wither: one bot won 8 of 9 started fights on Hard, then 4 of 4 with no deaths once it drank milk for the lingering wither effect. | Next: Ender Dragon on the real End island (natural pillars, crystals and spawns), then Warden and Elder Guardian. |
| 6 | Skins and multiple bots | **Later, after one-bot jobs.** Investigate skin options first. Then make runtime, bridge, sessions, permissions, memory, and jobs body-ID aware; verify isolation before concurrent work or a coordinator role. **Multi-bot groundwork, MCP routing & team coordination built (live check pending):** the mod's body hub, the companion `Fleet` (own host, session and files per bot), arena matches with several bots, bot renames (`bot-names.json`), full multi-bot MCP/chat bus (`read_chat`, `wait_events`, `set_chat_mode`, per-bot `--bot --claim-chat`), live tactical directives (`tactic`, `team_status`, `team_say`, `set_teams`), per-team isolated blackboards, sequential multi-bot chat handoff, and the built-in LLM `TeamCoordinator` (`companion_coordinator.py`) wired into `arena_hunt` and `companion_host`. Skins (signed textures; random at join, red/blue per team) and live multi-bot verification remain. | [LAB_COMPANION_PLAN_2026-11-15.md](LAB_COMPANION_PLAN_2026-11-15.md) |

### Parallel existing tracks

- **Navigation:** follow the phase order and acceptance rules in
  [NAVIGATION_DIRECTION_2026-10-28.md](NAVIGATION_DIRECTION_2026-10-28.md).
  Recheck current source hashes, gate records, and live state before resuming any
  dated item in the archived roadmap. Never infer current qualification from old
  cohorts or from a code change.
- **Gathering and building:** use
  [BUILD_AND_GATHER_PLAN_2026-11-01.md](BUILD_AND_GATHER_PLAN_2026-11-01.md)
  and its current source-bound run records. Keep construction and gather claims
  separate from the initial C1 qualification profile.
- **Team coordination:** squad reflexes, raid roles, the captain's strategy and
  per-wave mob caps are in ([TEAM_COORDINATION.md](TEAM_COORDINATION.md), sections 9
  and 10). Verdict on raids: three bots on auto match or beat the squad. **Raid work
  is parked (Nov 29):** fight preemption, the medic and `spread` as the swarm default
  wait until a combat case needs them. Still open separately: the map observation gap
  after a bot's death, and player `health` in `arena_status` for PvP.
- **Several bots and a person on one build (Nov 29; since Nov 30 built in Java in `mcb-core/building`, partly: shared board, zones, towers, bridges, site phase; benches 2.24x with three bodies on the site phase; materials through the supply ledger, the mod job kind and the scripted-human scenarios are not done, so the order below continues in "Java migration" step 4):** direction in
  [DECISIONS.md](DECISIONS.md) "Several bots and a person on one build". In order:
  (1) a block-change feed and shared site state (protected cells, scaffolding) in the
  mod, and "already the right block" as a success; (2) a multi-bot stage lab with
  per-bot metrics, with one bot matching today's stage times; (3) one bot under
  scripted disturbance (cells placed, broken and cleared ahead of it); (4) 1 bot
  against 3 on a small clearing, a water fill, one storey band and the details (under
  2x is a fault); (5) short-lived claims and the claim readout in chat; (6) the whole
  large house with 4 bots, then with a person building alongside; (7) build orders for
  the captain.
- **Big builds (Dec 19):** the large mansion estate (`tests/fixtures/schematics/mansion-large.build.json`,
  169 x 40 x 142, 81,985 blocks, 67 times house-large) is converted as its litematic is, water kept (IMPLEMENTED
  "The large mansion estate"). The survival base dome (`dome-base.build.json`, 240 x 65 x 240, 844,297 blocks,
  10,503 water sources, mostly terrain) and the tower (`tower-large.build.json`, 157 x 273 x 87, 337,464 blocks) are
  converted too (IMPLEMENTED "The survival base dome and the tower"). The tower is 273 tall: its origin goes at y 47
  or lower to stay under the build limit. Tile entities and entities (chest contents, signs, banners, item frames)
  are not in the build format. Before a bot can finish the mansion, in order:
  (1) **water sources and waterlogged blocks in the build job** (#102). Today `PlaceStatus.FLUID` and `WorkProfile`
  skip fluid cells, so a template with water never finishes, and `States.DEFAULT_IGNORE` skips `waterlogged`, so a
  waterlogged stair placed dry counts as done. A player fills a pool of sources by placing ice and breaking it, or by
  placing and breaking kelp, or by bucket; in creative a source is placed outright. The mansion has 499 sources (pool
  and fountain); the dome has 10,503 sources, 18 lava and 1,879 waterlogged cells, the tower 43 waterlogged cells.
  (2) **incremental replanning** (#103). `Crew` rebuilds `Work` (`PlaceRules.plan` + `WorkProfile.of` over every
  place cell) on every board change, that is on every placement: O(n) a block and O(n^2) a build. With one body on
  the mansion, after the column-hash fix, a tick takes a median 221 µs but a p95 of 312 ms, and the first ten ticks
  take 4.9 s. The plan has to be kept up to date per changed cell.
  (3) **a compact template for multi-million-cell boxes** (#104). `Template` keeps every cell, air included, in a
  `LinkedHashMap` (about 67 MB per million cells, plus about 250 MB per million at job start). The dome and the tower
  are 3.7 million cells each.
  Then the tests (#105): creative with 1 to 5 bots (time to finish), and survival with the whole bill of materials
  carried in (shulkers from the operator; about 490 for the dome). Open question for Marc: whether the dome's terrain
  (440,616 stone, 103,352 dirt) is built block by block or the dome is set on matching ground.
  **What the big builds need after that, to come out as they are** (found Dec 19 by going through the three palettes
  against the Java job; doors, beds, tall plants, double slabs, candle and pickle counts, hanging blocks, falling
  blocks, flower pots, path blocks and farmland are already handled):
  container contents, sign text, banners, lectern books and pot sherds in the build format (#106; 1,702 dome
  containers hold items); flint and steel for portals, fire and lit candles (#107); grown blocks by bone meal or a
  wait, with ages that can't be seen ignored (#108; `age` is compared today); item frames, armor stands, paintings and
  minecarts (#109; 417 frames in the dome); animals and golems (#110).
- **Redstone (Dec 19):** today bots can place and use redstone blocks but nothing knows how a signal moves
  ([COMPANION_ABILITIES.md](COMPANION_ABILITIES.md) PROD-12, INT-06). Behaviour is checked in the real game through
  Fabric GameTest, not re-created in `SimWorld` (DECISIONS "Redstone is tested in the real game"). In order:
  (1) **the GameTest harness** in `mcb-lab` (#112);
  (2) **a schematic's circuits built without setting them off, then checked** (#111). `States.DEFAULT_IGNORE` skips
  `power` and `powered` but compares `lit`, `extended`, `triggered`, `locked` and `enabled`, which the circuit sets,
  not placement: the dome's 241 lit lamps, 1,208 hoppers turned off by power and 19 extended pistons can't match on
  placement, and its 140 levers that are on would be left off. Order: wiring unpowered, power sources last, TNT last
  and unpowered; the circuit's states are checked once it has run;
  (3) **iron doors and trapdoors in navigation** through their button, lever or plate (#113);
  (4) **the knowledge model** of what powers what, built as (2), (3) and (5) need it (#114);
  (5) **designs on request** from a library of tested designs (piston door, farms, sorter), not invented circuits
  (#115);
  (6) **running machines**: switches, inputs, outputs (#116).
- **Revisit arena team coordination after the Java migration:** once squad logic can
  run in the mod (live world, no round trip per look, a fight op the squad can
  interrupt), re-run `raid-ladder` and the 2v2 PvP pairs against `--solo`. The Nov 29
  verdict was measured with Python squad rules that end a fight op to look; in the mod
  that cost may be gone.
- **Follow qualification course (when follow moves into the mod):** rebuild the
  scripted leader from the deleted `companion-follow` branch (commit a60e59d): a
  stand-in player walks a polyline at a set speed with pauses, and the run reports
  mean gap, max gap and ticks more than 8 blocks behind. Its `LeaderWalk.java` is held
  at `runtime/holding/LeaderWalk.java` as a reference; do not copy its Python side.
  The simulated half is done (#89): `FollowSimTest` scripts a leader along a polyline
  with pauses and `Scene` reports mean gap, max gap and ticks beyond N blocks. The live
  Carpet stand-in leader for a real server is still open.
- **Java target (Nov 29):** task logic moves into the mod as it is touched, and the
  Python version is deleted in the same change ([DECISIONS.md](DECISIONS.md) "Target
  architecture"). First cleanup was the Python route controller
  (`SegmentedController.decide`): since Nov 30 companion walks no longer call it (one Java
  `goto` per walk), and the files are deleted in step 5 of "Java migration" above.
- **Multi-bot baseline (Nov 29, diagnostic; the Python build it measured is being replaced, see "Java migration" above):** large-house stages, 1 bot ×3 and 3 bots
  ×1, logs in `results/multi-baseline/`. One bot passed all 9 runs (site 538–556 s,
  structure 1,154–1,328 s, details 533–585 s). Three bots reached the target world in
  every stage but never faster, and at least one bot dropped out each time in the
  materials step (`Withdraw: missing_item`, `PlaceStation: no_free_spot`, 287 planks
  short mid-build). Structure with two bots working: 113 acts wasted on cells another
  bot had already changed, 27 stalls. Shared materials and stations come before
  block-level coordination.
- **Models:** G4/model experiments remain a separate track. Existing screening,
  provider probes, and tandem harness evidence do not amount to a learned-policy
  or full G4 qualification. See [IMPLEMENTED.md](IMPLEMENTED.md) and
  [INDEX.md](INDEX.md#model-work).

## Delivery rules

1. Build the frontend on the verified phase 1 config contract; keep runner
   behavior and source-bound qualification separate from UI work.
2. Deliver work in the table order above (bot items before deferred lab phases). Keep the server-side Python
   API, exclusive arena ownership, durable sessions, and deterministic stop path.
3. At every phase, record focused verification, remaining live checks, and any
   source or configuration hashes. Preserve failed attempts and don't merge
   denominators across different tasks or configurations.
4. Update [IMPLEMENTED.md](IMPLEMENTED.md) only for behavior supported by current
   code and cited proof; update this roadmap when a deliverable changes status.
5. Keep the original specification
   [Minecraft_AI_Technical_Handoff.md](../Minecraft_AI_Technical_Handoff.md)
   unchanged.

- Enchantment awareness (Dec 22): done and on `main` (gear dresser, Fire Aspect, Power/Flame/Impaling, foe armor from the glint, Feather Falling in falls; live kit E proof). Open: price crossbow, Punch, Knockback, Infinity, Channeling; Thorns, Respiration, Aqua Affinity. See IMPLEMENTED.md.
