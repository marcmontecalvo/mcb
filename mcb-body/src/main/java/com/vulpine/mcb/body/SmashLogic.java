package com.vulpine.mcb.body;

/**
 * The mace blow on the way down from a wind-charge launch (pure, checked by SmashLogicTest). A smash needs the body
 * falling past 1.5 blocks and not gliding when the blow lands; the fall is forgiven on a hit, and a miss costs only
 * what lies below the launch.
 * The mace's bonus is not scaled by the attack strength, so the blow needs no wait for a full charge. The body drifts
 * toward the target while it falls, then swings on the last airborne tick in reach, where the fall, and with it the
 * blow, is greatest; at a target that swings, on the last tick before the body drops into its hits, which costs at most
 * its height in fall and not a hit. Once it stands again the melee weapon is back in hand.
 *
 * <p>It starts from "airborne above the target with a fall past 1.5", not from how the body got there: an elytra dive
 * feeds the same decision (docs/design/COMBAT_ABILITIES_2026-12-18.md section 3.9).
 */
final class SmashLogic {
    private SmashLogic() {}

    /** MaceItem.canSmashAttack: the fall must pass this many blocks. */
    static final double MIN_FALL = 1.5;
    /** How far below the feet the ground is looked for: more than the longest tick of any fall. */
    static final double LOOK_DOWN = 4;
    /** The body drifts toward the target while its box is farther than this from the target's. */
    static final double CLOSE = 0.5;

    /** How far a drop is probed for water: a body entering water stops falling there, so the fall resets above the floor. */
    static final double WATER_STEP = 0.2;

    /**
     * How far the body falls before it stands on something or enters water, whichever comes first.
     *
     * @param solid the drop to the ground below, up to {@link #LOOK_DOWN}
     * @param wetAt whether the body's box overlaps water after dropping this many blocks
     */
    static double clearance(double solid, java.util.function.DoublePredicate wetAt) {
        for (double d = 0; d < solid; d += WATER_STEP) {
            if (wetAt.test(d)) return d;
        }
        return solid;
    }

    /** Whether the fall is over: the body stands, or water or lava has caught it. One lifted out of a puddle is on its way. */
    static boolean down(boolean onGround, boolean inLiquid, double vy) {
        return onGround || inLiquid && vy <= 0;
    }

    /** Forward input toward the target, or none. */
    enum Move { DRIFT, BRAKE }

    /** What is in hand: the mace for the fall, the melee weapon once on the ground. */
    enum Wield { MACE, MELEE }

    /**
     * One look at the fall, along the line from the body to the target.
     *
     * @param onGround the fall is over ({@link #down})
     * @param feet the body's feet above the target's feet
     * @param clear the body's feet above the ground it comes down on, which may lie higher or lower than the target's
     * @param fall blocks fallen so far
     * @param vy the body's vertical velocity, per tick
     * @param gap centre to centre along the line, from the body to the target
     * @param half the target's half width
     * @param lateral how far the target stands to the side of the line
     * @param lateralV how far it moves sideways each tick
     * @param targetV its last displacement per tick away from the body
     * @param intent the displacement per tick it heads for ({@link CritForecast#intent})
     * @param targetGround it stands (not knocked about in the air)
     * @param bodyV the body's velocity toward the target
     * @param targetHeight the target's box height
     * @param reach the body's entity interaction range
     * @param mobReach the flat gap the target hits the body within, along the line; 0 when it does not swing
     */
    record View(boolean onGround, double feet, double clear, double fall, double vy, double gap, double half, double lateral, double lateralV,
                double targetV, double intent, boolean targetGround, double bodyV, double targetHeight, double reach, double mobReach) {}

    /**
     * @param move the movement input this tick
     * @param strike swing the mace now
     * @param wield what to hold
     */
    record Act(Move move, boolean strike, Wield wield) {}

