package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RecipesTest {
    private static Map<String, Integer> have(Object... kv) {
        return T.items(kv);
    }

    private static Recipes.Recipe r(String out) {
        Recipes.Recipe r = Recipes.find(out);
        assertNotNull(r, out);
        return r;
    }

    @Test
    void unknownRecipesAreNull() {
        assertNull(Recipes.find("minecraft:diamond_sword"));
        assertNull(Recipes.find("minecraft:unknown_planks"));
    }

    @Test
    void bareNamesAreNamespaced() {
        assertEquals("minecraft:stick", r("stick").output());
    }

    @Test
    void everyWoodGivesPlanksFromItsLogVariants() {
        for (String log : new String[] {"oak_log", "oak_wood", "stripped_oak_log", "stripped_oak_wood"}) {
            assertEquals(Map.of("minecraft:" + log, 2), r("minecraft:oak_planks").consume(have("minecraft:" + log, 5), 2));
        }
        assertEquals(4, r("minecraft:oak_planks").count());
        assertFalse(r("minecraft:oak_planks").table());
        assertNotNull(r("minecraft:crimson_planks").consume(have("minecraft:crimson_stem", 1), 1));
        assertNotNull(r("minecraft:warped_planks").consume(have("minecraft:stripped_warped_hyphae", 1), 1));
        assertNotNull(r("minecraft:bamboo_planks").consume(have("minecraft:bamboo_block", 1), 1));
        assertNull(r("minecraft:oak_planks").consume(have("minecraft:birch_log", 9), 1));
    }

    @Test
    void planksTakeTheVariantCarriedMostThenTheSmallestId() {
        assertEquals(Map.of("minecraft:oak_wood", 1),
            r("minecraft:oak_planks").consume(have("minecraft:oak_log", 1, "minecraft:oak_wood", 3), 1));
        assertEquals(Map.of("minecraft:oak_log", 1),
            r("minecraft:oak_planks").consume(have("minecraft:oak_log", 2, "minecraft:oak_wood", 2), 1));
    }

    @Test
    void sticksUseAnyPlanksKindCarriedMost() {
        Recipes.Recipe stick = r("minecraft:stick");
        assertEquals(4, stick.count());
        assertEquals(Map.of("minecraft:birch_planks", 4),
            stick.consume(have("minecraft:oak_planks", 1, "minecraft:birch_planks", 5), 2));
        assertEquals(Map.of("minecraft:acacia_planks", 2),
            stick.consume(have("minecraft:oak_planks", 2, "minecraft:acacia_planks", 2), 1));
        assertNull(stick.consume(have("minecraft:oak_planks", 1), 1));
    }

    @Test
    void tablesChestsAndLadders() {
        assertEquals(Map.of("minecraft:oak_planks", 4), r("minecraft:crafting_table").consume(have("minecraft:oak_planks", 9), 1));
        assertFalse(r("minecraft:crafting_table").table());
        Recipes.Recipe chest = r("minecraft:chest");
        assertTrue(chest.table());
        assertEquals(Map.of("minecraft:oak_planks", 16), chest.consume(have("minecraft:oak_planks", 16), 2));
        assertNull(chest.consume(have("minecraft:oak_planks", 7), 1));
        Recipes.Recipe ladder = r("minecraft:ladder");
        assertEquals(3, ladder.count());
        assertTrue(ladder.table());
        assertEquals(Map.of("minecraft:stick", 7), ladder.consume(have("minecraft:stick", 7), 1));
    }

    @Test
    void torchesTakeCoalBeforeCharcoalWhenTied() {
        Recipes.Recipe torch = r("minecraft:torch");
        assertEquals(4, torch.count());
        assertFalse(torch.table());
        assertEquals(Map.of("minecraft:coal", 1, "minecraft:stick", 1),
            torch.consume(have("minecraft:coal", 1, "minecraft:charcoal", 1, "minecraft:stick", 2), 1));
        assertEquals(Map.of("minecraft:charcoal", 2, "minecraft:stick", 2),
            torch.consume(have("minecraft:charcoal", 3, "minecraft:coal", 1, "minecraft:stick", 2), 2));
        assertNull(torch.consume(have("minecraft:stick", 1), 1));
    }

    @Test
    void lanternCampfireFurnaceNuggetScaffolding() {
        assertEquals(Map.of("minecraft:iron_nugget", 8, "minecraft:torch", 1),
            r("minecraft:lantern").consume(have("minecraft:iron_nugget", 8, "minecraft:torch", 1), 1));
        assertTrue(r("minecraft:lantern").table());
        Recipes.Recipe camp = r("minecraft:campfire");
        assertTrue(camp.table());
        assertEquals(Map.of("minecraft:stick", 3, "minecraft:charcoal", 1, "minecraft:spruce_log", 3),
            camp.consume(have("minecraft:stick", 3, "minecraft:charcoal", 1, "minecraft:spruce_log", 3), 1));
        assertEquals(Map.of("minecraft:cobblestone", 8), r("minecraft:furnace").consume(have("minecraft:cobblestone", 8), 1));
        assertEquals(9, r("minecraft:iron_nugget").count());
        assertFalse(r("minecraft:iron_nugget").table());
        assertEquals(Map.of("minecraft:iron_ingot", 1), r("minecraft:iron_nugget").consume(have("minecraft:iron_ingot", 1), 1));
        Recipes.Recipe scaffold = r("minecraft:scaffolding");
        assertEquals(6, scaffold.count());
        assertEquals(Map.of("minecraft:bamboo", 6, "minecraft:string", 1),
            scaffold.consume(have("minecraft:bamboo", 6, "minecraft:string", 1), 1));
    }

    @Test
    void slabsAndStairsFromPlanksAndStone() {
        Recipes.Recipe slab = r("minecraft:oak_slab");
        assertEquals(6, slab.count());
        assertTrue(slab.table());
        assertEquals(Map.of("minecraft:oak_planks", 3), slab.consume(have("minecraft:oak_planks", 3), 1));
        assertEquals(Map.of("minecraft:stone", 3), r("minecraft:stone_slab").consume(have("minecraft:stone", 3), 1));
        assertEquals(Map.of("minecraft:stone_bricks", 3), r("minecraft:stone_brick_slab").consume(have("minecraft:stone_bricks", 3), 1));
        assertEquals(Map.of("minecraft:cobblestone", 3), r("minecraft:cobblestone_slab").consume(have("minecraft:cobblestone", 3), 1));
        Recipes.Recipe stairs = r("minecraft:birch_stairs");
        assertEquals(4, stairs.count());
        assertEquals(Map.of("minecraft:birch_planks", 12), stairs.consume(have("minecraft:birch_planks", 12), 2));
        assertEquals(Map.of("minecraft:stone_bricks", 6), r("minecraft:stone_brick_stairs").consume(have("minecraft:stone_bricks", 6), 1));
        assertNull(stairs.consume(have("minecraft:birch_planks", 5), 1));
    }
}
