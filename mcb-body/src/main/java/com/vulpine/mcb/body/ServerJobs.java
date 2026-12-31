package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobQueue;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldFeed;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The bridge's side of mcb-core's {@link JobHub}: the {@code job_*} ops, the job events forwarded into the bridge event
 * log and the snapshots {@code GET /jobs} serves. A job belongs to its first body's crew ({@link ServerCrews}): it is
 * given that crew's stock, takes no body of another crew, and {@code crew_assign} moves only a body in no job. What a job is (kinds, membership, broken jobs, watches, how long a
 * finished one is kept) is the hub's business. Server thread, except {@link #snapshotJson} and {@link #indexJson},
 * which read what the server thread last published.
 *
 * <p>Ports keep it free of Minecraft types (tested by {@code ServerJobsTest}): {@link Bodies} resolves body ids to
 * live bodies, {@link Worlds} gives a dimension's live world and change feed, {@link Events} appends to the event log.
 */
final class ServerJobs {
    interface Bodies {
        /** @throws IllegalStateException {@code unknown_body: <id>} or {@code body_not_ready: <id>} */
        Body body(String id);

        /** The dimension a held body is in; null when it has no player now. */
        String dimension(String id);

        /** Ends the body's own walk or op, the one no job gave it. */
        void stop(String id, String why);

        /** The held bodies a job could take now (spawned, ready, with a player), by id. */
        List<String> ready();

        /** The name of a held body, which it has in every session; null for one that is not held. */
        String name(String id);
    }

    @FunctionalInterface
    interface Worlds {
        /** @throws IllegalArgumentException {@code unknown_dimension: <name>}; null names the overworld */
        WorldFeed feed(String dimension);
    }

    interface Events {
        void emit(String type, Map<String, Object> data);
    }

    static final Set<String> OPS = Set.of("job_start", "job_join", "job_leave", "job_cancel", "job_stop", "job_release", "crew_assign");
    /** The dimension of a job that names none and has no body to be in. */
    static final String OVERWORLD = "minecraft:overworld";
    private static final Gson GSON = new Gson();

    /** The crew a job belongs to (its first body's) and the dimension its stock is of. */
    private record Owner(String crew, String dimension) {}

    private final JobHub hub;
    private final JobQueue queue;
    private final Bodies bodies;
    private final Worlds worlds;
    private final ServerCrews crews;
    private final Events events;
    /** Those that go on after a restart. */
    private final LastingJobs lasting;
    /** Each job's crew, from when it has started until it is no longer running. */
    private final Map<String, Owner> owners = new TreeMap<>();
    /** The job being started and its crew: its factory reads the stock before the start has succeeded. */
    private JobRequest starting;
    private Owner startingOwner;
    private long tick;
    /** Ticks between two reports of a job that goes on when they are this {@code LONG} (characters); its start, its end and its events are told at once. */
    private static final int REPORT_EVERY = 20, LONG = 10_000;
    /** The jobs that ran when reports were last made: one that has just begun to is told of at once. */
    private final Set<String> reported = new HashSet<>();
    /**
     * Bodies gone (despawned, retired, dead) since the last tick: they leave their job before it ticks again. A death is
     * kept over a plain leave of the same body, so the job hears it as a death.
     */
    private final Map<String, Gone> departed = new LinkedHashMap<>();

    /** How a body went: {@code died}, and what killed it (null when unknown or not a death). */
    private record Gone(boolean died, String killedBy) {}
    /** Finished jobs already published: a finished job's snapshot does not change any more. */
    private final Set<String> closed = new LinkedHashSet<>();
    private final Map<String, String> published = new ConcurrentHashMap<>();
    private volatile String index;
    private long cursor;
    /** Leads every GET /jobs reply: a bridge client refuses an answer from another launch. */
    private final String launchId;

    ServerJobs(String launchId, JobHub hub, Bodies bodies, Worlds worlds, ServerCrews crews, ServerProjects projects, Events events) {
        this.launchId = launchId;
        this.hub = hub;
        this.queue = new JobQueue(hub, this::startQueued);
        this.bodies = bodies;
        this.worlds = worlds;
        this.crews = crews;
        this.events = events;
        hub.onError((job, where, error) -> LoggerFactory.getLogger("mcb-body").error("Job {} failed in {}", job, where, error));
        this.lasting = new LastingJobs(hub, bodies, projects);
        sync();
    }

    static boolean handles(String op) { return OPS.contains(op); }

    Optional<String> jobOf(String bodyId) { return hub.jobOf(bodyId); }

