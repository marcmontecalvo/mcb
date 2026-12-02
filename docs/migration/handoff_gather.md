# Handoff: gather Java unit (branch `t3/gather-java-unit`)

Read first: `docs/migration/gather_port_spec.md` (sections 2 = behaviours B1-B27, 10 = as ported),
`mcb-core/gather/API.md`, `mcb-core/golden/README.md` (gather section).

## Done
- Base additions (commit 74f55ff): `world/` Entity, EntityView (moved from nav), Drop, DropView, WorldScan, SectionScan;
  `JobContext.entities()/drops()/scan()`; `Body.fight(FightOrder)`, `Body.useEntity`, `Inventory.uses/usesLeft`;
  `GamePack` reads drops, mobs, sources, transforms, tags. Mod: `LiveEntities`, `LiveSections` (palette check, never
  loads chunks), `LiveWorlds.feed`, `LiveBody.fight/useEntity`, ops `fight`/`use_entity`. Sim answers `not_simulated`.
- Goldens (764063c): `mcb-core/golden/gather/{plan,helpers,candidates}.json` from `golden/generators/gen_gather.py`.
- Unit `mcb-core/gather` (d614b6b, d0aa676), package `com.vulpine.mcb.core.gather`:
  planner `GatherPlanner`, `CostModel`, `PlanExpansion`, `PlanGraph`, `Scheduler`, `GatherSources`, `ToolPolicy`,
  `Candidates`, `GatherStep` (golden tests `GatherPlannerGoldenTest`, `CandidatesTest`, `SchedulerTest`);
  job `GatherJob` (kind `gather`), `GatherRequest`, `GatherWorker`, `WantSplitter`, `StepBoard`, `GatherOps`,
  tasks `MineBlocks`, `CollectDrops`, `CraftItems`, `LoadFurnace`, `CollectFurnace`, `TransformBlocks`, `HuntAnimals`,
  `GatherStation`, `Delivery`, `Explore`, `WorkTask`. Job tests: `GatherJobTest`
  (ScriptedBody). Mod `BodyHub` registers the kind; `Walks.table()` made package-visible for it.
- main merged at 900578a (main 553872c); its gather_runner pickup change is ported (d0aa676).

- Review fixes (branch `t3/gather-java-review-fixes`): the job owns `FurnaceBook`, `DeliveryChest` and `HelpDesk`;
  each worker has `StepChooser` (next step it can do, or why not), `Search` (a ring per missing source), `Hunger`,
  `Deliveries`, `UsefulWork`. `Wants` is the one item-to-want count; `MineTargets` the one block choice.
  Rules: `API.md`, "When a body waits, gives up or stalls". Tests act on `GatherRig` + `ActingBody`.

- One walk to many blocks (branch `t3/gather-reachany-tree-felling`, 65ea290): `MineTargets` names the best 8 blocks,
  `MineBlocks` walks to them as one `Goal.ReachAny` and breaks the nearest of those `reach.Spots.served` says the place
  reaches; `WalkTurn` lets one body of a job start such a walk a tick. Measurement and why 8: `gather/API.md`, "Which block".
- Trees (same branch): new unit `mcb-core/trees` (`Trees`, `Tree`, `Fell`, moved out of building; `ClaimKey.tree(base)`,
  `Tree.claim()`), used by building and gather. `FellTree` fells the whole tree; `TreeFelling` is gone.
- What other jobs own (same branch): `Job.owns(cell)`, `JobHub.ownedByOther`; `BuildJob` answers for template cells,
  protected cells and scaffolds. Gather payload `protected_cells`. Both are never mined, felled, built on.

- Simulator and scenarios (branch `t3/sim-gathering`): the sim has item entities, wear, hunger, animals and fights, leaf
  decay, crafting and smelting by the pack (`sim/API.md`). `GatherScenariosTest` runs G1-G10 and more on handmade and
  generated ground (`Wilds`) with the real GatherJob, navigator and reach; faults they showed are fixed (below).
- Stand search cheaper (4630192, same stands): `gather/API.md`, "Which block". `FreeSpot` searches several levels, supply
  counts a chest's own slots (54 joined), `Body.drop` exists (op `drop`, `docs/BODY_ACTION_OPS.md`), a full body without
  a chest throws away what it dug (`ThrowAway`).

## Scenario results (ticks, simulator, 1 / 2 / 3 bodies)
Measured 2026-12-02 at ff6596f9.

