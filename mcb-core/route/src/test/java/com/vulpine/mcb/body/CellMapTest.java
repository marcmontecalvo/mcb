package com.vulpine.mcb.body;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CellMapTest {
    @Test
    void aCellThatHoldsNullIsNotACellThatIsNotHere() {
        var map = new CellMap<String>();
        map.put(5, null);
        assertTrue(map.containsKey(5));
        assertNull(map.get(5));
        assertNull(map.at(5, "none"));
        assertFalse(map.containsKey(6));
        assertNull(map.get(6));
        assertEquals("none", map.at(6, "none"));
        map.put(5, "read");
        assertEquals("read", map.at(5, "none"));
        assertEquals(1, map.size());
    }

    @Test
    void itHoldsWhatAHashMapHoldsAsItGrows() {
        var random = new Random(7);
        var map = new CellMap<Integer>();
        var expected = new HashMap<Long, Integer>();
        for (int i = 0; i < 20_000; i++) {
            long key = RoutePlanner.key(random.nextInt(60) - 30, random.nextInt(60) - 30, random.nextInt(60) - 30);
            Integer value = random.nextInt(10) == 0 ? null : i;
            map.put(key, value);
            expected.put(key, value);
        }
        // Key 0 is a real cell (0, 0, 0), and an empty slot's key is 0 too.
        map.put(0, 1);
        expected.put(0L, 1);
        assertEquals(expected.size(), map.size());
        expected.forEach((key, value) -> {
            assertTrue(map.containsKey(key));
            assertEquals(value, map.at(key, -1));
        });
        assertFalse(map.containsKey(RoutePlanner.key(100, 0, 0)));
    }
}
