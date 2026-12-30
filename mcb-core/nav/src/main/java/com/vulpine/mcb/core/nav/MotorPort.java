package com.vulpine.mcb.core.nav;

/**
 * The body's motors (mcb-body: RouteMotor, StepMotor, LeapMotor, GlideMotor, TideMotor over the live player; tests: a
 * scripted or walking motor). One order runs at a time: starting one replaces the running one.
 * The motors tick after the navigator in the same server tick. A start returns "" when the
 * motor took the order, else the refusal code its constructor gave (route_edge_permission,
 * native_step_shape, leap_permission, ...); a refusal means the navigator built a bad order.
 */
public interface MotorPort {
    String startRoute(RouteOrder order);

    String startStep(StepOrder order);

    String startLeap(LeapOrder order);

    /** A flight in the air lands before a later order begins, and its status says so ({@code GlideMotor.COMMITTED}). */
    String startFlight(FlightOrder order);

    /** A ride on a Riptide trident; it may be broken off at any time. */
    String startTide(TideOrder order);

    /**
     * One plain hit at an entity in the way, now, beside whatever order runs (it takes no motor slot). It never sweeps:
     * nobody beside the target is touched. Returns "" when it landed, else why not (not_found, out_of_reach,
     * no_line_of_sight, or the refusal for a person, pet or villager).
     */
    String strike(String uuid);

    /** Stops whatever runs; its status then reads NEEDS_REPLAN with this reason, or IDLE. */
    void cancel(String reason);

    MotorStatus status();
}
