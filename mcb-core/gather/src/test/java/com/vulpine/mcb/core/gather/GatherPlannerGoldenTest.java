package com.vulpine.mcb.core.gather;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GatherPlannerGoldenTest {
    private static final GatherPlanner PLANNER = new GatherPlanner(GamePack.vanilla());

    static List<JsonObject> cases() {
        var rows = Golden.files().json("gather/plan.json").getAsJsonObject().getAsJsonArray("cases");
        return StreamSupport.stream(rows.spliterator(), false).map(JsonElement::getAsJsonObject).toList();
    }

    @ParameterizedTest(name = "{index}")
    @MethodSource("cases")
    void planMatchesPython(JsonObject row) {
        String name = row.get("name").getAsString();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, List<Integer>> wear = new LinkedHashMap<>();
        for (var raw : row.getAsJsonArray("inventory")) {
            var stack = raw.getAsJsonObject();
            String item = stack.get("item").getAsString();
            counts.merge(item, stack.get("count").getAsInt(), Integer::sum);
            if (stack.has("damage")) wear.computeIfAbsent(item, key -> new ArrayList<>())
                .add(stack.get("max_damage").getAsInt() - stack.get("damage").getAsInt());
        }
        var stations = strings(row.get("stations")).stream()
            .map(s -> Station.valueOf(s.toUpperCase(Locale.ROOT))).collect(java.util.stream.Collectors.toSet());
        Map<String, Double> prefer = null;
        if (!row.get("prefer").isJsonNull()) {
            prefer = new LinkedHashMap<>();
            for (var raw : row.getAsJsonArray("prefer")) {
                var pair = raw.getAsJsonArray();
                prefer.put(pair.get(0).getAsString(), pair.get(1).getAsDouble());
            }
        }
        var kit = row.get("kit").isJsonNull() ? null : new GatherPlanner.Kit(
            row.getAsJsonArray("kit").get(0).getAsInt(), row.getAsJsonArray("kit").get(1).getAsInt());
        var options = new GatherPlanner.Options(stations, java.util.Set.copyOf(strings(row.get("known"))),
            prefer, row.get("food").isJsonNull() ? 0 : row.get("food").getAsInt(), row.get("starter").getAsBoolean(), kit);
        var actual = PLANNER.plan(counts(row.get("targets")), new Inventory(counts, 36, wear), options);
        // the same serialization the gather_plan op answers with
        var json = new GsonBuilder().serializeNulls().create().toJsonTree(PlanQuery.json(actual)).getAsJsonObject();
        assertEquals(row.get("tasks"), json.get("tasks"), name);
        assertEquals(row.get("missing"), json.get("missing"), name);
        double cost = row.get("cost").getAsDouble();
        assertEquals(cost, actual.cost(), Math.max(1e-9, cost * 1e-6), name);
        assertEquals(counts(row.get("surplus")), actual.surplus(), name);
    }

    static Map<String, Integer> counts(JsonElement json) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (var raw : json.getAsJsonArray()) {
            var pair = raw.getAsJsonArray();
            counts.put(pair.get(0).getAsString(), pair.get(1).getAsInt());
        }
        return counts;
    }

    private static List<String> strings(JsonElement json) {
        return StreamSupport.stream(json.getAsJsonArray().spliterator(), false).map(JsonElement::getAsString).toList();
    }
}
