# Partial report: site prep + materials (D:\mcb-wt\multi-build\src\mclab)

Verified by reading unless marked (inferred). Sizes: site_prep.py 1084 lines, companion_jobs.py 953, tree_removal.py 551, gather_plan.py 1415, gather_runner.py 1441, gather_storage.py 406, build_runner.py 2546.

## 1. Phase order (companion_jobs.build_job, 566-912)

Stage names (PhaseClock, 313-364) -> phase buckets: "reading chests"/"scaffolding" -> chests_setup; "gathering starter tools"/"gathering materials" -> gathering; "clearing trees"/"site prep"/"site prep (gathering)" -> clearing_and_site_prep; "placing" -> building_structure; "placing details" -> placing_details; "refilling materials" -> refills; "cleanup" -> cleanup.

Order:
1. Setup (611-622): Template.from_build; `protect()` (917-953) adds template cells + site ground layer (x,ground_y,z for all site columns) to body.terrain_policy.protected_positions, sets body.build_cells (non-air target cells), body.build_air (air cells minus bp.sealed_air), calls body.sync_plug_keep. Sets body.temporary_ok, body.foods.
2. "reading chests" (623-626): read_chests (451-466): per chest goto_stance(pos, STATION_REACH=3.5) then body.container(pos,"peek"); contents -> state.containers, flush_containers (persist in places archive). Then `_take({shulker_box:2})`. Skipped when build_only (resume).
3. needed = materials_left(template, body.world) (389-423: bp.diff -> places + breaks + unknown states -> schematic.state_materials -> item counts) + bp.tool_needs (build_plan.py:908: wooden hoe/shovel for TOOL_USES cells if none held). gap = needed - held; shortfall = gap - stored-in-containers (0 if build_only). With --supply, shortfall is {} (chests hold all; coal consumers lantern/campfire are crafted from coal).
4. Starter tools (646-670): only if gap AND shortfall AND no stone+ pickaxe held: gp.plan({stone_pickaxe:1}, starter_tools=True) -> run_gather. End states in GATHER_ENDS (stalled/failed/died) => JobReport.stop="gather_failed".
5. Gather (671-724): only if gap and not build_only. gp.plan(needed,...,storage=_storage_boxes(state)) -> run_gather(idle_work=_clear_area). Chest contents appear as Withdraw tasks (gather_plan counts container_contents as reachable). _clear_area runs a SiteCutter slice (build_runner.py:2505-2546: first slice clear_trees_in_footprint; later slices prepare_site(cut_only=True, max_rounds=3)) while a furnace smelts. In --supply runs gather is just Withdraw (+ crafting lantern/campfire, station placement).
6. "scaffolding" (861-875): _take scaffolding up to SCAFFOLD_CARRY=128 (2 stacks) + food to FOOD_KEEP=16. body.precise_stance=True; body.scaffold_only = (scaffolding held >0).
7. run_build (build_runner.py:2044, _run 2160-2500) with callbacks on_need_materials=refill, on_site_ready, on_milestone, until, order, scaffolds, site_margin. Inside _run: "clearing trees" (survey_footprint + clear_trees_in_footprint over site area), "site prep" (prepare_site), "placing" (structure), "placing details", "cleanup" (_clean_up removing scaffolds; door Use repair rounds CLEANUP_ROUNDS; final bp.diff audit -> stop done|blocked).
8. JobReport.stop: "built" if build.stop=="done"; "until_*" passthrough; else "not_built". `gather_failed` earlier. report.ticks={gather,build} if clock. PhaseClock.finish in finally => duration_s, phases_s, stages_s.

