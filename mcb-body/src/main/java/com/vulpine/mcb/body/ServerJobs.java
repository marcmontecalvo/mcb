package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The server's jobs: one mcb-core {@link JobHub} owned beside the {@link BodyHub}, the bridge's {@code job_*} ops, the
 * job events forwarded into the bridge event log and the snapshots {@code GET /jobs} serves. Server thread, except
 * {@link #snapshotJson} and {@link #indexJson}, which read what the server thread last published.
 *
 * <p>Ports keep it free of Minecraft types (tested by {@code ServerJobsTest}): {@link Bodies} resolves body ids to
 * live bodies, {@link Worlds} gives a dimension's live world and change feed, {@link Events} appends to the event log.
 */
final class ServerJobs {
    interface Bodies {
        /** @throws IllegalStateException {@code unknown_body: <id>} or {@code body_not_ready: <id>} */
        Body body(String id);
    }

    interface Worlds {
        /** @throws IllegalArgumentException {@code unknown_dimension: <name>}; null names the overworld */
        WorldView view(String dimension);

        AutoCloseable watch(String dimension, Box box, WorldChanges changes);
    }

    interface Events {
        void emit(String type, Map<String, Object> data);
    }

    static final Set<String> OPS = Set.of("job_start", "job_join", "job_leave", "job_cancel");
    /** Finished jobs whose snapshot GET /jobs still serves. */
    static final int KEEP_FINISHED = 64;
    private static final Gson GSON = new Gson();

    private final JobHub hub = new JobHub();
    private final JobKinds kinds;
    private final Bodies bodies;
    private final Worlds worlds;
    private final Events events;
    private final Map<String, List<AutoCloseable>> watches = new HashMap<>();
    /** Bodies gone (despawned, retired, dead) since the last tick: they leave their job before it ticks again. */
    private final Set<String> departed = new LinkedHashSet<>();
    private Set<String> live = new LinkedHashSet<>();
    private final ArrayDeque<String> finished = new ArrayDeque<>();
    private final Map<String, String> published = new ConcurrentHashMap<>();
    private volatile String index;
    private long cursor;
    /** Leads every GET /jobs reply: a bridge client refuses an answer from another launch. */
    private final String launchId;

    ServerJobs(String launchId, JobKinds kinds, Bodies bodies, Worlds worlds, Events events) {
        this.launchId = launchId;
        this.index = stamped(Map.of("running", List.of(), "finished", List.of()));
        this.kinds = kinds;
        this.bodies = bodies;
        this.worlds = worlds;
        this.events = events;
    }

    static boolean handles(String op) { return OPS.contains(op); }

    Optional<String> jobOf(String bodyId) { return hub.jobOf(bodyId); }

    /** A body that is gone leaves its job at the start of the next tick (never inside the job's own tick). */
    void bodyGone(String bodyId) {
        if (hub.jobOf(bodyId).isPresent()) departed.add(bodyId);
    }

    /** Ticks every job once; called once per server tick, after the bridge requests and before the bodies' tails. */
    void tick(long tick) {
        for (String body : List.copyOf(departed)) {
            hub.jobOf(body).ifPresent(job -> {
                hub.emit(job, "job_body_gone", Map.of("body", body));
                hub.leave(job, body);
            });
        }
        departed.clear();
        hub.tick(tick);
        sync();
    }

    /** One bridge op; replies {@code <op>_done} or {@code <op>_failed} ({@code reason} code, {@code detail}). */
    void handle(String op, Map<String, Object> request, long sequence) {
        String jobId = request.get("job_id") instanceof String s ? s : null;
        try {
            var reply = switch (op) {
                case "job_start" -> start(request);
                case "job_join" -> join(request);
                case "job_leave" -> leave(request);
                case "job_cancel" -> cancel(request);
                default -> throw new IllegalArgumentException("unknown_job_op: " + op);
            };
            reply.put("request_sequence", sequence);
            events.emit(op + "_done", reply);
        } catch (RuntimeException error) {
            var data = new LinkedHashMap<String, Object>();
            data.put("request_sequence", sequence);
            if (jobId != null) data.put("job_id", jobId);
            String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            int colon = message.indexOf(':');
            data.put("reason", colon < 0 ? message : message.substring(0, colon));
            data.put("detail", colon < 0 ? "" : message.substring(colon + 1).strip());
            events.emit(op + "_failed", data);
        }
        sync();
    }

    private Map<String, Object> start(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        String kind = JobPayload.id(request, "kind");
        if (hub.snapshot(id).isPresent()) throw new IllegalStateException("job_exists: " + id);
        var factory = kinds.factory(kind);
        var members = new ArrayList<Body>();
        for (String bodyId : JobPayload.ids(request, "bodies")) members.add(free(bodies.body(bodyId)));
        String dimension = request.get("dimension") instanceof String d ? d : null;
        var view = worlds.view(dimension);
        var context = new JobFactory.Context() {
            @Override public WorldView world() { return view; }

            @Override
            public void watch(Box box, WorldChanges changes) {
                watches.computeIfAbsent(id, key -> new ArrayList<>()).add(worlds.watch(dimension, box, changes));
            }
        };
        try {
            var job = factory.create(new JobFactory.Request(id, kind, request, context));
            hub.start(new GuardedJob(job, (where, error) -> broken(id, where, error)), members);
        } catch (RuntimeException error) {
            closeWatches(id);
            throw error;
        }
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        reply.put("kind", kind);
        reply.put("bodies", members.stream().map(Body::id).toList());
        return reply;
    }

    private Map<String, Object> join(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        String bodyId = JobPayload.id(request, "body");
        hub.join(id, free(bodies.body(bodyId)));
        return reply(id, bodyId);
    }

    private Map<String, Object> leave(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        String bodyId = JobPayload.id(request, "body");
        if (!hub.leave(id, bodyId)) throw new IllegalStateException("not_in_job: " + bodyId + " is not in " + id);
        return reply(id, bodyId);
    }

    private Map<String, Object> cancel(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        String why = request.get("why") instanceof String w && !w.isBlank() ? w : "requested";
        if (!hub.cancel(id, why)) throw new IllegalStateException("no_running_job: " + id);
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        return reply;
    }

    private Body free(Body body) {
        hub.jobOf(body.id()).ifPresent(job -> { throw new IllegalStateException("body_in_job: " + body.id() + " in " + job); });
        return body;
    }

    private static Map<String, Object> reply(String id, String bodyId) {
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        reply.put("body", bodyId);
        return reply;
    }

    private void broken(String jobId, String where, RuntimeException error) {
        LoggerFactory.getLogger("mcb-body").error("Job {} failed in {}", jobId, where, error);
        hub.emit(jobId, "job_error", Map.of("where", where, "error", String.valueOf(error)));
    }

    /** Forwards new job events, ends what ended (its watches close), publishes the snapshots GET /jobs serves. */
    private void sync() {
        for (var event : hub.events(cursor)) {
            var data = new LinkedHashMap<String, Object>();
            data.put("job_id", event.jobId());
            data.put("job_tick", event.tick());
            data.putAll(event.data());
            events.emit(event.type(), data);
        }
        cursor = hub.cursor();
        var running = new LinkedHashSet<>(hub.running());
        var touched = new LinkedHashSet<>(live);
        touched.addAll(running);
        for (String id : touched) {
            hub.snapshot(id).ifPresent(snap -> published.put(id, stamped(snap)));
            if (!running.contains(id)) {
                closeWatches(id);
                finished.addLast(id);
            }
        }
        while (finished.size() > KEEP_FINISHED) published.remove(finished.removeFirst());
        live = running;
        index = stamped(Map.of("running", List.copyOf(running), "finished", List.copyOf(finished)));
    }

    /** {@code {schema_version, launch_id, ...fields}} as JSON, made on the server thread for the HTTP thread. */
    private String stamped(Map<String, Object> fields) {
        var out = new LinkedHashMap<String, Object>();
        out.put("schema_version", 1);
        out.put("launch_id", launchId);
        out.putAll(fields);
        return GSON.toJson(out);
    }

    private void closeWatches(String id) {
        var list = watches.remove(id);
        if (list == null) return;
        for (var watch : list) {
            try { watch.close(); } catch (Exception ignored) { /* closing a watch only unregisters it */ }
        }
    }

    /** The job's latest snapshot as JSON, or null; any thread. */
    String snapshotJson(String id) { return published.get(id); }

    /** {@code {"running": [...], "finished": [...]}}; any thread. */
    String indexJson() { return index; }

    /** The server stops: every job is cancelled and every watch closed. */
    void close() {
        for (String id : hub.running()) hub.cancel(id, "server_stopping");
        sync();
        for (String id : List.copyOf(watches.keySet())) closeWatches(id);
    }
}
