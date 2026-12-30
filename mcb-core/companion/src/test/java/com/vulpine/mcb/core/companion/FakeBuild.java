package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** A build job that has it all stand on its third tick, or fails then: also for a body that is not beside it. Portals go out as they do in the game. */
final class FakeBuild implements Job {
    private final JobRequest request;
    private final MemoryWorld world;
    private static final double BESIDE = 8;
    private String fails;
    private Body body;
    private JobStatus status = JobStatus.RUNNING;
    private int ticks;

    FakeBuild(JobRequest request, JobContext context, String fails) {
        this.request = request;
        this.world = (MemoryWorld) context.world();
        this.fails = fails;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void tick(long tick) {
        if (++ticks < 3) return;
        Cell start = JobPayload.cell(request.payload().get("origin"), "origin");
        if (fails == null && body.pose().distanceTo(start) > BESIDE) fails = "no_way_to_it";
        status = fails == null ? JobStatus.DONE : JobStatus.FAILED;
        if (fails != null) return;
        var drawing = (Map<String, Object>) request.payload().get("template");
        var size = (List<Integer>) drawing.get("size");
        var palette = (List<String>) drawing.get("palette");
        byte[] raw = Base64.getDecoder().decode((String) drawing.get("blocks"));
        int i = 0;
        for (int y = 0; y < size.get(1); y++) for (int z = 0; z < size.get(2); z++) for (int x = 0; x < size.get(0); x++, i += 2) {
            String state = palette.get(raw[i]);
            Cell c = start.offset(x, y, z);
            if (state.equals("minecraft:structure_void")) continue;
            boolean frame = PortalFrame.obsidian(world.state(c)) && !PortalFrame.obsidian(state);
            world.set(c, state);
            if (!frame) continue;
            for (Cell beside : List.of(c.offset(1, 0, 0), c.offset(-1, 0, 0), c.offset(0, 0, 1), c.offset(0, 0, -1), c.offset(0, 1, 0), c.offset(0, -1, 0))) {
                PortalFrame.joined(beside, world::state).forEach(lit -> world.set(lit, "minecraft:air"));
            }
        }
    }

    @Override public String id() { return request.id(); }
    @Override public String kind() { return "build"; }
    @Override public JobStatus status() { return status; }
    @Override public Map<String, Object> snapshot() { 
        if (fails == null) return Map.of();
        if (!fails.equals("blocked")) return Map.of("stop", "stalled", "stall_reason", fails);
        return Map.of("stop", fails, "stall_reason", "", "deferred", List.of(Map.of("cell", "1,2,3", "reason", "no_stance", "refusals", Map.of("no_line_of_sight", 75))));
    }
    @Override public void join(Body joining) { body = joining; }
    @Override public void leave(String bodyId) { }
    @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
}
