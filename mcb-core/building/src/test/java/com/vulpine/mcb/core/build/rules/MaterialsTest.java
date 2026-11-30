package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        assertEquals("use flint and steel", Materials.stateMaterials("minecraft:fire", NONE).flag().how());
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
