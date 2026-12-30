package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A finished tower stays until its cell is in (or is given up): taken down before anybody had placed from it, it was
 * put up again (Python's {@code _clean_up} ran only with no work left). A job that has given the house up places and
 * raises nothing more: it only takes its own temporary blocks down.
 */
class AbandonedCleanupTest {
    private static final Cell TARGET = new Cell(2, 68, 0);
    private static final Cell GROUND_CELL = new Cell(6, 65, 0);
    private static final List<Cell> TOWER = List.of(new Cell(1, 65, 0), new Cell(1, 66, 0));

    final SimWorld w = ScaffoldingTest.ground();
    final BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(
        BuildRig.template(new LinkedHashMap<>(Map.of(TARGET, ScaffoldingTest.STONE, GROUND_CELL, ScaffoldingTest.STONE))),
        BuildOptions.defaults());
    final Crew crew = job.crew();

    AbandonedCleanupTest() {
        w.listen(job.changes());
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), ScaffoldingTest.STONE, 4, ScaffoldingTest.SCAFFOLDING, 16));
    }

    private void standTower() {
        crew.scaffolding.add(ScaffoldPlans.Plan.reach("b0", TARGET, TOWER));
        for (Cell c : TOWER) w.set(c, ScaffoldingTest.SCAFFOLDING);
        job.adoptScaffolds(TOWER);
        assertEquals(List.of(), crew.scaffolding.tasks(crew, 1), "every cell stands");
    }

    @Test
    void aFinishedTowerIsHeldUntilItsCellIsIn() {
        standTower();
        assertEquals(Set.copyOf(TOWER), crew.scaffolding.held(crew, 2));
        w.set(TARGET, ScaffoldingTest.STONE);
        assertEquals(Set.of(), crew.scaffolding.held(crew, 3));
    }

    @Test
    void aFinishedTowerForACellNoStanceReachesIsNotHeld() {
        standTower();
        crew.deferrals.noStance(TARGET, 2);
        assertEquals(Set.of(), crew.scaffolding.held(crew, 3));
    }

    /** Nobody places from it any more, whatever stopped the job: it comes down though its cell is not in. */
    @Test
    void anAbandonedJobLetsAFinishedTowerGo() {
        standTower();
        crew.abandoned(true);
        assertEquals(Set.of(), crew.scaffolding.held(crew, 2));
    }

    @Test
    void anAbandonedCleanupOnlyTakesTheTemporaryBlocksDown() {
        standTower();
        crew.phase(Phase.CLEANUP);
        crew.abandoned(true);
        List<BuildTask> tasks = crew.work(2).pool().tasks();
        assertEquals(Set.of(BuildTask.Kind.BREAK), tasks.stream().map(BuildTask::kind).collect(java.util.stream.Collectors.toSet()),
            tasks.toString());
        assertTrue(tasks.stream().allMatch(t -> TOWER.contains(t.cell())), tasks.toString());
    }

    /** Twenty blocks of the mansion's walls and floors stayed out after the way to its last scaffolds had gone through them. */
    @Test
    void whatIsTakenOutAfterTheBuildWasGivenUpGoesBackIn() {
        w.set(GROUND_CELL, ScaffoldingTest.STONE);
        standTower();
        crew.phase(Phase.CLEANUP);
        crew.abandoned(true);
        assertFalse(crew.holesLeft(), "the target was never in");
        w.set(GROUND_CELL, "minecraft:air");
        assertTrue(crew.holesLeft());
        assertEquals(List.of(GROUND_CELL), crew.work(2).pool().tasks().stream().filter(t -> t.kind() == BuildTask.Kind.PLACE)
            .map(BuildTask::cell).toList());
        w.set(GROUND_CELL, ScaffoldingTest.STONE);
        assertFalse(crew.holesLeft());
    }

    @Test
    void anAbandonedJobGoesOnWithNoPlanAndMakesNone() {
        crew.scaffolding.add(ScaffoldPlans.Plan.reach("b0", TARGET, TOWER));
        crew.phase(Phase.CLEANUP);
        crew.abandoned(true);
        assertEquals(List.of(), crew.scaffolding.tasks(crew, 1), "a half built tower goes no higher");
        crew.deferrals.noStance(TARGET, 1);
        Scout.Search look = new Scout.Search(crew, new Egress(crew), "b0", new Cell(-3, 65, 0), 1, false, null, 1);
        assertNull(ScaffoldMoves.plan(look, Puppet.items(ScaffoldingTest.SCAFFOLDING, 16)));
    }

    /** A temporary block no stand reaches still gets its takedown stand: what was given up is the house, not the site. */
    @Test
    void anAbandonedJobStillRaisesAStandToTakeATemporaryBlockDown() {
        Cell high = new Cell(2, 72, 0);
        w.set(high, "minecraft:dirt"); // a temporary block that does not fall by itself
        job.adoptScaffolds(List.of(high));
        crew.phase(Phase.CLEANUP);
        crew.abandoned(true);
        crew.deferrals.noStance(high, 1);
        Scout.Search look = new Scout.Search(crew, new Egress(crew), "b0", new Cell(-3, 65, 0), 1, false, null, 1);
        assertEquals(new Scout.Planned(), ScaffoldMoves.plan(look, Puppet.items(ScaffoldingTest.SCAFFOLDING, 32)));
        assertEquals(ScaffoldPlans.Kind.DOWN, crew.scaffolding.of("b0").kind());
    }

    @Test
    void abandoningDropsBuildPlansImmediatelyBeforeTasksRuns() {
        assertTrue(Scaffolder.register(crew, ScaffoldPlans.Plan.reach("b0", TARGET, TOWER), 1));
        assertTrue(crew.scaffolding.building());
        crew.abandoned(true);
        assertFalse(crew.scaffolding.building());
        assertNull(crew.scaffolding.of("b0"));
        assertFalse(crew.claims().heldByOther(ClaimKey.cell(TOWER.getFirst()), "b1", 1));
    }
}
