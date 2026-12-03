package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Cells the whole job sets aside for a while, and (cell, stand) pairings that did not work. Nothing is
 * skipped for good: a deferral expires, its backoff doubles with each repeat up to a cap, and a change
 * in the world next to the cell clears it at once (Python skipped a cell after three tries and came
 * back to it only when the plan ran dry). Deferred cells are the rules' {@code deferred} set, so what
 * hangs on them is given up with them and holds no door or column.
 */
final class Deferrals {
    static final String NO_STANCE = "no_stance";
    /** Failures on one cell, from any worker, before the job sets it aside (Python's MAX_TRIES was 3). */
    static final int TRIES = 2;
    static final long BACKOFF = 200;
    static final long MAX_BACKOFF = 3200;
    /** No stance reaches the cell: look again this soon, or as soon as something near it changes. */
    static final long NO_STANCE_TICKS = 400;
    /** A stance that failed for a cell (out of reach, someone in the way) is not tried again this soon. */
    static final long AVOID_TICKS = 400;
    /** A failure clears when a block this close changes (a neighbour placed gives a new click face). */
    private static final int NEAR_FAILURE = 1;
    /** A missing stance clears when a block this close changes (a new floor to stand on). */
    private static final int NEAR_STANCE = 3;

    /** {@code refusals}: for no_stance, why the reach unit found no stand (reason -> candidate cells); empty otherwise. */
    record Deferral(Cell cell, String reason, long since, long until, Map<String, Integer> refusals) {
        Deferral(Cell cell, String reason, long since, long until) {
            this(cell, reason, since, until, Map.of());
        }
    }

    private record Pair(Cell cell, Cell stand) {}

    private final Map<Cell, Deferral> active = new TreeMap<>();
    private final Map<Cell, Integer> failures = new HashMap<>();
    private final Map<Cell, Integer> repeats = new HashMap<>();
    private final Map<Pair, Long> avoid = new HashMap<>();
    private long generation;
    private long avoidChanges;

    /** Counts a failure on the cell; at {@link #TRIES} the cell is deferred (returns true). */
    boolean failed(Cell cell, String reason, long tick) {
        int n = failures.merge(cell, 1, Integer::sum);
        if (n < TRIES) return false;
        failures.remove(cell);
        int r = repeats.merge(cell, 1, Integer::sum);
        long backoff = Math.min(MAX_BACKOFF, BACKOFF << Math.min(r - 1, 8));
        put(new Deferral(cell, reason, tick, tick + backoff));
        return true;
    }

    /** Sets the cell aside again; a live no_stance deferral keeps the reasons it was given. */
    void noStance(Cell cell, long tick) {
        Deferral d = active.get(cell);
        noStance(cell, tick, d != null && d.reason().equals(NO_STANCE) ? d.refusals() : Map.of());
    }

    void noStance(Cell cell, long tick, Map<String, Integer> refusals) {
        put(new Deferral(cell, NO_STANCE, tick, tick + NO_STANCE_TICKS, Map.copyOf(refusals)));
    }

    private void put(Deferral d) {
        active.put(d.cell(), d);
        generation++;
    }

    /** The cell is what the template wants: its history is over. */
    void done(Cell cell) {
        failures.remove(cell);
        repeats.remove(cell);
        if (active.remove(cell) != null) generation++;
    }

    /** The cell's stance now exists (a tower or bridge for it stands): look at it again at once. */
    void release(Cell cell) {
        if (active.remove(cell) != null) generation++;
    }

    /** Every cell no stance reached is looked at again; false when there is none. */
    boolean raise() {
        boolean any = active.values().removeIf(d -> d.reason().equals(NO_STANCE));
        if (any) generation++;
        return any;
    }

