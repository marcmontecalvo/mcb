package com.vulpine.mcb.core.job;

import java.util.Objects;

/**
 * A stop someone wants put into a body's plan ({@link BodyAgenda#post}).
 *
 * @param kind        what it is, for logs and stats: {@code eat}, {@code give}, {@code take}, {@code pickup}, {@code defend}
 * @param key         with {@code kind}, what makes two posts the same stop: a second post of a pending or running one
 *                    returns its ticket (urgency raised, deadline pulled in) instead of a second stop
 * @param from        who posted it: a job id, {@code guard}, {@code needs}, {@code chat}
 * @param urgency     how soon it takes the body
 * @param deadline    the tick by which it must have started, or {@link #NO_DEADLINE}; past it, a pending stop ends EXPIRED
 * @param expectTicks how long it should take; up to {@link BodyAgenda#SHORT_TICKS} the route keeps its claims meanwhile
 * @param work        what it does, on that body only
 */
public record StopRequest(String kind, String key, String from, Urgency urgency, long deadline, long expectTicks,
                          StopWork work) {
    public static final long NO_DEADLINE = Long.MAX_VALUE;

    public StopRequest {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(urgency, "urgency");
        Objects.requireNonNull(work, "work");
        if (kind.isBlank()) throw new IllegalArgumentException("kind is blank");
        if (expectTicks < 0) throw new IllegalArgumentException("expectTicks: " + expectTicks);
    }

    /** A short stop with no deadline. */
    public static StopRequest of(String kind, String key, String from, Urgency urgency, StopWork work) {
        return new StopRequest(kind, key, from, urgency, NO_DEADLINE, 0, work);
    }

    public StopRequest withDeadline(long tick) {
        return new StopRequest(kind, key, from, urgency, tick, expectTicks, work);
    }

    public StopRequest expecting(long ticks) {
        return new StopRequest(kind, key, from, urgency, deadline, ticks, work);
    }

    /** It keeps the route's claims while it runs (until it overruns {@link BodyAgenda#SHORT_TICKS}). */
    public boolean isShort() {
        return expectTicks <= BodyAgenda.SHORT_TICKS;
    }
}
