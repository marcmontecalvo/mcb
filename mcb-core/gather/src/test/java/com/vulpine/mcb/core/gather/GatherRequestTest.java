package com.vulpine.mcb.core.gather;

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The request's options. */
class GatherRequestTest {
    private static GatherRequest read(Map<String, Object> extra) {
        var payload = new java.util.HashMap<String, Object>(Map.of("want", Map.of("minecraft:cobblestone", 1)));
        payload.putAll(extra);
        return GatherRequest.read(payload);
    }

    @Test
    void depositsAreFinishedByDefault() {
        assertTrue(read(Map.of()).finishDeposits());
    }

    @Test
    void finishingCanBeTurnedOff() {
        assertFalse(read(Map.of("finish_deposits", false)).finishDeposits());
        assertTrue(read(Map.of("finish_deposits", true)).finishDeposits());
    }

    @Test
    void finishingIsABoolean() {
        var error = assertThrows(IllegalArgumentException.class, () -> read(Map.of("finish_deposits", "no")));
        assertTrue(error.getMessage().contains("finish_deposits"), error.getMessage());
    }

    @Test
    void nothingIsReservedByDefault() {
        assertEquals(Map.of(), read(Map.of()).reserve());
    }

    @Test
    void reservedItemsAreNamespacedCounts() {
        assertEquals(Map.of("minecraft:oak_planks", 20, "minecraft:cobblestone", 3),
            read(Map.of("reserve", Map.of("oak_planks", 20, "minecraft:cobblestone", 3))).reserve());
    }

    @Test
    void aReserveIsAMapOfCountsOfAtLeastOne() {
        for (Object bad : new Object[] {5, Map.of("oak_planks", 0), Map.of("oak_planks", "many"), Map.of(" ", 1),
                Map.of("oak_planks", 1, "minecraft:oak_planks", 2)}) {
            var error = assertThrows(IllegalArgumentException.class, () -> read(Map.of("reserve", bad)), String.valueOf(bad));
            assertTrue(error.getMessage().contains("reserve"), error.getMessage());
        }
    }
}
