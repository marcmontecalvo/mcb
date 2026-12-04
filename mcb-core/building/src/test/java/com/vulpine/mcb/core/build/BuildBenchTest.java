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
        for (StageBench.Run r : runs.values()) {
            assertEquals("until_structure", r.job().snapshot().get("stop"), r.bodies() + " bodies: " + BenchWhy.text(r));
            assertEquals(Map.of(), StageBench.structureLeft(r), r.bodies() + " bodies: " + BenchWhy.text(r));
        }
        assertTrue(runs.get(3).result().ticks() < runs.get(1).result().ticks(),
            "three bodies no faster than one: " + BenchWhy.text(runs.get(3)) + " against " + BenchWhy.text(runs.get(1)));
    }

    /** The stage as saved: one oak slab short, so the plan never finishes and cleanup never starts. */
    @Test
    void detailsFromStructureDone() {
        Map<Integer, StageBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 2; n++) runs.put(n, asSaved(n));
        print("details", runs);
        StageBench.Run one = runs.get(1);
        assertEquals(Map.of("minecraft:oak_slab", 1), one.job().snapshot().get("shortfall"), BenchWhy.text(one));
        System.out.println("details left with 1: " + one.left());
        for (StageBench.Run r : runs.values()) {
            assertEquals(placesLeft(one), placesLeft(r), r.bodies() + " bodies: " + BenchWhy.text(r));
        }
    }

    /** The same with three bodies, which leave what one leaves and end by themselves. */
    @Test
    void detailsFromStructureDoneWithThreeBodies() {
        StageBench.Run r = asSaved(3);
        System.out.println("details with 3: " + BenchWhy.text(r));
        assertEquals("gather_failed", r.job().snapshot().get("stop"), "not over: " + BenchWhy.text(r) + " " + r.job().snapshot());
        StageBench.Run one = asSaved(1);
        assertEquals(placesLeft(one), placesLeft(r), "three bodies: " + BenchWhy.text(r) + " one: " + BenchWhy.text(one));
    }

    /** Wall time a run of the stage as saved may take; a run that ends takes 10 to 30 s. */
    private static final long AS_SAVED_NANOS = 180_000_000_000L;

    private static StageBench.Run asSaved(int bodies) {
        long end = System.nanoTime() + AS_SAVED_NANOS;
        return StageBench.run(StageBench.STRUCTURE_DONE, bodies, null, MAX_TICKS, j -> System.nanoTime() - end > 0);
    }

    /** What is still to be placed; the rest is scaffolding, which stays up until the house is complete. */
    private static java.util.Set<com.vulpine.mcb.core.world.Cell> placesLeft(StageBench.Run r) {
        java.util.Set<com.vulpine.mcb.core.world.Cell> out = new java.util.HashSet<>();
        r.left().forEach((c, w) -> { if (w.startsWith("PLACE")) out.add(c); });
        return out;
    }

    /**
     * The slab handed over, as an operator would: details, doors and the scaffolds' cleanup, under a tick cap. Reported
     * are the cells done, the cells no stand reaches (deferred no_stance) and the cells simply not reached yet; all must be done.
     */
    @Test
    void detailsAndCleanupWithTheMissingSlab() {
        Map<Integer, StageBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 3; n++) {
            runs.put(n, StageBench.run(StageBench.STRUCTURE_DONE, n, null, DETAIL_CAP, Map.of("minecraft:oak_slab", 1),
                j -> false));
        }
        print("details+cleanup", runs);
        for (StageBench.Run r : runs.values()) {
            assertEquals("done", r.job().snapshot().get("stop"), r.bodies() + " bodies: " + BenchWhy.text(r));
            Tally t = tally(r);
            System.out.println("details+cleanup bodies=" + r.bodies() + " " + t);
            assertEquals(new Tally(t.total(), t.total(), 0, 0, 0, 0), t, r.bodies() + " bodies: " + BenchWhy.text(r));
        }
    }

    /** Ticks after which the cleanup bench stops; the longest sound run (one body) ends well inside it. */
    static final long DETAIL_CAP = 12_000;

    /** Where a run left the template's cells. */
    record Tally(int total, int done, int blocked, int unreached, int scaffolds, int shortfall) {
        @Override
        public String toString() {
            return "total=" + total + " done=" + done + " no_stance=" + blocked
                + " not_reached=" + unreached + " scaffolds_standing=" + scaffolds + " shortfall=" + shortfall;
        }
    }

    static Tally tally(StageBench.Run r) {
        int blocked = 0, unreached = 0;
        for (var e : r.left().entrySet()) {
            if (e.getValue().contains("no_stance")) blocked++;
            else unreached++;
        }
        int scaffolds = r.job().board().scaffolds().size();
        Object sf = r.job().snapshot().get("shortfall");
        int short_ = sf instanceof Map<?, ?> m ? m.size() : 0;
        int total = r.job().board().template().cells().size();
        int left = r.left().size();
        return new Tally(total, total - left, blocked, unreached, scaffolds, short_);
    }

    /** No scaffold stands and every template cell is right. */
    static boolean allDone(BuildJob job) {
        return job.board().scaffolds().isEmpty() && job.board().template().cells().keySet().stream()
            .allMatch(c -> job.board().verdict(c) == com.vulpine.mcb.core.build.rules.Verdict.OK);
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
