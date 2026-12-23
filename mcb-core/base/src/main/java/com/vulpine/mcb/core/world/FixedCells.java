package com.vulpine.mcb.core.world;

import java.util.AbstractSet;
import java.util.BitSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;

/**
 * A set of cells that never changes, so whoever is given one keeps it instead of copying it, and that can be asked
 * without making a cell. Cells close together (a house, a site) take a bit for each place of the box round them: the
 * 844,297 blocks of the largest build are half a megabyte, where a tree of cells is over fifty.
 */
public abstract sealed class FixedCells extends AbstractSet<Cell> {
    /** Up to this many places of the box for each cell a bit per place is the smaller way. */
    private static final int SPARSE = 256;

    public abstract boolean contains(int x, int y, int z);

    @Override
    public final boolean contains(Object o) {
        return o instanceof Cell c && contains(c.x(), c.y(), c.z());
    }

    /** The same cells, not copied when they are fixed already. */
    public static FixedCells copyOf(Iterable<Cell> cells) {
        if (cells instanceof FixedCells fixed) return fixed;
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        long n = 0;
        for (Cell c : cells) {
            x0 = Math.min(x0, c.x());
            y0 = Math.min(y0, c.y());
            z0 = Math.min(z0, c.z());
            x1 = Math.max(x1, c.x());
            y1 = Math.max(y1, c.y());
            z1 = Math.max(z1, c.z());
            n++;
        }
        if (n == 0) return new Few(new TreeSet<>());
        double places = (1.0 + x1 - x0) * (1.0 + y1 - y0) * (1.0 + z1 - z0);
        if (places > n * (double) SPARSE || places > Integer.MAX_VALUE) {
            TreeSet<Cell> few = new TreeSet<>();
            for (Cell c : cells) few.add(c);
            return new Few(few);
        }
        BoxOfBits out = new BoxOfBits(x0, y0, z0, x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1);
        for (Cell c : cells) out.bits.set(out.at(c.x(), c.y(), c.z()));
        out.count = out.bits.cardinality();
        return out;
    }

    /** These cells without {@code minus}, and with {@code plus}: only those two are copied. */
    public final FixedCells but(Set<Cell> minus, Set<Cell> plus) {
        return minus.isEmpty() && plus.isEmpty() ? this : new Changed(this, minus, plus);
    }

    /** {@code cells} with {@code more}: a layer over cells that are fixed, which may be very many, else a copy. */
    public static FixedCells with(Set<Cell> cells, Set<Cell> more) {
        return copyOf(cells).but(Set.of(), more);
    }

    /** A bit for each place of a box, in the order of the cells. */
    private static final class BoxOfBits extends FixedCells {
        private final int x0, y0, z0, sx, sy, sz;
        private final BitSet bits;
        private int count;

        BoxOfBits(int x0, int y0, int z0, int sx, int sy, int sz) {
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            bits = new BitSet(sx * sy * sz);
        }

        private int at(int x, int y, int z) {
            int dx = x - x0, dy = y - y0, dz = z - z0;
            return dx < 0 || dx >= sx || dy < 0 || dy >= sy || dz < 0 || dz >= sz ? -1 : (dx * sy + dy) * sz + dz;
        }

        @Override
        public boolean contains(int x, int y, int z) {
            int i = at(x, y, z);
            return i >= 0 && bits.get(i);
        }

        @Override
        public int size() {
            return count;
        }

        @Override
        public Iterator<Cell> iterator() {
            return new Iterator<>() {
                private int next = bits.nextSetBit(0);

                @Override
                public boolean hasNext() {
                    return next >= 0;
                }

                @Override
                public Cell next() {
                    if (next < 0) throw new NoSuchElementException();
                    Cell c = new Cell(x0 + next / (sy * sz), y0 + next / sz % sy, z0 + next % sz);
                    next = bits.nextSetBit(next + 1);
                    return c;
                }
            };
        }
    }

    /** Cells far apart. */
    private static final class Few extends FixedCells {
        private final TreeSet<Cell> cells;

        Few(TreeSet<Cell> cells) {
            this.cells = cells;
        }

        @Override
        public boolean contains(int x, int y, int z) {
            return cells.contains(new Cell(x, y, z));
        }

        @Override
        public int size() {
            return cells.size();
        }

        @Override
        public Iterator<Cell> iterator() {
            return java.util.Collections.unmodifiableSet(cells).iterator();
        }
    }

    /** Another set with a few cells changed; {@code minus} has only cells of it, {@code plus} only others. */
    private static final class Changed extends FixedCells {
        private final FixedCells base;
        private final TreeSet<Cell> minus = new TreeSet<>(), plus = new TreeSet<>();

        Changed(FixedCells of, Set<Cell> less, Set<Cell> more) {
            // a layer never lies on another one
            base = of instanceof Changed c ? c.base : of;
            if (of instanceof Changed c) {
                minus.addAll(c.minus);
                plus.addAll(c.plus);
            }
            for (Cell c : less) if (!plus.remove(c) && base.contains(c)) minus.add(c);
            for (Cell c : more) if (!minus.remove(c) && !base.contains(c)) plus.add(c);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            if (minus.isEmpty() && plus.isEmpty()) return base.contains(x, y, z);
            Cell c = new Cell(x, y, z);
            return base.contains(x, y, z) ? !minus.contains(c) : plus.contains(c);
        }

        @Override
        public int size() {
            return base.size() - minus.size() + plus.size();
        }

        /** The changes are what differs: two that lie on the same cells are compared without going through them. */
        @Override
        public boolean equals(Object o) {
            return o instanceof Changed c && c.base == base ? minus.equals(c.minus) && plus.equals(c.plus) : super.equals(o);
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }

        @Override
        public Iterator<Cell> iterator() {
            Iterator<Cell> first = base.iterator(), then = plus.iterator();
            return new Iterator<>() {
                private Cell next = read();

                private Cell read() {
                    while (first.hasNext()) {
                        Cell c = first.next();
                        if (!minus.contains(c)) return c;
                    }
                    return then.hasNext() ? then.next() : null;
                }

                @Override
                public boolean hasNext() {
                    return next != null;
                }

                @Override
                public Cell next() {
                    if (next == null) throw new NoSuchElementException();
                    Cell c = next;
                    next = read();
                    return c;
                }
            };
        }
    }
}
