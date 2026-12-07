package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body walks in through the room's door to place the last block inside, and the door is shut after. Run
 * 20261207T074435634117Z (house-large details) shut a door the body's walk had just opened, which held the places back
 * and cancelled the walk, and the two fought for two hours at 1224/1227.
 */
class DoorShutLastTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String LOWER = "minecraft:birch_door[facing=south,half=lower,hinge=right,open=false,powered=false]";
    static final String UPPER = "minecraft:birch_door[facing=south,half=upper,hinge=right,open=false,powered=false]";

    @Test
    void theBodyWalksInThroughTheDoorAndTheDoorIsShutAfter() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) {
            for (int y = 65; y <= 67; y++) if (x % 4 == 0 || z % 4 == 0) cells.put(new Cell(x, y, z), PLANKS);
            cells.put(new Cell(x, 68, z), PLANKS);
        }
        Cell door = new Cell(2, 65, 4);
        cells.put(door, LOWER);
        cells.put(door.offset(0, 1, 0), UPPER);
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        cells.forEach(w::set);
        Cell inside = new Cell(2, 65, 2);
        cells.put(inside, PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(2, 65, 7), Map.of(PLANKS, 1));
        b.start();
        String[] last = {w.state(door)};
        int[] flips = {0};
        b.run(j -> {
            String now = w.state(door);
            if (!now.equals(last[0])) flips[0]++;
            last[0] = now;
            return false;
        }, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(flips[0] <= 4, "opened and shut once each way, not fought over: " + flips[0] + " flips");
        assertEquals(PLANKS, w.state(inside));
        assertEquals(LOWER, w.state(door), "the door is shut behind the body");
    }
}
