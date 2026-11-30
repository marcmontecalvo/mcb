package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.Recipe.Ingredient;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The game's own item, block and recipe data, as every unit reads it. */
class GamePackTest {
    private static final GamePack PACK = GamePack.vanilla();
    private static final ItemFacts ITEMS = PACK.items();
    private static final RecipeTable RECIPES = PACK.recipes();
    private static final BlockFacts BLOCKS = PACK.blocks();

    @Test
    void thePackIsLoadedOnce() {
        assertSame(PACK, GamePack.vanilla());
    }

    @Test
    void stackSizes() {
        assertEquals(64, ITEMS.stackSize("minecraft:dirt"));
        for (String one : List.of("iron_pickaxe", "shulker_box", "red_shulker_box", "oak_boat", "potion", "cake", "white_bed",
            "water_bucket", "mushroom_stew", "shears")) {
            assertEquals(1, ITEMS.stackSize("minecraft:" + one), one);
        }
        for (String sixteen : List.of("ender_pearl", "oak_sign", "bucket", "egg", "white_banner", "honey_bottle", "armor_stand")) {
            assertEquals(16, ITEMS.stackSize("minecraft:" + sixteen), sixteen);
        }
        assertEquals(64, ITEMS.stackSize("mod:unknown"));
    }

    @Test
    void slotsPackFullStacks() {
        assertEquals(4, ITEMS.slots(Map.of("minecraft:dirt", 65, "minecraft:iron_pickaxe", 2, "minecraft:stone", 0)));
    }

    @Test
    void foodsAreItemsWithNutrition() {
        assertEquals(5, ITEMS.nutrition("minecraft:bread"));
        assertEquals(8, ITEMS.nutrition("minecraft:cooked_beef"));
        assertEquals(0, ITEMS.nutrition("minecraft:dirt"));
        assertTrue(ITEMS.isFood("minecraft:apple"));
        assertFalse(ITEMS.isFood("minecraft:stone"));
        assertTrue(ITEMS.foods().contains("minecraft:sweet_berries"));
        for (String food : ITEMS.foods()) assertTrue(((ItemTable) ITEMS).known(food), food);
    }

    @Test
    void toolsFuelAndDurability() {
        assertEquals(new ItemFacts.Tool("pickaxe", "iron", 6.0), ITEMS.tool("minecraft:iron_pickaxe"));
        assertEquals("shears", ITEMS.tool("minecraft:shears").kind());
        assertNull(ITEMS.tool("minecraft:stick"));
        assertEquals(250, ITEMS.durability("minecraft:iron_pickaxe"));
        assertEquals(0, ITEMS.durability("minecraft:dirt"));
        assertEquals(1600, ITEMS.fuelTicks("minecraft:coal"));
        assertEquals(0, ITEMS.fuelTicks("minecraft:stone"));
    }

    @Test
    void fixedItemTables() {
        ItemFacts facts = ItemFacts.of(Map.of("a:one", 1), Map.of("a:bread", 5));
        assertEquals(1, facts.stackSize("a:one"));
        assertEquals(64, facts.stackSize("a:other"));
        assertEquals(Set.of("a:bread"), facts.foods());
        assertNull(facts.tool("a:one"));
        assertEquals(0, facts.fuelTicks("a:one"));
        assertEquals(0, facts.durability("a:one"));
    }

    @Test
    void recipesByIdAndByOutput() {
        Recipe lantern = RECIPES.get("minecraft:lantern");
        assertEquals(List.of(Ingredient.of("minecraft:iron_nugget", 8), Ingredient.of("minecraft:torch", 1)), lantern.inputs());
        assertEquals(1, lantern.count());
        assertEquals(Station.CRAFTING_TABLE, lantern.station());
        assertEquals(List.of(lantern), RECIPES.producing("minecraft:lantern"));
        assertNull(RECIPES.get("minecraft:no_such_recipe"));
        assertEquals(List.of(), RECIPES.producing("minecraft:bedrock"));
        assertEquals(Station.INVENTORY, RECIPES.get("minecraft:torch").station());
        assertEquals(4, RECIPES.get("minecraft:torch").count());
    }

    @Test
    void smeltingRecipesSayHowLongTheyCook() {
        Recipe iron = RECIPES.get("minecraft:iron_ingot_from_smelting_raw_iron");
        assertEquals(Station.FURNACE, iron.station());
        assertEquals(200, iron.cookTicks());
        assertEquals(0, RECIPES.get("minecraft:torch").cookTicks());
        assertEquals(iron, RECIPES.smelting("minecraft:raw_iron"));
        assertNull(RECIPES.smelting("minecraft:dirt"));
        Recipe blasted = RECIPES.smelting(Recipe.Station.BLAST_FURNACE, "minecraft:raw_iron");
        assertEquals("minecraft:iron_ingot", blasted.output());
        assertEquals(200, blasted.cookTicks(), "the recipe's time; the blast furnace itself runs twice as fast");
        assertEquals(2, Station.BLAST_FURNACE.cookSpeed());
        assertEquals(2, Station.SMOKER.cookSpeed());
        assertEquals(1, Station.FURNACE.cookSpeed());
        assertNull(RECIPES.smelting(Recipe.Station.SMOKER, "minecraft:raw_iron"));
        assertEquals("minecraft:cooked_beef", RECIPES.smelting(Recipe.Station.SMOKER, "minecraft:beef").output());
        assertEquals("minecraft:charcoal", RECIPES.smelting("minecraft:oak_log").output());
    }

