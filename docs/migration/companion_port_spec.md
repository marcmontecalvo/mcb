# Companion layer port spec (worktree D:\mcb-wt\multi-build)

Method: read the code at the cited lines (verified) or only the function outline of a file (marked "inferred").
Scope files and sizes: companion_session 1852, companion_jobs 953, companion_fleet 906, progress_watch 226 (the 4th
PORT-JOB file), companion_body 3036, companion_host 1299, execution 614, navigation_runner 383 (the 4th MIXED file),
companion_team 590, companion_intents 618, mcb_mcp 924, companion_api 626 = 12,027 lines.
Tags: (a) world behaviour -> Java, (b) glue that stays, (c) dead/superseded. "(a-combat)" = behaviour that moves to
Java but belongs to the combat/defence port, not sized here. "(a-unit)" = behaviour already owned by a Java unit
spec (nav, reach, supply, building); nothing is translated line by line.

Two facts that shape everything:
- The queue is per bot, not per fleet. `Host._queue` (companion_host.py:388-424, 806-821) holds one bot's jobs and
  one worker thread runs them one at a time; `Fleet` (companion_fleet.py:90-460) is only a registry plus event
  relay, team and chat routing. There is no fleet-wide job queue today.
- Jobs and bodies are 1:1 in Python (one `Session` = one bot, one running job). Java `JobHub` is N bodies : 1 job,
  a body in at most one job (JobHub.java start/join/requireFree). The Python job id and intent must become a Java
  job id plus `bodies`.

## 1. What each file does today

### 1.1 companion_session.py (1852): `Session` = one bot's body, memory and job runner

| Lines | n | Group | Tag |
|---|---|---|---|
| 1-92 | 92 | imports, constants (FOLLOW_SLACK=1.0, FOLLOW_WAIT_TICKS=5, FOLLOW_RETRY_TICKS=20, BUILD_OFFSET=(3,0,2) at 69-72) | (c); constants move into the Java kinds |
| 93-178 | 86 | `_outcome`, `_fight_step`, `_stalled` fight/stall helpers | (a-combat) |
| 179-199 | 21 | `JobCancelled`, `JobFailed`, `Defend` exceptions used as control flow | (c): a Java job ends with a status and reason |
| 201-259 | 59 | runtime dir, atomic state file, `read_state`, `world_spawn` from level.dat | (b) |
| 260-315 | 56 | `SayClient` (POST /say) | (b); becomes one `say` call in the client |
| 316-361 | 46 | `open_host_bridge`, awareness, world-memory and places factories, vanilla knowledge | (c) |
| 362-380 | 19 | `template_path(name)` -> builds/<name>/build.json | (b); the build payload carries the path or name |
| 381-392 | 12 | `HostBody` | (c) |
| 393-510 | 118 | `_short/_where/_night/_counts`, `Session.__init__`, directive get/set | (c); directive goes to Java with `tactic` (combat) |
| 511-555 | 45 | `start`, saved-position helpers | (b) |
| 556-645 | 90 | `spawn_position`, `_spawn` (spawn op, keep_state), `respawn` (death place, respawn at world spawn), `_new_death` | (a): respawn-at-spawn and death place are body lifecycle; see Q3 |
| 646-699 | 54 | `halt` (cancel_route + release), `close`, `_despawn`, `idle` heartbeat | (b), mostly replaced by `job_cancel` and `despawn` |
| 700-726 | 27 | `_dress` (wear once per gear change), `health()` | `_dress` (a): Java auto-wear on inventory change; `health` (b) |
| 727-752 | 26 | `_keep_position`/`_save`: last good dry stance saved for restart | (a) if Q3 says Java persists it, else (b) |
| 753-816 | 64 | `snapshot` (status body), `record_progress` (progress.json), `say`, `list_places`, `remember_place` | (b) |
| 817-1208 | 392 | defence: policy, `threat`, `defend`, burrow, consume, support, fight, escape, regroup | (a-combat) |
| 1210-1235 | 26 | `run` dispatcher, `knowledge`, `_seen` (named player's position, else the asker's) | (c); `_seen` logic moves into follow/goto payload resolution |
| 1236-1263 | 28 | `goto` | (a): becomes the Java `goto` job; place/player resolution stays (b) |
| 1265-1696 | 432 | `attack` and its loop | (a-combat) |
| 1698-1735 | 38 | `follow` | (a), see section 3 |
| 1737-1852 | 116 | `gather`, `build`, `_flush` glue over run_gather / build_job | (c): Java `gather` / `build` kinds |

Totals: (a) 195, (a-combat) 910, (b) 323, (c) 424.

