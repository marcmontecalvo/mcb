package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /** The same closed room holds nobody who flies: no flood for a way out, no column to climb. */
    @Test
    void aFlyingCrewIsNeverShutIn() {
        Map<Cell, String> cells = walls(3);
        SimBuild b = new SimBuild(built(cells), BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of()).creative(true);
        b.start();
        Egress e = new Egress(b.job.crew());
        Cell inside = new Cell(3, 65, 3);
        assertTrue(e.out(inside));
        assertFalse(e.shut(inside));
        assertNull(e.trap(inside));
        assertEquals(List.of(), e.climb(inside));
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

    /**
     * A column is one the body walks out from: from its top the walk the shut-in test makes finds the way. Walls two
     * high with a ring a block over their tops: from a column beside any wall the body steps up onto the wall top,
     * but there its head is in the ring. Only beside the gap in the ring is the column a way out, and one block is
     * enough there (on the ridge of run 20261218T031832897825Z a column that did not free the body was raised along
     * the whole roof, one after another).
     */
    @Test
    void aColumnIsOnlyOneTheBodyWalksOutFrom() {
        Map<Cell, String> cells = walls(2);
        for (int x = 0; x <= 6; x++) {
            for (int z = 0; z <= 6; z++) {
                if ((x == 0 || x == 6 || z == 0 || z == 6) && !(x == 6 && z == 3)) cells.put(new Cell(x, 68, z), STONE);
            }
        }
        Crew crew = crew(built(cells), cells);
        Cell from = new Cell(3, 65, 3);
        Egress e = new Egress(crew);
        List<Cell> column = e.climb(from);
        assertEquals(List.of(new Cell(5, 65, 3)), column);
        Map<Cell, String> placed = new LinkedHashMap<>();
        for (Cell c : column) placed.put(c, ReachWork.SCAFFOLD);
        assertTrue(crew.reach().wayOut(from, placed, e.past(from)) != null, "the walk out goes up the column");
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
        assertTrue(Scaffolder.register(crew, ScaffoldPlans.Plan.reach("b0", target, tower), 0));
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

    /** Ground to y 64 with a one-wide shaft {@code deep} cells into it, away from the house. */
    private static SimWorld shaft(Cell top, int deep) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-20, 50, -20), new Cell(30, 64, 20)), STONE);
        for (int down = 0; down < deep; down++) w.set(top.offset(0, -down, 0), "minecraft:air");
        return w;
    }

    private static final Map<Cell, String> BLOCK = Map.of(new Cell(0, 65, 0), STONE, new Cell(2, 65, 2), STONE);
    private static final Cell SHAFT_TOP = new Cell(6, 64, 1);

    /** A mine shaft: the ground round it is far more than two above everything the body walks to down there. */
    @Test
    void theGroundOverADeepShaftIsAWayOutToLookFor() {
        for (int deep : new int[] {4, 8}) {
            Cell feet = SHAFT_TOP.offset(0, 1 - deep, 0);
            Egress e = new Egress(crew(shaft(SHAFT_TOP, deep), BLOCK));
            Set<Cell> pocket = e.trap(feet);
            assertEquals(Set.of(feet), pocket, "shut in the shaft, " + deep + " deep");
            Set<Cell> exits = e.exits(feet, pocket);
            assertTrue(exits.stream().anyMatch(c -> c.y() == 65), deep + " deep: " + exits);
        }
    }

    @Test
    void aBodyAtTheBottomOfAShaftDigsOrPillarsOutAndFinishes() {
        SimWorld w = shaft(SHAFT_TOP, 5);
        SimBuild b = new SimBuild(w, BuildRig.template(BLOCK), BuildOptions.defaults(), List.of());
        b.add("b0", SHAFT_TOP.offset(0, -4, 0), Map.of(STONE, 2, "minecraft:dirt", 22));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }
}
