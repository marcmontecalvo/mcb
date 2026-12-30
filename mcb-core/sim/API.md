# sim API (`com.vulpine.mcb.core.sim`, project `:sim`)

Deterministic tick-driven stand-in for the server. Use it from tests: `testImplementation project(':sim')`
(already wired for every unit). Never shipped in the mod jar. Status per type: `done` or `stub`.

| Type | Use | Status |
|---|---|---|
| `SimWorld implements WorldView` | `new SimWorld()` (unset = air), `new SimWorld(Box loaded)`, `SimWorld.sparse()` (unset = null); `set(Cell,String)`, `fill(Box,String)`, `unload(Cell)` (sparse only), `listen(WorldChanges)`, `container(Cell) -> Optional<SimInventory>`, `putContainer(Cell,state,Map)`, `settle()` (gravity) | done |
| `Stage` | `Stage.load(Path)` / `Stage.read(Reader)`: lab stage file v2 -> origin, rotation, inventory, scaffolds, `sourceRun`, sparse `world()` with containers | done |
| `GoldenWorlds` | `fromJson(JsonElement)`: golden `flat`, `flat_ground` and cell-list world forms | done |
| `SimInventory` | real slots (body 36: hotbar 0-8, main rows 9-35; chest 27) with stack sizes: a stack stays in the slot it landed in and nothing merges by itself, so fullness is by slot. `add` (first partial stack of the item, else first empty slot, from slot 0), `addShifted` (a menu's shift-click: from the last hotbar slot back, then the main rows from the end; used for crafted stacks and a furnace's output), `remove`/`take` (lowest slot first, a worn piece before a new one), `put(slot,item,count)` / `at(slot)` for scene setup, `copy`, `count`, `room`, `freeSlots`, `contents`, `snapshot() -> Inventory`. A chest withdrawal or deposit moves a whole slot by shift-click and a part of one item by item in the menu's order (main rows, then hotbar), as `BodyContainer` does. Not modelled: the selected slot, the offhand and armour slots | done |
| `SimBody implements Body` | from `Simulation.addBody(id, feet[, items])`; plus `feet()`, `setFeet`, `items()`, `held()`, `currentOp()`, `blocked()` | done |
| `SimAnimal` | `Simulation.addAnimal(id, type, feet, seed)`: a passive animal of the pack with its health, that wanders and runs from a blow; `Body.fight` hunts it, `Body.useEntity` shears or milks it | done |
| `SimMob` | a hostile melee mob (a zombie): walks straight at the nearest body in its follow range, strikes in reach every cooldown, dies and drops as the pack says. It does not path round walls, burn, call for help or fall | done |
| `SimHuman` | `scripted(id, feet).at(t).place/breakBlock/swap/moveTo/take/put(...)`; `helpful(id, feet, seed, template, every)`, `clumsy(id, feet, seed, template, wrongStates, every)`; `log()` | done |
| `Simulation` | `new Simulation(world[, costs, rules])`, `addBody`, `addHuman`, `hub()`, `start(job[, bodies])`, `step()`, `runUntil(pred, max)`, `runJobs(max)`, `occupant(Cell)`, `body(id)`, `bodies()`, `humans()`, `tick()`, `result()` | done |
| `SimResult` | `ticks`, `finished`, `jobs`, per-body `BodyStats(walking, acting, idle, blocked, walkedBlocks, actions, failures)`, `closestBodies`, `ticksWithin2`, `failures()`, `table()`, `json()` (infinite closest = null) | done |
| `Scenario`, `Bench` | `Scenario{name, build(bodies) -> Simulation with jobs started, maxTicks}`; `Bench.run(scenario, 1, 2, 3) -> Result` (`rows`, `speedup(n)`, `table()`, `json()`); rows are the counts asked, the 1-body baseline is measured aside if absent; CLI `gradlew -p mcb-core :sim:bench --args="clear-far 1,2,3 --json"` (bad args: usage, exit 2) | done |
| `ClearBoxJob`, `DemoScenarios` | demo job: nearest unclaimed solid cell, `WalkThenAct`, 3 failures = given up (`FAILED`); `clearFar()` (3 patches, ~linear speedup), `clearQueue()` (only one spot sees the work, speedup 1), `named(String)`, `names()` | done |
| `SimCosts` | `SimCosts.measured()`: all tick costs, from `calibration.json` (source runs in `source()`); `breakTicks(block, toolItem)` | done |
| `SimRules`, `ReachRules` | standable / passable / reach and line of sight; `ReachRules` (the default) is the reach unit | done |
| `SimReasons` | failure reason constants | done |
| `SimItems` | `toolClass`, `mines`, `speed`, `needsTool`, `itemFor(state)`, `dropOf(state, tool)`, `stackSize`, `isFood`, answered from base's game pack (`ItemFacts`, `BlockFacts`); what a block or animal drops is the pack's loot (`PackLoot`) | done |
| `SimFurnace` | `SimWorld.furnace(Cell)`: a furnace, smoker or blast furnace's slots, burning by the pack's recipes, cook and fuel ticks in `SimWorld` steps | done |
| `sim.physics.*`, `sim.motor.*` | the body's physics and motors behind `SimBody` (player and item physics, gliding, potion effects, powder snow, digging, move replay), for tests of one part alone | done |