    /** A block changed: deferrals next to it may work now. */
    void changed(Cell c) {
        boolean dropped = active.values().removeIf(d -> {
            int near = d.reason().equals(NO_STANCE) ? NEAR_STANCE : NEAR_FAILURE;
            return Math.abs(d.cell().x() - c.x()) <= near && Math.abs(d.cell().y() - c.y()) <= near
                && Math.abs(d.cell().z() - c.z()) <= near;
        });
        if (dropped) generation++;
    }

    /** The deferred cells now (expired ones are dropped). */
    Set<Cell> active(long tick) {
        if (active.values().removeIf(d -> tick >= d.until())) generation++;
        return new HashSet<>(active.keySet());
    }

    /** No standing spot reaches the cell (a live {@code no_stance} deferral). */
    boolean stanceless(Cell cell, long tick) {
        Deferral d = active.get(cell);
        return d != null && tick < d.until() && d.reason().equals(NO_STANCE);
    }

    boolean deferred(Cell cell, long tick) {
        Deferral d = active.get(cell);
        return d != null && tick < d.until();
    }

    /** Bumps whenever the deferred set changes, so a plan cached on it knows it is stale. */
    long generation() {
        return generation;
    }

    /**
     * Nothing set aside comes back with time alone: every live deferral waits for the world (no stance)
     * and no stand is being avoided, so idling longer changes nothing.
     */
    boolean onlyNoStance(long tick) {
        for (Deferral d : active.values()) if (tick < d.until() && !d.reason().equals(NO_STANCE)) return false;
        for (long until : avoid.values()) if (tick < until) return false;
        return true;
    }

    /** Every live deferral is a cell no stance reaches: nothing set aside comes back with time. */
    boolean onlyStanceless(long tick) {
        for (Deferral d : active.values()) if (tick < d.until() && !d.reason().equals(NO_STANCE)) return false;
        return true;
    }

    void avoid(Cell cell, Cell stand, long tick) {
        if (avoid.put(new Pair(cell, stand), tick + AVOID_TICKS) == null) avoidChanges++;
    }

    /** The stand is left alone for the cell until {@link #unhold}: it waits on another job, not on time. */
    void hold(Cell cell, Cell stand) {
        if (avoid.put(new Pair(cell, stand), Long.MAX_VALUE) == null) avoidChanges++;
    }

    /** What {@link #hold} left alone is tried again. */
    void unhold(Cell cell, Cell stand) {
        if (avoid.remove(new Pair(cell, stand)) != null) avoidChanges++;
    }

    boolean avoided(Cell cell, Cell stand, long tick) {
        Long until = avoid.get(new Pair(cell, stand));
        return until != null && tick < until;
    }

    /** The pairings being left alone: a body that had only those to choose from looks again when one is over. */
    int avoiding() {
        return avoid.size();
    }

    /**
     * Moves each time a pairing starts to be left alone or stops being (it lapsed). A body that idles because of what
     * is avoided is woken by this, not by how many pairings there are: one that lapses on the tick another is added
     * leaves the count as it was.
     */
    long avoidChanges() {
        return avoidChanges;
    }

    /** Bounds memory: forgets pairings that expired. */
    void prune(long tick) {
        if (avoid.values().removeIf(until -> tick >= until)) avoidChanges++;
    }

    List<Map<String, Object>> snapshot(long tick) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Deferral d : active.values()) {
            if (tick >= d.until()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cell", d.cell().text());
            m.put("reason", d.reason());
            m.put("until", d.until());
            if (!d.refusals().isEmpty()) m.put("refusals", new TreeMap<>(d.refusals()));
            out.add(m);
        }
        return out;
    }

    /** Refusal counts summed over the live no_stance cells: which reasons keep the job from standing anywhere. */
    Map<String, Integer> refusalTotals(long tick) {
        Map<String, Integer> out = new TreeMap<>();
        for (Deferral d : active.values()) {
            if (tick < d.until()) d.refusals().forEach((reason, n) -> out.merge(reason, n, Integer::sum));
        }
        return out;
    }
}
