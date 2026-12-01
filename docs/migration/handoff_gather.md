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

## Left, in order
1. Sim scenarios G1-G10 (spec section 7). Sim first needs: drops by tool tier as item entities, furnace, tool
   durability, animals/fight/use_entity, food level. Today `SimBody.fight/useEntity` refuse `not_simulated`.
2. Cheaper stand search in `reach`: an exposed block costs about 3 ms (sight rays for every stand), a buried one 0.05.
   Checking rays only for stands the route search reaches would allow far more than 8 candidates per walk.
3. Left in supply: `FreeSpot` searches one level; `Stow`/`TripPlan` assume 27 slots (base `BoxSlots` knows);
   `Body` has no drop action, so a full body without a chest ends `inventory_full`.
4. Live checks (user runs them): `job_start kind=gather` for `stone_pickaxe` from empty, `iron_pickaxe`, `raw_iron 8`,
   a 2-body `oak_log 64`, a delivery to a chest; then switch Python callers (spec section 8) and delete Python.
5. Bridge op `gather_plan {want, inventory}` for `run-build.py supply_contents` (spec Q8).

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
- The navigator keeps clear of `protected_cells`, and near a tree being felled of other jobs' cells too; other walks may
  still cut through another running job's cells.
- A body that leaves mid-tree once the need is met leaves the rest standing.
- Touching crowns and branches join trees (up to 5 columns): claimed as one, mined log by log above 40 logs.
- Nothing of this is verified live; the sim has no drops, so the tests are the unit's acting bodies.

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
- ROADMAP: gather Java unit ported offline (planner golden-checked, job kind `gather` in the mod); next are sim
  support for drops/furnace/durability/mobs, live qualification, then Python deletion.
- IMPLEMENTED: only after live checks pass; nothing live-verified yet.
- DECISIONS: quantity split across bodies; no staircase or failure limits; delivery replaces the storage pass;
  strip mining dropped; spawn wait ends once a drop is seen.
- ROADMAP: gather walks to the best 8 blocks as one goal and fells whole trees (offline); open: cheaper stand search in
  reach, live check of a 2-body `oak_log 64`.
- DECISIONS: `trees` unit shared by build and gather, one body to a tree by `tree:<base>` across jobs; 8 candidates per
  walk and one stand search per job and tick (measured); a running job owns cells other jobs must not take
  (`Job.owns`); leafless or player-leaved log stands and giants are never felled whole by gather.
