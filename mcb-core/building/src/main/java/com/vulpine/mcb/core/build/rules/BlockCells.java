package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.NoSuchElementException;

/** The cells of a template that are not air. Nothing is kept per cell. */
final class BlockCells extends AbstractSet<Cell> {
    private final TemplateCells cells;
    private final boolean[] block;
    private int size = -1;

    BlockCells(TemplateCells cells) {
        this.cells = cells;
        block = new boolean[cells.kinds().size()];
        for (int k = 0; k < block.length; k++) block[k] = !States.AIR.contains(States.parse(cells.kinds().get(k)).name());
    }

    private boolean is(int i) {
        return block[cells.kind(i)];
    }

    @Override
    public boolean contains(Object o) {
        int i = o instanceof Cell c ? cells.index(c) : -1;
        return i >= 0 && is(i);
    }

    @Override
    public int size() {
        if (size < 0) {
            int n = 0;
            for (int i = 0, all = cells.size(); i < all; i++) if (is(i)) n++;
            size = n;
        }
        return size;
    }

    @Override
    public Iterator<Cell> iterator() {
        return new Iterator<>() {
            private int next = after(0);

            private int after(int i) {
                while (i < cells.size() && !is(i)) i++;
                return i;
            }

            @Override
            public boolean hasNext() {
                return next < cells.size();
            }

            @Override
            public Cell next() {
                if (!hasNext()) throw new NoSuchElementException();
                Cell c = cells.cell(next);
                next = after(next + 1);
                return c;
            }
        };
    }
}
