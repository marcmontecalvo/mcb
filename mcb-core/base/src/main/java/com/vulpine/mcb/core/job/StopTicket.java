package com.vulpine.mcb.core.job;

/**
 * The requester's handle on one posted stop: it reads how the stop goes (once per tick, as everything here is read) and
 * may cancel or hurry it. The agenda never retries a stop and never refuses a repeat post: deciding to post again, and
 * ending after the 2nd identical failure, is the requester's.
 */
public interface StopTicket {
    enum State {
        /** Waiting for a break that admits it. */
        PENDING,
        /** It has the body. */
        RUNNING,
        DONE,
        /** Its work failed, or it was preempted ({@code preempted:<kind>}) or its partner ended ({@code partner:<reason>}). */
        FAILED,
        /** Never queued: the body is gone, or the route fights for itself ({@link Route#guarded}) and it was NOW. */
        DECLINED,
        /** Its deadline passed before a break admitted it. */
        EXPIRED,
        /** The requester cancelled it. */
        CANCELLED;

        public boolean terminal() {
            return this != PENDING && this != RUNNING;
        }
    }

    /** Unique within the hub, for events. */
    String id();

    String bodyId();

    /** As posted, with the urgency and deadline raised by later posts of the same stop. */
    StopRequest request();

    State state();

    /** Why it ended other than DONE; empty otherwise. */
    String reason();

    /** The tick it started, or -1. */
    long startedAt();

    /** The tick it ended, or -1. */
    long endedAt();

    /** Takes it off the agenda; a running one's task is cancelled and the route gets the body back. Ended: no effect. */
    void cancel();

    /** Raises its urgency (never lowers it); a pending NOW takes the body at the next hub tick. Ended: no effect. */
    void escalate(Urgency urgency);
}
