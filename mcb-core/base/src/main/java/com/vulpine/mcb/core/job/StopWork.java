package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;

/**
 * What a stop does, made when it starts. It is given its own body only: work that needs another body's progress (a
 * hand-off) reads it through a shared record ({@link Rendezvous}), never through that body. The task is ticked by the
 * agenda until it ends; {@link Task#cancel} is called when the stop is preempted or cancelled.
 */
@FunctionalInterface
public interface StopWork {
    /** The task for this body from now; never null (a stop with nothing to do returns a task already DONE). */
    Task start(Body body, long tick);
}
