package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.Weapons;

/** The heights the choice layer prices a dive at are the heights the body flies: one rocket, no more. */
public final class DiveHeightTest {
    public static void main(String[] args) {
        check(Weapons.DIVE_MIN == DiveLogic.MIN_HEIGHT, "the choice's lowest dive is the body's");
        check(Math.abs(Weapons.DIVE_MAX - (DiveLogic.CLIMB[0] - DiveLogic.CLIMB_MARGIN)) < 1e-9, "the choice's highest dive is one rocket's flight");
        check(DiveTask.FIGHT_DROP == Weapons.DIVE_MAX, "a fight dives from the height it was priced at");
        // what the body would climb for the priced drop is one rocket
        check(new DiveLogic.Dive(100, DiveTask.FIGHT_DROP).flight() == 1, "the priced dive lights the shortest rocket");
        check(new DiveLogic.Dive(Weapons.DIVE_MIN - 1, DiveTask.FIGHT_DROP).phase() == DiveLogic.Phase.GIVEN_UP, "no room, no dive");
        System.out.println("DiveHeightTest ok");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
