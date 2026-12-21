package com.vulpine.mcb.core.sim.physics;

/**
 * Status effects and enchantments that change motion: Speed, Slowness, Jump Boost, Slow Falling, Levitation, Depth Strider,
 * Dolphin's Grace. Hook points of {@link PlayerPhysics}; every method is a no-op until the potions slice fills it in (this
 * file and its tests are that slice's own, state included).
 */
final class PotionEffects {
    private final PlayerPhysics body;

    PotionEffects(PlayerPhysics body) {
        this.body = body;
    }

    /** A factor on the walking speed (Speed, Slowness). */
    double speedFactor() {
        return 1;
    }

    /** The jump's push in place of {@code base} (Jump Boost). */
    double jump(double base) {
        return base;
    }

    /** The vertical velocity after this tick's gravity, where {@code vy} is the speed before it and {@code plain} the vanilla result (Slow Falling, Levitation). */
    double gravity(double vy, double plain) {
        return plain;
    }

    /** The swim acceleration in place of {@code base} (Depth Strider, Dolphin's Grace). */
    double swimSpeed(double base) {
        return base;
    }
}
