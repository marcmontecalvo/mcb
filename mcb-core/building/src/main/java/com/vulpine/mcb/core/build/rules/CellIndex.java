package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;

/**
 * Where each cell is in an array of cells. Never changes. One array, a cell's coordinates beside its position, so a
 * lookup reads one place in memory: a crew looks up every cell of a mansion several times a plan.
 */
final class CellIndex {
    private static final int WIDTH = 4;

    /** Slots of x, y, z and the position plus one; zero there is a free slot. */
    private final int[] slots;
    private final int mask;

    CellIndex(Cell[] cells) {
        int size = Integer.highestOneBit(Math.max(8, cells.length)) * 4;
        slots = new int[size * WIDTH];
        mask = size - 1;
        for (int i = 0; i < cells.length; i++) {
            Cell c = cells[i];
            int at = slot(c.x(), c.y(), c.z());
            if (slots[at + 3] != 0) throw new IllegalArgumentException(c + " is there twice");
            slots[at] = c.x();
            slots[at + 1] = c.y();
            slots[at + 2] = c.z();
            slots[at + 3] = i + 1;
        }
    }

    /** The cell's position, -1 when it is not there. */
    int of(Cell c) {
        return of(c.x(), c.y(), c.z());
    }

    int of(int x, int y, int z) {
        return slots[slot(x, y, z) + 3] - 1;
    }

    /** The slot the cell is in, or the free one where it would go. */
    private int slot(int x, int y, int z) {
        for (int s = Cell.hash(x, y, z) & mask;; s = s + 1 & mask) {
            int at = s * WIDTH;
            if (slots[at + 3] == 0 || slots[at] == x && slots[at + 1] == y && slots[at + 2] == z) return at;
        }
    }
}
