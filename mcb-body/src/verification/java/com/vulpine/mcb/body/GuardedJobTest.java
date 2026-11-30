package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** An exception from a job fails that job once, loudly, and never reaches the server tick. */
public final class GuardedJobTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final class Inner implements Job {
        String throwIn = "";
        boolean cancelThrows;
        final List<String> calls = new ArrayList<>();
        JobStatus status = JobStatus.RUNNING;

        @Override public String id() { return "j"; }
        @Override public String kind() { return "fake"; }
        @Override public void tick(long tick) { calls.add("tick"); if (throwIn.equals("tick")) throw new IllegalStateException("boom"); }
        @Override public JobStatus status() { if (throwIn.equals("status")) throw new IllegalStateException("s"); return status; }
        @Override public Map<String, Object> snapshot() { if (throwIn.equals("snapshot")) throw new IllegalStateException("p"); return Map.of("k", 1); }
        @Override public void join(Body body) { calls.add("join"); if (throwIn.equals("join")) throw new IllegalStateException("jj"); }
        @Override public void leave(String bodyId) { calls.add("leave"); }
        @Override public void cancel(String why) { calls.add("cancel:" + why); if (cancelThrows) throw new IllegalStateException("c"); status = JobStatus.CANCELLED; }
    }

    public static void main(String[] args) {
        var inner = new Inner();
        var errors = new ArrayList<String>();
        var guard = new GuardedJob(inner, (where, e) -> errors.add(where + ":" + e.getMessage()));
        check(guard.id().equals("j") && guard.kind().equals("fake"), "id and kind pass through");
        guard.tick(1);
        guard.leave("x");
        check(inner.calls.equals(List.of("tick", "leave")) && guard.status() == JobStatus.RUNNING && errors.isEmpty(), "healthy calls pass through");
        check(guard.snapshot().equals(Map.of("k", 1)), "healthy snapshot has no error");

        inner.throwIn = "tick";
        guard.tick(2);
        check(guard.status() == JobStatus.FAILED, "a tick exception fails the job");
        check(errors.equals(List.of("tick:boom")), "onError once: " + errors);
        check(inner.calls.contains("cancel:job_error"), "the inner job is cancelled");
        check(String.valueOf(guard.snapshot().get("error")).startsWith("tick: "), "snapshot carries the error");
        check(guard.snapshot().get("k").equals(1), "and the inner snapshot");
        int before = inner.calls.size();
        guard.tick(3);
        guard.join(null);
        guard.leave("x");
        guard.cancel("late");
        check(inner.calls.size() == before && errors.size() == 1, "later calls are no-ops");

        var inner2 = new Inner();
        inner2.throwIn = "join";
        inner2.cancelThrows = true;
        var errors2 = new ArrayList<String>();
        var g2 = new GuardedJob(inner2, (where, e) -> errors2.add(where));
        g2.join(null);
        check(g2.status() == JobStatus.FAILED && errors2.equals(List.of("join")), "a join exception fails the job; a failing cancel is swallowed");

        var inner3 = new Inner();
        inner3.throwIn = "status";
        var errors3 = new ArrayList<String>();
        var g3 = new GuardedJob(inner3, (where, e) -> errors3.add(where));
        check(g3.status() == JobStatus.FAILED && errors3.equals(List.of("status")), "a status exception fails the job");

        var inner4 = new Inner();
        inner4.throwIn = "snapshot";
        var errors4 = new ArrayList<String>();
        var g4 = new GuardedJob(inner4, (where, e) -> errors4.add(where));
        var snap = g4.snapshot();
        check(errors4.equals(List.of("snapshot")) && snap.containsKey("error") && g4.status() == JobStatus.FAILED, "a snapshot exception fails the job");

        System.out.println("GuardedJobTest ok (" + checks + " checks)");
    }
}