## Step order (`Simulation.step()`)
1. tick t = tick + 1. 2. people and animals act. 3. `hub.tick(t)`: jobs start actions; instant ones (place, use, container,
craft, equip, fight, useEntity) settle inside the call. 4. per body (order added): navigator, motors, physics; a walk or
break that ends here is seen by the job at t+1. 5. furnaces smelt, scaffolds collapse, leaves decay, blocks and items fall. 6. metrics
sampled. Same inputs, same run: no wall clock, no unseeded randomness, ordered collections.

## Body behaviour and costs (from `calibration.json`)
- `goTo(goal, rules)`: nav's real `Navigator` per body (`BodyTravel`) over `sim.motor.SimMotors` (the real `RouteMotor`;
  steps and gaps by the mod's rules) and `sim.physics` (vanilla player physics). Plans get the live budget in nodes
  (`LIVE_NODES` 63 a tick), so a run is the same on every machine. Failure codes are nav's. Falls hurt, meals heal.
- `breakBlock`: measured ticks by block and tool (dirt/shovel 9, oak log/axe 16, plants 1), else vanilla time + 6; five
  times that with no footing, and again with the eye in water. Best carried tool: one that harvests first, then the
  fastest (ties: held, then item id; hands last). N ticks started in tick t: ticked in phase 4 of t..t+N-1, settles in
  phase 4 of t+N-1, the job sees DONE at t+N. A block gone mid-break is DONE. The tool wears (1 a block, sword 2, none at
  hardness 0) and breaks; breaking makes hungry. Fails `nothing_to_break` (air, fluid), `unbreakable`, `out_of_reach`,
  `no_line_of_sight`, `wrong_tool` (it would drop nothing), `entity_in_way` (somebody stands before the block too long),
  `timeout`.
