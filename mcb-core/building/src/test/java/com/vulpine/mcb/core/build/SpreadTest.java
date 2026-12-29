package com.vulpine.mcb.core.build;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * How long house-large takes one body and three, averaged over where they begin. The same build swings by a third from
 * the start position alone, so a change to how work is picked is judged by these means and not by one run.
 */
@Tag("bench")
class SpreadTest {
    private static final int[][] STARTS = {{0, 0}, {5, 0}, {-5, 3}, {0, -6}, {-3, -3}, {4, 5}, {-7, 0}, {2, -4}};
    private static final List<Integer> CREWS = List.of(1, 3);

    @Test
    void structure() throws Exception {
        report(PhaseRun.What.STRUCTURE);
    }

    @Test
    void detailsCleanup() throws Exception {
        report(PhaseRun.What.DETAILS_CLEANUP);
    }

    /** From the levelled site to the last scaffold: what a crew's time comes to, wherever a phase ends. */
    @Test
    void wholeBuild() throws Exception {
        report(PhaseRun.What.BUILD);
    }

    private static void report(PhaseRun.What what) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            StringBuilder out = new StringBuilder();
            double[] mean = new double[CREWS.size()];
            List<List<Future<PhaseRun.Out>>> runs = new ArrayList<>();
            for (int n : CREWS) {
                List<Future<PhaseRun.Out>> row = new ArrayList<>();
                for (int[] d : STARTS) {
                    Callable<PhaseRun.Out> run = () -> PhaseRun.run(PhaseRun.Setup.of(what, n).from(d[0], d[1]));
                    row.add(pool.submit(run));
                }
                runs.add(row);
            }
            for (int i = 0; i < CREWS.size(); i++) {
                List<Long> ticks = new ArrayList<>();
                List<String> unfinished = new ArrayList<>();
                long structure = 0;
                for (Future<PhaseRun.Out> f : runs.get(i)) {
                    PhaseRun.Out o = f.get();
                    ticks.add(o.length());
                    structure += ((Number) ((Map<?, ?>) o.job().snapshot().get("milestones")).get("structure_done")).longValue();
                    boolean done = what == PhaseRun.What.STRUCTURE ? "until_structure".equals(o.job().snapshot().get("stop")) : o.left().isEmpty();
                    if (!done) unfinished.add(o.setup().dx() + "," + o.setup().dz() + ": " + o.job().snapshot().get("stop") + " " + o.job().snapshot().get("shortfall") + " left " + o.left());
                }
                mean[i] = ticks.stream().mapToLong(Long::longValue).average().orElseThrow();
                out.append(String.format(Locale.ROOT, "[spread] %s bodies=%d mean=%.0f structure_done=%d unfinished=%s %s%n",
                    what.name().toLowerCase(Locale.ROOT), CREWS.get(i), mean[i], structure / STARTS.length, unfinished, ticks));
            }
            out.append(String.format(Locale.ROOT, "[spread] %s three take %.0f%% of one%n", what.name().toLowerCase(Locale.ROOT), 100 * mean[1] / mean[0]));
            System.out.println(out);
            
        } finally {
            pool.shutdownNow();
        }
    }
}
