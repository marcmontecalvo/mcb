package com.vulpine.mcb.core.sim.physics;

/**
 * What the block under or around a body does to its motion: ice and slime slipperiness, slime bounce, honey and soul sand
 * slowing, flowing water and bubble columns. Hook points of {@link PlayerPhysics}; every method here is a no-op until the
 * block-effects slice fills it in (this file and its tests are that slice's own).
 */
final class BlockEffects {
    private final PlayerPhysics body;

    BlockEffects(PlayerPhysics body) {
        this.body = body;
    }

    /** The slipperiness multiplier of the block under the feet in place of the stone default {@code base} (0.6). */
    double friction(double base) {
        return base;
    }

    /** A factor on the walking speed from the block stood in or on (soul sand, honey). */
    double speedFactor() {
        return 1;
    }

    /** A factor on the jump's push from the block stood on (honey). */
    double jumpFactor() {
        return 1;
    }

    /** Called after the tick's move, before gravity and drag: slime bounce, honey slide, anything the landing does. */
    void afterMove() {
    }

    /** Called in water each tick: a current (flowing water, bubble column) pushes the body. */
    void current() {
    }
}
