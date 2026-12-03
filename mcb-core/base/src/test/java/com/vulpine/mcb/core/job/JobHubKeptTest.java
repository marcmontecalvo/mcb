package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A job that ends DONE keeps its {@link Job#keeps} cells owned until the owner releases them; they survive a restart. */
class JobHubKeptTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final Cell A = new Cell(1, 64, 1), B = new Cell(2, 64, 1), FREE = new Cell(9, 64, 9);

    /** Owns and, once done, keeps its cells. */
    private static final class House extends JobHubTest.TestJob {
        final Set<Cell> cells;
        final Set<Cell> keeps;
        long version = 5;

        House(String id, Set<Cell> cells, Set<Cell> keeps) {
            super(id);
            this.cells = cells;
            this.keeps = keeps;
        }

        void finish(JobStatus how) { status = how; }

        @Override public boolean owns(Cell cell) { return cells.contains(cell); }
        @Override public Set<Cell> keeps() { return keeps; }
        @Override public long cellsVersion() { return version; }
    }

    private final JobHub hub = new JobHub();
    private final List<String> changes = new ArrayList<>();

    private House done(String id, String dimension, Cell... cells) {
        House h = new House(id, Set.of(cells), Set.of(cells));
        hub.start(h, dimension, List.of(new ScriptedBody("b-" + id)));
        h.finish(JobStatus.DONE);
        hub.tick(1);
        return h;
    }

    private List<String> types() {
        return hub.events(0).stream().map(JobEvent::type).toList();
    }

    @Test
    void aJobThatEndsDoneKeepsItsCellsOwnedAndSaysSo() {
        done("house", OVERWORLD, A, B);
        assertTrue(hub.ownedByOther("walker", OVERWORLD, A));
        assertFalse(hub.ownedByOther("walker", OVERWORLD, FREE));
        assertEquals(Map.of("house", Set.of(A, B)), hub.ownersOf(null, OVERWORLD, List.of(A, B, FREE)));
        assertTrue(types().contains("job_kept"));
        JobEvent kept = hub.events(0).stream().filter(e -> e.type().equals("job_kept")).findFirst().orElseThrow();
        assertEquals("house", kept.jobId());
        assertEquals(2, kept.data().get("cells"));
        assertEquals(1, hub.kept().size());
        JobHub.Kept k = hub.kept().get(0);
        assertEquals("house", k.id());
        assertEquals("test", k.kind());
        assertEquals(OVERWORLD, k.dimension());
        assertEquals(Set.of(A, B), k.cells());
    }

    @Test
    void theAskersOwnKeptCellsAndOtherDimensionsAreNotOwnedByOthers() {
        done("house", OVERWORLD, A);
        assertFalse(hub.ownedByOther("house", OVERWORLD, A));
        assertFalse(hub.ownedByOther("walker", NETHER, A));
        assertEquals(Map.of(), hub.ownersOf("house", OVERWORLD, List.of(A)));
        assertEquals(Map.of(), hub.ownersOf("walker", NETHER, List.of(A)));
    }

    @Test
    void onlyWhatTheJobKeepsStaysOwnedNotWhatItOnlyOwnedWhileRunning() {
        House h = new House("house", Set.of(A, B), Set.of(A));
        hub.start(h, OVERWORLD, List.of(new ScriptedBody("b")));
        h.finish(JobStatus.DONE);
        hub.tick(1);
        assertTrue(hub.ownedByOther("walker", OVERWORLD, A));
        assertFalse(hub.ownedByOther("walker", OVERWORLD, B));
    }

    @Test
    void aJobThatDoesNotEndDoneKeepsNothing() {
        for (JobStatus how : List.of(JobStatus.FAILED, JobStatus.CANCELLED)) {
            House h = new House("j-" + how, Set.of(A), Set.of(A));
            hub.start(h, OVERWORLD, List.of(new ScriptedBody("b-" + how)));
            h.finish(how);
            hub.tick(1);
        }
        assertEquals(List.of(), hub.kept());
        assertFalse(hub.ownedByOther("walker", OVERWORLD, A));
    }

    @Test
    void aJobThatKeepsNothingLeavesNoEntry() {
        JobHubTest.TestJob plain = new JobHubTest.TestJob("plain");
        plain.status = JobStatus.DONE;
        hub.start(plain, OVERWORLD, List.of(new ScriptedBody("b")));
        assertEquals(List.of(), hub.kept());
        assertFalse(types().contains("job_kept"));
    }

    @Test
    void theStampHoldsStillWhileKeptAndMovesToEndedOnRelease() {
        House h = new House("house", Set.of(A), Set.of(A));
        hub.start(h, OVERWORLD, List.of(new ScriptedBody("b")));
        long running = hub.cellsStamp("house");
        h.finish(JobStatus.DONE);
        hub.tick(1);
        long kept = hub.cellsStamp("house");
        assertEquals(running, kept, "a waiter that saw the last version does not retry");
        assertTrue(kept >= 0);
        hub.tick(2);
        assertEquals(kept, hub.cellsStamp("house"));
        assertTrue(hub.release("house"));
        assertEquals(JobHub.ENDED, hub.cellsStamp("house"));
    }

    @Test
    void releaseFreesTheCellsOnceAndSaysSo() {
        done("house", OVERWORLD, A);
        assertTrue(hub.release("house"));
        assertFalse(hub.ownedByOther("walker", OVERWORLD, A));
        assertEquals(List.of(), hub.kept());
        assertTrue(types().contains("job_released"));
        assertFalse(hub.release("house"), "nothing left to release");
        assertFalse(hub.release("nobody"));
    }

    @Test
    void aKeptIdCannotBeStartedAgainEvenAfterItsSnapshotIsForgotten() {
        JobHub small = new JobHub(1);
        House h = new House("house", Set.of(A), Set.of(A));
        small.start(h, OVERWORLD, List.of(new ScriptedBody("b1")));
        h.finish(JobStatus.DONE);
        small.tick(1);
        JobHubTest.TestJob other = new JobHubTest.TestJob("other");
        other.status = JobStatus.DONE;
        small.start(other, OVERWORLD, List.of(new ScriptedBody("b2")));
        assertTrue(small.snapshot("house").isEmpty(), "forgotten");
        JobHubTest.TestJob again = new JobHubTest.TestJob("house");
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> small.start(again, OVERWORLD, List.of(new ScriptedBody("b3"))));
        assertTrue(e.getMessage().startsWith("job_exists"), e.getMessage());
        small.release("house");
        small.start(again, OVERWORLD, List.of(new ScriptedBody("b4")));
    }

    @Test
    void keptOwnersOfNamesOnlyKeptEntriesNotRunningJobs() {
        done("house", OVERWORLD, A);
        hub.start(new House("busy", Set.of(B), Set.of(B)), OVERWORLD, List.of(new ScriptedBody("bb")));
        assertEquals(Map.of("house", Set.of(A)), hub.keptOwnersOf(OVERWORLD, List.of(A, B, FREE)));
        assertEquals(Map.of(), hub.keptOwnersOf(NETHER, List.of(A)));
    }

    @Test
    void theKeptSurviveARestartThroughSaveAndLoad() {
        done("house", OVERWORLD, A, B);
        done("tower", NETHER, FREE);
        Map<String, Object> saved = hub.saveKept();
        JobHub fresh = new JobHub();
        fresh.loadKept(saved);
        assertEquals(hub.kept().stream().map(k -> List.of(k.id(), k.kind(), k.dimension(), k.cells(), k.tick())).toList(),
            fresh.kept().stream().map(k -> List.of(k.id(), k.kind(), k.dimension(), k.cells(), k.tick())).toList());
        assertTrue(fresh.ownedByOther("walker", OVERWORLD, B));
        assertTrue(fresh.ownedByOther("walker", NETHER, FREE));
        assertTrue(fresh.cellsStamp("house") >= 0);
        assertThrows(IllegalStateException.class,
            () -> fresh.start(new JobHubTest.TestJob("house"), OVERWORLD, List.of(new ScriptedBody("x"))));
    }

    @Test
    void loadingReadsGsonNumbersAsDoublesAndSkipsWhatItCannotRead() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", "house");
        entry.put("kind", "build");
        entry.put("dimension", OVERWORLD);
        entry.put("tick", 12.0);
        entry.put("cells", List.of(List.of(1.0, 64.0, 1.0), List.of(2.0, 64.0, 1.0)));
        Map<String, Object> junk = new LinkedHashMap<>();
        junk.put("id", "junk");
        junk.put("cells", "not a list");
        hub.loadKept(Map.of("version", 1.0, "kept", List.of(entry, junk, "nonsense")));
        assertEquals(1, hub.kept().size());
        assertEquals(Set.of(new Cell(1, 64, 1), new Cell(2, 64, 1)), hub.kept().get(0).cells());
        assertEquals(12L, hub.kept().get(0).tick());
        hub.loadKept(Map.of());
        assertEquals(1, hub.kept().size(), "an empty file changes nothing");
    }

    @Test
    void theHubTellsTheOneListenerWhenTheKeptChange() {
        hub.onKeptChange(() -> changes.add("changed"));
        done("house", OVERWORLD, A);
        assertEquals(1, changes.size());
        hub.release("house");
        assertEquals(2, changes.size());
        hub.release("house");
        assertEquals(2, changes.size());
    }

    @Test
    void aKeptCellStampDiffersFromAnotherKeptOnesOnlyThroughItsOwnId() {
        done("one", OVERWORLD, A);
        done("two", OVERWORLD, B);
        hub.release("one");
        assertNotEquals(hub.cellsStamp("one"), hub.cellsStamp("two"));
    }
}
