package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body is marooned when no walk leads it anywhere: not only when the walk fails to leave the site room. One shut in
 * outside the room, or while the site is still being prepared, is marooned for {@link WayOut} too, and puts up the
 * column it leaves by.
 */
class MaroonedOutsideRoomTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final String SCAFFOLDING = ScaffoldingTest.SCAFFOLDING;
    /** The house: a small stone block, so the site room reaches {@link BuildJob#SCAFFOLD_ROOM} + 1 round it. */
    private static final Map<Cell, String> HOUSE = house();
    private static final Cell INSIDE = new Cell(7, 65, 1);
    private static final Cell FAR = new Cell(-30, 65, 1);

    private static Map<Cell, String> house() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) cells.put(new Cell(x, 65, z), STONE);
        return cells;
    }

    /** Wide ground, and a ring of walls {@code height} high round the 3x3 floor at {@code centre} (open above). */
    private static SimWorld shutIn(Cell centre, int height) {
        return shutIn(centre, height, 2);
    }

    private static SimWorld shutIn(Cell centre, int height, int far) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-50, 64, -20), new Cell(30, 64, 20)), "minecraft:stone");
        for (int y = 65; y < 65 + height; y++) {
            for (int dx = -far; dx <= far; dx++) {
                for (int dz = -far; dz <= far; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == far) w.set(new Cell(centre.x() + dx, y, centre.z() + dz), STONE);
                }
            }
        }
        return w;
    }

    private static Crew crew(SimWorld w) {
        return new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(HOUSE), BuildOptions.defaults()).crew();
    }

    @Test
    void aBodyShutInOutsideTheSiteRoomIsMarooned() {
        Crew crew = crew(shutIn(FAR, 3));
        crew.phase(Phase.STRUCTURE);
        assertFalse(Egress.room(crew).contains(FAR), "the pit is outside the room");
        assertTrue(new WayOut(crew).marooned(FAR));
    }

    @Test
    void aBodyShutInOutsideTheRoomDuringTheSitePhaseIsMarooned() {
        Crew crew = crew(shutIn(FAR, 3));
        assertEquals(Phase.SITE, crew.phase());
        assertTrue(new WayOut(crew).marooned(FAR));
    }

    @Test
    void aBodyShutInInsideTheRoomDuringTheSitePhaseIsMarooned() {
        Crew crew = crew(shutIn(INSIDE, 3));
        assertEquals(Phase.SITE, crew.phase());
        assertTrue(Egress.room(crew).contains(INSIDE));
        assertTrue(new WayOut(crew).marooned(INSIDE));
    }

    @Test
    void aBodyOnOpenGroundIsNotMaroonedInAnyPhaseOrPlace() {
        Crew crew = crew(shutIn(FAR, 3));
        for (Phase phase : new Phase[] {Phase.SITE, Phase.STRUCTURE}) {
            crew.phase(phase);
            assertFalse(new WayOut(crew).marooned(new Cell(-20, 65, 1)), phase + " outside");
            assertFalse(new WayOut(crew).marooned(new Cell(5, 65, 5)), phase + " inside");
        }
    }

    /**
     * Live, 2026-12-29: a body went into a cave beside the site for a drop and closed the grass over itself. The cave was wide
     * enough to walk about in, so it did not pass for shut in, and it planned towers on the lawn it could not get to.
     */
    @Test
    void aBodyThatCanWalkAboutButNotToTheSiteIsMaroonedAndComesOut() {
        SimWorld w = shutIn(FAR, 3, 12);
        Crew crew = crew(w);
        crew.phase(Phase.STRUCTURE);
        assertTrue(new WayOut(crew).marooned(FAR));
        SimBuild b = new SimBuild(w, BuildRig.template(HOUSE), BuildOptions.defaults(), java.util.List.of());
        b.add("b0", FAR, Map.of(STONE, 9, SCAFFOLDING, 8));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(java.util.List.of(), ScaffoldingTest.standing(w), "the column is taken down again");
    }

    @Test
    void aBodyInAPitThatStepsOutIsNotMarooned() {
        SimWorld w = shutIn(FAR, 1); // a one-block wall is a step, not a cage
        Crew crew = crew(w);
        crew.phase(Phase.STRUCTURE);
        assertFalse(new WayOut(crew).marooned(FAR));
    }

    @Test
    void aBodyShutInOutsideTheRoomPutsUpItsColumnAndFinishes() {
        SimWorld w = shutIn(FAR, 3);
        SimBuild b = new SimBuild(w, BuildRig.template(HOUSE), BuildOptions.defaults(), java.util.List.of());
        b.add("b0", FAR, Map.of(STONE, 9, SCAFFOLDING, 8));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : HOUSE.keySet()) assertEquals(STONE, w.state(c), c.text());
        assertEquals(java.util.List.of(), ScaffoldingTest.standing(w), "the column is taken down again");
    }

    /**
     * While the site is still being prepared (air to clear above the house) a body shut in a pit is marooned too: it
     * puts up the column and leaves. What the job does after that is not this test's concern.
     */
    @Test
    void aBodyShutInDuringTheSitePhaseIsGivenItsWayOutAndLeaves() {
        SimWorld w = shutIn(INSIDE, 3);
        Map<Cell, String> cells = new LinkedHashMap<>(HOUSE);
        for (int y = 66; y <= 68; y++) cells.put(new Cell(1, y, 1), "minecraft:air");
        for (int y = 66; y <= 68; y++) w.set(new Cell(1, y, 1), "minecraft:dirt"); // cut by hand
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), java.util.List.of());
        b.add("b0", INSIDE, Map.of(STONE, 20, SCAFFOLDING, 8));
        b.start();
        boolean[] planned = {false};
        boolean[] inSite = {false};
        b.run(j -> {
            ScaffoldPlans.Plan p = j.crew().scaffolding.of("b0");
            if (p != null && p.out()) {
                planned[0] = true;
                inSite[0] = j.crew().phase() == Phase.SITE;
            }
            return false;
        }, 3000);
        assertTrue(planned[0], "a column out of the pit was planned");
        assertTrue(inSite[0], "while the site was still being prepared");
        Cell at = b.sim.bodies().getFirst().feet();
        boolean onThePitFloor = at.y() == 65 && Math.abs(at.x() - INSIDE.x()) <= 1 && Math.abs(at.z() - INSIDE.z()) <= 1;
        assertFalse(onThePitFloor, "the body is out of the pit: " + at);
    }

    @Test
    void egressOutsideTheRoomMatchesWalkFloodAndPlannerEnclosureRadius() {
        int r = WalkFlood.ENCLOSED_BLOCKS;
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(FAR.x() - r - 3, 64, FAR.z() - r - 3), new Cell(FAR.x() + r + 3, 64, FAR.z() + r + 3)), STONE);
        w.fill(Box.of(new Cell(FAR.x() - r - 2, 65, FAR.z() - r - 2), new Cell(FAR.x() + r + 2, 67, FAR.z() + r + 2)), STONE);
        w.fill(Box.of(FAR, FAR.offset(-r, 2, 0)), "minecraft:air");
        assertTrue(new Egress(crew(w)).shut(FAR), "walk stays within ENCLOSED_BLOCKS (" + r + ")");

        w.fill(Box.of(FAR.offset(-r - 1, 0, 0), FAR.offset(-r - 1, 2, 0)), "minecraft:air");
        assertTrue(new Egress(crew(w)).shut(FAR), "one step past ENCLOSED_BLOCKS leaves the enclosure, but leads nowhere");
        w.fill(Box.of(new Cell(FAR.x(), 64, FAR.z()), new Cell(-2, 64, FAR.z())), STONE);
        w.fill(Box.of(FAR, new Cell(-2, 67, FAR.z())), "minecraft:air");
        assertFalse(new Egress(crew(w)).shut(FAR), "it leads to the site");
    }
}
