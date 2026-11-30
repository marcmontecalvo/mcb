# One-bot build time calibration for the N-bot simulator

Source: `D:\mcb-wt\multi-build`, `results/multi-baseline/index.csv`, event logs `results/companion/<run>/events.sqlite3` (and `bot-2/`, `bot-3/` subfolders for 3-bot runs). Companion data: `sim_calibration.json` in the same folder. Every number is tagged **M** (measured: a logged field) or **D** (derived: computed from logged fields by the rule given).

## Runs used

| phase | 1-bot pool (rounds 2 and 3) | 1-bot round 1 (control, used only in part C) | 3-bot round 1 (index exit code 1 for all three) |
|---|---|---|---|
| site | 20261129T183558880622Z r2<br>20261129T191449474720Z r3 | 20261129T172608309233Z | 20261129T173537244697Z<br>20261129T173537244697Z<br>20261129T173537244697Z |
| structure | 20261129T184527970869Z r2<br>20261129T192356580963Z r3 | 20261129T174708647492Z | 20261129T180934911203Z<br>20261129T180934911203Z<br>20261129T180934911203Z |
| details | 20261129T190453651432Z r2<br>20261129T194435505479Z r3 | 20261129T170613048746Z | 20261129T171606591049Z<br>20261129T171606591049Z<br>20261129T171606591049Z |

Round 1 1-bot logs and all 3-bot logs still have `events.sqlite3`, so nothing was skipped. Pooled statistics combine the two 1-bot runs of a phase; per-run numbers are in the JSON (`phases.<phase>.per_run`).

## Method

**Reading.** `mclab.event_log.records(<events.sqlite3>, types=[...])` (read-only, decoded payloads) in one pass per file into a slim pickle (`extract.py`), then analysis in memory (`analyze.py`, `aggregate.py`, `gen_md.py` in this folder). Tables/fields used:

