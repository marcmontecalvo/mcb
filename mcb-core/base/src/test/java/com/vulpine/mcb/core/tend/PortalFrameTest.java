package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PortalFrameTest {
    private final Map<Cell, String> plan = new HashMap<>();

    /** A portal along z, {@code w} by {@code h} inside, its corners left open. */
    private void portal(int w, int h) {
        for (int z = -1; z <= w; z++) for (int y = 0; y <= h + 1; y++) {
            boolean side = z < 0 || z == w, end = y == 0 || y == h + 1;
            if (side && end) continue;
            plan.put(new Cell(5, y, z), side || end ? "minecraft:obsidian" : "minecraft:nether_portal[axis=z]");
        }
    }

    @Test
    void theInsideAndWhatHasToStandRoundIt() {
        portal(2, 3);
        PortalFrame frame = PortalFrame.of(new Cell(5, 3, 1), plan::get).orElseThrow();
        assertEquals(6, frame.inside().size());
        assertEquals(10, frame.border().size());
        assertEquals(new Cell(5, 1, 0), frame.strike());
    }

    @Test
    void aFrameWithAHoleIsNone() {
        portal(4, 5);
        plan.put(new Cell(5, 2, -1), "minecraft:crying_obsidian");
        assertTrue(PortalFrame.of(new Cell(5, 1, 0), plan::get).isEmpty());
    }

    @Test
    void norOneThatIsTooSmallOrNoRectangle() {
        portal(1, 3);
        assertTrue(PortalFrame.of(new Cell(5, 1, 0), plan::get).isEmpty());
        plan.clear();
        portal(3, 3);
        plan.put(new Cell(5, 1, 0), "minecraft:obsidian");
        assertTrue(PortalFrame.of(new Cell(5, 1, 1), plan::get).isEmpty());
    }

    @Test
    void aLitPortalIsAllItsCellsAndKeepsItsObsidian() {
        portal(2, 3);
        plan.put(new Cell(6, 1, 0), "minecraft:stone");
        var lit = PortalFrame.joined(new Cell(5, 2, 1), plan::get);
        assertEquals(6, lit.size());
        assertEquals(16, PortalFrame.kept(lit, plan::get).size());
        assertTrue(PortalFrame.joined(new Cell(6, 1, 0), plan::get).isEmpty());
        assertTrue(PortalFrame.joined(new Cell(50, 1, 0), plan::get).isEmpty());
    }
}
