package com.vulpine.mcb.body;

/**
 * A lone spear against mobs that come at it hand to hand (pure, checked by LancePassTest): run from them all with the
 * spear held out, turn when there is room for a run-up, charge, and run again the moment the charge has hit. One pass hurts
 * everybody on the line and knocks them back, and none of them gets to swing. Standing off and jabbing takes longer, and
 * those not aimed at close in from the sides.
 *
 * <p>The room is what makes the charge count: the game looks at a mob once when the spear first touches it and then not
 * again for its contact cooldown, so a touch that is still too slow spends the charge. The spear is never lowered in
 * between: its charge is ready again as the body turns. {@link BodyEntity.FightTask} carries it out.
 * Docs: docs/COMBAT.md, "A lone spear".
 */
final class LancePass {
    private LancePass() {}

    /** Mobs this near are run from and charged at; farther off the plain charge ({@link LanceLogic}) goes for the target. */
    static final double NEAR = 10;
    /** The gap (eye to box) at which the spear of a body that stands touches: its range and the game's margin. */
    static final double REACH = 4.625;
    /** Over the speed that hurts: the look is not quite along the way. */
    static final double SURE = .005;
    /** Nearer than this a charge has touched and not hurt: what is left of the way would end in their reach. */
    static final double OFF = 3.5;
    /** Mobs faster than this (blocks a tick) are only outrun in sprint jumps; from slower ones a jump just overshoots. */
    static final double FAST = .17;
    /** One that moves off faster than this (blocks a tick) goes off: the knock of a hit, or an archer that backs away. */
    static final double GOING = .05;
    /** One that moves off faster than this was knocked; an archer backs off at half of it. */
    static final double SENT = .15;
    /** From this gap a jump at an archer touches it well outside the spear's near end. */
    static final double ROOM = 3.4;
    /** A whole sprint jump and a bit: nearer than this to the reach the body stays on the ground, to jump at the touch. */
    static final double HOP = 4;
    /** A sprint on the ground: what the drag leaves of the last tick's move, and what a tick adds (5.6 blocks a second). */
    static final double KEPT = .546, PUSH = .1274;

    /** RUN: away from them all; WAIT: stand with the spear out; CHARGE: at the nearest; BACK: a few steps off an archer; JAB: no way to go, so stand off. */
    enum Move { RUN, WAIT, CHARGE, BACK, JAB }

    /**
     * @param was the move of the last tick, null when the fight begins
     * @param eye eye to the nearest one's box
     * @param speed the body's move toward it in the last tick, blocks (negative: away)
     * @param coming the nearest one's own move toward the body, blocks a tick
     * @param pace the fastest one's walk, blocks a tick
     * @param readyIn ticks until a touch can hurt: the spear's delay, and the cooldown of the last touch
     * @param fast how fast they must meet for the touch to hurt, blocks a tick
     * @param hit whether the charge hurt anybody since the last tick
     * @param open whether there is a way to run
     */
    record View(Move was, double eye, double speed, double coming, double pace, boolean onGround, int readyIn, double fast,
                boolean hit, boolean open) {}

    /** Whether the spear touches: the game lets it reach on by the body's last move (ProjectileUtil.getHitEntitiesAlong). */
    static boolean touches(double eye, double speed) { return eye <= REACH + Math.max(0, speed); }

    /**
     * Whether the point is down this tick. At an archer it is held up, over the head, until a touch would hurt: the look's
     * tilt changes nothing about the way the body runs, and a touch that comes too slow would spend the charge.
     */
    static boolean low(View v) { return v.speed() + v.coming() >= v.fast() + SURE; }

    static boolean leaps(double pace) { return pace > FAST; }

    /**
     * Whether a run at a mob from here, still out of the spear's reach, first touches it fast enough and not too near. What
     * the spear reaches before it is ready does not count, for good or ill (logged live: the first touch is at use tick 12).
     */
    static boolean lands(double eye, double speed, double coming, int readyIn, double fast) {
        if (touches(eye, speed)) return false;
        double gap = eye, v = speed;
        for (int tick = 0; tick < 60; tick++) {
            if (tick >= readyIn && touches(gap, v)) return gap >= OFF && v + coming >= fast;
            v = v * KEPT + PUSH;
            gap -= v + coming;
        }
        return false;
    }

    /**
     * One that shoots is not run from, its arrows are faster: the body stays on it, stands off while a touch does not
     * count, and steps back when it is too near to be charged. It jabs only with a wall behind it: a jab does a fifth of a
     * charge's damage and takes longer. One that backs off is met in a jump ({@link #leap}).
     */
    static Move decideShooter(View v) {
        boolean soon = v.readyIn() > 1;
        if (v.was() == Move.CHARGE && !v.hit() && v.eye() >= (soon ? OFF : LanceLogic.CLOSE)) return Move.CHARGE;
        if (v.eye() <= REACH) {
            if (v.hit() || !v.onGround()) return Move.WAIT;
            boolean near = v.eye() < ROOM && (soon || v.was() == Move.BACK || tooNear(v));
            if (near && v.coming() > -SENT) return v.open() ? Move.BACK : soon ? Move.WAIT : Move.JAB;
            return soon ? Move.WAIT : Move.CHARGE;
        }
        if (!v.hit() && lands(v.eye(), v.speed(), v.coming(), v.readyIn(), v.fast())) return Move.CHARGE;
        // one that goes off is run after at once: it is met again as the spear counts again
        return (v.hit() || v.readyIn() > 0) && v.coming() > -GOING ? Move.WAIT : Move.CHARGE;
    }

    /**
     * Whether a charge jumps now. The first tick of a sprint jump is the fastest there is (11 blocks a second, the rest of
     * the hop no more than a run), so it is kept for the touch when a run is too slow for it; far off, hops catch up.
     */
    static boolean leap(View v) {
        double run = v.speed() * KEPT + PUSH, hop = run + CritForecast.SPRINT_JUMP, at = v.eye() - hop - v.coming();
        if (touches(at, hop)) return v.readyIn() <= 1 && run + v.coming() < v.fast() && hop + v.coming() >= v.fast() && at >= LanceLogic.NEAR;
        return PUSH / (1 - KEPT) + v.coming() < v.fast() && v.eye() > REACH + HOP;
    }

    /** The least a charge that counts was seen to do, iron, and how far off the next one is a matter of a second. */
    static final double WORTH = 5, SOON = 7;

    /**
     * Whether a body at its health floor makes the charge under way before it leaves: the last archer's arrows are faster
     * than any run, so with one touch left to go the way out is through it.
     */
    static boolean finishes(int foes, double health, double eye) { return foes == 1 && health <= WORTH && eye <= SOON; }

    /** Whether the first tick of a jump would carry the body past where the spear hurts. */
    private static boolean tooNear(View v) {
        return v.eye() - v.speed() * KEPT - PUSH - CritForecast.SPRINT_JUMP - v.coming() < LanceLogic.NEAR + .3;
    }

    static Move decide(View v) {
        if (v.was() == Move.CHARGE && !v.hit() && v.eye() >= OFF) return Move.CHARGE;
        if (v.onGround() && !v.hit() && lands(v.eye(), v.speed(), v.coming(), v.readyIn(), v.fast())) return Move.CHARGE;
        // the time the spear needs may be waited out here when they are still far enough off after it
        double then = v.eye() - v.pace() * Math.max(v.readyIn(), 1);
        if (v.onGround() && lands(then, 0, v.pace(), 0, v.fast())) return Move.WAIT;
        return v.open() ? Move.RUN : Move.JAB;
    }
}