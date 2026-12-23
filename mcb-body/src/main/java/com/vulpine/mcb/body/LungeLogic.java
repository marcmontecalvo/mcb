package com.vulpine.mcb.body;

/**
 * The spear's Lunge enchant on a jab (pure). After a jab the game pushes the body forward 0.458 x level in a
 * tick; measured in docs/MOVEMENT_MEASUREMENTS.md it carries the body 1.0 / 2.01 / 3.02 blocks at levels 1 to 3
 * (top speed 9.16 x level b/s). It does nothing while hungry (food under 7), in water, gliding or riding.
 * The push closes distance in a chain (jab, land inside reach, jab again). Only a creeper changes the jab: the push is
 * withheld when it would carry the body inside the fuse. Overshooting any other target costs
 * less than not attacking, so a jab is never withheld for it (a Lunge 3 spear used to hold fire at anything under 4 blocks, 127 holds to 7 lunges live).
 */
final class LungeLogic {
    private LungeLogic() { }

    static final int MIN_FOOD = 7;
    /** Closest the eye may end up from the target's box after a lunge: past this the body is inside it. */
    static final double END_MIN = 1.0;
    /** The same against a creeper: its swell starts inside about 3 blocks. */
    static final double CREEPER_END_MIN = 3.0;
    /** A sword's or axe's reach, eye to box: inside it the swing weapon hits already. */
    static final double SWING_REACH = 3.0;
    /** The band the lone spear holds is never narrower than this. */
    static final double BAND_WIDTH = 0.4;

    /** CLOSE: run in, spear in hand; JAB: lunge now; MELEE: the swing weapon has the target. */
    enum Open { CLOSE, JAB, MELEE }

    /**
     * The opener with a swing weapon carried: one jab from past a sword's reach, whose push ends inside it, then the swing
     * weapon until the target is far out again (LanceLogic.RETURN: a swap waits its cooldown out first).
     */
    static Open open(double eye, boolean inMelee, boolean charged, boolean sees) {
        if (inMelee ? eye < LanceLogic.RETURN : eye < SWING_REACH) return Open.MELEE;
        return eye <= CombatLogic.JAB_MAX && charged && sees ? Open.JAB : Open.CLOSE;
    }

    record View(double eye, int level, int food, boolean inWater, boolean gliding, boolean riding, boolean creeper) { }

    /** Blocks the lunge carries the body (measured, lunge-1/2/3). */
    static double blocks(int level) { return level <= 0 ? 0 : level + 0.01 * (level - 1); }

    /** Top speed the push reaches, blocks per second. */
    static double speed(int level) { return 9.16 * Math.max(level, 0); }

    /** Whether the game fires the push at all. */
    static boolean fires(int level, int food, boolean inWater, boolean gliding, boolean riding) {
        return level > 0 && food >= MIN_FOOD && !inWater && !gliding && !riding;
    }

    /** Whether to throw the jab now: a push that would carry the body through the target is withheld. */
    static boolean jab(View view) {
        if (!fires(view.level(), view.food(), view.inWater(), view.gliding(), view.riding())) return true;
        if (!view.creeper()) return true;  // overshooting costs less than not attacking
        return view.eye() - blocks(view.level()) >= CREEPER_END_MIN;
    }

    /** The lone spear's keep band {min, max}, pushed out so the jab's push ends in reach, inside the spear's reach. */
    static double[] band(int level, double keepMin, double keepMax) {
        double min = Math.min(Math.max(keepMin, END_MIN + blocks(level)), CombatLogic.JAB_MAX - BAND_WIDTH);
        double max = Math.min(CombatLogic.JAB_MAX, Math.max(keepMax, min + BAND_WIDTH));
        return new double[] {min, max};
    }
}
