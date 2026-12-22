package com.vulpine.mcb.core.body;

import java.util.List;
import java.util.Map;

/**
 * How an escape ended; a cornered failure carries the motion counted up to then without an {@code end}.
 *
 * @param end how it ended ({@code clear} or {@code timeout}); empty on a failure
 * @param ticks how long the escape ran
 * @param jumps sprint-jumps taken
 * @param distance horizontal blocks covered from the start
 * @param nearest nearest hostile distance at the end in blocks, or null when none was seen
 * @param health body health at the end, or non-finite when unknown
 * @param pushes foes pushed off with wind charges on the way
 * @param pushLog a row for each of those pushes
 * @param moves the abilities the escape used, by name ({@code pearl_escape}, {@code glide_escape}, {@code wind_push}) with a count
 */
public record EscapeReport(String end, int ticks, int jumps, double distance, Double nearest, double health,
        int pushes, List<Map<String, Object>> pushLog, Map<String, Integer> moves) {
    public EscapeReport {
        end = end == null ? "" : end;
        pushLog = FightReport.Details.copyRows(pushLog);
        moves = moves == null ? Map.of() : Map.copyOf(moves);
    }

    /** An escape that names no abilities. */
    public EscapeReport(String end, int ticks, int jumps, double distance, Double nearest, double health,
            int pushes, List<Map<String, Object>> pushLog) {
        this(end, ticks, jumps, distance, nearest, health, pushes, pushLog, Map.of());
    }

    /** An escape that pushed nothing off. */
    public EscapeReport(String end, int ticks, int jumps, double distance, Double nearest, double health) {
        this(end, ticks, jumps, distance, nearest, health, 0, List.of());
    }

    /** Writes this report's step telemetry fields into {@code out}. */
    public void putStepFields(Map<String, Object> out) {
        out.put("ticks", ticks);
        out.put("jumps", jumps);
        out.put("distance", distance);
        if (!end.isEmpty()) out.put("end", end);
        if (nearest != null && Double.isFinite(nearest)) out.put("nearest", nearest);
        if (Double.isFinite(health)) out.put("health", health);
        if (pushes > 0) out.put("pushes", pushes);
        if (!pushLog.isEmpty()) out.put("push_log", pushLog);
        if (!moves.isEmpty()) out.put("moves", moves);
    }
}
