package com.vulpine.mcb.core.job;

/**
 * How soon a stop takes its body from the route ({@link BodyAgenda}). Higher first: {@link #DANGER} before {@link #NOW}
 * before {@link #AT_BREAK} before {@link #WHEN_IDLE}.
 */
public enum Urgency {
    /** As {@link #NOW}, and it takes the body from a NOW stop too: something is about to hurt it. */
    DANGER,
    /** At the next hub tick, mid-unit: the body's action is cancelled. Starving, the night. */
    NOW,
    /** At the route's next {@link Pause#BREAK} or {@link Pause#IDLE}: eat, a hand-off, a pickup due before despawn. */
    AT_BREAK,
    /** Only when the route has nothing to do ({@link Pause#IDLE}): site drops, tidying. */
    WHEN_IDLE;

    /** It waits for no break of the route. */
    public boolean urgent() {
        return this == DANGER || this == NOW;
    }

    /** The higher of the two (the one that starts sooner). */
    public Urgency max(Urgency other) {
        return ordinal() <= other.ordinal() ? this : other;
    }
}
