package com.vulpine.mcb.core.world;

import java.util.Objects;

/**
 * One stack of items lying in the world.
 *
 * @param onGround  it rests on something; false while it falls or floats
 * @param ticksLeft ticks until this stack despawns, {@link #UNLIMITED_LIFETIME} when it never despawns, or
 *                  {@link #UNKNOWN_LIFETIME} when the source did not report it
 */
public record Drop(String uuid, String item, int count, double x, double y, double z, boolean onGround, int ticksLeft) {
    /** Remaining lifetime was not reported by the drop source (caller falls back to world despawn timer). */
    public static final int UNKNOWN_LIFETIME = -1;
    /** Item has an unlimited lifetime and will not despawn on a timer. */
    public static final int UNLIMITED_LIFETIME = Integer.MAX_VALUE;

    public Drop {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(item, "item");
        if (count <= 0) throw new IllegalArgumentException("a drop needs a count: " + count);
        if (ticksLeft < UNKNOWN_LIFETIME) throw new IllegalArgumentException("bad ticksLeft: " + ticksLeft);
    }

    /** One whose lifetime was not reported. */
    public Drop(String uuid, String item, int count, double x, double y, double z, boolean onGround) {
        this(uuid, item, count, x, y, z, onGround, UNKNOWN_LIFETIME);
    }

    /** One at rest whose lifetime was not reported. */
    public Drop(String uuid, String item, int count, double x, double y, double z) {
        this(uuid, item, count, x, y, z, true, UNKNOWN_LIFETIME);
    }

    /** The cell it lies in. */
    public Cell cell() {
        return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }
}
