package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * How long one whole-board evaluation takes on house-large (1,227 blocks), printed, never asserted: the
 * rules run whenever the board version changes, inside a 50 ms server tick shared with everything else.
 */
class PlanTimingTest {
    @Test
    void reportsTheEvaluationTimeOnHouseLarge() {
        JsonObject golden = OrderGoldens.load("order/house-large.json.gz");
        Template template = OrderGoldens.template(golden);
        for (JsonElement e : golden.getAsJsonArray("snapshots_zones")) {
            JsonObject snap = e.getAsJsonObject();
            int call = snap.get("call").getAsInt();
            if (call != 0 && call != 189 && call != 340) continue;
            JsonObject in = snap.getAsJsonObject("input");
            BuildBoard board = new BuildBoard(template, Facts.vanilla(), GoldenWorlds.of(in.get("world")), BuildBoard.watchBox(template, 1));
            Stock stock = Stock.of(OrderGoldens.inventory(in.getAsJsonObject("inventory")));
            long t0 = System.nanoTime();
            PlaceRules rules = new PlaceRules(board);
            long setup = System.nanoTime() - t0;
            Plan plan = null;
            for (int i = 0; i < 20; i++) plan = rules.plan(stock, Set.of(), Set.of()); // warm up
            int runs = 100;
            t0 = System.nanoTime();
            for (int i = 0; i < runs; i++) plan = rules.plan(stock, Set.of(), Set.of());
            double ms = (System.nanoTime() - t0) / 1e6 / runs;
            System.out.printf("[plan-timing] house-large call %d: %d cells to place, %.3f ms per plan (setup %.1f ms)%n",
                call, plan.places().size(), ms, setup / 1e6);
            assertFalse(plan.places().isEmpty());
        }
    }
}
