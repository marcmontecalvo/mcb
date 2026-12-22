package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.Pearls;

/** Checks of PearlCloseLogic, the pure decision of a pearl thrown to close on a foe. */
public final class PearlCloseLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        double reach = Pearls.farthest(Pearls.EYE).distance();

        // a foe well inside the pearl's range, the body healthy: throw
        check(PearlCloseLogic.refuse(22, 20, 1, false) == null, "a foe at 22 is worth a pearl");

        // nothing to throw, or the pearl still cooling
        check("no_pearl".equals(PearlCloseLogic.refuse(22, 20, 0, false)), "no pearl carried");
        check("cooldown".equals(PearlCloseLogic.refuse(22, 20, 1, true)), "pearl cooling");

        // the arrival costs 5: no throw that leaves the body under the health floor
        check("low_health".equals(PearlCloseLogic.refuse(22, 10, 1, false)), "10 hp less 5 is under the floor");
        check(PearlCloseLogic.refuse(22, 11.5, 1, false) == null, "11.5 hp less 5 is above it");

        // near enough to walk in, a pearl saves nothing
        check("too_close".equals(PearlCloseLogic.refuse(8, 20, 1, false)), "8 blocks is a walk");

        // past the farthest throw
        check("too_far".equals(PearlCloseLogic.refuse(reach + PearlCloseLogic.STANDOFF + 6, 20, 1, false)),
                "beyond the farthest throw: " + reach);

        // the landing taken: the nearest to a standoff short of the foe that gains the gap; null when none does
        check(PearlCloseLogic.better(30, 4, Double.POSITIVE_INFINITY), "any landing beats none");
        check(PearlCloseLogic.better(30, 4, 9), "4 is nearer the standoff than 9");
        check(!PearlCloseLogic.better(30, 9, 4), "9 is not nearer than 4");
        check(PearlCloseLogic.better(30, 4, 1), "1 is on top of the foe, farther from the standoff than 4");
        check(PearlCloseLogic.gains(30, 20), "30 to 20 gains the minimum");
        check(!PearlCloseLogic.gains(30, 25), "30 to 25 does not");

        // the arrival is read off the jump of the body in one tick
        check(PearlCloseLogic.arrived(0, 0, 12, 0), "a 12 block jump is the pearl");
        check(!PearlCloseLogic.arrived(0, 0, 0.8, 0), "a walking tick is not");

        System.out.println("PearlCloseLogicTest ok");
    }
}
