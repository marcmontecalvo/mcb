package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class FixedCellsTest {
    private static Set<Cell> some(long seed, int n, int spread) {
        Random random = new Random(seed);
        Set<Cell> out = new HashSet<>();
        for (int i = 0; i < n; i++) out.add(new Cell(random.nextInt(spread) - 7, random.nextInt(spread) - 60, random.nextInt(spread) - 3));
        return out;
    }

    private static void same(Set<Cell> want, FixedCells got) {
        assertEquals(want.size(), got.size());
        assertEquals(want, got);
        assertEquals(got, want);
        List<Cell> seen = new ArrayList<>(got);
        assertEquals(want.size(), seen.size());
        for (Cell c : seen) {
            assertTrue(want.contains(c));
            for (int[] d : new int[][] {{0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {-1, 0, 0}, {0, -1, 0}, {0, 0, -1}}) {
                Cell n = c.offset(d[0], d[1], d[2]);
                assertEquals(want.contains(n), got.contains(n), n::text);
            }
        }
    }

    @Test
    void holdsWhatItWasGivenCloseTogetherOrFarApart() {
        same(some(1, 400, 9), FixedCells.copyOf(some(1, 400, 9)));
        same(some(2, 50, 100_000), FixedCells.copyOf(some(2, 50, 100_000)));
        same(Set.of(), FixedCells.copyOf(Set.of()));
        same(Set.of(new Cell(-30_000_000, -64, 5), new Cell(29_999_999, 319, -5)),
            FixedCells.copyOf(Set.of(new Cell(-30_000_000, -64, 5), new Cell(29_999_999, 319, -5))));
    }

    @Test
    void cellsComeInTheirOrder() {
        Set<Cell> cells = some(3, 200, 8);
        assertEquals(new ArrayList<>(new TreeSet<>(cells)), new ArrayList<>(FixedCells.copyOf(cells)));
    }

    @Test
    void fixedCellsAreNotCopied() {
        FixedCells cells = FixedCells.copyOf(some(4, 20, 5));
        assertSame(cells, FixedCells.copyOf(cells));
        assertSame(cells, cells.but(Set.of(), Set.of()));
        assertFalse(cells.contains("a cell"));
    }

    @Test
    void aChangeOnAChangeIsStillRight() {
        Set<Cell> want = some(5, 300, 9);
        FixedCells got = FixedCells.copyOf(want);
        for (int round = 0; round < 6; round++) {
            Set<Cell> minus = some(10 + round, 60, 10), plus = some(20 + round, 60, 10);
            want.removeAll(minus);
            want.addAll(plus);
            got = got.but(minus, plus);
            same(want, got);
        }
        same(want, FixedCells.with(want, Set.of()));
    }

    @Test
    void changesOnTheSameCellsAreComparedAlone() {
        FixedCells base = FixedCells.copyOf(some(6, 100, 6));
        Set<Cell> far = Set.of(new Cell(500, 0, 0)), other = Set.of(new Cell(501, 0, 0));
        assertEquals(base.but(Set.of(), far), base.but(Set.of(), far));
        assertEquals(base.but(Set.of(), far).hashCode(), base.but(Set.of(), far).hashCode());
        assertNotEquals(base.but(Set.of(), far), base.but(Set.of(), other));
        assertEquals(base, base.but(Set.of(), far).but(far, Set.of()));
    }

    @Test
    void nobodyChangesThem() {
        for (Set<Cell> cells : List.of(some(7, 30, 5), some(8, 5, 90_000))) {
            FixedCells fixed = FixedCells.copyOf(cells);
            assertThrows(UnsupportedOperationException.class, () -> fixed.add(new Cell(0, 0, 0)));
            var it = fixed.iterator();
            it.next();
            assertThrows(UnsupportedOperationException.class, it::remove);
            while (it.hasNext()) it.next();
            assertThrows(NoSuchElementException.class, it::next);
        }
    }
}
