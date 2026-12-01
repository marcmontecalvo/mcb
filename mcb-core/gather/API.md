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

Everything else is package-private.

## Payload (`job_start kind=gather`)

```
want:           {item|"#tag": count}       required, counts >= 1, names namespaced if bare
home:           [x,y,z] | null              default: the first body's cell
explore_cap:    0..64 (default 64)          0 = never leave home's area (refill mode)
vision_radius:  1..64 (default 32)          block search radius around the body
deliver:        {container: [x,y,z]|null}   present = deposit the wanted items into that chest
                                            (null: nearest chest within 24 of home, else place one);
                                            a full or destroyed chest is given up for another
keep:           [items]                     never put away to make room; delivery only sends wanted items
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
`break_block`, `furnace_cooking`, `pickup_delay`, `drops_falling_or_spawning`, `widening_block_scan`, `healing`, `candidate_claimed`, ...).
`furnaces[].owner` is empty between the loader leaving and the next split.
`missing` lists exactly the wants still short (or not delivered) and why; food is never in it.

Events: `job_phase {phase}`, `job_step_done {step, body, kind}`, `job_missing {items}`,
`job_worker_stalled {body, reason}`,
`job_chest_given_up {cell, reason}`.

## When a body waits, gives up or stalls

- Wait, declared, never a stall: another owner's live claim, a cooking furnace, healing, falling drops.
- A want ends as missing with: the planner's reason; `no_source_in_view`, `no_reachable_source`,
  `no_animals_in_view`, `animals_not_caught` (each once its own ring of places is searched); `low_health`;
  `inventory_full`; `no_delivery_chest`. "(item)" is added when an ingredient is what cannot be had.
  The other wants go on, and what is held of a lost want is still delivered.
- Full inventory: what the job does not want is put into a chest near home, or into the chest held. Tools, food,
  stations, `keep`, wanted items, plan inputs and 64 of each scaffold item stay. A body cannot drop items.
- Stall: 1200 undeclared ticks without a wanted item or step output gained, a delivery, a station placed or new
  ground reached (`UsefulWork`), or `StallWatch` on one operation. A failed try is left for 20 ticks, never banned.
- Furnace batches and helpers' stock belong to the job: any worker collects a batch, and only what helpers brought
  is taken out of a chest. A furnace found holding something else is left alone for 1200 ticks.
- A crafting table placed because the shared one is more than 8 blocks off is taken back after the craft; the
  shared table and furnaces stay.

## Claims

`cell(block)` for the block being broken, `zone("patch:<cell>")` soft claim on a 6-cell patch so bodies
spread, `zone("tree:<root>")` one feller per tree, `zone("mob:<uuid>")` one hunter per animal,
`zone("furnace:<cell>")` from loading until the batch is out, held in the job's name (bodies come and go);
`zone("gather-station:<job>:<item>")` while a shared station is placed; stations and containers through supply.
Claims are renewed while the action makes progress; one that lapsed and nobody took is taken again.
What another owner holds is passed over: other work, another block/animal/furnace/spot, else a declared wait.
All are released when the job ends, is cancelled, or a worker stalls.
