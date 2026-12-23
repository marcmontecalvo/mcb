package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Blocks that are set by hand once they stand, and what redstone decides. */
class DialsTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minecraft:repeater[delay=4,facing=north,locked=false,powered=true] | minecraft:repeater[delay=1,facing=north,powered=true] | 3",
        "minecraft:comparator[facing=east,mode=subtract,powered=false] | minecraft:comparator[facing=east,mode=compare,powered=false] | 1",
        "minecraft:note_block[instrument=harp,note=12,powered=false] | minecraft:note_block[note=0,powered=false] | 12",
        "minecraft:lever[face=wall,facing=east,powered=true] | minecraft:lever[face=wall,facing=east,powered=false] | 1",
        "minecraft:composter[level=6] | minecraft:composter[level=0] | 6",
        "minecraft:composter[level=8] | minecraft:composter[level=0] | 7",
        "minecraft:cake[bites=1] | minecraft:cake[bites=0] | 1",
        "minecraft:sticky_piston[extended=true,facing=up] | minecraft:sticky_piston[facing=up] | 0",
        "minecraft:rail[shape=south_east] | minecraft:rail | 0",
        "minecraft:rail[shape=east_west] | minecraft:rail[shape=east_west] | 0",
        "minecraft:stone | minecraft:stone | 0"})
    void aBlockIsPutDownFreshAndTurnedFromThere(String want, String fresh, int turns) {
        assertEquals(fresh, Dials.fresh(want));
        BlockState have = BlockState.parse(fresh);
        for (int i = 0; i < turns; i++) {
            String item = Dials.turn(BlockState.parse(want), have).orElseThrow();
            have = BlockState.parse(Dials.turned(have, item.isEmpty() ? null : item));
        }
        assertEquals(Optional.empty(), Dials.turn(BlockState.parse(want), have));
    }

    @Test
    void whatIsPastItsValueCannotBeTurnedBack() {
        assertEquals(Optional.empty(), Dials.turn(BlockState.parse("minecraft:cake[bites=0]"), BlockState.parse("minecraft:cake[bites=2]")));
        assertNull(Dials.turned(BlockState.parse("minecraft:composter[level=0]"), null));
        assertNull(Dials.turned(BlockState.parse("minecraft:stone"), null));
    }

    @Test
    void theArmOfAPistonComesAndGoes() {
        String head = "minecraft:piston_head[facing=up,short=false,type=sticky]";
        assertTrue(Dials.arm(head, BlockState.AIR) && Dials.arm(head, head) && Dials.arm(BlockState.AIR, head));
        assertTrue(Dials.arm(BlockState.AIR, "minecraft:moving_piston[facing=up,type=normal]"));
        assertFalse(Dials.arm(head, "minecraft:dirt") || Dials.arm("minecraft:stone", head) || Dials.arm(BlockState.AIR, BlockState.AIR));
    }
}
