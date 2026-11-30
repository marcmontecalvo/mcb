package com.vulpine.mcb.core.sim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * What a simulation run measured.
 *
 * @param ticks ticks stepped
 * @param finished the run's stop condition held (false: it hit maxTicks)
 * @param jobs job id -> final hub status ({@code DONE}, {@code FAILED}...) of every job started
 * @param bodies per body, in the order added
 * @param closestBodies smallest distance between the feet of two bodies seen at any tick
 *     (feet positions, blocks; {@link Double#POSITIVE_INFINITY} with fewer than two bodies)
 * @param ticksWithin2 ticks on which some pair of bodies was closer than 2 blocks
 */
public record SimResult(
    long ticks,
    boolean finished,
    SortedMap<String, String> jobs,
    Map<String, BodyStats> bodies,
    double closestBodies,
    long ticksWithin2) {

    /**
     * Ticks of one body by what it did, plus failures by reason. Every tick a body spends in a
     * running job is exactly one of walking, acting, idle; blocked ticks are the walking ticks
     * spent waiting for another body or person.
     */
    public record BodyStats(long walking, long acting, long idle, long blocked, double walkedBlocks,
                            int actions, SortedMap<String, Integer> failures) {}

    private static final Gson GSON = new GsonBuilder().serializeNulls().create();

    /** Failed actions of all bodies by reason. */
    public SortedMap<String, Integer> failures() {
        SortedMap<String, Integer> sum = new TreeMap<>();
        bodies.values().forEach(b -> b.failures().forEach((reason, n) -> sum.merge(reason, n, Integer::sum)));
        return sum;
    }

    /**
     * A small fixed-width table, one row per body, then one summary line. With ids of up to four
     * characters the header reads exactly {@code body walk act idle blocked walked actions failures}.
     */
    public String table() {
        int idWidth = Math.max(4, bodies.keySet().stream().mapToInt(String::length).max().orElse(0));
        String row = "%-" + idWidth + "s %4s %3s %4s %7s %6s %7s %s";
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, row, "body", "walk", "act", "idle", "blocked", "walked", "actions", "failures"));
        bodies.forEach((id, s) -> lines.add(String.format(Locale.ROOT, row, id, s.walking(), s.acting(), s.idle(),
            s.blocked(), String.format(Locale.ROOT, "%.1f", s.walkedBlocks()), s.actions(), counts(s.failures()))));
        String closest = Double.isInfinite(closestBodies) ? "inf" : String.format(Locale.ROOT, "%.2f", closestBodies);
        String jobList = jobs.isEmpty() ? "-" : jobs.entrySet().stream()
            .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
        lines.add("ticks=" + ticks + " finished=" + finished + " closest=" + closest + " within2=" + ticksWithin2
            + " jobs=" + jobList);
        return String.join("\n", lines);
    }

    /** The same numbers as JSON (stable key order; an infinite closest distance is null). */
    public String json() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticks", ticks);
        out.put("finished", finished);
        out.put("closest", Double.isInfinite(closestBodies) ? null : closestBodies);
        out.put("within2", ticksWithin2);
        out.put("jobs", new LinkedHashMap<>(jobs));
        out.put("failures", new LinkedHashMap<>(failures()));
        Map<String, Object> perBody = new LinkedHashMap<>();
        bodies.forEach((id, s) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("walking", s.walking());
            m.put("acting", s.acting());
            m.put("idle", s.idle());
            m.put("blocked", s.blocked());
            m.put("walked", s.walkedBlocks());
            m.put("actions", s.actions());
            m.put("failures", new LinkedHashMap<>(s.failures()));
            perBody.put(id, m);
        });
        out.put("bodies", perBody);
        return GSON.toJson(out);
    }

    private static String counts(SortedMap<String, Integer> failures) {
        if (failures.isEmpty()) return "-";
        return failures.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(","));
    }

    @Override
    public String toString() { return table(); }
}