- `placeBlock`: `invalid_state`, `missing_item`, reach reason, `occupied` (not air/water/replaceable plant; a slab half
  takes the same slab as `type=double`), `entity_in_way` (any body or person, also itself), `no_support_face`.
  `useBlock`: doors (both halves), trapdoors, gates toggle `open`; other blocks `not_usable`, or DONE with no change when
  an item is given. `Tending`: bone meal (crops, tall plants, columns' tips, saplings into trees; `no_effect` where it does
  nothing), candles and the like stacked, flint and steel (lights, fires, portals in a frame), hoe and shovel on earth. Buckets (`Buckets`): water/lava pours a source into an open cell,
  water also into a `waterlogged=false` block, `minecraft:bucket` scoops either up (`no_effect` on a source,
  `not_usable`, `no_support_face`, `inventory_full`). Fluids do not spread, but an open cell over a full block or a
  source with two water sources beside it becomes one. `placeBlock` sets `waterlogged` from the source it goes into.
  `container`: `not_a_container`, `missing_item`, `container_full`,
  `inventory_full`; the lines move in item id order, and a line that fails leaves the earlier ones moved (`moved()`);
  `items()` is the contents after. `craft` (base's `RecipeTable`, by recipe id): makes as many
  of the times asked as the ingredients allow; `unknown_recipe`, `no_table`, `invalid_times`, `missing_ingredients`, `inventory_full`; "any
  planks" = the kind carried most, mixing in the next. Tables and furnaces need range, not sight. `furnace` (`PEEK`, `LOAD`, `FUEL`, `TAKE`; `Action.furnace()` is the state after): `not_a_furnace`, reach reason,
  `missing_input`, `not_smeltable`, `missing_fuel`, `not_fuel`, `slot_occupied`, `inventory_full`. `equip`: `missing_item`.
  `breakBlock(cell, tool)`: that tool or `missing_item`. `eat(item)`: that food (null: the most filling), 32 ticks,
  `no_food` (none, or not that one), `not_hungry`; the food in `vitals()` rises. Any op while busy: `busy`. `cancel()`: `cancelled`.
  `fight(order)`: a running op as live: it walks at the target, strikes when the blow is charged (weapon damage and speed
  from the pack, wear, hunger), and ends with the target dead or past the radius, the body too weak, the time up or no way
  there; `fight()` is the report. An order without a target ends at once: the body does not look for one. Only a `SimMob` strikes back. `SNIPE` (arrows) is
  `not_simulated`. `useEntity`: shears a sheep, milks a cow, puts a lead on or takes it off (null item), feeds (two that were fed have a young one), dyes, tames
  a wolf (one bone). An animal follows the body that leads it, or that holds its food; a carved pumpkin wakes a golem. `hatch` is the creative spawn egg;
  `not_found`, `out_of_reach`, `no_line_of_sight`, `missing_item`, `no_effect` (shorn already, the wrong item or animal).
  `fill` brings single slots to what is asked, `inside()` is what
  the block holds after, also when some slot failed. `write` does one side of a sign (`Action.sign()` is what it says after):
  `not_a_sign`, reach reason, `waxed`, `missing_item` (the words are there, the dye or ink is not); a null text only reads.
  `SimWorld.inside(cell)` and `sign(cell)` read a block's slots and words. `furnish` puts up a `Fixture` and what belongs in it
  (`Action.fixture()` is what is there after): reach reason, `no_room`, `no_effect` (a cart without a rail), `missing_item`;
  `SimWorld.hung(cell)` reads them, `picture(variant)` says what the next painting shows.
- `drop(items, toward)`: all of them or `missing_item`; they fly as thrown and the thrower cannot pick them up for 40 ticks.
- Food: breaking, fighting, sprinting, swimming and jumping exhaust; food and health follow vanilla (`BodyHealth`);
  `SimBody.vitals(Vitals)` sets them.
- Metrics (sampled in phase 6, only for bodies in a running job): each tick is walking (a goTo ran; `blocked` counts
  additionally when it waited), else acting (break/eat ran, or an instant action was made this tick), else idle.
  Actions = every request, failures = every FAILED handle (also refusals), walked = horizontal + vertical blocks travelled.

- Drops: `SimWorld.drops(DropMode.DIRECT)` (default, the build benches) puts them into the breaker's inventory.
  `ENTITIES` (what gathering is tested on) is the game: they pop out of the block with vanilla's velocity, fall, slide,
  float, merge, burn in lava, go after five minutes, and are picked up by a body's box after the pickup delay (10 ticks;
  thrown 40). What a body cannot hold stays lying. A broken container spills. `SimWorld.entities()` / `drops()` are what
  jobs see of both.
- Leaves that grew (`persistent=false`) decay without a log within 6, with their drops. `SimWorld.scan()` reads each
  section once (`BlockIndex`) and follows changes, as the mod's palette check does.

## Not modelled
Monsters other than the simple melee mob (`SimMob`), arrows (`SNIPE`), knockback on bodies, fluid flow (water and lava stay where they are set;
items and bodies do float), joined chests (every chest cell holds 27 slots), redstone, plant growth, chunk loading, server
lag. People teleport.

## Other units
- Standing, passing and reach come only through `SimRules`; the sim does what reach says even where vanilla differs.
- `sim.motor` repeats the rules of the mod's `StepMotor` (`LeapMotor`, `GlideMotor` and `TideMotor` are the real ones, with `HeldUse` for their hands; `Columns` is the heightmap flights read). One shared copy in `route` is planned
  (`docs/ROADMAP.md`, "Navigation and movement"); until then a rule changed in one is changed in the other.

Notes: a falling block stops at y=-64 in a world with nothing below; `SimWorld.rest(Function)` says what an unset cell is;
`SimWorld.unload` also works on worlds built from `GoldenWorlds`.
