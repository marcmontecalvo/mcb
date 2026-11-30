# Navigator port spec: Python walk -> Java `Navigator` (mcb-core `nav`)

Repo `D:\mcb-wt\multi-build`. Read-only analysis, 2026-11-29.

**Tags.** `[V]` means the code was read, by me or by a reading subagent, and the cite is given. `[V*]` means I re-read the cited lines myself to check a subagent claim; every rule in sections 1, 4 and 8 that the design depends on carries `[V*]`. `[I]` means inferred and not read.

**Abbreviations.**
- Python, under `src/mclab/`: ND `native_driver.py`, NS `navigation_segmented.py`, CB `companion_body.py`, CL `control_loop.py`, BS `body_search.py`, TS `terrain_steps.py`, PS `planner_session.py`, GJ `gap_jump.py`, PP `pillar_steps.py`, WM `water_movement.py`, MC `map_change.py`, IG `interaction_goal.py`, SES `companion_session.py`, BRN `build_runner.py`.
- Java, pure, under `mcb-core/route/src/main/java/com/vulpine/mcb/body/`: RM `RouteMotor`, RP `RoutePlanner`, TP `TerrainPlanner`, RR `RouteReflex`, LT `LiveTerrain`, PM `PlannerMap`.
- Java, Minecraft-typed, under `mcb-body/src/main/java/com/vulpine/mcb/body/`: SM `StepMotor`, GM `GapMotor`, BR `BodyRuntime`.

**State of the tree.**
- RoutePlanner, RouteMotor, TerrainPlanner, RouteReflex, LiveTerrain and PlannerMap have already moved into `mcb-core/route` and stay in package `com.vulpine.mcb.body` `[V]` (listing of mcb-core/route).
- StepMotor and GapMotor are still in mcb-body. Both take `ServerPlayer` in `tick(ServerPlayer,int,RouteGeometry.Reader)` (SM:456, GM:55) `[V*]`.
- `mcb-core/nav` holds only `package-info.java` and `NavWiringTest`. Its build.gradle depends on `:base` and `:route` `[V*]`.
- `mcb-core/base` has `CellTest` and `BoxTest` but no main sources yet `[V*]`.

---

## 1. The Python walk as a state machine

### 1.0 Call chain and who decides what

- **Entry points** `[V*]`:
  - `CB.walk_to` (CB:1828-1837) calls `_navigate`.
  - `CB.goto_stance` (CB:2647-2656) calls `_goto_stance` (CB:2658-2782), which calls `_navigate` once per candidate stance.
  - `_navigate` (CB:1665-1776) builds a `_GotoController` (a SegmentedController subclass, CB:482) and calls `control_loop.drive(bridge, controller, wall, profile=NATIVE)` (CB:1727-1732).
  - The chain continues `CL._drive` → `ND.drive_native` (CL:154-163) `[V]`.
- **Planning, steering and edits** happen in Java:
  - `drive_native` sends the ops `follow_route`, `follow_step` and `follow_gap` (ND:621, 1110, 1053) `[V*]`.
  - Plans are sent through PS as `plan_route` / `planner_request` (PS:87-131) `[V]`.
- **`controller.decide(observation, native=True)` returns a command that is thrown away** (ND:1047) `[V*]`. Only its side effects matter: `mode`, `route`, `search`, `terrain`, `terrain_queue`, `gap_jump`, `committed_step`, `failed_edges`, `avoid_goal_stances` and events.
- **Ticks.** The Python loop polls every 0.05 s, or 0.1 s while a route is following with no splice (ND:786, 796, 823, 872, 911, 1162) `[V]`. Every Python timeout is wall-clock. The Java port must convert each one to ticks (arch.md: ticks only).

### 1.1 Goto level (`_goto_stance` + `_navigate` + `_GotoController.stop_reason`)

| State | Entry | Exit / transitions |
|---|---|---|
| G0 CHECK_HERE | `_goto_stance` start (CB:2665-2684) | `here ∉ avoid ∧ reach_ok ∧ ¬crowded` → **ARRIVED** (`True`).<br>`reach_ok` = `_places_from_here(target, reach, required_support, placing_state)` when `_placing(target)`, else `interacts(cells, here, target, reach)`.<br>`crowded` = `precise_stance ∧ _overlaps(target)` (body box 0.6×1.8 intersects the target cell, CB:2601-2610) `[V*]`.<br>Otherwise → G1. |
| G1 CANDIDATES | `stances(target, reach, avoid)` (CB:2134-2202) `[V*]` | See the ranking in section 2. Under `walk_only`, keep the stances in the walk flood or on a scaffold top, at most `WALK_ONLY_CANDIDATES`=2. If none match, take `MAX_CANDIDATES`=6 with a probe budget of `2 × PROBE_WALL_S` = 5 s (CB:2689-2704).<br>Drop stances in `_failed_stances[(target, node)]` until their retry time, then cap at 6 (CB:2708-2712) `[V*]`. |
| G2 PROBE(candidate) | `_navigate(node, reach=None, radius=0.6 or 0.2 if precise_stance, probe=True, progress={limit_ticks:180})` (CB:2713-2752) `[V*]` | The controller is in plan-only mode (`no_drive`, CB:521-523). It leaves on the first planner verdict (`_probe_verdict`, CB:612-654):<br>• `incomplete` with a route > 1 and (`walk_partial` ∨ `route_steps` ∨ edit mode ∨ `_partial_gains`) → WALK.<br>• following / centering / edit modes, or status `reached` / `segment` → WALK. An `incomplete` here → `"unreachable"`.<br>• `terrain_planning` → wait.<br>• unreachable / incomplete / terrain_incomplete → `"unreachable"`.<br>• Probe wall 2.5 s passed → WALK (CB:650-653) `[V*]`. |
| G3 WALK | `_walk_on`: `probe = no_drive = False`, deadline = now + `walk_wall` (CB:680-684) `[V*]` | The same controller and the same plan carry on (no second plan). Ends via `stop_reason` (below). |
| G4 CANDIDATE_FAILED | `_navigate` returns False | If not `shut_in`: `_failed_stances[(target,node)] = now + 30 s`. If `boxed_in`: return False. If `walk_only` and the body did not move: `_failed_stance_probes[(here,node)] = now + 10 s` (CB:2761-2766) `[V*]`. Next candidate. |
| G5 RECHECK | arrival at a placing stance with `recheck` | `_places_from_here` fails → `_chosen_again`: ban that node for 30 s and run `_goto_stance(..., avoid ∪ {node}, recheck=False)`. That returns True, or True if the body still stands on `node` (CB:2753-2757, 2784-2793) `[V*]`. |
| G6 INTERACTION_SEARCH | all candidates failed, and `¬avoid ∧ (no stances ∨ body did not move) ∧ ¬(hopped ∧ ¬walk_only) ∧ dist(body, target) > SENSED_RADIUS (40)` | `_navigate(target, reach=reach, radius=2)` is the planner's own reach goal, and it may edit. Success if the body ends outside `avoid` (CB:2767-2781) `[V*]`. |
| G7 HOP | `_navigate` with `reach=None` and the goal more than 40 blocks away horizontally | `_hop_toward` picks a known standable cell on the line at 1.0 / 0.75 / 0.5 of `(SENSED_RADIUS-1)`. The body walks there with radius 2, then recurses. False if the hop is more than 40 away or moved the body less than 2.0 (CB:1675-1690, 1785-1804) `[V*]`. |

**`stop_reason`** is checked every pass (CB:533-610) `[V*]`. The goto ends with:
- `"arrived"`: mode `arrived`.
- `"deadline"`: not a probe and the wall-clock deadline passed.
- `"incomplete"`: mode `incomplete` with a last result `incomplete` and a route < 2.
- `"stuck"`: `StuckGuard`, less than 0.5 blocks of movement for 200 ticks. The anchor is reset while editing (step follower `issued`, or EDIT_MODES) or in PLANNING_MODES (CB:468-479, 571-572, 585-588).
- `"unreachable"`: mode `unreachable` held for 60 ticks (`UNREACHABLE_TICKS`, CB:85, 589-592).
- `"stalled"`: mode in {searching, incomplete, planning, terrain_incomplete} for 150 ticks (`SEARCH_STALL_TICKS`, CB:129, 603-609). This clock is held while `last_result.reason == "planner map transfer"`.

The wall-clock 5 s idle clock is **report-only** and prints `STALL` (CB:549-564) `[V*]`.

**`_navigate` result collapse.** `ok = (end.type == "navigation_stopped" ∧ reason == "arrived")` (CB:1764-1765) `[V*]`. Every other reason becomes `False`.

**Side state kept across walks** `[V*]`:
- `boxed_in` / `shut_in` from `dead_end(last, before, after)` (CB:1746).
- `_dead_ends[goal]` with its map revision (CB:1747-1760).
- `_partial_walks[goal]` (CB:1761-1763).
- `stray_footholds`, `stray_breaks`, `edits_placed` and `edits_broken` (CB:1738-1742).
- `edge_failures`, session-wide (CB:1709).
- `_goto_edges`, shared across the candidates of one `goto_stance` (CB:1713-1717, 1735-1736).

**Wall passed to `drive`.** `(PROBE_WALL_S if probe else 0) + goto_wall_s + 60` s, with `GOTO_WALL_S` = 90 (CB:86, 1730) `[V*]`.

### 1.2 Drive level (`drive_native`, ND:646-1187)

Every pass runs a prologue, in this order (ND:690-783):
1. Cancelled → `ControllerFailure("Native objective cancelled")`.
2. A changed `goal_revision` → `cancel_route`, then reset the active route, step, gap and progress.
3. Observe.
4. Seed bans from session memory, then drop expired or stale bans.
5. A terminal episode event → return it.
6. `on_pass(position, route_ahead)`.
7. `follow.update`.
8. `stop_reason` → return `navigation_stopped(reason)`.
9. The goal-progress watchdog (section 1.4) `[V*]` (lines 740-783 read).

Then the first of these that applies runs `[V*]`:

