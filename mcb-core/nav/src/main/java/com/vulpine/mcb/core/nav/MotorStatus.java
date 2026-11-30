package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * What the body's motor is doing, read at the start of each navigator tick. state: FOLLOWING
 * while it runs; a route or gap ends DONE; a step ends EDITS_READY (its edits made, the body
 * has not moved onto the target yet unless kind is pillar / downward); any of them ends
 * NEEDS_REPLAN with the motor's reason code (route_no_progress, native_step_deadline, ...).
 * nextIndex: the route point the motor is heading to. placed / broken: cells this step edited.
 */
public record MotorStatus(Kind kind, String id, State state, String reason, int nextIndex,
                          List<Cell> placed, List<Cell> broken) {
    public enum Kind { NONE, ROUTE, STEP, GAP }

    public enum State { IDLE, FOLLOWING, DONE, EDITS_READY, NEEDS_REPLAN }

    public static final MotorStatus IDLE = new MotorStatus(Kind.NONE, "", State.IDLE, "", 0, List.of(), List.of());

    public MotorStatus {
        placed = List.copyOf(placed);
        broken = List.copyOf(broken);
    }
}
