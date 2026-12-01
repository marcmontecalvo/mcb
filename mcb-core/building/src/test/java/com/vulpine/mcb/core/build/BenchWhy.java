package com.vulpine.mcb.core.build;

import java.util.Map;
import java.util.TreeMap;

/** What a bench run says about itself when it fails an assertion: where it stopped and what went wrong on the way. */
final class BenchWhy {
    private BenchWhy() {}

    static String text(StageBench.Run r) {
        return text(r.result().ticks(), r.job().snapshot(), r.left().size());
    }

    /** Ticks, why the job stopped (null: it did not), its phase, the cells still wrong, and the failed walks of all bodies by reason. */
    static String text(long ticks, Map<String, Object> snapshot, int cellsLeft) {
        Map<String, Integer> failed = new TreeMap<>();
        if (snapshot.get("bodies") instanceof Map<?, ?> bodies) {
            for (Object body : bodies.values()) {
                if (body instanceof Map<?, ?> b && b.get("failed") instanceof Map<?, ?> f) {
                    f.forEach((reason, n) -> failed.merge(String.valueOf(reason), (Integer) n, Integer::sum));
                }
            }
        }
        return "ticks=" + ticks + " stop=" + snapshot.get("stop") + " phase=" + snapshot.get("phase")
            + " cells_left=" + cellsLeft + " failed_walks=" + failed;
    }
}
