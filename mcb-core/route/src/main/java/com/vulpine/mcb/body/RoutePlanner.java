package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The route planner (ROADMAP item 8): tick costs, Baritone search and diagonals, shapes,
 * swimming, gaps, ladders, water landings, unknown-space exits and, with withEdits, the
 * edit edges. Baritone's costs, heuristic, partial-path rule and tail cutoff. Unknown cells
 * are never air or support. Not thread-safe: one search per instance.
 */
public final class RoutePlanner {
    public record Node(int x, double y, int z) {
        @Override public int hashCode() { return Long.hashCode(key(x, (int) Math.floor(y), z)); }
        double distance(Node o) { return Math.sqrt(sq(x - o.x) + sq(y - o.y) + sq(z - o.z)); }
    }
    /** status: searching (call again), reached, segment (exit through unknown), incomplete, unreachable. */
    public record Result(String status, List<Node> route, int expanded, double cost, List<Edit> steps, List<Leaped> leaps) {
        public Result(String status, List<Node> route, int expanded, double cost, List<Edit> steps) {
            this(status, route, expanded, cost, steps, List.of());
        }
    }
    /** An edge of the route that LeapMotor makes. */
    public record Leaped(Node source, Node target, Leap kind) { }
    /** One planned edit edge (terrain_steps.StepPlan): blocks to break and to place, in order. */
    /** scaffold: {x, y, z, support distance} of the places made of scaffolding; the rest are solid. */
    public record Edit(Node source, Node target, List<int[]> breaks, List<int[]> places, String kind, List<int[]> scaffold) {
        Edit(Node source, Node target, List<int[]> breaks, List<int[]> places, String kind) {
            this(source, target, breaks, places, kind, List.of());
        }
    }

    // Baritone ActionCosts and Settings, reimplemented (Baritone v1.20.0 values).
    static final double WALK = 20 / 4.317, SPRINT = 20 / 5.612, WALK_OFF = WALK * .8,
            CENTER_AFTER_FALL = WALK - WALK_OFF, JUMP = fallTicks(1.25) - fallTicks(.25),
            COST_HEURISTIC = 3.563, JUMP_PENALTY = 2.0, SQRT2 = Math.sqrt(2);
    static final double[] COEFFICIENTS = {1.5, 2, 2.5, 3, 4, 5, 10};
    static final int MIN_DIST_PATH = 5, CUTOFF_MIN = 30, NEAR_H = 8, NEAR_V = 4;
    // DIG_RISE: an edit step breaking two stone blocks, then the ascend.
    static final double DIG_RISE = 51.63284688441047;
    static final double SWIM = 20 / 2.2, FLOWING = 1.5, LADDER_UP = 20 / 2.35, LADDER_DOWN = 20 / 3.0;
    static final double SWIM_DOWN = 7.5, SWIM_UP = 9.0, UNDERWATER_SWIM = 11.0;
    /** The deepest drop any edge plans (a water landing, a let-go, a health-priced fall). */
    public static final int LANDING_MAX = 20;
    static final int SURFACE_SCAN = 40;
    private static final Set<String> CLIMBABLE = Set.of("minecraft:ladder", "minecraft:vine", "minecraft:scaffolding",
            "minecraft:twisting_vines", "minecraft:twisting_vines_plant", "minecraft:weeping_vines",
            "minecraft:weeping_vines_plant", "minecraft:cave_vines", "minecraft:cave_vines_plant");
    static final double CUTOFF_FACTOR = .9, EPS = 1e-7, RADIUS = .3;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    // mclab.grid_cache.HAZARDS (lava is excluded by its fluid).
    private static final Set<String> HAZARDS = Set.of("minecraft:fire", "minecraft:nether_portal", "minecraft:end_portal", "minecraft:soul_fire",
            "minecraft:cactus", "minecraft:magma_block", "minecraft:campfire", "minecraft:soul_campfire",
            "minecraft:powder_snow", "minecraft:sweet_berry_bush", "minecraft:wither_rose", "minecraft:bubble_column");

    private final RouteGeometry.Reader reader;
    private final CellMap<Map<String, Object>> cells = new CellMap<>();  // as read; null is unknown
    private final CellMap<double[]> heights = new CellMap<>();
    private Node start;  // advance() may snap a start inside a climbable cell to its cell
    private final Node goal;
    private final double radius;
    /** The goal region's height band, or -1: the goal is a disk at one exact standing height. */
    private int band = -1;
    private Double reach;
    private Set<Node> avoidStances = Set.of();
    private double hazardPenalty, mobCoefficient = 1, mobRadius;
    private List<double[]> threats = List.of();
    private boolean ticks = true, baritoneSearch = true, baritoneDiagonal = true, diagonals = true, shapes = true;
    private double heuristicWeight = 1;
    private double breakPenalty = 3, placePenalty = 4, toolWearPenalty;
    private final int maxDrop;
    static final double HURT_TICKS_PER_POINT = 40;
    /**
     * A launch off a wind charge: standing still, the throw, the rise and the drift onto the ledge (measured in the
     * simulator, LeapMotorTest), and what a charge is worth: a player keeps them for walls that cost more to climb.
     */
    static final double WIND_TICKS = 35, WIND_CHARGE = 80;
    /** What a landing on poured water takes beyond the walk-off and the fall: lining up, the water back in the bucket, and the risk. */
    static final double CLUTCH_EXTRA = 45;
    private final boolean sprint;
    // planner_unknown (D3): plan through unknown space; exits priced at this penalty.
    private final double unknownPenalty;
    private final Map<Long, Boolean> unknownColumns = new HashMap<>();
    // planner_swim + allow_swim, and baritone_moves (ladders, water landings; no edits here).
    private boolean swim, plannerSwim = true, extra, climb = true;

    /** Turns on swimming (planner_swim) and Baritone's extra edit/water-landing moves. */
    public RoutePlanner withMoves(boolean swim, boolean extra) { this.swim = swim; this.extra = extra; return this; }
    RoutePlanner withPlannerSwim(boolean plannerSwim) { this.plannerSwim = plannerSwim; return this; }
    public RoutePlanner withClimb(boolean climb) { this.climb = climb; return this; }
    /**
     * Makes the goal a region: any stance whose feet cell is within the radius of the goal cell (straight line) and
     * at most height levels above or below it. The goal cell itself need not be a stance. One search finds the
     * cheapest of them all.
     */
    public RoutePlanner withRegion(int height) {
        if (height < 0) throw new IllegalArgumentException("region height < 0: " + height);
        this.band = height; return this;
    }
    private final Map<Node, Boolean> slips = new HashMap<>();
    private Map<Node, Double> ends;
    /** The goals that can be a stance, once the search has begun; null with a single goal or a region. */
    private GoalSet goals;
    /**
     * Makes the goal any of these cells, each with the extra ticks (at least 0) that ending there costs. One search
     * finds the cheapest of them all: it ends on the first goal it would expand, its estimate is the least over them.
     * A goal in which no body can ever stand is none. Needs the tick costs and the Baritone search.
     */
    public RoutePlanner withGoals(Map<Node, Double> ends) {
        if (ends.isEmpty()) throw new IllegalArgumentException("a goal set needs a goal");
        for (var cost : ends.values()) if (!(cost >= 0)) throw new IllegalArgumentException("end cost < 0: " + cost);
        this.ends = Map.copyOf(ends); return this;
    }
    private boolean region() { return band >= 0; }
    /** The lowest and highest standing heights that can be the goal's. */
    private double goalLow() { return goals != null ? goals.lowY() : goal.y - Math.max(band, 0); }
    private double goalHigh() { return goals != null ? goals.highY() : goal.y + Math.max(band, 0); }
    private static int feet(double y) { return (int) Math.floor(y + EPS); }
    /** The cell at this offset from the goal's is one of the goal's. */
    private boolean goalCell(int dx, int dy, int dz, double slack) {
        if (!region()) return dy == 0 && Math.hypot(dx, dz) <= radius + slack;
        return Math.abs(dy) <= band && dx * dx + dy * dy + dz * dz <= sq(radius + slack);
    }
    RoutePlanner withInteraction(double reach) { this.reach = reach; return this; }
    RoutePlanner withAvoidStances(Set<Node> avoidStances) { this.avoidStances = Set.copyOf(avoidStances); return this; }
    public RoutePlanner withSurvival(double hazardPenalty, double mobCoefficient, double mobRadius, List<double[]> threats) {
        this.hazardPenalty = hazardPenalty; this.mobCoefficient = mobCoefficient;
        this.mobRadius = mobRadius; this.threats = threats; return this;
    }
    public RoutePlanner withPolicy(boolean ticks, boolean baritoneSearch, boolean baritoneDiagonal,
                            boolean diagonals, boolean shapes, double heuristicWeight) {
        this.ticks = ticks; this.baritoneSearch = baritoneSearch; this.baritoneDiagonal = baritoneDiagonal;
        this.diagonals = diagonals; this.shapes = shapes; this.heuristicWeight = heuristicWeight; return this;
    }
    RoutePlanner withLegacyPricing(double breakPenalty, double placePenalty, double toolWearPenalty) {
        this.breakPenalty = breakPenalty; this.placePenalty = placePenalty; this.toolWearPenalty = toolWearPenalty; return this;
    }
    private int maxGap;
    /** Level gap jumps of 1..maxGap (max {@link Leap#GAP_MAX}; over 1 needs sprint), Baritone MovementParkour. */
    public RoutePlanner withGaps(int maxGap) { this.maxGap = Math.min(maxGap, Leap.GAP_MAX); return this; }
    private int windCharges;
    private boolean waterBucket;
    /**
     * What the body may leave the ground with: wind charges to be lifted onto a ledge by (each launch of the route takes
     * one), and a water bucket to land on (the same one every time). Water boils away in the Nether: pass false there.
     */
    public RoutePlanner withLeaps(int windCharges, boolean waterBucket) {
        this.windCharges = windCharges;
        this.waterBucket = waterBucket;
        return this;
    }
    private double swimTicks = SWIM;
    /**
     * The body rides a Riptide trident on open water. A ride is faster than any land, but not every water is long and
     * straight enough for one, so the surface costs what a sprint does: a river is as good as a road beside it.
     */
    public RoutePlanner withTide(boolean rides) {
        swimTicks = rides ? SPRINT : SWIM;
        return this;
    }
    private Set<Node> favored = Set.of();
    private Set<List<Node>> excluded = Set.of();
    /** Previous-route favouring (Settings.backtrackCostFavoringCoefficient 0.5) and failed edges. */
    public RoutePlanner withHistory(Set<Node> favored, Set<List<Node>> excluded) {
        this.favored = favored; this.excluded = excluded; return this;
    }
    static final double FAVOR = .5;
    private Map<List<Node>, Double> edgeCosts = Map.of();
    /**
     * Extra ticks for taking an edge, keyed [source, target]: edges this body failed on in earlier walks. A price, not a
     * ban: a way round that costs less is taken, and the edge still is when nothing else gets there. One way only.
     */
    public RoutePlanner withEdgeCosts(Map<List<Node>, Double> edgeCosts) {
        for (var e : edgeCosts.entrySet()) {
            double c = e.getValue();
            if (!Double.isFinite(c) || c < 0) throw new IllegalArgumentException("edge cost " + c + " for " + e.getKey());
        }
        this.edgeCosts = Map.copyOf(edgeCosts);
        return this;
    }
    private Map<Long, Double> stanceCosts = Map.of();
    /**
     * Extra ticks for standing in a cell, keyed by {@link #key} of the cell the feet are in. Other bodies and
     * standing cells claimed by them are costs, not walls: a corridor another body merely crosses stays usable.
     */
    public RoutePlanner withStanceCosts(Map<Long, Double> stanceCosts) { this.stanceCosts = Map.copyOf(stanceCosts); return this; }
    private FallDamage.Body fall = FallDamage.Body.HEALTHY;
    private boolean harmless;
    /**
     * The body that falls: drops are allowed while the damage summed along the route leaves it at
     * {@link FallDamage#HEALTH_FLOOR}, and priced per hit point. harmless: only drops that cost nothing.
     */
    public RoutePlanner withFalls(FallDamage.Body body, boolean harmless) { this.fall = body; this.harmless = harmless; return this; }
    private double shortfall;
    /** The fewest extra hit points that would have let a refused drop through; 0 when none was refused for health. */
    public double healthShortfall() { return shortfall; }
    private Breath.Body breath = Breath.Body.FULL;
    private int airShortfall;
    private boolean diveTooDeep;
    private RouteGeometry diveGeometry;
    /** Air budget used to gate submerged dive edges (breathable air refills or escapes to air). */
    public RoutePlanner withBreath(Breath.Body breath) { this.breath = breath == null ? Breath.Body.FULL : breath; return this; }
    /** Minimum extra air points that would have let a refused dive through; 0 when none was refused for recoverable low air. */
    public int airShortfall() { return airShortfall; }
    /** True when a dive move was refused because the depth/route exceeded full-air capacity. */
    public boolean diveTooDeep() { return diveTooDeep; }
    private RouteGeometry diveGeometry() {
        if (diveGeometry == null) diveGeometry = new RouteGeometry(this::baseCell);
        return diveGeometry;
    }

    RoutePlanner(RouteGeometry.Reader reader, Node start, Node goal, double radius, int maxDrop, boolean sprint) {
        this(reader, start, goal, radius, maxDrop, sprint, 0);
    }
    /** unknownPenalty 0: known-only planning; else planner_unknown: unknown cells cost that penalty. */
    public RoutePlanner(RouteGeometry.Reader reader, Node start, Node goal, double radius, int maxDrop, boolean sprint,
                 double unknownPenalty) {
        this.reader = reader; this.start = start; this.goal = goal;
        this.radius = radius; this.maxDrop = maxDrop; this.sprint = sprint; this.unknownPenalty = unknownPenalty;
    }

    /** Ticks a fall of this many blocks takes. */
    public static double fallTicks(double distance) {
        if (distance == 0) return 0;
        double remaining = distance;
        for (int tick = 0; ; tick++) {
            double speed = (Math.pow(.98, tick) - 1) * -3.92;
            if (remaining <= speed) return tick + remaining / speed;
            remaining -= speed;
        }
    }

    private record State(Node node, int epoch) { }

    // Resumable search state (advance() runs in slices on the server thread).
    private final Map<State, Double> costs = new HashMap<>();
    private final Map<State, State> previous = new HashMap<>();
    // Hit points of falls and submerged ticks spent on the best path to each state (see result()).
    private final Map<State, Leap> leaps = new HashMap<>();  // the leap that reached each state
    private final Map<State, Integer> thrown = new HashMap<>();  // wind charges the best path to each state takes
    private final Map<State, Double> takenAlong = new HashMap<>(), edgeHp = new HashMap<>(), airUsed = new HashMap<>();
    private final List<State> states = new ArrayList<>();
    // (f, then deeper g first, exit flag, state). Deeper-first ties: with a near-exact dig field every parallel
    // shaft has equal f, and shallow-first expanded them all (Python planner, whose order this copied, is gone).
    private final PriorityQueue<double[]> frontier = new PriorityQueue<>((a, b) -> {
        int c = Double.compare(a[0], b[0]);
        if (c == 0) c = Double.compare(b[1], a[1]);
        if (c == 0) c = Double.compare(a[3], b[3]);
        if (c != 0) return c;
        State ps = states.get((int) a[2]), qs = states.get((int) b[2]);
        Node p = ps.node, q = qs.node;
        c = Integer.compare(p.x, q.x);
        if (c == 0) c = Double.compare(p.y, q.y);
        if (c != 0) return c;
        c = Integer.compare(p.z, q.z);
        return c != 0 ? c : Integer.compare(ps.epoch, qs.epoch);
    });
    private final State[] coefBest = new State[COEFFICIENTS.length];
    private final double[] coefValue = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
    private State best, exit;
    private double exitValue = Double.POSITIVE_INFINITY;
    private int expanded;
    private Result terminal;
    private boolean stranded;

    /** One-shot search to nodeLimit expansions (tests and the parity tool). */
    Result search(int nodeLimit) {
        Result r;
        while ((r = advance(nodeLimit, Long.MAX_VALUE)).status().equals("searching")) { }
        return r;
    }

    public int expanded() { return expanded; }

    /** The search ended before it began because the start has no footing: a fact about the body, not about the goal. */
    public boolean startStranded() { return stranded; }

    /** Default axis radius (blocks) inside which an exhausted search counts the body as enclosed. */
    public static final int ENCLOSED_BLOCKS = 9;

    /** True when {@code (x, y, z)} lies more than {@code blocks} away from {@code (sx, sy, sz)} on any axis. */
    public static boolean pastEnclosure(int sx, double sy, int sz, int x, double y, int z, int blocks) {
        return Math.abs(x - sx) > blocks || Math.abs(y - sy) > blocks || Math.abs(z - sz) > blocks;
    }

    /** As {@link #enclosed(int)} with the planner's standard {@link #ENCLOSED_BLOCKS} radius. */
    public boolean enclosed() {
        return enclosed(ENCLOSED_BLOCKS);
    }

    /**
     * The search ran out of places to go and none of them is more than {@code blocks} from the start on any axis:
     * whatever the goal, the body's own moves lead nowhere out of the ground round it. False when the search did not
     * run (it can give up on the goal alone), or stopped for any other reason.
     */
    public boolean enclosed(int blocks) {
        if (terminal == null || expanded == 0 || !terminal.status.equals("unreachable") || !frontier.isEmpty()) return false;
        for (State s : costs.keySet()) {
            if (pastEnclosure(start.x, start.y, start.z, s.node.x, s.node.y, s.node.z, blocks)) return false;
        }
        return true;
    }

    /** The unweighted search estimate from node (parity tool and tests). */
    double estimate(Node node) { return estimate(node, 0, new State(node, 0)); }

    /** The dig field's part of it (tests). */
    double digEstimate(Node node) { return field(node, 0); }

    /** Cells the estimate's fields have settled so far (tests). */
    int pricedCells() { return fieldDistance.size() + airDistance.size() + riseDistance.size(); }

    /**
     * The body stands on the edge of a floor outside its railing (iron bars or panes, a block high): the rail is in the
     * column that holds it up, so that it has no stance there, but it hops onto the rail as a player does. So does one
     * in between two lightning rods on a sideboard (the live tower, December 30), onto a rod.
     */
    private boolean railedStart() { return rail() != null; }

    /** What the body at the start hops onto, in its own column; null when it has a stance there or nothing holds it up. */
    private Node rail() {
        if (!integral(start.y) || stance(start) || !heldUp(start)) return null;
        if (shapes) for (double top : surfaces(start.x, start.z, start.y, start.y + 1)) {
            var on = new Node(start.x, top, start.z);
            if (top > start.y && stance(on)) return on;
        }
        var on = new Node(start.x, start.y + 1, start.z);
        return stance(on) ? on : null;
    }

    /**
     * The body stands on the end of a ladder that goes on no further: its thin top is no stance, but it gets down the ladder or off to the side.
     * Two bots were held to be nowhere there, gave up after four tries and left the crew (live tower, December 30).
     */
    private boolean onLadderEnd(Node n) {
        return climb && integral(n.y) && heldUp(n) && climbable(at(n.x, n.y - 1, n.z)) && empty(at(n.x, n.y, n.z)) && openOrClimb(at(n.x, n.y + 1, n.z));
    }

    /**
     * The body stands on a shut fence gate, half a block over the cells beside it: to the planner a gate is a way through, which it opens, and has no
     * top, but the body gets off it. In a pit whose only way out was the scaffolding beside the gate five of ten bots were held to be nowhere (live base, December 31).
     */
    private boolean onGate(Node n) {
        double low = Math.floor(n.y);
        var under = cell(n.x, (int) low - 1, n.z);
        if (n.y - low != .5 || under == null || !openOrClimb(at(n.x, low, n.z)) || !openOrClimb(at(n.x, low + 1, n.z))) return false;
        return String.valueOf(under.get("block")).endsWith("_fence_gate") && under.get("properties") instanceof Map<?, ?> how && "false".equals(how.get("open"));
    }

    /** Off the top of the gate: up or down onto the floor beside, or into the ladder or scaffolding there. */
    private void offGate(Node node, List<Move> out) {
        double low = Math.floor(node.y);
        for (var d : DIRECTIONS) {
            int x = node.x + d[0], z = node.z + d[1];
            if (!openOrClimb(at(x, low + 1, z)) || !openOrClimb(at(x, low + 2, z))) continue;
            var up = new Node(x, low + 1, z);
            if (openOrClimb(at(node.x, low + 2, node.z)) && stance(up)) out.add(new Move(up, heightCost(up.y - node.y)));
            if (!openOrClimb(at(x, low, z))) continue;
            var beside = new Node(x, low, z);
            if (climbable(at(x, low, z)) || stance(beside)) out.add(new Move(beside, heightCost(low - node.y)));
        }
    }

    /**
     * The body stands on a low part of a block that is no place to walk to, the foot of a brewing stand beside its rod: it gets off to the side. A bot was
     * held to be nowhere there, gave up after four tries and left the crew (live tower, January 1).
     */
    private boolean onPart(Node n) {
        double low = Math.floor(n.y);
        var in = at(n.x, low, n.z);
        if (!shapes || integral(n.y) || in == null || !dry(in) || !openOrClimb(at(n.x, low + 1, n.z))) return false;
        for (Object box : boxes(in)) if (Math.abs(low + at((List<?>) box, 4) - n.y) < EPS) return true;
        return false;
    }

    /** Off it onto what is a stance beside it, a block up or down at most. */
    private void offPart(Node node, List<Move> out) {
        for (var d : DIRECTIONS) {
            int x = node.x + d[0], z = node.z + d[1];
            for (double top : surfaces(x, z, node.y - 1.5, node.y + 1)) {
                var beside = new Node(x, top, z);
                if (stance(beside) && clearColumn(x, z, Math.max(top, node.y), Math.max(top, node.y) + 1.8)) out.add(new Move(beside, heightCost(top - node.y)));
            }
        }
    }

    /** The block under the start comes up to its height somewhere. */
    private boolean heldUp(Node n) {
        var under = cell(n.x, (int) n.y - 1, n.z);
        if (under == null) return false;
        for (Object box : boxes(under)) if (at((List<?>) box, 4) >= 1 - EPS) return true;
        return false;
    }

    private boolean canRecoverStart() {
        return edits != null && edits.stepEdits && !edits.breakCosts.isEmpty()
                && integral(start.y) && fullDry(at(start.x, start.y - 1, start.z));
    }

    public static final int FLOOD_LIMIT = 4096;
    /** Cells the flood settles between looks at the clock: a call past its deadline still makes this much headway. */
    public static final int FLOOD_STRIDE = 256;
    /** The most calls (past their deadline) the flood can take before the search proper begins. */
    public static final int FLOOD_MAX_SLICES = FLOOD_LIMIT / FLOOD_STRIDE + 1;
    /**
     * Cells the estimate's fields settle between looks at the clock, about 10 ms of them: a call past its deadline still
     * makes this much headway, so every search ends whatever its deadlines.
     */
    public static final int FIELD_STRIDE = 4096;

    /**
     * A near goal must not burn the node limit. When no edit can create support (no place, pillar or bridge),
     * flood backward from the goal over potential stances; if the flood closes without the start the goal is
     * unreachable, and the A* is skipped. Sound because breaking never creates support: every node the search
     * can stand on is a cell that has support now (a collision top below it, a climbable cell) or an unknown
     * cell. The relaxed model is a superset of the real moves: horizontal reach Chebyshev maxGap+1 (walks,
     * diagonals, gap jumps); forward rise at most 1 and drop at most maxDrop, on the exact heights;
     * climbables link vertically (the window covers the column); headroom must be exact without a way to
     * break, else only breakable unprotected full cubes may stand in it; null (unknown) cells are stances at
     * their own height and the one above; in the goal's own column only a drop from above or a climbable
     * links stances. Anything else (fluid in reach, goal reach mode, flood past FLOOD_LIMIT, start reached)
     * gives up and the normal search runs. Not excluded, so still a superset: protected cells as stances.
     */
    private boolean provablyUnreachable() {
        return flood(Long.MAX_VALUE) == Flood.UNREACHABLE;
    }

    /** What the backward flood has settled: still running, no proof either way, or the goal cannot be reached. */
    private enum Flood { PENDING, OPEN, UNREACHABLE }
    private boolean prepared;
    private Flood floodVerdict;
    private HashSet<Node> floodSeen;
    private ArrayDeque<Node> floodQueue;

