package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;

/**
 * A standing point: the column (x, z) and the floor height the feet rest on. y is fractional on
 * slabs, stairs, carpet and other partial floors (64.5 stands on a bottom slab in cell y 64).
 */
public record Spot(int x, double y, int z) {
    public Spot {
        if (!Double.isFinite(y)) throw new IllegalArgumentException("spot y must be finite: " + y);
    }

    public static Spot of(Cell c) {
        return new Spot(c.x(), c.y(), c.z());
    }

    /** The cell the feet are in. */
    public Cell cell() {
        return new Cell(x, (int) Math.floor(y + 1e-7), z);
    }
}
