# Plan: delete Python navigation (worktree D:\mcb-wt\multi-build, scanned 2026-11-30)

**Status: S1-S6 done (offline); S7 and the live checks are open. Section 7 records what was done.**
Sections 0-6 are the plan as scanned and describe the tree before the deletion.

Tags: [V] read in code or measured by an AST scan; [I] inferred, check before relying on it.
Scan method: `ast.walk` over `src/ scripts/ tests/` for `from mclab.X import ...` / `import mclab.X`
(top-level and lazy). The scan script is `scratchpad/scan.py`, output `scratchpad/scan_out.txt`.
Other agents have uncommitted edits in the tree (jobs_client.py, multi_build*.py, check-goto.py, check-jobs.py,
run-build.py, run_config.py): re-run the scan before each stage.

Java `goto` EXISTS in Python already [V]: `jobs_client.send_goto/wait_goto/goto(bridge, goal, policy=, timeout=)`,
goals `stand_on(*cells)` / `reach(target, purpose, state=, avoid=)`, `walk_policy(materials, break_costs,
protected, keep_shut, max_drop, reserve, tools)`. `goto_done`/`goto_failed` data = `{reason, detail,
outcome:{end, spot, ticks, plans, replans, last_plan, motor_reason, boxed_in, placed[], broken[]}}`;
`GotoError(reason, detail, outcome)`. Failure reasons (nav API.md): unreachable no_spot no_progress stuck
cancelled refused. `scripts/check-goto.py` (new, by another agent) already covers flat_20 steps reach_break
reach_place gap_2 pillar_or_bridge door unreachable crossing. docs/BODY_ACTION_OPS.md has no `goto` section yet.

## 0. The file set

DELETE-ENGINE (16 of the 23 PORT-NAV files, 6,327 lines [V wc]): body_search 435, building_view 46, control_loop 408,
gap_jump 165, native_driver 1244, navigation 577, navigation_goal 156, navigation_segmented 1545, pillar_steps 224,
planner_session 233, planner_values 5, route_types 33, terrain_geometry 23, terrain_placement 64, terrain_steps 871,
water_movement 298. Plus their PORT-WORLD satellites that only the planner uses: planner_map_transport 398,
map_change 65, plan_sets 157 (importers: planner_session, native_driver, navigation_segmented, planner_parity only [V]).
KEEP-but-RELOCATE or trim (7 of the 23): profiles 67, movement_policy 47, collision_geometry 220, grid_cache 90,
interaction_goal 66, follow 62, terrain_transport 196. See section 3.
NOT in this deletion (they die with the Python world memory / build+gather port): awareness, memory_policy, spatial_memory,
pathing_grid, spatial_archive, section_codec, place_graph, observation_worker, terrain_transport, grid_cache,
collision_geometry.standable, interaction_goal, and companion_body's cell-based placement predicates.

## 1. Callers outside the PORT-NAV files [V scan; names are the exact imports]

### 1.1 Companion path
- `companion_body.py` imports: body_search:BOXED_IN_NODES; collision_geometry:standable; control_loop:NATIVE,drive;
  interaction_goal:_segment_hits_box,interacts; movement_policy:HURT_DROP_MAX,MovementPolicy; native_driver:EdgeFailures;
  navigation_segmented:SegmentedController; terrain_steps:TerrainPolicy; lazy planner_session:attach,detach (1599, 1657);
  also navigation_runner:_new_identity, natural (lazy, `companion_world`).
  Nav code in the file [V, sizes from AST]: `_GotoController`(205 lines) `StuckGuard` `dead_end` and `_navigate`, `_hop_toward`,
  `_stand_y`, `_goto_controller`, `plan_ahead`+`_advance/_take/_drop_ahead`, `_close_controller`, `_planner_terrain`,
  `temporary_items`, `still_needed`, `_with_temporaries` = 581 lines. Walk API (rewrite, 270 lines): `walk_far`, `_leg_y`, `walk_to`,
  `walk_to_drop`, `_walk_beside_drop`, `goto_stance`, `_goto_stance`, `_chosen_again`, `go_to`. Stance search (about 400 of 508):
  `stances`, `bridge_stances`, `prop_stances`, `goto_prop_stance`, `_walkable`, `walk_distance`, `_stance_covers`, `_sound`,
  `can_reach_from_tower`, `can_place_with_prop_here`. Optional build hooks (131): `get_down`, `escape_hole`, `pillar_to`,
  `allowing_hurt_drops`, `hurt_drop`, `_place_supply`. Context managers (80): `walk_wall`, `no_placing`, `walking_with_edits`,
  `no_opening_doors`. Policy constants `NATURAL_MOVEMENT`, `DIG_TERRAIN`, `WALK_TERRAIN` (lines 164-207).
  KEEP (they read the Python cell memory, not the walk): `places_from`, `_ray_clear`, `can_place_here`, `sees_placement`,
  `_places_from_here`, `_reaches_scaffold_*`, `_on_scaffold_column`, `_clean_feet`, `_support_cells`, `collect_drops` (uses walk_to).
