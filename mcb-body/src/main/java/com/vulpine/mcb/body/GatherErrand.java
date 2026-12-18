package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.Restock;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The host's {@link Restock}: a gather job (the Java gather unit) over what the build lacks, run on the builder's own
 * body inside the build's job. The gather is not registered with the hub (the body belongs to the build), so the errand
 * ticks it with the build and ends when it does: DONE when it finished, FAILED with the gather's stop reason otherwise.
 * What it gets stays in the body's inventory.
 */
final class GatherErrand implements Restock {
    private final JobFactory gather;
    private final JobContext context;
    private final String buildId;

    /** {@code buildId}: the build the errand is for; the gather runs under its id, so it reads the build's crew stock. */
    GatherErrand(JobFactory gather, JobContext context, String buildId) {
        this.gather = gather;
        this.context = context;
        this.buildId = buildId;
    }

    @Override
    public Task errand(Body body, Map<String, Integer> items, Set<Cell> protectedCells, Set<String> keep) {
        return errand(body, items, protectedCells, keep, Map.of());
    }

    @Override
    public Task errand(Body body, Map<String, Integer> items, Set<Cell> protectedCells, Set<String> keep,
                       Map<String, Integer> reserve) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("want", new TreeMap<>(items));
        payload.put("keep", List.copyOf(new TreeSet<>(keep)));
        var cells = new ArrayList<Object>();
        for (Cell c : new TreeSet<>(protectedCells)) cells.add(List.of(c.x(), c.y(), c.z()));
        payload.put("protected_cells", cells);
        // What the build still places stays in the chests: the gather takes, burns and crafts only what is beyond it.
        var held = new TreeMap<String, Integer>();
        reserve.forEach((item, n) -> { if (n > 0) held.put(item, n); });
        if (!held.isEmpty()) payload.put("reserve", held);
        // What the build lacks, not a gatherer's spares: the build's own logs and pickaxes come from its plan.
        payload.put("starter_tools", true);
        payload.put("carry_logs", 0);
        payload.put("spare_pickaxes", 0);
        var request = new JobRequest(buildId, "gather", payload);
        return new Run(request, body);
    }

    private final class Run implements Task {
        private final JobRequest request;
        private final Body body;
        private Job job;
        private Status status = Status.RUNNING;
        private String reason = "";

        Run(JobRequest request, Body body) {
            this.request = request;
            this.body = body;
        }

        @Override
        public Status tick(long tick) {
            if (status != Status.RUNNING) return status;
            if (job == null) {
                try {
                    job = gather.create(request, context);
                    job.join(body);
                } catch (IllegalArgumentException refused) {
                    return end(Status.FAILED, String.valueOf(refused.getMessage()));
                }
            }
            job.tick(tick);
            JobStatus s = job.status();
            if (!s.terminal()) return status;
            if (s == JobStatus.DONE) return end(Status.DONE, "");
            Object stop = job.snapshot().get("stop");
            return end(Status.FAILED, stop == null ? s.name().toLowerCase() : stop.toString());
        }

        private Status end(Status result, String why) {
            status = result;
            reason = why;
            if (job != null && body != null) job.leave(body.id());
            return status;
        }

        @Override public String reason() { return reason; }

        @Override
        public void cancel() {
            if (status != Status.RUNNING) return;
            if (job != null) job.cancel("cancelled");
            end(Status.FAILED, "cancelled");
        }
    }
}
