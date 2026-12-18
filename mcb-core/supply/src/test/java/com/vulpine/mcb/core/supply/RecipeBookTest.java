package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Ingredient;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.item.RecipeTable;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecipeBookTest {
    private static final Set<Station> HANDS_AND_TABLE = EnumSet.of(Station.INVENTORY, Station.CRAFTING_TABLE);
    private final RecipeBook book = RecipeBook.vanilla();

    private static Map<String, Integer> m(Object... kv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put("minecraft:" + kv[i], (Integer) kv[i + 1]);
        return out;
    }

    private static List<String> ids(CraftPlan p) {
        return p.steps().stream().map(s -> s.recipe().id() + " x" + s.times()).toList();
    }

    @Test
    void lanternFromNuggetsAndTorches() {
        CraftPlan p = book.plan(m("lantern", 2), m("iron_nugget", 16, "torch", 2), HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertEquals(List.of("minecraft:lantern x2"), ids(p));
        assertEquals(m("iron_nugget", 16, "torch", 2), p.inputs());
        assertEquals(Set.of(Station.CRAFTING_TABLE), p.stations());
        assertEquals(m("iron_nugget", 16, "torch", 2), p.steps().getFirst().uses());
    }

    @Test
    void lanternChainRunsInputsFirst() {
        CraftPlan p = book.plan(m("lantern", 1), m("iron_ingot", 1, "coal", 1, "oak_log", 1), HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertEquals(List.of("minecraft:iron_nugget x1", "minecraft:oak_planks x1", "minecraft:stick x1",
            "minecraft:torch x1", "minecraft:lantern x1"), ids(p));
        assertEquals(m("iron_ingot", 1, "oak_log", 1, "coal", 1), p.inputs());
        assertEquals(Set.of(Station.INVENTORY, Station.CRAFTING_TABLE), p.stations());
    }

    @Test
    void shortStockMakesWhatItCanAndListsTheRest() {
        CraftPlan p = book.plan(m("lantern", 3), m("iron_nugget", 17, "torch", 5), HANDS_AND_TABLE);
        assertFalse(p.complete());
        assertEquals(m("lantern", 1), p.missing());
        assertEquals(List.of("minecraft:lantern x2"), ids(p));
        assertEquals(m("iron_nugget", 16, "torch", 2), p.inputs());
    }

    @Test
    void smeltingIsPlannedOnlyWhenAFurnaceIsUsable() {
        Map<String, Integer> have = m("raw_iron", 1, "torch", 1);
        assertEquals(m("lantern", 1), book.plan(m("lantern", 1), have, HANDS_AND_TABLE).missing());
        CraftPlan withFurnace = book.plan(m("lantern", 1), have, EnumSet.allOf(Station.class));
        assertTrue(withFurnace.complete());
        assertEquals("minecraft:iron_ingot_from_smelting_raw_iron", withFurnace.steps().getFirst().recipe().id());
    }

    @Test
    void theKitSmeltsWhatBuildsPlaceAndCraftsTheFurnace() {
        Map<String, String> smelted = Map.of("stone", "minecraft:stone", "glass", "minecraft:glass",
            "brick", "minecraft:brick", "smooth_stone", "minecraft:smooth_stone",
            "gold_ingot", "minecraft:gold_ingot_from_smelting_raw_gold",
            "copper_ingot", "minecraft:copper_ingot_from_smelting_raw_copper", "charcoal", "minecraft:charcoal");
        smelted.forEach((item, id) -> {
            Recipe r = book.producing("minecraft:" + item).stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
            assertEquals(Station.FURNACE, r.station(), id);
            assertTrue(r.cookTicks() > 0, id);
            assertEquals(RecipeTable.vanilla().get(id).inputItems(), r.inputItems(), id);
        });
        Recipe furnace = book.producing("minecraft:furnace").getFirst();
        assertEquals(Station.CRAFTING_TABLE, furnace.station());
        assertTrue(furnace.inputs().getFirst().options().contains("minecraft:cobblestone"));
        assertEquals(8, furnace.inputs().getFirst().count());
    }

    @Test
    void aFurnaceIsCraftedFromCobblestoneAndSmeltingChainsThroughIt() {
        CraftPlan furnace = book.plan(m("furnace", 1), m("cobblestone", 8), HANDS_AND_TABLE);
        assertTrue(furnace.complete());
        assertEquals(m("cobblestone", 8), furnace.inputs());
        Set<Station> all = EnumSet.of(Station.INVENTORY, Station.CRAFTING_TABLE, Station.FURNACE);
        assertEquals(m("smooth_stone", 2), book.plan(m("smooth_stone", 2), m("cobblestone", 2), HANDS_AND_TABLE).missing());
        CraftPlan smooth = book.plan(m("smooth_stone", 2), m("cobblestone", 2), all);
        assertTrue(smooth.complete());
        assertEquals(List.of("minecraft:stone x2", "minecraft:smooth_stone x2"), ids(smooth));
        assertEquals(List.of("minecraft:charcoal x3"), ids(book.plan(m("charcoal", 3), m("oak_log", 3), all)));
    }

    @Test
    void campfireTakesPlainLogsBeforeStrippedOnes() {
        CraftPlan p = book.plan(m("campfire", 1), m("stick", 3, "coal", 1, "oak_log", 1, "stripped_oak_log", 5),
            HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertEquals(m("stick", 3, "coal", 1, "oak_log", 1, "stripped_oak_log", 2), p.steps().getFirst().uses());
    }

    @Test
    void everyRecipeIsTheSharedTablesOwnWithItsOptionsInOrderOfPreference() {
        for (String item : List.of("lantern", "campfire", "torch", "stick", "crafting_table", "iron_nugget", "coal",
            "oak_planks", "cherry_planks", "bamboo_planks", "warped_planks", "iron_ingot")) {
            List<Recipe> recipes = book.producing("minecraft:" + item);
            assertFalse(recipes.isEmpty(), item);
            for (Recipe r : recipes) {
                Recipe game = RecipeTable.vanilla().get(r.id());
                assertEquals(game.output(), r.output());
                assertEquals(game.count(), r.count());
                assertEquals(game.station(), r.station());
                assertEquals(game.cookTicks(), r.cookTicks());
                assertEquals(game.inputItems(), r.inputItems(), r.id());
            }
        }
        assertEquals(List.of("minecraft:oak_log"),
            book.producing("minecraft:oak_planks").getFirst().inputs().getFirst().options().subList(0, 1));
    }

    @Test
    void theWoodsAPlainBuildNeverHeldAreCraftableToo() {
        CraftPlan p = book.plan(m("cherry_planks", 4), m("cherry_log", 1, "stripped_cherry_log", 1), HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertEquals(m("cherry_log", 1), p.inputs());
    }

    @Test
    void leftoverOutputFeedsLaterBatches() {
        CraftPlan p = book.plan(m("torch", 8), m("coal", 2, "oak_planks", 2), HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertEquals(List.of("minecraft:stick x1", "minecraft:torch x2"), ids(p));
        assertEquals(m("coal", 2, "oak_planks", 2), p.inputs());
    }

    @Test
    void coalBlockUnpacks() {
        CraftPlan p = book.plan(m("torch", 4), m("coal_block", 1, "stick", 1), HANDS_AND_TABLE);
        assertEquals(List.of("minecraft:coal x1", "minecraft:torch x1"), ids(p));
    }

    @Test
    void stockOnHandIsTakenBeforeCrafting() {
        CraftPlan p = book.plan(m("torch", 3, "stick", 0), m("torch", 3), HANDS_AND_TABLE);
        assertTrue(p.complete());
        assertTrue(p.steps().isEmpty());
        assertEquals(m("torch", 3), p.inputs());
    }

    @Test
    void unknownItemsAndCyclesAreMissing() {
        assertEquals(m("diamond", 2), book.plan(m("diamond", 2), Map.of(), HANDS_AND_TABLE).missing());
        RecipeBook loop = new RecipeBook()
            .add(new Recipe("a", List.of(Ingredient.of("b", 1)), "a", 1, Station.INVENTORY))
            .add(new Recipe("b", List.of(Ingredient.of("a", 1)), "b", 1, Station.INVENTORY));
        assertEquals(Map.of("a", 1), loop.plan(Map.of("a", 1), Map.of(), HANDS_AND_TABLE).missing());
        assertTrue(loop.producing("zzz").isEmpty());
    }

    @Test
    void recipeAndIngredientRejectNonsense() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> new Ingredient(List.of(), 1));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> new Recipe("x", List.of(), "x", 1, Station.INVENTORY));
        assertEquals(Set.of("minecraft:coal", "minecraft:charcoal", "minecraft:stick"),
            book.producing("minecraft:torch").getFirst().inputItems());
        assertEquals(ItemIds.CRAFTING_TABLE, Station.CRAFTING_TABLE.block());
        assertEquals(null, Station.INVENTORY.block());
        assertEquals(ItemIds.FURNACE, Station.FURNACE.block());
    }
}
