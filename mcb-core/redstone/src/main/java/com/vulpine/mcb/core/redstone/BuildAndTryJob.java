package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.job.DelegatingRoute;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Pause;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A build whose bodies then try what they built: asked for with {@code try: true}. To everyone else it is that build, of the
 * same kind. Of a {@code device} they use the switch ({@link TryDeviceJob}); it is DONE when the device stands and works, and one
 * that does not work makes it FAILED with a {@code stop} that says what was seen. Of a {@code template} they compare the redstone
 * with the drawing ({@link CheckCircuitsJob}), which is told in {@code circuits} and changes nothing about how the job ends.
 */
public final class BuildAndTryJob implements Job {
    private final Job build;
    /** Begun when the device stands: a trial compares with how things were at its start. */
    private final Supplier<? extends Job> trials;
    /** Told once that it stands. */
    private final Runnable stands;
    private boolean stood;
    private Job trial;
    private final Map<String, Body> bodies = new LinkedHashMap<>();

    /** {@code trials}: null when nobody is to try it. */
    BuildAndTryJob(Job build, Runnable stands, Supplier<? extends Job> trials) {
        this.build = build;
        this.stands = stands;
        this.trials = trials;
    }

    /**
     * {@code build} itself, unless {@code request} builds a whole device, which is written into {@code book} when it stands, or
     * asks for a trial. {@code plan}: the drawing where it stands in the world, read when it is needed.
     * {@code blocks}: the world as it is at the moment, for a creative body, which flies to the device.
     */
    public static Job of(Job build, JobRequest request, JobContext context, DeviceBook book, Supplier<Template> plan, Supplier<ReachWorld> blocks) {
        Map<String, Object> payload = request.payload();
        if (!(payload.getOrDefault("try", false) instanceof Boolean wanted)) throw JobPayload.bad("try");
        if (wanted && payload.containsKey("phase")) throw JobPayload.bad("try: not for one phase of a build");
        if (!payload.containsKey("device") && wanted) {
            return new BuildAndTryJob(build, () -> { }, () -> {
                Template drawn = plan.get();
                return new CheckCircuitsJob(request.id(), drawn.cells(), context.world(), CheckCircuitsJob.ticks(Map.of())).telling(drawn.data());
            });
        }
        if (!payload.containsKey("device") || payload.containsKey("phase")) return build;
        Supplier<TryDeviceJob> trials = () -> TryDeviceJob.read(request.id(), payload, context.world(), context.drops()).flying(blocks);
        trials.get(); // a request it cannot read is refused now
        Standing standing = Standing.read(payload);
        return new BuildAndTryJob(build, () -> book.add(context.dimension(), standing), wanted ? trials : null);
    }

    private Job now() {
        return trial != null ? trial : build;
    }

    @Override public String id() { return build.id(); }
    @Override public String kind() { return build.kind(); }
    @Override public JobStatus status() { return trial != null ? trial.status() : build.status() == JobStatus.DONE && !stood ? JobStatus.RUNNING : build.status(); }

    @Override
    public void tick(long tick) {
        now().tick(tick);
        if (stood || build.status() != JobStatus.DONE) return;
        stood = true;
        stands.run();
        if (trials == null) return;
        trial = trials.get();
        bodies.values().forEach(trial::join);
    }

    @Override
    public void join(Body body) {
        bodies.put(body.id(), body);
        now().join(body);
    }

    @Override
    public void leave(String bodyId) {
        bodies.remove(bodyId);
        now().leave(bodyId);
    }

    /** Of the build; a trial has no parts to take. */
    @Override public void part(String bodyId, String part) { if (trial == null) build.part(bodyId, part); }
    @Override public void died(String bodyId, String killedBy) { now().died(bodyId, killedBy); }
    @Override public void cancel(String why) { now().cancel(why); }
    @Override public boolean guarded(String bodyId) { return now().guarded(bodyId); }
    @Override public boolean feeds(String bodyId) { return now().feeds(bodyId); }
    @Override public Optional<Ward> ward(String bodyId) { return now().ward(bodyId); }

    /** The builder's own while it builds; during the trial the body is busy, as in any job without a route, and the trial is told. */
    @Override
    public Optional<Route> route(String bodyId) {
        return build.route(bodyId).map(route -> new DelegatingRoute(() -> trial != null ? new Trying(trial, bodyId) : route));
    }

    private record Trying(Job trial, String bodyId) implements Route {
        @Override public Pause pause() { return Pause.BUSY; }
        @Override public void yieldBody(StopTicket stop) { trial.suspend(bodyId, stop.request().kind()); }
        @Override public void letGo(String reason) { }
        @Override public void rejoin(StopTicket last) { trial.resume(bodyId); }
        @Override public void end(String reason) { }
        @Override public boolean guarded() { return trial.guarded(bodyId); }
    }

    /** What was built is guarded from others while it is tried, too. */
    @Override public boolean owns(Cell cell) { return build.owns(cell); }
    @Override public long cellsVersion() { return build.cellsVersion(); }
    @Override public Set<Cell> keeps() { return build.keeps(); }
    @Override public Optional<Saved> saved() { return build.saved(); }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>(build.snapshot());
        if (trial == null) return out;
        Map<String, Object> tried = trial.snapshot();
        out.put("phase", trial.status().terminal() ? "done" : "trying");
        if (trial instanceof CheckCircuitsJob) {
            for (String told : List.of("circuits", "as_drawn", "purposes")) if (tried.containsKey(told)) out.put(told, tried.get(told));
            return out;
        }
        out.put("trial", tried.get("trial"));
        // with steps nobody could try there is no telling
        if (!trial.status().terminal() || trial.status() == JobStatus.DONE && !((List<?>) tried.get("untried")).isEmpty()) out.put("works", null);
        else out.put("works", trial.status() == JobStatus.DONE);
        out.put("untried", tried.get("untried"));
        if (trial.status() == JobStatus.FAILED) out.put("stop", tried.get("reason") + ": " + tried.get("detail"));
        return out;
    }
}
