# route API (package `com.vulpine.mcb.body`, moved from mcb-body)

Pure route search and following. Everything not listed here stays package-private (mcb-body,
same package, still sees all of it). Public for `nav` and `reach`; all `done`.

## RouteGeometry (the one notion of "standable": motor, planner start, reach spots)
- `public final class RouteGeometry implements RouteMotor.Geometry`
- `public interface Reader { Map<String,Object> cell(int x, int y, int z); }`: sensor facts
  (`block`, `fluid`, `collision_boxes` [[x0,y0,z0,x1,y1,z1],...], `properties`), null = unknown.
- `public RouteGeometry(Reader)`: caches every cell it reads; one per decision, never across ticks.
- `public boolean clear(double x, double z, double bottom, double top)`: the 0.6-wide body column.
- The `RouteMotor.Geometry` methods (public): `standable(Point)`, `safe`, `safeDiagonal`,
  `cornerSprintOk`, `swimSurface`, `submergedStance`, `deepWater`, `waterLanding`, `climbable`,
  `scaffolding`, `scaffoldTop`, `swimSafe`, `diveSafe`, `openAbove`, `surfaceStep`.
- Swimming/diving queries (public): `eyeUnderwater(x, y, z)`, `airEscapeTicks(x, y, z)`,
  `surfacePath(px, feetY, pz)` (`standable` itself stays dry/shallow-bottom only).

- `public double fallDamage(Point source, Point target, FallDamage.Body body)` (also a `Geometry` default): hit
  points a fall costs in the target's column. Fall distance is capped by any fall-resetting cell (climbable, cobweb,
  berry bush, bubble column, water) at that cell's top; the landing block is cell floor(y - .2); water landing = 0.
  The planner and the motor both call this, so they agree.

## FallDamage (done; vanilla 26.3 maths)
- `Body(health, absorption, safeFall, multiplier, protection, resistance, slowFalling)`, `Body.HEALTHY`,
  `damage(fall, landingBlock|null, body)`, `leaves(body, hp)` (keeps `HEALTH_FLOOR` = 6), `deepestDrop(body, harmless, cap)`.

## Breath (done; vanilla oxygen budgeting)
- `MAX_AIR=300`, `RESERVE_AIR=40`, `EMERGENCY_RESERVE=35`, `ACTION_AIR=20`, `REFILL_PER_TICK=4`,
  `DESCENT_TICKS_PER_BLOCK=6.0`, `ASCENT_TICKS_PER_BLOCK=8.0`, `SWIM_TICKS_PER_BLOCK=10.5`.
- `Body(air, maxAir, oxygenBonus, waterBreathing, waterBreathingTicks)`, `Body.FULL`,
  `Body.from(air, maxAir, oxygenBonus, Vitals)`, `withAir(value)`, `atFullAir()`,
  `breathesUnderwater()`, `airCost(submergedTicks)`.
- `leaves(body, submergedTicks)`, `shortfall(body, submergedTicks)`, `possibleAtFull(body, submergedTicks)`,
  `mustSurface(body, ascentTicks)`.

## RouteMotor (types only; the motor itself is built by mcb-body)
- `public final class RouteMotor`; `public record Point(double x, double y, double z)`;
  `public record Pose(x, y, z, vx, vz, yaw, grounded, food, inWater)`; `public interface Geometry`.
- Depth- and gear-aware `RouteMotor.drowning(boolean headUnder, Breath.Body breath, double ascentTicks)` delegates
  to `Breath.mustSurface` (keeping `drowning(boolean headUnder, int air, int maxAir)` as a compatibility overload).
  3D `dive` edges center over a shaft before sneaking down, trim vertically with a neutral mid-band, and omit sprint.
- Motor `tick(pose, geometry, FallDamage.Body)` (package-private; the 2-arg form is a healthy body, for tests). A drop
  edge deeper than `policy.maxDrop` still needs a water landing (`route_drop_requires_water`); any other drop whose
  `geometry.fallDamage` would not `leaves` the body stops `route_drop_hurts`, only while grounded on the source.
  `HURT_DROP_MAX` is now `RoutePlanner.LANDING_MAX` (20).

