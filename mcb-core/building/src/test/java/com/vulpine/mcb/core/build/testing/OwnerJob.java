package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Another job, such as a gather's, that only owns some cells until it is cancelled. {@link #release} lets cells go and
 * moves its stamp, as a job does when what it owns changes.
 */
public final class OwnerJob implements Job {
    public static final String ID = "owner";

    private final Set<Cell> cells;
    private JobStatus status = JobStatus.RUNNING;
    private long version;

    public OwnerJob(Set<Cell> cells) { this.cells = new TreeSet<>(cells); }

    /** The job lets {@code let} go: it no longer owns them, and its stamp moves. */
    public void release(Set<Cell> let) {
        cells.removeAll(let);
        version++;
    }

    /** The cells change without the job letting any go (a block of its own was placed or broken). */
    public void touch() { version++; }

    @Override public String id() { return ID; }
    @Override public String kind() { return "owner"; }
    @Override public void tick(long tick) { }
    @Override public JobStatus status() { return status; }
    @Override public Map<String, Object> snapshot() { return Map.of(); }
    @Override public void join(Body body) { }
    @Override public void leave(String bodyId) { }
    @Override public void suspend(String bodyId, String reason) { }
    @Override public void resume(String bodyId) { }
    @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
    @Override public boolean owns(Cell cell) { return cells.contains(cell); }
    @Override public long cellsVersion() { return version; }
}
