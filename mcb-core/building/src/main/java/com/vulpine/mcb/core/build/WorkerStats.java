package com.vulpine.mcb.core.build;

import java.util.LinkedHashMap;
import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;

/** What one body did on the job, for the snapshot: kept after the body leaves. */
final class WorkerStats {
    /** Where a worker's tick went. AWAY: a stop has the body (its agenda): neither work nor waiting. */
    enum Use { IDLE, WALK, ACT, FETCH, AWAY }

    String state = "idle";
    String zone;
    String task;
    int placed, broken, used, already, stalls, fetches, emptyFetches;
    long idleTicks, walkTicks, actTicks, fetchTicks, awayTicks;
    final Map<String, Integer> failed = new TreeMap<>();
    private final Map<Phase, PhaseStats> phases = new EnumMap<>(Phase.class);
    private PhaseStats current;

    private static final class PhaseStats {
        long walked, waited, acted, supplying;
        int placed, broken, fetches, stalls;
        final Map<String, Long> waits = new TreeMap<>();

        Map<String, Object> snapshot() {
            return Map.of("walk_ticks", walked, "idle_ticks", waited, "act_ticks", acted, "fetch_ticks", supplying,
                "placed", placed, "broken", broken, "fetches", fetches, "stalls", stalls, "waits", Map.copyOf(waits));
        }
    }

    void phase(Phase phase) {
        current = phases.computeIfAbsent(phase, p -> new PhaseStats());
    }

    void count(Use use) {
        switch (use) {
            case IDLE -> {
                idleTicks++;
                current.waited++;
                current.waits.merge("idle".equals(state) && task != null ? task : "rescheduling", 1L, Long::sum);
            }
            case WALK -> { walkTicks++; current.walked++; }
            case ACT -> { actTicks++; current.acted++; }
            case FETCH -> { fetchTicks++; current.supplying++; }
            case AWAY -> awayTicks++;
        }
    }

    void placed() { placed++; current.placed++; }

    void broken() { broken++; current.broken++; }

    void fetching() { fetches++; current.fetches++; }

    void stalled() { stalls++; current.stalls++; }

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
        if (awayTicks > 0) m.put("away_ticks", awayTicks);
        m.put("fetches", fetches);
        m.put("empty_fetches", emptyFetches);
        m.put("stalls", stalls);
        Map<String, Object> byPhase = new LinkedHashMap<>();
        phases.forEach((phase, counts) -> byPhase.put(phase.text(), counts.snapshot()));
        m.put("phases", byPhase);
        return m;
    }
}