- `companion_session.py`: follow:FollowTarget,PLAYER,feet_cell,find_player; navigation_runner:_new_identity (320);
  calls `body.walk_to` (1132, 1139, 1644, 1647, 1724), `walk_far` (1146, 1257, 1646), `goto_stance` (1154), `walk_wall` (1643).
- `companion_squad.py` 6x `walk_to`; `companion_attack.py`, `companion_defense.py`: profiles:HOSTILE only.
- `multi_build_session.py` (new, untracked): collision_geometry:standable; navigation_runner:_new_identity; DIG_TERRAIN.
- `multi_build.py` (new): `observation_worker.SUBMIT_WAIT` patch (not nav).

### 1.2 Build / gather runners (call `body.goto_stance` / `walk_to` through the Body protocol, no direct nav import) [V grep]
- `build_runner.py`: goto_stance x20 (231, 557-647, 874, 901, 975, 1067, 1252); optional hooks via getattr: `can_place_here` (396,
  542, 1605, 1626), `goto_prop_stance` (543), `escape_hole` (631), `allowing_hurt_drops` (643), `pillar_to` (664, 1235), `get_down`
  (686), `can_reach_from_tower` (743), `bridge_stances` (914), `plan_ahead` (1406), `walk_distance` (1668, 1837), `no_opening_doors` (2461).
- `gather_runner.py` goto_stance 393, 944, 952, 979, 984, 1197; walk_to 428, 799, 1069; `walk_to_drop`. `site_prep.py` goto_stance 527,
  walk_to x3, walking_with_edits x2, `sees_placement`. `tree_removal.py` goto_stance 429, 465. `gather_dig.py` walk_to x6 (grid_cache:FALLING).
  `gather_strip.py` walk_to; `companion_jobs.py` 456 goto_stance; `progress_watch.py` wraps the walk ops (4 names). `gather_fake.py`
  (FakeBody, 9 test files) implements walk_to/goto_stance over `interacts`+`standable`. `build_order_sim.py` calls its own `stances`.
- `scripts/run-build.py` (collision_geometry:standable), `scripts/run-gather.py`: via CompanionBody only.

### 1.3 Lab flows (src)
- `natural.py` (778): awareness, control_loop:LOCKSTEP,PROFILES,drive; memory_policy; movement_policy:MovementPolicy;
  navigation_goal:GoalController; navigation_runner:_motor_gc_policy,_new_identity,_source_commit; navigation_segmented:SegmentedController;
  spatial_memory; terrain_steps:TerrainPolicy; baritone_client. Importers of natural: cli, companion_body (world snapshot), dashboard_runs,
  dashboard_suites, run_config, run_launch, check-scaffold-challenges (`_wait_terminal`), tests.
- `navigation_runner.py` (383): control_loop:drive; navigation:NavigationController (the scored V8 courses). Importers: baritone_runner, companion_body,
  companion_session, dashboard_runs, multi_build_session, natural, run_launch, check-hill-navigation, check-scaffold-challenges.
- `baritone_runner.py`(164): execution, navigation_runner. `baritone_client.py`(170): importers baritone_runner, cli, dashboard_runs, natural.
- `dashboard_runs.py`: control_loop:PROFILES (293); movement_policy:MovementPolicy; terrain_steps:TerrainPolicy; kinds natural (266-340, 479-516, 800-845),
  courses/baritone (230-239, 710-793), models (796), ops baritone-prepare/launch (733-736), natural_seeds (620-647, keep).
- `run_launch.py`: movement_policy, terrain_steps:TerrainPolicy (185-214), natural.run (410-424), model_execution run/run_tandem (429-432),
  baritone_runner/navigation_runner/episodeproof (446-465), entrant/baritone rules (523-564).
- `run_config.py`: movement_policy, terrain_steps:TerrainPolicy, profiles:apply_profile,load_profile (580-588), awareness, memory_policy,
  companion_body defaults; baritone_parkour/baritone_settings/control_profile/entrants/stall_seconds/cost_profile/flee (98-137, 444-560, 911-971);
  schema `planner.terrain|movement` (877-878, 971). `dashboard_suites.py`: natural family, `course:*:baritone` (299-303, 393), natural-ops/reporting.
- `cli.py`: movement_policy:MovementPolicy; profiles:apply_profile,load_profile; terrain_steps:TerrainPolicy; subcommands `natural run` (185-221, 351-395),
  `baritone` (266-273, 500-508), `models live-smoke` (241-249, 434-463).
- `model_execution.py`: control_loop:drive,record_selector, tactical, tandem. `tandem.py`: only model_execution. `execution.py`: lazy terrain_transport:expand_terrain
  (290); it is also imported BY control_loop/native_driver (reverse direction, fine). `episodeproof.py`, `resetcheck.py`, `qualify.py`: no nav import [V].
- `navigationproof.py` (342): no src/scripts importer, only tests/test_navigationproof.py [V]. `jev_contract.py` (99): only test_survival_profiles [V].
- Offline/analysis in src: `search_caps.py` reads planner_request/plan_route request parts (59-117).

