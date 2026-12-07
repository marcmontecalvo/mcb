package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Another job, such as a build, that only owns some cells until it is cancelled. */
final class OwningJob implements Job {
    static final String ID = "build";

    private final Box cells;
    private JobStatus status = JobStatus.RUNNING;

    OwningJob(Box cells) { this.cells = cells; }

    @Override public String id() { return ID; }
    @Override public String kind() { return "build"; }
    @Override public void tick(long tick) { }
    @Override public JobStatus status() { return status; }
    @Override public Map<String, Object> snapshot() { return Map.of(); }
    @Override public void join(Body body) { }
    @Override public void leave(String bodyId) { }
    @Override public void suspend(String bodyId, String reason) { }
    @Override public void resume(String bodyId) { }
    @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
    /** The job ends DONE (the hub sees it on its next tick); what it owned then stays its own. */
    void finish() { status = JobStatus.DONE; }

    @Override public Set<Cell> keeps() {
        Set<Cell> all = new TreeSet<>();
        for (int x = cells.min().x(); x <= cells.max().x(); x++)
            for (int y = cells.min().y(); y <= cells.max().y(); y++)
                for (int z = cells.min().z(); z <= cells.max().z(); z++) all.add(new Cell(x, y, z));
        return all;
    }

    @Override public boolean owns(Cell cell) { return cells.contains(cell); }
}
