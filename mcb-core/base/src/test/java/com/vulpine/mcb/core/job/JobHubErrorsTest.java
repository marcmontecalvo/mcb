package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** An exception from a job's own code ends that job FAILED, loudly and once, and touches no other job or body. */
class JobHubErrorsTest {
    private static final class BrokenJob extends JobHubTest.TestJob {
        String throwIn = "";
        boolean cancelThrows;

        BrokenJob(String id) { super(id); }

        private void maybe(String where) {
            if (throwIn.equals(where)) throw new IllegalStateException(where + " broke");
        }

        @Override public void tick(long tick) { super.tick(tick); maybe("tick"); }
        @Override public JobStatus status() { maybe("status"); return super.status(); }
        @Override public Map<String, Object> snapshot() { maybe("snapshot"); return super.snapshot(); }
        @Override public void join(Body body) { super.join(body); maybe("join"); }
        @Override public void leave(String bodyId) { super.leave(bodyId); maybe("leave"); }
        @Override public boolean owns(Cell cell) { maybe("owns"); return super.owns(cell); }
        @Override public void cancel(String why) {
            super.cancel(why);
            maybe("cancel");
            if (cancelThrows) throw new IllegalStateException("cancel too");
        }
    }

    private final List<String> errors = new ArrayList<>();
    private final List<RuntimeException> thrown = new ArrayList<>();
    private final JobHub hub = new JobHub().onError((id, where, e) -> {
        errors.add(id + " " + where);
        thrown.add(e);
    });
    private final ScriptedBody a = new ScriptedBody("a"), b = new ScriptedBody("b");
    private final BrokenJob job = new BrokenJob("j1");

    private List<JobEvent> ofType(String type) {
        return hub.events(0).stream().filter(e -> e.type().equals(type)).toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> state() {
        return (Map<String, Object>) hub.snapshot("j1").orElseThrow().get("state");
    }

    private void assertBroken(String where) {
        assertEquals(List.of("j1 " + where), errors);
        assertEquals("FAILED", hub.snapshot("j1").orElseThrow().get("status"));
        assertEquals(where + ": java.lang.IllegalStateException: " + where + " broke", state().get("error"));
        assertEquals(Map.of("where", where, "error", "java.lang.IllegalStateException: " + where + " broke"),
            ofType("job_error").getFirst().data());
        assertEquals(1, ofType("job_error").size());
        assertEquals(Map.of("status", "FAILED"), ofType("job_ended").getFirst().data());
        assertFalse(hub.running().contains("j1"));
        assertEquals(Optional.empty(), hub.jobOf("a"));
    }

    @Test
    void aBrokenTickFailsOnlyItsOwnJob() {
        JobHubTest.TestJob other = new JobHubTest.TestJob("j2");
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        hub.start(other, JobHubTest.OVERWORLD, List.of(b));
        job.throwIn = "tick";
        hub.tick(4);
        assertBroken("tick");
        assertTrue(job.calls.contains("cancel job_error"), "the job is told to stop");
        assertEquals(List.of("j2"), hub.running());
        assertEquals("tick 4", other.calls.getLast());
        hub.tick(5);
        assertEquals("tick 5", other.calls.getLast());
        assertFalse(job.calls.contains("tick 5"));
    }

    @Test
    void theBodiesOfABrokenJobStopWhatTheyWereDoing() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        Action walk = a.goTo(Goal.near(new Cell(0, 64, 0), 1));
        job.throwIn = "tick";
        hub.tick(1);
        assertEquals("cancelled", walk.reason());
        assertFalse(a.busy());
        // and can be given other work at once
        hub.start(new JobHubTest.TestJob("j2"), JobHubTest.OVERWORLD, List.of(a));
        assertEquals(Optional.of("j2"), hub.jobOf("a"));
    }

    @Test
    void aBrokenJoinFailsTheJobAndAdmitsNobodyElse() {
        job.throwIn = "join";
        hub.start(job, JobHubTest.OVERWORLD, List.of(a, b));
        assertBroken("join");
        assertEquals(List.of("a"), job.members);
        assertEquals(Optional.empty(), hub.jobOf("b"));
    }