### 1.2 companion_jobs.py (953): "build this" = materials -> gather -> build
| Lines | n | Group | Tag |
|---|---|---|---|
| 60-300 | 241 | food/scaffold top-up (FOOD_KEEP=16), stored-item tally, `_load`, `_make_room`, `_keeping` | (a-unit) supply + building |
| 303-380 | 78 | `load_vanilla_pack`, `PhaseClock`, `JobReport` | (c): Java loads the knowledge pack; phases and timing are in the job snapshot |
| 382-565 | 184 | materials_of/left, phase_left, withdraw plan, read_chests, junk and stow, refill notes, `_take` | (a-unit) supply (SupplyLedger) |
| 566-916 | 351 | `build_job`: starter pickaxe phase, gather, `run_build`, MAX_REFILLS=40 refills, protected template cells | (a-unit) building (BuildBoard/BuildOrder phases) |
| 917-953 | 37 | `protect` | (a-unit) |
Totals: (a-unit) 812, (c) 141, (b) 0. Cross-check against build_flow.md that starter phase and refill loop exist in the build unit.

### 1.3 companion_fleet.py (906)
| Lines | n | Group | Tag |
|---|---|---|---|
| 1-89 | 89 | `is_group_address`, `Member` (per-bot Host + talker + stop hooks) | (b) shrinks: no Host |
| 90-334 | 245 | registry (`ids`, `member`, `bots`), attach/detach host events, event relay thread, bot-speech mirroring | (b) |
| 335-387 | 53 | `next_id`, `add`, `remove` | (b): add = `spawn` op + Member, remove = `despawn` |
| 388-430 | 43 | `restart` (rebuild Host, keep chat mode) | (c) for the Host rebuild; chat-mode carry-over (b) |
| 436-457 | 22 | `shutdown` parallel close | (b) |
| 459-496 | 38 | `call` routing, `_stop_all` (fan-out stop, merges replies) | (b); `_stop_all` becomes one cancel of every running job |
| 498-577 | 80 | status, chat_mode, `note`, events merge, `wait_job` routing | (b) |
| 579-656 | 78 | trial, teams, directives, push_match_snapshot | (b), trial is a lab op |
| 657-906 | 250 | team_say, talker handoff, `hear` (group address, chat) | (b) LLM/chat |
Totals: (b) 691, (c) 215 (Host rebuild, Host/Session coupling, wait_job route, trial plumbing). (a) none.

### 1.4 progress_watch.py (226): stall rule (5 s), `StallError`, `BodyDied`, `WatchedBody`, `no_placing`
All (c): ported as base `StallWatch`. Python users (build_runner, gather_runner, site_prep, tree_removal, companion_body,
host, session) are deleted by the build/gather/nav waves; `BodyDied` is imported by host and session.

### 1.5 companion_body.py (3036): see section 5 for the call analysis
| Lines | n | Group | Tag |
|---|---|---|---|
| 1-208 | 208 | imports, constants, NATURAL_MOVEMENT / DIG_TERRAIN (164-208) | (c); run_config.py:17 still imports the two policies, fix there |
| 210-466 | 257 | dead_end, scaffold reach, `places_from`, stance_eye: Python twin of `reach` | (c) (a-unit reach) |
| 468-733 | 266 | StuckGuard, `_GotoController`, `_fresh_idle`, build-break rules | (c) (a-unit nav) |
| 735-1100 | 365 | class core: observe, inventory cache, food/health, world/find_blocks/_scan (memory-backed), settle | (c); a state read replaces the few that stay |
| 1099-1466 | 368 | op wrappers: `_await`, `op`, place/use/break/craft/furnace/equip/eat/drink/consume/container, `go_to`, `walk_far`, fight/escape/trial/arena_*/wear | mostly (c); trial and arena_* (b) lab; fight/escape/consume/throw (a-combat) until the combat job lands |
| 1467-1830 | 364 | planner terrain, `_navigate`, `_hop_toward`, `walk_to` | (c) nav |
| 1831-2132 | 302 | drops, walk modes, `pillar_to`, `dig_to` | (c) nav/gather |
| 2134-2829 | 696 | stances, prop stances, sound/walkable/reach, `goto_stance`, `escape_hole` | (c) reach/nav |
| 2830-3036 | 207 | `open_bridge`, `companion_world`, `session_archive`, `await_sampled_stream`, `start_session`, `end_session` | `open_bridge`/`await_sampled_stream` (b, ~40); rest (c) |
Totals: (b) 120, (c) 2916.

### 1.6 companion_host.py (1299)
| Lines | n | Group | Tag |
|---|---|---|---|
| 1-64 | 64 | imports, constants | (b) trimmed |
| 65-187 | 123 | `Host.__init__`, directive, say_raw, start/shutdown | (b) |
| 188-227 | 40 | `call`: validate, authorize (`authorized`, `may_attack_players`), error shaping | (b) |
| 228-327 | 100 | knows, wait_job, subscribe, events, trial, note, `status` (job + queue + explanation + defense + tactic) | (b) |
| 328-387 | 60 | `_dispatch` (all intents) | (b); this is the MCP path's last hop |
| 388-448 | 61 | `_submit` (job record, `when`, key idempotency), `_stop`, `_cancel_all_locked` | (c) -> JobHub queue and cancel ops; key idempotency stays (b, ~15) |
| 450-484 | 35 | `_on_worker` mailbox (SQLite thread affinity) | (c) |
| 485-631 | 147 | `_emit`, `_finish`, `_prune`, `_progress` (throttled job_progress), `_brief`, `_explain` (581-618), `_publish` | (b) except the throttle (c): ~115 (b), ~30 (c) |
| 632-661 | 30 | `_on_poll` cancel-by-exception hook | (c) |
| 662-722 | 61 | `_guard`, `_defend` | (a-combat) |
| 723-931 | 209 | worker loop, open/close session, `_execute`, `_halt`, `_idle_tick`, `_recover` (908-926), `_lose` | (c); recover/respawn (b ~40) |
| 937-1299 | 363 | `load_bot`, profile, `session_factory` 1003-1041, `member_factory` 1044-1076, adapters, lobby publisher, `main` | (b) lab/launch; session_factory (c) |
Totals: (a-combat) 61, (b) 848, (c) 390. The `_explain` strings ("Stalled on ...", "Idle at ...") feed chat and MCP status: keep.