## StepShape (done)
- `public static String refusal(kind, int[] source, int[] target, breaks, places, scaffold)`: "" or the step motor's
  geometric refusal code (`native_downward_plan`, `_descend_plan`, `_pillar_plan`, `_scaffold_drop_plan`,
  `_step_shape`, `_step_protected_or_bounds`, `_step_requires_edits`). Policy (allow_*, budgets, stack, materials) stays
  in the motor. One change from before: a downward may fall 1 to `1 + LANDING_MAX` blocks (break only source.below).
  The planner offers no edit with a refusal.

## RoutePlanner
- `public final class RoutePlanner`
- `public record Node(int x, double y, int z)`; `public record Result(String status, List<Node> route,
  int expanded, double cost, List<Edit> steps)`, status `searching|reached|segment|incomplete|unreachable`;
  `public record Edit(Node source, Node target, List<int[]> breaks, List<int[]> places, String kind,
  List<int[]> scaffold)`.
- `public RoutePlanner(Reader, Node start, Node goal, double radius, int maxDrop, boolean sprint, double unknownPenalty)`;
  `maxDrop` is now only how far below a stance landings are searched (pass `FallDamage.deepestDrop(body, harmless,
  LANDING_MAX)`, or `LANDING_MAX` to also see soft landings and get a shortfall); health decides which drops are taken.
- `withFalls(FallDamage.Body, boolean harmless)`: drops are priced by damage (40 ticks per hit point), summed along the
  route, and refused when the sum would leave under `HEALTH_FLOOR`; harmless offers no drop that hurts. Default: a
  healthy body, not harmless. `healthShortfall()`: fewest extra hit points that would let a refused drop through (0 if
  none). A final route whose falls add up too far (stale after a node reopened) is cut and returns "incomplete".
- `withBreath(Breath.Body)`: budgets 3D underwater moves against oxygen supply, Respiration `OXYGEN_BONUS`, and
  breathing effects (`water_breathing`, `conduit_power`, `breath_of_the_nautilus`) using a 2-slot Pareto frontier
  per cell; `airShortfall()` reports extra air needed before a dive fits inside `RESERVE_AIR`, and `diveTooDeep()` flags
  dives exceeding `maxAir`. `partial()` endpoints are restricted to breathable cells.
