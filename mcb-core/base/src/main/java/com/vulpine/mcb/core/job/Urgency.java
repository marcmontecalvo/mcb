package com.vulpine.mcb.core.job;

/**
 * How soon a stop takes its body from the route ({@link BodyAgenda}). Higher first: {@link #NOW} before
 * {@link #AT_BREAK} before {@link #WHEN_IDLE}.
 */
public enum Urgency {
    /** At the next hub tick, mid-unit: the body's action is cancelled. Danger, starving. */
    NOW,
    /** At the route's next {@link Pause#BREAK} or {@link Pause#IDLE}: eat, a hand-off, a pickup due before despawn. */
    AT_BREAK,
    /** Only when the route has nothing to do ({@link Pause#IDLE}): site drops, tidying. */
    WHEN_IDLE;

    /** The higher of the two (the one that starts sooner). */
    public Urgency max(Urgency other) {
        return ordinal() <= other.ordinal() ? this : other;
    }
}
