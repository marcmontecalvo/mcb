package com.vulpine.mcb.body;

import com.vulpine.mcb.body.PushPass.Move;
import com.vulpine.mcb.body.PushPass.View;
import java.util.List;

/** When two fast mobs are hit at a sprint, run from and turned on (PushPass). */
public final class PushPassTest {
    /** A vindicator's walk: .35 squared over what the ground's drag takes. */
    private static final double FAST = .35 * .35 / (1 - CritForecast.GROUND_DRAG), ZOMBIE = .23 * .23 / (1 - CritForecast.GROUND_DRAG);

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static Move at(double eye, double toFull, boolean inReach, boolean open) {
        return PushPass.decide(new View(eye, FAST, FAST, toFull, inReach, open));
    }

    public static void main(String[] args) {
        check(PushPass.fits(List.of(FAST, FAST)), "two vindicators");
        check(PushPass.fits(List.of(FAST, ZOMBIE)), "one of them is enough");
        check(!PushPass.fits(List.of(FAST)), "one alone is a duel");
        check(!PushPass.fits(List.of(ZOMBIE, ZOMBIE, ZOMBIE)), "zombies are backed away from");

        check(at(2.9, 0, true, true) == Move.STRIKE, "charged and in reach");
        check(at(5, 0, false, true) == Move.MEET, "charged: at it");
        // traced: a body that ran into its blow slid on, and the one beside came within 2.1 blocks before the run was up to speed
        check(at(4, 0, false, true) == Move.STAND, "it comes by itself: the blow falls from a stand, a step nearer the way out");
        check(PushPass.decide(new View(4, FAST, 0, 0, false, true)) == Move.MEET, "one that stands is gone to");
        // the trace that lost: one hit away, the other two blocks off, and the sword at a third
        check(at(2.2, 9, true, true) == Move.RUN, "not charged and one near: off");
        check(at(5, 9, false, true) == Move.STAND, "it cannot get here before the weapon is charged");
        check(at(2.2, 9, true, false) == Move.STAND, "nowhere to run");

        // two that come abreast: one is thrown back, and the run off from the other begins at a standstill, or still toward it
        for (double from : new double[] {-.1, 0, .1}) {
            double best = 0;
            for (int at = 0; at <= CHARGE; at++) best = Math.max(best, covered(from, at));
            check(covered(from, -1) >= best - .05, "the jump comes when it carries farthest, from " + from);
            check(covered(from, -1) >= covered(from, 0) + .2, "a jump at once is a slow one, from " + from);
        }
        check(PushPass.hops(CritForecast.RUN), "at a run already");

        // logged live: a run of 45 ticks from one vindicator left the other 20 blocks behind, where it gave up
        check(PushPass.keeps(5, 6, 1), "one that is close is run from, wherever it leads");
        check(!PushPass.keeps(9, 10, 1), "straight away from one that falls behind");
        check(PushPass.keeps(9, 9.7, 1), "half a turn is enough, it keeps up with that");
        check(!PushPass.keeps(9, 9 + Math.sqrt(2), Math.sqrt(2)), "nor straight away corner to corner");
        check(PushPass.keeps(14, 13.5, 1), "back toward one left behind already");
        System.out.println("PushPassTest ok");
    }

    /** Ticks a sword takes to charge. */
    private static final int CHARGE = 12;

    /** Blocks run in that time by a body that jumps at tick {@code at}, or with -1 when {@link PushPass#hops} says so. */
    private static double covered(double move, int at) {
        double sum = 0;
        boolean air = false, off = false;
        for (int t = 0; t < CHARGE; t++) {
            if (!air && (at < 0 ? PushPass.hops(move) : t == at)) {
                move = move * CritForecast.GROUND_DRAG + CritForecast.SPRINT * CritForecast.INPUT + CritForecast.SPRINT_JUMP;
                air = off = true;
            } else if (air) {
                move = move * (off ? CritForecast.GROUND_DRAG : CritForecast.AIR_DRAG) + CritForecast.AIR_SPRINT * CritForecast.INPUT;
                off = false;
            } else {
                move = move * CritForecast.GROUND_DRAG + CritForecast.SPRINT * CritForecast.INPUT;
            }
            sum += move;
        }
        return sum;
    }
}