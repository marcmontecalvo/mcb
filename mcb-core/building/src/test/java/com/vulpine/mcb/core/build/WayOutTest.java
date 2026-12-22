package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The way a worker keeps off its own spot leads out of the house's room, not out of the whole site-prep watch box. */
class WayOutTest {
    private static final String PLANKS = "minecraft:oak_planks";

    @Test
    void groundJustPastTheHousesRoomIsAWayOut() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) cells.put(new Cell(x, 65, 0), PLANKS);
        SimWorld world = new SimWorld();
        // ground reaches one block past the room round the house (SCAFFOLD_ROOM + 1) and no further, so a way
        // out that needs to leave the (larger) site-prep watch box finds none
        int room = BuildJob.SCAFFOLD_ROOM + 2;
        world.fill(Box.of(new Cell(-room, 64, -room), new Cell(6 + room, 64, room)), "minecraft:stone");
        BuildRig rig = new BuildRig(world, new Simulation(world).hub());
        WayOut way = new WayOut(rig.job(BuildRig.template(cells), BuildOptions.defaults()).crew());
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, new Cell(3, 65, 4), PLANKS, PLANKS, Map.of(PLANKS, 1), null, false, 0,
            true, false, false, false);
        assertTrue(way.keeps(new Cell(3, 65, 3), task, 20));
    }

    /** A wooden door is opened on the way: the body inside hangs the last one itself. A wall there shuts it in. */
    @Test
    void aWoodenDoorIsAWayOutAndAWallIsNot() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) for (int y = 65; y <= 67; y++) {
            if (x % 4 == 0 || z % 4 == 0) cells.put(new Cell(x, y, z), PLANKS);
        }
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-20, 64, -20), new Cell(24, 64, 24)), "minecraft:stone");
        cells.forEach(world::set);
        Cell gap = new Cell(2, 65, 4);
        world.set(gap, "minecraft:air");
        world.set(gap.offset(0, 1, 0), "minecraft:air");
        cells.put(gap, "minecraft:birch_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        cells.put(gap.offset(0, 1, 0), "minecraft:birch_door[facing=south,half=upper,hinge=right,open=false,powered=false]");
        BuildRig rig = new BuildRig(world, new Simulation(world).hub());
        BuildJob job = rig.job(BuildRig.template(cells), BuildOptions.defaults());
        job.crew().phase(Phase.DETAILS);
        WayOut way = new WayOut(job.crew());
        Cell inside = new Cell(2, 65, 2);
        assertTrue(way.keeps(inside, place(gap, cells.get(gap)), 20));
        assertFalse(way.keeps(inside, place(gap, PLANKS), 20));
    }

    /**
     * On a roof whose only walk down is a scaffold column, the block that caps the column still leaves the fall off the
     * eaves, which a healthy body survives (Python's has_exit: the navigator took any drop the body's health allows; a
     * body shut in takes that fall first, {@link ShutIn}). House-large, two bodies: every stand for the eave stair over
     * the column was refused, 1066 times, until the tick cap.
     */
    @Test
    void aFallTheBodySurvivesIsAWayOut() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) cells.put(new Cell(x, 74, z), PLANKS);
        Cell cap = new Cell(5, 74, 2);
        cells.put(cap, PLANKS);
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-30, 64, -30), new Cell(34, 64, 34)), "minecraft:stone");
        cells.forEach((c, s) -> { if (!c.equals(cap)) world.set(c, s); });
        for (int y = 65; y <= 73; y++) world.set(new Cell(5, y, 2), ScaffoldPlans.ITEM);
        BuildRig rig = new BuildRig(world, new Simulation(world).hub());
        BuildJob job = rig.job(BuildRig.template(cells), BuildOptions.defaults());
        job.crew().phase(Phase.STRUCTURE);
        WayOut way = new WayOut(job.crew());
        Cell roof = new Cell(2, 75, 2);
        assertTrue(way.keeps(roof, place(cap, PLANKS), 20), "the fall off the eaves is a way down");
        assertFalse(way.keeps(roof, place(cap, PLANKS), 7), "a fall that would leave less than the floor is none");
    }

    /**
     * A crew that flies keeps a way out whatever it places. In a hall the size of house-large the air alone is more
     * cells than one flood looks at, so the search found no way out of an open-topped yard and called the body
     * marooned (run 20261222T213151280202Z, nothing placed).
     */
    @Test
    void aFlyingCrewKeepsItsWayOutAndIsNeverMarooned() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 24; x++) for (int z = 0; z <= 24; z++) for (int y = 65; y <= 80; y++) {
            if (x % 24 == 0 || z % 24 == 0) cells.put(new Cell(x, y, z), PLANKS);
        }
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-30, 64, -30), new Cell(54, 64, 54)), "minecraft:stone");
        cells.forEach(world::set);
        Cell gap = new Cell(12, 65, 24), inside = new Cell(12, 65, 12);
        world.set(gap, "minecraft:air");
        world.set(gap.offset(0, 1, 0), "minecraft:air");
        SimBuild b = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", inside, Map.of()).creative(true);
        b.start();
        b.job.crew().phase(Phase.DETAILS);
        WayOut way = new WayOut(b.job.crew());
        assertTrue(way.keeps(inside, place(gap, PLANKS), 20));
        world.set(gap, PLANKS);
        world.set(gap.offset(0, 1, 0), PLANKS);
        assertFalse(way.marooned(inside));
    }

    private static BuildTask place(Cell c, String state) {
        return new BuildTask(BuildTask.Kind.PLACE, c, state, "x", Map.of(), null, false, 0, true, false, state.contains("_door"), false);
    }
}
