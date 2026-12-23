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

/** What the three big builds cost creative bodies: the job in memory, its start, and the ticks while it chooses and works. */
@Tag("bench")
class BigCreativeBenchTest {
    private static final int TICKS = 1_500;

    @ParameterizedTest
    @CsvSource({"mansion-large, 63, 63, 1, 0", "tower-large, 47, 47, 1, 0", "tower-large, 47, 47, 10, 0", "tower-large, 47, 47, 10, 50",
        "dome-base-only, 49, 63, 1, 0", "dome-base-only, 49, 63, 10, 0", "dome-base-only, 49, 63, 10, 40"})
    void measures(String name, int y, int floor, int bots, int percent) {
        long before = used();
        Template template = Template.load(HouseTest.schematics().resolve(name + ".build.json"), new Cell(0, y, 0));
        SimWorld world = SimWorld.sparse().rest(c -> c.y() < floor - 1 ? "minecraft:dirt"
            : c.y() == floor - 1 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        // so much of its height stands already: the ticks in the middle of a build are not those of its first layers
        int from = y + template.size().y() * percent / 100;
        if (percent > 0) template.cells().forEach((c, state) -> { if (c.y() < from) world.set(c, state); });
        Simulation sim = new Simulation(world);
        for (int i = 0; i < bots; i++) sim.addBody("bot" + i, new Cell(-4, floor, 2 * i), Map.of()).creative(true);
        long t = System.nanoTime();
        CreativeBuildJob job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), template.cells(), template.data(), world.entities());
        world.listen(job.changes());
        sim.start(job);
        double start = ms(t);
        // it reads the whole box first, some thousand cells a tick
        int reading = 0;
        double worst = 0, first = 0;
        for (long placed = placed(job); reading < 4_000 && placed(job) == placed; reading++) {
            t = System.nanoTime();
            sim.step();
            worst = Math.max(worst, ms(t));
            if (reading == 0) first = ms(t);
        }
        double[] ticks = new double[TICKS];
        for (int i = 0; i < TICKS; i++) {
            t = System.nanoTime();
            sim.step();
            ticks[i] = ms(t);
        }
        double[] rest = ticks.clone();
        Arrays.sort(rest);
        System.out.printf("[big] creative %s, %d bots, %d%% of the height built: start %.0f ms, first tick %.0f ms, %d ticks of up to %.0f ms before the first block, then median %.2f p95 %.2f max %.0f ms, %d over 50, held %.1f MB, %s of %s%n",
            name, bots, percent, start, first, reading, worst, rest[rest.length / 2], rest[rest.length * 95 / 100], rest[rest.length - 1], Arrays.stream(ticks).filter(m -> m > 50).count(), (used() - before) / 1e6,
            placed(job), job.snapshot().get("total"));
    }

    /** One build alone, to look into it: name, origin height, the height one stands at, how many bots, and the percentage built. */
    public static void main(String[] args) {
        new BigCreativeBenchTest().measures(args[0], Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
    }

    private static long placed(CreativeBuildJob job) {
        return ((Number) job.snapshot().get("placed")).longValue();
    }

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }

    private static long used() {
        for (int i = 0; i < 3; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