    /**
     * The flood of {@link #provablyUnreachable}, sliced by the plan deadline: it stops after a few expansions past
     * the deadline and the next call resumes where it left off, so a wide flood no longer runs in one tick.
     */
    /** The search gets to this stance by its first move at the latest: the start, or what a body without one hops onto or gets off to. */
    private boolean begins(Node n) {
        if (isStart(n) || n.equals(rail())) return true;
        return Math.abs(n.x - start.x) + Math.abs(n.z - start.z) == 1 && Math.abs(n.y - start.y) <= 1.5 && !stance(start) && (onPart(start) || onGate(start));
    }

    private Flood flood(long deadlineNanos) {
        if (floodVerdict != null) return floodVerdict;
        if (floodQueue == null && (floodVerdict = seedFlood()) != null) return floodVerdict;
        int reachXZ = Math.max(maxGap, 0) + 1, lift = windCharges > 0 ? Leap.windMax() : 1;
        boolean noBreak = unknownPenalty == 0 && (edits == null || edits.breakCosts.isEmpty());
        var seen = floodSeen;
        var queue = floodQueue;
        int pops = 0;
        while (!queue.isEmpty()) {
            if (++pops % FLOOD_STRIDE == 0 && System.nanoTime() > deadlineNanos) return Flood.PENDING;
            Node p = queue.poll();
            for (int dx = -reachXZ; dx <= reachXZ; dx++) for (int dz = -reachXZ; dz <= reachXZ; dz++) {
                var hs = potentialStances(p.x + dx, p.z + dz, p.y - lift - EPS, p.y + Math.max(maxDrop, waterBucket ? LANDING_MAX : 0) + EPS);
                if (hs == null) return floodVerdict = Flood.OPEN;
                for (double h : hs) {
                    // Same column: only a drop from above, or a climbable, links two stances (no place, no pillar).
                    if (dx == 0 && dz == 0 && (Math.abs(h - p.y) < EPS || (h < p.y && !climbable(cell(p.x, (int) Math.floor(h + EPS), p.z))
                            && !climbable(cell(p.x, (int) Math.floor(p.y + EPS), p.z))))) continue;
                    var q = new Node(p.x + dx, h, p.z + dz);
                    // No way to break and no unknown planning: a walking rise is exactly stepClear (jump room, swept
                    // box); ladders and a drop in the same column are exempt.
                    if (noBreak && p.y > h + EPS && p.y <= h + 1 + EPS && !(dx == 0 && dz == 0) && !climbable(cell(q.x, (int) Math.floor(h + EPS), q.z))
                            && !climbable(cell(p.x, (int) Math.floor(p.y + EPS), p.z)) && !stepClear(q, p)) continue;
                    if (begins(q)) return floodVerdict = Flood.OPEN;
                    if (!seen.add(q)) continue;
                    if (seen.size() > FLOOD_LIMIT) return floodVerdict = Flood.OPEN;
                    queue.add(q);
                }
            }
        }
        return floodVerdict = Flood.UNREACHABLE;
    }

