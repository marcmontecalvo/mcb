package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** Which idle towers come down for a new one. */
class ReclaimTest {
    private static final Cell BASE = new Cell(0, 80, 0);

    @Test
    void onASiteOfSeveralFloorsATowerFarBelowIsFarOff() {
        assertEquals(0, Reclaim.climb(BASE, new Cell(9, 78, 0), true), "on this floor");
        assertTrue(Reclaim.climb(BASE, new Cell(0, 20, 0), true) > 100);
        assertEquals(Reclaim.climb(BASE, new Cell(0, 100, 0), true), Reclaim.climb(BASE, new Cell(0, 60, 0), true));
    }

    @Test
    void inAHouseTheOnesOnTheGroundAreTheNearest() {
        assertEquals(0, Reclaim.climb(BASE, new Cell(0, 70, 0), false));
        assertTrue(Reclaim.climb(BASE, new Cell(0, 90, 0), false) > 0);
    }
}
