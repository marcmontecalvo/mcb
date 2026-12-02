package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

/** The planner's maps are keyed by cell: every cell has a key of its own, and neighbours do not share hashes. */
class PlannerKeyTest {
    @Test
    void theCellsOfAHouseHaveKeysAndHashesOfTheirOwn() {
        var keys = new HashSet<Long>();
        var buckets = new HashSet<Integer>();
        var nodes = new HashSet<Integer>();
        int n = 0;
        for (int x = -40; x < 24; x++) for (int y = 60; y < 92; y++) for (int z = 30; z < 94; z++, n++) {
            keys.add(RoutePlanner.key(x, y, z));
            buckets.add(bucket(Long.hashCode(RoutePlanner.key(x, y, z))));
            nodes.add(bucket(new RoutePlanner.Node(x, y, z).hashCode()));
        }
        assertEquals(n, keys.size());
        assertTrue(buckets.size() > n / 2, buckets.size() + " buckets for " + n + " cells");
        assertTrue(nodes.size() > n / 2, nodes.size() + " buckets for " + n + " nodes");
    }

    private static int bucket(int h) {
        return (h ^ h >>> 16) & (1 << 18) - 1;
    }
}
