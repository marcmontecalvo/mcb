package com.vulpine.mcb.body;

import java.util.List;

/**
 * Several mobs that walk as fast as a player runs (vindicators, piglin brutes) and no sword that sweeps (pure, checked by
 * PushPassTest). Stepping back from them opens no room, and a duel with one lets the other walk up and hit. A sprinting
 * hit throws its mob three blocks back, for longer than the weapon needs to charge: so hit the nearest one at a sprint,
 * run from them all while the weapon charges, turn, and hit whoever is nearest then.
 * {@link BodyEntity.FightTask} carries it out. Docs: docs/COMBAT.md, "A crowd".
 */
final class PushPass {
    private PushPass() {}

    /**
     * Mobs that fight hand to hand within this count: one farther off than the run takes the body is still on its way, and
     * a duel begun with the other meanwhile (a hop, a step back) is no place to be when it arrives.
     */
    static final double NEAR = 16;
    /** The gap (eye to box) a mob hits within, on the diagonal, and a bit. */
    static final double TOUCH = 1.8;
    /** The last steps are left to a mob that comes: from this gap a body at a run is at a stand as it walks into reach. */
    static final double LET_COME = 4.5;
    /** Room kept beyond that: what a mob gains while the body gets going. */
    static final double START = .6;

    /** STRIKE: at a sprint; RUN: away from them all; MEET: sprint at the nearest; STAND: face it and let it come. */
    enum Move { STRIKE, RUN, MEET, STAND }

    /**
     * @param eye eye to the nearest one's box
     * @param pace the fastest one's walk, blocks a tick
     * @param coming the nearest one's own move toward the body, blocks a tick
     * @param toFull ticks until the weapon is charged, 0 when it is
     * @param inReach whether the nearest one can be hit now
     * @param open whether there is a way to run
     */
    record View(double eye, double pace, double coming, double toFull, boolean inReach, boolean open) {}

    /** Whether these mobs, by their walks in blocks a tick, are met this way: two or more, and one that a step back does not shake off. */
    static boolean fits(List<Double> paces) {
        double back = CritForecast.WALK * CritForecast.INPUT / (1 - CritForecast.GROUND_DRAG);
        return paces.size() >= CrowdLogic.ENTER && paces.stream().anyMatch(p -> p >= back);
    }

    /** A hop keeps the pace it begins with, so a run off begins on the ground: it jumps once a step is this long (blocks a tick). */
    static final double UP_TO_SPEED = .23;

    /** Whether a body that runs off jumps now; {@code along}: its last move the way it runs. */
    static boolean hops(double along) { return along >= UP_TO_SPEED; }

    /** One this far off falls behind: a vindicator gives up at 12 blocks. */
    static final double BEHIND = 8;
    /** The part of a step that may lead away from it: it keeps up with a run half a turn off the straight way. */
    static final double AWAY = .75;

    /**
     * Whether a step of the run ({@code step} blocks long) may lead from {@code now} to {@code then} blocks from one of
     * the mobs. The run is from those at its heels. One that falls behind has to stay in the chase, or it is left
     * standing somewhere, alive; so the run bends round it. It does not turn back for it, through the others.
     */
    static boolean keeps(double now, double then, double step) { return now < BEHIND || then - now <= AWAY * step; }

    static Move decide(View v) {
        if (v.toFull() <= 0) {
            if (v.inReach()) return Move.STRIKE;
            return v.eye() <= LET_COME && v.coming() >= v.pace() / 2 ? Move.STAND : Move.MEET;
        }
        if (v.eye() - v.pace() * v.toFull() >= TOUCH + START || !v.open()) return Move.STAND;
        return Move.RUN;
    }
}