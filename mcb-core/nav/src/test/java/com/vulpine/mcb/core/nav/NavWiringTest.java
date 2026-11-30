package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Placeholder until the nav unit lands: proves base, route and the base fixtures are visible. */
class NavWiringTest {
    @Test
    void seesBaseRouteAndFixtures() throws Exception {
        assertEquals("com.vulpine.mcb.body.RoutePlanner",
            Class.forName("com.vulpine.mcb.body.RoutePlanner").getName());
        assertNull(new MemoryWorld().unload(new Cell(0, 0, 0)).state(new Cell(0, 0, 0)));
    }
}
