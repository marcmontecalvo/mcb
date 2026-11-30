# sim API (`com.vulpine.mcb.core.sim`, project `:sim`)

Deterministic tick-driven stand-in for the server. Use it from tests: `testImplementation project(':sim')`
(already wired for every unit). Never shipped in the mod jar. Status per type: `done` or `stub`.

| Type | Use | Status |
|---|---|---|
| `SimWorld implements WorldView` | `new SimWorld()` (unset = air), `new SimWorld(Box loaded)`, `SimWorld.sparse()` (unset = null); `set(Cell,String)`, `fill(Box,String)`, `unload(Cell)` (sparse only), `listen(WorldChanges)`, `container(Cell) -> Optional<SimInventory>`, `putContainer(Cell,state,Map)`, `settle()` (gravity) | done |
| `Stage` | `Stage.load(Path)` / `Stage.read(Reader)`: lab stage file v2 -> origin, rotation, inventory, scaffolds, `sourceRun`, sparse `world()` with containers | done |
| `GoldenWorlds` | `fromJson(JsonElement)`: golden `flat`, `flat_ground` and cell-list world forms | done |
| `SimInventory` | slots + stack sizes: `add`, `remove`, `count`, `room`, `freeSlots`, `contents`, `snapshot() -> Inventory` | done |
| `SimBody implements Body` | from `Simulation.addBody(id, feet[, items])`; plus `feet()`, `items()`, `held()`, `currentOp()`, `blocked()` | done |
| `SimHuman` | `scripted(id, feet).at(t).place/breakBlock/swap/moveTo/take/put(...)`; `helpful(id, feet, seed, template, every)`, `clumsy(id, feet, seed, template, wrongStates, every)`; `log()` | done |
| `Simulation` | `new Simulation(world[, costs, rules])`, `addBody`, `addHuman`, `hub()`, `start(job[, bodies])`, `step()`, `runUntil(pred, max)`, `runJobs(max)`, `occupant(Cell)`, `body(id)`, `bodies()`, `humans()`, `tick()`, `result()` | done |
| `SimResult` | `ticks`, `finished`, `jobs`, per-body `BodyStats(walking, acting, idle, blocked, walkedBlocks, actions, failures)`, `closestBodies`, `ticksWithin2`, `failures()`, `table()`, `json()` (infinite closest = null) | done |
| `Scenario`, `Bench` | `Scenario{name, build(bodies) -> Simulation with jobs started, maxTicks}`; `Bench.run(scenario, 1, 2, 3) -> Result` (`rows`, `speedup(n)`, `table()`, `json()`); rows are the counts asked, the 1-body baseline is measured aside if absent; CLI `gradlew -p mcb-core :sim:bench --args="clear-far 1,2,3 --json"` (bad args: usage, exit 2) | done |
| `ClearBoxJob`, `DemoScenarios` | demo job: nearest unclaimed solid cell, `WalkThenAct`, 3 failures = given up (`FAILED`); `clearFar()` (3 patches, ~linear speedup), `clearQueue()` (only one spot sees the work, speedup 1), `named(String)`, `names()` | done |
| `SimCosts` | `SimCosts.measured()`: all tick costs, from `calibration.json` (source runs in `source()`); `breakTicks(block, toolItem)` | done |
| `SimRules`, `BasicRules` | standable / passable / reach+line of sight; `BasicRules` is a stand-in until `reach` publishes | done |
| `SimReasons` | failure reason constants | done |
| `SimItems` | `toolClass`, `mines`, `speed`, `needsTool`, `itemFor(state)`, `dropOf(state, tool)`, `stackSize`, `isFood`, answered from base's game pack (`ItemFacts`, `BlockFacts`); only the drop rules are its own | done |
| `SimFurnace` | `SimWorld.furnace(Cell)`: a furnace, smoker or blast furnace's slots, burning by the pack's recipes, cook and fuel ticks in `SimWorld` steps | done |

## Step order (`Simulation.step()`)
1. tick t = tick + 1. 2. people run steps due at t (order added). 3. `hub.tick(t)`: jobs start actions;
instant ones (place, use, container, craft, equip) settle inside the call. 4. bodies (order added) advance
walks, breaks, eats by one tick; a walk or break that ends here is seen by the job at t+1. 5. furnaces smelt, `world.settle()`.
6. metrics sampled. Same inputs, same run: no wall clock, no unseeded randomness, ordered collections.

