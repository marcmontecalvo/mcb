package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Settles a job body's action from the reply event of the op it ran ({@code <op>_done} / {@code <op>_failed}), so a
 * job and a bridge client learn the same outcome from the same code. The failure's short code is the op's own reason
 * up to the first colon ({@code cancelled:job_cancel} reads {@code cancelled}, the rest is the detail). Pure: tested
 * by {@code OpOutcomeTest}.
 */
final class OpOutcome {
    private OpOutcome() {}

    /** True for an op's final reply. */
    static boolean settles(String type) {
        return type.endsWith("_done") || type.endsWith("_failed");
    }

    static void settle(ActionHandle handle, String type, Map<String, Object> data) {
        if (type.endsWith("_failed")) {
            String reason = String.valueOf(data.getOrDefault("reason", "failed"));
            int colon = reason.indexOf(':');
            String code = colon < 0 ? reason : reason.substring(0, colon);
            String detail = colon < 0 ? "" : reason.substring(colon + 1);
            if (data.containsKey("placed")) detail = (detail.isEmpty() ? "" : detail + " ") + "placed=" + data.get("placed");
            code = code.isEmpty() ? "failed" : code;
            var blocker = cell(data.get("blocker"));
            if (type.equals("fight_failed") && (data.containsKey("hits") || data.containsKey("kills") || data.containsKey("ticks"))) {
                handle.fail(code, detail, fight(data, code));
            }
            else if (blocker != null) handle.failBlocked(code, detail, blocker);
            else handle.fail(code, detail);
            return;
        }
        if (data.get("furnace") instanceof Map<?, ?> furnace) handle.done(detail(data), furnace(furnace));
        else if (type.equals("fight_done")) handle.done(detail(data), fight(data));
        else handle.done(detail(data), contents(data.get("contents")));
    }

    /** A {@code [x, y, z]} reply field (the block a {@code no_line_of_sight} ray met first), or null. */
    private static Cell cell(Object raw) {
        if (!(raw instanceof List<?> xyz) || xyz.size() != 3 || !xyz.stream().allMatch(Number.class::isInstance)) return null;
        return new Cell(((Number) xyz.get(0)).intValue(), ((Number) xyz.get(1)).intValue(), ((Number) xyz.get(2)).intValue());
    }

    /** The {@code fight} op's counters: {@code kills}, and for a fight with one target {@code killed} and {@code at}. */
    private static FightReport fight(Map<String, Object> data) {
        return fight(data, "");
    }

    /** As above, with the {@code hits}, {@code crits}, {@code damage}, {@code shots}, {@code ticks} and {@code closest} it counted. */
    private static FightReport fight(Map<String, Object> data, String reason) {
        FightReport.At where = null;
        if (data.get("at") instanceof List<?> at) {
            where = new FightReport.At(((Number) at.get(0)).doubleValue(), ((Number) at.get(1)).doubleValue(), ((Number) at.get(2)).doubleValue());
        }
        return new FightReport(((Number) data.getOrDefault("kills", 0)).intValue(), Boolean.TRUE.equals(data.get("killed")), where,
                ((Number) data.getOrDefault("hits", 0)).intValue(), ((Number) data.getOrDefault("crits", 0)).intValue(),
                ((Number) data.getOrDefault("damage", 0)).doubleValue(), ((Number) data.getOrDefault("shots", 0)).intValue(),
                ((Number) data.getOrDefault("ticks", 0)).intValue(), ((Number) data.getOrDefault("closest", FightReport.NONE)).doubleValue(),
                reason);
    }

    /** The {@code furnace} op's state: {@code {input, fuel, output: {item, count}, lit, cook_progress}}. */
    private static FurnaceState furnace(Map<?, ?> state) {
        return new FurnaceState(slot(state.get("input")), slot(state.get("fuel")), slot(state.get("output")),
                (Boolean) state.get("lit"), ((Number) state.get("cook_progress")).doubleValue());
    }

    /** An empty slot's item reads {@code none}. */
    private static FurnaceState.Slot slot(Object raw) {
        var slot = (Map<?, ?>) raw;
        int count = ((Number) slot.get("count")).intValue();
        return count == 0 ? FurnaceState.Slot.EMPTY : FurnaceState.Slot.of((String) slot.get("item"), count);
    }

    /** A container's {@code contents} ({@code [{slot, item, count}]}) as item totals; empty for any other reply. */
    static Map<String, Integer> contents(Object contents) {
        var out = new TreeMap<String, Integer>();
        if (!(contents instanceof List<?> rows)) return out;
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> entry)) continue;
            if (!(entry.get("item") instanceof String item) || !(entry.get("count") instanceof Number count)) continue;
            out.merge(item, count.intValue(), Integer::sum);
        }
        return out;
    }

    /** The fields a log reader wants first; the full reply is in the event log under the same request_sequence. */
    private static String detail(Map<String, Object> data) {
        for (String key : List.of("placed", "broken", "after", "crafted_items", "item")) {
            if (data.containsKey(key)) return key + "=" + data.get(key);
        }
        return "";
    }
}