| # | State | Condition and behaviour | Exit |
|---|---|---|---|
| D1 | REFLEX_WAIT | `reflex_follower.state == "following"`: `_admit`, sleep, continue (ND:784-787). Nothing is resubmitted. | The reflex ends; the cancelled route is then seen as finished-not-done → plain replan (D4). |
| D2 | GAP | `active_gap` set. An id mismatch raises. `following` → wait. Any state other than `done` → `ControllerFailure("Native gap failed: "+reason)` (ND:788-801). **A gap failure ends the whole drive.** It does not ban the edge. | `done`: clear `gap_jump`, route and search, reset progress `best_tick` (ND:802-813). |
| D3 | STEP | `active_step` set. An id mismatch raises. `following` → `prefetch_past_edits`, wait (ND:814-824).<br>Not `edits_ready` → add edge `(source,target)` to `failed_edges` and `bans[edge] = tick+40`. Clear terrain, forecast, route, search and prefetch. Record `native_step_failed` and continue. **Never retried** (ND:825-849).<br>`edits_ready` → CONFIRM (D3a). | |
| D3a | CONFIRM | `confirm_step` on `_fresh(tick)` (fresh ∪ known for `scaffold_drop`) (ND:850-873). Wall deadline 2 s → `ControllerFailure("Native step geometry/stock confirmation deadline")`. Rules in section 4.3. | Confirmed → `own_footholds += places`. If kind ∉ {pillar, downward}, set `committed_source` / `committed_step` / `commit_started`. Clear terrain, route and search, reset `best_tick` (ND:874-893). |
| D4 | ROUTE | `active_id` set. A route id mismatch raises (ND:895-899). `following` → `prefetch_while_following`, then `splice_route`. A non-None splice → `submit_route(joined)`: refused leaves the old route running, accepted resets `refusals` (ND:902-927).<br>Otherwise the route is FINISHED: record `native_route_finished`. `route_center_not_grounded` → `uncentered.add(route[0])` (ND:928-944).<br>Not `done` → reason handling, section 1.5 (ND:945-1036). `done` → `geometry_storm=0`. Both: clear air waypoint and committed step (forecast cleared unless done with a queue), `active_id = None` (ND:1037-1045) `[V*]`. | → DECIDE |
| D5 | DECIDE | `controller.decide(observation, native=True)` runs the SegmentedController state machine (section 1.3) (ND:1046-1049) `[V*]`. | |
| D6 | SUBMIT_GAP | `gap_jump ≠ None ∧ ¬no_drive` → `follow_gap` (ND:1050-1075). | → D2 |
| D7 | SUBMIT_STEP | `terrain ≠ None ∧ ¬no_drive ∧ (breaks ∨ places ∨ kind ≠ "step")` → `follow_step` with plan, `terrain_policy` (`costly_positions` removed; `protected_positions` = (policy protected ∪ `own_footholds`) within Chebyshev 2 of source, target, breaks and places) and `tools`. Then `own_footholds += plan.places` *before* the step runs (ND:1076-1130) `[V*]`. | → D3 |
| D8 | SUBMIT_ROUTE | route = `[committed_source, committed_step]` if committed, else `offered_route` (section 3.3).<br>Submit if `len ≥ 2 ∧ ¬no_drive ∧ mode ∈ {following, terrain_step_motion, centering}`. The body more than 1.5 horizontal from `route[0]`'s centre → `ControllerFailure("Native route start displaced")`.<br>Refused (`Bridge rejected request N: route_*`) → ban every edge of the route, `refusals += 1`. At 6 → return `navigation_stopped("stuck")` (ND:1131-1161) `[V*]`. | → D4 |
| D9 | IDLE | Nothing to submit (planning, awaiting_map, unreachable, arrived, ...). Sleep 0.05 s. | loop |
| — | WALL | Loop ends at the wall deadline → `ControllerFailure("Native route wall deadline exceeded")` (ND:1163) `[V*]`. | |

On any `ControllerFailure`, `TimeoutError` or `RuntimeError`, a goto controller gets `_stop_goto`: it records `controller_error`, sends `release`, and returns `navigation_stopped("error: <text>")`. Any other controller gets `_fail` (ND:1164-1167, 1236-1244; CL:88-112) `[V]`. In the `finally` block it sends `cancel_route` if anything was ever submitted, and detaches the planner (ND:1169-1179) `[V]`.

### 1.3 Controller level (`SegmentedController._decide`, NS:1126-1545)

Priority order inside one call (`[V]` from the subagent; lines 1221-1255 `[V*]`):
1. **Cancelled** → `{}`.
2. **Awareness revision guard.** A changed revision raises `ValueError` (NS:1129-1135).
3. **`gap_jump` active** (NS:1139-1166). Python lockstep only; under native, D2 owns it.
4. **Air reflex** (NS:1167-1195).
   - Starts when `air < 0.5·max_air` and the head is under water. It runs even when `allow_swim` is false.
   - Ends on `head_out_of_water` (`eye_in_water`, else `in_water`; WM:116-121).
   - Mode `air_recovery` blocks D8. The command itself is discarded. The Java RouteMotor surfaces on its own: `drowning` is `air·3 < maxAir` (RM:185-213).
5. **Start node** (NS:1196-1220).
   - `height` = `round(y·2)/2` with shapes, else `round(y)`.
   - `node = _stance_node(p, height)`, rules below.
   - A climbable feet cell that is not standable → node = feet cell.
   - `allow_swim` and not standable → `surface_height`.
6. **`terrain` executor set** (NS:1221-1255) `[V*]`. It runs `terrain.decide` (the Python StepExecutor or PillarExecutor).
   - `ready` → `committed_step`.
   - `failed` → `failed_edges += edge`, clear the forecast.
   - See section 4 for when this runs under native.
7. **`committed_step`** (NS:1256-1312).
   - Done when grounded, `node == target`, centre ≤ 0.35 and |dy| ≤ 0.2.
   - Fails when `tick - commit_started > 80` or there is no 0.05 movement for `COMMIT_STALL_TICKS`=30 (NS:31, 1275-1290). Failure → `failed_edges`, mode `terrain_motion_failed`, reason "confirmed terrain step movement deadline".
8. **`terrain_queue` non-empty** → `_begin_queued_step` (NS:997-1090) `[V*]`. Section 4.4.
9. **`terrain_search` in flight** → `_plan_terrain_step` (NS:966-986) `[V*]`.
10. **Arrival** (NS:1319-1343). Section 2.
11. **Centering** (NS:1344-1377).
    - Applies when the node equals the goal (position goal) or is an interaction stance, on ground, not in water.
    - `center_radius` = 0.05 for interaction, else `min(radius, 0.2)`. Route `[node,node]`, sent with `center_only` and `arrival_radius`.
    - Centrable only if |py − node.y| ≤ `CENTER_LEVEL` 0.2 (NS:33) and node ∉ `uncentered`.
    - An interaction stance already centred (≤ 0.05) but still out of reach, or not centrable → add it to `avoid_goal_stances` (sent to the planner as `avoid_stances`) and clear `search` (NS:1355-1360).
12. **Route sync** (NS:1394-1426).
    - Trim the route to the current node, or clear it if the node is off the route.
    - Clear it if any of the first 3 walkable nodes is unsupported.
    - Clear it if the last result was `unreachable`, the goal is supported and more than 16 horizontal away.
    - Clear it if there is a terrain policy, the last result was `unreachable` and `1 < len ≤ max(4, max_support_stack+3)` (NS:861-865) `[V*]`.
13. **Plan, when `len(route) < 2`** (NS:1427-1524).
    - Unknown support cell under the feet → mode `awaiting_map`.
    - Adopt a prefetch whose start equals the node.
    - New `BodySearch` if there is none, the start changed, or `exhausted_snapshot` holds (last `incomplete`, or `unreachable` whose dry verdict no longer holds, on a newer map revision).
    - `advance(node_limit=search_nodes 128, budget_ms=3)`.
    - Result handling:
      - `reached` → `arrived`.
      - `unreachable` with the dry verdict holding → `{}`.
      - `unreachable` otherwise → `_plan_terrain_step` (TerrainPlanner). `terrain_incomplete` → mode `unreachable`.
      - `_committed` keeps the old partial unless the new `incomplete` ends ≥ 1 block closer (NS:722-747).
14. **`_begin_route_edit`.** An edit edge at the route head queues the consecutive edit edges and re-validates them. A mismatch → `failed_edges` (NS:762-805).
15. **Following.** `_start_prefetch` runs. A straight edge longer than 1 starts a gap via `prepare_gap`. None → mode `awaiting_gap_geometry`, route cleared (NS:499-522, 1528-1545).

**`_stance_node`** (NS:878-931) `[V*]` is Python-only and must be ported. It plans from the cell the body stands on:
1. The centre cell if supported.
2. Else, with shapes, the exact height `round(y·64)/64` (lily pad, carpet).
3. Else the supported cells touched by the hitbox corners (`BODY_RADIUS − EPS`). If there are none:
   - stair top `+0.5`;
   - else `−0.5`;
   - else `+0.5` of the touched cells.
4. Nearest by horizontal centre distance. The default is the centre cell.

`test_precise_arrival.py` pins six of these cases (section 9).

### 1.4 Watchdogs and every constant

| Name | Value | file:line | Guards |
|---|---|---|---|
| `MOTOR_ROUTE_POINTS` | 32 | ND:18 `[V*]` | route length cap (RM:95 rejects <2 or >32 `[V*]`) |
| `PLANNING_TICK_LOOKAHEAD` | 150 ticks | ND:21 `[V*]` | a splice longer than 32 is allowed only when less than 150 ticks of route remain |
| `GOAL_PROGRESS_TICKS` / `_BLOCKS` | 2400 / 1.0 | ND:25-26 `[V*]` | `goal_no_progress` failure: best 3-D goal distance not improved by 1.0 and the route index not advanced (ND:750-783) |
| `GOTO_PROGRESS_TICKS` | 4800 | ND:31 `[V*]` | shared clock across one goto's stance loop, used when the controller's limit is None and `progress_state` is set (ND:747-749) |
| `CANDIDATE_PROGRESS_TICKS` | 180 | CB:150 `[V*]` | per-candidate no-progress window (overrides the limit, CB:1710-1712) |
| `REFRESH_AHEAD` | 6 nodes | ND:36 `[V*]` | replan start = `route[min(len-1, max(next,1)+5)]` |
| `EXTEND_TICKS` | 60 | ND:38 `[V*]` | an unchanged route is extended only when less than 60 ticks remain |
| `STEP_PROTECT_RADIUS` | 2 | ND:43 `[V*]` | protection window sent with a step |
| `MOB_RETRIES` | 2 | ND:46 `[V*]` | pushes into a blocking mob before a kill |
| `STEP_FAIL_BAN_TICKS` | 40 | ND:47 `[V*]` | failed step edge ban |
| `NO_PROGRESS_BAN_TICKS` | 200 | ND:50 `[V*]` | base edge ban; `min(200·2^(n-1), 6400)` (ND:120 `[V]`) |
| `MAX_EDGE_BAN_TICKS` | 6400 | ND:52 `[V*]` | ban cap |
| `GEOMETRY_STORM_REPLANS` | 6 | ND:53 `[V*]` | consecutive `route_swept_geometry_unknown_or_unsafe` kills, or consecutive refusals → `"stuck"` |
| submit wait | 5 s | ND:639 `[V]` | `route_accepted` id ack |
| confirm deadline | 2 s wall | ND:850 `[V*]` | edit confirmation |
| start displaced | 1.5 blocks | ND:1148-1150 `[V*]` | route start guard |
| splice proximity | 1.2 blocks | ND:506 `[V]` | splice only near `route[index-1]` |
| `COMMIT_STALL_TICKS` / commit deadline | 30 / 80 ticks | NS:31, 1276 `[V]` | walking onto an edited step |
| `CENTER_LEVEL` | 0.2 | NS:33 `[V*]` | centring height tolerance |
| `DRY_MARGIN_XZ/Y` | 8 / 4 | NS:36-37 `[V*]` | a dry verdict holds until geometry changes in start-goal box ± margin |
| search slice | 128 nodes, 3 ms | NS:176-178 `[V]` | Python `advance` call |
| `UNREACHABLE_TICKS` | 60 | CB:85 `[V*]` | unreachable mode → stop |
| `SEARCH_STALL_TICKS` | 150 | CB:129 `[V*]` | searching modes → `stalled` |
| `STUCK_TICKS` / `STUCK_MOVE` | 200 / 0.5 | CB:136-137 `[V*]` | `stuck` |
| `IDLE_REPORT_S` | 5 s | CB:138 `[V*]` | report only |
| `PROBE_WALL_S` | 2.5 s | CB:141 `[V*]` | probe verdict wall |
| `GOTO_WALL_S` | 90 s | CB:86 `[V*]` | walk wall (contexts lower it: 10, 20, 30, 4 s) |
| `STANCE_RETRY_S` | 30 s | CB:151 `[V*]` | failed-stance cooldown |
| walk-only probe ban | 10 s | CB:2766 `[V*]` | (here, node) probe cooldown |
| `MAX_CANDIDATES` / `WALK_ONLY_CANDIDATES` | 6 / 2 | CB:119-122 `[V*]` | stance probes |
| `WALK_CELLS` | 2500 | CB:118 `[V*]` | stance-ranking flood bound |
| `SENSED_RADIUS` | 40 | CB:124 `[V*]` | hop threshold, interaction-search gate |
| `PRECISE_RADIUS` | 0.2 | CB:155 `[V*]` | precise stance arrival |
| `STAND_SEARCH` | 6 | CB:117 `[V*]` | `walk_to` y-snap |
| `LEG`, `LEG_RADIUS`, `MIN_PROGRESS`, `MAX_STALLS` | 48, 4, 4, 2 | CB:103 `[V*]` | `walk_far` legs |
| `START_NEAR` | 16 | CB:104 `[V*]` | `go_to` start place |
| `OVERLAY_TICKS` | 200 | CB:84 `[V*]` | own-edit overlay on the sensed map |
| `SOUND_OFFSET` / `SOUND_RANKED` | 0.15 / 8 | CB:459-460 `[V*]` | placing stance soundness |
| `BODY_NODE_LIMIT` / `EDIT_NODE_LIMIT` | 4000 / 10000 | BS:38, 42, 274 `[V]` | planner node cap (10000 when `allow_break`) |
| `BOXED_IN_NODES` | 5 | BS:43 `[V]` | `_unban_start`, `boxed_in` |
| `SEGMENT` | 16 | BS:72 `[V]` | Python cut of planner routes |
| TerrainPlanner | horizon 4, beam 24 | BS:428-429 `[V]` | legacy forecast |
| Java | `PLAN_SLICE_NANOS` 10 ms, `MAX_PLANS` 4 | BR:244, 247 `[V]` | planner slicing |
| Java RM | `SWIM_STALL_TICKS` 70, edge deadline 200 ticks, climb stall 30, `MAX_WATER_DROP` 24 | RM:73, 258, 547, 71 `[V]` | motor |

