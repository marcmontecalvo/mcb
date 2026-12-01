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
  `GatherStation`, `Delivery`, `Explore`, `WorkTask`; hook `TreeFelling` (`SINGLE_LOG`). Job tests: `GatherJobTest`
  (ScriptedBody). Mod `BodyHub` registers the kind; `Walks.table()` made package-visible for it.
- main merged at 900578a (main 553872c); its gather_runner pickup change is ported (d0aa676).

- Review fixes (branch `t3/gather-java-review-fixes`): the job owns `FurnaceBook`, `DeliveryChest` and `HelpDesk`;
  each worker has `StepChooser` (next step it can do, or why not), `Search` (a ring per missing source), `Hunger`,
  `Deliveries`, `UsefulWork`. `Wants` is the one item-to-want count; `MineTargets` the one block choice.
  Rules: `API.md`, "When a body waits, gives up or stalls". Tests act on `GatherRig` + `ActingBody`.

## Left, in order
1. Sim scenarios G1-G10 (spec section 7). Sim first needs: drops by tool tier as item entities, furnace, tool
   durability, animals/fight/use_entity, food level. Today `SimBody.fight/useEntity` refuse `not_simulated`.
2. Building publishes a felling task; wire it as the `TreeFelling` passed in `BodyHub` (now `SINGLE_LOG`).
3. Findings C1/C2 (many-candidate reach goal with partial routes): replace `MineTargets.next` only.
   Left in supply: `FreeSpot` searches one level; `Stow`/`TripPlan` assume 27 slots (base `BoxSlots` knows);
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

## Python behaviours (gather_runner.py at fbe3d78) not matched yet
- `fell_tree` whole-tree felling (B8), `Digger` staircase and ore-deeper-than-8 stair-down (B10), `_escape` (B10).
- Falling-drop retry counts (a falling drop is waited for instead), `walk_to_drop`'s `out_of_reach` refusal
  (Java only skips drops more than 2 above the feet).
- `placing_state` is matched (placement goals carry the state); `walk_to_feet` exact-cell goals are used for drops only.

## Tests
No failing or `@Disabled` tests. `:gather:check` green, line coverage about 95% (gate 80% per package).
Fidelity notes: Python food table has 16 foods vs Java 28; costs compared with 1e-6 tolerance.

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
  support for drops/furnace/durability/mobs, the felling task, live qualification, then Python deletion.
- IMPLEMENTED: only after live checks pass; nothing live-verified yet.
- DECISIONS: quantity split across bodies; no staircase or failure limits; delivery replaces the storage pass;
  strip mining dropped; spawn wait ends once a drop is seen.