    @Test
    void tagsAreTheirItemsWithProcessedFormsLast() {
        assertEquals(List.of("minecraft:oak_log", "minecraft:oak_wood", "minecraft:stripped_oak_log", "minecraft:stripped_oak_wood"),
            RECIPES.get("minecraft:oak_planks").inputs().getFirst().options());
        List<String> logs = RECIPES.get("minecraft:campfire").inputs().getLast().options();
        int lastPlain = -1, firstStripped = Integer.MAX_VALUE;
        for (int i = 0; i < logs.size(); i++) {
            if (logs.get(i).startsWith("minecraft:stripped_")) firstStripped = Math.min(firstStripped, i);
            else lastPlain = i;
        }
        assertTrue(lastPlain < firstStripped, "plain logs before stripped ones: " + logs);
        // a list the game wrote in order keeps its order: coal before charcoal
        assertEquals(List.of("minecraft:coal", "minecraft:charcoal"), RECIPES.get("minecraft:torch").inputs().getFirst().options());
    }

    @Test
    void everyRecipeIsOneABodyCanMake() {
        assertTrue(RECIPES.all().size() > 1200, "only " + RECIPES.all().size());
        assertTrue(RECIPES.all().stream().allMatch(r -> !r.inputs().isEmpty() && r.count() > 0));
        assertNull(RECIPES.get("minecraft:tipped_arrow"), "a special recipe has no fixed inputs");
    }

    @Test
    void stationsNameTheirBlock() {
        assertNull(Station.INVENTORY.block());
        assertEquals(ItemIds.CRAFTING_TABLE, Station.CRAFTING_TABLE.block());
        assertEquals(ItemIds.FURNACE, Station.FURNACE.block());
        assertEquals("minecraft:blast_furnace", Station.BLAST_FURNACE.block());
    }

    @Test
    void blockFacts() {
        assertEquals("minecraft:torch", BLOCKS.of("minecraft:wall_torch").item());
        assertEquals("minecraft:redstone", BLOCKS.of("minecraft:redstone_wire").item());
        assertNull(BLOCKS.of("minecraft:potted_fern").item());
        assertTrue(BLOCKS.of("minecraft:sand").gravity());
        assertEquals("below", BLOCKS.of("minecraft:oak_door").needsSupport());
        assertTrue(BLOCKS.of("minecraft:stone").needsTool());
        assertEquals(Set.of("pickaxe"), BLOCKS.of("minecraft:stone").mineable());
        assertFalse(BLOCKS.of("minecraft:dirt").needsTool());
        assertFalse(BLOCKS.has("minecraft:no_such_block"));
        assertEquals(BlockFacts.NONE, BLOCKS.of("minecraft:no_such_block"));
    }

    @Test
    void aPackFolderReadsTheSame(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("items.json"), """
            {"schema":1,"items":{"a:ore":{"stack":64},"a:ingot":{"stack":16,"fuel_ticks":100}}}""");
        Files.writeString(dir.resolve("tags.json"), """
            {"schema":1,"items":{"#a:ores":["a:ore","a:rich_ore"]},"blocks":{}}""");
        Files.writeString(dir.resolve("recipes.json"), """
            {"schema":1,"recipes":[
              {"id":"a:smelt","type":"minecraft:smelting","station":"furnace","cook_ticks":50,
               "ingredients":[{"options":["#a:ores"],"count":1}],"result":{"item":"a:ingot","count":1}},
              {"id":"a:special","type":"minecraft:crafting_special_x"}]}""");
        Files.writeString(dir.resolve("blocks.json"), """
            {"schema":1,"blocks":{"a:ore":{"item":"a:ore","needs_correct_tool":true,"mineable":["pickaxe"]}}}""");
        GamePack pack = GamePack.fromDir(dir);
        assertEquals(16, pack.items().stackSize("a:ingot"));
        assertEquals(List.of("a:ore", "a:rich_ore"), pack.recipes().get("a:smelt").inputs().getFirst().options());
        assertEquals(1, pack.recipes().all().size());
        assertEquals("a:ore", pack.blocks().of("a:ore").item());
        assertThrows(UncheckedIOException.class, () -> GamePack.fromDir(dir.resolve("missing")));
    }

    @Test
    void aTagThePackDoesNotDefineIsABrokenPack(@TempDir Path dir) {
        assertThrows(IllegalArgumentException.class, () -> GamePack.of("{\"items\":{}}", "{\"items\":{}}", """
            {"recipes":[{"id":"a:x","type":"t","station":"inventory","ingredients":[{"options":["#a:none"],"count":1}],
              "result":{"item":"a:y","count":1}}]}""", "{\"blocks\":{}}"));
    }
}
