# Handoff: sim real-world rebuild (step 3), branch `t3/sim-real-world-rebuild`

Goal: `mcb-core/sim` runs the real decision code (nav `Navigator`, reach rules, route motor rules) over a
world close enough to live that a multi-bot house build proven in sim works live. Not merged; never pushed.

## Done (commits 1ce28b5, dd3fd2f WIP, bbc3333)
- route/reach, additive only: `RouteMotor` constructor, `tick`, `status`, `Policy/Input/Pose/Surface` and helpers
  are public; `RoutePlanner.SCAFFOLD_DROP_CRANE` and `fallTicks` are public; `BlockTable.vanilla()` (pack in base jar);
  `reach.Look` + `ReachWorld.look(from, to, holdingScaffold)`. Tests: `RouteMotorPublicApiTest`, `BlockTableTest`, `ReachWorldTest`.
- `sim.physics`: vanilla player physics (`PlayerPhysics`, `Mover`, `Aabb`, `Controls`, `PhysicsWorld`): step 0.6,
  sneak edge, ladders/scaffolding climb, water, push-apart between bodies.
- `sim.motor`: `SimMotors implements nav.MotorPort`. Routes run the real `RouteMotor`; steps (`StepDriver`,
  `StepCuts`, `StepPlaces`, `ScaffoldDrop`, `StepScene`, `Act`, `Approach`) and gaps (`GapDriver`) re-implement
  mcb-body's StepMotor/GapMotor rules with the same refusal codes; `Digger` = vanilla break time + 5-tick hit delay;
  `Doors` opens/closes on the way. Rig: test `MotorRig`.
- Root sim: `BodyTravel` builds a real `Navigator` per body (NavPorts over SimMotors); `BodyHealth` (FallDamage,
  healing); `Scaffolds` (distance, collapse, drop); `SimDrops`/`PackLoot` (pack drops by tool, `DropMode.DIRECT`
  default vs `ENTITIES`); `SimAnimal`; plant pots (`BodyOps.use` on `flower_pot` with a plant); `SimWorld.settle`
  falls through no-collision cells and pops on flowers/torches (vanilla FallingBlockEntity); `GoldenWorlds` public
  in sim; `SimBody.setFeet` public. Deleted: `BasicRules`, `PathFinder`, `Walk` (+ their tests).
- base: pack adds `drops.json`, `mobs.json`, `foods.json`; `Action.moved()` + `ActionHandle.transfer(...)` for partial
  container moves; `ScriptedBody` settles by itself. building tests: mechanical import/fixture edits only.

## Checks at bbc3333
- PASS: `:sim:test` 245, `:base:test` 196, `:route:test` 33, `:reach:test` 193 (also `:sim:check` incl. JaCoCo).
- `:building`, one class each: PASS WayOutTest, BuildJobTest, SiteTasksTest, CellItemsTogetherTest, PhaseAccountTest,
  NoStanceRefusalsTest, SiteJobTest.
- FAIL ScaffoldingTest 3/3: structure stalls, bodies idle, tower/hanging cells stay missing (climb/scaffold path).
- FAIL BuildSimTest `oneAndThreeBodiesBuildTheSameHut`: details phase `stop=blocked`, 46/71 done.
- FAIL SiteBenchTest: `site_blocked` after 5 edits, every cell `reason=no_stance`.
- TIMEOUT BuildBenchTest (>5 min). Samples: almost all time in `RoutePlanner.riseField/fieldSettle/enterCost`
  (navigator replans with `PlanBudget.UNLIMITED`), some in reach `PlaceSearch`. Old sim used a cheap BFS.
- Not checked on main (would need a separate build); full `mcb-core build` not run to the end (>35 min).
- No `@Disabled` tests. Snow `layers=1`: reach refuses placing into it (`no_line_of_sight`, floor face hidden by
  the snow outline, no self-click); sim says what reach says (pinned in `BodyOpsTest`) — a reach-unit question.

## Left of step 3, in order
1. Make the four building failures green: no_stance in site prep (compare reach stance finder vs where sim bodies
   stand), scaffold climb/tower in ScaffoldingTest, details blocking in BuildSimTest. Diagnose from the result maps.
