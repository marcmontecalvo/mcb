package com.vulpine.mcb.core.build;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** What one body did on the job, for the snapshot: kept after the body leaves. */
final class WorkerStats {
    /** Where a worker's tick went. */
    enum Use { IDLE, WALK, ACT, FETCH }

    String state = "idle";
    String zone;
    String task;
    int placed, broken, used, already, stalls;
    long idleTicks, walkTicks, actTicks, fetchTicks;
    final Map<String, Integer> failed = new TreeMap<>();

    void count(Use use) {
        switch (use) {
            case IDLE -> idleTicks++;
            case WALK -> walkTicks++;
            case ACT -> actTicks++;
            case FETCH -> fetchTicks++;
        }
    }

    void failure(String reason) {
        failed.merge(reason, 1, Integer::sum);
    }

    Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", state);
        m.put("zone", zone);
        m.put("task", task);
        m.put("placed", placed);
        m.put("broken", broken);
        m.put("used", used);
        m.put("already", already);
        m.put("failed", new LinkedHashMap<>(failed));
        m.put("idle_ticks", idleTicks);
        m.put("walk_ticks", walkTicks);
        m.put("act_ticks", actTicks);
        m.put("fetch_ticks", fetchTicks);
        m.put("stalls", stalls);
        return m;
    }
}