    /**
     * The cell of {@code dimension} is owned by a running job this body does not work for: what its walks leave alone.
     * A body with no job (a goto op) leaves alone what any running job owns.
     */
    boolean ownedByOther(String bodyId, String dimension, Cell cell) {
        return hub.ownedByOther(hub.jobOf(bodyId).orElse(null), dimension, cell);
    }

    /**
     * A body that is gone leaves its job and its agenda at the start of the next tick (never inside a job's own tick); a
     * body in no job may still have an agenda with stops waiting for it.
     */
    void bodyGone(String bodyId) {
        departed.putIfAbsent(bodyId, new Gone(false, null));
    }

    /** A body that died: as {@link #bodyGone}, and its job hears the death and {@code killedBy} first ({@link JobHub#died}). */
    void bodyDied(String bodyId, String killedBy) {
        departed.put(bodyId, new Gone(true, killedBy));
    }

    /** Ticks every job once; called once per server tick, after the bridge requests and before the bodies' tails. */
    void tick(long tick) {
        this.tick = tick;
        crews.tick(tick);
        var gone = new LinkedHashMap<>(departed);
        departed.clear();
        for (var body : gone.entrySet()) {
            lasting.gone(body.getKey(), body.getValue().died());
            if (body.getValue().died()) hub.died(body.getKey(), body.getValue().killedBy());
            else hub.depart(body.getKey());
        }
        hub.tick(tick);
        queue.tick();
        lasting.tick(waiting(), this::goOn);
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
                case "job_stop" -> stop(request);
                case "job_release" -> release(request);
                case "crew_assign" -> assign(request);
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

    /** Starts a job for the server itself (a {@code job_start} request); throws the op's refusals. */
    void begin(Map<String, Object> request) {
        start(request);
        sync();
    }

    /**
     * Has a body work on a running build, out of whatever it does and was going to, or only gives it another part of the one it is on
     * ({@link BuildJob#part}). Refused, nothing has changed.
     */
    void help(String jobId, String bodyId, String part) {
        var body = bodies.body(bodyId);
        if (!hub.jobOf(bodyId).equals(java.util.Optional.of(jobId))) {
            if (!hub.running().contains(jobId)) throw new IllegalStateException("not_running: " + jobId);
            var owner = owners.get(jobId);
            if (owner != null) {
                sameCrew(bodyId, owner.crew());
                String here = bodies.dimension(bodyId);
                if (!owner.dimension().equals(here)) throw new IllegalStateException("other_dimension: the build is in " + owner.dimension());
            }
            stop(bodyId, "replaced");
            hub.join(jobId, body);
            lasting.joined(jobId, bodyId);
        }
        hub.part(bodyId, part);
        sync();
    }

    /**
     * Starts a job: {@code when: "queue"} waits for bodies that are busy, {@code replace: true} takes them out of what they
     * do (their queued jobs too), and without either a busy body refuses it.
     */
    private Map<String, Object> start(Map<String, Object> request) {
        var job = new JobRequest(JobPayload.id(request, "job_id"), JobPayload.id(request, "kind"), request);
        var ids = JobPayload.ids(request, "bodies");
        boolean replace = Boolean.TRUE.equals(request.get("replace"));
        Object when = request.getOrDefault("when", "now");
        if (!when.equals("now") && !when.equals("queue")) throw JobPayload.bad("when");
        boolean wait = when.equals("queue");
        if (wait && replace) throw JobPayload.bad("replace");
        queue.requireNew(job.id());
        LastingJobs.asked(request);
        var reply = new LinkedHashMap<String, Object>();
        if (wait) {
            owner(job, ids); // refused now, not when its turn comes
            reply.put("queued", !queue.add(job, ids));
        } else {
            var members = members(ids);
            var owner = owner(job, ids);
            var feed = feed(job, ids);
            owned(job, owner, () -> {
                if (replace) hub.replace(job, feed, members, "replaced");
                else hub.start(job, feed, members);
            });
            if (replace) ids.forEach(id -> queue.drop(id, "replaced"));
            lasting.begun(job.id(), request, ids);
        }
        reply.put("job_id", job.id());
        reply.put("kind", job.kind());
        reply.put("bodies", ids);
        return reply;
    }

    private boolean startQueued(JobRequest job, List<String> ids) {
        List<Body> members;
        try {
            members = members(ids);
        } catch (IllegalStateException notReady) {
            if (notReady.getMessage().startsWith("body_not_ready")) return false;
            throw notReady;
        }
        var owner = owner(job, ids);
        var feed = feed(job, ids);
        owned(job, owner, () -> hub.start(job, feed, members));
        lasting.begun(job.id(), job.payload(), ids);
        return true;
    }

    /** The bodies some waiting job is for. */
    private Set<String> waiting() {
        var out = new java.util.HashSet<String>();
        for (var entry : queue.entries()) for (Object id : (List<?>) entry.get("bodies")) out.add((String) id);
        return out;
    }

    /** A body that is back goes on with its job: one set aside starts again with it, a running one takes it in. */
    private void goOn(JobHub.Parked parked, String jobId, String bodyId) {
        var body = bodies.body(bodyId);
        if (parked == null) {
            var owner = owners.get(jobId);
            if (owner != null) sameCrew(bodyId, owner.crew());
            hub.join(jobId, body);
            return;
        }
        var owner = new Owner(crews.crewOf(bodyId), parked.dimension());
        var feed = worlds.feed(parked.dimension());
        owned(new JobRequest(jobId, parked.kind(), parked.payload()), owner,
                () -> hub.unpark(jobId, Map.of("bodies", List.of(bodyId)), feed, List.of(body)));
    }

    /**
     * Runs {@code start} with {@code owner} as the job's crew for its factory, and records it once the start has
     * succeeded: a start refused (an id in use, a bad request) leaves every running job's crew as it was.
     */
    private void owned(JobRequest job, Owner owner, Runnable start) {
        starting = job;
        startingOwner = owner;
        try {
            start.run();
            owners.put(job.id(), owner);
        } finally {
            starting = null;
            startingOwner = null;
        }
    }

    /** The job's crew is its first body's (everyone's with none); a body of another crew refuses it. */
    private Owner owner(JobRequest job, List<String> ids) {
        String crew = ids.isEmpty() ? com.vulpine.mcb.core.crew.Crews.DEFAULT : crews.crewOf(ids.getFirst());
        for (String id : ids) sameCrew(id, crew);
        String dimension = job.payload().get("dimension") instanceof String named ? named
                : ids.isEmpty() ? null : bodies.dimension(ids.getFirst());
        return new Owner(crew, dimension == null ? OVERWORLD : dimension);
    }

    private void sameCrew(String bodyId, String crew) {
        String its = crews.crewOf(bodyId);
        if (!its.equals(crew)) throw new IllegalStateException("other_crew: " + bodyId + " is in " + its);
    }

    /** The stock of the job's crew in its dimension: what every job of that crew there reads and writes. */
    com.vulpine.mcb.core.crew.CrewStock stock(JobRequest job) {
        var owner = starting != null && starting.id().equals(job.id()) ? startingOwner : owners.get(job.id());
        if (owner == null) throw new IllegalStateException("no_crew: " + job.id() + " was not started here");
        return crews.stock(owner.crew(), owner.dimension());
    }

    private List<Body> members(List<String> ids) {
        var members = new ArrayList<Body>();
        for (String id : ids) members.add(bodies.body(id));
        return members;
    }

    /** The world the request names, else the one its first body is in. */
    private WorldFeed feed(JobRequest job, List<String> ids) {
        if (job.payload().get("dimension") instanceof String named) return worlds.feed(named);
        return worlds.feed(ids.isEmpty() ? null : bodies.dimension(ids.getFirst()));
    }

    private Map<String, Object> join(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        String bodyId = JobPayload.id(request, "body");
        var body = bodies.body(bodyId);
        var owner = owners.get(id);
        if (owner != null) sameCrew(bodyId, owner.crew());
        hub.join(id, body);
        lasting.joined(id, bodyId);
        return reply(id, bodyId);
    }

    /** {@code crew_assign {body, crew}}: moves a body that is in no job to another crew. */
    private Map<String, Object> assign(Map<String, Object> request) {
        String bodyId = JobPayload.id(request, "body");
        String crew = JobPayload.id(request, "crew");
        bodies.body(bodyId);
        hub.jobOf(bodyId).ifPresent(job -> { throw new IllegalStateException("in_job: " + bodyId + " is in " + job); });
        crews.assign(bodyId, crew);
        var reply = new LinkedHashMap<String, Object>();
        reply.put("body", bodyId);
        reply.put("crew", crew);
        return reply;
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
        if (!hub.cancel(id, why) && !queue.cancel(id, why) && !lasting.giveUp(id, why)) throw new IllegalStateException("no_running_job: " + id);
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        return reply;
    }

    /** {@code job_release {job_id}}: the owner lets go of a finished build's cells; they are no one's from now on. */
    private Map<String, Object> release(Map<String, Object> request) {
        String id = JobPayload.id(request, "job_id");
        int cells = hub.kept().stream().filter(k -> k.id().equals(id)).mapToInt(k -> k.cells().size()).findFirst().orElse(-1);
        if (!hub.release(id) && !lasting.giveUp(id, "released")) throw new IllegalStateException("no_kept_job: " + id);
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        reply.put("cells", Math.max(0, cells));
        return reply;
    }

    private Map<String, Object> stop(Map<String, Object> request) {
        String bodyId = JobPayload.id(request, "body");
        return end(bodyId, request.get("why") instanceof String w && !w.isBlank() ? w : "stop");
    }

    /** Ends whatever one body does and all it was going to: its queued jobs, its part in a job, its own walk or op. */
    Map<String, Object> stop(String bodyId, String why) {
        var ended = end(bodyId, why);
        sync();
        return ended;
    }

    private Map<String, Object> end(String bodyId, String why) {
        var reply = new LinkedHashMap<String, Object>();
        reply.put("body", bodyId);
        reply.put("cancelled", queue.drop(bodyId, why));
        hub.stop(bodyId, why).ifPresent(job -> reply.put("stopped", job));
        lasting.taken(bodyId, null);
        bodies.stop(bodyId, why);
        return reply;
    }

    /** Ends every job, waiting ones too. */
    void stopAll(String why) {
        for (var entry : queue.entries()) queue.cancel((String) entry.get("id"), why);
        for (String id : hub.running()) hub.cancel(id, why);
        sync();
    }

    private static Map<String, Object> reply(String id, String bodyId) {
        var reply = new LinkedHashMap<String, Object>();
        reply.put("job_id", id);
        reply.put("body", bodyId);
        return reply;
    }

    /** Forwards new job events and publishes the snapshots GET /jobs serves: exactly the jobs the hub still knows. */
    private void sync() {
        for (var event : hub.events(cursor)) {
            var data = new LinkedHashMap<String, Object>();
            data.put("job_id", event.jobId());
            data.put("job_tick", event.tick());
            data.putAll(event.data());
            events.emit(event.type(), data);
        }
        cursor = hub.cursor();
        lasting.tidy();
        var running = hub.running();
        var finished = hub.finished();
        var queued = queue.entries();
        for (var entry : queued) queue.snapshot((String) entry.get("id")).ifPresent(snap -> published.put((String) entry.get("id"), stamped(snap)));
        // of a site of 200,000 cells one report takes milliseconds, and nobody reads twenty of them a second
        for (String id : running) if (tick % REPORT_EVERY == 0 || !reported.contains(id) || published.getOrDefault(id, "").length() < LONG) publish(id);
        reported.clear();
        reported.addAll(running);
        for (String id : finished) if (closed.add(id)) publish(id);
        var parked = lasting.index();
        parked.forEach(entry -> publish((String) entry.get("id")));
        closed.retainAll(Set.copyOf(finished));
        var known = new LinkedHashSet<>(running);
        known.addAll(finished);
        queued.forEach(entry -> known.add((String) entry.get("id")));
        parked.forEach(entry -> known.add((String) entry.get("id")));
        published.keySet().retainAll(known);
        owners.keySet().retainAll(Set.copyOf(running));
        index = stamped(Map.of("running", running, "queued", queued, "finished", finished, "kept", keptIndex(), "parked", parked));
        crews.publishDue(tick);
    }

    /** The finished builds whose cells stay owned: {@code [{id, kind, dimension, cells}]}, cells being the count. */
    private List<Map<String, Object>> keptIndex() {
        var out = new java.util.ArrayList<Map<String, Object>>();
        for (var k : hub.kept()) {
            var one = new LinkedHashMap<String, Object>();
            one.put("id", k.id());
            one.put("kind", k.kind());
            one.put("dimension", k.dimension());
            one.put("cells", k.cells().size());
            out.add(one);
        }
        return out;
    }

    private void publish(String id) {
        hub.snapshot(id).ifPresent(snap -> published.put(id, stamped(snap)));
    }

    /** {@code {schema_version, launch_id, ...fields}} as JSON, made on the server thread for the HTTP thread. */
    private String stamped(Map<String, Object> fields) {
        var out = new LinkedHashMap<String, Object>();
        out.put("schema_version", 1);
        out.put("launch_id", launchId);
        out.putAll(fields);
        return GSON.toJson(out);
    }

    /** The job's latest snapshot as JSON, or null; any thread. */
    String snapshotJson(String id) { return published.get(id); }

    /** {@code {"running": [ids], "queued": [{id, kind, bodies, position}], "finished": [ids], "kept": [{id, kind, dimension, cells}], "parked": [{id, kind, dimension, waits_for}]}}; any thread. */
    String indexJson() { return index; }

    /** The world was saved: so are the jobs that go on after a restart. */
    void saved() { lasting.save(); }

    /** The server stops: the jobs that go on after a restart are set aside, every other one is cancelled; their watches close. */
    void close() {
        lasting.parkAll("server_stopping");
        stopAll("server_stopping");
    }
}
