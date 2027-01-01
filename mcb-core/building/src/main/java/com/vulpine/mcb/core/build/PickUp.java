package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * One body walks to a fallen block of scaffolding and picks it up by standing at it, as a player does. Done once it no
 * longer lies there; failed when the walk fails, or the body got there and it still lies after the pickup delay.
 */
final class PickUp implements Task {
    /** An item's pickup delay is 10 ticks; a body that arrived gets twice that before the go counts as failed. */
    static final int ARRIVED_WAIT_TICKS = 20;

    private final Body body;
    private final Fallen fallen;
    private final Drop drop;
    private final WalkRules rules;
    private Action walk;
    private long until = -1;
    private Status status = Status.RUNNING;
    private String reason = "";

    /** The ends of the legs of the way there, one after the other: a drop far off is gone for by the way the crew knows. */
    private final Deque<Cell> legs;

    PickUp(Body body, Fallen fallen, Drop drop, WalkRules rules, List<Cell> legs) {
        this.legs = new ArrayDeque<>(legs);
        this.body = body;
        this.fallen = fallen;
        this.drop = drop;
        this.rules = rules.withPurpose(WalkPurpose.PICKUP);
    }

    Drop drop() {
        return drop;
    }

    Fallen source() {
        return fallen;
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        if (!fallen.lies(drop)) {
            if (walk != null && walk.status() == Action.Status.RUNNING) body.cancel();
            return end(Status.DONE, "");
        }
        if (walk == null) {
            Set<Cell> stands = fallen.stands(drop);
            if (stands.isEmpty()) return end(Status.DONE, ""); // the floor there has just been opened
            walk = body.goTo(legs.isEmpty() ? Goal.standOn(stands) : Goal.near(legs.getFirst(), 1.5, 1), rules);
        }
        if (!legs.isEmpty() && walk.status().terminal()) {
            if (walk.status() == Action.Status.FAILED && Action.hindered(walk.reason())) return end(Status.FAILED, walk.reason());
            if (walk.status() == Action.Status.DONE) legs.removeFirst();
            else legs.clear(); // from here on it looks for the way by itself
            walk = null;
            return status;
        }
        switch (walk.status()) {
            case RUNNING -> {
                return status;
            }
            case FAILED -> {
                return end(Status.FAILED, walk.reason());
            }
            case DONE -> {
                if (until < 0) until = tick + ARRIVED_WAIT_TICKS;
                return tick < until ? status : end(Status.FAILED, "not_picked_up");
            }
        }
        return status;
    }

    /** The go failed, and not because another body, another job's cells or the clock cut the walk short. */
    boolean failedWalk() {
        return status == Status.FAILED && !Action.hindered(reason);
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (walk != null && walk.status() == Action.Status.RUNNING) body.cancel();
        end(Status.FAILED, "cancelled");
    }

    private Status end(Status to, String why) {
        status = to;
        reason = why;
        return to;
    }
}
