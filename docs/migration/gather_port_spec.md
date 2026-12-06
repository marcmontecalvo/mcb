# GATHER unit port spec (`mcb-core/gather`, package `com.vulpine.mcb.core.gather`)

Sources read: `arch.md`, `py_inventory.md`, API.md of reach/nav/supply/sim/building, base sources, and the Python
below (line numbers are from `D:\mcb-wt\multi-build`). "verified" = read in code; "inferred" = not read.
Python files in scope (5,660 lines): gather_runner 1441, gather_plan 1415, companion_consumables 685, gather_storage 406,
gather_dig 394, knowledge 389, gather_check 271, gather_strip 217, gather_tasks 215, gather_kit 111, gather_options 78,
companion_gear 38. Note: consumables (685) and gear (38) are combat code (potions, throws, armor), not gather: gather keeps ~30 lines of it.

## 1. What gathering does today (flow)

Entry points
- `scripts/run-gather.py:84-160` `run`: load pack (90), `start_session` (97), empty kit (104), targets `stone_pickaxe` then
  `iron_pickaxe` (`--iron`) or `raw_iron N` (`--raw-iron`) (106-110), per target `plan(..., starter_tools=True, kit=opts)` (116),
  `run_gather(first, body, knowledge, wanted, state, opts)` (125), writes `gather-<label>.json` (129), pass = item held (148).
- `companion_session.gather` 1737-1795 (MCP `gather item count`): `group_members` (1743), already held -> return (1752), `plan` (1756),
  no tasks and missing -> JobFailed (1764), `run_gather` (1771), result by `holding()` (1783).
