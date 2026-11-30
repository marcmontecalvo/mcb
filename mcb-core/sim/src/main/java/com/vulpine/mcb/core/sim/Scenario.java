package com.vulpine.mcb.core.sim;

/**
 * A repeatable bench scenario: builds a fresh simulation with {@code bodies} bodies and its
 * job(s) already started. {@link Bench} steps it until no job runs, or {@link #maxTicks()}.
 * The scenario must be deterministic: same body count, same run.
 */
public interface Scenario {
    String name();

    Simulation build(int bodies);

    long maxTicks();
}