| Scenario | Ticks |
|---|---|
| G1 stone pickaxe from nothing | 960 |
| G2 iron pickaxe with coal and smelting | 4619 |
| G3 logs / stone / ore | 23154 / 11429 / 8019, 7590 / 3769 / 2740, 6809 / 4438 / 2935 |
| G4 tree, ore taken by somebody else | 531, 206 |
| G5 chest emptied (3 bodies) | 2178 |
| G6 refill on site (2 bodies), nothing there | 1410, 2 (`missing`) |
| G7 gravel, water and lava | 823, 974 |
| G8 tool wears out, underground | 2314, 2442 |
| G9 eats, hunts when hungry, no food about | 242, 418-521, 210 |
| G9 cow, sheep | 4682 / 1584 / 985, 2282 / 1243 / 885 |
| G10 one joins, one boxed in (3 bodies) | 5156 |
| iron out of sight, no iron (want 96, ends `missing`) | 2966, 3564 / 1715 / 1429 |
| drop into a cave, into water | 1254, 1104 |
| full body in the open | 1347 |
| P9 300 cobble: flat with tools, bare (trees about), worn stone pickaxe, held cobble and worn wooden pickaxe, kept to home, under 60 dirt | 7115, 7984, 7428, 5809, 7123, 7673 |

## Faults the scenarios showed (fixed at the cause)
- A long dig in one place counted as standing still (`action_timeout`): `Action.advances`, used by the gather watch.
- Drops were looked for round the block only: now followed by uuid to wherever they fall, float or merge (`DropWatch`).
- Bodies worked in each other's reach, waited for each other's leftovers, or searched the same ground one after another.
- A body with no way to any block asked the planner for all of them every second (`Rejected`).
- A crafting table far off was walked to while one could be placed; in a shaft no spot was found (`FreeSpot`, `Niche`).
- A maker whose helper brings the rest started an empty task every tick (`help_coming`).
- A hungry body with no food made hunting tools, then stood still where there was nothing to hunt.
- The logs carried for tools were stowed as leftovers and gathered again.
- Memory: `ReachWorld`/`NavFacts` kept a facts map per cell (705 000 maps in two searches, 512 MB heap out); also a live
  cost. Facts are kept by state now.

## Left, in order
1. Live checks of the job are done (Dec 1, 2026, IMPLEMENTED "Java gather job"; battery
   `results/battery/qual-7de07758/gather`). On Dec 2 `run-gather.py` and `run-build.py --supply` moved to the mod
   (branch `t3/gather-java-cutover`, spec section 8 "Where the cut-over stands"). Owed live, after `mclab mod-install`
   (new op): the battery cases `iron-xray`, `iron-mine`, `iron-raw`, `check-gather-job.py`, and
   `run-build.py --supply` with each `--coal` form.
2. Delete the Python gather. It waits for the build unit (`companion_jobs.build_job`, `run-build.py`) and the combat
   unit (`companion_session`/`companion_host` container memory) to stop importing it.
3. In `route` (another agent's unit): the field, heuristic and `provablyUnreachable` are not sliced by the plan deadline.
   A boxed-in body's plan takes about 0.3 s in one tick (seen in G10, old run, not re-timed; the scenario print has no plan
   time); live that is six ticks.
4. ~~Supply counts a joined chest twice when both halves are listed as containers.~~ Fixed by crew memory
   (`docs/CREW_MEMORY.md`): `CrewStock` keys a double chest by its kept half, so either half finds the one container
   (`CrewStockTest.aDoubleChestIsOneContainerWhicheverHalfWasOpened`). The sim still does not model joined chests.
5. Less than 32 of a want is gathered by one body (`WantSplitter.MIN_SHARE`), so one body also looks for it. Searching
   nearest-in-ring first made one body's "iron out of sight" 2910 ticks instead of 2073 (old run; 2966 on 2026-12-02,
   the 2073 variant is not re-run); three bodies search in 1429 what took one 3564 (same on 2026-12-02).
6. A body that is done stands where it ended; in a tunnel it can be in another's way.

## Decisions taken (why)
- Want split by quantity, not a shared step DAG: crafting is instant, walking is the cost (Q1).
- No staircase/Digger/escape and no MAX_DIGS: the navigator edits through stone; revisit after the iron battery.
- No failure limits: failed steps re-plan; a worker leaves only through `StallWatch` or `UsefulWork` and loses its claims.
- The vertical limit of a search follows the body, not its start cell; `Candidates.seenNear` keeps the Python golden.
- No storage pass: delivery into a chest via supply replaces `add_storage`/`_chest_first`.
- Strip mining and `--no-ore-vision` dropped; `vision_radius` is the only search knob.
- The spawn wait after a break ends as soon as a drop has been seen (it held finished pickups 20 ticks).

- `trees` is its own unit and not part of base: base holds no block rules, and gather may not depend on building.
- A tree comes down whole even for one log (as Python B8): the top would hang in the air. Surplus logs are kept.
- A stand without grown leaves is mined log by log, also when it has several logs (Python felled those): it may be a
  player's build. Giants too, as in Python.
- Served targets are read with `reach.Spots.served`, not from the outcome: base `Action` carries no targets, and the
  function is the one nav fills `NavOutcome.targets` with, so a target taken meanwhile is also seen.
