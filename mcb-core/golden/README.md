# Golden files for the Java port of the house-building logic

Each file records inputs together with the exact outputs the Python build logic gave, produced by calling the real
functions (nothing was re-implemented). Java JUnit tests load a file, feed the recorded inputs to the port and compare
outputs.

**Status (Dec 2026): frozen fixtures.** The Python that produced these files (the build planner, site preparation,
scaffolding rules, supply, stall watch, placement sight) has been deleted; the Java under `mcb-core/` is the build logic
now. The files are pinned test data: never regenerate them. A Java behaviour change that should change a golden
changes the Java test's expectation (or the file, by hand, with the reason in the commit). The "Python" column below
names the deleted function a file was recorded from; it is a label for where the data came from, not code to look up.

No generator is left in the tree: each went with the code it called. Git history has them; the last, `gen_gather.py`
with its helpers in `common.py`, is at `git show b1dd8e2:mcb-core/golden/generators/gen_gather.py`.

Recorded at git commit `226be3fe554eb90d3be1c06a5dcecf7616a8d831` (the `reach/` and `gather/` files later; see their
sections).

## Conventions

- Plain JSON, coordinates are `[x,y,z]` lists, blockstates are the exact strings Python uses
  (`minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]`).
- Files over 1 MB are gzipped as `.json.gz` (mtime 0). Everything else is `.json`.
- Sets are recorded as sorted lists. Dataclasses become `{"type": "ClassName", ...fields}` (e.g. `Place`, `Break`, `Use`, `Scaffold`).
- **Dict order is semantic** for `_load`, `fill_item`, `fill_stock`, `_withdraw_plan`, `materials_of`: those are recorded as
  ordered JSON objects or `[key,value]` pairs, and the port must preserve insertion order.
- Every random choice is seeded from `sha256` of a string key (`common.rng`); the key is stored in each case as `seed`.
  Seed prefixes: `diff-v1|<fixture>|<i>`, `order-lowinv-v1|...`, `gate-v1|<k>`, `stall-v1|<i>` (the other topics
  store their per-row seed in the row itself).
