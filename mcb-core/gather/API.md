# gather API

`com.vulpine.mcb.core.gather` gets materials for tick-driven jobs: it plans where each wanted item comes from
(mine, hunt, shear, craft, smelt, transform) and runs that plan with one or more bodies.
Depends on base (api), reach, supply and trees (implementation).

## Differs from the old Python

- No failure limits: a failed step re-plans. A worker leaves only through `StallWatch`, and its claims are released.
- No staircase or strip-mine code of its own: walks go through the navigator, which edits through stone. `Explore` asks for
  the way to an ore's height as a shaft in stages of 24 and then a tunnel.
- Smelting does no idle work: with several bodies the others keep working, and the smelter takes its next step.
- Re-planning happens after each task from the live inventory and world; there is no sightings archive.
- The worker puts wanted items into the delivery chest (found within 24 of home, else placed from a held chest,
  else a chest is added to its wants).
- A worn tool is replaced by the rule in `docs/DECISIONS.md` "Replacing a worn tool", and a tool also asked for
  gets its new copies on top of the held ones. The `golden/gather/plan.json` cases that differ (`cobble_300_worn`,
  `house_mid_job`, `diamond_worn`, `seeded_5`) hold the Java planner's output.

## Public surface

| API | What it is |
|---|---|
| `GatherJob.KIND` (`"gather"`), `GatherJob.factory(GamePack, Function<WorldView, ReachWorld>)` | The job kind. Register the factory with `JobHub.register`; the mod does this in `BodyHub`. |
| `GatherPlanner(GamePack).plan(wants, Inventory, Options) -> Plan(steps, missing, cost, surplus)` | Pure cost planner, port of `gather_plan.plan`, checked against `golden/gather/plan.json`. |
| `PlanQuery` | The read-only `gather_plan` op: wants and an inventory in, tasks, missing, cost and surplus out. |
| `GatherPlanner.members(want)` | The items a want stands for (`#tag` members, or the item itself). |
| `GatherPlanner.Options(stations, known, prefer, foodPoints, starter, kit[, unreplaceable[, stored]])`, `Options.DEFAULT`, `Kit(sparePickaxes, carryLogs)`, `Missing(item, reason)` | Planner inputs and outputs. `stored` is what the crew's chests can spare (item -> count, default none): priced between held and fresh stock, so stored fuel is burnt first, and ore whose product is stored takes no kit. |
| `GatherStep` (sealed): `Gather`, `Hunt`, `Shear`, `Craft`, `Smelt`, `Transform`, `PlaceStation`, `Equip` | Plan steps. No container steps: delivery and storage go through supply. |

Everything else is package-private.

## Held items in a plan

- What is held counts first toward the wants that name it (a `#tag` want keeps that many of its members). Only what is
  over is free to be used as an ingredient or fuel.
- Free stock that can be made into something wanted (ore smelted, a block unpacked) is a source like any other, priced
  against mining, for as far as it goes; the rest of the want is got the usual way.
- A required tool count is new copies: one made for the work comes on top of those held.
- A worn held tool is waited for (its replacement planned first) only where nothing else would do the work. A cycle of
  needs is opened elsewhere first.

## Payload (`job_start kind=gather`)

```
want:           {item|"#tag": count}       required, counts >= 1, names namespaced if bare
home:           [x,y,z] | null              default: the first body's cell
explore_cap:    0..64 (default 64)          0 = never leave home's area (refill mode)
vision_radius:  1..64 (default 32)          block search radius around the body
finish_deposits: bool (default true)        a body that has begun a vein or tree mines it out after the team
                                            holds the count; false = everything stops at the count (a tree
                                            begun still comes down whole). Not a boolean = rejected
grab_ores:      bool (default true)         ore passed on the way that nobody wants is mined, kept and delivered
                                            too (job_ore_grabbed). Not a boolean = rejected
deliver:        {container: [x,y,z]|null,   present = deposit the wanted items into that chest, then into the others
                 base: [x,y,z]|null}        within 24 of the base (`base`, else the container, else home): the nearest
                                            with room by what the crew knows, else a new one in their row
seen_only:      bool (default false)        only blocks with an open side are gone for (a pit's walls and floor), never
                                            one known through rock. Not a boolean = rejected
protected_cells: [[x,y,z]...]               up to 32768 cells never taken, built on or cut through
keep:           [items]                     never put away to make room; delivery only sends wanted items. Up to 4096 ids
                                            or item keys; a special item keeps all of its id
starter_tools:  bool (default true)         plan the starter shovel/axe with a stone pickaxe
spare_pickaxes: 0..64 (default 3), carry_logs: 0..2304 (default 16)   kit when ore is ahead
```

