package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;

/** Another job, such as a build, that only owns some cells. */
final class OwningJob implements Job {
    private final Set<Cell> cells;
    private JobStatus status = JobStatus.RUNNING;

    OwningJob(Set<Cell> cells) { this.cells = cells; }

    @Override public String id() { return "build"; }
    @Override public String kind() { return "build"; }
    @Override public void tick(long tick) {}
    @Override public JobStatus status() { return status; }
    @Override public Map<String, Object> snapshot() { return Map.of(); }
    @Override public void join(Body body) {}
    @Override public void leave(String bodyId) {}
    @Override public void suspend(String bodyId, String reason) {}
    @Override public void resume(String bodyId) {}
    @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
    @Override public boolean owns(Cell cell) { return cells.contains(cell); }
}
