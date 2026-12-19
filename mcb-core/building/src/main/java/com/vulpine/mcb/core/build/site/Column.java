package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.world.Cell;

/** An (x, z) column of the site: Python's {@code p[::2]}. */
public record Column(int x, int z) {
    /** Mixed like {@link Cell#hashCode}: the record's own (31 * x + z) gives (x, z) and (x + 1, z - 31) one hash. */
    @Override
    public int hashCode() {
        int h = x * 0x9E3779B1 + z * 0xC2B2AE3D;
        return h ^ h >>> 15;
    }

    /** The column a cell stands in. */
    public static Column of(Cell c) {
        return new Column(c.x(), c.z());
    }
}
