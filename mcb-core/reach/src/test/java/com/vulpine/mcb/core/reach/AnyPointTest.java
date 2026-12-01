package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A search that asks only whether there is a visible point leaves rays out; it may never answer differently for it. */
class AnyPointTest {
    private static final List<String> BLOCKS = List.of("minecraft:stone", "minecraft:stone", "minecraft:stone_slab[type=bottom,waterlogged=false]",
        "minecraft:oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]", "minecraft:chest[facing=north,type=single,waterlogged=false]");
    private static final Cell TARGET = new Cell(0, 64, 0);

    @Test
    void itSeesWhatTheSearchForTheNearestPointSees() {
        var random = new Random(26);
        int seen = 0, hidden = 0;
        for (int world = 0; world < 60; world++) {
            double full = 0.2 + 0.6 * random.nextDouble();
            var memory = new MemoryWorld().fill(new Box(new Cell(-8, 58, -8), new Cell(8, 72, 8)), "minecraft:air");
            for (int x = -2; x <= 2; x++) {
                for (int y = 62; y <= 66; y++) {
                    for (int z = -2; z <= 2; z++) {
                        if (random.nextDouble() < full) memory.set(new Cell(x, y, z), BLOCKS.get(random.nextInt(BLOCKS.size())));
                    }
                }
            }
            memory.set(TARGET, BLOCKS.get(random.nextInt(BLOCKS.size())));
            var plain = ReachFixtures.world(memory);
            var dug = plain.with(Map.of(new Cell(1, 64, 0), "minecraft:air", new Cell(1, 65, 0), "minecraft:air"));
            for (ReachWorld one : List.of(plain, dug)) {
                var nearest = new ReachCheck(one);
                var any = new ReachCheck(one, ReachCheck.REACH, true);
                for (int eye = 0; eye < 40; eye++) {
                    var from = new Vec(random.nextInt(-5, 6) + 0.5, random.nextInt(60, 69) + 0.62, random.nextInt(-5, 6) + 0.5);
                    boolean ok = nearest.breakFrom(from, TARGET).ok();
                    assertEquals(ok, any.breakFrom(from, TARGET).ok(), () -> "from " + from);
                    if (ok) seen++;
                    else hidden++;
                }
            }
        }
        assertTrue(seen > 500 && hidden > 500, seen + " seen, " + hidden + " hidden");
    }
}
