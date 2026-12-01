package com.vulpine.mcb.core.gather;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** What a plan still lacks, tier by tier: the wants, then what makes what is short, never both at once. */
class PlanStockTest {
    private static final String LOG = "minecraft:oak_log", PLANKS = "minecraft:oak_planks", STICK = "minecraft:stick",
        TABLE = "minecraft:crafting_table", PICKAXE = "minecraft:wooden_pickaxe", STONE_PICK = "minecraft:stone_pickaxe",
        COBBLE = "minecraft:cobblestone", RAW_IRON = "minecraft:raw_iron", INGOT = "minecraft:iron_ingot",
        COAL = "minecraft:coal", FURNACE = "minecraft:furnace";

    private static GatherStep gather(String item, int n) {
        return new GatherStep.Gather(item, n, null, null, item, n, 0, n, List.of());
    }

    private static GatherStep craft(String item, int times, int made, String station, Map<String, Integer> used) {
        return GatherStep.Craft.of("r_" + item, times, station, item, used, made);
    }

    /** Logs to planks to sticks, a table and a pickaxe: every tier of a small crafting tree. */
    private static final List<GatherStep> PICKAXE_PLAN = List.of(
        gather(LOG, 3),
        craft(PLANKS, 3, 12, "inventory", Map.of(LOG, 3)),
        craft(STICK, 1, 4, "inventory", Map.of(PLANKS, 2)),
        craft(TABLE, 1, 1, "inventory", Map.of(PLANKS, 4)),
        new GatherStep.PlaceStation("crafting_table"),
        craft(PICKAXE, 1, 1, "crafting_table", Map.of(PLANKS, 3, STICK, 2)));

    @Test
    void theWantComesFirstAndWhatMakesItOnlyAfter() {
        var plan = List.of(gather(LOG, 2), craft(PLANKS, 2, 8, "inventory", Map.of(LOG, 2)));
        assertEquals(List.of(Map.of(PLANKS, 8), Map.of(LOG, 2)), PlanStock.missing(Map.of(PLANKS, 8), plan, Map.of()));
    }

    @Test
    void whatIsHeldIsNotMissing() {
        var plan = List.of(gather(LOG, 2), craft(PLANKS, 2, 8, "inventory", Map.of(LOG, 2)));
        assertEquals(List.of(Map.of(PLANKS, 5), Map.of(LOG, 2)), PlanStock.missing(Map.of(PLANKS, 8), plan, Map.of(PLANKS, 3)));
        assertEquals(List.of(), PlanStock.missing(Map.of(PLANKS, 8), List.of(), Map.of(PLANKS, 8)));
    }

    @Test
    void eachTierIsWhatTheTierAboveLacksAndOnlyThat() {
        assertEquals(List.of(
            Map.of(PICKAXE, 1),
            Map.of(PLANKS, 3, STICK, 2, TABLE, 1),
            Map.of(LOG, 1, PLANKS, 6),
            Map.of(LOG, 2)), PlanStock.missing(Map.of(PICKAXE, 1), PICKAXE_PLAN, Map.of()));
    }

    @Test
    void heldGoodsCoverTheTiersNearestTheWantFirst() {
        // Sticks held: the pickaxe needs no planks for sticks; held planks go to the pickaxe itself.
        assertEquals(List.of(
            Map.of(PICKAXE, 1),
            Map.of(TABLE, 1),
            Map.of(PLANKS, 4),
            Map.of(LOG, 1)), PlanStock.missing(Map.of(PICKAXE, 1), PICKAXE_PLAN, Map.of(STICK, 2, PLANKS, 3)));
    }

    @Test
    void aToolIsLackedOnlyBelowWhatItGathers() {
        var plan = List.of(new GatherStep.Equip(STONE_PICK), gather(COBBLE, 3));
        assertEquals(List.of(Map.of(COBBLE, 3), Map.of(STONE_PICK, 1)), PlanStock.missing(Map.of(COBBLE, 3), plan, Map.of()));
        assertEquals(List.of(Map.of(COBBLE, 3)), PlanStock.missing(Map.of(COBBLE, 3), plan, Map.of(STONE_PICK, 1)));
    }

    @Test
    void oneToolAndOneStationServeEveryStepThatNeedsThem() {
        var plan = List.of(
            new GatherStep.Equip(STONE_PICK), gather(RAW_IRON, 2),
            new GatherStep.Equip(STONE_PICK), gather(COAL, 1),
            new GatherStep.PlaceStation("furnace"),
            new GatherStep.Smelt("r_ingot", 2, COAL, 1, "furnace", INGOT, RAW_IRON, 2));
        assertEquals(List.of(
            Map.of(INGOT, 2),
            Map.of(RAW_IRON, 2, COAL, 1, FURNACE, 1),
            Map.of(STONE_PICK, 1)), PlanStock.missing(Map.of(INGOT, 2), plan, Map.of()));
    }

    @Test
    void groupsNameNoItemAChestHolds() {
        assertEquals(List.of(Map.of(PLANKS, 2)), PlanStock.missing(Map.of("#logs", 4, PLANKS, 2), List.of(), Map.of()));
    }

    @Test
    void theLoadIsEveryTierTheStockCanSpareInOrder() {
        var plan = List.of(gather(LOG, 2), craft(PLANKS, 2, 8, "inventory", Map.of(LOG, 2)));
        // 4 planks short after the stock's 4, which 1 log of the stock makes.
        assertEquals(Map.of(PLANKS, 4, LOG, 1), PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(), Map.of(PLANKS, 4, LOG, 16)));
        assertEquals(List.of(PLANKS, LOG), List.copyOf(PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(),
            Map.of(LOG, 16, PLANKS, 4)).keySet()));
    }

    @Test
    void theLoadTakesNoTierWhoseWantTheStockCovers() {
        var plan = List.of(gather(LOG, 2), craft(PLANKS, 2, 8, "inventory", Map.of(LOG, 2)));
        assertEquals(Map.of(PLANKS, 8), PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(), Map.of(PLANKS, 16, LOG, 16)));
        assertEquals(Map.of(LOG, 2), PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(), Map.of(LOG, 16)));
        assertEquals(Map.of(), PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(), Map.of(COBBLE, 5)));
        assertEquals(Map.of(), PlanStock.load(Map.of(PLANKS, 8), plan, Map.of(PLANKS, 8), Map.of(PLANKS, 16)));
    }

    @Test
    void theLoadGoesDownEveryTierAChestHoldsSomeOf() {
        // Pickaxe: none held. The stock has the sticks and planks for it but only logs for the table's planks.
        assertEquals(Map.of(STICK, 2, PLANKS, 3, LOG, 1), PlanStock.load(Map.of(PICKAXE, 1), PICKAXE_PLAN, Map.of(),
            Map.of(STICK, 2, PLANKS, 3, LOG, 5)));
    }

    @Test
    void everyItemThePlanTouchesIsKept() {
        assertEquals(Set.of(PICKAXE, PLANKS, STICK, TABLE, LOG), PlanStock.items(Map.of(PICKAXE, 1), PICKAXE_PLAN));
    }
}
