package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Vitals;

/**
 * Body facts the walk needs beyond {@link com.vulpine.mcb.core.body.Pose}: horizontal velocity,
 * water (feet / eyes), air (0..maxAir), health and food, and the body's fall and breath profiles.
 * The profiles carry absorption, armour, oxygen bonus and effects too: what a drop or dive costs
 * depends on all of them, so the planner and the motors are given the profiles, not bare numbers.
 */
public record Condition(double vx, double vz, boolean inWater, boolean eyeInWater, int air, int maxAir,
                        Vitals vitals, FallDamage.Body fall, Breath.Body breath) {
    /** At rest on dry ground, healthy and fed. */
    public static final Condition STILL = new Condition(0, 0, false, false, 300, 300,
        Vitals.FULL, FallDamage.Body.HEALTHY, Breath.Body.FULL);

    public Condition {
        if (breath == null) breath = Breath.Body.from(air, maxAir, 0, vitals);
    }

    /** Convenience overload deriving a default breath profile (no Respiration bonus) from air and vitals. */
    public Condition(double vx, double vz, boolean inWater, boolean eyeInWater, int air, int maxAir,
                     Vitals vitals, FallDamage.Body fall) {
        this(vx, vz, inWater, eyeInWater, air, maxAir, vitals, fall, Breath.Body.from(air, maxAir, 0, vitals));
    }

    public int food() {
        return vitals.food();
    }
}
