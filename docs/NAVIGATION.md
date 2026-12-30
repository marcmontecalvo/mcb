# Navigation and walks

This page describes how a body gets from one place to another today, and the decisions behind it. Class-level contracts are in [`mcb-core/nav/API.md`](../mcb-core/nav/API.md), [`route/API.md`](../mcb-core/route/API.md) and [`reach/API.md`](../mcb-core/reach/API.md). Movement physics and measured numbers are in [MOVEMENT_RULES.md](MOVEMENT_RULES.md) and [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md).

## Goal

A body plays alongside people. It has to arrive quickly, survive the trip, and cost little server time per bot. Bodies are server-side Carpet players. A language model may choose where a body goes, but it never chooses waypoints, and no model runs inside the movement loop.

## Decisions

- **Search.** Routes come from a deterministic A* search. The same world and request give the same route.
- **Costs are game ticks.** Walking costs about 4.63 ticks per block, sprinting 3.56 and swimming 9.1. Flowing water costs 1.5 times still water. Breaking a block costs its real break time with the tool the body holds.
- **One search covers every move.** Walking, breaking, placing, pillaring, bridging, gaps and drops compete in the same search, so the body digs only when digging is cheaper than walking around.
- **Goals are sets.** A goal can be a cell, an area, or any stand from which one of several blocks can be reached (`Goal.StandOn`, `Near`, `Reach`, `ReachAny`). One search covers all the stands.
- **Unknown space is allowed in a plan, not in a step.** An unloaded cell costs a penalty of 2.0. The route ends as a segment at the loaded edge, and the motor never steps into a cell it has not observed.
- **Survival is part of the cost.** A fall costs 40 ticks per hit point and is refused if it would leave the body below 6 health. Diving has a breath budget with a reserve. The walk waits to heal or breathe when it has to.
- **The mod is split.** `mcb-body` (port 8765) moves bodies and owns all per-tick movement and reflexes. `mcb-lab` (port 8768) scores any player and does not need the body.
- **Baritone is a reference, not a dependency.** Its behavior is reimplemented, not copied, because it is LGPL-3.0. A class or constant that follows it carries a reference note. See [BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md](BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md).
- **Comparisons use matched awareness.** Two planners are compared only when both know the same amount of the world.
- **Abilities are always on.** There are no planner flags per task or per test.

Baritone would be reconsidered as the motor only if MCB clearly lost a natural-terrain comparison at equal awareness and the gap did not close. In the November 1 comparison MCB finished 90 of 90 trips on three seeds, with a median time between 0.90 and 1.13 of Baritone's, so the rule did not apply.

## How one walk runs

1. A job asks its `Navigator` for a goal. It may restrict the walk with `WalkRules`; it cannot steer it.
2. `Navigator.tick` runs before the motors. Planning is sliced at 10 ms per body per tick, so a long search never freezes the server.
3. The search stops at 10,000 nodes when edits are allowed and 4,000 when only walking. The heuristic weight is 4 with edits and 1 without. A way that needs no edit is looked for first, up to 300 nodes, and is taken when no edit could shorten it (`PlanRequests.search`).
4. The route is followed in segments, and the next segment is searched while the current one is walked.
5. A partial route must bring the body at least 17.8 ticks closer, otherwise it is not taken.
6. `redirect` gives a moving body a new goal without stopping it. Following a player uses this.

Limits that apply to every walk:

