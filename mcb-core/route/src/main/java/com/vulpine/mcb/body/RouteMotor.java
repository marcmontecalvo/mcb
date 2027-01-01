package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Per-tick route execution. No planner, world edits, networking or lab dependency. */
public final class RouteMotor {
    /** Deepest landing a route may plan. Whether a fall is taken is decided by health (FallDamage), not by this cap.
     *  The name stays for mcb-body's request validation. */
    static final int HURT_DROP_MAX = RoutePlanner.LANDING_MAX;
    // Reference: Baritone v1.20.0 ActionCosts WALK_ONE_BLOCK_COST / SPRINT_ONE_BLOCK_COST.
    // Values are vanilla movement rates, independently used here for motion prediction.
    static final double WALK_BLOCKS_PER_TICK = 4.317 / 20;
    static final double SPRINT_BLOCKS_PER_TICK = 5.612 / 20;
    /** Off-centre limit while climbing up a column: half the cell (.5) less half the body (.3), less a margin. */
    static final double CLIMB_CENTRE = .15;
    public record Point(double x, double y, double z) {
        double distance(Pose p) { return Math.hypot(x + .5 - p.x, z + .5 - p.z); }
    }
    /** inWater is isInWater(); the 8-argument form (land only) keeps older callers valid. */
    public record Pose(double x, double y, double z, double vx, double vz, double yaw,
                boolean grounded, int food, boolean inWater) {
        Pose(double x, double y, double z, double vx, double vz, double yaw, boolean grounded, int food) {
            this(x, y, z, vx, vz, yaw, grounded, food, false);
        }
    }
    /** swim: water-surface stances and water-landing drops; climb: ladder/vine edges. */
    public record Policy(boolean diagonals, boolean sprint, boolean shapes, int maxDrop, boolean swim, boolean climb) {
        Policy(boolean diagonals, boolean sprint, boolean shapes, int maxDrop) {
            this(diagonals, sprint, shapes, maxDrop, false, false);
        }
    }
    /** What the body holds for one tick; yaw is the turn to make, in degrees. */
    public record Input(double forward, double yaw, boolean jump, boolean sprint, boolean sneak) {
        Input(double forward, double yaw, boolean jump, boolean sprint) { this(forward, yaw, jump, sprint, false); }
        public static final Input STOP = new Input(0, 0, false, false);
    }
    public interface Geometry {
        boolean standable(Point point);
        boolean safe(Pose pose, Point target, double originY, double distance, boolean jumping, int maxDrop);
        // Optional capabilities; the default is "unknown, so no".
        /** Level diagonal sweep (two supported corners suffice); default is the strict rule. */
        default boolean safeDiagonal(Pose pose, Point target, double originY, double distance, boolean jumping, int maxDrop) {
            return safe(pose, target, originY, distance, jumping, maxDrop);
        }
        /** Both side columns of a diagonal have known support within maxDrop. */
        default boolean cornerSprintOk(Point source, Point target, int maxDrop) { return false; }
        default boolean swimSurface(Point point) { return false; }
        /** Top of the water column over the pose (the y of its surface), or NaN when it is not in known water. */
        default double waterTop(Pose pose) { return Double.NaN; }
        /** Floor of the water column under the pose (the y its feet rest on), or NaN when it is not in known water. */
        default double waterBed(Pose pose) { return Double.NaN; }
        default boolean deepWater(Pose pose) { return false; }
        default boolean waterLanding(Point point) { return false; }
        default boolean climbable(Point point) { return false; }
        /** The body cell is scaffolding (it senses as a plate and posts, but a body inside it is not blocked). */
        default boolean scaffolding(Point point) { return false; }
        /** Nothing solid is where a body at the point would be; unknown is not open. */
        default boolean open(Point point) { return false; }
        /** The floor a body could stand on in the cell, at its bottom or partway up; NaN when there is none. */
        default double floorIn(int x, int y, int z) { return standable(new Point(x, y, z)) ? y : Double.NaN; }
        /** The body cell is scaffolding with its bottom plate (state {@code bottom=true}); false when the world gave no state. */
        default boolean scaffoldPlate(Point point) { return false; }
        /** The stance stands on a scaffolding top: only a body already above it rests there, so getting up is a jump. */
        default boolean scaffoldTop(Point point) { return false; }
        default boolean swimSafe(Pose pose, Point target, double originY, double distance, boolean jumping) { return false; }
        /** Feet are inside non-hazard swimmable water with collision-free room at feet and head. */
        default boolean submergedStance(Point point) { return false; }
        /**
         * Water at the feet, a floor under them and air at the head: the body stands and walks, as a player wades (Python
         * water_movement.py, "wading is not floating"). Such a stance is submerged but never swum in 3D.
         */
        default boolean wading(Point point) { return false; }
        /** Underwater swept hitbox check along the segment toward {@code target}. */
        default boolean diveSafe(Pose pose, Point target, double originY, double distance) { return swimSafe(pose, target, originY, distance, true); }
        /** Known water or air from the head cell up to the target's cell: the body can rise to the stance here. */
        default boolean openAbove(Pose pose, Point target) { return true; }
        /** First cell of the nearest swimmable way from the head cell to air, or null. */
        default int[] surfaceStep(double px, int y, double pz) { return null; }
        /**
         * Hit points a fall from source to target costs the body. The planner and the motor both ask this one method
         * so they always agree; the default knows only the distance (a plain landing, no fall reset).
         */
        default double fallDamage(Point source, Point target, FallDamage.Body body) {
            return FallDamage.damage(source.y() - target.y(), null, body);
        }
    }
    /**
     * Pitch delta that levels the view (at most 45 degrees a tick). Swimming moves along
     * the look vector: a pitch left at 84 degrees down by an edit drove the body onto a
     * lake bed under held jump (cohort 21 R5 rep 2).
     */
    public static double levelPitch(double xRot) { return Math.max(-45, Math.min(45, -xRot)); }
    /** Still water breaks any fall; the cap only bounds a malformed route. */
    static final int MAX_WATER_DROP = 24;
    /** About two ~29-tick bobs with no horizontal progress. */
    private static final int SWIM_STALL_TICKS = 70;
    /** Blocks of swimming still ahead before a body dives to sprint-swim instead of wading on the surface. */
    /** The last dive tick sprint-swam under the route's stance depth. */
    private boolean divedFast;
    /** The body is in the swimming pose, as far as its speed tells, and how sure of that the last ticks make it. */
    private boolean swims;
    private int sprinted;
    private double swamAt = Double.NaN;
    /** Ticks of sprint under water until the body counts as swimming, and the speed no other move in water has. */
    private static final int SWIM_BEGINS = 5;
    private static final double SWIM_SPEED = .12;
    /** Ticks' worth of its rise that a swimming body goes on up after jump is let go. */
    private static final double RISES_ON = 5;
    /** The eyes of a swimming body over its feet, and how far they are held out of the water. */
    private static final double SWIM_EYE = .4, HEAD_OUT = .1;
    private static final double DIVE_SPRINT_MIN = 1.5;
    private static final double EYE_HEIGHT = 1.62;