## Snapshot (`hub.snapshot(id).state`)

`phase` (planning|gathering|smelting|done), `want`, `have` (carried + delivered), `short`,
`plan` [{step, kind, item, count, done, owner, status}], `bodies` {id: {state, step, mined, killed, crafted,
smelted, picked, walk_ticks, act_ticks, idle_ticks, stalls, failed{reason: n}}}, `stations`, `furnaces`
[{cell, owner, item, count, ready_tick}], `missing` [{item, reason, replaces?}], `surplus`, `stop`
(null|done|missing|stalled|cancelled), `milestones` {phase: tick}.
`bodies.<id>.state` is the one declared reason the body is waiting or what it is doing (`walking`,
`break_block`, `felling_tree`, `planning_turn`, `taking_side` (one tick between sitting down on a vein and walking to
it, while others are about), `furnace_cooking`, `pickup_delay`, `drops_falling_or_spawning`, `widening_block_scan`,
`healing`, `candidate_claimed`, ...).
`furnaces[].owner` is empty between the loader leaving and the next split.
`missing` lists the wants still short (or not delivered) and why; food is never in it. A row with `replaces` is no want:
it is material for a new copy of that worn tool that could not be had, and is listed also when `stop` is `done`.

Events: `job_phase {phase}`, `job_step_done {step, body, kind}`, `job_missing {items}`,
`job_replacement_missing {body, tool, items}` (`items` {item: reason}; a worn tool's replacement is given up),
`job_worker_stalled {body, reason}`, `job_wait {body, reason, end, cell}` (a declared wait started or changed; `cell` for `furnace_cooking`;
`{body, reason: "share_done"}` without `end`, once for each idle stretch, when a body has nothing to take while another body holds a piece, holds off a deposit it would dig past the count because the deposits others sit on still give what the team is short of (state `share_done`, no ended wait), or is done with all it was given (and gave up on nothing) while the job goes on; a new piece or new work re-arms it),
`job_piece {body, want, kind: deposit|bulk|find|help, count, deposit}` (a body is given a piece of a raw want: a deposit's side, blocks dug anywhere, the search for more, or half of what another still gathers for its crafts; told once while it is the same), `job_deposit_done {deposit}` (once: nothing is left of a deposit that was dug),
`job_chest_given_up {cell, reason}`, `job_deposit_found {deposit, kind: vein|tree, item, cells, open}` (once for each
deposit a scan finds; `cells` is how many it held then), `job_deposit_seat {body, deposit, entry}` (a body sat down on
a deposit; moving along it says nothing more).

## When a body waits, gives up or stalls

- Wait, declared, never a stall: another owner's live claim, a cooking furnace, healing, falling drops.
- A want ends as missing with: the planner's reason; `no_source_in_view`, `no_reachable_source`,
  `no_animals_in_view`, `animals_not_caught` (each once its own ring of places is searched); `low_health`;
  `inventory_full`; `no_delivery_chest`. "(item)" is added when an ingredient is what cannot be had.
  The other wants go on, and what is held of a lost want is still delivered.
- Full inventory: what the job does not want is put into a chest near home, or into the chest held. Tools, food,
  stations, `keep`, wanted items, plan inputs, 64 of each scaffold item and `carry_logs` of each log stay. With no chest,
  what came in since the body joined is thrown away (`ThrowAway`), where its going frees a slot: never what it brought,
  what any body of the job wants, or the kept things above. It throws where three blocks are open, else walks to such a
  place, else digs a three-block side tunnel, so it does not pick the items up again on its way.
- A bill of wanted items that is more than the pack holds is never over-filled: the pack takes what fits, the job ends
  `missing` with `inventory_full` and the body keeps all it gathered. A caller with more to gather uses what it holds
  (a build places it) and starts again (`Session.build` does).
- Stall: 1200 undeclared ticks without a wanted item or step output gained, a delivery, a station placed or new
  ground reached (`UsefulWork`), or `StallWatch` on one operation. A failed try is left for 20 ticks, never banned.
- Furnace batches and helpers' stock belong to the job: any worker collects a batch, and only what helpers brought
  is taken out of a chest. A furnace found holding something else is left alone for 1200 ticks.
- A crafting table placed because the shared one is more than 8 blocks off is taken back after the craft; the
  shared table and furnaces stay. A body far from the shared table counts as having none if it can place or make one
  where it stands. A station finds a spot over several levels; in a shaft a wall block is dug out for it (`Niche`).
- Tool wear: the plan counts the uses a work takes against the uses held (`Inventory.uses`; a piece whose wear is not
  known counts as new) and plans the tools it lacks, new copies only; for a tool also asked for (a kit spare) they come
  on top of the copies held. A tool that wears out under a mining task ends that task at once, with what was mined
  brought in, and is no failure (`missing_tool` is only for a body that had no tool to begin with): the next plan makes
  the tool again from what was mined, at a table.
- When a worn tool is replaced (`Replacements`): the replacement's material is what is mined with the tool's own kind
  to make it. The held tool supplies it when it is on hand, or when the uses left cover mining it and the work wants more
  than the replacement takes of at most one such item: that mining does not wait for the replacement (the other items of
  the material first) and counts the replacement's share, other mining with the tool does wait. A tool whose work mines
  only its own material therefore mines until it breaks, and the re-plan makes the new one. Otherwise the material is
  mined without the held tool (with a lesser one, made if need be) and the replacement is made before the work's own
  mining; of a material also asked for, only the replacement's share comes first.
- A plan step says what the replacement asks of it (`GatherStep.Hold`). `awaits`: the step is not started
  (`awaiting_replacement`, a step that needs an earlier one), so the body takes other work or the job ends with what the
  earlier step is missing. `barred`: tools the step may not wear, in `canStart`, `MineBlocks` and `FellTree`; the next
  plan, from the inventory with the replacement in it, drops both. The tools the plan bars are also spared by the digs
  for a station's place (`Niche`) and the recovery of a crafting table: by hand (`Body.BARE_HAND`) or with another tool,
  else another spot; a station that can be placed no other way is dug for with the spared tool.
- A replacement that cannot be had is given up: when nothing of the plan can be done and something the replacement takes
  is missing from the plan or its search found it nowhere (`Search.MISSING`; never for a full inventory),
  `Options.unreplaceable` stops the plan making a copy of that tool, so the hold lifts and the worn one is used up. The
  job reports the material (`missing` rows with `replaces`) and any shortfall of the work. The body looks again after it
  has explored on or is assigned anew.
- The walk of a miner that digs on is motion (`Action.advances`), however long it takes.
- A body with no way to any block it sees remembers that at that place (`Rejected`) and asks again when it
  has moved 4 blocks or after 600 ticks, not each second. `help_coming`: a maker whose helper brings the rest waits, declared.
- A body that dies leaves what it held on the ground: it is not had, its share is divided again among the bodies left, and
  the report of a job nobody is left in does not count it (a body that leaves alive is counted at what it carried off).
- A raw want (one the world gives: logs, ore, stone, sand) is the team's pool, not split into counts. Each free body is
  given a piece: an unworked deposit known anywhere, else the search for one while what is short is not covered by the
  deposits known, else the best vein others dig (ranked by what is left, bodies on it and distance), else it waits. No
  body begins a new deposit while those others work are still to give what is short. The
  want stops when the team holds the count: every body wraps up, a tree begun comes down whole. What is held of the
  job's wants is all delivered, overshoot too. A crafted want (made by a craft, smelt or transform: furnaces, sticks) is split in whole crafts among the bodies that can reach its inputs, each keeping what it owns and the cheapest plans taking the larger parts (5 furnaces, 2 bodies: 3 and 2; 64 sticks: 32 and 32); one item is never split and there is no minimum share.
- An ore no body sees is looked for at its height (`GamePack.ores().best`, asked once when the search for it begins; only
  in `minecraft:overworld`; empty when the body's own height has half as much): straight below home, then a ring of 8
  places every `2 * vision_radius` up to `explore_cap`, then the usual rings on the surface. The deepslate twin of a vein
  block is an alternative of the same step.
- Pickaxes on the way (`GatherWorker.keptFromWalks`, `makePickaxe`): walks are given `WalkRules.reserved` for tools the
  plan bars or awaits a new copy of, and down a mine for those better than stone while another is held. A body sets off for
  an ore's height with 100 uses, making a stone pickaxe if it can. When the last pickaxe breaks more than 16 blocks under
  the ground the walk ends (`pickaxe_worn_out`, not a failure) and another is made from what is at hand.
- A station's niche is dug by hand when no tool is held, and before the last uses of a tool that is awaiting its new copy.
- Remembered places (`GatherWorker.remembered`): before a search place is taken, the nearest of the crew's `Sightings` of the step's
  sources within 4 x `explore_cap` of home that no teammate is on the way to. One is tried once a body and job.
- Search: one record for the job (`Searched`) of where anybody looked: no body goes where another has been or is on its
  way. A hungry body without food hunts the animals and harvests the ripe fields it sees, the cheapest food first
  (`GatherWorker.feed`), fetches food when it sees neither, then searches for game, and goes on working when there is nothing.
- Fields (`"where": "field"`): only ripe plants are cut (`MineTargets.ripe`), and the body sows the cells it cut again
  with the seed it holds (`Sow`, one try a cell) before the step ends.

## Which block

`MineTargets` names the best 8 free blocks (by distance and yield) and the body walks to all of them at once
(`Goal.reachToBreakAny`): the navigator picks by cost, carves stands, and goes part of the way if it must. At the end,
and before any walk, `reach.Spots.served` says which blocks can be broken from where the body stands; that is the
function the navigator fills its outcome's targets with. The body claims every block of a walk as it sets out, keeps
on arrival those it can break from where it stands, and lets the rest go. The nearest one is broken. A walk that ends
`unreachable` or `no_spot` passes over all 8 for this step; any other end says nothing about them and is tried again
after 20 ticks.

Why 8: the stand search runs inside the tick the walk starts in, and its cost grows with the targets. It asks only
whether a block can be seen (`reach.StandSearch`, `AnyPointTest`). Median ms on one machine under load:

| targets | 1 | 8 | 64 |
|---|---|---|---|
| oak grove (16 trees) | 1.0 | 5.7 | 19.0 |
| open stone floor | 0.51 | 1.38 | 7.7 |
| cave wall | 0.55 | 2.7 | 11.5 |

Buried blocks are cheap. One such search a tick per job (`WalkTurn`, the others wait
`planning_turn`). Eight stays: more candidates bring little once a walk may end at any of them.

A body seated on a deposit (below) takes these from its side of it only, with no spacing from the others. One on none
works out of the others' reach, also of where they are going and where seated bodies dig. What is in reach is broken
before anything is collected.

## Deposits

The job keeps one book (`DepositBook`) of the veins and trees its scans find. A body sits on the deposit of the best
block it chooses, of the block it breaks or of the tree it fells, on one at a time. A tree has one seat, and whoever
fells it takes it.

- Choosing: blocks of deposits nobody else sits on come first. With only others' deposits in view, a body joins a vein
  of them, the one with the most left for each body on it; a tree is never joined. With neither, it waits
  `candidate_claimed`. A free deposit it would dig past the count, while the deposits others sit on still give what
  the team is short of, it leaves: its share is done (`share_done`) until the shortage outgrows them.
- Coming in: the first block (`Deposit.entry`) is the nearest, or for a joiner one near it and far from where the
  others dig. A body joining a vein ranks its first walk from there, so that it walks round to its own end.
- Sides (`Deposit.side`): the blocks nearer a body's anchor than any other seated body's, less what it found no way to
  and what others claim. A walk is for blocks of one side of one deposit. Deposit blocks are taken however far from
  the body's view they run.
- Side empty: sides are cut anew at every choice. A body whose side stays empty gets up; if it had broken any of the
  deposit, the mining step ends as done (wanted count or not) and the next plan says what is still wanted.
- A seat lasts while the body mines or eats, over a new share and a new plan too. It ends when the body starts other
  work (smelting, crafting, delivering, a chest, searching, hunting), sits down elsewhere, settles or leaves.

## Drops

`DropWatch` follows the items of the body's own work by uuid, from where they appear to wherever they fall or float, and
gives every cell they can be picked up from; merged items are followed as one. `CollectDrops` walks to those cells. Items
of another body's work, or that lay there before, are left.
A drop is sunk when its own cell is water (waterlogged blocks and water plants too) and no cell it can be picked up from is
open: a known cell where a body stands on a floor with room above, or floats at the surface with its head in the air.
Cells under water, in stone, with no room for a body, with nothing to stand or float on, or not loaded are not open, so a
cave shut under the seabed or an unloaded sky is no way to a drop. A dry hole with a floor that a body can widen
(`GatherOps.opens`: natural ground, no fluid beside it) is walked to. Whether a body can walk to an open cell is for the walk
to say. A sunk drop is neither counted as got nor walked to nor waited for, and the worker keeps it. This holds for every
fetch (mine, fell, craft, hunt, transform): they hand what sank to the worker's watch.
Once it has floated up and settled, lies within 16 blocks and is still short, the worker fetches it first; it is dropped
when gone, collected, or after one failed fetch. A kept drop is followed by its uuid at any distance in loaded space.
A settled drop is walked to at any height when a place to stand or swim to it is known; where none is, it is left.

## Trees

A log in reach that belongs to a grown tree (some leaf is not player-placed) takes the whole tree down (`FellTree`
over `trees.Fell`): nothing is left hanging, and logs past the need stay in the pack. One body to a tree; a tree
somebody else has the claim or a log of is passed over while that lasts. Protected cells and cells another running job
owns in this dimension (`JobHub.ownedByOther`, a build's template, protected cells and scaffolds) are no part of the tree and are not cut
to see a log. What the step wants is collected; saplings, sticks and apples are not chased. A body that leaves gives up
its claims, and the others take what still stands. Giants (2x2 trunks, more than 40 logs) and stands without grown
leaves (maybe a build) are mined log by log.

## Wrap-up

When the need is met while a worker is mid-task, the worker passes `wrapUp` to the task (`WorkTask.wrapUp`). The task stops
at its first clean point. `stopShort` ends it as neither a step done nor a failure: claims go back, the chooser is not
judged, nothing is counted as collected. Where finishing is the clean point, the task finishes as it would.

| Task | On wrap-up |
|---|---|
| `MineBlocks`, `Explore` | As before. `MineBlocks` ends after the block or tree under way. |
| `FellTree` | Owned by `MineBlocks`, which finishes the whole tree: a tree is never left with a top hanging. |
| `HuntAnimals` | Walking: stops. A fight and the pick-up after it finish; no new animal is chosen. |
| `CollectDrops` | A spare fetch (sunk drops floated up) stops. A fetch of what the step wants goes on. |
| `CollectFurnace` | Walking: stops, the batch stays. Taking the output finishes. |
| `LoadFurnace` | Walking: stops, the batch is closed. Fuel and load finish. |
| `CraftItems` | Walking to a table or placing a local one: stops. A craft under way finishes. |
| `TransformBlocks` | Walking: stops and the station claim is released. A transform under way finishes. |
| `ComeHome` | Stops. |
| `GatherStation` | Walking: stops. Placing or digging for it finishes. |
| `Delivery` | Walking: stops, the items stay held. At the chest it finishes. |
| `ThrowAway` | Before the throw: stops. The throw finishes. |

`GatherOps.cancel` counts the ticks of the walk it ends, once, up to the last tick the action was started or polled at.

## Claims

`cell(block)` for the block being broken and for every block of a walk (on arrival, those broken from the stand; a walk
that fails or is given up keeps none, nor does a feller but its tree's), `zone("patch:<cell>")` soft claim on the 6-cell patch of the
best candidate so bodies spread, `tree(<base>)` plus `cell` on every log of a tree being felled (the build unit takes
the same `tree` claim), `zone("mob:<uuid>")` one hunter per animal,
`zone("furnace:<cell>")` from loading until the batch is out, held in the job's name (bodies come and go);
`zone("gather-station:<job>:<item>")` while a shared station is placed; stations and containers through supply.
Claims are renewed while the action makes progress; one that lapsed and nobody took is taken again.
What another owner holds is passed over: other work, another block/animal/furnace/spot, else a declared wait.
All are released when the job ends, is cancelled, or a worker stalls.