### 1.4 Battery (`scripts/run-battery.py` CHECKS, lines 53-110) and the scripts they run [V]
| check | script | nav use |
|---|---|---|
| wading, wading-trapped | check-companion-wading.py (--trapped) | start_session, `body._cells_now()`, `standable`, `no_placing`, `walk_to(radius .45)`, `movement_policy.allow_swim` |
| vine-escape | check-companion-vine-escape.py | `_cells_now`, `no_placing(60)`, `walk_to(radius .45)` |
| scaffold | check-companion-scaffold.py | WALK_TERRAIN, `no_placing(15)`, `walk_to` radius 0.2/2, asserts `movement_policy.allow_climb`, `terrain_policy.baritone_moves` |
| scaffold-course | check-companion-scaffold-course.py | `_Runner`, `body._navigate(goal, reach=None, radius)`, `no_placing(40/90)`, `walk_to`, `collect_drops` |
| scaffold-challenges | check-scaffold-challenges.py | `body._navigate(...)`, `body.edits_placed`, natural:_wait_terminal, navigation_runner:_new_identity |
| hill-default / hill-water / hill-ladder | check-hill-navigation.py `--variants 2` (+`--kind water --swim` / `--kind ladder --climb`, plus `--collision-shapes --control-profile dev-native-route-v1`) | control_loop:LOCKSTEP,PROFILES,drive; SegmentedController; MovementPolicy; TerrainPolicy; Awareness; MemoryPolicy; SpatialMemory; lab `natural_start development_hill` sessions |
| animals | check-animals.py | NONE (imports only recorder, run_launch.script_run) [V] |
| natural-ops | check-natural-ops.py | start_session, `goto_stance(feet+6, 2.0)` at line 60 (the rest are body ops) |
| site-fill | check-site-fill.py | start_session, build_plan, site_prep fill sweep (goto_stance/walking_with_edits inside site_prep) |
| iron-xray/iron-mine/iron-raw | run-gather.py | CompanionBody walk (gather) |
| small-house | run-build.py --supply | CompanionBody walk (build) |
Other check scripts: check-spatial-navigation.py (control_loop:drive, navigation_segmented, spatial_memory); check-natural-reporting.py (execution only, not nav);
check-containers/crafting/placement/animals: no nav; live_common: none. `qualification_battery.py` FAST_EXCLUDE has no nav.

### 1.5 Analysis scripts
`analysis/planner_parity.py` (body_search:edit_payload; movement_policy; terrain_steps:TerrainPolicy; terrain_transport:expand_terrain; plan_sets; spatial_memory; awareness)
replays one recorded Python plan request through Java: needs the uploaded map; cannot work on Java-planned runs. `benchmark-section-merge.py`
(terrain_transport) and `bench-pathing-grid.py` (spatial_memory) belong to the world-memory wave. `analysis/planner_trace.py`, `time_budget.py` read
`navigation_tick` (emitted only by navigation_segmented [V]); `timeline.py` (8 hits: navigation_tick, route_prefetch_*), `idle_gaps.py` (names
`native_route_finished`, `plan_accepted`: Java emits both [V API.md]; `route_prefetch_*`, `planner_request` just stop appearing),
`classify-natural-attempts.py`, `summarize-natural-comparison.py`, `summarize-navigation-performance.py` (natural cohorts).
Skills that cite them: `.claude/skills/mcb-planner-ab` (planner_parity), `mcb-log-query` (planner_parity, search_caps), `mcb-qualify` (path map).

### 1.6 Tests that import PORT-NAV modules (38 files [V scan]); sizes in section 4.

## 2. Verdict per lab flow and check

Dates: `D:\mcb\results` stamps. The last full Q2 fast set ran 2026-11-20 (`results/battery/qual-fa8402e`: wading, wading-trapped, vine-escape,
scaffold, animals, natural-ops, site-fill PASS; hill-* FAIL only on "Rebuild/install the current server mod first"). Folders `hills/ wading/ scaffolding/
site-fill/ spatial/ execution/ qualification/` carry stamps 2026-11-28 16:03-16:21 (one qual pass [I]).