    /** The next act: drift, brake or swing while falling; once standing, back to the melee weapon. */
    static Act decide(View v) {
        if (v.onGround()) return new Act(Move.BRAKE, false, Wield.MELEE);
        State now = State.of(v);
        double gap = v.gap();
        boolean strike = false;
        if (v.fall() > MIN_FALL && reaches(v, now.feet, gap, v.lateral())) {
            State next = now.copy();
            next.air(true);
            if (v.clear() + (next.feet - now.feet) <= 0) {
                strike = true;  // the next tick lands and the fall resets: this is the last one
            } else {
                double away = CritForecast.target(v.targetV(), v.intent(), v.targetGround() ? 0 : 1, 1)[0];
                double lat = v.lateral() + v.lateralV();
                double nextGap = gap + away - (next.at - now.at);
                strike = !reaches(v, next.feet, nextGap, lat)  // the next tick leaves reach
                        || hits(v, next.feet, nextGap, lat);  // or lets the target hit first
            }
        }
        boolean drift = gap - v.half() > CLOSE;
        return new Act(drift ? Move.DRIFT : Move.BRAKE, strike, Wield.MACE);
    }

    /**
     * As above, for a body whose own blow has just made the target immune to a lesser one for so many ticks. Down before
     * that ends, it has no second blow to strike: a swing would do nothing and cost the melee weapon its charge, and drifting
     * on would land it in the target's hits. So the melee weapon is taken in the air and the body backs off. A Wind Burst
     * bounce stays up longer than that and keeps the mace.
     */
    static Act decide(View v, int immune) {
        if (immune > 0 && !v.onGround() && lands(v, immune)) return new Act(Move.BRAKE, false, Wield.MELEE);
        var act = decide(v);
        return immune > 0 && act.strike() ? new Act(act.move(), false, act.wield()) : act;
    }

    /** How long a target takes no lesser blow after one that hurt it (LivingEntity.hurtServer: the first half of its 20 invulnerable ticks). */
    static final int IMMUNE = 10;

    /** Ticks of that left when our own blow fell {@code since} ticks ago. */
    static int immune(boolean struck, int since) {
        return struck ? Math.max(0, IMMUNE - since) : 0;
    }

    /** Whether the body is down within so many ticks; ground as far off as the look goes is not known to be there. */
    private static boolean lands(View v, int ticks) {
        if (v.clear() >= LOOK_DOWN) return false;
        State s = State.of(v);
        for (int i = 0; i < ticks; i++) {
            s.air(false);
            if (v.clear() + s.feet - v.feet() <= 0) return true;
        }
        return false;
    }

    /** Whether the blow can still be struck on the next tick: the body is in the air then, and the target in its reach. */
    static boolean coming(View v) {
        if (v.onGround()) return false;
        State now = State.of(v), next = now.copy();
        next.air(true);
        if (v.clear() + (next.feet - now.feet) <= 0) return false;
        double away = CritForecast.target(v.targetV(), v.intent(), v.targetGround() ? 0 : 1, 1)[0];
        return v.fall() - v.vy() > MIN_FALL && reaches(v, next.feet, v.gap() + away - (next.at - now.at), v.lateral() + v.lateralV());
    }

    /** Whether the eye is within reach of the target's box (the margin keeps the forecast's error inside the real reach). */
    private static boolean reaches(View v, double feet, double gap, double lateral) {
        double h = Math.hypot(Math.max(0, Math.abs(gap) - v.half()), Math.max(0, Math.abs(lateral) - v.half()));
        double eye = CritForecast.EYE + feet;
        double up = Math.max(0, Math.max(eye - v.targetHeight(), -eye));  // over its head, or under its feet
        return Math.hypot(h, up) < v.reach() - CritForecast.REACH_MARGIN;
    }

    /** Whether the target can hit the body there: its hits reach as high as its own box does. */
    private static boolean hits(View v, double feet, double gap, double lateral) {
        return v.mobReach() > 0 && feet < v.targetHeight() && Math.hypot(gap, lateral) <= v.mobReach();
    }

    /** The body along the fall, a tick at a time. */
    private static final class State {
        double at, v, feet, vy;

        static State of(View view) {
            State s = new State();
            s.v = view.bodyV();
            s.feet = view.feet();
            s.vy = view.vy();
            return s;
        }

        State copy() {
            State s = new State();
            s.at = at;
            s.v = v;
            s.feet = feet;
            s.vy = vy;
            return s;
        }

        /** An air tick: forward input if asked, air drag, and the fall. */
        void air(boolean forward) {
            if (forward) v += CritForecast.AIR_WALK * CritForecast.INPUT;
            at += v;
            v *= CritForecast.AIR_DRAG;
            feet += vy;  // LivingEntity.travel moves first, then takes gravity and drag
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
        }
    }
}
