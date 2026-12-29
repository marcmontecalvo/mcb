package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PlayersTest {
    private static Cell cell(double y) {
        return new Players.Player("p", "minecraft:overworld", -0.5, y, 3.2, true).cell();
    }

    /** Somebody on a slab is in the slab's cell, and feet a hair under a block's top are on it. */
    @Test
    void aPlayerIsInTheCellTheirFeetAreIn() {
        assertEquals(new Cell(-1, 64, 3), cell(64));
        assertEquals(new Cell(-1, 64, 3), cell(64.5));
        assertEquals(new Cell(-1, 64, 3), cell(64 - 1e-7));
        assertEquals(new Cell(-1, 63, 3), cell(63.99));
    }
}
