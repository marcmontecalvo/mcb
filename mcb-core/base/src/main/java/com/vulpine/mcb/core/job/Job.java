package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Cell;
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

    /**
     * Cells that are this job's to change while it runs: what it builds, keeps or has put up for a while. Other jobs
     * ask {@link JobHub#ownedByOther} before they take a block away.
     */
    default boolean owns(Cell cell) { return false; }

    /**
     * A number that moves whenever the cells this job owns, or the blocks in them, change; never negative. A job waiting
     * on this one reads it through {@link JobHub#cellsStamp} and tries again when it differs from what it saw. 0 for a
     * job whose cells never change.
     */
    default long cellsVersion() { return 0; }
}
