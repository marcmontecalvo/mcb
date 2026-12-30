package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.sim.GoldenWorlds;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * How long the plan takes to follow a build, block by block, printed and never asserted: the rules run whenever the
 * board version changes, inside a 50 ms server tick shared with everything else. A plan made from nothing is timed
 * beside it, for what the update saves.
 */
class PlanTimingTest {
    @Test
    void reportsTheUpdateTimeOnHouseLarge() {
        JsonObject golden = OrderGoldens.load("order/house-large.json.gz");
        Template template = OrderGoldens.template(golden);
        for (JsonElement e : golden.getAsJsonArray("snapshots_zones")) {
            JsonObject snap = e.getAsJsonObject();
            int call = snap.get("call").getAsInt();
            if (call != 0 && call != 189 && call != 340) continue;
            JsonObject in = snap.getAsJsonObject("input");
            Stock stock = Stock.of(OrderGoldens.inventory(in.getAsJsonObject("inventory")));
            follow("house-large call " + call, template, GoldenWorlds.fromJson(in.get("world")), stock, 200, 1);
        }
    }

    /** The largest house there is: 81,985 blocks, everything in stock. */
    @Test
    void reportsTheUpdateTimeOnTheMansion() {
        Template template = Template.load(Golden.dir().toAbsolutePath().getParent().getParent()
            .resolve("tests/fixtures/schematics/mansion-large.build.json"), new Cell(0, 63, 0), 0, false);
        SimWorld world = new SimWorld();
        world.rest(c -> c.y() < 62 ? "minecraft:dirt" : c.y() == 62 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        BuildBoard board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 1));
        Map<String, Integer> all = new HashMap<>(
            new PlaceRules(board).plan(Stock.of(Map.of()), Set.of(), Set.of()).remaining());
        follow("mansion", template, world, Stock.of(all), 1000, 20);
    }

    /** Places what the plan has open, {@code stride} blocks between two plans. */
    private static void follow(String name, Template template, SimWorld world, Stock stock, int plans, int stride) {
        BuildBoard board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 1));
        world.watch(board.watch(), board);
        long t0 = System.nanoTime();
        PlaceRules rules = new PlaceRules(board);
        long setup = System.nanoTime() - t0;
        t0 = System.nanoTime();
        Plan plan = rules.plan(stock, Set.of(), Set.of());
        long first = System.nanoTime() - t0;
        assertFalse(plan.places().isEmpty());
        int cells = plan.places().size() + plan.placeList().far();
        long[] took = new long[plans];
        int n = 0;
        for (; n < plans && plan.placeList().openCount() > 0; n++) {
            PlaceList list = plan.placeList();
            for (int i = 0; i < stride && i < list.openCount(); i++) {
                Cell c = list.get(list.openRank(i)).cell();
                world.set(c, board.target(board.index(c)));
            }
            t0 = System.nanoTime();
            plan = rules.plan(stock, Set.of(), Set.of());
            took[n] = System.nanoTime() - t0;
        }
        t0 = System.nanoTime();
        Plan anew = new FullReplan(board).plan(stock, Set.of(), Set.of());
        long full = System.nanoTime() - t0;
        assertEquals(anew.places().size(), plan.places().size() + plan.placeList().far());
        Arrays.sort(took, 0, n);
        System.out.printf("[plan-timing] %s: %d cells to place, setup %.1f ms, first plan %.1f ms; %d updates of %d blocks:"
                + " median %.3f ms, p95 %.3f ms, max %.3f ms; from nothing %.1f ms%n",
            name, cells, setup / 1e6, first / 1e6, n, stride,
            took[n / 2] / 1e6, took[n * 95 / 100] / 1e6, took[Math.max(0, n - 1)] / 1e6, full / 1e6);
    }
}
