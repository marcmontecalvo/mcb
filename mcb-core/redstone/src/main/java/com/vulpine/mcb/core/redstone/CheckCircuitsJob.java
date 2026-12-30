package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.creative.Airways;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.redstone.purpose.Purpose;
import com.vulpine.mcb.core.redstone.purpose.Purposes;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Kind {@code check_circuits}: the template, origin, rotation and mirror of a {@code build}, and {@code ticks?} to watch. Its
 * bodies stay where they are while the redstone of what was built there is compared with the drawing ({@link Circuits}). DONE
 * when it has looked, whatever it saw: {@code as_drawn} and {@code circuits} in the snapshot say that. With {@code use: true} they then
 * use its levers and buttons ({@link SwitchTrials}), which {@code switches} tells of. {@code purposes} says what each machine is for
 * ({@link Purposes}); with {@code prove: true} the bodies find out whether it does that, and with {@code slow: true} they wait for what has to grow, too.
 */
public final class CheckCircuitsJob implements Job {
    public static final String KIND = "check_circuits";
    private static final int TICKS = 100, MOST = 1_200;

    private final String id;
    private final Circuits circuits;
    private final Map<Cell, String> plan;
    private final WorldView world;
    private final List<Body> bodies = new ArrayList<>();
    private final Set<String> suspended = new HashSet<>();
    private boolean using;
    private Supplier<ReachWorld> blocks;
    private Airways airways;
    private SwitchTrials trials;
    private List<Purpose> purposes = List.of();
    private PurposeTrials proofs;
    private Scene scene;
    private boolean proving, slow, used;
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private Map<String, Object> seen;
    private boolean asDrawn;

    /** @param plan the drawing's blocks where they stand in the world */
    public CheckCircuitsJob(String id, Map<Cell, String> plan, WorldView world, int ticks) {
        this.id = id;
        this.plan = plan;
        this.world = world;
        this.circuits = new Circuits(plan, world, ticks);
    }

    /**
     * Afterwards the bodies use every lever and button that belongs to a machine, too. {@code blocks}: the world as it is at
     * the moment, for the creative ones, which fly there.
     */
    public CheckCircuitsJob usingSwitches(Supplier<ReachWorld> blocks) {
        this.blocks = blocks;
        using = true;
        return this;
    }

    /** It also tells what the machines are for. {@code data}: what is in the drawing's blocks and written on them. */
    public CheckCircuitsJob telling(Map<Cell, CellData> data) {
        purposes = Purposes.of(plan, data);
        return this;
    }

    /** The bodies then find out whether they do that. {@code slow}: also where something has to grow first. */
    public CheckCircuitsJob proving(Scene scene, boolean slow, Supplier<ReachWorld> blocks) {
        this.scene = scene;
        this.slow = slow;
        this.blocks = blocks;
        proving = true;
        return this;
    }

    /** What a request says to {@code use}, {@code prove} or {@code slow}. */
    public static boolean asks(Map<String, Object> payload, String what) {
        if (!(payload.getOrDefault(what, false) instanceof Boolean yes)) throw JobPayload.bad(what);
        return yes;
    }

    /** The {@code ticks} of a request. */
    public static int ticks(Map<String, Object> payload) {
        return JobPayload.whole(payload.getOrDefault("ticks", TICKS), "ticks", 1, MOST);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    @Override public void join(Body body) { bodies.add(body); }
    @Override public void suspend(String bodyId, String why) { suspended.add(bodyId); }
    @Override public void resume(String bodyId) { suspended.remove(bodyId); }

    @Override
    public void leave(String bodyId) {
        bodies.removeIf(b -> b.id().equals(bodyId));
        suspended.remove(bodyId);
        if (trials != null) trials.leave(bodyId);
        if (proofs != null) proofs.leave(bodyId);
    }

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
        if (seen == null) {
            circuits.tick();
            if (!circuits.over()) return;
            seen = circuits.report();
            asDrawn = circuits.asDrawn();
            if (using) trials = new SwitchTrials(circuits.operated(), cells(), world, blocks, airways());
        }
        if (trials != null && !used) {
            if (trials.tick(bodies, suspended, tick)) return;
            used = true;
        }
        if (proving && proofs == null) proofs = new PurposeTrials(purposes, cells(), scene, slow, blocks, airways());
        if (proofs == null || !proofs.tick(bodies, suspended, tick)) end(JobStatus.DONE, "");
    }

    /** The ways through the build, and round it as far as the bodies are away. */
    private Airways airways() {
        if (airways == null && blocks != null) {
            Set<Cell> all = cells();
            bodies.forEach(b -> all.add(b.pose().cell()));
            airways = new Airways(Box.around(all).grow(2), blocks);
        }
        return airways;
    }

    private Set<Cell> cells() {
        Set<Cell> out = new HashSet<>();
        plan.forEach((cell, state) -> {
            if (!BlockState.isAir(state)) out.add(cell);
        });
        return out;
    }

    private void end(JobStatus to, String why) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        if (trials != null) trials.cancel();
        if (proofs != null) proofs.cancel();
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stage", status.terminal() ? "ended" : proofs != null ? "proving" : trials != null ? "using" : "watching");
        out.put("detail", status.terminal() ? "" : "how the redstone behaves");
        out.put("reason", reason);
        if (seen != null) {
            out.put("circuits", seen);
            out.put("as_drawn", asDrawn);
            if (!purposes.isEmpty()) out.put("purposes", PurposeTrials.report(purposes, proofs));
            if (trials != null) {
                Map<String, Object> used = new LinkedHashMap<>(trials.report());
                used.put("for_looks", circuits.forLooks());
                out.put("switches", used);
            }
        }
        return out;
    }
}
