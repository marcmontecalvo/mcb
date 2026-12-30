package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which portal the game takes a body to, by its own rule. */
class PortalLinksTest {
    private static Set<Cell> portal(int x, int y, int z) {
        return new PortalSpot(new Cell(x, y, z), "x").inside();
    }

    @Test
    void eightBlocksHereAreOneThereAndHeightStaysAsItIs() {
        assertEquals(new Cell(12, 70, -13), PortalLinks.target(true, 100.5, 70, -100.5));
        assertEquals(new Cell(804, 70, -804), PortalLinks.target(false, 100.5, 70, -100.5));
    }

    @Test
    void theNearestPortalIsTheOneAndHeightCounts() {
        var beside = portal(10, 64, 0);
        var above = portal(0, 90, 0);
        assertEquals(beside, PortalLinks.exit(true, 0.5, 64, 0.5, List.of(above, beside)));
        assertEquals(above, PortalLinks.exit(true, 0.5, 85, 0.5, List.of(above, beside)));
    }

    @Test
    void sixteenBlocksInTheNetherAndAHundredAndTwentyEightInTheOverworld() {
        assertEquals(portal(16, 64, 0), PortalLinks.exit(true, 0.5, 64, 0.5, List.of(portal(16, 64, 0))));
        assertNull(PortalLinks.exit(true, 0.5, 64, 0.5, List.of(portal(17, 64, 0))), "the game makes a new one");
        assertEquals(portal(128, 64, 0), PortalLinks.exit(false, 0, 64, 0, List.of(portal(128, 64, 0))));
        assertNull(PortalLinks.exit(false, 0, 64, 0, List.of(portal(129, 64, 0))));
        assertEquals(portal(0, 300, 0), PortalLinks.exit(false, 0, 10, 0, List.of(portal(0, 300, 0))), "no limit on height");
    }

    @Test
    void aPortalLeadsSomewhereOnlyWhenItDoesFromEverywhereOneCanStandInIt() {
        var here = portal(0, 64, 0);
        assertTrue(PortalLinks.leads(here, true, portal(3, 64, 0), List.of(portal(3, 64, 0), portal(-9, 64, 0))));
        // from the one end of it this one, from the other end that one
        assertFalse(PortalLinks.leads(portal(7, 64, 0), true, portal(-4, 64, 0), List.of(portal(-4, 64, 0), portal(4, 64, 0))));
        assertFalse(PortalLinks.leads(here, true, portal(30, 64, 0), List.of(portal(30, 64, 0))));
    }

    /** The bottom and the top of something 250 blocks tall, 20 blocks apart: a second nether portal 17 to the side leads up. */
    @Test
    void fromTheBottomToTheTopThroughTwoNetherPortals() {
        var bottom = portal(0, 64, 0);
        var top = portal(24, 314, 0);
        var overworld = List.of(bottom, top);
        var down = portal(0, 64, 0);
        var up = portal(17, 64, 0);
        var nether = List.of(down, up);
        assertTrue(PortalLinks.leads(bottom, true, down, nether));
        assertTrue(PortalLinks.leads(up, false, top, overworld));
        assertTrue(PortalLinks.leads(top, true, down, nether));
        assertTrue(PortalLinks.leads(down, false, bottom, overworld));
        assertFalse(PortalLinks.leads(portal(10, 64, 0), false, top, overworld), "too close: the bottom one is still nearer");
    }
}
