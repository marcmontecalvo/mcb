package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.Optional;
import java.util.Set;

/**
 * Every body's agenda, held by the hub ({@code JobHub.agendas()}), keyed by body id: a body has one from the time it
 * is attached (on the server) until it is detached, in a job or not. The hub ticks them before its jobs, so a NOW stop
 * wins the tick it is due in; a stop's task is ticked here, never by a job.
 */
public interface BodyAgendas {
    /** The body is here: its agenda starts with {@link Route#NONE}. Attaching it again (a respawn) replaces the body. */
    BodyAgenda attach(Body body);

    /** The body is gone: its stops end DECLINED/FAILED {@code body_gone}; its route is not rejoined. */
    void detach(String bodyId);

    Optional<BodyAgenda> of(String bodyId);

    Set<String> bodies();

    /** The body's job is now this route (on join); {@link Route#NONE} on leave. A running stop keeps the body. */
    void bind(String bodyId, Route route);

    /**
     * The body as its route sees it (D8): reads pass through; while a stop has the body, every action the route starts
     * fails {@value BodyAgenda#BODY_ON_STOP} (a {@value BodyAgenda#CONFLICT} event) and a cancel does nothing. Never null
     * for a body that is attached; the same view each time. {@link IllegalStateException} for one that is not.
     */
    Body view(String bodyId);

    /** One tick: expire, start NOW stops, read {@link Route#pause} for routes that declare no breaks, tick running stops. */
    void tick(long tick);
}