- World forms:
  - `{"flat": {lo, hi, floor_y, floor, fill}, "overrides": [[x,y,z,state|null]]}` (the tests' `flat_world`; `null` = unknown/None).
  - Cell lists `[[x,y,z,state|null], ...]`; cells not listed read as unknown (`null`).
  - Order oracle: `{"kind":"flat_ground","ground_y","ground","overrides"}` (dirt at and below `ground_y`, air above, overrides on top).
- Block facts: the planner reads only `item`, `gravity`, `needs_support`, `full_cube`. `blocks/block_facts.json` holds them for the
  whole vanilla pack (`knowledge/26.3-446ec6bbd497`, `knowledge.load_vanilla_pack().blocks`). Outputs were verified identical
  with the full pack and with these trimmed facts. The supply/refill tests use the tests' `mini` pack
  (`tests/fixtures/knowledge/mini`, every stack 64), described in those files.
- Fixtures: `tests/fixtures/schematics/{floating-bridge,house-large,small-house}.build.json` (sha256 stored in each file).
  `fixtures/house-large.build.json` is the file as it was recorded; the one the lab builds has the bookshelves' books since Dec 23.
  `house-large` is placed at origin `[-21,64,58]`, others at `[0,64,0]`, rotation 0, no mirror.

## Files, schema, source function

Every JSON file also carries its own `function`/`functions` field with the signature below.

| Dir / file | Rows | Python (module.function) |
|---|---|---|
| `template/<fixture>.json[.gz]` | `from_build_json`, 9 transforms (rotation 0-3, mirror) each with size, `cell_order`, `cells`; `transform_state_rows` | `mclab.build_plan.Template.from_build(build, origin, rotation, mirror)`; `transform_state(state, quarter_turns, mirror)` |
| `template/transform_state_extra.json` | state strings x turns x mirror (+ recorded errors) | `mclab.build_plan.transform_state(state: str, quarter_turns: int, mirror: bool) -> str` |
| `states/states.json` | per-state classification columns | `build_plan.is_structure/is_detail/_is_door/_glazing/is_wet/_is_solid(state, blocks)/_sturdy_up/_template_passable/_support_kind/_support_cell/item_for_state/_cost/_place_state/_ignored/_same/_use_item/_classify(target,current,ignore,keep_existing)/_half_of_double`; `mclab.schematic.state_materials(state, blocks)`; `mclab.place_state.click_gives(state, face, frac_y)` |
| `diff/<fixture>.json[.gz]` | cases: flat floor, finished, 10 seeded perturbations (wrong/missing/extra/opened door), house-large also the post-site and structure-done stage worlds; each with `diff_*` (breaks, places, unknown, uses) and `progress_*`, default and `keep_existing` | `mclab.build_plan.diff(template, world, ignore_props=DEFAULT_IGNORE, keep_existing=False)`; `progress(template, world, ...)` |
| `blocks/block_facts.json` | block id -> 4 facts | see above |
| `order/<fixture>.json[.gz]` | `sequence_zones` / `sequence_storeys`: every batch of the oracle run (actions with `phase` and `applied`), summary; `snapshots_*`: up to 40 calls with full input, output and 8 variants (limit8, order_storeys, no_focus, no_near, fetch_first, short_inventory, short_inventory_fetch_first, no_tools) | `mclab.build_order_sim.simulate(template, blocks, max_batches=20000, **plan)` driving `mclab.build_plan.next_actions(template, world, blocks, inventory, limit=32, scaffolds, skipped, near=, focus=, **plan)` |
| `order/gate_cases.json` | 200 seeded 3x3x3 windows | `mclab.build_plan._gate(pos, state, world, blocks) -> str | None` |
| `site/site_area.json` | templates -> Site | `mclab.site_prep.site_area(template, margin=1)` |
| `site/plan_site.json.gz` | ~60 cases (test terrains, seeded terrains per fixture, stage worlds) | `mclab.site_prep.plan_site(site, template, world, protected=frozenset(), face=None, keep=frozenset())` |
| `site/fill_stock.json`, `fill_item.json` | ordered pairs | `site_prep.fill_stock(inventory, template)`; `fill_item(stock, y, ground)` |
| `site/hill_dirt.json` | rows | `site_prep._hill_dirt(site, body, protected, here, need)` |
| `site/helpers.json` | `_rings`, `_workable` (compare as sets), `_may_fill_from`, `_phases`, `_solid`, `is_log` | `mclab.site_prep.*` |
| `site/round_plan.json.gz` | rows | `site_prep._round_plan(site, template, body, protected, skipped, keep=frozenset())` |
| `site/prepare_site.json` | 10 end-to-end scenarios with op log and world changes | `site_prep.prepare_site(template, body, runner, site, *, protected=(), keep=(), on_need_materials=None, max_rounds=400, cut_only=False, log)` on the tests' `FakeBody`/`LoggedBody` |
| `scaffold/scaffolding.json` | 38 | `mclab.scaffolding.distances/survivors/roots/can_place` |
| `scaffold/column_scaffold.json` (80), `scaffold_pos.json` (53), `tower_cells.json` (78; `can_reach` recorded as a declarative rule plus call log), `bridge_cells.json` (52), `scaffold_distance.json` (25), `prop_cells.json` (76), `sealed_air.json` (58), `given_up.json` (44), `cleanup_actions.json` (32) | rows | `mclab.build_plan._column_scaffold`, `_scaffold_pos`, `tower_cells`, `bridge_cells`, `_scaffold_distance`, `prop_cells`, `sealed_air`, `_given_up`, `cleanup_actions` (signatures in each file) |
| `scaffold/next_actions_scaffold_runs.json` | 6 full scenarios (incl. the real house at origin y=0 and y=3) | `build_plan.next_actions(template, world, blocks, inventory, limit=8, scaffolds, near=None)` looped as `tests/test_build_plan.py::run` |
| `supply/pack_into.json` | 14 (1 recorded error) | `scripts/run-build.py pack_into(items, knowledge, caps)` |
| `supply/materials_of.json`, `materials_left.json.gz` | 4 / 26 | `companion_jobs.materials_of(build, knowledge)`; `materials_left(template, world, knowledge)`; `phase_left(template, world, knowledge)` |
| `supply/refill_helpers.json` | `_load` 40, `_make_room` 40, `_withdraw_plan` 30, topups 30, junk 30 | `companion_jobs._load(wanted, body, knowledge, state, *, first=())`, `_make_room`, `_withdraw_plan(needed, body, state, *, delta=False)`, `_food_topup`, `_scaffold_topup`, `junk(inventory, wanted, foods=(), *, stow_dirt=False)`, `_keeping`, `_essential`, `_stored` |
| `supply/refill.json` | 28 (4 test scenarios + 24 seeded) with recorded `run_gather` / `gather_plan.plan` calls | the `refill(shortfall)` closure of `companion_jobs.build_job`, captured as `tests/test_companion_jobs.py::_captured_refill` does, on the tests' `FakeGatherBody` |
| `stall/progress_watch.json` | 30 sequences, 214 steps; per step: clock, feet, StallError message, new events, long_stops, log lines, escape calls, internal state | `mclab.progress_watch.ProgressWatch(limit=5.0, max_stalls=3, clock, log).check(body, op, target, ok, *, elapsed=None, start_pos=None)`, `progress(at)`, `reset()`, `WatchedBody(body, watch)` |

Stall sequences: 12 come from `tests/test_progress_watch.py` and `tests/test_site_prep.py`, 14 are hand-written variations, 4 are seeded
(`stall-v1|i`). Step types: `op` (through `WatchedBody`, the fake body advances the clock by `dt` and moves the feet by `move`),
`check`, `progress`, `reset`, `advance`, `set_pos`, `set_ended`, `set_escape`. A sequence stops at its first StallError.
Quirk to know: `reset()` before any `progress()`/`check()` leaves `_at` None and the next `check` raises `TypeError` (not recorded; seeded sequences start with `progress`).

## Fakes (at recording time)

The cases were driven through the Python tests' fakes of the day (a fake body with an op log and a clock, a pit for
the stall cases, a spy on the gather planner for refill); those tests went with the code. Stall used a scripted body
(`position`, ops, optional `escape_hole`, optional `episode_ended`).

