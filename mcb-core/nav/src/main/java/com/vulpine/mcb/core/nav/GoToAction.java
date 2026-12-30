package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The {@link Action} a {@link Navigator} hands out for one goTo. RUNNING until the walk ends;
 * then DONE, or FAILED with one of the short codes below; {@link #outcome()} carries the
 * structured detail either way.
 */
public final class GoToAction implements Action {
    /** The planner proved no goal spot can be reached from here (nothing left to try). */
    public static final String UNREACHABLE = "unreachable";
    /** A reach goal with no standing spot from which the target can be reached. */
    public static final String NO_SPOT = "no_spot";
    /** The walk kept moving but got no closer to the goal for NavClock.NO_GAIN_TICKS. */
    public static final String NO_PROGRESS = "no_progress";
    /** The body made no progress at all (no route point, edit or movement) for NavClock.STUCK_TICKS. */
    public static final String STUCK = "stuck";
    /**
     * A clock ended the walk (stuck or no_progress) after the walk last had to give way to another body: a body's box
     * stood on its edge and the motor made no progress. The stand is not at fault; try again when the body has moved on.
     */
    public static final String BODY_IN_WAY = Action.BODY_IN_WAY;
    /**
     * A clock ended the walk, or no way was left, after another body or job came to own cells its plan would have
     * edited. The stand is not at fault; try again when they are let go.
     */
    public static final String CELLS_TAKEN = Action.CELLS_TAKEN;
    /** A clock ended the walk after a motor ran out of time on a route, step or gap: timing, not the stand. */
    public static final String DEADLINE = Action.DEADLINE;
    /**
     * The walk's only way edits cells another running job owns: the same search, with their cells allowed, reaches the
     * goal. {@link #othersCells()} names them. The goal is fine; the caller waits for that job.
     */
    public static final String OTHERS_CELLS = Action.OTHERS_CELLS;
    /** cancel(), or a newer goTo replaced this one. */
    public static final String CANCELLED = "cancelled";
    /**
     * Hostiles kept the body fighting where it stood: two fights in a row ran out of time. The detail names how the
     * last one ended. Nothing against the goal; somebody has to clear the mobs or the walk goes another time.
     */
    public static final String UNDER_ATTACK = "under_attack";
    /** A motor refused an order the navigator built: a navigator / motor disagreement to fix. */
    public static final String REFUSED = "refused";

    private Goal goal;
    private Status status = Status.RUNNING;
    private NavOutcome outcome;
    private long advances;
    private List<Cell> heldUp = List.of();

    /** What the walk has broken so far. */
    private final Supplier<Map<Cell, String>> soFar;

    GoToAction(Goal goal) {
        this(goal, Map::of);
    }

    GoToAction(Goal goal, Supplier<Map<Cell, String>> soFar) {
        this.goal = Objects.requireNonNull(goal, "goal");
        this.soFar = Objects.requireNonNull(soFar, "soFar");
    }

    /** Where the walk heads: the newest place once it was redirected. */
    public Goal goal() {
        return goal;
    }

    void redirected(Goal to) {
        goal = to;
    }

    @Override public Status status() { return status; }

    @Override public String reason() { return outcome == null ? "" : outcome.reason(); }

    @Override public String detail() { return outcome == null ? "" : outcome.text(); }

    @Override public boolean boxedIn() { return outcome != null && outcome.boxedIn(); }

    @Override public Set<Cell> othersCells() { return outcome == null ? Set.of() : outcome.othersCells(); }

    @Override public Map<Cell, String> broken() { return outcome == null ? Map.copyOf(soFar.get()) : outcome.broken(); }

    @Override public List<Cell> placed() { return outcome == null ? List.of() : outcome.placed(); }

    /** Null while RUNNING. */
    public NavOutcome outcome() { return outcome; }

    @Override public long advances() { return advances; }

    void advance() {
        advances++;
    }

    @Override public List<Cell> heldUp() { return heldUp; }

    void holdUp(List<Cell> way) {
        heldUp = way;
    }

    void settle(NavOutcome end) {
        if (status != Status.RUNNING) throw new IllegalStateException("walk already " + status);
        outcome = Objects.requireNonNull(end, "end");
        status = end.arrived() ? Status.DONE : Status.FAILED;
    }
}
