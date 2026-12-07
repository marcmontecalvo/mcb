package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Sequence;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The {@code script} job kind, for testing the job wiring on live bodies: each body runs its own list of steps in
 * order (reach-and-break, reach-and-place, reach-and-peek a container), each a {@link WalkThenAct}, chained by a
 * {@link Sequence} that stops at the first failure. Payload: {@code {"steps": {"<body>": [step, ...]}}}, a step is
 * {@code {"do":"break"|"place"|"peek", "pos":[x,y,z], "state": "<blockstate>" (place only)}}. A body that joins runs
 * its listed steps from the start; a body with none listed is done at once. The job ends when no member is still
 * running: DONE when every finished script succeeded, FAILED otherwise (also when every body left first).
 */
final class ScriptJob implements Job {
    static final String KIND = "script";
    private static final int MAX_STEPS = 256;
    /** A run whose body the guard has: its steps are not driven. */
    private static final String SUSPENDED = "SUSPENDED";

    record Step(String verb, Cell pos, String state) {}

    /** One body's run; {@code results} grows as steps end. */
    private static final class Run {
        final List<Step> steps;
        final List<Map<String, Object>> results = new ArrayList<>();
        Body body;
        Sequence sequence;
        String status = "RUNNING";
        String reason = "";

        Run(List<Step> steps) { this.steps = steps; }
    }

    /** Changes of the watched box kept in the snapshot; later ones are only counted. */
    static final int MAX_CHANGES = 256;

    private final String id;
    private final Map<String, List<Step>> scripts;
    private final boolean hold;
    private final Map<String, Run> runs = new LinkedHashMap<>();
    private final List<List<Object>> changes = new ArrayList<>();
    private int changesDropped;
    private JobStatus status = JobStatus.RUNNING;
    private String why = "";

    private ScriptJob(String id, Map<String, List<Step>> scripts, boolean hold) {
        this.id = id;
        this.scripts = scripts;
        this.hold = hold;
    }

    /**
     * Also in the payload: {@code "watch": [[x0,y0,z0],[x1,y1,z1]]} records every block change in that box in the
     * snapshot ({@code changes [[x,y,z,old,new]]}), and {@code "hold": true} keeps the job running after the scripts
     * end, until {@code job_cancel}: what a live check needs to watch the change feed and the job-body rules.
     */
    static ScriptJob create(JobRequest request, JobContext context) {
        var payload = request.payload();
        var raw = JobPayload.object(payload.getOrDefault("steps", Map.of()), "steps");
        var scripts = new TreeMap<String, List<Step>>();
        raw.forEach((body, list) -> {
            var steps = new ArrayList<Step>();
            for (var item : JobPayload.list(list, "steps." + body, MAX_STEPS)) steps.add(step(JobPayload.object(item, "step")));
            scripts.put(body, List.copyOf(steps));
        });
        var holdRaw = payload.getOrDefault("hold", false);
        if (!(holdRaw instanceof Boolean hold)) throw JobPayload.bad("hold");
        var job = new ScriptJob(request.id(), scripts, hold);
        if (payload.containsKey("watch")) {
            var corners = JobPayload.list(payload.get("watch"), "watch", 2);
            if (corners.size() != 2) throw JobPayload.bad("watch");
            var box = com.vulpine.mcb.core.world.Box.of(JobPayload.cell(corners.get(0), "watch"), JobPayload.cell(corners.get(1), "watch"));
            context.watch(box, job::changed);
        }
        return job;
    }

    private void changed(Cell c, String oldState, String newState) {
        if (changes.size() >= MAX_CHANGES) { changesDropped++; return; }
        changes.add(List.of(c.x(), c.y(), c.z(), oldState == null ? "" : oldState, newState));
    }

    static Step step(Map<String, Object> raw) {
        String verb = JobPayload.text(raw, "do");
        if (!Set.of("break", "place", "peek").contains(verb)) throw JobPayload.bad("do");
        Cell pos = JobPayload.cell(raw.get("pos"), "pos");
        String state = null;
        if (verb.equals("place")) {
            try { state = BlockState.canonical(JobPayload.text(raw, "state")); }
            catch (IllegalArgumentException e) { throw JobPayload.bad("state"); }
        } else if (raw.containsKey("state")) throw JobPayload.bad("state");
        return new Step(verb, pos, state);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        var run = new Run(scripts.getOrDefault(body.id(), List.of()));
        run.body = body;
        sequence(run, 0);
        runs.put(body.id(), run);
    }

    /** The run's steps from the {@code from}th on, as one sequence. */
    private static void sequence(Run run, int from) {
        var tasks = new ArrayList<Task>();
        for (var step : run.steps.subList(from, run.steps.size())) tasks.add(new Recorded(run, step, walkThenAct(run.body, step)));
        run.sequence = new Sequence(tasks);
    }