- The other walks to one of several equal things stay single goals. `TransformBlocks` places (ReachAny is for break and
  use). Furnace, table and chest are chosen and claimed for the job before the walk (batch owner, one station per kind,
  the delivery chest), so choosing on arrival would need special cases.
- A site tree of a running build is not the build's own: either job may fell it, one body at a time (`tree` claim).

## Python behaviours (gather_runner.py at fbe3d78) not matched yet
- `Digger` staircase and ore-deeper-than-8 stair-down (B10), `_escape` (B10).
- Falling-drop retry counts (a falling drop is waited for instead), `walk_to_drop`'s `out_of_reach` refusal
  (Java only skips drops more than 2 above the feet).
- `placing_state` is matched (placement goals carry the state); `walk_to_feet` exact-cell goals are used for drops only.

## Tests
No failing or `@Disabled` tests. `:gather:check` green, line coverage about 95% (gate 80% per package).
Fidelity notes: Python food table has 16 foods vs Java 28; costs compared with 1e-6 tolerance.

## Known limits
- A finished house is owned by no running job: give its cells as `protected_cells`. Bare logs of one are mined log by log,
  and a log under grown leaves looks like a tree.
- The navigator keeps clear of `protected_cells` and of the cells another running job owns (`WalkRules.others`, over
  `JobHub.ownedByOther` with the job's dimension; `OwnedWalksTest`), so a walk may go round a plug it cannot cut.
- A body that leaves mid-tree once the need is met leaves the rest standing.
- Touching crowns and branches join trees (up to 5 columns): claimed as one, mined log by log above 40 logs.
- Worn-tool replacements (`Replacements`, [DECISIONS.md](../DECISIONS.md) "Replacing a worn tool"): a tool that mines its
  own replacement's material keeps mining and is replaced after it breaks (golden `cobble_300_worn`: the gather counts
  the replacements' cobble, and the re-plan after the break makes them); one that cannot supply its replacement is
  replaced before the work that would break it, which the body holds back until then. Bootstrap counts what the body already holds and the most
  worn tool of a tier is used first (`108660aa`); with fewer than 9 cobble the re-plan still crafts wooden pickaxes (4 to
  10 crafts measured for 300 cobble, not the 46 once reported).
- A felled log belongs to a body by owner, not by tree.
- Sunk drops: bodies swim only at the surface, so a sunk drop is left until it floats up. Whether a body can walk to a
  place it could stand at (a cave air pocket with room and a floor) is not known to the watch; the walk fails once and the
  drop is left. A drop up a ledge is walked to at any height, so a failed climb costs one or two walks.
- A live furnace wait declared twice in a row (the re-declaration rule of the idle check) has not happened live yet.

## Traps
- `golden/generators/common.py` hard-codes `REPO = D:\mcb-wt\multi-build`; `gen_gather.py` overrides `OUT` and
  `sys.path` to its own checkout. Do not "fix" common.py for other generators without checking them.
- The mod build needs `runtime\downloads\fabric-carpet-26.3+v260915.jar` copied into the checkout.
- A `WorldFeed` stand-in must implement `drops()` and `scan()` now (test compile errors otherwise).
- `mcb-body` test output prints a stack trace and `Job bad failed in tick`: expected, the build still passes.

## Commands (PowerShell, repo root)
```
$env:JAVA_HOME='D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1'; $env:GRADLE_USER_HOME='D:\mcb\runtime\gradle-cache'
& .\mcb-core\gradlew.bat -p mcb-core :gather:check --offline      # or `build` for all units
& .\mcb-body\gradlew.bat -p mcb-body build --offline
uv run --locked python mcb-core/golden/generators/gen_gather.py    # byte-identical reruns
```

## For ROADMAP / IMPLEMENTED / DECISIONS (not edited here)
- ROADMAP: gather Java unit ported (planner golden-checked, job kind `gather` in the mod) and proven on the simulator
  (G1-G10); next are live qualification, then Python deletion.
- IMPLEMENTED: only after live checks pass; nothing live-verified yet.
- DECISIONS: quantity split across bodies; no staircase or failure limits; delivery replaces the storage pass;
  strip mining dropped; spawn wait ends once a drop is seen.
- ROADMAP: gather walks to the best 8 blocks as one goal and fells whole trees (offline); open: live check of a 2-body
  `oak_log 64`.
- DECISIONS: a full body throws away only what came in with the work and frees a slot (`Body.drop`), in a side tunnel where
  it is tight; one search record per job; drops are followed by uuid; the sim's gather worlds use `DropMode.ENTITIES`.
- DECISIONS: `trees` unit shared by build and gather, one body to a tree by `tree:<base>` across jobs; 8 candidates per
  walk and one stand search per job and tick (measured); a running job owns cells other jobs must not take
  (`Job.owns`); leafless or player-leaved log stands and giants are never felled whole by gather.
