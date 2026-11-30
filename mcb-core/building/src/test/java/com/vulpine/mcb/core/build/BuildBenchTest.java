package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimResult;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The speed bench: house-large with one, two and three bodies, structure from site_ready until
 * structure_done, then details from the structure_done stage. Prints the table the report quotes.
 */
class BuildBenchTest {
    static final long MAX_TICKS = 120_000;

    @Test
    void structureFromSiteReady() {
        Map<Integer, StageBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 3; n++) runs.put(n, StageBench.run(StageBench.SITE_READY, n, BuildOptions.UNTIL_STRUCTURE, MAX_TICKS));
        print("structure", runs);
        StageBench.Run one = runs.get(1);
        StringBuilder left = new StringBuilder("structure cells left after one body:\n");
        StageBench.structureLeft(one).forEach((c, w) -> left.append("  ").append(c.text()).append(' ').append(w).append('\n'));
        System.out.println(left);
        for (StageBench.Run r : runs.values()) {
            assertEquals("until_structure", r.job().snapshot().get("stop"), String.valueOf(r.job().snapshot()));
        }
        assertTrue(runs.get(3).result().ticks() < runs.get(1).result().ticks());
    }

    /** The stage as saved: one oak slab short, so the plan never finishes and cleanup never starts. */
    @Test
    void detailsFromStructureDone() {
        Map<Integer, StageBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 3; n++) runs.put(n, StageBench.run(StageBench.STRUCTURE_DONE, n, null, MAX_TICKS));
        print("details", runs);
        StageBench.Run one = runs.get(1);
        assertEquals(Map.of("minecraft:oak_slab", 1), one.job().snapshot().get("shortfall"));
        System.out.println("details left with 1: " + one.left());
    }

    /**
     * The slab handed over, as an operator would: details, doors and the scaffolds' cleanup. The sim's
     * flower pot takes no plant, so those two cells never count. SIM LIMIT: the simulated walker cannot
     * drop down from a roof (getting off one is the navigator's job, in stages), so a body that ends up
     * on a wall top stalls there and cells only reachable from the ground stay undone. The test therefore
     * runs under a tick cap and reports what the build can show: cells done, cells the walker could not
     * reach (deferred no_stance, plus scaffolds still standing) and cells simply not reached yet.
     */
    @Test
    void detailsAndCleanupWithTheMissingSlab() {
        Map<Integer, StageBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 3; n++) {
            runs.put(n, StageBench.run(StageBench.STRUCTURE_DONE, n, null, DETAIL_CAP, Map.of("minecraft:oak_slab", 1),
                BuildBenchTest::onlyPotsLeft));
        }
        print("details+cleanup", runs);
        for (StageBench.Run r : runs.values()) {
            Tally t = tally(r);
            System.out.println("details+cleanup bodies=" + r.bodies() + " " + t);
            assertTrue(t.done() >= t.total() * 0.95, "cells done " + t);
            assertTrue(t.blocked() <= t.total() * 0.02, "cells the walker could not reach " + t);
        }
    }

    /** Ticks after which the cleanup bench stops; the longest sound run (one body) ends well inside it. */
    static final long DETAIL_CAP = 12_000;

    /** Where a run left the template's cells. */
    record Tally(int total, int done, int pots, int blocked, int unreached, int scaffolds, int shortfall) {
        @Override
        public String toString() {
            return "total=" + total + " done=" + done + " pots(sim)=" + pots + " blocked_by_walker=" + blocked
                + " not_reached=" + unreached + " scaffolds_standing=" + scaffolds + " shortfall=" + shortfall;
        }
    }

    static Tally tally(StageBench.Run r) {
        var cells = r.job().board().template().cells();
        int pots = 0, blocked = 0, unreached = 0;
        for (var e : r.left().entrySet()) {
            if (cells.get(e.getKey()).startsWith("minecraft:potted_")) pots++;
            else if (e.getValue().contains("no_stance")) blocked++;
            else unreached++;
        }
        int scaffolds = r.job().board().scaffolds().size();
        Object sf = r.job().snapshot().get("shortfall");
        int short_ = sf instanceof Map<?, ?> m ? m.size() : 0;
        int total = cells.size();
        int left = r.left().size();
        return new Tally(total, total - left, pots, blocked, unreached, scaffolds, short_);
    }

    /** No scaffold stands and every template cell is right but the potted plants the sim cannot pot. */
    static boolean onlyPotsLeft(BuildJob job) {
        if (!job.board().scaffolds().isEmpty()) return false;
        for (var e : job.board().template().cells().entrySet()) {
            if (job.board().verdict(e.getKey()) != com.vulpine.mcb.core.build.rules.Verdict.OK
                && !e.getValue().startsWith("minecraft:potted_")) {
                return false;
            }
        }
        return true;
    }

    static void print(String what, Map<Integer, StageBench.Run> runs) {
        long base = runs.get(1).result().ticks();
        StringBuilder out = new StringBuilder("[bench] " + what + "\n");
        for (StageBench.Run r : runs.values()) {
            SimResult s = r.result();
            out.append(String.format(Locale.ROOT,
                "bodies=%d ticks=%d speedup=%.2f stop=%s plans=%d floods=%d (%.0f ms) ways=%d (%.0f ms) wall=%d ms%n",
                r.bodies(), s.ticks(), (double) base / s.ticks(), r.job().snapshot().get("stop"), r.job().plans(), r.floods(),
                r.floodMillis(), r.ways(), r.wayMillis(), r.wallMillis()));
            out.append(s.table()).append('\n');
            @SuppressWarnings("unchecked")
            Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) r.job().snapshot().get("bodies");
            bodies.forEach((id, b) -> out.append(String.format(Locale.ROOT,
                "  %s placed=%s broken=%s already=%s walk=%s act=%s fetch=%s idle=%s stalls=%s failed=%s%n", id, b.get("placed"),
                b.get("broken"), b.get("already"), b.get("walk_ticks"), b.get("act_ticks"), b.get("fetch_ticks"),
                b.get("idle_ticks"), b.get("stalls"), b.get("failed"))));
            Map<String, Integer> why = new java.util.TreeMap<>();
            Map<com.vulpine.mcb.core.world.Cell, String> structure = StageBench.structureLeft(r);
            r.left().forEach((c, w) -> why.merge((structure.containsKey(c) ? "S " : "D ") + w.split(" minecraft")[0], 1, Integer::sum));
            out.append("  left=").append(why).append('\n');
            out.append("  milestones=").append(r.job().snapshot().get("milestones")).append(" deferred=")
                .append(((java.util.List<?>) r.job().snapshot().get("deferred")).size()).append(" shortfall=")
                .append(r.job().snapshot().get("shortfall")).append('\n');
        }
        System.out.println(out);
    }
}