2. Bench speed: give sim navigators a realistic `PlanBudget` (live uses a per-tick budget) or cache rise fields;
   then bench 1 and 3 bodies (baseline before rebuild: structure 1 body ≈1,750 ticks/s, 3 bodies ≈520 ticks/s).
3. Move building stand-ins into sim: `build.testing.GoldenWorlds` (use `sim.GoldenWorlds`), `ScaffoldPhysics`
   (use `sim.Scaffolds`); `SimBuild` is being changed by the build-unit lead on `t3/java-build-unit-job` — coordinate.
4. Partial chest transfers exactly as live BodyContainer (wire `ActionHandle.transfer` in `BodyOps.container`, verify).
5. Gathering leftovers: tool durability, hunger drain, furnace/animals review, tree planting helper; SimHuman check.
6. Calibration re-check vs `sim_calibration.json` (live house-large one bot: site 548 s, structure 1,041–1,096 s,
   details 433–437 s; 20 ticks/s). Rewrite `mcb-core/sim/API.md` (stale: still documents BasicRules/Walk) and the sim
   section of `docs/migration/ARCHITECTURE.md`. Merge main (touches RoutePlanner/Following: expect conflicts in
   RoutePlanner visibility lines).

## Decisions and why
- Re-implement StepMotor/GapMotor rules in `sim.motor`: the mod's classes are Minecraft-typed. They belong in `route`;
  moving them would let sim and mod share one copy (proposal for DECISIONS).
- Reach is the only place/break/sight authority in sim, even where it differs from vanilla (snow) — sim mirrors live.
- `DropMode.DIRECT` stays default so build benches stay comparable; `ENTITIES` is opt-in for gathering.
- Op order per tick as live: jobs → navigators → motors → physics → world (scaffolds, falling, drops) → metrics.

## Traps
- `git commit -m` with multi-line text is mangled by the rtk hook: use `git commit -F <file>`.
- Do not use the shared `D:\mcb\runtime\gradle-cache` as GRADLE_USER_HOME (locks/jar deletes); `--project-cache-dir`
  must be absolute or it lands in `mcb-core/mcb-core/`. A killed build leaves `sim-0.1.0.jar` locked.
- The full build takes >35 minutes because of the building benches; run units and single classes instead.

## Commands (PowerShell, repo root)
```
$env:JAVA_HOME='D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1'
$env:GRADLE_USER_HOME="$PWD\mcb-core\.gradle\sim-offline-home"; $env:GRADLE_RO_DEP_CACHE='D:\mcb\runtime\gradle-cache\caches'
& 'D:\mcb\runtime\gradle-cache\wrapper\dists\gradle-9.6.0-bin\42k10rwplmzkhuboz9kdazi7s\gradle-9.6.0\bin\gradle.bat' -p mcb-core --offline `
  --project-cache-dir "$PWD\mcb-core\.gradle\sim-calibration\project" -I "$PWD\mcb-core\.gradle\sim-calibration\isolated.gradle" `
  :sim:test :base:test :route:test :reach:test      # or :building:test --tests '*.ScaffoldingTest'
```
`isolated.gradle` (ignored, under `mcb-core/.gradle/sim-calibration/`) only moves build dirs there:
`gradle.beforeProject { p -> if (p != p.rootProject) p.layout.buildDirectory.set(p.rootProject.layout.projectDirectory.dir(".gradle/sim-calibration/build/" + p.name)) }`

## For ROADMAP / IMPLEMENTED / DECISIONS (not edited here)
- ROADMAP: sim step 3 in progress; open: the four building failures, bench speed, stand-in moves, calibration.
- IMPLEMENTED (after merge only): sim runs the real Navigator + RouteMotor over vanilla player physics; reach is the
  sim's rule set; BasicRules/PathFinder/Walk gone; scaffolding collapse, pack drops, item-entity mode, plant pots.
- DECISIONS: StepMotor/GapMotor rules should move to `route` so sim and mod share them; sim mirrors reach even where
  vanilla differs.
