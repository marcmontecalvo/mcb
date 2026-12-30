package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Many cells to break are asked about on one look into the bags. */
class BreakCheckTest {
    private static final Cell DIRT = new Cell(0, 64, 0), STONE = new Cell(1, 64, 0), MORE = new Cell(2, 64, 0);

    private static WorkReach reach() {
        SimWorld w = new SimWorld();
        w.set(DIRT, "minecraft:dirt");
        w.set(STONE, ScaffoldingTest.STONE);
        w.set(MORE, ScaffoldingTest.STONE);
        return new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(Map.of(new Cell(0, 65, 0), ScaffoldingTest.STONE)), BuildOptions.defaults()).crew().reach();
    }

    @Test
    void theBagsAreReadOnceForAllCells() {
        int[] read = {0};
        BreakCheck check = new BreakCheck(reach(), () -> {
            read[0]++;
            return List.of(new Inventory(Map.of(), 36), new Inventory(Map.of("minecraft:iron_pickaxe", 1), 36));
        });
        assertEquals(0, read[0]);
        for (Cell c : List.of(DIRT, STONE, MORE, STONE)) assertTrue(check.can(c), c.text());
        assertEquals(1, read[0]);
    }

    @Test
    void whatNeedsAToolIsForWhoeverCarriesOne() {
        BreakCheck check = new BreakCheck(reach(), () -> List.of(Inventory.empty(36)));
        assertTrue(check.can(DIRT));
        assertFalse(check.can(STONE));
        assertFalse(new BreakCheck(reach(), List::of).can(DIRT), "nobody is there");
    }
}
