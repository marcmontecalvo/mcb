package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * When a worn tool's replacement is planned. A tool that mines its own replacement's material keeps mining and is
 * replaced when it breaks; a replacement that needs something the job does not produce is made before the mining
 * that would break the tool.
 */
class ReplacementPlanTest {
    private static final GatherPlanner PLANNER = new GatherPlanner(GamePack.vanilla());
    private static final String COBBLE = "minecraft:cobblestone", DIAMOND = "minecraft:diamond",
        IRON = "minecraft:iron_ingot", RAW_IRON = "minecraft:raw_iron", LOG = "minecraft:oak_log",
        TABLE = "minecraft:crafting_table", STONE_PICK = "minecraft:stone_pickaxe",
        IRON_PICK = "minecraft:iron_pickaxe", WOODEN_PICK = "minecraft:wooden_pickaxe";

    private static GatherPlanner.Plan plan(Map<String, Integer> wants, Map<String, Integer> have, String worn,
                                           int uses, GatherPlanner.Options options) {
        return PLANNER.plan(wants, new Inventory(have, 30, Map.of(worn, List.of(uses))), options);
    }

    private static GatherPlanner.Options withTable() {
        return new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false, null);
    }

    /**
     * What the plan does if the body runs it in order: every craft must have its ingredients when it comes.
     *
     * @param wornUses the blocks the held pickaxe mines before its replacement is made
     * @param minedBeforeReplacement the items gathered before the replacement is crafted
     */
    private record Walk(Map<String, Integer> end, int wornUses, List<String> minedBeforeReplacement, boolean replaced) {}

    private static Walk walk(GatherPlanner.Plan plan, Map<String, Integer> have, String worn) {
        var items = new HashMap<>(have);
        var before = new ArrayList<String>();
        String equipped = null;
        int spent = 0;
        boolean replaced = false;
        for (var step : plan.steps()) {
            switch (step) {
                case GatherStep.Equip equip -> equipped = equip.item();
                case GatherStep.Gather mine -> {
                    items.merge(mine.item(), mine.itemCount(), Integer::sum);
                    if (!replaced) {
                        before.add(mine.item());
                        if (worn.equals(equipped) && "pickaxe".equals(mine.toolKind())) spent += mine.count();
                    }
                }
                case GatherStep.Craft craft -> {
                    for (var in : craft.ingredients()) take(items, (String) in.get(0), (Integer) in.get(1), plan);
                    items.merge(craft.result(), craft.resultCount(), Integer::sum);
                    replaced |= craft.result().equals(worn);
                }
                case GatherStep.Smelt smelt -> {
                    take(items, smelt.ingredient(), smelt.count(), plan);
                    take(items, smelt.fuel(), smelt.fuelCount(), plan);
                    items.merge(smelt.result(), smelt.resultCount(), Integer::sum);
                }
                case GatherStep.PlaceStation place -> take(items, "minecraft:" + place.kind(), 1, plan);
                default -> {}
            }
        }
        return new Walk(items, spent, before, replaced);
    }

    private static void take(Map<String, Integer> items, String item, int count, GatherPlanner.Plan plan) {
        int left = items.merge(item, -count, Integer::sum);
        assertTrue(left >= 0, item + " used before it is got: " + plan);
    }

    private static int crafted(GatherPlanner.Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Craft c && c.result().equals(item))
            .mapToInt(s -> ((GatherStep.Craft) s).resultCount()).sum();
    }

    private static int firstGather(GatherPlanner.Plan plan, String item) {
        for (int i = 0; i < plan.steps().size(); i++) {
            if (plan.steps().get(i) instanceof GatherStep.Gather g && g.item().equals(item)) return i;
        }
        throw new AssertionError("no gather of " + item + ": " + plan);
    }

    private static int firstCraft(GatherPlanner.Plan plan, String item) {
        for (int i = 0; i < plan.steps().size(); i++) {
            if (plan.steps().get(i) instanceof GatherStep.Craft c && c.result().equals(item)) return i;
        }
        throw new AssertionError("no craft of " + item + ": " + plan);
    }

    // The tool mines its own replacement's material.

    @Test
    void aNearlyBrokenStonePickaxeOnCobblePlansNoLesserToolAndNoStockpile() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, 300), have, STONE_PICK, 11, GatherPlanner.Options.DEFAULT);
        assertEquals(0, crafted(plan, WOODEN_PICK), plan.toString());
        assertEquals(1, plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE)).count(),
            plan.toString());
        assertTrue(plan.steps().stream().noneMatch(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE)
            && g.itemCount() < 300), plan.toString());
    }

    @Test
    void withTheMaterialOnHandTheReplacementIsStillCraftedOnlyAfterTheMining() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20, COBBLE, 60);
        var plan = plan(Map.of(COBBLE, 120), have, STONE_PICK, 31, GatherPlanner.Options.DEFAULT);
        assertTrue(firstGather(plan, COBBLE) < firstCraft(plan, STONE_PICK), plan.toString());
        assertEquals(0, crafted(plan, WOODEN_PICK), plan.toString());
        var end = walk(plan, have, STONE_PICK).end();
        assertTrue(end.get(COBBLE) >= 120, "ends with " + end.get(COBBLE) + " cobble: " + plan);
    }

    @Test
    void aToolThatBreaksBeforeItsOwnMaterialIsMinedGetsThatMaterialWithAnotherTool() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, 300), have, STONE_PICK, 1, GatherPlanner.Options.DEFAULT);
        var walk = walk(plan, have, STONE_PICK);
        assertTrue(walk.replaced() && walk.wornUses() <= 1, plan.toString());
        assertTrue(walk.end().get(COBBLE) >= 300, plan.toString());
    }

    // The replacement needs something the job does not produce.

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 6, 15})
    void aWornIronPickaxeOnDiamondsIsReplacedBeforeTheDiamondsAreMined(int uses) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, uses, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= uses, "mines " + walk.wornUses() + " blocks with " + uses + " uses: " + plan);
        assertTrue(walk.end().get(DIAMOND) >= 20, plan.toString());
    }

    @Test
    void aWornIronPickaxeWithTheUsesForItsReplacementsMaterialMinesItItself() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 15, withTable());
        assertEquals(0, crafted(plan, WOODEN_PICK) + crafted(plan, STONE_PICK), plan.toString());
    }

    @Test
    void ironOnHandMakesTheReplacementAtOnce() {
        var have = Map.of(IRON_PICK, 1, LOG, 20, IRON, 3);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        walk(plan, have, IRON_PICK);
    }

    // Mixed: the job produces some of what the replacement needs.

    // In either order of asking: smelting could burn coal, which the worn tool also mines.
    @ParameterizedTest
    @CsvSource({"3, true", "3, false", "15, true", "15, false"})
    void aJobThatAlsoWantsIronMakesTheReplacementBeforeTheDiamonds(int uses, boolean diamondsFirst) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var wants = new LinkedHashMap<String, Integer>();
        if (diamondsFirst) wants.put(DIAMOND, 20);
        wants.put(IRON, 10);
        wants.put(DIAMOND, 20);
        var plan = plan(wants, have, IRON_PICK, uses, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        if (uses < 11) assertTrue(walk.wornUses() <= uses, plan.toString());
        else {
            // The cobble for the furnace is not iron the job wants, so the worn tool mines it first.
            assertTrue(firstGather(plan, COBBLE) < firstGather(plan, RAW_IRON), plan.toString());
        }
        assertTrue(walk.end().get(DIAMOND) >= 20 && walk.end().get(IRON) >= 10, plan.toString());
    }

    @Test
    void aWornPickaxeWithTooFewUsesForTheRawIronWantedStillGetsItsReplacementsMaterialFirst() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(RAW_IRON, 40), have, IRON_PICK, 5, withTable());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= 5, plan.toString());
        assertTrue(walk.end().get(RAW_IRON) >= 40, plan.toString());
    }

    // A kit asks for spare pickaxes, so the worn one is also a thing asked for.
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aKitThatAsksForThePickaxeStillReplacesTheWornOneBeforeTheDiamonds(int spares) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var options = new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false,
            new GatherPlanner.Kit(spares, 0));
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, options);
        assertEquals(Math.max(1, spares - 1), crafted(plan, IRON_PICK), plan.toString());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= 3, "mines " + walk.wornUses() + " blocks: " + plan);
    }

    @Test
    void aWornToolWithEnoughUsesForTheJobPlansNoReplacement() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 100, withTable());
        assertEquals(0, crafted(plan, IRON_PICK), plan.toString());
    }
}
