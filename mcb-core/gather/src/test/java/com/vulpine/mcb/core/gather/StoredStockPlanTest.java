package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What the crew's chests hold: a player takes coal from the chest by the furnace before burning planks, and mines no
 * ore that a chest already holds the iron of. Stored stock is priced above what the body holds (a walk to the chest)
 * and far below what is still to be got, and goes only as far as it lasts.
 */
class StoredStockPlanTest {
    private static final GamePack PACK = GamePack.vanilla();
    private static final GatherPlanner PLANNER = new GatherPlanner(PACK);
    private static final Set<Station> FURNACE = Set.of(Station.CRAFTING_TABLE, Station.FURNACE);
    private static final GatherPlanner.Kit KIT = new GatherPlanner.Kit(3, 16);

    private static Map<String, Integer> items(Object... pairs) {
        var result = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) result.put("minecraft:" + pairs[i], (Integer) pairs[i + 1]);
        return result;
    }

    private static GatherPlanner.Options options(GatherPlanner.Kit kit, Map<String, Integer> stored) {
        return new GatherPlanner.Options(FURNACE, Set.of(), null, 0, false, kit, Set.of(), stored);
    }

    private static GatherPlanner.Plan plan(Map<String, Integer> wants, Map<String, Integer> held, GatherPlanner.Options options) {
        return PLANNER.plan(wants, new Inventory(held, 30), options);
    }

    private static List<GatherStep.Smelt> smelts(GatherPlanner.Plan plan) {
        return plan.steps().stream().filter(GatherStep.Smelt.class::isInstance).map(GatherStep.Smelt.class::cast).toList();
    }

    /** The fuel the iron is smelted with. */
    private static String fuel(GatherPlanner.Plan plan) {
        var smelts = smelts(plan).stream().filter(s -> s.result().equals("minecraft:iron_ingot")).toList();
        assertEquals(1, smelts.size(), plan.toString());
        return smelts.getFirst().fuel();
    }

    @Test
    void theOlderOptionsStoreNothing() {
        assertEquals(Map.of(), GatherPlanner.Options.DEFAULT.stored());
        assertEquals(Map.of(), new GatherPlanner.Options(FURNACE, Set.of(), null, 0, false, null).stored());
        assertEquals(Map.of(), new GatherPlanner.Options(FURNACE, Set.of(), null, 0, false, null, Set.of()).stored());
    }

    @Test
    void whatIsStoredIsCopiedAndNoneOfItNegative() {
        var stored = new LinkedHashMap<>(items("coal", 4));
        var options = options(null, stored);
        stored.put("minecraft:coal", 9);
        assertEquals(items("coal", 4), options.stored());
        assertThrows(IllegalArgumentException.class, () -> options(null, items("coal", -1)));
    }

    @Test
    void coalInTheCrewsChestFuelsTheSmeltBeforeHeldLogs() {
        var wants = items("iron_ingot", 8);
        var held = items("raw_iron", 8, "oak_log", 16);
        assertNotEquals("minecraft:coal", fuel(plan(wants, held, options(null, Map.of()))));
        assertEquals("minecraft:coal", fuel(plan(wants, held, options(null, items("coal", 4)))));
    }

    @Test
    void charcoalInTheCrewsChestIsFuelThoughNoneIsHeld() {
        var wants = items("iron_ingot", 8);
        var held = items("raw_iron", 8);
        assertNotEquals("minecraft:charcoal", fuel(plan(wants, held, options(null, Map.of()))));
        assertEquals("minecraft:charcoal", fuel(plan(wants, held, options(null, items("charcoal", 4)))));
    }

    @Test
    void storedFuelBurnsOnlyAsFarAsItLasts() {
        var wants = items("iron_ingot", 8, "gold_ingot", 8);
        var held = items("raw_iron", 8, "raw_gold", 8, "oak_log", 32);
        var plan = plan(wants, held, options(null, items("coal", 1)));
        var smelts = smelts(plan);
        assertEquals(2, smelts.size(), plan.toString());
        int coal = smelts.stream().filter(s -> s.fuel().equals("minecraft:coal")).mapToInt(GatherStep.Smelt::fuelCount).sum();
        assertEquals(1, coal, plan.toString());
    }

    @Test
    void oreTheCrewsChestHoldsTheIronOfNeedsNoKit() {
        var wants = items("iron_ingot", 8);
        var held = items("stone_pickaxe", 1, "oak_log", 4);
        // The kit is planned for ore mined fresh...
        assertNotEquals(plan(wants, held, options(null, Map.of())).steps(),
            plan(wants, held, options(KIT, Map.of())).steps());
        // ...and not for ore whose iron a chest already holds (coal is ore too: the chest holds the fuel as well).
        var stored = items("raw_iron", 8, "coal", 1);
        assertEquals(plan(wants, held, options(null, stored)).steps(), plan(wants, held, options(KIT, stored)).steps());
        stored = items("iron_ingot", 8);
        assertEquals(plan(wants, held, options(null, stored)).steps(), plan(wants, held, options(KIT, stored)).steps());
    }

    @Test
    void oreTheChestCoversOnlyPartOfStillTakesTheKit() {
        var wants = items("iron_ingot", 8);
        var held = items("stone_pickaxe", 1, "oak_log", 4);
        var stored = items("raw_iron", 3, "coal", 1);
        assertNotEquals(plan(wants, held, options(null, stored)).steps(), plan(wants, held, options(KIT, stored)).steps());
    }
}
