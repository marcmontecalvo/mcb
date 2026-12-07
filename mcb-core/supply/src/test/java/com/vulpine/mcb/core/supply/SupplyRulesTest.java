package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SupplyRulesTest {
    private static final ItemFacts FACTS = ItemFacts.of(
        Map.of("minecraft:iron_axe", 1), Map.of("minecraft:bread", 5, "minecraft:apple", 4));
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String LANTERN = "minecraft:lantern";
    private static final String SCAFFOLD = ItemIds.SCAFFOLDING;

    private static Inventory inv(int free, Object... kv) {
        return new Inventory(map(kv), free);
    }

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    @Test
    void fitSlotsTakesTheFirstItemsThatFitInOrder() {
        // 3 slots: 100 planks use 2, the 64 glass left over only get the one slot that remains.
        assertEquals(map(PLANKS, 100, "minecraft:glass", 64),
            SupplyRules.fitSlots(map(PLANKS, 100, "minecraft:glass", 200), 3, FACTS));
        assertEquals(map(PLANKS, 192), SupplyRules.fitSlots(map(PLANKS, 320, "minecraft:glass", 5), 3, FACTS));
        assertTrue(SupplyRules.fitSlots(map(PLANKS, 5), 0, FACTS).isEmpty());
    }

    @Test
    void fitFreeCountsStackRoomAlreadyHeldThenFreeSlots() {
        // 40 planks held leave 24 of room in that stack; 2 free slots add 128.
        assertEquals(map(PLANKS, 152), SupplyRules.fitFree(map(PLANKS, 500), inv(2, PLANKS, 40), FACTS));
        // A full stack and no free slot: nothing fits.
        assertTrue(SupplyRules.fitFree(map(PLANKS, 5), inv(0, PLANKS, 64), FACTS).isEmpty());
        // The slots go to the items in order.
        assertEquals(map(PLANKS, 64, "minecraft:glass", 64),
            SupplyRules.fitFree(map(PLANKS, 64, "minecraft:glass", 500), inv(2), FACTS));
    }

    @Test
    void loadFillsStructureThenRespectsRoom() {
        // 36 slots, nothing held: 100 planks are 2 slots, plenty.
        var load = SupplyRules.load(map(PLANKS, 100), inv(36), map(PLANKS, 500), List.of(), FACTS);
        assertEquals(map(PLANKS, 100), load);
    }

    @Test
    void loadIsCappedByRoomLeftBesideEssentials() {
        // Essentials: iron axe (1 slot) + 30 scaffolding (1) -> 34 slots of room = 2176 items.
        var held = inv(34, "minecraft:iron_axe", 1, SCAFFOLD, 30);
        var load = SupplyRules.load(map(PLANKS, 5000), held, map(PLANKS, 5000), List.of(), FACTS);
        assertEquals(34 * 64, load.get(PLANKS));
    }

    @Test
    void loadTakesOnlyWhatChestsHold() {
        var load = SupplyRules.load(map(PLANKS, 100), inv(36, PLANKS, 40), map(PLANKS, 10), List.of(), FACTS);
        assertEquals(map(PLANKS, 10), load);
    }

    @Test
    void loadSkipsWhatIsAlreadyHeldEnough() {
        var load = SupplyRules.load(map(PLANKS, 50), inv(35, PLANKS, 50), map(PLANKS, 80), List.of(), FACTS);
        assertTrue(load.isEmpty());
    }

    @Test
    void missingStructureComesBeforeDetails() {
        // One free slot only (35 held by essential scaffolding-like stacks): planks win it over lanterns.
        var held = inv(1, "minecraft:bread", 64 * 35);
        var load = SupplyRules.load(map(LANTERN, 64, PLANKS, 64), held, map(LANTERN, 64, PLANKS, 64), List.of(), FACTS);
        assertEquals(map(PLANKS, 64), load);
    }

    @Test
    void firstItemsLoadBeforeTheRest() {
        // Room for one stack: the item named in `first` gets it.
        var held = inv(1, "minecraft:bread", 64 * 35);
        var wanted = map("minecraft:stone", 64, PLANKS, 64);
        var stored = map("minecraft:stone", 64, PLANKS, 64);
        assertEquals(map(PLANKS, 64), SupplyRules.load(wanted, held, stored, List.of(PLANKS), FACTS));
        assertEquals(map("minecraft:stone", 64), SupplyRules.load(wanted, held, stored, List.of(), FACTS));
    }

    @Test
    void fragmentedStacksShrinkTheRoom() {
        // 20 planks in 20 slots (1 each) = 16 free slots less than ideal packing would say.
        var packed = SupplyRules.load(map("minecraft:stone", 64 * 40), inv(35, PLANKS, 1), map("minecraft:stone", 64 * 40),
            List.of(), FACTS);
        var fragmented = SupplyRules.load(map("minecraft:stone", 64 * 40), inv(20, PLANKS, 1), map("minecraft:stone", 64 * 40),
            List.of(), FACTS);
        assertEquals(64 * 36, packed.get("minecraft:stone"));
        // 16 occupied slots hold 1 slot of items: 15 slots are lost to fragmentation.
        assertEquals(64 * 21, fragmented.get("minecraft:stone"));
    }

    @Test
    void heldDetailIsNotEvictedByANewDetail() {
        // Both details wanted; 34 slots essential, 2 free: the held lanterns keep their slot.
        var held = inv(1, LANTERN, 10, "minecraft:bread", 64 * 33 + 1);
        var load = SupplyRules.load(map(LANTERN, 10, "minecraft:glass_pane", 64 * 3),
            held, map("minecraft:glass_pane", 64 * 3), List.of(), FACTS);
        assertTrue(load.getOrDefault("minecraft:glass_pane", 0) <= 64);
    }

    @Test
    void makeRoomDoesNothingWithoutLoadOrFreeRequest() {
        var out = SupplyRules.makeRoom(Map.of(), Set.of(), inv(0, PLANKS, 64 * 36), List.of(), 0, FACTS);
        assertTrue(out.isEmpty());
    }

    @Test
    void makeRoomDepositsNonWantedBeforeWantedAndDetailsFirst() {
        // 36 slots full: planks (wanted, kept by caller), lanterns (detail), stone (plain).
        var held = inv(0, PLANKS, 64 * 12, LANTERN, 64 * 12, "minecraft:stone", 64 * 12);
        var out = SupplyRules.makeRoom(Map.of(), Set.of(PLANKS), held, List.of(), 5, FACTS);
        // limit 31: one deposit of 12 slots is enough; details go back before plain blocks.
        assertEquals(map(LANTERN, 64 * 12), out);
    }

    @Test
    void makeRoomNeverDepositsKeptOrEssential() {
        var held = inv(0, PLANKS, 64 * 30, "minecraft:bread", 64 * 6);
        var out = SupplyRules.makeRoom(Map.of(), Set.of(PLANKS), held, List.of(), 3, FACTS);
        assertTrue(out.isEmpty());
    }

    @Test
    void makeRoomDepositsHeldPlusLoadOfThatItem() {
        var held = inv(0, "minecraft:stone", 64 * 35, PLANKS, 64);
        var out = SupplyRules.makeRoom(map("minecraft:stone", 64), Set.of(PLANKS), held, List.of(), 0, FACTS);
        assertEquals(map("minecraft:stone", 64 * 36), out);
    }

    @Test
    void makeRoomCountsFragmentationAgainstTheLimit() {
        // 10 stone ideal = 1 slot, but they occupy 9 slots: with free 30 (limit 6) the stone must go.
        var held = inv(36 - 9, "minecraft:stone", 10);
        var out = SupplyRules.makeRoom(Map.of(), Set.of(), held, List.of(), 30, FACTS);
        assertEquals(map("minecraft:stone", 10), out);
    }

    @Test
    void withdrawPlanTakesFromChestsInOrderUntilTargetMet() {
        var a = new Cell(0, 0, 0);
        var b = new Cell(1, 0, 0);
        Map<Cell, Map<String, Integer>> chests = new LinkedHashMap<>();
        chests.put(a, map(PLANKS, 30, "minecraft:stone", 5));
        chests.put(b, map(PLANKS, 30));
        var plan = SupplyRules.withdrawPlan(map(PLANKS, 40), inv(30, PLANKS, 5), chests, false);
        assertEquals(2, plan.size());
        assertEquals(map(PLANKS, 30), plan.get(0).items());
        assertEquals(map(PLANKS, 5), plan.get(1).items());
    }

    @Test
    void withdrawPlanDeltaAddsToWhatIsHeld() {
        var a = new Cell(0, 0, 0);
        var plan = SupplyRules.withdrawPlan(map(PLANKS, 10), inv(30, PLANKS, 50), Map.of(a, map(PLANKS, 99)), true);
        assertEquals(map(PLANKS, 10), plan.get(0).items());
    }

    @Test
    void withdrawPlanSkipsEmptyAndSatisfied() {
        var a = new Cell(0, 0, 0);
        var plan = SupplyRules.withdrawPlan(map(PLANKS, 10), inv(30, PLANKS, 10), Map.of(a, map(PLANKS, 99)), false);
        assertTrue(plan.isEmpty());
    }

    @Test
    void foodTopupPicksMostNutritiousAndTieBreaksByName() {
        var stored = map("minecraft:apple", 30, "minecraft:bread", 3);
        assertEquals(map("minecraft:bread", 3), SupplyRules.foodTopup(inv(36), stored, FACTS));
        var tie = ItemFacts.of(Map.of(), Map.of("a:x", 5, "a:y", 5));
        assertEquals(map("a:y", 16), SupplyRules.foodTopup(inv(36), map("a:x", 20, "a:y", 20), tie));
    }

    @Test
    void foodTopupIsEmptyWhenCarryingEnoughOrNothingStored() {
        assertTrue(SupplyRules.foodTopup(inv(30, "minecraft:bread", 16), map("minecraft:apple", 9), FACTS).isEmpty());
        assertTrue(SupplyRules.foodTopup(inv(36), map(PLANKS, 9), FACTS).isEmpty());
    }

    @Test
    void foodTopupOnlyCountsFoodHeld() {
        assertEquals(map("minecraft:apple", 6),
            SupplyRules.foodTopup(inv(30, "minecraft:bread", 10, PLANKS, 99), map("minecraft:apple", 9), FACTS));
    }

    @Test
    void scaffoldTopupBoundaries() {
        // A lone body's share is the full carry. 64 held is exactly half: no ask. 63 asks for 65.
        int carry = SupplyRules.SCAFFOLD_CARRY;
        assertTrue(SupplyRules.scaffoldTopup(inv(30, SCAFFOLD, 64), 500, carry).isEmpty());
        assertEquals(map(SCAFFOLD, 65), SupplyRules.scaffoldTopup(inv(30, SCAFFOLD, 63), 500, carry));
        assertEquals(map(SCAFFOLD, 7), SupplyRules.scaffoldTopup(inv(30), 7, carry));
        assertTrue(SupplyRules.scaffoldTopup(inv(30), 0, carry).isEmpty());
    }

    @Test
    void scaffoldTopupRefillsToTheBodysShare() {
        // Three bodies, 126 in all: a share of 42. 20 held is under half and asks for 22; 21 is half and does not.
        assertEquals(map(SCAFFOLD, 22), SupplyRules.scaffoldTopup(inv(30, SCAFFOLD, 20), 106, 42));
        assertTrue(SupplyRules.scaffoldTopup(inv(30, SCAFFOLD, 21), 105, 42).isEmpty());
        assertEquals(map(SCAFFOLD, 1), SupplyRules.scaffoldTopup(inv(30), 5, 1));
        assertTrue(SupplyRules.scaffoldTopup(inv(30), 5, 0).isEmpty());
    }

    @Test
    void junkKeepsInputOrderAndDirtRules() {
        var inventory = map("minecraft:stone", 3, "minecraft:dirt", 20, "minecraft:iron_axe", 1, "minecraft:apple", 2, PLANKS, 5);
        var wanted = map(PLANKS, 5, "minecraft:dirt", 8);
        assertEquals(List.of("minecraft:stone"), List.copyOf(SupplyRules.junk(inventory, wanted, FACTS, false).keySet()));
        var stow = SupplyRules.junk(inventory, wanted, FACTS, true);
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"), List.copyOf(stow.keySet()));
        assertEquals(12, stow.get("minecraft:dirt"));
    }

    @Test
    void junkDirtNotStowedWhenNoExtra() {
        var out = SupplyRules.junk(map("minecraft:dirt", 8), map("minecraft:dirt", 8), FACTS, true);
        assertTrue(out.isEmpty());
    }
}
