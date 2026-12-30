package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

record GatherRequest(Map<String, Integer> wants, Cell home, int exploreCap, int visionRadius,
                     Set<String> keep, boolean deliver, Cell container, Cell base, boolean starter, GatherPlanner.Kit kit,
                     Set<Cell> protectedCells, boolean finishDeposits, boolean grabOres, boolean seenOnly, Map<String, Integer> reserve) {
    /** As many as the largest template a build takes. */
    private static final int MAX_PROTECTED = 32_768;
    /** More kinds of item than the game has: a large build keeps hundreds (the dome 862). */
    private static final int MAX_KEEP = 4096;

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

    /** {@code reserve}: item to a count of at least one, namespaced; may be empty. */
    private static Map<String, Integer> reserve(Object raw) {
        if (raw == null) return Map.of();
        var reserve = new LinkedHashMap<String, Integer>();
        JobPayload.object(raw, "reserve").forEach((item, count) -> {
            if (item.isBlank()) throw JobPayload.bad("reserve");
            int n = JobPayload.whole(count, "reserve." + item, 1, Integer.MAX_VALUE);
            if (reserve.putIfAbsent(ItemIds.namespaced(item), n) != null) throw JobPayload.bad("duplicate reserve " + item);
        });
        return Collections.unmodifiableMap(reserve);
    }

    static GatherRequest read(Map<String, Object> payload) {
        var wants = wants(payload.get("want"));
        Cell home = payload.get("home") == null ? null : JobPayload.cell(payload.get("home"), "home");
        var delivery = payload.get("deliver") == null ? Map.<String, Object>of()
            : JobPayload.object(payload.get("deliver"), "deliver");
        Cell container = delivery.get("container") == null ? null : JobPayload.cell(delivery.get("container"), "deliver.container");
        Cell base = delivery.get("base") == null ? null : JobPayload.cell(delivery.get("base"), "deliver.base");
        var keep = keep(payload.getOrDefault("keep", List.of()));
        Object value = payload.getOrDefault("starter_tools", true);
        if (!(value instanceof Boolean starter)) throw JobPayload.bad("starter_tools");
        if (!(payload.getOrDefault("finish_deposits", true) instanceof Boolean finish)) throw JobPayload.bad("finish_deposits");
        if (!(payload.getOrDefault("grab_ores", true) instanceof Boolean grab)) throw JobPayload.bad("grab_ores");
        if (!(payload.getOrDefault("seen_only", false) instanceof Boolean seen)) throw JobPayload.bad("seen_only");
        return new GatherRequest(Collections.unmodifiableMap(wants), home, bounded(payload, "explore_cap", 64, 0, 64),
            bounded(payload, "vision_radius", 32, 1, 64), keep, payload.get("deliver") != null, container, base, starter,
            new GatherPlanner.Kit(bounded(payload, "spare_pickaxes", 3, 0, 64), bounded(payload, "carry_logs", 16, 0, 2304)),
            cells(payload, "protected_cells", MAX_PROTECTED), finish, grab, seen,
            reserve(payload.get("reserve")));
    }

    /** {@code keep}: items by id or item key; a special item keeps all of its id. */
    private static Set<String> keep(Object raw) {
        return JobPayload.list(raw, "keep", MAX_KEEP).stream().map(item -> {
            if (!(item instanceof String s) || s.isBlank()) throw JobPayload.bad("keep");
            return ItemKey.id(ItemIds.namespaced(s));
        }).collect(Collectors.toUnmodifiableSet());
    }

    /** Cells as rows of three numbers, or from a build's own errand, which protects its whole template, as they are. */
    private static Set<Cell> cells(Map<String, Object> payload, String field, int max) {
        if (payload.get(field) instanceof FixedCells fixed) return fixed;
        return JobPayload.list(payload.getOrDefault(field, List.of()), field, max).stream()
            .map(c -> JobPayload.cell(c, field)).collect(Collectors.toUnmodifiableSet());
    }

    private static int bounded(Map<String, Object> payload, String field, int fallback, int low, int high) {
        return JobPayload.whole(payload.getOrDefault(field, fallback), field, low, high);
    }
}
