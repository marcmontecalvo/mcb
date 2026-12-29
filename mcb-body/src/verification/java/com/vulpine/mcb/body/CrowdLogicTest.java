package com.vulpine.mcb.body;

import java.util.Arrays;
import java.util.List;

public final class CrowdLogicTest {
    private static void assertTrue(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static void assertTrue(boolean ok) { assertTrue(ok, "expected true"); }

    private static void assertFalse(boolean ok) { assertTrue(!ok, "expected false"); }

    private static void assertEquals(Object want, Object got) { assertTrue(want.equals(got), "expected " + want + ", got " + got); }

    public static void main(String[] args) {
        twoInArmsReachMakeACrowdAndOneDoesNot();
        aCrowdKnockedBackIsStillOne();
        itBacksAwayFromThemAll();
        itTurnsOffBeforeTheWallAtItsBack();
        noOpenWayIsNoHeading();
        theSwingGoesWhereItTakesTheMost();
        equalSweepsGoForTheWeakest();
        nothingInReachIsNoSwing();
        aMobPastThreeBlocksIsNotSwept();
        itBacksOffOnlyWhileTheSwordCharges();
    }

    private static int[] room(int cells) {
        int[] out = new int[8];
        Arrays.fill(out, cells);
        return out;
    }

    private static CrowdLogic.Foe at(double x, double z, boolean inReach, double health) {
        return new CrowdLogic.Foe(x - .3, 0, z - .3, x + .3, 1.95, z + .3, x * x + z * z, inReach, health);
    }

    private static void twoInArmsReachMakeACrowdAndOneDoesNot() {
        assertFalse(CrowdLogic.crowd(List.of(2.0, 9.0), false));
        assertTrue(CrowdLogic.crowd(List.of(2.0, 4.5), false));
    }

    private static void aCrowdKnockedBackIsStillOne() {
        assertFalse(CrowdLogic.crowd(List.of(6.0, 6.5), false));
        assertTrue(CrowdLogic.crowd(List.of(6.0, 6.5), true));
        assertFalse(CrowdLogic.crowd(List.of(6.0, 8.0), true));
    }

    private static void itBacksAwayFromThemAll() {
        // all to the east: due west
        assertEquals(4, CrowdLogic.back(0, 0, List.of(new double[] {3, 0}, new double[] {3, 1}, new double[] {3, -1}), room(5), -1));
    }

    private static void itTurnsOffBeforeTheWallAtItsBack() {
        int[] room = room(5);
        room[4] = 1;
        room[3] = 1;
        int h = CrowdLogic.back(0, 0, List.of(new double[] {3, 0}, new double[] {3, .5}), room, 4);
        assertTrue(h == 5 || h == 6 || h == 2, "along the wall, not into it: " + h);
    }

    private static void noOpenWayIsNoHeading() {
        assertEquals(-1, CrowdLogic.back(0, 0, List.of(new double[] {3, 0}), room(0), 2));
    }

    private static void theSwingGoesWhereItTakesTheMost() {
        // one alone to the west, three together to the east: the middle one of the three takes both others
        var foes = List.of(at(-2, 0, true, 5), at(2, -1.4, true, 24), at(2, 0, true, 24), at(2, 1.4, true, 24));
        assertEquals(2, CrowdLogic.swing(foes));
    }

    private static void equalSweepsGoForTheWeakest() {
        assertEquals(1, CrowdLogic.swing(List.of(at(2, 0, true, 24), at(2, 1, true, 6))));
    }

    private static void nothingInReachIsNoSwing() {
        assertEquals(-1, CrowdLogic.swing(List.of(at(4, 0, false, 24))));
    }

    private static void aMobPastThreeBlocksIsNotSwept() {
        assertFalse(CrowdLogic.swept(at(2.5, 0, true, 24), at(3.2, 0, false, 24)));
        assertTrue(CrowdLogic.swept(at(2.5, 0, true, 24), at(2.5, 1.2, true, 24)));
    }

    private static void itBacksOffOnlyWhileTheSwordCharges() {
        assertEquals(CrowdLogic.Move.BACK, CrowdLogic.move(8, 2, 0));
        assertEquals(CrowdLogic.Move.HOLD, CrowdLogic.move(0, 3.5, 0));
        assertEquals(CrowdLogic.Move.CLOSE, CrowdLogic.move(0, 3.5, 7));
        assertEquals(CrowdLogic.Move.CLOSE, CrowdLogic.move(0, 6, 0));
    }
}
