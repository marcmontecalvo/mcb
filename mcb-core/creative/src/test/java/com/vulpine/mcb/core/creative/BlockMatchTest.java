package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Whether the block that is there counts as the block that is wanted. */
class BlockMatchTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minecraft:stone | minecraft:stone | true",
        "minecraft:stone | minecraft:dirt | false",
        "minecraft:air | minecraft:cave_air | true",
        "minecraft:air | minecraft:water[level=3] | true",
        "minecraft:air | minecraft:stone | false",
        "minecraft:water[level=0] | minecraft:water[level=5] | false",
        "minecraft:water[level=5] | minecraft:water[level=0] | true",
        "minecraft:oak_slab[type=top,waterlogged=true] | minecraft:oak_slab[type=top,waterlogged=false] | false",
        "minecraft:oak_slab[type=top,waterlogged=false] | minecraft:oak_slab[type=top,waterlogged=true] | true",
        "minecraft:oak_leaves[distance=1,persistent=true] | minecraft:oak_leaves[distance=7,persistent=false] | true",
        "minecraft:oak_stairs[facing=east,half=bottom,shape=straight] | minecraft:oak_stairs[facing=east,half=bottom,shape=inner_left] | true",
        "minecraft:oak_stairs[facing=east,half=bottom] | minecraft:oak_stairs[facing=west,half=bottom] | false",
        "minecraft:oak_fence[north=true] | minecraft:oak_fence[north=false] | true",
        "minecraft:cobblestone_wall[up=true,east=low] | minecraft:cobblestone_wall[up=false,east=none] | true",
        "minecraft:farmland[moisture=7] | minecraft:farmland[moisture=0] | true",
        "minecraft:oak_door[half=upper,open=true] | minecraft:oak_door[half=upper,open=false] | true",
        "minecraft:oak_door[half=lower,open=true] | minecraft:oak_door[half=lower,open=false] | false",
        "minecraft:oak_log | minecraft:oak_log[axis=y] | true",
    })
    void comparison(String want, String have, boolean same) {
        assertEquals(same, BlockMatch.matches(want, have));
    }
}
