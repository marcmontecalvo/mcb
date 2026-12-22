package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CellNumbersTest {
    @Test
    void holdsWhatAHashMapHolds() {
        var numbers = new CellNumbers();
        var expected = new HashMap<Long, Double>();
        var random = new Random(62);
        for (int i = 0; i < 60_000; i++) {
            long key = RoutePlanner.key(random.nextInt(60) - 30, random.nextInt(40) - 20, random.nextInt(60) - 30);
            double value = random.nextInt(50) == 0 ? Double.POSITIVE_INFINITY : random.nextDouble();
            if (i % 3 == 0) assertEquals(expected.putIfAbsent(key, value) == null, numbers.add(key, value));
            else {
                expected.put(key, value);
                numbers.put(key, value);
            }
        }
        assertEquals(expected.size(), numbers.size());
        for (int x = -31; x <= 31; x++) for (int y = -21; y <= 21; y++) for (int z = -31; z <= 31; z++) {
            long key = RoutePlanner.key(x, y, z);
            assertEquals(expected.containsKey(key), numbers.containsKey(key));
            assertEquals(expected.getOrDefault(key, -1.0), numbers.getOrDefault(key, -1));
        }
    }

    @Test
    void theOriginIsACellLikeAnyOther() {
        var numbers = new CellNumbers();
        long origin = RoutePlanner.key(0, 0, 0);
        assertFalse(numbers.containsKey(origin));
        assertTrue(Double.isNaN(numbers.get(origin)));
        numbers.put(origin, 0);
        assertTrue(numbers.containsKey(origin));
        assertEquals(1, numbers.size());
    }

    @Test
    void nanIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CellNumbers().put(1, Double.NaN));
    }
}
