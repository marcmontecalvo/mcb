package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Why an item cannot be had is told in the planner's own words. */
class CostModelReasonTest {
    @Test
    void anItemMinedOnlyWithABetterToolSaysWhichTierItNeeds() {
        var model = new CostModel(GamePack.vanilla(), new Inventory(Map.of(), 30), GatherPlanner.Options.DEFAULT);
        var reason = model.reason("minecraft:diamond");
        assertTrue(reason.contains("needs tier"), reason);
    }

    @Test
    void anItemMadeOnlyWhereTheBotsDoNotWorkSaysWhichStationItNeeds() {
        var model = new CostModel(GamePack.vanilla(), new Inventory(Map.of(), 30), GatherPlanner.Options.DEFAULT);
        var reason = model.reason("minecraft:netherite_pickaxe");
        assertTrue(reason.contains("needs station smithing"), reason);
    }

    /** A bot in the overworld says so at once, and does not mine diamonds first for debris that is not there. */
    @Test
    void debrisIsLookedForInTheNetherOnly() {
        String debris = "minecraft:ancient_debris";
        var bag = new Inventory(Map.of("minecraft:diamond_pickaxe", 1), 30);
        var here = new GatherPlanner(GamePack.vanilla()).plan(Map.of(debris, 1), bag, GatherPlanner.Options.DEFAULT);
        assertEquals(List.of(debris), here.missing().stream().map(GatherPlanner.Missing::item).toList());
        assertEquals(List.of(), here.steps());
        var there = new GatherPlanner(GamePack.vanilla(), "minecraft:the_nether").plan(Map.of(debris, 1), bag, GatherPlanner.Options.DEFAULT);
        assertEquals(List.of(), there.missing());
        assertTrue(there.steps().stream().anyMatch(s -> s instanceof GatherStep.Gather mine && mine.block().equals(debris)), there.steps().toString());
    }

    @Test
    void aGroupIsEveryItemOfItsTag() {
        var members = new GatherPlanner(GamePack.vanilla()).members("#minecraft:planks");
        assertTrue(members.contains("minecraft:oak_planks") && members.contains("minecraft:spruce_planks"), members.toString());
        assertEquals(List.of("minecraft:dirt"), new GatherPlanner(GamePack.vanilla()).members("minecraft:dirt"));
    }
}