### 1.7 execution.py (614) and navigation_runner.py (383): lab files, not companion logic
execution.py: 25-163 `RecordedBridge` (lab, 5+ importers: baritone_runner, natural, episodeproof, check-*), 164-227
`C1Controller`, 228-241 `terminal_event`, 242-337 `PolicyMapRecorder`/`policy_state`/`record_pending_policy` (callers: control_loop,
native_driver, companion_body, navigation_runner, model_execution: dies with nav port, model_execution needs a check,
inferred), 338-432 run_controller, 433-614 `qualify_execution` (lab).
Totals: (b) 480, (c) 134. navigation_runner.py: all (b) lab course/reset qualification; `_new_identity` (75-97) clears
events/samples/GC and resets policy_memory for companion_body, session and multi_build_session: needed only by the
deleted callers, so it becomes lab-only. Totals: (b) 383.

### 1.8 companion_team.py (590), companion_intents.py (618), MCP path
- companion_team (outline read, inferred split): `TacticDirective` 43-130 (parse/expire/to_dict; payload for Java, (b) 88);
  `BotCombatState` 132-163 and `TeamBoard` live-state parts (`update_bot_state` 337-374, `claims_for` 376-391, `healths`
  392-406, `squad_*` 411-435, roles) ~170 lines: (a-combat) becomes Java target claims; roster/`set_teams`/plan/strategy/
  messages/snapshots 184-336, 436-590 ~330 lines stay (LLM coordinator input). Totals: (a-combat) ~170, (b) ~420.
- companion_intents: all (b). INTENTS table 56-247, `JOB_INTENTS`/`INSTANT_INTENTS`/`UNTRUSTED_INTENTS` 248-251, validators 273-557,
  Actor/auth 557-618. Gets `bots` (multi-bot build/gather) and `when` extended with `replace`.
- MCP path: `mcb_mcp._call_intent` (730) -> `RuntimeClient.call` (503) -> `ApiClient.call` (companion_api.py:503, POST /call, handler
  `_post` 265-323) -> `Fleet.call` (459) -> `Host.call` (188) -> `_dispatch` (328) -> `_submit` (388). `mcb_mcp` (924) and `companion_api` (626): all (b),
  unchanged; the reply shape `{ok, result|error}` and job dict (`id,intent,args,state,progress,result,error`) must not change.

Grand totals: (a) 1,007 non-combat + 1,141 combat; (b) 5,433; (c) 4,446 (sum 12,027).

## 2. Intents

Source: companion_intents.INTENTS 56-247. All trusted intents need `authorized(actor)` except `status`, `list_places`
(UNTRUSTED_INTENTS 251). `attack` of a player needs `may_attack_players` (host.py:215-226).
Python job fields kept for compatibility: `{id, intent, args, state queued|running|succeeded|failed|cancelled, progress{stage,done,total,detail}, result, error}`.

