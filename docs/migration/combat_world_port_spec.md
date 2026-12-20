# Combat and world port spec (PORT-COMBAT + PORT-WORLD)

Worktree D:\mcb-wt\multi-build. All line ranges are `src/mclab/<file>`. "verified" = I read the code; "inferred" = from names or grep only.
Counts are approximate to the range boundaries; per-file totals add up to the inventory totals.

## 0. Summary

| group | total | already Java (or replaced by live Java) | must move | stays Python | dead |
|---|---:|---:|---:|---:|---:|
| PORT-COMBAT (9 files) | 3,081 | 26 | 2,439 | 512 | 104 |
| PORT-WORLD (10 files) | 2,527 | 1,908 | 135 | 90 (transitional) | 394 |

Plain statement: the per-tick EXECUTION of combat is already Java (verified): `BodyEntity.AttackTask/FightTask` (BodyEntity.java:174, 269), `FightLogic` (pick, chase search, Kills, Hurt, leash), `CombatLogic` (Tactic record + parseTactic, crit/lance/snipe/draw acts), `EscapeLogic/EscapeTask`, `ShieldLogic`, `ThrowLogic`, `PotionLogic`, `LanceLogic`, `CritForecast`, `RouteReflex` (core/route), `ConsumeTask`, plus the whole `arena` package (ArenaMatch participants/teams/health, ArenaRespawns, kits, `arena_status`). What Python still owns is every DECISION above that: which foe, which tactic and weapon, fight or escape or burrow or go home, the squad plan, the attack job's lifecycle, the team board. That is the ~2,400 lines to move. Java has no squad, role, strategy or directive concept (grep for vanguard|medic|squad|captain finds nothing in mcb-body; verified).

All of it is reached from ONE Python consumer: `companion_session.py` (PORT-JOB), plus `companion_host/fleet/intents/coordinator` for the team types. Nothing in the world-memory group has a Java reader (grep sqlite|world-memory in mcb-body/mcb-lab/mcb-core: none; verified).

## 1. PORT-COMBAT, file by file

Callers, common to all: the live path is MCP/chat/`/mcb` -> `companion_host._dispatch` -> `Session.attack` (companion_session.py:1265-1700, the per-look attack loop) and the host's guard -> `Session.threat/_decide/defend` (841-1207). Arena/raid enters through `scripts/arena-hunt.py` and `arena_hunt.py:403,728` (`f.call("attack", {"arena": name})`) and `POST /teams` (`arena_hunt.py:533`, `companion_api.py:334`, MCP `set_teams`). The LLM captain is `companion_coordinator.py` (writes strategy and `tactic` orders). Lab screening touches only `tactical.py`.

### companion_combat.py (490): technique, pure
Decides which tactic (melee, lance, poke, hit_and_back, snipe, throw, hunt, avoid) and weapon for a target type from the held inventory. Callers: companion_session (`combat.*` in `_decide`, `_attack_tactic`), companion_attack, companion_defense, companion_coordinator (`combat.WEAPONS`, :732), gather_plan:242 (`hunt_weapon`), gather_runner:1099 (`tactic`, `weapon`).
- 12-60 constants, MOB_HEALTH/ANIMAL_HEALTH tables (49): MOVE (data to a Java `Weapons` table).
- 61-135 `Weapon`, `_table`, MELEE_RANKED, `weapon()` (75): MOVE.
- 136-161 `Tactic` + `wire()` (26): ALREADY JAVA as `CombatLogic.Tactic` / `parseTactic` (CombatLogic.java:45,57; style set at :26). Python only mirrors the wire.
- 162-224 `AVOID`, `Profile`, `PROFILES`, `HUNT`, `RANGED`, `never_engaged`, `first` (63): MOVE. Note Java `FightLogic.avoidType` knows only creeper and warden; the profile table (ravager shielded, evoker first, enderman no_gaze...) is Python only (verified).
- 227-336 held/best/quickest/fewest_hits/`hunt_weapon`/`tactic`/`_first_style` (110): MOVE.
- 338-386 loyalty, `_throw`, `fists`, `ranged_tactic` (49): MOVE.
- 387-390 `can_shoot` (4): DEAD (only a test calls it).
- 392-490 `ordered_tactic`, `forced_tactic`, `_style` (99): MOVE. (Remaining ~15 lines header/blank: MOVE.)

