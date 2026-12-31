package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Everything one walk knows: its goal and spots, the plan and route being followed, the order
 * in the motor, what it edited, and how it ends. Plain state: Planning, Following and Reflex
 * change it, the Navigator settles it.
 */
final class Walk {
    enum Phase { START, PLAN, FOLLOW, REFLEX, HEAL, BREATHE, FIGHT, FLY }

    /** What the motor was last given: nothing, a window of the route, a centring, a step, a leap, a retreat or a flight. */
    enum Kind { NONE, ROUTE, CENTRE, STEP, LEAP, RETREAT, FLIGHT, TIDE }

    final GoToAction action;
    /** Searches in a row whose route the place had moved away from by the time it was found. */
    int overtaken;
    /** Another place once the walk was redirected. */
    Goal goal;
    /** Where to go instead, taken at the next point the body can turn; null when it stays. */
    Goal.Near next;
    final WalkRules rules;
    /** Cells to break or use. */
    private final Set<Cell> targets;
    final EdgeMemory edges;
    /** Cells that changed after the current plan began searching: its route may run over what it never saw. */
    final Set<Cell> heard = new LinkedHashSet<>();
    final NavClock clock = new NavClock();
    Ends ends;
    Progress progress = new Progress();
    /** The plan searched now is for the next stage of a long way up or down, not for the goal; and how far the stages went. */
    boolean staging;
    int stage, climbed = Integer.MIN_VALUE, sunk = Integer.MAX_VALUE;
    /** The last stage could not be reached: the next plan is for the goal, with no stage in its place. */
    boolean unstaged;
    /** The stage searched now may lead anywhere: it could not be dug to straight on. */
    boolean wide;
    /** Out of nodes with every way dug and built that there might be, it was searched for one on foot alone. */
    boolean footed;
    /** It goes that way: what is left of it is searched so, too. */
    boolean onFoot;
    /** It goes in stages: the next one is planned at once, without a search for the goal that ran out of nodes before. */
    boolean inStages;
    /** Routes in a row that were stale before the body took a step on them. */
    int stale;
    /** The fewest nodes that were ever left of a way to the goal. */
    private int leastLeft = Integer.MAX_VALUE;
    /** Ticks it has waited at the end of its route for the body to come to rest. */
    int resting;

    Phase phase = Phase.START;
    /** A phase change asks to run the new phase in the same tick (no idle tick between plan and order). */
    boolean again;
    long startTick = -1;

    /** The exclusions were cleared once since a stand was last dropped: a second dead end is final. */
    boolean cleared;

    /** The step in the motor cuts a spot a failed order pointed at; a second failure there is not cut again. */
    boolean clearing;
    /**
     * Where the last failed order stopped and what the map had wrong there ("x,y,z state"); named in the outcome of a
     * walk that ends before an order finishes. "" once an order finishes.
     */
    String trouble = "";

    /** Doors, gates and hatches a refused order pointed at that the body was left to open: a second refusal there is not. */
    final java.util.Set<com.vulpine.mcb.core.world.Cell> opening = new java.util.HashSet<>();

    // Plan in progress.
    /** The search while it runs; null once it ends, when only its terms are kept (see {@link PlanRequests.Built}). */
    RoutePlanner planner;
    PlanRequests.Terms terms;
    String planId = "";

    /**
     * The relaxed search run after a failed plan (the same plan with other jobs' cells allowed); null when none runs.
     * It tells whether those cells are why the walk failed.
     */
    RoutePlanner probe;
    int probeLimit;
    /** The probe ran for the current plan input: a second failure is final. */
    boolean probed;
    /** How the walk fails when the probe blames none of their cells: what it would have failed with unprobed. */
    String unblamed = GoToAction.UNREACHABLE;
    /** The other jobs' cells the relaxed route edits, set when the walk fails {@code others_cells}. */
    Set<Cell> othersCells = Set.of();
    /** What the last plan asked, so the relaxed search asks the same. */
    PlanRequests.PlanInput input;

    /**
     * The next plan, searched from the end of the route being walked while the body walks it (a driver's GPS plans the
     * road past the next junction before the car is there). Taken up where it got to when the route is over.
     */
    static final class Prefetch {
        final RoutePlanner planner;
        final PlanRequests.Terms terms;
        final PlanRequests.PlanInput input;
        final String planId;
        /** Cells that changed after it began searching: its route may run over what it never saw. */
        final Set<Cell> heard = new LinkedHashSet<>();
        int expanded;

        Prefetch(PlanRequests.Built built, PlanRequests.PlanInput input, String planId) {
            this.planner = built.planner();
            this.terms = built.terms();
            this.input = input;
            this.planId = planId;
        }

        Node start() {
            return input.start();
        }
    }

    /** The plan searched on the way; null when none runs. */
    Prefetch prefetch;
    /** A prefetch dropped since the last report, and why; null when none was. */
    String droppedId, droppedWhy;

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