### 1.5 What each Java outcome does

**`follow_route` `done`** (RM:255): the D4 FINISHED path, then DECIDE. It resets `geometry_storm` `[V*]`.

**`follow_route` `needs_replan`**: `route_replans++`, then `previous_route = ()` and route, search and prefetch cleared (ND:945-1018) `[V*]`. Handling per reason (RM line = where it is emitted, `[V*]` by grep of RM):

| Reason | RM | Python action |
|---|---|---|
| `route_no_progress` | 508 (also 530, 547, 587, 600) | `no_progress_decision` on edge `(route[i-1], route[i])` when `0<i<len` (ND:966-1000) gives one of:<br>• `retry`: no ban, plain replan. Only when a mob blocks and `retries ≤ 2`.<br>• `kill`: `clear_mob(uuid)`; a failed kill becomes `ban`.<br>• `ban`: `_ban` (escalating) and `failed_edges += edge` (ND:1001-1004). |
| `route_step_deadline` | 258 | `failed_edges += edge` (no `bans` expiry entry), `native_route_edge_rejected`. |
| `route_swept_geometry_unknown_or_unsafe` | 290 | `failed_edges += edge`, `geometry_storm++`. At 6 → `"stuck"`. Every other reason resets the counter (ND:957-962). |
| `route_drop_requires_water` | 271 | `failed_edges += edge`. |
| `route_target_unknown_or_changed` | 266 | `failed_edges += edge`. |
| `route_center_not_grounded` | 223 | `uncentered.add(route[0])`, plain replan. |
| `route_start_displaced`, `route_unexpected_fall` | 235, 264 | plain replan. |
| `threat_reflex` / `cancelled:*` / `retired` | BR:546-557, 583 | plain replan. A reflex first holds D1. |

**`follow_route` refused at submit** (`route_id`, `route_length`, `route_drop_policy`, `route_center_policy`, `route_point`, `route_edge_permission`, `route_movement_policy_fields`, `route_unsupported_movement_policy`, `route_coordinate_type`, `route_boolean_`, `route_integer_`; RM:94-165 `[V*]`): ban every edge of the route, refusals++ (ND:1190-1233) `[V]`.

**`follow_step`**:
- `edits_ready` → D3a.
- Anything else → D3's failure branch. Python never branches on the reason.
- Reasons (SM:168-788 `[V*]`):
  - construction: `native_step_materials`, `_budget`, `native_downward_plan`, `native_descend_plan`, `native_pillar_plan`, `native_scaffold_drop_plan`, `native_step_shape`, `_requires_edits`, `_protected_or_bounds`;
  - per tick: `native_step_deadline`, `_displaced`, `_no_progress`, `native_pillar_headroom_changed`, `native_pillar_exit_changed`, `native_downward_landing_changed`, `native_edit_geometry_unknown`, `native_edit_protected`, `native_placement_changed`, `native_placement_not_observed`, `native_edit_stance_changed`, `native_cut_not_permitted`, `native_cut_neighbor_unsafe`, `native_ray_chunk_unavailable`, `native_placement_not_empty`, `native_material_reserve`, `native_placement_anchor_changed`, `native_scaffold_redirect`, `native_placement_no_progress`, `native_hotbar_supply_missing`, `native_edit_out_of_reach`, `native_edit_occluded`.

**`follow_gap`**: `done` → D2's exit. Every failure (`native_gap_deadline`, `_geometry_changed_or_unknown`, `_food`, `_displaced_or_fell`, `_body_clearance`, `_runway_ground`, `_left_runway_before_jump`, `_takeoff_window`, `_did_not_launch`; GM:57-91 `[V*]`) → **ControllerFailure, the goto fails**.

**Plan results** (BS:393-408, RP:291-365 `[V]`). The statuses are `searching`, `reached`, `segment` (the cheapest exit is through unknown; only when `unknown_penalty > 0`), `incomplete` (node cap or exhausted frontier) and `unreachable`.
- Java trims partial routes of ≥ 30 points by 10% (RP:357-365).
- Python cuts to 16 points; a cut `reached` becomes `segment` (route_types.py:17-33).
- Handling is in step 13 of section 1.3. `_unban_start` lifts bans on edges out of the start when the plan died within ≤ 5 expansions (BS:347-359).

**Request errors** (acknowledged as errors): `planner_capacity`, `plan_bounds`, `legacy_pricing`, `survival_bounds`, `plan_set_unknown` (resent once, PS:70-81), `live_terrain_occluded`, `map_generation`, `plan_data_id`, `native_plan_requires_development_body` (BR:327, 345, 810, 814) `[V]`.

**Reflex preemption** (BR:573-602 `[V]`):
- `RouteReflex.retreat` starts when `nativeMode` is set, the body is on ground and no reflex is active, with a hostile within the trigger (default 2.8, creeper 4, steps 1; RR:25-31).
- It calls `cancelRoute("threat_reflex")`, which stops the route, step and gap motors, then drives a retreat route.
- Python waits (D1). Afterwards the cancelled route is a plain replan. A cancelled step lands on D3's failure branch and is banned for 40 ticks `[I]`.
- The companion path never sets `flee`, so the defaults apply (grep: no `flee` in CB/NS `[V]`).

---

## 2. Goals

**Wire today.** The planner takes one goal cell plus `radius`, or plus `interact_reach`. There is no multi-cell goal in Python or Java `[V]` (RP:455-466 `[V*]`). Stance sets are emulated by `goto_stance` walking ranked candidates one by one (section 1.1).

| Form | Caller API today | Arrival rule | Tolerance |
|---|---|---|---|
| **Cell + radius** | `walk_to(pos, radius=1.5)`. The y is snapped by `_stand_y`: the nearest standable within ±6, and a rise only onto a solid column (CB:1806-1837) `[V*]`. | Controller: `(on_ground ∨ floating) ∧ hypot(px-gx-.5, pz-gz-.5) ≤ radius ∧ \|py-gy\| ≤ 0.25` (NS:1333-1341) `[V]`. `floating` = `allow_swim ∧ (in_water ∨ (¬grounded ∧ \|py-node.y\| ≤ .25)) ∧ eye_in_water is False ∧ surface_node` (NS:1319-1332) `[V]`. | The planner gets `max(0, radius-0.2)` (CB:496-505 `[V*]`). The planner goal is a horizontal disk at exact height (RP:465 `[V*]`). The motor's last point needs centre ≤ `arrivalRadius` (default 0.2), \|dy\| ≤ 0.2 and grounded, or the swim (0.35) or climb (0.45) variants (RM:454-469 `[V*]`). |
| **Stance set for break / use** | `goto_stance(target, reach, avoid)`, with `precise_stance` False | Each candidate is walked as Cell + radius 0.6. Early success needs `interacts(here)` (G0). | `interacts`: eye = feet + 1.62 at the stance centre, target centre +0.5, `dist ≤ reach`, ray in 0.1 steps. An unknown cell or a cell with collision boxes blocks it, except the eye cell's own scaffolding (IG:9-66) `[V]`. Java mirror: RP:488-511 `[V]`. |
| **Stance set for place** | the same, with `precise_stance` True, and the runner sets `required_support`, `placing_state` and `placing_scaffold` (BRN:345-353, 436-440 `[V]`) | Candidates are filtered by `places_from(cells, stance_eye, node, target, reach, required, scaffold, state)`. It is true if a support face (19 points per face) is clickable and gives the requested state (place_sight + place_state), or by the scaffold-column rules (CB:425-453 `[V*]`). Radius 0.2. The body box must not overlap the target (`crowded`). On arrival, recheck with the real eye (G5). | Candidates exclude the target cell and the cell below it. They must be standable or a scaffold tower top (CB:2160-2164 `[V*]`). |
| Stance ranking (both) | `stances()` | Sort key: `(n ∉ walk flood, ¬clean_feet, walk_cost − 3.0·stance_covers, walk_cost, euclid, n)`. For placing, the first 8 are re-sorted with "sound" first: still places from an eye 0.15 off centre (CB:2185-2202 `[V*]`). `stance_covers` counts the upcoming sweep cells this stance also places (runner data). | |
| **Planner reach goal** | only the last resort G6, `_navigate(target, reach, radius=2)` | `interacts_at_position` from the real position, and `on_ground ∨ floating` (NS:1333-1337). `avoid_goal_stances` excluded. | The Java heuristic subtracts reach (RP:372-381) `[V]`. |
| **Far goal** | `walk_far(goal, radius)`: legs of 48 toward the goal, non-final legs radius 4. It fails after 2 legs that each gain < 4 blocks. Final success = `dist3d ≤ radius + 0.25` (CB:1237-1267) `[V]`. | | |
| **Named place** | `go_to(name)`: `walk_far` over PlaceGraph stops. It starts from a place only within 16 blocks and records walked connections (CB:1202-1235) `[V]`. | | |
| **Follow entity** | `SES.follow`: a loop that calls `walk_to(feet_cell(last_seen), radius=distance)` when `gap > distance + 1.0`. On failure it waits 20 ticks, otherwise 5 (SES:70-72, 1698-1735) `[V]`. Inside a walk, `FollowTarget.update` retargets once the player is ≥ 2.0 from the goal, without a revision bump, so the route is not cancelled (follow.py:12, 42-62; NS:298-313) `[V]`. | | |
| **Approach within distance** | `walk_to(goal, radius=d)` or `walk_far` (attack approach r=6 / retry 2, flee 3, regroup 3, base 2; SES:134-164 `[V]`) | Cell + radius. | |
| **Drop pickup** | `walk_to_drop(pos, 0.8)` → True / False / **None** (still falling) (CB:1839-1883) `[V]` | | |
| **Dig / pillar to a feet cell** | `dig_to(feet)`, `pillar_to(feet, item, n, release)` (CB:2070-2115+) `[V]` partially read | | |

**What the Java `Goal` must carry** (from the above) `[I]` design:
- `StandAt(cell, radius, yTol=0.25)`
- `StandOn(Set<Cell>)`
- `Reach(target, reach, mode{BREAK,USE,PLACE}, avoid, precise, requiredSupport, placeState, scaffold, coverHint)`
- `Follow(entityUuid|name, distance, retarget=2.0, slack=1.0)`
- `Drop(cell, 0.8)`, which must be able to report "still falling"

Arrival is decided by the Navigator (arch.md).

---

## 3. Planning

### 3.1 Which planner

