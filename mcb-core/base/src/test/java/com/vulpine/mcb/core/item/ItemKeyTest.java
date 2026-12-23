package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ItemKeyTest {
    private static final String STONE = "minecraft:stone";
    private static final String FILTER = "minecraft:stone{\"minecraft:custom_name\":\"Item filter\"}";
    private static final String OTHER = "minecraft:stone{\"minecraft:custom_name\":\"Other\"}";

    @Test
    void aPlainKeyIsItsId() {
        assertEquals(STONE, ItemKey.id(STONE));
        assertEquals("", ItemKey.data(STONE));
        assertFalse(ItemKey.exact(STONE));
    }

    @Test
    void anExactKeySplitsAtItsData() {
        assertEquals(STONE, ItemKey.id(FILTER));
        assertEquals("{\"minecraft:custom_name\":\"Item filter\"}", ItemKey.data(FILTER));
        assertTrue(ItemKey.exact(FILTER));
    }

    @Test
    void onlyTheKeysAJobWantsAreCountedApart() {
        Map<String, Integer> counts = Map.of(STONE, 10), exact = Map.of(FILTER, 4, OTHER, 1);
        assertEquals(Map.of(STONE, 6, FILTER, 4), ItemKey.split(counts, exact, Set.of(FILTER)));
        assertSame(counts, ItemKey.split(counts, exact, Set.of("minecraft:dirt")));
        assertSame(counts, ItemKey.split(counts, Map.of(), Set.of(FILTER)));
    }

    @Test
    void aPlainRequestTakesAnyStackAnExactOneOnlyItsOwn() {
        assertTrue(ItemKey.serves(FILTER, STONE));
        assertTrue(ItemKey.serves(FILTER, FILTER));
        assertFalse(ItemKey.serves(STONE, FILTER));
        assertFalse(ItemKey.serves(OTHER, FILTER));
        assertEquals(Map.of(STONE, 7), ItemKey.byId(Map.of(STONE, 2, FILTER, 5)));
        assertEquals(Map.of(FILTER, 5), ItemKey.exactOnly(Map.of(STONE, 2, FILTER, 5)));
        assertEquals(Map.of(STONE, 2), ItemKey.plainOnly(Map.of(STONE, 2, FILTER, 5)));
    }

    @Test
    void theFactsOfAnItemAreThoseOfItsId() {
        assertEquals(16, ItemFacts.vanilla().stackSize("minecraft:blue_banner{\"minecraft:banner_patterns\":[]}"));
        assertEquals(ItemFacts.vanilla().nutrition("minecraft:bread"),
            ItemFacts.vanilla().nutrition("minecraft:bread{\"minecraft:custom_name\":\"Loaf\"}"));
    }

    @Test
    void anIdWithNothingPlainLeftIsGone() {
        assertEquals(Map.of(FILTER, 4), ItemKey.split(Map.of(STONE, 4), Map.of(FILTER, 4), Set.of(FILTER)));
    }
}