- `companion_jobs.build_job` 566-890 (materials phase of a build): starter plan when no pickaxe (646-670), full plan with `idle_work`
  = site clearing (701-721), `refill(shortfall)` 743-856: stow junk, food top-up from chests, `_load` + `_make_room` + `_take`
  (supply's job, already in Java), then only the rest through `gp.plan` + `run_gather(explore_cap=0)` (825-846).
- `run-build.py:48-50,755,807,837` (GatherState per bot; `supply_contents` uses `gp.plan` to price a `--supply` kit).

Executor `gather_runner.run_gather` 1276-1441
1. `tasks = plan.tasks` (1316). Loop (1393): pop task, `_hunger` (1396, 1235-1252), `_Exec.run` (1199-1222) dispatches by type.
2. After EVERY task re-plan from the live inventory (`gp.plan(targets, inventory, ..., state.stations, storage=...)` 1415-1433);
   `Equip` tasks already done are filtered (1430). Stop reasons: done / failed (3 consecutive failures of one task 1404-1414) /
   missing (no tasks, plan has missing 1434) / stalled (no inventory change 120 s, 378-383) / max_tasks 300 / died.
3. A buried failure (`missing_tool`, `wrong_tool`, `no_stance`) triggers `_escape` = staircase up to open sky (1258-1273).

Planner `gather_plan.plan` 1135-1210 (pure, stateless)
- `_Model` 180-650: per item, cheapest source by Bellman-Ford over gather / hunt / shear / transform / craft / smelt options
  (`_options` 545-593, `_solve` 595-615). `_best_expansion` 1110-1132 tries a tier ceiling per tool kind and keeps it if the whole
  plan is cheaper. `_Expander` 723-1055 walks items consumers-first, sums demand, emits tasks; tool craft counts settled by
  re-running with `tool_make` (1093-1107, `make_for` 793). `_schedule` 1357-1403 orders by dependency then group
  (gather, inventory, crafting_table, furnace); `_insert_stations` 1406. Group targets `#tag` 1221-1254. Starter tools 1257-1296.
  Kit (table, spare pickaxes, logs) `gather_kit.kit_targets` 41-61 inserted at 1197-1201. Storage pass `gather_storage.add_storage`
  1202 plus `_chest_first` 1299-1350 (chest planned and replayed with `gather_check.Replay`).
- Tasks (`gather_tasks` 29-145): Gather, Hunt, Shear, Craft, Smelt, Transform, PlaceStation, Equip, PlaceContainer, Deposit, Withdraw.

Task executors (`_Exec`)
- Gather 711-927: loop until `broken >= count` or held >= target (740). Candidates via `find_blocks` filtered by `_sealed`,
  `_floored`, `_near`/`_seen_near` (760-785); none known: strip (804-841, only without ore vision), else `dig_to_stone` +
  `dig_for` (843-858), else `explore` rings (860-889); else best `SCAN_BATCH` by `_by_yield` (892); deep ore `stair_down` (897);
  logs -> `fell_tree` (903-909); else `reach_and_do(break_block(pos, tool))` then `collect` drops (910-916).
- Craft 929-946 (walk to table, `body.craft`), Smelt 948-1013 (load furnace, idle work, collect, wait), PlaceStation 1015,
  Transform 1022-1040 (place, use tool, break), Hunt/Shear `mob` 1042-1090 + `hunt` 1092-1117, PlaceContainer 1119-1136,
  Deposit/Withdraw `container` 1138-1165 (+ `unblock` lid 1167-1197), Equip 1207.
- Dig helpers: `Digger` (`gather_dig` 48-394) staircase / tunnel / climb; `Strip` (`gather_strip` 54-217) serpentine tunnels.

## 2. Behaviours to keep (observable rules)

Target choice and mining
- B1 `_by_yield` 243-264: need<=1 nearest; else sort by distance / (blocks of the same kind within `PATCH`=6 of it, capped at need), so a 22-log cluster beats a lone tree.
- B2 `_sealed` 270-284: never break a block with water or lava on any face (unknown face allowed only for surface blocks, 770-784). Deaths: runs ...T134201Z, ...T005434Z, ...T003648Z.
- B3 `_floored` 312-318: the block under the feet is mined only onto known solid ground one below.
- B4 `_near` 218-225: underground stone/ore must be within 24 horizontal (NEAR_STONE), 6 above to 12 below (BURIED_DEPTH) of home (table, else the body); with vision, within `vision_radius` (default 32, max 64) of the body and +-48 of the task start y (`_seen_near` 234-240, `options.radius` 30-34). Surface blocks: at most 12 below the feet (SURFACE_BELOW, line 768).
- B5 Vein following: no special follower in the vision path: after each break the rescan finds neighbours and `_by_yield` prefers the dense patch (740-916). (`Strip.mine` vein queue 173-214 goes with strip.)
- B6 One scan tries the 8 nearest candidates (892); a `no_stance` result skips every candidate within 6 of it (918-919).
- B7 Targets: stop at `held + item_count` (726), counting interchangeable items together (`alternatives`, 719-724: any log for planks).
- B8 Trees: fell the whole tree, past the need (`fell_tree` 475-497); a huge (>=40 logs) or single-log leafless tree is broken log by log; logs left standing are skipped.
- B9 Underground budget: `MAX_DIGS` 3 dig-downs per gather (86, 843); explore rings step 16, every 45 deg, cap 64, climb out first when the goal is >4 above (402-440); `explore_cap=0` (refill) never leaves the site (842).
- B10 Staircase (`Digger.run` 222-271): 1 wide, 4 high, never straight down, never into unknown/lava/missing floor/water faces (74-98), rebreaks gravel/sand that falls in (115-165, cap 8), depth cap 16, tunnel cap 24; ore deeper than 8 under the feet: stair down to 3 above it first (499-504, reason: planner node cap, run ...T154142Z).
- B11 Drops (`collect` 555-614): walk onto item entities within 10 of the break, only those at most 2 above the feet, nearest first, up to 8 tries; falling drops wait 40 ticks twice then are skipped; after a kill wait up to 20 ticks for the drop (578-581, 1082).
Tools
- B12 Tool for a block = lowest tier that harvests it (`pick_tool` 52-60, `harvest_rank` 37-42), so better tools keep their durability. `harvests` 698-709 gates the task: tool broke mid-task -> `craft_underground` (gather_kit 64-70) else fail `missing_tool` (743-750); wrong/missing tool at a break -> craft where it stands (920-924).
- B13 `craft_local` (gather_kit 73-111): craft only steps that walk nowhere (held stock, place own table), then take the table back. A far table (>8) is not walked to when local crafting works (938-943).
Planning rules (all golden-able)
- B14 Costs and constants 68-125; `margin_for` 158-164 (spare blocks for chance drops: 0 certain, 1 for p>=0.5, else min(10, max(2, ceil(0.5/p)))); `block_cost` 514-519; `HELD_COST` 0.1; known-block discount 0.8.
- B15 Tool progression: tier ceilings per kind, rank<=3, kept when whole plan is cheaper (1110-1132); bootstrap (mine the first cobble with the lower tool, rest with the new one, 884-918); tool count from summed uses / durability (793-801); wear per piece from the inventory (gather_tasks 171-192).
- B16 Fuel: cheapest whole-item fuel, held counts nearly free (1004-1016; fuels 399-419: coal, sticks, held, cheapest of planks / burnable logs).
- B17 Starter tools for a stone pickaxe target: wooden shovel crafted before the first cobble gather, stone axe + stone shovel with it (1257-1296).
- B18 Kit when ore is ahead: table, 3 spare pickaxes of the lowest tier that harvests the ore, 16 logs (gather_kit 41-61; opts 27-28).
- B19 Group targets `#tag`: plan one member (seen nearby, else cheapest, oak preferred 0.9) with the others as stand-ins (1221-1254; `DEFAULT_PREFER` 106).
- B20 Food: `food_needed` 1057-1062 (1 point per 80 ticks, stay over 6); `_add_food` 1065-1087 cheapest food per nutrition; hunt then smelt meat.
Stations, smelting, containers
- B21 Station placement: free cell within 2 of centre, solid supported floor, not a chest lid (`free_spot` 616-639 = reach `FreeSpot`, golden `reach/free_spot.json`), table base level search (657-695); table within 3.5 to craft.
- B22 Smelt 948-1013: load input+fuel, do other work, return after `count*200/20` s, collect, wait at most 200 ticks per round, `2*count+4` rounds, then `smelt_incomplete`.
- B23 Chest placement never touches another chest (double chest) 1123-1132; a chest/shulker with a block on its lid: break the blocker, re-place a displaced station (1167-1197).
- B24 Transform 1022-1040: place input, use tool kind on it, break, collect.
Animals and hunger
- B25 Hunt 1042-1117: nearest unused animal; walk if farther than 12 (HUNT_WALK_PAST); fight radius 16, floor 6 health, 400 ticks; `low_health` ends the task; shear: walk to 2, `use_entity` with shears; `no_effect` = already sheared; 6 failures end (1059).
- B26 Hunger 1235-1252: food <= 14 and food held -> eat the highest nutrition; food <= 10 with none held -> add `FOOD_COUNT` 4 of the best reachable food (6 candidates) to the targets, once per run.
- B27 Re-plan after each task from the live inventory (1415) and when a claim/other body changes the world (new).

## 3. What to drop (with reason)

- `GatherState` 157-170 (stations map, containers, explored, origin, equipped, dig_tail/dir): per-bot memory. Stations -> `SupplyLedger.station`, containers -> ledger, explored rings -> not needed (live world), dig tail -> the world shows the staircase.
- `hydrate/flush_containers` 173-185, `places.note_sightings/nearest_sighting` 786-799 (world archive of sightings): live world read.
- `stalled()` 120 s inventory watchdog 109, 378-383 -> base `StallWatch` (5 s / 30 s).
- `reach_and_do` retry loop 386-400, `RETRY_REASONS`, `precise_stance` toggling 680-687, `dig_skip`, `tried_sights`, `SPOT_TRIES`: nav `Goal.Reach` ranks spots and retries itself.
- `max_failures` 3 and `max_tasks` 300 (1283-1284, 1404-1414): failure limits that strand the planner (memory: root cause, no limits). A failed step re-plans; the worker leaves only through `StallWatch`.
- `idle_work` / `_gather_ahead` 966-994, 1324-1375 and `MAX_IDLE_SLICES`, `IDLE_RADIUS`: the smelting bot stood in for site work in the single-body world. With several bodies the others work; the smelter takes the next step.
- `gather_storage.py` 406 and `_chest_first` 1299-1350, `gather_check.Replay` 48-210: plan-time batching to fit 36 slots; replaced by dynamic stow (supply `Stow`, `SupplyRules.makeRoom`). `check_order`/`summarize` kept only as a test helper (inferred: only tests and run-gather print use them; grep verified).
- `gather_strip.py` 217 and `best_y`/`ore_features` (knowledge 254-389, ~135 lines): serpentine strip mining exists only for `--no-ore-vision` (A/B switch). Open question 5.
- Options `tool_choice="best"`, `ore_collect`, `strip_*`, `search_radius`, `no_climb` (gather_options 18-34; run-gather 40-76): A/B switches. Keep `vision_radius`, `spare_pickaxes`, `carry_logs`.
- `GatherReport` 188-196, `_label`, `note()` prints 464-473: replaced by the job snapshot and `job_` events.
- Python request/wait wrappers: `wait_ticks`, `walk_to(radius)`, `goto_stance`, `settle()` map syncs in Digger (155-165, 260-261), `_surface_y` map reads: tick-driven Java reads the live world.
- `gather_fake.py` 472 (fake body for tests): replaced by `sim`.
- `companion_consumables.py` 685 / `companion_gear.py` 38: potions, throws, armor are combat; port there. Gather keeps rule B26 only.
- Unknown reason, not ported: `PLACE_ROTATE_REASONS` loop 107, 694-696 (retry after `no_support_face` with another spot: reach `FreeSpot`/`Spots` already rank sound spots); `STALL_S` reset on arrived ring leg 435.
Rough size: ~5,660 Python lines; carried over as behaviour ~2,000 Java lines (planner 650, pack loader 220, tasks 150, executor tasks 600, staircase 150, misc 230); ~3,100 dropped or moved (storage 406, check 271, strip 217, consumables/gear 723, ore features 135, fake body, runner glue and state ~700, options ~40, retries).

## 4. What exists in Java and what is missing

Covers part of gather
- base: `Job`, `JobHub`, `ClaimTable`/`ClaimKey.{cell,stand,container,station,zone}`, `StallWatch` (check after each working op), `WalkThenAct` (walk + one action), `Sequence`, `Task`, `Goal.Reach(BREAK|USE|PLACE)`/`StandOn`, `Body.{breakBlock,placeBlock,useBlock,container,craft,equip,eat}`, `Inventory`, `Action.items()`.
- reach: `BlockTable.{harvestable,breakTicks,toolKinds,bestTool}` (tool knowledge per state; `bestTool` = harvesting then fastest, NOT lowest tier), `FreeSpot.near` (station/chest spot), `Batch.plan` (mine several vein cells from one stand), `Spots`/`ReachCheck` (used through `Body.goTo(Reach)`), `ReachWorld.standable`.
- nav: `Navigator` through `Body.goTo`; `NavPolicy` lets a walk break/place (replaces `dig_to`); `EntityView.near` (items and mobs, `Entity(uuid,type,x,y,z,...)`); `BodySense.vitals()` has food/health.
- supply: `Fetch` (get items from chests, incl. crafting with a shared table), `Stow`, `SupplyLedger` (containers, stations, reservations, shortfall listener, `topups` food), `SupplyRules.{makeRoom,junk,foodTopup}`, `RecipeBook.producing`, `Recipe`/`Station`, `ItemFacts.{stackSize,nutrition,foods}`, `Items.isTool`.
- building: `site.Trees.{treeAt,isHuge,bestAxe,isLog,isLeaf,fellingOrder,inTheWay}`, `Tree.logsBottomUp` (geometry only).
- sim: `SimBody` (break/place/craft/container/eat), `SimItems.dropOf/toolFor`, `SimHuman`, `SimWorld.settle` (gravel), `Bench`.
Missing, gather needs (each is a request to a frozen unit; verified by reading the API/sources)
1. `Body` actions: `breakBlock(Cell, String tool)` (mod `BreakTask` line 54 picks its own best tool when none is given, so `equip` is not enough for B12); `furnace(Cell, LOAD|COLLECT, input, count, fuel, fuelCount)` (the mod op exists, `BodyActions.furnace` 101-136; no Body method, supply API.md: "no furnace plans"); `eat(String item)` (B26 eats best nutrition; `eat()` takes none); `fight(entityId, weapon, FightPlan)` and `useEntity(entityId, item)` (mod ops `fight`, `use_entity` exist, `BodyRuntime` 935, 942; share with the combat unit); `breakBlock` flag `dropsOptional` for climbing by hand (only if the staircase is kept).
2. `Body.entities()` or a base `EntityView` (today in `nav`; gather needs item drops and animals; moving it to base avoids gather depending on nav internals).
3. `Body.vitals()` (food, health) in base (nav has `BodySense.vitals` privately).
4. `Inventory` with remaining durability per tool piece (planner wear, B15; Python `normalize_inventory` 171-192). Suggest `Inventory.uses(item)` = sum of remaining uses.
5. `WorldScan` port (base): `find(Set<String> blocks, Cell centre, int radius, int up, int down)` over loaded chunks. Per-cell `WorldView.state` over 32 radius x 96 height is ~300k reads per call; mcb-body implements it with the chunk-section palette check (skip sections without the block), sim over `SimWorld`.
6. Full recipes: `RecipeBook.vanilla()` has 14 recipes (lanterns, torches, planks, table). Gather needs pickaxes, axes, shovels, sword, furnace, chest, bread etc. from the pack. `Recipe` has no cook ticks and no fuel; `Station` has no blast furnace (the planner uses only furnace). Gather builds a `RecipeBook` from `recipes.json` through its own `RecipePack` (uses public `RecipeBook.add`), plus a `cookTicks` map. sim's `Recipes` (small hand table) must accept the same data (sim depends only on base): add an injectable recipe source to `SimBody.craft`.
7. Item/tool tables: pack `items.json` (tool kind, tier, speed, durability, fuel_ticks), `drops.json` (138 KB, per tier), `mobs.json` (killed_by_player, interactions, passive, category), `sources.json` (where, requires_tool), `foods`, `transforms`. `BlockTable.fromPack` reads only blocks/tags/items; tier rank and drops are not exposed (`ToolRules` is package-private). New `KnowledgePack` in gather.
8. `ItemFacts.vanilla()` nutrition covers 28 foods (inferred equal to `knowledge/sources/foods-26.3.json`, not compared): golden-check it.
9. Tree felling Task (column method: stance beside trunk, break logs bottom-up, stand where the trunk was, break up; `tree_removal.TreeFeller` 325+) is not in building (only geometry). Open question 2.
10. sim lacks (section 7): ore/stone drops by tier as items, furnace, durability, mobs and animals, item entities, food level.

## 5. Proposed Java classes

`gather` depends on base, reach, supply, nav (only if EntityView stays there), building (Trees). Each class <400 lines.
- `GatherJob implements Job` (kind `gather`): owns the plan, the `StepBoard`, one `GatherWorker` per joined body; snapshot; milestones.
- `GatherWorker`: per-body state machine, one action per tick: next step -> `Task` -> `StallWatch.check` after each working op; hunger check between steps; leaves through the hub when stalled.
- `StepBoard`: the plan steps with remaining quantity, owner, status; `take(body)` picks the best ready step for that body (deps = items the body already holds or `Fetch` can bring); `credit(item, n)`.
- `GatherPlanner` (model + `Expander` + `Scheduler`, ~650): port of `_Model`/`_Expander`/`_schedule`; `plan(wants, Inventory, wear, stations, PlanOptions) -> GatherPlan(steps, missing, cost, surplus)`. Pure, golden-tested.
- `Steps` (sealed): `Mine(block, count, toolKind, minTier, item, itemCount, margin, expected, alternatives)`, `Hunt`, `Shear`, `Craft(recipeId, times, station, ...)`, `Smelt`, `Transform`, `PlaceStation`, `Equip`. No `PlaceContainer/Deposit/Withdraw` (supply).
- `KnowledgePack` (record + `load(Path)`): items, blocks drops, tags, mobs, sources, foods, transforms, recipes; `RecipePack` -> supply `RecipeBook`; `Drop`, `ToolFacts`.
- `ToolPolicy`: `lowestSufficient(block, inventory)`, tier ladder, ceilings, bootstrap; `Margin`.
- `Candidates`: `sealed`, `floored`, `near`, `byYield`, vision window; reads `WorldScan` + `WorldView`.
- `MineBlocks` (Task): choose candidate, claim, goTo(Reach BREAK) via `WalkThenAct`, `equip(tool)`, break, collect, repeat until target; uses `Batch.plan` to take neighbouring vein cells from one stand.
- `FellTree` (Task): from building if published, else here (Q2). `Collect` (Task): pick up drops (B11).
- `Staircase` (Task, ~150): descend / tunnel / climb with the B10 checks; only for deep targets and escape.
- `SmeltRun` (Task) + `Furnaces`: see claims; shared furnace state.
- `Hunting` (Task): hunt/shear (B25) over `Body.fight/useEntity`; `Hunger`: B26 (~30 lines).
- `LocalCraft`: B13 (craft_local / craft_underground).
- `WantSplitter`: divides wants among bodies (Q1).
- `GatherSnapshot`: JSON map.

Job kind and payload: `job_start {job_id, kind:"gather", bodies:[...], want:{item:count} (items or "#tag"), explore_cap:64 (0 = stay near home), home:[x,y,z]|null, vision_radius:32, keep:[items], deliver:{container:[x,y,z]|null}, starter_tools:true, spare_pickaxes:3, carry_logs:16}`. `deliver` set: after the wants are met each body `Stow`s the delivered items into that chest (ledger observes); else items stay carried. Build integration: `SupplyLedger.onShortfall` -> the building worker starts a `gather` job with `explore_cap:0, home:<site centre>, want:<shortfall>, deliver:<supply chest>`; the job ends DONE or `missing`.
Snapshot (`hub.snapshot(id).state`, JSON-shaped): `phase` (planning|gathering|smelting|done), `want`, `have` (carried + delivered), `short`, `plan` [{step, kind, item, count, done, owner, status}], `bodies` {id: {state, step, mined, killed, crafted, smelted, picked, walk_ticks, act_ticks, idle_ticks, stalls, failed{reason:n}}}, `stations` {kind:"x,y,z"}, `furnaces` [{cell, owner, item, count, ready_tick}], `missing` [{item, reason}], `surplus`, `stop` (null|done|missing|stalled|cancelled), `milestones`. Events: `job_phase`, `job_step_done {step}`, `job_missing {items}`, `job_worker_stalled {body, reason}`.

Claims (`ClaimTable`, 100-tick default, renewed on progress, released on completion; claims never block when expired)
- `ClaimKey.cell(block)`: the cell being broken (both the target and the vein cells in a batch).
- `ClaimKey.zone("tree:<base cell>")`: a whole tree (a log and its canopy belong to one feller; cut trees vanish from the world, so the claim only expires).
- `ClaimKey.zone("patch:<x/6,y/6,z/6>")`: soft claim on a 6-cell patch (PATCH) so bodies spread over veins and groves (same idea as build `cover` claims); a body already inside may still take a cell.
- `ClaimKey.stand(cell)`: taken by nav for the standing spot.
- `ClaimKey.zone("mob:<uuid>")`: one animal per hunter; an animal killed by someone else just disappears from `entities`.
- `ClaimKey.station(spot)`: placing the table/furnace (supply `StationPlacement` already does it); `ClaimKey.zone("furnace:<cell>")` while a batch is loaded, expiry = ready tick + slack. Anyone may collect the output (the furnace belongs to the job, the world decides what is in it); a human emptying it shows as an empty output slot -> batch lost, re-plan.
- `ClaimKey.container(cell)`: only through supply.

Multi-body design: split by quantity, not by step DAG (Q1). `WantSplitter` divides each big want (>= 2x a threshold, e.g. 64 logs) into per-body sub-wants; each body runs `GatherPlanner.plan(subWant, own inventory, shared stations)` (stateless, so cheap), and shares the table/furnace through the ledger. Wants of 1 to a few (iron pickaxe) go whole to the body with the best head start; the others `Mine` raw inputs for it and deposit to the delivery chest. Everything re-plans from live inventories, so a human taking ore or a body leaving only shrinks the supply.

## 6. Golden data to record before deleting Python

Pattern: `mcb-core/golden/README.md`: throwaway generator in the scratchpad calling the real Python, seeded from sha256 keys (`gather-v1|<topic>|<i>`), plain JSON (gz over 1 MB), `function` and `signature` in each file, worlds as `[x,y,z,state|null]` lists, byte-identical reruns, provenance commit and dirty-tree note. New folder `mcb-core/golden/gather/`.
- `gather/pack/`: copy of the needed knowledge pack files (gz): recipes, drops, mobs, sources, foods, transforms, items, blocks, tags (the existing `golden/reach/pack` has only blocks/items/tags). Source: `knowledge/26.3-446ec6bbd497`, `knowledge/sources`, `knowledge/transforms`, `companion_jobs.load_vanilla_pack()`.
- `plan.json.gz` (main one): function `mclab.gather_plan.plan(targets, inventory, knowledge, stations, *, executable_stations, known_blocks, prefer, food_target, storage=None, with_chest=False, starter_tools, kit, keep)`. Record tasks (dataclass -> `{"type":..., fields}`), `missing`, `estimated_cost` (float, compare with tolerance), `surplus`. Inputs: ~120 cases: stone pickaxe from empty (+starter_tools), iron pickaxe, furnace, chest, shulker kit, `#minecraft:logs`, planks 300, build shortfalls from `golden/supply/refill.json` (it records the plan calls), inventories with wear lists (`{item,count,damage,max_damage}`), known_blocks, food_target, kit on/off, with `storage=None` and `with_chest=False` so the dropped storage pass stays out.
- `helpers.json`: `margin_for`, `food_needed`, `_by_yield`, `_group_targets`, `_with_starter_tools`, `_starter_first`, `gather_kit.kit_targets/pickaxe_for`, `gather_options.harvest_rank/pick_tool` (mode lowest_sufficient), `_Model.fuel_for`/`_fuel` via plan, `_hunger` decision (inputs: food, inventory, report.food_targets).
- `candidates.json`: `_sealed`, `_floored`, `_near`, `_seen_near`, `buried_tops` on seeded 7x7x7 worlds with fluids/unknown cells (reuse reach world encoding; fake body with `.world(x,y,z)` and `.find_all`).
- `staircase.json` (only if kept): `Digger._check`, `_step_cells`, `_climb_check`, `stone_like`, decisions of `Digger.run` on seeded worlds with a scripted body (op log of break/walk calls), like `site/prepare_site.json`.
- `scheduler.json`: covered inside plan.json (task order); add 20 dependency-diamond cases (table needed by two crafts, furnace after the table).
Not recorded: runner glue, retries, `Strip`, storage pass, replays (Python-only).

## 7. Tests

Unit (JUnit 5, 80% lines per package, aim 90%): `KnowledgePackTest` (golden pack, drops by tier, tag expansion), `MarginTest`, `GatherPlannerGoldenTest` (plan.json: tasks equal, cost within 1e-6 relative), `ToolPolicyTest`, `StarterToolsTest`, `KitTargetsTest`, `GroupTargetsTest`, `FoodNeededTest`, `CandidatesGoldenTest`, `LowestSufficientToolTest`, `RecipePackTest` (furnace, cook ticks, tags -> `RecipeBook`), `WantSplitterTest`, `StepBoardTest` (claims, two takers, one step), `HungerTest`, `LocalCraftTest` (ScriptedBody), `SnapshotTest`, `StaircaseGoldenTest` (if kept).
Sim scenarios (`Scenario`, `Bench.run(scenario, 1, 2, 3)`):
- G1 one body: forest + hillside, stone pickaxe from empty (wood, table, wooden pick, shovel, cobble, stone pick); asserts the item and no replan loop.
- G2 one body: iron pickaxe incl. coal and smelting (needs sim furnace).
- G3 three bodies: 300 logs over 6 trees; speedup >= 2.2 vs 1 body, `ticksWithin2` small (claims spread bodies), never two bodies on one tree; same for stone/ore patches.
- G4 `SimHuman.scripted`: takes the target ore / cuts the tree a body walks to; body re-targets in the same tick, job still DONE.
- G5 `SimHuman` empties the supply chest mid-job: the shortfall gather starts, no worker quits.
- G6 refill mode (`explore_cap:0`, home set): never leaves the site radius; delivers to the chest.
- G7 hazards: ore beside water/lava is refused (B2); falling gravel in a staircase (settle).
- G8 tool wears out mid-task: `LocalCraft` makes a pickaxe from kit (needs durability in sim).
- G9 hunt/shear with 3 bodies sharing animals (mob claims); hunger: eat at 14, hunt at 10 (needs mobs and food).
- G10 a body joins mid-job and one is stalled by a boxed-in start: the others finish.
What the simulator lacks for gathering: ore and stone drops by tool tier as items (`SimItems.dropOf` is a small table; inferred insufficient for ores/raw items), item entities (breaks put the drop into the inventory directly, so `Collect` is not exercised), a furnace (load, 200 ticks per item, fuel, collect), tool durability (`SimInventory` has counts only), mobs/animals/combat, food level (eating only costs time), leaves/canopy and tree structure (logs + leaves blocks must be set by the test), hazards beyond static water, hostile/low-light.

## 8. Python callers to switch, files and tests deleted

Switch to `job_start kind=gather`:
- `companion_jobs.build_job` materials step 626-724 and `refill` 743-856, plus `_take`, `_stow_junk`, `_make_room`, `_load`, `_withdraw_plan`, `read_chests` (all go with the build unit; supply covers them). The starter-pickaxe phase becomes the first gather want.
- `companion_session.gather` 1737-1795 and `build` 1797-1833 (`gather_state`, `gather_options` 428-452, `flush_containers` 597, 1799), `companion_host.py:1006-1020` (GatherState per session), `companion_service/intents/talker/ingress/progress` (job kind strings).
- `scripts/run-gather.py` becomes a thin client: kit, `job_start gather` per target (`stone_pickaxe`, then `iron_pickaxe` or `raw_iron N`), digest from `GET /jobs?id=`. The `--vision-radius`, `--spare-pickaxes`, `--carry-logs` args stay; the strip/tool-choice/ore-collect/no-climb args go.
- `scripts/run-build.py:48-50,755,807,837` and `supply_contents`: uses `gp.plan` to price the `--supply` kit. Open question 8.
- `run_config.py:18,87,194,237` (`GatherOptions` in `run.gather`), `multi_build.py:46,101,270-275` (`gather_failed` and report fields), `run-battery.py:48-93` (`iron-xray`, `iron-mine`, `iron-raw`; `iron-mine` and `iron-raw` use `--no-ore-vision`, Q5).
- Stay as they are: `check-natural-ops.py`, `check-animals.py` drive raw ops (`use_entity`, shears damage via `observe`) and do not call gather; they still test the mod ops that gather will use.
Delete with this unit (after live qualification): `gather_runner.py`, `gather_plan.py`, `gather_tasks.py`, `gather_check.py`, `gather_dig.py`, `gather_kit.py`, `gather_options.py`, `gather_storage.py`, `gather_strip.py`, `gather_fake.py`; `knowledge.py` once no Python user of the pack is left (9 importers, check at deletion); `companion_consumables.py` and `companion_gear.py` go with the combat unit (importers: `companion_session.py:35,37`, `companion_pursuit.py:19`, `combat_trial.py:78`).
Tests deleted: `tests/test_gather_runner.py` 1186, `test_gather_plan.py` 588, `test_gather_dig.py` 485, `test_gather_strip.py` 320, `test_gather_plan_real.py` 237, `test_gather_kit.py` 162, `test_gather_fixes.py` 161, `test_gather_groups.py` 73, `test_gather_options.py` 70, `test_gather_tree.py` 66, `test_knowledge.py` 165 (with knowledge.py); gather parts of `test_companion_jobs.py`, `test_companion_session.py`, `test_phase1_companion_policies.py`, `test_run_config.py`, `test_build_checkpoint.py` (counts not read, inferred); `test_companion_consumables.py` 478 and `test_companion_gear.py` 38 with combat.
Label-only mentions to update (no logic): `dashboard*.py`, `run_digest.py`, `run_history.py`, `prune.py`, `build_stats.py`, `scripts/analysis/idle_gaps.py`, `terrain_steps.py:401`, `companion_body.py:4,88` (EAT_BELOW).

### Where the cut-over stands (December 2, 2026, branch `t3/gather-java-cutover`)

Switched to the mod (offline tests; live checks owed):

- `scripts/run-gather.py` runs the `gather` job per target (`job_driver.py`, shared with `check-gather-job.py`). The
  settings it sends are `run.vision_radius`, `run.spare_pickaxes` and `run.carry_logs`; `run.gather` is the build
  runner's only. Battery: `iron-xray` as before, `iron-mine` sees 8 blocks, `iron-raw` wants 3 raw iron (Q5).
- `scripts/run-build.py` `supply_contents` plans with the read-only bridge op `gather_plan` (Q8,
  [BODY_ACTION_OPS.md](../BODY_ACTION_OPS.md)).
- `companion_session` gather and build were already the Java kinds; the `#tag` check against `gather_plan.py` is gone,
  the job reports a group nothing can be got from.

Not switched, and what holds it:

- Build unit. `companion_jobs.build_job` (materials, starter pickaxe, refill and the storage helpers) and
  `scripts/run-build.py` (`GatherOptions` from `run.gather`, `GatherState`, `hydrate_containers`, `item_stack`). The
  Java build job passes small-house live (run 20261206T232610025123Z); `run-build-java.py` takes `--empty` and
  `--coal ore` and refuses only storey order and a band `--until` (storeys was not ported; DECISIONS.md)
  ([handoff_build.md](handoff_build.md)).
- Combat unit. `companion_session` keeps its container memory for the defence weapon pick-up (`STATION_REACH`,
  `flush_containers`, `GatherState`, `hydrate_containers`) and `companion_host` a `GatherState` per session.
- `item_stack`: `companion_body.py` and `run-build-java.py` import it from `gather_tasks.py`.

So **no gather module or gather test is deleted yet**: each module still has an importer (`gather_check`, `gather_kit`,
`gather_options`, `gather_storage` through `gather_plan`; `gather_dig`, `gather_strip` through `gather_runner`;
`gather_fake` serves the `build_job` tests and `golden/generators/gen_supply.py`). `knowledge.py` stays for the same
reason.

## 9. Open questions for the architect (recommended answers)

1. How do several bodies share one plan? Recommend: split big wants by quantity (`WantSplitter`), each body plans its own chain; tiny wants go to one owner, helpers mine raw inputs and deliver to a chest. A shared step DAG with item hand-offs between bodies is much more complex for little gain: crafting is instant, walking is the cost.
2. Who owns tree felling? Building has only tree geometry (`Trees`, `Tree`); the felling Task is missing and site clearing needs it too. Recommend: building publishes `FellTree(body, tree)` (column method) in its API.md first; gather consumes it, no second copy.
3. Block search: add `WorldScan.find(...)` to base, implemented by mcb-body with a section palette check and by sim? Recommend yes; without it every gather tick would read 300k cells.
4. Planner scope: port the cost planner fully (tool progression, bootstrap, margins, fuel, groups) or a simpler "cheapest source" planner? Recommend the full port (~650 lines) behind the plan golden; the rules encode live-run lessons (starter tools, tool counts, margin) and are cheap to test. Drop only storage and chest-first.
5. Strip mining and `--no-ore-vision`: drop it? Recommend drop; Java reads the live loaded world, so vision radius (default 32) is the one honest knob. Redefine `iron-mine` as a small radius (8) run, retire `iron-raw`'s strip use, keep raw iron as a plain want.
6. Keep the Python staircase (`Digger`) or rely on the navigator editing through stone? It exists because planning 30+ blocks of stone hit the node cap and for the escape climb. Recommend keep a ~150-line `Staircase` for deep targets and escape, revisit after the iron battery with the Java planner (no fallback copy of the old one).
7. Approve the base additions in section 4 (items 1-5) as one change before gather starts? Recommend yes: `breakBlock(Cell, tool)`, `furnace`, `eat(item)`, `fight/useEntity` (with combat), `entities()` in base, `vitals()`, `Inventory.uses`, `WorldScan`. Without them gather cannot start work.
8. `run-build.py supply_contents` calls the Python planner to price a kit. Recommend: expose the Java planner as a read-only bridge op `gather_plan {want, inventory}` returning the plan JSON (same shape as the golden), and the lab script uses that; do not keep `gather_plan.py` for it.

## 10. As ported (branch `t3/gather-java-unit`)

Answers taken: Q1 split by quantity (`WantSplitter`, shares of at least 32; idle bodies mine raw inputs for an owner and
deliver them to the chest), Q2 hook only (`TreeFelling`; `SINGLE_LOG` until building publishes a felling task, so logs
are mined one by one; since Dec 1, 2026 the `trees` unit fells them, `gather/API.md` "Trees"), Q3 yes (`WorldScan` in base, `LiveSections` palette check in the mod), Q4 full planner,
Q5 strip mining dropped, Q6 staircase NOT ported (see below), Q7 base additions landed in commit 74f55ff,
Q8 done December 2, 2026 (bridge op `gather_plan`, `docs/BODY_ACTION_OPS.md`).

Ported and golden-checked (`golden/gather/`, see `mcb-core/golden/README.md`): the planner (`CostModel` = `_Model`,
`PlanExpansion` = `_Expander`, `PlanGraph`/`Scheduler` = `_schedule`, tool ceilings, starter tools, kit, group targets,
food, fuel, margins: B14-B20), `Candidates` (B1-B4), `ToolPolicy` (B12 lowest sufficient tool, harvest rank),
`hunt_weapon`/tactic. Planner class names differ from section 5 (`Steps` -> `GatherStep`, `KnowledgePack` -> base
`GamePack` with drops, mobs, sources, transforms and tags).

Executor, tested with `ScriptedBody` (`GatherJobTest`): `MineBlocks` (claims cell + soft patch + tree zone, one scan
then `Batch` for neighbours from the same stand, B6 no-stance skip of cells within 6, lowest tool at each break,
`target_changed` when the block went while walking), `CollectDrops` (B11; the spawn wait ends once a drop has been seen; as main fbe3d78, a drop within 0.8 across and
0-1.8 up of the body is given `PICKUP_WAIT_TICKS` 10 before any walk, and the walk stands on the item's own cell),
`CraftItems`, `FurnaceBatch` (furnace zone claim, declared `furnace_cooking` wait, other work meanwhile),
`TransformBlocks`, `HuntAnimals` (fight floor 6, shear only adult shearable animals), `GatherStation`, `Delivery`
(deposits only the wanted items, through supply), hunger (B26: eat best nutrition at food <= 14; at <= 10 with none
held, plan 16 food points once), `Explore` rings when nothing is in view (`explore_cap`, 0 = stay at home).

Differs from Python:
- No failure limits (`max_failures`, `max_tasks`): a failed step re-plans; a worker leaves only through `StallWatch`
  (5 s / 30 s), and its claims are released.
- No `Staircase`/`Digger`, no `_escape`, no `MAX_DIGS` dig-down: walks go through the navigator, which edits through
  stone. Revisit after the iron battery (B9/B10 dropped for now).
- Smelting does not run `idle_work`; with several bodies the others keep working, and the smelter takes its next step.
- Re-planning happens after each task from the live inventory and live world; no `GatherState`, no sightings archive.
- Delivery replaces the storage pass: the worker deposits wanted items into the delivery chest (found within 24 of
  home, else placed from a held chest, else a chest is added to its wants).
- A worn tool is replaced by the Java rule ([DECISIONS.md](../DECISIONS.md) "Replacing a worn tool"), and a tool also
  asked for gets its new copies on top of the held ones. Python is not changed; the `golden/gather/plan.json` cases that
  differ (`cobble_300_worn`, `house_mid_job`, `diamond_worn`, `seeded_5`) hold the Java planner's output
  (`golden/generators/gather_java_plans.json`). Java steps also carry a `hold` where a replacement puts one.

Not done: switching the build and combat unit's Python callers (section 8) and live checks of the switched ones.
The sim scenarios G1-G10 and tree felling landed later ([handoff](handoff_gather.md)).
