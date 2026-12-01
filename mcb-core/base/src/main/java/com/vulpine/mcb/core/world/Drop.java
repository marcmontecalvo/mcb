package com.vulpine.mcb.core.world;

import java.util.Objects;

/**
 * One stack of items lying in the world.
 *
 * @param onGround it rests on something; false while it falls or floats
 */
public record Drop(String uuid, String item, int count, double x, double y, double z, boolean onGround) {
    public Drop {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(item, "item");
        if (count <= 0) throw new IllegalArgumentException("a drop needs a count: " + count);
    }

    /** One at rest. */
    public Drop(String uuid, String item, int count, double x, double y, double z) {
        this(uuid, item, count, x, y, z, true);
    }

    /** The cell it lies in. */
    public Cell cell() {
        return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }
}