- `withRegion(int height)`: the goal is any stance whose feet cell is within the radius of the goal cell (straight
  line) and at most `height` levels above or below it; the goal cell need not be a stance (nav's `Goal.Near`).
- `withGoals(Map<Node, Double>)`: ends on the cheapest of many feet cells, each with extra ticks for ending there (the
  constructor's goal is then ignored; no reach goal or region; needs the tick costs and the Baritone search). The
  estimate is the least over the goals, the dig field starts from all of them. A goal that can be no stance is left
  out; none left is `unreachable` with 0 expanded.
- `Partial partial()`: after an `incomplete` search, the route to the node with the least estimate left, else null.
  `Partial(Result result, double from, double left, Node toward, boolean byLine)`: the estimate at the start and at the
  route's end, the goal it is to; byLine = more terrain between than the dig field prices, so it is the line's alone
  (never compare the two kinds). `PARTIAL_GAIN`: the least a partial route must bring to be worth walking.
- `CutRule(Reader, EditPolicy).allows(x, y, z)`: may a step of a walk under this policy dig this cell. One rule for the
  planner and for the reach unit's stands to dig out.
- builders: `withMoves(swim, extra)`, `withClimb`, `withSurvival(hazard, mobCoefficient, mobRadius, threats)`,
  `withPolicy(ticks, baritoneSearch, baritoneDiagonal, diagonals, shapes, heuristicWeight)`, `withGaps(maxGap)` (up to `Leap.GAP_MAX` = 3),
  `withLeaps(windCharges, waterBucket)` (edges off the ground, below; each launch takes a charge),
  `withHistory(favored, excluded edges [source,target])`, `withEdits(EditPolicy)`,
  `withStanceCosts(Map<Long,Double>)` (new: extra ticks for standing in a cell, key = `key(x, floor(y), z)`;
  other bodies and their claimed stands are costs, not walls).
- `public Result advance(int nodeLimit, long deadlineNanos)` (resumable; "searching" = call again);
  `public int expanded()`; `public static long key(int x, int y, int z)`.
- `public record EditPolicy(stepEdits, breakCosts, fallCosts, allowPlace, allowBridge, allowPillar, maxStack,
  breakBudget, placeBudget, placeSupply, Set<Long> protectedCells, protectedBlocks, material, materials,
  Map<Long,Double> extraCosts, scaffoldSupply, Kept others)`; without `others` nothing is kept but `protectedCells`. `others` is asked when the search
  gets to a cell: no edit cuts it, builds in it, or loosens a falling block that rests in it.

## Leap, LeapMotor
- `enum Leap { GAP, WIND, CLUTCH }`: the edges that leave the ground, and what the ground must be for them (`winds`, `clutches`; the planner and the
  motor ask the same). `Result.leaps()` lists the route's as `Leaped(source, target, kind)`. `launch(rise)` is the gentlest `WindLift.Method` onto a ledge.
- `LeapMotor(id, kind, source, target, sprint, maxGap)`, `tick(Body, Reader, Hands) -> Input(forward, turn, tilt, jump, sprint)`. `Hands` uses an item
  at once, along the look. `committed()`: the body has left the ground, or its water is still out; `stop` then ends the order, and `driving()` stays
  true until it has landed. Status: `leap_id`, `kind`, `state`, `reason`, `phase`, `detail` (`committed`).

## TideMotor
- `TideMotor(id, way, level)`, `tick(Body, RouteGeometry, Hands) -> Input(forward, turn, tilt, jump)`: rides a Riptide trident along open water, the cells
  `way` over it. `Hands` draw, let go of and lower the trident and say whether anybody is in the way. `opens(geometry, way, from, level)`: whether there is
  room for a throw. Ends `done` where there is no more, with the body slow and in the water.
- `RoutePlanner.withTide(boolean)`: the surface costs what a sprint does.

## FlightPlanner, GlideMotor
- `FlightPlanner.choose(x, y, z, goal, Wings(uses, rockets), Skyline) -> Choice(rockets, ticks, why)`: whether a body standing there flies to a far
  place; `fly()` when `why` is empty, else near, no_elytra, elytra_worn_out, few_rockets, dearer or no_sky.
- `Skyline.top(x, z)`: the y over the highest block or fluid of a column, `UNKNOWN` where nothing is loaded.
- `GlideMotor(id, goal, rockets)`, `tick(Body, Skyline, Reader, Hands) -> Input(turn, tilt, jump)`: takes off, climbs over what is in the way, glides and
  lands on ground near the goal. `Hands` puts the elytra on and off and lights a rocket. `stop` ends the order at once; `driving()` stays true until the
  body is down, and `committed()` says so. Status: `flight_id`, `state`, `reason`, `phase`, `rockets`, `ticks`, `landing`, `detail`.
- `Glide` is the game's gliding step, which the simulator's `Gliding` runs too; `GlidePath` rolls it over a `Skyline`; `Descent` chooses the way down;
  `LandingSites` says where a body may come down (dry whole blocks under open sky, nothing that hurts, nothing unknown).

## FightSwim
- `static boolean floats(RouteGeometry, RouteMotor.Pose)`: in water over its head, where a fighting body holds jump.
- `static RouteMotor.Point next(RouteGeometry, Pose, int dx, int dz)`: the stance one cell on for a floating body (open
  water, or a bank level with the water's top cell), else null. Shared by the live fight and `SimFight`.

## RouteReflex
- `public final class RouteReflex`; `public static boolean close(String type, double distance)`: a hostile of this type
  (base `Hostiles`) is near enough to retreat from (a creeper from farther away);
  `public static List<RouteMotor.Point> retreat(RouteMotor.Pose, List<Map<String,Object>> entities, RouteMotor.Geometry)`
  (entities: `type`, `position` [x,y,z]; empty = no retreat).

## Doors, powder snow, wind charges
- `SwitchedDoor`: an iron door that a switch opens reads as open, for a body that comes from where it gets at the switch; the planner asks it. `hatch`: the same for an iron trapdoor over a ladder.
- `HandOpened.rung`: the cell of a trapdoor over a ladder, a rung to climb through and a floor to cross.
- `HandOpened`: which doors, gates and trapdoors a hand opens (wood and copper, not iron), and when one that was opened
  is behind the body.
- `PowderSnowFloor.of(Reader, leatherBoots[, inside])`: the planner's view of powder snow; leather boots stand on it.
- `WindLift`: how high a wind charge launch lifts a body, by method, with its cooldown. The numbers are measured
  (`knowledge/measured/wind_lift-26.4.1.json`).

Not public (no core caller): `TerrainPlanner`,
`RouteMotor`'s constructor and tick, `RoutePlanner.search` / `withInteraction` / `withAvoidStances`.
