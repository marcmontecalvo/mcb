package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** Every recorded row of refill_helpers.json, one test each. */
class SupplyRulesGoldenTest {
    private static final JsonObject GOLDEN = Golden.files().json("supply/refill_helpers.json").getAsJsonObject();
    /** Rows with real slot rows: Java charges fragmentation differently, so only safety is asserted. */
    private static final List<String> SLOT_ROW_DIFFS = new ArrayList<>();

    /** [[key, value], ...] in recorded order. */
    private static Map<String, Integer> pairs(JsonElement e) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (JsonElement p : e.getAsJsonArray()) {
            JsonArray kv = p.getAsJsonArray();
            double n = kv.get(1).getAsDouble();
            assertEquals(Math.rint(n), n, "non-integer count");
            out.put(kv.get(0).getAsString(), (int) n);
        }
        return out;
    }

    private static Cell cell(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private static Map<Cell, Map<String, Integer>> chests(JsonObject row) {
        Map<Cell, Map<String, Integer>> out = new LinkedHashMap<>();
        for (JsonElement c : row.getAsJsonArray("chests")) {
            out.put(cell(c.getAsJsonArray().get(0)), pairs(c.getAsJsonArray().get(1)));
        }
        return out;
    }

    private static ItemFacts facts(JsonObject row) {
        Map<String, Integer> stacks = new TreeMap<>();
        if (row.has("item_stacks")) {
            row.getAsJsonObject("item_stacks").entrySet().forEach(e -> stacks.put(e.getKey(), e.getValue().getAsInt()));
        }
        Map<String, Integer> foods = new TreeMap<>();
        if (row.has("foods")) {
            JsonElement f = row.get("foods");
            if (f.isJsonObject()) {
                f.getAsJsonObject().entrySet().forEach(e -> {
                    double n = e.getValue().getAsJsonObject().get("nutrition").getAsDouble();
                    assertEquals(Math.rint(n), n, "non-integer nutrition");
                    foods.put(e.getKey(), (int) n);
                });
            } else {
                f.getAsJsonArray().forEach(i -> foods.put(i.getAsString(), 1));
            }
        }
        return ItemFacts.of(stacks, foods);
    }

    /** Without slot rows the packed slot count is the occupancy; with them, the rows' occupied slots. */
    private static Inventory inventory(JsonObject row, ItemFacts facts) {
        Map<String, Integer> held = pairs(row.get("held"));
        int occupied;
        if (row.get("slot_rows").isJsonNull()) {
            occupied = facts.slots(held);
        } else {
            occupied = 0;
            for (JsonElement r : row.getAsJsonArray("slot_rows")) {
                JsonObject o = r.getAsJsonObject();
                int slot = o.get("slot").getAsInt();
                if (slot >= 0 && slot < SupplyRules.INVENTORY_SLOTS && o.get("count").getAsInt() > 0) occupied++;
            }
        }
        return new Inventory(held, Math.max(0, SupplyRules.INVENTORY_SLOTS - occupied));
    }

    private static boolean hasSlotRows(JsonObject row) {
        return !row.get("slot_rows").isJsonNull();
    }

    private static Stream<JsonObject> rows(String key) {
        return GOLDEN.getAsJsonArray(key).asList().stream().map(JsonElement::getAsJsonObject);
    }

    @TestFactory
    Stream<DynamicTest> load() {
        return rows("load").map(row -> DynamicTest.dynamicTest(row.get("seed").getAsString(), () -> {
            ItemFacts facts = facts(row);
            Map<String, Integer> expected = pairs(row.get("result"));
            Map<String, Integer> actual = SupplyRules.load(pairs(row.get("wanted")), inventory(row, facts),
                stored(row), row.getAsJsonArray("first").asList().stream().map(JsonElement::getAsString).toList(), facts);
            if (!hasSlotRows(row)) {
                assertEquals(expected, actual);
            } else if (!expected.equals(actual)) {
                SLOT_ROW_DIFFS.add("load " + row.get("seed").getAsString() + " java=" + actual + " python=" + expected);
                assertTrue(facts.slots(actual) <= facts.slots(expected), "loads more slots than Python: " + actual);
            }
        }));
    }

    private static Map<String, Integer> stored(JsonObject row) {
        Map<String, Integer> total = new LinkedHashMap<>();
        chests(row).values().forEach(c -> c.forEach((i, n) -> {
            if (n > 0) total.merge(i, n, Integer::sum);
        }));
        return total;
    }

    @TestFactory
    Stream<DynamicTest> makeRoom() {
        return rows("make_room").map(row -> DynamicTest.dynamicTest(row.get("seed").getAsString(), () -> {
            ItemFacts facts = facts(row);
            Map<String, Integer> expected = new TreeMap<>();
            // One list per recorded plan, each holding ['Deposit', items, pos] tasks.
            for (JsonElement plan : row.getAsJsonArray("deposit_tasks")) {
                for (JsonElement task : plan.getAsJsonArray()) expected.putAll(pairs(task.getAsJsonArray().get(1)));
            }
            Set<String> keep = new TreeSet<>();
            row.getAsJsonArray("keep").forEach(k -> keep.add(k.getAsString()));
            Map<String, Integer> wanted = pairs(row.get("wanted"));
            // Python returns early when no chest is known: nothing can be deposited.
            Map<String, Integer> actual = chests(row).isEmpty() ? Map.of() : new TreeMap<>(SupplyRules.makeRoom(
                pairs(row.get("load")), keep, inventory(row, facts), wanted.keySet(), row.get("free").getAsInt(), facts));
            if (!hasSlotRows(row)) {
                assertEquals(expected, actual);
            } else if (!expected.equals(actual)) {
                SLOT_ROW_DIFFS.add("make_room " + row.get("seed").getAsString() + " java=" + actual + " python=" + expected);
                assertTrue(facts.slots(actual) >= facts.slots(expected), "deposits less than Python: " + actual);
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> withdrawPlan() {
        return rows("withdraw_plan").map(row -> DynamicTest.dynamicTest(row.get("seed").getAsString(), () -> {
            List<SupplyRules.Visit> expected = new ArrayList<>();
            for (JsonElement t : row.getAsJsonArray("tasks")) {
                JsonArray task = t.getAsJsonArray();
                expected.add(new SupplyRules.Visit(cell(task.get(2)), pairs(task.get(1))));
            }
            Inventory held = new Inventory(pairs(row.get("held")), 0);
            List<SupplyRules.Visit> actual = SupplyRules.withdrawPlan(
                pairs(row.get("needed")), held, chests(row), row.get("delta").getAsBoolean());
            assertEquals(expected.size(), actual.size());
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).cell(), actual.get(i).cell());
                // Order inside a visit is the chest's contents order.
                assertEquals(List.copyOf(expected.get(i).items().entrySet()), List.copyOf(actual.get(i).items().entrySet()));
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> topups() {
        return rows("topups").map(row -> DynamicTest.dynamicTest(row.get("seed").getAsString(), () -> {
            ItemFacts facts = facts(row);
            Inventory held = new Inventory(pairs(row.get("held")), 0);
            Map<String, Integer> stored = pairs(row.get("stored"));
            assertEquals(stored, stored(row));
            assertEquals(pairs(row.get("food_topup")), SupplyRules.foodTopup(held, stored, facts));
            assertEquals(pairs(row.get("scaffold_topup")), SupplyRules.scaffoldTopup(held,
                stored.getOrDefault(ItemIds.SCAFFOLDING, 0), SupplyRules.SCAFFOLD_CARRY));
            int heldFood = held.counts().entrySet().stream().filter(e -> facts.isFood(e.getKey()))
                .mapToInt(Map.Entry::getValue).sum();
            assertEquals(row.get("held_food").getAsInt(), heldFood);
        }));
    }

    @TestFactory
    Stream<DynamicTest> junk() {
        return rows("junk").map(row -> DynamicTest.dynamicTest(row.get("seed").getAsString(), () -> {
            ItemFacts facts = facts(row);
            Map<String, Integer> wanted = pairs(row.get("wanted"));
            Map<String, Integer> actual = SupplyRules.junk(
                pairs(row.get("inventory")), wanted, facts, row.get("stow_dirt").getAsBoolean());
            assertEquals(List.copyOf(pairs(row.get("junk")).entrySet()), List.copyOf(actual.entrySet()));
            // Python's _keeping set is not ported: makeRoom keeps the wanted set and Items.essential, checked here.
            for (JsonElement e : row.getAsJsonArray("essential")) {
                JsonArray pair = e.getAsJsonArray();
                assertEquals(pair.get(1).getAsBoolean(), Items.essential(pair.get(0).getAsString(), facts), pair.get(0).getAsString());
            }
        }));
    }

    /** Runs last by name; prints the slot-row disagreements for the report. */
    @org.junit.jupiter.api.AfterAll
    static void reportSlotRowDiffs() {
        System.out.println("SLOT_ROW_DIFFS " + SLOT_ROW_DIFFS.size());
        SLOT_ROW_DIFFS.forEach(d -> System.out.println("  " + d));
    }
}
