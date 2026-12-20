package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class JobHubTest {
    /** The dimension jobs made by the tests work in, unless a test says otherwise. */
    static final String OVERWORLD = "minecraft:overworld";

    /** A job that records what the hub asked of it and ends when told to. */
    static class TestJob implements Job {
        final String id;
        final List<String> calls = new ArrayList<>();
        final List<String> members = new ArrayList<>();
        JobStatus status = JobStatus.RUNNING;
        JobStatus endAt;
        long endTick = Long.MAX_VALUE;

        TestJob(String id) { this.id = id; }

        public String id() { return id; }
        public String kind() { return "test"; }
        public void tick(long tick) {
            calls.add("tick " + tick);
            if (tick >= endTick) status = endAt;
        }
        public JobStatus status() { return status; }
        public Map<String, Object> snapshot() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("members", List.copyOf(members));
            m.put("calls", calls.size());
            return m;
        }
        public void join(Body body) { calls.add("join " + body.id()); members.add(body.id()); }
        public void leave(String bodyId) { calls.add("leave " + bodyId); members.remove(bodyId); }
        RuntimeException diesBadly;
        @Override public void died(String bodyId, String killedBy) {
            calls.add("died " + bodyId + " " + killedBy);
            if (diesBadly != null) throw diesBadly;
        }
        public void cancel(String why) { calls.add("cancel " + why); status = JobStatus.CANCELLED; }
        public void suspend(String bodyId, String reason) { calls.add("suspend " + bodyId + " " + reason); }
        public void resume(String bodyId) { calls.add("resume " + bodyId); }
        boolean fightsItself;
        @Override public boolean guarded(String bodyId) { return !fightsItself; }
    }

    @Test
    void suspendYieldsTheBodyToTheGuardAndKeepsItInTheJob() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a, b));
        Action walk = a.goTo(com.vulpine.mcb.core.body.Goal.near(new Cell(0, 64, 0), 1));
        long cursor = hub.cursor();
        assertFalse(hub.suspended("a"));
        assertTrue(hub.suspend("a", "zombie"));
        assertEquals("suspend a zombie", job.calls.getLast());
        assertEquals("cancelled", walk.reason(), "the hub cancels what the body was doing");
        assertFalse(a.busy());
        assertTrue(hub.suspended("a"));
        assertFalse(hub.suspended("b"));
        assertEquals(Optional.of("j1"), hub.jobOf("a"), "it stays a member");
        assertEquals(List.of("job_suspended"), types(cursor));
        assertEquals(Map.of("body", "a", "reason", "zombie"), hub.events(cursor).getFirst().data());
        Map<String, Object> snap = hub.snapshot("j1").orElseThrow();
        assertEquals(List.of("a", "b"), snap.get("bodies"));
        assertEquals(Map.of("a", "zombie"), snap.get("suspended"));
        assertFalse(hub.suspend("a", "again"), "already suspended");
        assertEquals(1, job.calls.stream().filter(c -> c.startsWith("suspend")).count());

        cursor = hub.cursor();
        assertTrue(hub.resume("a"));
        assertEquals("resume a", job.calls.getLast());
        assertFalse(hub.suspended("a"));
        assertEquals(List.of("job_resumed"), types(cursor));
        assertEquals(Map.of("body", "a"), hub.events(cursor).getFirst().data());
        assertFalse(hub.snapshot("j1").orElseThrow().containsKey("suspended"));
        assertFalse(hub.resume("a"), "not suspended");
    }

    @Test
    void suspendIsFalseForABodyInNoJob() {
        assertFalse(hub.suspend("a", "zombie"));
        assertFalse(hub.resume("a"));
        assertFalse(hub.suspended("a"));
        assertTrue(hub.guarded("a"), "nobody else is fighting for it");
    }

    @Test
    void guardedAsksTheJob() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a, b));
        assertTrue(hub.guarded("a"));
        job.fightsItself = true;
        assertFalse(hub.guarded("a"));
    }

    @Test
    void aSuspendedBodyThatLeavesOrAJobThatEndsClearsTheRecord() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a, b));
        hub.suspend("a", "zombie");
        hub.suspend("b", "zombie");
        hub.leave("j1", "a");
        assertFalse(hub.suspended("a"));
        assertFalse(hub.resume("a"));
        assertEquals(Map.of("b", "zombie"), hub.snapshot("j1").orElseThrow().get("suspended"));
        hub.cancel("j1", "operator");
        assertFalse(hub.suspended("b"));
        // the same body in a new job starts clean
        hub.start(new TestJob("j2"), OVERWORLD, List.of(b));
        assertFalse(hub.suspended("b"));
        assertFalse(hub.snapshot("j2").orElseThrow().containsKey("suspended"));
    }

    private final JobHub hub = new JobHub();
    private final ScriptedBody a = new ScriptedBody("a");
    private final ScriptedBody b = new ScriptedBody("b");

    private List<String> types(long after) {
        return hub.events(after).stream().map(JobEvent::type).toList();
    }

    @Test
    void runsIsTheJobItStartedNotAnotherUnderTheSameId() {
        TestJob job = new TestJob("j1");
        assertFalse(hub.runs(job));
        hub.start(job, OVERWORLD, List.of(a));
        assertTrue(hub.runs(job));
        assertFalse(hub.runs(new TestJob("j1")), "an errand under the job's id is not the job");
        hub.cancel("j1", "operator");
        assertFalse(hub.runs(job));
    }

    @Test
    void startJoinsTheBodiesAndRecordsAnEvent() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a, b));
        assertEquals(List.of("join a", "join b"), job.calls);
        assertEquals(Optional.of("j1"), hub.jobOf("a"));
        assertEquals(List.of("job_started", "job_joined", "job_joined"), types(0));
        JobEvent started = hub.events(0).get(0);
        assertEquals("j1", started.jobId());
        assertEquals(Map.of("kind", "test"), started.data());
        assertEquals(List.of("j1"), hub.running());
    }

    @Test
    void aBodyIsInAtMostOneJob() {
        hub.start(new TestJob("j1"), OVERWORLD, List.of(a));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> hub.start(new TestJob("j2"), OVERWORLD, List.of(b, a)));
        assertEquals("body_in_job: a in j1", e.getMessage());
        // the refused start changed nothing
        assertEquals(Optional.empty(), hub.jobOf("b"));
        assertEquals(Optional.empty(), hub.snapshot("j2"));
        assertThrows(IllegalStateException.class, () -> hub.join("j1", a));
    }

    @Test
    void aJobIdIsUsedOnce() {
        hub.start(new TestJob("j1"), OVERWORLD, List.of());
        assertThrows(IllegalStateException.class, () -> hub.start(new TestJob("j1"), OVERWORLD, List.of()));
    }

    @Test
    void joinAndLeave() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a));
        hub.join("j1", b);
        assertEquals(List.of("a", "b"), job.members);
        assertTrue(hub.leave("j1", "a"));
        assertFalse(hub.leave("j1", "a"));
        assertEquals(List.of("b"), job.members);
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertThrows(IllegalStateException.class, () -> hub.join("nope", a));
        assertFalse(hub.leave("nope", "a"));
    }

    @Test
    void tickTicksRunningJobsInStartOrderAndRefreshesSnapshots() {
        TestJob j1 = new TestJob("j1");
        TestJob j2 = new TestJob("j2");
        hub.start(j2, OVERWORLD, List.of(a));
        hub.start(j1, OVERWORLD, List.of(b));
        hub.tick(5);
        assertEquals(List.of("j2", "j1"), hub.running());
        assertEquals("tick 5", j1.calls.getLast());
        Map<String, Object> snap = hub.snapshot("j2").orElseThrow();
        assertEquals("j2", snap.get("id"));
        assertEquals("test", snap.get("kind"));
        assertEquals("RUNNING", snap.get("status"));
        assertEquals(List.of("a"), snap.get("bodies"));
        assertEquals(5L, snap.get("tick"));
        assertEquals(Map.of("members", List.of("a"), "calls", 2), snap.get("state"));
        assertThrows(UnsupportedOperationException.class, () -> snap.put("x", 1));
    }

    @Test
    void aFinishedJobFreesItsBodiesAndKeepsItsLastSnapshot() {
        TestJob job = new TestJob("j1");
        job.endAt = JobStatus.DONE;
        job.endTick = 3;
        hub.start(job, OVERWORLD, List.of(a));
        hub.tick(2);
        hub.tick(3);
        assertEquals(List.of(), hub.running());
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertEquals("DONE", hub.snapshot("j1").orElseThrow().get("status"));
        JobEvent ended = hub.events(0).getLast();
        assertEquals("job_ended", ended.type());
        assertEquals(3, ended.tick());
        assertEquals(Map.of("status", "DONE"), ended.data());
        hub.tick(4);
        assertEquals("tick 3", job.calls.getLast());
        // the body can work again
        hub.start(new TestJob("j2"), OVERWORLD, List.of(a));
        assertThrows(IllegalStateException.class, () -> hub.join("j1", b));
    }

    @Test
    void cancelEndsTheJobAtOnce() {
        TestJob job = new TestJob("j1");
        hub.start(job, OVERWORLD, List.of(a));
        hub.tick(7);
        hub.cancel("j1", "operator");
        assertEquals("cancel operator", job.calls.getLast());
        assertEquals(List.of(), hub.running());
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertEquals("CANCELLED", hub.snapshot("j1").orElseThrow().get("status"));
        assertEquals(List.of("job_started", "job_joined", "job_cancelled", "job_ended"), types(0));
        assertEquals(Map.of("why", "operator"), hub.events(0).get(2).data());
        assertEquals(7, hub.events(0).get(2).tick());
        assertFalse(hub.cancel("j1", "again"));
        assertFalse(hub.cancel("nope", "x"));
    }

    @Test
    void eventsAfterACursorAndCustomEvents() {
        hub.start(new TestJob("j1"), OVERWORLD, List.of());
        long cursor = hub.cursor();
        hub.emit("j1", "job_milestone", Map.of("name", "site_ready"));
        List<JobEvent> after = hub.events(cursor);
        assertEquals(1, after.size());
        assertEquals(cursor + 1, after.get(0).seq());
        assertEquals("site_ready", after.get(0).data().get("name"));
        assertEquals(List.of(), hub.events(hub.cursor()));
        assertThrows(IllegalArgumentException.class, () -> hub.emit("j1", "milestone", Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> hub.events(0).clear());
    }

    @Test
    void eventSequenceNumbersStartAtOneAndRise() {
        hub.start(new TestJob("j1"), OVERWORLD, List.of(a, b));
        assertEquals(List.of(1L, 2L, 3L), hub.events(0).stream().map(JobEvent::seq).toList());
        assertEquals(3, hub.cursor());
    }

    @Test
    void aJobThatDropsAWorkerItselfGoesThroughTheHub() {
        TestJob job = new TestJob("j1") {
            @Override public void tick(long tick) {
                super.tick(tick);
                if (members.contains("a")) hub.leave("j1", "a");
            }
        };
        hub.start(job, OVERWORLD, List.of(a, b));
        hub.tick(1);
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertEquals(List.of("b"), job.members);
        assertEquals(List.of("b"), hub.snapshot("j1").orElseThrow().get("bodies"));
    }

    @Test
    void unknownSnapshotIsEmpty() {
        assertEquals(Optional.empty(), hub.snapshot("nope"));
    }

    @Test
    void haltCancelsEveryJobAndReleasesTheBodysControls() {
        ScriptedBody c = new ScriptedBody("c");
        ScriptedBody idle = new ScriptedBody("idle");
        // a job that breaks mid-tick: it is cancelled and each of its bodies is let go of
        TestJob broken = new TestJob("j1") {
            @Override public void tick(long tick) { throw new IllegalStateException("boom"); }
        };
        // a job that cannot tidy up after a leaver: the leaver's action is cancelled all the same
        TestJob stubborn = new TestJob("j2") {
            @Override public void leave(String bodyId) { throw new IllegalStateException("cannot tidy"); }
        };
        hub.start(broken, OVERWORLD, List.of(a, b, idle));
        hub.start(stubborn, OVERWORLD, List.of(c));
        Action doing = a.eat("bread");
        Action walking = b.eat("stew");
        Action leaving = c.eat("apple");
        assertTrue(a.busy() && b.busy() && c.busy());

        hub.tick(1);
        assertEquals("cancel job_error", broken.calls.getLast());
        assertEquals(Action.Status.FAILED, doing.status());
        assertEquals(Action.Status.FAILED, walking.status());
        assertFalse(a.busy());
        assertFalse(b.busy());
        assertFalse(idle.busy(), "an idle body has nothing to cancel");
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertEquals("FAILED", hub.snapshot("j1").orElseThrow().get("status"));

        assertTrue(hub.leave("j2", "c"));
        assertEquals(Action.Status.FAILED, leaving.status());
        assertFalse(c.busy());
        assertEquals(Optional.empty(), hub.jobOf("c"));
        // every body is free to take new work
        hub.start(new TestJob("j3"), OVERWORLD, List.of(a, b, c));
        assertEquals(Optional.of("j3"), hub.jobOf("a"));
    }

    @Test
    void jobStatusTerminal() {
        assertFalse(JobStatus.RUNNING.terminal());
        assertTrue(JobStatus.DONE.terminal());
        assertTrue(JobStatus.FAILED.terminal());
        assertTrue(JobStatus.CANCELLED.terminal());
    }

    @Test
    void aJobsCellsAreOwnedForEveryOtherJobWhileItRuns() {
        Cell mine = new Cell(1, 2, 3);
        TestJob owner = new TestJob("j1") {
            @Override public boolean owns(Cell cell) { return cell.equals(mine); }
        };
        hub.start(owner, OVERWORLD, List.of(a));
        hub.start(new TestJob("j2"), OVERWORLD, List.of(b));
        assertTrue(hub.ownedByOther("j2", "minecraft:overworld", mine));
        assertFalse(hub.ownedByOther("j2", "minecraft:overworld", new Cell(1, 2, 4)));
        assertFalse(hub.ownedByOther("j1", "minecraft:overworld", mine), "its own");
        hub.cancel("j1", "over");
        assertFalse(hub.ownedByOther("j2", "minecraft:overworld", mine));
    }
}
