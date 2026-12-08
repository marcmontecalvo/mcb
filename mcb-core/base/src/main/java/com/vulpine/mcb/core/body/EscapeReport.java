package com.vulpine.mcb.core.body;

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
 */
public record EscapeReport(String end, int ticks, int jumps, double distance, Double nearest, double health) {
    public EscapeReport {
        end = end == null ? "" : end;
    }

    /** Writes this report's step telemetry fields into {@code out}. */
    public void putStepFields(Map<String, Object> out) {
        out.put("ticks", ticks);
        out.put("jumps", jumps);
        out.put("distance", distance);
        if (!end.isEmpty()) out.put("end", end);
        if (nearest != null && Double.isFinite(nearest)) out.put("nearest", nearest);
        if (Double.isFinite(health)) out.put("health", health);
    }
}