| Intent | Today | Replaced by | Python needs from Java |
|---|---|---|---|
| goto | Session.goto 1236: place -> `body.go_to(name)`; player -> `_seen` -> `feet_cell`; else cell; `walk_far(goal, radius)`; failure text "I could not get to X; I stopped at P" | job kind `goto {target:{pos}|{player}, radius}` (`Goal.Near`, see 3.3). Place names resolved in Python to pos (companion_places). | snapshot `{stage:"walking", detail, goal, end_pose, reason}`; reasons from nav (`unreachable no_spot no_progress stuck cancelled refused`) |
| follow | Session.follow 1698 | job kind `follow {player, distance}` | `{stage following/waiting/lost sight, gap, seen, last_seen:[x,y,z], target_dimension}` |
| gather | Session.gather 1737 | job kind `gather {item, count}` (arch: gather unit "later") | `{stage planning/gathering, done=held, total=count, detail "N tasks", result {item,held,gathered,tasks}}`; failure `{stop, last_failure}`; refusal "I know no group of items called X" / "no way to Y" arrives as `job_start` `bad_request` + detail |
| build | Session.build 1797 (origin default = feet + (3,0,2) when omitted) | job kind `build {template, origin, rotation, bodies}`; the client computes the default origin from `/state` | `{phase, done=placed, total, milestones[site_ready, structure_done], shortfall{item:n}, failures[], foreign[], bodies{id:{status,reason}}}`; result `{template,origin,placed}`; failure text from `stop` + shortfall |
| attack | Session.attack 1265 | job kind `attack` (combat spec) | result `killed/lost/invulnerable/won/stopped` with kills, hits, crits, shots, damage |
| stop | `Host._stop` 425: cancel running + clear queue, defence rests DEFENSE_REST_S; `bot=ALL` fan-out (fleet 477) | per bot: `job_leave` (job continues with other bodies) + drop the bot's queued jobs; ALL or a job's owner: `job_cancel`; defence rest = a Java `rest_until` set by a `tactic`/`rest` op | reply `{stopped: job_id|None, cancelled:[queued ids]}` |
| status | `Host.status` 305: bot, session state, snapshot (position, health, food, inventory, players with distance, tick), active job, queue, last_failure, defense, tactic, explanation | Python composes: `GET /state` (body) + `GET /jobs` (running/queued with snapshots) + its own session/last_failure | `/state`: body pos/health/food/inventory, `visible_entities` (players); `/jobs`: per job `kind,status,bodies,state{stage,detail,done,total}`, queued ids; stall age (see below) |
| job_status | deep copy of the Host job record | `GET /jobs?id=` for running ones; Python keeps a bounded record of finished jobs (64) for wait_job | `status`, `state`, `reason`, plus end tick/time |
| wait_job (MCP tool) | `Host.wait_job` condvar on job state | Python polls `GET /jobs?id=` (or reads `job_ended` events) | `job_ended {status}` event, ordered |
| say | `SayClient` POST /say, as the named speaker | unchanged HTTP call, ops stay | none |
| team_say / team_status / tactic / defense | Host `_dispatch` 333-373; TeamBoard + directive | Python TeamBoard roster/plan stays; `tactic` and `defense` push a payload to Java combat (`tactic` op, `defense` op), not a job | `tactic` read-back, defense settings |
| list_places / remember_place | PlaceGraph via worker thread (356-363) | `companion_places` JSON (section 5); remember with no pos uses `/state` position | none |
| add_bot / remove_bot / restart_bot / set_chat_mode / set_teams / list_bots | `Fleet.add/remove/restart` (344-430), ApiClient 528-590 (not in INTENTS: MCP tools in mcb_mcp 264-380) | add = `spawn {name, keep_state, coexist, extended_observation, awareness}` + a Member; remove = `job_leave` then `despawn`; restart = despawn + spawn; list_bots = Fleet registry + `GET /jobs` | spawn/despawn acks (`spawned`, `despawned`); body ready via `/state` `body_state` |
| `when:"now"|"queue"` | `now` cancels running and queued then enqueues (host.py:395-396) | `job_start {replace:true}`, or `when:queue` -> hub queue (Q1) | `job_queued` event |

Stall explanation: `_explain` (host.py:581-618) says "Stalled on X" when no progress for STALL_SECONDS and the stage is not in QUIET_STAGES. Java owns
the stall rule now (StallWatch); expose `stalled:true, idle_ticks` in each job's snapshot so Python only prints it.

## 3. Follow

### 3.1 Exact behaviour today (`Session.follow`, companion_session.py:1698-1735, verified)
- Args `player`, `distance` (schema 2..8, intents.py:177-181). Setup: `target = FollowTarget(name)`; `_seen` (1227-1234): the visible player by name
  (case-insensitive, `find_player` follow.py:29-39 over `visible_entities`, type `minecraft:player`), else the asker's own position if
  the asker is that player. No sighting -> `JobFailed("I can't see <name>")`; nothing else is checked, so a bot cannot be told to follow someone out of sight.
- Loop (1709-1733), forever, until cancelled: read `/state`; `seen = target.locate(state)`; if seen, `last_seen=(pos, tick)`; `gap = dist(body.position, last_seen.pos)` (3D euclid, feet vs raw position); no body position -> `BodyDied`.
- `gap > distance + FOLLOW_SLACK (1.0)`: stage `following`, detail "<gap> blocks from <name>[ (out of sight)]", then `body.walk_to(feet_cell(where), radius=distance)`
  (companion_body.py:1829: `_stand_y` for the goal y, `_navigate` with `goto_wall_s`; arrival when within `radius`); a failed walk waits `FOLLOW_RETRY_TICKS = 20`.
- `gap <= distance + 1.0`: stage `waiting` (seen) or `lost sight` (not seen), then `wait_ticks(FOLLOW_WAIT_TICKS = 5)`.
- Re-target rule: each iteration issues a new walk to the player's current feet cell; inside a walk, `FollowTarget.update` (follow.py:52-62, called per
  observation by native_driver.py:735-737) moves the goal only when the player's feet cell differs from the controller goal by `RETARGET_BLOCKS = 2.0` or more.
  `feet_cell` (22-26) = floor(x), floor(y+1e-6), floor(z) (a slab top counts as that cell).
