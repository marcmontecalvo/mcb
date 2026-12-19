package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Columns key the plan's per-column maps, which a mansion-sized site fills with tens of thousands of them. */
class ColumnTest {
    @Test
    void aMansionSiteGivesNearlyEveryColumnItsOwnHash() {
        // the mansion's footprint (169 x 142) at an arena origin: the record's own 31 * x + z gave it
        // about 5,400 hashes for 24,000 columns, and the plan's lookups probed those chains every tick
        Set<Integer> hashes = new HashSet<>();
        int columns = 0;
        for (int x = -40; x < 129; x++) {
            for (int z = 20; z < 162; z++) {
                hashes.add(new Column(x, z).hashCode());
                columns++;
            }
        }
        assertTrue(hashes.size() > columns * 0.99, hashes.size() + " hashes for " + columns + " columns");
    }

    @Test
    void neighboursTheRecordHashJoinedAreApart() {
        assertNotEquals(new Column(0, 31).hashCode(), new Column(1, 0).hashCode());
        assertEquals(new Column(5, -7).hashCode(), Column.of(new Cell(5, 70, -7)).hashCode());
        assertEquals(new Column(5, -7), Column.of(new Cell(5, 64, -7)));
    }
}
