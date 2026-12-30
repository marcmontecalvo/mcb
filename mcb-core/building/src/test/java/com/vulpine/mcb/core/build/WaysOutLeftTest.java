package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The column a shut-in body leaves by, when it can only be taken down from where the next one is shut in. */
class WaysOutLeftTest {
    private static final Cell BLOCK = new Cell(6, 65, 0);

    final SimWorld w = ScaffoldingTest.ground();
    final BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(
        BuildRig.template(new LinkedHashMap<>(Map.of(BLOCK, ScaffoldingTest.STONE))), BuildOptions.defaults());
    final Crew crew = job.crew();

    private static List<Cell> column(int x, int y) {
        return List.of(new Cell(x, y, 0), new Cell(x, y + 1, 0));
    }

    private void out(List<Cell> cells) {
        crew.waysOutLeft.built(crew, ScaffoldPlans.Plan.out("b0", cells));
    }

    WaysOutLeftTest() {
        w.listen(job.changes());
        w.set(BLOCK, ScaffoldingTest.STONE);
    }

    @Test
    void theThirdColumnInOnePlaceStays() {
        crew.phase(Phase.CLEANUP);
        out(column(1, 65));
        out(column(2, 65));
        assertEquals(Set.of(), crew.waysOutLeft.kept());
        out(column(40, 65)); // somewhere else
        assertEquals(Set.of(), crew.waysOutLeft.kept());
        out(column(1, 65));
        assertEquals(Set.copyOf(column(1, 65)), crew.waysOutLeft.kept());
        for (Cell c : column(1, 65)) w.set(c, ScaffoldingTest.SCAFFOLDING);
        job.adoptScaffolds(column(1, 65));
        out(column(1, 67)); // the rest of the same column
        assertTrue(crew.waysOutLeft.kept().containsAll(column(1, 67)));
        assertEquals(List.of(), crew.work(2).pool().tasks(), "nobody takes it down");
    }

    @Test
    void whileTheBuildGoesOnNoneStays() {
        crew.phase(Phase.STRUCTURE);
        for (int i = 0; i < 5; i++) out(column(1, 65));
        assertEquals(Set.of(), crew.waysOutLeft.kept());
    }
}
