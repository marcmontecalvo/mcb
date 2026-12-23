package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CellListsTest {
    private static final Cell A = new Cell(1, -60, 3), B = new Cell(-7, 64, 0);

    @Test
    void cellsReadBackInOrderAlsoAsDoubles() {
        assertEquals(List.of(1, -60, 3, -7, 64, 0), CellLists.flat(List.of(A, B)));
        assertEquals(List.of(A, B), CellLists.cells(List.of(1.0, -60.0, 3.0, -7.0, 64.0, 0.0), "x"));
        assertEquals(List.of(), CellLists.cells(null, "x"));
    }

    @Test
    void statesAreGroupedAndReadBack() {
        Map<Cell, String> states = Map.of(A, "minecraft:dirt", B, "minecraft:stone");
        assertEquals(states, CellLists.states(CellLists.byState(states), "x"));
        assertEquals(Map.of(), CellLists.states(null, "x"));
    }

    @Test
    void anythingElseIsRefusedByName() {
        for (Object wrong : List.of(List.of(1, 2), List.of("a", 1, 2), List.of(1.5, 1, 2), "text")) {
            assertEquals("bad_saved: holes",
                assertThrows(IllegalArgumentException.class, () -> CellLists.cells(wrong, "holes")).getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> CellLists.map(List.of(), "m"));
        assertThrows(IllegalArgumentException.class, () -> CellLists.map(Map.of(1, 2), "m"));
        assertThrows(IllegalArgumentException.class, () -> CellLists.list("x", "l"));
        assertThrows(IllegalArgumentException.class, () -> CellLists.text(1, "t"));
        assertThrows(IllegalArgumentException.class, () -> CellLists.number("1", "n"));
    }
}
