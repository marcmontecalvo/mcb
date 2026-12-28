package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class KiteTest {
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DZ = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final Kite.Ground FREE = (x, z, h) -> true;

    private static int way(List<double[]> foes, Kite.Ground open, int current) {
        return Kite.way(0, 0, foes, DX, DZ, open, current);
    }

    @Test
    void itDrawsWithRoomAndFinishesADrawBegun() {
        assertTrue(Kite.shoots(10.5, false));
        assertFalse(Kite.shoots(8, false));
        assertTrue(Kite.shoots(7, true));
        assertFalse(Kite.shoots(3.5, true));
    }

    @Test
    void itRunsStraightFromOneFoe() {
        assertEquals(4, way(List.of(new double[] {6, 0}), FREE, -1));
    }

    @Test
    void itRunsThroughTheGapNotIntoTheFoeOnTheFarSide() {
        assertEquals(2, way(List.of(new double[] {6, 0}, new double[] {-6, 0}, new double[] {0, -6}), FREE, -1));
    }

    @Test
    void aWallAheadTurnsItAsideAndShutWaysAreNotRun() {
        Kite.Ground walled = (x, z, h) -> x + DX[h] >= -1;
        int way = way(List.of(new double[] {8, 0}), walled, -1);
        assertTrue(way == 2 || way == 6, "along the wall: " + way);
        assertEquals(-1, way(List.of(new double[] {8, 0}), (x, z, h) -> false, 3));
    }

    @Test
    void outOfACornerItTakesTheSideTheFoeIsNotOn() {
        Kite.Ground corner = (x, z, h) -> x + DX[h] >= 0 && z + DZ[h] >= 0;
        assertEquals(2, way(List.of(new double[] {10, 3}), corner, -1));
        assertEquals(0, way(List.of(new double[] {3, 10}), corner, -1));
    }

    @Test
    void itKeepsItsWayWhenAnotherIsHardlyBetter() {
        assertEquals(3, way(List.of(new double[] {8, -3.3}), FREE, 3));
        assertEquals(4, way(List.of(new double[] {8, -3.3}), FREE, 4));
        assertEquals(5, way(List.of(), FREE, 5));
    }
}