    /** A block change this tick freed an edge or a stand this walk had given up on: a route near it stops. */
    boolean freed;

    /** The plan is held back because the body is in the air: planning from a fractional, unsupported pose finds nothing. */
    boolean airborne;

    // Healing wait: the hit points a refused drop needs, the meal in progress, when the next walk_healing is due.
    double healNeeded;
    Action eating;
    long healEmitAt;

    // Breathing wait / surfacing: target air to refill to before diving, periodic log tick, and submerged escape budget.
    int airNeeded;
    long breatheEmitAt;
    int breatheSubmergedTicks;

    // Flying: how far the goal was and where it was when the flight set out, and the flights that got nowhere.
    double flownFrom;
    Cell flownTo;
    int flightsFailed;
    /** Why a body with wings walked last; named once. */
    String grounded = "";

    /** Where the last ride on a trident began or ended. */
    Cell rideEnded;

    // Fighting back: the body's fight in progress, and how many fights in a row ran out of time.
    Action fight;
    int fightsTimedOut;
    /** The mob that started the fight in progress. */
    String fightWith;
    /** Mobs a fight did not get to, by uuid: left be for a while, so that they do not hold the walk up. */
    final Map<String, Unmet> unmet = new java.util.HashMap<>();

    /** Until when a mob is left be, and the health below which it is not: it bites after all. */
    record Unmet(long until, double health) {
    }

    // Counters and the last words, for the outcome.
    int plans, replans;
    String lastPlan = "", motorReason = "";
    boolean boxedIn;
    /** What last hindered the walk without a word against its stand ({@link GoToAction#BODY_IN_WAY} ...); "" when nothing. */
    private String hindrance = "";
    /** Hit points lost since the walk began (hunger, mobs and falls alike). */
    double damage;
    String noSpotWhy = "";
    private double lastHitPoints = Double.NaN;

    /** null while the walk runs; "" arrived; else the failure reason. */
    String ending;

    Walk(Goal goal, WalkRules rules) {
        this(goal, rules, new EdgeHistory());
    }

    /** history: the body's failed edges across walks, which this walk's failures are written to. */
    Walk(Goal goal, WalkRules rules, EdgeHistory history) {
        this.edges = new EdgeMemory(history);
        this.goal = goal;
        this.rules = Objects.requireNonNull(rules, "rules");
        this.action = new GoToAction(goal, () -> broken);
        this.ends = new Ends(goal);
        this.targets = switch (goal) {
            case Goal.Reach r -> r.purpose() == Goal.Purpose.PLACE ? Set.of() : Set.of(r.target());
            case Goal.ReachAny any -> any.targets();
            case Goal.StandOn s -> Set.of();
            case Goal.Near n -> Set.of();
        };
    }

    /** A near goal's region; for other goals the nearest stand (the plan ends on any of them). */
    Goal.Near destination() {
        return goal instanceof Goal.Near n ? n : Goal.near(ends.focus(), 0);
    }

    /** The cell the walk heads for: a near goal's centre, else the stand its route ends on or the nearest one; empty before the first plan. */
    Optional<Cell> stance() {
        return goal instanceof Goal.Near n ? Optional.of(n.centre()) : Optional.ofNullable(ends.focus());
    }

    /**
     * The block the walk is for: a reach goal's target (the cell a place goal fills), the target of a reach-any goal
     * nearest the stand it heads for; empty for a goal that is only a place to be.
     */
    Optional<Cell> workBlock() {
        return switch (goal) {
            case Goal.Reach r -> Optional.of(r.target());
            case Goal.ReachAny any -> {
                Cell from = ends.focus();
                yield from == null ? Optional.of(any.targets().first())
                    : any.targets().stream().min(Comparator.comparingLong((Cell c) -> c.distanceSquared(from)).thenComparing(c -> c));
            }
            case Goal.StandOn s -> Optional.empty();
            case Goal.Near n -> Optional.empty();
        };
    }

    private Cell spotOrNull(Pose end) {
        // A near goal is not a spot: the body's own cell is where the walk ended up.
        if (goal instanceof Goal.Near) return ending.isEmpty() ? Arrival.feet(end) : null;
        // A body may arrive in passing, on another stand than the one it walked to.
        return ending.isEmpty() && ends.prices().containsKey(Arrival.feet(end)) ? Arrival.feet(end) : ends.last();
    }

    /** A route point was reached, a step broke or placed a block, or an edit was confirmed. */
    void advanced(long tick) {
        clock.moved(tick);
        action.advance();
    }

    /**
     * On a way that ends at the goal, each node nearer its end is a gain, though the way leads off from the goal first (out
     * of a mine by its own long tunnel). Only a way with less of it left than any before counts, so ways that replace one
     * another without end are still no progress.
     */
    void nearer(long tick) {
        if (feed == null || !feed.reached()) return;
        int left = feed.nodes().size() - index;
        if (left >= leastLeft) return;
        leastLeft = left;
        clock.gained(tick);
    }