    @Test
    void aBrokenLeaveStillFreesTheBody() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a, b));
        job.throwIn = "leave";
        assertTrue(hub.leave("j1", "a"));
        assertBroken("leave");
        assertEquals(Optional.empty(), hub.jobOf("b"));
    }

    @Test
    void aBrokenStatusOrSnapshotFailsTheJob() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        job.throwIn = "status";
        hub.tick(1);
        assertBroken("status");
    }

    @Test
    void aBrokenSnapshotKeepsTheErrorAsItsState() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        job.throwIn = "snapshot";
        hub.tick(1);
        assertBroken("snapshot");
        assertEquals(List.of("error"), List.copyOf(state().keySet()));
    }

    @Test
    void aBrokenCancelFailsTheJob() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        job.throwIn = "cancel";
        assertTrue(hub.cancel("j1", "operator"));
        assertBroken("cancel");
        assertEquals(List.of("cancel operator", "cancel job_error"), job.calls.subList(1, 3));
    }

    @Test
    void aStopThatAlsoBreaksIsReportedWithTheFirstError() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        job.throwIn = "tick";
        job.cancelThrows = true;
        hub.tick(1);
        assertBroken("tick");
        assertEquals("cancel too", thrown.getFirst().getSuppressed()[0].getMessage());
    }

    @Test
    void theErrorJoinsTheJobsOwnSnapshot() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        job.throwIn = "tick";
        hub.tick(1);
        assertTrue(state().containsKey("calls"));
        assertTrue(state().containsKey("error"));
    }

    @Test
    void withoutAListenerABrokenJobIsStillInTheEvents() {
        JobHub quiet = new JobHub();
        quiet.start(job, JobHubTest.OVERWORLD, List.of());
        job.throwIn = "tick";
        quiet.tick(1);
        assertTrue(quiet.events(0).stream().anyMatch(e -> e.type().equals("job_error")));
    }

    @Test
    void aBodyWhosePartThrewIsToldLoudlyStoppedAndOutWhileTheJobRunsOn() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a, b));
        a.breakBlock(new Cell(0, 0, 0), null);
        hub.dropBroken("j1", "a", "worker a", new IllegalStateException("worker broke"));
        assertEquals(List.of("j1 worker a"), errors);
        assertEquals(Map.of("body", "a", "where", "worker a", "error", "java.lang.IllegalStateException: worker broke"),
            ofType("job_worker_error").getFirst().data());
        assertFalse(a.busy(), "what it was doing is stopped");
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertEquals(Optional.of("j1"), hub.jobOf("b"));
        assertEquals(List.of("j1"), hub.running());
        assertTrue(ofType("job_error").isEmpty(), "the job itself is not broken");
        assertEquals(Map.of("body", "a"), ofType("job_left").getFirst().data());
    }

    @Test
    void droppingABodyNotInTheJobOnlyTellsTheError() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        hub.dropBroken("j1", "b", "worker b", new IllegalStateException("worker broke"));
        assertEquals(List.of("j1 worker b"), errors);
        assertEquals(Optional.of("j1"), hub.jobOf("a"));
        assertTrue(ofType("job_left").isEmpty());
    }

    @Test
    void aJobThatCannotSayWhatItOwnsBreaksAndTheAskerKeepsOff() {
        hub.start(job, JobHubTest.OVERWORLD, List.of(a));
        hub.start(new JobHubTest.TestJob("j2"), JobHubTest.OVERWORLD, List.of(b));
        job.throwIn = "owns";
        assertTrue(hub.ownedByOther("j2", "minecraft:overworld", new Cell(0, 0, 0)));
        assertBroken("owns");
        assertEquals(List.of("j2"), hub.running());
        assertFalse(hub.ownedByOther("j2", "minecraft:overworld", new Cell(0, 0, 0)));
    }
}
