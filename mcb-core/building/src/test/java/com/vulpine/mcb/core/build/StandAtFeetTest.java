package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
 * A walk ends some centimetres off the middle of its stand, and from there a face may not be in sight although it is
 * from the middle. The cells the body then cannot do from where it stands are avoided for that stand; the search must
 * name another stand for them (a stand beside it reaches them all) and not leave the body idle until the job is blocked.
 */
class StandAtFeetTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final Cell START = new Cell(7, 65, 1);

    /** A 3x3 stone floor at the origin with a column to clear above its middle, and a body shut in a pit east of it. */
    private static Map<Cell, String> house() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) cells.put(new Cell(x, 65, z), STONE);
        for (int y = 66; y <= 68; y++) cells.put(new Cell(1, y, 1), "minecraft:air");
        return cells;
    }

    @Test
    void aBodyThatEndsItsWalkWithoutASightOfTheCellsTakesAnotherStand() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-50, 64, -20), new Cell(30, 64, 20)), "minecraft:stone");
        for (int y = 65; y < 68; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == 2) w.set(new Cell(START.x() + dx, y, START.z() + dz), STONE);
                }
            }
        }
        for (int y = 66; y <= 68; y++) w.set(new Cell(1, y, 1), "minecraft:dirt"); // cut by hand
        SimBuild b = new SimBuild(w, BuildRig.template(house()), BuildOptions.defaults(), List.of());
        b.add("b0", START, Map.of(STONE, 20, ScaffoldingTest.SCAFFOLDING, 8));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : house().keySet()) assertEquals(house().get(c), w.state(c), c.text());
    }
}
