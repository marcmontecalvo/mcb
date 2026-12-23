package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.order.PlaceRules;
import com.vulpine.mcb.core.build.order.Stock;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * How long a server tick of the largest house takes with one body at work, printed and never asserted: every tick of
 * the simulator is the job, the body and the world together, and has to fit in 50 ms beside everything else.
 */
class CrewTimingTest {
    private static final int TICKS = 3000;

    @Test
    void reportsTheTickTimeOnTheMansion() {
        Template template = Template.load(Golden.dir().toAbsolutePath().getParent().getParent()
            .resolve("tests/fixtures/schematics/mansion-large.build.json"), new Cell(0, 63, 0), 0, false);
        SimWorld world = new SimWorld();
        world.rest(c -> c.y() < 62 ? "minecraft:dirt" : c.y() == 62 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        BuildBoard board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 1));
        Map<String, Integer> bill = new HashMap<>(
            new PlaceRules(board).plan(Stock.of(Map.of()), Set.of(), Set.of()).remaining());
        SimBuild b = new SimBuild(world, template, BuildOptions.defaults(), store(world, bill));
        b.add("b0", new Cell(-4, 63, -4), Map.of());
        b.start();
        long[] took = new long[TICKS];
        for (int i = 0; i < TICKS; i++) {
            long t = System.nanoTime();
            b.sim.step();
            took[i] = System.nanoTime() - t;
        }
        assertFalse(b.job.status().terminal());
        int placed = ((Number) b.job.snapshot().get("done")).intValue();
        assertTrue(placed > 0, "nothing was built: " + b.job.snapshot());
        long first = Arrays.stream(took, 0, 10).sum();
        long[] rest = Arrays.copyOfRange(took, 10, TICKS);
        Arrays.sort(rest);
        System.out.printf("[crew-timing] mansion: %d ticks, %d placed, first ten %.0f ms, median %.3f ms, p95 %.3f ms, p99 %.3f ms, max %.3f ms%n",
            TICKS, placed, first / 1e6, at(rest, 0.5), at(rest, 0.95), at(rest, 0.99), at(rest, 1));
    }

    /** The whole bill in rows of chests beside the house, each filled before the next. */
    private static List<Cell> store(SimWorld world, Map<String, Integer> bill) {
        List<Cell> chests = new ArrayList<>();
        for (Map.Entry<String, Integer> e : new TreeMap<>(bill).entrySet()) {
            int left = e.getValue();
            while (left > 0) {
                if (!chests.isEmpty()) left -= world.container(chests.getLast()).orElseThrow().add(e.getKey(), left);
                if (left == 0) break;
                Cell next = new Cell(-6 - 2 * (chests.size() / 20), 63, -6 + 2 * (chests.size() % 20));
                world.putContainer(next, "minecraft:chest", Map.of());
                chests.add(next);
            }
        }
        return chests;
    }

    private static double at(long[] sorted, double q) {
        return sorted[(int) Math.min(sorted.length - 1, q * sorted.length)] / 1e6;
    }
}
