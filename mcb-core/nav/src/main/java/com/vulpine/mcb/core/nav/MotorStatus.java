package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Objects;

/**
 * What the body's motor is doing, read at the start of each navigator tick. state: FOLLOWING
 * while it runs; a route, leap, flight or ride ends DONE; a step ends EDITS_READY (its edits made, the body
 * has not moved onto the target yet unless kind is pillar / downward); any of them ends
 * NEEDS_REPLAN with the motor's reason code (route_no_progress, native_step_deadline, ...).
 * nextIndex: the route point the motor is heading to. placed / broken: cells this step edited.
 * detail: where and how the motor gave up, for the log only (a swept stop names its check, its
 * route step and the body's pose); empty when it has nothing to add. Nothing decides on it.
 */
public record MotorStatus(Kind kind, String id, State state, String reason, int nextIndex,
                          List<Cell> placed, List<Cell> broken, String detail) {
    public enum Kind { NONE, ROUTE, STEP, LEAP, FLIGHT, TIDE }

    public enum State { IDLE, FOLLOWING, DONE, EDITS_READY, NEEDS_REPLAN }

    public static final MotorStatus IDLE = new MotorStatus(Kind.NONE, "", State.IDLE, "", 0, List.of(), List.of());

    public MotorStatus {
        placed = List.copyOf(placed);
        broken = List.copyOf(broken);
        Objects.requireNonNull(detail, "detail");
    }

    /** A status with no detail. */
    public MotorStatus(Kind kind, String id, State state, String reason, int nextIndex,
                       List<Cell> placed, List<Cell> broken) {
        this(kind, id, state, reason, nextIndex, placed, broken, "");
    }
}
