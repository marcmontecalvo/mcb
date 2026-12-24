package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Kind {@code try_device}: {@code {device, origin: [x, y, z], rotation?: 0|90|180|270, mirror?: false}}. Tries a device that was built
 * there, as a player does: the first body goes to its switch, uses it (or fills its chest) and looks what happens ({@link Trial}). DONE when
 * everything does what the drawing says; FAILED {@code does_not_work} with what was seen instead, or with the body's own
 * reason when it cannot get to the switch.
 */
public final class TryDeviceJob implements Job {
    public static final String KIND = "try_device";
    /** The same failure twice is the end. */
    private static final int TRIES = 2;

    private final String id;
    private final Device device;
    private final Trial trial;
    /** Where parts move or something comes out: nobody stands there. */
    private final Set<Cell> clear = new LinkedHashSet<>();
    private final List<Body> bodies = new ArrayList<>();
    private boolean suspended;
    private WalkThenAct task;
    private int failures;
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "", detail = "";

    public TryDeviceJob(String id, Device device, Cell origin, int rotation, boolean mirror, WorldView world, DropView drops) {
        this.id = id;
        this.device = device;
        Function<String, Cell> at = device.at(origin, rotation, mirror);
        this.trial = new Trial(device, at, world, drops);
        for (String part : device.parts().keySet()) clear.add(at.apply(part));
    }

    /** The job a request asks for; {@code bad_request: <field>} when it names no device or no place. */
    public static TryDeviceJob read(String id, Map<String, Object> payload, WorldView world, DropView drops) {
        Device device;
        try {
            device = Devices.get(JobPayload.text(payload, "device"));
        } catch (IllegalArgumentException unknown) {
            throw JobPayload.bad("device: " + unknown.getMessage());
        }
        int rotation = JobPayload.whole(payload.getOrDefault("rotation", 0), "rotation", 0, 270);
        if (rotation % 90 != 0) throw JobPayload.bad("rotation");
        if (!(payload.getOrDefault("mirror", false) instanceof Boolean mirror)) throw JobPayload.bad("mirror");
        return new TryDeviceJob(id, device, JobPayload.cell(payload.get("origin"), "origin"), rotation, mirror, world, drops);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    @Override public void join(Body body) { bodies.add(body); }

    @Override
    public void leave(String bodyId) {
        if (bodies.isEmpty()) return;
        boolean first = bodies.getFirst().id().equals(bodyId);
        if (first && task != null) task.cancel();
        bodies.removeIf(b -> b.id().equals(bodyId));
        if (first) {
            task = null;
            suspended = false;
        }
    }

    @Override
    public void suspend(String bodyId, String why) {
        if (bodies.isEmpty() || !bodies.getFirst().id().equals(bodyId)) return;
        suspended = true;
        task = null;
    }

    @Override
    public void resume(String bodyId) {
        if (!bodies.isEmpty() && bodies.getFirst().id().equals(bodyId)) suspended = false;
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "");
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (bodies.isEmpty()) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to try it");
            return;
        }
        Trial.Turn turn = trial.turn();
        if (turn != null && !suspended) {
            // taken away right after its click, a body must not click a second time
            if (task == null && trial.moved()) trial.done(Map.of());
            else act(turn, tick);
        }
        if (status.terminal()) return;
        trial.tick();
        if (trial.works()) end(JobStatus.DONE, "", device.title() + " works");
        else if (trial.over()) end(JobStatus.FAILED, "does_not_work", trial.why());
    }

    private void act(Trial.Turn turn, long tick) {
        Cell cell = turn.cell();
        if (task == null) {
            task = new WalkThenAct(bodies.getFirst(), Goal.reachToUse(cell, clear), b -> switch (turn.act()) {
                case USE -> b.useBlock(cell, null);
                case PUT -> b.fill(cell, turn.slots());
                case LOOK -> b.container(cell, Body.ContainerOp.PEEK, Map.of());
            });
        }
        switch (task.tick(tick)) {
            case RUNNING -> { }
            case DONE -> {
                Map<String, Integer> inside = task.act().items();
                task = null;
                failures = 0;
                trial.done(inside);
            }
            case FAILED -> {
                String why = task.reason();
                task = null;
                if (++failures >= TRIES) end(JobStatus.FAILED, why, "cannot " + turn.act().name().toLowerCase(Locale.ROOT) + " at " + cell.text());
            }
        }
    }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        if (task != null) task.cancel();
        task = null;
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("device", device.id());
        out.put("stage", status.terminal() ? "ended" : trial.turn() != null ? "doing" : "watching");
        out.put("detail", status.terminal() ? detail : trial.now());
        out.put("reason", reason);
        out.put("done", trial.report().size());
        out.put("total", device.trial().size());
        out.put("trial", trial.report());
        return out;
    }
}