## Not generated / caveats

- **Pre-site house-large terrain:** no checkpoint of the world before site preparation exists. `site/` uses the tests' terrains,
  seeded terrains and the post-site stage worlds (`D:\mcb\results\stages\build_house-large@-24,64,56#31415926\{site_ready,structure_done}.json`;
  cells outside the stage list are unknown).
- **`refill.json` records the Python gather planner calls through spies.** `run-build.py supply_contents` has no golden: it
  asks the mod (`gather_plan`).
- `scaffold_challenges.py` is lab geometry, not build rules, and is not covered.
- No live body, server or run was used.

## reach worlds cut from live runs

`reach/house_*.json.gz` are `{"source", "cells": [[x,y,z,state]]}` (unlisted cells unknown), loaded by `GoldenRunSpotsTest`.
Made with throwaway scripts (scratchpad, not in the repo) from `results/companion/<run>/checkpoints/*.json`:
- `house_details_final`: run `20261130T133257608468Z` `from_structure_done` (surroundings) with `final` (house box) on top; sign cells at -12,69,64 and -13,69,65 are air in it or cleared by the test.
- `house_details_start`: that run's `from_structure_done` alone (scaffolds still standing).
- `house_details_t0796`, `house_details_t4856`: `from_structure_done` with the run's `break_block` / `place_block` requests before request 342 / 1016 applied (approximate: refused requests are applied too, scaffold collapses are not).
- `house_structure_0827`, `house_structure_0881`: run `20261130T132046947761Z` `from_site_ready` (surroundings) with checkpoint 0827 / 0881 (house box, that many cells placed) on top.

