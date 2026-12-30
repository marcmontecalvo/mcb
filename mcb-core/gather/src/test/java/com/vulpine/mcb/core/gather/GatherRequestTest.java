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
    void oreOnTheWayIsGrabbedUnlessTurnedOff() {
        assertTrue(read(Map.of()).grabOres());
        assertFalse(read(Map.of("grab_ores", false)).grabOres());
        var error = assertThrows(IllegalArgumentException.class, () -> read(Map.of("grab_ores", 1)));
        assertTrue(error.getMessage().contains("grab_ores"), error.getMessage());
    }

    @Test
    void buriedOreIsKnownUnlessOnlyWhatShowsIsWanted() {
        assertFalse(read(Map.of()).seenOnly());
        assertTrue(read(Map.of("seen_only", true)).seenOnly());
        var error = assertThrows(IllegalArgumentException.class, () -> read(Map.of("seen_only", "yes")));
        assertTrue(error.getMessage().contains("seen_only"), error.getMessage());
    }

    @Test
    void whatABuildKeepsMayBeSpecialItemsAndHundredsOfKinds() {
        var keep = new java.util.ArrayList<Object>(java.util.List.of("oak_planks", "minecraft:blue_banner{\"minecraft:banner_patterns\":[]}"));
        for (int i = 0; i < 900; i++) keep.add("minecraft:kind_" + i);
        var read = read(Map.of("keep", keep)).keep();
        assertEquals(902, read.size());
        assertTrue(read.contains("minecraft:oak_planks") && read.contains("minecraft:blue_banner"));
    }

    @Test
    void keepIsAListOfItems() {
        for (Object bad : java.util.List.of("minecraft:dirt", java.util.List.of(1), java.util.List.of(" "))) {
            assertThrows(IllegalArgumentException.class, () -> read(Map.of("keep", bad)));
        }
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
