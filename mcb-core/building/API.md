# building API (`com.vulpine.mcb.core.build`, project `:building`)

Building a template in the live world as one shared job for any number of bodies (and people).
Everything listed is implemented and tested.

## Creating a job (host side: mcb-body, the simulator, tests)
```java
Template t = Template.parse(buildJsonBytes, origin, rotation, mirror);     // or Template.load(path, origin, rotation, mirror)
BuildJob job = BuildJob.create("build-1", t, BuildOptions.defaults(),
    new BuildContext(world, facts, hub, ledger, reach, "minecraft:overworld"));
world adapter: report every change in job.watchBox() to job.changes()      // WorldChanges, within one tick
hub.start(job, bodies);   hub.join("build-1", body);   hub.leave("build-1", id)
```
| Type | Members |
|---|---|
| `rules.Template` | `parse(byte[], Cell origin[, int rotation 0/90/180/270, boolean mirror])`, `load(Path, ...)`, `of(...)`; `cells()` (`TemplateCells`: a read-only map of target state per cell, air = must be empty, that keeps two bytes a cell; by number `cell(i)`, `state(i)`, `kind(i)`, `index(cell)`, and `counts()` per state; `asIs(cell)`: what is there stays), `blocks()` (the cells not air, `FixedCells`), `bounds()`, `size()`, `origin()`, `name()`, `materials()` |
| base `item.BlockFacts` | the shared table (the game's own pack); this unit reads item, gravity, needs_support and full_cube and keeps no table of its own |
| `BuildOptions` | record `(int margin, String until, Set<Cell> protectedCells, Set<Cell> keepCells, boolean setIn)`; `defaults()` (1, null, {}, {}), `withUntil("site"/"structure"/null)`, `withProtected(cells)`, `settingIn()` (something small set into the ground as it is, payload phase `set_in`: no levelling, and no body counts as shut in); protected cells are never edited |
| `BuildContext` | record `(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach, BiPredicate<Cell, String> occupied, String dimension)` (`occupied(cell, exceptBodyId)`: some player's box meets the cell, not counting the box of the body with that id, null = every box; a `Predicate<Cell>` is still accepted and answers for everyone; `occupied` may be left out; `dimension` is what the job asks `JobHub.ownedByOther` with, so every walk of the job goes round what another running job owns in it): one ledger shared by all workers; `claims()` = the hub's table, shared with every other job's bodies (make the ledger over `hub.claims()` too); `reach` answers spot questions. Hosts use `BuildContext.live(world, facts, hub, ledger, BlockShapes, BlockTable, dimension)` = production `ReachWork` over the same world (no table to default to, so `reach` is never null) |
| `WorkReach` | `check(feet, BuildTask) -> null / reason` (doable from there); `spots(from, tasks, taken) -> Spots(List<Spot(stand, walk, covers)>, complete)` (stands to walk to and what each does; `complete` = nothing reachable was left out); `wayOut(from, blocked cells or a map of placed blocks, out) -> feet cells / null`; `ways(from) -> Ways`: `to(cell, scaffolding)` = some walk leads there once that scaffolding stands, `into(task)` = the cells it could be done from and every cell that leads to them; `with(placed)` = the same questions with these blocks in the world (air where one is taken out); `refusals(from, task, taken) -> reason -> count` (default empty: why no stand reaches the cell); `effort()` = the cells all its questions read so far, which `Pace` limits a crew's decisions by. Production, bench and tests: `ReachWork` |
| `ReachWork implements WorkReach` | `new ReachWork(world, BlockShapes, BlockTable)`. `check` = reach `Spots.arrived` (real eye, crowding) with any neighbour as support; `spots` = `Batch.plan` (8 stands max, best first: most work per step walked), each stand's works re-checked on the world as it is (`Batch.from`), stands with no edit-free walk dropped (the walk is measured on the world as it is; one cut off on the way is given up); `complete` is false when the plan hit its limit with tasks left, a stand's work had to wait on another's, or the walk flood ran into its limit (`WalkFlood.limited()`); `wayOut` = the `WalkFlood` route with the blocked cells solid (`WayFinder`); `refusals` = `Spots.refusals`. One `ReachWorld` per question. |
| `BuildJob implements Job` | `create(id, template, options, ctx)`; `saved()` (how far it is, as plain data) and `goOn(progress)` (before anybody joins: a later job of the same request goes on from there); `kind()` = `build`; `changes()`, `watchBox()`, `board()`, `plans()` (rule evaluations), `adoptScaffolds(cells)` (a resumed stage's scaffolds are the job's) |

Join / leave work at any tick, mid-phase included. Each worker starts at most one body action per
tick and never idles between actions: the best task doable from where it stands, else a walk to the
spot covering its part of the layer (`cover` claims, soft: a body already in reach may take the cell),
else a fetch of its zone's load (capped at its part of the job's need), else a prefetch of what the job
still needs and nobody carries (later phases' items), else it waits. A failed edit whose cell now
matches counts as `already`; repeated failures defer the cell job-wide with doubling backoff (cleared
by a change next to it; `Deferrals.allAvoided` wakes only idle workers whose own hit `(cell, stand)` pair lapses); `Scout.unreached` verifies no teammate already holds live `Scout.cover` or reaches the cell (`markPeerReached`) before marking it globally `no_stance`. Break ops conserve tools (`BlockTable.lowestTool` / bare hand via `Tools.breakTool`), and unread chests are surveyed via `SupplyLedger.peek` (clearing lid blockers, grabbing footholds if empty-handed, pillaring up to floating chests, and waiting on `Action.OTHERS_CELLS` without marking them unreachable). Only when everything else is
done or `no_stance`, an idle body plans a bridge or tower (`Scaffolder`, `Towers`): `ScaffoldPlans`
holds one plan per owner, its next unplaced cell is an ordinary SCAFFOLD task, items come from the
inventory or the ledger (scaffolding first, then dirt). What it can put up, in order:
- a tower or bridge whose top a walk leads to, or a column at the edge of a floor the cell is worked from (REACH; also `CLEAR` towers in `Phase.SITE` for unreachable high cuts);
- a temporary block for a cell whose face nothing gives it (`PropWork`: two hoppers that face each other, a hopper over
  a chest that comes later): scaffolding, else a spare plain block; it comes down as soon as the cell is in (PROP);
- a tower to take down a scaffold no stand reaches (DOWN, retrying fallen towers up to `ScaffoldPlans.MAX_TOWER_RETRIES = 2` via alternative placements); a marooned body's own column (OUT, `Egress`).
Active teammate walks and climbs shield connected support scaffolding via `Crew.walkScaffolds` and `Crew.scaffoldBusy` so cleanup never undercuts a peer mid-walk, and `Fallen.open` drops settled unstandable stray drops so 100%-complete builds do not stall in `CLEANUP`.
When none of that reaches a cell and nothing else is left to do, the cell is shut in by what is built: `Openings` takes
one neighbour out, the cell goes in, the neighbour goes back by the ordinary rules. One at a time. The neighbour is a
plain block of the template (no detail, door, glass, container, gravity block or protected cell, nothing hanging on it)
that drops its own item by hand or has one to spare. An opening that turns out to lead nowhere is closed again and not
repeated until a block near the cell changes.
A body that is **shut in** (`Egress.trap`, sharing `RoutePlanner.ENCLOSED_BLOCKS` = 9: no walk leads it out, a door being walked through, and there is ground out
there that it is kept from; on an island, or a floor that ends at the site, nobody is shut in) gets out (`ShutIn`): a
fall it survives, then its own scaffold column (`Egress`), then whatever else its planner finds, and last `BreakOut`.
The column goes up ahead of the work in there, unless a fall leads out; the fall, the planner's walk and the break-out
wait until nothing is left to do in there. A fall or planner walk that fails falls through to the next way; once the
walk down a fall has failed on the ground as it is, that fall no longer rules out breaking a block. `BreakOut` takes at
most two blocks of the template that this job placed, that may be cut (`TerrainBlocks`), hold nothing up and can be put
back. `BreakOuts` keeps their cells out of the plan until the body is out and nobody stands behind them; then they are
ordinary missing cells. Another body standing on one of them walks off it, as off a cell something is to be placed in.
A body behind another's break-out whose next block is still in, and who stands on it or on the only spot the other
could break it from, breaks it itself if it can and may, and otherwise walks somewhere else behind the blocks. A set of
blocks that failed is left for `Deferrals.AVOID_TICKS`; when the job would otherwise end with a body still shut in, it
is tried again at once, once on the ground as it is and once more each time the ground has changed since; so is a fall
or a planner walk out that failed. When the breaker leaves the job with a block still in, one who is shut in behind it
and can take the rest out goes on with the same break-out; when none can, each looks for a way of its own. Events:
`job_break_out` {body, cells}, `job_shut_in` {body, cell, why} when nothing may be broken. `job_thought` {body, reads, after, then, shut_in, feet}
tells of a decision that read so many cells that the body stands still for a while to pay for it. A walk to a stand the body
is walled off from blames nothing.
With no scaffolding to be had, a body that can do the task goes up on a pillar of spare foothold blocks (`Pillars`; a plan whose
item is not scaffolding, `Plan.solid`): one walk of its owner puts it up, and shut in on top of it with nothing left to do the
body digs out the block under its feet before any other way out. `Stock.takenBack` keeps blocks no tool brings back out of temporary use.
Scaffolding that would do but is not to be had, with nothing to pillar on, is in `shortfall` and told as `job_shortfall`. The footholds a walk puts
up belong to the job like its own scaffolds. A body that already carries things for later loads no more of them.
After details, `CleanupTasks` (roots, top
first) takes down every scaffold, shared by all bodies; indoor strays go before details. A worker the
stall rule stops (`stopReason`) leaves through the hub with its claims. The job ends DONE (board
matches, no scaffold, no body shut in and no block out for one), FAILED `stalled` (no member left), `blocked` (all idle
60 ticks with only `no_stance` deferrals and no tower pending) or `shut_in` (as `blocked`, but all that is left is a
body nothing gets out, which `job_shut_in` names), CANCELLED on cancel. A shut-in body does not store its leftovers
before it is out. A job that ends `until` the site or the structure waits for its bodies to get out in the same way.

## Walk rules (what a build adds to a walk)
Abilities (break, place, drop, climb, swim) are never restricted by a build; getting off a roof is the
navigator's job. A build adds only cells and items: `job.walkRules()` -> base `WalkRules` with
`job.protectedCells()` (template cells that are not air + `BuildOptions.protectedCells`) and
`job.reservedItems()` (the plan's remaining bill: do not spend it on bridges). It is worked out again only
when the crew's reservations or the unbuilt cells change; walks in between share one `WalkRules` object, so
nothing may change it. Every walk of the job is made under it: a worker's, and those of a fetch, a stow or a crafting
run (the job hands the ledger its rules). Scaffolds the job put up are not protected cells.

## Phases and milestones
`materials` -> `site` (trees, clearing, filling) -> `structure` -> `details` (details, doors last, uses) -> `cleanup`.
Site work is ordinary tasks (`SiteTasks`: trees whole, cuts, fills, hill dirt, leaves; read from the live
world, every body shares them, `keepCells` and protected cells are left). Structure starts only when the
site audit passes: that tick emits `site_ready` once (`until` = "site" ends DONE `until_site` there) and
the site is not entered again, so a block that turns up later is foreign, not site work. A job that ends there with a
body nothing gets out ends FAILED `shut_in`. The watch box
reaches the dirt site prep may borrow (`margin` + 10); `WayOut` (never wall a body in) uses the house
plus 8 round it. A protected cell or somebody's container in the site ends the job FAILED `site_blocked` before any body
works. Site ends: FAILED `site_blocked` (idle 60 ticks, cells that stay wrong) or `site_unknown`
(cells never loaded). The phase in the snapshot is the earliest with work left. Milestones are emitted
once, when the board first satisfies them: `site_ready`, `structure_done`, `built` (event `job_milestone {name, tick}`).
`structure_done` = every structure cell is in. Details are not held back by the layer rule, only by the structure
and by what they stand or hang on.

## Waiting on another job
A fetch, stand or site walk whose only way crosses another running job's cells fails `others_cells` (the navigator
re-plans once with `others` off to attribute it, also when the goal has no stand at all until their cells may be cut;
see nav API). The build does not count it toward `blocked` /
`site_blocked`: the chest (or the task/stand pair) is held with no expiry, the body does other reachable work, and the
job does not end while only waits remain. `Waits` (on `Crew`) keeps each wait with the owning jobs, their
`Job.cellsVersion` stamps and the cells; `JobHub.ownersOf(dimension, cells)` gives the owners. A wait is lifted when the
owner ended or its stamp moved (a build's stamp is its board version). No timer, count or limit. `BuildJob.cellsVersion()`
= board version. A finished build's cells stay owned: `BuildJob.keeps()` (template cells built and left empty, not scaffolds or guarded cells) is recorded by `JobHub` as a kept entry when the job ends DONE with stop `done` (`job_kept`; a job stopped at an `until` milestone is one phase and keeps nothing; the lab driver `scripts/run-build.py` releases its builds when its run ends), saved in `mcb-kept.json`, and held against every walk until the owner's `job_release`. Its `cellsStamp` is constant while kept and `ENDED` after release, so a wait on it holds quietly and lifts on release; a template over a kept entry is refused `kept_cells: <id>`; walks use its doors. The snapshot's `held` is true while nobody worked this tick and a wait is held: the job waits on
another job rather than being stuck (the companion shows it as the quiet stage `waiting` and says it in chat once).

## Snapshot (`hub.snapshot(id).get("state")`), JSON-shaped
```
phase, stop (null while running; done | blocked | shut_in | site_blocked | site_unknown | until_site | until_structure | stalled | cancelled),
done, total, counts {correct, wrong, missing, unknown},
milestones {site_ready: tick, structure_done: tick, built: tick},
bodies {id: {state, zone, task, placed, broken, used, already, failed {reason: n}, idle_ticks, walk_ticks, act_ticks, fetch_ticks, stalls}},
shortfall {item: n}, unreachable_chests ["x,y,z"], waits [{for, on (job id), cells ["x,y,z"]}], held, foreign [{cell "x,y,z", state}], scaffolds [{cell, owner, state}],
deferred [{cell, reason, until, refusals?}], no_stance_refusals {reason: n}, stall_reason, long_stops [{body, kind, op, target, ticks, ok}], plans,
not_tended [{cell, reason no_frame | no_support | barren}],
animals (how many of the drawn animals are there), animals_left [{cell, type, reason}] (whom nobody can bring; never holds up the build),
bent_rails [cell] (rails that lie another way than drawn; the job ends `rails_lie_wrong` when one of them could lie right),
furnaces [[x, y, z]]
(structure_done: every structure cell is in; shortfall: materials, and the scaffolding or temporary block set-aside cells lack;
site_blocked: rows {cell, block, reason}; special_items: item -> count the template needs of items with data of their own;
special_left: rows {cell, item, count} nobody has brought, special_left_count, special_held: cells left out because they hang
on one; counts.left_out: how many of counts.missing are left out for that;
furnaces: the crew furnaces in scope, which the lab checkpoint keeps and the next phase's `build` payload passes back
as `furnaces` so `details` adopts what `until_structure` left cooking)
```
`deferred[].refusals` (only on a `no_stance` entry whose reach port could say why): the reach unit's count of
candidate cells around the cell that each refusal took out, e.g. `{unstandable: 410, out_of_reach: 96, no_support_face: 12}`
(`unstandable` everywhere = no floor to stand on, `out_of_reach` = too high or far, `no_support_face` = nothing to
place against; also `no_line_of_sight`, `occupied`, `crowded`, `avoided`, `nothing_to_break` = the cell is already
gone). `no_stance_refusals` adds them over the live `no_stance` cells. The reasons are taken once, when the cell is
first set aside, and kept while it stays set aside.
Events (`job_` prefix, in the hub list): `job_phase {phase}`, `job_milestone {name}`,
`job_worker_stalled {body, reason}`, `job_shortfall {items}`, `job_special_items {items}` (once, at the start: the items with data of their own the template needs), `job_site_blocked {cells, count}` (before any work: what must not be touched in the site), `job_foreign {cell, state}`,
`job_chest_unreachable {chests}` (a blocked build could not reach these chests and has not read them since; reported alongside `job_shortfall` for missing materials),
`job_waiting {on, stamp, cells}` (once per new wait or changed stamp: the build waits on job `on` for those cells),
`job_animal {animal, cell, by, result, seen?}` (one errand of a body for an animal or golem ended, `result` = done or why not; `by: "search"` = nobody of the crew sees one),
`job_animals_left {animals}` (once, right before the end: the rows of `animals_left`),
`job_tower {body, for, kind, item, foot, blocks, scaffolding, chests_unread}` (a tower, bridge, pillar or temporary block is planned for a cell; `scaffolding` is the most any one body could get hold of),
`job_no_stance {cell, refusals}` (a cell is first set aside because no stand reaches it; `refusals` as above),
`job_wait {body, reason: "furnace_cooking", end, cell}` (an idle body waits on a crew furnace cooking what the job
still lacks, ready at tick `end`; once per body, furnace and batch, the same shape the gather job reports),
`job_wait {body, reason: "share_done"}` (in a crew of two or more, a body has had nothing to do for 20 ticks while a
teammate is still at work; once per idle stretch, again after it has worked or the whole crew has stood idle).

## Board and order (shared truth; for the lab and tests)
| Type | Members |
|---|---|
| `BuildBoard implements WorldChanges` | `(Template, BlockFacts, WorldView, Box watch)`, `watchBox(t, margin)` (bounds + margin + 1); `verdict(cell)`, `cells(Verdict)` / `indices(Verdict)` (template order), `count`, `progress()` (= Diff.progress), `version()` (bumps on every change in the watch box), `scaffolds()` cell -> `ScaffoldMark(owner, state, tick)` (leaves on air), `foreign()`; `expect(cell, state, owner, tick)` / `expectScaffold(...)` before an edit, `prune(now)` (EXPECT_TICKS 100) |
| `order.PlaceRules` | `new PlaceRules(board)`; `plan(Stock, Set<Cell> deferred, Set<Cell> scaffolds) -> Plan`: `breaks` (canopy, sealed foothold), `uses` (tool resolved / missing), `places` (`PlaceCell`: state, cost, item, zone, gate, one `PlaceStatus` READY ABOVE_LAYER GLAZING_HELD SHORT_BELOW DETAIL_HELD DOOR_HELD SEALED_BLOCKER GATED SHORT DEFERRED, `pendingBelow`), `pours` (`PourCell`: cells that lack their fluid, basin by basin, bottom up) and `scoops` (sources to fill an empty bucket at), both offered as USE tasks holding a bucket, `lowest`, `zoneLowest`, `givenUp`, `othersLeft`, `structureLeft`/`structureZones`, `remaining`, `shortfall`, `fallback` + `zoneFallbacks` (`Fallback` SCAFFOLD FILL NEED_FILL NEED_SCAFFOLD_ITEM). Zones order only |
| `Contents` (`board.contents()`) | what is still to go into the template's containers and onto its signs: `open()`, `done(cell)`, `known(cell)` (somebody looked, or it was put there just now), `left(cell)` by slot, `sign(cell)` / `says(cell)`, `cost(cell)`. A slot seen to hold its items is done for the job. What hangs or stands (`Fixture`) is here too: `board.look(EntityView)` every 20 ticks tells what is there, `otherPictures()` which paintings came out another way. `order.FillRules` makes it `Plan.fills()` (`FillCell`: one load of slots or one side of a sign, cost, `Status` READY DEFERRED WAITS SHORT) |
| `order.TendRules` | what planted, stacked, lit and struck cells still need (`Tend`, verdict `TEND`: the right block, not finished). It makes `Plan.tends()` (`TendCell`: what is used on it, cost, `Status` READY DEFERRED WAITS SHORT OPENS NO_FRAME NO_SUPPORT BARREN), offered as USE tasks; fires and portals only when nothing else is open. `BuildTask.tend()` / `strikes()` tell them apart. `BuildBoard` remembers a fire that was lit, so one that burns out stays right |
| `rules.Template.buildable()` | what a job builds from a template: listed `trees` as saplings to grow (`Grove`: `air[tree=true]` is room for a crown, right with a log or a leaf in it), half plants mended, free-hanging vines left out. `BuildJob.create` calls it |
| `order.BuildOrder` | `pool(Plan) -> Pool(version, tasks, needs, needScaffoldItem)`; `BuildTask(kind BREAK PLACE USE SCAFFOLD FILL, cell, state, item, cost, zone, reachOnly, baseRank, structure, detail, door, permanent, slots, sign, fixture)`. A FILL has `slots` for a container or a `Writing(front, text)` for a sign or a `Fixture` to put up; without any (a null text) the body only looks. Ranking per worker is the worker's |
| `rules.*`, `scaffold.*`, `site.*` | pure rule functions (block facts, gate, zones; scaffold stability, towers, bridges, cleanup; site fill and cut), tested against the frozen goldens (`mcb-core/golden/README.md`) |

Two more types are used by the mod: `rules.States` (what a blockstate is, what it needs, and how a template state compares
with a live one) and `Restock` (the host's way of gathering a material the crew's chests lack; the mod implements it as a gather run). `ChestView` (`BuildContext.withChests`) tells which chests stand
near the site: a crew short of something asks it every 200 ticks and takes on those that are neither the template's nor another job's; without one it knows only the chests it was told of. Other public types not named on this page are parts
of the build job, public only because its packages share them. Don't call them from another unit.

Trees and felling one are the `trees` unit (`trees/API.md`); `Felling` shares the site's trees out by `Tree.claim()`.
A running build answers `Job.owns(cell)` for its template cells, protected cells and standing scaffolds, so other
jobs (gather) in the same dimension leave them alone (`JobHub.ownedByOther`, asked with a dimension).
