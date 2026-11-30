package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * A job as the server runs it: an exception from the job's own code ends that job FAILED (reported once, with the
 * exception) instead of propagating into the server tick, where it would stop every other job and body. The job is
 * still broken and says so loudly; nothing retries it.
 */
final class GuardedJob implements Job {
    private final Job job;
    private final BiConsumer<String, RuntimeException> onError;
    private String error;

    GuardedJob(Job job, BiConsumer<String, RuntimeException> onError) {
        this.job = job;
        this.onError = onError;
    }

    @Override public String id() { return job.id(); }
    @Override public String kind() { return job.kind(); }

    @Override
    public JobStatus status() {
        if (error != null) return JobStatus.FAILED;
        try { return job.status(); } catch (RuntimeException e) { fail("status", e); return JobStatus.FAILED; }
    }

    @Override public void tick(long tick) { guard("tick", () -> job.tick(tick)); }
    @Override public void join(Body body) { guard("join", () -> job.join(body)); }
    @Override public void leave(String bodyId) { guard("leave", () -> job.leave(bodyId)); }
    @Override public void cancel(String why) { guard("cancel", () -> job.cancel(why)); }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> inner;
        try { inner = job.snapshot(); } catch (RuntimeException e) { fail("snapshot", e); inner = Map.of(); }
        if (error == null) return inner;
        var out = new LinkedHashMap<String, Object>(inner);
        out.put("error", error);
        return out;
    }

    private void guard(String where, Runnable call) {
        if (error != null) return;
        try { call.run(); } catch (RuntimeException e) { fail(where, e); }
    }

    private void fail(String where, RuntimeException e) {
        if (error != null) return;
        error = where + ": " + e;
        onError.accept(where, e);
        try { job.cancel("job_error"); } catch (RuntimeException ignored) { /* already reported broken */ }
    }
}
