package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The site speed bench: house-large's site, built up by {@link SiteBench}, with one, two and three bodies, until site_ready. */
class SiteBenchTest {
    static final long MAX_TICKS = 40_000;

    @Test
    void threeBodiesPrepareTheSiteInWellUnderHalfTheOneBodyTime() {
        Map<Integer, SiteBench.Run> runs = new LinkedHashMap<>();
        for (int n = 1; n <= 3; n++) runs.put(n, SiteBench.run(n, MAX_TICKS));
        StringBuilder out = new StringBuilder("site bench (ticks until site_ready)\n");
        runs.values().forEach(r -> {
            out.append(r.line()).append('\n');
            @SuppressWarnings("unchecked")
            Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) r.job().snapshot().get("bodies");
            bodies.forEach((id, s) -> out.append("   ").append(id).append(" walk=").append(s.get("walk_ticks")).append(" act=")
                .append(s.get("act_ticks")).append(" fetch=").append(s.get("fetch_ticks")).append(" idle=").append(s.get("idle_ticks"))
                .append(" broken=").append(s.get("broken")).append(" placed=").append(s.get("placed")).append(" failed=").append(s.get("failed")).append('\n'));
        });
        System.out.println(out);
        for (SiteBench.Run r : runs.values()) {
            assertEquals("until_site", r.job().snapshot().get("stop"), r.line() + " " + r.job().snapshot());
            assertEquals(0, r.after().breaks().size() + r.after().fills().size(), r.line());
        }
        long one = runs.get(1).result().ticks(), three = runs.get(3).result().ticks();
        assertTrue(three * 2 < one, "3 bodies " + three + " ticks, 1 body " + one);
    }
}
