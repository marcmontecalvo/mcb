package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.FussyReach;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Scaffolding goes where the stand on top still does the work from off its centre (Python's {@code tower_cells}): a
 * chain hung from the exact centre only, behind a block in the way, misses from where the walk really ends.
 */
class SoundStandTest {
    private static final Cell TARGET = new Cell(3, 70, 0);
    private static final String CHAIN = "minecraft:iron_chain";
    private static final double CENTRE_ONLY = 0.05, SOUND = 1;

    /** A scaffolding column at (0, 65..68, 0), top at floor level 68: bridges off it reach stands at y 69. */
    private static List<Cell> plan(Map<Cell, Double> stands) {
        SimWorld w = ScaffoldingTest.ground();
        BuildJob job = new BuildRig(w, new Simulation(w).hub())
            .job(BuildRig.template(new LinkedHashMap<>(Map.of(TARGET, CHAIN, new Cell(-6, 65, -6), ScaffoldingTest.STONE))),
                BuildOptions.defaults());
        w.listen(job.changes());
        List<Cell> column = new ArrayList<>();
        for (int y = 65; y <= 68; y++) {
            Cell c = new Cell(0, y, 0);
            w.set(c, ScaffoldingTest.SCAFFOLDING);
            column.add(c);
        }
        job.adoptScaffolds(column);
        Crew crew = job.crew();
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, TARGET, CHAIN, CHAIN, Map.of(CHAIN, 1), null, false, 0, false, true,
            false, false);
        return Scaffolder.cells(crew, task, new FussyReach(crew.reach(), stands), w, new Cell(-3, 65, 0), c -> true, 0);
    }

    @Test
    void aLongerBridgeToASoundStandBeatsAShorterOneToAStandOfTheCentreOnly() {
        List<Cell> cells = plan(Map.of(new Cell(1, 69, 0), CENTRE_ONLY, new Cell(2, 69, 0), SOUND));
        assertEquals(List.of(new Cell(1, 68, 0), new Cell(2, 68, 0)), cells);
    }

    @Test
    void aSoundTowerBeatsAnUnsoundBridgeOfOneBlock() {
        List<Cell> cells = plan(Map.of(new Cell(1, 69, 0), CENTRE_ONLY, new Cell(3, 69, 2), SOUND));
        assertEquals(List.of(new Cell(3, 65, 2), new Cell(3, 66, 2), new Cell(3, 67, 2), new Cell(3, 68, 2)), cells);
    }

    private static BuildTask task() {
        return new BuildTask(BuildTask.Kind.PLACE, TARGET, CHAIN, CHAIN, Map.of(CHAIN, 1), null, false, 0, false, true,
            false, false);
    }

    private static List<Cell> plan(SimWorld w, Map<Cell, Double> stands) {
        BuildJob job = new BuildRig(w, new Simulation(w).hub())
            .job(BuildRig.template(new LinkedHashMap<>(Map.of(TARGET, CHAIN, new Cell(-6, 65, -6), ScaffoldingTest.STONE))),
                BuildOptions.defaults());
        w.listen(job.changes());
        Crew crew = job.crew();
        return Scaffolder.cells(crew, task(), new FussyReach(crew.reach(), stands), w, new Cell(-3, 65, 0), c -> true, 0);
    }

    @Test
    void anUnsoundStandIsStillUsedWhenThereIsNoOther() {
        assertEquals(List.of(new Cell(1, 68, 0)), plan(Map.of(new Cell(1, 69, 0), CENTRE_ONLY)));
    }

    @Test
    void aSoundFarTowerBeatsAnUnsoundNearTower() {
        SimWorld w = ScaffoldingTest.ground();
        List<Cell> cells = plan(w, Map.of(new Cell(2, 69, 0), CENTRE_ONLY, new Cell(6, 69, 2), SOUND));
        assertEquals(List.of(new Cell(6, 65, 2), new Cell(6, 66, 2), new Cell(6, 67, 2), new Cell(6, 68, 2)), cells);
    }

    @Test
    void aSoundWayInColumnBeatsAnUnsoundNearTower() {
        SimWorld w = ScaffoldingTest.ground();
        w.set(TARGET.offset(0, 1, 0), ScaffoldingTest.STONE);
        w.set(new Cell(5, 66, 0), ScaffoldingTest.STONE);
        List<Cell> cells = plan(w, Map.of(new Cell(2, 69, 0), CENTRE_ONLY, new Cell(5, 67, 0), SOUND));
        assertEquals(List.of(new Cell(4, 65, 0)), cells);
    }

    @Test
    void aDisconnectedSoundPatchDoesNotOverrateAnUnsoundWayInColumn() {
        SimWorld w = ScaffoldingTest.ground();
        w.set(TARGET.offset(0, 1, 0), ScaffoldingTest.STONE);
        // Ledge A: reachable via a 2-block wayIn column at (6, 65..66, 0), but only CENTRE_ONLY at (5, 67, 0).
        w.set(new Cell(5, 66, 0), ScaffoldingTest.STONE);
        // Ledge B: SOUND stand at (3, 68, 3), isolated because water around its perimeter prevents any column onto it.
        w.set(new Cell(3, 67, 3), ScaffoldingTest.STONE);
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            w.set(new Cell(3 + d[0], 65, 3 + d[1]), "minecraft:water");
        }
        // Sound far tower at (7, 65..68, 0) (dx = 4) must win over the unsound 2-block column onto Ledge A.
        List<Cell> cells = plan(w, Map.of(
            new Cell(5, 67, 0), CENTRE_ONLY,
            new Cell(3, 68, 3), SOUND,
            new Cell(7, 69, 0), SOUND));
        assertEquals(List.of(new Cell(7, 65, 0), new Cell(7, 66, 0), new Cell(7, 67, 0), new Cell(7, 68, 0)), cells);
    }

    /**
     * Live, 2026-12-29: a body in a cave had some forty towers on the lawn to choose from and got to the foot of none. Each foot
     * was set aside for 400 ticks, so by the time it had been through them all the first was open again.
     */
    @Test
    void aTowerNobodyGotToTheFootOfIsNotPlannedAgainWhileNoBlockChanges() {
        SimWorld w = ScaffoldingTest.ground();
        BuildJob job = new BuildRig(w, new Simulation(w).hub())
            .job(BuildRig.template(new LinkedHashMap<>(Map.of(TARGET, CHAIN, new Cell(-6, 65, -6), ScaffoldingTest.STONE))),
                BuildOptions.defaults());
        w.listen(job.changes());
        Crew crew = job.crew();
        Map<Cell, Double> stands = Map.of(new Cell(3, 69, 2), SOUND, new Cell(2, 69, 1), SOUND, new Cell(4, 69, 1), SOUND);
        java.util.function.Supplier<List<Cell>> plan =
            () -> Scaffolder.cells(crew, task(), new FussyReach(crew.reach(), stands), w, new Cell(-3, 65, 0), c -> true, 0);
        List<Cell> first = plan.get();
        java.util.Set<List<Cell>> seen = new java.util.HashSet<>();
        for (List<Cell> cells = first; !cells.isEmpty(); cells = plan.get()) {
            assertTrue(seen.add(cells), "planned twice: " + cells);
            crew.scaffolding.unstarted(ScaffoldPlans.Plan.reach("b0", TARGET, cells), crew.board.version());
        }
        assertEquals(3, seen.size(), "every other was looked for: " + seen);
        w.set(new Cell(-6, 65, -5), ScaffoldingTest.STONE);
        assertEquals(first, plan.get());
    }
}
