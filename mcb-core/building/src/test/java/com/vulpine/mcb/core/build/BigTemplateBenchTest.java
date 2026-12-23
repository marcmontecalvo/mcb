package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.PlaceRules;
import com.vulpine.mcb.core.build.order.PlaceList;
import com.vulpine.mcb.core.build.order.Stock;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * What the three big builds cost: the file, the template in memory, a started job, and the ticks while it plans. The
 * heap is {@code -PbenchHeap} (512m like the unit's tests); a build that does not fit in it fails.
 */
@Tag("bench")
class BigTemplateBenchTest {
    private static final int TICKS = 400, PLANS = 200, STRIDE = 20;

    @ParameterizedTest
    @CsvSource({"mansion-large, 63, 63", "tower-large, 47, 47", "dome-base, 63, 63", "dome-base-only, 49, 63"})
    void measures(String name, int y, int floor) throws Exception {
        Path file = Golden.dir().toAbsolutePath().getParent().getParent().resolve("tests/fixtures/schematics/" + name + ".build.json");
        long before = used();
        long t = System.nanoTime();
        Template template = Template.load(file, new Cell(0, y, 0), 0, false);
        double load = ms(t);
        long loaded = used() - before;
        System.out.printf("[big] %s: file %.1f MB, %d cells, load %.0f ms, template %.1f MB%n", name, Files.size(file) / 1e6,
            template.cells().size(), load, loaded / 1e6);

        SimWorld world = world(floor);
        t = System.nanoTime();
        BuildBoard board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 1));
        world.watch(board.watch(), board);
        PlaceRules rules = new PlaceRules(board);
        double setup = ms(t);
        t = System.nanoTime();
        Map<String, Integer> all = new HashMap<>(rules.plan(Stock.of(Map.of()), Set.of(), Set.of()).remaining());
        double first = ms(t);
        Stock stock = Stock.of(all);
        Plan plan = rules.plan(stock, Set.of(), Set.of());
        double[] took = new double[PLANS];
        for (int n = 0; n < PLANS; n++) {
            PlaceList list = plan.placeList();
            for (int i = 0; i < STRIDE && i < list.openCount(); i++) {
                Cell c = list.get(list.openRank(i)).cell();
                world.set(c, board.target(board.index(c)));
            }
            t = System.nanoTime();
            plan = rules.plan(stock, Set.of(), Set.of());
            took[n] = ms(t);
        }
        System.out.printf("[big] %s: board and rules %.0f ms, first plan %.0f ms, plan update %s, held %.1f MB%n", name, setup, first,
            spread(took), (used() - before) / 1e6);
        plan = null;
        rules = null;
        board = null;
        world = null;

        before = used() - loaded;
        SimWorld site = world(floor);
        Cell chest = new Cell(-6, floor, -6);
        site.putContainer(chest, "minecraft:chest", Map.of("minecraft:dirt", 1000));
        SimBuild b = new SimBuild(site, template, BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-4, floor, -4), Map.of());
        t = System.nanoTime();
        b.start();
        double start = ms(t);
        double[] ticks = new double[TICKS];
        for (int i = 0; i < TICKS; i++) {
            t = System.nanoTime();
            b.sim.step();
            ticks[i] = ms(t);
        }
        t = System.nanoTime();
        double kb = saved(b.job), saving = ms(t);
        System.out.printf("[big] %s: job start %.0f ms, first ten ticks %.0f ms, ticks %s, job held %.1f MB, saved with the world %.1f kB in %.0f ms, %s%n", name, start,
            Arrays.stream(ticks, 0, 10).sum(), spread(Arrays.copyOfRange(ticks, 10, TICKS)), (used() - before) / 1e6, kb, saving,
            b.job.snapshot().get("phase") + " " + b.job.snapshot().get("counts"));
    }

    private static double saved(BuildJob job) throws java.io.IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.GZIPOutputStream(out)) {
            zip.write(new com.google.gson.Gson().toJson(job.saved().orElseThrow().progress()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return out.size() / 1e3;
    }

    /** One build alone, to look into it: name, origin height and the height one stands at. */
    public static void main(String[] args) throws Exception {
        new BigTemplateBenchTest().measures(args[0], Integer.parseInt(args[1]), Integer.parseInt(args[2]));
    }

    private static SimWorld world(int y) {
        SimWorld w = new SimWorld();
        w.rest(c -> c.y() < y - 1 ? "minecraft:dirt" : c.y() == y - 1 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        return w;
    }

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }

    private static String spread(double[] took) {
        double[] s = took.clone();
        Arrays.sort(s);
        return String.format("median %.2f p95 %.2f max %.0f ms", s[s.length / 2], s[s.length * 95 / 100], s[s.length - 1]);
    }

    private static long used() {
        for (int i = 0; i < 3; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