    boolean running() {
        return ending == null && action.status() == GoToAction.Status.RUNNING;
    }

    void go(Phase next) {
        phase = next;
        again = true;
    }

    /**
     * No search, edit, jump, retreat or landing is under way: the body walks a plain route, or is between two orders.
     * The search from the end of a cut route counts as one: a place that moves faster than a search takes would
     * otherwise drop each before it is walked.
     */
    boolean canTurn(Frame f) {
        boolean plain = kind == Kind.NONE || kind == Kind.ROUTE;
        boolean turning = phase == Phase.FOLLOW && prefetch != null && feed.cut();
        return plain && !turning && !f.airborne() && (phase == Phase.FOLLOW || (phase == Phase.PLAN && planner == null));
    }

    /** Heads for the next place. What the motor proved bad and the stuck clock stay; what measured the old place goes. */
    void turn(long tick) {
        head(tick);
        replan();
    }

    /** The walk is for the next place from now on; what the body does about it is the caller's. */
    void head(long tick) {
        goal = next;
        next = null;
        action.redirected(goal);
        ends = new Ends(goal);
        progress = new Progress();
        staging = false;
        climbed = Integer.MIN_VALUE;
        sunk = Integer.MAX_VALUE;
        unstaged = false;
        wide = false;
        footed = false;
        onFoot = false;
        inStages = false;
        leastLeft = Integer.MAX_VALUE;
        cleared = false;
        passed();
        clock.gained(tick);
        dropPrefetch("redirected");
    }

    /** Back to planning from wherever the body is; the last route stays as the favoured one. */
    void replan() {
        dropPrefetch("replanned");
        planner = null;
        staging = false;
        probe = null;
        probed = false;
        clearing = false;
        idle();
        go(Phase.PLAN);
    }

    /** The plan searched on the way is for a route this walk no longer ends on: it goes, named in the next report. */
    void dropPrefetch(String why) {
        if (prefetch == null) return;
        droppedId = prefetch.planId;
        droppedWhy = why;
        prefetch = null;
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

    /**
     * Something other than the stand hindered the walk (another body in the way, cells somebody took, a motor
     * that ran out of time): the cause is kept until an order the motor finishes shows the walk past it.
     */
    void hindered(String cause) {
        hindrance = cause;
    }

    /** A body stands in the way at route node {@code from}: whoever sent the walk sees which cells it means to go by. */
    void heldUp(int from) {
        hindered(GoToAction.BODY_IN_WAY);
        action.holdUp(feed.nodes().stream().skip(from).map(n -> new Cell(n.x(), (int) Math.floor(n.y()), n.z())).distinct().toList());
    }

    /** An order finished: the walk is past what hindered it. */
    void passed() {
        action.holdUp(List.of());
        hindrance = "";
        trouble = "";
    }

    /** What the clocks ended the walk with, or the hindrance a walk that stalled after it names instead. */
    String clockEnd(String why) {
        return hindrance.isEmpty() ? why : hindrance;
    }

    /**
     * No route left: cells another job took are why when the walk was last turned back by them; a motor that refused
     * orders over a spot nothing could clear or avoid is why when the walk was last turned back by that.
     */
    String deadEnd() {
        if (hindrance.equals(GoToAction.CELLS_TAKEN) || hindrance.equals(GoToAction.REFUSED)
            || hindrance.equals(GoToAction.BODY_IN_WAY)) return hindrance;
        return GoToAction.UNREACHABLE;
    }

    /** Failed because the motor refused what the navigator built: the code is the detail. */
    void refused(String code) {
        motorReason = code;
        ending = GoToAction.REFUSED;
    }

    /**
     * Cells no step of this walk may cut away: the footholds it placed, and the targets it walks to (breaking those is
     * the caller's work, with the caller's tool; a chest to open must not be dug through).
     */
    Set<Cell> kept() {
        Set<Cell> kept = new HashSet<>(placed);
        kept.addAll(targets);
        return kept;
    }

    /** A step finished: cells it placed and broke join the ledger. A block this walk placed and then broke nets out. */
    /**
     * Stops the motor. A step it is in the middle of has broken and placed blocks already: they are the walk's own,
     * and a caller that mends what its walks open must hear of them too.
     */
    void halt(MotorPort motor, String reason) {
        if (kind == Kind.STEP) {
            MotorStatus s = motor.status();
            if (s.id().equals(orderId)) record(s);
        }
        motor.cancel(reason);
    }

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

    NavOutcome outcome(Pose end, long now, Set<Cell> served) {
        // A walk that ends with a spot the motor failed on and nobody cleared names it.
        String why = ending.isEmpty() || trouble.isEmpty() ? motorReason : motorReason + " at " + trouble;
        return new NavOutcome(ending, end, spotOrNull(end), startTick < 0 ? 0 : now - startTick, plans,
            replans, lastPlan, why, boxedIn, List.copyOf(placed), broken, damage, noSpotWhy, new TreeSet<>(served),
            new TreeSet<>(othersCells));
    }
}
