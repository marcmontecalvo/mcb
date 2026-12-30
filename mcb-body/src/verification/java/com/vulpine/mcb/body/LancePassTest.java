package com.vulpine.mcb.body;

import com.vulpine.mcb.body.LancePass.Move;
import com.vulpine.mcb.body.LancePass.View;

/** When a lone spear charges, waits, runs and jabs (LancePass). */
public final class LancePassTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    /** Blocks a tick; an iron spear hurts from 4.6 blocks a second. */
    static final double ZOMBIE = .1165, VINDICATOR = .27, RUN = .28, FAST = .23;

    private static Move next(Move was, double eye, double speed, double pace, int readyIn, boolean hit) {
        return LancePass.decide(new View(was, eye, speed, pace, pace, true, readyIn, FAST, hit, true));
    }

    public static void main(String[] args) {
        // traced live: turned at 4.6 off a zombie the spear touched it at walking pace and the charge was spent
        check(!LancePass.lands(4.6, -RUN, ZOMBIE, 0, FAST), "a turn inside the reach is no charge");
        check(!LancePass.lands(4.8, -.03, 0, 0, FAST), "nor one a step off one that stands");
        check(LancePass.lands(5.4, -.03, 0, 0, FAST), "which takes half a block more");
        check(LancePass.lands(5.1, 0, ZOMBIE, 0, FAST), "one that comes meets it faster");
        check(LancePass.lands(7.6, 0, 0, 12, FAST), "ready on the way there");
        check(!LancePass.lands(6, 0, ZOMBIE, 12, FAST), "not ready in time");
        check(!LancePass.lands(5, .28, -.4, 0, FAST), "one that flies off is not caught");

        check(next(null, 7.6, 0, 0, 12, false) == Move.CHARGE, "the fight opens with a charge");
        check(next(null, 9, 0, ZOMBIE, 12, false) == Move.CHARGE || next(null, 9, 0, ZOMBIE, 12, false) == Move.WAIT, "or waits for it");
        check(next(null, 3.6, 0, ZOMBIE, 12, false) == Move.RUN, "unless they are near already");
        check(next(Move.CHARGE, 4, RUN, ZOMBIE, 0, false) == Move.CHARGE, "not hit yet: on");
        check(next(Move.CHARGE, 4.3, RUN, ZOMBIE, 10, true) == Move.RUN, "it hit: away");
        check(next(Move.CHARGE, 3.4, RUN, ZOMBIE, 0, false) == Move.RUN, "touched and not hurt: away");
        check(next(Move.RUN, 4.6, -RUN, ZOMBIE, 0, false) == Move.RUN, "no room yet");
        check(next(Move.RUN, 5.7, -RUN, ZOMBIE, 0, false) == Move.CHARGE, "room: turn on them");
        check(next(Move.RUN, 5, -RUN, VINDICATOR, 8, false) == Move.RUN, "the spear is not ready: on");
        check(LancePass.decide(new View(Move.RUN, 6, -RUN, VINDICATOR, VINDICATOR, false, 0, FAST, false, true)) == Move.RUN,
                "in the air there is no turning");
        check(next(Move.CHARGE, 6.5, RUN, ZOMBIE, 9, true) == Move.WAIT, "knocked far off: the next charge starts here");

        check(LancePass.decide(new View(Move.RUN, 2, 0, ZOMBIE, ZOMBIE, true, 0, FAST, false, false)) == Move.JAB, "walled in: the jab");
        check(next(Move.JAB, 2, 0, ZOMBIE, 0, false) == Move.RUN, "a way opens: run");
        check(!LancePass.leaps(ZOMBIE) && LancePass.leaps(VINDICATOR), "only the fast ones are run from in jumps");
        check(shot(null, 9, 0, 0, 12, false) == Move.CHARGE, "at an archer: straight in");
        check(shot(Move.CHARGE, 4.3, RUN, 0, 0, false) == Move.CHARGE, "until it hits");
        check(shot(Move.CHARGE, 4.8, RUN, 0, 10, true) == Move.WAIT, "then it stands off where it is");
        check(shot(Move.CHARGE, 4.8, RUN, -.4, 10, true) == Move.CHARGE, "or runs after one the hit sends off");
        check(shot(Move.WAIT, 3.5, 0, -.3, 9, false) == Move.WAIT, "while the knock carries it off");
        check(shot(Move.WAIT, 5, 0, 0, 9, false) == Move.WAIT, "until the spear counts again");
        check(shot(Move.WAIT, 5.6, 0, 0, 8, false) == Move.CHARGE, "or will as the run gets there");
        check(shot(Move.WAIT, 5.6, 0, 0, 0, false) == Move.CHARGE, "and charges");
        check(shot(Move.WAIT, 4, 0, 0, 0, false) == Move.CHARGE && leap(4, 0, 0, 0), "from nearer with a jump");
        check(shot(Move.WAIT, 2.2, 0, 0, 0, false) == Move.BACK, "too near for that: a few steps back, the spear held out");
        check(LancePass.decideShooter(new View(Move.WAIT, 2.2, 0, 0, .1, true, 0, FAST, false, false)) == Move.JAB, "a wall behind: the jab");
        // traced live: a charge that fell short in the air went over to jabs for 35 ticks, 1.7 damage each, with two archers shooting
        check(LancePass.decideShooter(new View(Move.WAIT, 3.2, .25, -.07, .1, false, 1, FAST, false, true)) == Move.WAIT, "in the air: it lands first");
        check(shot(Move.WAIT, 3.3, .2, -.07, 0, false) == Move.CHARGE && leap(3.3, .2, -.07, 0), "and goes for it again as the spear counts");
        check(shot(Move.JAB, 3.5, 0, 0, 0, false) == Move.CHARGE, "a jab is no reason to go on jabbing");
        check(shot(Move.CHARGE, 3, RUN, 0, 6, false) == Move.BACK, "a touch that does not count is not run into: off it");
        check(shot(Move.CHARGE, 3, RUN, -.2, 6, false) == Move.WAIT, "one the hit sends off goes by itself");
        // traced live: from 2.3 blocks the jump ended inside the spear's near end, three times over
        check(shot(Move.BACK, 2.6, -.17, -.07, 0, false) == Move.BACK, "back far enough for the jump to count");
        check(shot(Move.BACK, 3.6, -.2, -.07, 0, false) == Move.CHARGE, "and no farther");
        // traced live: a run gains 4.3 blocks a second on one that backs off, a hop's first tick 9.9
        check(shot(Move.WAIT, 6, 0, -.1, 0, false) == Move.CHARGE, "one that backs off is run after");
        check(!leap(5.6, RUN, -.07, 0), "on the ground");
        check(leap(4.9, RUN, -.07, 0), "up to the jump that touches it");
        check(!leap(4.4, RUN, -.07, 5), "never while a touch does not count");
        check(leap(9.5, RUN, -.07, 0), "far off in hops");
        check(!leap(4.9, RUN, 0, 0), "one that stands is met at a run");
        // logged live, the game's own contacts: 24 of 56 came too slow and spent the charge
        check(LancePass.touches(4.89, 5.58 / 20) && !LancePass.touches(4.89, 0), "a moving body reaches on by its last move");
        check(!LancePass.touches(4.7, -RUN), "backing off takes nothing from it");
        check(!low(5.58, -1.37), "run after one that backs off: the point stays up");
        check(!low(4.62, -.76) && !low(0, 0), "and in a glide, and standing");
        check(low(8.23, -1.39) && low(5.61, 2.68), "it comes down in the jump, and for one that comes");
        check(leap(5.4, RUN, -.07, 0), "the jump reaches that much further too");
        // traced live: hurt to 6 the bot turned its back on the last skeleton, at 2 health and 4.6 blocks off, and was shot
        check(LancePass.finishes(1, 2.1, 4.3), "the last archer, a touch from death: it is finished");
        check(!LancePass.finishes(2, 2.1, 4.3), "not with another one shooting");
        check(!LancePass.finishes(1, 9, 4.3), "nor one that takes two charges");
        check(!LancePass.finishes(1, 2.1, 9), "nor one far off");
        passes(ZOMBIE);
        passes(VINDICATOR);
        System.out.println("LancePassTest ok");
    }

    private static boolean leap(double eye, double speed, double coming, int readyIn) {
        return LancePass.leap(new View(Move.CHARGE, eye, speed, coming, .1, true, readyIn, FAST, false, true));
    }

    /** Blocks a second, as logged. */
    private static boolean low(double speed, double coming) {
        return LancePass.low(new View(Move.CHARGE, 4.5, speed / 20, coming / 20, .1, true, 0, FAST, false, true));
    }

    private static Move shot(Move was, double eye, double speed, double coming, int readyIn, boolean hit) {
        return LancePass.decideShooter(new View(was, eye, speed, coming, .1, true, readyIn, FAST, hit, true));
    }

    /** One mob on a line that always comes: every charge hurts, and it never gets within its reach. */
    private static void passes(double pace) {
        double eye = 3.6, v = 0;
        int touched = -99, hits = 0;
        Move move = null;
        boolean hit = false;
        for (int tick = 0; tick < 400; tick++) {
            move = LancePass.decide(new View(move, eye, v, pace, pace, true, Math.max(0, Math.max(12 - tick, touched + 10 - tick)), FAST, hit, true));
            hit = false;
            double run = move == Move.CHARGE ? LancePass.PUSH : move == Move.RUN ? -LancePass.PUSH * (LancePass.leaps(pace) ? 1.27 : 1) : 0;
            if (move != Move.RUN && LancePass.touches(eye, v) && tick >= 12 && tick - touched >= 10) {
                touched = tick;
                hit = v + pace >= FAST;
                check(hit, "a touch too slow at tick " + tick + ", pace " + pace);
                hits++;
                eye += 1.5;  // the knock
            }
            v = v * LancePass.KEPT + run;
            eye -= v + pace;
            check(eye > 2, "it got to the body at tick " + tick + ", pace " + pace);
        }
        check(hits >= 6, "only " + hits + " hits, pace " + pace);
    }
}