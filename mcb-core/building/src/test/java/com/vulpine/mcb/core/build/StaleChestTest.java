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

/** A chest the crew remembers from before the job is looked into before anybody goes to gather (storeroom run 20261223T063432900436Z). */
class StaleChestTest {
    private static final String PLANKS = "minecraft:oak_planks", STONE = "minecraft:stone";
    private static final Cell NEAR = new Cell(-4, 65, -4), FAR = new Cell(-6, 65, -4);

    @Test
    void aChestFilledSinceItWasLastSeenIsLookedIntoBeforeAnybodyGathers() {
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), STONE);
        world.putContainer(NEAR, "minecraft:chest", Map.of(PLANKS, 6));
        world.putContainer(FAR, "minecraft:chest", Map.of("minecraft:stick", 3));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 6; x++) cells.put(new Cell(x, 65, 2), PLANKS);
        SimBuild b = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(NEAR, FAR));
        b.rig.ledger.observe(NEAR, Map.of("minecraft:shulker_box", 2), 0, "another");
        b.sim.runUntil(s -> false, 5);
        b.add("a", new Cell(-2, 65, -2), Map.of());
        b.add("b", new Cell(-2, 65, 0), Map.of());
        b.start();
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }
}
