package com.vulpine.mcb.core.gather;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.item.GamePack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The read-only plan query behind the {@code gather_plan} bridge op: a request map in, the plan as JSON-ready maps out. */
class PlanQueryTest {
    private static final GatherPlanner PLANNER = new GatherPlanner(GamePack.vanilla());

    /** The golden cases the query can ask for: no options beyond what is wanted and what is carried. */
    static List<JsonObject> plainCases() {
        return GatherPlannerGoldenTest.cases().stream().filter(row -> row.getAsJsonArray("stations").isEmpty()
            && row.getAsJsonArray("known").isEmpty() && row.get("prefer").isJsonNull() && row.get("food").isJsonNull()
            && !row.get("starter").getAsBoolean() && row.get("kit").isJsonNull()
            && StreamSupport.stream(row.getAsJsonArray("inventory").spliterator(), false)
                .noneMatch(s -> s.getAsJsonObject().has("damage"))).toList();
    }

    @ParameterizedTest(name = "{index}")
    @MethodSource("plainCases")
    void answersWithTheGoldenPlan(JsonObject row) {
        String name = row.get("name").getAsString();
        var want = new LinkedHashMap<String, Object>();
        for (var raw : row.getAsJsonArray("targets")) {
            var pair = raw.getAsJsonArray();
            if (pair.get(1).getAsInt() > 0) want.put(pair.get(0).getAsString(), pair.get(1).getAsDouble());
        }
        if (want.isEmpty()) return; // a request must want something
        var inventory = new LinkedHashMap<String, Object>();
        for (var raw : row.getAsJsonArray("inventory")) {
            var stack = raw.getAsJsonObject();
            inventory.merge(stack.get("item").getAsString(), stack.get("count").getAsDouble(),
                (a, b) -> (Double) a + (Double) b);
        }
        var answer = json(PlanQuery.answer(PLANNER, Map.of("want", want, "inventory", inventory)));
        assertEquals(row.get("tasks"), answer.get("tasks"), name);
        assertEquals(row.get("missing"), answer.get("missing"), name);
        double cost = row.get("cost").getAsDouble();
        assertEquals(cost, answer.get("cost").getAsDouble(), Math.max(1e-9, cost * 1e-6), name);
        // a surplus is a map: its pairs go out by item name, the golden has them as found
        assertEquals(GatherPlannerGoldenTest.counts(row.get("surplus")),
            GatherPlannerGoldenTest.counts(answer.get("surplus")), name);
    }

    @Test
    void enoughGoldenCasesReachTheQuery() {
        assertTrue(plainCases().size() >= 20, "plain golden cases: " + plainCases().size());
    }

    @Test
    void namesWithoutANamespaceAreVanilla() {
        var bare = json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("oak_planks", 4), "inventory", Map.of("oak_log", 1))));
        var full = json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("minecraft:oak_planks", 4),
            "inventory", Map.of("minecraft:oak_log", 1))));
        assertEquals(full, bare);
    }

    @Test
    void whatIsCarriedIsNotGatheredAndNoInventoryIsAnEmptyOne() {
        var carried = json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("oak_planks", 4), "inventory", Map.of("oak_log", 1))));
        var bare = json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("oak_planks", 4))));
        assertFalse(types(carried).contains("Gather"), carried.toString());
        assertTrue(types(bare).contains("Gather"), bare.toString());
    }

    @Test
    void aStockOfNoneIsCarriedAsNothing() {
        assertEquals(json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("oak_planks", 4)))),
            json(PlanQuery.answer(PLANNER, Map.of("want", Map.of("oak_planks", 4), "inventory", Map.of("oak_log", 0)))));
    }

    @Test
    void aMalformedRequestNamesTheField() {
        refused(Map.of(), "want");
        refused(Map.of("want", Map.of()), "want");
        refused(Map.of("want", Map.of("oak_planks", 0)), "want.oak_planks");
        refused(Map.of("want", Map.of("oak_planks", 1, "minecraft:oak_planks", 2)), "duplicate want");
        refused(Map.of("want", Map.of("oak_planks", 1), "inventory", List.of()), "inventory");
        refused(Map.of("want", Map.of("oak_planks", 1), "inventory", Map.of("oak_log", -1)), "inventory.oak_log");
        refused(Map.of("want", Map.of("oak_planks", 1), "inventory", Map.of("#logs", 1)), "inventory");
        refused(Map.of("want", Map.of("oak_planks", 1), "inventory", Map.of("oak_log", 1, "minecraft:oak_log", 1)),
            "duplicate inventory");
    }

    private static void refused(Map<String, Object> payload, String field) {
        var error = assertThrows(IllegalArgumentException.class, () -> PlanQuery.answer(PLANNER, payload));
        assertTrue(error.getMessage().startsWith("bad_request: " + field), error.getMessage());
    }

    private static List<String> types(JsonObject answer) {
        return StreamSupport.stream(answer.getAsJsonArray("tasks").spliterator(), false)
            .map(JsonElement::getAsJsonObject).map(task -> task.get("type").getAsString()).toList();
    }

    private static JsonObject json(Map<String, Object> answer) {
        return new GsonBuilder().serializeNulls().create().toJsonTree(answer).getAsJsonObject();
    }
}
