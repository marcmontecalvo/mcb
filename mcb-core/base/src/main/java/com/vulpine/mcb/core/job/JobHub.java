package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Owns the running jobs: ticks them in start order, keeps the latest snapshot of every job
 * (finished ones too) and an append-only event list. A body is in at most one job.
 * Exceptions from a job propagate: a broken job fails loudly, it is not hidden.
 */
public final class JobHub {
    private final Map<String, Job> running = new LinkedHashMap<>();
    private final Map<String, Set<String>> members = new HashMap<>();
    private final Map<String, String> jobOfBody = new HashMap<>();
    private final Map<String, Map<String, Object>> snapshots = new HashMap<>();
    private final List<JobEvent> events = new ArrayList<>();
    private long tick;

    /** Starts a job with these bodies; refused (nothing changes) if the id was used or a body is busy elsewhere. */
    public void start(Job job, Collection<? extends Body> bodies) {
        if (snapshots.containsKey(job.id())) throw new IllegalStateException("job_exists: " + job.id());
        for (Body b : bodies) requireFree(b.id());
        running.put(job.id(), job);
        members.put(job.id(), new LinkedHashSet<>());
        emit(job.id(), "job_started", Map.of("kind", job.kind()));
        for (Body b : bodies) admit(job, b);
        settle(job);
    }

    public void join(String jobId, Body body) {
        Job job = running.get(jobId);
        if (job == null) throw new IllegalStateException("no_running_job: " + jobId);
        requireFree(body.id());
        admit(job, body);
        settle(job);
    }

    /** Takes the body out of the job; false when it was not in it. */
    public boolean leave(String jobId, String bodyId) {
        Job job = running.get(jobId);
        if (job == null || !members.get(jobId).remove(bodyId)) return false;
        jobOfBody.remove(bodyId);
        job.leave(bodyId);
        emit(jobId, "job_left", Map.of("body", bodyId));
        settle(job);
        return true;
    }

    /** False when the job is not running. */
    public boolean cancel(String jobId, String why) {
        Job job = running.get(jobId);
        if (job == null) return false;
        emit(jobId, "job_cancelled", Map.of("why", why));
        job.cancel(why);
        settle(job);
        return true;
    }

    public void tick(long tick) {
        this.tick = tick;
        for (Job job : List.copyOf(running.values())) {
            if (!running.containsKey(job.id())) continue; // ended by another job's tick
            job.tick(tick);
            settle(job);
        }
    }

    /** Hub fields (id, kind, status, bodies, tick) plus the job's own snapshot under "state". */
    public Optional<Map<String, Object>> snapshot(String jobId) {
        return Optional.ofNullable(snapshots.get(jobId));
    }

    public Optional<String> jobOf(String bodyId) {
        return Optional.ofNullable(jobOfBody.get(bodyId));
    }

    /** Ids of running jobs in start order. */
    public List<String> running() {
        return List.copyOf(running.keySet());
    }

    /** Events with seq greater than {@code after}; pass {@link #cursor()} to read only new ones later. */
    public List<JobEvent> events(long after) {
        int from = (int) Math.min(Math.max(after, 0), events.size());
        return Collections.unmodifiableList(new ArrayList<>(events.subList(from, events.size())));
    }

    /** Seq of the newest event, 0 before any. */
    public long cursor() {
        return events.size();
    }

    /** Appends a job's own event (milestones, failures); types start with {@code job_}. */
    public void emit(String jobId, String type, Map<String, Object> data) {
        events.add(new JobEvent(events.size() + 1, tick, jobId, type, data));
    }

    private void requireFree(String bodyId) {
        String in = jobOfBody.get(bodyId);
        if (in != null) throw new IllegalStateException("body_in_job: " + bodyId + " in " + in);
    }

    private void admit(Job job, Body body) {
        members.get(job.id()).add(body.id());
        jobOfBody.put(body.id(), job.id());
        job.join(body);
        emit(job.id(), "job_joined", Map.of("body", body.id()));
    }

    /** Records the job's snapshot; a job that reached a terminal status leaves the running set and frees its bodies. */
    private void settle(Job job) {
        JobStatus status = job.status();
        if (status.terminal() && running.remove(job.id()) != null) {
            for (String b : members.remove(job.id())) jobOfBody.remove(b);
            emit(job.id(), "job_ended", Map.of("status", status.name()));
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("id", job.id());
        snap.put("kind", job.kind());
        snap.put("status", status.name());
        snap.put("bodies", List.copyOf(members.getOrDefault(job.id(), Set.of())));
        snap.put("tick", tick);
        snap.put("state", job.snapshot());
        snapshots.put(job.id(), Collections.unmodifiableMap(snap));
    }
}
