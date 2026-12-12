# Fix parity matrix: Java fixes vs the Python they replaced (Dec 7 2026)

Every fix landed on `main` since Nov 28, plus this week's #71 items, set beside how Python handled the same problem.

## Which Python

Python was compared at two points, because neither alone is the whole story:

- **Nov 3, `1fcbf683`** (`3e09a075^`): the last tree before any Python was deleted for the migration. Read with
  `git show 1fcbf683:src/mclab/<file>.py`.
- **Last, before deletion**: `9b37a088^` (build, gather, supply, companion jobs), `fb1f55fd^` (goto, follow,
  defense), `18450385^` (navigation engine).

Python kept gaining code after Nov 3: about 49,000 lines and 49 new modules between `1fcbf683` and `9b37a088^`,
including the companion host (`companion_session.py`, Nov 23), `_scaffold_topup` (Nov 17), the foothold stock, the
explore climb-out, `_restore` and `_keep_shut`. Over the same weeks it was also cut down in place: `3e09a075` (Nov 3),
`11ce5bf0` (Nov 13, the Python route planner) and `c94c9c12` (Nov 30, 1,605 lines of `companion_body.py`, 424 of
`build_runner.py`). So a fix can exist only in the Nov 3 tree (cut later) or only in the last tree (added later). A
"none" below means none in either.

Verdicts: **Java better** (solves Python's case and more, or Python had the bug), **Same**, **Java only** (Python
never met the case; usually multi-bot, or a motion Python never made), **Java-only bug** (the fault came in with
the port), **Python better** (needs action), **n/a** (lab tooling, test-only pins).

## Needs action

