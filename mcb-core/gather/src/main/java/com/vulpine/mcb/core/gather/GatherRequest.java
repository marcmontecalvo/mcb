package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

record GatherRequest(Map<String, Integer> wants, Cell home, int exploreCap, int visionRadius,
                     Set<String> keep, boolean deliver, Cell container, boolean starter, GatherPlanner.Kit kit,
                     Set<Cell> protectedCells, boolean finishDeposits) {
    /** As many as the largest template a build takes. */
    private static final int MAX_PROTECTED = 32_768;

    /** {@code want}: item or {@code #tag} to a count of at least one, namespaced; never empty. */
    static Map<String, Integer> wants(Object raw) {
        var wants = new LinkedHashMap<String, Integer>();
        JobPayload.object(raw, "want").forEach((item, count) -> {
            if (item.isBlank() || item.equals("#")) throw JobPayload.bad("want");
            String id = item.startsWith("#") ? "#" + ItemIds.namespaced(item.substring(1)) : ItemIds.namespaced(item);
            int n = JobPayload.whole(count, "want." + item, 1, Integer.MAX_VALUE);
            if (wants.putIfAbsent(id, n) != null) throw JobPayload.bad("duplicate want " + item);
        });
        if (wants.isEmpty()) throw JobPayload.bad("want");
        return wants;
    }

    static GatherRequest read(Map<String, Object> payload) {
        var wants = wants(payload.get("want"));
        Cell home = payload.get("home") == null ? null : JobPayload.cell(payload.get("home"), "home");
        var delivery = payload.get("deliver") == null ? Map.<String, Object>of()
            : JobPayload.object(payload.get("deliver"), "deliver");
        Cell container = delivery.get("container") == null ? null : JobPayload.cell(delivery.get("container"), "deliver.container");
        var keep = payload.containsKey("keep") ? Set.copyOf(JobPayload.ids(payload, "keep").stream()
            .map(ItemIds::namespaced).toList()) : Set.<String>of();
        Object value = payload.getOrDefault("starter_tools", true);
        if (!(value instanceof Boolean starter)) throw JobPayload.bad("starter_tools");
        if (!(payload.getOrDefault("finish_deposits", true) instanceof Boolean finish)) throw JobPayload.bad("finish_deposits");
        return new GatherRequest(Collections.unmodifiableMap(wants), home, bounded(payload, "explore_cap", 64, 0, 64),
            bounded(payload, "vision_radius", 32, 1, 64), keep, payload.get("deliver") != null, container, starter,
            new GatherPlanner.Kit(bounded(payload, "spare_pickaxes", 3, 0, 64), bounded(payload, "carry_logs", 16, 0, 2304)),
            cells(payload, "protected_cells", MAX_PROTECTED), finish);
    }

    private static Set<Cell> cells(Map<String, Object> payload, String field, int max) {
        return JobPayload.list(payload.getOrDefault(field, List.of()), field, max).stream()
            .map(c -> JobPayload.cell(c, field)).collect(Collectors.toUnmodifiableSet());
    }

    private static int bounded(Map<String, Object> payload, String field, int fallback, int low, int high) {
        return JobPayload.whole(payload.getOrDefault(field, fallback), field, low, high);
    }
}
