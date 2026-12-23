package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AmendedCellsTest {
    private static final Cell A = new Cell(0, 0, 0), B = new Cell(1, 0, 0), C = new Cell(2, 0, 0);

    @Test
    void changesOnChangesReadAsOneMapInTheSameOrder() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (Cell c : List.of(C, A, B)) cells.put(c, "stone");
        assertSame(cells, AmendedCells.of(cells, Map.of()));
        assertEquals(Map.of(), AmendedCells.changes(cells));
        Map<Cell, String> once = AmendedCells.of(cells, Map.of(A, "dirt", B, "sand"));
        Map<Cell, String> twice = AmendedCells.of(once, Map.of(A, "air"));
        assertEquals("dirt", once.get(A));
        assertEquals(Map.of(A, "air", B, "sand"), AmendedCells.changes(twice));
        assertEquals(List.of(C, A, B), new ArrayList<>(twice.keySet()));
        assertEquals(List.of("stone", "air", "sand"), new ArrayList<>(twice.values()));
        assertEquals(3, twice.size());
        assertEquals("stone", cells.get(A));
    }
}
