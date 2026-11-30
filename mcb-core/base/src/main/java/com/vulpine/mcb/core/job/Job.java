package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.Map;

/**
 * Work several bodies (and humans) do together, driven by {@link JobHub#tick}. Membership
 * goes through the hub: a job that drops a worker (stalled) calls {@link JobHub#leave}, which
 * then calls {@link #leave}.
 */
public interface Job {
    String id();

    /** The job type, such as {@code build}. */
    String kind();

    void tick(long tick);

    JobStatus status();

    /** Kind-specific progress (phase, done/total, per-body metrics...), JSON-shaped values only. */
    Map<String, Object> snapshot();

    void join(Body body);

    void leave(String bodyId);

    /** Stop all work; the status reads CANCELLED afterwards. */
    void cancel(String why);
}