There is one op, `plan_route`. `mode:"terrain"` gives TerrainPlanner; no mode gives RoutePlanner (BR:257-412) `[V]`.

- **RoutePlanner** serves every ordinary search: the main search, prefetch, refresh, plan-ahead and pending-edit prefetch (NS:486, 1466; ND:379, 446; CB:1612) `[V]`.
  - Edits are edges inside it when `edits.step` is set: `planner_edits ∧ (allow_break ∨ (allow_place ∧ can_place))` (BS:193-196) `[V]`.
- **TerrainPlanner** is the legacy 4-move forecast (horizon 4, beam 24, `node_limit` 128).
  - It is asked only after RoutePlanner returns `unreachable` with a `terrain_policy` set (NS:807-859, 1509-1513) `[V]`.
  - It has no unknown penalty (unknown = not standable) and counts only hotbar stock (TP:59-68, 95, 101) `[V]`.

### 3.2 Request options

Built in `BS.plan_payload` (BS:233-283) and parsed in `BR.startPlan` (BR:257-331) `[V]`. Section 2 of this spec plus the subagent tables list the bounds. The Navigator must set every one:
- **Shape:** `start`, `goal`, `radius` (−0.2 for position goals), `interact_reach`, `avoid_stances`.
- **Movement:** `max_drop` (0..12), `max_gap` (0..2), `sprint`, `swim`, `planner_swim`, `extra` (= `baritone_moves`: ladders, water landings, dig-down / descend / pillar / scaffold-drop edges; RP:74-77, 579, 778, 815, 821, 1144, 1309 `[V*]`), `allow_climb`, `allow_diagonals`, `allow_shapes`.
- **Search:** `tick_costs`, `baritone_search`, `baritone_diagonals`, `heuristic_weight` (4 when digging, 1 walk-only; CB:191, 206 `[V*]`).
- **Pricing:** `break_penalty` 3, `placement_penalty` 4, `tool_wear_penalty` 0.
- **Survival:** `hazard_penalty` 0, `mob_coefficient` 1 (so the threat cost is off: RP:520 runs only when ≠ 1), `mob_radius` 8, `threats` (visible HOSTILE positions, profiles.py:61-67).
- **Unknown:** `unknown_penalty` = 2.0 if `planner_unknown`, else 0 (BS:273; TS:157). Java accepts 0 or 1..10.
- **Limits and history:** `node_limit`, `favored` = previous route, `excluded` = `failed_edges`.
- **Terrain:** `terrain:"live"` + `terrain_radius` = the awareness radius, when the preset is chunk/sections, memory mode ≠ current, historical geometry is on and **there are no pending edits** (BS:46-69, 323-333) `[V]`.
- **`edits`** (BS:144-230 → `EditPolicy.fromJson` RP:1623-1671) `[V]`:
  - `step`, `allow_place`, `allow_bridge` and `allow_pillar`, each ANDed with `can_place`, which is `place_supply > 0`;
  - `break_budget` / `place_budget` (0..64), `max_stack` (1..3);
  - `place_supply` = held allowlisted − `reserve_blocks` + held scaffolding;
  - `scaffold_supply`, `materials` (most held first), `material`;
  - `break_costs`, `fall_costs`;
  - `protected` = `own_footholds` ∪ policy `protected_positions`, plus pending places;
  - `protected_blocks`, `costly`;
  - `doors` (only if `use_doors`) and `vines:false` (only if `¬climb_vines`);
  - `falling_neighbours`, **ignored by Java** (RP:1711);
  - `tools`, sent but not parsed by `fromJson` `[I]`.

### 3.3 Picking, trimming and segmenting the route the motor gets

All `[V]` ND:270-320, 470-568, verified at lines 925-1161:
- `offered_route` = `ordinary_route(walkable_route() or route)`.
  - `walkable_route` stops at the first edit edge (NS:715-720).
  - `ordinary_route` stops at the first step with Chebyshev distance > 1 (a gap or macro) and caps at 32 points.
- **Flowing-water cut** (only with `allow_swim`): the first node i ≥ 1 whose cell below is flowing water.
  - `cut == 1` → `failed_edges += (r0,r1)`, clear, no submit.
  - Otherwise cut to `route[:cut]` (ND:281-306).
- **Dead-end trim:** with a terrain policy and a last result of `unreachable`, cut to `len − approach + 1` (ND:309-319).
- **Committed step** replaces the route with `[source,target]`.
- **Splice** returns None (no splice) when any of these holds:
  - no prefetch, or a non-body prefetch not starting at `route[-1]`;
  - committed, terrain or queue set;
  - still searching, or status ∉ {segment, reached, incomplete};
  - the index is out of range;
  - the body is more than 1.2 from `route[i-1]`;
  - the start is not in the active tail;
  - the joined head fails `ordinary_route` or the flowing cut;
  - the joined route loops;
  - the joined route is longer than 32 while ≥ 150 ticks remain;
  - joined == active;
  - same way and shorter, or ≥ 60 ticks left (refresh).
  
  Otherwise: tail up to the start + `result.route[1:]`, truncated at the first edit edge and at 32. The prefetch becomes `search` (ND:470-568). Cost estimate: `SPRINT·hypot + JUMP_PENALTY` per rise (ND:258-267; planner_values).