    private final String id;
    private final List<Point> route;
    private final Policy policy;
    private int index = 1, ticks, stepTicks, stalled, recentredAt = -1, bentAt = -1;
    private boolean recentring;
    private Point bend;      // edging waypoint (centre = x+.5), null when not bending
    private int bendIndex = -1;
    private double lastX = Double.NaN, lastZ, lastY;
    /** Closest approach (horizontal + vertical) to the current target; see the walk stall rule. */
    private double best = Double.POSITIVE_INFINITY;
    private String state = "following", reason = "";
    /** Where a swept stop gave up (see {@link #unswept}); empty for every other end. For the log only. */
    private String detail = "";
    private final boolean centerOnly;
    private final double arrivalRadius;
    /** Where the other players near the body stand (x, y, z), as of this tick. */
    private List<double[]> others = List.of();
    private int waited, waitedAt = -1;
    /** Ticks it waits for somebody on a narrow spot ahead before it looks for another way. */
    private static final int WAIT = 60;
    /** The reason when he is still there: nothing is wrong with the way. */
    public static final String BODY_AHEAD = "route_body_ahead";
    /** How near on the level, and over or under it, somebody is close enough to be shoved by the next steps. */
    private static final double SHOVE = 1.4, SHOVE_HEIGHT = 3;

