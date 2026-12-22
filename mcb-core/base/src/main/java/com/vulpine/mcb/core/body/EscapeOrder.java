package com.vulpine.mcb.core.body;

/**
 * One escape: sprint away from every hostile within {@code radius} (new ones too) until none is within
 * {@code clear}, or the time is up. The action fails {@code cornered} when no safe heading is left.
 */
public record EscapeOrder(int radius, int clear, int maxTicks, boolean pearl) {
    public static final int DEFAULT_RADIUS = 24;
    public static final int DEFAULT_CLEAR = 16;
    public static final int DEFAULT_MAX_TICKS = 200;

    /** The mod's own scan, clear distance and time. */
    public static final EscapeOrder DEFAULT = new EscapeOrder(DEFAULT_RADIUS, DEFAULT_CLEAR, DEFAULT_MAX_TICKS);

    /** The default escape that also throws a held ender pearl away from a chaser that keeps up. */
    public static final EscapeOrder PEARLED = new EscapeOrder(DEFAULT_RADIUS, DEFAULT_CLEAR, DEFAULT_MAX_TICKS, true);

    public EscapeOrder(int radius, int clear, int maxTicks) {
        this(radius, clear, maxTicks, false);
    }

    public EscapeOrder {
        if (radius <= 0 || clear <= 0 || maxTicks <= 0) {
            throw new IllegalArgumentException("an escape needs a radius, a clear distance and a time: " + radius + ", " + clear + ", " + maxTicks);
        }
    }
}
