package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.job.JobPayload;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A question to the planner that changes nothing (the {@code gather_plan} bridge op): {@code want {item or #tag: n}} and
 * what is carried, {@code inventory {item: n}}, answered with the plan as the golden plans have it:
 * {@code tasks} (each with its {@code type}), {@code missing}, {@code cost} and {@code surplus [[item, n]]}.
 * No station stands, nothing has been seen, and no starter tools, spares or food are added.
 */
public final class PlanQuery {
    private PlanQuery() {}

    /** As the planner reads an inventory for a question: room is no matter to a plan. */
    private static final int SLOTS = 36;

    /** @throws IllegalArgumentException {@code bad_request: <field>} */
    public static Map<String, Object> answer(GatherPlanner planner, Map<String, Object> payload) {
        var want = GatherRequest.wants(payload.get("want"));
        var plan = planner.plan(want, new Inventory(carried(payload.getOrDefault("inventory", Map.of())), SLOTS),
            GatherPlanner.Options.DEFAULT);
        return json(plan);
    }

    private static Map<String, Integer> carried(Object raw) {
        var counts = new LinkedHashMap<String, Integer>();
        JobPayload.object(raw, "inventory").forEach((item, count) -> {
            if (item.isBlank() || item.startsWith("#")) throw JobPayload.bad("inventory");
            int n = JobPayload.whole(count, "inventory." + item, 0, Integer.MAX_VALUE);
            if (counts.putIfAbsent(ItemIds.namespaced(item), n) != null) throw JobPayload.bad("duplicate inventory " + item);
        });
        return counts;
    }

    static Map<String, Object> json(GatherPlanner.Plan plan) {
        var out = new LinkedHashMap<String, Object>();
        out.put("tasks", plan.steps().stream().map(PlanQuery::step).toList());
        out.put("missing", plan.missing().stream()
            .map(m -> fields("Missing", "item", m.item(), "reason", m.reason())).toList());
        out.put("cost", plan.cost());
        out.put("surplus", new TreeMap<>(plan.surplus()).entrySet().stream()
            .map(e -> List.<Object>of(e.getKey(), e.getValue())).toList());
        return out;
    }

    /** A step as the golden plans have it; a step under a worn tool's replacement ({@link GatherStep.Hold}) says so. */
    private static Map<String, Object> step(GatherStep step) {
        var out = fieldsOf(step);
        if (!step.hold().equals(GatherStep.Hold.NONE)) {
            var hold = new LinkedHashMap<String, Object>();
            hold.put("awaits", step.hold().awaits());
            hold.put("barred", step.hold().barred());
            out.put("hold", hold);
        }
        return out;
    }

    private static Map<String, Object> fieldsOf(GatherStep step) {
        String type = step.getClass().getSimpleName();
        return switch (step) {
            case GatherStep.Gather s -> fields(type, "block", s.block(), "count", s.count(), "tool_kind", s.toolKind(),
                "min_tier", s.minTier(), "item", s.item(), "item_count", s.itemCount(), "margin", s.margin(),
                "expected", s.expected(), "alternatives", s.alternatives());
            case GatherStep.Hunt s -> fields(type, "entity_type", s.entityType(), "count", s.count(), "item", s.item(),
                "item_count", s.itemCount(), "weapon", s.weapon(), "expected", s.expected(), "margin", s.margin());
            case GatherStep.Shear s -> fields(type, "entity_type", s.entityType(), "count", s.count(), "item", s.item(),
                "item_count", s.itemCount(), "expected", s.expected(), "margin", s.margin());
            case GatherStep.Craft s -> fields(type, "recipe_id", s.recipeId(), "times", s.times(), "station", s.station(),
                "result", s.result(), "ingredients", s.ingredients(), "result_count", s.resultCount());
            case GatherStep.Smelt s -> fields(type, "recipe_id", s.recipeId(), "count", s.count(), "fuel", s.fuel(),
                "fuel_count", s.fuelCount(), "station", s.station(), "result", s.result(), "ingredient", s.ingredient(),
                "result_count", s.resultCount());
            case GatherStep.Transform s -> fields(type, "transform_id", s.transformId(), "count", s.count(),
                "input", s.input(), "output", s.output(), "tool_kind", s.toolKind(), "result_count", s.resultCount());
            case GatherStep.PlaceStation s -> fields(type, "kind", s.kind());
            case GatherStep.Equip s -> fields(type, "item", s.item());
        };
    }

    /** A record as plain Java: its type and its fields, a field with nothing in it kept as null. */
    private static Map<String, Object> fields(String type, Object... pairs) {
        var out = new LinkedHashMap<String, Object>();
        out.put("type", type);
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }
}
