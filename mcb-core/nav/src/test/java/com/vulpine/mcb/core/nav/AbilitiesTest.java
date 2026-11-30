package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AbilitiesTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", COBBLE = "minecraft:cobblestone",
        IRON_PICK = "minecraft:iron_pickaxe";
    private static final BlockTable BLOCKS = ReachFixtures.blocks();

    private static Inventory held(Object... pairs) {
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Integer) pairs[i + 1]);
        return new Inventory(m, 30);
    }

    @Test
    void breakCostsComeFromTheBestCarriedToolPlusThePerBreakOverhead() {
        Abilities a = Abilities.of(BLOCKS, held(IRON_PICK, 1), Map.of());
        int withPick = BLOCKS.breakTicks(STONE, IRON_PICK, true, false);
        assertEquals(withPick + 8.0, a.breakCosts().get(STONE), 1e-9);
        assertEquals(IRON_PICK, a.tools().get(STONE));
        // No shovel: dirt is dug by hand, priced at the hand's speed, and names no tool.
        assertEquals(BLOCKS.breakTicks(DIRT, null, true, false) + 8.0, a.breakCosts().get(DIRT), 1e-9);
        assertNull(a.tools().get(DIRT));
        assertTrue(a.breakCosts().get(STONE) < Abilities.of(BLOCKS, Inventory.empty(36), Map.of()).breakCosts().get(STONE));
    }

    @Test
    void theBreakSetIsTheNaturalTerrainListAndGravityBlocksAreAlsoPricedAsFalls() {
        Abilities a = Abilities.of(BLOCKS, Inventory.empty(36), Map.of());
        for (String block : List.of(STONE, DIRT, "minecraft:oak_log", "minecraft:red_terracotta", "minecraft:azalea_leaves",
            "minecraft:stripped_cherry_log", "minecraft:stone_bricks", "minecraft:iron_ore")) {
            assertTrue(a.breakCosts().containsKey(block), block);
        }
        assertFalse(a.breakCosts().containsKey("minecraft:chest"));
        assertFalse(a.breakCosts().containsKey("minecraft:bedrock"));
        assertEquals(Abilities.TERRAIN.size(), a.breakCosts().size());
        assertEquals(java.util.Set.of("minecraft:sand", "minecraft:red_sand", "minecraft:gravel"), a.fallCosts().keySet());
        assertEquals(BLOCKS.breakTicks("minecraft:gravel", null, true, false) + 2.0 + 17.0,
            a.fallCosts().get("minecraft:gravel"), 1e-9);
        assertTrue(a.mayBreak());
    }

    @Test
    void materialsAreCarriedFullCubesMinusUtilityValuablesGravityAndTheReserve() {
        Inventory inv = held(COBBLE, 10, DIRT, 5, "minecraft:oak_planks", 12, "minecraft:chest", 3, "minecraft:crafting_table", 1,
            "minecraft:white_shulker_box", 1, "minecraft:tnt", 4, "minecraft:diamond_ore", 2, "minecraft:iron_block", 9,
            "minecraft:sand", 20, "minecraft:diamond", 5, "minecraft:oak_stairs", 7, "minecraft:scaffolding", 4);
        Abilities a = Abilities.of(BLOCKS, inv, Map.of(DIRT, 5, "minecraft:scaffolding", 1));
        // Most spendable first: planks 12, cobblestone 10; dirt is wholly reserved.
        assertEquals(List.of("minecraft:oak_planks", COBBLE), a.materials());
        assertEquals(22, a.solids());
        assertEquals(3, a.scaffolding(), "only the excess over the reserve is spendable");
        assertEquals(5, a.reserveHeld());
        assertTrue(a.mayPlace());
    }

    @Test
    void aBodyCarryingNothingItMayPlaceCannotPlace() {
        Abilities a = Abilities.of(BLOCKS, held("minecraft:chest", 4, "minecraft:diamond", 2), Map.of());
        assertTrue(a.materials().isEmpty());
        assertFalse(a.mayPlace());
    }

    @Test
    void aReserveLargerThanTheStackLeavesNothingSpendable() {
        Abilities a = Abilities.of(BLOCKS, held(COBBLE, 4), Map.of(COBBLE, 9));
        assertTrue(a.materials().isEmpty());
        assertEquals(0, a.solids());
        assertEquals(4, a.reserveHeld());
    }
}
