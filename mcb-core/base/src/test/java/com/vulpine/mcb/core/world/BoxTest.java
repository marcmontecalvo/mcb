package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

class BoxTest {
    @Test
    void ofNormalizesCorners() {
        Box box = Box.of(new Cell(3, 5, -1), new Cell(1, 2, 4));
        assertEquals(new Cell(1, 2, -1), box.min());
        assertEquals(new Cell(3, 5, 4), box.max());
    }

    @Test
    void aroundIsTheSmallestBoxWithAllOfThem() {
        assertEquals(Box.of(new Cell(-1, 2, 0), new Cell(4, 5, 7)),
            Box.around(java.util.List.of(new Cell(4, 2, 1), new Cell(-1, 5, 7), new Cell(0, 3, 0))));
        assertThrows(java.util.NoSuchElementException.class, () -> Box.around(java.util.List.of()));
    }

    @Test
    void constructorRejectsInvertedCorners() {
        assertThrows(IllegalArgumentException.class, () -> new Box(new Cell(1, 0, 0), new Cell(0, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> new Box(new Cell(0, 1, 0), new Cell(0, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> new Box(new Cell(0, 0, 1), new Cell(0, 0, 0)));
    }

    @Test
    void nearIsTheStraightLineToTheNearestCell() {
        Box box = Box.of(new Cell(0, 0, 0), new Cell(2, 2, 2));
        assertTrue(box.near(new Cell(1, 1, 1), 0));
        assertFalse(box.near(new Cell(3, 1, 1), 0));
        assertTrue(box.near(new Cell(5, 6, 1), 5));
        assertFalse(box.near(new Cell(5, 6, 3), 5));
        assertTrue(box.near(new Cell(-3, 1, -4), 5));
        assertFalse(box.near(new Cell(1, -6, 1), 5));
    }

    @Test
    void containsIsInclusive() {
        Box box = Box.of(new Cell(0, 0, 0), new Cell(2, 2, 2));
        assertTrue(box.contains(new Cell(0, 0, 0)));
        assertTrue(box.contains(new Cell(2, 2, 2)));
        assertFalse(box.contains(new Cell(3, 1, 1)));
        assertFalse(box.contains(new Cell(1, -1, 1)));
        assertFalse(box.contains(new Cell(1, 1, 3)));
        assertFalse(box.contains(new Cell(-1, 1, 1)));
        assertFalse(box.contains(new Cell(1, 3, 1)));
        assertFalse(box.contains(new Cell(1, 1, -1)));
    }

    @Test
    void sizeAndVolume() {
        Box box = Box.of(new Cell(0, 0, 0), new Cell(1, 2, 3));
        assertEquals(new Cell(2, 3, 4), box.size());
        assertEquals(24, box.volume());
        assertEquals(1, Box.of(new Cell(5, 5, 5), new Cell(5, 5, 5)).volume());
    }

    @Test
    void iteratesBottomUpThenZThenX() {
        List<Cell> cells = new ArrayList<>();
        Box.of(new Cell(0, 0, 0), new Cell(1, 1, 1)).forEach(cells::add);
        assertEquals(List.of(
            new Cell(0, 0, 0), new Cell(1, 0, 0), new Cell(0, 0, 1), new Cell(1, 0, 1),
            new Cell(0, 1, 0), new Cell(1, 1, 0), new Cell(0, 1, 1), new Cell(1, 1, 1)), cells);
    }

    @Test
    void iteratorEndsCleanly() {
        var it = Box.of(new Cell(0, 0, 0), new Cell(0, 0, 0)).iterator();
        assertEquals(new Cell(0, 0, 0), it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    void grownBoxAddsMarginOnEverySide() {
        assertEquals(Box.of(new Cell(-1, -1, -1), new Cell(2, 2, 2)), Box.of(new Cell(0, 0, 0), new Cell(1, 1, 1)).grow(1));
    }
}
