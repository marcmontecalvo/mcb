package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.PLANKS;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.supply.SmeltPlan.Load;
import com.vulpine.mcb.core.supply.SmeltPlan.Order;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What to smelt for what a build still places, in how many furnaces, burning what. */
class SmeltPlanTest {
    static final String RAW_IRON = "minecraft:raw_iron";
    static final String INGOT = "minecraft:iron_ingot";
    static final String COAL = "minecraft:coal";
    static final String COAL_BLOCK = "minecraft:coal_block";
    static final String CHARCOAL = "minecraft:charcoal";
    static final String BLAZE_ROD = "minecraft:blaze_rod";
    static final String LOG = "minecraft:oak_log";
    static final String COBBLE = "minecraft:cobblestone";
    static final String STONE = "minecraft:stone";
    static final String SMOOTH = "minecraft:smooth_stone";
    static final String FURNACE = "minecraft:furnace";
    static final String LANTERN = "minecraft:lantern";
    static final String TORCH = "minecraft:torch";
    static final String NUGGET = "minecraft:iron_nugget";
    static final String IRON_RECIPE = "minecraft:iron_ingot_from_smelting_raw_iron";
    static final Cell F1 = new Cell(4, 64, 6);
    static final Cell F2 = new Cell(4, 64, 8);
    static final Cell F3 = new Cell(4, 64, 10);
    static final Cell F4 = new Cell(4, 64, 12);
    static final Cell TABLE = new Cell(6, 64, 6);

