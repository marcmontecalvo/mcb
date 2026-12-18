package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.supply.Furnaces;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A gather job's furnaces are the crew's: what it loads is a crew batch held under {@code "gather:" + id}, so a build
 * whose errand gathers under the build's own id keeps its batches when the errand ends.
 */
class FurnaceBookTest {
    private static final Cell A = new Cell(4, 64, 0), B = new Cell(8, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final ClaimTable claims = rig.hub.claims();
    private final CrewFurnaces crew = new CrewStock(rig.world).furnaces();
    private final FurnaceBook book = new FurnaceBook(Furnaces.of(crew, FurnaceBook.owner("g"), claims), rig.pack);

    private GatherStep.Smelt step() {
        var plan = new GatherPlanner(rig.pack).plan(Map.of(IRON, 1), new Inventory(Map.of(RAW, 1, COAL, 1, FURNACE, 1), 36),
            GatherPlanner.Options.DEFAULT);
        return plan.steps().stream().filter(GatherStep.Smelt.class::isInstance).map(GatherStep.Smelt.class::cast)
            .findFirst().orElseThrow();
    }

    /** The build sharing the gather errand's id loads a furnace of the same crew. */
    private CrewFurnaces.Batch buildBatch(Cell at) {
        var step = step();
        var batch = crew.open(at, "g", rig.pack.recipes().get(step.recipeId()), step.fuel(), "bot", claims, 1);
        batch.count = 2;
        batch.readyTick = 400;
        batch.busy = false;
        return batch;
    }

    @Test
    void whatTheGatherJobLoadsIsACrewBatchInItsOwnName() {
        var step = step();
        var batch = book.open(A, step, "bot", 1);
        assertEquals(Optional.of(batch), crew.batch(A), "the crew sees the batch");
        assertEquals("gather:g", batch.owner());
        assertEquals(Optional.of("gather:g"), claims.owner(CrewFurnaces.key(A), 1));
        assertEquals(step.result(), batch.result);
        assertEquals(step.ingredient(), batch.ingredient);
        assertSame(step, book.step(batch), "the step it was loaded for stays with it");
    }

    @Test
    void theBuildsBatchUnderTheSameIdIsNotTheGatherJobs() {
        buildBatch(B);
        var mine = book.open(A, step(), "bot", 1);
        assertEquals(List.of(mine), book.batches());
        assertEquals(List.of(mine), book.keptBy("bot"), "both keep to bot, only the gather job's counts");
        assertEquals(Optional.empty(), book.free(B, 2), "a furnace the build cooks in is not free");
    }

    @Test
    void endingTheGatherJobLeavesTheBuildsBatchCooking() {
        var build = buildBatch(B);
        book.open(A, step(), "bot", 1);
        book.releaseAll();
        assertEquals(Optional.empty(), crew.batch(A));
        assertEquals(Optional.empty(), claims.owner(CrewFurnaces.key(A), 2));
        assertEquals(Optional.of(build), crew.batch(B), "the build's batch outlives the errand");
        assertEquals(Optional.of("g"), claims.owner(CrewFurnaces.key(B), 2));
    }

    @Test
    void aBatchTheJobDidNotLoadStillNamesItsSmelt() {
        var build = buildBatch(B);
        var step = book.step(build);
        assertEquals(build.recipeId, step.recipeId());
        assertEquals(build.result, step.result());
        assertEquals(build.ingredient, step.ingredient());
        assertEquals(build.output(), step.resultCount());
    }

    @Test
    void theStepGoesWithItsBatch() {
        var step = step();
        var batch = book.open(A, step, "bot", 1);
        book.close(A);
        var again = book.open(A, step, "bot", 2);
        assertNotSame(batch, again);
        assertSame(step, book.step(again));
        assertNotSame(step, book.step(batch), "a closed batch's step is forgotten");
    }

    @Test
    void aFurnaceBrokenUnderABatchDropsItAndItsStep() {
        rig.world.set(A, "minecraft:air");
        var batch = book.open(A, step(), "bot", 1);
        book.tick(2);
        assertEquals(List.of(), book.batches());
        assertEquals(List.of(), book.cells());
        assertNotSame(batch, crew.batch(A).orElse(null));
    }

    @Test
    void theSnapshotNamesTheJobOfEachBatch() {
        buildBatch(B);
        book.open(A, step(), "bot", 1);
        var jobs = book.snapshot().stream().map(m -> m.get("job")).toList();
        assertEquals(List.of("g", "gather:g"), jobs);
    }
}
