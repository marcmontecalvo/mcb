package com.vulpine.mcb.body;

import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The jobs asked to outlive the server ({@code "survives_restart": true} in the request: a large build). While its bodies
 * are gone such a job is parked in the hub ({@link JobHub#park}); it goes on when one of them is back. Bodies are known
 * here by name, since a body's id lasts one session. The jobs are on disk with the world ({@link ServerProjects}).
 *
 * <p>A body that leaves the server is waited for. One that died is too while others work on: it comes back and helps
 * again, as a player does (one of the live tower stood idle for the rest of the run, December 30); the last one's death
 * ends the job. One that was taken out of the job (a stop, another order) is not waited for. Part of {@link ServerJobs}, on the server thread; free of Minecraft types.
 */
final class LastingJobs {
    /** What a request says to be one of these. */
    static final String FLAG = "survives_restart";

    /** Goes on with the job with this body: starts a parked one, joins a running one. */
    @FunctionalInterface
    interface GoOn {
        /** @throws IllegalStateException the body cannot now */
        void with(JobHub.Parked parked, String jobId, String bodyId);
    }

    private static final class Lasting {
        /** The bodies that work on it, id to name. */
        final Map<String, String> here = new LinkedHashMap<>();
        /** The names of those that left the server and are waited for. */
        final Set<String> away = new TreeSet<>();
        String dimension;
    }

    private final JobHub hub;
    private final ServerJobs.Bodies bodies;
    private final ServerProjects files;
    private final Map<String, Lasting> jobs = new TreeMap<>();

    /** Takes back what the last run of the server saved. */
    LastingJobs(JobHub hub, ServerJobs.Bodies bodies, ServerProjects files) {
        this.hub = hub;
        this.bodies = bodies;
        this.files = files;
        for (var project : files.load()) {
            var job = project.job();
            // it finished after the world was last saved: the world is back to before that, and so is the job
            hub.release(job.id());
            hub.restore(job);
            var lasting = new Lasting();
            lasting.away.addAll(project.names());
            lasting.dimension = job.dimension();
            jobs.put(job.id(), lasting);
            LoggerFactory.getLogger("mcb-body").info("Job {} waits for {} to go on", job.id(), project.names());
        }
    }

    /** A request that asks to last is one the job kind can keep; anything but true or false is refused. */
    static boolean asked(Map<String, Object> payload) {
        Object flag = payload.getOrDefault(FLAG, false);
        if (!(flag instanceof Boolean lasts)) throw com.vulpine.mcb.core.job.JobPayload.bad(FLAG);
        return lasts;
    }

    /** The job has just started. */
    void begun(String jobId, Map<String, Object> payload, List<String> ids) {
        ids.forEach(id -> taken(id, jobId));
        if (!asked(payload)) return;
        var saved = hub.saved(jobId);
        if (saved.isEmpty()) {
            LoggerFactory.getLogger("mcb-body").warn("Job {} asked to outlive a restart and cannot", jobId);
            return;
        }
        var lasting = new Lasting();
        lasting.dimension = saved.get().dimension();
        for (String id : ids) lasting.here.put(id, bodies.name(id));
        jobs.put(jobId, lasting);
        files.write(new ServerProjects.Project(saved.get(), names(lasting)));
    }

    /** A body joined the job. */
    void joined(String jobId, String bodyId) {
        taken(bodyId, jobId);
        var lasting = jobs.get(jobId);
        if (lasting == null) return;
        String name = bodies.name(bodyId);
        lasting.away.remove(name);
        lasting.here.put(bodyId, name);
    }

    /** Somebody gave the body other work or none: no job but {@code by} (null: none) waits for it any more. */
    void taken(String bodyId, String by) {
        String name = bodies.name(bodyId);
        if (name == null) return;
        for (var e : List.copyOf(jobs.entrySet())) {
            if (e.getKey().equals(by) || !e.getValue().away.remove(name)) continue;
            if (e.getValue().away.isEmpty()) hub.unparked(e.getKey(), "stopped"); // false for one that runs: others work on it
        }
    }

    /** Before the hub hears that the body is gone: a job it leaves with nobody, while somebody will be back, is parked. */
    void gone(String bodyId, boolean died) {
        String jobId = hub.jobOf(bodyId).orElse(null);
        var lasting = jobId == null ? null : jobs.get(jobId);
        if (lasting == null) return;
        prune(jobId, lasting);
        String name = lasting.here.remove(bodyId);
        if (name != null && (!died || !lasting.here.isEmpty())) lasting.away.add(name);
        if (lasting.here.isEmpty() && !lasting.away.isEmpty()) hub.park(jobId, died ? "body_died" : "bodies_gone");
    }

    /** Goes on with what waits for a body that is here and free. */
    void tick(Set<String> queued, GoOn goOn) {
        if (jobs.values().stream().allMatch(l -> l.away.isEmpty())) return;
        for (String bodyId : bodies.ready()) {
            if (hub.jobOf(bodyId).isPresent() || queued.contains(bodyId)) continue;
            String name = bodies.name(bodyId);
            for (var e : List.copyOf(jobs.entrySet())) {
                String jobId = e.getKey();
                var lasting = e.getValue();
                if (!lasting.away.contains(name) || !lasting.dimension.equals(bodies.dimension(bodyId))) continue;
                if (goOn(goOn, jobId, lasting, bodyId, name)) break;
            }
        }
    }

    private boolean goOn(GoOn goOn, String jobId, Lasting lasting, String bodyId, String name) {
        var parked = hub.parked().stream().filter(p -> p.id().equals(jobId)).findFirst().orElse(null);
        if (parked == null && !hub.running().contains(jobId)) return false; // over; the next tidy drops it
        try {
            goOn.with(parked, jobId, bodyId);
        } catch (RuntimeException error) {
            if (hub.parked().contains(parked)) { // it is the body that cannot: another crew's now
                LoggerFactory.getLogger("mcb-body").warn("{} does not go on with {}: {}", name, jobId, error.getMessage());
                lasting.away.remove(name);
                if (lasting.away.isEmpty()) hub.unparked(jobId, String.valueOf(error.getMessage()));
            } else if (parked != null) {
                LoggerFactory.getLogger("mcb-body").error("Job {} cannot go on", jobId, error);
                files.setAside(jobId);
                jobs.remove(jobId);
            } else {
                LoggerFactory.getLogger("mcb-body").warn("{} does not rejoin {}: {}", name, jobId, error.getMessage());
                lasting.away.remove(name);
            }
            return false;
        }
        lasting.away.remove(name);
        lasting.here.put(bodyId, name);
        return true;
    }

    /** Ends a job that waits for its bodies; false when none of that id does. */
    boolean giveUp(String jobId, String why) {
        return hub.unparked(jobId, why);
    }

    /**
     * Drops the jobs that are over. A finished one stays on disk until the world is saved: a crash before that brings back
     * the world without its last blocks. One that was stopped or failed must not come back.
     */
    void tidy() {
        var running = Set.copyOf(hub.running());
        var parked = new TreeSet<String>();
        hub.parked().forEach(p -> parked.add(p.id()));
        for (String id : List.copyOf(jobs.keySet())) {
            if (running.contains(id) || parked.contains(id)) continue;
            jobs.remove(id);
            boolean done = hub.snapshot(id).map(s -> JobStatus.DONE.name().equals(s.get("status"))).orElse(false);
            if (!done) files.delete(id);
        }
    }

    /** Beside the world, as it is saved. */
    void save() {
        var parked = new HashMap<String, JobHub.Parked>();
        hub.parked().forEach(p -> parked.put(p.id(), p));
        var out = new ArrayList<ServerProjects.Project>();
        for (var e : List.copyOf(jobs.entrySet())) {
            prune(e.getKey(), e.getValue());
            var job = parked.containsKey(e.getKey()) ? parked.get(e.getKey()) : hub.saved(e.getKey()).orElse(null);
            if (job != null) out.add(new ServerProjects.Project(job, names(e.getValue())));
        }
        files.save(out);
    }

    /** The server stops: they wait for the next one. */
    void parkAll(String why) {
        for (var e : jobs.entrySet()) {
            prune(e.getKey(), e.getValue());
            if (!hub.park(e.getKey(), why)) continue;
            e.getValue().away.addAll(e.getValue().here.values());
            e.getValue().here.clear();
        }
        save();
    }

    /** {@code [{id, kind, dimension, waits_for}]}: the jobs that wait for a body, and the names of those that can go on. */
    List<Map<String, Object>> index() {
        var out = new ArrayList<Map<String, Object>>();
        for (var job : hub.parked()) {
            var one = new LinkedHashMap<String, Object>();
            one.put("id", job.id());
            one.put("kind", job.kind());
            one.put("dimension", job.dimension());
            one.put("waits_for", jobs.containsKey(job.id()) ? List.copyOf(jobs.get(job.id()).away) : List.of());
            out.add(one);
        }
        return out;
    }

    /** A body that is no longer in the job (it was taken out, or stalled) has no part in it after a restart. */
    private void prune(String jobId, Lasting lasting) {
        lasting.here.keySet().removeIf(id -> !jobId.equals(hub.jobOf(id).orElse(null)));
    }

    private static Set<String> names(Lasting lasting) {
        var out = new TreeSet<>(lasting.away);
        out.addAll(lasting.here.values());
        return out;
    }
}