    private Rig rig;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        rig.body("a");
    }

    private Optional<Order> plan(Map<String, Integer> unbuilt) {
        return SmeltPlan.plan(rig.ledger, "a", unbuilt, 0);
    }

    private void table() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
    }

    // ---- how much, where ----

    @Test
    void twentyTwoRawIronGoToTwoFurnacesElevenEach() {
        rig.furnaces(F1, F2, F3);
        rig.known(NEAR, RAW_IRON, 22, COAL, 10);

        Order o = plan(map(INGOT, 22)).orElseThrow();

        assertEquals(IRON_RECIPE, o.recipe().id());
        assertEquals(RAW_IRON, o.ingredient());
        assertEquals(INGOT, o.result());
        assertEquals(COAL, o.fuel());
        assertEquals(List.of(new Load(11, 2), new Load(11, 2)), o.loads());
        assertEquals(22, o.count());
        assertEquals(4, o.fuelCount());
        assertEquals(0, o.place());
    }

    @Test
    void aFewItemsTakeOneFurnaceAndNeverMoreThanThreeAreUsed() {
        rig.furnaces(F1, F2, F3, F4);
        rig.known(NEAR, RAW_IRON, 7, COAL, 10);
        assertEquals(List.of(new Load(7, 1)), plan(map(INGOT, 7)).orElseThrow().loads());

        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1, F2, F3, F4);
        rig.known(NEAR, RAW_IRON, 64, COAL, 20);
        assertEquals(List.of(new Load(22, 3), new Load(21, 3), new Load(21, 3)), plan(map(INGOT, 64)).orElseThrow().loads());
    }

    @Test
    void aFurnaceTakesAtMostOneStack() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 100, COAL, 20);

        assertEquals(List.of(new Load(64, 8)), plan(map(INGOT, 100)).orElseThrow().loads());
    }

    @Test
    void onlyWhatTheBuildIsShortIsSmelted() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 20, COAL, 10, INGOT, 3);

        assertEquals(5, plan(map(INGOT, 8)).orElseThrow().count());
    }

    // ---- fuel ----

    private String fuelOf(Object... stock) {
        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1);
        Object[] all = new Object[stock.length + 2];
        all[0] = RAW_IRON;
        all[1] = 8;
        System.arraycopy(stock, 0, all, 2, stock.length);
        rig.known(NEAR, all);
        return plan(map(INGOT, 8)).map(Order::fuel).orElse(null);
    }

    @Test
    void fuelGoesCoalBlockCoalCharcoalBlazeRodPlanksThenLogs() {
        assertEquals(COAL_BLOCK, fuelOf(LOG, 9, PLANKS, 9, BLAZE_ROD, 9, CHARCOAL, 9, COAL, 9, COAL_BLOCK, 9));
        assertEquals(COAL, fuelOf(LOG, 9, PLANKS, 9, BLAZE_ROD, 9, CHARCOAL, 9, COAL, 9));
        assertEquals(CHARCOAL, fuelOf(LOG, 9, PLANKS, 9, BLAZE_ROD, 9, CHARCOAL, 9));
        assertEquals(BLAZE_ROD, fuelOf(LOG, 9, PLANKS, 9, BLAZE_ROD, 9));
        assertEquals(PLANKS, fuelOf(LOG, 9, PLANKS, 9));
        assertEquals(LOG, fuelOf(LOG, 9));
        assertEquals(null, fuelOf());
    }

    @Test
    void fuelIsSizedFromItsBurnTicksAndALesserFuelIsTakenWhenTheBetterOneIsShort() {
        fuelOf(PLANKS, 9);
        assertEquals(List.of(new Load(8, 6)), plan(map(INGOT, 8)).orElseThrow().loads(), "1600 ticks of cooking, 300 a plank");

        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1, F2);
        rig.known(NEAR, RAW_IRON, 22, COAL_BLOCK, 1, COAL, 4);
        Order o = plan(map(INGOT, 22)).orElseThrow();
        assertEquals(COAL, o.fuel(), "one block cannot fuel two furnaces");
        assertEquals(List.of(new Load(11, 2), new Load(11, 2)), o.loads());
    }

    @Test
    void tooLittleFuelSmeltsWhatItCovers() {
        rig.furnaces(F1, F2);
        rig.known(NEAR, RAW_IRON, 22, COAL, 1);

        assertEquals(List.of(new Load(8, 1)), plan(map(INGOT, 22)).orElseThrow().loads());
    }

    @Test
    void theIngredientIsNotBurntBeyondWhatIsSpare() {
        rig.furnaces(F1);
        rig.known(NEAR, LOG, 8);

        Order o = plan(map(CHARCOAL, 8)).orElseThrow();

        assertEquals(LOG, o.ingredient());
        assertEquals(LOG, o.fuel());
        assertEquals(List.of(new Load(4, 3)), o.loads(), "4 logs to cook and 3 to burn of 8");
    }

    // ---- nothing to do ----

    @Test
    void nothingIsPlannedWhatStockCarriedItemsOrACookingBatchCover() {
        rig.furnaces(F1, F2);
        rig.known(NEAR, RAW_IRON, 30, COAL, 10, INGOT, 4);
        rig.body("b").give(INGOT, 3);
        assertTrue(plan(map(INGOT, 7)).isEmpty(), "4 stored and 3 carried by another body of the job");

        var recipe = RecipeTable.vanilla().get(IRON_RECIPE);
        var batch = rig.ledger.furnaces().open(F1, recipe, COAL, "a", 0);
        batch.count = 5;
        batch.readyTick = 1000;
        assertEquals(3, plan(map(INGOT, 15)).orElseThrow().count(), "5 cooking");
    }

    @Test
    void nothingIsSmeltedThatCraftingCanMake() {
        rig.furnaces(F1);
        table();
        rig.known(NEAR, NUGGET, 8, TORCH, 1, RAW_IRON, 4, COAL, 2);
        assertTrue(plan(map(LANTERN, 1)).isEmpty());

        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1);
        table();
        rig.known(NEAR, TORCH, 1, RAW_IRON, 4, COAL, 2);
        Order o = plan(map(LANTERN, 1)).orElseThrow();
        assertEquals(IRON_RECIPE, o.recipe().id());
        assertEquals(List.of(new Load(1, 1)), o.loads());
    }

    @Test
    void whatTheBuildPlacesIsNeverSmelted() {
        rig.furnaces(F1);
        rig.ledger.setNeed(map(COBBLE, 20, STONE, 5));
        rig.known(NEAR, COBBLE, 20, COAL, 2);
        assertTrue(plan(map(COBBLE, 20, STONE, 5)).isEmpty());

        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1);
        rig.ledger.setNeed(map(COBBLE, 20, STONE, 5));
        rig.known(NEAR, COBBLE, 25, COAL, 2);
        Order o = plan(map(STONE, 5)).orElseThrow();
        assertEquals("minecraft:stone", o.recipe().id());
        assertEquals(COBBLE, o.ingredient());
        assertEquals(5, o.count());
    }

    @Test
    void withoutAFurnaceStandingInStockOrMadeFromSpareCobblestoneNothingIsPlanned() {
        rig.known(NEAR, RAW_IRON, 8, COAL, 1);
        assertTrue(plan(map(INGOT, 8)).isEmpty());

        rig = new Rig();
        rig.body("a");
        rig.known(NEAR, RAW_IRON, 8, COAL, 1, COBBLE, 16);
        assertTrue(plan(map(INGOT, 8)).isEmpty(), "no table to make it at, no planks for one");
    }

    @Test
    void aFurnaceInStockOrEightSpareCobblestoneIsOneToPlace() {
        rig.known(NEAR, RAW_IRON, 22, COAL, 4, FURNACE, 1);
        Order one = plan(map(INGOT, 22)).orElseThrow();
        assertEquals(List.of(new Load(22, 3)), one.loads());
        assertEquals(1, one.place());

        rig = new Rig();
        rig.body("a");
        table();
        rig.known(NEAR, RAW_IRON, 22, COAL, 4, COBBLE, 16);
        Order two = plan(map(INGOT, 22)).orElseThrow();
        assertEquals(List.of(new Load(11, 2), new Load(11, 2)), two.loads());
        assertEquals(2, two.place());

        rig = new Rig();
        rig.body("a");
        rig.furnaces(F1);
        table();
        rig.known(NEAR, RAW_IRON, 22, COAL, 4, COBBLE, 15);
        Order mixed = plan(map(INGOT, 22)).orElseThrow();
        assertEquals(2, mixed.loads().size());
        assertEquals(1, mixed.place(), "one standing, one from 8 of the cobblestone");
    }

    @Test
    void aFurnaceHoldingOthersWorkIsNotCounted() {
        rig.furnaces(F1, F2);
        rig.ledger.furnaces().occupied(F2, 0);
        rig.known(NEAR, RAW_IRON, 22, COAL, 4);

        assertEquals(1, plan(map(INGOT, 22)).orElseThrow().loads().size());
    }

    @Test
    void aChainSmeltsOneStageAtATime() {
        rig.furnaces(F1, F2);
        rig.known(NEAR, COBBLE, 4, COAL, 2);
        Order first = plan(map(SMOOTH, 4)).orElseThrow();
        assertEquals("minecraft:stone", first.recipe().id());
        assertEquals(4, first.count());

        var batch = rig.ledger.furnaces().open(F1, first.recipe(), COAL, "a", 0);
        batch.count = 4;
        batch.readyTick = 800;
        rig.known(NEAR, COAL, 2);
        assertTrue(plan(map(SMOOTH, 4)).isEmpty(), "the stone is cooking: nothing to start");

        rig.ledger.furnaces().close(F1);
        rig.known(NEAR, STONE, 4, COAL, 2);
        Order second = plan(map(SMOOTH, 4)).orElseThrow();
        assertEquals("minecraft:smooth_stone", second.recipe().id());
        assertEquals(STONE, second.ingredient());
    }

    // ---- what pond filler must leave alone ----

    @Test
    void smeltingForAShortItemReservesTheCobblestoneOfTheFurnacesItWillNeed() {
        rig.known(NEAR, RAW_IRON, 8, COBBLE, 30);

        Map<String, Integer> reserve = SmeltPlan.craftingReserve(rig.ledger, map(INGOT, 8), rig.ledger.stored());

        assertEquals(map(COBBLE, 24), reserve, "three furnaces of eight");
    }

    @Test
    void furnacesStandingOrSpareAreNotReservedAgain() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 8, COBBLE, 30, FURNACE, 1);

        assertEquals(map(COBBLE, 8), SmeltPlan.craftingReserve(rig.ledger, map(INGOT, 8), rig.ledger.stored()));

        rig.furnaces(F2, F3);
        assertTrue(SmeltPlan.craftingReserve(rig.ledger, map(INGOT, 8), rig.ledger.stored()).isEmpty());
    }

    @Test
    void aFurnaceTheJobPlacesIsNotSpare() {
        rig.known(NEAR, RAW_IRON, 8, COBBLE, 30, FURNACE, 1);
        rig.furnaces(F1, F2);

        assertEquals(map(COBBLE, 8),
            SmeltPlan.craftingReserve(rig.ledger, map(INGOT, 8, FURNACE, 1), rig.ledger.stored()));
    }

    @Test
    void nothingIsReservedWhenNothingNeedsSmeltingOrNothingIsShort() {
        rig.known(NEAR, COBBLE, 30, INGOT, 8, PLANKS, 8);

        assertTrue(SmeltPlan.craftingReserve(rig.ledger, map(INGOT, 8), rig.ledger.stored()).isEmpty(), "none short");
        assertTrue(SmeltPlan.craftingReserve(rig.ledger, map(PLANKS, 16), rig.ledger.stored()).isEmpty(),
            "planks need hands, not a furnace");
        assertTrue(SmeltPlan.craftingReserve(rig.ledger, Map.of(), rig.ledger.stored()).isEmpty());
    }

    @Test
    void smeltedStoneReservesTheCobblestoneItIsMadeFromBesidesTheFurnaces() {
        rig.furnaces(F1, F2, F3);
        rig.known(NEAR, COBBLE, 30);

        assertEquals(map(COBBLE, 5), SmeltPlan.craftingReserve(rig.ledger, map(STONE, 5), rig.ledger.stored()));
    }

    @Test
    void smoothStoneReservesTheStoneAndTheCobblestoneBehindIt() {
        rig.furnaces(F1, F2, F3);
        rig.known(NEAR, COBBLE, 30, STONE, 1);

        Map<String, Integer> reserve = SmeltPlan.craftingReserve(rig.ledger, map(SMOOTH, 4), rig.ledger.stored());

        assertEquals(map(STONE, 4, COBBLE, 3), reserve, "one stone is there already");
    }

    // ---- what feeds what ----

    @Test
    void anItemFeedsATargetDirectlyOrThroughTheChainBetween() {
        var recipes = rig.ledger.recipes();

        assertTrue(SmeltPlan.feeds(recipes, LANTERN, List.of(LANTERN)));
        assertTrue(SmeltPlan.feeds(recipes, NUGGET, List.of(LANTERN)));
        assertTrue(SmeltPlan.feeds(recipes, INGOT, List.of(LANTERN)), "ingot -> nugget -> lantern");
        assertTrue(SmeltPlan.feeds(recipes, RAW_IRON, List.of(LANTERN)), "raw iron -> ingot -> nugget -> lantern");
        assertFalse(SmeltPlan.feeds(recipes, COBBLE, List.of(LANTERN)));
        assertFalse(SmeltPlan.feeds(recipes, INGOT, List.of(PLANKS)));
        assertFalse(SmeltPlan.feeds(recipes, INGOT, List.of()));
    }

    @Test
    void aRecipeCycleDoesNotLoopTheSearch() {
        var recipes = rig.ledger.recipes();
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:a", List.of(
            com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:b", 1)), "minecraft:a", 1, Station.INVENTORY));
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:b", List.of(
            com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:a", 1)), "minecraft:b", 1, Station.INVENTORY));

        assertTrue(SmeltPlan.feeds(recipes, "minecraft:b", List.of("minecraft:a")));
        assertFalse(SmeltPlan.feeds(recipes, "minecraft:c", List.of("minecraft:a")));
    }

    @Test
    void indirectSmeltingItemReservesItsUnderlyingCobblestone() {
        rig.furnaces(F1, F2, F3);
        rig.book.add(RecipeTable.vanilla().get("minecraft:stone_bricks"));
        rig.known(NEAR, COBBLE, 30);

        Map<String, Integer> reserve = SmeltPlan.craftingReserve(rig.ledger, map("minecraft:stone_bricks", 4),
            rig.ledger.stored());

        assertTrue(reserve.getOrDefault(COBBLE, 0) >= 4, "stone_bricks <- stone <- cobblestone: " + reserve);
    }

    @Test
    void aDiamondRecipeGraphStillFindsShorterPathsAfterDeepBranches() {
        var recipes = rig.ledger.recipes();
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:d0a",
            List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:deep_root", 1)),
            "minecraft:deep_mid", 1, Station.INVENTORY));
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:d0b",
            List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:deep_mid", 1)),
            "minecraft:deep_shared", 1, Station.INVENTORY));
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:d1", List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:deep_shared", 1)), "minecraft:d2", 1, Station.INVENTORY));
        for (int i = 2; i < 7; i++) {
            recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:d" + i,
                List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:d" + i, 1)),
                "minecraft:d" + (i + 1), 1, Station.INVENTORY));
        }
        // deep_goal has two recipes: branch 1 reaches deep_shared at depth 7 (cannot reach deep_root at depth 9);
        // branch 2 reaches deep_shared at depth 1 and then deep_mid (2) -> deep_root (3).
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:goal_long",
            List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:d7", 1)), "minecraft:deep_goal", 1, Station.INVENTORY));
        recipes.add(new com.vulpine.mcb.core.item.Recipe("custom:goal_short",
            List.of(com.vulpine.mcb.core.item.Recipe.Ingredient.of("minecraft:deep_shared", 1)), "minecraft:deep_goal", 1, Station.INVENTORY));

        assertTrue(SmeltPlan.feeds(recipes, "minecraft:deep_root", List.of("minecraft:deep_goal")));
    }
}
