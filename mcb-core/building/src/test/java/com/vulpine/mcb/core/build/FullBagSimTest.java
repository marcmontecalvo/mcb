package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** A bag full of what goes in higher up: a bot of the live tower came to the boxes for one block after another (December 30). */
class FullBagSimTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks", BOX = "minecraft:shulker_box[facing=up]";
    private static final List<String> COLORS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
        "purple", "blue", "brown", "green", "red", "black");

    @Test
    void whatGoesInLaterMakesRoomForWhatGoesInNext() {
        SimWorld w = new SimWorld();
        for (int x = -12; x <= 90; x++) for (int z = -12; z <= 20; z++) w.set(new Cell(x, 63, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 72; x++) for (int z = 0; z < 8; z++) cells.put(new Cell(x, 64, z), BRICKS);
        Map<String, Integer> bag = new TreeMap<>(Map.of("minecraft:iron_pickaxe", 1));
        int at = 0;
        for (String kind : List.of("wool", "concrete")) for (String color : COLORS) {
            String block = "minecraft:" + color + "_" + kind;
            bag.put(block, 1);
            cells.put(new Cell(2 * at++, 80, 3), block); // nothing under it yet
        }
        Cell box = new Cell(-6, 64, 4), other = new Cell(-6, 64, 7);
        w.putContainer(box, BOX, Map.of(BRICKS, 640));
        w.putContainer(other, BOX, Map.of("minecraft:cooked_beef", 16));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box, other));
        b.rig.ledger.observe(box, Map.of(BRICKS, 640), 0, "a");
        b.rig.ledger.observe(other, Map.of("minecraft:cooked_beef", 16), 0, "a");
        b.add("a", new Cell(-4, 64, 4), bag);
        b.start().run(j -> ((Number) j.snapshot().get("done")).intValue() >= 500, 3_000);
        int done = ((Number) b.job.snapshot().get("done")).intValue();
        assertTrue(done >= 500, done + " in " + b.sim.tick() + " ticks " + b.job.snapshot());
    }
}
