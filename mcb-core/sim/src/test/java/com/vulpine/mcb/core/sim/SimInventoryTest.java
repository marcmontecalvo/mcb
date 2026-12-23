package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.ItemFacts;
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
    void aPlainRequestIsServedByPlainStacksFirst() {
        String named = STONE + "{\"minecraft:custom_name\":\"Filter\"}";
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS), chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, named, 5);
        chest.put(1, STONE, 10);
        assertEquals(15, chest.count(STONE));
        assertEquals(12, chest.transferTo(body, STONE, 12));
        assertEquals(Map.of(STONE, 10, named, 2), body.contents());
        assertEquals(3, chest.transferTo(body, named, 9));
        assertEquals(Map.of(STONE, 15), body.snapshot().counts());
        assertEquals(Map.of(STONE, 10, named, 5), body.snapshot().keyed(java.util.Set.of(named)).counts());
    }

    @Test
    void theEmptyHandIsNoItemToSelect() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.add(STONE, 1);
        assertEquals(-1, inv.select(null));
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

    // --- slots: stacks stay where they landed, and nothing merges by itself

    private static final String DIRT = "minecraft:dirt";
    private static final String GRAVEL = "minecraft:gravel";

    private static String itemAt(SimInventory inv, int slot) {
        var s = inv.at(slot);
        return s == null ? null : s.item();
    }

    private static int countAt(SimInventory inv, int slot) {
        var s = inv.at(slot);
        return s == null ? 0 : s.count();
    }

    @Test
    void anAddedItemLandsInTheFirstEmptySlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, DIRT, 5);
        inv.put(2, DIRT, 5);
        inv.add(STONE, 3);
        assertEquals(STONE, itemAt(inv, 1));
        assertEquals(3, countAt(inv, 1));
        inv.add(GRAVEL, 1);
        assertEquals(GRAVEL, itemAt(inv, 3));
    }

    @Test
    void anAddedItemFillsTheFirstMatchingPartialStackBeforeAnEmptySlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, DIRT, 64);
        inv.put(1, STONE, 10);
        inv.put(3, STONE, 5);
        assertEquals(60, inv.add(STONE, 60));
        assertEquals(64, countAt(inv, 1));
        assertEquals(11, countAt(inv, 3), "what the first partial stack could not take goes to the next");
        assertEquals(0, countAt(inv, 2));
        assertEquals(10, inv.add(STONE, 10));
        assertEquals(21, countAt(inv, 3));
    }

    @Test
    void whatSpillsOverOfAFullStackTakesTheFirstEmptySlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 60);
        inv.put(1, DIRT, 1);
        assertEquals(10, inv.add(STONE, 10));
        assertEquals(64, countAt(inv, 0));
        assertEquals(6, countAt(inv, 2));
        assertEquals(STONE, itemAt(inv, 2));
    }

    @Test
    void aGapLeftByARemovalStaysWhereItWas() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 5);
        inv.put(1, DIRT, 5);
        inv.put(2, STONE, 5);
        assertTrue(inv.remove(STONE, 5));
        assertEquals(null, inv.at(0), "the lowest slot gives first");
        assertEquals(5, countAt(inv, 2));
        inv.add(GRAVEL, 1);
        assertEquals(GRAVEL, itemAt(inv, 0));
        assertEquals(DIRT, itemAt(inv, 1));
    }

    @Test
    void aRemovalTakesFromTheLowestSlotThenTheNext() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(3, STONE, 4);
        inv.put(9, STONE, 20);
        assertTrue(inv.remove(STONE, 10));
        assertEquals(null, inv.at(3));
        assertEquals(14, countAt(inv, 9));
        assertEquals(14, inv.count(STONE));
    }

    @Test
    void partialStacksOfOneItemDoNotMergeByThemselves() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 10);
        inv.put(1, STONE, 10);
        assertEquals(20, inv.count(STONE));
        assertEquals(2, inv.usedSlots());
        assertEquals(34, inv.freeSlots());
        assertEquals(34, inv.snapshot().freeSlots());
        assertEquals(54 + 54 + 34 * 64, inv.room(STONE));
    }

    @Test
    void fullnessIsBySlotNotByCount() {
        SimInventory inv = new SimInventory(3);
        inv.put(0, STONE, 10);
        inv.put(1, STONE, 10);
        inv.put(2, DIRT, 10);
        // Packed, 20 stone and 10 dirt would take two slots and leave one free.
        assertEquals(0, inv.freeSlots());
        assertEquals(0, inv.room(GRAVEL));
        assertEquals(0, inv.add(GRAVEL, 1));
        assertEquals(108, inv.room(STONE));
    }

    @Test
    void aSlotHoldsAtMostItsStackSize() {
        SimInventory inv = new SimInventory(4);
        assertThrows(IllegalArgumentException.class, () -> inv.put(0, STONE, 65));
        assertThrows(IllegalArgumentException.class, () -> inv.put(0, PICK, 2));
        assertThrows(IllegalArgumentException.class, () -> inv.put(4, STONE, 1));
        assertThrows(IllegalArgumentException.class, () -> inv.put(0, STONE, 0));
        inv.put(0, STONE, 64);
        assertThrows(IllegalArgumentException.class, () -> inv.put(0, STONE, 1), "a slot is not overwritten");
    }

    @Test
    void anAddedPieceThatIsWornTakesAnEmptySlotAndNeverMerges() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, PICK, 1);
        inv.add(PICK, 1, 100);
        assertEquals(PICK, itemAt(inv, 1));
        assertEquals(100, inv.at(1).wear());
        assertEquals(0, inv.at(0).wear());
    }

    @Test
    void theUsedPieceIsTheOneWornAndItsSlotEmptiesWhenItBreaks() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        int durability = inv.durabilityLeft(PICK);
        assertEquals(0, durability, "none held");
        inv.put(1, PICK, 1);
        inv.add(PICK, 1, 100); // lands in slot 0, the selected one: the piece in hand
        int full = ItemFacts.vanilla().durability(PICK);
        assertEquals(full - 100, inv.durabilityLeft(PICK), "the piece in hand is the one used");
        inv.wear(PICK);
        assertEquals(101, inv.at(0).wear());
        assertEquals(0, inv.at(1).wear());
        for (int i = full - 101; i > 0; i--) inv.wear(PICK);
        assertEquals(null, inv.at(0), "worn out: the piece is gone from its slot");
        assertEquals(PICK, itemAt(inv, 1));
        assertEquals(1, inv.count(PICK));
    }

    @Test
    void theCopyInHandIsTheOneWornNotTheFirstWornOne() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(5, PICK, 1);
        inv.put(12, PICK, 1, 100);
        assertEquals(5, inv.select(PICK), "as the live equip: the lowest slot holding it");
        assertEquals(5, inv.selected());
        inv.wear(PICK);
        assertEquals(1, inv.at(5).wear(), "the piece in hand wears");
        assertEquals(100, inv.at(12).wear(), "the worn one in the bag does not");
        assertEquals(ItemFacts.vanilla().durability(PICK) - 1, inv.durabilityLeft(PICK));
    }

    @Test
    void theCopyInHandBreaksAndItsSlotEmptiesWhileTheOtherStays() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, PICK, 1, ItemFacts.vanilla().durability(PICK) - 1);
        inv.put(1, PICK, 1);
        inv.select(PICK);
        inv.wear(PICK);
        assertEquals(null, inv.at(0));
        assertEquals(0, inv.at(1).wear());
        assertEquals(1, inv.count(PICK));
    }

    @Test
    void anItemNotInHandWearsAsBeforeTheWornCopyFirst() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 3);
        inv.put(2, PICK, 1);
        inv.put(3, PICK, 1, 100);
        inv.wear(PICK); // a fixture ageing a tool nobody holds
        assertEquals(0, inv.at(2).wear());
        assertEquals(101, inv.at(3).wear());
    }

    @Test
    void selectingFromTheMainRowsSwapsIntoTheFirstEmptyHotbarSlotElseTheSelectedOne() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 1);
        inv.put(20, PICK, 1);
        assertEquals(1, inv.select(PICK), "the first empty hotbar slot");
        assertEquals(PICK, itemAt(inv, 1));
        assertEquals(null, inv.at(20));
        SimInventory full = new SimInventory(SimInventory.BODY_SLOTS);
        for (int i = 0; i < 9; i++) full.put(i, STONE, i + 1);
        full.put(20, PICK, 1);
        full.selectHotbar(4);
        assertEquals(4, full.select(PICK), "a full hotbar: the selected slot");
        assertEquals(PICK, itemAt(full, 4));
        assertEquals(STONE, itemAt(full, 20));
        assertEquals(5, full.at(20).count(), "the swapped-out stack goes where the pick was");
        assertEquals(-1, full.select("minecraft:diamond"), "nothing to select");
        assertEquals(4, full.selected());
    }

    @Test
    void aSelectedHotbarSlotAlreadyHoldingTheItemIsNotMoved() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(7, PICK, 1);
        assertEquals(7, inv.select(PICK));
        assertEquals(PICK, itemAt(inv, 7));
        assertEquals(7, inv.selected());
    }

    @Test
    void aChestHasNoHandAndNoSelection() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(3, PICK, 1);
        assertEquals(-1, chest.select(PICK));
        assertEquals(0, chest.selected());
        assertThrows(IllegalArgumentException.class, () -> chest.selectHotbar(0));
    }

    @Test
    void selectedHotbarSlotsAreOnlyTheHotbar() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        assertThrows(IllegalArgumentException.class, () -> inv.selectHotbar(9));
        assertThrows(IllegalArgumentException.class, () -> inv.selectHotbar(-1));
    }

    @Test
    void aPickupFillsTheSelectedSlotBeforeAnyOtherPartialStack() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(2, STONE, 10);
        inv.put(6, STONE, 10);
        inv.selectHotbar(6);
        assertEquals(5, inv.add(STONE, 5));
        assertEquals(15, inv.at(6).count());
        assertEquals(10, inv.at(2).count());
    }

    @Test
    void aPickupOverflowingTheSelectedSlotGoesToTheOffhandThenTheOtherPartialStacksThenAnEmptySlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(2, STONE, 10);
        inv.put(6, STONE, 62);
        inv.putOffhand(STONE, 63);
        inv.selectHotbar(6);
        assertEquals(3, inv.add(STONE, 3));
        assertEquals(64, inv.at(6).count());
        assertEquals(64, inv.offhand().count());
        assertEquals(10, inv.at(2).count(), "the other partial stack is still untouched");
        assertEquals(54, inv.add(STONE, 54));
        assertEquals(64, inv.at(2).count());
        assertEquals(null, inv.at(0));
        assertEquals(20, inv.add(STONE, 20));
        assertEquals(20, inv.at(0).count(), "an empty slot last, the first one");
    }

    @Test
    void anOffhandStackTakesAPickupBeforeTheBagAndIsNotPartOfTheBag() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(1, STONE, 10);
        inv.putOffhand(STONE, 10);
        inv.add(STONE, 5);
        assertEquals(15, inv.offhand().count());
        assertEquals(10, inv.at(1).count());
        assertEquals(10, inv.count(STONE), "the live inventory snapshot leaves the offhand out");
        assertEquals(35, inv.freeSlots());
    }

    @Test
    void theSnapshotNamesTheOffhandApartFromTheBag() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        assertNull(inv.snapshot().offhand());
        inv.putOffhand("minecraft:shield", 1);
        var seen = inv.snapshot();
        assertEquals("minecraft:shield", seen.offhand().item());
        assertEquals(0, seen.count("minecraft:shield"), "worn, so not stock to spend");
        assertTrue(seen.holds("minecraft:shield"));
        assertEquals(36, seen.freeSlots());
    }

    @Test
    void anOffhandOfAnotherItemOrAFullOneTakesNothing() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.putOffhand("minecraft:dirt", 10);
        inv.add(STONE, 5);
        assertEquals(10, inv.offhand().count());
        assertEquals(5, inv.at(0).count());
        SimInventory full = new SimInventory(SimInventory.BODY_SLOTS);
        full.putOffhand(STONE, 64);
        full.add(STONE, 5);
        assertEquals(64, full.offhand().count());
        assertEquals(5, full.at(0).count());
    }

    @Test
    void anEmptySelectedSlotOrAnEmptyOffhandGetsNoPriorityOverTheFirstEmptySlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.selectHotbar(5);
        inv.add(STONE, 3);
        assertEquals(3, inv.at(0).count());
        assertEquals(null, inv.at(5));
        assertEquals(null, inv.offhand());
    }

    @Test
    void aWornPieceIsOnlyEverPutInAnEmptySlotEvenWhenSelectedOneIsSameItem() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(4, PICK, 1);
        inv.selectHotbar(4);
        inv.add(PICK, 1, 50);
        assertEquals(1, inv.at(4).count());
        assertEquals(50, inv.at(0).wear());
    }

    @Test
    void aMenuShiftClickIgnoresTheSelectedSlot() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 10);
        inv.put(8, STONE, 10);
        inv.selectHotbar(0);
        inv.addShifted(STONE, 5);
        assertEquals(15, inv.at(8).count(), "from the last hotbar slot back, whatever is selected");
        assertEquals(10, inv.at(0).count());
    }

    @Test
    void aCopyKeepsTheSelectionAndTheOffhand() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.selectHotbar(3);
        inv.putOffhand(STONE, 4);
        SimInventory copy = inv.copy();
        assertEquals(3, copy.selected());
        assertEquals(4, copy.offhand().count());
        copy.add(STONE, 1);
        assertEquals(4, inv.offhand().count(), "the copy is its own");
    }

    @Test
    void snapshotListsTheUsesOfEveryPiece() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, PICK, 1);
        inv.add(PICK, 1, 100);
        int full = ItemFacts.vanilla().durability(PICK);
        assertEquals(List.of(full, full - 100), inv.snapshot().uses(PICK));
    }

    @Test
    void takeGivesOneStackPerSlotItDrainsAndLeavesTheGap() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(0, STONE, 4);
        inv.put(1, DIRT, 1);
        inv.put(2, STONE, 20);
        var taken = inv.take(STONE, 10);
        assertEquals(2, taken.size());
        assertEquals(4, taken.get(0).count());
        assertEquals(6, taken.get(1).count());
        assertEquals(null, inv.at(0));
        assertEquals(14, countAt(inv, 2));
        assertTrue(inv.take(STONE, 99).isEmpty());
        assertEquals(14, inv.count(STONE));
    }

    @Test
    void stacksListTheSlotsInOrder() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(5, STONE, 3);
        inv.put(1, DIRT, 2);
        assertEquals(List.of(DIRT, STONE), inv.stacks().stream().map(SimInventory.Stack::item).toList());
    }

    @Test
    void aCopyIsIndependent() {
        SimInventory inv = new SimInventory(SimInventory.BODY_SLOTS);
        inv.put(4, STONE, 3);
        SimInventory copy = inv.copy();
        copy.remove(STONE, 3);
        copy.add(DIRT, 1);
        assertEquals(3, countAt(inv, 4));
        assertEquals(null, inv.at(0));
        assertEquals(DIRT, itemAt(copy, 0));
    }

    // --- shift-click: the body's slots fill from the last hotbar slot back, then the main rows from the end

    @Test
    void aShiftClickedStackLandsInTheLastHotbarSlotFirst() {
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        assertEquals(5, body.addShifted(STONE, 5));
        assertEquals(5, countAt(body, 8));
        assertEquals(3, body.addShifted(DIRT, 3));
        assertEquals(DIRT, itemAt(body, 7));
    }

    @Test
    void aShiftClickedStackFillsAPartialStackFirstInThatOrder() {
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        body.put(5, STONE, 10);
        body.put(20, STONE, 10);
        body.put(8, DIRT, 1);
        assertEquals(3, body.addShifted(STONE, 3));
        assertEquals(13, countAt(body, 5), "the hotbar's partial stack comes before the main rows'");
        assertEquals(10, countAt(body, 20));
    }

    @Test
    void shiftClickedItemsReachTheMainRowsFromTheEndOnceTheHotbarIsFull() {
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        for (int i = 0; i < 9; i++) body.put(i, "minecraft:filler_" + i, 1);
        body.addShifted(STONE, 1);
        assertEquals(STONE, itemAt(body, 35));
    }

    @Test
    void aShiftClickIntoAChestFillsItFromTheFirstSlot() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(2, DIRT, 1);
        assertEquals(4, chest.addShifted(STONE, 4));
        assertEquals(4, countAt(chest, 0));
    }

    // --- moves between a chest and a body, as the live body does them

    @Test
    void aWholeStackWithdrawnIsShiftClickedIntoTheBody() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 3);
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        body.put(5, STONE, 10);
        body.put(20, STONE, 10);
        assertEquals(3, chest.transferTo(body, STONE, 3));
        assertEquals(13, countAt(body, 5));
        assertEquals(null, chest.at(0));
    }

    @Test
    void aWholeStackWithdrawnIntoAnEmptyBodyLandsInTheLastHotbarSlot() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 3);
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        chest.transferTo(body, STONE, 3);
        assertEquals(3, countAt(body, 8));
    }

    @Test
    void aPartOfAStackWithdrawnGoesItemByItemToTheFirstPartialStackOfTheMainRowsFirst() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 5);
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        body.put(5, STONE, 10);
        body.put(20, STONE, 10);
        assertEquals(2, chest.transferTo(body, STONE, 2));
        assertEquals(12, countAt(body, 20), "the menu lists the main rows before the hotbar");
        assertEquals(10, countAt(body, 5));
        assertEquals(3, countAt(chest, 0));
    }

    @Test
    void aPartOfAStackWithdrawnIntoAnEmptyBodyLandsInTheFirstMainSlot() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 5);
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        chest.transferTo(body, STONE, 2);
        assertEquals(2, countAt(body, 9));
    }

    @Test
    void aWithdrawalReadsTheChestSlotsInOrder() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 40);
        chest.put(1, STONE, 40);
        SimInventory body = new SimInventory(2);
        assertEquals(60, chest.transferTo(body, STONE, 60));
        assertEquals(60, body.count(STONE));
        assertEquals(null, chest.at(0));
        assertEquals(20, countAt(chest, 1));
    }

    @Test
    void aDepositReadsTheMainRowsBeforeTheHotbar() {
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        body.put(3, STONE, 5);
        body.put(12, STONE, 5);
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        assertEquals(5, body.transferTo(chest, STONE, 5));
        assertEquals(null, body.at(12));
        assertEquals(5, countAt(body, 3));
        assertEquals(5, countAt(chest, 0));
    }

    @Test
    void whatDoesNotFitStaysInTheSource() {
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        chest.put(0, STONE, 64);
        chest.put(1, STONE, 64);
        SimInventory body = new SimInventory(1);
        assertEquals(64, chest.transferTo(body, STONE, 100));
        assertEquals(64, chest.count(STONE));
        assertEquals(64, body.count(STONE));
        assertEquals(0, chest.transferTo(body, STONE, 1));
    }

    @Test
    void aWornPieceKeepsItsWearThroughATransfer() {
        SimInventory body = new SimInventory(SimInventory.BODY_SLOTS);
        body.add(PICK, 1, 77);
        SimInventory chest = new SimInventory(SimInventory.CHEST_SLOTS);
        assertEquals(1, body.transferTo(chest, PICK, 1));
        assertEquals(77, chest.at(0).wear());
        assertEquals(1, chest.transferTo(body, PICK, 1));
        assertEquals(77, body.at(8).wear());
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
