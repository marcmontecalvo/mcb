package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class SimResultTest {
    private static SimResult.BodyStats stats(long w, long a, long i, long b, double walked, int actions, Map<String, Integer> f) {
        return new SimResult.BodyStats(w, a, i, b, walked, actions, new TreeMap<>(f));
    }

    private static SimResult sample(double closest) {
        Map<String, SimResult.BodyStats> bodies = new LinkedHashMap<>();
        bodies.put("a", stats(10, 2, 3, 1, 12.34, 5, Map.of("busy", 1, "no_spot", 2)));
        bodies.put("bravo", stats(1, 0, 0, 0, 0, 1, Map.of()));
        return new SimResult(15, true, new TreeMap<>(Map.of("j1", "DONE", "j2", "FAILED")), bodies, closest, 4);
    }

    @Test
    void failuresAreSummedOverBodies() {
        assertEquals(Map.of("busy", 1, "no_spot", 2), sample(1).failures());
        Map<String, SimResult.BodyStats> bodies = new LinkedHashMap<>();
        bodies.put("x", stats(0, 0, 0, 0, 0, 0, Map.of("busy", 2)));
        bodies.put("y", stats(0, 0, 0, 0, 0, 0, Map.of("busy", 3, "unreachable", 1)));
        assertEquals(Map.of("busy", 5, "unreachable", 1), new SimResult(1, false, new TreeMap<>(), bodies, 0, 0).failures());
    }

    @Test
    void theTableIsFixedWidth() {
        String expected = String.join("\n",
            "body  walk act idle blocked walked actions failures",
            "a       10   2    3       1   12.3       5 busy=1,no_spot=2",
            "bravo    1   0    0       0    0.0       1 -",
            "ticks=15 finished=true closest=2.50 within2=4 jobs=j1:DONE,j2:FAILED");
        assertEquals(expected, sample(2.5).table());
        assertEquals(expected, sample(2.5).toString());
    }

    @Test
    void theTableForShortIdsHasTheDocumentedHeader() {
        Map<String, SimResult.BodyStats> bodies = new LinkedHashMap<>();
        bodies.put("a", stats(1, 2, 3, 4, 5, 6, Map.of()));
        String t = new SimResult(7, false, new TreeMap<>(), bodies, Double.POSITIVE_INFINITY, 0).table();
        assertTrue(t.startsWith("body walk act idle blocked walked actions failures\n"), t);
        assertTrue(t.endsWith("ticks=7 finished=false closest=inf within2=0 jobs=-"), t);
    }

    @Test
    void jsonHasStableKeyOrderAndNullForInfinity() {
        JsonObject o = JsonParser.parseString(sample(Double.POSITIVE_INFINITY).json()).getAsJsonObject();
        assertEquals(List.of("ticks", "finished", "closest", "within2", "jobs", "failures", "bodies"), List.copyOf(o.keySet()));
        assertTrue(o.get("closest").isJsonNull());
        assertEquals(15, o.get("ticks").getAsLong());
        assertTrue(o.get("finished").getAsBoolean());
        assertEquals("FAILED", o.getAsJsonObject("jobs").get("j2").getAsString());
        assertEquals(2, o.getAsJsonObject("failures").get("no_spot").getAsInt());
        JsonObject a = o.getAsJsonObject("bodies").getAsJsonObject("a");
        assertEquals(List.of("walking", "acting", "idle", "blocked", "walked", "actions", "failures"), List.copyOf(a.keySet()));
        assertEquals(12.34, a.get("walked").getAsDouble(), 1e-12);
        assertEquals(List.of("a", "bravo"), List.copyOf(o.getAsJsonObject("bodies").keySet()));
        assertEquals(2.5, JsonParser.parseString(sample(2.5).json()).getAsJsonObject().get("closest").getAsDouble(), 0);
    }
}