- Unreachable: `walk_to` returns False (unreachable / no progress / the `goto_wall_s` wall, 90 s inferred from GOTO_WALL_S=86) -> wait 20 ticks, plan again; no limit, no job failure.
- Player out of sight (far, behind terrain, logged out): keeps the last seen position, walks there, then `lost sight` waiting at that spot; resumes the moment the player is seen again.
- Dimension change: nothing handles it (`dimension` appears nowhere in follow.py or Session.follow). The player leaves `visible_entities`, so it reads as "out of sight": the bot walks to the last seen cell (e.g. the portal) and waits there forever. Only `attack` mentions dimensions (session.py:1269, "lost").
- Death: `BodyDied` ends the job `failed: died`. Cleanup `finally`: `body.follow = None`.
- Defence interrupts via `Defend` (host `_execute` 833-845) and the job re-runs after the fight: follow restarts from `_seen`, so it can fail "I can't see X" after a fight if the player left sight. Not ported as is; in Java the job keeps its target.

### 3.2 Java `FollowJob` (mcb-core `job`, plain Java; the kind is registered in `JobKinds.defaults`)
Payload `{player, distance (2..8, default 4), hint?:[x,y,z]}` (`hint` = the asking player's position, replaces `_seen`'s actor fallback). Ports it needs
beyond `Body`: `Players.find(name) -> Optional<(Pose-like x,y,z, dimension)>` and visibility rule (Q6). `JobFactory.Context` gets `players()` (it has only `world()` and `watch()` now;
`nav.EntityView` has `player` but no player name, so it cannot answer this).
State per body: `lastSeen (Cell+exact pos, tick)`, `walk Action`, `goalCell`, `retryAt`, `lostSince`.
Per tick (follower is the one body; extra bodies may join and each follows the same player at its own spread: `distance + index`):
1. `seen = players.find(name)` in this body's dimension within awareness range; update `lastSeen` if present.
2. `gap = dist(pose, lastSeen)`. If `gap <= distance + 1.0` and no walk runs: status `waiting` / `lost sight`, no action. A running walk is not cancelled here: it starts one block past the distance and the navigator ends it at the distance ("within the goal's radius"), so the body does not start anew for every step of the player.
3. Else if no walk running and tick >= `retryAt`: `body.goTo(Goal.near(feetCell(lastSeen), distance), rules)`. If a walk runs and `dist(feetCell(lastSeen), goalCell) >= max(2, a quarter of the way left)`: `body.redirect(...)` to the new goal, which turns the running walk (not a new `goTo`, which would end it `cancelled`): the body walks on while the new route is planned. `rules` keep the walk from cutting or building in cells another running job owns (`JobHub.ownedByOther`, asked at every plan and edit).
4. Walk FAILED (any reason): `retryAt = tick + 20`; keep the reason in the snapshot (`last_walk_reason`), do not end.
5. Dimension: if `players.find(name)` reports the player in another dimension, snapshot `target_dimension`; end `DONE` is wrong, `FAILED reason target_left_dimension` after the walk to the last seen cell finishes (Q4).
6. `body gone` is handled by the hub (job_body_gone), no `BodyDied` exception.
Snapshot: `{stage:"following|waiting|lost sight", target, distance, gap, seen:bool, last_seen:[x,y,z], last_seen_tick, last_walk_reason, bodies:{id:{status}}}`. Never ends by itself except Q4; `job_cancel` / `job_leave` end it. Tests: sim `SimHuman` that walks away, steps out of sight and changes dimension; assert the redirect count (no thrash within 2 blocks), 20-tick retry, last-seen behaviour.

### 3.3 `Goal` kinds missing (base `Goal` has only `StandOn(set)` and `Reach(target,purpose,state,avoid)`)
1. `Goal.Near(Cell center, double radius)`: stand anywhere with feet within `radius` of the cell (Python `walk_to(pos, radius)` and `walk_far(goal, radius)`; goto radius 1..8, follow distance 2..8). `StandOn` with the radius-8 disc is ~2,000 cells, too expensive for the planner; the navigator needs a distance-based arrival test and a nearest-standable target. Required for goto and follow.
2. Optional: `Goal.Chase(Supplier<Position>)` not needed if FollowJob redirects to a new `Near` (3.2 step 3). Do not add.
3. Optional later (combat): `Goal.Within(entity, range)`; out of scope here.
Note: nav API.md says the bridge op `goto {goal}` exists; docs/BODY_ACTION_OPS.md has no `goto` section yet (grep found 0 matches), so the `goal` JSON shape for `near` must be added there and to `jobs_client` (`stand_on`/`reach` exist at jobs_client.py:186-206; add `near`).

## 4. Fleet / queue model

Today (verified): `Host` per bot holds `_jobs` dict (history, pruned `_prune_locked` 517), `_queue` deque, `_active`/`_current`, `_keys` (idempotency key -> job id), `_cancel_id` for cancel-by-exception, `_events` list with `seq` and `_cond` for waiters. `Fleet` holds members, an event relay thread (`_relay_loop` 263), per-member `chat_mode`, TeamBoard.

