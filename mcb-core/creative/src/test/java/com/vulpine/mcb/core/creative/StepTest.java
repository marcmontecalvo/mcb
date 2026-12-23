package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The one thing to do next to a cell. */
class StepTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "minecraft:stone | minecraft:stone | DONE | -",
        "minecraft:stone | minecraft:air | PLACE | minecraft:stone",
        "minecraft:stone | minecraft:dirt | BREAK | -",
        "minecraft:air | minecraft:dirt | BREAK | -",
        "minecraft:stone | minecraft:water[level=0] | PLACE | minecraft:stone",
        "minecraft:stone | minecraft:short_grass | PLACE | minecraft:stone",
        "minecraft:air | minecraft:short_grass | BREAK | -",
        "minecraft:water[level=0] | minecraft:air | USE | minecraft:water_bucket",
        "minecraft:water[level=0] | minecraft:water[level=3] | USE | minecraft:water_bucket",
        "minecraft:water[level=0] | minecraft:stone | BREAK | -",
        "minecraft:water[level=3] | minecraft:air | DONE | -",
        "minecraft:lava[level=0] | minecraft:short_grass | USE | minecraft:lava_bucket",
        "minecraft:oak_slab[type=top,waterlogged=true] | minecraft:oak_slab[type=top,waterlogged=false] | USE | minecraft:water_bucket",
        "minecraft:oak_trapdoor[open=true,waterlogged=true] | minecraft:oak_trapdoor[open=false,waterlogged=false] | USE | -",
        "minecraft:tube_coral[waterlogged=true] | minecraft:air | USE | minecraft:water_bucket",
        "minecraft:water_cauldron[level=3] | minecraft:air | PLACE | minecraft:cauldron",
        "minecraft:water_cauldron[level=3] | minecraft:cauldron | USE | minecraft:water_bucket",
        "minecraft:water_cauldron[level=1] | minecraft:cauldron | IMPOSSIBLE | cauldron_part_full",
        "minecraft:lava_cauldron | minecraft:cauldron | USE | minecraft:lava_bucket",
        "minecraft:bubble_column[drag=true] | minecraft:water[level=0] | DONE | -",
        "minecraft:potted_poppy | minecraft:air | PLACE | minecraft:flower_pot",
        "minecraft:potted_poppy | minecraft:flower_pot | USE | minecraft:poppy",
        "minecraft:potted_azalea_bush | minecraft:flower_pot | USE | minecraft:azalea",
        "minecraft:oak_trapdoor[facing=east,half=bottom,open=true] | minecraft:air | PLACE | minecraft:oak_trapdoor[facing=east,half=bottom,open=false]",
        "minecraft:oak_trapdoor[facing=east,half=bottom,open=true] | minecraft:oak_trapdoor[facing=east,half=bottom,open=false] | USE | -",
        "minecraft:iron_trapdoor[facing=east,half=bottom,open=true] | minecraft:iron_trapdoor[facing=east,half=bottom,open=false] | IMPOSSIBLE | cannot_open_by_hand",
        "minecraft:dirt_path | minecraft:air | PLACE | minecraft:dirt",
        "minecraft:dirt_path | minecraft:dirt | USE | minecraft:diamond_shovel",
        "minecraft:farmland[moisture=0] | minecraft:dirt | USE | minecraft:diamond_hoe",
        "minecraft:oak_slab[type=double] | minecraft:air | PLACE | minecraft:oak_slab[type=bottom]",
        "minecraft:oak_slab[type=double] | minecraft:oak_slab[type=bottom] | PLACE | minecraft:oak_slab[type=double]",
        "minecraft:oak_door[facing=east,half=upper] | minecraft:air | WAIT | -",
        "minecraft:oak_door[facing=east,half=upper] | minecraft:stone | BREAK | -",
        "minecraft:red_candle[candles=2,lit=true] | minecraft:air | PLACE | minecraft:red_candle[candles=1,lit=false]",
        "minecraft:red_candle[candles=2,lit=true] | minecraft:red_candle[candles=2,lit=false] | USE | minecraft:flint_and_steel",
        "minecraft:campfire[facing=east,lit=false] | minecraft:campfire[facing=east,lit=true] | USE | minecraft:diamond_shovel",
        "minecraft:nether_portal[axis=z] | minecraft:air | USE | minecraft:flint_and_steel",
        "minecraft:end_portal | minecraft:air | WAIT | -",
        "minecraft:kelp_plant | minecraft:air | USE | minecraft:water_bucket",
        "minecraft:kelp_plant | minecraft:water[level=0] | PLACE | minecraft:kelp",
        "minecraft:tall_grass[half=lower] | minecraft:short_grass | PLACE | minecraft:tall_grass[half=lower]",
        "minecraft:tall_grass[half=upper] | minecraft:air | WAIT | -",
        "minecraft:red_candle[candles=1,lit=false] | minecraft:red_candle[candles=2,lit=false] | BREAK | -",
    })
    void next(String want, String have, Step.Kind kind, String what) {
        assertEquals(new Step(kind, what), Step.next(want, have, BlockTable.vanilla()));
    }

    @Test
    void theHalfThatIsPlacedBringsTheOther() {
        Cell at = new Cell(5, 5, 5);
        assertEquals(Optional.of(new Cell(5, 4, 5)), Step.main(at, "minecraft:oak_door[facing=east,half=upper]"));
        assertEquals(Optional.of(new Cell(4, 5, 5)), Step.main(at, "minecraft:red_bed[facing=east,part=head]"));
        assertEquals(Optional.empty(), Step.main(at, "minecraft:oak_door[facing=east,half=lower]"));
        assertEquals(Optional.empty(), Step.main(at, "minecraft:oak_stairs[facing=east,half=top]"));
    }
}
