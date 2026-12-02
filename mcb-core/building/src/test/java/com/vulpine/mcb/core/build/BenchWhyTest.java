package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BenchWhyTest {
    private static Map<String, Object> snapshot(String phase, Object stop, Map<String, Map<String, Object>> bodies) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", phase);
        m.put("stop", stop);
        m.put("bodies", bodies);
        return m;
    }

    @Test
    void aFailedRunSaysTicksStageCellsLeftAndFailedWalksByReason() {
        Map<String, Map<String, Object>> bodies = new LinkedHashMap<>();
        bodies.put("b0", Map.of("failed", Map.of("unreachable", 2, "cancelled", 1)));
        bodies.put("b1", Map.of("failed", Map.of("unreachable", 3)));
        String text = BenchWhy.text(4869, snapshot("details", null, bodies), 7);
        assertEquals("ticks=4869 stop=null phase=details cells_left=7 failed_walks={cancelled=1, unreachable=5}", text);
    }

    @Test
    void aRunWithNoFailedWalksSaysNone() {
        Map<String, Map<String, Object>> bodies = Map.of("b0", Map.of("failed", Map.of()));
        assertEquals("ticks=10 stop=blocked phase=cleanup cells_left=0 failed_walks={}",
            BenchWhy.text(10, snapshot("cleanup", "blocked", bodies), 0));
    }

    @Test
    void aSnapshotWithNoBodiesIsStillDescribed() {
        assertEquals("ticks=0 stop=null phase=structure cells_left=3 failed_walks={}",
            BenchWhy.text(0, snapshot("structure", null, Map.of()), 3));
    }
}