### 2.1 Battery checks
All checks keep their names. Reply fields are from `outcome` unless noted.
| check | proves | verdict and how |
|---|---|---|
| hill-default (walk, cut, place x2 variants) | goal reached over a 3-4 high hill; cut hill breaks >=1 block, place hill adds >=1 and kit blocks spent == placed; no edits on walk | REWRITE as cases in `scripts/check-goto.py` (`hill_walk`, `hill_cut`, `hill_place`) on the flat lab world via `kit`, `jobs_client.goto(stand_on(goal), policy=walk_policy(materials=..., break_costs=...))`. Needs `outcome.placed`, `outcome.broken` (len), `outcome.end`, `ticks`; inventory delta from `/state`. Battery entry becomes `check-goto.py --only hill_walk hill_cut hill_place`; drop HILL flags. Drop kinds slab/stairs/prefetch/drop/bridge/staircase/pillar/gap (covered by check-goto `steps`, `gap_2`, `pillar_or_bridge`, Java unit tests [I]) |
| hill-water | swims a pool, air recovered, no edits | REWRITE `hill_water`: `outcome.reason == ""`, `end` on far shore, `placed == [] and broken == []`; air from `/state` samples (Python `air_recoveries_completed` counter is gone); `reflex_retreat` event count optional. kit must place water [I] |
| hill-ladder | climbs a 4-5 high ladder, no edits | REWRITE `hill_ladder`: same fields; the climb flag is not a goto field (abilities always on) |
| wading, wading-trapped | shallow-water walk and bank exit; the "trapped" case leaves a tall-seagrass column | KEEP script, rewrite its walk calls: `walk_to` now rides Java goto through `CompanionBody` (stage S1); delete the asserts on `movement_policy`; pick waypoints with `jobs_client.region_dump` instead of `body._cells_now()` (the latter still exists until the world-memory wave). Needs `reason`, `end`; "no edits" = empty `placed`/`broken` |
| vine-escape | out of a 2-deep pond up a free-hanging vine | same as wading; `no_placing(60)` maps to `walk_policy()` (no materials) |
| scaffold | climbs a scaffolding column to a platform (radius .2), descends, off-centre radius-2 arrival | REWRITE calls to `walk_to` (Java); platform case: `outcome.end` within .2 of cell centre and `on_ground` from `/state`; the "radius 2 boundary" sub-case (Python rounding rule) is DELETED: Java arrival is decided by the navigator. Remove asserts on `movement_policy.allow_climb` / `terrain_policy.baritone_moves`. Needs Java to climb scaffolding with `materials=[]` (existing blocks, no placing) |
| natural-ops | the kit op and every body op inside a natural world session | KEEP; line 60 `goto_stance(feet+6, 2.0)` runs via S1 (`reach` goal or stand_on); needs only `ok/reason`. `natural_world()` moves to natural_world.py (S3) |
| animals | attack_entity/use_entity/eat ops | KEEP unchanged: no nav. It only imports `run_launch.script_run`, which must keep importing after S3/S5 |
| site-fill | pond fill sweep by site_prep, lab restored | KEEP; site_prep calls `body.goto_stance(cell, 3.0)` and `walking_with_edits`; S1 maps `walking_with_edits` to a policy with materials + `protected`. Needs `outcome.placed` (the fill counts come from the world via `body.world`, not the reply). Check last ran PASS Nov 20 |
| scaffold-course (Q3) | scaffolding course using the builder `_Runner` + walks | REWRITE `_navigate(goal, reach=None, radius)` to `walk_to`; `_Runner` remains until the build port. Not in the fast subset |
| scaffold-challenges (Q3, 40 min) | seven courses for bot or a named person | REWRITE: `body._navigate` -> `walk_to`; `body.edits_placed` -> `outcome.placed` count kept by the S1 wrapper; `natural._wait_terminal`/`_new_identity` -> relocated (S3) |
| iron-*, small-house (Q3) | gather / build | unchanged scripts; ride S1 |
| search-cap verdict (every RESULT line) | no plan stops at node cap within 64 blocks | REWRITE `search_caps.cap_hits`: Java `plan_accepted` already carries `start, goal, node_limit, edits` [V API.md], so drop the planner_request/plan_route part reassembly (lines 61-97): about -35 lines, `tests/test_search_caps.py` edits. Whether `edits` keys equal EDIT_KEYS is [I] |
| standstill (idle_gaps) | 5 s stall rule | KEEP; verify event list after Java events (section 6) |

