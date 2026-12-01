package com.vulpine.mcb.core.job;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Jobs that wait for their bodies. A job starts as soon as all its bodies are free and no earlier one waits for any of
 * them; tick it after {@link JobHub#tick}, so a body that was freed starts its next job in the same tick.
 */
public final class JobQueue {
    /** Starts a job whose bodies are free. */
    @FunctionalInterface
    public interface Starter {
        /**
         * @return false when a body cannot work yet (it is respawning): the job waits on
         * @throws RuntimeException the job cannot be started at all; the message is a {@code code: detail}
         */
        boolean start(JobRequest request, List<String> bodies);
    }

    private record Waiting(JobRequest request, Set<String> bodies) { }

    private final JobHub hub;
    private final Starter starter;
    private final List<Waiting> waiting = new ArrayList<>();

    public JobQueue(JobHub hub, Starter starter) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.starter = Objects.requireNonNull(starter, "starter");
    }

    /**
     * Starts the job now when it can, else keeps it.
     *
     * @return true when it started
     * @throws IllegalArgumentException {@code unknown_kind}, or the job cannot be started as it is
     * @throws IllegalStateException {@code job_exists}
     */
    public boolean add(JobRequest request, Collection<String> bodies) {
        if (!hub.kinds().contains(request.kind())) throw new IllegalArgumentException("unknown_kind: " + request.kind());
        if (hub.snapshot(request.id()).isPresent()) throw new IllegalStateException("job_exists: " + request.id());
        requireNew(request.id());
        var entry = new Waiting(request, new LinkedHashSet<>(bodies));
        var ahead = new HashSet<String>();
        waiting.forEach(w -> ahead.addAll(w.bodies));
        if (startable(entry, ahead) && starter.start(request, List.copyOf(entry.bodies))) return true;
        waiting.add(entry);
        hub.emit(request.id(), "job_queued", Map.of("kind", request.kind(), "bodies", List.copyOf(entry.bodies),
            "position", position(entry)));
        return false;
    }

    /** @throws IllegalStateException {@code job_exists}: a job with this id waits */
    public void requireNew(String jobId) {
        if (waiting.stream().anyMatch(w -> w.request.id().equals(jobId))) throw new IllegalStateException("job_exists: " + jobId);
    }

    /** Starts what can start now, the oldest first. */
    public void tick() {
        var ahead = new HashSet<String>();
        for (Waiting entry : List.copyOf(waiting)) {
            if (startable(entry, ahead) && started(entry)) waiting.remove(entry);
            else ahead.addAll(entry.bodies);
        }
    }

    /** True when the entry is done with: the job runs, or it ended before it could. */
    private boolean started(Waiting entry) {
        try {
            return starter.start(entry.request, List.copyOf(entry.bodies));
        } catch (RuntimeException e) {
            String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
            dequeued(entry, "refused");
            hub.unstarted(entry.request, JobStatus.FAILED, message.split(":", 2)[0], message);
            return true;
        }
    }

    private boolean startable(Waiting entry, Set<String> ahead) {
        return entry.bodies.stream().allMatch(b -> !ahead.contains(b) && hub.jobOf(b).isEmpty());
    }

    /** Takes the body out of every waiting job; one that has no body left ends. The ids of those that ended. */
    public List<String> drop(String bodyId, String why) {
        var ended = new ArrayList<String>();
        for (Waiting entry : List.copyOf(waiting)) {
            if (!entry.bodies.remove(bodyId) || !entry.bodies.isEmpty()) continue;
            cancel(entry.request.id(), why);
            ended.add(entry.request.id());
        }
        return ended;
    }

    /** False when the job does not wait here. */
    public boolean cancel(String jobId, String why) {
        for (Waiting entry : List.copyOf(waiting)) {
            if (!entry.request.id().equals(jobId)) continue;
            waiting.remove(entry);
            dequeued(entry, why);
            hub.unstarted(entry.request, JobStatus.CANCELLED, why, why);
            return true;
        }
        return false;
    }

    private void dequeued(Waiting entry, String why) {
        hub.emit(entry.request.id(), "job_dequeued", Map.of("why", why));
    }

    /** The waiting jobs, the oldest first: {@code {id, kind, bodies, position}}. */
    public List<Map<String, Object>> entries() {
        return waiting.stream().map(this::entry).toList();
    }

    /** A waiting job as {@link JobHub#snapshot} shows running ones, with status {@code QUEUED}. */
    public Optional<Map<String, Object>> snapshot(String jobId) {
        return waiting.stream().filter(w -> w.request.id().equals(jobId)).findFirst().map(w -> {
            var out = new LinkedHashMap<>(entry(w));
            Object position = out.remove("position");
            out.put("status", "QUEUED");
            out.put("state", Map.of("stage", "queued", "detail", "waits for its turn", "position", position));
            return Collections.unmodifiableMap(out);
        });
    }

    private Map<String, Object> entry(Waiting w) {
        var out = new LinkedHashMap<String, Object>();
        out.put("id", w.request.id());
        out.put("kind", w.request.kind());
        out.put("bodies", List.copyOf(w.bodies));
        out.put("position", position(w));
        return out;
    }

    /** How many waiting jobs want one of its bodies before it, itself included. */
    private int position(Waiting entry) {
        return 1 + (int) waiting.stream().takeWhile(w -> w != entry)
            .filter(w -> !Collections.disjoint(w.bodies, entry.bodies)).count();
    }
}
