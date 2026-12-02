package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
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
        assertTrue(way.keeps(new Cell(3, 65, 3), task));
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
        assertTrue(way.keeps(inside, place(gap, cells.get(gap))));
        assertFalse(way.keeps(inside, place(gap, PLANKS)));
    }

    private static BuildTask place(Cell c, String state) {
        return new BuildTask(BuildTask.Kind.PLACE, c, state, "x", Map.of(), null, false, 0, true, false, state.contains("_door"), false);
    }
}