## reach (stance, reach and placement sight)

Recorded by `gen_reach.py` (deleted with `place_sight`/`place_state`); seed prefix `reach-v1|<topic>|...` (each seeded case stores its `seed`).
Every file has `function`, `shapes`, `worlds`, `cases` (the two table files have `rows` inside their one case).

| File | Cases | Python |
|---|---|---|
| `reach/click_gives.json` | 1 case, 1620 rows `[state\|null, face, frac_y, result]` (45 states x 6 faces x frac_y in 0.0625, 0.25, 0.5, 0.5000001, 0.75, 0.9375) | `mclab.place_state.click_gives(state, face, frac_y)` |
| `reach/takes_block.json` | 1 case, 44 rows `[state\|null, replaceable\|null, result]` (a non-null `replaceable` is added to the cell as the sensor's `"replaceable"` flag, which wins over the name) | `mclab.place_sight.takes_block(cell_of(state))` |
| `reach/clickable_from.json` | 595: the 35 scenarios of `tests/test_place_sight.py` + 560 seeded (56 worlds of 7x5x7 around the target, 10 eyes each) | `mclab.place_sight.clickable_from(cells, eye, target, reach=4.5, sources=None, state=None)` |
| `reach/places_from.json` | 239: tests (stance sight, wall, tower bridge), scaffolding columns of height 1-6 under the target, horizontal runs, bridges off a tower top, `scaffold=False` passthroughs with `required`/`state` | `mclab.companion_body.places_from(cells, eye, node, target, reach, required=None, *, scaffold=False, state=None)` |
| `reach/interacts.json` | 220 (22 worlds of 11x7x11, 10 nodes each; scaffolding eye cells, grass between eye and target, unknown cells) | `mclab.interaction_goal.interacts(cells, node, target, reach)` |
| `reach/standable.json` | 304: 60 columns (28 recipes: slabs, stairs, fence, carpet, water 1/2 deep, scaffolding, trapdoors, snow, doors, unknown cells) x 5 heights + the 4 tests' scaffold cells | `collision_geometry.standable(cells, node)`, `companion_body._tower_top`, `_clean_feet`, `_scaffold_stance` (all four recorded per node) |
| `reach/stances.json.gz` | 131: the test scenarios (avoid, cover rows, covered-cell probes, flower, empty/replaceable occupants, top/bottom slab, ledge, scaffold top, tall scaffolding column, clean feet over a trapdoor, walkable BFS wall with a door) + 20 seeded feature worlds x ~5 + 8 scaffold-column cases | `CompanionBody.stances(target, reach, avoid=())` |
| `reach/scaffold_spots.json.gz` | 101: 17 `bridge_stances`, 40 `can_reach_from_tower`, 8 `prop_stances`, 36 `can_place_with_prop_here` (the roof-eave, hopper-room, chain-tower and wall tests + seeded) | `CompanionBody.bridge_stances / can_reach_from_tower / prop_stances / can_place_with_prop_here` |
| `reach/free_spot.json` | 64 | `mclab.gather_runner._Exec.free_spot(self, skip=(), *, center=None)` on a fake `self` |

**World encoding.** A world is a sorted list of `[x,y,z,state]` under the file's `worlds` (id -> list; a case names its world by id). Unlisted cells are unknown
(Python: missing key, `.get` gives `None`). State strings are canonical (namespaced, properties sorted by name). The file's `shapes` table covers every state used:
`{"collision": {state: [[x0,y0,z0,x1,y1,z1],...]}, "outline": {state: [...]}}`. `outline[state]` is exactly `place_sight.outline(cell)` for a body not holding scaffolding.
The Python cell dict for a state (generator helper `cell_of`) is `{"block": name, "properties": {...}, "state": state, "fluid": F, "collision_boxes": collision[state]}`, with F:
`water` -> `minecraft:water` if `level` is `0` or absent else `minecraft:flowing_water` (lava likewise `minecraft:lava` / `minecraft:flowing_lava`);
`bubble_column`, `kelp`, `kelp_plant`, `seagrass`, `tall_seagrass` -> `minecraft:water`; any state with `waterlogged=true` -> `minecraft:water`; otherwise `minecraft:empty`.
Eyes, positions and hit points are JSON floats; cells, targets, nodes are ints.

**Field encodings.** `required` / `required_support` is `null`, one cell `[x,y,z]` (first element a number) or a list of cells (a set). `stance_cover` is a list of
`[cell, required, state]` (Python `{cell: (required, state)}`). `avoid`, `probes`, `sources` are cell lists. `precise_stance`, `placing_state`, `placing_scaffold`
are the body attributes set before the call. `max_drop` is `movement_policy.max_drop` (default 3, also 1). `stances.json` outputs: `stances` (the full ranked list),
`sound[i]` (`_sound` for `stances[i]`, `null` unless the target is being placed into), `covers[i]` (`_stance_covers`), `placing` (`_placing`), `here`, `walk` (`_walkable`
from the body's cell, restricted to cells within 6 (Chebyshev) of the target, `[x,y,z,cost]` sorted; `walk_total` is its full size, always under `WALK_CELLS`),
`can_place_here` (real eye, place cases), `walk_distance(target)`, `probe_results` (direct `_stance_covers`, `_sound`, centre `_places_from` on the probe nodes).
`scaffold_spots` cases carry their own `function`; bridge and prop cases also record `stances`. `free_spot` position is the body's cell.

**Caveats.**
- Shapes are generator-defined (`collision_of`), not vanilla dumps: stairs are the two-box straight shape, doors are one leaf, fences ignore connections, `barrier` has no collision (as the test's barrier) so it gives no face.
- Scaffolding: `distance=0` has collision `[]` (the sensor reports none for a body beside it); `distance>=1` has the top plate `[0,.875,0,1,1,1]` (as sensed from above, used for the tall-column and standable-on-top tests); `bottom=true` only changes the outline.
- The tests' monkeypatched scenarios (mocked `places_from`, `standable`, `interacts`, `_walkable`) are re-expressed on real geometry; where a test mocks the walk set, the real walk is recorded instead.
- `interacts.json` records the Python rule (unknown cell stops the ray, eye-cell scaffolding special case); Java deliberately uses the executor's rule, so these rows measure the difference.
- `can_reach_from_tower` never returned 1 (centre-only) in the recorded cases (26 x 0, 14 x 2); no hand-built 1 case exists.
- `free_spot` records only the `has_face` (sensor) rule of `_face`, not the name-based fallback.
- Floating-point ties: stance ranking uses `math.dist`; compare with the same hypot or tolerate last-bit ties.

## gather (planner, helpers, candidate cells)

Recorded by `gen_gather.py` (deleted, see the top); seed prefix
`gather-v1|<topic>|<i>` (topics `plan`, `schedule`, `kit`, `tool`, `weapon`, `world`, `range`). Loaded by `mcb-core/gather` tests.

| File | Cases | Python |
|---|---|---|
| `gather/plan.json` | `cases`: 174 (hand cases + seeded) with `targets, inventory, stations, known, prefer, food, starter, kit` in and `tasks, missing, cost, surplus` out; `schedules`: 24 `{groups, deps, order}` | `mclab.gather_plan.plan(...)`, `_schedule`; the counts, chances, margins and costs of the 20 cases with gravel, flint, leather or feathers were worked out again by the Java planner for the 26.4.1 pack, whose chances come from more rolls. `bread` has a plan since December 29: wheat is a source once fields are known (#63); and dirt is taken from grass blocks as well (#65) |
| `gather/helpers.json` | `margin` 36, `food_needed` 42, `pickaxe_for` 7, `harvest_rank` 1270 rows (+ `harvest_rank_unlisted`), `kit` 40, `pick_tool` 60, `hunt` 120 | `margin_for`, `food_needed`, `gather_options.harvest_rank / pick_tool`, `gather_kit.kit_targets`, `hunt_weapon` + `tactic` |
| `gather/candidates.json` | `worlds`: 24 seeded 7x7x7 worlds (`sealed`, `floored`, `buried`, `by_yield`); `ranges`: 60 rows (`near`, `seen`) | `gather_plan._sealed`, `_floored`, `buried_tops`, `_by_yield`, `_near`, `_seen_near` |

Caveats:
- An ore's deepslate twin is written into the `alternatives` of each mining step (December 23, #138); Python looked for the one block only.
- Four `plan` cases are **not** Python's output: `cobble_300_worn`, `house_mid_job`, `diamond_worn` and `seeded_5` hold the Java planner's (it replaces worn tools by another rule; a step's `hold` appears only where it has one).
- The storage pass (`add_storage`) is replaced by a pass-through, so no container steps are recorded and `_chest_first` is never triggered.
- Python's food table has 16 foods, Java's pack 28; the extra Java foods are unreachable in these cases.
- Costs are compensated float sums in Python; compare with a 1e-6 tolerance.

## arena (designs, validator, lobby, slots)

Recorded at commit `8d1704ae` (the last tree with the Python `mclab.arena.plan`, `designs` and `world`). The generator (`generators/gen_arena.py`) imported those modules, so it was deleted with them; `git show cab7dfae:mcb-core/golden/generators/gen_arena.py` has it, and the recorded files below are now the only source of truth. Loaded by `mcb-core/arena` tests (`PlanGoldenTest`, `DesignGoldenTest`, `LobbyStationsTest`, `SlotsTest`).

| File | Content | Python |
|---|---|---|
| `designs.json.gz` | 13 cases: each design (and parametrised variants) as canonical plan JSON (`text`) | `designs.<design>(**params)`, `plan.to_json`, `plan.validate` |
| `validator.json.gz` | 83 plans (good and broken) with the problems the validator reported | `plan.validate`, `plan.to_dict` |
| `helpers.json` | `split_fill` parts under a block limit and `_scatter_points` for seeds | `plan.split_fill`, `designs._scatter_points` |
| `lobby.json` | the lobby: version, origin, slot stride, spawn, stations and descriptions | `designs.lobby`, `world.lobby_stations` |
| `slots.json` | 5 cases of slot choice from a list of arenas | `world.origin_for` |

`lobby_menu.json.gz` was recorded at commit `77ca08d4` from the Python `mclab.arena_lobby_menu` and `arena_lobby.board_rows`: 160 lobby states with the menus, signs, floating board and sidebar they made for each viewer, 4 kit lists and 14 runs of settings drafts. That generator imported those modules too, so it was deleted with them; `git show 99e4edf3:mcb-core/golden/generators/gen_arena_lobby.py` has it. Loaded by the `lobby` tests in `mcb-core/arena`.

`lobby_rules.json.gz` was recorded at commit `5212d635` from the Python `mclab.arena_lobby`: seven written games and sixty random ones, 4,517 steps, each with the answer or refusal, what changed in the state and the matches launched. The generator is deleted with that module; `git show ea39359d:mcb-core/golden/generators/gen_arena_lobby_rules.py` has it. Loaded by `LobbyRulesGoldenTest`.

`custom.json.gz` was recorded at commit `b1dd8e22` from the Python `mclab.arena_designer`: 136 filled-in arena forms with the plan or the refusal each got, and the form's options. Loaded by `CustomArenaTest`. 18 of its 91 plans were ones the validator refuses (dark floor cells, a gallery that saw no pad or spawn); Java mends those and matches the rest exactly.

`loadouts.json` was recorded on December 28 from the Python `mclab.combat_trial.kit`: loadouts by parts, weapon material and armor material, with the items or the refusal of each. That function stays (the lab's combat trials use it), so both sides are held to the file: `LoadoutTest` in Java, `test_the_labs_kits_are_the_lobbys_loadouts` in Python.

Java matches every other recorded case; the `arenas/*.json` files are now generated from the Java designs (`:arena:generateArenaPlans`), not from these goldens.
