package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BoxSlotsTest {
    @Test
    void joinedChestsOpenAsOneBoxOfTwiceTheSlots() {
        assertEquals(27, BoxSlots.of("minecraft:chest"));
        assertEquals(27, BoxSlots.of("minecraft:chest[facing=north,type=single,waterlogged=false]"));
        assertEquals(54, BoxSlots.of("minecraft:chest[facing=north,type=left]"));
        assertEquals(54, BoxSlots.of("minecraft:trapped_chest[type=right]"));
        assertEquals(27, BoxSlots.of("minecraft:barrel[facing=up]"));
        assertEquals(27, BoxSlots.of("minecraft:red_shulker_box"));
        assertEquals(0, BoxSlots.of("minecraft:stone"));
        assertEquals(0, BoxSlots.of(null));
    }
}
