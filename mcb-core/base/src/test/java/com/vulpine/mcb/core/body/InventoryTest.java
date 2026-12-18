package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a body carries, slot by slot: the enchantments a stack reports. */
class InventoryTest {
    private static final String M = "minecraft:";
    private static final String TRIDENT = M + "trident", LOYALTY = M + "loyalty", UNBREAKING = M + "unbreaking";

    @Test
    void aStackReportsItsEnchantmentsById() {
        Inventory.Stack trident = new Inventory.Stack(2, TRIDENT, 1, null, List.of(), Map.of(LOYALTY, 3, UNBREAKING, 2));
        assertEquals(Map.of(LOYALTY, 3, UNBREAKING, 2), trident.enchantments());
        assertEquals(3, trident.enchantments().get(LOYALTY));
    }

    @Test
    void aStackWithNoEnchantmentsReportsNone() {
        assertEquals(Map.of(), new Inventory.Stack(0, M + "bread", 4).enchantments(), "the short form");
        assertEquals(Map.of(), new Inventory.Stack(0, M + "potion", 1, M + "healing", List.of()).enchantments(), "the potion form");
        assertEquals(Map.of(), new Inventory.Stack(0, M + "bread", 4, null, null, null).enchantments(), "null is none");
    }

    @Test
    void theEnchantmentsAreCopiedAndCannotBeChanged() {
        Map<String, Integer> given = new HashMap<>(Map.of(LOYALTY, 3));
        Inventory.Stack trident = new Inventory.Stack(2, TRIDENT, 1, null, List.of(), given);
        given.put(M + "channeling", 1);
        given.remove(LOYALTY);
        assertEquals(Map.of(LOYALTY, 3), trident.enchantments(), "what the caller does to its map later is not seen");
        assertThrows(UnsupportedOperationException.class, () -> trident.enchantments().put(M + "riptide", 1));
        assertThrows(UnsupportedOperationException.class, () -> trident.enchantments().clear());
    }

    @Test
    void anInventoryKeepsEachStacksEnchantmentsWhenItSortsThemBySlot() {
        Inventory.Stack sword = new Inventory.Stack(5, M + "iron_sword", 1, null, List.of(), Map.of(M + "sharpness", 2));
        Inventory.Stack trident = new Inventory.Stack(1, TRIDENT, 1, null, List.of(), Map.of(LOYALTY, 1));
        Inventory inv = new Inventory(Map.of(M + "iron_sword", 1, TRIDENT, 1), 30, Map.of(), List.of(sword, trident));
        assertEquals(List.of(1, 5), inv.stacks().stream().map(Inventory.Stack::slot).toList());
        assertEquals(Map.of(LOYALTY, 1), inv.stacks().get(0).enchantments());
        assertEquals(Map.of(M + "sharpness", 2), inv.stacks().get(1).enchantments());
    }

    @Test
    void aStackIsEqualToOneWithTheSameEnchantments() {
        Inventory.Stack a = new Inventory.Stack(1, TRIDENT, 1, null, List.of(), Map.of(LOYALTY, 3));
        assertEquals(a, new Inventory.Stack(1, TRIDENT, 1, null, List.of(), Map.of(LOYALTY, 3)));
        assertTrue(!a.equals(new Inventory.Stack(1, TRIDENT, 1)), "a plain trident is not a Loyalty one");
    }
}
