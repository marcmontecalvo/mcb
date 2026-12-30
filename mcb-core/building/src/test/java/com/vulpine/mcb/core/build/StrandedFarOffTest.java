package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** A bot of the live tower stood on a pillar of dirt 90 blocks from the site and counted as shut in for good (December 30). */
class StrandedFarOffTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks", BOX = "minecraft:shulker_box[facing=up]";

    @Test
    void aBodyOnAPillarFarFromTheSiteDigsItselfDownAndComesBack() {
        SimWorld w = new SimWorld();
        for (int x = -20; x <= 160; x++) for (int z = -60; z <= 60; z++) w.set(new Cell(x, 63, z), STONE);
        for (int y = 64; y < 84; y++) w.set(new Cell(100, y, 0), "minecraft:dirt");
        Map<Cell, String> cells = new TreeMap<>();
        for (int x = 0; x < 6; x++) cells.put(new Cell(x, 64, 0), BRICKS);
        Cell box = new Cell(-3, 64, 4);
        w.putContainer(box, BOX, Map.of(BRICKS, 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.observe(box, Map.of(BRICKS, 64), 0, "a");
        b.add("a", new Cell(100, 84, 0), Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_shovel", 1));
        b.start().run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), b.sim.body("a").pose() + " " + b.job.snapshot());
    }
}