Becomes Java `JobHub` state (new, recommended, Q1):
- `queued` list per body, each entry the full `job_start` request (kind, payload, bodies, id). `JobHub.start` with `when:"queue"` and a busy body stores the request and returns `queued`; when the body leaves its job (done, failed, cancelled, stalled) the hub starts the next queued job for it on the same tick (no Python round trip; the baseline measured 26-42% idle in the request cycle). `job_start {replace:true}` = cancel the bodies' running jobs and drop their queues first (today's `when:"now"`). Multi-body jobs: a queued job starts when all its bodies are free (or with those free if `bodies` marks it elastic; Q2).
- Job ids stay caller-chosen (Python `_new_id`), unique per launch (BODY_ACTION_OPS `job_exists`).
- Event ids and the 64 finished snapshots already exist (`GET /jobs`, docs/BODY_ACTION_OPS.md 407). Add `queued` to `/jobs` as `{id, kind, bodies, position}` and events `job_queued`, `job_dequeued`.
Stays as a thin Python view (all in `Host`/`Fleet`): the job dict with `intent,args,actor,key,state,progress`, built from Java events and snapshots; `key` idempotency map; the `explain` sentence; `progress.json` writer (dashboard contract); `events` with `seq` for MCP `wait_events`; `Fleet` registry, chat mode, teams, relay.
Mappings:
- Bot with a queued job + `stop`: today `_cancel_all_locked` pops every queued job to `cancelled` and flags the running one. New: `job_leave(running_job, bot)` (if the job has other bodies it continues) then Java drops that bot's queue entries; Python marks them cancelled when it sees `job_dequeued{why:stop}`. Add a Java op `job_stop {body}` = leave + dequeue (atomic, avoids a race where the next queued job starts between the two calls).
- Cancel a specific job (MCP gives only `stop` today): `job_cancel {job_id}` for running; for queued the same op removes the entry (`job_cancelled` event).
- `stop` with `bot=ALL` (fleet.py:461): Python calls `job_cancel` for each id in `/jobs.running`, or `job_stop` for each body; the existing reply keys `stopped`, `cancelled`, `bots` are rebuilt from the acks.
- Multi-bot jobs: `build`/`gather` args gain `bots:[ids]` (default the addressed bot). `job_join`/`job_leave` serve "bot 2 help bot 1" and "bot 2 stop helping". The Python job record lists `bots`.
- Defence guard: today `Defend` interrupts a job, then re-runs it (host 833-845). In Java the combat job is a hub-level preemption of a body's current job (pause/resume); out of scope here, must be decided in the combat spec before `Session.attack`/`_defend` can be deleted.

## 5. companion_body.py: what still calls it, and the replacement

Callers outside companion_* once nav, build and gather are Java (grep over src, scripts, tests):
| Caller | Uses | After |
|---|---|---|
| companion_session | `CompanionBody` for every intent, `HostBody`, `DIG_TERRAIN`, `NATURAL_MOVEMENT`, `REGEN_FOOD`, `await_sampled_stream`, `open_bridge`, `session_archive` | goto/follow/gather/build go through jobs; attack and defence still call `body.fight/escape/consume/throw_potion/wear/equip/attack_entity/eat/container/observe` (companion_body.py:1321-1466) until the combat job lands |
| run_config.py:17 | `DIG_TERRAIN`, `NATURAL_MOVEMENT` | replaced by Java `NavPolicy`; run_config sends policy name/flags |
| multi_build_session.py (148) | `CompanionBody`, `await_sampled_stream`, `open_bridge`, `session_archive`, `_new_identity`, SpatialMemory, PlaceGraph | superseded by the Java multi-bot build job; delete (inferred) |
| build_runner, gather_runner, native_driver, terrain_steps, build_order_sim, gather_fake, spatial_memory, companion_consumables, follow | type/duck references, docstrings | die with their own port waves |
| scripts/run-build.py, run-gather.py, live_common.py, check-companion-scaffold(-course), -vine-escape, -wading, check-natural-ops, check-scaffold-challenges, check-site-fill | drive `CompanionBody` directly (live qualification of the Python bot) | run-build/run-gather: rewrite as job_start + poll (lab launchers). check-* scripts: delete with the code they qualify, or rewrite to `goto` jobs if the scenario is still wanted (owner decides) |
| tests: test_companion_body (2854), test_companion_session, test_companion_jobs, test_gather_dig, test_phase1_companion_policies, test_plan_sets, test_waypoints, test_world_memory, test_build_runner, test_run_config, test_multi_build_session | | each deleted with its subject, or edited (run_config, plan_sets, waypoints: check which fake body they build) |

Smallest replacement, no new module: extend `src/mclab/jobs_client.py` (267 lines; already has `start_job/join_job/leave_job/cancel_job/job_snapshot/job_index/job_events/region_dump/stand_on/reach/walk_policy/goto`)
with: `spawn(bridge, name, ...)`, `despawn`, `say`, `stop_body`, `queue_job`, `near(...)`, `state_view(bridge)` (position, health, food, inventory, players), and
(for lab) `trial`, `arena_*` ops (companion_body.py:1376-1420). About +120 lines, it only moves data. `open_bridge`/`await_sampled_stream` (companion_body.py:2830-2836, 2924-2938) move to `bridge.py` or a lab helper (about 40 lines).

