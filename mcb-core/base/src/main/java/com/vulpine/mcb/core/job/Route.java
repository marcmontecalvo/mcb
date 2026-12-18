package com.vulpine.mcb.core.job;

/**
 * A body's own plan, as its agenda sees it: the worker of the job the body is in. The agenda takes the body from it for a
 * stop and gives it back; nothing else does. A worker declares its break points by calling
 * {@link BodyAgenda#atBreak} where it is about to choose its next unit; {@link #pause} is read only for a route that
 * does not (and for NOW stops, which never wait).
 */
public interface Route {
    /** A body in no job: always idle, every stop starts at once. */
    Route NONE = new Route() {
        @Override public Pause pause() { return Pause.IDLE; }
        @Override public void yieldBody(StopTicket stop) { }
        @Override public void letGo(String reason) { }
        @Override public void rejoin(StopTicket last) { }
        @Override public void end(String reason) { }
    };

    /** Where it stands now. */
    Pause pause();

    /**
     * A stop has the body from now: forget the unit in flight (the agenda cancels the body's action afterwards) and
     * drive the body no more, but keep the claims and every count; stall watch, idle time and share-done wait.
     */
    void yieldBody(StopTicket stop);

    /**
     * The stop is long (or has run past {@link BodyAgenda#SHORT_TICKS}): give back the work only this body held (a claim,
     * a deposit, an assignment) as a worker that stalls does. Called at most once per absence.
     */
    void letGo(String reason);

    /**
     * The body is back: decide afresh from where it stands now (replan, not retrace); the stall window starts again.
     * {@code last} is the last stop it ran.
     */
    void rejoin(StopTicket last);

    /** A requester ended the body's part in the job ({@link BodyAgenda#endRoute}): stop as with a stall, naming the reason. */
    void end(String reason);

    /**
     * True for a route that calls {@link BodyAgenda#atBreak} at each of its break points: the agenda then starts AT_BREAK
     * and WHEN_IDLE stops only there. False: the agenda reads {@link #pause} every tick instead.
     */
    default boolean declaresBreaks() { return false; }

    /** False while the route fights for this body itself (an arena attack): a NOW stop from outside is declined. */
    default boolean guarded() { return true; }
}
