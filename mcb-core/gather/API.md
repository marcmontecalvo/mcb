# gather API

`com.vulpine.mcb.core.gather` gets materials for tick-driven jobs: it plans where each wanted item comes from
(mine, hunt, shear, craft, smelt, transform) and runs that plan with one or more bodies.
Depends on base (api), reach and supply (implementation). Design and what changed from Python:
`docs/migration/gather_port_spec.md` (section 10).

## Public surface

| API | What it is |
|---|---|
| `GatherJob.KIND` (`"gather"`), `GatherJob.factory(GamePack, Function<WorldView, ReachWorld>, TreeFelling)` | The job kind. Register the factory with `JobHub.register`; the mod does this in `BodyHub`. |
| `GatherPlanner(GamePack).plan(wants, Inventory, Options) -> Plan(steps, missing, cost, surplus)` | Pure cost planner, port of `gather_plan.plan`, checked against `golden/gather/plan.json`. |
| `GatherPlanner.members(want)` | The items a want stands for (`#tag` members, or the item itself). |
| `GatherPlanner.Options(stations, known, prefer, foodPoints, starter, kit)`, `Options.DEFAULT`, `Kit(sparePickaxes, carryLogs)`, `Missing(item, reason)` | Planner inputs and outputs. |
| `GatherStep` (sealed): `Gather`, `Hunt`, `Shear`, `Craft`, `Smelt`, `Transform`, `PlaceStation`, `Equip` | Plan steps. No container steps: delivery and storage go through supply. |
| `TreeFelling.task(Body, Cell log)`; `TreeFelling.SINGLE_LOG` | Hook for the building unit's felling task. `SINGLE_LOG` returns null, so logs are mined one by one. |

Everything else (worker, tasks, candidates, tool policy, step board) is package-private.

## Payload (`job_start kind=gather`)

```
want:           {item|"#tag": count}       required, counts >= 1, names namespaced if bare
home:           [x,y,z] | null              default: the first body's cell
explore_cap:    0..64 (default 64)          0 = never leave home's area (refill mode)
vision_radius:  1..64 (default 32)          block search radius around the body
deliver:        {container: [x,y,z]|null}   present = deposit the wanted items into that chest
                                            (null: nearest chest within 24 of home, else place one)
keep:           [items]                     parsed; delivery only ever sends wanted items
starter_tools:  bool (default true)         plan the starter shovel/axe with a stone pickaxe
spare_pickaxes: 0..64 (default 3), carry_logs: 0..2304 (default 16)   kit when ore is ahead
```

## Snapshot (`hub.snapshot(id).state`)

`phase` (planning|gathering|smelting|done), `want`, `have` (carried + delivered), `short`,
`plan` [{step, kind, item, count, done, owner, status}], `bodies` {id: {state, step, mined, killed, crafted,
smelted, picked, walk_ticks, act_ticks, idle_ticks, stalls, failed{reason: n}}}, `stations`, `furnaces`
[{cell, owner, item, count, ready_tick}], `missing` [{item, reason}], `surplus`, `stop`
(null|done|missing|stalled|cancelled), `milestones` {phase: tick}.
`bodies.<id>.state` is the one declared reason the body is waiting or what it is doing (`walking`,
`break_block`, `furnace_cooking`, `pickup_delay`, `drops_falling_or_spawning`, `widening_block_scan`, ...).

Events: `job_phase {phase}`, `job_step_done {step, body, kind}`, `job_missing {items}`,
`job_worker_stalled {body, reason}`.

## Claims

`cell(block)` for the block being broken, `zone("patch:<cell>")` soft claim on a 6-cell patch so bodies
spread, `zone("tree:<root>")` one feller per tree, `zone("mob:<uuid>")` one hunter per animal,
`zone("furnace:<cell>")` while a batch cooks; stations and containers through supply.
All are released when the job ends, is cancelled, or a worker stalls.
