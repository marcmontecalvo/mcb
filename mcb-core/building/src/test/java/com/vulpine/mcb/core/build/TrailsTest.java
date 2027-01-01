package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrailsTest {
    private final Trails trails = new Trails();

    @Test
    void theWayItCameStaysUntilItHasGoneBack() {
        for (int y = 65; y <= 70; y++) trails.step("b0", new Cell(3, y, 0));
        trails.step("b0", new Cell(4, 70, 0));
        assertTrue(trails.leads("b0", new Cell(3, 65, 0)));
        assertTrue(trails.leads("b0", new Cell(4, 69, 0)), "what it stands on");
        assertFalse(trails.leads("b1", new Cell(3, 65, 0)));
        for (int y = 70; y >= 66; y--) trails.step("b0", new Cell(3, y, 0));
        assertFalse(trails.leads("b0", new Cell(4, 69, 0)));
        assertFalse(trails.leads("b0", new Cell(3, 70, 0)));
        assertTrue(trails.leads("b0", new Cell(3, 65, 0)));
    }

    @Test
    void aDetourIsForgotten() {
        for (int x = 0; x <= 5; x++) trails.step("b0", new Cell(x, 65, 0));
        for (int x = 4; x >= 1; x--) trails.step("b0", new Cell(x, 65, 0));
        trails.step("b0", new Cell(1, 65, 1));
        assertFalse(trails.leads("b0", new Cell(5, 65, 0)));
        assertTrue(trails.leads("b0", new Cell(0, 65, 0)));
    }

    /** Ten bots that went about the tower for an hour kept all but a few of its 3,800 scaffolds (live, January 1). */
    @Test
    void aStepFromWhereItWasIsAsGoodAsThere() {
        for (int x = 0; x <= 9; x++) trails.step("b0", new Cell(x, 65, 0));
        for (int z = 1; z <= 5; z++) trails.step("b0", new Cell(9, 65, z));
        for (int x = 8; x >= 3; x--) trails.step("b0", new Cell(x, 65, 5));
        for (int z = 4; z >= 1; z--) trails.step("b0", new Cell(3, 65, z));
        assertFalse(trails.leads("b0", new Cell(9, 65, 3)), "round the block and back to one beside the third cell");
        assertTrue(trails.leads("b0", new Cell(1, 65, 0)));
        assertTrue(trails.leads("b0", new Cell(3, 65, 1)));
    }

    @Test
    void onlyTheLastOfALongWalkIsKept() {
        for (int x = 0; x < 5_000; x++) trails.step("b0", new Cell(x, 65, 0));
        assertFalse(trails.leads("b0", new Cell(0, 65, 0)));
        assertTrue(trails.leads("b0", new Cell(4_999, 65, 0)) && trails.leads("b0", new Cell(4_500, 65, 0)));
        trails.keep(List.of());
        assertTrue(trails.cells().isEmpty());
    }
}
