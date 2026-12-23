package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the three big builds cost a creative body: the job in memory, its start, and the ticks while it chooses and works. */
@Tag("bench")
class BigCreativeBenchTest {
    private static final int TICKS = 300;

    @ParameterizedTest
    @CsvSource({"mansion-large, 63, 63", "tower-large, 47, 47", "dome-base, 63, 63", "dome-base-only, 49, 63"})
    void measures(String name, int y, int floor) {
        long before = used();
        Template template = Template.load(HouseTest.schematics().resolve(name + ".build.json"), new Cell(0, y, 0));
        SimWorld world = SimWorld.sparse().rest(c -> c.y() < floor - 1 ? "minecraft:dirt"
            : c.y() == floor - 1 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        Simulation sim = new Simulation(world);
        sim.addBody("Ada", new Cell(-4, floor, 0), Map.of()).creative(true);
        long t = System.nanoTime();
        CreativeBuildJob job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), template.cells(), Map.of());
        world.listen(job.changes());
        sim.start(job);
        double start = ms(t);
        double[] ticks = new double[TICKS];
        for (int i = 0; i < TICKS; i++) {
            t = System.nanoTime();
            sim.step();
            ticks[i] = ms(t);
        }
        double[] rest = Arrays.copyOfRange(ticks, 1, TICKS);
        Arrays.sort(rest);
        System.out.printf("[big] creative %s: start %.0f ms, first tick %.0f ms, ticks median %.2f p95 %.2f max %.0f ms, held %.1f MB, %s of %s%n",
            name, start, ticks[0], rest[rest.length / 2], rest[rest.length * 95 / 100], rest[rest.length - 1], (used() - before) / 1e6,
            job.snapshot().get("done"), job.snapshot().get("total"));
    }

    /** One build alone, to look into it: name, origin height and the height one stands at. */
    public static void main(String[] args) {
        new BigCreativeBenchTest().measures(args[0], Integer.parseInt(args[1]), Integer.parseInt(args[2]));
    }

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }

    private static long used() {
        for (int i = 0; i < 3; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
