package com.vulpine.mcb.core.log;

import java.util.Locale;
import java.util.Set;

/**
 * How much of a body's activity goes into the event ring (and so into the run's log). Logging only: a
 * level never changes what a body does. {@link #LAB} keeps every event; {@link #LIVE} leaves out the
 * per-tick policy sample, which is most of a run's volume. See docs/LOGGING_LEVELS.md.
 *
 * <p>Events the lab's Python side also thins (route_progress and the like) stay in the ring: {@code /mcb
 * status} reads them there to see a stall. Python's {@code log_level.DETAIL_EVENTS} must hold every name
 * in {@link #DROPPED_WHEN_LIVE}; a test keeps the two in step.
 */
public enum LogLevel {
    LAB("lab"),
    LIVE("live");

    private static final Set<String> DROPPED_WHEN_LIVE = Set.of("policy_sample");

    private final String wire;

    LogLevel(String wire) {
        this.wire = wire;
    }

    /** The name a request carries. */
    public String wire() {
        return wire;
    }

    /** True when an event of this type is written at this level. */
    public boolean keeps(String eventType) {
        return this == LAB || !DROPPED_WHEN_LIVE.contains(eventType);
    }

    /** The level named by a request field; absent means {@link #LAB}. */
    public static LogLevel parse(String name) {
        if (name == null || name.isBlank()) {
            return LAB;
        }
        String key = name.strip().toLowerCase(Locale.ROOT);
        for (LogLevel level : values()) {
            if (level.wire.equals(key)) {
                return level;
            }
        }
        throw new IllegalArgumentException("unknown_log_level: " + name);
    }
}
