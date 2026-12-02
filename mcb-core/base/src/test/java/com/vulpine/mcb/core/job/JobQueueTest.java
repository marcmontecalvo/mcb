package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Jobs that wait for busy bodies, jobs that take bodies away from others, and stopping one body. */
class JobQueueTest {
    /** A world these jobs never read: only its dimension is asked. */
    private record NoWorld() implements WorldFeed {
        @Override public String dimension() { return JobHubTest.OVERWORLD; }
        @Override public WorldView world() { throw new UnsupportedOperationException(); }
        @Override public EntityView entities() { throw new UnsupportedOperationException(); }
        @Override public DropView drops() { throw new UnsupportedOperationException(); }
        @Override public WorldScan scan() { throw new UnsupportedOperationException(); }
        @Override public Watch watch(Box box, WorldChanges changes) { throw new UnsupportedOperationException(); }
    }

    private final JobHub hub = new JobHub();
    private final Map<String, JobHubTest.TestJob> made = new HashMap<>();
    private final Map<String, ScriptedBody> bodies = new TreeMap<>();
    private final Set<String> notReady = new HashSet<>();
    private final JobQueue queue = new JobQueue(hub, this::begin);
    private long now;

    JobQueueTest() {
        for (String id : List.of("a", "b")) bodies.put(id, new ScriptedBody(id));
        hub.register("test", (request, context) -> {
            if (request.payload().containsKey("bad")) throw new IllegalArgumentException("bad_request: no");
            var job = new JobHubTest.TestJob(request.id());
            made.put(request.id(), job);
            return job;
        });
    }

    private boolean begin(JobRequest request, List<String> ids) {
        if (ids.stream().anyMatch(notReady::contains)) return false;
        hub.start(request, new NoWorld(), ids.stream().map(bodies::get).toList());
        return true;
    }

    private static JobRequest request(String id) {
        return new JobRequest(id, "test", Map.of());
    }

    private void done(String id) {
        made.get(id).status = JobStatus.DONE;
        tick();
    }

    private void tick() {
        hub.tick(++now);
        queue.tick();
    }

    private List<String> types() {
        return hub.events(0).stream().filter(e -> !e.type().equals("job_joined")).map(e -> e.jobId() + " " + e.type()).toList();
    }

    @Test
    void aFreeBodyStartsAtOnce() {
        assertTrue(queue.add(request("j1"), List.of("a")));
        assertEquals(List.of("j1"), hub.running());
        assertEquals(List.of(), queue.entries());
    }

    @Test
    void aBusyBodysNextJobStartsInTheTickTheFirstEnds() {
        queue.add(request("j1"), List.of("a"));
        assertFalse(queue.add(request("j2"), List.of("a")));
        assertFalse(queue.add(request("j3"), List.of("a")));
        assertEquals(List.of(Map.of("id", "j2", "kind", "test", "bodies", List.of("a"), "position", 1),
            Map.of("id", "j3", "kind", "test", "bodies", List.of("a"), "position", 2)), queue.entries());
        tick();
        assertEquals(List.of("j1"), hub.running());
        done("j1");
        assertEquals(List.of("j2"), hub.running());
        assertEquals(1, queue.entries().getFirst().get("position"));
        done("j2");
        assertEquals(List.of("j3"), hub.running());
        assertEquals(List.of("j1 job_started", "j2 job_queued", "j3 job_queued", "j1 job_ended", "j2 job_started",
            "j2 job_ended", "j3 job_started"), types());
    }

    @Test
    void aJobForSeveralBodiesWaitsForAllAndKeepsItsTurn() {
        queue.add(request("j1"), List.of("a"));
        assertFalse(queue.add(request("both"), List.of("a", "b")));
        assertFalse(queue.add(request("j3"), List.of("b")), "b is free, but both asked first");
        done("j1");
        assertEquals(List.of("both"), hub.running());
        done("both");
        assertEquals(List.of("j3"), hub.running());
    }

    @Test
    void otherBodiesAreNotHeldUp() {
        queue.add(request("j1"), List.of("a"));
        queue.add(request("j2"), List.of("a"));
        assertTrue(queue.add(request("j3"), List.of("b")));
    }

    @Test
    void aBodyThatIsNotReadyIsWaitedFor() {
        notReady.add("a");
        assertFalse(queue.add(request("j1"), List.of("a")));
        tick();
        assertEquals(List.of(), hub.running());
        notReady.clear();
        tick();
        assertEquals(List.of("j1"), hub.running());
    }

