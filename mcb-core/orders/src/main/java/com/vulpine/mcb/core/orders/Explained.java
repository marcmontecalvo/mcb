package com.vulpine.mcb.core.orders;

import java.util.List;
import java.util.Set;

/**
 * What a bot answers to "what are you doing?", in one line.
 *
 * @param running the job it is in, or null
 * @param chore   what it does unasked, by name
 * @param feet    where it is, or null without a body
 * @param moved   when it last moved
 */
record Explained(Order running, int queued, World.Guarding guarding, String chore, String lastFailure, List<Double> feet, double moved) {
    /** A job that gets no further for this long, with the bot standing still, has stalled. */
    static final double STALL_S = 20;
    /** Stages in which standing still is the job, or the night. */
    private static final Set<String> QUIET = Set.of("waiting", "lost sight", "sleeping");

    String at(double now) {
        if (feet == null) return "My body is not in the world right now.";
        String paused = running == null ? "" : " (" + running.intent + " paused)";
        if (guarding.defending() != null) return "Defending: " + guarding.defending() + paused + ".";
        if (guarding.sleeping()) return "Sleeping in a bed until morning" + paused + ".";
        if (guarding.chore()) return "Looking after the farm: " + chore + ".";
        String failure = lastFailure == null ? "" : " Last failure: " + lastFailure + ".";
        if (running == null) {
            return "Idle at " + JobPlans.where(JobPlans.cellOf(feet)) + (queued == 0 ? "" : "; " + queued + " queued") + "." + failure;
        }
        var progress = running.progress();
        String stage = running.stage() == null ? "starting" : running.stage();
        var total = Json.number(progress, "total");
        var done = Json.number(progress, "done");
        String counts = total == null || total.doubleValue() == 0 ? ""
                : " " + plain(done == null ? 0 : done.doubleValue()) + "/" + plain(total.doubleValue());
        double age = now - Math.max(running.updated(), moved);
        if (age > STALL_S && !QUIET.contains(stage)) {
            return "Stalled on " + running.intent + " (" + stage + counts + "), no progress for " + Math.round(age) + "s;"
                    + (failure.isEmpty() ? " no failure reported." : failure);
        }
        String detail = Json.text(progress, "detail"), part = Json.text(progress, "part");
        if (detail == null || detail.isEmpty()) detail = part;
        return "Running " + running.intent + ": " + stage + counts + (detail == null || detail.isEmpty() ? "" : " (" + detail + ")") + ".";
    }

    /** 12, not 12.0. */
    private static String plain(double n) { return n == Math.rint(n) ? String.valueOf((long) n) : String.valueOf(n); }
}
