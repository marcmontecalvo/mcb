package com.vulpine.mcb.core.world;

import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * An inclusive box of cells. Iterates bottom layer first, then z, then x: the order a build
 * goes up in, and the same order every run.
 */
public record Box(Cell min, Cell max) implements Iterable<Cell> {
    public Box {
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("box min " + min + " exceeds max " + max);
        }
    }

    /** The box spanning two opposite corners given in any order. */
    public static Box of(Cell a, Cell b) {
        return new Box(
            new Cell(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z())),
            new Cell(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z())));
    }

    /** The smallest box with all these cells in it; there must be one. */
    public static Box around(Collection<Cell> cells) {
        return cells.stream().map(c -> new Box(c, c)).reduce((a, b) -> new Box(
            new Cell(Math.min(a.min.x(), b.min.x()), Math.min(a.min.y(), b.min.y()), Math.min(a.min.z(), b.min.z())),
            new Cell(Math.max(a.max.x(), b.max.x()), Math.max(a.max.y(), b.max.y()), Math.max(a.max.z(), b.max.z())))).orElseThrow();
    }

    public boolean contains(Cell c) {
        return c.x() >= min.x() && c.x() <= max.x()
            && c.y() >= min.y() && c.y() <= max.y()
            && c.z() >= min.z() && c.z() <= max.z();
    }

    /** Whether {@code c} is within {@code range} blocks (straight line) of the nearest cell of the box. */
    public boolean near(Cell c, int range) {
        long dx = Math.max(0, Math.max(min.x() - c.x(), c.x() - max.x()));
        long dy = Math.max(0, Math.max(min.y() - c.y(), c.y() - max.y()));
        long dz = Math.max(0, Math.max(min.z() - c.z(), c.z() - max.z()));
        return dx * dx + dy * dy + dz * dz <= (long) range * range;
    }

    /** Extent along each axis, in cells. */
    public Cell size() {
        return new Cell(max.x() - min.x() + 1, max.y() - min.y() + 1, max.z() - min.z() + 1);
    }

    public long volume() {
        Cell s = size();
        return (long) s.x() * s.y() * s.z();
    }

    public Box grow(int margin) {
        return of(min.offset(-margin, -margin, -margin), max.offset(margin, margin, margin));
    }

    @Override
    public Iterator<Cell> iterator() {
        return new Iterator<>() {
            private int x = min.x(), y = min.y(), z = min.z();
            private boolean done;

            @Override
            public boolean hasNext() {
                return !done;
            }

            @Override
            public Cell next() {
                if (done) throw new NoSuchElementException();
                Cell c = new Cell(x, y, z);
                if (++x > max.x()) {
                    x = min.x();
                    if (++z > max.z()) {
                        z = min.z();
                        if (++y > max.y()) done = true;
                    }
                }
                return c;
            }
        };
    }
}
