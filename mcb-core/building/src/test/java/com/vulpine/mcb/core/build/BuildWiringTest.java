package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Placeholder until the build unit lands: proves base and the base fixtures are visible. */
class BuildWiringTest {
    @Test
    void seesBaseAndFixtures() {
        assertEquals(BlockState.AIR, new MemoryWorld().state(new Cell(1, 2, 3)));
    }
}
