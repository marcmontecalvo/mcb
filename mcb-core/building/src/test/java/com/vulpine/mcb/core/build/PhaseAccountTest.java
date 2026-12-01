package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The body-tick accounts of the benches: where every tick of one, two and three bodies goes, per phase.
 * Measurement, not a gate, and minutes long, so it is tagged {@code bench}: {@code :building:test} leaves it out
 * and {@code :building:bench} runs it. The segment tables (one row per stretch of one body doing one thing) are
 * written as CSV to the folder of the system property {@value #DIR} ({@code -PbenchDir=<folder>}, default
 * {@code mcb-core/building/build/bench}).
 */
@Tag("bench")
class PhaseAccountTest {
    static final String DIR = "mcb.bench.dir";

    private static Path dir() {
        return Path.of(System.getProperty(DIR, "build/bench"));
    }

    private static final List<Integer> BODIES = List.of(1, 2, 3);

    @Test
    void site() {
        for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.SITE, n)));
    }

    @Test
    void structure() {
        for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.STRUCTURE, n)));
    }

    @Test
    void details() {
        for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.DETAILS, n)));
    }

    @Test
    void detailsCleanup() {
        for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.DETAILS_CLEANUP, n)));
    }

    /** More bodies than the product has: where the speed-up saturates. */
    @Test
    void siteManyBodies() {
        for (int n : List.of(4, 6)) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.SITE, n)));
    }

    /** Walking at 100 blocks a tick: what is left is the order, the claims and the waiting. */
    @Test
    void fastWalking() {
        for (PhaseRun.What w : List.of(PhaseRun.What.SITE, PhaseRun.What.DETAILS, PhaseRun.What.STRUCTURE)) {
            for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(w, n).walking(100).cap(20_000)));
        }
    }

    /** The details without the two potted plants, the only cells that cost two different items. */
    @Test
    void detailsWithoutPots() {
        for (int n : BODIES) report(PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.DETAILS_NO_POTS, n)));
    }

    /** The order rules alone: N hands, no walking, no reach, no trips. */
    @Test
    void orderOnly() {
        StringBuilder out = new StringBuilder();
        for (PhaseRun.What w : List.of(PhaseRun.What.SITE, PhaseRun.What.STRUCTURE, PhaseRun.What.DETAILS)) {
            double one = 0;
            for (int n : List.of(1, 2, 3, 1000)) {
                ReadyReplay.Out o = ReadyReplay.run(w, n);
                if (n == 1) one = o.ticks();
                out.append(String.format(Locale.ROOT, "[order] %s hands=%d ticks=%d speedup=%.2f edits=%d work=%d width=%.1f left=%d structure_done=%d%n",
                    w.name().toLowerCase(Locale.ROOT), n, o.ticks(), one / o.ticks(), o.edits(), o.work(), o.width(), o.left(), o.structureDone()));
            }
        }
        System.out.println(out);
        try {
            Path dir = dir();
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("order.txt"), out.toString());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static void report(PhaseRun.Out o) {
        BodyTicks t = o.ticks();
        int n = o.setup().bodies();
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "[account] %s ticks=%d stop=%s left=%s wall=%d ms phases=%s shortfall=%s%n", o.setup().name(),
            o.length(), o.job().snapshot().get("stop"), o.left(), o.wallMillis(), o.job().snapshot().get("milestones"), o.job().snapshot().get("shortfall")));
        Set<String> phases = new LinkedHashSet<>();
        for (BodyTicks.Segment g : t.segments) phases.add(g.phase);
        for (String p : phases) {
            Map<String, Long> totals = t.totals(p);
            long sum = totals.values().stream().mapToLong(Long::longValue).sum();
            out.append("  phase ").append(p).append(" body-ticks ").append(sum).append('\n');
            totals.forEach((k, v) -> out.append(String.format(Locale.ROOT, "    %-55s %6d  %5.1f%%%n", k, v, 100.0 * v / Math.max(1, sum))));
            out.append("    ").append(t.trips(p)).append('\n');
            out.append("    ").append(t.readiness(p)).append('\n');
        }
        out.append("  first edit ").append(t.firstEdit()).append('\n');
        for (com.vulpine.mcb.core.sim.SimBody b : o.result() == null ? List.<com.vulpine.mcb.core.sim.SimBody>of() : o.bodies()) {
            Map<String, Integer> held = new java.util.TreeMap<>(b.inventory().counts());
            held.keySet().retainAll(o.job().crew().ledger().need().keySet());
            out.append("  ").append(b.id()).append(" at ").append(b.feet().text()).append(o.job().crew().members().containsKey(b.id()) ? "" : " (gone)")
                .append(" still holds needed ").append(held).append('\n');
        }
        out.append("  failures ").append(o.result().failures()).append(" stall ").append(o.job().snapshot().get("stall_reason")).append('\n');
        System.out.println(out);
        try {
            Path dir = dir();
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(o.setup().name() + ".csv"), t.csv());
            Files.writeString(dir.resolve(o.setup().name() + ".ready.csv"), t.readyCsv());
            StringBuilder right = new StringBuilder("right,tick\n");
            t.rightAt.forEach((k, v) -> right.append(k).append(',').append(v).append('\n'));
            Files.writeString(dir.resolve(o.setup().name() + ".right.csv"), right.toString());
            StringBuilder structure = new StringBuilder("left,tick\n");
            t.structureLeftAt.forEach((k, v) -> structure.append(k).append(',').append(v).append('\n'));
            Files.writeString(dir.resolve(o.setup().name() + ".structure.csv"), structure.toString());
            Files.writeString(dir.resolve(o.setup().name() + ".txt"), out.toString());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        // the account is complete: every body-tick is in exactly one segment
        long all = t.segments.stream().mapToLong(g -> g.ticks).sum();
        assertEquals(n * o.length(), all, "body-ticks not accounted for");
    }
}
