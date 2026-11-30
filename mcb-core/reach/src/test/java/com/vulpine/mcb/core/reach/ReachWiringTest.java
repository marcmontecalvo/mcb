package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Placeholder until the reach unit lands: proves base and the base fixtures are visible. */
class ReachWiringTest {
    @Test
    void seesBaseAndFixtures() {
        assertNull(new MemoryWorld().unload(new Cell(0, 0, 0)).state(new Cell(0, 0, 0)));
    }
}