## Body behaviour and costs (from `calibration.json`)
- `goTo(goal, rules)`: a simulated walk edits nothing, opens nothing and takes no damaging drop, so it keeps every
  `WalkRules` there is. `Goal.Near` = the standable cells it contains. Shortest standable path (8 directions, step up 1, drop up to 3; 20000 nodes, radius 64) at 0.21 blocks/tick
  (0.11 for a step up; leftover movement carries into the next edge, so 21 blocks = 100 ticks). Already on a goal
  cell: DONE in phase 4 of the same step (next step if called between steps). Arrival is DONE in phase 4 of that tick;
  a job sees it at t+1. A body never enters a cell another body or person holds: it waits (`blocked`), replans around
  held cells after 10 blocked ticks (keeps waiting if there is none), fails `no_progress` after 100. The first plan
  ignores others, except a goal cell someone not walking stands on (a person, an idle body) is not a goal cell. Goal
  cells are recomputed on every replan and on arrival: none left (also when the second body wants the first one's
  `StandOn` cell) -> `no_spot`; none reachable -> `unreachable`. `Reach` goals: any standable cell from which
  `SimRules.reach` passes, minus `avoid`, the target cell, and for PLACE cells whose head is the target; `state` is ignored.
- `breakBlock`: measured ticks by block and tool (dirt/shovel 9, oak log/axe 16, plants 1), else vanilla time + 6.
  Best carried tool (ties: held, then item id; hands last). N ticks started in tick t: ticked in phase 4 of t..t+N-1,
  settles in phase 4 of t+N-1, the job sees DONE at t+N. Drop into the inventory (lost, said in `detail()`, if full).
  Fails `nothing_to_break` (air, fluid, or cell gone mid-break), `unbreakable`, `out_of_reach`, `no_line_of_sight`.
- `placeBlock`: `invalid_state`, `missing_item`, reach reason, `occupied` (not air/water/replaceable plant; a slab half
  takes the same slab as `type=double`), `entity_in_way` (any body or person, also itself), `no_support_face`.
  `useBlock`: doors (both halves), trapdoors, gates toggle `open`; other blocks `not_usable`, or DONE with no change when
  an item is given (bone meal etc. not modelled). `container`: `not_a_container`, `missing_item`, `container_full`,
  `inventory_full`, atomic; `items()` is the contents after. `craft` (base's `RecipeTable`, by recipe id):
  `unknown_recipe`, `not_a_table`, `missing_item`, `inventory_full`; "any planks" = the kind carried most, mixing in the
  next. `furnace` (`PEEK`, `LOAD`, `FUEL`, `TAKE`; `Action.furnace()` is the state after): `not_a_furnace`, reach reason,
  `missing_input`, `not_smeltable`, `missing_fuel`, `not_fuel`, `slot_occupied`, `inventory_full`. `equip`: `missing_item`.
  `breakBlock(cell, tool)`: that tool or `missing_item`. `eat(item)`: that food (null: the most filling), 32 ticks,
  `no_food` (none, or not that one), `not_hungry`; the food in `vitals()` rises. Any op while busy: `busy`. `cancel()`: `cancelled`; a walk stops
  on the nearer end of its current edge.
- Metrics (sampled in phase 6, only for bodies in a running job): each tick is walking (a goTo ran; `blocked` counts
  additionally when it waited), else acting (break/eat ran, or an instant action was made this tick), else idle.
  Actions = every request, failures = every FAILED handle (also refusals), walked = horizontal + vertical blocks travelled.

## Not modelled
Physics (momentum, knockback, sprint-jumps, gap jumps, partial blocks: slabs, stairs and fences are full
cubes), mobs, damage, getting hungry (`SimBody.vitals(Vitals)` sets health and food; nothing drains them), fluid flow (water is a static block), redstone,
falling bodies (a body whose floor is removed stays put), block updates other than sand/gravel gravity
(no leaf decay, no scaffolding distance), terrain-step edits during a walk (no pillar/bridge), chunk loading,
server lag, the Python request cycle (zero think time between actions). People teleport.

## Other units
- Standing, passing and reach come only through `SimRules`. `BasicRules` is a temporary stand-in: reach's
  `ReachWorld.standable` / `ReachCheck` are still stubs. When they are done, a `ReachRules implements SimRules`
  over them becomes the default (sim then depends on `:reach`) and `BasicRules` is deleted.
- Walk failure codes are nav's `GoToAction.reason()` set (nav/API.md); the sim never gives `stuck` or `refused`.

Notes: a falling block stops at y=-64 in a world with nothing below; `BasicRules` never lets a body stand on water, fire or other hazards, and scaffolding is passable and supports; `SimWorld.unload` also works on worlds built from `GoldenWorlds` (computed defaults).
