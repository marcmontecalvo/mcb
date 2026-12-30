package com.vulpine.mcb.core.job;

/** Where a {@link Route} stands, as it tells its agenda: which stops may take the body now. */
public enum Pause {
    /** Mid-unit (a cell half done, a walk with the item in hand): only an {@link Urgency#urgent} stop takes the body. */
    BUSY,
    /** Between units of work: {@link Urgency#AT_BREAK} and {@link Urgency#urgent} stops may start. */
    BREAK,
    /** Nothing to do: every stop may start. */
    IDLE;

    /** A stop of this urgency may start here. */
    public boolean admits(Urgency urgency) {
        return switch (urgency) {
            case DANGER, NOW -> true;
            case AT_BREAK -> this != BUSY;
            case WHEN_IDLE -> this == IDLE;
        };
    }
}