### companion_attack.py (552): the commanded-attack job's rules
What ends the job and which foe is next. Caller: companion_session only (`commanded.*`, 1280-1650).
- 17-125 `Victim`, `hurtable`, `find` (named player or mob in sight) (109): MOVE (Java reads `EntityView` and the roster).
- 126-231 `foes`, `hunt` (106): MOVE. `foes` reads `arena_status` JSON (wave_mobs, team_mobs, participants); in Java the match is the data owner, so it reads `ArenaMatch` directly.
- 232-431 THREAT weights, `ally_position`, `teammate_positions`, `flank_goal`, `_threat` (200): MOVE. Constants (HOLD_TICKS 40, PRESS_GAP 4.5, KEEP_FAR 6, SWITCH_RATIO) mirror `FightLogic.PRESS/KEEP_FAR` (FightLogic.java:105): one set in Java.
- 432-506 `_victim`, `_called`, `_guard`, `_commit` (75): MOVE.
- 507-518 `arena_here` (12): MOVE (trivial: ArenaRegistry bounds).
- 519-552 `Tally` (34): MOVE (accumulate into the job snapshot).

### companion_defense.py (297): auto-defence decisions (the "guard")
`decide(Situation, DefensePolicy) -> Action(none|fight|arm|regroup|shelter|burrow|walk_away|escape)`. Callers: companion_session (`_decide`, `defend`), companion_host:1012 (`DefensePolicy`), companion_attack (`PLAYER`).
- 36-75 `DefensePolicy` + bounds (40), 77-124 dataclasses (48), 129-197 `threats/fight_radius/allies/best_weapon/_pressed` (69), 200-285 `decide` (86), 287-297 (11), header consts (35): all MOVE (297). `HOSTILE` is imported from `profiles.py`; Java already has the identical set as `RouteReflex.HOSTILES` (RouteReflex.java:10-11, comment says "same set as mclab.profiles.HOSTILE"), so that Python copy dies with the Python user.
- Consumes `companion_consumables.decide` (PORT-GATHER, outside my scope): the Java guard cannot be finished before that port exists.

### companion_burrow.py (187): hide from mobs in a sealed hole
`plan_burrow(cells, feet, inventory, knowledge)`, `dig_in/dig_out(body, plan)`. Caller: `Session._burrow_plan/_burrow` (917, 1166). All MOVE (187). Reads Python `memory.cells` (the per-bot map): in Java it reads `WorldView` and uses `Body.breakBlock/placeBlock`.

### companion_pursuit.py (139): can the bot close on a kiting player?
Looks window over 100 ticks, closing rate, 200-tick block list. Caller: `Session._attack_loop/_kiting`. All MOVE (139). In Java it runs per tick instead of per look, so the "look" windows become tick counts.

### companion_squad.py (419): squad micro-tactics (raid roles, focus, peel, medic)
Pure rules over `arena_status`. `plan()` (242-275) returns focus, peel, per-foe weights, leader, anchor/leash, walk_to, medic `Heal`, `ranged`, `urgent`. Caller: `Session._squad_plan` (1341). All MOVE (419), but see question 3: the Nov 29 verdict says this arm did NOT beat three bots on auto.

