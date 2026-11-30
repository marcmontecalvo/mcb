package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

/**
 * Every recorded next_actions call of golden/order/*: the main call and each variant whose kwargs are
 * the zones order. The storeys order is not ported (an A/B variant; zones is the default), so
 * {@code snapshots_storeys} and the {@code order_storeys} variants are skipped.
 */
class NextActionsSnapshotsGoldenTest {
    static final List<String> FILES = OrderGoldens.FILES;

    @ParameterizedTest
    @FieldSource("FILES")
    void everyZonesCallMatchesPython(String file) {
        JsonObject golden = OrderGoldens.load(file);
        Template template = OrderGoldens.template(golden);
        Map<String, int[]> tally = new TreeMap<>(); // label -> {matched, total}
        List<String> failures = new ArrayList<>();
        for (JsonElement e : golden.getAsJsonArray("snapshots_zones")) {
            JsonObject snap = e.getAsJsonObject();
            JsonObject in = snap.getAsJsonObject("input");
            WorldView world = GoldenWorlds.of(in.get("world"));
            BuildBoard board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 1));
            PlaceRules rules = new PlaceRules(board);
            check("main", snap.get("call").getAsInt(), board, rules, in.getAsJsonObject("inventory"), in.getAsJsonObject("kwargs"),
                in.getAsJsonArray("scaffolds"), in.getAsJsonArray("skipped"), snap, tally, failures);
            for (JsonElement v : snap.getAsJsonArray("variants")) {
                JsonObject var = v.getAsJsonObject();
                JsonObject kwargs = var.getAsJsonObject("kwargs");
                if (kwargs.has("order") && !kwargs.get("order").getAsString().equals("zones")) continue;
                check(var.get("label").getAsString(), snap.get("call").getAsInt(), board, rules, var.getAsJsonObject("inventory"),
                    kwargs, var.getAsJsonArray("scaffolds_before"), var.getAsJsonArray("skipped"), var, tally, failures);
            }
        }
        StringBuilder line = new StringBuilder(file + ":");
        tally.forEach((label, n) -> line.append(' ').append(label).append(' ').append(n[0]).append('/').append(n[1]));
        System.out.println("[order-golden] " + line);
        assertTrue(failures.isEmpty(), failures.size() + " differences, first: " + failures.subList(0, Math.min(5, failures.size())));
        assertEquals(8, tally.size(), "main + 7 zones variants");
    }

    private static void check(String label, int call, BuildBoard board, PlaceRules rules, JsonObject inventory, JsonObject kwargs,
                              com.google.gson.JsonArray scaffoldsIn, com.google.gson.JsonArray skippedIn, JsonObject want,
                              Map<String, int[]> tally, List<String> failures) {
        Set<Cell> scaffolds = new HashSet<>(OrderGoldens.cells(scaffoldsIn));
        Set<Cell> skipped = OrderGoldens.cells(skippedIn);
        List<Act> got = NextActionsAdapter.nextActions(board, rules, OrderGoldens.inventory(inventory),
            kwargs.get("limit").getAsInt(), scaffolds, skipped, OrderGoldens.cellOrNull(kwargs, "near"),
            OrderGoldens.cellOrNull(kwargs, "focus"), kwargs.has("fetch_first") && kwargs.get("fetch_first").getAsBoolean());
        String diff = OrderGoldens.difference(want.getAsJsonArray("output"), OrderGoldens.json(got));
        if (diff.isEmpty() && !OrderGoldens.sorted(OrderGoldens.cells(want.getAsJsonArray("scaffolds_after"))).equals(OrderGoldens.sorted(scaffolds))) {
            diff = "scaffolds_after";
        }
        int[] n = tally.computeIfAbsent(label, k -> new int[2]);
        n[1]++;
        if (diff.isEmpty()) n[0]++;
        else failures.add("call " + call + " " + label + " " + diff);
    }
}