| # | Issue | Java now | Python | What to do |
|---|---|---|---|---|
| A1 | Bodies on ordinary chest visits carried no scaffolding, so 3-bot builds ran out of the temporary block | `SupplyRules.scaffoldTopup` was called only from `ScaffoldMoves.load` (a planned tower). **Fixed**: `Supplies.footholds` (asked on every load) and `ScaffoldMoves.load` top each body up to an even share of the crew's scaffolding (≤128, `SupplyRules.scaffoldShare`) once it holds under half; when there is scaffolding it is the stock and no dirt is fetched. A first version also sent a body on a trip of its own for scaffolding (`footholdTrip`); that broke three building sims (doors, a hopper with no stance, a 2-body structure stalled at 177 cells) and is not what Python did, so it was taken out | Last: `companion_jobs.py:98 _scaffold_topup`, refill to 128 below 64, riding every chest restock (`:764`) and the scaffolding stage (`:865`); never a trip of its own. Not in Nov 3 (added Nov 17) | Java better for crews (even share instead of 128 each, which emptied the chests for the first body); revalidate with the 3-bot bench |
| A2 | Defense arming did not see weapons in crew chests (d4664bd7) | No Java change: the fix is in Python, `companion_session.py:954` (`GET /crews`) | Last only; the companion host did not exist on Nov 3 | **Ported (#75 slice 3, branch `port/combat-core`)**: the Java guard arms from the crew's stocked containers (`BodyHub` guard bases, `crews.stock(...)`, within `GuardLayer.BASE_EXTENT` of home); the Python copy goes at the 3.5b cut-over |
| A9 | A Loyalty trident is never thrown and recalled in Java (#75 slice 3) | `Inventory.Stack` carries no enchantments, so `Tactics.loyal` never sees one; the trident is held as a melee weapon | Last: `companion_combat.py loyal` read the enchantment from the inventory reply; `test_a_loyal_trident_in_the_inventory_is_thrown_at_a_skeleton` | Open: carry enchantments on `Inventory.Stack`, then the Java tactic already throws it |
| A3 | Explore for a surface target from underground (dea57e46) | dea57e46 put every explore point at the body's own depth, so a body in a mine walked rings in the mine looking for trees. **Ported**: `GatherWorker.explore` looks at the body's depth only for a step whose every source is `underground`; trees, animals and surface blocks are looked for on the surface round home, and the walk climbs out to it. A body more than `CLIMB_MIN` (4) under home looks for underground keys first, as a player finishes the mine before going up for wood. Tests: `GatherScenariosTest.aBodyUndergroundLooksForTreesOnTheSurface` (new, failed before), `aBodyUndergroundLooksForIronAtItsOwnDepth` (had passed by finding iron while looking for logs at depth) | Last: `gather_runner.py:403 explore` rings on the surface (`_surface_y`) and climbs out first when the goal is more than 4 above (`CLIMB_MIN`, run 20261113T202531741432Z). It is called for logs (`:883`), animals (`:1085`) and a restart walk (`:860`); ore is dug for with the staircase, not explored. Nov 3: rings at the job's first position, no climb | Done. The Java navigator climbs out on its own, so no separate climb step was needed |
| A4 | Dead port `SupplyRules.keeping` (`_keeping`) | No production caller. `makeRoom` already never deposits tools, scaffolding, shulkers or food (`Items.essential`) and keeps the wanted set (`TripPlan.java:79`) | Last: `companion_jobs.py:285`, used at `:814` | Done: deleted, with its assertion in `SupplyRulesGoldenTest.junk` |
| A5 | Dead port `Plan.heldBack` (`held_back`) | No production caller; the rule is inline at `PlaceRules.java:95`, refined per zone (`:81-85`) | Last: `build_plan.py:1328` | Done: deleted; the two test uses spell the rule out |
| A7 | A body on the roof would not cap the scaffold column it climbed (found by A1: with scaffolding carried, walks put columns up, as Python's did) | `WayOut.keeps` asked for a walk out of the site with drops of 3 at most, so the eave stair over the column was refused from every stand, 1066 times, until the tick cap (house-large structure bench, 2 bodies). **Fixed**: a fall the body survives at its health (`dropOut`, as `ShutIn` already takes first) is a way out too. Test: `WayOutTest.aFallTheBodySurvivesIsAWayOut` (failed before) | Last: `build_plan.py:1036 traps` looked one step round the spot (`has_exit`: a side cell with ground ≤3 below, a step up, or the scaffolding stood on), and `build_runner.py:584` notes "the navigator already took any drop the body's health allows" | Java better: keeps its whole-site walk check (the Nov 30 wall-top case) and now counts the fall Python's navigator took |
| A8 | #60: the scaffold course's take-down walked to scaffolding that had already fallen | Already ported before Dec 7: `DropWatch` (`mcb-core/reach/drops`) follows each item from where it appeared to where it comes to rest (its fall speed bounds where it can be between two looks; an item that stays still for 15 ticks is lying there), and one body goes for each. The build (`Fallen`, its towers' scaffolding and its own materials broken out of watched cells) and gather (`CollectDrops`) both use it. Tests: `DropWatchTest`, `DropWatchWaterTest` | Last: `companion_body.py collect_drops` / `walk_to_drop` returned None for an item still falling and retried after `DROP_POLL_TICKS`; the take-down leg still walked to the spot an item had fallen from. Nov 3: the same, without the retry | Java better. **Done (Dec 7)**: the dead Python is deleted (`collect_drops`, `walk_to_drop`, the Python gather loop `run_gather`/`_Exec`, `tree_removal.py`, `gather_dig.py`, `gather_strip.py`, `gather_fake.py`, and their tests); `gather_runner.py` keeps only the companion's station and container memory |
| A6 | Order of breaks within a layer | `BreakRules.java:62` gives the job-wide order (canopy leaves last, bottom up, x, z); each worker then picks by `LocalOrder.order` (`LocalOrder.java:37`): kind, y, inside corner, same item, **nearest the last edit**, then that base rank | Last: `build_plan.py:1223` canopy last, bottom up, then nearest the body first. Nov 3: top down | Same: the worker's pick already prefers the nearest. Nothing to port |
| A10 | Site hill-dirt over-digging and uncollected site filler drops | `Fallen` (`Crew.siteDrops`) watched only scaffolding and template materials (`small-house` has no `dirt`), `SiteTasks.fills` ignored lying drops and re-emitted `todo.size() - have` every board change, and `LocalOrder` broke bottom-up in `SITE` (170 hill breaks for 51 holes in `a2eaaa9b`). **Fixed**: `Crew.siteDrops` watches broken `FILLERS` drops during `SITE` (outside `Crew.fallen` so `CLEANUP` never chases surplus dirt), `SiteTasks.fills` counts lying drops and uses bounded `BORROW_MAX` batch hysteresis + `Worker` `PickUp` collection before re-borrowing, and `LocalOrder` breaks top-down in `SITE`. Live on small-house (seed 31415926), before → after: one bot site 116.5 → 54.4 s, blocks broken 215 → 108 (`20261210T144208145013Z` → `20261212T040409078226Z`); two bots 70.8 → 39.1 s, 223 → 111 (`20261209T183337413607Z` → `20261212T041406752839Z`); three bots 52.6 → 32.7 s, 217 → 110 (`20261209T183634498369Z` → `20261212T041556850932Z`); 84/84 correct and no standstill in each | Last: `site_prep.py:444-462,582-584,653` cut one bounded batch (`min(len(plan.fills), 64)`), called `collect_drops(...)` after sweeps/cuts before filling, and broke `-p[1]` top-down. Nov 3 (`1fcbf683`): `site_prep.py` did not exist yet | Java better for crews (shared `DropWatch` tracking across multi-bot crews + bounded per-crew batching instead of one-body `collect_drops`) |

The dead-port sweep checked 138 "Port of / Python" comments across `mcb-core/*/src/main` and `mcb-body/src/main`;
only A4 and A5 have no production caller. A1 was the other kind of gap: a port called from fewer places than the
Python called it, which only a per-fix comparison like this one finds.

Two earlier open items are settled by the Nov 3 pass:

- **Gather planner bugs (00013309)**: Python's starter shovel came before the first cobble with no table or
  ingredient check, and its bulk pick was min unit cost only; Java waits for both and picks in bulk. Held-tool cycles
  were broken the same way in both. No equipped-tool counting existed in Python. **Java better.**
- **A cell that keeps failing (#71)**: Python tried a cell 3 times, cleared the skips and went round twice
  (`build_runner.py:42 MAX_TRIES = 3`, `:46 RETRY_ROUNDS = 2`), then stopped "blocked" naming the skipped cells.
  Java sets the cell aside after 2 failures and ends the job naming it
  (`BuildJobTest.aCellThatAlwaysFailsEndsTheJobNamingIt`). **Java better** under the fail-fast rule.

## Issue #71 (this week)

| Issue | Java fix | Python | Verdict |
|---|---|---|---|
| A cell that keeps failing | `Deferrals.java:23` set aside after 2 failures from any worker; job ends on the repeat, naming the cell | Nov 3 and last: `build_runner.py` 3 tries × 2 rounds, then "blocked" with the cells named; `site_prep.py:80 MAX_CELL_STALLS = 6` for fill (last) | Java better (fails fast with the cause) |
| One crafting table | Bodies take turns at the one table; none crafts or carries a second, even with spare planks (`SupplyCasesTest`) | `gather_plan.py:780 _station` asks for a table only when none is known; `test_known_crafting_table_is_not_rebuilt` | Same |
| Scaffold top-up | See A1 | `_scaffold_topup` (last only) | Action (fixed today) |

## Every fix since Nov 28

Java refs are hunk starts in the fix commit; line numbers may have moved since.

| Commit | Issue | Bots | Java fix | Python Nov 3 (`1fcbf683`) | Python last | Verdict |
|---|---|---|---|---|---|---|
| 9b37a088 | Lab builds only on the Java job; Python build path deleted | — | Deletion; the driver writes `job_started` | — | `build_runner.py` (deleted here) | n/a |
| 6469f787 | Body under a hanging scaffold; a failed step-off asked for again | 1 | `RoutePlanner.java:381` headroom accepts scaffolding a clear column allows; `Crew.java:612` failed stand is a dead end | `build_runner.py:177` per-cell avoid set of failed stances, 3 tries then skip; no headroom case | `collision_geometry.py:36 clear_column`; no stand memory | Java better (both halves; the avoid set is the same idea) |
| 64de4f34 | Scaffolding did not reach the chimney top or the attic | 1 | `Towers.java:66` a tower may stand 4 out; `Scaffolder.java:182` way up onto an unwalked floor | `build_plan.py:439 _column_scaffold`: own column or one beside | Python towers (golden-tested in `TowersGoldenTest`), 8 then 16 high | Java better (extends the Python towers) |
| fcec3bf9 | A door to shut held back every place: walk/shut loop | 1 | `BuildOrder.java:44` toggles join the pool beside places | `build_plan.py:526` Uses before places, doors placed last | `build_plan.py:377` door placed closed, used once | Java-only bug, fixed |
| 1fb4bc43 | Straight rail placed in the wrong shape; broken material left lying | 1 | `PlacementLogic.java:58` shape must match; `Fallen.java:41` picks up own drops | `build_plan.py:127` rotates template rail shapes only; pickup only in scaffold cleanup | `build_runner.py:253 _take_back` re-places a wrong broken block | Java better |
| afb0e26f | Scaffold fixture refilled its floor with the body in the hole | — | Script only | — | — | n/a |
| 6ef2bd61 | A walking body backed off from a hostile instead of fighting | 1 | `LiveDefense.java:13`, `Reflex.java:23` fight in place | `natural.py:515` flee reflex, off in every shipped profile | `companion_defense.py` session layer pre-empted the job | Java better (fights where it stands, as a player) |
| 63800b18 | A build whose last body died or left did not fail | 2-3 | `BuildJob.java:44` ends with `died`/`left` | Death ends the episode (`control_loop.py:39`) | `build_runner.py:1793` one runner's `BodyDied` | Java only (multi-bot) |
| 4175ca9d | Body afloat under a hanging vine swam off instead of climbing | 1 | `RoutePlanner.java:1561` swim moves from the vine surface node | Never swam or climbed vines (`companion_body.py:101`) | Live check `check-companion-vine-escape.py` | Java only |
| c6133634 | A gather run on another job's bodies dropped them from the build | 2-3 | `JobHub.java:167` ownership check | Gather called directly, no hub | none | Java only (multi-bot) |
| 41f5b816 | Scaffold fixture failed on a deep floor | — | Script only | — | — | n/a |
| 217b83d1 | An unfetchable cooked batch was a furnace wait that never ended | 1 | `FurnaceBook.java:117` fails `furnace_not_emptied` | `gather_runner.py:447 smelt` bounded wait, then `smelt_incomplete` | Analysis label only (`idle_gaps.py:112`) | Same |
| 716e5873 | Body on a lily pad found no water moves | 1 | `RoutePlanner.java:1568` swim target at floor(y) | Never swam (`allow_swim=False`) | `navigation_segmented.py:890` off-lattice floor | Same |
| 1d3fe118 | Site stances excluded pond fill cells: `site_blocked` | 1 | `Crew.java:635` a wade-in stance | Never swam | Live check `check-companion-wading.py` | Java better (a rule, not a live check) |
| cdd58535 | Seedless lab runs fell to bedrock | — | `scripts/run-build-java.py:54` | `run-build.py:41` fixed clear box | — | n/a |
| 7bf276c5 | Lab driver refused `--empty` and coal | — | `scripts/run-build-java.py:21` | `run-build.py:58 --empty` | — | n/a |
| 9daa9c1a | A stray pickup made the body place a foothold from a full stack | 1 | `ActionLogic.java:117` smallest stack first | `terrain_steps.py:290` first slot holding the item | none | Java only |
| 0bb75ef5 | A flower in a fill hole blocked every place stance | 1 | `SiteTasks.java:139`, `SiteRules.java:57` break any non-replaceable first | `build_plan.py:247 _classify` breaks any occupant not in `REPLACEABLE` | Same set | Same |
| 790dcbed | DropWatch tests lived in gather | — | Tests moved | — | — | n/a |
| df332c4f | A body never walked to a site it could not see | 1-3 | `BuildBoard.java:232` rechecks unknown cells; `Scout.java:165` walks to them | `build_runner.py:119 survey_footprint`, one perimeter walk | `build_runner.py:181 SURVEY_NEAR = 24` | Java better |
| c39587c1 | No stock of footholds carried (#38) | 1-3 | `Supplies.java:42` 32 spare, top up below 8 | `build_plan.py:619` one dirt when short | `build_runner.py:99` 32 / 8 / `FOOTHOLD_RETRY = 40` | Same numbers; the scaffold top-up was missing, see A1 |
| 81fa5f32 | Fallen scaffolding left lying; idle towers not reused | 1-3 | `Fallen.java` follows each drop; fails after 2 walks | `companion_body.py:519 collect_drops` in cleanup only | `build_runner.py:791 _drop`, `MAX_PICKUPS = 16` | Java better (fails fast with a reason) |
| f231c7d0 | Footholds a tree walk put down stayed after the fell | 1 | `Fell.java:112` takes them down, top first | none | none | Java only |
| 2eae11dd | Holes the job's walks dug round the house were left | 1 | `Restores.java`: the block, else its drop, else soil/stone | none | `build_runner.py:1414 _restore` the block or its drop | Java better (superset) |
| f8c3e101 | A stack laid leaning to a side anchor; unseen base refused | 1 | `StepMotor.java:607`, `StepPlaces.java:68` | `terrain_placement.py:16` lean approach to a side anchor (cut Nov 13) | `build_plan.py:613 click_gives` | Same (Python's lean approach restored) |
| 4f635cd4 | A farm animal in the way stalled the walk | 1 | `Following.java:362` hits it once and replans | none | none | Java only |
| afdcbc65 | A failed edge was tried at full price on every walk | 1 | `EdgeHistory` priced, doubling, lifted on a walk or nearby change | `navigation_segmented.py:124` hard ban, never lifted | Per-walk costly cells (`companion_body.py:1267`) | Java better |
| d4455582 | Leaves grown into a build cell were protected from walks | 1 | `Crew.java:257` | `companion_jobs.py:228 protect()` every template cell | `build_plan.py:469` leaves are no support | Java better (the leaves are cleared for the build anyway) |
| 75947f86 | One worker's exception stopped the whole build | 2-3 | `JobHub.java:179` drops that worker, frees its claims | One body | `companion_host.py:753` loop logs and survives | Java better |
| 87de0901 | Finished-house doors left open, or walks routed round them | 1 | `HandOpened.java:59` shuts the door behind the body | `build_plan.py:584` door last, used once | `companion_body.py:1384 _keep_shut`: walks never open final doors | Java better (opens and shuts, as a player) |
| d4664bd7 | Arming missed a weapon in a crew chest | 1 | — | No host yet | `companion_session.py:954` | Action, see A2 |
| 69a1c3a0 | Mixed mining job crafted wooden pickaxes repeatedly | 1 | Test only (`HeldStockPlanTest`) | `test_no_wooden_pickaxe_spam_for_a_mixed_mining_job` | Same | Same |
| 00013309 | Four held-stock planner bugs | 1 | `CostModel.java:300`, `GatherPlanner.java:145`, `PlanExpansion.java:399`, `PlanGraph.java:42` | `gather_plan.py:1147 _starter_first` no table check; `:537 pick` min unit cost; `:691` cycle break | Same planner | Java better (settled, see above) |
| a5c4f85f | A full body walked to drops it had no room for | 1 | `CollectDrops.java:164` makes room first | `gather_runner.py:308 collect` no room check | `_make_room` only on withdraw | Java better |
| 74858116 | A follower kept a route priced for tools it no longer held (#26) | 1 | `Following.java:63` replans on a tool change | `navigation_segmented.py:879` rechecks queued terrain steps only | Same | Java better |
| 8b4a53cc | Pins: pillar jump window, changed preconditions | — | `StepMotorTest` | `pillar_steps.py:125,168` + tests | Same | n/a (pins match Python) |
| a3162dfe | Pins: pit, flowing water, swim ceiling, eye ray | — | `RouteMotorTest`, `RoutePlannerTest` | `water_movement.py:42,90` + tests | Same | n/a (pins match Python) |
| dea57e46 | Underground body explored from the surface (#25) | 1 | See A3 | Rings at the first position | Surface rings, climb out first | Python better for surface targets, see A3 |
| ac9796a5 | First search must run past the redirect tick | — | `NavigatorRedirectTest` | none | `body_search.py:362 cancel` | n/a (pin) |
| 30a1e502 | Flowing water or lava given a bucket and a cost | 1 | `Materials.java:111` bucket only for a source | `build_plan.py:305` bucket for every fluid state | Same bug | Java better (Python had the bug) |
| 00995745 | A search finishing after the goal moved was followed | 1 | `Planning.java:40` drops it and searches again | none | `body_search.py:362` superseded plan raises | Same |
| 1104c122 | Unload lifted failed edges; a route over a changed block walked stale | 1 | `Navigator.java:173` keeps edges; `Planning.java:150` replans on a heard change | Edges kept, never lifted | `native_driver.py:715` lifted on expiry or block change | Java better |
| 41d82c58 | Pins: placement gates, break order, slab completion | — | `PlaceRulesTest`, `MaterialsTest` | `build_plan.py:395 _gate` same gates | Same gates; break tiebreak see A6 | n/a (pins match Python) |

## Issue #92 (Dec 2 review follow-ups)

| Item | Area | Java change | Python baseline | Verdict |
|---|---|---|---|---|
| P13 | Stray drop expiration | `Drop.ticksLeft` + `DropView.despawnTicks`; `Strays` expires on pickup, despawn, or `min(6000t, despawnTimer)` | Strays stayed until collected or manual clear (`companion_body`/`gather_runner`) | Java better (respects server/item despawn) |
| P19 | Boxed-in enclosure radius | `RoutePlanner.ENCLOSED_BLOCKS` (9) shared by `Planning`, `WalkFlood`, `Egress.shut` | `build_plan.py` / `companion_body` separate constants | Same unified rule in Java |
| P18 | Build tool conservation | `BlockTable.lowestTool` / `BARE_HAND` in `Tools.breakTool`, `Feller`, `ContainerRun`, `Delivery` | `ToolPolicy.lowest` in gather; build used best tool | Java better (consistent conservation) |
| P21b | Idle wake on avoid expiry | `Deferrals.allAvoided` tracks hit `(cell, stand)` pairs per idle worker | Global tick/avoid dirty flag | Java better (no spurious crew-wide wakes) |
| P24 | Split double-chest safety | `CrewStock.split` drops reservations; `ContainerRun.act` re-peeks when `!known()` | Single record reset without split-reservation scrub | Java better (prevents stale withdraw) |
| P4/P4b | Reassign stops chest walks | `Fetch.walking`/`wrapUp`/`wrappedUp`, `ContainerRun.stopIfClean`, `ChestTrip` stops short without `fruitless` | `Delivery` re-sized on reassign; chest trip finished | Java better (clean mid-trip cancel) |
| P20/P20b | Reach chests & report shortfall | `ChestLids` double-chest clear (`BodyOps`/`ContainerRun`/`Delivery`), `StandSearch` pillar stands (`PILLAR_MAX_DROP=32`), `FootholdGrab` on `unreachable`/`no_spot`, `Peek` survey with `OTHERS_CELLS`, always report `job_shortfall` alongside `job_chest_unreachable` | Survey gave up on lid/height/empty-hand blockers and withheld shortfall behind unread chests | Java better (actually moves to chests and clears blockers) |
| P12, P14/P14b, P16 | Policy defaults & dropped ref | Keep cave air open (`P12`), keep whole-tree units (`P14`/`P14b`), drop missing "84 probes" note (`P16`) | Same (`P12`, `P14b`); stale probe note dropped | Settled |
| Underwater diving & chests | `:route`, `:reach`, `:nav`, `:sim`, `:supply`, `:building`, `mcb-body` | 3D diving (`RoutePlanner`/`RouteMotor`), vanilla oxygen budgeting (`Breath`), `BREATHE` pre-dive refill & mid-dive abort, `WalkFlood` wet-only escape, `Stand.UNDERWATER` (+15), `ChestLids` ignoring liquid blocks, `ContainerRun` `too_deep_to_dive`/`drowning` handling, Carpet `goDownInWater` mixin parity | Legacy Python only supported surface swimming (`surface_node`, `water_edge`); no 3D diving, oxygen budgeting, or submerged chest looting | New Java capability beyond Python |

## Dec 12: mining refused to start from a walk that ended afloat

| Issue | Java fix | Python Nov 3 and last | Verdict |
|---|---|---|---|
| A walk ending in water "arrived" (`Arrival.reach` counts a floating body), but `MineBlocks` wanted `onGround`, so it issued the same walk every tick until the job was killed (large house, 1 bot, run `20261212T121628416506Z`) | `Body.footedToBreak()` (on ground or in water), used by `MineBlocks.inReach` and `keepServed` | The gather code asked for no footing at all: it broke from where it was and the body refused what it could not reach | Java-only bug, fixed |

## Dec 12: a body down a mine shaft gave up without asking the planner

| Issue | Java fix | Python Nov 3 and last | Verdict |
|---|---|---|---|
| `Egress.exits` looked for ground only 2 cells above the pocket, so a body 4 deep in its own shaft had no cell to walk to, `ShutIn` never asked the planner, and the build ended `job_shut_in` with 22 dirt and 128 scaffolding in hand (large house, 1 bot, run `20261212T151926677506Z`) | `Egress.HEIGHT` (20) bounds the search over and under the pocket alike; the planner digs or pillars up | `build_runner.py` `_stance`/`_climb_out` (`9b37a088^`): a boxed-in body walked to the stance and the navigator dug or pillared out, with no limit on how far above the exit was | Java-only bug: the 2-cell bound |