### companion_team.py (590): team state, directives, blackboard
- 20-39 mode constants (20): STAYS (`TACTIC_MODES`, `MAX_TTL_S` are imported by `companion_intents.py:13`).
- 43-130 `TacticDirective` (88): MOVE 73 to a Java directive record; 15 lines of mode/TTL validation STAY in intents.
- 132-163 `BotCombatState` (32): DEAD (Java holds a bot's target and health itself).
- 165-492 `TeamBoard` membership, roles, strategy, squad focus, claims (`claims_for` 376, `update_bot_state` 337), healths (328 lines): MOVE ~250 (teams/roles/strategy/focus), the claim TTL map (~55) DEAD (replaced by `ClaimTable` in base, which already has the expiry semantics).
- 493-590 `record_message`, `snapshot_team/for/all` (98): STAYS (the captain's channel; rebuilt from a Java snapshot).
Callers: companion_fleet:31 (`TeamBoard`), host:46, intents:13, session:52, coordinator (board API, 233/706/829/838).

### arena_roles.py (128): roles and role kits
- 24-33 role names (15): MOVE (a Java `Role` enum).
- 35-100 `load_role_kits/parse_roles/player_kits` (66+): STAYS. Lab setup for `scripts/arena-hunt.py --role`; kits go out through the existing `arena_kit`/`trial` ops (ArenaRuntime.java:158).
- 103-115 `default_roles` (13): DEAD (only tests call it) - Java assigns defaults if the team op names none.

### tactical.py (279): bounded visible-target LLM tactical baseline
A C1 "model picks one of fixed candidate actions" controller (`TacticalController`, `summary`, `CANDIDATES`, `INSTRUCTIONS`, `PROFILE`); imports only `backends`. It decides no world behaviour of the companion. Callers: model_execution, tandem, screening, screen_fixtures, run_provenance (all lab/LLM). Verdict: STAYS (279), not a port. The tag PORT-COMBAT is wrong. It is frozen evidence tooling (sha256 of this file is recorded in run records: model_execution.py:201, screening.py:93). The live runner `model_execution` needs `control_loop`/`execution` (nav deletions): see question 2.

## 2. The captain / execution line today

Captain (Python, slow, LLM, stays): `companion_coordinator.py` turns, 4 s granularity, `team-coordinator-v3` prompt. Execution (Python today, moves to Java): squad reflexes on every look of `Session._attack_loop`.
Decisions on record (docs/DECISIONS.md):
- "Target choice is the squad's reflex, never the LLM's ... The captain answers humans and changes the plan; a quiet turn is an empty answer." (DECISIONS.md:708)
- "A call weighs a foe, it never overrides: ... an enemy in the bot's face still comes first." (:712)
- "The captain sets a strategy (stack, spread, kite, focus, leader), never targets." (:739)
- "A team's look is 60 ticks ... A faster reaction has to come from preempting the fight, not from shorter looks." (:714)
- "The next squad change is preemption, a mod change: a squad bot must learn of a teammate's danger without ending its fight op." (:743)
- "Three bots on auto are the raid default; the squad is not." squad 7.33-7.5 waves vs 8.0 on auto (:730). "The medic stays out" (:735).
- "Raid coordination is parked ... Team work moves to building." (:786); ROADMAP.md:68 "Revisit arena team coordination after the Java migration ... re-run raid-ladder and the 2v2 PvP pairs against --solo".
- Target architecture (:753): Python keeps only the LLM captain and chat, lab, MCP/API; "port a whole unit at a time".

Messages that cross the line today (all through companion API/host, none exist in Java):
- Python -> bot, from lab/captain: `POST /teams` {teams, arena, mode, match_id, solo, roles} -> `TeamBoard.set_teams`; `set_strategy(team, mode in stack|spread|kite, focus=mob type, leader)`; `tactic` intent per bot {mode in auto|focus|protect|regroup|split|kite|hold|flank, target, ally, position, weapon, ttl} -> `TacticDirective`; `attack` {arena|player|mob|hostile, weapon}; `defense` settings {floor_health, threat_radius, ally_radius, base_radius}; places (`base`, `home`).
- bot -> captain: the match snapshot (`arena_status`: participants alive/team/health/position, wave_mobs, team_mobs, mode, state, wave_index; ARENA_RUNTIME.md:255-257), plus the board snapshot (`snapshot_team`), and the attack job result (Tally: outcome killed|lost|low_health|invulnerable|won|lost|stopped, damage, hits).
- Inside the line today (this is what moves): per look the Python loop calls `arena_status` + `/state`, computes the squad plan, picks a foe, walks, throws a heal, then sends `fight` with `max_ticks <= 60` (companion_session.py:1568-1592). In Java none of that needs a round trip.

## 3. Proposed Java side (combat)

Most execution exists; what is missing is the deciders and glue. Estimate: 1,200-1,600 Java lines of decision code in core (inferred) against 2,439 Python lines moved; the squad part (~420+300) is the optional second half (question 3).

New mcb-core unit `combat` (package `com.vulpine.mcb.core.combat`; deps: base, nav for `Entity/EntityView`, supply not needed). One implementation each:
- `Weapons` (tables + `kill ticks`), `Tactics` (profiles, `ordered/forced/hunt/ranged`), `Hostiles` (shared with `RouteReflex.HOSTILES`). Move the pure `CombatLogic.Tactic` record here (it already has no Minecraft types), keep `parseTactic` in body.
- `Guard` + `DefensePolicy` + sealed `GuardAction` (None, Fight, Arm, Regroup, Shelter, Burrow, WalkAway, Escape): port of `decide`.
- `Burrow` (plan over `WorldView`, run through `Body`), `Pursuit` (tick windows), `TargetPicker` (find/hunt/_threat/commit: one picker used by guard, attack job and gather hunt).
- `Squad` (`plan()`, roles, strategy, leader, medic heal) and `TeamState` (teams, roles, strategy, directive per body; foe claims via `ClaimTable` with a new `ClaimKey.foe(uuid)`).
- Ports: `CombatBody extends Body` (`fight(FightSpec)`, `retarget(uuid)`, `escape(EscapeSpec)`, `consume(Use)`), `MatchView` (participants, waveMobs, teamMobs, mode, state, wave_index). `base` is frozen, so these live in the unit.
mcb-body glue (no logic): `CombatBodyAdapter` over the existing `BodyEntity` tasks and `ConsumeTask/BodyPotion`; `ArenaMatchView` (reads `ArenaMatch`, ~60 lines, in `arena` package); a `GuardLayer` evaluated in `BodyRuntime.preTickTail` next to `tickReflex` (BodyRuntime.java:281; thin delegation only, BodyRuntime is 1,431 lines); job kinds `attack` (targets arena|player|mob|hostile) registered in `JobKinds.defaults` (JobKinds.java, currently only `ScriptJob`); admin ops `team_set`, `team_strategy`, `directive`, `defense_set`; job snapshot carries the Tally and the board state for the captain.
Needed engine change (the only non-glue one): the fight op must be retargetable without ending. Today `FightTask` has a fixed `requested` uuid and ends to be re-asked; add `retarget(uuid, anchor, leash)` so squad weights act every tick (this is the DECISIONS.md:743 preemption).
Simulator needs (sim has no entities today; grep verified): `SimMobs` (position, health, speed, melee/ranged damage per Weapons table), `SimEntityView`, `SimBody implements CombatBody` (approach, strike with weapon dps, take damage, die), `SimMatch implements MatchView` (waves, teams). Port the Python tables from `tests/test_companion_defense.py` (416), `test_companion_squad.py` (403), `test_companion_attack.py` (650), `test_companion_combat.py` (494), `test_companion_pursuit.py` (159), `test_companion_burrow.py` (206) as JUnit cases; the sim can check decisions and a squad-vs-solo wave count, but NOT fight fidelity (crits, shields, projectile hits): those need the arena (`raid-ladder`, 2v2) live, run by the orchestrator.

## 4. PORT-WORLD, file by file

None of these has a Java reader. The live Java world access already exists: `LiveWorld` (reads loaded chunks, null if unloaded, never loads; LiveWorld.java), `WorldWatch` (every block change in a watched box), `RegionDump` (`region_dump` op), `KnowledgeDump`.

| file (lines) | stores / computes | readers | fate |
|---|---|---|---|
| awareness.py (154) | `Awareness` presets legacy/visible/chunk/sections (9-98); `check()` live sensor check (101-154) | bridge:521, companion_body:52, companion_session:330, dashboard_runs, natural, navigation_goal, run_config, run_launch, spatial_memory, 4 scripts, cli | `Awareness` STAYS transitionally (90): it is the spawn/natural_start payload Java `AwarenessConfig` parses; dead once natural/hill (Python nav) go. `check()` (64) DEAD (`awareness_check` op verifies a sensor nothing will read). **Done Dec 19 (D2):** presets and `check()` deleted; `Awareness` is the one standard profile. |
| memory_policy.py (41) | `MemoryPolicy` mode current/session/persistent + MB budgets | spatial_memory, companion_body, session, run_config, run_launch, natural, dashboard_runs, cli, multi_build_session | DEAD with SpatialMemory. |
| map_change.py (65) | "did geometry under a route change" (`changed`, `route_cells`) | native_driver, navigation_segmented | REPLACED by Java nav (navigator re-reads the live world each step, arch.md decision). |
| observation_worker.py (137) | bounded lane that ingests observations into memory off-thread | navigation_segmented, multi_build.py:164 | REPLACED (no memory to ingest into). |
| pathing_grid.py (295) | compact section grid of palette ids, `GridView` | body_search, planner_map_transport, spatial_memory | REPLACED by `LiveWorld`. |
| section_codec.py (114), spatial_archive.py (274) | sqlite section rows, merge, recall | spatial_memory; benchmark-section-merge.py, bench-pathing-grid.py | REPLACED (remembered terrain is optional and later: a Java `WorldView` decorator, not this). |
| spatial_memory.py (603) | `SpatialMemory` (ingests `/policy` terrain_sections into the grid + archive; `cells`, `recall`), `world_archive` path/identity (68-105) | companion_body, companion_session:339, natural, multi_build_session, planner_parity, 3 check scripts | REPLACED by `LiveWorld`. `.cells` readers named: burrow plan, build_runner, companion_body.observe/standable. |
| planner_map_transport.py (398) | uploads planner map frames (begin/palette/section/commit) | planner_session only | REPLACED: arch.md "no uploaded planner map". Java `PlannerMap` upload ops become dead on the Java side too (flag for the nav wave). |
| place_graph.py (446) | in the SAME sqlite file: `places` (home, base, death, named), `connections` + Dijkstra `route`, `containers`, `sightings`, `facts` (`Knowledge`) | companion_body:68,1208; session (home/death/base, place intents); build_runner:2094 (`Knowledge` "entrance" facts); gather_runner:177-184, 789-796; multi_build_session | SPLIT: named places (20-72, 168-249 ~135) MOVE to a small Java `PlaceBook`; containers (146-167, 22) REPLACED by `SupplyLedger` (learned from action results, core/supply); sightings (115-145), connections/route (250-353), `Knowledge` (354-446) DEAD (~289). |

What stops working if removed (verified from code):
- `runtime/world-memory/world-<date>.sqlite3` (63 MB, 77 MB; `-wal/-shm`; also per-bot `runtime/bots/<name>/world-memory`, companion_host.py:1026): ONE file carries terrain sections AND the place graph. Removing it: (a) remembered terrain beyond loaded chunks, used only as planning hints (optional per arch.md); (b) places "home/base/death" and named places, so `goto place`, the guard's shelter/base logic, death recovery; (c) known chests across sessions, item sightings for gather re-finds, "entrance" facts for build. Per-world persistence is gated off for restored seed worlds anyway (companion_body.session_archive:2896-2908). Do not delete the existing files (runtime is shared with D:\mcb); just stop writing.
- `config/stepc/awareness-sections-64.json` (radius 64, +-48 vertical, entity radius 64, 32,768 cells per 5 ticks): read by companion_body.py:2962, companion_session.py:59, run_config.py:225, scripts/frozen-comparison.ps1:7, tests/test_run_launch.py:538. Removing it: the Python guard/attack loop would see mobs only to 8 blocks (legacy default) and the `terrain_sections` batch to Python stops. Java combat reads `EntityView` directly, so after the port nothing needs it; the Python natural/hill comparison runs would lose their sensor profile (see section 5).
- Per-run `awareness` in run records is hashed into run identity (`run_launch.py:206`; DECISIONS.md:465 "the awareness payload (and so the world-memory namespace)"): dropping the key changes record shape, not old records.

## 5. KEEP modules that import these: smallest cut per edge

- `bridge.py` -> `awareness`: `Awareness` (lazy, `_legacy_awareness()` 520-523, used at 333-334 to refuse non-legacy awareness on the pre-carpet `natural_start` path). Cut: delete the function and lines 333-334 (that branch has no companion caller); `_natural_carpet` keeps forwarding the payload until the Java spawn drops it.
- `cli.py` -> `awareness` (module: `Awareness.resolve/from_payload/__dataclass_fields__`, `check`, cli.py:316-345, 357-359), `memory_policy` (`MemoryPolicy.from_payload`, :353,377), `movement_policy` (`MovementPolicy.from_payload`, :354,382), `profiles` (`load_profile`, `apply_profile`, :119-126). Cut: delete the `awareness` subcommand group (166, 316-345, 540) and the `natural` command's memory/movement/awareness arguments together with natural's `segmented_goal`/`v8_goal` entrants (those need the Python nav being deleted); keep a `natural` Baritone-vs-Java-goto form only if wanted.
- `dashboard_runs.py` -> `Awareness` (47,297,479,806), `MemoryPolicy`/`MovementPolicy` (48-49,298-299,480,807), `PROFILE_TYPES = ("awareness","movement","memory","terrain")` (18): Cut: remove `awareness` and `memory` from `PROFILE_TYPES` and the four loaders; the profile pickers for them disappear from the lab UI (docs/LAB_UI.md update).
- `natural.py` -> `Awareness`, `MemoryPolicy`, `MovementPolicy` (21-27), `spatial_memory.MapArchive/MapIdentity/SpatialMemory` (34), `navigation_goal`: it is the Python-nav comparison harness; it dies with the segmented/v8 entrants, not edge by edge.
- `run_config.py` -> `Awareness` (16,136,196-201,229,406,804), `MemoryPolicy` (19,206-211,254,411,811), `MovementPolicy`, `profiles.apply_profile/load_profile` (580). Cut: drop `body.awareness` and `planner.memory` from the schema and bump the schema version (the config is "versioned"); `_validate_fields(...,"body.awareness")` and `from_payload` calls go. Saved presets carrying those keys must be migrated or rejected loudly, no silent default.
- `run_launch.py` -> `Awareness`, `MemoryPolicy`, `MovementPolicy` (186-188); record fields `awareness`, `planner.movement`, `planner.memory` (206-214). Cut: delete the three keys from the natural family record.
- `run_provenance.py:274` -> `tactical`: `CANDIDATES, INSTRUCTIONS, PROFILE` (builds `available_profiles: {"tactical": ...}` 292-298). If `tactical` stays (recommended default of question 2 is delete): no change. If the C1 chain is deleted: remove that block and key.
- `screening.py:16` -> `CANDIDATES, INSTRUCTIONS, summary`; `screen_fixtures.py:12` -> `CANDIDATES, PROFILE`; `tandem.py:16` -> `TacticalController, summary`; `model_execution.py:25` -> `TacticalController` (also needs `control_loop`, `execution`). All go together or none.
- `companion_coordinator.py:27` -> `companion_combat as combat`, used once: `combat.WEAPONS` (:732) to strip non-weapon names from LLM orders. Cut: drop the import; the `tactic` intent schema checks an item-id pattern and the Java `directive` op refuses a non-weapon with a reply the coordinator already logs as `skipped_orders`.
- `companion_intents.py:13` -> `companion_team`: `MAX_TTL_S, TACTIC_MODES`. Cut: define both constants in intents (they are wire-contract values) before deleting `companion_team`.
- `companion_fleet.py:31` -> `TeamBoard`; `companion_host.py:46` -> `DEFAULT_DIRECTIVE, TacticDirective`, `:1012` -> `DefensePolicy`; `gather_plan.py:17`/`gather_runner.py:38` -> `companion_combat` (`hunt_weapon`, `tactic`, `weapon`): not KEEP-to-PORT edges but they pin deletion order (below).

## 6. Deletion list and order (each step ends with `pytest -q` and `ruff check` green; tests go with their module)

Cross-checks first: `multi_build.py` and `multi_build_session.py` are NEW files in this tree (not in py_inventory; inferred: other session's uncommitted work) and import `spatial_memory`, `memory_policy`, `place_graph`, `session_archive`, `observation_worker`; they must be superseded by the Java `job_start` first.
1. Dead lines, no importer: `arena_roles.default_roles` (+ test cases at tests/test_arena_roles.py:81-92), `companion_combat.can_shoot` (+ test line 490).
2. Java: land `combat` unit, `attack` job, guard layer, team/directive ops, `PlaceBook`; qualify live (arena `raid-ladder` solo arm, 2v2, an auto-defence trial). Python untouched.
3. Switch `companion_host`/MCP `attack` and the guard to Java ops; remove `Session.attack/_attack_loop/_directive_move/_squad_plan/threat/_decide/defend/_fight/_escape/_walk_away/_regroup/_shelter/_arm/_burrow` (companion_session.py 817-1207, 1265-1700). Session is PORT-JOB and may be deleted whole by that wave instead.
4. Delete `companion_attack`, `companion_burrow`, `companion_pursuit`, `companion_squad`, `companion_defense` with tests/test_companion_attack.py, test_companion_attack_job.py, test_companion_burrow.py, test_companion_pursuit.py, test_companion_squad.py, test_companion_defense.py (3,291 lines of tests).
5. After gather moves (its hunt uses `companion_combat`) and the coordinator edge is cut: delete `companion_combat` + tests/test_companion_combat.py.
6. `companion_team`: first move constants to intents (section 5), point fleet/host/coordinator at the Java team snapshot, then delete it + tests/test_companion_team.py. `arena_roles` stays (lab).
7. C1 chain (decision pending, question 2): `tactical`, `tandem`, `model_execution`, `screening`, `screen_fixtures`, `run_provenance` block, cli `export-screening`/model commands, scripts/audit-model-smokes.py, tests test_tactical, test_model_execution, test_screening, test_screen_fixtures, test_model_audit.
8. After nav wave removes `native_driver`, `navigation_segmented`, `planner_session`, `body_search`: delete `map_change`, `observation_worker`, `planner_map_transport` (+ test_planner_map_transport 453, test_observation_worker 241).
9. After `companion_body`, `companion_session`, `natural`, `multi_build*`, `build_runner` (Knowledge), `gather_runner` (containers, sightings) and scripts (bench-pathing-grid, benchmark-section-merge, check-spatial-navigation, check-hill-navigation, planner_parity) no longer import them: delete `spatial_memory`, `spatial_archive`, `section_codec`, `pathing_grid`, `place_graph` with test_spatial_memory, test_world_memory, test_spatial_archive, test_section_codec, test_pathing_grid, test_place_graph.
10. Last: `awareness`, `memory_policy` after section 5 edits to cli, dashboard_runs, run_config, run_launch, natural, bridge; tests test_awareness, test_awareness_sections, test_memory_policy, test_run_launch/test_run_config updates. Then Java: drop `AwarenessSensor/SectionScheduler/PolicySensor terrain batch/PlannerMap upload` ops (nav wave owns this).
Test volume leaving with the group: about 6,500 lines (list above).

## 7. Open questions for the architect

1. Where does the guard live? Recommend: an always-on per-body layer in `BodyRuntime` (evaluated before the job's tick, settings by `defense_set`), not a job; this replaces the host guard that today interrupts jobs through `bridge.state()` polls.
2. The C1 model chain (`tactical`, `tandem`, `model_execution`, `screening`, `screen_fixtures`): delete or freeze? Recommend delete: it needs the Python control loop that is going, its evidence is archived under results/, and it is not captain/chat. (Inferred: I did not read the G3/G4 gate docs.)
3. Port the squad (`companion_squad` + team strategy/focus/peel/medic, ~720 lines) now or later? Recommend later: port guard, hunt, tactic, burrow, pursuit and the attack job first (about 1,700 Python lines); port squad as an option behind `solo` only to re-run the ROADMAP.md:68 `raid-ladder`/2v2 test, since the measured squad lost to three bots on auto and the medic is user-banned until it matches. Delete it if the rerun shows no gain.
4. `tactic` directive modes (auto, focus, protect, regroup, split, kite, hold, flank): keep all eight wire names? Recommend keep the names and TTL contract (the captain prompt and MCP depend on them), implement them as weights/anchors in `TargetPicker`.
5. Places: a Java `PlaceBook` (name -> cell, JSON per world, home/base/death/named) and drop the connection graph, sightings, container table and `Knowledge` facts? Recommend yes; chests and stations are re-found by `KnowledgeDump`/`RegionDump` scans and the `SupplyLedger`, and `goto place` walks straight (no hop routing).
6. Awareness: remove from Python run records and the spawn payload, with Java using its own default? Recommend yes, together with retiring the `segmented_goal` and `v8_goal` natural entrants; keep Baritone vs Java `goto` as the natural comparison. This is the nav wave's call; I only cut the edges listed in section 5.
7. Remembered terrain beyond loaded chunks: confirm not ported at all now, and the existing 140 MB of sqlite under `runtime/world-memory` is left in place (shared runtime) and only pruned later by the lab prune tool. Recommend yes.
8. Role assignment: roles come from the lab (`arena-hunt --role`) or the captain via `team_set`; Java defaults (first = vanguard, last of three = medic) only if none given. Recommend this, with kit loading staying in `arena_roles.py` and kits delivered by the existing `arena_kit` op.
