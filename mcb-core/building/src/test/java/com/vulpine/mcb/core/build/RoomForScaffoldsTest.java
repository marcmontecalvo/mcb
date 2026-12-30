package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A bag full to the last slot has no room for the scaffolds of the tower that comes down (live tower, December 30). */
class RoomForScaffoldsTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks", GLASS = "minecraft:cyan_stained_glass", BOX = "minecraft:shulker_box[facing=up]";
    private static final int WIDE = 70;

    @Test
    void whatGoesInLaterGoesBackIntoABox() {
        SimWorld w = new SimWorld();
        for (int x = -12; x <= WIDE + 20; x++) for (int z = -12; z <= 20; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < WIDE; x++) for (int z = 0; z < 8; z++) for (int y = 65; y < 68; y++) cells.put(new Cell(x, y, z), y < 67 ? BRICKS : GLASS);
        Cell box = new Cell(-6, 65, 4);
        w.putContainer(box, BOX, Map.of(BRICKS, 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.observe(box, Map.of(BRICKS, 64), 0, "a");
        b.add("a", new Cell(-4, 65, 4), Map.of("minecraft:iron_pickaxe", 1, BRICKS, 22 * 64, GLASS, 13 * 64));
        assertEquals(0, b.sim.body("a").inventory().freeSlots());
        b.start().run(j -> b.sim.body("a").inventory().freeSlots() > 0, 60);
        assertTrue(b.sim.body("a").inventory().freeSlots() > 0, String.valueOf(b.job.snapshot()));
        assertEquals(64, w.container(box).orElseThrow().count(BRICKS), "the blocks it lays next stay in the bag");
        assertTrue(b.sim.body("a").inventory().count(GLASS) >= 11 * 64, "a stack or two, not all of it");
    }
}
