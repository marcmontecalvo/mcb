package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Vitals;

/**
 * Body facts the walk needs beyond {@link com.vulpine.mcb.core.body.Pose}: horizontal velocity,
 * water (feet / eyes), air (0..maxAir), health and food, and the body's fall profile. The profile
 * carries absorption, armour and effects too: what a fall costs depends on all of them, so the
 * planner and the motors are given the profile, not a bare health number.
 */
public record Condition(double vx, double vz, boolean inWater, boolean eyeInWater, int air, int maxAir,
                        Vitals vitals, FallDamage.Body fall) {
    /** At rest on dry ground, healthy and fed. */
    public static final Condition STILL = new Condition(0, 0, false, false, 300, 300, Vitals.FULL, FallDamage.Body.HEALTHY);

    public int food() {
        return vitals.food();
    }
}
