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

    /**
     * 63 expansions per tick and body: what a live server gets out of its 10 ms. 31 plans of 2026-11-30 that took
     * several ticks made 68-109 a tick (median 76; the search looks at the clock every 64). In nodes, not in time,
     * so that a simulated run is the same on every machine.
     */
    PlanBudget LIVE_NODES = () -> 0;
}
