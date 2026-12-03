package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the job waits on: work whose only way crosses cells another running job owns. A wait is not a failure: it
 * counts toward no give-up, it has no timer, and it ends when that job ends or its cells change (the job's stamp
 * moves, {@link com.vulpine.mcb.core.job.JobHub#cellsStamp}). The host is told once for each new wait, and again when
 * a change leaves the way shut.
 */
final class Waits {
    /** One wait: {@code on} maps each blocking job to the stamp seen and the cells of it the way needs. */
    record Wait(String key, Map<String, Long> stamps, Map<String, Set<Cell>> on, Runnable lifted) {}

    private final Crew crew;
    private final Map<String, Wait> waits = new LinkedHashMap<>();

    Waits(Crew crew) {
        this.crew = crew;
    }

    /**
     * Puts the work under {@code key} to wait on the jobs that own {@code cells}; {@code lifted} runs when it is lifted.
     * False when nobody owns any of them now (the other job let go meanwhile): the caller simply tries again.
     */
    boolean add(String key, Collection<Cell> cells, Runnable lifted) {
        var hub = crew.ctx.hub();
        Map<String, Set<Cell>> owners = hub.ownersOf(crew.jobId, crew.ctx.dimension(), cells);
        if (owners.isEmpty()) return false;
        Map<String, Long> stamps = new LinkedHashMap<>();
        for (String job : owners.keySet()) stamps.put(job, hub.cellsStamp(job));
        Wait old = waits.remove(key);
        if (old != null) old.lifted().run();
        Wait wait = new Wait(key, stamps, owners, lifted);
        for (String job : owners.keySet()) {
            if (!told(job, stamps.get(job), owners.get(job))) {
                hub.emit(crew.jobId, "job_waiting", Map.of("on", job, "stamp", stamps.get(job),
                    "cells", texts(owners.get(job))));
            }
        }
        waits.put(key, wait);
        return true;
    }

    /** Another wait of the job already says the same: one event serves them. */
    private boolean told(String job, long stamp, Set<Cell> cells) {
        for (Wait w : waits.values()) {
            if (w.stamps().getOrDefault(job, -2L) == stamp && cells.equals(w.on().get(job))) return true;
        }
        return false;
    }

    /** Lifts every wait whose job ended or whose cells changed since it was seen. */
    void lift() {
        if (waits.isEmpty()) return;
        var hub = crew.ctx.hub();
        List<Wait> done = new ArrayList<>();
        for (Wait w : waits.values()) {
            for (Map.Entry<String, Long> e : w.stamps().entrySet()) {
                if (hub.cellsStamp(e.getKey()) != e.getValue()) {
                    done.add(w);
                    break;
                }
            }
        }
        for (Wait w : done) {
            waits.remove(w.key());
            w.lifted().run();
        }
    }

    boolean any() {
        return !waits.isEmpty();
    }

    boolean has(String key) {
        return waits.containsKey(key);
    }

    /** The waits now, for the snapshot: each blocking job with the cells the way needs. */
    List<Map<String, Object>> snapshot() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Wait w : waits.values()) {
            for (Map.Entry<String, Set<Cell>> e : w.on().entrySet()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("for", w.key());
                m.put("on", e.getKey());
                m.put("cells", texts(e.getValue()));
                out.add(m);
            }
        }
        return out;
    }

    private static List<String> texts(Set<Cell> cells) {
        return new TreeSet<>(cells).stream().map(Cell::text).toList();
    }
}
