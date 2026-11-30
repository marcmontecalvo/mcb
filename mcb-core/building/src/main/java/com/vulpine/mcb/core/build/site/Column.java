package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.world.Cell;

/** An (x, z) column of the site: Python's {@code p[::2]}. */
public record Column(int x, int z) {
    /** The column a cell stands in. */
    public static Column of(Cell c) {
        return new Column(c.x(), c.z());
    }
}
