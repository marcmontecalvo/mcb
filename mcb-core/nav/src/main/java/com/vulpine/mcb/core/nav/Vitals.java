package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FallDamage;

/**
 * Body facts the walk needs beyond {@link com.vulpine.mcb.core.body.Pose}: horizontal velocity,
 * water (feet / eyes), air (0..maxAir), food (0..20) and the body's fall profile. The profile
 * carries health, absorption, armour and effects: what a fall costs depends on all of them, so the
 * planner and the motors are given the profile, not a bare health number.
 */
public record Vitals(double vx, double vz, boolean inWater, boolean eyeInWater, int air, int maxAir,
                     int food, FallDamage.Body fall) {
    public static final Vitals STILL = new Vitals(0, 0, false, false, 300, 300, 20, FallDamage.Body.HEALTHY);

    /** Health points only (absorption is in {@code fall().hitPoints()}). */
    public float health() {
        return (float) fall.health();
    }
}
