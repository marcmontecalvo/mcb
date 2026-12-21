package com.vulpine.mcb.core.sim.physics;

/**
 * Pushes from outside: knockback from a hit, an explosion, a wind burst. Hook points of {@link PlayerPhysics}; every method
 * is a no-op until the impulse slice fills it in (this file and its tests are that slice's own, queued pushes included).
 */
final class Impulses {
    private final PlayerPhysics body;

    Impulses(PlayerPhysics body) {
        this.body = body;
    }

    /** Called at the start of each tick: applies the pushes queued for it to the body's velocity. */
    void apply() {
    }
}
