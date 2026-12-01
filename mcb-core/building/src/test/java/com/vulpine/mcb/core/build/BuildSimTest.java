package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Small builds end to end in the simulator: real walks, chest trips, reach and placement. */
class BuildSimTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String LOG = "minecraft:oak_log[axis=y]";
    static final Cell CHEST = new Cell(-4, 65, -4);

    /** A hut: log corners, plank walls three high with a doorway, a lantern on a corner post. */
    static Map<Cell, String> hut() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 67; y++) {
            for (int x = 0; x <= 6; x++) {
                for (int z = 0; z <= 6; z++) {
                    boolean edgeX = x == 0 || x == 6, edgeZ = z == 0 || z == 6;
                    if (!edgeX && !edgeZ) continue;
                    if (x == 3 && z == 0 && y < 67) {
                        cells.put(new Cell(x, y, z), "minecraft:air");
                        continue;
                    }
                    cells.put(new Cell(x, y, z), edgeX && edgeZ ? LOG : PLANKS);
                }
            }
        }
        cells.put(new Cell(0, 68, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        return cells;
    }

    static SimWorld floor() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 64, "minecraft:oak_log", 16, "minecraft:lantern", 2,
            "minecraft:scaffolding", 128)); // two stacks, as the live kit: no eye on the floor sees the top of the second layer
        return w;
    }

    record Outcome(SimResult result, Map<Cell, String> world, BuildJob job) {}

    static Outcome build(int bodies) {
        SimWorld w = floor();
        SimBuild b = new SimBuild(w, BuildRig.template(hut()), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        SimResult r = b.run(2000);
        Map<Cell, String> out = new LinkedHashMap<>();
        for (Cell c : hut().keySet()) out.put(c, w.state(c));
        return new Outcome(r, out, b.job);
    }

    @Test
    void oneAndThreeBodiesBuildTheSameHut() {
        Outcome one = build(1);
        Outcome three = build(3);
        assertEquals(JobStatus.DONE, one.job().status(), String.valueOf(one.job().snapshot()));
        assertEquals(JobStatus.DONE, three.job().status(), String.valueOf(three.job().snapshot()));
        assertEquals(one.world(), three.world());
        for (Map.Entry<Cell, String> e : hut().entrySet()) {
            assertEquals(com.vulpine.mcb.core.world.BlockState.canonical(e.getValue()), one.world().get(e.getKey()), e.getKey().text());
        }
        assertTrue(three.result().ticks() < one.result().ticks(), three.result().ticks() + " ticks with three, " + one.result().ticks() + " with one");
    }
}
