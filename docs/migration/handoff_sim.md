# Handoff: simulator rebuild (step 3), branch `t3/sim-real-world-green`

`mcb-core/sim` runs the real decision code (nav `Navigator`, reach, `RouteMotor`) over vanilla player physics. Both builds
are green with the build, gather and navigation units merged. What the sim does is in `mcb-core/sim/API.md`.

## Bench numbers (ticks; wall time on this machine)
| Bench | 1 body | 2 | 3 | Before (cheap sim) |
|---|---|---|---|---|
| site | 1,627 | 940 | 719 | 1,683 / 1,029 / 748 |
| structure until `structure_done` | 13,379 (20 s) | 8,558 (35 s) | 5,432 (44 s) | 6,599 / 6,013 / 2,492 |
| details as saved (one slab short) | 5,730 | 4,097 | 5,419 | - |
| details + cleanup, slab given | 5,295 (7 s) | 2,975 (8 s) | 3,019 (20 s) | 8,409 / 9,136 / 13,740 blocked |

Live, one bot, house-large: structure 1,041-1,096 s (about 21,000 ticks), details 433-437 s, site 548 s. The new sim is
nearer than the old one and still faster than live. `BuildBenchTest` takes under 3 minutes (over 5 before).
Structure ends with `structure_done` in all three; the sim bodies no longer deadlock in the doorway or end marooned.

## Faults found and fixed (production unless said)
- nav: a walk to a stand ended off its centre and still sliding; it now ends at rest on the centre.
- reach: in open country the walk flood always hits its limit, so no search was complete and no tower was planned
  (`WalkBack`); a block that can be replaced (snow) is clicked itself, in reach and in the mod's `BodyBuild`.
- build: a stand judged from its centre while the body stood elsewhere; a search names one stand per cell, so a failed one
  left the cell without any for 400 ticks; stands counted work the layer rule holds back; a tower nobody can start was
  planned again and again; the way out was searched over the whole floor.
- sim: plans ran without a budget; they now get the live one in nodes (63 a tick), deterministic.
- tests: a seal of stone is no seal for a navigator that cuts (bedrock now); a filled station spot is refused by the walk.

## Findings not fixed (none fails a test)
- The build findings (four cells without a stand, `structure_done`, scaffolding shortfall, loading single items) are
  fixed on `t3/build-unit-finishes` and planning cost is cut there (`ec425b1`); one 3-body bench is still red:
  `handoff_build.md`.
- The centring motor passes the centre and comes back (about 0.25 blocks each way) at the end of a walk.
- A walk the flood calls walkable can end `unreachable`; motor reasons still seen: `route_unexpected_fall`,
  `route_step_deadline`, `route_swept_geometry_unknown_or_unsafe`, `native_step_budget`.

## Move StepMotor and GapMotor into `route` (not done: no failure came from the two copies)
Today: mod `StepMotor` (696 lines) and `GapMotor` (94) are Minecraft-typed; `sim.motor` repeats them (`StepDriver`,
`StepCuts`, `StepPlaces`, `StepScene`, `ScaffoldDrop`, `Approach`, `Aim`, `CellFacts`, `GapDriver`; about 900 lines).
1. `route` gets `StepMotor`, `GapMotor` on pure types: `Cell` for `BlockPos`, `reach`-free `Vec` for `Vec3`, and the two
   orders (`StepOrder`, `GapOrder` move from nav to route or are read through a small interface). The sim classes are the
   starting point: they are already pure; each rule is compared line by line with the mod's before the mod's goes.
2. `route` gets the port both implement, `MotorScene`: block facts (`RouteGeometry.Reader`), `look(eye, point)` (the mod:
   `level.clip`; the sim: `ReachWorld.look`), falling block near a cell, items and best tool by slot, pose and eye.
   Output is `Act` (controls plus at most one click or one held dig), as `sim.motor.Act` is now.
3. The mod keeps: `BodyRuntime` (slots, key presses, packets, tick order), `MotorOrders` JSON reading, `LiveMotors`, an
   adapter of about 100 lines for `MotorScene`, and real clicks and digging through the game's own code.
4. The sim keeps: `SimMotors`, `Digger`, `Doors`, `MotorBody` and its `MotorScene` over `ReachWorld`.
5. Order: GapMotor first (small), then StepMotor by kind (walk and dig, pillar and bridge, scaffold drop). After each, the
   mod's motor tests move to `route` and run on both scenes; then the sim copy is deleted. Finish with one live battery.

## Left over
- `building` test `GoldenWorlds` duplicates `sim.GoldenWorlds`.
- Hunger, wear, item entities, animals and leaf decay are in since `t3/sim-gathering` (`handoff_gather.md`); plants do not grow.
- Compare with a live house-large run of the merged build; the walk calibration is from before the one-plan navigator.

## Traps
- Commit with `git commit -F <file>` (the rtk hook mangles multi-line `-m`). Kill only pids you started.
- Offline build: `JAVA_HOME=D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1`, `GRADLE_USER_HOME=D:\mcb\runtime\gradle-cache`,
  `mcb-core\gradlew.bat -p mcb-core --offline build`; mcb-body also needs the carpet jar in `runtime\downloads`.
