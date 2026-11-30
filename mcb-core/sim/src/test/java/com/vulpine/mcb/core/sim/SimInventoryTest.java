package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SimInventoryTest {
    private static final String STONE = "minecraft:stone";
    private static final String PICK = "minecraft:iron_pickaxe";
    private static final String PEARL = "minecraft:ender_pearl";

    @Test
    void emptyInventoryHasAllSlotsFree() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        assertEquals(36, inv.slots());
        assertEquals(36, inv.freeSlots());
        assertEquals(0, inv.usedSlots());
        assertEquals(0, inv.count(STONE));
        assertTrue(inv.contents().isEmpty());
    }

    @Test
    void rejectsNonPositiveSlots() {
        assertThrows(IllegalArgumentException.class, () -> new SimInventory(0));
    }

    @Test
    void itemsPackIntoStacks() {
        SimInventory inv = new SimInventory(4);
        assertEquals(65, inv.add(STONE, 65));
        assertEquals(2, inv.usedSlots());
        assertEquals(2, inv.freeSlots());
        // 63 more fill the second stack, and two more slots hold 128.
        assertEquals(63 + 128, inv.room(STONE));
    }

    @Test
    void unstackableItemsTakeASlotEach() {
        SimInventory inv = new SimInventory(3);
        assertEquals(3, inv.add(PICK, 5));
        assertEquals(0, inv.room(PICK));
        assertEquals(0, inv.room(STONE));
        assertEquals(0, inv.add(STONE, 1));
        assertEquals(3, inv.count(PICK));
    }

    @Test
    void sixteenStackItems() {
        SimInventory inv = new SimInventory(2);
        assertEquals(17, inv.add(PEARL, 17));
        assertEquals(2, inv.usedSlots());
        assertEquals(15, inv.room(PEARL));
    }

    @Test
    void addIsPartialWhenFull() {
        SimInventory inv = new SimInventory(1);
        assertEquals(64, inv.add(STONE, 100));
        assertEquals(0, inv.add(STONE, 1));
        assertEquals(0, inv.add("minecraft:dirt", 1));
    }

    @Test
    void addZeroChangesNothing() {
        SimInventory inv = new SimInventory(1);
        assertEquals(0, inv.add(STONE, 0));
        assertTrue(inv.contents().isEmpty());
    }

    @Test
    void removeIsExact() {
        SimInventory inv = new SimInventory(2);
        inv.add(STONE, 10);
        assertFalse(inv.remove(STONE, 11));
        assertEquals(10, inv.count(STONE));
        assertTrue(inv.remove(STONE, 4));
        assertEquals(6, inv.count(STONE));
        assertTrue(inv.remove(STONE, 6));
        assertFalse(inv.contents().containsKey(STONE));
        assertEquals(2, inv.freeSlots());
    }

    @Test
    void negativeCountsAreRejected() {
        SimInventory inv = new SimInventory(2);
        assertThrows(IllegalArgumentException.class, () -> inv.add(STONE, -1));
        assertThrows(IllegalArgumentException.class, () -> inv.remove(STONE, -1));
    }

    @Test
    void contentsAreSortedAndReadOnly() {
        SimInventory inv = new SimInventory(5);
        inv.add("minecraft:stone", 1);
        inv.add("minecraft:dirt", 2);
        assertEquals(List.of("minecraft:dirt", "minecraft:stone"), List.copyOf(inv.contents().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> inv.contents().put("minecraft:sand", 1));
        // A copy: later changes do not show in an earlier view.
        var before = inv.contents();
        inv.add("minecraft:sand", 1);
        assertFalse(before.containsKey("minecraft:sand"));
    }

    @Test
    void ofFillsOrRejects() {
        SimInventory inv = SimInventory.of(2, Map.of(STONE, 64, "minecraft:dirt", 10));
        assertEquals(0, inv.freeSlots());
        assertThrows(IllegalArgumentException.class, () -> SimInventory.of(1, Map.of(STONE, 65)));
    }

    @Test
    void snapshotCarriesCountsAndFreeSlots() {
        SimInventory inv = new SimInventory(36);
        inv.add(STONE, 70);
        var snap = inv.snapshot();
        assertEquals(70, snap.count(STONE));
        assertEquals(34, snap.freeSlots());
    }
}
