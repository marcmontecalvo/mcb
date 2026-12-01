package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * A body in a place it can drop into and not walk out of: it does not go there while another stand does,
 * and one that is there puts up scaffolding and climbs out (a body dropped two blocks into an unfinished
 * attic and planned towers on the ground outside it for the rest of the run).
 */
class EgressTest {
    private static final String STONE = ScaffoldingTest.STONE;

    /** Four walls round (0..6, 0..6), {@code height} high, no door. */
    private static Map<Cell, String> walls(int height) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y < 65 + height; y++) {
            for (int x = 0; x <= 6; x++) {
                for (int z = 0; z <= 6; z++) {
                    if (x == 0 || x == 6 || z == 0 || z == 6) cells.put(new Cell(x, y, z), STONE);
                }
            }
        }
        return cells;
    }

    private static SimWorld built(Map<Cell, String> cells) {
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        return w;
    }

    private static Crew crew(SimWorld w, Map<Cell, String> cells) {
        return new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults()).crew();
    }

    @Test
    void theWayOutIsKnownForEveryCellOfTheClosedRoom() {
        Map<Cell, String> cells = walls(3);
        Egress e = new Egress(crew(built(cells), cells));
        assertFalse(e.out(new Cell(3, 65, 3)));
        assertFalse(e.out(new Cell(1, 65, 5)), "the same room");
        assertTrue(e.out(new Cell(-1, 65, 3)));
        assertTrue(e.out(new Cell(0, 68, 3)), "three down from the wall top is a drop a body makes");
    }

    @Test
    void theShortestColumnThatLetsTheBodyStepOutIsFound() {
        Map<Cell, String> cells = walls(3);
        List<Cell> column = new Egress(crew(built(cells), cells)).climb(new Cell(3, 65, 3));
        assertEquals(2, column.size(), column.toString());
        for (int i = 0; i < 2; i++) assertEquals(65 + i, column.get(i).y());
        Cell foot = column.getFirst();
        assertTrue(foot.x() == 1 || foot.x() == 5 || foot.z() == 1 || foot.z() == 5, "beside a wall: " + foot);
    }

    @Test
    void thereIsNoColumnUnderAClosedRoof() {
        Map<Cell, String> cells = walls(3);
        for (int x = 0; x <= 6; x++) for (int z = 0; z <= 6; z++) cells.put(new Cell(x, 68, z), STONE);
        assertEquals(List.of(), new Egress(crew(built(cells), cells)).climb(new Cell(3, 65, 3)));
    }

    @Test
    void aBodyShutInClimbsOutAndFinishes() {
        Map<Cell, String> cells = walls(3);
        for (int h = 0; h < 2; h++) for (int y = 65; y <= 65 + h; y++) cells.put(new Cell(-2 + h, y, 3), STONE); // steps up the outside
        SimWorld w = built(cells);
        cells.put(new Cell(-8, 65, 3), STONE); // out of reach of any cell of the room
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of(STONE, 1, ScaffoldingTest.SCAFFOLDING, 8));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), ScaffoldingTest.standing(w), "the column is taken down again");
    }

    @Test
    void aStandWithAWayOutIsWalkedToBeforeANearerOneWithout() {
        Map<Cell, String> cells = walls(3);
        SimWorld w = built(cells);
        // the body is on the wall; the cell hangs on the far wall's inner side: reached from the room's
        // floor, which has no way out, and from the wall tops
        cells.put(new Cell(1, 67, 3), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(6, 68, 6), Map.of(STONE, 1));
        b.start();
        b.run(400);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        Cell feet = b.sim.bodies().getFirst().feet();
        assertTrue(new Egress(b.job.crew()).out(feet), "ended at " + feet);
    }

    /** A plan it cannot carry out from where it is shut in is not kept from the others. */
    @Test
    void aShutInBodyLetsGoOfAPlanItCannotCarryOut() {
        Map<Cell, String> cells = walls(6);
        SimWorld w = built(cells);
        Cell target = new Cell(12, 72, 3);
        cells.put(target, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of(STONE, 1));
        b.start();
        Crew crew = b.job.crew();
        List<Cell> tower = List.of(new Cell(11, 65, 3), new Cell(11, 66, 3), new Cell(11, 67, 3));
        assertTrue(Scaffolder.register(crew, new ScaffoldPlans.Plan("b0", target, tower, false, false), 0));
        b.run(5);
        assertEquals(null, crew.scaffolding.of("b0"));
        assertTrue(crew.claims().claim(com.vulpine.mcb.core.job.ClaimKey.cell(tower.getFirst()), "b1", b.job.now()));
    }

    @Test
    void aTargetNothingCouldBePutUpForIsAskedAboutAgainWhenSomethingChanged() {
        ScaffoldPlans plans = new ScaffoldPlans();
        Cell target = new Cell(0, 70, 0);
        plans.settledAt(List.of(1L, 0));
        plans.settle(target, "a");
        plans.settledAt(List.of(1L, 0));
        assertTrue(plans.settled(target, "a"), "nothing changed: the answer would be the same");
        assertFalse(plans.settled(target, "b"), "another may hold the scaffolding for it");
        assertTrue(plans.pending(target, java.util.Set.of("a", "b")));
        plans.settle(target, "b");
        assertFalse(plans.pending(target, java.util.Set.of("a", "b")));
        plans.settledAt(List.of(1L, 12));
        assertFalse(plans.settled(target, "a"), "scaffolding has come in");
    }
}
