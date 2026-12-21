# Python inventory (src/mclab, scripts, tests) - D:\mcb-wt\multi-build

Verified = static AST import scan (top-level and lazy imports). Categories are judgement from docstring + importers; those marked (inferred) in the notes are less certain. Dynamic imports/`python -m` are not seen by the scan.

Gather, Dec 2, 2026 (the line counts and importer counts below are the older scan's): the `gather_*` modules and
`knowledge.py` are still all imported, by the build path (`companion_jobs.build_job`, `run-build.py`), the companion's
container memory and `item_stack` users; see [gather_port_spec.md](gather_port_spec.md) section 8.

## 1. src/mclab files

| path | lines | role (module docstring line 1) | category | importers src/scripts/tests |
|---|---:|---|---|---|
| mclab/__init__.py | 1 | Minecraft AI laboratory. No provider or server starts on import. | KEEP-LAB | 0/0/0 |
| mclab/arena/__init__.py | 1 | Combat arena plans: block plans, generators for four designs, and previews. | KEEP-LAB | 0/0/0 |
| mclab/arena/client.py | 895 | Arena runtime, Python side: plans, wave presets and a standalone bridge client. | KEEP-LAB | 6/1/7 |
| mclab/arena/designs.py | 1080 | Generators for the four combat arenas, built from small reusable helpers. | KEEP-LAB | 4/0/5 |
| mclab/arena/plan.py | 841 | Arena plans: block fills plus markers, voxelised in memory and validated. | KEEP-LAB | 7/0/4 |
| mclab/arena/preview.py | 208 | Dependency-free PNG previews of an arena plan: a top-down floor map and a side section. | KEEP-LAB | 1/0/1 |
| mclab/arena/world.py | 228 | The arena server's world: a void with a floating lobby at spawn and arenas in slots beside it. | KEEP-LAB | 2/1/6 |
| mclab/arena_arms.py | 156 | The arms of a team-play experiment, compared (docs/TEAM_COORDINATION.md section 10). | KEEP-LAB | 0/0/1 |
| mclab/arena_cli.py | 239 | ``mcplay arena``: write arena plans, then build, start, stop, inspect and remove | KEEP-LAB | 1/0/2 |
| mclab/arena_hunt.py | 1297 | Arena matches, measured (scripts/arena-hunt.py): dress everyone, start the match, | KEEP-LAB | 2/1/3 |
| mclab/arena_kits.py | 1854 | Persistent, survival-legal arena kit library, validator, scorer, and resolver. | KEEP-LAB | 2/0/4 |
| mclab/arena_lobby.py | deleted | Moved to `core.arena.lobby.Lobby` (arena slice 5); `arena_lobby_link.py`, `arena_lobby_match.py` and `arena_lobby_api.py` are what is left. | PORTED | |
| mclab/arena_lobby_menu.py | 1756 | What the arena lobby's players see: the game menu, the signs and the floating board. | DELETED (Dec 20, arena slice 4: `core.arena.lobby`) | 3/0/1 |
| mclab/arena_roles.py | 128 | Squad roles for an arena match and the kits that go with them. -- squad role/kit mapping; arena_kits supplies kits (inferred PORT-COMBAT) | PORT-COMBAT | 1/1/1 |
| mclab/arena_roster.py | 294 | The saved arena roster: player names the arena wizard offers, so nobody has to | KEEP-LAB | 1/0/3 |
| mclab/arena_scenarios.py | 1306 | Named, versioned arena scenarios, side-swapping, series expansion, and comparison. | KEEP-LAB | 1/0/2 |
| mclab/awareness.py | 154 | Versioned development sensors; legacy scored profiles remain unchanged. | PORT-WORLD | 10/4/8 |
| mclab/backends.py | 422 | Versioned Choice backends with bounded admission and caller deadlines. | KEEP-LLM | 6/0/5 |
| mclab/baritone_client.py | 170 | Baritone reference client: Prism instance setup, launch and loopback bridge calls. | KEEP-LAB | 4/0/1 |
| mclab/baritone_runner.py | 164 | Server-scored Baritone reference attempts on the navigation courses. | KEEP-LAB | 2/0/2 |
| mclab/body_search.py | 435 | Search run by the body's compiled planner core (ROADMAP item 8, stages D and E). | PORT-NAV | 4/1/5 |
| mclab/bootstrap.py | 152 | Checksum-locked, project-local runtime installation. | KEEP-LAB | 16/7/3 |
| mclab/bridge.py | 556 | Authenticated transport to the two server mods; never records its token. | KEEP-API | 9/1/7 |
| mclab/build_checkpoint.py | 298 | Checkpoints of a build in progress, to fast-forward a test to a known point. | KEEP-LAB | 4/1/3 |
| mclab/build_debug.py | 79 | Operator-only build comparison and failure walkthrough artifacts. | KEEP-LAB | 0/1/1 |
| mclab/build_order_sim.py | 464 | Offline build-order measurement: ``build_plan.next_actions`` driven over a template | KEEP-LAB | 0/0/1 |
| mclab/build_plan.py | 1594 | Schematic builder planning (milestone M2): pure logic, no I/O. | PORT-BUILD | 10/3/10 |
| mclab/build_runner.py | 2546 | Execution loop for the schematic builder (milestone M2). | PORT-BUILD | 9/2/15 |
| mclab/build_stats.py | 385 | Stats for one house-building run (results/companion/<run>/), for the dashboard. | KEEP-LAB | 3/1/1 |
| mclab/build_view.py | 297 | A view of a live build, for a watcher: the template's layers drawn from the run's | KEEP-LAB | 0/0/1 |
| mclab/building_view.py | 46 | Apply route-local door and vine permissions to observed geometry. | PORT-NAV | 1/0/1 |
| mclab/cli.py | 568 | The same command surface is used in PowerShell and VS Code tasks. | KEEP-LAB | 1/0/6 |
| mclab/collision_geometry.py | 220 | Development slab/stair geometry; unknown cells never provide clearance. | PORT-NAV | 8/2/3 |
| mclab/combat_trial.py | 732 | Combat trials: one weapon against one mob on the play server, measured. | KEEP-LAB | 2/2/3 |
| mclab/companion_api.py | 626 | Loopback control API for the companion host, and its client. | KEEP-API | 5/2/6 |
| mclab/companion_attack.py | 552 | An owner-commanded attack: which entity is the target, and what ends the job. | PORT-COMBAT | 1/0/2 |
| mclab/companion_body.py | 3036 | Real body adapter for the companion executors (gather and build), over ``Bridge``. -- nav goto_stance/walk_far + gather/chest/craft + build body ops in one 3k adapter | MIXED | 2/9/7 |
| mclab/companion_burrow.py | 187 | Burrow: hide from mobs in a sealed hole (COMPANION_DEFENSE_PLAN section 4). | PORT-COMBAT | 1/0/1 |
| mclab/companion_combat.py | 490 | Combat technique: which tactic and weapon for which target (pure). | PORT-COMBAT | 6/0/3 |
| mclab/companion_consumables.py | 685 | Food and potions: what the bot carries to heal, buff and throw, and the one use | PORT-GATHER | 2/0/2 |
| mclab/companion_coordinator.py | 896 | Built-in LLM Team Coordinator: adaptive, team-isolated tactics and bot comms. | KEEP-LLM | 1/0/2 |
| mclab/companion_defense.py | 297 | Auto-defence: what the companion does about hostile mobs (pure decisions). | PORT-COMBAT | 3/0/4 |
| mclab/companion_fleet.py | 906 | Several companions on one server: a ``Fleet`` of per-bot ``Member`` units. | PORT-JOB | 1/0/4 |
| mclab/companion_gear.py | 38 | What the bot wears: armor and a shield it carries are put on (the mod's ``wear`` | PORT-GATHER | 1/0/1 |
| mclab/companion_host.py | 1299 | The companion host: one long-lived process per play instance that owns one bot. -- control-API server and process lifecycle (KEEP-API/LAB) + job dispatch/queueing (PORT-JOB) | MIXED | 1/0/4 |
| mclab/companion_ingress.py | 506 | The play instance's chat and /mcb input: body-bridge events -> host calls. | KEEP-API | 1/0/3 |
| mclab/companion_intents.py | 618 | The companion's intents: one validated contract for MCP, chat, /mcb and the API. | KEEP-API | 8/0/13 |
| mclab/companion_jobs.py | 953 | End-to-end "build this" job (M5 glue): gather what is missing, then build. | PORT-JOB | 3/4/17 |
| mclab/companion_names.py | 135 | Which in-game names are companion bots, and the fleet id behind each. | KEEP-LAB | 6/1/10 |
| mclab/companion_progress.py | 93 | Optional live-progress hook for the companion scripts (read by the dashboard). | KEEP-LAB | 4/2/3 |
| mclab/companion_protocol.py | 70 | The companion host as its adapters see it (control API, MCP, talker, /mcb). | KEEP-API | 4/0/2 |
| mclab/companion_pursuit.py | 139 | Pursuit: can the bot close on its target, and which is it not reaching (pure). | PORT-COMBAT | 1/0/1 |
| mclab/companion_service.py | 219 | In-game /mcb commands -> the dashboard's companion job path. | KEEP-API | 3/0/3 |
| mclab/companion_session.py | 1852 | The companion host's one body in a kept world (the play server, no mcb-lab). | PORT-JOB | 1/0/3 |
| mclab/companion_squad.py | 419 | Squad micro-tactics: what a team's bots agree on with no word between them. | PORT-COMBAT | 1/0/1 |
| mclab/companion_status.py | 50 | One-line answer to "what are you doing / why are you stalled?" from real state. | KEEP-LLM | 3/0/1 |
| mclab/companion_talker.py | 558 | In-game chat with the companion: a stop fast path in code, a model for the rest. | KEEP-LLM | 2/0/1 |
| mclab/companion_team.py | 590 | Team state, live tactical directives, and per-team isolated blackboards. | PORT-COMBAT | 4/0/4 |
| mclab/control_loop.py | 408 | Motor control loops: observe, decide, send controls. No model is called here. | PORT-NAV | 6/2/7 |
| mclab/control_runtime.py | 30 | Explicit development-only Python scheduling experiments. | KEEP-LAB | 0/1/1 |
| mclab/courses.py | 210 | Declarative development courses; evaluator manifests never enter policy input. | KEEP-LAB | 6/0/1 |
| mclab/dashboard.py | 1464 | Dependency-free desktop run launcher: python -m mclab.dashboard. | KEEP-LAB | 1/0/9 |
| mclab/dashboard_events.py | 237 | Shared, bounded Server-Sent Events snapshots for the local dashboard. | KEEP-LAB | 1/0/1 |
| mclab/dashboard_metrics.py | 239 | Human-facing comparisons derived from original run summaries. | KEEP-LAB | 1/0/1 |
| mclab/dashboard_runs.py | 1179 | Adapters for the local UI; existing runners and files remain authoritative. | KEEP-LAB | 4/0/7 |
| mclab/dashboard_suites.py | 661 | Reference-based test selections expanded into the existing dashboard jobs. | KEEP-LAB | 2/0/3 |
| mclab/development_checks.py | 183 | Fail-closed authoritative checks for deliberately prohibited development actions. | KEEP-LAB | 0/1/1 |
| mclab/episodeproof.py | 413 | Adversarial live C1 evaluator checks; intentional failures are unscored. | KEEP-LAB | 2/0/1 |
| mclab/event_log.py | 472 | Per-run event log in SQLite: ``<run>/events.sqlite3``. | KEEP-LAB | 9/11/5 |
| mclab/evidence.py | 229 | Gate-aware bootstrap reporting. No episode success is inferred from compilation. | KEEP-LAB | 1/0/1 |
| mclab/execution.py | 614 | Deterministic C1 perception-goal controller and fully recorded live attempts. -- C1 recorded attempts/RecordedBridge (lab) + policy_state/obs helpers used by body (PORT-NAV) | MIXED | 11/3/6 |
| mclab/experiments.py | 169 | Bounded development planning and frozen observation screening exports. | KEEP-LAB | 3/0/1 |
| mclab/follow.py | 62 | Follow a named player (companion track): the goal moves with them. | PORT-NAV | 1/0/3 |
| mclab/gap_jump.py | 165 | Checked level gap edges and bounded ordinary run-up/jump/landing control. | PORT-NAV | 1/0/1 |
| mclab/gates.py | 92 | Reviewed gate evidence is separate from volatile server presence snapshots. | KEEP-LAB | 11/0/2 |
| mclab/gather_check.py | 271 | Validation and reporting for gathering plans: `check_order` replays a task list | PORT-GATHER | 1/0/1 |
| mclab/gather_dig.py | 394 | Player-style dig-down for stone (companion track): a 1-wide staircase. | PORT-GATHER | 2/0/4 |
| mclab/gather_fake.py | 472 | A dict-world body for tests and dry runs of the gather and build executors. | KEEP-LAB | 0/0/9 |
| mclab/gather_kit.py | 111 | The underground kit: what a player carries down a mine, and crafting it back below. | PORT-GATHER | 2/0/1 |
| mclab/gather_options.py | 78 | Gather run options and tool/ore choice from knowledge (per-bot profiles come later). | PORT-GATHER | 7/2/6 |
| mclab/gather_plan.py | 1415 | Gathering planner: cheapest item tree from a knowledge pack to an ordered task list. | PORT-GATHER | 4/2/9 |
| mclab/gather_runner.py | 1441 | Executor for the gathering planner's tasks (G0, F1): ``run_gather``. | PORT-GATHER | 4/2/9 |
| mclab/gather_storage.py | 406 | Storage pass of the gathering planner (G5): keeps the plan inside the 36-slot | PORT-GATHER | 1/0/1 |
| mclab/gather_strip.py | 217 | Strip mining for gathers without ore vision: mine like a player. | PORT-GATHER | 1/0/1 |
| mclab/gather_tasks.py | 215 | Task and result types of the gathering planner, plus inventory helpers shared by | PORT-GATHER | 9/1/8 |
| mclab/grid_cache.py | 90 | Cell classification shared by the movement and terrain helpers. | PORT-NAV | 9/0/0 |
| mclab/interaction_goal.py | 66 | Interaction reach and line-of-sight predicate over admitted geometry. | PORT-NAV | 4/0/0 |
| mclab/jev_contract.py | 99 | Jev navigation contract (Phase 6; replaces bounded-local-waypoint-selector-v1). -- DEAD: only tests/ import it (no src/ or scripts/ importer) | DEAD | 0/0/1 |
| mclab/knowledge.py | 389 | Read-only view of a knowledge pack (docs/KNOWLEDGE_PACK_FORMAT.md, schema 1). | PORT-GATHER | 9/0/7 |
| mclab/llm_chat.py | 237 | A small OpenAI-compatible ``/chat/completions`` client with tool calling. | KEEP-LLM | 2/0/4 |
| mclab/map_change.py | 65 | Did the geometry a plan depends on change between two map snapshots? | PORT-WORLD | 2/0/0 |
| mclab/markers.py | 70 | In-game viewing aid for a running session (mcb-lab NaturalRun draws it, every | KEEP-LAB | 1/2/2 |
| mclab/mcb_mcp.py | 924 | MCP server (stdio, newline-delimited JSON-RPC 2.0) for the companion bot(s). | KEEP-API | 0/0/2 |
| mclab/memory_policy.py | 41 | Operator controls for map retention, independent of acquisition reach. | PORT-WORLD | 8/2/7 |
| mclab/modbuild.py | 83 | Install the built project mods (mcb-body, mcb-lab) only with a stopped lab server. | KEEP-LAB | 12/3/2 |
| mclab/model_execution.py | 326 | Bounded, unscored live C1 tactical experiments; separate from frozen G3. | KEEP-LLM | 3/0/3 |
| mclab/movement_policy.py | 47 | Development movement permissions; frozen legacy navigation stays unchanged. | PORT-NAV | 7/2/11 |
| mclab/native_driver.py | 1244 | Development route handoff: Python requests a plan from the Java planner | PORT-NAV | 2/0/4 |
| mclab/natural.py | 778 | Natural-terrain comparison: Baritone (human client) vs V8 goal mode (Carpet body). | KEEP-LAB | 6/1/5 |
| mclab/natural_comparison.py | 154 | Paired natural-route results with explicit failures, invalids and missing trials. | KEEP-LAB | 0/1/1 |
| mclab/navigation.py | 577 | Candidate local-map navigation motor; no manifest or evaluator inputs. | PORT-NAV | 11/0/3 |
| mclab/navigation_goal.py | 156 | V8 navigation retargeted at a fixed goal point, for natural-terrain development runs. | PORT-NAV | 1/0/1 |
| mclab/navigation_metrics.py | 140 | Summarize recorded development navigation timing without promoting qualification. | KEEP-LAB | 0/2/1 |
| mclab/navigation_runner.py | 383 | Recorded navigation reset qualification and deterministic course attempts. -- reset qualification and course attempts (KEEP-LAB) + _new_identity used by body (PORT-NAV) | MIXED | 6/2/3 |
| mclab/navigation_segmented.py | 1545 | Development navigation: durable observations -> bounded search -> fresh motor. | PORT-NAV | 2/2/9 |
| mclab/navigationproof.py | 342 | Audit navigation evidence without promoting gates from summary counts alone. | KEEP-LAB | 0/0/1 |
| mclab/nbt.py | 114 | Minimal big-endian Java NBT reader and writer (gzip), standard library only. | KEEP-LAB | 3/1/4 |
| mclab/observation_worker.py | 137 | Bounded admission lane for immutable observations supplied by the driver. | PORT-WORLD | 1/0/2 |
| mclab/pathing_grid.py | 295 | Compact planning map: 16-cube sections of palette state ids. | PORT-WORLD | 3/0/4 |
| mclab/paths.py | 149 | Project-scoped configuration and content hashes. | KEEP-LAB | 57/15/28 |
| mclab/pillar_steps.py | 224 | Bounded Survival jump-placement underfoot, with a previously verified exit. | PORT-NAV | 1/0/1 |
| mclab/place_graph.py | 446 | Namespaced coarse places and verified connections; no teleport execution. | PORT-WORLD | 3/0/7 |
| mclab/place_sight.py | 258 | Can a body click a support face of a cell from an eye, as place_block does? | PORT-BUILD | 1/0/2 |
| mclab/place_state.py | 94 | Does a click on one face, at one height, give the requested block state? | PORT-BUILD | 3/0/1 |
| mclab/plan_sets.py | 157 | Content-addressed upload of the large edit sets of a plan request. | KEEP-API | 1/1/1 |
| mclab/planner_map_transport.py | 398 | Bounded incremental transport for immutable planner geometry snapshots. | PORT-WORLD | 1/0/1 |
| mclab/planner_session.py | 233 | Attach one body planner to any development motor profile. | PORT-NAV | 3/0/3 |
| mclab/planner_values.py | 5 | Movement cost constants shared by the body adapter and offline oracle. | PORT-NAV | 2/0/0 |
| mclab/play_cli.py | 27 | `mcplay` and `mcarena`: the normal CLI bound to the play or the arena instance. | KEEP-LAB | 0/0/0 |
| mclab/play_runs.py | 1383 | Play and arena server runs in the lab dashboard: arena matches, arena tools and | KEEP-LAB | 6/0/5 |
| mclab/profiles.py | 67 | Named cost profiles (Phase 6): race, safe, frugal, hunt, escort. | PORT-NAV | 6/0/2 |
| mclab/progress_watch.py | 226 | No-progress watchdog for the build loops (stall = >5 s of wall clock with no | PORT-JOB | 7/0/7 |
| mclab/protocolproof.py | 240 | Supplementary live G1 protocol checks; never advance a gate or score a task. | KEEP-LAB | 5/0/0 |
| mclab/prune.py | 540 | Keep ``results/`` small: raw run logs are for the runs being worked on; older runs | KEEP-LAB | 2/0/2 |
| mclab/qualification_battery.py | 207 | One command for every live qualification check: ``mclab qual``. | KEEP-LAB | 2/1/1 |
| mclab/qualify.py | 615 | Bounded development proofs. Results never count as scored task completion. | KEEP-LAB | 3/0/0 |
| mclab/recorder.py | 231 | Durable episode ledger with immutable terminal outcomes and raw event records. | KEEP-LAB | 16/16/10 |
| mclab/reference.py | 360 | Bounded real-player reference capture; input labels come from client input state. | KEEP-LAB | 2/0/1 |
| mclab/referenceproof.py | 180 | Live development proof of named reference fixtures; no human or scored run. | KEEP-LAB | 1/0/0 |
| mclab/resetcheck.py | 171 | Bounded G2 reset-foundation checks; scoring and episode evaluation remain pending. | KEEP-LAB | 2/0/3 |
| mclab/route_types.py | 33 | Shared route reports; independent of any search implementation. | PORT-NAV | 2/0/3 |
| mclab/run_config.py | 1002 | Versioned, JSON-safe run settings shared by launchers and the lab UI. | KEEP-LAB | 5/2/5 |
| mclab/run_config_cli.py | 75 | CLI adapter for the shared run contract; parser defaults never override presets. | KEEP-LAB | 0/2/1 |
| mclab/run_digest.py | 677 | A small, stable summary of one build or gather run: ``<run>/digest.json``. | KEEP-LAB | 3/2/1 |
| mclab/run_history.py | 254 | ``mclab runs``: attempts of the same build side by side, from their digests. | KEEP-LAB | 1/0/1 |
| mclab/run_launch.py | 712 | Shared launch boundaries; retain existing runners, locking and cleanup. | KEEP-LAB | 16/17/7 |
| mclab/run_provenance.py | 625 | Immutable, pre-mutation identity for one lab run. | KEEP-LAB | 1/0/3 |
| mclab/scaffold_challenges.py | 456 | Scaffold challenges, basic to advanced, that the bot or a person with a normal | KEEP-LAB | 0/1/1 |
| mclab/scaffold_course.py | 158 | Geometry and verdicts for the live scaffolding course | KEEP-LAB | 0/1/1 |
| mclab/scaffolding.py | 89 | How scaffolding behaves, from the game's own rules (ScaffoldingBlock and | PORT-BUILD | 3/0/2 |
| mclab/schematic.py | 316 | Schematic files -> the MCB build file (docs/KNOWLEDGE_PACK_FORMAT.md, "Build file"). | PORT-BUILD | 5/2/4 |
| mclab/screen_fixtures.py | 284 | Synthetic offline tactical cases with geometry-authored progress labels. | KEEP-LAB | 1/0/2 |
| mclab/screening.py | 235 | Frozen synthetic tactical screening; labels never reach provider requests. | KEEP-LAB | 1/0/1 |
| mclab/search_caps.py | 152 | Find route plans that stopped at the planner's node cap. | KEEP-LAB | 0/2/1 |
| mclab/section_codec.py | 114 | Lossless palette sections for admitted spatial facts (unknown stays absent). | PORT-WORLD | 1/1/2 |
| mclab/server.py | 340 | Local server lifecycle; supervisor and Minecraft each bind loopback (Minecraft's | KEEP-LAB | 13/0/7 |
| mclab/silence_watch.py | 102 | Records what Python was doing while it sent nothing to the body. | KEEP-LAB | 1/0/1 |
| mclab/site_prep.py | 1084 | Site preparation: level the template's footprint plus a margin before building. | PORT-BUILD | 4/1/1 |
| mclab/spatial_archive.py | 274 | Transactional compressed spatial sections, separate from the motor loop. | PORT-WORLD | 1/1/2 |
| mclab/spatial_memory.py | 603 | Development spatial archive. Disk work stays outside the motor decision loop. | PORT-WORLD | 3/4/15 |
| mclab/supervisor.py | 306 | Private, token-authenticated stop/status endpoint; no arbitrary command API. | KEEP-LAB | 0/0/3 |
| mclab/tactical.py | 279 | Bounded visible-target tactical baseline, not learned motor competence. | PORT-COMBAT | 5/0/3 |
| mclab/tandem.py | 269 | Optional two-backend C1 controller; tandem superiority is an experiment. | KEEP-LLM | 1/0/1 |
| mclab/temporary_blocks.py | 66 | Which held blocks the body may put down to climb or bridge and take back later. | PORT-BUILD | 2/2/3 |
| mclab/terrain_geometry.py | 23 | Pure known-cell geometry for terrain execution and the offline oracle. | PORT-NAV | 1/0/0 |
| mclab/terrain_placement.py | 64 | Observed placement anchors for footholds and explicitly enabled short bridges. | PORT-NAV | 1/0/3 |
| mclab/terrain_steps.py | 871 | Bounded full-cube hill steps and confirmed Survival interaction execution. | PORT-NAV | 11/2/20 |
| mclab/terrain_transport.py | 196 | Validate and expand development palette samples; absence is never air. | PORT-NAV | 3/2/4 |
| mclab/tree_removal.py | 551 | Tree removal: find single-log-wide trees on a footprint and fell them (see | PORT-BUILD | 4/0/1 |
| mclab/water_movement.py | 298 | Observed still-water surface nodes and fresh buoyancy/shore movement. | PORT-NAV | 2/0/2 |

## 2. Totals per category (src/mclab)

| category | files | lines |
|---|---:|---:|
| DEAD | 1 | 99 |
| KEEP-API | 8 | 3676 |
| KEEP-LAB | 74 | 34374 |
| KEEP-LLM | 7 | 2758 |
| MIXED | 4 | 5332 |
| PORT-BUILD | 9 | 6598 |
| PORT-COMBAT | 9 | 3081 |
| PORT-GATHER | 12 | 5660 |
| PORT-JOB | 4 | 3937 |
| PORT-NAV | 23 | 7075 |
| PORT-WORLD | 10 | 2527 |
| ALL | 161 | 75117 |

PORT-* combined: 67 files, 28878 lines (MIXED adds 5332 lines).

Top PORT/MIXED files by size:

- mclab/companion_body.py 3036 (MIXED)
- mclab/build_runner.py 2546 (PORT-BUILD)
- mclab/companion_session.py 1852 (PORT-JOB)
- mclab/build_plan.py 1594 (PORT-BUILD)
- mclab/navigation_segmented.py 1545 (PORT-NAV)
- mclab/gather_runner.py 1441 (PORT-GATHER)
- mclab/gather_plan.py 1415 (PORT-GATHER)
- mclab/companion_host.py 1299 (MIXED)
- mclab/native_driver.py 1244 (PORT-NAV)
- mclab/site_prep.py 1084 (PORT-BUILD)
- mclab/companion_jobs.py 953 (PORT-JOB)
- mclab/companion_fleet.py 906 (PORT-JOB)
- mclab/terrain_steps.py 871 (PORT-NAV)
- mclab/companion_consumables.py 685 (PORT-GATHER)
- mclab/execution.py 614 (MIXED)

## 3. scripts/*.py

| path | lines | role | KEEP / drives |
|---|---:|---|---|
| analysis/idle_gaps.py | 569 | Independent "the bot stood still" detector. Does not read the STALL watchdog. | KEEP |
| analysis/planner_parity.py | 213 | Replay one planning decision through the Java RoutePlanner on the delivered map. | drives awareness, body_search, memory_policy, movement_policy, spatial_memory, terrain_steps ... |
| analysis/planner_trace.py | 28 | Planner state changes per attempt from navigation_tick (Oct 31 trace fields). | KEEP |
| analysis/silence_gaps.py | 94 | Python-side silences: stretches where Python sent nothing to the body. | KEEP |
| analysis/site_scan.py | 152 | Find a build site where every gathered material is within reach. | KEEP |
| analysis/time_budget.py | 66 | Per-tick speed class x controller state, plus a position timeline every 40 ticks. | KEEP |
| analysis/timeline.py | 117 | Event timeline (requests, routes, steps, prefetches) and positions per tick. | KEEP |
| analysis/watch_digest.py | 88 | Compact digest of the newest part of a live build run, for a watcher. | KEEP |
| arena-hunt.py | 345 | Arena matches on the PLAY or ARENA server: the bot and humans fight, measured. | drives arena_roles |
| audit-model-smokes.py | 156 | Regenerate the compact, hash-bound G4 development evidence from raw records. | KEEP |
| bench-pathing-grid.py | 177 | Bench: admit a 64-radius full-height chunk view through SpatialMemory. | drives awareness, spatial_archive, spatial_memory |
| benchmark-section-merge.py | 116 | Replay recorded observations to compare section rewrite and sparse merge costs. | drives section_codec, terrain_transport |
| check-animals.py | 212 | Wave 3 live check: attack_entity, use_entity and eat body ops on the lab server (developme | KEEP |
| check-companion-scaffold-course.py | 370 | Live scaffolding obstacle course: the bot uses scaffolding the way a player does. | drives build_plan, build_runner, companion_body, companion_jobs, schematic, temporary_blocks |
| check-companion-scaffold.py | 163 | Unscored native scaffold climb with the normal build movement permissions. | drives companion_body |
| check-companion-vine-escape.py | 89 | Unscored regression: out of a 2-deep pond up a free-hanging vine column. | drives companion_body |
| check-companion-wading.py | 125 | Unscored regression at the natural pond where site prep became trapped. | drives collision_geometry, companion_body |
| check-containers.py | 258 | Wave 3 live check: container op, shulker boxes keeping contents, sneaking placement (B7). | KEEP |
| check-crafting.py | 139 | M3 live check: craft, furnace and equip body ops on the lab server (development only). | KEEP |
| check-hill-navigation.py | 475 | Unscored live hill cases using ordinary Survival movement and interactions. | drives awareness, control_loop, execution, memory_policy, movement_policy, navigation_runner ... |
| check-natural-ops.py | 182 | Live check: the kit op and every body action op inside a running natural_start session. | drives companion_body |
| check-natural-reporting.py | 105 | Native single-lethal-hit diagnostic; restores the lab after the unscored run. | drives execution |
| check-placement.py | 210 | M2 body-side live check: place_block, use_block and break_block on the lab server (develop | KEEP |
| check-scaffold-challenges.py | 308 | Scaffold challenges, basic to advanced (src/mclab/scaffold_challenges.py), for the | drives companion_body, companion_jobs, navigation_runner, schematic, temporary_blocks |
| check-site-fill.py | 154 | Development-only natural-pond fill regression; restores the lab afterward. | drives build_plan, build_runner, companion_body, site_prep |
| check-spatial-navigation.py | 120 | Unscored flat-lab smoke: segmented motor plus durable map reopened from disk. | drives awareness, control_loop, execution, navigation_segmented, spatial_memory |
| classify-natural-attempts.py | 120 | Per-attempt facts for classifying segmented MCB natural-run failures (Phase 0). | KEEP |
| combat-trial.py | 118 | Combat trials on the PLAY server: each weapon against each mob, measured. | KEEP |
| live_common.py | 147 | Shared helpers for the companion-track live checks (body action ops on the lab server). | KEEP |
| maintenance/drop_test_launch_records.py | 39 | One-off: delete launch records that pytest wrote into results/launches before | KEEP |
| resolve-dependencies.py | 102 | Explicit maintainer operation; normal setup consumes the committed lock. | KEEP |
| run-battery.py | 382 | Run the live regression checks one at a time and write one verdict per check. | KEEP |
| run-build.py | 1064 | Live build run (companion track: M2 with materials given, M5 with --empty). | drives build_plan, collision_geometry, companion_body, companion_jobs, gather_options, gather_plan ... |
| run-gather.py | 153 | Live gather run: the mod's `gather` job per target (Dec 2, 2026; `mclab/job_driver.py`, 90 lines). | drives companion_body (session), companion_jobs (knowledge pack), job_driver, live_common; no gather_* module |
| summarize-natural-comparison.py | 24 | Aggregate frozen natural-run summaries without discarding failed attempts. | KEEP |
| summarize-navigation-performance.py | 33 | Summarize a completed hill cohort, retaining its source and result provenance. | KEEP |

scripts total lines (incl. scripts/analysis, 8 files): see wc; top-level+analysis sum computed = 7224

## 4. tests/

Category = most frequent category among the mclab modules the test imports (inferred; a test importing several is counted once).

| category | test files | lines |
|---|---:|---:|
| KEEP-API | 6 | 2946 |
| KEEP-LAB | 74 | 30405 |
| KEEP-LLM | 6 | 2923 |
| MIXED | 1 | 406 |
| PORT-BUILD | 11 | 7933 |
| PORT-COMBAT | 8 | 3869 |
| PORT-GATHER | 13 | 4676 |
| PORT-JOB | 5 | 1221 |
| PORT-NAV | 27 | 11336 |
| PORT-WORLD | 12 | 2719 |
| no-mclab-import | 4 | 716 |
| ALL | 167 | 69150 |

Largest 15 test files:

- tests/test_build_runner.py 3308 (PORT-BUILD)
- tests/test_companion_body.py 2854 (PORT-NAV)
- tests/test_arena_hunt.py 2760 (KEEP-LAB)
- tests/test_native_driver.py 2030 (PORT-NAV)
- tests/test_companion_session.py 1985 (PORT-NAV)
- tests/test_arena_lobby.py deleted (arena slice 5; replayed by `LobbyRulesGoldenTest`)
- tests/test_companion_host.py 1747 (KEEP-LAB)
- tests/test_arena_lobby_menu.py 1388 (DELETED, arena slice 4)
- tests/test_companion_attack_job.py 1363 (PORT-COMBAT)
- tests/test_arena_kits.py 1357 (KEEP-LAB)
- tests/test_build_plan.py 1337 (PORT-BUILD)
- tests/test_site_prep.py 1302 (PORT-BUILD)
- tests/test_play_runs.py 1258 (KEEP-LAB)
- tests/test_gather_runner.py 1186 (PORT-GATHER)
- tests/test_mcb_mcp.py 1104 (KEEP-API)

## 5. Dependency sketch (static imports between src modules)

- KEEP-API -> KEEP-LAB (17), PORT-WORLD (1), PORT-COMBAT (1), KEEP-LLM (1)
- KEEP-LAB -> PORT-NAV (18), KEEP-API (11), MIXED (11), PORT-BUILD (11), PORT-WORLD (11), KEEP-LLM (6), PORT-GATHER (3), PORT-COMBAT (3), PORT-JOB (1)
- KEEP-LLM -> KEEP-LAB (10), PORT-COMBAT (3), KEEP-API (2), PORT-NAV (1), MIXED (1)
- MIXED -> KEEP-LAB (24), PORT-NAV (12), KEEP-API (6), PORT-WORLD (4), PORT-BUILD (4), PORT-JOB (4), KEEP-LLM (3), PORT-GATHER (2), PORT-COMBAT (2)
- PORT-BUILD -> PORT-JOB (4), KEEP-LAB (2), PORT-WORLD (1), PORT-NAV (1)
- PORT-COMBAT -> PORT-NAV (2), KEEP-LAB (1), PORT-BUILD (1), PORT-GATHER (1), KEEP-LLM (1)
- PORT-GATHER -> PORT-BUILD (7), PORT-COMBAT (2), PORT-NAV (1), PORT-JOB (1)
- PORT-JOB -> PORT-GATHER (10), PORT-COMBAT (8), PORT-BUILD (7), KEEP-LAB (6), PORT-WORLD (4), MIXED (3), KEEP-API (2), KEEP-LLM (1), PORT-NAV (1)
- PORT-NAV -> PORT-WORLD (6), MIXED (2), KEEP-LLM (1), KEEP-LAB (1), KEEP-API (1)
- PORT-WORLD -> KEEP-LAB (5), PORT-NAV (4), KEEP-API (1)

KEEP modules that import PORT/MIXED modules (edge list):

- baritone_runner (KEEP-LAB) -> execution, navigation_runner
- bridge (KEEP-API) -> awareness
- build_checkpoint (KEEP-LAB) -> build_plan, site_prep
- build_order_sim (KEEP-LAB) -> build_plan, build_runner, companion_jobs, place_state, scaffolding
- build_view (KEEP-LAB) -> build_plan
- cli (KEEP-LAB) -> awareness, execution, memory_policy, movement_policy, profiles, schematic, terrain_steps
- companion_coordinator (KEEP-LLM) -> companion_combat
- companion_intents (KEEP-API) -> companion_team
- dashboard_runs (KEEP-LAB) -> awareness, control_loop, execution, memory_policy, movement_policy, navigation_runner, schematic, terrain_steps
- episodeproof (KEEP-LAB) -> execution
- gather_fake (KEEP-LAB) -> build_plan, build_runner, collision_geometry, gather_tasks, interaction_goal, knowledge
- model_execution (KEEP-LLM) -> control_loop, execution, tactical
- natural (KEEP-LAB) -> awareness, control_loop, execution, memory_policy, movement_policy, navigation_goal, navigation_runner, navigation_segmented, spatial_memory, terrain_steps
- run_config (KEEP-LAB) -> awareness, companion_body, gather_options, memory_policy, movement_policy, profiles, terrain_steps
- run_launch (KEEP-LAB) -> awareness, execution, memory_policy, movement_policy, navigation_runner, terrain_steps
- run_provenance (KEEP-LAB) -> tactical
- screen_fixtures (KEEP-LAB) -> tactical
- screening (KEEP-LAB) -> tactical
- tandem (KEEP-LLM) -> tactical

Top 10 most-imported modules overall (importing files from src+scripts+tests; excluding the bare package):

- mclab.paths 100 (KEEP-LAB)
- mclab.recorder 42 (KEEP-LAB)
- mclab.run_launch 40 (KEEP-LAB)
- mclab.terrain_steps 33 (PORT-NAV)
- mclab.bootstrap 26 (KEEP-LAB)
- mclab.build_runner 26 (PORT-BUILD)
- mclab.event_log 25 (KEEP-LAB)
- mclab.companion_jobs 24 (PORT-JOB)
- mclab.build_plan 23 (PORT-BUILD)
- mclab.awareness 22 (PORT-WORLD)

Modules with no src/scripts importer (checked via AST import scan; console scripts in pyproject: cli, play_cli, mcb_mcp):

- mclab/__init__.py (KEEP-LAB) tests-importers=0
- mclab/arena/__init__.py (KEEP-LAB) tests-importers=0
- mclab/arena_arms.py (KEEP-LAB) tests-importers=1
- mclab/build_order_sim.py (KEEP-LAB) tests-importers=1
- mclab/build_view.py (KEEP-LAB) tests-importers=1
- mclab/gather_fake.py (KEEP-LAB) tests-importers=9
- mclab/jev_contract.py (DEAD) tests-importers=1
- mclab/mcb_mcp.py (KEEP-API) tests-importers=2
- mclab/navigationproof.py (KEEP-LAB) tests-importers=1
- mclab/play_cli.py (KEEP-LAB) tests-importers=0
- mclab/supervisor.py (KEEP-LAB) tests-importers=3
## 6. Entry points (file:function; verified by Read/Grep unless marked inferred)

scripts/run-build.py
- scripts/run-build.py:main -> :run -> (per bot) job_for -> src/mclab/companion_jobs.py:build_job
- build_job -> gather_runner.py:run_gather (materials, starter, smelt-while-waiting) and build_runner.py:run_build -> build_runner.py:_run -> `_Runner` loop (`while pool and steps < max_steps`, place passes, site_prep / tree_removal first)
- every step: build_runner `_Runner` -> companion_body.py:CompanionBody.goto_stance -> _goto_stance -> walk_to -> control_loop.py:drive(profile=NATIVE) -> _drive -> native_driver.py:drive_native (the Python per-tick loop: submit_route / prefetch / splice_route / no_progress_decision)
- per-tick steering itself is the mod op `follow_route` (listed in bridge.py and native_driver.py:622) i.e. already Java-side (inferred: not read in Java). Python's tick loop = drive_native polling + replanning + terrain_steps execution.

scripts/run-gather.py
- scripts/run-gather.py:main -> :run -> job_driver.run_job -> jobs_client.start_job (`gather`) -> Java `GatherJob` (since Dec 2, 2026; the Python gather runner is left to the build path below)

Companion MCP tools (goto / follow / build / gather)
- src/mclab/mcb_mcp.py (JSON-RPC stdio; tool call) -> companion_api.py:ApiClient (loopback HTTP) -> companion_host.py:_dispatch (validated by companion_intents) -> Fleet/Member (companion_fleet.py) job queue (inferred for queue) -> companion_session.py:Session.run -> Session.goto | follow | gather | build
- goto: Session.goto -> body.walk_far (legs of LEG blocks) -> body.walk_to -> control_loop.drive -> native_driver.drive_native  (place target: body.go_to)
- follow: Session.follow `while True` loop (state poll, FollowTarget.locate) -> body.walk_to -> same drive chain
- gather: Session.gather -> gather_runner.run_gather -> body -> same drive chain
- build: Session.build -> companion_jobs.build_job -> run_gather / build_runner.run_build -> body -> same drive chain
- Chat path (not MCP): companion_ingress -> companion_talker (LLM) -> companion_host intents (same _dispatch).

Observation: all three chains converge on one funnel: CompanionBody.walk_to/goto_stance -> control_loop.drive -> native_driver.drive_native. Porting that funnel (body + native_driver + terrain_steps + navigation_segmented) unblocks everything above it.
