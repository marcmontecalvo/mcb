package com.vulpine.mcb.body;

/**
 * The spear's Lunge on a jab (pure). Game numbers from docs/COMBAT_MECHANICS_26.3.md (0.458 x level forward after
 * the jab; food >= 7, not riding, gliding or in water) and the recordings in docs/MOVEMENT_MEASUREMENTS.md
 * (lunge-1/2/3 carry the body 1.0 / 2.01 / 3.02 blocks).
 */
public final class LungeLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static LungeLogic.View view(double eye, int level) {
        return new LungeLogic.View(eye, level, 20, false, false, false, false);
    }

    public static void main(String[] args) {
        // --- what the enchant does, from the recordings
        check(LungeLogic.blocks(0) == 0, "no level, no carry");
        check(Math.abs(LungeLogic.blocks(1) - 1.0) < 1e-9, "lunge 1 carries 1.0");
        check(Math.abs(LungeLogic.blocks(2) - 2.01) < 1e-9, "lunge 2 carries 2.01");
        check(Math.abs(LungeLogic.blocks(3) - 3.02) < 1e-9, "lunge 3 carries 3.02");
        check(Math.abs(LungeLogic.speed(3) - 27.48) < 0.01, "lunge 3 tops 27.48 b/s");

        // --- the game's own conditions: a hungry, wet, gliding or riding body gets no push (the jab is plain)
        check(LungeLogic.fires(3, 20, false, false, false), "fed, dry, walking");
        check(!LungeLogic.fires(3, 6, false, false, false), "food 6 does not lunge");
        check(LungeLogic.fires(3, 7, false, false, false), "food 7 does");
        check(!LungeLogic.fires(3, 20, true, false, false), "in water: none (lunge-3-water 0.0)");
        check(!LungeLogic.fires(3, 20, false, true, false), "gliding: none");
        check(!LungeLogic.fires(3, 20, false, false, true), "riding: none");
        check(!LungeLogic.fires(0, 20, false, false, false), "level 0: none");

        // --- a jab that carries the body inside the spear's own reach is a chain: the next jab is in reach
        check(LungeLogic.jab(view(4.4, 1)), "L1 from 4.4 ends at 3.4: chains");
        check(LungeLogic.jab(view(3.2, 1)), "L1 from 3.2 ends at 2.2: still in reach");
        // a push that would end inside the target is still thrown: the target stops the body where it stands
        check(LungeLogic.jab(view(2.6, 3)), "L3 from 2.6: the target stops the body");
        check(LungeLogic.jab(view(3.9, 3)), "L3 from 3.9: thrown (live: 127 withheld jabs, lancer lost 6 of 6)");
        check(LungeLogic.jab(view(4.1, 3)), "L3 from 4.1: thrown");
        // a hungry body gets no push, so any jab in reach is plain and kept
        check(LungeLogic.jab(new LungeLogic.View(2.6, 3, 6, false, false, false, false)), "no push: plain jab");

        // --- a creeper is never run into: the body's feet end past its fuse
        check(!LungeLogic.jab(new LungeLogic.View(4.4, 2, 20, false, false, false, true)),
                "creeper: lunge 2 from 4.4 ends at 2.4 eye, 2.7 feet: inside the fuse");
        check(LungeLogic.jab(new LungeLogic.View(4.4, 1, 20, false, false, false, true)),
                "creeper: lunge 1 from 4.4 ends at 3.4 eye, 3.7 feet: past the fuse");

        // --- the band the lone spear holds: pushed out so the jab's end stays in reach, kept inside the reach
        double[] band = LungeLogic.band(1, 2.5, 4.0);
        check(band[0] == 2.5 && band[1] == 4.0, "L1: the plain band already ends in reach " + band[0] + ".." + band[1]);
        band = LungeLogic.band(2, 2.5, 4.0);
        check(band[0] > 2.5 && band[0] <= 4.4, "L2: held out past the carry " + band[0]);
        check(band[1] >= band[0] + 0.2 && band[1] <= CombatLogic.JAB_MAX, "L2: a band left to hold " + band[1]);
        band = LungeLogic.band(3, 2.5, 4.0);
        check(band[0] > 3.5 && band[1] <= CombatLogic.JAB_MAX, "L3: " + band[0] + ".." + band[1]);
        band = LungeLogic.band(0, 2.5, 4.0);
        check(band[0] == 2.5 && band[1] == 4.0, "no level: the plain band");

        // --- the opener: jab from outside a sword's reach, so the push ends inside it, then the sword has the target
        check(LungeLogic.open(9.0, false, true, true) == LungeLogic.Open.CLOSE, "far off: run in");
        check(LungeLogic.open(4.4, false, true, true) == LungeLogic.Open.JAB, "in the spear's reach, past the sword's: jab");
        check(LungeLogic.open(4.4, false, false, true) == LungeLogic.Open.CLOSE, "spear not charged: keep running in");
        check(LungeLogic.open(4.4, false, true, false) == LungeLogic.Open.CLOSE, "behind a wall: no jab");
        check(LungeLogic.open(2.9, false, true, true) == LungeLogic.Open.MELEE, "in the sword's reach already: the sword");
        check(LungeLogic.open(4.4, true, true, true) == LungeLogic.Open.MELEE, "after the jab the sword keeps the target");
        check(LungeLogic.open(5.9, true, true, true) == LungeLogic.Open.MELEE, "a step back does not bring the spear out");
        check(LungeLogic.open(6.1, true, true, true) == LungeLogic.Open.CLOSE, "far out again: the spear again");

        System.out.println("LungeLogicTest ok");
    }
}