    /** The step under way is given up (the hub cancels the body's action); the finished steps and their results stay. */
    @Override
    public void suspend(String bodyId, String reason) {
        var run = runs.get(bodyId);
        if (run == null || !run.status.equals("RUNNING")) return;
        run.sequence.cancel();
        run.status = SUSPENDED;
    }

    /** The script goes on from the step that was given up, as a joiner would run it. */
    @Override
    public void resume(String bodyId) {
        var run = runs.get(bodyId);
        if (run == null || !run.status.equals(SUSPENDED)) return;
        sequence(run, Math.min(run.results.size(), run.steps.size()));
        run.status = "RUNNING";
    }

    private static WalkThenAct walkThenAct(Body body, Step step) {
        return switch (step.verb()) {
            case "break" -> new WalkThenAct(body, Goal.reachToBreak(step.pos()), b -> b.breakBlock(step.pos()));
            case "place" -> new WalkThenAct(body, Goal.reachToPlace(step.pos(), step.state()),
                    b -> b.placeBlock(step.pos(), step.state()));
            default -> new WalkThenAct(body, Goal.reachToUse(step.pos()),
                    b -> b.container(step.pos(), Body.ContainerOp.PEEK, Map.of()));
        };
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        for (var run : runs.values()) {
            if (!run.status.equals("RUNNING")) continue;
            switch (run.sequence.tick(tick)) {
                case RUNNING -> { }
                case DONE -> run.status = "DONE";
                case FAILED -> { run.status = "FAILED"; run.reason = run.sequence.reason(); }
            }
        }
        if (hold || runs.values().stream().anyMatch(r -> r.status.equals("RUNNING") || r.status.equals(SUSPENDED))) return;
        boolean failed = runs.values().stream().anyMatch(r -> r.status.equals("FAILED"));
        boolean finished = runs.values().stream().anyMatch(r -> r.status.equals("DONE"));
        status = !failed && finished ? JobStatus.DONE : JobStatus.FAILED;
        if (status == JobStatus.FAILED) why = failed ? "step_failed" : "no_workers";
    }

    @Override
    public void leave(String bodyId) {
        var run = runs.get(bodyId);
        if (run == null || !(run.status.equals("RUNNING") || run.status.equals(SUSPENDED))) return;
        run.sequence.cancel();
        run.status = "LEFT";
    }

    @Override
    public void cancel(String reason) {
        if (status.terminal()) return;
        for (var run : runs.values()) {
            if (run.status.equals("RUNNING") || run.status.equals(SUSPENDED)) { run.sequence.cancel(); run.status = "CANCELLED"; }
        }
        status = JobStatus.CANCELLED;
        why = reason;
    }

    @Override
    public Map<String, Object> snapshot() {
        var bodies = new LinkedHashMap<String, Object>();
        runs.forEach((body, run) -> {
            var entry = new LinkedHashMap<String, Object>();
            entry.put("status", run.status);
            entry.put("reason", run.reason);
            entry.put("steps", run.steps.size());
            entry.put("done", run.results.stream().filter(r -> "DONE".equals(r.get("status"))).count());
            entry.put("results", List.copyOf(run.results));
            bodies.put(body, entry);
        });
        var out = new LinkedHashMap<String, Object>();
        out.put("why", why);
        out.put("bodies", bodies);
        out.put("changes", List.copyOf(changes));
        out.put("changes_dropped", changesDropped);
        return out;
    }

    /** A step that records its outcome (and a peek's contents) in its run when it ends. */
    private static final class Recorded implements Task {
        private final Run run;
        private final Step step;
        private final WalkThenAct task;
        private boolean started, ended;

        Recorded(Run run, Step step, WalkThenAct task) {
            this.run = run;
            this.step = step;
            this.task = task;
        }

        @Override
        public Status tick(long tick) {
            started = true;
            var s = task.tick(tick);
            if (s != Status.RUNNING) record(s);
            return s;
        }

        @Override public String reason() { return task.reason(); }

        @Override
        public void cancel() {
            task.cancel();
            if (started) record(Status.FAILED);
        }

        private void record(Status s) {
            if (ended) return;
            ended = true;
            var result = new LinkedHashMap<String, Object>();
            result.put("do", step.verb());
            result.put("pos", JobPayload.cellList(step.pos()));
            result.put("status", s.name());
            result.put("reason", task.reason());
            Action act = task.act();
            if (act != null) {
                result.put("detail", act.detail());
                if (step.verb().equals("peek") && act.status() == Action.Status.DONE) result.put("items", act.items());
            }
            run.results.add(result);
        }
    }
}