- **Prefetch / refresh** (ND:331-390):
  - Normal planner: plan from `route[-1]` unless it is the goal.
  - Body planner: plan from `REFRESH_AHEAD` nodes ahead. Skip on the same start and the same map revision. On a newer revision, replan only if `map_change.changed` sees a change in the route cells ahead (each point's 3×3 columns, heights −1..+2; MC:16-17, 34-65). A route that already reaches the goal replans only on a geometry change (ND:370-375).
- **`prefetch_past_edits`**: while a step runs, plan from the forecast's last target on `predicted_cells` (the map with the planned edits applied). Always an uploaded-map plan, because pending edits rule out live terrain (ND:426-467; BS:87-112, 320-324) `[V]`.

### 3.4 When edits are allowed, and inventory limits

| Context | Break | Place / bridge / pillar | Budgets | Materials | Other | Cite `[V*]` |
|---|---|---|---|---|---|---|
| Session default `WALK_TERRAIN` | off | off | 0 | dirt, cobble | `heuristic_weight` 1 | CB:198-207 |
| `DIG_TERRAIN` (`dig` session) | on | on | 64 / 64 | dirt, cobble | `max_support_stack` 3, `planner_unknown`, `baritone_*`, doors, vines | CB:175-195 |
| `no_placing(wall=10, max_drop)` | unchanged | **off** | place 0 | — | **`baritone_moves=False`** (also drops ladders and water landings, RP:1144/1309); `walk_only`; may **lower** `max_drop` | CB:1997-2025 |
| `walking_with_edits(wall=20, max_drop)` | **on** | on | ≥ 64 | dirt, cobble | `walk_only`; may lower `max_drop` | CB:2027-2061 |
| `pillar_to` | off | place + pillar only | place = n | `(item,)` | `_pillar_only`, optional `release` | CB:2070-2115 `[V]` |
| `no_opening_doors` | — | — | — | — | `use_doors=False` | CB:1975-1983 |
| `allowing_hurt_drops` | — | — | — | — | raises `max_drop` to 3..12 from health − 6 | CB:919-957 `[V]` |

- **Protected cells.** `companion_jobs.protect` sets the template cells and the site-ground columns (companion_jobs.py:917-950 `[V]`). `_planner_terrain` rewrites them per controller (CB:1467-1506 `[V]`):
  - template-air cells are unprotected, so footholds are allowed there;
  - leaves become breakable;
  - built full cubes become `costly`.
- **Temporaries.** `temporary_blocks.py:14-66` `[V]`:
  - always: scaffolding, dirt, cobblestone;
  - otherwise a plain own-drop full cube without gravity, minus leaves / ice / shulker / spawner / bedrock / ore / tnt;
  - order: scaffolding, dirt, cobble, then most spare;
  - spare = held − what the build still needs. `_with_temporaries` sets the allowlist and `scaffold_materials` (CB:1542-1564).
- **Supply** rules are in section 3.2. The Java StepMotor checks stock live over 36 slots against `reserve` (SM:584-591) `[V]`.

### 3.5 Unknown cells

| Layer | Rule | Cite |
|---|---|---|
| Planner | With penalty 0 it is known-only. With 1..10, unknown cells are priced at `penalty × walk`. Frontier exits give `segment`. Unknown cells within `NEAR_H`=8 / `NEAR_V`=4 of the start are ignored. `interacts` is false on unknown. `noGoalStance` is not provable if any cell is unknown. | RP:38, 185, 224-238, 313, 327-331, 436-444, 500, 591, 615, 725-1006 `[V]` |
| Motor | Never steps into unknown: `route_target_unknown_or_changed` and `route_swept_geometry_unknown_or_unsafe`. | RM:266, 290 `[V*]` |
| Controller | An unknown support cell under the feet → `awaiting_map`. An unknown break cell is never "air". Scaffold checks fail on None. | NS:116-117, 140-148, 1428-1434 `[V*]` |
| Bans | Unknown cells do not count as a change for ban staleness. | ND:136-140 `[V]` |

### 3.6 PlannerMap uploads

Every purpose today (`[V]`, subagent; BR:338-351, LT:7-54, BS:49-69, 320-324):
1. A deterministic plan against one generation.
2. The only source when live is not allowed: occluded presets, `current` memory, `use_historical_geometry=false` (legacy / scored profiles).
3. Plans with pending edits (`predicted_cells`), i.e. `prefetch_past_edits`.
4. The fallback outside the live box and for unloaded chunks: `LiveTerrain.reader(..., plannerMap.reader(gen))`.
5. Memory-filtered (fresh-only) terrain.
6. Remembered geometry beyond the awareness radius, from Python `SpatialMemory` / world-memory sqlite (CB:2893-2923). Java has no sqlite.

**What disappears with a live-world Navigator:** purposes 1 and 2 for companion presets, the upload/ack latency (`awaiting_map`, "planner map transfer", the `stalled` exemption CB:598), map reset conflicts and `PlannerMapCoordinator`.

**What still needs remembered terrain:**
- (a) goals or routes through unloaded chunks: `AwarenessSensor.facts` returns null (subagent cite);
- (b) beyond `terrain_radius` (horizontal cap 512, LT:17);
- (c) pending-edit planning. Use a pure `PredictedWorld` overlay over `WorldView` in core instead of an upload `[I]`;
- (d) far gotos (`walk_far`, `go_to` across places). Today they work by legs and hops inside sensed terrain plus PlaceGraph connections. With live reading, unloaded or out-of-radius space is unknown and gets the D3 penalty (planned through optimistically, replanned at the frontier). That is the documented D3 behaviour, but nothing remembers terrain the bot saw and then unloaded `[I]`;
- (e) legacy scored / occluded / `current` profiles. Their meaning changes if forced live. Keep them out of the Navigator, see section 10 tier B.

**Own-edit overlay.** Python overlays its own recent edits for 200 ticks because the sensor lags (CB:84, 2557-2582 `[V*]`). The live `WorldView` makes this unnecessary (arch.md: no overlay).

---

## 4. Terrain steps

### 4.1 Python `StepExecutor` (TS:611-871) `[V]`, lines 650-760 `[V*]`

- **States:** `editing` → `ready` | `failed`.
- **Operations:** breaks first, then places. A break is confirmed when the fresh cell is empty; a place when it is a full cube with the allowlisted, held material and an observed debit (a pickup-ledger-adjusted total, or the slot count − 1).
- **`ready`:** all ops are done and the target is standable.
- **Failures:**
  - deadline `interaction_tick_limit` (160; 20..400; TS:136);
  - not on ground;
  - eye height outside 0.5..2;
  - more than 0.8 horizontal or 0.2 vertical from the source;
  - placement mismatch;
  - foothold already full;
  - `edit_stance` lost;
  - **"cut preconditions changed"** (TS:741-745);
  - "placement preconditions changed" (TS:753-757);
  - protected placement;
  - support changed;
  - no eye height for an edge placement;
  - no hotbar supply;
  - aim farther than min(4.2, reach);
  - unconfirmed second pulse (10-tick pulse);
  - pickup ledger generation changed.
- **Budgets:** break 8 and place 0 by default (0..64), `reserve_blocks` 0, `max_support_stack` 1 (1..3), `max_pillar_height` 3 (1..3), cuts per step ≤ `min(7, break_budget)` (TS:133-152, 604) `[V]`.

### 4.2 Java StepMotor / GapMotor `[V]`

- **StepMotor states:** `following` → `edits_ready` | `needs_replan`.
- **Construction checks** (SM:146-254), by kind:
  - `downward`: a single break of `source.below()`;
  - `descend`: horizontal 1, rise −1, 1..4 breaks in the target column;
  - `pillar`: horizontal 0, rise 1, an exit, one place at the source;
  - `scaffold_drop`: a crane of 5 plus a shaft of ≤ 32;
  - `step`: horizontal 1, rise 0..1, places ≤ `max_support_stack`;
  - all kinds: no duplicates, not protected, within ±1 x/z and ±3 y, never breaking `source.below`.
- **Per tick:**
  - deadline `tickLimit + handTicks + dropExtraTicks`;
  - displaced: 0.85 (pillar 0.45);
  - 60-tick dead time;
  - pillar headroom / exit;
  - unknown cell, protected block;
  - 6-tick settle after a cut under gravel;
  - placement observed within 15 ticks;
  - stance standable;
  - cut: cube and in `TOOLS`, 5 neighbours known and dry;
  - place: empty or replaceable, stock > reserve, anchor (floor / bridge / side, scaffold redirect);
  - reach 4.2, ray chunk loaded, occluder and plant clearing, 30 aligned ticks → occluded.
- **GapMotor:**
  - construction: span 2..3 straight level, `max_gap` ≥ width, sprint for width 2 (GM:25-32);
  - geometry: column clear sy..sy+3.2, gap cells empty at −1 / −2, cube floors (GM:38-49);
  - per tick: deadline 120, food ≤ 6 on width 2 fails, cross offset > 0.22 fails;
  - phases positioning (0.08 centre, standstill < 0.03) → runup (yaw < 4°, takeoff by progress 0.72) → flight (landing progress ≥ span−0.45, \|dy\| < 0.1), and no launch within 12 ticks fails (GM:55-92).

### 4.3 Checks, compared

**Duplicated** (Python / Java), `[V]`:

| Check | Python | Java |
|---|---|---|
| deadline | TS:659 (160) | SM:458 |
| displacement | TS:673-678 (0.8 / 0.2) | SM:459-462 (0.85 / 0.2) |
| on ground | TS:662 | SM:544 |
| stance safe | TS:732 | SM:541-545 |
| cut neighbours known and dry | TS:502-505 | SM:551-555 |
| tool table | TS:496-497 | SM:549 |
| protected | TS:495, 585 | SM:511 |
| place empty | TS:769 | SM:580 |
| anchor | TS:766-770 | SM:667-697 |
| reach 4.2 | TS:781-784 | SM:735 |
| placed block = item | TS:716-720 | SM:526 |
| gap deadline, food, displacement, clearance, geometry, runway | GJ:46-164 | GM:38-91 |
| pillar headroom, exit, 15-tick wait | PP:124-126, 154 | SM:479-490, 534-536 |

**Python-only checks that are live on the native path today.** The Navigator must port or consciously drop each:

| # | Check | Cite | Guards | Verdict for the port |
|---|---|---|---|---|
| P1 | Reported edits ⊆ plan (places == plan.places, breaks ⊆ plan.breaks), else raise | ND:587-589 `[V]` | the motor going beyond its plan | port as an assertion (a Navigator-side bug check) |
| P2 | Fresh geometry: every break cell empty, every place a full cube or the scaffolding block, material match | ND:590-599 `[V]` | map agrees with the motor | port, reading the **live** cell (no lag). Note that a "cube" place confirmed by `full_cube` vs Java `cube` agree. |
| P3 | Stock debit: `actual == before + acquired − count` per item via the `building_pickups` ledger. No ledger → raise | ND:600-614 `[V]` | real inventory debit | **port, but the ledger comes from mcb-lab** (bridge.py:536-549 `[V*]`). mcb-body has no pickup counter (grep `[V*]`). Needs a body-side pickup counter or a defined rule; see risk R3. |
| P4 | 2 s wall confirmation deadline → **whole goto fails** | ND:850, 868-871 `[V*]` | lagging map / stock | becomes a tick bound (40 ticks). On a live read it should almost never wait. |
| P5 | Queued-step re-validation before handover (`_begin_queued_step`). `prepare_step` / `prepare_pillar` re-derives the step on fresh cells and requires `set(breaks)`, `places`, `kind` and `exit` **identical** to the planner's (NS:1028-1043). Native kinds use `native_edit_matches`; scaffold steps use `scaffold_step_matches` (NS:64-157, 997-1027) `[V*]` | NS:997-1070 | a forecast that no longer holds | **do not port the equality.** Port the `scaffold_step_matches` semantics for all kinds: cells to fill known, empty and not protected; cells to cut known; stock held. The live StepMotor already re-checks each cell. The comment at NS:1049-1050 records 733 refusals in one run. |
| P6 | `prepare_gap` gate before `follow_gap` | GJ:21-68 via NS:505 `[V]` | landing must be SAFE + FULL (Java: cube only, GM:46) | port the SAFE landing check into the Navigator's gap admission |
| P7 | Commit walk: 80 ticks / 30-tick stall after a confirmed step | NS:1275-1290 `[V]` | walking onto the edited cell | port |
| P8 | Failure bans (40 ticks) and the protection window (radius 2) | ND:838-840, 1096-1108 `[V*]` | replan diversity, 16 KB POST limit | port the ban. The window is a transport artifact, so pass the full set in-process. |
| P9 | `own_footholds` added at submit and at confirm; `own_breaks` with original states for restore | ND:876, 1109; NS:933+ `[V*]` | build cleanup, never re-mining own footholds | port into the Action result |
| P10 | Falling side-neighbour policy (`allow_falling_neighbours`) | TS:506-510 `[V]` | Python refuses a cut next to gravel; Java ignores it by "owner ruling" (SM:556) and the planner ignores the flag (RP:1711) | drop (Java behaviour wins) `[I]` judgement |

**Java-only:** dead-time timers, gravel settle, chunk-loaded ray guards, occluder / plant / flower clearing, scaffold-drop logic, hand-dig fallback, pillar jump launch, gap flight control (SM / GM as cited) `[V]`.

### 4.4 Settling the TS:744 "cut preconditions changed" suspect

`[V*]` read: TS:650-760, NS:1221-1255, ND:740-899, ND:1076-1130.

- **Where it lives.** TS:744 is inside `StepExecutor.decide`. That runs only from NS:1222, when `controller.terrain` is already set at the start of a `decide` call.
- **The native path normally never reaches it.** `_begin_queued_step` and `_plan_terrain_step` set `terrain` inside `decide`, and in the same pass D7 submits `follow_step` (`breaks ∨ places ∨ kind ≠ step`) and `continue`s (ND:1076-1130). While `active_step` is set, the loop never reaches `decide` (ND:814-824 `continue`). Both outcomes set `terrain = None` before the next `decide` (ND:841, 884).
- **The exception: a no_drive probe.** While a stance probe holds `no_drive=True` (CB:521-523), D7 is skipped (ND:1078). A plan with edits that reached `terrain` then runs `StepExecutor.decide` on every pass while the body stands still. Each pass re-runs `prepare_step` on 5-tick-fresh cells (TS:741-745). It can fail with "cut preconditions changed", "terrain stance is no longer safe" or "left terrain work stance", which adds the edge to `failed_edges` (NS:1242-1246) before Java ever sees the step `[V*]` code path. Live occurrence `[I]`.
- **Pure walk steps.** A `kind=="step"` plan with no edits is never submitted as a step. `StepExecutor.decide` runs with zero operations, so TS:741 is unreachable `[V*]`.
- **The real "Python fails what Java would complete" paths on native:**
  - (a) P5 re-derivation equality, before handover. Python `prepare_step` refuses where Java would cut: hand-dig with no tool (TS:498 vs SM:408-412), a falling side neighbour, a neighbour not yet in the 5-tick fresh window;
  - (b) P4, a confirmation timeout on a lagging fresh map or stock, which fails the whole goto;
  - (c) P3, a stock mismatch from pickups outside the lab ledger;
  - (d) the no_drive probe case above.
  - All four are `[V*]` code paths.
- **Conclusion.** The TS:744 path itself is reachable only through the no_drive probe. The Navigator removes all four by reading the live world and letting StepMotor own per-cell validity.

---

## 5. Abilities and special movement

**Project rule** (memory "abilities always on"; CB:170-173 comment `[V*]`): movement abilities are never switched off per task, and edits go through protected cells and cleanup. **Today's code breaks it in three places** `[V*]`:
- `no_placing` sets `baritone_moves=False`, which also disables ladder and water-landing moves (RP:1144, 1309) (CB:2016).
- `no_placing` / `walking_with_edits` can lower `max_drop` (CB:2004-2007, 2040-2043; used by site-prep fill, site_prep.py:1011-1013 `[V]`).
- `no_opening_doors` (CB:1975-1983; BRN:2461, 2469 `[V]`).

The Navigator must decide each: see risk R4.

| Ability | Decided today | Navigator must own |
|---|---|---|
| Doors | Planner: `edits.doors` only if `use_doors` (BS:228). Motor: `use_doors` on `follow_route` / `follow_gap` (ND:626-627). View: `RoutePermissions` / `BuildingMoves.view`, defaults doors=false, vines=true (RoutePermissions.java:7-23); Python `BuildingView` opens `*_door` / `*_fence_gate` except iron (building_view.py:22-29). The door op is in BR preTickTail (java_inventory). `[V]` | Pass `use_doors=true` always (companion policy, CB:193). Keep a per-goal "do not open door cells X" protection instead of a global off switch `[I]` proposal. |
| Ladders and vines | Planner `extra` + `allow_climb`; CLIMBABLE sets mirrored (grid_cache.py:34-44, RP:43-45); motor climb gating (RM:112-117, 267, 274). Start node uses a climbable feet cell (NS:1208-1213). `climb_vines` defaults true. `[V]` | Always on. Ladders are not tied to `extra` per task. |
| Water, swimming, wading | Planner `swim` / `planner_swim` (SWIM 20/2.2, flowing ×1.5, landings ≤ 24; RP:41, 73-74; RM:71). Motor swim, tread and surface, drowning `air·3<maxAir` (RM:177-213, 466-469). Python: `flowing_cut` (ND:281-306), floating arrival (NS:1319-1332), `surface_height` start (NS:1214-1220; WM:14, 43-56), air-recovery mode blocking submits (NS:1167-1195). `[V]` | Port the flowing cut, floating arrival, surface start node and "no route submit while air recovery is active" (or confirm the RM surface reflex makes it redundant `[I]`). |
| Gaps | Planner `max_gap` (≤ 2); Python `prepare_gap` (GJ:21-68); Java GapMotor. A gap failure ends the goto (ND:798-801). `[V*]` | Admission (P6). On failure: **ban the edge and replan** instead of failing the goto (proposal; today it fails). |
| Pillaring | Planner pillar edges (`extra ∧ allow_pillar ∧ canPlace`, RP:778); Python `prepare_pillar` re-validation (PP:54-74); StepMotor `pillar`. No commit walk after a pillar or downward step (ND:877-883). `[V*]` | Same. `max_pillar_height` 3 is Python-only (no Java cap) → add to admission. |
| Scaffolding | Planner scaffold cells within 6, capped by `scaffoldSupply` (RP:1293-1307); scaffold-drop crane 5 + shaft ≤ 32 (SM:204-225); Python `scaffold_step_matches` (NS:128-157); stance on a scaffold top (CB:2164, 2699). `[V]` | Same; scaffolding first (ARCHITECTURE_CONTRACTS). |
| Bridging | `allow_bridge` and the place anchor "bridge from source" (SM:692-694). `[V]` | Same. |
| Protected cells | policy `protected_positions` + `own_footholds` + `protected_blocks`; costly cells (section 3.4). `[V]` | A per-goal protected set (from the build board), plus own footholds. |
| Cleanup of own edits | Not done by navigation. CB copies `own_footholds` / `own_breaks` to `stray_*` (CB:1738-1742). `build_runner` adopts them as scaffolds, restores broken blocks, and takes down towers (BRN:1771-1834, 1898-1965). `[V]` | Return the placed and broken cells (with their prior state) in the Action detail. The job layer cleans up (arch: scaffolds on the BuildBoard). |
| Hurt drops | `allowing_hurt_drops` raises `max_drop` to `hurt_drop()` 3..12 keeping 6 HP (CB:919-957). `[V]` | Price the drop by health in the planner (D7) rather than a context switch `[I]`. |

---

## 6. Failure reasons a caller receives, and what callers do

**What the Python API returns today.** Every walk method returns `bool`. `walk_to_drop` alone can also return `None` (CB:1764-1765, 1839-1862) `[V*]`. Exceptions come only from wrappers: `StallError` and `BodyDied` (progress_watch.py:31-37, 130-210) `[V]`. Reasons live only in logs: `arrived`, `deadline`, `stuck`, `unreachable`, `stalled`, `incomplete`, `error: <ControllerFailure text>`. ControllerFailure texts are listed in section 1.2.

**Side outputs callers read:** `boxed_in` and `shut_in` (BRN:603-605), the end position, `stray_footholds` / `stray_breaks` and the edit counts `[V]`.

| Caller | Call (goal) | On failure | Cite `[V]` |
|---|---|---|---|
| `Session.goto` | `go_to(place)` / `walk_far(pos or player feet, radius)` | `JobFailed("I could not get to X; I stopped at …")` | SES:1236-1263 |
| `Session.follow` | `walk_to(feet(last_seen), distance)` | wait 20 ticks, loop for ever (until cancelled) | SES:1698-1735 |
| Attack `_approach` | `walk_to` (arena, `walk_wall(4 s)`), `walk_far` (far, r=6), retry r=2 | far: wait `ATTACK_WAIT_TICKS`; directive and retry moves ignore the result | SES:1380-1411, 1565-1647 |
| Flee / regroup / shelter / arm | `walk_to` r3 at headings 0/±45/±90 ×12 blocks; r3; `walk_far` r2; `goto_stance(chest, 3.5)` | next heading, then wait 10; `_rest()`; `_rest()`; chest marked spent | SES:1114-1164 |
| Build `_stance` / `attempt` | `goto_stance(pos, 4.5, avoid)` | escalation ladder: drop (hurt drop) → get out (pillar / climb out / get down) → tower → unwedge → stop after 5 s → `escape_hole` → last try. Then `no_stance` (fails=3, skip, retried in up to 2 later rounds). `STANCE_REASONS` {out_of_reach, state_unreachable, entity_in_way} → add stance to avoid, retry. | BRN:58-119, 379-509, 589-635 |
| Build tower / bridge / pillar | `goto_stance`, `walk_to(cells[0], 0.6)` | `_drop` / `_take_down` the temporaries, return False | BRN:901-978, 1242-1258 |
| Build `_propped` / survey | `goto_stance` / `walk_to` | result ignored | BRN:210-234, 546-584 |
| Site prep `_approach` | `walk_to(spot, 0.45)` or `goto_stance(cell, 3.0)` | cell → `unreachable`, blocked at the end | site_prep.py:379-424, 519-544 |
| Site prep sweeps | `walk_to(.., 2.0 / 0.8 / 0.45)` | ignored. After 4 walks without an edit → per-cell stance search. `StallError` → skip the cell, re-raise after 6. | site_prep.py:501-513, 669-715, 990-1013 |
| Gather `reach_and_do` / stations | `goto_stance(pos, 4.5 or 3.5)` | `Result(False, "no_stance")`; 3 tries with avoid; `stalled` after 120 s without inventory change | gather_runner.py:54, 103, 386-400, 938-985 |
| Gather explore / drops / mobs | `walk_to(ring, 2.0)`, `walk_to_drop(0.8)`, `walk_to(mob, 2 / 8)` | next ring point; None → retry falling up to `FALL_RETRIES`; ignored | gather_runner.py:402-440, 607-614, 1059-1089 |
| `gather_dig` / `gather_strip` | `walk_to(stair, 0.8)` then `0.3` | `walk_failed` is fatal to a descent; tunnel walk-back ignored | gather_dig.py:219-392; gather_strip.py:168-216 |
| `tree_removal` | `goto_stance(base, 3.0)` → fallback `walk_to(base, 3.5)`; column `walk_to(base, 0.3)` | never gives up on no stance; breaks what is in reach | tree_removal.py:405-470 |
| `natural.py`, `companion_attack`, `companion_pursuit` | no body walk calls; natural drives its own SegmentedController / GoalController | — | grep `[V]`; natural.py:479-509 |

**Required `Action` contract** `[I]`, derived from the table:
- `DONE`.
- `FAILED` with a reason from {`unreachable`, `stuck`, `stalled`, `no_progress`, `deadline`, `cancelled`, `died`, `incomplete`}.
- `detail` = {end pose, `boxedIn`, `shutIn`, footholds placed, cells broken with prior state, edits placed and broken, last plan status} plus, for `Drop`, `falling`.

The callers' escalation ladders stay in the (later) build and gather ports. The Navigator must not swallow `boxedIn` / `shutIn`.

---

## 7. Other bodies and people

- **The planner knows nothing about other entities except hostiles.** The only entity input is `threats` (visible HOSTILE positions). Its cost multiplier is off by default because `mob_coefficient` = 1 and RP:520 runs only when ≠ 1 (BS:271; profiles.py:61-67; RP:520-526) `[V]`.
- **No request carries occupied or claimed cells.** Greps for claimed / occupied / peer / reserved in BS, NS, RP, TP and RM found nothing `[V]`. LiveTerrain is block facts only `[V]`.
- **The only reaction to a body on the route comes after the fact.** On `route_no_progress`, `blocking_entities` sweeps the edge against entity boxes (bbox, or widths 0.9 / 0.4 / 0.6, height 1, +0.3 margin, vertical overlap sy..ty+1.8) (ND:180-224). `no_progress_decision` (ND:227-255) `[V]` then decides:
  - retry ≤ 2;
  - then kill, only if every blocker is an unnamed CLEARABLE animal (sheep, cow, pig, chicken, rabbit, mooshroom, goat) and no named or unknown entity is within 1.3 of an edge cell;
  - otherwise ban.
  
  A **player or another bot** blocking an edge is therefore **banned** with escalation up to 6400 ticks. The mod refuses to attack players (ND:168).
- **Goals and stances ignore entities.** `_overlaps` checks only the body's own box (CB:2601-2610). `entity_in_way` from `place_block` is a caller retry reason (BRN:119) `[V]`.
- **The threat reflex** retreats from hostiles only (RR:11-18) `[V]`.
- **`on_pass`** lets a build avoid placing into cells the motor still has to cross. That is the body's own route, not another entity's (ND:725-734) `[V]`.

**Conclusion:** nothing today accounts for another bot or person standing on the route or goal, except the post-hoc ban. The arch.md contract ("other bodies and claimed standing cells are planner costs") is new work, not a port.

---

## 8. Proposed Java design

Everything goes in mcb-core `nav` (package `com.vulpine.mcb.core.nav`) unless marked mcb-body. Each class stays under about 400 lines. It reuses `route` (RoutePlanner, RouteMotor, TerrainPlanner, RouteReflex, LiveTerrain) as libraries `[I]` design.

### 8.1 Core classes

| Class | Responsibility | Ports from |
|---|---|---|
| `Goal` (sealed: `StandAt`, `StandOn`, `Reach`, `Follow`, `Drop`) | goal data and validation | section 2 |
| `Arrival` | the arrival predicate per goal (radius, yTol 0.25, floating, interacts / placesFrom with the real eye, the `crowded` check) | NS:1319-1343, CB:2674-2684 |
| `StanceFinder` | candidate enumeration (target excluded, scaffold column `col_low`), standable or tower top, interacts / placesFrom, ranking key, "sound" re-sort, failed-stance cooldowns (600 ticks), walk-only probe cooldown (200 ticks) | CB:2134-2202, 2658-2793 |
| `ReachTest` | eye ray (0.1 step, unknown blocks, scaffolding eye cell). Place sight: a 19-point face click giving the state (needs place_sight / place_state logic; shared with the later BuildOrder) | IG:9-66, place_sight.py, place_state.py, CB:425-453 |
| `NavPolicy` | movement (always-on abilities), edit permissions and budgets, materials and temporaries order, protected / costly / protected blocks, wall ticks, `heuristicWeight`, `unknownPenalty`, `nodeLimit` | CB:164-207, 1467-1564, 1975-2115; temporary_blocks.py |
| `PlanRequests` | builds RoutePlanner / TerrainPlanner instances from goal + policy + start node + history, with the exact options in section 3.2. `start` from `StartNode` | BS:144-290, 411-435 |
| `StartNode` | `_stance_node` rules, climbable feet, water surface start | NS:878-931, 1196-1220 |
| `EdgeMemory` | failed edges, bans `min(200·2^(n-1), 6400)`, step bans 40, footprint staleness (box ±1, y−1..+2, unknown ≠ change) fed by `WorldChanges`, session persistence, `_goto_edges` sharing, `_unban_start` | ND:60-163, 709-721; BS:347-359 |
| `Blockers` | the swept-box entity test, retry, kill, ban decision, clearable set, guard radius 1.3 | ND:165-255 |
| `RouteShaper` | walkable / ordinary cut, 32 cap, flowing-water cut, dead-end trim, approach nodes, `remainingTicks`, splice join rules | ND:258-320, 470-568 |
| `Prefetcher` | refresh start (`REFRESH_AHEAD`), skip rules, route-ahead change detection via `WorldChanges` (3×3, −1..+2), `EXTEND_TICKS`, `PLANNING_TICK_LOOKAHEAD`, partial stickiness `_committed` | ND:331-467; MC:16-65; NS:722-747 |
| `EditSequencer` | terrain queue from TerrainPlanner and route edit edges, light re-validation (P5 replacement), gap and pillar admission (P6, pillar height), confirmation (P1-P3) as a tick bound, the commit walk (P7), the own-edits ledger (P9) | NS:762-805, 997-1090, 1256-1312; ND:584-614, 814-893 |
| `NavWatch` | all stop clocks in ticks: goal progress 2400 / 4800 / 180, StuckGuard 200 / 0.5 (paused while editing or planning), unreachable 60, search stall 150, geometry storm and refusal storm 6, wall | ND:744-783; CB:468-610 |
| `Navigator` | the per-body state machine (8.3); owns `Action`; one goal at a time; `retarget` for Follow without cancel | ND:646-1187, NS:1126-1545, CB:1665-1776 |
| `GoToAction` | `Action` impl: RUNNING / DONE / FAILED, `reason()`, `detail()` | — |
| `NavEvents` | structured events (section 8.4) | ND `client.record` calls |
| `PredictedWorld` | a `WorldView` overlay with planned edits, for planning past in-flight edits | BS:87-112 |
| `RouteReaderAdapter` | adapts `WorldView` (+ optional `RememberedTerrain`) to the `RouteGeometry.Reader` / `LiveTerrain` facts the planner and RouteMotor read | LT |

### 8.2 Ports

Interfaces live in core; the implementations live in mcb-body and in sim.
- `WorldView` / `WorldChanges` (arch.md).
- `Pose`: position, velocity, yaw, onGround, inWater, eyeInWater, air / maxAir, food, health, eyeHeight.
- `Inventory`: counts over 36 slots, hotbar, free slots, **pickupCount(item)**, a body-side ledger (see R3).
- `EntityView`: type, uuid, pos, bbox, named, hostile, isPlayer, isBody.
- `RememberedTerrain`, optional: a reader for cells outside loaded chunks / radius (today PlannerMap). Null means unknown.
- `MotorPort`, mcb-body:
  - `startRoute(id, points, MovementPolicy, useDoors, climbVines, centerOnly, arrivalRadius, flee)`
  - `startStep(id, StepPlan, TerrainPolicy, tools)`
  - `startGap(id, GapPlan, policy)`
  - `cancel(reason)`
  - `status()` → {kind, id, state, reason, nextIndex, brokenPositions, placedPositions, issued}
  - `reflexActive()`
  - `clearMob(uuid)` → Action
  
  RouteMotor is pure and could run in core, but StepMotor and GapMotor are `ServerPlayer`-typed (SM:456, GM:55 `[V*]`). Keep all three behind `MotorPort` so the in-memory tests use a `SimMotor`.
- `PlanBudget`: expansions per tick per body. RoutePlanner slices by 10 ms wall time today (BR:244), which breaks "no wall clock in logic". Give the planner a node-count slice; see R5.

### 8.3 States and tick flow

**States:**
- `PLANNING`
- `AWAITING_TERRAIN` (support unknown)
- `FOLLOWING` (sub: prefetching)
- `CENTERING`
- `STEP_RUNNING`
- `CONFIRMING` (≤ 40 ticks)
- `COMMIT_WALK` (80 / 30 ticks)
- `GAP_RUNNING`
- `REFLEX_WAIT`
- `AIR_RECOVERY`
- `ARRIVED`
- `FAILED(reason)`

**Wiring.** Called from `BodyRuntime.preTickTail` in place of the Python poll. Keep BR thin: a new mcb-body `NavigatorHost` holds the Navigator per body and implements the ports.

```
tick(t):
  if goal replaced: motor.cancel("goal_replaced"); reset
  edgeMemory.expire(t); edgeMemory.dropStale(worldChanges since last tick)
  if watch.stop(t) -> FAILED(reason)            // progress, stuck, unreachable, stalled, wall
  if goal is Follow: maybe retarget (>=2.0 blocks), no cancel
  if motor.reflexActive(): state=REFLEX_WAIT; return
  switch state:
    GAP_RUNNING:  done -> FOLLOW/PLAN ; fail -> ban edge, replan   (today: goto fails)
    STEP_RUNNING: edits_ready -> CONFIRMING ; else ban 40, clear forecast, replan
    CONFIRMING:   live cells + inventory debit ok -> COMMIT_WALK (not pillar/downward) ; timeout -> FAILED
    FOLLOWING:    following -> prefetch/splice ; done -> decide ; needs_replan -> section 1.5 table
  decide():  StartNode -> arrival -> centering -> edits queued -> plan/advance (PlanBudget) -> shape route -> submit
  emit NavEvents
```

The motors then tick in the same server tick (BR's existing `tickRoute/tickStep/tickGap`). Planner slices run inside `decide` within `PlanBudget`. `MAX_PLANS` / result-retention coupling disappears because the Navigator holds its planners directly (BR:247, 330 `[V]`).

### 8.4 Events the tooling still needs `[V]` (consumers)

`search_caps.py` pairs Python `request` records of `plan_route` (node_limit, start, goal, edits) with `plan_finished` (search_caps.py:60-117 `[V*]`). `run-battery.py` fails a check on a near-goal cap hit (run-battery.py:20-21, 238-239 `[V*]`). **Once Python stops sending `plan_route`, the cap verdict silently passes.** The Navigator must therefore emit:
- `plan_accepted {plan_id, start, goal, node_limit, edits summary, terrain}`
- `plan_finished {status, expanded, length}`

`search_caps` must be changed to read them.

Also emit the existing names for `idle_gaps` / `timeline` / `watch_digest` / `planner_trace` (they read `navigation_tick` and `native_*` events, per the grep of scripts/analysis `[V]` file list; fields `[I]`): `native_route_finished`, `native_route_edge_rejected`, `native_route_no_progress`, `native_step_confirmed` / `_failed`, `native_gap_finished`, `terrain_step_refused`, `goto_done{ok, why}`.

### 8.5 Admin op and Python client

- `goto {body, goal:{kind, ...}, policy:{...}, wall_ticks}` → `goto_accepted`, then `goto_done` / `goto_failed` events with the detail of section 6.
- `CompanionBody.walk_to`, `walk_far`, `goto_stance` and `walk_to_drop` become thin senders and waiters until build and gather move to Java `[I]`.
- `goto_stance`'s escalation-free part (G0-G6) moves wholly into `StanceFinder` and `Navigator`.

---

## 9. Test plan

### 9.1 JUnit on an in-memory world (SimWorld + SimMotor)

Behaviour groups come from the Python tests, with counts of Python `def test_` cases (subagent, from names and asserts `[V]`). Port the behaviour, not the plumbing.

| Source file (tests) | Behaviour group → JUnit | n |
|---|---|---|
| test_native_driver.py (59) | route hand-off carries door, vine and climb policy; descents go as steps; protection near the plan | 11 |
| | the motor owns the route; route-ahead reporting | 3 |
| | an ordinary route stops before a gap; approach kept before a dead end | 2 |
| | refusals: replan around, 6 → stuck, refused centring not re-requested | 4 |
| | splice / prefetch joins only when safe, cap 32, no resubmit when unchanged | 3 |
| | replan ahead from `REFRESH_AHEAD`; drop no-op replans; one per map | 3 |
| | prefetch past edits on the predicted world; a failed edit discards it | 3 |
| | replan only when route-ahead geometry changes; a complete route is not replanned; end within the radius is complete | 3 |
| | geometry storm → stuck; fewer kills replan; goto failure ≠ episode failure | 4 |
| | edge bans: expiry, doubling, cap, carried across walks, lifted on footprint change, not lifted by unknown, lifted mid-walk; step ban 40 | 10 |
| | mob blockers: retry then kill a sheep, failed kill bans, unkillable banned, items and far mobs ignored, bystander or named not cleared, bbox used | 8 |
| | goal no-progress: stall ends, detour while advancing survives, standing or index-1 resubmit triggers, confirmed step keeps it alive | 6 |
| | edit confirmation geometry + pickup-adjusted debit; scaffold-drop confirm | 2 |
| | a probe becomes the walk | 1 |
| test_precise_arrival.py (11) | centre first for an off-centre goal; interaction checks the real eye; no centring off-level or after refusal; dry verdict holds until the way changes; planner reached but arrival failing ends the goto | 5 |
| | start-node correction: pond rim, stair edge, stair sliver, lily pad, scaffold cell | 6 |
| test_movement_policy.py (4) | sprint needs food and fresh swept geometry; invalid policy rejected; drop limits | 4 |
| test_terrain_steps.py (15) | permission, stock and protection gates; cut / rise rules (unknown fluid, gravity, tool, 5-cut rise); placement confirmation and pickup reconciliation | 15 (the Python executor parts become StepMotor / EditSequencer cases) |
| test_pillar_steps.py (14) | preconditions, jump window, exits (straight, tower top, stair top, scaffold top), a solid tower starts | 14 |
| test_gap_jump.py (8) | gate (runway, clearance, landing safe, food); revalidate before takeoff; fall = failure; 4 directions | 8 |
| test_water_movement.py (18) | surface height, deep surfacing, overhang sideways, head-out ends recovery, ice or lily ceiling, flowing wadeable but costlier, bubble column hazard, lava never, land → water drop needs a floor | 18 (partly RM / RP cases already) |
| test_scaffold_step_recheck.py (5), test_staircase_steps.py (5), test_bridge_steps.py (2) | scaffold recheck (filled or unknown refused, reserve on solids only); stack limits, fail-closed base, layer confirm; bridge needs permission and an anchor | 12 |
| test_companion_body.py (~95 of 151) | stance selection (avoid, visible face, real eye, walkable first, same side of a wall, clean feet, scaffold top yes / column no, bridge stance) | ~22 |
| | stance cover ranking; click gives the requested state | 6 |
| | goto-stance flow (skip when in reach, known stances first, skip unroutable, stop when no move, far → edit search, recheck on arrival) | ~18 |
| | failed-stance memory (per-candidate budget, cooldown, geometry reset, edges shared within one goto only) | 9 |
| | probe and partial routes (probe → walk, dead-end partial not re-walked until the map changes) | 11 |
| | goto stops (arrived, deadline, unreachable, StuckGuard, no-move search, hops) | 9 |
| | permissions (doors and vines without edits, climb on scaffolding, fill walk drop, walk_wall restore) | ~9 |
| | radius accounts for motor arrival; follow retarget (4) | 5 |
| test_follow.py (3), test_companion_session.py (~9 nav) | follow retarget threshold, last-seen goal, slab heights; goto pos / place / player, unseen fails, failure reports the stop position | 12 |
| test_production_planner_integration.py (5 of 7) | stale goal cannot adopt a report; prefetch adopted after movement; replaced search cancelled; unreachable → terrain forecast; dry step holds | 5 |
| test_body_search.py (~8 of 22) | pricing (iron ore and a wooden pick, reserve from solids only, scaffolding as a separate supply), node limit 4000 / 10000 | ~8 |

**New, not in Python:**
- (a) two bodies on one corridor: a body on an edge is a cost, not a 6400-tick ban;
- (b) a human places a block on the route → `WorldChanges` triggers a replan within 1 tick;
- (c) a goal beyond the loaded area → segment-and-replan with `RememberedTerrain` null;
- (d) determinism: the same SimWorld and inputs give the same events;
- (e) every stop clock in ticks.

Coverage: ≥ 80% lines per package, aim 90% (arch.md).

### 9.2 Live battery that qualifies navigation

From `.claude/skills/mcb-qualify/SKILL.md` and `scripts/run-battery.py` `[V]`. Any `mcb-body/**` change requires build-mod → stop → mod-install → start, then:

| Check | Script | Proves |
|---|---|---|
| `hill-default` | `check-hill-navigation.py --variants 2` (all kinds: walk, cut, place, mixed, prefetch, slab, stairs, drop, bridge, staircase, pillar, gap, water, ladder) | ordinary survival movement and edits |
| `hill-water` | `--kind water --swim --collision-shapes --control-profile dev-native-route-v1` | swim routes |
| `hill-ladder` | `--kind ladder --climb` | `ladder_verified` |
| `wading`, `wading-trapped` | `check-companion-wading.py [--trapped]` | the natural pond shelf and escape |
| `scaffold` | `check-companion-scaffold.py` | scaffold climb |
| `vine-escape` (full battery) | `check-companion-vine-escape.py` | out of a 2-deep pond up vines, no placing |
| `scaffold-course` (Q3), `scaffold-challenges` (full), `site-fill`, `natural-ops` | as named | scaffolding, fill walks, ops after `follow_route` |

The pass rule includes no 5 s standstill and no near-goal node-cap hit. **The cap rule depends on the event contract in 8.4.** After that, run a Q3 small-house build and gather-iron for the caller paths.

`check-hill-navigation.py` itself drives SegmentedController + `control_loop.drive` (imports at lines 12, 28, 33 `[V]`). It must be rewritten to send `goto` before the old modules are deleted.

---

## 10. Deletion list

### 10.1 Tier A: deleted in the Navigator wave

Line counts by `wc` `[V]`.

**src/mclab modules (4,997 lines):**

| Module | Lines |
|---|---:|
| `navigation_segmented.py` | 1545 |
| `native_driver.py` | 1244 |
| `body_search.py` | 435 |
| `planner_map_transport.py` | 398 |
| `water_movement.py` | 298 |
| `planner_session.py` | 233 |
| `pillar_steps.py` | 224 |
| `gap_jump.py` | 165 |
| `plan_sets.py` | 157 |
| `map_change.py` | 65 |
| `terrain_placement.py` | 64 |
| `follow.py` | 62 |
| `building_view.py` | 46 |
| `route_types.py` | 33 |
| `terrain_geometry.py` | 23 |
| `planner_values.py` | 5 |

- `plan_sets.py`'s only importers are `planner_session` and `planner_parity` `[V*]`.
- `follow.py` moves into the `Follow` goal.

**Shrink, not delete:**
- `terrain_steps.py` (871): delete `StepExecutor`, `prepare_step`, `cut_allowed`, the supply and confirmation helpers. Keep `TerrainPolicy` plus validation and the `EXCAVATABLE` / `FALLING` tables while their KEEP users exist. Estimated ~650 lines go `[I]`.
- `companion_body.py`: delete `StuckGuard`, `_GotoController`, `_navigate`, `_hop_toward`, `_stand_y`, `stances`, `places_from` and helpers, `_goto_stance`, `_chosen_again`, `plan_ahead` / `_take_ahead`, the `walk_far` / `go_to` internals, and the policy context bodies (they become `NavPolicy` payloads). About 1,100-1,300 lines `[I]` (ranges CB:406-700, 1202-1277, 1467-1837, 2134-2202, 2557-2793 read).

**Tests (5,604 lines, 210 tests; deleted, with behaviours re-homed in JUnit 9.1):**

| Test file | Lines | Tests |
|---|---:|---:|
| test_native_driver.py | 2030 | 59 |
| test_planner_map_transport.py | 453 | 18 |
| test_body_search.py | 427 | 22 |
| test_precise_arrival.py | 347 | 11 |
| test_production_planner_integration.py | 333 | 7 |
| test_plan_sets.py | 332 | 12 |
| test_terrain_steps.py | 314 | 15 |
| test_water_movement.py | 296 | 18 |
| test_pillar_steps.py | 253 | 14 |
| test_planner_session.py | 172 | 7 |
| test_gap_jump.py | 153 | 8 |
| test_staircase_steps.py | 135 | 5 |
| test_scaffold_step_recheck.py | 124 | 5 |
| test_planner_core.py | 91 | 3 |
| test_bridge_steps.py | 81 | 2 |
| test_follow.py | 47 | 3 |
| test_building_view.py | 16 | 1 |

**Trim:**
- test_companion_body.py: ~95 of 151 walk, goto and stance tests.
- test_companion_session.py: ~9 nav tests and the lazy `native_driver` / `control_loop` / `body_search` imports at lines 11, 1060, 1109.
- test_movement_policy.py: nav_seg import, line 6.
- test_terrain_transport.py: nav_seg import, line 7.
- test_planner_moves.py (2 tests, terrain_steps only): check what it pins before deleting.

**Scripts:**
- Delete `scripts/check-spatial-navigation.py` (120 lines; SegmentedController smoke, not in `CHECKS`).
- **Rewrite** `scripts/check-hill-navigation.py` (475; battery) to drive `goto`.
- **Rewrite** `scripts/analysis/planner_parity.py`. It rebuilds requests from Python `plan_route` records via `body_search.edit_payload` + `plan_sets` (lines 33, 35, 39, 164-167 `[V*]`); it must read the Java `plan_accepted` payload instead.
- `scripts/run-battery.py` imports no nav module (`[V*]` imports at lines 33-43), but depends through `search_caps` (line 239) on Python `plan_route` request records. Change `src/mclab/search_caps.py:60-117` to read Java plan events (8.4).

### 10.2 KEEP importers of Tier A and what each needs

All import lines `[V*]` by grep.

| Importer (line) | Import | Needs instead |
|---|---|---|
| companion_body.py:53 | `from mclab.body_search import BOXED_IN_NODES` | `boxedIn` from the goto detail |
| companion_body.py:57 | `from mclab.control_loop import NATIVE, drive` | the `goto` op + wait for `goto_done` |
| companion_body.py:64 | `from mclab.native_driver import EdgeFailures` | Java `EdgeMemory` (session per body) |
| companion_body.py:66 | `from mclab.navigation_segmented import SegmentedController` | none (deleted subclass) |
| companion_body.py:79 | `from mclab.terrain_steps import TerrainPolicy` | the trimmed `TerrainPolicy` as the `goto` policy payload |
| companion_body.py:1599, 1657 | `from mclab.planner_session import attach` / `detach` | none |
| companion_session.py:53 | `from mclab.follow import PLAYER, FollowTarget, feet_cell, find_player` | a `Follow` goal on `goto`; keep `find_player` / `feet_cell` / `PLAYER` as tiny helpers in companion_session or a 20-line module `[I]` |
| natural.py:23 | `from mclab.control_loop import LOCKSTEP, PROFILES, drive` | tier B decision |
| natural.py:28 | `from mclab.navigation_goal import GoalController` | tier B decision |
| natural.py:30 | `from mclab.navigation_segmented import SegmentedController` | the MCB natural entrant sends `goto` |
| natural.py:35 | `from mclab.terrain_steps import TerrainPolicy` | the trimmed `TerrainPolicy` |
| cli.py:127, dashboard_runs.py:50/300/482/809, run_config.py:22, run_launch.py:189, profiles.py:11 | `from mclab.terrain_steps import TerrainPolicy` | the trimmed `TerrainPolicy` (config only) |
| pathing_grid.py:19-20 | `EXCAVATABLE`, `FALLING as FALLING_BLOCKS` from terrain_steps | the kept tables (pathing_grid is PORT-WORLD) |
| dashboard_runs.py:268 | `from mclab.control_loop import PROFILES` | tier B |
| model_execution.py:14, navigation_runner.py:19 | `from mclab.control_loop import drive, record_selector` / `drive` | tier B (C1 / qualification lockstep) |
| check-hill-navigation.py:12, 28, 33; check-spatial-navigation.py:8, 11 | control_loop / navigation_segmented / TerrainPolicy | rewrite / delete (above) |
| planner_parity.py:35, 39 | `from mclab.body_search import edit_payload`; TerrainPolicy | rewrite (above) |

### 10.3 Tier B: conditional

These are legacy Python per-tick controllers for C1 / natural V8 / qualification courses. They do not serve the companion walk.
- **Modules:** `control_loop.py` (408; LOCKSTEP / PIPELINED), `navigation.py` (577; legacy planner and motor, plus `empty` / `full_cube` / `standable` / `rotation` helpers used by collision_geometry.py:11-12 and pathing_grid.py:18), `navigation_goal.py` (156; natural V8 only).
- **Tests:** test_control_loop.py (386 / 18), test_control_loop_ready.py (51 / 3), test_navigation.py (472 / 30), test_awareness.py (navigation_goal, 9 tests).
- **Decision for the orchestrator:** delete them with the natural V8 entrant and the C1 model_execution path, or keep them as frozen lab baselines. arch.md's "no two copies" argues for delete. Tier B adds 1,141 src lines.
- **Shared helpers stay** until the build / gather ports: `collision_geometry`, `grid_cache`, `interaction_goal`, `movement_policy`, `profiles`, `terrain_transport`, `temporary_blocks`, `place_sight`, `place_state`. They are imported by gather_fake.py:17-19, multi_build_session.py:17, place_sight.py:24, gather_dig.py:16, companion_attack.py:15, companion_defense.py:17, execution.py:290, observation_worker.py:9, run-build.py:39 and check-companion-wading.py:12 `[V]`.

**Size:** Tier A deletes 16 modules and 4,997 lines. Shrinking terrain_steps and companion_body removes ~1,750-1,950 more `[I]`. Tier A also deletes 17 test files (5,604 lines, 210 tests), trims ~105 tests in 4 more files, deletes 1 script and rewrites 3 scripts plus `search_caps`.

---

## 11. Open risks, ranked

1. **R1: Place-stance logic is the biggest behaviour store, and it is PORT-BUILD Python.**
   - `places_from` / place_sight / place_state, the scaffold-column rules, soundness re-sort, cover ranking, `crowded`, recheck and `_chosen_again` encode dozens of run fixes (CB:425-465, 2134-2202, 2584-2793 `[V*]`).
   - The `Reach(PLACE)` goal needs them in Java now. They also need runner context (required support, state, scaffold, cover), which today comes from Python `build_runner`.
   - If the wave ports only the planner-side reach, build stance quality regresses.
2. **R2: Remembered terrain.**
   - The live world covers loaded chunks within `terrain_radius`. Python plans today on the sensed and remembered map plus own-edit overlay and the predicted edits, and has PlaceGraph legs (sections 3.6, 2).
   - Far gotos and goals through unloaded chunks become unknown-penalty planning with no memory of seen-and-unloaded terrain.
   - Occluded / `current` / scored profiles cannot move without changing meaning.
   - Decide `RememberedTerrain` (keep PlannerMap as its implementation) before deleting `planner_map_transport`.
3. **R3: Stock confirmation depends on mcb-lab's `building_pickups` ledger** (bridge.py:548-549 `[V*]`). mcb-body has none (grep `[V*]`), and D9 keeps the mods independent. Without a body-side pickup counter, P3 either cannot run or will misfire.
4. **R4: The abilities-always-on rule vs current code.**
   - `no_placing` turns off `extra` (ladders, water landings), contexts lower `max_drop`, and `no_opening_doors` exists (CB:1975-2061, RP:1144 `[V*]`).
   - Porting them as-is breaks the rule; dropping them changes site-prep and door-finalisation behaviour. This needs Marc's call: suggested cost / protection replacements are in section 5.
5. **R5: Wall clock.** All Python stop rules are in seconds (2.5 / 10 / 20 / 30 / 90 / 2 s), and RoutePlanner slices by 10 ms nanos (BR:244). The port to ticks changes timing under server lag, and the nanos slice breaks arch.md's determinism. Use a node budget per tick.
6. **R6: Battery and analysis blind spots.** `search_caps` (and so run-battery's cap verdict), `planner_parity`, `idle_gaps`, `timeline` and `watch_digest` read Python-side request and `native_*` records. Without the event contract in 8.4 the battery passes vacuously.
7. **R7: Multi-body.** Nothing accounts for other bodies (section 7). With three bots, `route_no_progress` bans escalate to 6400 ticks on corridors another bot merely crossed. New planner costs and short claims are required, not ported.
8. **R8: Behaviour changes the port should make, which need sign-off.**
   - No P5 equality re-validation.
   - Gap failure as a ban instead of a goto failure.
   - No 2 s confirmation failure of the whole goto.
   - Falling side neighbours ignored (Java wins).
   - Each is marked in section 4.
9. **R9: TerrainPlanner fallback.** The legacy 4-move forecast is used after `unreachable` (NS:1509-1513). D4 says edits compete in one search. Keep it for parity first, then measure removal.
10. **R10: Motor boundary.** StepMotor (796 lines) and GapMotor are `ServerPlayer`-typed. The in-memory tests cover the Navigator against a `SimMotor` only. StepMotor's own cell logic stays live-verified (scaffold, site-fill, hill checks) until it is split into core logic + adapter.
11. **R11: Tier B undecided.** The natural comparison and C1 lockstep paths keep `control_loop` / `navigation.py` alive until decided. arch.md forbids leaving a second copy indefinitely.
