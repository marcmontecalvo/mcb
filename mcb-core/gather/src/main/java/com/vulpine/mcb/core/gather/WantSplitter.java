package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleBiFunction;

final class WantSplitter {
    private static final int MIN_SHARE = 32;

    private WantSplitter() {}

    static Map<String, Map<String, Integer>> divide(Map<String, Integer> wants, List<Body> workers,
                                                  GatherPlanner planner, ToDoubleBiFunction<Body, String> headStart) {
        var allocation = new LinkedHashMap<String, Map<String, Integer>>();
        workers.forEach(body -> allocation.put(body.id(), new LinkedHashMap<>()));
        if (workers.isEmpty()) return allocation;
        wants.forEach((item, count) -> {
            var members = planner.members(item);
            var order = workers.stream().sorted(Comparator
                .comparingInt((Body body) -> -members.stream().mapToInt(body.inventory()::count).sum())
                .thenComparingDouble(body -> headStart.applyAsDouble(body, item)).thenComparing(Body::id)).toList();
            int remaining = count;
            for (Body body : order) {
                int held = Math.min(remaining, members.stream().mapToInt(body.inventory()::count).sum());
                if (held > 0) allocation.get(body.id()).put(item, held);
                remaining -= held;
            }
            if (remaining == 0) return;
            int owners = Math.clamp(remaining / MIN_SHARE, 1, order.size());
            for (int i = 0; i < owners; i++) {
                int portion = Math.ceilDiv(remaining, owners - i);
                allocation.get(order.get(i).id()).merge(item, portion, Integer::sum);
                remaining -= portion;
            }
        });
        allocation.replaceAll((id, share) -> Collections.unmodifiableMap(share));
        return Collections.unmodifiableMap(allocation);
    }
}
