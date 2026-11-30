package com.vulpine.mcb.core.nav;

/**
 * The body's motors (mcb-body: RouteMotor, StepMotor, GapMotor over the live player; tests: a
 * scripted or walking motor). One order runs at a time: starting one replaces the running one.
 * The motors tick after the navigator in the same server tick. A start returns "" when the
 * motor took the order, else the refusal code its constructor gave (route_edge_permission,
 * native_step_shape, gap_permission, ...); a refusal means the navigator built a bad order.
 */
public interface MotorPort {
    String startRoute(RouteOrder order);

    String startStep(StepOrder order);

    String startGap(GapOrder order);

    /** Stops whatever runs; its status then reads NEEDS_REPLAN with this reason, or IDLE. */
    void cancel(String reason);

    MotorStatus status();
}
