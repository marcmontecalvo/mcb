# building API (`com.vulpine.mcb.core.build`, project `:building`)

Building a template in the live world as one shared job for any number of bodies (and people).
Everything listed is implemented and tested; the last section names what only the simulator limits.

## Creating a job (host side: mcb-body, the simulator, tests)
```java
Template t = Template.parse(buildJsonBytes, origin, rotation, mirror);     // or Template.load(path, origin, rotation, mirror)
BuildJob job = BuildJob.create("build-1", t, BuildOptions.defaults(),
    new BuildContext(world, facts, hub, ledger, reach));
world adapter: report every change in job.watchBox() to job.changes()      // WorldChanges, within one tick
hub.start(job, bodies);   hub.join("build-1", body);   hub.leave("build-1", id)
```
| Type | Members |
|---|---|
| `rules.Template` | `parse(byte[], Cell origin[, int rotation 0/90/180/270, boolean mirror])`, `load(Path, ...)`, `of(...)`; `cells()` (target state per cell, air = must be empty), `size()`, `origin()`, `name()`, `materials()` |
| base `item.BlockFacts` | the shared table (the game's own pack); this unit reads item, gravity, needs_support and full_cube and keeps no table of its own |
| `BuildOptions` | record `(int margin, String until, Set<Cell> protectedCells, Set<Cell> keepCells)`; `defaults()` (1, null, {}, {}), `withUntil("site"/"structure"/null)`, `withProtected(cells)`; protected cells are never edited |
| `BuildContext` | record `(WorldView world, BlockFacts facts, JobHub hub, SupplyLedger ledger, WorkReach reach)`: one ledger shared by all workers; `claims()` = the hub's table, shared with every other job's bodies (make the ledger over `hub.claims()` too); `reach` answers spot questions. Hosts use `BuildContext.live(world, facts, hub, ledger, BlockShapes, BlockTable)` = production `ReachWork` over the same world (no table to default to, so `reach` is never null) |
| `WorkReach` | `check(feet, BuildTask) -> null / reason` (doable from there); `spots(from, tasks, taken) -> Spots(List<Spot(stand, walk, covers)>, complete)` (stands to walk to and what each does; `complete` = nothing reachable was left out); `wayOut(from, blocked, out) -> feet cells / null`; `refusals(from, task, taken) -> reason -> count` (default empty: why no stand reaches the cell). Production: `ReachWork`; tests: `build.testing.SimReach` over the sim's rules |
| `ReachWork implements WorkReach` | `new ReachWork(world, BlockShapes, BlockTable)`. `check` = reach `Spots.arrived` (real eye, crowding) with any neighbour as support; `spots` = `Batch.plan` (8 stands max, best first: most work per step walked), each stand's works re-checked on the world as it is (`Batch.from`), stands with no edit-free walk dropped; `complete` is false when the plan hit its limit with tasks left, a stand's work had to wait on another's, or the walk flood ran into its limit (`WalkFlood.limited()`); `wayOut` = the `WalkFlood` route with the blocked cells solid (`WayFinder`); `refusals` = `Spots.refusals`. One `ReachWorld` per question. Differs from `SimReach`: one stand per task (not every stand), the executor's attach rules (wall sign on a bed foot), flood costs, no search box |
| `BuildJob implements Job` | `create(id, template, options, ctx)`; `kind()` = `build`; `changes()`, `watchBox()`, `board()`, `plans()` (rule evaluations), `adoptScaffolds(cells)` (a resumed stage's scaffolds are the job's) |

Join / leave work at any tick, mid-phase included. Each worker starts at most one body action per
tick and never idles between actions: the best task doable from where it stands, else a walk to the
spot covering its part of the layer (`cover` claims, soft: a body already in reach may take the cell),
else a fetch of its zone's load (capped at its part of the job's need), else a prefetch of what the job
still needs and nobody carries (later phases' items), else it waits. A failed edit whose cell now
matches counts as `already`; repeated failures defer the cell job-wide with doubling backoff (cleared
by a change next to it); cells no stand reaches are deferred `no_stance`. Only when everything else is
done or `no_stance`, an idle body plans a bridge or tower (`Scaffolder`, `Towers`): `ScaffoldPlans`
holds one plan per owner, its next unplaced cell is an ordinary SCAFFOLD task, items come from the
inventory or the ledger (scaffolding first, then dirt). After details, `CleanupTasks` (roots, top
first) takes down every scaffold, shared by all bodies; indoor strays go before details. A worker the
stall rule stops (`stopReason`) leaves through the hub with its claims. The job ends DONE (board
matches, no scaffold), FAILED `stalled` (no member left) or `blocked` (all idle 60 ticks with only
`no_stance` deferrals and no tower pending), CANCELLED on cancel.

## Walk rules (what a build adds to a walk)
Abilities (break, place, drop, climb, swim) are never restricted by a build; getting off a roof is the
navigator's job. A build adds only cells and items: `job.walkRules()` -> base `WalkRules` with
`job.protectedCells()` (template cells that are not air + `BuildOptions.protectedCells`) and
`job.reservedItems()` (the plan's remaining bill: do not spend it on bridges), worked out as each walk
starts. Every walk of the job is made under it: a worker's, and those of a fetch, a stow or a crafting
run (the job hands the ledger its rules). Scaffolds the job put up are not protected cells.

## Phases and milestones
`materials` -> `site` (trees, clearing, filling) -> `structure` -> `details` (details, doors last, uses) -> `cleanup`.
Site work is ordinary tasks (`SiteTasks`: trees whole, cuts, fills, hill dirt, leaves; read from the live
world, every body shares them, `keepCells` and protected cells are left). Structure starts only when the
site audit passes: that tick emits `site_ready` once (`until` = "site" ends DONE `until_site` there) and
the site is not entered again, so a block that turns up later is foreign, not site work. The watch box
reaches the dirt site prep may borrow (`margin` + 10); `WayOut` (never wall a body in) uses the house
plus 8 round it. Site ends: FAILED `site_blocked` (idle 60 ticks, cells that stay wrong) or `site_unknown`
(cells never loaded). The phase in the snapshot is the earliest with work left. Milestones are emitted
once, when the board first satisfies them: `site_ready`, `structure_done` (event `job_milestone {name, tick}`).

## Snapshot (`hub.snapshot(id).get("state")`), JSON-shaped
```
phase, stop (null while running; done | blocked | site_blocked | site_unknown | until_site | until_structure | stalled | cancelled),
done, total, counts {correct, wrong, missing, unknown},
milestones {site_ready: tick, structure_done: tick},
bodies {id: {state, zone, task, placed, broken, used, already, failed {reason: n}, idle_ticks, walk_ticks, act_ticks, fetch_ticks, stalls}},
shortfall {item: n}, foreign [{cell "x,y,z", state}], scaffolds [{cell, owner, state}],
deferred [{cell, reason, until, refusals?}], no_stance_refusals {reason: n}, stall_reason, long_stops [{body, kind, op, target, ticks, ok}], plans
(structure_done: every structure cell left is no_stance-deferred or hangs on one)
```
`deferred[].refusals` (only on a `no_stance` entry whose reach port could say why): the reach unit's count of
candidate cells around the cell that each refusal took out, e.g. `{unstandable: 410, out_of_reach: 96, no_support_face: 12}`
(`unstandable` everywhere = no floor to stand on, `out_of_reach` = too high or far, `no_support_face` = nothing to
place against; also `no_line_of_sight`, `occupied`, `crowded`, `avoided`, `nothing_to_break` = the cell is already
gone). `no_stance_refusals` adds them over the live `no_stance` cells. The reasons are taken once, when the cell is
first set aside, and kept while it stays set aside.
Events (`job_` prefix, in the hub list): `job_phase {phase}`, `job_milestone {name}`,
`job_worker_stalled {body, reason}`, `job_shortfall {items}`, `job_foreign {cell, state}`,
`job_no_stance {cell, refusals}` (a cell is first set aside because no stand reaches it; `refusals` as above,
empty with the simulator's reach).

## Board and order (shared truth; for the lab and tests)
| Type | Members |
|---|---|
| `BuildBoard implements WorldChanges` | `(Template, BlockFacts, WorldView, Box watch)`, `watchBox(t, margin)` (bounds + margin + 1); `verdict(cell)`, `cells(Verdict)` / `indices(Verdict)` (template order), `count`, `progress()` (= Diff.progress), `version()` (bumps on every change in the watch box), `scaffolds()` cell -> `ScaffoldMark(owner, state, tick)` (leaves on air), `foreign()`; `expect(cell, state, owner, tick)` / `expectScaffold(...)` before an edit, `prune(now)` (EXPECT_TICKS 100) |
| `order.PlaceRules` | `new PlaceRules(board)`; `plan(Stock, Set<Cell> deferred, Set<Cell> scaffolds) -> Plan`: `breaks` (canopy, sealed foothold), `uses` (tool resolved / missing), `places` (`PlaceCell`: state, cost, item, zone, gate, one `PlaceStatus` READY ABOVE_LAYER GLAZING_HELD SHORT_BELOW DETAIL_HELD DOOR_HELD SEALED_BLOCKER GATED SHORT DEFERRED FLUID, `pendingBelow`), `lowest`, `zoneLowest`, `givenUp`, `othersLeft`, `structureLeft`/`structureZones`, `remaining`, `shortfall`, `fallback` + `zoneFallbacks` (`Fallback` SCAFFOLD FILL NEED_FILL NEED_SCAFFOLD_ITEM). Zones order only |
| `order.BuildOrder` | `pool(Plan) -> Pool(version, tasks, needs, needScaffoldItem)`; `BuildTask(kind BREAK PLACE USE SCAFFOLD, cell, state, item, cost, zone, reachOnly, baseRank, structure, detail, door, permanent)`. Ranking per worker is the worker's |
| `rules.*`, `scaffold.*`, `site.*` | pure rule functions ported from build_plan / scaffolding / site_prep / tree_removal, golden-tested |

## Felling a tree (`site.Fell`, public: the gather unit uses it too)
```java
Tree tree = Trees.treeAt(world, log);          // or Trees.find(...) / Trees.inTheWay(...); null = no tree there
Fell fell = new Fell(body, world, tree, rules); // rules: WalkRules of the caller's job; nothing is sent yet
switch (fell.tick(tick)) { ... }                // a base job.Task: once per tick until DONE / FAILED
```
| Member | Meaning |
|---|---|
| `tick` / `reason` / `cancel` | as any `Task`. DONE = no log of the tree stands (whoever broke it). FAILED = every log left was tried from here and from where the navigator could get to; `reason()` is the last refusal (`unreachable`, `no_line_of_sight`, `entity_in_way`, `cancelled`...). A later attempt is a new `Fell` |
| `left()` | logs still standing, lowest first |
| `op()`, `target()` | the action running, as `StallWatch.check` wants it (`goTo` / `breakBlock`) |

Beside the trunk it breaks every log in reach bottom-up, steps into the column the trunk stood in, breaks
upward, then walks to each log still out of reach (the navigator climbs). Leaves, vines, plants and logs on the
line to a log are cut. A pillar standing in the trunk's cells is broken from under the feet on the way down.
Cells in `rules.protectedCells()` are never broken and do not count as left. One body per tree: claim the base
cell (`ClaimKey.cell(tree.base())`) if several bodies fell. The tool is the body's best; drops are not collected.

## Sim-limited (not build faults)
The simulated walker cannot drop down from a roof, so a body that ends on a wall top stalls and cells
reachable only from the ground stay undone in `BuildBenchTest`; the bench reports cells done, blocked
by the walker (`no_stance`) and not reached, under a tick cap. The bench and the job tests use the
simulator's `WorkReach` (`build.testing.SimReach`); production uses `ReachWork`. Pots take no
plant in the sim, so the two potted plants of house-large never complete there.
