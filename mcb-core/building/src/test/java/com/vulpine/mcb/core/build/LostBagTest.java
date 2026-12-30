package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A bot that died goes back for its things. On the live tower sixteen deaths took 11,000 blocks of 47 kinds with them, and in the end
 * there was no block left for the stairs (December 30).
 */
class LostBagTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks", BOX = "minecraft:shulker_box";

    @Test
    void itPicksItsBagUpBeforeItGoesOnBuilding() {
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        for (int x = -12; x <= 60; x++) for (int z = -12; z <= 20; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 12; x++) for (int z = 0; z < 8; z++) cells.put(new Cell(x, 65, z), BRICKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(40, 65, 4), Map.of(BRICKS, 96, "minecraft:cobblestone", 7, BOX, 1));
        b.add("b", new Cell(2, 65, 10), Map.of(BRICKS, 40));
        b.start().run(j -> "structure".equals(j.snapshot().get("phase")), 100);
        SimBody a = b.sim.body("a");
        Map<String, Integer> bag = a.inventory().counts();
        Cell death = a.feet();
        assertTrue(death.x() > 25, "still on its way " + death);
        a.cancel();
        a.drop(bag, death);
        assertEquals(Map.of(), a.inventory().counts());
        String job = b.job.id();
        b.sim.hub().died("a", "fall");
        a.setFeet(new Cell(20, 65, 12));
        b.sim.hub().join(job, a);
        b.run(j -> a.inventory().counts().equals(bag), 400);
        assertEquals(bag, a.inventory().counts(), "all it had, whatever the build uses of it, at " + a.feet() + " " + b.job.snapshot());
    }
}