| table row (`type`/`kind`) | fields | use |
|---|---|---|
| `server_event/received` | `tick`, `data.request_sequence`, `data.op` | admission tick of every request (M) |
| `request/<op>` | payload `sequence` (the request's own number, not the record `sequence`), `op`, `pos`, `action`, `items`, `route` (node list -> path length), `monotonic_ns` | what was asked; Python send time |
| `server_event/<op>_done`, `<op>_failed` | `tick`, `data.request_sequence`, `broken`, `ticks`, `moved`, `reason`, `inventory` | completion tick (M); break block type (M); items moved (M); tool via inventory damage delta (D) |
| `server_event/plan_accepted`, `plan_finished`, `plan_cancelled` | `tick`, `plan_id`, `status`, `expanded` | planning latency in ticks (M) and wall ms (request record to plan_finished record, D) |
| `server_event/route_accepted`, `route_progress`, `route_stopped`, `route_cancelled`, `step_accepted`, `step_progress`, `gap_accepted`, `gap_progress` | `tick`, `route.state`, `route.motor_ticks`, `reason` | route / terrain-step / gap-jump intervals (D) and outcomes (M) |
| `server_event/policy_sample` | `tick`, `data.body.position`, `sprinting` | position every tick (22k+ samples per phase run) for speed, distance, pair proximity (D) |
| `native_route_*`, `native_step_failed`, `terrain_step_*`, `gap_jump_*` | counts | failure counters (M) |

**Definitions (all D unless stated).**
* *Admitted* = `tick` of `received` for the request's `request_sequence`. *Done* = `tick` of `<op>_done`/`_failed`. Duration = done - admitted. (The server runs place/container/craft/equip/use/furnace on the admission tick, so their duration is 0 ticks; break shows `ticks - 1`.)
* *Window* = first admission of a work op (plan/route/place/break/container/...) to the final `stop`/`release`/`despawn` request. It differs from the digest's `ticks` (gather + build) by +0.2 to +0.6 %. For 3-bot bots the window ends at the bot's last work event.
* *Time budget.* Every tick in the window gets exactly one class, by priority: act (op kind) > terrain step > gap jump > route following > plan in flight > idle. Idle runs of 100 ticks or more (5 s, the project's stall threshold) are labelled *stalled_idle*; route/step/plan activity with under 0.02 blocks of movement for 100+ ticks is *stalled_in_flight_motionless*. Remaining idle = *think/poll gap*. Because the classes partition the window, the sum is exact; the residual that matters is window vs the digest's tick count (table below).
* *Request occupancy* (second view of the same window): each tick is charged to the most recently admitted real request (place, break, container, craft, use, equip, furnace, plan_route, follow_route, follow_step, follow_gap, cancel_route, cancel_plan). Bookkeeping requests (heartbeat, natural_markers, plug_keep, route_policy, planner_set/map, natural_path) are folded into the previous op.
* *Walk* = the plan/route/step/gap activity between one op's done and the next op's admission. *Route* = one `follow_route` acceptance to its end.
* *Speed* = horizontal position change per tick over ticks inside a route interval. 'Moving ticks' excludes ticks with under 0.05 blocks/tick.
* *Per placed block* = ticks from one successful `place_block_done` to the next, split by the tick classes in between.
* *Chest trip* = a run of `container` ops (craft/furnace may sit between), from the previous non-chest op's done to the next non-chest op's admission. Items carried = sum of `moved[].count` over withdraw `container_done` events.
* *Within 2 blocks* = 3D distance of `policy_sample` positions at the same tick below 2.0.

## 1. Time budget per phase (1-bot, pool of rounds 2 and 3)

Percent of the phase window (D). Walking = a route is being followed. 'Acting' is only ops that take server ticks (break_block, eat); place/container/craft take 0 ticks and sit inside the other classes.

| class | site | structure | details | overall |
|---|---|---|---|---|
| walking (route following) | 32.1 % | 50.5 % | 68.5 % | 50.4 % |
| planning wait (plan in flight, nothing else) | 0.0 % | 0.4 % | 1.6 % | 0.6 % |
| terrain steps + gap jumps | 1.1 % | 4.7 % | 2.0 % | 3.2 % |
| acting (break_block etc.) | 35.3 % | 0.2 % | 0.6 % | 8.5 % |
| think/poll gap (nothing in flight, < 100 ticks) | 30.4 % | 41.7 % | 26.0 % | 35.4 % |
| stalled (idle >= 100 ticks, or in flight but motionless >= 100) | 1.1 % | 2.5 % | 1.3 % | 1.9 % |
| sum | 100.0 % | 100.0 % | 100.0 % | 100.0 % |
| window ticks (D) | 20176 | 45370 | 20128 | 85674 |
| digest ticks, gather + build (M) | 20054 | 45264 | 20028 | 85346 |
| residual window vs digest | 0.61 % | 0.23 % | 0.50 % | 0.38 % |

Ticks behind the percentages (D): site: think_poll_gap 6142, stalled_idle 220, stalled_in_flight_motionless 0, route 6484, step 213, act:break_block 7117; structure: think_poll_gap 18936, stalled_idle 1001, stalled_in_flight_motionless 150, plan 166, route 22896, step 1994, act:break_block 82, gap 145; details: think_poll_gap 5234, stalled_idle 262, stalled_in_flight_motionless 0, plan 320, route 13794, step 402, act:break_block 116.

Digest phase seconds for orientation (M, from `digest.json phases_s`; 20 ticks = 1 s): structure run r2 building_structure 949.6 s, refills 31.0 s, cleanup 106.6 s; r3 1000.6 / 25.0 / 141.0 s; details r2 placing_details 342.5 s + building_structure 114.8 s + cleanup 52.5 s; site clearing_and_site_prep 484 / 465 s.

### What the think/poll gap actually is

Place, container, craft and equip complete on the tick they are admitted, so 'nothing in flight' is mostly Python's request cycle (the run config is `lockstep-three-tick-v1`: each request round trip is about 3 ticks). Idle runs by the real ops admitted inside them (D):

| phase | idle runs by ops admitted inside | runs | ticks | % of idle |
|---|---|---|---|---|
| site | no_request_admitted | 798 | 915 | 14.4 % |
| site | cancel_plan+cancel_route+plan_route | 56 | 875 | 13.8 % |
| site | plan_route | 93 | 827 | 13.0 % |
| structure | cancel_plan+cancel_route+place_block+plan_route | 469 | 15088 | 75.7 % |
| structure | plan_route | 116 | 1020 | 5.1 % |
| structure | no_request_admitted | 382 | 1007 | 5.1 % |
| details | cancel_plan+cancel_route+place_block+plan_route | 62 | 1612 | 29.3 % |
| details | plan_route | 76 | 811 | 14.8 % |
| details | cancel_plan+cancel_route+plan_route | 36 | 640 | 11.6 % |

In the structure phase 75 % of idle ticks sit in runs that contain the per-goto re-plan cycle (cancel_route, cancel_plan, a place_block, plan_route). Idle run length (ticks, D): site median 1 p90 12 max 220; structure median 11 p90 36 max 131; details median 7 p90 26 max 136.

Idle between route end and next route start (the per-goto overhead, ticks, D): site: n=136, median 11, p90 35; structure: n=641, median 22, p90 48; details: n=146, median 16, p90 34.

### Same window, charged to the request that was last admitted (D)

| request op | structure % | structure median ticks to next request | site % | site median | details % | details median |
|---|---|---|---|---|---|---|
| follow_route | 42.7 | 9.0 | 36.1 | 18.0 | 51.9 | 9.0 |
| place_block | 32.2 | 6.0 | 5.4 | 1.0 | 7.4 | 5.0 |
| plan_route | 11.7 | 3.0 | 5.4 | 4.0 | 19.1 | 4.0 |
| cancel_plan | 6.7 | 2.0 | 4.5 | 2.0 | 12.8 | 3.0 |
| cancel_route | 1.4 | 1.0 | 1.1 | 1.0 | 1.0 | 1.0 |
| follow_step | 3.0 | 7.0 | 0.6 | 8.0 | 2.1 | 10.0 |
| break_block | 1.6 | 9.0 | 43.7 | 10.0 | 3.5 | 9.0 |
| container | 0.3 | 6.0 | 1.4 | 2.5 | 1.0 | 3.0 |
| follow_gap | 0.3 | 46.0 | - | - | - | - |
| use_block | - | - | - | - | 1.0 | 4.0 |
| craft | - | - | 0.3 | 3.0 | 0.1 | 3.0 |
| equip | - | - | 0.2 | 4.0 | - | - |
| furnace | - | - | 1.1 | 5.0 | - | - |

## 2. Op costs in server ticks, admitted to done (pool r2+r3)

Cells are median / p10 / p90 ticks (M). `n` counts successes; failed ops are listed separately. `ms` = Python-recorded wall time from request record to done record (D; includes the wait for the next server tick, 50 ms per tick).

| op | phase | n | failed | ticks med/p10/p90 | total ticks | wall ms med/p10/p90 |
|---|---|---|---|---|---|---|
| place_block | site | 638 | 0 | 0.0 / 0.0 / 0.0 | 0 | 47 / 31 / 47 |
| place_block | structure | 2251 | 5 | 0.0 / 0.0 / 0.0 | 0 | 46 / 16 / 63 |
| place_block | details | 228 | 2 | 0.0 / 0.0 / 0.0 | 0 | 47 / 16 / 63 |
| place_block | overall | 3117 | 7 | 0.0 / 0.0 / 0.0 | 0 | 47 / 16 / 63 |
| break_block | site | 869 | 142 | 9.0 / 1.0 / 9.0 | 7039 | 500 / 109 / 515 |
| break_block | structure | 67 | 2 | 1.0 / 1.0 / 1.0 | 82 | 93 / 63 / 125 |
| break_block | details | 66 | 6 | 1.0 / 1.0 / 1.0 | 116 | 94 / 78 / 118 |
| break_block | overall | 1002 | 150 | 9.0 / 1.0 / 9.0 | 7237 | 485 / 93 / 515 |
| use_block | details | 29 | 0 | 0.0 / 0.0 / 0.0 | 0 | 46 / 16 / 62 |
| use_block | overall | 29 | 0 | 0.0 / 0.0 / 0.0 | 0 | 46 / 16 / 62 |
| container | site | 42 | 0 | 0.0 / 0.0 / 0.0 | 0 | 39 / 16 / 61 |
| container | structure | 21 | 0 | 0.0 / 0.0 / 0.0 | 0 | 47 / 16 / 63 |
| container | details | 51 | 0 | 0.0 / 0.0 / 0.0 | 0 | 31 / 15 / 63 |
| container | overall | 114 | 0 | 0.0 / 0.0 / 0.0 | 0 | 32 / 15 / 63 |
| craft | site | 16 | 0 | 0.0 / 0.0 / 0.0 | 0 | 47 / 32 / 71 |
| craft | details | 8 | 0 | 0.0 / 0.0 / 0.0 | 0 | 47 / 26 / 68 |
| craft | overall | 24 | 0 | 0.0 / 0.0 / 0.0 | 0 | 47 / 31 / 74 |
| equip | site | 10 | 0 | 0.0 / 0.0 / 0.0 | 0 | 32 / 14 / 47 |
| equip | overall | 10 | 0 | 0.0 / 0.0 / 0.0 | 0 | 32 / 14 / 47 |
| furnace | site | 5 | 0 | 0.0 / 0.0 / 0.0 | 0 | 32 / 31 / 47 |
| furnace | overall | 5 | 0 | 0.0 / 0.0 / 0.0 | 0 | 32 / 31 / 47 |

Eat (M): 0 in all 1-bot runs. The single eat in the 3-bot structure run took 32 ticks admitted to done (server `ticks` field 33, cooked_beef, food 17 to 20).

### break_block by block type and tool (site phase; the others only break scaffolding)

Ticks admitted to done (M); tool derived (D). Server-reported `ticks` is each value + 1.

| block | tool | n | median | p10 | p90 |
|---|---|---|---|---|---|
| dirt | iron_shovel | 357 | 9 | 9 | 9 |
| grass_block | iron_shovel | 316 | 9 | 9 | 9 |
| orange_tulip | none_damaged(hand_or_instant) | 70 | 1 | 1 | 6 |
| oak_log | iron_axe | 46 | 16 | 11 | 16 |
| oak_leaves | iron_hoe | 37 | 1 | 1 | 6 |
| short_grass | none_damaged(hand_or_instant) | 14 | 1 | 1 | 4 |
| lily_of_the_valley | none_damaged(hand_or_instant) | 9 | 1 | 1 | 6 |
| oak_leaves | none_damaged(hand_or_instant) | 4 | 1 | 1 | 1 |
| vine | iron_axe | 4 | 8 | 6 | 11 |
| scaffolding (structure) | none_damaged(hand_or_instant) | 66 | 1 | 1 | 1 |
| scaffolding (details) | none_damaged(hand_or_instant) | 62 | 1 | 1 | 1 |

Break failures (M): site {'no_line_of_sight': 65, 'nothing_to_break': 9, 'water': 68}, each costing about 0 to 1 tick of server time but a full Python cycle; structure {'nothing_to_break': 1, 'no_line_of_sight': 1}; details {'nothing_to_break': 4, 'no_line_of_sight': 2}. Place failures: structure {'state_unreachable': 5}, details {'state_unreachable': 2}.

### Container by action (M)

| phase | action | n | ticks | wall ms median | items moved mean |
|---|---|---|---|---|---|
| site | peek | 6 | 0 | 39 | 0.0 |
| site | withdraw | 34 | 0 | 39 | 40.8 |
| site | deposit | 2 | 0 | 47 | 81.0 |
| structure | peek | 6 | 0 | 47 | 0.0 |
| structure | withdraw | 12 | 0 | 31 | 105.4 |
| structure | deposit | 3 | 0 | 62 | 4.0 |
| details | peek | 6 | 0 | 55 | 0.0 |
| details | withdraw | 41 | 0 | 31 | 4.2 |
| details | deposit | 4 | 0 | 32 | 4.5 |

Craft: {'minecraft:birch_planks': 2, 'minecraft:stick': 2, 'minecraft:crafting_table': 2, 'minecraft:torch': 2, 'minecraft:furnace': 2, 'minecraft:campfire': 2, 'minecraft:iron_nugget': 2, 'minecraft:lantern': 2} (site), {'minecraft:birch_planks': 2, 'minecraft:crafting_table': 2, 'minecraft:oak_planks': 2, 'minecraft:oak_slab': 2} (details), 0 ticks each. Equip: 0 ticks (10 in site, wall median 32 ms). use_block (trapdoors, details): 0 ticks.

Place cadence, the real cost of a place (D): ticks between consecutive place admissions with nothing else in between: site median 1, p90 1 (n=566); structure median 4, p90 9 (n=1398). Site places dirt at 1 tick; structure places run at 4, because each structure place is accompanied by `plug_keep` and `natural_markers` bookkeeping requests (1117 plug_keep requests in structure, 1 in site). Break to break: site median 1 (the break itself lasts 9 ticks and overlaps), structure scaffolding median 7.

## 3. Walking

| quantity | site | structure | details |
|---|---|---|---|
| walks with a route (D) | 171 | 665 | 164 |
| distance per walk, path blocks 3D, med/p10/p90 (D) | 4.1 / 2.0 / 20.2 | 2.3 / 0.6 / 19.9 | 8.4 / 1.0 / 49.7 |
| displacement per walk, blocks, med/p10/p90 (D) | 3.8 / 2.0 / 13.8 | 1.8 / 0.6 / 7.1 | 4.9 / 1.0 / 13.9 |
| ticks per walk, first plan to last route end (D) | 23 / 13 / 112 | 16 / 5 / 105 | 45 / 9 / 229 |
| mean walk ticks: route / plan / step / idle (D) | 37.9 / 0.0 / 1.2 / 10.7 | 28.2 / 0.2 / 3.2 / 7.2 | 83.1 / 1.9 / 2.5 / 11.9 |
| plans per walk, mean (median) (D) | 1.6 (1) | 1.7 (1) | 5.2 (1) |
| routes per walk, mean (median) (D) | 1.6 (1) | 1.5 (1) | 2.6 (1) |
| routes (M count) | 283 | 979 | 425 |
| route nodes med/p10/p90 (M) | 4 / 2 / 14 | 3 / 2 / 16 | 16 / 2 / 22 |
| route ticks med/p10/p90 (D) | 15 / 5 / 51 | 12 / 2 / 63 | 14 / 3 / 86 |
| speed over moving route ticks, blocks/tick (D) | 0.221 | 0.197 | 0.219 |
| speed over all route ticks, blocks/tick (D) | 0.204 | 0.177 | 0.200 |
| speed while sprinting / not sprinting (D) | 0.237 / 0.110 | 0.223 / 0.108 | 0.240 / 0.123 |
| per-route speed med/p10/p90, routes >= 10 ticks (D) | 0.234 / 0.121 / 0.263 | 0.175 / 0.118 / 0.252 | 0.213 / 0.136 / 0.257 |
| route outcomes (M) | done 274, stopped:replaced:needs_replan 6, stopped:explicit:needs_replan 3 | done 867, needs_replan 23, stopped:replaced:needs_replan 88, stopped:explicit_release:needs_replan 1 | done 260, stopped:replaced:needs_replan 157, needs_replan 7, stopped:explicit:needs_replan 1 |
| plan latency, ticks med/p10/p90 (M) | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 3 |
| plan latency, wall ms med/p10/p90 (D) | 62 / 31 / 94 | 47 / 31 / 140 | 140 / 32 / 250 |
| plans, outcomes (M) | reached 262, unreachable 5, segment 5 | reached 1364, unreachable 15, incomplete 5, cancelled 10 | reached 844, unreachable 9, segment 4, incomplete 11, cancelled 2 |
| plans per route (D) | 0.96 | 1.42 | 2.05 |
| plan ticks total / hidden under a running route (D) | 0 / 0 | 262 / 94 | 801 / 475 |
| terrain steps n, ticks med/p10/p90 (D) | 12: 13 / 11 / 33 | 175: 10 / 4 / 14 | 42: 10 / 4 / 14 |
| terrain step kinds (M) | {'step': 11, 'pillar': 1} | {'step': 107, 'pillar': 67, 'descend': 1} | {'step': 18, 'pillar': 24} |
| terrain step outcomes (M) | {'edits_ready': 12} | {'edits_ready': 156, 'needs_replan': 19} | {'edits_ready': 41, 'needs_replan': 1} |
| gap jumps n, ticks (D) | 0: - | 5: 45 / 0 / 50 | 0: - |

Notes. Planning costs almost no server time: plans finish on the tick they are accepted (median 0 ticks) and `expanded` is small; its wall cost is 47 to 140 ms. The bot follows many short routes (median 3 to 4 nodes in site and structure), not one long walk per target, and replans between them; that is where the per-goto idle (section 1) comes from. Terrain steps are pillar/step moves with placed scaffolding (`placed` counts in JSON); pillars cost 13 ticks median. Speeds are below vanilla sprint speed (about 0.28 blocks/tick, external reference, not from the logs) because routes are short and include turns, jumps and the start/stop of each follower.

## 4. Ticks per placed block

Mean ticks from one successful place to the next, with the class split (D). Because place takes 0 ticks, the 'act' part is 0 for place; the cost is walking (a route running while the bot places) plus the gap where Python is deciding. All intervals, including chest trips and replans, are included in the mean; the median shows the typical interval.

| phase | intervals | mean total | median / p10 / p90 | mean walk (route+plan+step+gap) | mean gap (idle) | mean act (break+container+other) |
|---|---|---|---|---|---|---|
| site | 636 | 30.9 | 1.0 / 1.0 / 3.0 | 10.2 | 9.6 | 11.2 |
| structure | 2249 | 18.8 | 7.0 / 1.0 / 37.0 | 10.4 | 8.4 | 0.0 |
| details | 226 | 76.1 | 11.0 / 1.0 / 205.0 | 56.9 | 18.9 | 0.4 |
| overall | 3111 | 25.4 | 6.0 / 1.0 / 40.0 | 13.7 | 9.4 | 2.3 |

Including everything, structure costs about 20.2 ticks per placed block (window ticks / successful places, D); details about 88.3 (the details phase has few places and long walks); site placing is dirt fill and its time is mostly breaking.

Trimmed to intervals of at most 100 ticks (n=2173 of 2249 in structure), the mean structure interval is 12.6 ticks: walk 5.3, gap 7.3.

## 5. Trips to chests

| quantity | site | structure | details |
|---|---|---|---|
| trips (D) | 10 (2 initial stock-ups) | 6 (2 initial stock-ups) | 6 (2 initial stock-ups) |
| round trip ticks, excluding the initial stock-up, med/p10/p90 (D) | 66 / 14 / 168 | 402 / 300 / 484 | 292 / 272 / 304 |
| round trip ticks, all trips (D) | 70 / 15 / 160 | 308 / 107 / 482 | 274 / 90 / 304 |
| walk ticks / idle ticks inside a trip, median (D) | 15 / 56 | 246 / 63 | 188 / 70 |
| container ops per trip, median (M count) | 2 | 4 | 5 |
| chests touched per trip, median (M) | 2 | 3 | 2 |
| items withdrawn per trip, median / mean / max (M) | 12 / 139 / 646 | 264 / 211 / 327 | 8 / 28 / 75 |
| items deposited per trip, mean (M) | 16.2 | 2.0 | 3.0 |

Container ops cost 0 server ticks and 2 to 3 ticks of Python cadence each; a trip is therefore almost all walking plus about 60 idle ticks. The structure phase makes only 3 trips per run (initial stock-up with 327 items, then two refills of about 264 and 83 to 264 items). Site and details trips are small craft/gather visits (median 12 and 8 items).

## 6. What changes with three bots, and what does not

Reading of sections 1 to 5, plus part C below. Shrinks with more bots (work is divisible): route-following ticks (50 % of structure, 69 % of details), terrain steps, per-block break work in site (35 % of site ticks, 10 ticks per dirt/grass block with an iron shovel, 16 per log with an axe), and the per-goto Python overhead as long as each bot has its own Python loop (it is per bot, so N bots overlap it). Fixed or serial: the setup and audit seconds in the digests (setup_arena 17 to 35 s, chests_setup 2 to 3 s, audit 3 s), the initial chest stock-up (about 100 ticks in structure, one chest area at about (-27,64,56) / (-26,64,55) shared by all bots, so withdraw trips by N bots queue on the same two or three chests), refills that wait on one bot's inventory, the last scaffolding cleanup (digest cleanup 53 to 141 s: breaks are 1 tick each but each needs a walk), door/trapdoor use_block steps in details (about 0 ticks each, but ordered), and anything where the server tick budget is shared (see below). Per-op server costs (place 0, break 1 to 16 ticks by block/tool, container 0) do not change with N.

## C. Three-bot logs (round 1)

All three 3-bot runs are listed with exit code 1 in `index.csv`, and none is a clean completion: site stopped at `until_site` with 0 placed, structure stopped at `need_materials` with 1014 of 1227 placed and stage `cleanup`, details stopped at `gather_failed` with 109 of 3681 placed. Use these numbers for contention and failure rates, not as a completed 3-bot time.

| phase | wall s 3-bot | wall s 1-bot (same round) | places by bot-1 / bot-2 / bot-3 | breaks by bot-1 / bot-2 / bot-3 | bot work window ticks | ticks idle after last work until stop |
|---|---|---|---|---|---|---|
| site | 687 | 565 | 322 / 0 / 3 | 459 / 34 / 77 | 12254 / 2769 / 4481 | 106 / 9562 / 7862 |
| structure | 1563 | 1343 | 374 / 0 / 798 | 124 / 0 / 30 | 23911 / 102 / 28392 | 4873 / 28410 / 132 |
| details | 602 | 594 | 0 / 120 / 1 | 138 / 36 / 0 | 4576 / 10155 / 154 | 5832 / 131 / 10141 |

Work was not shared evenly: in structure bot-2 issued only 6 container ops, 2 routes and no places, bot-3 placed 798 and bot-1 374; in details bot-2 did the placing (120 places) while bot-1 and bot-3 stopped working after about tick 5100 and 674. The event logs do not say why (assignment decisions are not logged; see missing list).

### Bots within 2 blocks of each other (D)

Share of ticks with 3D distance below 2.0. 'both active' excludes ticks where either bot was in an idle run of 100+ ticks or past its last work (so a bot parked at spawn does not count).

| phase | pair | ticks within 2 blocks, all common ticks | % of common ticks | ticks both active | within 2 blocks while both active | % | episodes of 20+ ticks (both active) | median episode ticks | median distance |
|---|---|---|---|---|---|---|---|---|---|
| site | bot-1 & bot-2 | 453 | 3.69 % | 1828 | 451 | 24.67 % | 4 | 113 | 22.15 |
| site | bot-1 & bot-3 | 640 | 5.22 % | 3348 | 562 | 16.79 % | 4 | 124 | 25.41 |
| site | bot-2 & bot-3 | 1363 | 11.11 % | 1629 | 865 | 53.1 % | 10 | 87 | 5.41 |
| structure | bot-1 & bot-2 | 82 | 0.29 % | 68 | 0 | 0.0 % | 0 | - | 20.07 |
| structure | bot-1 & bot-3 | 598 | 2.11 % | 22621 | 489 | 2.16 % | 9 | 41 | 11.53 |
| structure | bot-2 & bot-3 | 0 | 0.0 % | 102 | 0 | 0.0 % | 0 | - | 18.71 |
| details | bot-1 & bot-2 | 6 | 0.06 % | 4398 | 0 | 0.0 % | 0 | - | 47.71 |
| details | bot-1 & bot-3 | 184 | 1.81 % | 76 | 66 | 86.84 % | 1 | 66 | 45.72 |
| details | bot-2 & bot-3 | 115 | 1.13 % | 64 | 0 | 0.0 % | 0 | - | 16.35 |

Any pair within 2 blocks at the same tick (all common ticks): site 13.48 %; structure 2.39 %; details 3.0 %. The only sustained closeness is site bot-2 and bot-3 (53 % of both-active ticks within 2 blocks, 10 episodes of about 87 ticks), i.e. both working the same small area (their routes start at the chests). In structure the working pair (bot-1, bot-3) is within 2 blocks 2.2 % of both-active ticks, 9 short episodes (median 41 ticks).

### Walks ending in needs_replan / stuck, 3-bot vs 1-bot (M outcomes, D grouping)

`stuck` is not a state the logs use; the bad outcomes are `needs_replan` (route_progress, route_cancelled), `stopped:replaced:needs_replan` (Python replaced a route that was still following), `stopped:explicit*`, `stopped:watchdog`, plus counters `native_route_no_progress`, `native_route_edge_rejected`, `native_step_failed`. A walk 'ends not done' when its last route's outcome is not `done`.

| phase | runs | walks | walks with any non-done route | walks ending not done | routes | non-done routes | step_failed per 100 steps | no_progress | edge_rejected |
|---|---|---|---|---|---|---|---|---|---|
| site | 3-bot (3 bots pooled) | 144 | 11 (7.6 %) | 0 (0.0 %) | 282 | 21 (7.4 %) | 0.0 | 0 | 3 |
| site | 1-bot round 1 | 84 | 3 (3.6 %) | 1 (1.2 %) | 123 | 4 (3.3 %) | 0.0 | 0 | 0 |
| site | 1-bot rounds 2+3 | 171 | 6 (3.5 %) | 3 (1.8 %) | 283 | 9 (3.2 %) | 0.0 | 0 | 0 |
| structure | 3-bot (3 bots pooled) | 507 | 79 (15.6 %) | 11 (2.2 %) | 940 | 198 (21.1 %) | 12.2 | 1 | 19 |
| structure | 1-bot round 1 | 352 | 35 (9.9 %) | 3 (0.9 %) | 544 | 57 (10.5 %) | 7.2 | 0 | 7 |
| structure | 1-bot rounds 2+3 | 665 | 72 (10.8 %) | 8 (1.2 %) | 979 | 112 (11.4 %) | 10.9 | 2 | 23 |
| details | 3-bot (3 bots pooled) | 132 | 35 (26.5 %) | 3 (2.3 %) | 255 | 78 (30.6 %) | 9.1 | 1 | 6 |
| details | 1-bot round 1 | 81 | 33 (40.7 %) | 3 (3.7 %) | 218 | 80 (36.7 %) | 4.5 | 2 | 5 |
| details | 1-bot rounds 2+3 | 164 | 67 (40.9 %) | 5 (3.0 %) | 425 | 165 (38.8 %) | 2.4 | 2 | 7 |

Reading: site and structure show roughly double the non-done route share with 3 bots (site 7.4 % vs 3.2 to 3.3 %; structure 21 % vs 10.5 to 11.4 %), mainly more `replaced` stops (Python replacing a still-following route); walks that finish in a non-done state stay low (0 to 3 %) in both. Details is no worse with 3 bots (30.6 % vs 36.7 to 38.8 %), but only one bot was doing the walking there. Digest-level stalls (M): structure 3-bot watchdog stops 8 (90 s), standstills 6 with one of 226.8 s (flagged inconclusive in the digest), silences 8 (33 s); 1-bot round 1 structure watchdog 3 (26 s), standstills 2 (21 s), no silences.

### Per-bot rates under 3 bots vs 1 bot (D)

| phase | bot | place-to-place gap median | idle per goto (route to route) median | plan wall ms median | route speed over moving ticks |
|---|---|---|---|---|---|
| site | bot-1 | 1 | 16 | 63 | 0.211 |
| structure | bot-1 | 3 | 33 | 94 | 0.205 |
| structure | bot-3 | 4 | 29 | 93 | 0.200 |
| details | bot-2 | 2 | 21 | 141 | 0.214 |
| 1-bot pool structure | bot-1 | 4 | 22 | 47 | 0.197 |

With 3 bots the per-op rates barely move (place cadence 3 to 4 ticks, route speed 0.20 to 0.22) but planning wall latency doubles (structure median about 93 to 109 ms vs 47 ms) and the per-goto idle grows (29 to 42 ticks vs 22). The 3-bot structure wall time (1563 s) was longer than 1-bot round 1 (1343 s) even though one bot never worked.

## What is not derivable from these logs

* Server ticks for place_block/container/craft/equip/use_block/furnace are 0 (the server executes them on the admission tick); their real cost is Python request cadence, logged only as inter-request gaps (derived) and as wall ms between the request record and the done record (Python-side timestamps, not tick-aligned).
* The tool in hand is not logged (no selected-slot field). Break tool is derived from which damageable item's damage increased in the done event's inventory; blocks broken with no damage increase are reported as 'none_damaged(hand_or_instant)'.
* There is no goto_stance / walk event in events.sqlite3. A 'walk' is derived as the plan/route/step/gap activity between two ops. results/companion/<run>/bot-N/ops.json lists goto results (no ticks) for bots 2 and 3 only.
* Python think time itself is not logged. Only python_silence events (>~0.5 s no request) exist. 'think/poll gap' is the derived count of ticks with nothing in flight.
* eat: the only eat in all 18 sources is one request in the 3-bot structure run (bot-3); 1-bot runs never ate (food stayed 14-20).
* 3-bot work assignment (why bot-2 or bot-3 sat idle) is not in the event logs.
* Chest locations are in the requests (container pos) but the chest-to-build distance is not logged as a quantity; trip walk ticks are derived.

## Reading, for the simulator

* **One bot is mostly Python-bound, not world-bound.** Server-side ops are cheap or free (place 0 ticks, container 0, plans 0, break 1 to 16). Per phase, 26 to 42 % of ticks are the Python request cycle with nothing in flight, and the walking that remains is many 3 to 12 tick routes, each followed by a roughly 22 tick re-plan cycle (structure). A simulator should charge per goto (route ticks + about 20 to 30 idle ticks) and per place (about 4 ticks in structure, 1 in site), not per block distance alone.
* **What an added bot can parallelise:** walking, terrain steps, break work, and each bot's own Python cycle. **Fixed:** the shared chest area (3 chests within a block of each other; the initial stock-up of about 330 items and about 300 to 400 tick refill trips), setup and audit seconds, cleanup, ordered door/trapdoor steps, and the 3-bot overheads seen here: more replaced routes (about 2x), slower planning (about 2x), and the work split was not even (one idle bot).
* **Surprises.** (1) Place, container, craft and equip take 0 server ticks; all their cost is request cadence. (2) Structure places cost 4 ticks each because of `plug_keep`/`natural_markers` bookkeeping; site places cost 1. (3) 3-bot runs were slower than 1-bot in site and structure and none completed cleanly; in structure one of three bots never worked. (4) Stalls in the project's sense (idle 100+ ticks) are only 1 to 3 % of 1-bot time; the loss is the many short waits, not long stalls.
