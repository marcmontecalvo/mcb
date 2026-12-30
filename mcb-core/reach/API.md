# reach API (`com.vulpine.mcb.core.reach`)

The one implementation of "where can a body stand to break / place / use this cell, and can it
do it from there", matching the executor (mcb-body BodyBuild.place / hits / nearestHit,
BreakTask.start). Status per item: `done` (all items implemented and tested).

## World and facts
| Type | Members | Status |
|---|---|---|
| `BlockShapes` (PORT) | `collision(state)`, `outline(state)` -> `List<Box3>`; `sturdy(state, Face, Support)` default from collision | done |
| `ShapeTable implements BlockShapes` | `vanilla()`, `of(Map collision, Map outline)` (exact entries over vanilla) | done |
| `BlockTable` | `fromPack(blocksJson, tagsJson, itemsJson)`, `fromPackDir(Path)`; per state: `known item gravity support replaceable fluid liquid fullCube hardness sweptOnPlace toolKinds harvestable(state, tool) breakTicks(state, tool, onGround, inWater) bestTool(state, Inventory) lowestTool(state, Inventory) foothold(item)` | done |
| `ReachWorld` | `new ReachWorld(WorldView, BlockShapes, BlockTable)`, `with(Map<Cell,String> virtual)`; a fourth argument, an `Effort`, counts the cells read of it and of every world made from it; `state collision outline(c, holdingScaffold) routeFacts(c) standable(feet) swimmable(feet)` | done |
| `Box3`, `Vec`, `Face` | value types (cell-local boxes, world points, six faces) | done |

`BlockShapes` is the port mcb-body must implement: `getCollisionShape` / `getShape` on
`EmptyBlockGetter.INSTANCE` at `BlockPos.ZERO` with `CollisionContext.empty()` (scaffolding:
no collision, outline top+legs, plate when `bottom=true`), and `isFaceSturdy`. `BlockTable`
needs no port: mcb-body passes the KnowledgeDump pack (blocks.json, tags.json, items.json).
Tests and the sim use `ShapeTable.vanilla()` and the pack copy in `golden/reach/pack/`.
Make one `ReachWorld` per decision (it caches reads within it; never keep it across ticks).

`ReachWorld.routeFacts(c)` is the RouteGeometry/RoutePlanner cell map (`block`, `state`,
`fluid`, `collision_boxes`, `properties`, `replaceable`): nav builds its planner reader from it. It is one map per
state, shared by every cell, search and `with` overlay, and must not be changed. A `with` overlay is a fresh world over
the plain one: its own cells (also one made unknown) are answered before the plain world's reads.

## Checks
| Type | Members | Status |
|---|---|---|
| `ReachCheck` | `REACH=4.5`, `EYE_HEIGHT=1.62`, `eye(Pose)`, `eyeAt(Cell stand)`, `crowded(Pose, Cell)` | done |
| | `breakFrom(eye, target)`, `useFrom(eye, target)`, `placeFrom(eye, target, state, sources)`, `check(eye, Goal.Reach, sources)` -> `Verdict` | done |
| | `fillFrom(eye, target, slots)`: a use from where each of those slots of a chiseled bookshelf is seen | done |
| | `Goal.Purpose.USE_FRONT` / `USE_BACK`: a use that also has to come from in front of that side of a sign (its yaw, 90 degrees either way) | done |
| | `Goal.Purpose.FILL` (`Work.fill(cell, slots)`): a use from where each of the slots its `state` names ("0,1,4") is in view; it differs from USE for a chiseled bookshelf only (`ReachCheck.fillFrom`) | done |
| | `Goal.Purpose.HANG` (`Work.hang(cell, side)`): a click on that side of the block behind the cell, from within `HANG_REACH=3` | done |
| `Verdict(ok, reason, Click click, Vec hit)` | reasons = executor reasons (`out_of_reach`, `no_line_of_sight`, `state_unreachable`, `no_support_face`, `occupied`, ...) + `unknown`, `unplaceable`, `crowded`, `avoided` | done |
| `Click(source, face, hit, sneak)` | the click BodyBuild.place would make | done |
| | `holders(target, state)`: the blocks a click on which makes the state there, sight and support not looked at | done |
| `DoorHinge` | `possible(world, cell, state)`: can a door placed now get the hinge it names (vanilla: full blocks and doors beside it first, the click only where they are even) | done |
| `DoorSwitches` | `of(world, door)`: the buttons, levers and plates that open an iron door and are off; `openedFrom(world, switches, feet)`: whether a body gets at one from there; `hatch`, `overLadder`: a trapdoor that carries on the ladder under it | done |
| `Look` | what an eye ray meets first: cell, face and point | done |
| `DropWatch` | follows the items that come from a body's own work | done |
| `Pen` | `of(world, animal, radius)`: the cells an animal can walk to from its own, gates and doors shut; `cells()`, `gates()`, `open()` (it reaches the edge), `holds(Cell)` | done |
| `WideWay` | `roomy(world, cell)`, `path(world, from, to)`: where an animal wider than a block fits, and its shortest way | done |

