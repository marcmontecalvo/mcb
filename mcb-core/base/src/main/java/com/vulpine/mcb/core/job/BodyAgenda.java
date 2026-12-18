package com.vulpine.mcb.core.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The one owner of a body's plan: its route (the job's worker, {@link Route}) and the stops others put into it. Anyone
 * may {@link #post} a stop; only the agenda gives the body to it, at a break the stop's {@link Urgency} admits, and
 * gives it back to the route when no other stop is due. One stop runs at a time. Pending stops run by urgency, then
 * deadline, then post order.
 *
 * <p>Every change is a hub event under the body's job id: {@value #REQUESTED}, {@value #DECLINED}, {@value #STARTED},
 * {@value #PREEMPTED}, {@value #ENDED}, {@value #STARVED}, each with {@code body}, {@code kind}, {@code key},
 * {@code from} and {@code urgency}; ended adds {@code status}, {@code reason} and {@code ticks}.
 */
public interface BodyAgenda {
    /** A stop expected to take this long or less keeps the route's claims; past it the route lets go ({@link Route#letGo}). */
    long SHORT_TICKS = 600;
    /** A pending AT_BREAK stop that saw no break this long is told once as {@value #STARVED}. */
    long STARVED_TICKS = 1200;

    String REQUESTED = "stop_requested";
    String DECLINED = "stop_declined";
    String STARTED = "stop_started";
    String PREEMPTED = "stop_preempted";
    String ENDED = "stop_ended";
    String STARVED = "stop_starved";
    /** The route started an action on a body a stop holds; the action failed with {@value #BODY_ON_STOP}. */
    String CONFLICT = "body_conflict";
    String BODY_ON_STOP = "body_on_stop";

    String bodyId();

    /**
     * Puts a stop into the plan. A post with the {@code kind} and {@code key} of a pending or running stop returns that
     * stop's ticket, its urgency raised and its deadline pulled in to the sooner of the two; never a second stop.
     */
    StopTicket post(StopRequest request);

    /**
     * The route's break point, called where it is about to choose its next unit: true when a stop took the body
     * ({@link Route#yieldBody} was called), and the route does nothing for it until {@link Route#rejoin}.
     */
    boolean atBreak(Pause pause, long tick);

    /** The stop that has the body, if any. */
    Optional<StopTicket> current();

    /** The stops waiting, in the order they would run. */
    List<StopTicket> pending();

    /** A stop has the body: the route is away. */
    default boolean away() { return current().isPresent(); }

    /**
     * A requester ends the body's part in its job with a reason (its 2nd identical failure: {@code no_food}): pending
     * stops of the route's job are cancelled, {@link Route#end} is called and an event names {@code from}.
     */
    void endRoute(String reason, String from);

    /** {@code current} (kind, key, from, ticks) and {@code pending} (kind, urgency, waited ticks): JSON-shaped values. */
    Map<String, Object> snapshot();
}