### 2.2 Lab flows
| flow | proves | last used | verdict |
|---|---|---|---|
| `natural` family: `mclab natural run`, dashboard natural kind, `natural.run` (entrants v8_goal, segmented_goal, baritone; calm/mobs; seeds+routes) | paired route time and completion vs Baritone over a frozen route set | `results/natural` last attempt 2026-11-07, seeds smoke Oct 31; `fresh_natural_comparison` in SPRINT_ACCEPTANCE is still `pending` since Oct 27 | DELETE `run`, `attempt`, `_controller`, `probe`, `ruggedness`, `pick_routes`; KEEP the world lifecycle (`natural_world`, `_restore`, `_start`, `_stop`, `_wait_state`, `_set_properties`, `_level`, `SNAPSHOTS`, `restore_lab`, `_server_view_distance`, about 125 lines) in `natural_world.py` (used by companion_world and natural_seeds). Nothing lost: Python entrants die; owner decision D1 |
| Baritone comparison (`baritone_runner`, `baritone_client`, `mclab baritone`, dashboard baritone-prepare/launch, `course:*:baritone`, `--baritone-parkour`) | Baritone reference client baseline | `results/baritone` last Oct 26; Phase 7 frozen comparison already done (docs/NAVIGATION_DIRECTION: MCB 90/90 within 1.09x) | DELETE (decision D1) |
| `courses` execute (scored V8 course attempts with `navigation.NavigationController`) | frozen legacy scored navigation | `results/navigation` last 2026-11-12 | DELETE `execute/_run/_new_controller/_motor_gc_policy/_validate` (decision D2). KEEP `_reset`, `_verify_reset`, `_restore_initial`, `qualify_resets`, `_source_commit` (reset qualification, no nav) and move `_new_identity` into `execution.py` as `new_identity` (it uses `PolicyMapRecorder`) |
| `courses` reset / episodes ops, `episodeproof`, `resetcheck`, `execution-check`, `body qualify` (Q4 gate) | lab reset, episode ledger, C1 controller gates | stamps Nov 28 | KEEP, no nav import [V]; only `execution.policy_state` still lazily imports `terrain_transport.expand_terrain` (stays, world-memory wave) |
| `navigationproof.py` | audits navigation evidence | no src/scripts importer [V] | DELETE with its test (342+342) |
| `natural_comparison.py`, `navigation_metrics.py`, `summarize-natural-comparison.py`, `summarize-navigation-performance.py`, `classify-natural-attempts.py` | aggregate natural cohorts | with natural | DELETE |
| `models` family: `model_execution.py`, `tandem.py`, `mclab models live-smoke`, dashboard models kind | bounded LLM tactical (C1) smoke and optional tandem | `results/model_execution` last 2026-10-26; docs: "no real two-model Minecraft run" (IMPLEMENTED.md:61) | DELETE (decision D3); control_loop's only non-nav user. Keep `models probe` (backends), `tactical.py`, `screening`, `experiments` |
| tandem, supervisor | tandem in D3. `supervisor.py` (306): no nav import [V] | n/a | KEEP supervisor |
| dashboard_runs sessions (natural, courses, models, baritone ops) | UI wiring for the above | n/a | DELETE the nav kinds with the flows; KEEP `natural_seeds`, `natural_seed` (gather/build in natural worlds), run catalog rows for gather/build/battery/companion. UI (`ui/src/model.ts`, `kits.ts`, forms tests mention baritone/natural/courses [V grep -l]) needs matching edits; run `npm --prefix ui run typecheck` |
| `run_config` planner knobs (terrain/movement policies, control_profile, entrants, baritone_*, cost_profile, flee, stall_seconds, view_distance for natural) | per-run navigation switches | n/a | DELETE the nav ones (decision D4); schema version bump, update `config/presets`, `config/stepc/*.json` (13 files), `config/profiles` |
| `check-hill-navigation.py` (475), `check-spatial-navigation.py` (120), `development_checks.py` (183), `control_runtime.py` (30) | Python-driver hill/durable-map proofs | last full pass Nov 28 stamps; spatial Nov 28 | hill: REWRITE as above then DELETE script; spatial: DELETE (the durable Python map is not the Java design; arch.md "no uploaded planner map"); development_checks/control_runtime: DELETE (only check-hill uses them) |
| `check-natural-reporting.py` | single lethal hit reporting (execution only) | stamps Nov 11 | KEEP (not nav) |

## 3. Non-navigation things inside PORT-NAV files that kept code uses
| name | home | users | move to |
|---|---|---|---|
| `HOSTILE` (mob id set) | profiles.py:17 | companion_attack, companion_defense, tests/test_companion_combat | `companion_combat.py` [I: pure module both import chains reach] |
| cost profiles `PROFILES, GOAL_KINDS, load_profile, apply_profile, threats` + `config/profiles/*.json` | profiles.py | cli natural, run_config 580-588 (`cost_profile`, `flee`), jev_contract (dead), test_survival_profiles | delete (they tune the Python planner), with D4 |
| `EXCAVATABLE` (and FALLING already in grid_cache) | terrain_steps.py:12 | pathing_grid, tests | `grid_cache.py` |
| `empty`, `full_cube` | navigation.py | pathing_grid | `grid_cache.py` |
| `standable` + `_surfaces`, `surfaces`, `_cell_heights`, EPS | collision_geometry.py | companion_body, multi_build_session, run-build.py, gather_fake, check-companion-wading, pathing_grid(HAZARDS via grid_cache) | stay in `collision_geometry.py`, trim 220 -> about 100: drop safe_cell, wadeable, flat_floor, scaffold_floor, edit_stance, clear_column, clear_body, step_clear (only tests use them [V scan]) |
| `interacts`, `_segment_hits_box` | interaction_goal.py | companion_body predicates, gather_fake, place_sight | stay; rename `_segment_hits_box` public in the same stage (it is imported across modules) |
| `FollowTarget, PLAYER, feet_cell, find_player, player_stance, RETARGET_BLOCKS` | follow.py | companion_session, test_follow, test_companion_attack_job | stay (retargeting a player goal; ports with the follow job) |
| `NATURAL_MOVEMENT`, `DIG_TERRAIN`, `WALK_TERRAIN`, `HURT_DROP_MAX` | companion_body.py / movement_policy.py | run_config defaults, multi_build_session, 4 check scripts | replaced by `body_walk.DEFAULT_POLICY` (a `walk_policy` dict); `HURT_DROP_MAX` becomes a companion_body constant |
| `MovementPolicy` (payload, from_payload) | movement_policy.py | run_config, run_launch, dashboard_runs, cli, natural, companion_body | delete with D4; its only live field `max_drop` becomes a `walk_policy(max_drop=)` option on the run config |
| `TerrainPolicy` and `Inventory, hotbar, building_supply, pick_tool, tool_speed` | terrain_steps.py | run_config schema, dashboard profiles, run_launch, cli, companion_body, 6 scripts, tests (gather_dig test uses Inventory/hotbar) | delete with D4; gather_dig test switches to plain inventory rows [I] |
| terrain encodings `expand_terrain`, `NATIVE_SAMPLE_LIMIT` | terrain_transport.py | execution.policy_state (C1 gate), observation_worker, test_awareness_sections, benchmark-section-merge | stay until the awareness/spatial-memory wave; fix test_terrain_transport (imports navigation_segmented) |
| `_new_identity` | navigation_runner.py:75 | companion_body, companion_session, multi_build_session, natural, check-scaffold-challenges | `execution.py` as `new_identity` |
| `_wait_terminal`, world lifecycle | natural.py | check-scaffold-challenges, companion_body, dashboard_runs | `natural_world.py` (`wait_terminal` too) |
| `BOXED_IN_NODES`, `dead_end` | body_search / companion_body | companion_body only | delete: `outcome.boxed_in` replaces it |
| bridge `planner_map_coordinator`, `planner_map_epoch` | bridge.py 378, 507 | planner_session | delete in S6; `BODY_OPS` entries follow_route, follow_step, follow_gap, plan_route, planner_map, planner_request, route_policy, cancel_route (bridge.py 42-51) go when the Java ops go |