### Persistent world memory (sqlite) and what breaks if dropped
| Piece | Where | Used by | If dropped |
|---|---|---|---|
| `SpatialMemory` + `world_archive` (map cells, `recall_surroundings`, planner-map snapshot) spatial_memory.py 603, `session_archive` body.py:2882 | `runtime/world-memory/*.sqlite3` per bot (`memory_root` for bots after the first, session.py:335-346) | planner map upload and nearby-block queries (`CompanionBody.world`, `_scan`) | nothing in the Java design (arch.md: no per-bot memory of nearby blocks, no planner map). Breaks lab scripts only: check-spatial-navigation, check-hill-navigation, bench-pathing-grid, planner_parity, natural.py (grep). Delete or keep spatial_memory as lab-only. |
| `PlaceGraph` places (home, death, named, kind/provenance; place_graph.py:74-250) | same archive; `open_places` session.py:349; created in `_spawn` 595 (`home`), `respawn` 610 (`death`), `remember_place` 807 | goto place, list_places, remember_place, "my things are at death", MCP/chat "come home" | the home/death/named-place features vanish: no `goto place`, no death-recovery message. Replace by a 70-line `companion_places.py` JSON file per bot (name -> pos, kind), written on `body_died` (position from the event) and `remember_place`. Connections/`route` (place_graph.py:250-352): no live caller found (grep for `.route(` outside the file: none), drop. |
| container knowledge `save_containers/load_containers` (place_graph.py:146-166), `hydrate_containers`/`flush_containers` gather_runner.py:173-185 | archive | restart keeps chest contents known | bot forgets chests after restart; SupplyLedger re-peeks. Acceptable; if the owner wants them kept, Java persists the ledger. |
| sightings `note_sightings/nearest_sighting` (115-145) and `Knowledge` (354-445) | archive | no caller found outside place_graph.py (grep) | nothing (dead) |
| `companion-state.json` last good position + `companion-defense.json` (session.py:743-751, 818-840) | runtime files | spawn at last good stance on restart; defence settings | respawn at world spawn on every restart; defence settings reset. Keep the position file in Python or Java (Q3), settings move with the combat op |

## 6. Thin Python after the port (rough lines, what each calls)

| Module | Lines | Role / calls |
|---|---|---|
| mcb_mcp.py | ~920 | stdio JSON-RPC; `RuntimeClient` -> `ApiClient` (unchanged) |
| companion_api.py | ~600 | loopback HTTP, `Fleet`/`Host` (unchanged except `/jobs/<id>`) |
| companion_intents.py | ~650 | schemas, validators, Actor/auth; adds `bots`, `when` `replace` |
| companion_host.py | ~450 | `call`/auth/`_dispatch`; job views from `/jobs`; key idempotency; `events` with `seq`; `status` + `_explain`; progress.json; spawn/respawn on `body_died`; `main`, `load_bot`, launch/lobby (trimmed from 1299) |
| companion_fleet.py | ~600 | registry, add/remove via spawn/despawn, relay, chat mode, teams, `team_say`, `hear` |
| companion_team.py | ~420 | roster, plan, messages, `TacticDirective` payloads; target claims/health state in Java |
| companion_places.py (new) | ~70 | JSON places per bot |
| jobs_client.py | ~390 | thin ops client (section 5) |
| execution.py, navigation_runner.py | ~480 + ~383 | lab only (RecordedBridge, qualifiers); policy_map code deleted |
| companion_session.py | 0 (until combat lands, then deleted); interim ~1,000 (defence and attack only) | |
Companion-scope Python after the port ~4,900 lines (from 12,027), plus ~1,000 interim combat.
Java (new, estimates, all in mcb-core/mcb-body): `FollowJob` ~150, `GotoJob` ~100, `Goal.Near` + nav arrival ~80, JobHub queue/`replace`/`job_stop` ~150, `Players` port + adapter ~80,
lifecycle (death place event, last good stance, auto-wear) ~120, `gather` and `build` kinds from their own specs.

## 7. Deletion list and order (pytest -q green at every step)

