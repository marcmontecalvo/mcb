# supply API (`com.vulpine.mcb.core.supply`)

How bodies on one job get and hold materials. One `SupplyLedger` per job, shared by all workers.
Every entry is `done` (implemented and tested).

## Crew memory (package `com.vulpine.mcb.core.crew`, done)
What a crew of bodies knows of its chests outlives any one job (docs/CREW_MEMORY.md).
- `CrewStock(WorldView)`: one crew's containers in one dimension. `addContainer`, `observe(cell, contents, tick, by)`,
  `forget`, `container`, `containers()` -> `Container(cell, contents, seenTick, seenBy)` (`seenTick` -1 = never seen),
  `containers(Predicate<Cell> wanted)` (those whose kept cell `wanted` accepts; only records at or beside an accepted
  cell are read in the world), `cellsVersion()` (moves when a container is added or removed), `slots`, `stored`, `available(cell, item, forBody, tick)`, reservations (`RESERVE_TTL` 600: `reserve`, `renew`,
  `release`, `releaseAll`, `reservations(tick)`). A double chest is one container keyed by `key(cell)`, its smaller
  half; either half's cell finds it. A cell whose live block is no longer a chest/barrel/shulker box is forgotten on read.
  A reservation follows its container's record: when chests join, it moves to the cell the record is kept at
  (`reservations(tick)` settles the cells it reports first). A reservation made at a half that later breaks is not moved.
  When one half of a double is broken, stale reservations on both halves are dropped and the half still standing becomes an
unopened single chest of its own (`known() == false` unless known empty), so a body re-peeks on arrival before withdrawing.
- `CrewStock.sightings()` -> `Sightings`: where the crew saw what can be gathered. `note(found, tick)` (one record a kind and 16-block
  section, `KEPT` 32 a kind, the oldest goes first), `nearest(blocks, from, wanted)` and `all()` -> `Sighting(block, cell, count, seenTick)`;
  a place that is loaded and has none left is forgotten on read. Saved and loaded with the containers.
- `Crews(dimension -> WorldView)`: `DEFAULT` = "all". `assign(body, crew)`, `crewOf`, `attach(body, dimension)`,
  `detach`, `dimensionOf`, `stockOf(body)`, `members(crew, dimension)`, `stock(crew, dimension)` (one object per
  pair, made on first use; one made without a world, for a dimension the server lacks, takes the world once the
  dimension has one), `snapshot(tick)`; `save()` / `load(map)` keep only seen containers (`seen_by` kept, `single`
  = seen as a single chest, `other` = larger half of a double; loaded `seenTick` 0) and load refills the same stock objects. Leaving a stock (detach, dimension change,
  `assign`) releases the body's reservations there.
- `CrewStocks { CrewStock of(JobRequest, JobContext) }`: how a job factory gets its crew's stock; `own()` = a
  fresh stock per job (tests and standalone use).
- `CrewStations` & `CrewFurnaces`: crew-shared station positions (crafting tables, furnaces) and live cooking
  batches kept on `CrewStock` so multiple jobs and phases of one crew share stations and in-flight smelting.