- At most 64 breaks and 64 placements, and a support stack of at most 3 blocks.
- Gaps of 3 blocks when sprinting, 1 otherwise. Sprinting needs more than 6 food.
- Cells that belong to another job are never edited.
- The top of a fence or a wall is footing, a block and a half up: out of reach from the ground, half a step from a block beside it.
- Other bodies and stands claimed by them are costs, not walls. A claimed stand costs 200 ticks.
- A cloud that hurts (dragon's breath) costs 40 ticks a step. One the plan did not know of on the next eight steps makes
  the walk plan again. A body already in fire may walk out of it; no walk leads into fire.
- The previous route is slightly cheaper, which stops the body switching between equal routes. An edge that failed in this walk is excluded; one that failed in an earlier walk costs more but stays possible.

A walk that does not arrive ends with one reason: `unreachable`, `no_spot`, `no_progress`, `stuck`, `body_in_way`, `cells_taken`, `deadline`, `cancelled` or `refused`.

While somebody stands in the way of a walk, `Action.heldUp()` names the rest of its way. A build job asks its other bodies to leave those cells (`Crew.askThrough`), as a player says "let me through".

A placed block counts once the world shows it, not once the item has left the bag (`EditCheck`): the world is what the next step stands on.

## Terrain

The planner reads the live world through `NavTerrain` and `WorldView`. An unloaded cell reads as unknown, also one the body has seen before: a walk back plans to the loaded edge and on from there as more loads, so nothing is remembered. No terrain snapshot is uploaded for planning.

A body never stands in or on lava, fire, soul fire, cactus, berry bushes, magma, campfires, bubble columns or wither roses. Powder snow is walkable only in leather boots. To a body that has drifted onto magma all magma is a floor, at five times the price, until it is off (`HotFloor`): it takes the shortest way, or puts a block under itself.

## Water

- A body leaves water only at a level exit, because vanilla does not let a player jump out one block above the surface.
- Water is a valid landing for a drop.
- Flowing water costs more, but the direction of the push is not modelled.
- Keeping the head above water is a reflex and is always allowed.

## Lava

- **A walk bridges lava.** With blocks to spend, it lays its floor in the lava itself, level with the shore, and never steps in: a cell of lava can be
  filled as an empty one can (`RoutePlanner.fillable`, `StepPlaces`). In simulation, up to 100 blocks from shore to shore.
- The bridge starts from a face it can see, so the first block goes against the shore, and the body sneaks at the edge as over any drop.

## Nether portals

- **A walk never steps into a portal**, unless it is told to (`WalkRules.portals`): it would end up in another world. Nor does it break one's frame or fill it.
- One that starts inside a portal steps out first.
- **Between dimensions the companion layer plans** (`Journey`): to a portal, in, wait for it to take the body (80 ticks), out on the other side, and on.
  `PortalBook` remembers where each portal leads, from both ends, in `mcb-portals.json`. With several it takes the one that makes for the shorter way,
  counting a block in the Nether as eight. With none known, in sight or within 200 blocks, a bot that carries 10 obsidian, a flint and steel and a plain
  block builds one; without them the order fails with `no_portal`.
- **The portal it builds is placed by the game's own rule** (`PortalLinks`): a body comes out of the portal nearest to its own place, scaled by eight and
  with the height counted, within 16 blocks in the Nether and 128 in the Overworld. `PortalSpot` looks for where one can stand: on ground, nobody's
  blocks and no lava beside it, the least to dig. `PortalJob` tries every place against that rule for all portals known, both ways, before it builds,
  and goes through at the end to see that it is so.
- For the top of a tower only a few places in the Nether will do. Where all of them are over nothing, the bot bridges to one and lays its floor
  (eight blocks), so it needs cobblestone or the like for that. It never builds on the Nether's roof.
- `goto`, `follow` and `guard` all go through (docs/COMPANION.md, "Between dimensions").

## Iron doors

- An iron door is a way through from a side where the body gets at what opens it: a button or lever in reach from the cell before the door, or a
  pressure plate in that cell. From any other side it is a wall. A door that stands open is walked through.
- `DoorSwitches` (reach unit) finds the switches: beside the door, on a block beside it, or feeding redstone dust that reaches it. Repeaters, torches
  and comparators are not followed, so the door of a combination lock is a wall to a walk; `run_device` opens it.
- `IronDoors` (nav unit) uses the switch when the door is one of the next steps, from 2.5 blocks off, so a stone button's second is enough. If the door
  does not open after the second try, the walk goes another way.
- A lever is put back behind the body when it is still in reach. Usually it is on the other side of the wall by then, and the door stays open.

## Trapdoors over ladders

- A trapdoor over a ladder that faces the same way is one more rung when it is open, as in the game. The cell keeps its shape and is marked
  (`HandOpened.rung`), so a route may climb through it, up or down, or cross it as a floor.
- The body opens only the one it climbs through (`IronDoors.next`: the step's own cell, or the corner it cuts) and shuts a wooden one behind it. One
  that it crosses stays shut, and `openNear` leaves these alone.
- An iron one needs a switch, by the rules above. From below the switch counts from the rungs under the last one, since there the eyes are in the ceiling.
- A trapdoor over anything else is as before: one at the top of its cell is opened on the way, one at the bottom is a floor.
- Into a ladder's column from beside it the motor slows down: the open leaf leaves a hole hardly wider than the body.

## Leaving the ground

Three route edges leave the ground on purpose. `Leap` (route unit) says what the ground must be for each; the planner asks it when it plans one and
`LeapMotor` asks it again before the body leaves the ground. The mod and the simulator run the same motor.

| Edge | When it is there | Price |
|---|---|---|
| Gap | A straight, level gap of 1 to 3 open cells with a run-up of one block and 3 blocks to land on | The run, plus a jump |
| Wind charge | A ledge 2 to 11 blocks up in the next column, open air above the body and the ledge, no door, button, lever, bell or candle within 2 blocks, and a charge the owner has not kept back | 35 ticks, and 80 for the charge: a wall of 3 or more is worth one, stairs a few steps off are not taken for one |
| Water landing | A drop of 4 to 20 blocks that would hurt, onto a whole block under plain air, with a water bucket in the bag, where water does not boil away, and only when the body would live through a pour that misses | The fall, and 45 ticks |

- A standing throw lifts a body 6.07 blocks and one with a jump 12.09, so ledges up to 5 take the first and the rest the second. The landing on the
  ledge costs no health: the burst forgives the fall above where the body stood.
- The water goes down two ticks before the landing and is back in the bucket before it can run out to the sides.
- Each launch on a route takes one charge, and a route takes no more than the body holds.
- Once the body has left the ground nothing breaks the leap off. A stop, a new order or a mob's approach is answered after the landing.
- A leap that fails counts against its edge, as a failed step does, and the walk is planned again.

## Flying

A walk of 128 blocks or more is flown when the body has an elytra and rockets. `FlightPlanner` (route unit) decides, `Flying` (nav) runs the flight as
one part of the walk, and `GlideMotor` flies it, in the mod and in the simulator alike.

- **When.** Where a walk is planned, and at the end of each stretch of route, so a body that starts under a roof walks out and flies from there.
  The price is 160 ticks to set out, .75 a block and 40 a rocket, against 3.56 a block on foot. A flight needs a rocket for every 330 blocks and two to
  spare, an elytra that lasts it with 20 seconds left over, and open sky for the climb. What the owner keeps back is not used, nor are rockets with stars in
  them, which hurt. Why a body with wings walks is logged once for each reason (`flight_not_taken`).
- **The way.** It goes as low as clears the ground ahead, and lights the next rocket when the glide would not. It lands as near the goal as
  it can, and the rest is walked: level ground counts as it is, a slope or a wood 6 blocks worse, water 24. Where trees or hills wall in the nearest place it
  tries seven others, from higher up after a while, and comes down anywhere after 45 seconds. Ground that is not loaded is never flown into: the body turns back.
- **Stopping.** A stop or a new order ends the walk at once, and the body lands before it does anything else. In the air it leaves mobs, hunger and
  urgent stops alone (`Body.aloft`), in a leap as in a flight; the guard and the agenda take it on landing. A walk sent more than 48
  blocks from where it flies comes down and sets out again.
- **Failing.** Two flights in one walk that brought it nowhere, and it walks the rest.
- **What does not help.** A wind charge under a low glide carries a body 41 blocks where none does 33 and a rocket 88; behind a rocket it adds 4 to 124. Turning 45
  degrees and strafing gains 2% at a sprint on foot and nothing in a glide ([MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md)). So flights use rockets alone.

## Riding

A body with a Riptide trident is thrown along the water its route goes over. `Riding` (nav) picks the stretch, `TideMotor` (route unit) throws,
in the mod and in the simulator alike.

- **When.** Wherever a walk comes to open water in a straight line that is longer than a throw (10, 15 and 21 blocks from rest for level I, II and III):
  at the start of a route, on it, and after the last ride. A trident with 20 uses or fewer left, or one the owner keeps back, is not used.
  The planner prices the surface like a sprint on land then, so a river is as good as the road beside it.
- **The way.** It draws as it glides and lets go when it points down the stretch, over and over. Bends and the last blocks are swum. Nobody is
  run through: with a player, a pet or a mob in the way it waits, and after two seconds swims.
- **How fast.** 165 blocks of sea: 3.2, 3.7 and 3.8 times as fast as the swim with level I, II and III (`scripts/check-ride.py`).

**A long swim** is a sprint-swim with the head out: the body dives to begin it and comes up again, for under water it is out of breath after 45 blocks.

## Goals past the loaded ground

Such a walk is planned to the loaded edge and on from there. The estimate has the price of the unloaded rest in it, so the search heads for the edge:
without it, it went through nearly all the loaded ground first (6,841 nodes for 144 blocks of open sea, 162 now).

## Danger from mobs

A walk goes round the mobs its reflex would back away from (creepers, wardens, ravagers, guardians): each step within that distance of one costs 20 ticks, as seen when the walk is planned. The others cost nothing, for the body fights them where it meets them. What comes nearer on the way is met by the retreat reflex and by combat, when the body can see it: a mob behind a wall is walked past. A mob the walk's own fight finds no way to hit (behind bars, say) is left be for 5 seconds, or until the body is hurt, and the walk goes on. Darkness is not priced either.

## Not built yet

- The End and its portals.
- One leap flowing into the next: [marcmontecalvo/mcb#118](https://github.com/marcmontecalvo/mcb/issues/118).
- Teleport edges such as Waystones, and a chunk-level check that a far goal is reachable.
- Open movement faults: [#90](https://github.com/marcmontecalvo/mcb/issues/90). The follow course on a real server: [#81](https://github.com/marcmontecalvo/mcb/issues/81).
