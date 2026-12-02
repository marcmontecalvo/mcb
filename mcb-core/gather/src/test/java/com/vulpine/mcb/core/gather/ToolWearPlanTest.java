package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The plan counts the uses the work needs against the uses the tools have. */
class ToolWearPlanTest {
    private static final GatherPlanner PLANNER = new GatherPlanner(GamePack.vanilla());
    private static final String COBBLE = "minecraft:cobblestone", STONE_PICK = "minecraft:stone_pickaxe",
        TABLE = "minecraft:crafting_table", LOG = "minecraft:oak_log";
    private static final int DURABILITY = 131;

    private static GatherPlanner.Plan plan(int want, Map<String, Integer> have, List<Integer> uses) {
        var inv = uses == null ? new Inventory(have, 30) : new Inventory(have, 30, Map.of(STONE_PICK, uses));
        return PLANNER.plan(Map.of(COBBLE, want), inv, GatherPlanner.Options.DEFAULT);
    }

    private static Map<String, Integer> kit(int cobble) {
        return Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20, COBBLE, cobble);
    }

    private static int crafted(GatherPlanner.Plan plan, String recipe) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Craft c && c.recipeId().equals(recipe))
            .mapToInt(s -> ((GatherStep.Craft) s).times()).sum();
    }

    private static int mined(GatherPlanner.Plan plan) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE))
            .mapToInt(s -> ((GatherStep.Gather) s).count()).sum();
    }

    @Test
    void workWithinTheHeldToolsUsesPlansNoNewTool() {
        var plan = plan(100, kit(3), null);
        assertEquals(0, crafted(plan, "minecraft:stone_pickaxe"), plan.toString());
    }

    @Test
    void workWithinTheUsesLeftPlansNoNewTool() {
        var plan = plan(60, kit(0), List.of(70));
        assertEquals(0, crafted(plan, "minecraft:stone_pickaxe"), plan.toString());
    }

    @Test
    void workBeyondTheHeldToolsUsesPlansTheToolsItNeeds() {
        for (int want : new int[] {140, 300, 400, 500}) {
            var plan = plan(want, kit(3), null);
            int tools = 1 + crafted(plan, "minecraft:stone_pickaxe");
            assertTrue(tools * DURABILITY >= mined(plan), want + ": " + tools + " pickaxes for " + mined(plan) + ": " + plan);
        }
    }

    @Test
    void aWornToolCountsOnlyItsUsesLeft() {
        var plan = plan(100, kit(0), List.of(11));
        int tools = crafted(plan, "minecraft:stone_pickaxe");
        assertTrue(11 + tools * DURABILITY >= mined(plan), plan.toString());
        assertTrue(tools >= 1, plan.toString());
    }

    /** Walks the plan with the cobble the body holds; the cobble each craft takes must be there when it comes. */
    private static void assertCraftsHaveTheirCobble(GatherPlanner.Plan plan, int held, int wanted) {
        int cobble = held;
        for (var step : plan.steps()) {
            if (step instanceof GatherStep.Gather g && g.item().equals(COBBLE)) cobble += g.itemCount();
            if (step instanceof GatherStep.Craft c) {
                for (var in : c.ingredients()) if (in.get(0).equals(COBBLE)) cobble -= (Integer) in.get(1);
                assertTrue(cobble >= 0, "craft " + c.recipeId() + " before its cobble is mined: " + plan);
            }
        }
        assertTrue(cobble >= wanted, "ends with " + cobble + " cobble of " + wanted + ": " + plan);
    }

    @Test
    void aToolWhoseWearIsUnknownIsPlannedAsNewAndItsReplacementsAreCountedIn() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 8);
        var plan = PLANNER.plan(Map.of(COBBLE, 300), new Inventory(have, 30), GatherPlanner.Options.DEFAULT);
        assertCraftsHaveTheirCobble(plan, 0, 300);
        assertEquals(2, crafted(plan, "minecraft:stone_pickaxe"), plan.toString());
        assertEquals(GatherStep.Gather.class, plan.steps().stream().filter(s -> s instanceof GatherStep.Gather || s instanceof GatherStep.Craft
            && ((GatherStep.Craft) s).recipeId().equals("minecraft:stone_pickaxe")).findFirst().orElseThrow().getClass());
    }

    @Test
    void severalWornPiecesAddUp() {
        var have = Map.of(STONE_PICK, 2, TABLE, 1, LOG, 20);
        var inv = new Inventory(have, 30, Map.of(STONE_PICK, List.of(60, 40)));
        var within = PLANNER.plan(Map.of(COBBLE, 100), inv, GatherPlanner.Options.DEFAULT);
        assertEquals(0, crafted(within, "minecraft:stone_pickaxe"), within.toString());
        var beyond = PLANNER.plan(Map.of(COBBLE, 150), inv, GatherPlanner.Options.DEFAULT);
        assertTrue(100 + crafted(beyond, "minecraft:stone_pickaxe") * DURABILITY >= mined(beyond), beyond.toString());
    }
}
