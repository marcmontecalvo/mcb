package com.vulpine.mcb.core.nav;

/**
 * How long this body's plans may search this tick. mcb-body returns System.nanoTime() + 10 ms
 * (the old PLAN_SLICE_NANOS); tests return Long.MAX_VALUE (finish now) or 0 (63 expansions per
 * call, deterministic). The search order never depends on it, only the tick a plan completes.
 * The wall clock stays here, out of the decision logic.
 */
public interface PlanBudget {
    long sliceDeadlineNanos();

    PlanBudget UNLIMITED = () -> Long.MAX_VALUE;
}
