package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.reach.ReachFixtures;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TerrainBlocksTest {
    @Test
    void theListHasNoDuplicatesAndEveryBlockIsOneTheWorldKnowsHowToBreak() {
        assertEquals(TerrainBlocks.BREAKABLE.size(), new HashSet<>(TerrainBlocks.BREAKABLE).size());
        Abilities a = Abilities.of(ReachFixtures.blocks(), Inventory.empty(36), Map.of());
        for (String block : TerrainBlocks.BREAKABLE) assertTrue(a.breakCosts().containsKey(block), block + " is not in the block table");
        assertTrue(Abilities.TERRAIN == TerrainBlocks.BREAKABLE, "the planner and the step motor read the one list");
    }

    /**
     * golden/nav/python_breakable.json is the Python planner's cut table (terrain_steps.WIDE_EXCAVATABLE, pinned to the
     * file by tests/test_planner_core.py). While that planner still plans routes this body walks, every block it may
     * cut must be one the step motor cuts, with the same tool.
     */
    @Test
    void everyBlockThePythonPlannerCutsIsOnItWithTheSameTool() {
        var python = Golden.files().json("nav/python_breakable.json").getAsJsonObject();
        assertTrue(python.size() > 0);
        for (var e : python.entrySet()) {
            assertTrue(TerrainBlocks.BREAKABLE.contains(e.getKey()), e.getKey() + " is cut by Python but not by the motor");
            assertEquals(e.getValue().getAsString(), TerrainBlocks.defaultTool(e.getKey()), e.getKey());
        }
    }

    @Test
    void containersStationsSpawnersBedsDoorsAndValuablesAreNeverOnIt() {
        for (String block : List.of("minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel",
            "minecraft:furnace", "minecraft:crafting_table", "minecraft:spawner", "minecraft:white_bed", "minecraft:oak_door",
            "minecraft:iron_door", "minecraft:tnt", "minecraft:bedrock", "minecraft:diamond_block", "minecraft:obsidian",
            "minecraft:bookshelf", "minecraft:beacon")) {
            assertFalse(TerrainBlocks.BREAKABLE.contains(block), block);
        }
    }

    @Test
    void theDefaultToolFollowsWhatTheBlockIsMadeOf() {
        assertEquals("minecraft:iron_axe", TerrainBlocks.defaultTool("minecraft:pale_oak_planks"));
        assertEquals("minecraft:iron_axe", TerrainBlocks.defaultTool("minecraft:warped_hyphae"));
        assertEquals("minecraft:iron_axe", TerrainBlocks.defaultTool("minecraft:flowering_azalea_leaves"));
        assertEquals("minecraft:iron_axe", TerrainBlocks.defaultTool("minecraft:stripped_bamboo_block"));
        assertEquals("minecraft:iron_axe", TerrainBlocks.defaultTool(ItemIds.SCAFFOLDING));
        assertEquals("minecraft:iron_shovel", TerrainBlocks.defaultTool("minecraft:gravel"));
        assertEquals("minecraft:iron_shovel", TerrainBlocks.defaultTool("minecraft:mud"));
        assertEquals("minecraft:iron_pickaxe", TerrainBlocks.defaultTool("minecraft:cobbled_deepslate"));
        assertEquals("minecraft:iron_pickaxe", TerrainBlocks.defaultTool("minecraft:mud_bricks"));
    }
}
