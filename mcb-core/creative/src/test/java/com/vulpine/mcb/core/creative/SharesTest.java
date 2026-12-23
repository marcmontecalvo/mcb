package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A layer cut into one compact piece for each body. */
class SharesTest {
    private static List<Cell> floor(int w, int d) {
        List<Cell> cells = new ArrayList<>();
        for (Cell cell : Box.of(new Cell(0, 0, 0), new Cell(w - 1, 0, d - 1))) cells.add(cell);
        return cells;
    }

    private static Map<String, Cell> bodies(int n) {
        Map<String, Cell> out = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) out.put("bot" + i, new Cell(-4, 1, i));
        return out;
    }

    @Test
    void everyCellGoesToOneBodyAndAllGetAsMuch() {
        for (int n : new int[] {1, 2, 3, 5, 10}) {
            Map<String, List<Cell>> split = Shares.split(floor(20, 10), bodies(n));
            assertEquals(n, split.size());
            assertEquals(200, split.values().stream().flatMap(List::stream).distinct().count());
            split.values().forEach(cells -> assertTrue(Math.abs(cells.size() - 200 / n) <= 2, split::toString));
        }
    }

    @Test
    void theLongSideIsCutAndEachGetsTheSideItIsOn() {
        Map<String, Cell> bodies = new LinkedHashMap<>();
        bodies.put("east", new Cell(30, 1, 5));
        bodies.put("west", new Cell(-5, 1, 5));
        Map<String, List<Cell>> split = Shares.split(floor(20, 10), bodies);
        assertTrue(split.get("west").stream().allMatch(c -> c.x() < 10));
        assertTrue(split.get("east").stream().allMatch(c -> c.x() >= 10));
    }

    @Test
    void fewerCellsThanBodiesLeavesSomeWithout() {
        Map<String, List<Cell>> split = Shares.split(floor(2, 1), bodies(5));
        assertEquals(5, split.size());
        assertEquals(2, split.values().stream().mapToInt(List::size).sum());
    }
}