`sources` empty = any neighbour (a build's required support passes its cell). A PLACE into a
cell holding a non-replaceable block is `occupied`: break it first (purpose BREAK).

A bucket is a PLACE too. A full one goes in through any neighbour's face the eye sees, sneaking, so a dry
block that could take the water is passed by; it also goes into a dry block that can be waterlogged. An
empty one (`minecraft:air` into a source) needs the liquid's surface in sight.

## Spots
| Type | Members | Status |
|---|---|---|
| `SpotRequest(goal, from, occupied, claimed, supports, cover, maxDrop)` | `of(goal, from)` + withers | done |
| `Spot(stand, walk, sound, covers, claimed)` | `walk` -1 = not walkable without edits | done |
| `Spots` | `find(SpotRequest)` -> ranked `List<Spot>`; `arrived(Pose, Goal.Reach, supports)` -> `Verdict`; `refusals(SpotRequest)` -> reason -> count of candidate cells (why `find` is empty: log it with `no_spot`; `nothing_to_break` everywhere = target already gone) | done |
| | `flood(from, maxDrop)` -> the `WalkFlood` the ranking used (the route to a spot: `.route(spot.stand())`) | done |
| `WalkFlood` | `from(world, from, maxDrop, limit)`, `LIMIT=2500`; `costs()` (cell order), `cost(cell)` (-1 = not reached), `route(cell)` (feet cells, start and end included; null = not reached), `limited()` (the limit stopped it: an unreached cell may still be walkable), `between(a, b)` (a short walk from one cell of the flood to another over its cells; null = none) | done |
| | `stands(goal, occupied, cuts[, placeable])` -> `SortedMap<Cell, Stand>`: every stand of a `Goal.Reach` / `ReachAny` (offers pillar stands down to 32 blocks when `placeable` is non-null and no off-target stand exists); `served(Pose, goal)` -> the targets the body can work from where it is; `refusals(goal, occupied)` over all targets | done |
| `Stand(targets, cost, carved)` | the targets a stand serves, the extra ticks a walk ending there costs (`AWKWARD` 20 for an exact-centre place, `UNDERWATER` 15 for a submerged stance), whether the walk must dig it out | done |

**Carved stands** (BREAK and USE, only with a `CutRule` from route: the planner's own rule for
digging, protection and flooding). The body's two cells are each open or cuttable, the floor is
there, and the target is in sight with those two cells open. Nothing else is ever opened, so the
step into the stand makes every cut, the extra cost is 0 and arrival needs no edits of its own.
Offered beside a target (it touches the feet or head cell); one that sees the target across open
space only for a target with no other stand. Targets must be protected in the cut rule: a
carved stand then never digs a target away. 64 targets: about 30 ms.

**Pillar stands** (when `placeable` is provided and a target has no off-target stand — counting stands on top of a
block or its double-chest partner as on-target): `StandSearch` offers ungrounded stands around the target whose column
down to `PILLAR_MAX_DROP` (32) consists of replaceable, `placeable` cells resting on standable ground, independent of `cuts`.

`drops.Strays` follows abandoned drops with `MAX_LIFETIME` (6000 ticks), expiring entries on pickup, loaded-chunk
despawn, or `min(MAX_LIFETIME, world/item despawn timer)` (`Drop.ticksLeft()`, `DropView.despawnTicks()`).

**Swimmable stands and wet flood escapes:** `ReachWorld.standable` stays dry/bottom-only; `ReachWorld.swimmable` matches swimmable 2-block-tall water columns. For `BREAK` and `USE` targets inside or bordering water, `StandSearch` also offers submerged swimmable stands at extra cost `Stand.UNDERWATER` (`15`), keeping dry and shoreline stands preferred. `WalkFlood` allows outward swim moves (`swimMoves`) only from already-wet cells so dry flood checks never enter water while submerged bots can still escape flooded interiors.

Never offered: unstandable non-swimmable cells (or unstandable cells for `PLACE` / pillar stands), the target and the cell under it, `goal.avoid()`, `occupied`. Ranking: walkable first, clean feet,
`walk - 3*covers`, walk, distance, cell; claimed after unclaimed; for a place the first 8 are
re-sorted sound-first. Arrival = the goal works from the real eye, the body is not in
`goal.avoid()` and (place) does not crowd the target.

## Batching, scaffolding, stations
| Type | Members | Status |
|---|---|---|
| `Work(cell, purpose, state)`, `SpotWork(spot, works)` | `Work.place/breakAt/use`, `goal()` | done |
| `Batch` | `from(stand, pending)` -> works doable in order; `plan(from, pending, occupied, claimed, maxDrop, limit)` -> `List<SpotWork>`; with `riders` (work that only comes along, counted half) -> `Plan(spots, unseen)`, `unseen` = a stand may be walkable beyond what was searched | done |
| `ScaffoldSpots` | `bridge(goal, from, supports)`, `fromTower(goal, foot, tower, scaffolding, supports)` 0/1/2, `prop(prop, propState, goal, from, maxDrop)`, `propFrom(eye, prop, propState, goal)` | done |
| `FreeSpot` | `near(world, center, bodyFeet, taken)` -> `Optional<Cell>` (taken = tried + claimed + occupied); level with `center` within 2, else within 5 and up to 4 above or below | done |

## Test fixtures
`testFixtures(project(':reach'))`: `ReachFixtures.world(WorldView)` (a MemoryWorld or any view)
-> a `ReachWorld` over `ShapeTable.vanilla()` and the golden pack; `ReachFixtures.blocks()` the
pack's `BlockTable`; `GoldenWorlds` builds a `ReachWorld` from a golden file's `worlds`/`shapes`
(done). The test JVM must have `mcb.golden` set (the root build does this).

## Reach parameter
`ReachCheck`, `Spots`, `ScaffoldSpots` and `Batch` take an optional `(world, reach)`; the
one-argument constructors use `REACH` (4.5, survival). Other reaches exist for creative and tests.
That is the body's arm. A goal carries its own `distance()` (4.5 unless `within(d)`), and every search
and check uses the smaller of the two (`ReachCheck.reach(goal)`).

## Where reach deliberately differs from the Python it replaces
Golden agreement and each pinned difference are in the tests (`GoldenReach*Test`,
`GoldenSpotsTest`, `GoldenScaffoldSpotsTest`, `GoldenFreeSpotTest`).
- A cell nobody loaded is `unknown`, not air. Re-asked with those cells as air, the answers match.
- Break and use follow the executor (`nearestHit`: any visible outline point, reach measured to
  that point), not Python's centre ray against collision boxes.
- Standing inside a scaffolding tower is standable, as RouteGeometry (the motor) says.
- Replaceable and swept-on-place come from the vanilla `#replaceable` tag and hardness 0, not
  Python's hand lists (snow is replaceable only at `layers=1`).
- Scaffolding counts as a full cube only while the body holds scaffolding, as vanilla does.
- A wall sign or wall banner hangs on any block whose collision bounds are "legacy solid" (average
  size >= 0.729 or a block tall): a bed, a bottom slab; the other wall blocks (ladder, torch, coral
  fan) still want a full sturdy face.
- Not ported: the five-eye soundness margin of the scaffold column (the four 0.15 eyes of
  `Spots` stand for it), the `distance`=7 refusal (vanilla refuses the place itself, which
  `Attach` does not model), bed and door hinge sides, plant soil rules (any solid block).

A click on a block that can be replaced (one layer of snow, a vine) puts the block into its own cell, whatever face is
clicked, as BlockPlaceContext does; not one of the item's own kind.

A walk steps up only with head room over the take-off cell, stands in no closed door's upper half, goes through no shut
iron door (its panel is thin enough to stand beside), drops through no block and does not sink through the plate of a
scaffold that hangs. `WalkFlood.survivableDrop(health)` is the longest fall a body of that health survives, for asking
whether any way down exists. `Walks` answers whether a walk leads somewhere once given
scaffolding stands, and remembers what it found of the world as it is: use one for all the columns of a plan; `Batch.walk` is the walk to a planned stand.
In open country `WalkFlood` always hits its limit; `WalkBack` then follows the walks that end in the stands backward, so a
roof nobody walks up to is known to be out of reach.

On a wide site the forward flood goes on instead (`Batch.FAR`, 40,000 cells, one flood for all a decision asks), and
`Batch.sharing(world, shared)` asks `shared` first: steps to a stand somebody else knows of, `NEVER`, or -1.
`WalkFlood.toward` looks first where the steps left are least, `beyond` follows what a change adds to a known pocket, and
`inside(world, from, box, ...)` is every walk within a box.
`Batch.plan` plans each later spot on the world with the earlier spots' work done.
