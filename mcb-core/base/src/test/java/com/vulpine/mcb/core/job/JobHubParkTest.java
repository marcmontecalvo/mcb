package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A job set aside with its progress ({@link JobHub#park}): its site stays its own and it goes on under its own id. */
class JobHubParkTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final Cell IN = new Cell(3, 64, 3), OUT = new Cell(40, 64, 3);
    private static final Box SITE = Box.of(new Cell(0, 60, 0), new Cell(9, 70, 9));

    /** Counts its ticks from what was saved. */
    private static final class Counter extends JobHubTest.TestJob {
        final boolean lasting;
        long done;

        Counter(JobRequest request) {
            super(request.id());
            lasting = !Boolean.FALSE.equals(request.payload().get("lasting"));
            done = request.progress().isEmpty() ? 0 : CellLists.number(request.progress().get("done"), "done");
        }

        @Override public void tick(long tick) { done++; }

        @Override
        public Optional<Saved> saved() {
            return lasting ? Optional.of(new Saved(SITE, Map.of("done", done))) : Optional.empty();
        }
    }

    private final JobHub hub = new JobHub();
    private final ScriptedBody ada = new ScriptedBody("ada");
    private Counter job;

    @BeforeEach
    void kind() {
        hub.register("count", (request, context) -> job = new Counter(request));
    }

    private void start(Map<String, Object> payload) {
        hub.start(new JobRequest("tower", "count", payload), JobHubKindsTest.feed(OVERWORLD), List.of(ada));
        for (int t = 1; t <= 5; t++) hub.tick(t);
    }

    @Test
    void aParkedJobGoesOnUnderItsIdFromWhereItWas() {
        start(Map.of("what", "tower"));
        assertTrue(hub.park("tower", "server_stopping"));
        assertEquals(List.of(), hub.running());
        assertEquals(List.of(), hub.finished());
        assertEquals(Optional.empty(), hub.jobOf("ada"));
        assertEquals("PARKED", hub.snapshot("tower").orElseThrow().get("status"));
        JobHub.Parked parked = hub.parked().getFirst();
        assertEquals(new JobHub.Parked("tower", "count", OVERWORLD, SITE, Map.of("what", "tower"), Map.of("done", 5L)), parked);

        hub.unpark("tower", Map.of("bodies", List.of("ada2")), JobHubKindsTest.feed(OVERWORLD), List.of(new ScriptedBody("ada2")));
        hub.tick(1);
        assertEquals(6, job.done);
        assertEquals(List.of("tower"), hub.running());
        assertEquals(List.of(), hub.parked());
        assertEquals("RUNNING", hub.snapshot("tower").orElseThrow().get("status"));
    }

    @Test
    void itsSiteStaysItsOwnInItsDimension() {
        start(Map.of());
        hub.park("tower", "server_stopping");
        assertTrue(hub.ownedByOther(null, OVERWORLD, IN));
        assertFalse(hub.ownedByOther(null, OVERWORLD, OUT));
        assertFalse(hub.ownedByOther(null, NETHER, IN));
        assertFalse(hub.ownedByOther("tower", OVERWORLD, IN));
        assertEquals(Map.of("tower", Set.of(IN)), hub.keptOwnersOf(OVERWORLD, List.of(IN, OUT)));
        assertEquals(Map.of("tower", Set.of(IN)), hub.ownersOf(null, OVERWORLD, List.of(IN, OUT)));
        assertTrue(hub.cellsStamp("tower") >= 0);
        assertThrows(IllegalStateException.class, () -> start(Map.of()), "its id is taken");

        assertTrue(hub.unparked("tower", "requested"));
        assertFalse(hub.ownedByOther(null, OVERWORLD, IN));
        assertEquals("CANCELLED", hub.snapshot("tower").orElseThrow().get("status"));
        assertFalse(hub.unparked("tower", "requested"));
    }

    @Test
    void aJobThatSavesNothingIsNotParked() {
        start(Map.of("lasting", false));
        assertFalse(hub.park("tower", "server_stopping"));
        assertEquals(List.of("tower"), hub.running());
        assertFalse(hub.park("nobody", "x"));
        assertEquals(Optional.empty(), hub.saved("tower"));
        assertEquals(Optional.empty(), hub.saved("nobody"));
    }

    @Test
    void aRunningJobCanBeSavedAsItIsAndRestoredAfterACrash() {
        start(Map.of("what", "tower"));
        JobHub.Parked now = hub.saved("tower").orElseThrow();
        assertEquals(List.of("tower"), hub.running());

        JobHub later = new JobHub();
        later.register("count", (request, context) -> job = new Counter(request));
        later.restore(now);
        assertEquals(List.of(now), later.parked());
        assertEquals("PARKED", later.snapshot("tower").orElseThrow().get("status"));
        later.unpark("tower", Map.of(), JobHubKindsTest.feed(OVERWORLD), List.of(ada));
        later.tick(1);
        assertEquals(6, job.done);
    }

    @Test
    void aJobThatCannotGoOnEndsWithTheReason() {
        hub.restore(new JobHub.Parked("tower", "count", OVERWORLD, SITE, Map.of(), Map.of("done", "many")));
        RuntimeException e = assertThrows(IllegalArgumentException.class,
            () -> hub.unpark("tower", Map.of(), JobHubKindsTest.feed(OVERWORLD), List.of(ada)));
        assertEquals("bad_saved: done", e.getMessage());
        assertEquals(List.of(), hub.parked());
        assertEquals("FAILED", hub.snapshot("tower").orElseThrow().get("status"));
        assertTrue(String.valueOf(hub.snapshot("tower").orElseThrow().get("state")).contains("bad_saved: done"));
    }

    @Test
    void aBusyBodyLeavesItParked() {
        start(Map.of());
        hub.park("tower", "x");
        hub.start(new JobHubTest.TestJob("other"), OVERWORLD, List.of(ada));
        assertThrows(IllegalStateException.class,
            () -> hub.unpark("tower", Map.of(), JobHubKindsTest.feed(OVERWORLD), List.of(ada)));
        assertEquals(1, hub.parked().size());
    }
}
