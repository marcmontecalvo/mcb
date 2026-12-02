package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import java.util.Objects;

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
    /** cancel(), or a newer goTo replaced this one. */
    public static final String CANCELLED = "cancelled";
    /** A motor refused an order the navigator built: a navigator / motor disagreement to fix. */
    public static final String REFUSED = "refused";

    private Goal goal;
    private Status status = Status.RUNNING;
    private NavOutcome outcome;
    private long advances;

    GoToAction(Goal goal) {
        this.goal = Objects.requireNonNull(goal, "goal");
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

    /** Null while RUNNING. */
    public NavOutcome outcome() { return outcome; }

    @Override public long advances() { return advances; }

    void advance() {
        advances++;
    }

    void settle(NavOutcome end) {
        if (status != Status.RUNNING) throw new IllegalStateException("walk already " + status);
        outcome = Objects.requireNonNull(end, "end");
        status = end.arrived() ? Status.DONE : Status.FAILED;
    }
}
