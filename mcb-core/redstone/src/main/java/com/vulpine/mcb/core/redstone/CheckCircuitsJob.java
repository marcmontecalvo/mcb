package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kind {@code check_circuits}: the template, origin, rotation and mirror of a {@code build}, and {@code ticks?} to watch. Its
 * bodies stay where they are while the redstone of what was built there is compared with the drawing ({@link Circuits}). DONE
 * when it has looked, whatever it saw: {@code as_drawn} and {@code circuits} in the snapshot say that.
 */
public final class CheckCircuitsJob implements Job {
    public static final String KIND = "check_circuits";
    private static final int TICKS = 100, MOST = 1_200;

    private final String id;
    private final Circuits circuits;
    private final List<String> bodies = new ArrayList<>();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private Map<String, Object> seen;
    private boolean asDrawn;

    /** @param plan the drawing's blocks where they stand in the world */
    public CheckCircuitsJob(String id, Map<Cell, String> plan, WorldView world, int ticks) {
        this.id = id;
        this.circuits = new Circuits(plan, world, ticks);
    }

    /** The {@code ticks} of a request. */
    public static int ticks(Map<String, Object> payload) {
        return JobPayload.whole(payload.getOrDefault("ticks", TICKS), "ticks", 1, MOST);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    @Override public void join(Body body) { bodies.add(body.id()); }
    @Override public void leave(String bodyId) { bodies.remove(bodyId); }
    @Override public void suspend(String bodyId, String why) { }
    @Override public void resume(String bodyId) { }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why);
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (bodies.isEmpty()) {
            end(JobStatus.FAILED, "no_bodies");
            return;
        }
        circuits.tick();
        if (!circuits.over()) return;
        seen = circuits.report();
        asDrawn = circuits.asDrawn();
        end(JobStatus.DONE, "");
    }

    private void end(JobStatus to, String why) {
        if (status.terminal()) return;
        status = to;
        reason = why;
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stage", status.terminal() ? "ended" : "watching");
        out.put("detail", status.terminal() ? "" : "how the redstone behaves");
        out.put("reason", reason);
        if (seen != null) {
            out.put("circuits", seen);
            out.put("as_drawn", asDrawn);
        }
        return out;
    }
}
