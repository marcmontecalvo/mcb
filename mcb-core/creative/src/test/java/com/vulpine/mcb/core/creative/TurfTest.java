package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.reach.ShapeTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Grass that cannot stay grass, and dirt that does not stay dirt. */
class TurfTest {
    private static final String GRASS = "minecraft:grass_block[snowy=false]", DIRT = "minecraft:dirt";

    private static boolean settled(String want, String have, String above) {
        return Turf.settled(want, have, above, ShapeTable.vanilla());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minecraft:stone | true", "minecraft:oak_slab[type=bottom,waterlogged=false] | true",
        "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false] | true", "minecraft:water[level=0] | true",
        "minecraft:oak_slab[type=top,waterlogged=false] | false", "minecraft:glass | false", "minecraft:black_stained_glass | false",
        "minecraft:oak_leaves[distance=1,persistent=true,waterlogged=false] | false", "minecraft:air | false",
        "minecraft:short_grass | false", "minecraft:green_carpet | false", "minecraft:beacon | false"})
    void coveredGrassTurnsToDirt(String above, boolean covered) {
        assertEquals(covered, settled(GRASS, DIRT, above));
        assertEquals(covered, settled("minecraft:mycelium[snowy=false]", DIRT, above));
    }

    @Test
    void grassGrowsOverDirtAndNothingElsePasses() {
        assertEquals(true, settled(DIRT, GRASS, "minecraft:air"));
        assertEquals(false, settled(GRASS, "minecraft:stone", "minecraft:stone"));
        assertEquals(false, settled("minecraft:podzol[snowy=false]", DIRT, "minecraft:stone"));
        assertEquals(false, settled(DIRT, "minecraft:air", "minecraft:stone"));
        assertEquals(false, settled(GRASS, DIRT, null));
    }
}
