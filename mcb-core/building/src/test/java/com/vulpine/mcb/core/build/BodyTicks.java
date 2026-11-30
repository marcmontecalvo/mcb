package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Where every body-tick of a build run went. Called once per simulated tick after the job and the bodies
 * moved ({@link #sample}); it reads what the job already holds (the cached plan by reflection, never
 * {@link Crew#work}, which would evaluate the rules and release deferrals at another moment than the job
 * does), so a run with the recorder has the same ticks as one without.
 *
 * <p>A tick is one of: walking to a spot, acting, fetching, idle, or gone (the stall rule took the body
 * out of the job). Walks are judged by what came after them: a walk with no landed edit before the next
 * walk, fetch or wait is a wasted one. Idle ticks carry the reason at that moment ({@link #idleCause}).
 */
final class BodyTicks {
    /** A stretch of one body doing one thing. */
    static final class Segment {
        final String body;
        final String use;
        final String what;
        final String phase;
        final long start;
        long ticks, blocked;
        int edits;
        int failed;
        Cell from, to;
        /** What the body carried when the stretch began, and (a fetch) what it brought. */
        Map<String, Integer> carried = Map.of();
        String got = "";

        Segment(String body, String use, String what, String phase, long start, Cell from) {
            this.body = body;
            this.use = use;
            this.what = what;
            this.phase = phase;
            this.start = start;
            this.from = from;
        }
    }

    /** The job's ready work at one tick, as all bodies see it. */
    record Ready(long tick, String phase, int layerTasks, int aboveLayer, int zones, int deferred, int left, int busy) {}

    private static final class Last {
        long idle, walk, act, fetch;
        int edits, failed;
        Segment segment;
    }

    final List<Segment> segments = new ArrayList<>();
    final List<Ready> ready = new ArrayList<>();
    /** First tick at which this many template cells were right (for equal-work comparisons). */
    final TreeMap<Integer, Long> rightAt = new TreeMap<>();
    /** First tick at which this few structure cells were left to place. */
    final TreeMap<Integer, Long> structureLeftAt = new TreeMap<>();
    private Crew.Work counted;
    private final Map<String, Last> last = new LinkedHashMap<>();
    private final Field workField;

    BodyTicks() {
        try {
            workField = Crew.class.getDeclaredField("work");
            workField.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    private Crew.Work work(Crew crew) {
        try {
            return (Crew.Work) workField.get(crew);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    void sample(Simulation sim, BuildJob job) {
        Crew crew = job.crew();
        long tick = sim.tick();
        Crew.Work work = work(crew);
        String phase = job.phase() == null ? "structure" : job.phase().text();
        if (phase.equals("site") && work != null) phase += "/" + siteStage(crew, work);
        int busy = 0;
        for (SimBody b : sim.bodies()) {
            WorkerStats s = job.stats().get(b.id());
            Last l = last.computeIfAbsent(b.id(), k -> new Last());
            int edits = s.placed + s.broken + s.used + s.already;
            int failed = s.failed.values().stream().mapToInt(Integer::intValue).sum();
            String use, what = String.valueOf(s.task);
            if (s.walkTicks > l.walk) use = "walk";
            else if (s.actTicks > l.act) use = "act";
            else if (s.fetchTicks > l.fetch) use = "fetch";
            else if (s.idleTicks > l.idle) use = "idle";
            else use = "gone";
            if (use.equals("idle")) what = idleCause(crew, work, b.id(), tick) + " [" + s.task + "]" + missing(crew, work, sim, b.id(), tick);
            if (use.equals("act")) what = "act"; // one segment per stand, not per block
            if (use.equals("gone")) what = s.state;
            if (!use.equals("idle") && !use.equals("gone")) busy++;
            Segment g = l.segment;
            if (g == null || !g.use.equals(use) || !g.what.equals(what) || !g.phase.equals(phase)) {
                if (g != null && g.use.equals("fetch")) {
                    StringBuilder got = new StringBuilder();
                    for (Map.Entry<String, Integer> e : b.inventory().counts().entrySet()) {
                        int more = e.getValue() - g.carried.getOrDefault(e.getKey(), 0);
                        if (more > 0) got.append(e.getKey().replace("minecraft:", "")).append('=').append(more).append(' ');
                    }
                    g.got = got.toString();
                }
                g = new Segment(b.id(), use, what, phase, tick, b.feet());
                if (use.equals("fetch")) g.carried = new TreeMap<>(b.inventory().counts());
                segments.add(g);
                l.segment = g;
            }
            g.ticks++;
            g.to = b.feet();
            if (b.blocked()) g.blocked++;
            g.edits += edits - l.edits;
            g.failed += failed - l.failed;
            l.walk = s.walkTicks;
            l.act = s.actTicks;
            l.fetch = s.fetchTicks;
            l.idle = s.idleTicks;
            l.edits = edits;
            l.failed = failed;
        }
        int layer = 0, above = 0, aside = 0;
        Set<Zone> zones = new HashSet<>();
        if (work != null) {
            for (BuildTask t : work.pool().tasks()) {
                if (crew.deferrals.deferred(t.cell(), tick)) {
                    aside++;
                } else if (t.reachOnly()) {
                    above++;
                } else {
                    layer++;
                    zones.add(crew.zoneOf(t));
                }
            }
        }
        BuildBoard board = crew.board;
        int left = board.count(Verdict.PLACE) + board.count(Verdict.BREAK) + board.count(Verdict.USE);
        ready.add(new Ready(tick, phase, layer, above, zones.size(), aside, left, busy));
        rightAt.putIfAbsent(board.size() - left, tick);
        if (work != null && work != counted) {
            counted = work;
            int s = 0;
            for (var p : work.plan().places()) if (p.structure()) s++;
            structureLeftAt.putIfAbsent(s, tick);
        }
    }

    private String stage = "start";

    /** The global stage the site is in, read off its ready work (it stays the last one while nothing is ready). */
    private String siteStage(Crew crew, Crew.Work work) {
        boolean place = false, log = false, leaf = false, cut = false;
        for (BuildTask t : work.pool().tasks()) {
            String state = crew.board.world().state(t.cell());
            if (t.kind() == BuildTask.Kind.PLACE) place = true;
            else if (state != null && state.contains("_log")) log = true;
            else if (state != null && state.contains("_leaves")) leaf = true;
            else cut = true;
        }
        if (log) stage = "1logs";
        else if (place) stage = "3fills";
        else if (cut) stage = "2cuts";
        else if (leaf) stage = "4leaves";
        return stage;
    }

    /** The first ready task {@code id} lacks an item for: what, who carries it, and what that body is doing. */
    private String missing(Crew crew, Crew.Work work, Simulation sim, String id, long tick) {
        if (work == null || !crew.members().containsKey(id)) return "";
        for (BuildTask t : work.pool().tasks()) {
            if (t.reachOnly() || crew.deferrals.deferred(t.cell(), tick)) continue;
            for (Map.Entry<String, Integer> e : t.cost().entrySet()) {
                if (crew.members().get(id).inventory().has(e.getKey(), e.getValue())) continue;
                StringBuilder out = new StringBuilder(" needs ").append(e.getKey()).append(" for ").append(t.kind()).append(' ').append(t.cell().text());
                if (crew.ledger().stored().getOrDefault(e.getKey(), 0) > 0) out.append(" chest");
                for (SimBody o : sim.bodies()) {
                    int n = o.id().equals(id) ? 0 : o.inventory().count(e.getKey());
                    if (n == 0) continue;
                    Last l = last.get(o.id());
                    out.append(' ').append(o.id()).append(" has ").append(n).append(crew.members().containsKey(o.id()) ? "" : " (gone)")
                        .append(l == null || l.segment == null ? "" : " " + l.segment.use);
                }
                return out.toString();
            }
        }
        return "";
    }

    /** Why a body had nothing to do: from the ready work, the claims on it and the items it needs. */
    private static String idleCause(Crew crew, Crew.Work work, String id, long tick) {
        if (work == null) return "no_plan";
        if (!crew.members().containsKey(id)) return "taken_out_this_tick";
        List<BuildTask> tasks = new ArrayList<>();
        for (BuildTask t : work.pool().tasks()) {
            if (!crew.deferrals.deferred(t.cell(), tick) && !crew.options.protectedCells().contains(t.cell())) tasks.add(t);
        }
        if (tasks.isEmpty()) {
            return crew.deferrals.snapshot(tick).isEmpty() ? "nothing_ready" : "nothing_ready_rest_deferred";
        }
        tasks.removeIf(BuildTask::reachOnly);
        if (tasks.isEmpty()) return "only_above_layer_ready";
        tasks.removeIf(t -> crew.claims().heldByOther(ClaimKey.cell(t.cell()), id, tick));
        if (tasks.isEmpty()) return "all_ready_being_edited_by_others";
        List<BuildTask> affordable = new ArrayList<>(tasks);
        affordable.removeIf(t -> !LocalOrder.affordable(t, crew.members().get(id).inventory()));
        if (affordable.isEmpty()) {
            SupplyLedger ledger = crew.ledger();
            boolean chest = false, other = false;
            for (BuildTask t : tasks) {
                for (Map.Entry<String, Integer> e : t.cost().entrySet()) {
                    if (crew.members().get(id).inventory().has(e.getKey(), e.getValue())) continue;
                    chest |= ledger.stored().getOrDefault(e.getKey(), 0) > 0;
                    for (String o : crew.members().keySet()) other |= !o.equals(id) && ledger.carried(o).count(e.getKey()) > 0;
                }
            }
            return "lacks_items(" + (chest ? "in_chest" : "") + (other ? (chest ? "+" : "") + "on_other_body" : "")
                + (!chest && !other ? "nowhere" : "") + ")";
        }
        affordable.removeIf(t -> {
            Optional<String> o = crew.claims().owner(Scout.cover(t.cell()), tick);
            return o.isPresent() && !o.get().equals(id);
        });
        if (affordable.isEmpty()) return "all_ready_covered_by_others";
        return "ready_and_free_but_no_stand";
    }

    // ---- the tables ----

    /** Body-ticks per category, summed over bodies, for the segments of {@code phase} (null: all). */
    Map<String, Long> totals(String phase) {
        Map<String, Long> out = new TreeMap<>();
        for (int i = 0; i < segments.size(); i++) {
            Segment g = segments.get(i);
            if (phase != null && !g.phase.equals(phase)) continue;
            switch (g.use) {
                case "walk" -> {
                    out.merge(useful(i) ? "walk to work" : "walk, nothing done after", g.ticks - g.blocked, Long::sum);
                    out.merge("walk, blocked by a body", g.blocked, Long::sum);
                }
                case "fetch" -> {
                    out.merge("fetch", g.ticks - g.blocked, Long::sum);
                    out.merge("fetch, blocked by a body", g.blocked, Long::sum);
                }
                case "act" -> {
                    long bad = Math.min(g.ticks, g.failed);
                    out.merge("act", g.ticks - bad, Long::sum);
                    out.merge("act, failed edit", bad, Long::sum);
                }
                case "idle" -> out.merge("idle: " + g.what.replaceAll(" \\[.*", ""), g.ticks, Long::sum);
                default -> out.merge("gone (" + g.what + ")", g.ticks, Long::sum);
            }
        }
        out.values().removeIf(n -> n == 0);
        return out;
    }

    /** An edit landed after the walk before this body walked, fetched or waited again. */
    private boolean useful(int i) {
        Segment w = segments.get(i);
        if (w.edits > 0) return true;
        for (int j = i + 1; j < segments.size(); j++) {
            Segment g = segments.get(j);
            if (!g.body.equals(w.body)) continue;
            return g.use.equals("act") && g.edits > 0;
        }
        return false;
    }

    /** walks, wasted walks, fetches, fetch ticks, edits, edits per useful walk, mean walk length. */
    String trips(String phase) {
        int walks = 0, wasted = 0, fetches = 0, edits = 0, failed = 0;
        long walkTicks = 0, fetchTicks = 0;
        for (int i = 0; i < segments.size(); i++) {
            Segment g = segments.get(i);
            if (phase != null && !g.phase.equals(phase)) continue;
            edits += g.edits;
            failed += g.failed;
            if (g.use.equals("walk")) {
                walks++;
                walkTicks += g.ticks;
                if (!useful(i)) wasted++;
            } else if (g.use.equals("fetch")) {
                fetches++;
                fetchTicks += g.ticks;
            }
        }
        return String.format(Locale.ROOT, "walks=%d (no edit after: %d) mean=%.1f ticks, fetches=%d mean=%.1f ticks, edits=%d failed=%d, edits/walk=%.2f",
            walks, wasted, walks == 0 ? 0.0 : (double) walkTicks / walks, fetches, fetches == 0 ? 0.0 : (double) fetchTicks / fetches,
            edits, failed, walks == 0 ? 0.0 : (double) edits / walks);
    }

    /** Mean ready layer tasks, zones with one and busy bodies over the ticks of {@code phase}. */
    String readiness(String phase) {
        long n = 0, layer = 0, zones = 0, busy = 0, none = 0, few = 0;
        for (Ready r : ready) {
            if (phase != null && !r.phase().equals(phase)) continue;
            n++;
            layer += r.layerTasks();
            zones += r.zones();
            busy += r.busy();
            if (r.layerTasks() == 0) none++;
            if (r.zones() < 3) few++;
        }
        if (n == 0) return "no ticks";
        return String.format(Locale.ROOT, "ticks=%d ready tasks mean=%.1f, zones with ready work mean=%.2f, busy bodies mean=%.2f, "
            + "ticks with none ready=%d, with under 3 zones ready=%d", n, (double) layer / n, (double) zones / n, (double) busy / n, none, few);
    }

    /** Ticks each body needs until its first landed edit. */
    Map<String, Long> firstEdit() {
        Map<String, Long> out = new TreeMap<>();
        for (Segment g : segments) if (g.edits > 0) out.putIfAbsent(g.body, g.start);
        return out;
    }

    String csv() {
        StringBuilder out = new StringBuilder("body,phase,use,start,ticks,blocked,edits,failed,from,to,what,got\n");
        for (Segment g : segments) {
            out.append(String.join(",", g.body, g.phase, g.use, "" + g.start, "" + g.ticks, "" + g.blocked, "" + g.edits, "" + g.failed,
                g.from.text().replace(',', ' '), g.to.text().replace(',', ' '), g.what.replace(',', ' '), g.got)).append('\n');
        }
        return out.toString();
    }

    String readyCsv() {
        StringBuilder out = new StringBuilder("tick,phase,layer,above,zones,deferred,left,busy\n");
        for (Ready r : ready) {
            out.append(r.tick()).append(',').append(r.phase()).append(',').append(r.layerTasks()).append(',').append(r.aboveLayer())
                .append(',').append(r.zones()).append(',').append(r.deferred()).append(',').append(r.left()).append(',').append(r.busy()).append('\n');
        }
        return out.toString();
    }
}
