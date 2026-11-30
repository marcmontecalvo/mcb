package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** has_exit and traps (no golden): tests/test_build_plan.py's ledge test plus each branch of the rule. */
class ExitsTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String STONE = "minecraft:stone";

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** x, z in [-2, 10) with stone at y = -1: the Python tests' flat_world(hi=10). */
    private static MemoryWorld flat() {
        MemoryWorld w = new MemoryWorld();
        for (int x = -2; x < 10; x++) for (int z = -2; z < 10; z++) w.set(c(x, -1, z), STONE);
        return w;
    }

    @Test
    void aBlockThatTakesTheLastWayOffALedgeTrapsTheBody() {
        // an eave slab 6 above the ground: pots either side, the window behind
        MemoryWorld w = flat();
        Cell ledge = c(2, 6, 1);
        w.set(c(2, 5, 1), PLANKS); // the slab it stands on
        for (int y = 6; y <= 8; y++) {
            w.set(c(1, y, 1), PLANKS).set(c(3, y, 1), PLANKS); // the pots
            w.set(c(2, y, 0), PLANKS); // the wall in front
        }
        w.set(c(2, 8, 1), PLANKS); // the eave above
        w.set(c(2, 5, 2), PLANKS); // the upper floor inside
        Cell window = c(2, 6, 2);
        assertTrue(Exits.hasExit(w, ledge, null), "in through the window");
        assertTrue(Exits.traps(w, ledge, window));
        assertFalse(Exits.traps(w, ledge, c(3, 7, 2)), "a block elsewhere does not");
        w.set(window, PLANKS);
        assertFalse(Exits.traps(w, ledge, c(5, 6, 5)), "already shut in: no worse");
    }

    @Test
    void standingOnScaffoldingIsAClimbDown() {
        MemoryWorld w = flat();
        for (int dx : new int[] {-1, 1}) for (int dz : new int[] {-1, 1}) w.set(c(dx, 5, dz), PLANKS);
        w.set(c(0, 4, 0), ScaffoldGame.BLOCK);
        assertTrue(Exits.hasExit(w, c(0, 5, 0), c(1, 5, 0)));
    }

    @Test
    void aDropOfThreeToGroundIsAWayOffButFourIsNot() {
        MemoryWorld w = flat();
        assertTrue(Exits.hasExit(w, c(0, 3, 0), null), "ground block 4 below the feet: a 3 block fall");
        assertFalse(Exits.hasExit(w, c(0, 4, 0), null), "a 4 block fall is not an exit");
    }

    @Test
    void theFilledCellCountsAsGroundForASideColumn() {
        MemoryWorld w = flat();
        Cell stance = c(0, 8, 0);
        assertFalse(Exits.hasExit(w, stance, null));
        assertTrue(Exits.hasExit(w, stance, c(1, 6, 0)), "the new block is something to land on within the drop");
    }

    @Test
    void waterBelowBreaksTheFall() {
        MemoryWorld w = flat();
        Cell stance = c(0, 8, 0);
        assertFalse(Exits.hasExit(w, stance, null));
        w.set(c(1, 6, 0), "minecraft:water");
        assertTrue(Exits.hasExit(w, stance, null));
    }

    @Test
    void aOneBlockStepUpIsAWayOff() {
        MemoryWorld w = flat();
        Cell stance = c(0, 0, 0);
        // walled in on three sides at head height, a block beside at feet level with room above it
        for (int[] d : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) {
            w.set(c(d[0], 0, d[1]), PLANKS).set(c(d[0], 1, d[1]), PLANKS);
        }
        w.set(c(1, 0, 0), PLANKS); // a step up to the east: feet solid, head and the two above open
        assertTrue(Exits.hasExit(w, stance, null));
        w.set(c(1, 2, 0), PLANKS); // no room to climb onto it
        assertFalse(Exits.hasExit(w, stance, null));
    }

    @Test
    void unknownCellsCountAsOpen() {
        MemoryWorld w = flat();
        Cell stance = c(0, 3, 0);
        assertTrue(Exits.hasExit(w, stance, null));
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) w.unload(c(d[0], -1, d[1]));
        assertFalse(Exits.hasExit(w, stance, null), "ground that is not loaded is not ground");
    }
}