    @Test
    void aWaitingJobReadsQueued() {
        queue.add(request("j1"), List.of("a"));
        queue.add(request("j2"), List.of("a"));
        var snap = queue.snapshot("j2").orElseThrow();
        assertEquals("QUEUED", snap.get("status"));
        assertEquals(List.of("a"), snap.get("bodies"));
        assertEquals(1, ((Map<?, ?>) snap.get("state")).get("position"));
        assertEquals(Optional.empty(), queue.snapshot("j1"));
    }

    @Test
    void aWaitingJobThatCannotStartEndsFailed() {
        queue.add(request("j1"), List.of("a"));
        queue.add(new JobRequest("j2", "test", Map.of("bad", true)), List.of("a"));
        done("j1");
        assertEquals(List.of(), queue.entries());
        var snap = hub.snapshot("j2").orElseThrow();
        assertEquals("FAILED", snap.get("status"));
        assertEquals("bad_request", ((Map<?, ?>) snap.get("state")).get("reason"));
        assertEquals(List.of("j1", "j2"), hub.finished());
    }

    @Test
    void idsAndKindsAreCheckedAtOnce() {
        queue.add(request("j1"), List.of("a"));
        queue.add(request("j2"), List.of("a"));
        assertThrows(IllegalStateException.class, () -> queue.add(request("j1"), List.of("b")));
        assertThrows(IllegalStateException.class, () -> queue.add(request("j2"), List.of("b")));
        assertThrows(IllegalArgumentException.class, () -> queue.add(new JobRequest("j3", "nope", Map.of()), List.of("a")));
    }

    @Test
    void aWaitingJobCanBeCancelled() {
        queue.add(request("j1"), List.of("a"));
        queue.add(request("j2"), List.of("a"));
        assertTrue(queue.cancel("j2", "stop"));
        assertFalse(queue.cancel("j2", "stop"));
        assertEquals("CANCELLED", hub.snapshot("j2").orElseThrow().get("status"));
        assertEquals(List.of("j2 job_dequeued", "j2 job_ended"), types().subList(2, 4));
        done("j1");
        assertEquals(List.of(), hub.running());
    }

    @Test
    void aBodyIsTakenOutOfWhatWaits() {
        queue.add(request("j1"), List.of("a"));
        queue.add(request("j2"), List.of("a"));
        queue.add(request("both"), List.of("a", "b"));
        assertEquals(List.of("j2"), queue.drop("a", "stop"));
        tick();
        assertEquals(List.of("j1", "both"), hub.running(), "the other body's part goes on");
        assertEquals(Optional.of("both"), hub.jobOf("b"));
    }

    @Test
    void replacingTakesTheBodyOutOfItsJob() {
        hub.start(request("j1"), new NoWorld(), List.of(bodies.get("a")));
        hub.start(request("j2"), new NoWorld(), List.of(bodies.get("b")));
        hub.join("j2", new ScriptedBody("c"));
        hub.replace(request("j3"), new NoWorld(),bodies.values(), "replaced");
        assertEquals(List.of("j2", "j3"), hub.running());
        assertTrue(made.get("j1").calls.contains("cancel replaced"));
        assertEquals(List.of("c"), made.get("j2").members);
        assertEquals(Optional.of("j3"), hub.jobOf("a"));
    }

    @Test
    void aBadReplacementStopsNothing() {
        hub.start(request("j1"), new NoWorld(), List.of(bodies.get("a")));
assertThrows(IllegalArgumentException.class,
            () -> hub.replace(new JobRequest("j2", "test", Map.of("bad", true)), new NoWorld(),List.of(bodies.get("a")), "replaced"));
        assertThrows(IllegalStateException.class, () -> hub.replace(request("j1"), new NoWorld(),List.of(bodies.get("a")), "replaced"));
        assertEquals(List.of("j1"), hub.running());
    }

    @Test
    void stoppingABodyEndsItsJobOnlyWhenItIsAlone() {
        hub.start(request("j1"), new NoWorld(), bodies.values());
        assertEquals(Optional.of("j1"), hub.stop("a", "stop"));
        assertEquals(List.of("j1"), hub.running());
        assertEquals(Optional.of("j1"), hub.stop("b", "stop"));
        assertEquals("CANCELLED", hub.snapshot("j1").orElseThrow().get("status"));
        assertEquals(Optional.empty(), hub.stop("a", "stop"));
    }
}
