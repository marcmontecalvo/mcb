package com.vulpine.mcb.body;

/**
 * The mace blow on the way down from a wind-charge launch (pure, checked by SmashLogicTest). A smash needs the body
 * falling past 1.5 blocks and not gliding when the blow lands; the fall is forgiven on a hit and taken in full on a miss.
 * The mace's bonus is not scaled by the attack strength, so the blow needs no wait for a full charge. The body drifts
 * toward the target while it falls, then swings on the last airborne tick in reach, where the fall, and with it the
 * blow, is greatest. Once it stands again the melee weapon is back in hand.
 *
 * <p>It starts from "airborne above the target with a fall past 1.5", not from how the body got there: an elytra dive
 * feeds the same decision (docs/design/COMBAT_ABILITIES_2026-12-18.md section 3.9).
 */
final class SmashLogic {
    private SmashLogic() {}

    /** MaceItem.canSmashAttack: the fall must pass this many blocks. */
    static final double MIN_FALL = 1.5;
    /** The body drifts toward the target while its box is farther than this from the target's. */
    static final double CLOSE = 0.5;

    /** Forward input toward the target, or none. */
    enum Move { DRIFT, BRAKE }

    /** What is in hand: the mace for the fall, the melee weapon once on the ground. */
    enum Wield { MACE, MELEE }

    /**
     * One look at the fall, along the line from the body to the target.
     *
     * @param onGround the body stands on something
     * @param feet the body's feet above the target's feet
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
     */
    record View(boolean onGround, double feet, double fall, double vy, double gap, double half, double lateral, double lateralV,
                double targetV, double intent, boolean targetGround, double bodyV, double targetHeight, double reach) {}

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
            if (next.feet <= 0) {
                strike = true;  // the next tick lands and the fall resets: this is the last one
            } else {
                double away = CritForecast.target(v.targetV(), v.intent(), v.targetGround(), 1)[0];
                double lat = v.lateral() + v.lateralV();
                strike = !reaches(v, next.feet, gap + away - (next.at - now.at), lat);  // the next tick leaves reach
            }
        }
        boolean drift = gap - v.half() > CLOSE;
        return new Act(drift ? Move.DRIFT : Move.BRAKE, strike, Wield.MACE);
    }

    /** Ticks a body takes to fall {@code blocks} from rest: v = (v + 0.08) x 0.98 a tick, summed until it has gone that far. */
    static int fallTicks(double blocks) {
        double v = 0, d = 0;
        int ticks = 0;
        while (d < blocks - 1e-9 && ticks < 1000) {
            v = (v + CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            d += v;
            ticks++;
        }
        return ticks;
    }

    /** Whether the eye is within reach of the target's box (the margin keeps the forecast's error inside the real reach). */
    private static boolean reaches(View v, double feet, double gap, double lateral) {
        double h = Math.hypot(Math.max(0, Math.abs(gap) - v.half()), Math.max(0, Math.abs(lateral) - v.half()));
        double eye = CritForecast.EYE + feet;
        double up = Math.max(0, eye - v.targetHeight());
        return Math.hypot(h, up) < v.reach() - CritForecast.REACH_MARGIN;
    }

    /** The body along the fall, a tick at a time. */
    private static final class State {
        double at, v, feet, vy, fall;

        static State of(View view) {
            State s = new State();
            s.v = view.bodyV();
            s.feet = view.feet();
            s.vy = view.vy();
            s.fall = view.fall();
            return s;
        }

        State copy() {
            State s = new State();
            s.at = at;
            s.v = v;
            s.feet = feet;
            s.vy = vy;
            s.fall = fall;
            return s;
        }

        /** An air tick: forward input if asked, air drag, and the fall. */
        void air(boolean forward) {
            if (forward) v += CritForecast.AIR_WALK * CritForecast.INPUT;
            at += v;
            v *= CritForecast.AIR_DRAG;
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            feet += vy;
            fall += -vy;
        }
    }
}
