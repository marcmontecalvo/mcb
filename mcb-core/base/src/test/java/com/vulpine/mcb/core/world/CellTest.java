package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class CellTest {
    @Test
    void offsetMovesEachAxis() {
        assertEquals(new Cell(2, 63, -4), new Cell(1, 64, -5).offset(1, -1, 1));
    }

    @Test
    void distanceSquaredIsEuclideanSquared() {
        assertEquals(9 + 16 + 0, new Cell(0, 0, 0).distanceSquared(new Cell(3, 4, 0)));
        assertEquals(0, new Cell(5, 5, 5).distanceSquared(new Cell(5, 5, 5)));
    }

    @Test
    void orderIsXThenYThenZ() {
        var sorted = new TreeSet<>(List.of(new Cell(1, 0, 0), new Cell(0, 1, 0), new Cell(0, 0, 1), new Cell(0, 0, 0)));
        assertEquals(List.of(new Cell(0, 0, 0), new Cell(0, 0, 1), new Cell(0, 1, 0), new Cell(1, 0, 0)), List.copyOf(sorted));
        assertTrue(new Cell(-1, 9, 9).compareTo(new Cell(0, 0, 0)) < 0);
    }

    @Test
    void textIsCommaSeparated() {
        assertEquals("1,-2,3", new Cell(1, -2, 3).text());
        assertEquals(new Cell(1, -2, 3), Cell.parse("1,-2,3"));
        assertThrows(IllegalArgumentException.class, () -> Cell.parse("1,2"));
        assertThrows(IllegalArgumentException.class, () -> Cell.parse("1,2,x"));
    }

    /** A plan's maps hold boxes of neighbouring cells: their hashes must not fall together. */
    @Test
    void theCellsOfAHouseHaveHashesOfTheirOwn() {
        var buckets = new java.util.HashSet<Integer>();
        int n = 0;
        for (int x = -40; x < 24; x++) for (int y = 60; y < 92; y++) for (int z = 30; z < 94; z++, n++) {
            int h = new Cell(x, y, z).hashCode();
            buckets.add((h ^ h >>> 16) & (1 << 18) - 1);
        }
        assertTrue(buckets.size() > n / 2, buckets.size() + " buckets for " + n + " cells");
    }
}