## 2. Done / until / milestones (build_runner._run)
- Site done = prepare_site stop=="ready" (else build.stop="site_not_ready", stall_reason "site <stop>: ..."). Then on_site_ready() (build_job: marks site level; if scaffolding held, stows spare dirt via _stow_junk(stow_dirt=True)), then on_milestone("site_ready") (2231-2232). `until=="site"` => report.stop="until_site" (2233).
- Structure done (2401-2409): when next_actions has no structure Place but has details => on_milestone("structure_done"); `until=="structure"` => stop "until_structure". A house with no details fires structure_done at the end (2499-2500). band_N milestones only for order=="storeys" (2265-2274, _BandStages 73-130).
- Milestone checkpoints written by run-build `milestone()` -> ck.Recorder.milestone (build_checkpoint.py 241-). Stage saved in the stage library results/stages/<build_key>/<stage>.json; --from restore: stage_start()->ck.restore(kit ops) (details in the checkpoint part of the parent's report).
- Done for build = final bp.diff has no breaks/places/unknown/uses.

## 3. Material logic

materials_of (382-387): file's `materials` dict, else schematic.material_list. kit/supply side lives in run-build.py (supply_contents 108-130: loop up to 8 rounds planning with gp.plan over the chest stock, adding whatever Gather/Hunt/Shear tasks still want + SUPPLY_MARGIN 4; chest packing 133-174, OFFSETS 83-92, 8 containers alternating chest/barrel, bin 0 reserves 4 slots for scaffolding x2 stacks + 2 shulkers; tools iron pickaxe/axe/3 shovels/hoe; food cooked_beef 32; coal forms COAL_FORMS 66-70).

Refill (build_job.refill, 743-859; called by run_build when runner.short / need_materials / site fill short / hunger / foothold stock):
1. cap MAX_REFILLS=40 per job.
2. _stow_junk (501-523): deposits non-wanted, non-tool (TOOL_WORDS 469), non-scaffold, non-food, non-shulker items (dirt only if scaffolding is the foothold) into the emptiest chest via a Deposit PlanResult run through run_gather.
3. food top-up (_food_topup 71-83: best nutrition stored food up to 16) + scaffolding top-up (_scaffold_topup 98-105: when held < 64 and stored>0, refill to 128); `_take(delta=True)`.
4. phase_left (398-407): while any bp.is_structure state remains, a refill carries structure only, details later all at once.
5. _load (153-233): per-trip slot budget of 36 minus essentials; structure first (missing before held before details; items in `first` before others), uses real occupied slots (_real_slot_counts reads body._rows) so fragmented stacks don't overbook; details only into leftover room, never evicting held details.
6. _make_room (236-282): deposits held non-essential, non-keep items (non-wanted first, then details, then largest slots) into the emptiest chest until load fits.
7. _take (551-563): _withdraw_plan (433-448): per container, Withdraw tasks of min(count, target-have), delta mode = have+needed.
8. If chests gave nothing: compute missing = wanted - held - stored; _make_room(free=3, keep=_keeping(missing)) then gp.plan(missing, keep=keep, starter_tools) + run_gather(explore_cap=0: "craft and cut what is in sight; never leave the site"). ok = any gain or all satisfied ("any gain counts").
9. _note_refill emits bridge.record("refill", {wanted,gained,short,source,ok}).

Gather executor (gather_runner._Exec): Craft (929-946; table via station_pos: remembered state.stations else body.find_blocks; goto_stance(table, 3.5); local craft when table > LOCAL_CRAFT_DIST 8 away; body.craft(recipe,times,table)); PlaceStation (1015-1020) -> place_free (657-695) -> free_spot (616-639: 5x5 around body (or table/chest centre), Manhattan order, air cell with solid-face support below, not a lid, air above); up to SPOT_TRIES=4 no_stance retries; precise_stance=True; PlaceContainer (1119-1136) next to known chests but never edge-adjacent (double chest); Deposit/Withdraw (1138-1165) -> body.container(pos, action, items) with reach_and_do at 3.5, unblock() (1167-1197) clears a lid block (breaks, re-places a station elsewhere); contents echoed back replace state.containers[pos]; Smelt (948-1013) furnace load/wait/take with idle_work; Transform (use hoe/shovel on placed block then break); Gather (711-928; dig, trees, ore, explore ring EXPLORE_CAP 64); Hunt/Shear (1042-1118). run_gather (1276-1440): sequential task loop, re-plans after every task with fresh gp.plan(targets, inventory, stations, storage=storage()), 3 consecutive failures of the same task => stop "failed"; no inventory change for STALL_S=120 s => "stalled"; max_tasks 300; BodyDied => "died"; empty plan with missing => "missing".

Planner (gather_plan.plan, 1135-1210; _Model 180-650, _Expander 723-1056, _schedule 1357, _insert_stations 1406 puts PlaceStation before first Craft/Smelt using it; _chest_first 1299 plans a chest first when storage needed; gather_storage.add_storage 392 batches Gathers with Deposits and inserts PlaceContainer when inventory would overflow). Chest contents counted as reachable behind Withdraw tasks (hand_over).

## 4. Site prep (site_prep.py)

Geometry (99-131): Site = template footprint grown by margin (default 1; --margin); ground_y = template min_y - 1; top_y = template max_y. Nothing outside the area is touched except hill-dirt borrowing.

plan_site (239-309, pure, ~70 lines): per column (x,z), y from top_y down to ground_y+1:
- unknown cell -> plan.unknown. Air, already-target block, or `keep` (own scaffolds) -> skip.
- Cell where the house wants a non-air block: break whatever stands there EXCEPT fluids, containers (CONTAINERS 84-94), bedrock/barrier/end_portal (builder's business).
- Cell outside house (air target or none): protected/containers -> blocked "protected"; unbreakable -> blocked; fluid -> blocked "fluid_above_ground"; else break.
- Ground cell (y=ground_y): a `_log` stump not in template -> break. Then walk down from ground_y while the cell is not support (support = has_face collision-box check when body knows it, else not REPLACEABLE and not FLOWERS; POND_PLANTS never support): collected run = fill cells; run longer than MAX_FILL_DEPTH=8 => blocked "no_support_within_depth". Fills listed lowest first.
Constants: FILLERS 33-48 (dirt, cobble, stone, andesite, diorite, granite, deepslate, tuff, coarse dirt, rooted dirt, mud, clay, netherrack); fill_stock (57-65) subtracts the house's own counts so foundation cobble is never spent; fill_item (68-77) soil on the ground layer, stone below, else whatever held.

prepare_site (312-516), a round loop (max_rounds 400, plus runner.max_steps, default 5000 for SiteCutter):
1. _round_plan (1066-1084): plan_site minus runner.report.skipped cells; fills over a skipped fill are held back (column waits, bottom-up) so a fill never buries a skipped cell; skipped cells reported blocked.
2. _phases (547-559): split breaks into logs / cuts / leaves.
3. Unknown cells not yet visited and no work: _approach (522-544): walk to known footing within 4 cells (never onto the unknown cell), once per place; failure => "unreachable".
4. Logs present and not yet felled: `_fell_trees` once per run (562-570) = tree_removal.clear_trees_in_footprint(area, leafless=True) (tree_removal.py find_trees 148, fell 417-515, entry 531-551); `runner.trees_felled` flag.
5. work = logs or cuts or (leaves in columns to fill and <= ground+2: low foliage roofing a hole). `_clear` (573-585): `_sweep` over work; a cell tried in the previous round and still not air => skipped "could not clear". collect_drops(cells[-24:]) once per sweep.
6. No fills left: remaining leaves swept (phase 5); then one-shot retry of "could not clear"/"no_stance"/held cells with their skip/fails/avoid records dropped; then final audit via plan_site without the skip filter; stop = blocked (any blocked/unfinished) | unknown | ready. Unfinished edits listed as "unfinished site edit".
7. Fills: have = fill_stock total. If < 1: `_hill_dirt` (722-761) picks dirt/grass_block cells above ground within BORROW_RADIUS=10 outside the area, one connected mound at a time (8-neighbour flood on columns), side facing area first, top layer first, up to min(need, BORROW_MAX=64); `_sweep(rim=True)` cuts them from level ground beside the mound; cells cut twice are not retried (borrowed set). Still nothing => rep.needed={dirt: len(fills)}; on_need_materials(needed) (the refill) => continue, else stop "need_materials".
8. Fills sorted nearest column first (the fill grows out from where the body stands), lowest cell first within column. `_fill_sweep` (911-1016): places every cell in reach back to back; order: pond plants whacked first (`_whack_plants` 814-838 breaks seagrass/lily/flower in fill columns; the body's leak plug can fill the cell itself, "plugged"), `_rings` (767-785) perimeter columns before inside, `_workable` (788-805) lowest layer of each column first and top waits while a neighbour column is below ground (ponds), `_may_fill_from` never walls in the body's own level. Reach test `_in_place_reach` (quarter-point box within PLACE_REACH 4.5) plus body.sees_placement (server face search predicted); when nothing in reach, `_fill_stance` (858-908: stances within 3 of each open column, the one that sees most cells, perimeter first) or `_rim_stance` (1019-1043) and walk_to(goal,0.45) under walking_with_edits; after 4 walks without an edit hand off to per-cell stance search (runner.attempt(bp.Place)) on supported cells (<= min(24, have)); StallError per cell => skipped "stalled: ..." and after MAX_CELL_STALLS=6 the error re-raises.
9. `_sweep` (625-715), the break pass: break everything within REACH_BREAK 4.2 eye distance highest first from where the body stands (`_break_in_place` 588-622: "nothing_to_break" counts as cleared; a `no_line_of_sight` naming a blocker that is a leaf or in the todo list breaks the blocker first, up to MAX_OCCLUDERS 4); else walk (no_placing) to the ground beside the nearest cell cluster (solid before leaves, radius 2.0, 0.8 if cell > ground+3 high; rim mode picks level ground spots); else per-cell stance search via runner.attempt(bp.Break) or, for cells > ground+6 high, body.dig_to pillar up beneath. No re-plan between blocks (saved 5-7 s per 3-6 blocks).
Report fields: SiteReport (135-162) stop, margin, area, ground_y, cleared, filled, trees, unknown, blocked (first 20), needed, rounds -> run-build build.json "site".

Body ops/calls used by site prep: break_block, place_block, walk_to, goto_stance, dig_to, collect_drops, wait_ticks, observe, has_face, sees_placement, world(), position(), inventory(). (Mod ops behind them: break_block, place_block, plus walk/route ops via native_driver; place_block errors seen: occupied, no_support_face, state_unreachable; break_block errors: nothing_to_break, no_line_of_sight with data.blocker/blocker_state, data.plugged.)

## 5. Mod ops from this slice (companion_body.py)
place_block {pos,state,item} (1182); break_block {pos,tool?,drops_optional?} (1292); use_block {pos,item?} (1279); craft {recipe,times,table?} (1312); furnace {pos,action,input,count,...} (1316); container {pos,action: peek|deposit|withdraw,items:[{item,count}]} -> result.data.contents (1459); equip {item,slot?} (1322); eat {item?} (1435); attack_entity/use_entity/fight (hunt, shear); plug_keep {items} (1127, water plug). Movement ops are in native_driver/companion_body navigation (walk_to 1829, goto_stance 2648, sees_placement 2612) and not traced here. Each op is `self.op(name, **fields)` -> bridge.send, waits for the result event and returns Result(ok, reason, data).

## 6. Intricate pieces (size)
- site_prep fill/sweep machinery: ~700 lines (lines 312-1084); the pond handling (rings, _workable, _fill_stance, plants/plug) ~350.
- companion_jobs refill/_load/_make_room trip planner: ~330 lines (153-300, 743-859).
- gather_plan + gather_storage planner (recipe DAG, stations, chest batching): ~1800 lines; for a Java port consider limiting scope to Withdraw/Deposit + a hardcoded recipe table (inferred) since --supply needs only withdraw, lantern/campfire craft, and station placement.
- tree_removal feller ~550.

## 7. Port suggestions for this slice (inferred)
1. Site plan (pure plan_site + SiteReport + fill_item/fill_stock): ~110 lines, no deps. Good first piece, testable with a fake world.
2. Chest inventory model + withdraw/deposit/_load/_make_room (companion_jobs 71-300, 433-448, 501-523): ~250 lines.
3. Break sweep (_sweep/_break_in_place/_hill_dirt): ~230 lines, needs walk + break ops.
4. Fill sweep (_fill_sweep, rings, workable, stances, whack): ~420 lines, needs sees_placement/has_face.
5. Tree felling: ~550 lines.
6. Refill orchestration + PhaseClock/JobReport: ~250 lines.
For multi-bot: site cells split by column/ring; skipped/blocked/held records and `runner.trees_felled` are per-runner state that would need to become shared claims.
