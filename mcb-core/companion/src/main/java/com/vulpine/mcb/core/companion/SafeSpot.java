package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.Cell;

/**
 * The place one companion comes back to. Only a healthy, dry stance on the ground is a place to come back to: a
 * shallow-water spot kept as good drowned the body at every later start. The memory follows every good stance; what is
 * written to the file is throttled, and only a changed cell is written. A spawn and a despawn write at once ({@link #keep}).
 * Not thread-safe: the server thread owns it.
 */
public final class SafeSpot {
    /** A stance is good only while the body is at least this healthy (five hearts). */
    public static final double SAFE_HEALTH = 10.0;
    /** The file is written at most this often while the cell changes: ten seconds of ticks. */
    public static final long WRITE_EVERY_TICKS = 200;

    private static final long NEVER = Long.MIN_VALUE / 2;

    private Cell lastGood;
    private Cell written;
    private long writtenTick = NEVER;

    /**
     * Whether a stance is a place to come back to. {@code onGround} is null when the body does not say, which is not
     * airborne.
     */
    public static boolean good(boolean ready, double health, Boolean onGround, boolean inWater) {
        return ready && health >= SAFE_HEALTH && !Boolean.FALSE.equals(onGround) && !inWater;
    }

    /**
     * The body stands in {@code feet}, good or not. A good stance becomes the last good one at once; the cell to write
     * to the file is returned when the throttle allows it and the cell is not what the file holds, else null.
     */
    public Cell offer(long tick, Cell feet, boolean good) {
        if (!good || feet == null) return null;
        lastGood = feet;
        if (feet.equals(written) || tick - writtenTick < WRITE_EVERY_TICKS) return null;
        return mark(tick, feet);
    }

    /** A spawn or a despawn: {@code feet} is the last good cell and is to be written whatever the throttle says. */
    public Cell keep(long tick, Cell feet) {
        lastGood = feet;
        return mark(tick, feet);
    }

    private Cell mark(long tick, Cell feet) {
        written = feet;
        writtenTick = tick;
        return feet;
    }

    /** What the file held when it was read: where to start, not yet a place this body stood; it is not written back. */
    public void loaded(Cell fromFile) {
        written = fromFile;
    }

    /** A spot that did not work (the spawn there timed out): neither the memory nor the file's cell is trusted. */
    public void forget() {
        lastGood = null;
        written = null;
        writtenTick = NEVER;
    }

    /** The newest good cell this body stood in, or null. */
    public Cell lastGood() {
        return lastGood;
    }

    /** The cell the file holds, or null. */
    public Cell written() {
        return written;
    }
}
