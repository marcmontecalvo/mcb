# nav API (`com.vulpine.mcb.core.nav`)

One body's walk inside the server tick. Status per type: `done` or `stub`.

## Driving it (callers: Body.goTo, jobs, the bridge `goto` op)
- `Navigator(String bodyId, NavPorts ports)`; `tick(long tick)` once per server tick, BEFORE the motors tick; `onChange(Cell, old, new)` (it is a `WorldChanges`) for every block change near the body (door/gate open swings are ignored). `done`
- `GoToAction goTo(Goal, WalkRules)` (base `Goal.StandOn` / `Goal.Near` / `Goal.Reach` / `Goal.ReachAny`; `goTo(Goal)` = `WalkRules.OPEN`); a running walk ends `cancelled`. `cancel()`, `busy()`, `rules()` (the running walk's, `OPEN` when idle: the live motors keep the same doors shut). `done`
- `Goal.Near(centre, radius, height)`: one plan to the whole region (`RoutePlanner.withRegion`), arrival is `Near.contains(feet cell)`; the outcome's spot is the cell it ended in, null when it did not arrive. `done`
- One plan over every stand (`Ends`): each plan asks for all the goal's stands on the world as it is (StandOn: its cells; Reach / ReachAny: `Spots.stands` under the walk's own cut rule, so also those it can dig out) and runs one `RoutePlanner.withGoals` search over them. The targets themselves, and the footholds the walk placed, are never cut. `done`
- A stand that does not work (arrived, centred once, the arrival check still says no; or the centring failed) is dropped and the walk plans over the rest; none left is `unreachable`. A block change within a block of a dropped stand makes it one again. No stand at all is `no_spot`. `done`
- Claims (Reach / ReachAny): the stand the route ends on is claimed each tick, released when the walk turns to another or fails, and left to expire on arrival. A stand another body claimed costs `Ends.CLAIMED_COST` (200 ticks) more, however far it is; occupied cells are never offered. A stand claimed while the plan searched is planned again with its price. `done`
- Partial routes (`Progress`): a search out of nodes is followed to the place with the least estimate left (`RoutePlanner.partial()`), then planned again. Only a route that ends `Progress.GAIN` (17.8 ticks, the planner's own five blocks) below the least estimate at any place a plan started or a partial route ended is taken. So each one walked lowers the bar by the gain or more and it is never below 0: finitely many, and no swinging between two places. Two bars: terrain-priced estimates and line-only ones (`Partial.byLine`) are not compared. No such route, or an exhausted search: `unreachable`. `done`
- `WalkRules` (base) is only what the caller RESTRICTS, and it belongs to one walk: protected cells, costly cells, doors kept shut, reserved items, no fall damage; `WalkRules.OPEN` = nothing restricted. Everything else is on: the walk breaks the natural-terrain set, places what the body carries (minus `reserved`, never containers/stations/ores/TNT/shulkers/gravity blocks), pillars, bridges, jumps, swims, climbs, opens doors, and takes drops its health allows (`FallDamage.HEALTH_FLOOR`). Abilities (package-private `Abilities`) are derived each plan from the block table and the inventory, never passed in. `done`
- Health: the planner scans landings to `RoutePlanner.LANDING_MAX` and `withFalls(condition.fall(), noFallDamage)` refuses by health. A dead end whose `healthShortfall() > 0` enters phase HEAL: wait until hit points reach the refusal's need (eating through `Meals` when food < 20), then replan. Food < 18 and nothing to eat: `unreachable` with motorReason `too_hurt_to_drop`; a need above full health: motorReason `drop_too_deep`. Both stall clocks are held during HEAL; `walk_healing {health, needed, food, eating}` on entry and every 100 ticks. The motor's `route_drop_hurts` is a plain replan (the edge is not excluded). `done`
- A walk does not plan from the air (not on ground, not in water, not on a climbable): it waits for the landing with the clocks running. `done`
- Reach goals already satisfied are DONE, not `no_spot`: break target is air/fluid (ReachAny: all of them), or place cell already holds the state (read from the live cell). `no_spot` detail carries the reach unit's `Spots.refusals` (`refusals=no_line_of_sight=27 out_of_reach=40`). `done`
- `GoToAction implements Action`: `reason()` one of `unreachable`, `no_spot`, `no_progress`, `stuck`, `cancelled`, `refused`; `detail()` one log line; `outcome()` -> `NavOutcome(reason, end Pose, spot, ticks, plans, replans, lastPlan, motorReason, boxedIn, placed, broken{cell->prior state}, damage, noSpotWhy, targets)` (`spot` = the stand arrived on, else the last one a route ended on; `damage` = hit points lost during the walk; `targets` = the goal's targets that can be worked from where a Reach / ReachAny walk arrived). `done`

## Ports the LIVE side implements (mcb-body), all `done`
`NavPorts(MotorPort motor, BodySense body, NavTerrain terrain, EntityView entities, PlanBudget budget, ClaimTable claims, NavEvents events, Meals meals)`; `Meals { boolean hasFood(); Action eat(); }` (the body's own eat action; one at a time)
- `MotorPort` (one order at a time; a start replaces the running order; motors tick after the navigator):
  - `String startRoute(RouteOrder)`: build `RouteMotor(id, points, Policy(diagonals, sprint, shapes, maxDrop, swim, climb), centerOnly, arrivalRadius)`; open doors on the way except `keepShut`. Return "" or the constructor's `IllegalArgumentException` message.
  - `String startStep(StepOrder)`: `StepMotor` from the order (the JSON fields map 1:1: plan source/target/kind/breaks/places/scaffold/exit; terrain_policy = `StepRules` with `material_allowlist` = materials, `interaction_tick_limit` = tickLimit; tools). "" or refusal code.
  - `String startGap(GapOrder)`: `GapMotor` (movement_policy max_gap / allow_sprint from `policy`). "" or refusal.
  - `void cancel(String reason)`; `MotorStatus status()`: `(kind NONE|ROUTE|STEP|GAP, id, state IDLE|FOLLOWING|DONE|EDITS_READY|NEEDS_REPLAN, reason, nextIndex, placed, broken)`. After a step, `placed` / `broken` are the cells it edited. The reflex is NOT the motor's job any more (the navigator retreats through `startRoute`).
- `BodySense`: `Pose pose()` (base), `Condition condition()` = `(vx, vz, inWater, eyeInWater, air, maxAir, Vitals vitals (base: health, max health, food, saturation), FallDamage.Body fall)`, `Inventory inventory()` (36 slots).
- `NavTerrain`: `WorldView world()` (live canonical states, null = unloaded), `BlockShapes shapes()` (the reach port mcb-body implements once for reach and nav), `BlockTable blocks()` (the KnowledgeDump pack). Nav reads the planner's facts through `ReachWorld.routeFacts` over these, and presents openable doors / gates (not iron) as open passages unless in `WalkRules.keepShut`; the motor opens them on the way. `NavFacts.reader(terrain, keepShut)` is that same fact reader (plus `replaceable` from the block table) for the live motors, so the motor and the planner judge the same cells.
- `EntityView.near(x, y, z, radius)` -> `Entity(uuid, type, x, y, z, width, height, bodyId|null, player, named)`, the asking body excluded.
- `PlanBudget.sliceDeadlineNanos()`: `System.nanoTime() + 10_000_000` per body per tick. A walk holds one plan at a time, advanced once per tick with this deadline.
- `NavEvents.event(name, fields)`: append to the body event log.
- `ClaimTable`: the shared base table (`ClaimKey.stand(cell)` of other bodies = planner cost).

## Value types (`done`)
`Spot(int x, double y, int z)` standing point (y = floor height, fractional on slabs) with `cell()`, `Spot.of(Cell)`;
`MovePolicy(diagonals, sprint, shapes, maxDrop 0..LANDING_MAX (20; landing-scan depth only), maxGap 0..2, swim, climb)`;
`RouteOrder(id, points 2..32, policy, centerOnly, arrivalRadius, keepShut)`;
`StepOrder(id, source, target, kind, breaks, places, scaffold, exit|null, StepRules, tools)`;
`StepRules(allowBreak, allowPlace, allowBridge, allowPillar, breakBudget, placeBudget, reserveBlocks, maxSupportStack, tickLimit, materials, protectedBlocks, protectedCells)`;
`GapOrder(id, source, target, policy)`.

## Events emitted
`plan_accepted {plan_id, start, goal, stands, node_limit, edits, place_supply, excluded}` (`goal` = the nearest of `stands` stands; a Near goal's centre), `plan_finished {plan_id, status, expanded, length}`, `partial_route {plan_id, from, left, by_line, length}` (an incomplete search's route is followed: the estimate at its start and end),
`native_route_finished {route_id, state, reason}`, `native_step_confirmed` / `native_step_failed {step_id, reason}`,
`native_gap_finished {gap_id, state, reason}`, `route_edge_unfollowable {from, to}` (a planner edge no motor walks: never in a healthy run), `reflex_retreat {route_id, points}`, `walk_healing {health, needed, food, eating}`, `walk_finished {ok, why, detail}` (not `goto_done`: that is mcb-body's goto op reply, and a walk may serve a job). `done`

Route edges: a straight drop of more than one block in one column is the planner's let-go off a ladder or vine's bottom rung. `RouteFeed` passes it to the motor, and `RouteMotor` follows it (no jump, centred) under the policy's `maxDrop` / water landing rule; the motor refuses it with `route_drop_not_off_climbable` when the source is no longer climbable, which `Following` counts as a blame on the edge.

MotorStatus contract the live side must keep: `id` = the running order's id (a mismatch fails the walk `refused` / `motor_lost_order`); for routes `nextIndex` = RouteMotor's index (1-based, the point it heads for; the failing edge is points[nextIndex-1..nextIndex]).