Pre-condition (arch.md): each Java kind is live-qualified before its Python is deleted, no fallback.
1. Java: `Goal.Near`, `goto` job, `FollowJob`, `Players` port, `job_stop`, queue; docs/BODY_ACTION_OPS.md and API.md updated; `jobs_client` extended with tests. Python untouched, green.
2. New thin `Host` path behind the same `Host.call` contract: `companion_places.py`, host `_submit` -> `job_start`, status/explain from `/jobs`. Rewrite tests/test_companion_host.py (1747) and test_companion_fleet.py (978) against a fake jobs client (they use a FakeSession; replace it, keep assertions on reply shapes). Keep `test_companion_parity` (108), `test_companion_intents` (407, plus `bots`/`replace`), `test_companion_api` (783), `test_mcb_mcp` (1104) untouched.
3. Remove goto/follow/gather/build from Session: delete `Session.goto/follow/gather/build/_flush/_seen`, `FOLLOW_*`, `BUILD_OFFSET`; delete the matching tests in test_companion_session.py (the file keeps attack/defence tests); delete `follow.py` + tests/test_follow.py (47) (only session and companion_body use it).
4. Nav/gather/build Python (other specs): control_loop, native_driver, terrain_steps, build_runner, gather_runner, site_prep, tree_removal, `progress_watch.py` + tests/test_progress_watch.py (77), `companion_jobs.py` + tests/test_companion_jobs.py (720), `multi_build_session.py` + tests (249), `build_order_sim`, `gather_fake`. `Session.knowledge()` and `GatherState` die here. Run order inside this step: delete the consumers first (companion_jobs, build_order_sim), then the libraries, each commit green.
5. companion_body.py: strip everything except the combat op wrappers (1321-1466), then delete the file when the combat port lands (step 6). Fix run_config.py imports first (DIG_TERRAIN, NATURAL_MOVEMENT) so the lab config no longer imports it. Delete tests/test_companion_body.py (2854) in the same step, keeping only tests of surviving wrappers until step 6.
6. Combat/defence port (other spec): `companion_session.py` (rest), `companion_host._guard/_defend`, `Defend`, `companion_attack/burrow/combat/consumables/defense/pursuit/squad`, `TeamBoard` live-state part; then delete `companion_session.py`, `companion_body.py`, `tests/test_companion_session.py` (1985) and `tests/test_companion_body.py` leftovers.
7. Lab: rewrite scripts/run-build.py and run-gather.py on `jobs_client` (the lab launchers); delete the check-companion-* and check-scaffold-challenges / check-site-fill scripts that drive CompanionBody (owner decides which scenarios to re-express as `goto` jobs).
8. Memory: delete `spatial_memory.py`, `place_graph.py`, `memory_policy.py` and tests (test_world_memory 307, test_place_*), after run_config, natural.py and the spatial/hill/bench scripts stop importing them (or keep spatial_memory as lab-only; it is not a companion piece).
9. execution.py: delete `PolicyMapRecorder`, `policy_state`, `record_pending_policy` (after control_loop, native_driver, model_execution drop them); `_new_identity` simplifies.
Whenever a test file is deleted, delete it in the same commit as its module so no orphan test imports a missing module. Run `uv run --locked pytest -q` and `ruff check` after each step.

## 8. Open questions for the architect

1. Queue location: Java `JobHub` queue (my recommendation) or a Python queue starting the next `job_start` on `job_ended`? Java: zero idle gap, one source of truth, `stop`/`replace` atomic. Python: simpler Java, but a request-cycle gap per queued job and a race with `stop`. Recommend Java.
2. Job ownership in MCP: one Java job id per MCP job, `bots:[...]` for build/gather; `stop` on one bot = `job_stop` (leave + dequeue), `stop` on ALL or a job id = `job_cancel`. Does a queued multi-bot job wait for all bodies or start with those free? Recommend: start when all are free; `job_join` lets a free bot join later.
3. Lifecycle/last-good/death: keep spawn, despawn and respawn in Python (ops exist, `keep_state` handles inventory) with a small `companion_places.py` and `companion-state.json`; Java only emits `body_died {position}` and auto-wears. Alternative: Java persists last good stance and death place. Recommend Python keeps the files (lab-ish, 60 lines) and Java emits the event.
4. Follow when the player changes dimension: today the bot waits forever at the last seen cell (verified). Recommend: Java ends the job `failed reason target_left_dimension` after reaching the last seen cell, so the LLM captain can decide; keep waiting forever for plain out-of-sight in the same dimension.
5. Add `Goal.Near(cell, radius)` to `base` (frozen in this wave, so request it): needed by goto and follow. Recommend yes, with nav arrival by distance, no `Chase` goal.
6. Player visibility for follow/goto-player: preserve "no x-ray" (visible entities within the awareness radius) plus the asker's `hint` position, or let Java read any online player's exact position? Recommend: exact position of players in the same dimension within awareness range (64) via the `Players` port; beyond that, `hint`/last seen. Keeps today's rule, no x-ray.
7. Chat and MCP `progress.json`/events contract: the dashboard reads `progress.json` and `wait_events` consumers expect `job_queued/job_started/job_progress/job_step/...` (EVENT_TYPES in companion_host, not read in full, inferred). Recommend Python derives these from Java `job_*` events and the `/jobs` snapshot (one poller per host, about 40 lines), and Java snapshots carry `stage, detail, done, total` for every kind so no kind-specific code is needed in Python.
8. Combat ordering: `Session.attack/defend` and `Host._guard/_defend` block the deletion of companion_session.py and companion_body.py (section 7 step 6). Decide whether the combat port is in the same wave or companion_body stays with a 150-line combat-op core until then. Recommend a short interim: keep `Session` with attack/defence only, no other intents.