## 4. Stages (each green on `pytest -q` and `ruff check`; live gates are run by the orchestrator)

S0 gate (no code): Java goto and `check-goto.py` PASS live; `build-mod`, `mod-install`, requalify. Needed before S1 is merged.
Policy translation to define in S1 and confirm with the Java owner [I]: `_planner_terrain`/`_with_temporaries` -> `walk_policy(materials=
temporary_items order, protected=protected cells minus `build_air`, break_costs={cell: BUILD_BREAK_COST} for the "costly" cells, keep_shut=no_opening_doors
cells, max_drop, reserve=still_needed, tools=inventory tools)`. `scaffold_only` has no field in `walk_policy`: needs `materials=[scaffolding]`
to mean "only scaffolding" in Java. `radius` has no field: arrival is the cell; `precise_stance` radius 0.2 is dropped.

**S1 Companion walk on Java (REWRITE).** New `src/mclab/body_walk.py` (about 190 lines): `walk(bridge, goal, policy, wall)` -> bool, maps `GotoError`
to False and records `last_outcome`, `edits_placed/edits_broken`, `boxed_in`; builds `walk_policy` from the body; `walk_wall`, `no_placing`
(policy without materials), `walking_with_edits`, `no_opening_doors` (keep_shut). Edit `companion_body.py`: `walk_to`, `walk_far` (becomes `walk_to`: Java plans to
the loaded edge, no legs, `_leg_y` goes), `goto_stance` (`reach` goal with `purpose` break|place|use, `avoid`; `placing_state` -> `state`), `walk_to_drop`, `go_to`.
Delete in the same stage from companion_body: group A (581), old walk API bodies, stance search (about 400), optional hooks `plan_ahead`, `walk_distance`,
`bridge_stances`, `goto_prop_stance`, `can_reach_from_tower`, `can_place_with_prop_here`, `get_down`, `escape_hole`, `pillar_to`, `allowing_hurt_drops`
(Java policy pillars/bridges/descends itself), constants, and the imports of body_search, control_loop, native_driver, navigation_segmented, planner_session,
terrain_steps, movement_policy. Edit the getattr callers: `build_runner.py` (396-1837 hooks above, about -120 lines), `site_prep.py`, `progress_watch.py`,
`gather_runner.py`, `build_order_sim.py` (its own `stances` copy: keep, it is an offline sim). `gather_fake.FakeBody` keeps `walk_to/goto_stance`.
Tests: new `tests/test_body_walk.py` (about 250, fake bridge as in test_jobs_client); remove nav tests in test_companion_body (about -1,100 of its 1,199
nav-matching lines [I]), test_companion_session (-150 walk_far legs), test_build_runner (-300 hook tests), test_site_prep (-60), test_waypoints (-40),
test_progress_watch (-20), test_companion_attack_job / test_companion_squad (adapt fakes, about -40). Check: `pytest -q`, `ruff check`, `check-goto.py`, Q2 fast subset live.

**S2 Checks and analysis on Java (REWRITE).** `scripts/check-goto.py` += `hill_walk, hill_cut, hill_place, hill_water, hill_ladder` (about +150) and an `--only` flag;
`run-battery.py` hill entries repointed (drop HILL flags); edit check-companion-{wading,vine-escape,scaffold,scaffold-course}.py and check-scaffold-challenges.py
(section 2.1); `search_caps.py` simplified; `tests/test_search_caps.py`, `tests/test_qualification_battery.py` (if it lists names [I]) updated; skills `mcb-qualify`
(path map), `mcb-log-query`, `mcb-planner-ab` (planner_parity replaced by Java sim/golden replay text). Check: pytest, ruff, `run-battery.py --only hill-default hill-water
hill-ladder wading wading-trapped scaffold natural-ops animals site-fill` live.

**S3 Relocations (prep, no behaviour change).** HOSTILE -> companion_combat; EXCAVATABLE, empty, full_cube -> grid_cache (pathing_grid import fix);
natural world lifecycle -> `natural_world.py` (companion_body, dashboard_runs, check-scaffold-challenges, tests import it); `_new_identity` -> `execution.new_identity`;
collision_geometry trimmed; test_collision_geometry trimmed (-100), test_survival_profiles split (HOSTILE test stays, profile tests go -60). Check: pytest, ruff.

