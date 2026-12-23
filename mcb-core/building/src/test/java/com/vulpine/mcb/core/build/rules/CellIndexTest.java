package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CellIndexTest {
    @Test
    void answersWhatAMapDoes() {
        Random random = new Random(7);
        for (int n : new int[] {0, 1, 7, 8, 9, 5000}) {
            Map<Cell, Integer> want = new HashMap<>();
            Cell[] cells = new Cell[n];
            while (want.size() < n) {
                Cell c = cell(random);
                if (want.putIfAbsent(c, want.size()) == null) cells[want.size() - 1] = c;
            }
            CellIndex index = new CellIndex(cells);
            for (int i = 0; i < n; i++) assertEquals(i, index.of(new Cell(cells[i].x(), cells[i].y(), cells[i].z())));
            for (int i = 0; i < 20000; i++) {
                Cell c = cell(random);
                assertEquals(want.getOrDefault(c, -1), index.of(c), c + " among " + n);
            }
        }
    }

    @Test
    void theCellAtTheOriginIsNotTakenForAFreeSlot() {
        assertEquals(-1, new CellIndex(new Cell[] {new Cell(1, 0, 0)}).of(new Cell(0, 0, 0)));
        assertEquals(0, new CellIndex(new Cell[] {new Cell(0, 0, 0)}).of(new Cell(0, 0, 0)));
    }

    @Test
    void aCellTwiceIsRefused() {
        Cell c = new Cell(3, 4, 5);
        assertThrows(IllegalArgumentException.class, () -> new CellIndex(new Cell[] {c, new Cell(3, 4, 5)}));
    }

    private static Cell cell(Random random) {
        return new Cell(random.nextInt(24) - 12, random.nextInt(24) - 64, random.nextInt(24) - 12);
    }
}