## SupplyLedger (done)
`new SupplyLedger(jobId, ClaimTable claims, CrewStock stock, ItemFacts facts, RecipeBook recipes, StationSpots spots)`
(or a `WorldView` for a private stock; `StationSpots.reach(() -> new ReachWorld(...))` binds reach's `FreeSpot.near`;
use the job's ClaimTable.) Containers and reservations live in the crew's `CrewStock` (`stock()`), shared by
every job of the crew; the ledger is the job's view of it.
- Containers: `addContainer(cell)` (told of it: always in scope), `observe(cell, contents, tick, by)` (any
  peek/withdraw/deposit result: `Action.items()`; written to the crew), `forget(cell)`, `scope(cell -> bool)`
  (which of the crew's other containers this job reads, asked of the kept cell; default all), `inScope(cell)`,
  `container(cell)`, `containers()` (in scope only), `containerCells()` (both halves of each: what the job's work
  must leave standing), `doubt(cell)` (this job treats it as unopened until any body looks again),
  `stored()`, `containersVersion()` (moves when a container is added to or removed from the crew's stock, one is
  told of, or the scope is set; not on a look at a known one: lets a reader keep what it derived, as build's guarded
  cells are, and learn a new chest at once), `available(cell, item, forBody, tick)` = known minus other bodies' reservations.
- Bodies: `track(body)`, `untrack(id)`, `bodies()`, `carried(id)` (live `Body.inventory()`, never remembered).
- Reservations (in the crew's stock, renewed by the running fetch): `reserve(body, cell, items, tick)`,
  `renew(body, tick)`, `release(body, cell)`, `releaseAll(body)`, `reservations(tick)`. Fetch does this for you.
- Need: `setNeed(item -> count)` = what the job still has to place (caller recomputes as the board changes;
  clears previously reported items out of `shortfall` once `need` resolves them).
  `share(body, want, tick)` caps a want so all bodies together never carry more than the need
  (items outside the need are not capped). `cannotGet(body, need, tick)` = what of `need` this body
  cannot get from what it carries + available stock + recipes over that stock (empty = all obtainable);
  crafting never uses what `need()` still holds, and a table that can be neither found nor made means no table recipe.
- Shortfall: `reportShortfall(items, tick)` true when an item is new to the list (each reported once;
  an item leaves the list when stock for it is seen again), `shortfall()`, `onShortfall(listener)`.
  Fetch reports for you; the caller's worker then moves on to work it can do.
- Stations: `protect(cellPredicate)` (cells a station must never go: the template), `station(kind)`
  (known and still standing in the live world), `noteStation(kind, cell)`. Crew stations are stored via
  `CrewStations` on `CrewStock` and shared across workers and crew jobs. Pending placement markers
  (`markPlacing`/`placing`/`clearPlacing` on `CrewStations`): the spot one body is placing at, valid only
  while its `ClaimKey.station(spot)` claim is live.
- `walkRules(Supplier<WalkRules>)`: the job's rules, read as each walk of a fetch, stow or crafting run starts
  (default `WalkRules.OPEN`), so supply walks keep what the job's own walks keep.
- `ways(Ways)`: what the job knows of the ways to its boxes (default `Ways.STRAIGHT`): `far(pose, box)` orders them, `legs(from, box)`
  are stands to walk to one after the other before the box itself.
- Tasks: `fetch(body, want)` -> `Fetch`; `stow(body)` -> `Stow`; `peek(body, cell)` -> `Peek`; `topups(body)` = food + scaffolding
  top-up wants (merge into a fetch's want).
- `snapshot(tick)`: JSON-shaped map `{containers:[{cell:"x,y,z", contents:{}, seen_tick}], stored:{},
  carried:{body:{}}, reservations:[{body, cell, item, count, expires}], need:{}, shortfall:{},
  stations:{kind:"x,y,z"}}`.

## Fetch implements base `Task` (done, including crafting)
`ledger.fetch(body, want)`; `want` = item -> count the body should CARRY afterwards (totals, not deltas),
iteration order = priority. Optional `.first(items)` (needed right now, loaded first), `.keep(items)`,
`.withoutCrafting()` (chest visits only), `.uncapped()` (skip `ledger.share` cap), `.freeSlots(int)`
(keep spare slots via `SupplyRules.makeRoom`), `.avoid(cells)` (chests it neither takes from nor puts into).
Tick once per server tick (at most 8 decisions per tick, a settled op hands over at once). Each decision (pure, `TripPlan.next`) re-reads the live inventory and the ledger:
`share` caps the want by the job's need, then: deposit trip if the load needs room (nearest chest with
room for all of it, else the roomiest given only what fits), else peek an unknown container (when known unreserved stock does not cover the
want, or an unopened one is nearer than the next visit), else the next withdraw visit (nearest first).
A withdraw reserves its items, walks with `Goal.reachToUse`, claims `ClaimKey.container` (ttl 20) only
for the op, re-caps the op by `ledger.available`, releases claim and reservation after it settles.
A stale ledger is never a failure: `missing_item`, `inventory_full`, `container_full` peek the same
chest at once and re-plan (full-with-nothing-moved and no-change withdraws skip the chest);
`not_a_container` forgets the cell; `busy` retries next tick; any walk/reach failure skips the chest
for this fetch. Ends DONE when the want is carried or nothing more can be had (rest in
`result().shortBy()`; items no known chest holds and no recipe makes are `reportShortfall`ed, stock
that is only reserved or room-limited is not); FAILED on `cancel`, or when every chest holding the
missing items was skipped for walk/reach reasons and nothing was gained (reason = the first such
failure). A backstop of 40 ops per fetch ends DONE short. Reassign callers can check `walking()` and call `wrapUp()` (`wrappedUp()`) (`toward()`: the chest it walks to) to abort a clean chest walk immediately or finish any active transfer/put-down before settling without shortfall. The op mechanics (walk, claim, op, observe, peek on a stale chest, double-chest lid clearing via `ChestLids`, and natural foothold harvesting via `FootholdGrab` on `unreachable`/`no_spot`) live in package-private `ContainerRun`, shared with Stow and `Peek`. `Peek` (`cell()`, `unreachable()`, `othersCells()`, `reason()`) exposes single-chest observation with the same lid-clearing, pillar/foothold recovery, and `OTHERS_CELLS` wait distinction. `result()` -> `Fetch.Result(got, shortBy)`.

Crafting (`Crafting`, run when the fetch would end short and a recipe can make a remaining item; at most
3 runs, 2 failures per fetch). Pool = carried + available stock - `need()`; items the fetch wants are
never consumed, and `Crafting.extraSlotsNeeded` reserves peak intermediate output slots while shedding minimal
`softKeep` items when needed. A nested Fetch carries the plan's inputs, the body re-plans from what it holds,
`StationPlacement` gets the shared table (waits while another body holds the pending spot; else
`ledger.spots().near(nearest container, feet, taken)`, protected/claimed spots go to `taken`, claim
`ClaimKey.station`, place, `noteStation`; 4 placements then `no_free_spot`), then steps run in plan
order (table steps walk `reachToUse(table)` first) passing explicit per-ingredient budgets via
`Body.craft(recipe, times, table, uses)`. A table is planned first when a step needs one and
none stands, pends or is carried spare. A failed craft ends the run and the fetch re-plans;
`no_free_spot`/`no_plan` stop crafting for that fetch and the items become shortfall. Nothing is smelted during a fetch.
## Smelting (`Furnaces`, `SmeltPlan`, `StartSmelt`, `FinishSmelt`, done)
Crew-level furnace coordination for builds: `SmeltPlan` (`craftingReserve`, `feeds`) plans smelt batches using
stored fuel/inputs; `StartSmelt` acquires/crafts (`CRAFT`), reuses, and loads furnaces; `FinishSmelt` collects
ready outputs (failing fast on occupied furnace slots); `Furnaces.handOver` preserves cooking batches across
`until_structure` -> `details` phase handoffs.
## Stow implements `Task` (done)
`ledger.stow(body)`: deposits `SupplyRules.junk(inventory, need(), facts, stowDirt = carries scaffolding)`
into known containers: nearest with room (`ledger.slots(cell)`: the block's own, 54 for a joined chest, 27 where it
cannot be seen, - `facts.slots(contents)`) for all of it, else the
roomiest given only the part that fits (`SupplyRules.fitSlots`); a refused deposit peeks and observes the
chest and asks again for what fits, a second refusal leaves it out; what a partial deposit moved is
counted; claims per op only. A fetch's withdraw is sized to the body's free slots (`SupplyRules.fitFree`). DONE when
nothing is left or no chest takes it; FAILED only on `cancel`. `stowed()` = what went. The caller decides
when (end of job, or mid-job leftovers). `ledger.stow(body, give)` puts away up to `give` (item -> count) of what
the body carries instead, needed or not: how a load gets from one body to another.
## Rules and tables
- `SupplyRules` (done): `load`, `makeRoom`, `withdrawPlan`, `foodTopup`, `scaffoldTopup`, `junk`,
  `INVENTORY_SLOTS` 36, `FOOD_KEEP` 16, `SCAFFOLD_CARRY` 128. Pure, golden-tested.
- Item facts, recipes and item ids are base's (`com.vulpine.mcb.core.item`: `ItemFacts`, `Recipe`, `RecipeTable`,
  `ItemIds`), the game pack's own; this unit keeps no table of them.
- `Items` (done): `SCAFFOLD_ITEMS`, `isTool`, `isScaffold`, `isDetail(itemOrState)` (build_plan.DETAIL_WORDS),
  `essential(item, facts)`.
- `RecipeBook` (done): the recipes supply may use. `add`, `producing(item)`, `plan(want, have, usableStations)` ->
  `CraftPlan(steps, inputs, stations, missing)`; `vanilla()` = the kit recipes of `RecipeTable.vanilla()` by id, with
  plain logs preferred over stripped ones and bark. Smelting recipes are in it and are planned when the caller says
  a furnace is usable; a fetch's own crafting uses hands and the table only.