**S4 Delete superseded lab flows (needs D1-D3).** Delete src: natural.py remainder (-650 net of the 125 moved), baritone_runner, baritone_client, natural_comparison,
navigation_metrics, navigationproof, model_execution, tandem, jev_contract, development_checks, control_runtime, navigation_runner execute path (-270).
Edit src: cli (-140: natural, baritone, models live-smoke), dashboard_runs (-250), run_launch (-120), run_config (-200: baritone, natural entrants, control_profile),
dashboard_suites (-60). Scripts: check-hill-navigation, check-spatial-navigation, classify-natural-attempts, summarize-natural-comparison,
summarize-navigation-performance, analysis/planner_parity, planner_trace, time_budget (trim timeline). `ui/`: edit model.ts, kits.ts and tests; `npm --prefix ui run typecheck`
and `test`. Tests: delete test_natural, test_natural_comparison, test_navigation_metrics, test_navigationproof, test_model_execution, test_tandem, test_baritone_client,
test_development_checks, test_control_runtime; trim test_navigation_runner (-245), test_dashboard (-150), test_run_launch (-120), test_run_config (-60), test_dashboard_suites (-30),
test_awareness (-25, GoalController test). Check: pytest, ruff, `mclab run --help`, `mclab qual --list`.

**S5 Slim the run-config planner section (needs D4).** Remove `planner.terrain`/`planner.movement`, `MovementPolicy`/`TerrainPolicy` use from run_config (-150), dashboard_runs
profile types (-60), run_launch (-40), movement_policy.py (-47), config/stepc/*.json and config/profiles; add `walk` (`max_drop`) if kept. Tests: test_run_config -80,
test_dashboard -60, test_run_launch -40, test_movement_policy -113, test_companion_jobs (TerrainPolicy at 674). Check: pytest, ruff, UI typecheck.

**S6 Delete the engine.** Files: the 16 in section 0 + planner_map_transport, map_change, plan_sets + profiles.py (remaining 12 lines are gone after S3/S4). Edit `bridge.py` (planner_map_coordinator, epoch; -15).
Tests deleted: test_body_search 427, building_view 16, control_loop 386, control_loop_ready 51, gap_jump 153, native_driver 2030, navigation 472, pillar_steps 253, plan_sets 332,
planner_core 91, planner_moves 102, planner_session 172, precise_arrival 347, production_planner_integration 333, planner_map_transport 453, scaffold_step_recheck 124,
staircase_steps 135, terrain_steps 314, water_movement 296, bridge_steps 81. Edit: test_scaffold_course (-60), test_terrain_transport (-30), test_pathing_grid (imports),
test_companion_jobs. Check: `rg "native_driver|control_loop|navigation_segmented|terrain_steps|planner_session"` returns nothing in src/scripts/tests; pytest; ruff; Q2 fast live.

S7 (outside Python, tracked here): delete the Java ops and code that only Python used: follow_route, follow_step, follow_gap, plan_route, planner_request, planner_map*, route_policy and
their BodyRuntime paths; update BODY_ACTION_OPS.md (add `goto`, remove the dead ops), ARCHITECTURE_CONTRACTS.md, ROADMAP.md, IMPLEMENTED.md, DECISIONS.md. Requalify (mod change).

## 5. Line counts (Python removed; new lines in parentheses; [I] for edit estimates)
| stage | src | scripts | tests |
|---|---:|---:|---:|
| S1 | -1,470 (+190 body_walk, +120 edits) | 0 | -1,730 (+250 test_body_walk, +80) |
| S2 | -35 | -30 (+180) | -30 (+10) |
| S3 | -165 (+125 natural_world is moved, not new) | 0 | -160 |
| S4 | -3,567 | -1,160 | -2,413 |
| S5 | -257 | 0 | -293 |
| S6 | -6,962 | 0 | -6,683 |
| total removed | about -12,450 | about -1,190 | about -11,300 |
| total added | about +435 | about +180 | about +340 |
| net | about -12,000 | about -1,000 | about -11,000 |
Whole-file figures are `wc -l` [V]; partial-file figures are estimates [I]. Roadmap cross-check: PORT-NAV 7,075 lines and 11,336 test lines in py_inventory.md.

## 6. Decisions for the owner
- D1 Baritone and natural comparison (natural.run, baritone_*, natural_comparison, navigation_metrics, `mclab natural/baritone`, dashboard ops, `course:*:baritone`, 3 summarize scripts, about 2,000 src+script lines plus tests).
  Recommend DELETE. Evidence: last Baritone run 2026-10-26, last natural attempt 2026-11-07; Phase 7 comparison already frozen (MCB 90/90, 1.09x; NAVIGATION_DIRECTION);
  Baritone needs a Prism client install; `fresh_natural_comparison` pending since Oct 27 with no work. If wanted later, a Java-goto natural run is about 120 lines over `natural_start`+`goto`.
- D2 Scored legacy courses with the Python V8 controller (`navigation.py`, `navigation_runner.execute`). Recommend DELETE: last run 2026-11-12, replaced by Java nav; keep reset/episode qualification. Needs your OK because
  `SPRINT_ACCEPTANCE.json` lists them as acceptance evidence; mark those entries historical.
- D3 Model/tandem experiments (`model_execution`, `tandem`, `models live-smoke`). Recommend DELETE: last run 2026-10-26, no two-model run exists, and it is the only other user of `control_loop`. The alternative is to
  keep a 60-line `drive` for it; not recommended.
- D4 Per-run planner knobs in run config (terrain/movement/cost profile/control profile). Recommend DELETE: arch.md says abilities are always on and per-task switches are not ported; Java reads only `max_drop`,
  materials, protected, keep_shut, break_costs. Costs a run-config schema bump and UI edits (S5).
- D5 `check-spatial-navigation` and the durable Python map benchmarks (bench-pathing-grid, benchmark-section-merge). Recommend DELETE with the world-memory wave, not now; S4 removes only check-spatial.
- D6 Whether `follow.py`, `interaction_goal.py`, `collision_geometry.standable` stay as is until the build/gather port (recommended) or move into `companion_body` now.
- D7 Java gaps S1 depends on (confirm before S1): scaffolding-only material list; `goto` inside `natural_start` sessions and companion episodes; no `radius` field on goals; `plan_accepted.edits` key names.

Owner decisions (Nov 30): D1-D4 DELETE; D5 DELETE the three scripts now, the world-memory modules stay; D6 leave as they are.

## 7. What was done

Branch `t3/delete-python-navigation-engine`. Line counts are `git diff --shortstat` per stage (insertions, deletions).

| Stage | Commit | src | scripts | tests | other |
|---|---|---|---|---|---|
| S3 | 7214078 | +223 -106 | +7 -7 | +226 -32 | |
| S4 | 2145cf6 | +195 -4374 | +2 -1608 | +282 -2729 | ui +7 -27, client-bridge -713, config +2 -197 |
| S5 | f667555 | +73 -182 | +11 -68 | +115 -107 | config -9 |
| S6 | 1845038 | +74 -7249 | +2 -2 | +78 -6996 | config -184, docs +4 -4 |

- **S1, S2** were done before this branch. Leftovers finished here: the "radius_boundary" sub-case of
  `check-companion-scaffold.py` is gone, and no check script passes `WALK_TERRAIN` or a `terrain_policy`.
- **S3 moved:** world lookup and sites -> `natural_world.py`; `new_identity` -> `execution.py`; `HOSTILE` -> `companion_combat.py`;
  `EXCAVATABLE`, `empty`, `full_cube` -> `grid_cache.py`; `segment_hits_box` is public in `interaction_goal.py`.
- **S4** deleted the natural, Baritone, scored V8 course, model/tandem, control-profile and development-check flows, their dashboard
  kinds, CLI commands and UI fields, `client-bridge/`, `config/weights`, `config/baselines.lock.json` and the analysis scripts that
  only read their logs. `speed_class` moved from `time_budget.py` to `run_digest.py`. Course jobs run C1; C2-C5 only reset.
  `SPRINT_ACCEPTANCE.json` keeps its entries, marked historical (`status_when_retired`).
- **S5** run config schema 2: `planner` holds only `memory`; a layer of another schema version is refused. `--no-climb`,
  `start_session(dig, movement_policy, terrain_policy)` and `config/presets/conservative.json` are gone. `max_drop` and
  `protected_positions` are out of the run config: nothing read them. `CompanionBody.protected_positions` and `doors_shut`
  replace the terrain policy object.
- **S6** deleted the engine (21 modules, 21 test files), `config/profiles/`, the terrain and movement files of `config/stepc/`, and what it orphaned:
  `planner_map_epoch`/coordinator in `bridge.py`, `grid_cache.classify` and `CLIMBABLE`, `flat_floor`/`scaffold_floor`/`edit_stance`/
  `step_clear` in `collision_geometry.py`, `body.follow`, `client.show_path`. Tests of kept behaviour that imported deleted helpers were rewritten.

Kept on purpose:
- `follow.py` (`FollowTarget.update`, `RETARGET_BLOCKS`, `player_stance` have no src caller left), `interaction_goal.py`,
  `collision_geometry.standable` with its memo branches (D6).
- The world memory (`spatial_memory`, `pathing_grid`, `grid_cache`, `observation_worker`, `terrain_transport`, `place_graph`).
  `ObservationWorker` has no caller in src; `multi_build.py` still patches `observation_worker.SUBMIT_WAIT`.
- bridge.py `BODY_OPS` names: the Java ops still exist (S7).

Lost with the engine: the red planned-route marker (`natural_path`) is not drawn any more; the green stance and yellow block markers are.

For S7: `follow_route`, `follow_step`, `follow_gap`, `plan_route`, `cancel_plan`, `planner_map`, `planner_request` and `route_policy` have no
Python sender (names appear only in bridge.py `BODY_OPS`, the bridge routing test and readers of old logs); lab ops `natural_path` and
`natural_probe` have no Python sender either. `cancel_route` is NOT deletable: `body_walk.py` and `companion_session.py` send it.
`routePlannerParity` and `RoutePlannerParity.java`, which read exports that only the deleted `planner_parity.py` wrote, are deleted (Nov 30).
