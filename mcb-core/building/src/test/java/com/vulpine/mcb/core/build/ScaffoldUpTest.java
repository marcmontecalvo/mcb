package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A cell only a tower on a roof reaches, and no walk leads onto the roof: a player puts a column up to the roof's edge
 * first, steps over, and puts the tower up there. The large house's attic chain hangs off the ridge outside the east
 * gable, and the one tower that reaches it stands on the annex's flat roof (run 20261207T102309873028Z).
 */
class ScaffoldUpTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final Cell TARGET = new Cell(4, 76, 4);

    /** A closed box (0..8, 65..67, 0..8) with a flat roof at 68 and a pillar on its middle up to under the target. */
    private static Map<Cell, String> annex() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                for (int y = 65; y <= 67; y++) if (x == 0 || x == 8 || z == 0 || z == 8) cells.put(new Cell(x, y, z), STONE);
                cells.put(new Cell(x, 68, z), STONE);
            }
        }
        for (int y = 69; y < TARGET.y(); y++) cells.put(new Cell(TARGET.x(), y, TARGET.z()), STONE);
        return cells;
    }

    private static SimWorld built(Map<Cell, String> cells) {
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        return w;
    }

    @Test
    void theScaffoldingClimbsOntoTheRoofBeforeTheTowerGoesUpThere() {
        Map<Cell, String> cells = annex();
        SimWorld w = built(cells);
        cells.put(TARGET, STONE);
        Crew crew = new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults()).crew();
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, TARGET, STONE, STONE, Map.of(STONE, 1), null, false, 0, false, true, false, false);
        List<Cell> plan = Scaffolder.cells(crew, task, crew.reach(), w, new Cell(-4, 65, 4), c -> true, 0);
        assertTrue(!plan.isEmpty(), "no plan");
        assertEquals(65, plan.getFirst().y(), "it starts on the ground: " + plan);
        assertTrue(plan.stream().anyMatch(c -> c.y() == 69), "and goes on on the roof: " + plan);
        assertTrue(plan.stream().noneMatch(cells::containsKey), plan.toString());
    }

    /** A flying crew stands in the air: the tower the walkers need for this cell is no work of theirs. */
    @Test
    void aFlyingCrewPlansNoTower() {
        Map<Cell, String> cells = annex();
        SimWorld w = built(cells);
        cells.put(TARGET, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-4, 65, 4), Map.of()).creative(true);
        b.start();
        Crew crew = b.job.crew();
        assertTrue(crew.flies());
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, TARGET, STONE, STONE, Map.of(STONE, 1), null, false, 0, false, true, false, false);
        assertEquals(List.of(), Scaffolder.cells(crew, task, crew.reach(), w, new Cell(-4, 65, 4), c -> true, 0));
    }

    @Test
    void theBodyPutsTheCellInAndTakesTheScaffoldingDown() {
        Map<Cell, String> cells = annex();
        SimWorld w = built(cells);
        cells.put(TARGET, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-4, 65, 4), Map.of(STONE, 1, ScaffoldingTest.SCAFFOLDING, 16));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(STONE, w.state(TARGET));
        assertEquals(List.of(), ScaffoldingTest.standing(w), "the scaffolding is taken down again");
    }
}