    RouteMotor(String id, List<Point> route, Policy policy) {
        this(id, route, policy, false, .2);
    }
    public RouteMotor(String id, List<Point> route, Policy policy, boolean centerOnly, double arrivalRadius) {
        if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,80}")) throw new IllegalArgumentException("route_id");
        if (route == null || route.size() < 2 || route.size() > 32) throw new IllegalArgumentException("route_length");
        if (policy.maxDrop < 0 || policy.maxDrop > HURT_DROP_MAX) throw new IllegalArgumentException("route_drop_policy");
        if (!Double.isFinite(arrivalRadius) || arrivalRadius < 0 || arrivalRadius > .2
                || (centerOnly && (route.size() != 2 || !route.get(0).equals(route.get(1)))))
            throw new IllegalArgumentException("route_center_policy");
        for (int i = 0; i < route.size(); i++) {
            var p = route.get(i);
            if (!Double.isFinite(p.x) || !Double.isFinite(p.y) || !Double.isFinite(p.z)
                    || Math.abs(p.x) > 30_000_000 || Math.abs(p.z) > 30_000_000
                    || p.x != Math.rint(p.x) || p.z != Math.rint(p.z)
                    || p.y < -2048 || p.y > 2048
                    // With shapes, any sensed floor height is a stance, as in RoutePlanner.cellHeights: a closed
                    // trapdoor tops at 3/16, carpet 1/16, a lily pad 3/32. geometry.standable checks the real
                    // support every tick. The old half-block lattice refused a trapdoor route 35 times and
                    // trapped the bot in a bedroom (house-large run 20261119T133618892664Z).
                    || (!policy.shapes && p.y != Math.rint(p.y))) throw new IllegalArgumentException("route_point");
            if (i == 0) continue;
            var previous = route.get(i - 1);
            double dx = Math.abs(p.x - previous.x), dz = Math.abs(p.z - previous.z), dy = p.y - previous.y;
            // A straight drop of several blocks is RoutePlanner.letGo: let go of a ladder or vine's bottom
            // rung and fall to the stance (or water) below. Refusing it here made the navigator exclude the
            // planner's only way down and fail unreachable (route_edge_unfollowable); tick checks that the
            // source really is climbable and that the landing is within maxDrop or water.
            boolean letGo = dx + dz == 0 && policy.climb && dy < -1;
            // Up in the same column by less than a block is RoutePlanner.rail: from between two rods onto one of them.
            boolean vertical = letGo || (dx + dz == 0 && ((policy.climb && (Math.abs(dy) == 1 || (policy.shapes && dy > 0 && dy < 1))) || (policy.swim && Math.abs(dy) == 1)));
            if (centerOnly && dx == 0 && dz == 0 && dy == 0) continue;
            if (dx > 1 || dz > 1 || (dx + dz == 0 && !vertical) || (dx + dz > 1 && !policy.diagonals)
                    || dy > 1 || ((!vertical || letGo) && -dy > (policy.swim ? MAX_WATER_DROP : policy.maxDrop))) throw new IllegalArgumentException("route_edge_permission");
        }
        this.id = id; this.route = List.copyOf(route); this.policy = policy;
        this.centerOnly = centerOnly; this.arrivalRadius = arrivalRadius;
    }

    static RouteMotor parse(JsonObject request) {
        var fields = request.getAsJsonObject("movement_policy");
        var base = Set.of("allow_diagonals", "allow_sprint", "allow_shapes", "max_drop", "max_gap", "allow_swim");
        boolean hasClimb = fields.keySet().equals(Set.of("allow_diagonals", "allow_sprint", "allow_shapes", "max_drop",
                "max_gap", "allow_swim", "allow_climb"));
        if (!hasClimb && !fields.keySet().equals(base))
            throw new IllegalArgumentException("route_movement_policy_fields");
        int maxDrop = integer(fields, "max_drop");
        // Gaps and edits have separate executors; ordinary routes cannot imply them.
        int maxGap=integer(fields, "max_gap");
        if(maxGap<0 || maxGap>Leap.GAP_MAX)
            throw new IllegalArgumentException("native_route_unsupported_movement_policy");
        var policy = new Policy(bool(fields, "allow_diagonals"), bool(fields, "allow_sprint"), bool(fields, "allow_shapes"), maxDrop,
                bool(fields, "allow_swim"), hasClimb && bool(fields, "allow_climb"));
        var points = new ArrayList<Point>();
        var values = request.getAsJsonArray("route");
        if (values.size() > 32) throw new IllegalArgumentException("route_length");
        for (var value : values) {
            var xyz = value.getAsJsonArray();
            if (xyz.size() != 3) throw new IllegalArgumentException("route_point");
            for (var coordinate : xyz) if (!coordinate.isJsonPrimitive() || !coordinate.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("route_coordinate_type");
            points.add(new Point(xyz.get(0).getAsDouble(), xyz.get(1).getAsDouble(), xyz.get(2).getAsDouble()));
        }
        if(!request.get("route_id").isJsonPrimitive() || !request.getAsJsonPrimitive("route_id").isString())
            throw new IllegalArgumentException("route_id_type");
        boolean centerOnly = request.has("center_only") && bool(request, "center_only");
        double arrivalRadius = request.has("arrival_radius") ? request.get("arrival_radius").getAsDouble() : .2;
        if (!centerOnly && request.has("arrival_radius")) throw new IllegalArgumentException("route_center_policy");
        return new RouteMotor(request.get("route_id").getAsString(), points, policy, centerOnly, arrivalRadius);
    }

    private static boolean bool(JsonObject value, String key) {
        var entry = value.get(key);
        if (entry == null || !entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("route_boolean_" + key);
        return entry.getAsBoolean();
    }
    private static int integer(JsonObject value, String key) {
        var entry = value.get(key);
        if (entry == null || !entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isNumber()
                || !Double.isFinite(entry.getAsDouble()) || entry.getAsDouble() != entry.getAsInt())
            throw new IllegalArgumentException("route_integer_" + key);
        return entry.getAsInt();
    }

    String id() { return id; }
    public boolean active() { return state.equals("following"); }
    public void stop(String why) { state = "needs_replan"; reason = why; detail = ""; }

    /**
     * The swept body does not fit: stop with route_swept_geometry_unknown_or_unsafe and say where. site names the
     * check that refused (walk, bend_hold, bend_leg, dive, swim, recentre); the step is the route edge being followed
     * and pose is the body then. One reason with no place left a pond's 109 stops in one 3-bot run unexplained
     * (house-large run 20261217T233231740225Z): wading, a dry shore and a dive all read the same.
     */
    private Input unswept(String site, Pose pose) {
        stop("route_swept_geometry_unknown_or_unsafe");
        var from = route.get(index - 1); var to = route.get(index);
        detail = String.format(Locale.ROOT, "site=%s step=%d from=%s to=%s at=%.2f,%.2f,%.2f v=%.2f,%.2f grounded=%b wet=%b",
                site, index, point(from), point(to), pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.grounded, pose.inWater);
        return Input.STOP;
    }

    private static String point(Point p) { return number(p.x) + "," + number(p.y) + "," + number(p.z); }

    private static String number(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }
    // A route that ends on a water surface used to drop all input, so the body sank to
    // the bed under its goal before Python read the arrival and then idled there (wading
    // r6 20261112T042556175575Z). The runtime holds jump while this is true.
    private boolean released;
    public void release() { released = true; }
    boolean treading(Pose pose, Geometry geometry) {
        var end = route.get(route.size() - 1);
        return state.equals("done") && !released && policy.swim && (pose.inWater || !pose.grounded)
                && Math.floor(pose.x) == end.x && Math.floor(pose.z) == end.z && geometry.swimSurface(end);
    }
    /** Hold jump with no motor running: always while the head is under water (no route,
     *  cancelled, knocked or fell in), while afloat in water too deep to stand in, or where
     *  a finished route left it afloat. In shallower water the body settles on the bed. */
    public static boolean afloat(RouteMotor last, Pose pose, boolean headUnder, Geometry geometry) {
        return (pose.inWater && (headUnder || (!pose.grounded && geometry.deepWater(pose))))
                || (last != null && last.treading(pose, geometry));
    }
    /** What to hold with no motor running, or null to release: surface while the head is under water, else jump in place. */
    public static Surface treadWay(RouteMotor last, Pose pose, boolean headUnder, double eyeY, RouteGeometry geometry) {
        if (!afloat(last, pose, headUnder, geometry)) return null;
        return headUnder ? surface(pose, eyeY, geometry) : Surface.UP;
    }
    /** An active walk-only route whose body is under water: the way up, held instead of any route progress; else null.
     *  A swim route swims itself, and once the head is out the route carries on. */
    public Input airRecovery(Pose pose, boolean headUnder, double eyeY, RouteGeometry geometry) {
        if (!active() || policy.swim() || !pose.inWater || !headUnder) return null;
        var way = surface(pose, eyeY, geometry);
        return new Input(way.forward(), way.yaw(), way.jump(), false, way.sneak());
    }
    /** Whether the idle tread-water hold may drive the body in this ready state. A body in water is never
     *  on the ground, so its readiness stays "settling" forever; it must still swim up or it drowns. */
    public static boolean mayTread(String readyState, boolean inWater) {
        return "ready".equals(readyState) || ("settling".equals(readyState) && inWater);
    }
    /** Head under water and under a third of the air left: nothing else (a dig, a use) may hold the body down. */
    public static boolean drowning(boolean headUnder, int air, int maxAir) { return headUnder && air * 3 < maxAir; }
    /** Depth- and gear-aware drowning trigger: surfaces early enough to preserve emergency reserve. */
    public static boolean drowning(boolean headUnder, Breath.Body breath, double ascentTicks) {
        return headUnder && Breath.mustSurface(breath, ascentTicks);
    }
    public record Surface(double forward, double yaw, boolean jump, boolean sneak) {
        static final Surface UP = new Surface(0, 0, true, false);
    }
    /** Head under water: jump when the column above is open to air; else face the first
     *  cell of the nearest known way to air and swim to it (jump if level/up, sneak if down).
     *  No known way: jump anyway. */
    public static Surface surface(Pose pose, double eyeY, RouteGeometry geometry) {
        int x = (int) Math.floor(pose.x), y = (int) Math.floor(eyeY), z = (int) Math.floor(pose.z);
        var step = geometry.surfaceStep(pose.x, y, pose.z);
        if (step == null || (step[0] == x && step[2] == z && step[1] > y)) return Surface.UP;
        double yaw = wrap(yawTo(pose, new Point(step[0], step[1], step[2])) - pose.yaw);
        if (step[1] < y) return new Surface(step[0] == x && step[2] == z ? 0 : 1, yaw, false, true);
        if (step[1] == y) {
            // Level step into an air pocket under a roof: the body is 1.8 tall, so a body floating
            // high in its column (feet at 55.7, a 1-block pocket's roof at 57) bumps the roof and
            // never enters, and jumping only presses it harder. Sink first, then walk in without
            // jumping. Run 20261116T125602216319Z drowned oscillating 66 s beside such a pocket.
            boolean roof = !geometry.roomAbove(step[0], y, step[2]);
            if (roof && pose.y + 1.8 > y + 1 + 1e-6) return new Surface(0, yaw, false, true);
            return new Surface(1, yaw, !roof, false);
        }
        return new Surface(1, yaw, true, false);
    }
    public Map<String, Object> status() {
        return Map.of("route_id", id, "state", state, "reason", reason, "next_index", index,
                "length", route.size(), "motor_ticks", ticks, "detail", detail);
    }

    /** Test convenience: a full-health body with no effects. The server always passes the body's real state. */
    Input tick(Pose pose, Geometry geometry) {
        return tick(pose, geometry, FallDamage.Body.HEALTHY);
    }

    public Input tick(Pose pose, Geometry geometry, FallDamage.Body body) {
        if (!active()) return Input.STOP;
        ticks++; stepTicks++;
        boolean swimCenter = policy.swim && pose.inWater && (geometry.submergedStance(route.get(0)) || geometry.swimSurface(route.get(0)));
        if (centerOnly && (swimCenter ? Math.abs(pose.y - route.get(0).y) > .45 : (!pose.grounded || pose.inWater || Math.abs(pose.y - route.get(0).y) > .2))) {
            stop("route_center_not_grounded"); return Input.STOP;
        }
        // Sunk in water under a surface-stance start (the planner lifts a wet start up its
        // water column to the surface, up to 40): not displaced, the swim edge holds jump
        // and rises. Cohort 16 R3 rep 2 stalled 2 blocks under its start, stopped here.
        var start = route.get(0);
        boolean overStart = Math.floor(pose.x) == start.x && Math.floor(pose.z) == start.z;
        boolean underStart = overStart && pose.inWater && pose.y < start.y && start.y - pose.y <= 40 && geometry.swimSurface(start);
        // Bobbed up while the plan was searched, its feet out of the water at the top: it sinks back to the start.
        boolean bobbed = overStart && policy.swim && !pose.grounded && pose.y > start.y && pose.y - start.y <= BOB && underwater(geometry, start);
        if (ticks == 1 && !underStart && !bobbed && (start.distance(pose) > 1.5 || Math.abs(pose.y - start.y) > 1.5)) {
            // Baritone PathExecutor re-syncs to a later path position; a stale start
            // (the body walked or dropped during planning) is not a failure.
            int later = resyncIndex(pose, geometry);
            if (later < 0) { stop("route_start_displaced"); return Input.STOP; }
            index = later; stepTicks = stalled = 0; best = Double.POSITIVE_INFINITY;
        }
        // Momentum can carry the body past a drop's landing column onto the next
        // route point. Accept the point it stands on (Baritone PathExecutor
        // re-syncs to a later path position) instead of walking back.
        // Run 20261029T125842184277Z R4: 12 of 47 step-downs backed up.
        for (int n = Math.min(index + 2, route.size() - 1); n > index; n--) {
            var later = route.get(n);
            if ((pose.grounded || (pose.inWater && (geometry.standable(later) || (policy.swim && geometry.submergedStance(later)))))
                    && Math.abs(pose.y - later.y) <= .2
                    && Math.floor(pose.x) == later.x && Math.floor(pose.z) == later.z) {
                index = n; stepTicks = stalled = 0; best = Double.POSITIVE_INFINITY; break;
            }
        }
        var target = route.get(index);
        // Baritone MovementTraverse/Ascend/Descend advance on destination arrival.
        // Independent rule: entered destination column at its expected supported height.
        while (arrived(pose, geometry, route.get(index - 1), target)) {
            index++; stepTicks = stalled = 0; best = Double.POSITIVE_INFINITY;
            if (index == route.size()) { state = "done"; return Input.STOP; }
            target = route.get(index);
        }
        if (stepTicks > 200) { stop("route_step_deadline"); return Input.STOP; }
        double flat = Math.hypot(pose.x - lastX, pose.z - lastZ);
        double moved = Math.sqrt(flat * flat + Math.pow(pose.y - lastY, 2));
        lastX = pose.x; lastZ = pose.z; lastY = pose.y;
        double distance = target.distance(pose);
        var source = route.get(index - 1);
        if (pose.grounded && !pose.inWater && pose.y < source.y - policy.maxDrop - .25) { stop("route_unexpected_fall"); return Input.STOP; }
        if (!(geometry.standable(target) || (policy.swim && (geometry.swimSurface(target) || geometry.submergedStance(target)))
                || (policy.climb && geometry.climbable(target)))) { stop("route_target_unknown_or_changed"); return Input.STOP; }
        boolean climbEdge = policy.climb && (geometry.climbable(target) || geometry.climbable(source));
        // A wading stance is walked (walk() holds jump against buoyancy, clear() admits water at the feet): only a stance
        // with the head under water dives. Taking wading as a dive refused every bank step (house-large run
        // 20261218T031832897825Z: the dive sweep needs open water from the wading floor up, and the bank is in it).
        boolean diveEdge = !climbEdge && policy.swim && (underwater(geometry, target) || underwater(geometry, source));
        boolean swimEdge = !climbEdge && !diveEdge && policy.swim && (geometry.swimSurface(target) || geometry.swimSurface(source));
        boolean letGo = target.x == source.x && target.z == source.z && source.y - target.y > 1;
        // Only a body hanging on a climbable may let go: anywhere else the column under it is a stance or a
        // floor it cannot sink through.
        if (letGo && !geometry.climbable(source)) { stop("route_drop_not_off_climbable"); return Input.STOP; }
        // Drops beyond maxDrop are legal only into known still water with a known floor; a let-go falls
        // freely from the bottom rung, so it is a drop like any walk-off. So is a sideways step more than a
        // block down into a climbable: only one block is climbed, the rest is fallen.
        if ((!climbEdge || source.y - target.y > 1) && !diveEdge && source.y - target.y > policy.maxDrop
                && !((swimEdge || (letGo && policy.swim)) && geometry.waterLanding(target))) {
            stop("route_drop_requires_water"); return Input.STOP;
        }
        // The planner priced this drop with the health it had then; the body's health now decides. Only before the
        // step-off: once airborne the fall is already happening and stopping cannot help.
        if ((!climbEdge || source.y - target.y > 1) && !diveEdge && source.y - target.y > body.safeFall() && pose.grounded
                && Math.abs(pose.y - source.y) <= .25
                && !FallDamage.leaves(body, geometry.fallDamage(source, target, body))) {
            stop("route_drop_hurts"); return Input.STOP;
        }
        if (shovesSomebody(pose, geometry)) return Input.STOP;
        if (recentring) return recentre(pose, geometry, source);
        if (climbEdge) return climb(pose, geometry, source, target);
        if (diveEdge) return dive(pose, geometry, source, target, moved);
        if (swimEdge) return swim(pose, geometry, source, target, flat);
        // Only brake onto a point the route turns, climbs or ends at. Carrying speed
        // straight through a step-down lands on the next (standable) point.
        var after = index + 1 < route.size() ? route.get(index + 1) : null;
        boolean throughPoint = after != null && (after.y <= target.y || sprintAscentAt(index + 1))
                && after.x - target.x == target.x - source.x && after.z - target.z == target.z - source.z
                && geometry.standable(after);
        // Level diagonal (Baritone MovementDiagonal): the standable endpoints carry the body.
        boolean cut = target.y == source.y && Math.abs(target.x - source.x) == 1 && Math.abs(target.z - source.z) == 1;
        if (bend != null && bendIndex != index) bend = null;
        if (bend != null) {
            // Leave the bend only when both the immediate lookahead and the full straight sweep clear the blocked column.
            double fullDist = target.distance(pose);
            double reachNow = Math.min(fullDist, Math.hypot(pose.vx, pose.vz) * 2 + WALK_BLOCKS_PER_TICK * 2);
            var facing = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, yawTo(pose, target), pose.grounded, pose.food, pose.inWater);
            if (!fits(geometry, true, facing, target, source.y, reachNow, false)
                    || !fits(geometry, true, facing, target, source.y, fullDist, false)) {
                if (bend.distance(pose) < .02) { bend = null; return unswept("bend_hold", pose); }
                return followBend(pose, geometry, source, target);
            }
            bend = null;
            best = Double.POSITIVE_INFINITY; stalled = 0;
        }
        // Preserve momentum on a straight, level segment, but never cut a corner.
        int targetIndex = index;
        if (target.y == source.y) {
            double dx = target.x - source.x, dz = target.z - source.z;
            for (int n = index + 1; n < Math.min(index + 3, route.size()); n++) {
                var farther = route.get(n); var prior = route.get(n - 1);
                if (farther.y != source.y || farther.x - prior.x != dx || farther.z - prior.z != dz) break;
                double heading = yawTo(pose, farther);
                double travel = Math.min(farther.distance(pose), Math.hypot(pose.vx, pose.vz) * 2 + SPRINT_BLOCKS_PER_TICK * 2);
                if (Math.abs(wrap(heading - pose.yaw)) > 8 || !geometry.standable(farther)
                        || !fits(geometry, cut, pose, farther, source.y, travel, false)) break;
                target = farther; targetIndex = n;
            }
        }
        // Instant heading (Baritone LookBehavior sets the exact rotation every tick; native
        // inputs are not bound by the legacy 45 degree rule). Never stop to turn: steer and
        // move in the same tick whenever the swept body on the new heading is safe.
        double turn = target.distance(pose) < .08 && !centerOnly ? 0 : wrap(yawTo(pose, target) - pose.yaw);
        double yaw = turn;
        var origPose = pose;
        if (Math.abs(turn) > 8) {
            var turned = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.yaw + yaw, pose.grounded, pose.food, pose.inWater);
            double reach = Math.min(target.distance(pose), Math.hypot(pose.vx, pose.vz) * 2 + WALK_BLOCKS_PER_TICK * 2);
            if (!fits(geometry, cut, turned, target, source.y, reach, false))
                return new Input(0, yaw, false, false);
            pose = turned;
        }
        // Baritone MovementAscend waits until close to the rise before jumping.
        // Sprint ascents (Baritone PathExecutor.sprintableAscend) jump a stride early so
        // the speed carries onto the step.
        boolean sprintAscent = sprintAscentAt(index);
        double jumpRange = sprintAscent && Math.hypot(pose.vx, pose.vz) > .12 ? 1.7 : 1.2;
        // In shallow water jump must stay held after buoyancy lifts the feet off
        // the bottom. A grounded-only pulse leaves the body bobbing at the bank.
        // A scaffolding top holds only a body already above it, so any rise onto one is a jump: a walk
        // goes into the cell under the plate (storey run 20261122T021157007245Z, slab 69.5 to plate 70).
        // Inside scaffolding a held jump climbs, grounded or not.
        boolean ontoPlate = geometry.scaffoldTop(target) && target.y > pose.y + .05 && (pose.grounded
                || geometry.scaffolding(new Point(Math.floor(pose.x), Math.floor(pose.y), Math.floor(pose.z))));
        boolean jumping = distance <= jumpRange && (pose.inWater
                ? target.y > pose.y + (pose.grounded ? .2 : .001) // a floating body hops out only with jump held
                : ontoPlate || (pose.grounded && target.y > pose.y + .6));
        // Brake only for the route's end or a landing the route turns at; elsewhere arrival
        // (column entry) retargets, as Baritone's PathExecutor does.
        boolean brake = targetIndex == route.size() - 1 || (target.y < source.y && !throughPoint);
        double forward = brake ? Math.min(1, Math.max(.12, target.distance(pose) / .3)) : 1;
        double travel = Math.min(target.distance(pose),
                Math.hypot(pose.vx, pose.vz) * 2 + WALK_BLOCKS_PER_TICK * 2 * forward);
        // Jump headroom only for a real ascent (RoutePlanner.stepClear: rise > .6). A wading
        // hop onto a slab holds jump to beat buoyancy but needs only standing room there.
        boolean headroom = jumping && target.y > pose.y + .6;
        if (!fits(geometry, cut, pose, target, source.y, travel, headroom)) {
            // Baritone MovementDiagonal "edging": steer round a blocked side column.
            if (cut && !jumping && bentAt != index && startBend(pose, geometry, source, target)) return followBend(pose, geometry, source, target);
            // The planner's step is clear from the cell centre; an off-centre body can
            // clip a wall or overhang an edge on the direct line (run
            // 20261029T134955375284Z R4/R5 froze this way). Centre once, then retry.
            if (recentredAt != index && pose.grounded && Math.abs(pose.y - source.y) <= .2
                    && source.distance(pose) > .2) {
                recentredAt = index; recentring = true;
                best = Double.POSITIVE_INFINITY; stalled = 0;
                return recentre(origPose, geometry, source);
            }
            // Airborne (a hop overshot its landing, cohort 21 R4): input barely steers in
            // the air, so coast and let the grounded recentre retry; stepTicks bounds it.
            if (!pose.grounded) return new Input(0, 0, false, false);
            return unswept("walk", origPose);
        }
        // Keep sprinting into a point the route runs straight through (including a
        // step-down) and while airborne; Carpet cancels sprint at once on false.
        double reach = Math.hypot(pose.vx, pose.vz) * 2 + SPRINT_BLOCKS_PER_TICK * 2;
        boolean sprint = !centerOnly && (sprintAscent
                ? policy.sprint && pose.food > 6 && forward == 1 && geometry.safe(pose, target, source.y, reach, true, policy.maxDrop)
                : policy.sprint && pose.food > 6 && !jumping && forward == 1
                && target.y <= pose.y + .1
                && (!cut || geometry.cornerSprintOk(source, route.get(index), policy.maxDrop))
                && fits(geometry, cut, pose, target, source.y, reach, false)
                && cornerClear(geometry, pose, target, targetIndex, reach));
        // Progress is getting closer to the target, not merely moving: a drop column that
        // closed after planning (a roof plank placed under the route, small-house run
        // 20261111T222832963085Z) left the body jittering on top of its landing column
        // for 6.6 s while every tick "moved".
        if (progressStalled(pose, distance, target.y, jumping, geometry.standable(target))) return Input.STOP;
        return new Input(forward, yaw, jumping, sprint);
    }

    /**
     * Sprint through a route point only if the body, carried over it, is still safe on the next
     * segment's heading (corner overshoot). Applies once the point is within one sprint reach.
     */
    private boolean cornerClear(Geometry geometry, Pose pose, Point target, int targetIndex, double reach) {
        if (targetIndex + 1 >= route.size() || target.distance(pose) >= reach) return true;
        var after = route.get(targetIndex + 1);
        var centre = new Pose(target.x + .5, target.y, target.z + .5, 0, 0, 0, true, pose.food, false);
        var onward = new Pose(centre.x, centre.y, centre.z, 0, 0, yawTo(centre, after), true, pose.food, false);
        boolean diagonal = after.y == target.y && Math.abs(after.x - target.x) == 1 && Math.abs(after.z - target.z) == 1;
        return (!diagonal || geometry.cornerSprintOk(target, after, policy.maxDrop))
                && fits(geometry, diagonal, onward, after, target.y, SPRINT_BLOCKS_PER_TICK * 2, false);
    }

    private boolean fits(Geometry geometry, boolean cut, Pose pose, Point target, double originY, double distance, boolean jumping) {
        return cut ? geometry.safeDiagonal(pose, target, originY, distance, jumping, policy.maxDrop)
                : geometry.safe(pose, target, originY, distance, jumping, policy.maxDrop);
    }

    // Reference: Baritone MovementDiagonal edging past one blocked side. Waypoint = the shared
    // corner point shifted 0.31 off the blocked column along its own axis and 0.31 into the
    // clear side, so both legs keep the hitbox (0.3 radius) clear of the blocked column.
    private static final double BEND_OFFSET = .31;

    /** Picks the first bend whose both legs pass the diagonal sweep; false if neither does. */
    private boolean startBend(Pose pose, Geometry geometry, Point source, Point target) {
        double dx = target.x - source.x, dz = target.z - source.z;
        double cx = source.x + (dx > 0 ? 1 : 0), cz = source.z + (dz > 0 ? 1 : 0);
        double[][] options = {{cx - dx * BEND_OFFSET, cz + dz * BEND_OFFSET},   // x-neighbour blocked
                              {cx + dx * BEND_OFFSET, cz - dz * BEND_OFFSET}};  // z-neighbour blocked
        for (var option : options) {
            var waypoint = new Point(option[0] - .5, source.y, option[1] - .5);
            double first = waypoint.distance(pose);
            var toWaypoint = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, Math.toDegrees(yawRad(pose, waypoint)),
                    pose.grounded, pose.food, pose.inWater);
            var atWaypoint = new Pose(option[0], pose.y, option[1], 0, 0, Math.toDegrees(yawRad(new Pose(option[0], pose.y, option[1], 0, 0, 0, true, 20), target)),
                    true, pose.food, false);
            if (geometry.safeDiagonal(toWaypoint, waypoint, source.y, first, false, policy.maxDrop)
                    && geometry.safeDiagonal(atWaypoint, target, source.y, target.distance(atWaypoint), false, policy.maxDrop)) {
                bend = waypoint; bendIndex = index; bentAt = index; best = Double.POSITIVE_INFINITY; stalled = 0; return true;
            }
        }
        return false;
    }

    private Input followBend(Pose pose, Geometry geometry, Point source, Point target) {
        double distance = bend.distance(pose);
        // Instant heading, swept on the exact bearing: the bend clears the blocked column by
        // only .01, so a few degrees of leftover turn clipped it (cohort 25 R3 rep 2, tick 461).
        double yaw = wrap(yawTo(pose, bend) - pose.yaw);
        pose = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.yaw + yaw, pose.grounded, pose.food, pose.inWater);
        if (!geometry.safeDiagonal(pose, bend, source.y, distance, false, policy.maxDrop)) {
            bend = null; return unswept("bend_leg", pose);
        }
        if (progressStalled(pose, distance, bend.y, false, geometry.standable(target))) return Input.STOP;
        // Walk pace only: no sprint round a bend.
        return new Input(Math.min(1, Math.max(.12, distance / .3)), yaw, false, false);
    }

    /** Later route point (1 or 2) the body already stands on or beside, or -1. Baritone PathExecutor re-sync. */
    private int resyncIndex(Pose pose, Geometry geometry) {
        for (int n = Math.min(2, route.size() - 1); n >= 1; n--) {
            var p = route.get(n);
            boolean inCell = Math.floor(pose.x) == p.x && Math.floor(pose.z) == p.z;
            boolean level = Math.abs(pose.y - p.y) <= .2 || onRim(pose, p, geometry);
            boolean wet = pose.inWater && inCell && pose.y >= p.y - 1.0 && pose.y <= p.y + .2;
            if ((pose.grounded && inCell && level) || wet || (p.distance(pose) <= .6 && level)) return n;
        }
        return -1;
    }

    /** Arrival: the expected column at a supported, swimming or climbing height. */
    private boolean arrived(Pose pose, Geometry geometry, Point source, Point target) {
        if (Math.floor(pose.x) != target.x || Math.floor(pose.z) != target.z) return false;
        boolean last = index == route.size() - 1;
        // Buoyancy can unset onGround while the feet remain at the supported
        // bottom. Without this, lookahead walks past wet waypoints forever but
        // arrival never advances index, sending the body back over the same cells.
        boolean supported = pose.grounded || (pose.inWater && geometry.standable(target));
        if (supported && (Math.abs(pose.y - target.y) <= .2 || onRim(pose, target, geometry)) && (!last || target.distance(pose) <= arrivalRadius)) return true;
        // A centre-only request exists to reach its arrival radius; the looser swim and climb radii
        // ended a 0.05 centring on scaffolding in one tick, 80+ resubmissions per drive (house-large
        // run 20261119T133618892664Z).
        // Swimming bobs the feet up to a block under the surface stance.
        if (policy.swim && pose.inWater && pose.y >= target.y - (last ? .25 : 1.0) && pose.y <= target.y + .2
                && (!last || target.distance(pose) <= (centerOnly ? arrivalRadius : .35)) && geometry.swimSurface(target)) return true;
        if (policy.swim && pose.inWater && Math.abs(pose.y - target.y) <= (last ? .35 : .4)
                && (!last || target.distance(pose) <= (centerOnly ? arrivalRadius : .35)) && geometry.submergedStance(target)) return true;
        // A sprint-swimmer runs deeper than the stance it is routed through: the column is what it must reach.
        if (divedFast && policy.swim && pose.inWater && !last && pose.y <= target.y + (swims ? 1 : .4)
                && Math.hypot(pose.x - (target.x + .5), pose.z - (target.z + .5)) <= .6 && geometry.submergedStance(target)) return true;
        double floor = geometry.scaffolding(target) ? 0 : .5;
        return policy.climb && pose.y >= target.y - floor && pose.y <= target.y + (target.y > source.y ? .9 : .3)
                && (!last || target.distance(pose) <= (centerOnly ? arrivalRadius : .45) && !leavesColumn(pose, target))
                && geometry.climbable(target);
    }

    /** The floor of a hopper is 5/16 under its rim. */
    private static final double HOPPER_RIM = 5.0 / 16;

    /** The stance in a hopper is its bowl, but a body drops in there only right over the middle: on the rim it has come as far as it needs to. */
    private static boolean onRim(Pose pose, Point target, Geometry geometry) {
        return pose.grounded && target.y - Math.floor(target.y) == 1 - HOPPER_RIM && Math.abs(pose.y - target.y - HOPPER_RIM) < .01 && geometry.standable(target);
    }

    /** Of its speed a body off the ground keeps this much each tick. */
    private static final double AIR_KEEPS = .91;

    /**
     * Hanging in a climbing column, the body would drift out of it with the speed it has: nothing but its own keys slows it
     * there. A walk that ended while it still drifted dropped a bot 28 blocks (live tower, December 30).
     */
    private static boolean leavesColumn(Pose pose, Point target) {
        if (pose.grounded || pose.inWater) return false;
        double glide = AIR_KEEPS / (1 - AIR_KEEPS), x = pose.x + pose.vx * glide - target.x - .5, z = pose.z + pose.vz * glide - target.z - .5;
        return Math.hypot(x, z) > .45 && x * pose.vx + z * pose.vz > 0;
    }

    /**
     * The forward or back key against the body's own motion, whichever takes the lesser turn. It looked across its motion after a step from one column
     * into the next, held no key and slid out on the far side: eight bots of the two live builds fell to their death so (December 31).
     */
    private static Input against(Pose pose, boolean up, boolean sneak) {
        double back = wrap(Math.toDegrees(Math.atan2(pose.vx, -pose.vz)) - pose.yaw);
        boolean forward = Math.abs(back) <= 90;
        double turn = forward ? back : wrap(back - 180), now = Math.max(-45, Math.min(45, turn));
        return new Input(Math.abs(turn - now) > 45 ? 0 : forward ? 1 : -1, now, up, false, sneak);
    }

    /**
     * Edge i-1 to i is a 1-block ascent entered straight from a level traverse, another ascent
     * (staircase) or a 1-block descent, and continued in the same direction
     * (Baritone PathExecutor.sprintableAscend; the descend case follows its straight-ascend skip).
     */
    private boolean sprintAscentAt(int i) {
        if (!policy.sprint || i < 2 || i + 1 >= route.size()) return false;
        var before = route.get(i - 2); var source = route.get(i - 1); var target = route.get(i); var after = route.get(i + 1);
        double dx = target.x - source.x, dz = target.z - source.z;
        return target.y == source.y + 1 && Math.abs(before.y - source.y) <= 1 && dx + dz != 0
                && source.x - before.x == dx && source.z - before.z == dz
                && after.x - target.x == dx && after.z - target.z == dz;
    }

    /** How far over a start under water a floating body may be. */
    private static final double BOB = 2.1;

    /** A stance swum in 3D: submerged and not waded. */
    private static boolean underwater(Geometry geometry, Point point) {
        return geometry.submergedStance(point) && !geometry.wading(point);
    }

    /** 3D underwater swimming: centers before diving down, holds depth without sneak drag, and disables sprint. */
    private Input dive(Pose pose, Geometry geometry, Point source, Point target, double moved) {
        var origPose = pose;
        divedFast = false;
        double turn = wrap(yawTo(pose, target) - pose.yaw);
        boolean vertical = target.x == source.x && target.z == source.z && target.y != source.y;
        if (moved < .01) stalled++; else stalled = 0;
        if (stalled > SWIM_STALL_TICKS) { stop("route_no_progress"); return Input.STOP; }
        if (vertical) {
            double distance = target.distance(pose);
            double keep = index == route.size() - 1 ? arrivalRadius : .22;
            boolean off = distance > keep;
            if (target.y < source.y) {
                if (off) return new Input(Math.min(0.6, Math.max(0.2, distance / 0.3)), turn, false, false, false);
                return new Input(0, 0, false, false, true);
            }
            return new Input(off ? Math.min(0.6, Math.max(0.2, distance / 0.3)) : 0, off ? turn : 0, true, false, false);
        }
        pose = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.yaw + turn, pose.grounded, pose.food, pose.inWater);
        double distance = target.distance(pose);
        double travel = Math.min(distance, Math.hypot(pose.vx, pose.vz) * 2 + WALK_BLOCKS_PER_TICK * 2);
        if (!geometry.diveSafe(pose, target, source.y, travel)) {
            if (recentredAt != index && source.distance(pose) > .2
                    && (geometry.submergedStance(source) || geometry.swimSurface(source)
                        || (pose.grounded && Math.abs(pose.y - source.y) <= .2))) {
                recentredAt = index; recentring = true;
                best = Double.POSITIVE_INFINITY; stalled = 0;
                return recentre(origPose, geometry, source);
            }
            return unswept("dive", origPose);
        }
        boolean last = index == route.size() - 1;
        double forward = last ? Math.min(1, Math.max(.2, distance / .3)) : 1;
        if (geometry.standable(target) && !geometry.submergedStance(target)) {
            return new Input(forward, turn, pose.inWater && pose.y < target.y + .05, false, false);
        }
        boolean jump = pose.y < target.y - .15;
        boolean sneak = !jump && pose.y > target.y + .35;
        if (policy.sprint && pose.food > 6 && pose.inWater && !last && swimsAhead(pose)) {
            // A body with its head out cannot sprint (LocalPlayer.isSprintingPossible), but a sprint begun with the eyes
            // under water keeps going as a swim. A player with far to swim dives, sprints and comes up again to swim on
            // with the head just out of the water: under it a body is out of breath after 45 blocks, and dead after 120
            // (run 20261229T234219472158Z). It holds only while a stretch of route is still ahead and the water is deep
            // enough to dive.
            double top = geometry.waterTop(pose), bed = geometry.waterBed(pose);
            if (top - bed > EYE_HEIGHT + .4) {
                divedFast = true;
                boolean under = pose.y + EYE_HEIGHT < top - .1, slow = Math.hypot(pose.vx, pose.vz) < SWIM_SPEED;
                if (!swims) swims = under && !slow && ++sprinted > SWIM_BEGINS;
                else if (!slow) sprinted = SWIM_BEGINS;
                else if (--sprinted <= 0) swims = false; // bumped or washed out of its swim: down again for another
                boolean surfacing = swims && !underwater(geometry, new Point(target.x, target.y + 1, target.z));
                double rise = Double.isNaN(swamAt) ? 0 : pose.y - swamAt;
                swamAt = pose.y;
                if (!swims) return new Input(1, turn, false, true, !under);
                return new Input(1, turn, surfacing && pose.y + rise * RISES_ON + SWIM_EYE < top + HEAD_OUT, true, false);
            }
        }
        swims = false;
        sprinted = 0;
        swamAt = Double.NaN;
        return new Input(forward, turn, jump, false, sneak);
    }

    // Derived from Baritone MovementTraverse/Ascend water handling: hold jump to stay at
    // the surface and swim toward the next stance (Settings.sprintInWater).
    /** flat: horizontal movement since the last tick (bobbing alone is not progress). */
    private Input swim(Pose pose, Geometry geometry, Point source, Point target, double flat) {
        var origPose = pose;
        double turn = wrap(yawTo(pose, target) - pose.yaw);
        double yaw = turn;
        // The sweep runs on the new heading: heading changes are instant (Baritone LookBehavior).
        pose = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.yaw + turn, pose.grounded, pose.food, pose.inWater);
        boolean exiting = !geometry.swimSurface(target);
        double distance = target.distance(pose);
        // Already over the target column but below the stance: do not steer, just rise.
        if (distance < .3) return new Input(0, 0, true, false);
        // Drifted under a roof below the stance: jumping only presses the head into stone
        // (run 20261116T163035614307Z sat 100+ s under it). Swim to the nearest column that rises.
        if (pose.y < target.y - 1.0 && !geometry.openAbove(pose, target)) {
            int x = (int) Math.floor(pose.x), y = (int) Math.floor(pose.y + EYE_HEIGHT), z = (int) Math.floor(pose.z);
            var step = geometry.surfaceStep(pose.x, y, pose.z);
            if (step != null) {
                var dest = new Point(step[0], step[1], step[2]);
                if (flat < .01) stalled++; else stalled = 0;
                if (stalled > SWIM_STALL_TICKS) { stop("route_no_progress"); return Input.STOP; }
                if (step[0] == x && step[2] == z) return new Input(0, 0, true, false);
                return new Input(1, wrap(turn + wrap(yawTo(pose, dest) - pose.yaw)), true, false);
            }
        }
        boolean last = index == route.size() - 1;
        double forward = last && !exiting ? Math.min(1, Math.max(.12, distance / .3)) : 1;
        boolean jump = pose.inWater || (target.y > pose.y + .6 && pose.grounded && distance <= 1.2);
        double travel = Math.min(distance, Math.hypot(pose.vx, pose.vz) * 2 + WALK_BLOCKS_PER_TICK * 2 * forward);
        if (!geometry.swimSafe(pose, target, source.y, travel, jump)) {
            if (recentredAt != index && source.distance(pose) > .2
                    && ((pose.inWater && geometry.swimSurface(source))
                        || (pose.grounded && Math.abs(pose.y - source.y) <= .2))) {
                recentredAt = index; recentring = true;
                best = Double.POSITIVE_INFINITY; stalled = 0;
                return recentre(origPose, geometry, source);
            }
            return unswept("swim", origPose);
        }
        // Count airborne ticks too: a failed exit hop leaves the water each bob, which
        // used to reset the count forever (cohort 19 R5 rep 2 bobbed 3,900 ticks).
        if (flat < .01) stalled++; else stalled = 0;
        if (stalled > SWIM_STALL_TICKS) { stop("route_no_progress"); return Input.STOP; }
        boolean sprint = policy.sprint && pose.food > 6 && pose.inWater && forward == 1 && !exiting;
        return new Input(forward, yaw, jump, sprint);
    }

    /** Swimming stays under only while a good stretch of the route is still water: it surfaces for the last blocks. */
    private boolean swimsAhead(Pose pose) {
        double left = 0;
        double x = pose.x, z = pose.z;
        for (int i = index; i < route.size() && left < DIVE_SPRINT_MIN; i++) {
            left += Math.hypot(route.get(i).x - x, route.get(i).z - z);
            x = route.get(i).x; z = route.get(i).z;
        }
        return left >= DIVE_SPRINT_MIN;
    }

    // Derived from Baritone MovementPillar/MovementDescend ladder handling: jump climbs a
    // ladder or vine, releasing jump descends. Side entries and exits just walk, jumping
    // when they rise; the climbable cells themselves are checked by the geometry.
    private Input climb(Pose pose, Geometry geometry, Point source, Point target) {
        boolean vertical = target.x == source.x && target.z == source.z;
        double turn = wrap(yawTo(pose, target) - pose.yaw);
        double yaw = Math.max(-45, Math.min(45, turn));
        boolean up = target.y > source.y || (geometry.scaffolding(target) && vertical && pose.y < target.y)
                // In water under the target's height, swim up as swim() does: a level edge from the swim stance into
                // a vine column held no jump, and the body sank 2 blocks under the vine (run 20261119T212820324510Z).
                || (pose.inWater && pose.y < target.y);
        boolean inside = !vertical && index == route.size() - 1 && geometry.climbable(target)
                && Math.floor(pose.x) == target.x && Math.floor(pose.z) == target.z;
        if (inside && target.y > source.y) up = pose.y < target.y; // it ends here: no higher than asked
        // On the ground beside the column, or by a hair on its rim: a jump before the body has turned and steps in comes down
        // past the rim (two bots of the live tower, 30 blocks up, December 30).
        boolean stepsIn = up && pose.grounded && !pose.inWater && Math.abs(turn) > 45
                && target.distance(pose) > .5 && geometry.climbable(target);
        if (stepsIn) up = false;
        double gap = target.distance(pose) + Math.abs(pose.y - target.y);
        if (gap < best - .05) { best = gap; stalled = 0; } else stalled++;
        if (stalled > 30) { stop("route_no_progress"); return Input.STOP; }
        // Scaffolding: a body above a cell that is not descending stands on its top plate, so going down inside a
        // column needs sneak held (Baritone has no scaffolding; vanilla ScaffoldingBlock.getCollisionShape).
        // Only straight down: walking through or out of scaffolding level never sneaks (a crouched body crawls).
        boolean sneak = vertical && target.y < source.y && !up && (geometry.scaffolding(source) || geometry.scaffolding(target));
        // Off a bridge or floor and down into a scaffolding column (scaffold course leg 4, descend):
        // the top plate holds a body that walks on, so walk clear of the adjacent rim (within
        // CLIMB_CENTRE = 0.15 so the 0.3-half-width box leaves the rim) before sneaking to sink in.
        if (!vertical && target.y < source.y && geometry.scaffolding(target) && pose.y > target.y + .5) {
            boolean over = target.distance(pose) <= CLIMB_CENTRE;
            if (over) return new Input(0, 0, false, false, true);
            return new Input(Math.abs(turn) > 45 ? 0 : Math.min(1, Math.max(.3, target.distance(pose))), yaw, false, false, false);
        }
        if (vertical) {
            // Rising, the 0.6-wide box must stay inside the 1-wide column (offset <= .2): run 20261119T202232979013Z
            // hung .22 off a vine column with its head under leaves in the next column and never rose.
            // Sinking too: 0.202 off down a scaffolding column put the box on a hanging neighbour's bottom plate (run
            // 20261119T225430670386Z, route_no_progress). A ladder descent hugs its wall and keeps the looser rule.
            double keep = index == route.size() - 1 ? arrivalRadius : .35;
            if (up || sneak) keep = Math.min(keep, CLIMB_CENTRE);
            boolean off = target.distance(pose) > keep;
            if (leavesColumn(pose, target)) return against(pose, up, sneak);
            return new Input(off && Math.abs(turn) <= 45 ? .3 : 0, off ? yaw : 0, up, false, sneak);
        }
        if (inside && leavesColumn(pose, target)) return against(pose, up, sneak);
        // Down into a ladder's column from beside it: the ladder, or the leaf of an open hatch, leaves a hole hardly wider
        // than the body, and at full speed it went to and fro over it for 66 ticks (run 20261225T162601313240Z).
        double push = target.y < source.y && geometry.climbable(target) && pose.y > target.y + .5 ? Math.min(1, Math.max(.2, target.distance(pose))) : 1;
        return new Input(Math.abs(turn) > 45 ? 0 : push, yaw, up, false, sneak);
    }

    /** The players near the body, for the next {@link #tick}: two bodies that touch shove each other. */
    public void others(List<double[]> near) {
        others = near;
    }

    /**
     * Somebody is on the next steps, on a spot he falls from when he is shoved: the body stands and waits until he has gone on,
     * as a player does under a ladder. A bot that climbed up behind another one pushed it off a scaffold 22 blocks up (live
     * tower, December 30). When he stays there the route ends, and the walk looks for another way.
     */
    private boolean shovesSomebody(Pose pose, Geometry geometry) {
        if (others.isEmpty() || !pose.grounded || pose.inWater || centerOnly) return false;
        boolean wait = false;
        for (double[] o : others) {
            double apart = Math.hypot(o[0] - pose.x, o[2] - pose.z);
            if (apart > SHOVE || apart < .5 && Math.abs(o[1] - pose.y) < 1.8 || Math.abs(o[1] - pose.y) > SHOVE_HEIGHT) continue;
            boolean ahead = false;
            for (int n = index; n < Math.min(index + 3, route.size()); n++) {
                Point p = route.get(n);
                // up or down one column two bodies pass each other: it is a step from the side that shoves one out of it
                if (p.x == Math.floor(pose.x) && p.z == Math.floor(pose.z)) continue;
                ahead |= Math.hypot(o[0] - p.x - .5, o[2] - p.z - .5) < 1 && Math.abs(o[1] - p.y) < 2;
            }
            wait |= ahead && fallsWhenShoved(geometry, o);
        }
        if (!wait) return false;
        if (waitedAt != index) { waitedAt = index; waited = 0; }
        if (++waited > WAIT) stop(BODY_AHEAD);
        stepTicks--;
        return true;
    }

    /** On one side of him there is room for a body and nothing under it to stand on, down to three below. A wall holds him. */
    private static boolean fallsWhenShoved(Geometry geometry, double[] who) {
        int x = (int) Math.floor(who[0]), z = (int) Math.floor(who[2]);
        double y = who[1] + 1e-3;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            if (!geometry.open(new Point(x + d[0], y, z + d[1]))) continue;
            boolean floor = false;
            for (int dy = 0; dy >= -3 && !floor; dy--) floor = !Double.isNaN(geometry.floorIn(x + d[0], (int) Math.floor(y) + dy, z + d[1]));
            if (!floor) return true;
        }
        return false;
    }

    private Input recentre(Pose pose, Geometry geometry, Point source) {
        double distance = source.distance(pose);
        if (distance <= .2) { recentring = false; best = Double.POSITIVE_INFINITY; stalled = 0; return Input.STOP; }
        double yaw = wrap(yawTo(pose, source) - pose.yaw);
        pose = new Pose(pose.x, pose.y, pose.z, pose.vx, pose.vz, pose.yaw + yaw, pose.grounded, pose.food, pose.inWater);
        boolean submerged = policy.swim && pose.inWater && underwater(geometry, source);
        boolean water = policy.swim && pose.inWater && geometry.swimSurface(source) && !submerged;
        boolean safe = submerged ? geometry.diveSafe(pose, source, source.y, distance)
                : water ? geometry.swimSafe(pose, source, source.y, distance, true)
                : geometry.safe(pose, source, source.y, distance, false, policy.maxDrop);
        if (!safe) {
            recentredAt = index; recentring = false; return unswept("recentre", pose);
        }
        if (submerged) {
            double gap = distance;
            if (gap < best - .05) { best = gap; stalled = 0; } else stalled++;
            if (stalled > SWIM_STALL_TICKS) { recentring = false; stop("route_no_progress"); return Input.STOP; }
            boolean jump = pose.y < source.y - .15;
            boolean sneak = !jump && pose.y > source.y + .35;
            return new Input(Math.min(1, Math.max(.2, distance / .3)), yaw, jump, false, sneak);
        }
        if (water) {
            double gap = distance;
            if (gap < best - .05) { best = gap; stalled = 0; } else stalled++;
            if (stalled > SWIM_STALL_TICKS) { recentring = false; stop("route_no_progress"); return Input.STOP; }
            return new Input(Math.min(1, Math.max(.12, distance / .3)), yaw, true, false);
        }
        if (progressStalled(pose, distance, source.y, false, geometry.standable(source))) {
            recentring = false; return Input.STOP;
        }
        return new Input(Math.min(1, Math.max(.12, distance / .3)), yaw, false, false);
    }

    private boolean progressStalled(Pose pose, double distance, double targetY, boolean jumping, boolean wetStandable) {
        double gap = distance + Math.abs(pose.y - targetY);
        if (gap < best - .05) { best = gap; stalled = 0; }
        else if ((pose.grounded || (pose.inWater && wetStandable)) && !jumping) stalled++;
        if (stalled > 30) { stop("route_no_progress"); return true; }
        return false;
    }

    private static double yawTo(Pose pose, Point target) {
        return Math.toDegrees(Math.atan2(-(target.x + .5 - pose.x), target.z + .5 - pose.z));
    }
    private static double yawRad(Pose pose, Point target) { return Math.toRadians(yawTo(pose, target)); }
    private static double wrap(double yaw) { return ((yaw + 180) % 360 + 360) % 360 - 180; }
}
