package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.job.Task;

/**
 * What the guard layer does with a body once a stop of its own has it: a defence, a meal, a night's sleep, a chore. It
 * begins in the tick the stop takes the body and goes on from the next tick, until it says it is over or something takes
 * the body from it.
 */
abstract class Turn implements Task {
    /** Why it was dropped when its own requester took it back. */
    static final String CANCELLED = "cancelled";

    private final long begun;
    private Status status = Status.RUNNING;
    private String reason = "";

    Turn(long begun) { this.begun = begun; }

    /** One tick of it; false once it is over. */
    abstract boolean goesOn(long tick);

    /** Something took the body: {@code preempted:<kind>}, {@code body_gone}, {@code body_replaced} or {@link #CANCELLED}. */
    abstract void dropped(String why);

    /** The body is gone (it died, or came back as another): there is nothing left to stop on it. */
    static boolean gone(String why) { return why.startsWith("body_"); }

    @Override
    public final Status tick(long tick) {
        if (status == Status.RUNNING && tick > begun && !goesOn(tick)) status = Status.DONE;
        return status;
    }

    @Override public final String reason() { return reason; }
    @Override public final void cancel() { cancel(CANCELLED); }

    @Override
    public final void cancel(String why) {
        if (status != Status.RUNNING) return;
        status = Status.FAILED;
        reason = why;
        dropped(why);
    }
}
