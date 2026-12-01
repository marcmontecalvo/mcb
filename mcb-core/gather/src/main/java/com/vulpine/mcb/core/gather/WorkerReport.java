package com.vulpine.mcb.core.gather;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One worker's rows of the job snapshot. */
final class WorkerReport {
    private WorkerReport() {}

    static List<Map<String, Object>> rows(GatherPlanner.Plan plan, GatherStep running, String owner) {
        var rows = new ArrayList<Map<String, Object>>();
        for (var planned : plan.steps()) {
            String item = switch (planned) {
                case GatherStep.Gather s -> s.item();
                case GatherStep.Craft s -> s.result();
                case GatherStep.Smelt s -> s.result();
                case GatherStep.Transform s -> s.output();
                case GatherStep.Hunt s -> s.item();
                case GatherStep.Shear s -> s.item();
                case GatherStep.Equip s -> s.item();
                case GatherStep.PlaceStation s -> "minecraft:" + s.kind();
            };
            int count = switch (planned) {
                case GatherStep.Gather s -> s.itemCount();
                case GatherStep.Hunt s -> s.itemCount();
                case GatherStep.Shear s -> s.itemCount();
                case GatherStep.Craft s -> s.resultCount();
                case GatherStep.Smelt s -> s.resultCount();
                case GatherStep.Transform s -> s.resultCount();
                default -> 1;
            };
            rows.add(Map.of("step", rows.size() + 1, "kind", planned.getClass().getSimpleName(), "item", item, "count", count,
                "done", 0, "owner", owner, "status", planned == running ? "running" : "ready"));
        }
        return List.copyOf(rows);
    }

    static Map<String, Object> metrics(GatherOps ops, String step) {
        var data = new LinkedHashMap<String, Object>();
        data.put("state", ops.wait);
        data.put("step", step);
        data.put("mined", ops.mined);
        data.put("killed", ops.killed);
        data.put("crafted", ops.crafted);
        data.put("smelted", ops.smelted);
        data.put("picked", ops.picked);
        data.put("walk_ticks", ops.walkTicks);
        data.put("act_ticks", ops.actTicks);
        data.put("idle_ticks", ops.idleTicks);
        data.put("stalls", ops.watch.stalls().size());
        data.put("failed", Map.copyOf(ops.failures));
        return Collections.unmodifiableMap(data);
    }
}
