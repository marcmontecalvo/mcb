package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** {@code structure_done} means that every cell of the structure is in. */
class StructureDoneTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final Cell TOP = new Cell(0, 76, 0);
    private static final String TORCH = "minecraft:torch";

    /** A pillar that only a tower finishes, and a detail beside it. */
    private static Map<Cell, String> pillar() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= TOP.y(); y++) cells.put(new Cell(0, y, 0), STONE);
        cells.put(new Cell(2, 65, 0), TORCH);
        return cells;
    }

    private static boolean announced(SimBuild b) {
        return ((Map<?, ?>) b.job.snapshot().get("milestones")).containsKey("structure_done");
    }

    @Test
    void itIsNotAnnouncedWhileACellWaitsForItsTower() {
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, pillar(), Map.of(STONE, 12, TORCH, 1, ScaffoldPlans.ITEM, 30), BuildOptions.defaults());
        b.run(job -> announced(b), 6000);
        assertTrue(announced(b));
        assertEquals(STONE, w.state(TOP));
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status());
    }

    @Test
    void aJobThatEndsWithTheStructureEndsWithAllOfIt() {
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, pillar(), Map.of(STONE, 12, TORCH, 1, ScaffoldPlans.ITEM, 30),
            BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE));
        b.run(6000);
        assertEquals("until_structure", b.job.snapshot().get("stop"));
        assertEquals(STONE, w.state(TOP));
    }

    /** Without scaffolding the top is never in: the job says so, and what else there is to do is done. */
    @Test
    void aCellNobodyCanPutInWithholdsItAndNothingElse() {
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, pillar(), Map.of(STONE, 12, TORCH, 1), BuildOptions.defaults());
        b.run(6000);
        assertFalse(announced(b));
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertEquals(TORCH, w.state(new Cell(2, 65, 0)));
        assertTrue(((Map<?, ?>) b.job.snapshot().get("shortfall")).containsKey(ScaffoldPlans.ITEM), b.job.snapshot().toString());
    }

    @Test
    void aJobThatEndsWithTheStructureIsBlockedWithoutIt() {
        SimBuild b = ScaffoldingTest.build(ScaffoldingTest.ground(), pillar(), Map.of(STONE, 12, TORCH, 1),
            BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE));
        b.run(6000);
        assertFalse(announced(b));
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
    }

    /** The structure cannot be finished and the job ends: the towers it put up for it do not stay behind. */
    @Test
    void anAbandonedStructureTakesItsTowersDownBeforeItEnds() {
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, pillar(), Map.of(STONE, 7, TORCH, 1, ScaffoldPlans.ITEM, 30), BuildOptions.defaults());
        b.run(8000);
        assertEquals(JobStatus.FAILED, b.job.status());
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertFalse(announced(b));
        assertEquals(java.util.List.of(), ScaffoldingTest.standing(w), String.valueOf(b.job.snapshot()));
    }
}
