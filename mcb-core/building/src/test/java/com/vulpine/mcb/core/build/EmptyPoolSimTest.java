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

/** A pool whose walls stand, with a body in it: no column went up where the water is to go, and the job ended {@code shut_in} (live, December 29). */
class EmptyPoolSimTest {
    @Test
    void aBodyClimbsOutOfThePoolBeforeItIsPoured() {
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (Cell c : Box.of(new Cell(2, 65, 2), new Cell(5, 67, 8))) {
            boolean edge = c.x() == 2 || c.x() == 5 || c.z() == 2 || c.z() == 8 || c.y() == 65;
            cells.put(c, edge ? "minecraft:stone_bricks" : "minecraft:water[level=0]");
            if (edge) world.set(c, "minecraft:stone_bricks");
        }
        Cell store = new Cell(-4, 65, -4);
        world.putContainer(store, "minecraft:chest", Map.of("minecraft:water_bucket", 20, "minecraft:scaffolding", 32));
        SimBuild b = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(store));
        b.add("b0", new Cell(3, 66, 5), Map.of("minecraft:scaffolding", 24));
        b.add("b1", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), () -> b.job.snapshot().toString());
        cells.forEach((c, state) -> assertEquals(state, world.state(c), c.text()));
    }
}
