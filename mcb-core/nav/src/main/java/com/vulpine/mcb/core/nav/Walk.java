package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Everything one walk knows: its goal and spots, the plan and route being followed, the order
 * in the motor, what it edited, and how it ends. Plain state: Planning, Following and Reflex
 * change it, the Navigator settles it.
 */
final class Walk {
    enum Phase { START, PLAN, FOLLOW, REFLEX, HEAL }

    /** What the motor was last given: nothing, a window of the route, a centring, a step, a gap or a retreat. */
    enum Kind { NONE, ROUTE, CENTRE, STEP, GAP, RETREAT }

    final GoToAction action;
    final Goal goal;
    final WalkRules rules;
    final EdgeMemory edges = new EdgeMemory();
    final NavClock clock = new NavClock();
    /** How often each spot was centred on; one that does not work after that is given up. */
    final Map<Cell, Integer> centred = new HashMap<>();
    /** Ticks it has waited at the end of its route for the body to come to rest. */
    int resting;

    Phase phase = Phase.START;
    /** A phase change asks to run the new phase in the same tick (no idle tick between plan and order). */
    boolean again;
    long startTick = -1;

    /** Spots to try in order; candidate is the one in play. */
    List<Cell> candidates = List.of();
    int candidate;
    /** The exclusions were cleared once for this spot: a second dead end is final. */
    boolean cleared;

    // Plan in progress.
    RoutePlanner planner;
    PlanRequests.Built built;
    String planId = "";

    // Route being followed: the plan's route, where the body is on it, and the last route (favoured by the next plan).
    RouteFeed feed;
    int index;
    List<Node> favored = List.of();

    // The order in the motor.
    Kind kind = Kind.NONE;
    String orderId = "";
    /** Route window: the route indices it covers; step / gap: from is the edge's first node. */
    int from, to, lastNext;
    RoutePlanner.Edit edit;
    Node jumpFrom, jumpTo;
    Map<Cell, String> priorStates = Map.of();

    // What the walk edited.
    final Set<Cell> placed = new LinkedHashSet<>();
    final Map<Cell, String> broken = new TreeMap<>();

    /** The plan is held back because the body is in the air: planning from a fractional, unsupported pose finds nothing. */
    boolean airborne;

    // Healing wait: the hit points a refused drop needs, the meal in progress, when the next walk_healing is due.
    double healNeeded;
    Action eating;
    long healEmitAt;

    // Counters and the last words, for the outcome.
    int plans, replans;
    String lastPlan = "", motorReason = "";
    boolean boxedIn;
    /** Hit points lost since the walk began (hunger, mobs and falls alike). */
    double damage;
    String noSpotWhy = "";
    private double lastHitPoints = Double.NaN;

    /** null while the walk runs; "" arrived; else the failure reason. */
    String ending;

    Walk(Goal goal, WalkRules rules) {
        this.goal = goal;
        this.rules = Objects.requireNonNull(rules, "rules");
        this.action = new GoToAction(goal);
    }

    Cell target() {
        return candidates.get(candidate);
    }

    /** The cells a plan may end in: the spot in play, or a near goal's whole region. */
    Goal.Near destination() {
        return goal instanceof Goal.Near n ? n : Goal.near(target(), 0);
    }

    private Cell spotOrNull(Pose end) {
        // A near goal is not a spot: the body's own cell is where the walk ended up.
        if (goal instanceof Goal.Near) return ending.isEmpty() ? Arrival.feet(end) : null;
        return candidates.isEmpty() ? null : candidates.get(Math.min(candidate, candidates.size() - 1));
    }

    boolean running() {
        return ending == null && action.status() == GoToAction.Status.RUNNING;
    }

    void go(Phase next) {
        phase = next;
        again = true;
    }

    /** Back to planning from wherever the body is; the last route stays as the favoured one. */
    void replan() {
        planner = null;
        idle();
        go(Phase.PLAN);
    }

    void idle() {
        kind = Kind.NONE;
        orderId = "";
    }

    void order(Kind kind, String id) {
        this.kind = kind;
        this.orderId = id;
        this.lastNext = 0;
    }

    void arrive() {
        ending = "";
    }

    void fail(String reason) {
        ending = reason;
    }

    /** Failed because the motor refused what the navigator built: the code is the detail. */
    void refused(String code) {
        motorReason = code;
        ending = GoToAction.REFUSED;
    }

    /** Footholds as the planner must protect them: a later step never cuts away what this walk placed. */
    Set<Cell> ownFootholds() {
        return placed;
    }

    /** A step finished: cells it placed and broke join the ledger. A block this walk placed and then broke nets out. */
    void record(MotorStatus s) {
        for (Cell c : s.placed()) placed.add(c);
        for (Cell c : new ArrayList<>(s.broken())) {
            if (placed.remove(c)) continue;
            String before = priorStates.get(c);
            if (before != null) broken.put(c, before);
        }
    }

    /** Sums every drop in hit points the body shows between ticks; a rise (healing) is never netted against it. */
    void observe(Condition body) {
        double hp = body.fall().hitPoints();
        if (hp < lastHitPoints) damage += lastHitPoints - hp;
        lastHitPoints = hp;
    }

    NavOutcome outcome(Pose end, long now) {
        return new NavOutcome(ending, end, spotOrNull(end), startTick < 0 ? 0 : now - startTick, plans,
            replans, lastPlan, motorReason, boxedIn, List.copyOf(placed), broken, damage, noSpotWhy);
    }
}
