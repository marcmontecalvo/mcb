package com.vulpine.mcb.core.arena.design;

/** Deterministic scatter: the same seed always draws the same points, so a design never changes between runs. */
final class Scatter {
    private static final long MULTIPLIER = 1664525L;
    private static final long INCREMENT = 1013904223L;
    private static final long MASK = 0xFFFFFFFFL;
    private static final double RANGE = 1 << 24;

    private Scatter() {}

    private static long next(long state) {
        return (state * MULTIPLIER + INCREMENT) & MASK;
    }

    /**
     * {@code count} points {x, z, k} within {@code radius} of (cx, cz), uniform over the disc; {@code k} is a free
     * 16-bit draw for choosing a block or a size.
     */
    static int[][] points(long seed, int count, double radius, int cx, int cz) {
        long state = seed & MASK;
        int[][] out = new int[count][];
        for (int i = 0; i < count; i++) {
            state = next(state);
            double angle = (state >> 8) / RANGE;
            state = next(state);
            double distance = Math.sqrt((state >> 8) / RANGE) * radius;
            state = next(state);
            out[i] = new int[] {
                cx + (int) Math.rint(distance * Math.cos(angle * 2 * Math.PI)),
                cz + (int) Math.rint(distance * Math.sin(angle * 2 * Math.PI)),
                (int) (state >> 16)
            };
        }
        return out;
    }
}
