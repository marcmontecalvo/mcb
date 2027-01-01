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

    @Test
    void onlyTheLastOfALongWalkIsKept() {
        for (int x = 0; x < 5_000; x++) trails.step("b0", new Cell(x, 65, 0));
        assertFalse(trails.leads("b0", new Cell(0, 65, 0)));
        assertTrue(trails.leads("b0", new Cell(4_999, 65, 0)) && trails.leads("b0", new Cell(4_500, 65, 0)));
        trails.keep(List.of());
        assertTrue(trails.cells().isEmpty());
    }
}
