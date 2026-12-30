package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.EscapeReport;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
            if (data.containsKey("inside")) handle.filled(code, detail, slots(data.get("inside")));
            else if (data.containsKey("fixture")) handle.furnished(code, detail, fixture(data.get("fixture")));
            else if (data.containsKey("sign")) handle.wrote(code, detail, sign(data.get("sign")));
            else if (type.equals("fight_failed") && hasFightTelemetry(data)) {
                handle.fail(code, detail, fight(data, code));
            } else if (type.equals("escape_failed") && (data.containsKey("ticks") || data.containsKey("jumps"))) {
                handle.fail(code, detail, escape(data));
            }
            else if (blocker != null) handle.failBlocked(code, detail, blocker);
            else handle.fail(code, detail);
            return;
        }
        if (data.get("furnace") instanceof Map<?, ?> furnace) handle.done(detail(data), furnace(furnace));
        else if (data.containsKey("inside")) handle.filled(null, detail(data), slots(data.get("inside")));
        else if (data.containsKey("fixture")) handle.furnished(null, detail(data), fixture(data.get("fixture")));
        else if (data.containsKey("sign")) handle.wrote(null, detail(data), sign(data.get("sign")));
        else if (type.equals("fight_done")) handle.done(detail(data), fight(data));
        else if (type.equals("escape_done")) handle.done(detail(data), escape(data));
        else handle.done(detail(data), contents(data.get("contents")));
    }

    /** A {@code [x, y, z]} reply field (the block a {@code no_line_of_sight} ray met first), or null. */
    private static Cell cell(Object raw) {
        if (!(raw instanceof List<?> xyz) || xyz.size() != 3 || !xyz.stream().allMatch(Number.class::isInstance)) return null;
        return new Cell(((Number) xyz.get(0)).intValue(), ((Number) xyz.get(1)).intValue(), ((Number) xyz.get(2)).intValue());
    }

    private static boolean hasFightTelemetry(Map<String, Object> data) {
        return data.containsKey("hits") || data.containsKey("kills") || data.containsKey("ticks")
                || data.get("killed_by") != null || data.get("hurt_by") != null;
    }

    /** The {@code fight} op's counters: {@code kills}, and for a fight with one target {@code killed} and {@code at}. */
    /** The movement abilities a fight result counted: lunge jabs, held lunges, launches, a pack's own ways in and the jumps of a run. */
    private static Map<String, Integer> moves(Map<String, Object> data) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (String key : new String[] {"lunges", "lunges_held", "launches", "dives", "riptides", "throws", "throw_returns", "smashes", "smash_damage", "shielded",
                "pack_ticks", "leaps", "kite_turns", "surges", "crowd_ticks", "crowd_swings"}) {
            int n = (int) Math.round(num(data.get(key), 0).doubleValue());
            if (n > 0) out.put(key, n);
        }
        return out;
    }

    private static FightReport fight(Map<String, Object> data) {
        return fight(data, "");
    }

    /** As above, with the {@code hits}, {@code crits}, {@code damage}, {@code shots}, {@code ticks}, {@code closest} and {@link FightReport.Details} it counted. */
    private static FightReport fight(Map<String, Object> data, String reason) {
        FightReport.At where = null;
        if (data.get("at") instanceof List<?> at && at.size() >= 3
                && at.get(0) instanceof Number x && at.get(1) instanceof Number y && at.get(2) instanceof Number z) {
            where = new FightReport.At(x.doubleValue(), y.doubleValue(), z.doubleValue());
        }
        Double health = data.get("health") instanceof Number n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : null;
        String end = data.get("end") instanceof String s ? s : "";
        int flees = num(data.get("flees"), 0).intValue();
        int raises = num(data.get("raises"), 0).intValue();
        int blockTicks = num(data.get("block_ticks"), 0).intValue();
        Map<String, Integer> killTypes = intMap(data.get("kill_types"));
        Map<String, Double> hurtBy = doubleMap(data.get("hurt_by"));
        String killedBy = data.get("killed_by") instanceof String s ? s : null;
        Map<String, Integer> lance = intMap(data.get("lance"));
        List<Map<String, Object>> chargeLog = rows(data.get("charge_log"));
        var details = new FightReport.Details(health, end, flees, raises, blockTicks, killTypes, hurtBy, killedBy, lance, chargeLog,
                num(data.get("smashes"), 0).intValue(), num(data.get("smash_damage"), 0).doubleValue(),
                num(data.get("fall_taken"), 0).doubleValue(), data.get("smash_given_up") instanceof String s ? s : "",
                rows(data.get("smash_log")), num(data.get("pushes"), 0).intValue(), rows(data.get("push_log")), moves(data),
                rows(data.get("fly_log")));
        return new FightReport(num(data.get("kills"), 0).intValue(), Boolean.TRUE.equals(data.get("killed")), where,
                num(data.get("hits"), 0).intValue(), num(data.get("crits"), 0).intValue(),
                num(data.get("damage"), 0).doubleValue(), num(data.get("shots"), 0).intValue(),
                num(data.get("ticks"), 0).intValue(), num(data.get("closest"), FightReport.NONE).doubleValue(),
                reason, details);
    }

    private static EscapeReport escape(Map<String, Object> data) {
        String end = data.get("end") instanceof String s ? s : "";
        int ticks = num(data.get("ticks"), 0).intValue();
        int jumps = num(data.get("jumps"), 0).intValue();
        double distance = num(data.get("distance"), 0.0).doubleValue();
        Double nearest = data.get("nearest") instanceof Number n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : null;
        double health = data.get("health") instanceof Number n ? n.doubleValue() : Double.NaN;
        int pushes = num(data.get("pushes"), 0).intValue();
        var moves = new LinkedHashMap<String, Integer>();
        if (Boolean.TRUE.equals(data.get("pearled"))) moves.put("pearl_escape", 1);
        if (Boolean.TRUE.equals(data.get("glided"))) moves.put("glide_escape", 1);
        if (pushes > 0) moves.put("wind_push", pushes);
        return new EscapeReport(end, ticks, jumps, distance, nearest, health, pushes, rows(data.get("push_log")), moves);
    }

    private static Number num(Object raw, Number fallback) {
        return raw instanceof Number n ? n : fallback;
    }

    private static Map<String, Integer> intMap(Object raw) {
        if (!(raw instanceof Map<?, ?> entries) || entries.isEmpty()) return Map.of();
        var out = new LinkedHashMap<String, Integer>();
        for (var e : entries.entrySet()) {
            if (e.getKey() instanceof String k && e.getValue() instanceof Number v) out.put(k, v.intValue());
        }
        return out;
    }

    private static Map<String, Double> doubleMap(Object raw) {
        if (!(raw instanceof Map<?, ?> entries) || entries.isEmpty()) return Map.of();
        var out = new LinkedHashMap<String, Double>();
        for (var e : entries.entrySet()) {
            if (e.getKey() instanceof String k && e.getValue() instanceof Number v) out.put(k, v.doubleValue());
        }
        return out;
    }

    private static List<Map<String, Object>> rows(Object raw) {
        if (!(raw instanceof List<?> rows) || rows.isEmpty()) return List.of();
        var out = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> entry)) continue;
            var map = new LinkedHashMap<String, Object>();
            for (var e : entry.entrySet()) {
                if (e.getKey() instanceof String k) map.put(k, e.getValue());
            }
            out.add(map);
        }
        return out;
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

    /** A container's {@code contents} ({@code [{slot, item, count, data?}]}) as totals by item key; empty for any other reply. */
    static Map<String, Integer> contents(Object contents) {
        var out = new TreeMap<String, Integer>();
        if (!(contents instanceof List<?> rows)) return out;
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> entry)) continue;
            if (!(entry.get("item") instanceof String item) || !(entry.get("count") instanceof Number count)) continue;
            out.merge(entry.get("data") instanceof String data ? item + data : item, count.intValue(), Integer::sum);
        }
        return out;
    }

    /** A fill's {@code inside} (rows as in {@link #contents}), slot by slot. */
    private static List<SlotItem> slots(Object inside) {
        var out = new ArrayList<SlotItem>();
        for (var row : rows(inside)) {
            if (!(row.get("slot") instanceof Number slot) || !(row.get("item") instanceof String item)
                    || !(row.get("count") instanceof Number count)) continue;
            out.add(new SlotItem(slot.intValue(), row.get("data") instanceof String data ? item + data : item, count.intValue()));
        }
        return out;
    }

    private static Fixture fixture(Object there) {
        return BodyFixture.read(new Gson().toJsonTree(there).getAsJsonObject());
    }

    private static SignText sign(Object says) {
        return CellData.sign(new Gson().toJsonTree(says).getAsJsonObject());
    }

    /** The fields a log reader wants first; the full reply is in the event log under the same request_sequence. */
    private static String detail(Map<String, Object> data) {
        for (String key : List.of("placed", "broken", "after", "crafted_items", "item")) {
            if (data.containsKey(key)) return key + "=" + data.get(key);
        }
        return "";
    }
}