    /** Seeds the flood from the goal; a verdict when that alone settles it, else null with the queue ready. */
    private Flood seedFlood() {
        if (reach != null || (edits != null && (edits.allowPlace || edits.allowPillar || edits.allowBridge))) return Flood.OPEN;
        var startCell = cell(start.x, (int) Math.floor(start.y), start.z);
        if (startCell == null || !dry(startCell)) return Flood.OPEN;
        int r = (int) Math.ceil(radius);
        var seen = new HashSet<Node>();
        var queue = new ArrayDeque<Node>();
        if (goals != null) {
            if (goals.at(start.x, feet(start.y), start.z) != null) return Flood.OPEN;
            for (var g : goals.all()) {
                var heights = potentialStances(g.x(), g.z(), g.y(), g.y() + 1 - EPS);
                if (heights == null) return Flood.OPEN;
                for (double h : heights) {
                    var seed = new Node(g.x(), h, g.z());
                    if (begins(seed)) return Flood.OPEN;
                    if (seen.add(seed)) queue.add(seed);
                }
            }
            if (seen.size() > FLOOD_LIMIT) return Flood.OPEN;
        } else for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            var heights = goalHeights(dx, dz);
            if (heights == null) return Flood.OPEN;
            for (double h : heights) {
                var seed = new Node(goal.x + dx, h, goal.z + dz);
                if (begins(seed)) return Flood.OPEN;
                if (seen.add(seed)) queue.add(seed);
            }
        }
        floodSeen = seen;
        floodQueue = queue;
        return null;
    }
    /** The heights in this column a goal stance could have; null when its fluid makes that unknowable here. */
    private List<Double> goalHeights(int dx, int dz) {
        if (!region()) return goalCell(dx, 0, dz, 0) ? List.of(goal.y) : List.of();
        if (Math.hypot(dx, dz) > radius) return List.of();
        var heights = potentialStances(goal.x + dx, goal.z + dz, goalLow(), goalHigh() + 1 - EPS);
        if (heights != null) heights.removeIf(h -> !goalCell(dx, feet(h) - feet(goal.y), dz, 0));
        return heights;
    }
    /**
     * A goal without a cell that has, or could be given, support at goal height is unreachable at any
     * distance; searching it expands the whole node limit (run 20261117T015107803188Z: 64 capped plans at a
     * pond edge over protected air). Possible: unknown cells, fluid or a climbable at goal height, a support
     * top at goal height now, or with place/pillar/bridge an unprotected support cell that is empty or
     * breakable. Water under the goal is a stance only with swimming on (surfaceNode). Headroom as headroomOk.
     */
    private boolean noGoalStance() {
        if (goals != null) return goals.isEmpty();
        if (reach != null || !integral(goal.y)) return false;
        int r = (int) Math.ceil(radius), h = Math.max(band, 0);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int dy = -h; dy <= h; dy++)
            if (goalCell(dx, dy, dz, 0) && mayStand(goal.x + dx, (int) goal.y + dy, goal.z + dz)) return false;
        return true;
    }
    private boolean mayStand(int x, int gy, int z) {
        var node = new Node(x, gy, z);
        if (isStart(node)) return true;
        for (int cy = gy - 2; cy <= gy + 1; cy++) if (cell(x, cy, z) == null) return true;
        var below = cell(x, gy - 1, z);
        // Swimming or wading at goal height, or a climbable to hang in: possible.
        if (!dry(cell(x, gy, z)) || !dry(cell(x, gy + 1, z)) || climbable(cell(x, gy, z))) return true;
        // A swimmer's stance is the cell over the water (surfaceNode), so with swimming on, water under the
        // goal is a stance (wading-trapped plant_water goal, run 20261119T201738668398Z: unreachable, 0 nodes).
        if (swim && (surfaceNode(node) || (plannerSwim && flowingSurface(node)))) return true;
        // The stances of a region or a goal set are cells, so a top part way up the cell (a slab, a carpet) counts too.
        boolean cells = region() || ends != null;
        for (int cy = gy - 2; cy <= (cells ? gy : gy - 1); cy++)
            for (var box : boxes(cell(x, cy, z))) {
                double top = cy + at(box, 4);
                if ((cells ? feet(top) == gy : Math.abs(top - gy) < EPS) && at(box, 0) < .8 - EPS && at(box, 3) > .2 + EPS
                        && at(box, 2) < .8 - EPS && at(box, 5) > .2 + EPS && headroomOk(x, z, top)) return true;
            }
        boolean canPlace = edits != null && (edits.allowPlace || edits.allowPillar || edits.allowBridge);
        return canPlace && !edits.keeps(x, gy - 1, z)
                && (below == null || boxes(below).isEmpty() || edits.breakCosts.containsKey(below.get("block")))
                && headroomOk(x, z, gy);
    }
    /** The start's column and height, or the cell it hangs in. */
    private boolean isStart(Node n) {
        return n.x == start.x && n.z == start.z && n.y >= Math.floor(start.y) - EPS && n.y <= start.y + EPS;
    }

    /**
     * Headroom for a stance at height h. Without a way to break it is the exact clearColumn test; with one, a
     * cell above only needs to be empty, clear of the body as clearColumn judges it (scaffolding, which collides
     * only with a body above it; a wall-side trapdoor), or a breakable, unprotected full cube. House-large run
     * 20261207T112155596344Z: a stand under a hanging scaffold read as no stance at all, and the walk there ended
     * unreachable with nothing expanded, 153 times. The cell holding h is asked too, which is never breakable
     * unless a full cube: a bottom stair's back step stands over its low step, and a stand there that the goal set
     * kept was a goal the search could never end on (run 20261218T232742729399Z: two 10000-node searches).
     */
    private boolean headroomOk(int x, int z, double h) {
        if (edits == null || edits.breakCosts.isEmpty()) return clearColumn(x, z, h, h + 1.8);
        for (int cy = (int) Math.floor(h + EPS); cy < Math.ceil(h + 1.8 - EPS); cy++) {
            var c = cell(x, cy, z);
            // The support's own cell is asked too: a stance on a stair's low step has the stair's back step standing over
            // it in the same cell (the support box itself tops out at h, so it never blocks its own stance).
            if (c == null || boxes(c).isEmpty()) continue;
            if (clearColumn(x, z, Math.max(h, cy), Math.min(h + 1.8, cy + 1))) continue;
            if (!fullDry(c) || edits.keeps(x, cy, z) || !edits.breakCosts.containsKey(c.get("block")))
                return false;
        }
        return true;
    }

    /** Heights in [lo, hi] where the column may hold a stance (see provablyUnreachable); null when fluid is in range. */
    private List<Double> potentialStances(int x, int z, double lo, double hi) {
        var found = new java.util.TreeSet<Double>();
        for (int cy = (int) Math.floor(lo) - 1; cy <= Math.floor(hi); cy++) {
            var c = cell(x, cy, z);
            if (c == null) { found.add((double) cy); found.add(cy + 1.0); continue; }
            if (!dry(c)) return null;
            if (climbable(c)) found.add((double) cy);
            if (scaffolding(c) && headroomOk(x, z, cy + 1.0)) found.add(cy + 1.0);
            for (var box : boxes(c))
                if (at(box, 0) < .8 - EPS && at(box, 3) > .2 + EPS && at(box, 2) < .8 - EPS && at(box, 5) > .2 + EPS
                        && headroomOk(x, z, cy + at(box, 4)))
                    found.add(cy + at(box, 4));
        }
        found.removeIf(h -> h < lo || h > hi);
        return new ArrayList<>(found);
    }

    /**
     * Expands until the goal, an unknown-space exit, nodeLimit total expansions or the
     * System.nanoTime() deadline. "searching" means call again; otherwise the result is final.
     */
    public Result advance(int nodeLimit, long deadlineNanos) {
        if (terminal != null) return terminal;
        if (best == null) {
            if (!prepared) {
                prepared = true;
                // A body hanging in a ladder/scaffold column is at a valid start whatever its fractional y.
                if (climb && !integral(start.y) && climbable(cell(start.x, (int) Math.floor(start.y), start.z)))
                    start = new Node(start.x, Math.floor(start.y), start.z);
                if (ends != null) {
                    if (!ticks || !baritoneSearch || reach != null || region()) throw new IllegalStateException("a goal set needs tick costs and the Baritone search, and no other goal");
                    goals = new GoalSet(ends, k -> stanceCosts.getOrDefault(k, 0.0), n -> mayStand(n.x, (int) n.y, n.z));
                }
                if (!stance(start) && !(climb && climbOnly(start)) && !canRecoverStart() && !submerged(start) && !railedStart() && !onLadderEnd(start) && !onGate(start) && !onPart(start)) {
                    stranded = true;
                    return terminal = new Result("unreachable", List.of(), 0, 0, List.of());
                }
            }
            // The backward flood is sliced by the deadline like the search itself, so a wide one never holds a tick.
            var verdict = goals != null && goals.isEmpty() ? Flood.UNREACHABLE : flood(deadlineNanos);
            if (verdict == Flood.PENDING) return new Result("searching", List.of(), 0, 0, List.of());
            if (verdict == Flood.UNREACHABLE || noGoalStance()) return terminal = new Result("unreachable", List.of(), 0, 0, List.of());
            best = new State(start, 0);
            costs.put(best, 0.0); airUsed.put(best, 0.0); states.add(best);
        }
        settledWork = 0;
        if (!seeded) {
            if (!priced(best, deadlineNanos)) return new Result("searching", List.of(), 0, 0, List.of());
            seeded = true;
            frontier.add(new double[]{heuristic(best), 0, 0, 0});
        }
        int slice = 0;
        while (open != null || !frontier.isEmpty() && expanded < nodeLimit) {
            if (open != null) {
                if (!finish(open, deadlineNanos)) return new Result("searching", List.of(), expanded, 0, List.of());
                open = null;
                continue;
            }
            if ((++slice & 63) == 0 && System.nanoTime() > deadlineNanos) return new Result("searching", List.of(), expanded, 0, List.of());
            var entry = frontier.poll();
            int index = (int) entry[2];
            State state = states.get(index);
            Node node = state.node;
            double cost = entry[1];
            if (cost != costs.get(state)) continue;
            if (entry[3] == 1)  // the cheapest way on runs through unknown space
                return terminal = result("segment", state, cost, true);
            if (entry[3] == 2) return terminal = reached(state, cost);
            expanded++;
            // Later edges from a state see the edits of the edge that reached it (or a dropped
            // scaffolding column while descending straight through it).
            overlay = null;
            if (edits != null) overlay = overlayFor(state);
            double estimate = closeness(node);
            if (estimate < closeness(best.node)) best = state;
            for (int i = 0; baritoneSearch && i < COEFFICIENTS.length; i++) {
                double value = estimate + cost / COEFFICIENTS[i];
                if (value < coefValue[i]) { coefValue[i] = value; coefBest[i] = state; }
            }
            var here = goalAt(node);
            if (here == null ? goals == null && distance(node) == 0 : here.end() == 0) return terminal = reached(state, cost);
            // A dear end waits its turn: the way to a cheaper one may lead through it.
            if (here != null) frontier.add(new double[]{cost + here.end(), cost, index, 2});
            open = new Expansion(state, cost, index, overlay, unknownPenalty > 0 && !node.equals(start) && frontierNode(node));
        }
        State end = exit;
        if (end == null) {
            end = best;
            for (var s : baritoneSearch ? coefBest : new State[0])
                if (s != null && s.node.distance(start) > MIN_DIST_PATH) { end = s; break; }
        }
        overlay = null;
        return terminal = result(frontier.isEmpty() ? "unreachable" : "incomplete", end, costs.get(end), true);
    }

    /**
     * A state taken off the frontier whose ways on are not all in it yet. Pricing one of them may settle more of the
     * estimate's fields than the slice has time for (0.3 s of it in one tick on a buried goal), so the expansion stops
     * there and the next call carries on from the same way, with the same edits in view.
     */
    private static final class Expansion {
        final State state;
        final double cost;
        final int index;
        final Map<Long, Map<String, Object>> overlay;
        boolean exits;  // the way out into unknown space from here is still to be priced
        Iterator<Move> moves;  // null until the way out is
        boolean air;
        double airUsed, escape;
        State next;  // reached and recorded, but not priced yet
        double total;
        int nextIndex;

        Expansion(State state, double cost, int index, Map<Long, Map<String, Object>> overlay, boolean exits) {
            this.state = state; this.cost = cost; this.index = index; this.overlay = overlay; this.exits = exits;
        }
    }
    private Expansion open;
    private boolean seeded;  // the start is priced and on the frontier
    private int settledWork;  // cells settled since the clock was last looked at

    /** Puts the open state's remaining ways on into the frontier; false when the deadline came first. */
    private boolean finish(Expansion e, long deadline) {
        State state = e.state;
        Node node = state.node;
        overlay = e.overlay;
        if (e.exits) {
            if (exitDug(node) && !fieldReady(node, deadline)) return false;
            double total = e.cost + exitRemainder(state);
            frontier.add(new double[]{total, e.cost, e.index, 1});
            if (total < exitValue) { exitValue = total; exit = state; }
            e.exits = false;
        }
        if (e.moves == null) {
            e.air = breathableNode(node);
            e.airUsed = airUsed.getOrDefault(state, 0.0);
            e.escape = e.air ? 0.0 : Double.NaN;
            e.moves = held(moves(state)).iterator();
        }
        while (e.next != null || e.moves.hasNext()) {
            if (e.next == null) reach(e, e.moves.next());
            if (e.next == null) continue;
            if (!priced(e.next, deadline)) return false;
            frontier.add(new double[]{e.total + heuristic(e.next), e.total, e.nextIndex, 0});
            e.next = null;
        }
        return true;
    }

    /** Whether the doors and hatches let the body through: in the target's cell, and at the corner of a step that also goes up or down. */
    private boolean enters(Node from, Node to) {
        int x = from.x, y = (int) Math.floor(from.y), z = from.z, ty = (int) Math.floor(to.y);
        if (!SwitchedDoor.enters(cell(to.x, ty, to.z), x, y, z)) return false;
        if (y == ty || to.x == x && to.z == z) return true;
        return SwitchedDoor.enters(ty > y ? cell(x, ty, z) : cell(to.x, y, to.z), x, y, z);
    }

    /** Records where the move leads as the expansion's next state, unless it is barred or no better than a known way there. */
    private void reach(Expansion e, Move move) {
        State state = e.state;
        Node node = state.node;
        if (!excluded.isEmpty() && excluded.contains(List.of(node, move.target))) return;
        if (!enters(node, move.target)) return;
        // Falls add up along the route: each edge alone may pass while the route needing both would not.
        double taken = takenAlong.getOrDefault(state, 0.0) + move.hp;
        if (!FallDamage.leaves(fall, taken)) {
            double needed = FallDamage.HEALTH_FLOOR + taken - fall.hitPoints();
            shortfall = shortfall == 0 ? needed : Math.min(shortfall, needed);
            return;
        }
        int charges = thrown.getOrDefault(state, 0) + (move.leap == Leap.WIND ? 1 : 0);
        if (charges > windCharges) return;
        boolean targetAir = breathableNode(move.target);
        double nextAir;
        if (targetAir) {
            nextAir = 0.0;
        } else {
            double edgeAir = move.target.y < node.y
                    ? (node.y - move.target.y) * Breath.DESCENT_TICKS_PER_BLOCK
                    : move.target.y > node.y
                    ? (move.target.y - node.y) * Breath.ASCENT_TICKS_PER_BLOCK
                    : Math.hypot(move.target.x - node.x, move.target.z - node.z) * Breath.SWIM_TICKS_PER_BLOCK;
            nextAir = e.airUsed + edgeAir;
            double targetEscape = diveGeometry().airEscapeTicks(move.target.x, (int) Math.floor(move.target.y), move.target.z);
            boolean isGoal = isGoalTarget(move.target);
            if (Double.isNaN(e.escape)) {
                e.escape = diveGeometry().airEscapeTicks(node.x, (int) Math.floor(node.y), node.z);
            }
            boolean escaping = !isGoal && !e.air && targetEscape < e.escape - 1e-6;
            if (!escaping) {
                double neededTicks = nextAir + (isGoal ? Breath.ACTION_AIR : 0.0) + targetEscape;
                if (!Double.isFinite(neededTicks)) {
                    diveTooDeep = true;
                    return;
                }
                if (!Breath.leaves(breath, neededTicks)) {
                    if (Breath.possibleAtFull(breath, neededTicks)) {
                        int sf = Breath.shortfall(breath, neededTicks);
                        airShortfall = airShortfall == 0 ? sf : Math.min(airShortfall, sf);
                    } else {
                        diveTooDeep = true;
                    }
                    return;
                }
            }
        }
        double total = e.cost + survival(move.target, move.cost) * (baritoneSearch && favored.contains(move.target) ? FAVOR : 1)
                * (HotFloor.hot(cell(node.x, (int) Math.ceil(node.y - EPS) - 1, node.z)) ? HotFloor.HURTS : 1);
        if (!edgeCosts.isEmpty()) total += edgeCosts.getOrDefault(List.of(node, move.target), 0.0);
        State nextState = targetAir ? new State(move.target, 0) : epochFor(move.target, total, nextAir);
        if (nextState == null || targetAir && total >= costs.getOrDefault(nextState, Double.POSITIVE_INFINITY)) return;
        Double had = costs.get(nextState);
        if (had != null && total > had) dearer = true;
        if (had != null && dearer && leadsTo(nextState, state)) return;
        costs.put(nextState, total); previous.put(nextState, state);
        takenAlong.put(nextState, taken); edgeHp.put(nextState, move.hp); airUsed.put(nextState, nextAir);
        if (move.leap == null) leaps.remove(nextState); else leaps.put(nextState, move.leap);
        if (charges == 0) thrown.remove(nextState); else thrown.put(nextState, charges);
        if (edits != null) {
            int d = depth.getOrDefault(state, 0);
            if (move.edit == null) plans.remove(nextState); else { plans.put(nextState, move.edit); d++; }
            depth.put(nextState, d);
        }
        states.add(nextState);
        e.next = nextState; e.total = total; e.nextIndex = states.size() - 1;
    }

    /**
     * An underwater place was reached anew at a higher cost, with more air left. From then on costs do not grow along every way, and a hole of air
     * beyond the place could lead back to it: each was the other's way there, and the server followed that round for ever (live tower, January 1).
     */
    private boolean dearer;

    /** The best known way to {@code to} goes through {@code state}. */
    private boolean leadsTo(State state, State to) {
        for (State s = to; s != null; s = previous.get(s)) if (s.equals(state)) return true;
        return false;
    }

    /** The state an underwater place is reached as: cheaper, or dearer with more air left; null when neither. */
    private State epochFor(Node target, double total, double nextAir) {
        var s0 = new State(target, 0);
        Double c0 = costs.get(s0);
        if (c0 == null) return s0;
        double a0 = airUsed.getOrDefault(s0, 0.0);
        if (total < c0 - 1e-9 && nextAir <= a0 + 1e-9) return s0;
        if (nextAir >= a0 - Breath.DESCENT_TICKS_PER_BLOCK) return null;
        var s1 = new State(target, 1);
        Double c1 = costs.get(s1);
        double a1 = c1 == null ? Double.POSITIVE_INFINITY : airUsed.getOrDefault(s1, 0.0);
        return c1 == null || nextAir < a1 - 1e-6 || (Math.abs(nextAir - a1) <= 1e-6 && total < c1 - 1e-9) ? s1 : null;
    }

    /** Counts work about to be done against the stride; true when the stride is used up and the deadline has passed. */
    private boolean outOfTime(int units, long deadline) {
        settledWork += units;
        if (settledWork < FIELD_STRIDE) return false;
        settledWork = 0;
        return System.nanoTime() > deadline;
    }

    /** Settles all that heuristic(s) will ask of the fields, in the order it asks; false when the deadline came first. */
    private boolean priced(State s, long deadline) {
        if (unknownPenalty > 0 && heuristicWeight == 0) return true;
        if (digAware() && !fieldReady(s.node, deadline)) return false;
        if (!riseFieldAware()) return true;
        if (!riseReady(s.node, deadline)) return false;
        Integer floorY = dropFloor(s);
        return floorY == null || riseReady(new Node(s.node.x, floorY, s.node.z), deadline);
    }

    /**
     * Whether this planner, reading the world as it is now, still makes the plain step from one node to the other: the
     * same move generation the search runs, with no planned edit in front of it. A step that needs an edit never holds:
     * the navigator re-checks only plain edges, so an edit's own cells stay the planner's business.
     */
    public boolean holds(Node from, Node to) {
        overlay = null;
        for (var move : moves(new State(from, 0))) if (move.edit == null && move.target.equals(to)) return true;
        return false;
    }

    private GoalSet.Goal goalAt(Node node) { return goals == null ? null : goals.at(node.x, feet(node.y), node.z); }
    private Result reached(State state, double cost) {
        var here = goalAt(state.node);
        return result("reached", state, here == null ? cost : cost + here.end(), false);
    }

    /**
     * A quick look, over by the deadline, for a way that needs no edit, within {@code nodes} places, for the body that could also dig and build:
     * the finished search when it got there for no more than the straight way costs and the cheapest edit, so that no way
     * with an edit in it is cheaper. Otherwise false, and nothing is known.
     */
    public boolean plainWay(int nodes, long deadlineNanos, Map<String, Double> breakCosts) {
        floodVerdict = Flood.OPEN;  // whether the goal can be reached at all is for the full search to say
        var found = advance(nodes, deadlineNanos);
        double edit = EDIT_STEP + breakCosts.values().stream().mapToDouble(Double::doubleValue).reduce(PLACE, Math::min);
        return found.status().equals("reached") && found.cost() <= direct(start, COST_HEURISTIC, false, false, 0) + edit;
    }

    /** The least a partial route must bring, in ticks of the estimate, to be worth walking (Baritone's MIN_DIST_PATH). */
    public static final double PARTIAL_GAIN = MIN_DIST_PATH * COST_HEURISTIC;

    /**
     * The way to the nearest place a search cut short found: the route there, the estimate from the start and from its
     * end, and the goal (of a set, the nearest to that end) the estimate is to. byLine: the terrain between was too much
     * to price, so both estimates are the line's alone, which no estimate of the terrain may be compared with.
     */
    public record Partial(Result result, double from, double left, Node toward, boolean byLine) { }

    /**
     * What a search that ended incomplete (out of nodes) still knows: the route to the node with the least estimate
     * left. The estimate is the search's own, unweighted and of the place alone, so two searches for the same goal
     * from different places measure by the same rule. Null when the search is running, or ended any other way.
     */
    public Partial partial() {
        if (terminal == null || !terminal.status.equals("incomplete")) return null;
        boolean line = digAware() && fieldFlat(start);
        State end = new State(start, 0);
        double left = left(end, line), from = left;
        // the estimate goes by the place alone, and a place is among the states once for each way its blocks could be by then
        var estimates = new HashMap<Node, Double>();
        for (var s : costs.keySet()) {
            // the terrain only adds to the straight line, which is priced at once: one walk that failed took 21 seconds (base in the simulator, January 1)
            if (remaining(s.node) > left && goalAt(s.node) == null || !breathableNode(s.node)) continue;
            double there = estimates.computeIfAbsent(s.node, n -> left(s, line));
            int c = Double.compare(there, left);
            if (c == 0) c = Double.compare(costs.get(s), costs.get(end));
            if (c == 0) c = Integer.compare(s.node.x, end.node.x);
            if (c == 0) c = Double.compare(s.node.y, end.node.y);
            if (c == 0) c = Integer.compare(s.node.z, end.node.z);
            if (c == 0) c = Integer.compare(s.epoch, end.epoch);
            if (c >= 0) continue;
            end = s;
            left = there;
        }
        var chain = chain(end);
        double taken = 0;
        for (int i = 1; i < chain.size(); i++) {
            taken += edgeHp.getOrDefault(chain.get(i), 0.0);
            if (FallDamage.leaves(fall, taken)) continue;
            chain = new ArrayList<>(chain.subList(0, i));
            break;
        }
        State cutEnd = chain.get(chain.size() - 1);
        var result = buildResult("incomplete", chain, costs.get(cutEnd));
        // A route whose falls add up to too much ends before the place it was cut for.
        Node last = result.route.getLast();
        return new Partial(result, from, left(cutEnd, line), toward(last), line);
    }
    private Node toward(Node node) {
        if (goals == null) return goal;
        var near = goals.nearest(node, (h, rise) -> COST_HEURISTIC * h + vertical(node, rise, h, false, false, 0));
        return new Node(near.x(), near.y(), near.z());
    }
    private double left(State s, boolean line) {
        Node node = s.node;
        double h = remaining(node);
        if (line) return atGoal(node, h);
        if (digAware()) h = Math.max(h, field(node, 0));
        if (riseFieldAware()) h = Math.max(h, riseField(node));
        return atGoal(node, h);
    }
    /** At a goal what is left is at most what ending there costs. */
    private double atGoal(Node node, double h) {
        var here = goalAt(node);
        return here == null ? h : Math.min(h, here.end());
    }

    // Partial-route estimate (remaining(node, 1)): walk rate when planning
    // through unknown space, else the Baritone heuristic.
    private double closeness(Node node) {
        return ticks ? (unknownPenalty > 0 ? direct(node, WALK, false, false, 0) : remaining(node)) : distance(node);
    }
    /** Straight to the goal at this many ticks a block, up or down included; to the nearest of a set, its price included. */
    private double direct(Node node, double rate, boolean exitEstimate, boolean buried, int edited) {
        if (goals == null) return rate * horizontal(node) + vertical(node, exitEstimate, buried, edited);
        return goals.least(node, (h, rise) -> rate * h + vertical(node, rise, h, exitEstimate, buried, edited));
    }
    private double horizontal(Node node) {
        double ax = Math.abs(node.x - goal.x), az = Math.abs(node.z - goal.z);
        double h = Math.max(0, (baritoneSearch ? Math.abs(ax - az) + Math.min(ax, az) * SQRT2 : Math.hypot(ax, az)) - radius);
        return reach == null ? h : Math.max(0, h + radius - reach);
    }
    private double vertical(Node node, boolean exitEstimate, boolean buried, int edited) {
        double rise = goal.y - node.y;
        if (region()) {
            rise = goal.y - feet(node.y);
            rise = Math.copySign(Math.max(0, Math.abs(rise) - band), rise);
        }
        if (reach != null) {
            rise -= 1.12;
            rise = Math.copySign(Math.max(0, Math.abs(rise) - reach), rise);
        }
        return vertical(node, rise, horizontal(node), exitEstimate, buried, edited);
    }
    private double vertical(Node node, double rise, double h, boolean exitEstimate, boolean buried, int edited) {
        if (buried && rise > 0) return rise * DIG_RISE;
        double v = rise > 0 ? rise * JUMP : -rise * fallTicks(2) / 2;
        // The terrain field (digAware) prices digging down without solidBelow's column overshoot.
        if (rise < 0 && edits != null && edits.stepEdits && !digAware()) v += solidBelow(node, (int) Math.ceil(-rise), edited);
        if (exitEstimate && rise > h) v += (rise - h) * WALK;
        return v;
    }
    /** Dig price (edit, break, chain) of n known breakable blocks straight below the node, else 0. Without it a buried
     *  goal is priced at the fall rate and the search floods the surface (run 20261112T033141102600Z).
     *  ponytail: column only; a cave beside it is reachable more cheaply, so the estimate may overshoot. */
    private double solidBelow(Node node, int n, int d) {
        double cheapest = edits.breakCosts.values().stream().mapToDouble(Double::doubleValue).min().orElse(0);
        int top = (int) Math.floor(node.y) - 1;
        for (int y = top; y > top - n; y--) {
            var c = cell(node.x, y, node.z);
            if (!fullDry(c) || !edits.breakCosts.containsKey(c.get("block"))) return 0;
        }
        return n * (EDIT_STEP + cheapest) + EDIT_CHAIN * (n * d + n * (n - 1) / 2.0);
    }
    private static final int CHUNK = 16, MOST_CHUNKS = 2048;
    /** What {@link #beyondEdge()} came to; NaN until it is asked. */
    private double beyond = Double.NaN;
    /**
     * For a goal past the loaded ground: the least that the unloaded rest costs more, as {@link #exitRemainder} prices it,
     * than the straight line the estimate goes by. Every loaded cell has it before it, so it leaves their order alone; but
     * without it the cells all over the loaded ground looked cheaper than the edge, and the search went through them all
     * before it took the edge (6,841 nodes for 144 blocks of open sea). 0 for a goal on loaded ground.
     */
    private double beyondEdge() {
        if (Double.isNaN(beyond)) beyond = ticks && unknownPenalty > 0 ? leastBeyond() : 0;
        return beyond;
    }
    private double leastBeyond() {
        List<Node> ends = new ArrayList<>();
        if (goals == null) ends.add(goal);
        else for (var g : goals.all()) ends.add(new Node(g.x(), g.y(), g.z()));
        for (var end : ends) if (baseCell(end.x, (int) Math.floor(end.y), end.z) != null) return 0;
        double rate = baritoneSearch ? COST_HEURISTIC : SPRINT, least = Double.POSITIVE_INFINITY;
        int y = (int) Math.floor(start.y);
        var seen = new HashSet<Long>();
        var open = new ArrayDeque<int[]>();
        int[] first = {Math.floorDiv(start.x, CHUNK), Math.floorDiv(start.z, CHUNK)};
        open.add(first);
        seen.add(key(first[0], 0, first[1]));
        while (!open.isEmpty()) {
            int[] chunk = open.poll();
            int west = chunk[0] * CHUNK, north = chunk[1] * CHUNK;
            for (var end : ends) {
                var nearest = new Node(Math.clamp(end.x, west, west + CHUNK - 1), end.y, Math.clamp(end.z, north, north + CHUNK - 1));
                least = Math.min(least, unknownPenalty * direct(nearest, WALK, false, false, 0) - direct(nearest, rate, false, false, 0));
            }
            for (var d : DIRECTIONS) {
                int x = chunk[0] + d[0], z = chunk[1] + d[1];
                if (seen.contains(key(x, 0, z)) || baseCell(x * CHUNK + CHUNK / 2, y, z * CHUNK + CHUNK / 2) == null) continue;
                if (seen.size() >= MOST_CHUNKS) return 0; // where the loaded ground ends is not known
                seen.add(key(x, 0, z));
                open.add(new int[]{x, z});
            }
        }
        return Math.max(0, least);
    }
    /** The unknown remainder from a frontier node, at the unknown penalty (D3). */
    private double exitRemainder(State s) {
        Node node = s.node;
        int edited = depth.getOrDefault(s, 0);
        double walk = ticks ? unknownPenalty * direct(node, WALK, true, buried(node), edited) : unknownPenalty * distance(node);
        // Under rock the unknown is dug, not walked: never cheaper than the relaxed dig estimate (run 20261113T174328610209Z).
        if (exitDug(node)) return Math.max(walk, field(node, edited) + EDIT_STEP);
        return walk;
    }
    private boolean exitDug(Node node) {
        return digAware() && coveredAbove(node.x, (int) Math.floor(node.y) + 1, node.z);
    }
    /** Known solid non-foliage cover over the node with no known air above it, below goal height. */
    private boolean buried(Node node) {
        boolean covered = false;
        for (int y = (int) Math.floor(node.y) + 2; y < Math.floor(goalLow()); y++) {
            var cell = cell(node.x, y, node.z);
            if (cell == null) continue;
            if (!boxes(cell).isEmpty() && !foliage(cell)) covered = true;
            else if (covered) return false;
        }
        return covered;
    }
    /** A known node whose moves read unknown cells, outside the always-refreshed start box. */
    private boolean frontierNode(Node node) {
        int fy = (int) Math.floor(node.y), low = fy - Math.max(maxDrop, extra ? 1 : 0) - 1, high = fy + (extra ? 4 : 3);
        for (var d : DIRECTIONS) {
            int cx = node.x + d[0], cz = node.z + d[1];
            long key = (((long) cx & 0xFFFFF) << 44) | (((long) cz & 0xFFFFF) << 24)
                    | (((long) low & 0xFFF) << 12) | ((long) high & 0xFFF);
            Boolean unknown = unknownColumns.get(key);
            if (unknown == null) { unknown = columnUnknown(cx, cz, low, high); unknownColumns.put(key, unknown); }
            if (unknown) return true;
        }
        return false;
    }
    private boolean columnUnknown(int cx, int cz, int low, int high) {
        boolean near = Math.abs(cx - start.x) <= NEAR_H && Math.abs(cz - start.z) <= NEAR_H;
        int sy = (int) Math.floor(start.y);
        for (int cy = low; cy < high; cy++) {
            if (near && Math.abs(cy - sy) <= NEAR_V) continue;
            if (cell(cx, cy, cz) == null) return true;
        }
        return false;
    }

    private List<State> chain(State end) {
        var list = new ArrayList<State>();
        for (State s = end; s != null; s = previous.get(s)) list.add(s);
        Collections.reverse(list);
        return list;
    }

    private Result result(String status, State end, double cost, boolean applyTrim) {
        var list = chain(end);
        // takenAlong is stored per state when its best path is set; a state reopened by a cheaper arrival later leaves
        // its descendants with the old total. Re-add the falls along the route actually returned, and cut it before
        // the edge that would leave too little health: the navigator replans from there with the body's real health.
        double taken = 0;
        for (int i = 1; i < list.size(); i++) {
            taken += edgeHp.getOrDefault(list.get(i), 0.0);
            if (FallDamage.leaves(fall, taken)) continue;
            list = new ArrayList<>(list.subList(0, i));
            status = "incomplete";
            cost = costs.get(list.get(i - 1));
            break;
        }
        if (applyTrim && baritoneSearch && list.size() >= CUTOFF_MIN) {
            list = new ArrayList<>(list.subList(0, Math.max(2, (int) (list.size() * CUTOFF_FACTOR))));
            cost = costs.get(list.get(list.size() - 1));
        }
        return buildResult(status, list, cost);
    }

    private Result buildResult(String status, List<State> list, double cost) {
        var route = new ArrayList<Node>(list.size());
        var steps = new ArrayList<Edit>();
        var leaped = new ArrayList<Leaped>();
        for (int i = 0; i < list.size(); i++) {
            var s = list.get(i);
            route.add(s.node);
            if (i > 0) {
                var edit = plans.get(s);
                if (edit != null && edit.source.equals(list.get(i - 1).node)) steps.add(edit);
                if (leaps.containsKey(s)) leaped.add(new Leaped(list.get(i - 1).node, s.node, leaps.get(s)));
            }
        }
        return new Result(status, route, expanded, cost, steps, leaped);
    }

    // Goal: horizontal disk of the radius at exact standing height, or a region of cells (withRegion).
    double distance(Node node) {
        if (reach != null) {
            if (!avoidStances.contains(node) && interacts(node)) return 0;
            return Math.max(1e-9, Math.sqrt(sq(node.x - goal.x) + sq(node.y + 1.12 - goal.y)
                    + sq(node.z - goal.z)) - reach);
        }
        if (region()) {
            int dx = node.x - goal.x, dy = feet(node.y) - feet(goal.y), dz = node.z - goal.z;
            return goalCell(dx, dy, dz, 0) ? 0 : Math.max(1e-9, Math.max(Math.hypot(dx, dz) - radius, Math.abs(dy) - band));
        }
        return Math.max(Math.max(0, Math.hypot(node.x - goal.x, node.z - goal.z) - radius), Math.abs(node.y - goal.y));
    }

    private static boolean segmentHitsBox(double sx, double sy, double sz, double dx, double dy, double dz,
                                          int cx, int cy, int cz, Object box) {
        double tmin = 0, tmax = 1;
        double[] lo = {cx + at(box, 0), cy + at(box, 1), cz + at(box, 2)};
        double[] hi = {cx + at(box, 3), cy + at(box, 4), cz + at(box, 5)};
        double[] s = {sx, sy, sz}, d = {dx, dy, dz};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-12) {
                if (s[i] < lo[i] || s[i] > hi[i]) return false;
            } else {
                double t1 = (lo[i] - s[i]) / d[i], t2 = (hi[i] - s[i]) / d[i];
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }
        }
        return true;
    }

    private boolean interacts(Node node) {
        double ex = node.x + .5, ey = node.y + 1.62, ez = node.z + .5;
        double dx = goal.x + .5 - ex, dy = goal.y + .5 - ey, dz = goal.z + .5 - ez;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance > reach) return false;
        int steps = Math.max(1, (int)Math.ceil(distance / .1));
        int exCell = (int)Math.floor(ex), eyCell = (int)Math.floor(ey), ezCell = (int)Math.floor(ez);
        for (int i = 0; i < steps; i++) {
            int x = (int)Math.floor(ex + dx * i / steps), y = (int)Math.floor(ey + dy * i / steps);
            int z = (int)Math.floor(ez + dz * i / steps);
            if (x == goal.x && y == goal.y && z == goal.z) return true;
            var c = cell(x, y, z);
            if (c == null) return false;
            var bs = boxes(c);
            if (x == exCell && y == eyCell && z == ezCell && scaffolding(c) && !bs.isEmpty()) {
                boolean hit = false;
                for (var box : bs) if (segmentHitsBox(ex, ey, ez, dx, dy, dz, x, y, z, box)) { hit = true; break; }
                if (hit) return false;
                continue;
            }
            if (!bs.isEmpty()) return false;
        }
        return true;
    }

    private double survival(Node node, double edge) {
        if (hazardPenalty != 0 && integral(node.y)) {
            boolean hazard = false;
            for (var d : DIRECTIONS) for (int y = (int)node.y - 1; y <= (int)node.y; y++) {
                var c = baseCell(node.x + d[0], y, node.z + d[1]);
                if (c != null && (HAZARDS.contains(c.get("block")) || String.valueOf(c.get("fluid")).contains("lava"))) hazard = true;
            }
            if (hazard) edge += hazardPenalty;
        }
        if (!stanceCosts.isEmpty()) edge += stanceCosts.getOrDefault(key(node.x, (int) Math.floor(node.y + EPS), node.z), 0.0);
        if (mobCoefficient != 1) for (var t : threats) {
            if (sq(node.x - t[0]) + sq(node.y - t[1]) + sq(node.z - t[2]) <= sq(mobRadius)) {
                edge *= mobCoefficient; break;
            }
        }
        return edge;
    }

    // Baritone GoalXZ octile heuristic x COST_HEURISTIC plus GoalYLevel.
    double remaining(Node node) {
        if (!ticks) return distance(node);
        return direct(node, baritoneSearch ? COST_HEURISTIC : SPRINT, false, false, 0);
    }
    private double heuristic(State s) {
        return (heuristicWeight == 0 ? 1 : heuristicWeight) * estimate(s.node, depth.getOrDefault(s, 0), s);
    }
    private double estimate(Node node, int edited, State s) {
        if (unknownPenalty > 0 && heuristicWeight == 0)
            return ticks ? unknownPenalty * direct(node, WALK, false, false, edited) : unknownPenalty * distance(node);
        double h = ticks ? direct(node, baritoneSearch ? COST_HEURISTIC : SPRINT, false, false, edited) : distance(node);
        if (beyondEdge() > 0 && cell(node.x, (int) Math.floor(node.y), node.z) != null) h += beyondEdge();
        if (digAware()) h = Math.max(h, field(node, edited));
        if (riseFieldAware()) h = Math.max(h, riseFieldFor(s));
        return atGoal(node, h);
    }
    private double riseFieldFor(State s) {
        Node node = s.node;
        double direct = riseField(node);
        Integer floorY = dropFloor(s);
        if (floorY == null) return direct;
        return Math.min(direct, (node.y - floorY) * LADDER_DOWN + riseField(new Node(node.x, floorY, node.z)));
    }
    /** The foot of the dropped scaffold column the state is in, or null when it is in none or already below it. */
    private Integer dropFloor(State s) {
        var dropState = activeScaffoldDropState(s);
        var drop = dropState == null ? null : plans.get(dropState);
        if (drop == null) return null;
        int floorY = drop.places.get(SCAFFOLD_DROP_CRANE)[1];
        return s.node.y >= floorY ? floorY : null;
    }

    // --- rise/gap/drop bound: lazy 3D backward Dijkstra from the goal ---
    // Replaces the old 2D column-scan riseNeed/riseInit/gapInit heuristic, which collapsed all y < goal.y
    // into a single layer and stopped at any box top (walls, roof edges), pricing ground nodes beside a
    // wall/roof as 0 placements and flooding the 4000-node cap (pillar_to, climb, reach-out). The 3D lazy
    // Dijkstra works like field(): it expands backward from the goal over passable cells (x, y, z), pricing
    // walking, climbing, dropping, pillaring, bridging/stacking, and scaffold_drop, settling only as far as
    // A* queries (no fixed box-edge leak).
    static final int RISE_BUDGET = 60_000, RISE_MARGIN_H = 48, RISE_MARGIN_V = 16, SCAFFOLD_DROP_MAX = 32;
    /** The first places of a scaffold drop build its crane; the rest fall down the shaft. */
    public static final int SCAFFOLD_DROP_CRANE = 5;
    private PriorityQueue<double[]> riseQueue;  // {distance, x, y, z}
    private final CellNumbers riseDistance = new CellNumbers(), riseTentative = new CellNumbers();
    private final CellNumbers riseEditCount = new CellNumbers();
    private int riseX0, riseX1, riseY0, riseY1, riseZ0, riseZ1;
    private double riseBoundaryMin = INF;
    private Boolean gapOn;

    private boolean riseAware() {
        return riseAware(goal.x, goalLow(), goal.z);
    }
    private boolean riseAware(int x, double low, int z) {
        return ticks && reach == null && edits != null && (edits.allowPlace || edits.allowPillar)
                && (low > start.y + 1 || (low > start.y + EPS && !naturalSupport(x, feet(low), z)));
    }
    private boolean gapAware() {
        return ticks && reach == null && edits != null && (edits.allowPlace || edits.allowBridge) && (goals != null || integral(goal.y));
    }
    private boolean dropAware() { return dropAware(goalHigh()); }
    private boolean dropAware(double high) {
        return ticks && reach == null && extra && edits != null && edits.allowPlace
                && edits.scaffoldSupply >= SCAFFOLD_DROP_CRANE + 2
                && edits.placeBudget >= SCAFFOLD_DROP_CRANE + 2 && high < start.y - maxDrop;
    }
    private boolean riseFieldAware() {
        if (gapOn == null) gapOn = goals != null ? allNeedPlaces()
                : riseAware() || dropAware() || (gapAware() && linePlaces(goal.x, goal.z, goalLow(), goalHigh()) > 0);
        return gapOn;
    }
    /** One goal of a set that a walk needs no block for is one the plain estimate already serves. */
    private boolean allNeedPlaces() {
        for (var g : goals.all())
            if (!riseAware(g.x(), g.y(), g.z()) && !dropAware(g.y()) && !(gapAware() && linePlaces(g.x(), g.z(), g.y(), g.y()) > 0)) return false;
        return true;
    }
    private double riseRate() { return baritoneSearch ? COST_HEURISTIC : SPRINT; }
    private boolean naturalSupport(int x, int y, int z) {
        var below = baseCell(x, y - 1, z);
        var feet = baseCell(x, y, z);
        if (below == null || feet == null) return unknownPenalty > 0;
        // Lava bears nobody: priced as a floor, a lava sea was crossed for the price of a walk.
        return !boxes(below).isEmpty() || climbable(below) || !dry(below) && !lava(below)
                || !boxes(feet).isEmpty() || climbable(feet) || !dry(feet) && !lava(feet);
    }
    private int linePlaces(int gx, int gz, double low, double high) {
        // The line runs at the goal's level, in a region's band at the one nearest the start.
        int gy = Math.clamp(feet(start.y), feet(low), feet(high)), steps = Math.max(Math.abs(gx - start.x), Math.abs(gz - start.z));
        int count = 0, lx = start.x, lz = start.z;
        for (int t = 1; t <= steps; t++) {
            int x = (int) Math.round(start.x + (gx - start.x) * (double) t / steps);
            int z = (int) Math.round(start.z + (gz - start.z) * (double) t / steps);
            if (x == lx && z == lz) continue;
            lx = x; lz = z;
            if (!naturalSupport(x, gy, z)) count++;
        }
        return count;
    }
    private static boolean lava(Map<String, Object> c) {
        return c != null && String.valueOf(c.get("fluid")).contains("lava");
    }
    private boolean risePassable(int x, int y, int z) {
        if (x == start.x && z == start.z && y == (int) Math.floor(start.y + EPS)) return true;
        if (!edits.breakCosts.isEmpty()) return enterCost(x, y, z) < INF && enterCost(x, y + 1, z) < INF;
        var c0 = baseCell(x, y, z);
        var c1 = baseCell(x, y + 1, z);
        if (c0 == null || c1 == null) return unknownPenalty > 0;
        return !fullDry(c0) && !lava(c0) && !fullDry(c1) && !lava(c1);
    }
    private boolean canPlaceSupport(int x, int y, int z) {
        if (!edits.allowPlace || edits.placeSupply <= 0 || edits.placeBudget <= 0) return false;
        if (edits.keeps(x, y - 1, z)) return false;
        var below = baseCell(x, y - 1, z);
        return fillable(below) && !edits.protectedBlocks.contains(below.get("block"));
    }
    /** Smallest stack height k in 1..maxStack resting on sturdy below (x, y-1, z), or 0. */
    private int stackDepth(int x, int y, int z) {
        int limit = Math.min(edits.maxStack, Math.min(edits.placeBudget, edits.placeSupply));
        for (int k = 1; k <= limit; k++) {
            int py = y - k;
            if (edits.keeps(x, py, z)) return 0;
            var c = baseCell(x, py, z);
            if (!fillable(c) || edits.protectedBlocks.contains(c.get("block"))) return 0;
            var under = baseCell(x, py - 1, z);
            if (under != null && sturdy(under)) return k;
        }
        return 0;
    }
    private double minPlace() { return PLACE + (edits.scaffoldSupply == 0 ? SOLID_PLACE : 0); }
    /**
     * Ticks of placing the block under a step up to (x, y, z), INF when none can be: like planEdit, down from there to
     * the first block with something to place it against, a floor under it or a wall beside it (anchored). Scaffolding on
     * a wall alone falls, so there the block is a solid one. Priced as placed in mid-air, every column beside a tower was
     * as good as the tower's, and one was climbed a column short of its goal (run 20261201T054338963199Z).
     */
    private double stepUpFooting(int x, int y, int z) {
        int limit = Math.min(edits.maxStack, Math.min(edits.placeBudget, edits.placeSupply));
        double above = 0;
        for (int py = y - 1; py >= y - limit; py--) {
            var c = baseCell(x, py, z);
            if (edits.keeps(x, py, z) || !fillable(c)
                    || edits.protectedBlocks.contains(c.get("block"))) return INF;
            var under = baseCell(x, py - 1, z);
            if (under != null && sturdy(under)) return above + minPlace();
            if (under != null && edits.allowBridge) {
                boolean wall = false, held = false;
                for (var d : DIRECTIONS) {
                    var beside = baseCell(x + d[0], py, z + d[1]);
                    wall |= fullDry(beside);
                    held |= edits.scaffoldSupply > 0 && scaffolding(beside);
                }
                if (wall && !held && edits.solidSupply() == 0) return INF;
                if (wall) return above + PLACE + BRIDGE_PLACE + (held ? 0 : SOLID_PLACE);
            }
            above += minPlace() + STACK_PLACE;
        }
        return INF;
    }
    /** Settles the rise field up to the cell (or its budget); false when the deadline came first. */
    private boolean settleRise(long k, long deadline) {
        if (riseQueue == null) riseFieldInit();
        while (!riseDistance.containsKey(k) && !riseQueue.isEmpty() && riseDistance.size() < RISE_BUDGET) {
            if (outOfTime(1, deadline)) return false;
            riseFieldSettle();
        }
        return true;
    }
    private boolean insideRise(Node node, int ny) {
        return node.x >= riseX0 && node.x <= riseX1 && node.z >= riseZ0 && node.z <= riseZ1 && ny >= riseY0 && ny <= riseY1;
    }
    private Node clampRise(Node node, int ny) {
        return new Node(Math.max(riseX0, Math.min(riseX1, node.x)),
                Math.max(riseY0, Math.min(riseY1, ny)), Math.max(riseZ0, Math.min(riseZ1, node.z)));
    }
    /** Settles what riseField(node) asks for, slice by slice; false when the deadline came first. */
    private boolean riseReady(Node node, long deadline) {
        int ny = (int) Math.floor(node.y + EPS);
        long k = key(node.x, ny, node.z);
        if (!settleRise(k, deadline)) return false;
        return riseDistance.containsKey(k) || insideRise(node, ny) || riseReady(clampRise(node, ny), deadline);
    }
    private double riseField(Node node) {
        int ny = (int) Math.floor(node.y + EPS);
        long k = key(node.x, ny, node.z);
        settleRise(k, Long.MAX_VALUE);
        double d = riseDistance.get(k);
        if (!Double.isNaN(d)) return d;
        boolean inside = insideRise(node, ny);
        if (inside && !riseQueue.isEmpty()) return riseQueue.peek()[0];
        if (inside) return riseBoundaryMin < INF ? riseBoundaryMin : 1e6;
        var clamp = clampRise(node, ny);
        int dx = Math.abs(clamp.x - node.x), dz = Math.abs(clamp.z - node.z);
        double walk = riseRate() * (Math.max(dx, dz) + (SQRT2 - 1) * Math.min(dx, dz));
        return Math.max(0, riseField(clamp) - walk);
    }
    private boolean riseDive;
    private void riseFieldInit() {
        riseDive = false;
        riseQueue = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        int sy = feet(start.y), gy = feet(goal.y), h = Math.max(band, 0);
        if (goals != null) {
            riseX0 = Math.min(start.x, goals.lowX()) - RISE_MARGIN_H; riseX1 = Math.max(start.x, goals.highX()) + RISE_MARGIN_H;
            riseZ0 = Math.min(start.z, goals.lowZ()) - RISE_MARGIN_H; riseZ1 = Math.max(start.z, goals.highZ()) + RISE_MARGIN_H;
            riseY0 = Math.min(sy, goals.lowY()) - RISE_MARGIN_V; riseY1 = Math.max(sy, goals.highY()) + RISE_MARGIN_V;
            for (var g : goals.all()) if (risePassable(g.x(), g.y(), g.z())) {
                riseDive |= wet(g.x(), g.y() + 1, g.z());
                riseRelax(g.x(), g.y(), g.z(), g.price(), 0);
            }
            return;
        }
        riseX0 = Math.min(start.x, goal.x) - RISE_MARGIN_H; riseX1 = Math.max(start.x, goal.x) + RISE_MARGIN_H;
        riseZ0 = Math.min(start.z, goal.z) - RISE_MARGIN_H; riseZ1 = Math.max(start.z, goal.z) + RISE_MARGIN_H;
        riseY0 = Math.min(sy, gy - h) - RISE_MARGIN_V; riseY1 = Math.max(sy, gy + h) + RISE_MARGIN_V;
        int r = (int) Math.ceil(radius);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int dy = -h; dy <= h; dy++) {
            if (!goalCell(dx, dy, dz, EPS)) continue;
            int x = goal.x + dx, y = gy + dy, z = goal.z + dz;
            if (x < riseX0 || x > riseX1 || z < riseZ0 || z > riseZ1) continue;
            if (!risePassable(x, y, z)) continue;
            riseDive |= wet(x, y + 1, z);
            long k = key(x, y, z);
            riseTentative.put(k, 0.0);
            riseEditCount.put(k, 0);
            riseQueue.add(new double[]{0, x, y, z});
        }
    }
    private void riseRelax(int cx, int cy, int cz, double total, int editCount) {
        if (cx < riseX0 || cx > riseX1 || cz < riseZ0 || cz > riseZ1 || cy < riseY0 || cy > riseY1) return;
        long ck = key(cx, cy, cz);
        if (riseDistance.containsKey(ck)) return;
        if (total < riseTentative.getOrDefault(ck, INF)) {
            riseTentative.put(ck, total);
            riseEditCount.put(ck, editCount);
            riseQueue.add(new double[]{total, cx, cy, cz});
        }
    }
    private void riseFieldSettle() {
        var entry = riseQueue.poll();
        int x = (int) entry[1], y = (int) entry[2], z = (int) entry[3];
        long k = key(x, y, z);
        double v = entry[0];
        if (!riseDistance.add(k, v)) return;
        if (x == riseX0 || x == riseX1 || z == riseZ0 || z == riseZ1 || y == riseY0 || y == riseY1)
            riseBoundaryMin = Math.min(riseBoundaryMin, v);
        int e = (int) riseEditCount.getOrDefault(k, 0);
        boolean supported = naturalSupport(x, y, z);
        boolean canPlace = !supported && canPlaceSupport(x, y, z);
        if (!supported && !canPlace) return;
        double rate = riseRate();
        double minPlace = minPlace();
        double riseMove = Math.max(JUMP, WALK) + (baritoneSearch ? JUMP_PENALTY : 0);
        boolean canBreak = !edits.breakCosts.isEmpty();
        double digFeet = canBreak ? enterCost(x, y, z) : 0;
        double digHead = canBreak ? enterCost(x, y + 1, z) : 0;
        if (digFeet == INF || digHead == INF) return;
        double horizPlace = INF, stepUpPlace = INF;
        if (!supported && edits.stepEdits && canPlace) {
            int sd = stackDepth(x, y, z);
            if (edits.allowBridge) {
                var under = baseCell(x, y - 2, z);
                double bridge = under != null && !sturdy(under) ? BRIDGE_PLACE : 0;
                horizPlace = EDIT_STEP + minPlace + bridge + EDIT_CHAIN * e;
                stepUpPlace = EDIT_STEP + stepUpFooting(x, y, z) + EDIT_CHAIN * e;
                // With no pillar the block is put on one placed before it.
                if (stepUpPlace == INF && !edits.allowPillar) stepUpPlace = horizPlace;
            } else if (sd > 0) {
                horizPlace = EDIT_STEP + sd * minPlace + STACK_PLACE * (sd - 1) + EDIT_CHAIN * e;
                stepUpPlace = horizPlace;
            }
        }
        // 1. Cardinal level (dy = 0) and step-up (c at y-1 -> s at y)
        boolean unknownS = baseCell(x, y, z) == null || baseCell(x, y + 1, z) == null || baseCell(x, y - 1, z) == null;
        double walkStep = unknownS && unknownPenalty > 0 ? unknownPenalty * WALK : rate;
        double digBoth = digFeet + digHead;
        for (var d : DIRECTIONS) {
            int cx = x + d[0], cz = z + d[1];
            if (risePassable(cx, y, cz)) {
                if (supported) {
                    boolean dig = digBoth > 0;
                    double extraDig = dig ? EDIT_STEP + digBoth + EDIT_CHAIN * e : 0;
                    riseRelax(cx, y, cz, v + walkStep + extraDig, e + (dig ? 1 : 0));
                } else if (horizPlace < INF) {
                    riseRelax(cx, y, cz, v + rate + horizPlace + digBoth, e + 1);
                }
            }
            if (risePassable(cx, y - 1, cz)) {
                if (supported) {
                    boolean dig = digBoth > 0;
                    double extraDig = dig ? EDIT_STEP + digBoth + EDIT_CHAIN * e : 0;
                    double step = unknownS && unknownPenalty > 0 ? unknownPenalty * (WALK + JUMP) : (dig ? riseMove : rate);
                    riseRelax(cx, y - 1, cz, v + step + extraDig, e + (dig ? 1 : 0));
                } else if (stepUpPlace < INF) {
                    riseRelax(cx, y - 1, cz, v + riseMove + stepUpPlace + digBoth, e + 1);
                }
            }
        }
        // 2. Diagonals (dy = 0, never place or dig)
        if (diagonals && supported && digBoth == 0) {
            for (var d : DIAGONALS) {
                int cx = x + d[0], cz = z + d[1];
                if (!risePassable(cx, y, cz)) continue;
                boolean s1 = risePassable(x + d[0], y, z), s2 = risePassable(x, y, z + d[1]);
                if (baritoneDiagonal ? (s1 || s2) : (s1 && s2))
                    riseRelax(cx, y, cz, v + walkStep * SQRT2, e);
            }
        }
        // 3. Gap jumps (dy = 0, land on natural support; every crossed cell must be passable, never through a wall)
        if (maxGap > 0 && supported && digBoth == 0 && !unknownS) {
            for (var d : DIRECTIONS) for (int w = 1; w <= maxGap; w++) {
                if (w > 1 && !sprint) continue;
                if (!risePassable(x + d[0] * w, y, z + d[1] * w)) break;
                int cx = x + d[0] * (w + 1), cz = z + d[1] * (w + 1);
                if (risePassable(cx, y, cz)) riseRelax(cx, y, cz, v + WALK * (w + 1), e);
            }
        }
        // A launch off a wind charge onto s
        if (windCharges > 0 && supported && digBoth == 0) for (var d : DIRECTIONS) {
            for (int up = Leap.WIND_MIN; up <= Leap.windMax() && empty(baseCell(x + d[0], y - up + 2, z + d[1])); up++)
                if (risePassable(x + d[0], y - up, z + d[1])) riseRelax(x + d[0], y - up, z + d[1], v + WIND_TICKS + WIND_CHARGE, e);
        }
        // 4. Vertical rise in same column: climb, swim, or pillar (c = (x, y-1, z) -> s = (x, y, z))
        if (risePassable(x, y - 1, z)) {
            var cBelow = baseCell(x, y - 1, z);
            if (digHead == 0 && climb && climbable(cBelow))
                riseRelax(x, y - 1, z, v + LADDER_UP, e);
            else if (digHead == 0 && swim && cBelow != null && baseCell(x, y, z) != null
                    && (!dry(cBelow) || !dry(baseCell(x, y, z))))
                riseRelax(x, y - 1, z, v + SWIM, e);
            else if (unknownPenalty > 0 && (cBelow == null || unknownS))
                riseRelax(x, y - 1, z, v + unknownPenalty * (JUMP + WALK), e);
            if (extra && edits.allowPillar && canPlace && digHead == 0) {
                var h1 = baseCell(x, y + 1, z);
                var h2 = baseCell(x, y + 2, z);
                if (h1 != null && !fullDry(h1) && h2 != null && !fullDry(h2))
                    riseRelax(x, y - 1, z, v + JUMP + JUMP_PENALTY + EDIT_STEP + minPlace + EDIT_CHAIN * e, e + 1);
            }
        }
        // 5. Drops into supported s: cardinal step-down, water landing, climb-down, downward dig
        if (supported) {
            var sCell = baseCell(x, y, z);
            boolean wetLanding = swim && sCell != null && dry(sCell) && water(baseCell(x, y - 1, z), true);
            int dropCap = wetLanding ? LANDING_MAX : maxDrop;
            for (int h = 1; h <= dropCap; h++) {
                if (!canBreak && fullDry(baseCell(x, y + h + 1, z))) break;
                // The price of a fall onto an ordinary block. A water landing hurts nothing; an unknown landing is
                // priced like any (the bound only has to stay below the real route). A fall the body could not take
                // alone is not offered, exactly as the search refuses its edge; a soft landing the field cannot see
                // may make the true route cheaper, which the field then overestimates (rare, and only a heuristic).
                double hp = wetLanding ? 0 : FallDamage.damage(h, null, fall);
                boolean pour = waterBucket && hp > 0 && Leap.survivesMiss(h, null, fall);
                if (hp > 0 && !pour && (harmless || !FallDamage.leaves(fall, hp))) continue;
                double dropCost = unknownS && unknownPenalty > 0
                        ? unknownPenalty * (WALK + fallTicks(h))
                        : wetLanding && h > maxDrop
                        ? WALK_OFF + fallTicks(h)
                        : (h == 1 ? rate : WALK_OFF + Math.max(fallTicks(h), CENTER_AFTER_FALL)
                                + (pour ? Math.min(CLUTCH_EXTRA, harmless ? CLUTCH_EXTRA : hp * HURT_TICKS_PER_POINT) : hp * HURT_TICKS_PER_POINT));
                for (var d : DIRECTIONS) {
                    int cx = x + d[0], cz = z + d[1];
                    if (risePassable(cx, y + h, cz)) {
                        if (h == 1 && digFeet > 0) {
                            // descend edit breaks target column
                            riseRelax(cx, y + 1, cz, v + heightCost(-1) + EDIT_STEP + digFeet + digHead + EDIT_CHAIN * e, e + 1);
                        } else if (digBoth == 0) {
                            riseRelax(cx, y + h, cz, v + dropCost, e);
                        }
                    }
                }
            }
            if (risePassable(x, y + 1, z)) {
                var above = baseCell(x, y + 1, z);
                if (digFeet == 0 && climb && (climbable(sCell) || climbable(above)))
                    riseRelax(x, y + 1, z, v + LADDER_DOWN, e);
                else if (digFeet == 0 && swim && riseDive && wadeable(sCell) && above != null && !fullDry(above) && !lava(above)
                        && !HAZARDS.contains(above.get("block")))
                    riseRelax(x, y + 1, z, v + SWIM_DOWN, e);
                else if (unknownPenalty > 0 && (sCell == null || above == null))
                    riseRelax(x, y + 1, z, v + unknownPenalty * fallTicks(2) / 2, e);
                if (extra && canBreak && digFeet > 0)
                    riseRelax(x, y + 1, z, v + fallTicks(1) + EDIT_STEP + digFeet + EDIT_CHAIN * e, e + 1);
            }
            // 6. Reverse scaffold_drop: a column of empty unprotected air rising from supported floor s
            // to a solid rim cell c beside the shaft top lets c build the 5-block overhang crane, drop
            // scaffolding through its DOWN face (distance 7 -> falls & stacks), and sneak-descend to s.
            if (extra && edits.allowPlace && edits.scaffoldSupply >= SCAFFOLD_DROP_CRANE + 2
                    && edits.placeBudget >= SCAFFOLD_DROP_CRANE + 2
                    && digBoth == 0 && (y < (int) Math.floor(start.y + EPS) || dropAware())
                    && empty(sCell) && sturdy(baseCell(x, y - 1, z)) && !HAZARDS.contains(baseCell(x, y - 1, z).get("block"))) {
                int maxDepth = Math.min(edits.scaffoldSupply - SCAFFOLD_DROP_CRANE,
                        Math.min(edits.placeBudget - SCAFFOLD_DROP_CRANE, SCAFFOLD_DROP_MAX));
                for (int depth = 1; depth <= maxDepth; depth++) {
                    int py = y + depth - 1;
                    if (py + 3 > riseY1) break;
                    var pc = baseCell(x, py, z);
                    if (!empty(pc) || edits.keeps(x, py, z)
                            || edits.protectedBlocks.contains(pc.get("block"))) break;
                    if (depth < 2) continue;
                    int rimY = py + 1;
                    if (!empty(baseCell(x, rimY, z)) || !empty(baseCell(x, rimY + 1, z))
                            || !empty(baseCell(x, rimY + 2, z))) continue;
                    if (edits.keeps(x, rimY + 2, z)) continue;
                    if (hasBaseScaffoldNeighbour(x, rimY + 1, z)) continue;
                    int n = depth + SCAFFOLD_DROP_CRANE;
                    double dropCost = rate + EDIT_STEP + PLACE * n + STACK_PLACE * (n - 1)
                            + 2 * BRIDGE_PLACE + EDIT_CHAIN * e + depth * LADDER_DOWN;
                    for (var d : DIRECTIONS) {
                        int cx = x + d[0], cz = z + d[1], bx = cx + d[0], bz = cz + d[1];
                        if (fullDry(baseCell(cx, rimY - 1, cz)) && fullDry(baseCell(bx, rimY - 1, bz))
                                && risePassable(cx, rimY, cz)
                                && empty(baseCell(cx, rimY + 2, cz))
                                && !edits.keeps(cx, rimY + 2, cz)
                                && empty(baseCell(bx, rimY, bz)) && !edits.keeps(bx, rimY, bz)
                                && empty(baseCell(bx, rimY + 1, bz)) && !edits.keeps(bx, rimY + 1, bz)
                                && empty(baseCell(bx, rimY + 2, bz)) && !edits.keeps(bx, rimY + 2, bz))
                            riseRelax(cx, rimY, cz, v + dropCost, e + 1);
                    }
                }
            }
        }
    }

    // --- dig-aware heuristic: a relaxed cell graph searched backward from the goal ---
    // Without it a buried goal is priced at the walk rate (~4 ticks a block) while breaking stone costs ~150
    // (runs 20261113T174328610209Z, 20261113T171138236559Z: floods of 10000 nodes). The relaxed graph has one
    // node per cell (8 horizontal neighbours, up, down, a step up, the gap jumps), no collision shapes, and each cell
    // costs what entering it would at least cost: walk rate if passable, EDIT_STEP + break cost if breakable, unknown
    // space at the unknown penalty (or at stone price when known solid lies above it); unbreakable solid, rock beside
    // a fluid and lava are walls. A move no edit makes (a rise through air, a dive, a dig into a lake) must not be one
    // here either: at weight 4 the search then floods everything below it. Edits are priced alone, so shared cuts and
    // the chain make it an estimate, not a strict lower bound.
    static final int FIELD_BUDGET = 150_000, FIELD_MARGIN_H = 16, FIELD_MARGIN_V = 8, COVER_SCAN = 64;
    private final CellNumbers fieldEditCount = new CellNumbers();  // dig moves on each stance's field path
    static final double INF = Double.POSITIVE_INFINITY;
    private PriorityQueue<double[]> fieldQueue;  // {distance, x, y, z, blocks left to fall: 0 standing}
    // Over nothing to stand on a body has two states. Standing (these three): a floor was paid for, and the search's
    // nodes stand. In the air (air*): walked off the cell before, it only falls.
    private final CellNumbers fieldDistance = new CellNumbers();  // settled cells
    private final CellNumbers fieldTentative = new CellNumbers();
    private final CellNumbers airDistance = new CellNumbers(), airTentative = new CellNumbers();
    private final CellNumbers airEditCount = new CellNumbers();
    private final CellNumbers enterCosts = new CellNumbers();
    private int fieldX0, fieldX1, fieldY0, fieldY1, fieldZ0, fieldZ1;
    private double stoneStep = -1;
    private final List<int[]> fieldCells = new ArrayList<>();  // the settled cells, in order
    private final CellMap<int[]> fieldNear = new CellMap<>();  // unsettled cell -> its nearest settled one, and how far off
    private List<int[]> nearLevel, nearNext = new ArrayList<>();  // cells nearRadius - 1 off a settled one, and those a block on
    private int nearRadius = 1, nearAt, nearLow, nearHigh;
    private static final int[][] FIELD_STEPS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {1, 0, 1}, {1, 0, -1},
            {-1, 0, 1}, {-1, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private boolean digAware() {
        return edits != null && ticks && !edits.breakCosts.isEmpty();
    }
    /** Settles the dig field up to the cell (or its budget); false when the deadline came first. */
    private boolean settleField(long k, long deadline) {
        if (fieldQueue == null) fieldInit();
        while (!fieldDistance.containsKey(k) && !fieldQueue.isEmpty() && fieldDistance.size() + airDistance.size() < FIELD_BUDGET) {
            if (outOfTime(1, deadline)) return false;
            fieldSettle();
        }
        return true;
    }
    private boolean insideField(Node node, int ny) {
        return node.x >= fieldX0 && node.x <= fieldX1 && node.z >= fieldZ0 && node.z <= fieldZ1 && ny >= fieldY0 && ny <= fieldY1;
    }
    private Node clampField(Node node, int ny) {
        return new Node(Math.max(fieldX0, Math.min(fieldX1, node.x)),
                Math.max(fieldY0, Math.min(fieldY1, ny)), Math.max(fieldZ0, Math.min(fieldZ1, node.z)));
    }
    /**
     * With the whole field settled, spreads each settled cell outwards a block at a time until the cell k has its nearest
     * one (within FIELD_MARGIN_H, by the larger offset; the cheapest of those, then the first by x, y, z); false when the
     * deadline came first. A cell's nearest are those of its neighbours one block nearer, so each cell looks at 26
     * others once, where a look around from every cell asked would take up to 33^3.
     */
    private boolean settleNear(long k, long deadline) {
        if (nearLevel == null) {
            nearLevel = fieldCells;
            nearLow = fieldY0;
            nearHigh = fieldY1;
            for (var c : fieldCells) {
                nearLow = Math.min(nearLow, c[1]);
                nearHigh = Math.max(nearHigh, c[1]);
            }
        }
        // Only a finished level is final: a cell of the one under way may still find a cheaper settled cell.
        while (nearRadius <= FIELD_MARGIN_H && !nearLevel.isEmpty() && (nearAt > 0 || !fieldNear.containsKey(k))) {
            while (nearAt < nearLevel.size()) {
                if ((nearAt & 1) == 0 && outOfTime(1, deadline)) return false;  // 26 lookups: about half a settled cell
                spreadNear(nearLevel.get(nearAt++));
            }
            nearLevel = nearNext;
            nearNext = new ArrayList<>();
            nearAt = 0;
            nearRadius++;
        }
        return true;
    }
    private void spreadNear(int[] cell) {
        int[] from = nearRadius == 1 ? cell : fieldNear.get(key(cell));
        double least = fieldDistance.get(key(from));
        for (int x = Math.max(fieldX0, cell[0] - 1); x <= Math.min(fieldX1, cell[0] + 1); x++)
            for (int y = Math.max(nearLow, cell[1] - 1); y <= Math.min(nearHigh, cell[1] + 1); y++)
                for (int z = Math.max(fieldZ0, cell[2] - 1); z <= Math.min(fieldZ1, cell[2] + 1); z++) {
                    long k = key(x, y, z);
                    if (fieldDistance.containsKey(k)) continue;
                    var known = fieldNear.get(k);
                    if (known == null) nearNext.add(new int[]{x, y, z});
                    else if (known[3] < nearRadius || !cheaper(from, least, known)) continue;
                    fieldNear.put(k, new int[]{from[0], from[1], from[2], nearRadius});
                }
    }
    private boolean cheaper(int[] a, double cost, int[] b) {
        int c = Double.compare(cost, fieldDistance.get(key(b)));
        for (int i = 0; c == 0 && i < 3; i++) c = Integer.compare(a[i], b[i]);
        return c < 0;
    }
    /** Does what field(node) asks for, slice by slice; false when the deadline came first. */
    private boolean fieldReady(Node node, long deadline) {
        int ny = (int) Math.floor(node.y);
        long k = key(node.x, ny, node.z);
        if (!settleField(k, deadline)) return false;
        if (fieldDistance.containsKey(k)) return true;
        if (!insideField(node, ny)) return fieldReady(clampField(node, ny), deadline);
        return !fieldQueue.isEmpty() || settleNear(k, deadline);
    }
    /** Lower bound on the cost from the node to the goal through the relaxed graph (0 outside it). */
    private double field(Node node) { return field(node, 0); }
    /** @param edited the edits already on the route to the node */
    private double field(Node node, int edited) {
        int ny = (int) Math.floor(node.y);
        long k = key(node.x, ny, node.z);
        settleField(k, Long.MAX_VALUE);
        double d = fieldDistance.get(k);
        if (!Double.isNaN(d)) {
            // editCost adds EDIT_CHAIN per edit already on the route: k more edits from depth dn add k*dn more.
            return d + EDIT_CHAIN * fieldEditCount.getOrDefault(k, 0) * (double) edited;
        }
        boolean inside = insideField(node, ny);
        // Unsettled inside the box with the budget spent: at least the queue minimum.
        if (inside && !fieldQueue.isEmpty()) return fieldQueue.peek()[0];
        // Outside the box: no cheaper than the nearest box cell's value less a walk to it (triangle inequality),
        // else exits beyond the box looked free and segments ran away from the goal (plan-330: ended 40 blocks off).
        if (!inside) {
            var clamp = clampField(node, ny);
            return Math.max(lineEstimate(node), field(clamp) - walk(node.x - clamp.x, node.z - clamp.z));
        }
        // No way from this cell inside the box (an aquifer, rock the rules keep): the same bound from the nearest
        // cell that has one. The line alone drew run 20261201T013615057221Z's search to the caves beyond them.
        settleNear(k, Long.MAX_VALUE);
        var near = fieldNear.get(k);
        if (near == null) return lineEstimate(node);
        return Math.max(lineEstimate(node), fieldDistance.get(key(near[0], near[1], near[2]))
                - walk(node.x - near[0], node.z - near[2]) - COST_HEURISTIC * Math.abs(ny - near[1]));
    }

    /** The budget ran out before the field came this far: one value for every cell beyond, which shows no way to go. */
    private boolean fieldFlat(Node node) {
        field(node, 0);
        return !fieldDistance.containsKey(key(node.x, (int) Math.floor(node.y), node.z)) && !fieldQueue.isEmpty();
    }

    private static double walk(int dx, int dz) {
        int ax = Math.abs(dx), az = Math.abs(dz);
        return COST_HEURISTIC * (Math.max(ax, az) + (SQRT2 - 1) * Math.min(ax, az));
    }

    /** The settled cell the dig field prices an unsettled one from: {x, y, z}, or null (tests). */
    int[] nearestSettled(int x, int y, int z) {
        settleNear(key(x, y, z), Long.MAX_VALUE);
        var near = fieldNear.get(key(x, y, z));
        return near == null ? null : Arrays.copyOf(near, 3);
    }
    /** What the dig field settled the cell at, or NaN (tests). */
    double settledAt(int x, int y, int z) { return fieldDistance.get(key(x, y, z)); }

    private double extraCost(int x, int y, int z) {
        return edits.extraCosts.getOrDefault(key(x, y, z), 0.0);
    }
    private boolean fieldDive;
    private void fieldInit() {
        fieldDive = false;
        fieldQueue = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        int mh = FIELD_MARGIN_H, mv = FIELD_MARGIN_V;
        if (goals != null) {
            fieldX0 = Math.min(start.x, goals.lowX()) - mh; fieldX1 = Math.max(start.x, goals.highX()) + mh;
            fieldZ0 = Math.min(start.z, goals.lowZ()) - mh; fieldZ1 = Math.max(start.z, goals.highZ()) + mh;
            fieldY0 = Math.min((int) Math.floor(start.y), goals.lowY()) - mv; fieldY1 = Math.max((int) Math.floor(start.y), goals.highY()) + mv;
            for (var g : goals.all()) {
                fieldDive |= wet(g.x(), g.y() + 1, g.z());
                fieldRelax(g.x(), g.y(), g.z(), g.price(), 0, 0);
            }
            return;
        }
        fieldX0 = Math.min(start.x, goal.x) - mh; fieldX1 = Math.max(start.x, goal.x) + mh;
        fieldZ0 = Math.min(start.z, goal.z) - mh; fieldZ1 = Math.max(start.z, goal.z) + mh;
        int sy = (int) Math.floor(start.y), gy = (int) Math.floor(goal.y);
        fieldY0 = Math.min(sy, (int) Math.floor(goalLow())) - mv; fieldY1 = Math.max(sy, (int) Math.floor(goalHigh())) + mv;
        // Goal stances: the goal's cells, or (interaction goals) stances with unobstructed sight in reach.
        int r = (int) Math.ceil(reach != null ? reach + 1 : radius), ry = reach != null ? r + 2 : Math.max(band, 0);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int dy = -ry; dy <= ry; dy++) {
            if (reach != null ? Math.sqrt(dx * dx + sq(dy + 1.62 - .5) + dz * dz) > reach + 1 : !goalCell(dx, dy, dz, 0)) continue;
            int x = goal.x + dx, y = gy + dy, z = goal.z + dz;
            if (x < fieldX0 || x > fieldX1 || z < fieldZ0 || z > fieldZ1 || y < fieldY0 || y > fieldY1) continue;
            if (reach != null && !losClearForField(x, y, z)) continue;
            fieldDive |= wet(x, y + 1, z);
            fieldTentative.put(key(x, y, z), 0.0);
            fieldQueue.add(new double[]{0, x, y, z, 0});
        }
    }
    private boolean losClearForField(int sx, int sy, int sz) {
        double ex = sx + .5, ey = sy + 1.62, ez = sz + .5;
        double dx = goal.x + .5 - ex, dy = goal.y + .5 - ey, dz = goal.z + .5 - ez;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(1, (int) Math.ceil(dist / .1));
        for (int i = 0; i < steps; i++) {
            int x = (int) Math.floor(ex + dx * i / steps), y = (int) Math.floor(ey + dy * i / steps);
            int z = (int) Math.floor(ez + dz * i / steps);
            if (x == goal.x && y == goal.y && z == goal.z) return true;
            if (x == sx && z == sz && (y == sy || y == sy + 1)) continue;
            var c = baseCell(x, y, z);
            if (c != null) {
                if (!boxes(c).isEmpty()) return false;
            } else if (unknownPenalty <= 0 || coveredAboveEnter(x, y, z)) {
                return false;
            }
        }
        return true;
    }
    /**
     * Settles stance s (feet cell) and relaxes every stance c with a move c -> s. The move pays the walk or
     * vertical rate plus, for the cells of s's body (feet, head) that c's body does not already occupy, their
     * break costs and one EDIT_STEP. Digging is cardinal or vertical only, as in planEdit/downward; diagonals
     * walk. A rise is a step up onto something to stand on, a climb, a swim or a placed block: priced as a free jump
     * through open air, a 16-block shaft cost 50 ticks where the real climb cost thousands, and every search for the
     * surface flooded the cave below it (run 20261201T013615057221Z, plans 210-238).
     *
     * Over nothing to stand on, s is settled once standing (reached by the moves that place its floor) and once in the
     * air (reached by those that do not). Only a standing body edits, steps up, or walks off into the air, so nothing is
     * built or climbed from a cell that was only fallen through (the recorded climb's first block was free that way).
     */
    private void fieldSettle() {
        var e = fieldQueue.poll();
        int x = (int) e[1], y = (int) e[2], z = (int) e[3];
        int fall = (int) e[4];
        boolean air = fall > 0;
        long k = key(x, y, z);
        if (!(air ? airDistance : fieldDistance).add(k, e[0])) return;
        if (!air) fieldCells.add(new int[]{x, y, z});
        int chain = (int) (air ? airEditCount : fieldEditCount).getOrDefault(k, 0);
        double sFeet = enterCost(x, y, z), sHead = enterCost(x, y + 1, z);
        boolean supported = naturalSupport(x, y, z), placed = !supported && !air;
        // Nobody dives: a cell under water is entered only from water, sideways or rising (swimOut).
        boolean deep = wet(x, y + 1, z);
        boolean swimOnly = deep || (wet(x, y, z) && !naturalSupport(x, y, z));
        for (var d : FIELD_STEPS) {
            int cx = x + d[0], cy = y + d[1], cz = z + d[2];
            if (cx < fieldX0 || cx > fieldX1 || cz < fieldZ0 || cz > fieldZ1) continue;
            // Body cells of s that c's body does not cover: rising one, only s's head is new; dropping one, only s's feet.
            // c = s + d: d[1] == 1 means c is above s (the move drops), so c's feet already open s's head.
            double feet = d[1] == -1 ? 0 : sFeet, head = d[1] == 1 ? 0 : sHead;
            if (feet == INF || head == INF) continue;
            boolean dig = feet > 0 || head > 0;
            boolean diagonal = d[0] != 0 && d[2] != 0;
            if (diagonal && (dig || !fieldCorner(x, y, z, d))) continue;
            if (deep) {
                if (!(swim && fieldDive)) {
                    if (d[1] == 1 || !wet(cx, cy, cz)) continue;
                } else {
                    if (dig || diagonal || !wadeable(baseCell(x, y, z))) continue;
                    if (d[1] == 1) {
                        if (!fieldOpen(cx, cy, cz)) continue;
                    } else if (d[1] == -1) {
                        if (!wet(cx, cy, cz)) continue;
                    } else {
                        if (!wet(cx, cy, cz) && !(fieldOpen(cx, cy, cz) && naturalSupport(cx, cy, cz))) continue;
                    }
                }
            }
            if (d[1] == 1 && fall >= Math.max(maxDrop, LANDING_MAX)) continue;
            boolean standing = dig || d[1] == 0;  // only a body standing at c makes the move; one in the air falls
            double place = 0;
            if (d[1] == -1) {
                if (air) continue;
                if (!liftable(x, cy, z)) {
                    if (!extra || !edits.allowPillar || !fieldPlaces(x, cy, z)) continue;
                    place = minPlace();
                    standing = true;
                }
            } else if (placed) {
                standing = true;
                if (d[1] == 0) {
                    if (diagonal || !fieldPlaces(x, y - 1, z)) continue;
                    place = minPlace();
                } else if (edits.scaffoldSupply == 0 || naturalSupport(cx, cy, cz)) {
                    continue;  // down from a placed floor a body stands again only inside scaffolding
                }
            } else if (air && diagonal) {
                continue;  // a ledge is walked off straight
            }
            if (fieldSettled(cx, cy, cz, standing)) continue;
            boolean edit = dig || place > 0;
            if (fieldWalkOnly(y, cy) && (edit || baseCell(cx, cy, cz) == null)) continue;
            // EDIT_CHAIN: the j-th edit counted back from the goal pays j chains (k edits sum to k(k-1)/2 either way),
            // so the field prefers few edits as editCost does.
            double step = edit ? EDIT_STEP + feet + head + place + EDIT_CHAIN * chain : 0;
            if (swimOnly) {
                step += d[1] == -1 ? SWIM_UP : d[1] == 1 ? SWIM_DOWN : UNDERWATER_SWIM;
            } else if (!edit && d[1] == -1 && wet(x, cy, z) && boxes(baseCell(x, cy, z)).isEmpty()) {
                step += SWIM_UP;
            } else {
                step += d[1] == -1 ? JUMP : d[1] == 1 ? (dig ? fallTicks(1) : fallTicks(2) / 2) : COST_HEURISTIC * (diagonal ? SQRT2 : 1);
            }
            boolean enteredUnknown = (d[1] != -1 && baseCell(x, y, z) == null) || (d[1] != 1 && baseCell(x, y + 1, z) == null);
            if (!edit && unknownPenalty > 1 && enteredUnknown) step += (unknownPenalty - 1) * COST_HEURISTIC;
            fieldRelax(cx, cy, cz, e[0] + step, chain + (edit ? 1 : 0), standing ? 0 : fall + 1);
        }
        if (air || sFeet == INF || sHead == INF) return;
        if (supported && sFeet == 0 && sHead == 0 && maxGap > 0) for (var d : DIRECTIONS) for (int width = 1; width <= maxGap; width++) {
            int cx = x + (width + 1) * d[0], cz = z + (width + 1) * d[1];
            if (cx < fieldX0 || cx > fieldX1 || cz < fieldZ0 || cz > fieldZ1 || width > 1 && !sprint) continue;
            if (fieldGap(x, y, z, d, width)) fieldRelax(cx, y, cz, e[0] + (width + 1) * COST_HEURISTIC, chain, 0);
        }
        if (windCharges > 0 && supported && sFeet == 0 && sHead == 0) for (var d : DIRECTIONS) {
            int cx = x + d[0], cz = z + d[1];
            if (cx < fieldX0 || cx > fieldX1 || cz < fieldZ0 || cz > fieldZ1) continue;
            for (int up = Leap.WIND_MIN; up <= Leap.windMax() && y - up >= fieldY0 && empty(baseCell(cx, y - up + 2, cz)); up++)
                if (fieldOpen(cx, y - up, cz) && naturalSupport(cx, y - up, cz)) fieldRelax(cx, y - up, cz, e[0] + WIND_TICKS + WIND_CHARGE, chain, 0);
        }
        // Steps up: c beside and one below s. A dug one cuts what planEdit cuts: s's body and the cell over it, and
        // the cell the source's jump needs (the source's own head cell + 1 was s's when the stair goes on).
        if (swimOnly) return;
        if (!supported && !canPlaceSupport(x, y, z)) return;
        double footing = supported ? 0 : stepUpFooting(x, y, z), over = enterCost(x, y + 2, z);
        for (var d : DIRECTIONS) {
            int cx = x + d[0], cz = z + d[1];
            if (cx < fieldX0 || cx > fieldX1 || cz < fieldZ0 || cz > fieldZ1) continue;
            if (fieldDistance.containsKey(key(cx, y - 1, cz))) continue;
            double jump = enterCost(cx, y + 1, cz);
            if (jump == INF || wet(cx, y, cz) || (wet(cx, y - 1, cz) && !naturalSupport(cx, y - 1, cz))) continue;
            double place = Math.min(footing, supported ? 0 : fieldFootingPair(x, y, z, cx, cz));
            if (place == INF) continue;
            boolean dig = sFeet > 0 || sHead > 0 || jump > 0, edit = dig || place > 0;
            if (fieldWalkOnly(y, y - 1) && (edit || baseCell(cx, y - 1, cz) == null)) continue;
            double step = COST_HEURISTIC;
            if (edit) {
                double source = enterCost(cx, y + 2, cz);
                if (over == INF || source == INF) continue;
                step = JUMP + EDIT_STEP + place + sFeet + sHead + over + source + EDIT_CHAIN * chain;
            } else if (unknownPenalty > 1 && (baseCell(x, y, z) == null || baseCell(x, y + 1, z) == null)) {
                step += (unknownPenalty - 1) * COST_HEURISTIC;
            }
            fieldRelax(cx, y - 1, cz, e[0] + step, chain + (edit ? 1 : 0), 0);
        }
    }
    /** A diagonal step passes the corner: the columns beside it are open (one is enough where the search says so). */
    private boolean fieldCorner(int x, int y, int z, int[] d) {
        boolean one = fieldOpen(x + d[0], y, z), two = fieldOpen(x, y, z + d[2]);
        return baritoneDiagonal ? one || two : one && two;
    }
    private boolean fieldOpen(int x, int y, int z) { return enterCost(x, y, z) == 0 && enterCost(x, y + 1, z) == 0; }
    /** A move from cy to y with an end above or below the box: nothing is dug or placed there, known ground is
     *  walked (the recorded climb's way out goes over a hill 14 above its goal; cut off, the estimate tunnelled it). */
    private boolean fieldWalkOnly(int y, int cy) {
        return Math.min(y, cy) < fieldY0 || Math.max(y, cy) > fieldY1;
    }
    /** A jump over width cells of nothing lands on (x, y, z), coming from d: the search's gap, less what its take-off asks
     *  (a floor that may be placed). */
    private boolean fieldGap(int x, int y, int z, int[] d, int width) {
        for (int o = -2; o <= width; o++) {
            int gx = x + o * d[0], gz = z + o * d[1];
            for (int h = 0; h < 4; h++) if (enterCost(gx, y + h, gz) != 0) return false;
            var under = baseCell(gx, y - 1, gz);
            if (o > 0) {
                var deep = baseCell(gx, y - 2, gz);
                if (naturalSupport(gx, y, gz) || deep != null && !empty(deep)) return false;
            } else if (under == null ? unknownPenalty <= 0 : !fullDry(under)) {
                return false;
            }
        }
        return true;
    }
    /** A move from c: a standing body's, or a fall (of so many blocks to its landing), made by one in the air as well. */
    private void fieldRelax(int cx, int cy, int cz, double total, int chain, int fall) {
        relax(fieldTentative, fieldEditCount, cx, cy, cz, total, chain, 0);
        if (fall > 0 && !naturalSupport(cx, cy, cz)) relax(airTentative, airEditCount, cx, cy, cz, total, chain, fall);
    }
    private void relax(CellNumbers tentative, CellNumbers count, int cx, int cy, int cz, double total, int chain, int fall) {
        long ck = key(cx, cy, cz);
        if (total >= tentative.getOrDefault(ck, INF)) return;
        tentative.put(ck, total);
        count.put(ck, chain);
        fieldQueue.add(new double[]{total, cx, cy, cz, fall});
    }
    private boolean fieldSettled(int cx, int cy, int cz, boolean standing) {
        long ck = key(cx, cy, cz);
        return fieldDistance.containsKey(ck) && (standing || airDistance.containsKey(ck) || naturalSupport(cx, cy, cz));
    }
    /** A body at (x, y, z) rises a block without placing: it climbs, swims, stands on a part block, or nothing is known. */
    private boolean liftable(int x, int y, int z) {
        var c = baseCell(x, y, z);
        var above = baseCell(x, y + 1, z);
        if (c == null || above == null) return unknownPenalty > 0;
        return climb && (climbable(c) || climbable(above)) || !dry(c) || !dry(above) || !boxes(c).isEmpty() && !fullCube(c);
    }
    private boolean wet(int x, int y, int z) {
        var c = baseCell(x, y, z);
        return c != null && !dry(c);
    }
    /** A block can be put in (x, y, z) to stand on, as far as the policy says: its price is minPlace. */
    private boolean fieldPlaces(int x, int y, int z) {
        return edits.allowPlace && edits.placeSupply > 0 && edits.placeBudget > 0 && !edits.keeps(x, y, z);
    }
    /**
     * The footing (stepUpFooting) of a step up from (cx, y - 1, cz) alone: a block bridged off the floor there and one on
     * it, in one edit. Scaffolding is not stacked from a body standing on scaffolding (planEdit), which a floor still to
     * be placed is as long as any is held.
     */
    private double fieldFootingPair(int x, int y, int z, int cx, int cz) {
        if (!edits.allowBridge || edits.maxStack < 2 || edits.placeBudget < 2 || edits.placeSupply < 2) return INF;
        if (!canPlaceSupport(x, y - 1, z) || !fillable(baseCell(x, y - 3, z))) return INF;
        if (edits.scaffoldSupply > 0 && !sturdyTop(baseCell(cx, y - 2, cz))) return INF;
        return 2 * minPlace() + STACK_PLACE + BRIDGE_PLACE;
    }
    /** Price of opening one body cell: 0 passable, its break cost if breakable, INF for walls and lava. */
    private double enterCost(int x, int y, int z) {
        long k = key(x, y, z);
        double known = enterCosts.get(k);
        if (Double.isNaN(known)) { known = computeEnter(x, y, z); enterCosts.put(k, known); }
        return known;
    }
    private double computeEnter(int x, int y, int z) {
        var c = baseCell(x, y, z);
        if (c == null) {
            if (unknownPenalty <= 0) return INF;
            return coveredAboveEnter(x, y, z) ? stoneStep() - EDIT_STEP : 0;
        }
        if (!dry(c)) return String.valueOf(c.get("fluid")).contains("lava") ? INF : 0;
        if (boxes(c).isEmpty() || !fullCube(c)) return 0;
        if (edits.keeps(x, y, z)) return INF;
        Double b = edits.breakCosts.get(c.get("block"));
        // No edit cuts it (CutRule), so no estimate may dig it either.
        if (b == null || CutRule.besideFluid(this::baseCell, x, y, z)) return INF;
        return b + extraCost(x, y, z);
    }
    /** Outside the field: straight-line walk plus the cheapest break for each known breakable solid on the line. */
    private double lineEstimate(Node node) {
        if (goals == null) return lineEstimate(node, goal.x, Math.clamp(node.y, goalLow(), goalHigh()), goal.z, WALK * horizontal(node));
        var to = goals.nearest(node, (h, rise) -> WALK * h);
        return lineEstimate(node, to.x(), to.y(), to.z(), WALK * GoalSet.octile(Math.abs(node.x - to.x()), Math.abs(node.z - to.z())) + to.price());
    }
    private double lineEstimate(Node node, int gx, double gy, int gz, double walk) {
        if (Double.isNaN(cheapestBreak)) cheapestBreak = edits.breakCosts.values().stream().mapToDouble(Double::doubleValue).min().orElse(0);
        double dx = gx - node.x, dy = gy - node.y, dz = gz - node.z;
        int n = (int) Math.ceil(Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))));
        int solid = 0;
        for (int i = 1; i <= n; i++) {
            // Inside a region's radius the goal may already be met: nothing past its edge needs breaking.
            if (region() && Math.hypot(dx, dz) * (n - i) / n < radius) break;
            if (breakable((int) Math.floor(node.x + .5 + dx * i / n), (int) Math.floor(node.y + dy * i / n),
                    (int) Math.floor(node.z + .5 + dz * i / n))) solid++;
        }
        return walk + solid * cheapestBreak;
    }
    /** What the cheapest block takes to break; NaN until it is asked. */
    private double cheapestBreak = Double.NaN;
    /** Whether a known whole block that can be broken stands there, 1 or 0: the lines of a search go through the same cells again and again. */
    private final CellNumbers breakables = new CellNumbers();
    private boolean breakable(int x, int y, int z) {
        long k = key(x, y, z);
        double known = breakables.get(k);
        if (Double.isNaN(known)) {
            var c = baseCell(x, y, z);
            known = fullDry(c) && edits.breakCosts.containsKey(c.get("block")) ? 1 : 0;
            breakables.put(k, known);
        }
        return known == 1;
    }
    private static boolean foliage(Map<String, Object> c) {
        String b = String.valueOf(c.getOrDefault("block", ""));
        return b.endsWith("_leaves") || b.endsWith("_log") || b.endsWith("_wood")
                || b.endsWith("_stem") || b.endsWith("_hyphae");
    }
    private int coverTop(int x, int z) {
        return coverTops.computeIfAbsent(((long) x << 32) ^ (z & 0xFFFFFFFFL), k -> {
            int top = Math.max(fieldY1, (int) Math.floor(Math.max(start.y, goalHigh()))) + COVER_SCAN;
            int bottom = Math.min(fieldY0, (int) Math.floor(Math.min(start.y, goalLow()))) - COVER_SCAN;
            for (int cy = top; cy >= bottom; cy--) {
                var c = baseCell(x, cy, z);
                if (c != null && !boxes(c).isEmpty() && !foliage(c)) return cy;
            }
            return Integer.MIN_VALUE;
        });
    }
    /** Known non-foliage terrain higher up the column: unknown space or underground frontiers there are under ground/rock. */
    private boolean coveredAbove(int x, int y, int z) {
        return y < coverTop(x, z);
    }
    /** Unknown cell (x, y, z) sits directly below a solid non-foliage ceiling with no known open air between them. */
    private boolean coveredAboveEnter(int x, int y, int z) {
        int top = coverTop(x, z);
        if (y >= top) return false;
        for (int cy = y + 1; cy <= top; cy++) {
            var c = baseCell(x, cy, z);
            if (c != null && !foliage(c)) return !boxes(c).isEmpty();
        }
        return false;
    }
    private final Map<Long, Integer> coverTops = new HashMap<>();  // highest known non-foliage solid per column
    /** What digging through plain stone costs per block (mean break cost when the profile has no stone). */
    private double stoneStep() {
        if (stoneStep < 0) {
            Double stone = edits.breakCosts.get("minecraft:stone");
            stoneStep = EDIT_STEP + (stone != null ? stone
                    : edits.breakCosts.values().stream().mapToDouble(Double::doubleValue).average().orElse(0));
        }
        return stoneStep;
    }

    /** hp: hit points the edge costs the body (a fall); the cost already includes their price. */
    private record Move(Node target, double cost, Edit edit, double hp, Leap leap) {
        Move(Node target, double cost) { this(target, cost, null, 0, null); }
        Move(Node target, double cost, Edit edit) { this(target, cost, edit, 0, null); }
        Move(Node target, double cost, Edit edit, double hp) { this(target, cost, edit, hp, null); }
        Move(Node target, double cost, Leap leap) { this(target, cost, null, 0, leap); }
    }

    /** Hit points a fall from source to target costs this body; 0 for any fall that cannot hurt it. */
    private double fallHp(Node source, Node target) {
        if (source.y - target.y <= fall.safeFall()) return 0;
        return new RouteGeometry(this::cell).fallDamage(new RouteMotor.Point(source.x, source.y, source.z),
                new RouteMotor.Point(target.x, target.y, target.z), fall);
    }

    /** A move that drops from source to target: priced by the damage the fall does; none at all when harmless. */
    private void addFall(Node source, Node target, double base, List<Move> out) {
        double hp = fallHp(source, target);
        if (hp > 0 && harmless) return;
        out.add(new Move(target, base + hp * HURT_TICKS_PER_POINT, null, hp));
    }

    /** Without the moves onto something so narrow over a drop that the body slides off it. One that is there already may leave. */
    private List<Move> held(List<Move> moves) {
        if (shapes) moves.removeIf(m -> !m.target.equals(start) && slippery(m.target));
        return moves;
    }

    private boolean slippery(Node n) {
        return thin(n) && slips.computeIfAbsent(n, k -> new RouteGeometry(this::cell).slippery(k.x, k.y, k.z));
    }

    // Fixed move order: equal-cost ties keep the first move found.
    private List<Move> moves(State state) {
        Node node = state.node;
        var out = new ArrayList<Move>(8);
        int x = node.x, z = node.z; double y = node.y;
        if (submerged(node)) {
            boolean stand = stance(node);
            if (!stand || swim) swimOut(node, out);
            if (!stand) return out;
        }
        if (node.equals(start) && !stance(start) && !(climb && climbOnly(node))) {
            var rail = rail();
            if (rail != null) out.add(new Move(rail, heightCost(rail.y - y)));
            if (onLadderEnd(node)) {
                out.add(new Move(new Node(x, y - 1, z), ticks ? LADDER_DOWN : 1.4));
                for (var d : DIRECTIONS) for (int dy = 0; dy <= 1; dy++) {
                    var beside = new Node(x + d[0], y + dy, z + d[1]);
                    if (stance(beside)) out.add(new Move(beside, heightCost(dy)));
                }
            }
            if (onGate(node)) offGate(node, out);
            if (onPart(node)) offPart(node, out);
            if (canRecoverStart()) for (var d : DIRECTIONS) for (int dy = 0; dy <= 1; dy++)
                addEdit(planEdit(node, new Node(x + d[0], y + dy, z + d[1])), heightCost(dy), state, out);
            return out;
        }
        // A vine hanging to the water is no shaft: a body afloat in it swims off like a player, or climbs. With climb
        // moves only, a swamp body under vines was boxed in after 5 nodes (house-large run 20261207T031405937820Z).
        if (climb && climbOnly(node) && !(swim && surfaceNode(node))) { ladderMoves(state, out); return out; }
        boolean onWater = swim && (surfaceNode(node) || (plannerSwim && flowingSurface(node)));
        if (onWater && surfaceNode(node)) {
            var down = new Node(x, y - 1, z);
            if (submergedStance(down)) out.add(new Move(down, ticks ? SWIM_DOWN : 1.5));
        }
        var below = at(x, y - 1, z);
        boolean gapRoom = maxGap > 0 && integral(y) && below != null && dry(below) && fullCube(below);
        boolean editReady = edits != null && edits.stepEdits && integral(y) && editStance(node);
        if (edits != null && edits.stepEdits && onPath(node) != null) out.add(new Move(onPath(node), ticks ? EPS : .1));
        for (var d : DIRECTIONS) {
            if (swim) {
                // Beside a thin top (a lily pad, a carpet, a slab) the water's surface is the top's own cell, a drop of
                // under a block: a body on a pad in a deep pond had no move off it (house-large run 20261207T002756705445Z).
                var target = new Node(x + d[0], Math.floor(y), z + d[1]);
                double cost = swimCost(node, target);
                if (cost > 0) out.add(new Move(target, cost));
                if (!onWater && integral(y)) {
                    var diveTarget = new Node(x + d[0], y, z + d[1]);
                    if (cost == 0 && submergedStance(diveTarget) && !stance(diveTarget)) {
                        out.add(new Move(diveTarget, (ticks ? UNDERWATER_SWIM : 1.8) * multiplier(at(diveTarget.x, diveTarget.y, diveTarget.z))));
                    }
                }
                // No +1 exit from a surface stance (it is +2 for the body: cohort 19 R5).
                if (onWater) continue;
            }
            // A gap needs a hole under the adjacent cell and a full-cube support.
            if (gapRoom && fillable(at(x + d[0], y - 1, z + d[1])))
                for (int width = 1; width <= maxGap; width++)
                    if ((width < 2 || sprint) && gap(node, d, width + 1))
                        out.add(new Move(new Node(x + d[0] * (width + 1), y, z + d[1] * (width + 1)),
                                ticks ? WALK * (width + 1) + (baritoneSearch ? JUMP_PENALTY : 0) : width + 3.5, Leap.GAP));
            if (ticks && below != null) {
                if (windCharges > 0) windJumps(node, d, out);
                if (waterBucket) clutch(node, d, out);
            }
            var reached = editReady ? new HashSet<Node>() : null;
            var possible = shapes ? surfaces(x + d[0], z + d[1], y - maxDrop, takeOff(node) + 1) : blockSurfaces(x + d[0], z + d[1], y);
            for (double ty : possible) {
                var target = new Node(x + d[0], ty, z + d[1]);
                if (shapes ? stepClear(node, target) && !trap(target) : blockStepClear(node, target)) {
                    if (ty < y) addFall(node, target, heightCost(ty - y), out); else out.add(new Move(target, heightCost(ty - y)));
                    if (reached != null) reached.add(target);
                }
            }
            if (editReady) for (int dy = 0; dy <= 1; dy++) {
                var target = new Node(x + d[0], y + dy, z + d[1]);
                if (!reached.contains(target)) addEdit(planEdit(node, target), heightCost(dy), state, out);
            }
        }
        if (diagonals) for (var d : DIAGONALS) {
            var target = new Node(x + d[0], y, z + d[1]);
            if (!stance(target)) continue;
            if (!baritoneDiagonal) {
                if (stance(new Node(x + d[0], y, z)) && stance(new Node(x, y, z + d[1])))
                    out.add(new Move(target, flat() * SQRT2));
                continue;
            }
            int a = side(x + d[0], y, z), b = side(x, y, z + d[1]);
            if (a < 0 || b < 0 || (a == 0 && b == 0)) continue;
            if (plannerSwim) {  // MovementDiagonal: water at either end swims, no sprint (motor has no bend on swim)
                var wet = surfaceWater(target);
                if (wet == null) wet = surfaceWater(node);
                if (wet != null) {
                    if (a == 1 && b == 1 && ((!surfaceNode(node) && !surfaceNode(target)) || swimSwept(node, target)))
                        out.add(new Move(target, (ticks ? swimTicks : 1.8) * multiplier(wet) * SQRT2));
                    continue;
                }
            }
            if (!swept(node, target)) continue;  // thin panel on a column edge: the motor would refuse the cut
            // Edging past one blocked side: walk pace, no sprint (MovementDiagonal).
            out.add(new Move(target, a == 0 || b == 0 ? WALK * SQRT2 * (SQRT2 - .001) : flat() * SQRT2));
        }
        if (climb) ladderMoves(state, out);
        if (extra) extraMoves(state, out);
        return out;
    }
    private boolean stance(Node n) { return swim ? supported(n) : shapes ? standable(n) : blockStandable(n); }
    private List<Double> blockSurfaces(int x, int z, double y) {
        if (!integral(y)) return List.of();
        var result = new ArrayList<Double>();
        for (int dy = 0; dy <= 1; dy++) if (blockStandable(new Node(x, y + dy, z))) result.add(y + dy);
        for (int dy = -1; dy >= -maxDrop; dy--) if (blockStandable(new Node(x, y + dy, z))) result.add(y + dy);
        return result;
    }
    private boolean blockStepClear(Node from, Node to) {
        if (!blockStandable(to) || !integral(from.y) || !integral(to.y)) return false;
        int y = (int)from.y, ty = (int)to.y;
        if (ty == y + 1) return empty(at(from.x, y + 2, from.z)) && empty(at(from.x, y + 3, from.z)) && empty(at(to.x, y + 3, to.z));
        if (ty < y) for (int cy = ty; cy < y + 2; cy++) if (!empty(at(to.x, cy, to.z))) return false;
        return ty >= y || !plateBetween(from, to);
    }

    // --- swimming ---

    static boolean dry(Map<String, Object> c) { return "minecraft:empty".equals(c.getOrDefault("fluid", "minecraft:empty")); }
    static boolean hazard(Map<String, Object> c) { return HAZARDS.contains(c.get("block")); }
    static boolean climbs(Map<String, Object> c) { return climbable(c); }
    static boolean empty(Map<String, Object> c) {
        return c != null && dry(c) && ("minecraft:air".equals(c.get("block")) || List.of().equals(c.get("collision_boxes")));
    }
    /** A support block can be put here: nothing in the way, or lava, which a block placed into it replaces. */
    static boolean fillable(Map<String, Object> c) { return empty(c) || lava(c) && boxes(c).isEmpty(); }
    private static boolean rung(Map<String, Object> c) { return c != null && HandOpened.isRung(c); }
    private static boolean climbable(Map<String, Object> c) { return c != null && dry(c) && (CLIMBABLE.contains(c.get("block")) || HandOpened.isRung(c)); }
    private static boolean waterFluid(Object fluid) {
        return "minecraft:water".equals(fluid) || "minecraft:flowing_water".equals(fluid);
    }
    private static boolean water(Map<String, Object> c, boolean still) {
        if (c == null || !List.of().equals(c.get("collision_boxes")) || HAZARDS.contains(c.get("block"))) return false;
        Object fluid = c.get("fluid");
        if ("minecraft:flowing_water".equals(fluid)) return !still;
        if (!"minecraft:water".equals(fluid)) return false;
        Object level = c.get("properties") instanceof Map<?, ?> m ? m.get("level") : null;
        return still == "0".equals(level == null ? "0" : level);
    }
    private static boolean integral(double y) { return y == Math.floor(y); }
    private Map<String, Object> at(int x, double y, int z) { return integral(y) ? cell(x, (int) y, z) : null; }
    boolean surfaceNode(Node n) {
        return integral(n.y) && water(at(n.x, n.y - 1, n.z), true) && safe(at(n.x, n.y, n.z))
                && clearColumn(n.x, n.z, n.y, n.y + 2.5);
    }
    private boolean flowingSurface(Node n) {
        return integral(n.y) && water(at(n.x, n.y - 1, n.z), false) && safe(at(n.x, n.y, n.z))
                && clearColumn(n.x, n.z, n.y, n.y + 2.5);
    }
    private Map<String, Object> surfaceWater(Node n) {
        var below = at(n.x, n.y - 1, n.z);
        if (below == null || !waterFluid(below.get("fluid"))) return null;
        return surfaceNode(n) || flowingSurface(n) ? below : null;
    }
    private static double multiplier(Map<String, Object> wet) { return water(wet, true) ? 1 : FLOWING; }
    /** water_movement.supported_node with shapes: a surface stance, or standable over a safe cell. */
    boolean supported(Node n) {
        if (surfaceNode(n)) return true;
        var under = cell(n.x, (int) Math.ceil(n.y) - 1, n.z);
        return (shapes ? standable(n) : blockStandable(n)) && (safe(under) || RouteGeometry.holdsWater(under));
    }
    /** Passable cell with no solid collision or hazard (air or water), for underwater head clearance. */
    private boolean diveCell(int x, int y, int z) {
        var c = cell(x, y, z);
        return c != null && boxes(c).isEmpty() && !HAZARDS.contains(c.get("block"))
                && (dry(c) || waterFluid(c.get("fluid")));
    }
    /** Feet inside still or flowing water with clear/wet headroom for 3D underwater swimming. */
    private boolean submergedStance(Node n) {
        if (!integral(n.y)) return false;
        int y = (int) n.y;
        return wadeable(cell(n.x, y, n.z)) && diveCell(n.x, y + 1, n.z);
    }
    /** True when the body's head cell at this node is out of fluid (air, dry ground, or a dry cut target). */
    private boolean breathableNode(Node n) {
        var c = cell(n.x, (int) Math.floor(n.y) + 1, n.z);
        return c == null || dry(c);
    }
    /** True when ending or reaching a goal at this node (eligible for ACTION_AIR reservation). */
    private boolean isGoalTarget(Node n) {
        return goalAt(n) != null || (goals == null && distance(n) == 0);
    }
    /** Feet inside still or flowing water: no stance, but a body already there must swim out. */
    private boolean submerged(Node n) { return integral(n.y) && wadeable(at(n.x, n.y, n.z)); }
    /** From a submerged cell: up, down (under swim), sideways through water, or into a dry standable pocket. */
    private void swimOut(Node node, List<Move> out) {
        double cost = ticks ? SWIM : 1.8;
        var up = at(node.x, node.y + 1, node.z);
        var upNode = new Node(node.x, node.y + 1, node.z);
        boolean toSurface = empty(up) && surfaceNode(upNode);
        if (toSurface) {
            out.add(new Move(upNode, cost));
        } else if (swim ? submergedStance(upNode) : wadeable(up)) {
            out.add(new Move(upNode, ticks ? SWIM_UP : 1.8));
        }
        if (toSurface && !swim) return;
        if (swim) {
            var downNode = new Node(node.x, node.y - 1, node.z);
            if (submergedStance(downNode)) out.add(new Move(downNode, ticks ? SWIM_DOWN : 1.5));
        }
        for (var d : DIRECTIONS) {
            var target = new Node(node.x + d[0], node.y, node.z + d[1]);
            if (swim) {
                if (submergedStance(target) && (!stance(node) || !stance(target))) {
                    out.add(new Move(target, (ticks ? UNDERWATER_SWIM : 1.8) * multiplier(at(target.x, target.y, target.z))));
                } else if (standable(target)) {
                    out.add(new Move(target, cost));
                }
            } else if (submerged(target) && (!stance(node) || !stance(target))) {
                out.add(new Move(target, cost));
            }
        }
    }
    private boolean swimSwept(Node source, Node target) {
        var geometry = new RouteGeometry(this::cell);
        double yaw = Math.toDegrees(Math.atan2(-(target.x - source.x), target.z - source.z));
        var pose = new RouteMotor.Pose(source.x + .5, source.y, source.z + .5, 0, 0, yaw, false, 20, true);
        return geometry.swimSafe(pose, new RouteMotor.Point(target.x, target.y, target.z), source.y, SQRT2, true);
    }
    /** Swim cost under planner_swim; 0 when there is no swim edge. */
    private double swimCost(Node source, Node target) {
        if (!plannerSwim) {
            return (surfaceNode(source) || surfaceNode(target)) && supported(source) && supported(target)
                    ? (ticks ? SWIM : 1.8) : 0;
        }
        var wetSource = surfaceWater(source); var wetTarget = surfaceWater(target);
        if (wetSource == null && wetTarget == null) return 0;
        for (var n : List.of(source, target)) if (!supported(n) && !flowingSurface(n)) return 0;
        return (ticks ? swimTicks : 1.8) * multiplier(wetTarget != null ? wetTarget : wetSource);
    }

    /** Up onto every ledge beside the body that a wind charge at its feet lifts it to. */
    private void windJumps(Node node, int[] d, List<Move> out) {
        if (!integral(node.y) || !blockStandable(node)) return;
        int y = (int) node.y, tx = node.x + d[0], tz = node.z + d[1];
        for (int rise = 2; rise <= Leap.windMax() && empty(cell(node.x, y + rise, node.z)); rise++) {
            if (!fullDry(cell(tx, y + rise - 1, tz)) || !empty(cell(tx, y + rise, tz))) continue;
            if (Leap.winds(this::cell, node.x, y, node.z, d[0], d[1], rise))
                out.add(new Move(new Node(tx, node.y + rise, tz), WIND_TICKS + WIND_CHARGE, Leap.WIND));
        }
    }
    /** Off the edge onto poured water: only where a landing without it would hurt, and a missed one would not kill. */
    private void clutch(Node node, int[] d, List<Move> out) {
        if (!integral(node.y) || !blockStandable(node)) return;
        int y = (int) node.y, tx = node.x + d[0], tz = node.z + d[1], drop = 0;
        while (drop < LANDING_MAX && empty(cell(tx, y - drop - 1, tz))) drop++;
        var target = new Node(tx, node.y - drop, tz);
        if (drop < Leap.CLUTCH_MIN || fallHp(node, target) <= 0 || edits != null && edits.keeps(tx, y - drop, tz)) return;
        if (Leap.clutches(this::cell, node.x, y, node.z, d[0], d[1], drop) && Leap.survivesMiss(drop, null, fall))
            out.add(new Move(target, WALK_OFF + fallTicks(drop) + CLUTCH_EXTRA, Leap.CLUTCH));
    }

    /** gap_jump.gap_plan: full-cube take-off and landing, 2-deep hole, clear runway and arc. */
    private boolean gap(Node source, int[] d, int span) {
        int sx = source.x, sz = source.z; double sy = source.y;
        if (!fullDry(at(sx, sy - 1, sz)) || !fullDry(at(sx + d[0] * span, sy - 1, sz + d[1] * span))) return false;
        for (int offset = 1; offset < span; offset++)
            if (!fillable(at(sx + d[0] * offset, sy - 1, sz + d[1] * offset))) return false;
        for (int offset = -1; offset < span + 3; offset++) {
            int x = sx + d[0] * offset, z = sz + d[1] * offset;
            if (0 < offset && offset < span) {
                if (!fillable(at(x, sy - 1, z)) || !fillable(at(x, sy - 2, z))) return false;
            } else {
                var under = at(x, sy - 1, z);
                if (!fullDry(under) || HAZARDS.contains(under.get("block"))) return false;
            }
            if (!clearColumn(x, z, sy, sy + 3.2)) return false;
            if (!(0 < offset && offset < span) && !blockStandable(new Node(x, sy, z))) return false;
        }
        return true;
    }
    static boolean fullDry(Map<String, Object> c) { return c != null && dry(c) && fullCube(c); }
    private static boolean scaffolding(Map<String, Object> c) { return c != null && "minecraft:scaffolding".equals(c.get("block")); }
    /** A floor to stand or click on: a full cube, or scaffolding (it senses with no collision boxes, yet a body above it,
     *  not sneaking, stands on its top). */
    private static boolean sturdy(Map<String, Object> c) { return fullDry(c) || (c != null && dry(c) && scaffolding(c)); }
    /** A full cube whose top face holds scaffolding (Block.isFaceSturdy UP). Leaves collide as a cube yet have an empty
     *  sides shape: scaffolding on them gets distance 7 and does not place (run 20261121T224929134438Z, 13 steps onto a
     *  tree). A body still stands on leaves and clicks blocks against them, so only scaffolding support asks this. */
    private static boolean sturdyTop(Map<String, Object> c) {
        return fullDry(c) && !String.valueOf(c.get("block")).endsWith("_leaves");
    }

    /** ScaffoldingBlock.getDistance for a block placed at (x,y,z): the stored distance of scaffolding below, 0 on a sturdy
     *  top, else the least neighbour distance + 1 (7 = it falls). own: earlier places of this edit (-1 solid, else distance). */
    private int scaffoldDistance(int x, int y, int z, Map<Long, Integer> own, int budget) {
        var below = own.get(key(x, y - 1, z));
        if (below != null) return below >= 0 ? below : 0;
        var cellBelow = cell(x, y - 1, z);
        if (scaffolding(cellBelow)) return existingDistance(x, y - 1, z, own, budget);
        if (sturdyTop(cellBelow)) return 0;
        int best = 7;
        for (var d : DIRECTIONS) {
            var n = own.get(key(x + d[0], y, z + d[1]));
            if (n != null) { if (n >= 0) best = Math.min(best, n + 1); }
            else if (budget > 0 && scaffolding(cell(x + d[0], y, z + d[1])))
                best = Math.min(best, existingDistance(x + d[0], y, z + d[1], own, budget - 1) + 1);
        }
        return Math.min(best, 7);
    }
    private int existingDistance(int x, int y, int z, Map<Long, Integer> own, int budget) {
        var c = cell(x, y, z);
        if (c.get("scaffold_distance") instanceof Integer d) return d;
        if (c.get("properties") instanceof Map<?, ?> m && m.get("distance") != null) {
            try { return Integer.parseInt(String.valueOf(m.get("distance"))); }
            catch (NumberFormatException ignored) { }
        }
        return scaffoldDistance(x, y, z, own, budget);  // the map's own scaffolding stands, so this is at most 6
    }
    /** Which places (lowest first) are scaffolding: held and supported within 6. One on scaffolding is stacked with a
     *  sneaking click (StepMotor), so a pillar is scaffolding all the way up, not one block of it under dirt (large
     *  house run 20261117T233128776004Z). The rest stay solid. */
    private List<int[]> scaffoldCells(List<int[]> places) {
        if (edits.scaffoldSupply <= 0) return List.of();
        var own = new HashMap<Long, Integer>();
        var out = new ArrayList<int[]>();
        int left = edits.scaffoldSupply;
        for (var p : places) {
            int d = scaffoldDistance(p[0], p[1], p[2], own, 6);
            if (left > 0 && d <= 6) { out.add(new int[]{p[0], p[1], p[2], d}); own.put(key(p), d); left--; }
            else own.put(key(p), -1);
        }
        return out;
    }

    // --- Baritone extra moves without edits: ladders, water landings ---

    /** navigation.standable: full-cube floor, empty feet and head (integral heights only). */
    private boolean blockStandable(Node n) {
        if (!integral(n.y)) return false;
        var floor = at(n.x, n.y - 1, n.z);
        return floor != null && sturdy(floor) && bodySpace(at(n.x, n.y, n.z)) && bodySpace(at(n.x, n.y + 1, n.z));
    }

    private static boolean bodySpace(Map<String, Object> cell) {
        return empty(cell) || (scaffolding(cell) && dry(cell));
    }
    /** collision_geometry.edit_stance: a dry block stance, or one wading in one-deep
     * water on a full block with the head in air. From wet feet the native planner
     * offered no edit edge and the body stood in a dug pocket (iron run
     * 20261112T205117541135Z). */
    private boolean editStance(Node n) {
        if (blockStandable(n)) return true;
        var floor = at(n.x, n.y - 1, n.z);
        // A top slab or a stair's high half is a flat floor too: a body on an eave
        // slab had no edit move and every plan was unreachable after one node
        // (large house run 20261117T075353967859Z).
        if (integral(n.y) && (flatFloor(floor) || onPath(new Node(n.x, n.y - LOW, n.z)) != null) && empty(at(n.x, n.y, n.z)) && empty(at(n.x, n.y + 1, n.z))) return true;
        return floor != null && fullCube(floor) && wadeable(at(n.x, n.y, n.z)) && empty(at(n.x, n.y + 1, n.z));
    }
    /** So much lower than a block are a path and a field. */
    public static final double LOW = 1 / 16.;
    /**
     * The stance as on a block of a body on a path or a field, from which it digs and builds as from a block; null on any other floor. With no move but
     * on foot one in a hole with a path at its bottom was shut in for hours (the base dome, January 1).
     */
    private Node onPath(Node n) {
        double level = Math.rint(n.y);
        if (Math.abs(level - n.y - LOW) > EPS || !standable(n)) return null;
        return empty(at(n.x, level, n.z)) && empty(at(n.x, level + 1, n.z)) ? new Node(n.x, level, n.z) : null;
    }
    /** A scaffolding cell the body stands in: a hanging one (bottom plate) or one over a floor. */
    private boolean scaffoldFloor(Node n) {
        var c = at(n.x, n.y, n.z);
        if (!integral(n.y) || !scaffolding(c) || !dry(c)) return false;
        return hanging(c) || sturdy(at(n.x, n.y - 1, n.z));
    }
    /** Scaffolding with a bottom plate: it holds a body inside or above the cell, sneaking too. */
    private static boolean hanging(Map<String, Object> c) {
        return RouteGeometry.plated(c);
    }
    /**
     * A body that steps into the column at source's height cannot come down to target: a plate on the way holds it, or
     * it falls more than a block onto the top of scaffolding and lands there instead of inside.
     */
    private boolean plateBetween(Node source, Node target) {
        for (int y = (int) Math.floor(target.y + EPS) + 1; y <= source.y + EPS; y++)
            if (hanging(cell(target.x, y, target.z))) return true;
        for (int y = (int) Math.floor(target.y + EPS); y <= (int) Math.floor(source.y - EPS) - 1; y++)
            if (scaffolding(cell(target.x, y, target.z))) return true;
        return false;
    }
    private boolean climbOnly(Node n) { return climbable(at(n.x, n.y, n.z)) && !blockStandable(n); }
    private boolean openOrClimb(Map<String, Object> c) { return empty(c) || climbable(c); }

    private void extraMoves(State state, List<Move> out) {
        Node node = state.node;
        if (!integral(node.y) || !blockStandable(node)) return;
        if (edits != null) {
            var down = downward(node);  // MovementDownward: fall straight down, no walk-off
            addEdit(down, down == null ? 0 : fallTicks(node.y - down.target.y), state, out);
            addEdit(pillar(node), JUMP + JUMP_PENALTY, state, out);
        }
        for (var d : DIRECTIONS) {
            if (edits != null) {
                addEdit(descend(node, d), heightCost(-1), state, out);
                addEdit(scaffoldDrop(node, d), flat() + (ticks ? LADDER_DOWN : 1.4), state, out);
            }
            if (swim) landings(node, d, out);
        }
    }
    private void ladderMoves(State state, List<Move> out) {
        Node node = state.node;
        int x = node.x, z = node.z; double y = node.y;
        if (!integral(y)) {
            if (stance(node)) intoColumn(node, out);
            return;
        }
        if (climbable(at(x, y, z))) {
            var up = new Node(x, y + 1, z); var down = new Node(x, y - 1, z);
            boolean platform = "minecraft:scaffolding".equals(at(x, y, z).get("block")) && standable(up);
            if ((climbable(at(x, y + 1, z)) || platform) && openOrClimb(at(x, y + 2, z))) out.add(new Move(up, ticks ? LADDER_UP : 1.4));
            if (climbable(at(x, y - 1, z))) out.add(new Move(down, ticks ? LADDER_DOWN : 1.4));
            // Scaffolding over anything but scaffolding is a hanging cell: its bottom plate holds the body, sneaking
            // too (vanilla ScaffoldingBlock.getCollisionShape), so there is nothing to let go of (run
            // 20261119T225430670386Z stood on the plate of a planned drop). Over a floor the drop is no drop.
            else if (!scaffolding(at(x, y, z))) letGo(node, out);
            for (var d : DIRECTIONS) for (int dy = 0; dy <= 1; dy++) {
                var target = new Node(x + d[0], y + dy, z + d[1]);
                if (dy > 0 && !openOrClimb(at(x, y + 2, z))) continue; // its head is at the ceiling before its feet are at the ledge
                if (blockStandable(target) || shapes && standable(target)) out.add(new Move(target, heightCost(dy)));
                // Standing in scaffolding (a hanging cell's bottom plate, or a column's lower top): the body may
                // place and step from it like any floor. Without this a body in a bridge cell beside the wall had
                // only climb moves and searched 10000 nodes for a goal 1 block off (run 20261118T080749937951Z).
                else if (edits != null && edits.stepEdits && scaffoldFloor(node))
                    addEdit(planEdit(node, target), heightCost(dy), state, out);
            }
        }
        if (!blockStandable(node)) return;
        // On top of a scaffolding column: sink straight down into it (RouteMotor holds sneak for it). Without this move
        // the only way off a tower top was to place a block beside it. A shut hatch over a ladder opens under the body.
        if ((scaffolding(at(node.x, node.y - 1, node.z)) || rung(at(node.x, node.y - 1, node.z))) && climbable(at(node.x, node.y - 1, node.z)))
            out.add(new Move(new Node(x, y - 1, z), ticks ? LADDER_DOWN : 1.4));
        for (var d : DIRECTIONS) for (int dy = 0; dy >= -1; dy--) {
            var target = new Node(x + d[0], y + dy, z + d[1]);
            if (!climbable(at(target.x, target.y, target.z)) || !openOrClimb(at(target.x, target.y + 1, target.z))
                    || !openOrClimb(at(target.x, y, target.z))) continue;
            out.add(new Move(target, heightCost(dy)));
        }
    }
    /** From a slab, a carpet or a comparator into the ladder or scaffolding beside it, whose cell begins a little under the feet. */
    private void intoColumn(Node node, List<Move> out) {
        double low = Math.floor(node.y);
        for (var d : DIRECTIONS) {
            var target = new Node(node.x + d[0], low, node.z + d[1]);
            if (climbable(at(target.x, low, target.z)) && openOrClimb(at(target.x, low + 1, target.z))
                    && (node.y - low <= .2 || openOrClimb(at(target.x, low + 2, target.z)))) out.add(new Move(target, heightCost(low - node.y)));
        }
    }

    /** Off the bottom of a climbable: let go and drop to the first stance or water below.
     *  Run 20261117T013535177027Z hung on a vine over a pond: with no way down the
     *  climb, every plan from there was unreachable in 3 nodes. */
    private void letGo(Node node, List<Move> out) {
        for (int h = 1; h <= LANDING_MAX; h++) {
            var target = new Node(node.x, node.y - h, node.z);
            var c = at(target.x, target.y, target.z);
            if (c == null || !boxes(c).isEmpty()) return;
            double cost = ticks ? fallTicks(h) : 1 + .4 * h;
            // Water breaks any fall: no damage, whatever the height.
            if (swim && submerged(target)) { out.add(new Move(target, cost)); return; }
            if (!dry(c)) return;
            if (stance(target)) { if (h <= maxDrop) addFall(node, target, cost, out); return; }
        }
    }
    /** MovementDescend.dynamicFallCost water branch: walk off into still water at any height. */
    private void landings(Node node, int[] d, List<Move> out) {
        for (int h = 1; h <= LANDING_MAX; h++) {
            var target = new Node(node.x + d[0], node.y - h, node.z + d[1]);
            var c = at(target.x, target.y, target.z);
            if (c == null || !boxes(c).isEmpty()) return;
            if (waterLanding(node, target)) out.add(new Move(target, ticks ? WALK_OFF + fallTicks(h) : 1 + .4 * h));
            if (!dry(c)) return;
        }
    }
    private boolean waterLanding(Node source, Node target) {
        double drop = source.y - target.y;
        if (drop < 1 || drop > LANDING_MAX || !blockStandable(source) || !surfaceNode(target)
                || !clearColumn(target.x, target.z, target.y, source.y + 1.8)) return false;
        int y = (int) target.y - 1;
        while (water(cell(target.x, y, target.z), true)) {
            y--;
            if (y < target.y - SURFACE_SCAN) return false;
        }
        var floor = cell(target.x, y, target.z);
        return y < target.y - 1 && safe(floor) && !boxes(floor).isEmpty();
    }

    private double flat() { return ticks ? (sprint ? SPRINT : WALK) : 1; }

    private double heightCost(double dy) {
        // The price of the health a fall costs is added where the damage is known (addFall, addEdit): it depends on
        // the landing block and what the fall passes through, not on the height alone.
        if (!ticks) return 1 + .4 * Math.abs(dy);
        if (dy > .5) return Math.max(JUMP, WALK) + (baritoneSearch ? JUMP_PENALTY : 0);  // MovementAscend
        if (dy < -.5) return WALK_OFF + Math.max(fallTicks(-dy), CENTER_AFTER_FALL);  // Descend/Fall
        return flat();
    }

    /** -1 unknown or hazard below, 0 blocked, 1 passable. */
    private int side(int x, double y, int z) {
        int fy = (int) Math.floor(y);
        if (cell(x, fy, z) == null || cell(x, fy + 1, z) == null) return -1;
        if (shapes ? !clearColumn(x, z, y, y + 1.8) : !(empty(at(x, y, z)) && empty(at(x, y + 1, z)))) return 0;
        for (int cy = fy - 1; cy > fy - 2 - maxDrop; cy--) {
            var below = cell(x, cy, z);
            if (below == null) continue;
            if (HAZARDS.contains(below.get("block")) || String.valueOf(below.get("fluid")).contains("lava")) return -1;
            if (!boxes(below).isEmpty()) break;
        }
        return 1;
    }

    // --- collision geometry (mclab.collision_geometry) ---

    /** One number per cell, mixed so that neighbouring cells do not share hash buckets ({@code Long.hashCode} folds x onto z). */
    public static long key(int x, int y, int z) {
        long packed = (((long) x & 0x3FFFFFF) << 38) | (((long) y & 0xFFF) << 26) | ((long) z & 0x3FFFFFF);
        return packed * 0x9E3779B97F4A7C15L;
    }
    private static long key(int[] p) { return key(p[0], p[1], p[2]); }
    private Map<String, Object> cell(int x, int y, int z) {
        long key = key(x, y, z);
        if (overlay != null) {
            var edited = overlay.get(key);
            if (edited != null) return edited;
        }
        return baseCell(x, y, z);
    }
    /** Stands for a cell not read yet; compared by identity, so it must not be an empty Map.of(), which is shared. */
    private static final Map<String, Object> UNREAD = new HashMap<>();
    private Map<String, Object> baseCell(int x, int y, int z) {
        long key = key(x, y, z);
        var known = cells.at(key, UNREAD);
        if (known != UNREAD) return known;
        var read = reader.cell(x, y, z);
        cells.put(key, read);
        return read;
    }
    private static boolean safe(Map<String, Object> cell) {
        return cell != null && "minecraft:empty".equals(cell.getOrDefault("fluid", "minecraft:empty"))
                && !HAZARDS.contains(cell.get("block"));
    }
    private static boolean wadeable(Map<String, Object> cell) {
        return cell != null && waterFluid(cell.get("fluid")) && List.of().equals(cell.get("collision_boxes"))
                && !HAZARDS.contains(cell.get("block"));
    }
    private static List<?> boxes(Map<String, Object> cell) {
        return cell.get("collision_boxes") instanceof List<?> list ? list : List.of();
    }
    private static double at(Object box, int i) { return ((Number) ((List<?>) box).get(i)).doubleValue(); }

    boolean clearColumn(int x, int z, double bottom, double top) {
        double cx0 = x + .5, cz0 = z + .5;
        double left = cx0 - RADIUS, right = cx0 + RADIUS, near = cz0 - RADIUS, far = cz0 + RADIUS;
        int feet = (int) Math.floor(bottom + EPS);
        for (int cx = (int) Math.floor(left + EPS); cx < Math.ceil(right - EPS); cx++)
            for (int cz = (int) Math.floor(near + EPS); cz < Math.ceil(far - EPS); cz++)
                for (int cy = feet; cy < Math.ceil(top - EPS); cy++) {
                    var cell = cell(cx, cy, cz);
                    // collision_geometry.clear_body: feet may be wet; in a bowl they are an eighth over the floor of its cell, and the water is over that
                    if ((cy == feet || cy == feet + 1 && RouteGeometry.inBowl(cell(x, feet, z), bottom)) && wadeable(cell)) continue;
                    // and so they may be in a slab or a stair with water in it, on the low part of which the body stands
                    if (!safe(cell) && !(cy == feet && RouteGeometry.holdsWater(cell)) || !cell.containsKey("collision_boxes")) return false;
                    // The sensed stable shape supplies a top, but the live collision context lets a body inside.
                    if (scaffolding(cell)) continue;
                    for (var box : boxes(cell))
                        if (cx + at(box, 0) < right - EPS && cx + at(box, 3) > left + EPS
                                && cz + at(box, 2) < far - EPS && cz + at(box, 5) > near + EPS
                                && cy + at(box, 1) < top - EPS && cy + at(box, 4) > bottom + EPS) return false;
                }
        return true;
    }

    private double[] cellHeights(int x, int y, int z) {
        long key = key(x, y, z);
        var cached = overlay == null ? heights.get(key) : null;  // edited views are not cached
        if (cached != null) return cached;
        var cell = cell(x, y, z);
        var found = new ArrayList<Double>();
        boolean brim = !safe(cell) && RouteGeometry.holdsWater(cell);
        if (safe(cell) || brim) {
            // Any block's real shape, modded ones too (a lily pad, carpet, bed, chest): a box topped within
            // the cell under the centre is a floor. So is a fence or a wall, topped at 1.5: too high to get onto
            // from the ground beside it, half a step from a block (WallTopTest).
            // Run 20261117T221236234752Z ended trapped on a lily pad: no stance, every plan refused at once.
            for (var box : scaffolding(cell) && boxes(cell).isEmpty() ? List.of(List.of(0, 0, 0, 1, 1, 1)) : boxes(cell))
                if (at(box, 4) <= 1.5 + EPS && at(box, 0) < .8 - EPS && at(box, 3) > .2 + EPS && at(box, 2) < .8 - EPS && at(box, 5) > .2 + EPS) {
                    double h = y + at(box, 4);
                    if (brim && at(box, 4) < 1 - EPS && !safe(cell(x, y + 1, z))) continue; // under water; with air over it one stands there to the knees
                    if (clearColumn(x, z, h, h + 1.8)) found.add(h);
                }
        }
        double[] result = found.stream().mapToDouble(Double::doubleValue).toArray();
        if (overlay == null) heights.put(key, result);
        return result;
    }
    /** collision_geometry.flat_floor: dry, with a box topped at the block top under the centre. */
    private static boolean flatFloor(Map<String, Object> c) {
        if (c == null || !dry(c)) return false;
        for (var box : boxes(c))
            if (Math.abs(at(box, 4) - 1) < EPS && at(box, 0) < .8 - EPS && at(box, 3) > .2 + EPS
                    && at(box, 2) < .8 - EPS && at(box, 5) > .2 + EPS) return true;
        return false;
    }
    // mclab.navigation.full_cube: any unit box (fluid is already checked by safe()).
    static boolean fullCube(Map<String, Object> cell) {
        for (var box : boxes(cell))
            if (at(box, 0) == 0 && at(box, 1) == 0 && at(box, 2) == 0 && at(box, 3) == 1 && at(box, 4) == 1 && at(box, 5) == 1)
                return true;
        return false;
    }

    List<Double> surfaces(int x, int z, double low, double high) {
        var found = new java.util.TreeSet<Double>();
        for (int y = (int) Math.floor(low) - 1; y <= Math.floor(high); y++)
            for (double h : cellHeights(x, y, z)) if (low - EPS <= h && h <= high + EPS) found.add(h);
        return new ArrayList<>(found);
    }
    boolean standable(Node node) {
        for (double h : surfaces(node.x, node.z, node.y, node.y)) if (Math.abs(h - node.y) < EPS) return true;
        return false;
    }
    /** On honey a jump lifts the body a quarter of a block (Entity.getBlockJumpFactor): what is over a step stays out of reach. */
    private boolean stuckDown(Node node) {
        for (double y : new double[] {node.y, node.y - .5}) {
            var under = cell(node.x, (int) Math.floor(y), node.z);
            if (under != null && "minecraft:honey_block".equals(under.get("block"))) return true;
        }
        return false;
    }
    /** The bowl of a cauldron or a composter with no step out of it on any side: into it there may be one, and a body that took it sat there for good. */
    private boolean trap(Node node) {
        if (integral(node.y)) return false;
        if (!RouteGeometry.inBowl(cell(node.x, (int) Math.floor(node.y), node.z), node.y)) return false;
        for (var d : DIRECTIONS)
            for (double y : surfaces(node.x + d[0], node.z + d[1], Math.floor(node.y), node.y + 1))
                if (stepClear(node, new Node(node.x + d[0], y, node.z + d[1]))) return false;
        return true;
    }

    /** How high a body stands as it jumps off: from the bowl of a hopper it steps onto the rim first. */
    private double takeOff(Node node) {
        var floor = cell(node.x, (int) Math.floor(node.y), node.z);
        return floor != null && "minecraft:hopper".equals(floor.get("block")) ? Math.floor(node.y) + 1 : node.y;
    }
    private boolean stepClear(Node source, Node target) {
        if (!standable(source) || !standable(target)) return false;
        if (target.y - source.y > .6 && stuckDown(source)) return false;
        boolean clear;
        if (target.y > source.y) {
            // Jump room is above the take-off (feet peak 1.25 up): a block step into a
            // 2-high doorway under a roof is open, as in Baritone's MovementAscend
            // (small house run 20261116T234547601261Z searched 10000 nodes past one).
            double top = Math.max(target.y + 1.8, source.y + 1.8 + (target.y - source.y > .6 ? RouteGeometry.jumpRoom(target.y - source.y) : 0));
            clear = clearColumn(source.x, source.z, source.y, top) && clearColumn(target.x, target.z, target.y, top);
        } else clear = clearColumn(target.x, target.z, target.y, source.y + 1.8) && !plateBetween(source, target);
        if (!clear || fallsBetween(source, target)) return false;
        // A clear stance centre can hide a thin entry-face obstacle (an open
        // trapdoor on a house wall). Admit the same swept hitbox as the motor.
        return swept(source, target);
    }
    /**
     * On the way from one thin top to the next, about as high (rods, posts that do not join up), nothing is under the
     * body for a moment: it falls in between, where it may just fit and have no way out.
     */
    private boolean fallsBetween(Node source, Node target) {
        double low = Math.min(source.y, target.y);
        if (Math.abs(target.y - source.y) > .6 || !thin(source) || !thin(target)) return false;
        var geometry = new RouteGeometry(this::cell);
        for (int i = 1; i < 16; i++) {
            double x = source.x + .5 + (target.x - source.x) * i / 16., z = source.z + .5 + (target.z - source.z) * i / 16.;
            if (geometry.highest(x, z, low - .6, Math.max(source.y, target.y)) <= low - .6 + EPS) return true;
        }
        return false;
    }

    /** The body stands here on something that does not reach the sides of its column on every side. Scaffolding does. */
    private boolean thin(Node n) {
        for (int y = (int) Math.ceil(n.y) - 1; y >= (int) Math.ceil(n.y) - 2; y--) {
            var under = cell(n.x, y, n.z);
            if (under == null) return false;
            for (var box : boxes(under)) if (Math.abs(y + at(box, 4) - n.y) < EPS)
                return !scaffolding(under) && (at(box, 0) > EPS || at(box, 2) > EPS || at(box, 3) < 1 - EPS || at(box, 5) < 1 - EPS);
        }
        return false;
    }

    /** The motor's swept hitbox (RouteMotor.fits) when either column holds partial geometry. */
    private boolean swept(Node source, Node target) {
        if (!sideGeometry(source) && !sideGeometry(target)) return true;
        var geometry = new RouteGeometry(this::cell);
        double yaw = Math.toDegrees(Math.atan2(-(target.x - source.x), target.z - source.z));
        var pose = new RouteMotor.Pose(source.x + .5, source.y, source.z + .5, 0, 0, yaw, true, 20);
        var point = new RouteMotor.Point(target.x, target.y, target.z);
        double distance = Math.hypot(target.x - source.x, target.z - source.z);
        if (target.x != source.x && target.z != source.z)
            return geometry.safeDiagonal(pose, point, source.y, distance, false, maxDrop);
        return geometry.safe(pose, point, source.y, distance, target.y - source.y > .6, maxDrop);
    }
    private boolean sideGeometry(Node node) {
        for (int y = (int) Math.floor(node.y); y < Math.ceil(node.y + 1.8 - EPS); y++)
            if (!boxes(cell(node.x, y, node.z)).isEmpty()) return true;
        return false;
    }

    // --- edit edges (stage D) ---

    /**
     * Edit permissions and prices from the Python side (body_search.edit_payload). breakCosts
     * lists only blocks that may be broken: the hotbar holds their tool and they are not
     * protected; it is empty when breaking is off. placeSupply: blocks placeable in a row.
     */
    public record EditPolicy(boolean stepEdits, Map<String, Double> breakCosts, Map<String, Double> fallCosts,
                      boolean allowPlace, boolean allowBridge, boolean allowPillar, int maxStack, int breakBudget,
                      int placeBudget, int placeSupply, Set<Long> protectedCells, Set<String> protectedBlocks,
                      String material, List<String> materials, Map<Long, Double> extraCosts, int scaffoldSupply, Kept others) {
        /** Cells kept besides protectedCells, asked when the search gets to them. */
        @FunctionalInterface
        public interface Kept {
            Kept NONE = (x, y, z) -> false;

            boolean at(int x, int y, int z);
        }
        /** No edit may cut the cell or build in it. */
        boolean keeps(int x, int y, int z) {
            return protectedCells.contains(key(x, y, z)) || others.at(x, y, z);
        }
        boolean keeps(int[] p) { return keeps(p[0], p[1], p[2]); }
        /** Blocks placeable as solid: the supply that is not scaffolding, none when no material is held. */
        int solidSupply() {
            return materials.isEmpty() ? 0 : Math.max(0, placeSupply - scaffoldSupply);
        }
        public EditPolicy(boolean stepEdits, Map<String, Double> breakCosts, Map<String, Double> fallCosts,
                   boolean allowPlace, boolean allowBridge, boolean allowPillar, int maxStack, int breakBudget,
                   int placeBudget, int placeSupply, Set<Long> protectedCells, Set<String> protectedBlocks,
                   String material, List<String> materials, Map<Long, Double> extraCosts, int scaffoldSupply) {
            this(stepEdits, breakCosts, fallCosts, allowPlace, allowBridge, allowPillar, maxStack, breakBudget,
                    placeBudget, placeSupply, protectedCells, protectedBlocks, material, materials, extraCosts, scaffoldSupply, Kept.NONE);
        }
        EditPolicy(boolean stepEdits, Map<String, Double> breakCosts, Map<String, Double> fallCosts,
                   boolean allowPlace, boolean allowBridge, boolean allowPillar, int maxStack, int breakBudget,
                   int placeBudget, int placeSupply, Set<Long> protectedCells, Set<String> protectedBlocks,
                   String material, List<String> materials, Map<Long, Double> extraCosts) {
            this(stepEdits, breakCosts, fallCosts, allowPlace, allowBridge, allowPillar, maxStack, breakBudget,
                    placeBudget, placeSupply, protectedCells, protectedBlocks, material, materials, extraCosts, 0);
        }
        EditPolicy(boolean stepEdits, Map<String, Double> breakCosts, Map<String, Double> fallCosts,
                   boolean allowPlace, boolean allowBridge, boolean allowPillar, int maxStack, int breakBudget,
                   int placeBudget, int placeSupply, Set<Long> protectedCells, Set<String> protectedBlocks,
                   String material, List<String> materials) {
            this(stepEdits, breakCosts, fallCosts, allowPlace, allowBridge, allowPillar, maxStack, breakBudget,
                    placeBudget, placeSupply, protectedCells, protectedBlocks, material, materials, Map.of(), 0);
        }
        EditPolicy(boolean stepEdits, Map<String, Double> breakCosts, Map<String, Double> fallCosts,
                   boolean allowPlace, boolean allowBridge, boolean allowPillar, int maxStack, int breakBudget,
                   int placeBudget, int placeSupply, Set<Long> protectedCells, Set<String> protectedBlocks,
                   String material) {
            this(stepEdits, breakCosts, fallCosts, allowPlace, allowBridge, allowPillar, maxStack, breakBudget,
                    placeBudget, placeSupply, protectedCells, protectedBlocks, material, List.of(material), Map.of(), 0);
        }
        static EditPolicy fromJson(JsonObject o) {
            var breakCosts = costs(o.getAsJsonObject("break_costs"));
            var fallCosts = costs(o.getAsJsonObject("fall_costs"));
            int maxStack = integer(o.get("max_stack")), breakBudget = integer(o.get("break_budget")),
                    placeBudget = integer(o.get("place_budget")), placeSupply = integer(o.get("place_supply"));
            var cells = new HashSet<Long>();
            for (var e : o.getAsJsonArray("protected")) {
                var a = e.getAsJsonArray();
                if (a.size() != 3) throw new IllegalArgumentException("edit_protected");
                int x = integer(a.get(0)), y = integer(a.get(1)), z = integer(a.get(2));
                if (Math.abs((long)x) > 30_000_000 || Math.abs((long)z) > 30_000_000 || y < -2048 || y > 2047)
                    throw new IllegalArgumentException("edit_protected");
                cells.add(key(x, y, z));
            }
            // "costly": [[x,y,z,cost]]: breakable like any cell whose block is in break_costs, plus cost per cell.
            var extra = new HashMap<Long, Double>();
            if (o.has("costly")) for (var e : o.getAsJsonArray("costly")) {
                var a = e.getAsJsonArray();
                if (a.size() != 4) throw new IllegalArgumentException("edit_costly");
                int x = integer(a.get(0)), y = integer(a.get(1)), z = integer(a.get(2));
                double c = a.get(3).getAsDouble();
                if (Math.abs((long)x) > 30_000_000 || Math.abs((long)z) > 30_000_000 || y < -2048 || y > 2047
                        || !Double.isFinite(c) || c < 0 || extra.size() >= 4_000_000)
                    throw new IllegalArgumentException("edit_costly");
                extra.put(key(x, y, z), c);
            }
            var blocks = new HashSet<String>();
            for (var e : o.getAsJsonArray("protected_blocks")) blocks.add(e.getAsString());
            var materials = new ArrayList<String>();
            if (o.has("materials")) {
                for (var e : o.getAsJsonArray("materials")) {
                    String m = e.getAsString();
                    if (!m.startsWith("minecraft:") || materials.size() >= 64)
                        throw new IllegalArgumentException("edit_bounds");
                    materials.add(m);
                }
            }
            String material = o.has("material") ? o.get("material").getAsString()
                    : (materials.isEmpty() ? "minecraft:cobblestone" : materials.get(0));
            if (!o.has("materials")) materials.add(material);
            if (maxStack < 1 || maxStack > 3 || breakBudget < 0 || breakBudget > 64 || placeBudget < 0 || placeBudget > 64
                    || placeSupply < 0 || placeSupply > 4096 || cells.size() > 4_000_000 || blocks.size() > 4_000_000
                    || !material.startsWith("minecraft:"))
                throw new IllegalArgumentException("edit_bounds");
            return new EditPolicy(bool(o, "step"), breakCosts, fallCosts, bool(o, "allow_place"),
                    bool(o, "allow_bridge"), bool(o, "allow_pillar"), maxStack, breakBudget,
                    placeBudget, placeSupply, cells, blocks, material, List.copyOf(materials), extra,
                    o.has("scaffold_supply") ? Math.max(0, Math.min(4096, integer(o.get("scaffold_supply")))) : 0);
        }
        private static int integer(com.google.gson.JsonElement e) {
            if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("edit_integer");
            double n = e.getAsDouble();
            if (!Double.isFinite(n) || n != Math.rint(n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE)
                throw new IllegalArgumentException("edit_integer");
            return (int)n;
        }
        private static boolean bool(JsonObject o, String name) {
            var e = o.get(name);
            if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("edit_boolean");
            return e.getAsBoolean();
        }
        private static Map<String, Double> costs(JsonObject o) {
            var out = new HashMap<String, Double>();
            for (var e : o.entrySet()) {
                double v = e.getValue().getAsDouble();
                if (!(v > 0 && v < 10_000) || out.size() >= 512) throw new IllegalArgumentException("edit_costs");
                out.put(e.getKey(), v);
            }
            return out;
        }
    }

    // MCB-measured edit overheads (terrain_steps constants of the same names).
    static final double EDIT_STEP = 15, PLACE = 20, STACK_PLACE = 20, BRIDGE_PLACE = 15, SOLID_PLACE = 200, EDIT_CHAIN = 10;
    static final Set<String> FALLING = Set.of("minecraft:sand", "minecraft:red_sand", "minecraft:gravel",
            "minecraft:suspicious_sand", "minecraft:suspicious_gravel");
    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "fluid", "minecraft:empty",
            "collision_boxes", List.of());

    private EditPolicy edits;
    private Map<String, Object> placed;
    private final Map<State, Edit> plans = new HashMap<>();  // the edit edge that reached each state
    private final Map<State, Integer> depth = new HashMap<>();  // edit edges on the best path to each state
    private Map<Long, Map<String, Object>> overlay;  // the expanding state's planned edits, or null

    /** Turns on edit edges: dig/place steps (planner_edits) and, with extra moves, dig down, descend, pillar. */
    /** Accepted for old requests and ignored: sand or gravel beside a cut is no longer a refusal (owner ruling). */
    RoutePlanner withFallingNeighbours(boolean ignored) { return this; }

    public RoutePlanner withEdits(EditPolicy edits) {
        this.edits = edits;
        String block = !edits.materials.isEmpty() ? edits.materials.get(0) : edits.material;
        this.placed = Map.of("block", block, "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0, 0, 0, 1, 1, 1)));
        return this;
    }

    /** The state holding the scaffold_drop edit whose dropped column contains s (at target or descending straight down it). */
    private State activeScaffoldDropState(State s) {
        if (edits == null) return null;
        var edit = plans.get(s);
        if (edit != null) return edit.kind.equals("scaffold_drop") ? s : null;
        for (State cur = previous.get(s); cur != null && cur.node.x == s.node.x && cur.node.z == s.node.z; cur = previous.get(cur)) {
            var prior = plans.get(cur);
            if (prior != null) return prior.kind.equals("scaffold_drop") ? cur : null;
        }
        return null;
    }

    /** Overlay for a state being expanded: its own edit, or a dropped scaffold column it is descending. */
    private Map<Long, Map<String, Object>> overlayFor(State s) {
        var edit = plans.get(s);
        if (edit != null) return overlayOf(s, edit);
        var dropState = activeScaffoldDropState(s);
        if (dropState != null) return overlayOf(dropState, plans.get(dropState));
        if (depth.getOrDefault(s, 0) == 0) return null;
        var out = new HashMap<Long, Map<String, Object>>();
        addEarlierCuts(s, out);
        return out;
    }

    /** Planned changes: broken cells (and the falling stack over them) become air, placed ones cubes. */
    private Map<Long, Map<String, Object>> overlayOf(State owner, Edit edit) {
        if (edit == null) return null;
        var out = new HashMap<Long, Map<String, Object>>();
        for (var p : edit.breaks) {
            out.put(key(p), AIR);
            if (extra) for (var q : fallingStack(p)) out.put(key(q), AIR);
        }
        var scaffolds = new HashMap<Long, Integer>();
        for (var sc : edit.scaffold) scaffolds.put(key(sc[0], sc[1], sc[2]), sc[3]);
        for (var p : edit.places) {
            var distance = scaffolds.get(key(p));
            out.put(key(p), distance == null ? placed : Map.of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
                    "collision_boxes", List.of(List.of(0, 0, 0, 1, 1, 1)), "scaffold_distance", distance));
        }
        addEarlierCuts(previous.get(owner), out);
        return out;
    }

    /**
     * Every cell cut earlier on the best path to state stays open: with only the last edit seen, a cut cell reverted
     * to rock, so a shaft dug by downward edits was no deeper than 2 (run 20261112T033141102600Z) and a staircase
     * up out of a hole stood on a floor an earlier step had cut (a body buried under a 2-thick cap ended unreachable).
     * A player digging up stands on uncut blocks or pillars. The newest cut wins; placed cells are not carried.
     */
    private void addEarlierCuts(State from, Map<Long, Map<String, Object>> out) {
        if (from == null || depth.getOrDefault(from, 0) == 0) return;
        for (var cur = from; cur != null; cur = previous.get(cur)) {
            var e = plans.get(cur);
            if (e == null) continue;
            for (var p : e.breaks) {
                out.putIfAbsent(key(p), AIR);
                if (extra) for (var q : fallingStack(p)) out.putIfAbsent(key(q), AIR);
            }
        }
    }

    private void addEdit(Edit edit, double base, State from, List<Move> out) {
        if (edit == null) return;
        // A place that is not scaffolding needs a held block: SOLID_PLACE prices it, it does not conjure one
        // (scaffolding only, a scaffold challenge, was planned cobblestone 7 out of a tower: review of 5bb4812).
        if (edit.places.size() - edit.scaffold.size() > edits.solidSupply()) return;
        // The step motor refuses shapes outside StepShape: never plan one (a roof walk-off ended "refused").
        if (!StepShape.refusal(edit.kind, cellOf(edit.source), cellOf(edit.target), edit.breaks, edit.places,
                edit.scaffold).isEmpty()) return;
        // A downward breaks the floor and falls through the open cells below it: the only edit that drops far.
        double hp = edit.kind.equals("downward") ? fallHp(edit.source, edit.target) : 0;
        if (hp > 0 && harmless) return;
        double cost = editCost(edit, base, from) + hp * HURT_TICKS_PER_POINT;
        if (cost < Double.POSITIVE_INFINITY) out.add(new Move(edit.target, cost, edit, hp));
    }

    private static int[] cellOf(Node n) { return new int[]{n.x, (int) n.y, n.z}; }

    /** Edit cost, summed in a fixed order so equal-cost ties are deterministic. */
    private double editCost(Edit edit, double base, State from) {
        if (!ticks) return (edit.target.y > edit.source.y ? 1.4 : 1)
                + (breakPenalty + toolWearPenalty) * edit.breaks.size() + placePenalty * edit.places.size()
                + edit.breaks.stream().mapToDouble(p -> extraCost(p[0], p[1], p[2])).sum();
        double breaking = 0;
        for (var p : edit.breaks) breaking += edits.breakCosts.get(block(p)) + extraCost(p[0], p[1], p[2]);
        if (extra && !edit.breaks.isEmpty()) {  // getMiningDurationTicks includeFalling
            double falling = 0;
            for (var p : edit.breaks) for (var q : fallingStack(p)) {
                Double f = edits.fallCosts.get(block(q));
                if (f == null) return Double.POSITIVE_INFINITY;  // no break time known for it
                falling += f;
            }
            breaking += falling;
        }
        int n = edit.places.size(), bridged = 0;
        var inEdit = n > 1 ? new HashSet<Long>(n) : null;
        for (var p : edit.places) {
            boolean stackedOnEdit = inEdit != null && inEdit.contains(key(p[0], p[1] - 1, p[2]));
            var below = stackedOnEdit ? null : cell(p[0], p[1] - 1, p[2]);
            if (!stackedOnEdit && (below == null || !sturdy(below))) bridged++;
            if (inEdit != null) inEdit.add(key(p));
        }
        int solid = n - edit.scaffold.size();
        return base + EDIT_STEP + breaking + PLACE * n + SOLID_PLACE * solid
                + STACK_PLACE * Math.max(0, n - 1) + BRIDGE_PLACE * bridged
                + EDIT_CHAIN * depth.getOrDefault(from, 0);
    }

    private Object block(int[] p) { return cell(p[0], p[1], p[2]).get("block"); }

    /** terrain_steps.falling_stack: gravity blocks stacked directly above p. */
    private List<int[]> fallingStack(int[] p) {
        return CutRule.fallingOn(this::cell, p[0], p[1], p[2]);
    }

    private boolean cutAllowed(int[] p) { return new CutRule(this::cell, edits).allows(p[0], p[1], p[2]); }

    /** Owner rule: never cut a cell in the source column above the head with sand/gravel resting on it. */
    private boolean overHead(Node source, List<int[]> cuts) {
        for (var p : cuts)
            if (p[0] == source.x && p[2] == source.z && p[1] >= (int) source.y + 2 && !fallingStack(p).isEmpty()) return true;
        return false;
    }

    /**
     * A stance's feet cell: one-deep water is waded into, not cut (clearColumn lets the feet be wet), so it is
     * no cut. Small-house run 20261201T020401367420Z: a descend into a water hole under leaves listed the water
     * as a cut and was refused, and two plans spent 10000 nodes on a goal three blocks away.
     */
    private int[] feet(int x, int y, int z) {
        return wadeable(cell(x, y, z)) ? null : new int[]{x, y, z};
    }

    /** Blocks to break among points (empty and null ones skipped); null when one of them may not be broken. */
    private List<int[]> cuts(int[]... points) {
        var out = new ArrayList<int[]>();
        for (var p : points) {
            if (p == null || empty(cell(p[0], p[1], p[2]))) continue;
            if (!cutAllowed(p)) return null;
            out.add(p);
        }
        return out;
    }

    /** An edit step: support stack under the target, then headroom cuts. */
    private Edit planEdit(Node source, Node target) {
        int x = source.x, y = (int) source.y, z = source.z, tx = target.x, ty = (int) target.y, tz = target.z;
        List<int[]> places = List.of();
        if (!sturdy(cell(tx, ty - 1, tz))) {
            if (!edits.allowPlace) return null;
            var stack = new ArrayList<int[]>();
            stack.add(new int[]{tx, ty - 1, tz});
            while (!anchored(x, y, z, stack.get(stack.size() - 1))) {
                if (stack.size() >= edits.maxStack) return null;
                var p = stack.get(stack.size() - 1);
                stack.add(new int[]{p[0], p[1] - 1, p[2]});
            }
            Collections.reverse(stack);
            if (stack.size() > edits.placeBudget || stack.size() > edits.placeSupply) return null;
            for (var p : stack) {
                var c = cell(p[0], p[1], p[2]);
                if (edits.keeps(p) || !fillable(c) || edits.protectedBlocks.contains(c.get("block")))
                    return null;
            }
            places = stack;
        }
        boolean recover = source.equals(start) && !stance(source) && !scaffoldFloor(source);
        var cuts = recover
                ? (ty == y
                        ? cuts(new int[]{x, y + 1, z}, new int[]{x, y, z}, feet(tx, ty, tz), new int[]{tx, ty + 1, tz})
                        : cuts(new int[]{x, y + 1, z}, new int[]{x, y, z}, feet(tx, ty, tz), new int[]{tx, ty + 1, tz},
                                new int[]{x, y + 2, z}, new int[]{x, y + 3, z}, new int[]{tx, ty + 2, tz}))
                : (ty == y
                        ? cuts(feet(tx, ty, tz), new int[]{tx, ty + 1, tz})
                        : cuts(feet(tx, ty, tz), new int[]{tx, ty + 1, tz}, new int[]{x, y + 2, z}, new int[]{x, y + 3, z},
                                new int[]{tx, ty + 2, tz}));
        // 7 cuts: the ceiling StepMotor has always executed (the recover form proved
        // it). At 4, a +1 rise through solid rock listed 5 and was never offered, so
        // the body could dig down but not back up (iron run 20261114T201928310227Z:
        // 430 s of node-limit-incomplete plans below a 41-block shaft).
        if (cuts == null || cuts.size() > Math.min(7, edits.breakBudget) || (cuts.isEmpty() && places.isEmpty())
                || overHead(source, cuts))
            return null;
        var scaffold = scaffoldCells(places);
        // Holding scaffolding, each scaffolding cell's outline is a full block (ScaffoldingBlock.getShape): with the
        // head cell scaffolding the click ray starts inside it and hits it, never the planned face. Inside a column
        // the body climbs out first (zones run 20261122T034141954170Z: 197 sideways scaffolding steps from inside
        // the north column, none placed, each failing as no progress, a lost stance or a displaced body).
        if (!scaffold.isEmpty() && scaffolding(cell(x, y + 1, z))) return null;
        if (!scaffold.isEmpty() && scaffolding(cell(x, y - 1, z))) {
            var placedScaffold = new HashSet<Long>(scaffold.size());
            for (var s : scaffold) placedScaffold.add(key(s[0], s[1], s[2]));
            for (var s : scaffold) {
                if (ty == y && places.size() == 1 && s[1] == y - 1) continue;
                if (scaffolding(cell(s[0], s[1] - 1, s[2]))
                        || placedScaffold.contains(key(s[0], s[1] - 1, s[2])))
                    return null;
            }
        }
        return new Edit(source, target, cuts, places, "step", scaffold);
    }

    /** Support below, the source's floor beside it, or any full cube beside it to click (a wall, a log):
     *  StepMotor and terrain_placement pick the same anchor. */
    private boolean anchored(int x, int y, int z, int[] p) {
        if (sturdy(cell(p[0], p[1] - 1, p[2]))) return true;
        if (!edits.allowBridge) return false;
        if (p[1] == y - 1 && Math.abs(p[0] - x) + Math.abs(p[2] - z) == 1
                && fillable(cell(p[0], p[1] - 1, p[2])) && sturdy(cell(x, y - 1, z))) return true;
        if (cell(p[0], p[1] - 1, p[2]) == null) return false; // unknown under it, as terrain_placement
        for (var d : DIRECTIONS) if (fullDry(cell(p[0] + d[0], p[1], p[2] + d[1]))) return true;
        return false;
    }

    /** Cells to cut, plus the callers' "nothing to break" rule. */
    private List<int[]> budgeted(List<int[]> cuts) {
        return cuts == null || cuts.isEmpty() || cuts.size() > edits.breakBudget ? null : cuts;
    }

    /** Downward: break the floor, drop 1 onto a known safe cube. */
    private Edit downward(Node node) {
        int x = node.x, y = (int) node.y, z = node.z, land = y - 1;
        // Open dry cells under the floor are fallen through (a cave below, owner: a short fall is fine), to max_drop.
        while (land - 1 >= y - 1 - maxDrop && empty(cell(x, land - 1, z))) land--;
        var support = cell(x, land - 1, z);
        if (!fullDry(support) || HAZARDS.contains(support.get("block"))) return null;
        var cuts = budgeted(cuts(new int[]{x, y - 1, z}));
        return cuts == null ? null : new Edit(node, new Node(x, land, z), cuts, List.of(), "downward");
    }

    /** Descend: clear the target's feet, head and the cell above, onto a safe cube. */
    private Edit descend(Node node, int[] d) {
        int y = (int) node.y, tx = node.x + d[0], tz = node.z + d[1];
        var floor = cell(tx, y - 2, tz);
        if (!fullDry(floor) || HAZARDS.contains(floor.get("block"))) return null;
        // The fourth cut (target feet+3) is what makes the step reversible: the +1 walk
        // back needs the launch column clear to feet+3. 3-high stairs were walked down and
        // never back up (gather_dig.py 8b20de6); the planner must not offer a one-way hole.
        var cuts = budgeted(cuts(feet(tx, y - 1, tz), new int[]{tx, y, tz}, new int[]{tx, y + 1, tz},
                new int[]{tx, y + 2, tz}));
        return cuts == null ? null : new Edit(node, new Node(tx, node.y - 1, tz), cuts, List.of(), "descend");
    }

    /** Pillar edge: place under the feet while jumping (no head cut). */
    private Edit pillar(Node node) {
        int x = node.x, y = (int) node.y, z = node.z;
        if (!edits.allowPillar || !edits.allowPlace || edits.placeBudget < 1 || edits.placeSupply < 1
                || edits.keeps(x, y, z) || !empty(cell(x, y + 2, z)) || !empty(cell(x, y + 3, z)))
            return null;
        var places = List.of(new int[]{x, y, z});
        return new Edit(node, new Node(x, node.y + 1, z), List.of(), places, "pillar", scaffoldCells(places));
    }

    private boolean hasBaseScaffoldNeighbour(int x, int y, int z) {
        for (var d : DIRECTIONS) if (scaffolding(baseCell(x + d[0], y, z + d[1]))) return true;
        return false;
    }
    private boolean hasScaffoldNeighbour(int x, int y, int z) {
        for (var d : DIRECTIONS) if (scaffolding(cell(x + d[0], y, z + d[1]))) return true;
        return false;
    }

    /**
     * Drop-scaffolding shaft column (ROADMAP B2a): in vanilla Minecraft, ScaffoldingBlockItem refuses
     * clicking a non-scaffolding block when getDistance == 7, but sneak-clicking the DOWN face of an
     * overhanging scaffolding block bypasses that check and spawns a distance-7 scaffolding block that
     * falls as FallingBlockEntity and stacks up from the shaft floor. From solid rim cell (x,y,z) with
     * solid backing cell (bx,y-1,bz), StepMotor places a 5-block overhang crane [(bx,y,bz)..(bx,y+2,bz),
     * (x,y+2,z), (tx,y+2,tz)] and then sneak-clicks (tx,y+2,tz)'s DOWN face to drop the shaft column
     * [(tx,floorY,tz)..(tx,y-1,tz)].
     */
    private Edit scaffoldDrop(Node node, int[] d) {
        if (!edits.allowPlace || edits.scaffoldSupply < SCAFFOLD_DROP_CRANE + 2
                || edits.placeBudget < SCAFFOLD_DROP_CRANE + 2) return null;
        int x = node.x, y = (int) node.y, z = node.z;
        int tx = x + d[0], tz = z + d[1], bx = x - d[0], bz = z - d[1];
        if (!fullDry(cell(x, y - 1, z)) || !fullDry(cell(bx, y - 1, bz))) return null;
        if (!empty(cell(tx, y, tz)) || !empty(cell(tx, y + 1, tz))) return null;
        // Drop spawn cell (tx, y + 1, tz) must have no horizontal scaffolding neighbour (else distance <= 6, hangs).
        if (hasScaffoldNeighbour(tx, y + 1, tz)) return null;
        int[][] crane = {
                {bx, y, bz, 0}, {bx, y + 1, bz, 0}, {bx, y + 2, bz, 0},
                {x, y + 2, z, 1}, {tx, y + 2, tz, 2}
        };
        for (var p : crane) {
            var c = cell(p[0], p[1], p[2]);
            if (!empty(c) || edits.keeps(p[0], p[1], p[2])
                    || edits.protectedBlocks.contains(c.get("block"))) return null;
        }
        int limit = Math.min(edits.scaffoldSupply - SCAFFOLD_DROP_CRANE,
                Math.min(edits.placeBudget - SCAFFOLD_DROP_CRANE, SCAFFOLD_DROP_MAX));
        int cy = y - 1;
        while (y - 1 - cy < limit && empty(cell(tx, cy, tz))) {
            var c = cell(tx, cy, tz);
            if (edits.keeps(tx, cy, tz)
                    || edits.protectedBlocks.contains(c.get("block"))) return null;
            cy--;
        }
        int floorY = cy + 1, depth = y - floorY;
        if (depth < 2) return null;
        var floor = cell(tx, floorY - 1, tz);
        if (!sturdy(floor) || HAZARDS.contains(floor.get("block"))) return null;
        int baseDist = fullDry(floor) ? 0 : existingDistance(tx, floorY - 1, tz, Map.of(), 6);
        if (baseDist > 6) return null;
        var places = new ArrayList<int[]>(SCAFFOLD_DROP_CRANE + depth);
        var scaffold = new ArrayList<int[]>(SCAFFOLD_DROP_CRANE + depth);
        for (var p : crane) {
            places.add(new int[]{p[0], p[1], p[2]});
            scaffold.add(p);
        }
        for (int py = floorY; py <= y - 1; py++) {
            places.add(new int[]{tx, py, tz});
            scaffold.add(new int[]{tx, py, tz, baseDist});
        }
        return new Edit(node, new Node(tx, node.y - 1, tz), List.of(), places, "scaffold_drop", scaffold);
    }

    private static double sq(double v) { return v * v; }
}

