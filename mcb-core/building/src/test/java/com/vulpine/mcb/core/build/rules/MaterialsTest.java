package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Branches of the material rules the goldens do not reach. */
class MaterialsTest {
    private static final BlockFacts NONE = BlockFacts.empty();

    private static Map<String, Integer> items(String state, BlockFacts facts) {
        return Materials.stateMaterials(state, facts).items();
    }

    @Test
    void unlistedBlocksFallBackToTheBuiltInTable() {
        assertEquals(Map.of("minecraft:torch", 1), items("minecraft:wall_torch[facing=east]", NONE));
        assertEquals(Map.of("minecraft:redstone_torch", 1), items("minecraft:redstone_wall_torch[facing=east]", NONE));
        assertEquals(Map.of("minecraft:redstone", 1), items("minecraft:redstone_wire[power=3]", NONE));
        assertEquals(Map.of("minecraft:stone", 1), items("minecraft:stone", NONE));
    }

    @Test
    void countedBlocks() {
        assertEquals(Map.of("minecraft:red_candle", 3), items("minecraft:red_candle[candles=3]", NONE));
        assertEquals(Map.of("minecraft:sea_pickle", 4), items("minecraft:sea_pickle[pickles=4]", NONE));
        assertEquals(Map.of("minecraft:snow", 2), items("minecraft:snow[layers=2]", NONE));
        assertEquals(Map.of("minecraft:oak_slab", 2), items("minecraft:oak_slab[type=double]", NONE));
        assertEquals(Map.of("minecraft:oak_slab", 1), items("minecraft:oak_slab[type=top]", NONE));
    }

    @Test
    void freeCellsAndFlaggedCells() {
        assertEquals(Map.of(), items("minecraft:cave_air", NONE));
        assertEquals(Map.of(), items("minecraft:oak_door[half=upper]", NONE));
        assertEquals(Map.of(), items("minecraft:red_bed[part=head]", NONE));
        assertEquals(Map.of(), items("minecraft:water[level=3]", NONE));
        assertEquals(Map.of("minecraft:lava_bucket", 1), items("minecraft:lava[level=0]", NONE));
        assertEquals("no item for this block",
            Materials.stateMaterials("a:b", BlockFacts.of(Map.of("a:b", new BlockFacts.Fact(null, false, null, true)))).flag().how());
        assertEquals(Map.of("minecraft:flower_pot", 1, "minecraft:flowering_azalea", 1),
            items("minecraft:potted_flowering_azalea_bush", NONE));
        assertNull(Materials.itemForState("minecraft:piston_head[facing=up]", NONE));
        assertEquals(new ItemCount("minecraft:water_bucket", 1), Materials.itemForState("minecraft:water[level=0]", NONE));
        assertEquals(Map.of("minecraft:water_bucket", 1), Materials.cost("minecraft:water", NONE));
        assertEquals(Map.of(), Materials.cost("minecraft:air", NONE));
    }

    @Test
    void blocksWithNoItemAreFlaggedWithTheirReason() {
        for (String id : List.of("piston_head", "moving_piston", "end_portal", "end_gateway", "bubble_column")) {
            StateMaterials m = Materials.stateMaterials("minecraft:" + id, NONE);
            assertEquals(Map.of(), m.items(), id);
            assertEquals("no_item", m.flag().reason(), id);
        }
    }

    /** The flint and steel is a tool that all of them share. */
    @Test
    void whatIsLitCostsNothingAndUsesFlint() {
        for (String state : List.of("minecraft:fire[age=0]", "minecraft:soul_fire", "minecraft:nether_portal[axis=x]")) {
            assertEquals(new StateMaterials(new LinkedHashMap<>(), null), Materials.stateMaterials(state, NONE), state);
            assertNull(Materials.itemForState(state, NONE));
            assertEquals(Set.of("minecraft:flint_and_steel"), Materials.uses(state, NONE));
        }
        assertEquals(Set.of("minecraft:red_candle", "minecraft:flint_and_steel"), Materials.uses("minecraft:red_candle[candles=2,lit=true]", NONE));
    }

    /** The item that is put down comes first: it is the one a body holds. */
    @Test
    void whatIsGrownCostsItsSeedAndBoneMeal() {
        assertEquals(new ItemCount("minecraft:wheat_seeds", 1), Materials.itemForState("minecraft:wheat[age=7]", NONE));
        assertEquals(Map.of("minecraft:wheat_seeds", 1, "minecraft:bone_meal", 4), items("minecraft:wheat[age=7]", NONE));
        assertEquals(Map.of("minecraft:melon_seeds", 1, "minecraft:bone_meal", 4), items("minecraft:attached_melon_stem[facing=north]", NONE));
        assertEquals(Map.of("minecraft:short_grass", 1, "minecraft:bone_meal", 1), items("minecraft:tall_grass[half=lower]", NONE));
        assertEquals(Map.of("minecraft:cake", 1, "minecraft:red_candle", 1), items("minecraft:red_candle_cake[lit=true]", NONE));
        assertEquals(Map.of("minecraft:oak_sapling", 1, "minecraft:bone_meal", 6), items("minecraft:oak_sapling[grown=true]", NONE));
    }

    @Test
    void farmlandAndPathsCountDirtAndAreFlagged() {
        StateMaterials farm = Materials.stateMaterials("minecraft:farmland[moisture=7]", NONE);
        assertEquals(Map.of("minecraft:dirt", 1), farm.items());
        assertEquals("use hoe on dirt", farm.flag().how());
        StateMaterials path = Materials.stateMaterials("minecraft:dirt_path", NONE);
        assertEquals(Map.of("minecraft:dirt", 1), path.items());
        assertEquals("use shovel on grass_block or dirt", path.flag().how());
        assertNull(Materials.stateMaterials("minecraft:stone", NONE).flag());
    }

