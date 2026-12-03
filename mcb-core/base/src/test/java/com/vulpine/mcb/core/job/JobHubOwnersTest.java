package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which running jobs own which cells, and the stamp that says another job's cells changed or the job ended. */
class JobHubOwnersTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final Cell A = new Cell(1, 64, 1), B = new Cell(2, 64, 1), FREE = new Cell(9, 64, 9);

    /** Owns what is in its set, and its stamp moves when {@link #change} is called. */
    private static class Keeper extends JobHubTest.TestJob {
        final Set<Cell> cells;
        long version;

        Keeper(String id, Cell... cells) {
            super(id);
            this.cells = Set.of(cells);
        }

        void change() { version++; }

        @Override public boolean owns(Cell cell) { return cells.contains(cell); }
        @Override public long cellsVersion() { return version; }
    }

    private final JobHub hub = new JobHub();

    private void start(Job job, String dimension) {
        hub.start(job, dimension, List.of(new ScriptedBody("b-" + job.id())));
    }

    @Test
    void ownersOfNamesEachOtherJobWithTheCellsItOwns() {
        start(new Keeper("k1", A), OVERWORLD);
        start(new Keeper("k2", A, B), OVERWORLD);
        start(new JobHubTest.TestJob("asker"), OVERWORLD);
        assertEquals(Map.of("k1", Set.of(A), "k2", Set.of(A, B)), hub.ownersOf("asker", OVERWORLD, List.of(A, B, FREE)));
    }

    @Test
    void theAskersOwnCellsAndOtherDimensionsAreLeftOut() {
        start(new Keeper("mine", A), OVERWORLD);
        start(new Keeper("nether", B), NETHER);
        assertEquals(Map.of(), hub.ownersOf("mine", OVERWORLD, List.of(A, B)));
        assertEquals(Map.of("mine", Set.of(A)), hub.ownersOf("other", OVERWORLD, List.of(A, B)));
        assertEquals(Map.of("nether", Set.of(B)), hub.ownersOf("other", NETHER, List.of(A, B)));
    }

    @Test
    void aWalkOfNoJobHasEveryRunningJobsCellsOwned() {
        start(new Keeper("k1", A), OVERWORLD);
        assertEquals(Map.of("k1", Set.of(A)), hub.ownersOf(null, OVERWORLD, List.of(A, FREE)));
    }

    @Test
    void anEndedJobOwnsNothing() {
        Keeper k = new Keeper("k1", A);
        start(k, OVERWORLD);
        k.cancel("test");
        hub.tick(1);
        assertEquals(Map.of(), hub.ownersOf("asker", OVERWORLD, List.of(A)));
    }

    @Test
    void theStampMovesWhenTheJobsCellsChange() {
        Keeper k = new Keeper("k1", A);
        start(k, OVERWORLD);
        long seen = hub.cellsStamp("k1");
        assertEquals(seen, hub.cellsStamp("k1"), "the same while nothing changed");
        k.change();
        assertNotEquals(seen, hub.cellsStamp("k1"));
    }

    @Test
    void theStampMovesWhenTheJobEnds() {
        Keeper k = new Keeper("k1", A);
        start(k, OVERWORLD);
        long seen = hub.cellsStamp("k1");
        k.cancel("test");
        hub.tick(1);
        assertEquals(JobHub.ENDED, hub.cellsStamp("k1"));
        assertNotEquals(seen, hub.cellsStamp("k1"));
        assertTrue(seen >= 0, "a running job's stamp is never the ended one");
    }

    @Test
    void aJobThatNeverHeardOfStampsReadsZeroWhileItRuns() {
        start(new JobHubTest.TestJob("plain"), OVERWORLD);
        assertEquals(0, hub.cellsStamp("plain"));
        assertEquals(JobHub.ENDED, hub.cellsStamp("unknown"));
    }

    @Test
    void aJobThatFailsWhenAskedReadsAsEnded() {
        start(new Keeper("k1", A) {
            @Override public long cellsVersion() { throw new IllegalStateException("boom"); }
        }, OVERWORLD);
        assertEquals(JobHub.ENDED, hub.cellsStamp("k1"));
    }
}
