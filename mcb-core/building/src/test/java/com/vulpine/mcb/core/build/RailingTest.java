package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body that slipped onto the outer edge of a gallery, outside its railing of iron bars: its feet are in the bars' own
 * cell or over the drop beside it. Three of the ten bodies of the mansion ended there at 180,-48,162, every walk
 * "boxed in" (live, run 20261230T040950893638Z).
 */
class RailingTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final String LEDGE = "minecraft:quartz_stairs[facing=south,half=top,shape=straight,waterlogged=false]";
    private static final String BARS = "minecraft:iron_bars[east=true,north=false,south=false,waterlogged=false,west=true]";

    /** A gallery too high over the ground to drop from, open to the north over its railing, and a cell to do at its other end. */
    private static SimBuild gallery(double z) {
        SimWorld w = new SimWorld();
        for (int x = -20; x <= 90; x++) for (int g = -20; g <= 30; g++) w.set(new Cell(x, 34, g), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 30; x++) {
            cells.put(new Cell(x, 75, 0), LEDGE);
            cells.put(new Cell(x, 76, 0), BARS);
            for (int in = 1; in <= 4; in++) cells.put(new Cell(x, 75, in), STONE);
        }
        for (int step = 0; step < 41; step++) cells.put(new Cell(31 + step, 75 - step, 3), STONE);
        cells.forEach(w::set);
        cells.put(new Cell(28, 76, 4), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(5, 76, 2), Map.of(STONE, 4, "minecraft:iron_pickaxe", 1));
        b.sim.body("b0").setPose(5.5, 76, z);
        b.start();
        return b;
    }

    private static void getsBackIn(double z) {
        SimBuild b = gallery(z);
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, b.job.stats().get("b0").failed.size(), "the first walk leads back over the bars");
    }

    @Test
    void aBodyOnTheEdgeOutsideTheBarsHopsBackIn() {
        getsBackIn(0.1375); // flush against the bars
    }

    @Test
    void soDoesOneWithItsMiddleOverTheDrop() {
        getsBackIn(-0.02);
    }
}