    @Test
    void upperHalvesOfTallBlocksCostNothingButLowerHalvesDo() {
        for (String id : List.of("tall_grass", "large_fern", "sunflower", "lilac", "rose_bush", "peony", "tall_seagrass",
            "pitcher_plant", "spruce_door")) {
            assertEquals(Map.of(), items("minecraft:" + id + "[half=upper]", NONE), id);
        }
        assertEquals(Map.of("minecraft:spruce_door", 1), items("minecraft:spruce_door[half=lower]", NONE));
        assertEquals(Map.of("minecraft:sunflower", 1), items("minecraft:sunflower[half=lower]", NONE));
        assertEquals(Map.of("minecraft:seagrass", 1, "minecraft:bone_meal", 1), items("minecraft:tall_seagrass[half=lower]", NONE));
        assertEquals(Map.of("minecraft:red_bed", 1), items("minecraft:red_bed[part=foot]", NONE));
    }

    @Test
    void cropsAndWallMountedBlocksMapToTheirItem() {
        assertEquals(Map.of("minecraft:wheat_seeds", 1), items("minecraft:wheat[age=0]", NONE));
        assertEquals(Map.of("minecraft:carrot", 1), items("minecraft:carrots[age=0]", NONE));
        assertEquals(Map.of("minecraft:cocoa_beans", 1), items("minecraft:cocoa[age=0,facing=north]", NONE));
        assertEquals(Map.of("minecraft:string", 1), items("minecraft:tripwire", NONE));
        assertEquals(Map.of("minecraft:kelp", 1), items("minecraft:kelp_plant", NONE));
        assertEquals(Map.of("minecraft:cauldron", 1), items("minecraft:water_cauldron[level=2]", NONE));
        assertEquals(Map.of("minecraft:oak_sign", 1), items("minecraft:oak_wall_sign[facing=north]", NONE));
        assertEquals(Map.of("minecraft:white_banner", 1), items("minecraft:white_wall_banner[facing=north]", NONE));
        assertEquals(Map.of("minecraft:soul_torch", 1), items("minecraft:soul_wall_torch[facing=north]", NONE));
    }

    @Test
    void aListedBlocksOwnItemWinsOverTheBuiltInTable() {
        BlockFacts listed = BlockFacts.of(Map.of("minecraft:wheat", new BlockFacts.Fact("minecraft:custom", false, null, false)));
        assertEquals(Map.of("minecraft:custom", 1), items("minecraft:wheat[age=0]", listed));
    }

    @Test
    void fluidsAndPotsPickTheirPlacingItem() {
        assertEquals(Map.of(), items("minecraft:lava[level=8]", NONE));
        assertEquals(Map.of("minecraft:lava_bucket", 1), Materials.cost("minecraft:lava[level=0]", NONE));
        assertEquals(new ItemCount(Materials.POT, 1), Materials.itemForState("minecraft:potted_cactus", NONE));
        assertEquals(Map.of(Materials.POT, 1, "minecraft:cactus", 1), Materials.cost("minecraft:potted_cactus", NONE));
        assertEquals(Map.of("minecraft:flowering_azalea", 1, Materials.POT, 1).keySet(),
            Materials.cost("minecraft:potted_flowering_azalea_bush", NONE).keySet());
        assertEquals(new ItemCount("minecraft:oak_slab", 2), Materials.itemForState("minecraft:oak_slab[type=double]", NONE));
        assertNull(Materials.itemForState("minecraft:cave_air", NONE));
    }

    @Test
    void flowingWaterHasNoPlacingItem() {
        assertNull(Materials.itemForState("minecraft:water[level=3]", NONE));
    }

    @Test
    void toolNeedsIgnoreTemplatesWithoutNoItemCells() {
        Template t = Template.of("t", new Cell(0, 0, 0), new Cell(1, 1, 1),
            new LinkedHashMap<>(Map.of(new Cell(0, 0, 0), "minecraft:stone")));
        assertEquals(Map.of(), Materials.toolNeeds(t, Map.of()));
        assertNull(Materials.heldTool(Map.of("minecraft:iron_hoe", 0), "hoe"));
    }

    @Test
    void toolsAreCheapestWoodenOnesWhenMissing() {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 0, 0), "minecraft:farmland[moisture=7]");
        cells.put(new Cell(1, 0, 0), "minecraft:dirt_path");
        cells.put(new Cell(2, 0, 0), "minecraft:stone");
        Template t = Template.of("t", new Cell(0, 0, 0), new Cell(3, 1, 1), cells);
        assertEquals(List.of("minecraft:wooden_hoe", "minecraft:wooden_shovel"),
            List.copyOf(Materials.toolNeeds(t, Map.of()).keySet()));
        assertEquals(Map.of("minecraft:wooden_shovel", 1),
            Materials.toolNeeds(t, Map.of("minecraft:iron_hoe", 1, "minecraft:stone_shovel", 0)));
        assertEquals(Map.of(), Materials.toolNeeds(t, Map.of("minecraft:iron_hoe", 1, "minecraft:diamond_shovel", 2)));
        assertEquals("minecraft:a_hoe", Materials.heldTool(Map.of("minecraft:b_hoe", 1, "minecraft:a_hoe", 1), "hoe"));
        assertNull(Materials.heldTool(Map.of(), "hoe"));
    }
}
