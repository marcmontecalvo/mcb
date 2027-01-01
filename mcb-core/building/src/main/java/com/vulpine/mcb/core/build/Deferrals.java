package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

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
    /** The longest wait for a cell that fails again and again on a wide site. */
    static final long WIDE_BACKOFF = 8 * MAX_BACKOFF;
    /** Set aside this often for failing, a cell is still tried again while there is other work, but no job waits for it. */
    static final int LAST_ASIDE = 3;
    /** No stance reaches the cell: look again this soon, or as soon as something near it changes. */
    static final long NO_STANCE_TICKS = 400;
    /**
     * A stand that failed this often for a cell is no longer a way to it. One more than {@link #TRIES}: with the avoid
     * doubling, a body whose every walk fails is named stalled before its cells are called stanceless.
     */
    static final int SPENT = TRIES + 1;
    /** A stance that failed for a cell (out of reach, someone in the way) is not tried again this soon. */
    static final long AVOID_TICKS = 400;
    /** A failure clears when a block this close changes (a neighbour placed gives a new click face). */
    private static final int NEAR_FAILURE = 1;
    /** A missing stance clears when a block this close changes (a new floor to stand on). */
    private static final int NEAR_STANCE = 3;

    /** Found without a stance this often, a cell of the structure holds up none of the details any more. */
    static final int STUCK = 3;
    /** On a small site a cell without a stance is looked at this often before the wait for the next look grows. */
    static final int PATIENT = 8;

    /** {@code refusals}: for no_stance, why the reach unit found no stand (reason -> candidate cells); empty otherwise. */
    record Deferral(Cell cell, String reason, long since, long until, Map<String, Integer> refusals) {
        Deferral(Cell cell, String reason, long since, long until) {
            this(cell, reason, since, until, Map.of());
        }
    }

    record Pair(Cell cell, Cell stand) {}

    /** The site is a wide one ({@link Crew#wide}): asked when it matters, the crew is not there yet when this is made. */
    private final BooleanSupplier wide;
    private final Map<Cell, Deferral> active = new TreeMap<>();
    private final Map<Cell, Integer> failures = new HashMap<>();
    /** When each block last changed, so a miss can tell the board moved under the walk. */
    private final Map<Cell, Long> changedAt = new HashMap<>();
    private final Map<Cell, Integer> repeats = new HashMap<>();
    private final Map<Pair, Long> avoid = new HashMap<>();
    /** Failed avoids per pairing: kept when the avoid itself lapses, so a repeat waits longer. */
    private final Map<Pair, Integer> avoidRepeats = new HashMap<>();
    /** Stands a walk arrived at and missed the cell from: no way to the cell on first miss. */
    private final Set<Pair> misses = new HashSet<>();
    /** How often each cell was found without a stance, until it is in. */
    private final Map<Cell, Integer> lost = new HashMap<>();
    private long generation, stuckVersion;

    Deferrals() {
        this(() -> false);
    }

    Deferrals(BooleanSupplier wide) {
        this.wide = wide;
    }

    /** Counts a failure on the cell; at {@link #TRIES} the cell is deferred (returns true). */
    boolean failed(Cell cell, String reason, long tick) {
        int n = failures.merge(cell, 1, Integer::sum);
        if (n < TRIES) return false;
        failures.remove(cell);
        int r = repeats.merge(cell, 1, Integer::sum);
        // on a wide site the walk there takes longer than the wait: with three such cells somebody was always on his way, and the job never came to rest
        long backoff = Math.min(wide.getAsBoolean() ? WIDE_BACKOFF : MAX_BACKOFF, BACKOFF << Math.min(r - 1, 8));
        put(new Deferral(cell, reason, tick, tick + backoff));
        return true;
    }

    /** Sets the cell aside again; a live no_stance deferral keeps the reasons it was given. */
    void noStance(Cell cell, long tick) {
        Deferral d = active.get(cell);
        noStance(cell, tick, d != null && d.reason().equals(NO_STANCE) ? d.refusals() : Map.of());
    }

    void noStance(Cell cell, long tick, Map<String, Integer> refusals) {
        if (!stanceless(cell, tick) && lost.merge(cell, 1, Integer::sum) == STUCK) stuckVersion++;
        put(new Deferral(cell, NO_STANCE, tick, tick + again(cell), Map.copyOf(refusals)));
    }

    /**
     * What was looked at again and again with nothing new near it is looked at less and less: a hundred such cells, each
     * looked for from the whole of a wide site every 400 ticks, kept ten bodies thinking and the job from ever coming to rest.
     * On a small one there is little else to do, and the last blocks of a house waited for that: one bot took 18% longer. There the
     * wait grows from the {@link #PATIENT}th time on. It has to in the end: a bot at a large piston door went round for ever between
     * two cells that each undid the way to the other.
     */
    private long again(Cell cell) {
        int over = lost.getOrDefault(cell, 0) - (wide.getAsBoolean() ? STUCK : PATIENT);
        return Math.min(MAX_BACKOFF, NO_STANCE_TICKS << Math.min(Math.max(0, over), 4));
    }

    private void put(Deferral d) {
        active.put(d.cell(), d);
        generation++;
    }

    /** The cell is what the template wants: its history is over. */
    void done(Cell cell) {
        failures.remove(cell);
        repeats.remove(cell);
        if (lost.getOrDefault(cell, 0) >= STUCK) stuckVersion++;
        lost.remove(cell);
        avoidRepeats.keySet().removeIf(p -> p.cell().equals(cell));
        misses.removeIf(p -> p.cell().equals(cell));
        if (active.remove(cell) != null) generation++;
    }

    /**
     * It was looked at {@link #STUCK} times and nobody could stand for it: something may still turn up, but nothing waits
     * for it. On a wide site some cell or other was always just being looked at again, and the details of the whole house
     * waited for ten blocks.
     */
    boolean stuck(Cell cell) {
        return lost.getOrDefault(cell, 0) >= STUCK;
    }

    /** It was found without a stance before and is not in yet, whether it is set aside for that now or about to be looked at again. */
    boolean wasStanceless(Cell cell) {
        return lost.containsKey(cell);
    }

    /** Nobody finds anything to do any more, so these are {@link #stuck} at once; false when all of them were already. */
    boolean stick(Collection<Cell> cells) {
        boolean any = false;
        for (Cell c : cells) if (!stuck(c)) {
            lost.put(c, STUCK);
            any = true;
        }
        if (any) {
            generation++;
            stuckVersion++;
        }
        return any;
    }

    /** The plans are to be made again though nothing set aside changed. */
    void look() {
        generation++;
        stuckVersion++;
    }

    /** Bumps whenever a cell becomes {@link #stuck} or one that was is in. */
    long stuckVersion() {
        return stuckVersion;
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

    /** A block changed: deferrals next to it may work now, and a stand next to it starts its count over. */
    void changed(Cell c, long tick) {
        changedAt.put(c, tick);
        changed(c);
    }

    /** Whether a block in the box around {@code stand} and {@code cell} changed after {@code since}: a miss then may be the board moving, not the stand. */
    boolean changedBetween(Cell cell, Cell stand, long since) {
        int x0 = Math.min(cell.x(), stand.x()) - 1, x1 = Math.max(cell.x(), stand.x()) + 1;
        int y0 = Math.min(cell.y(), stand.y()) - 1, y1 = Math.max(cell.y(), stand.y()) + 1;
        int z0 = Math.min(cell.z(), stand.z()) - 1, z1 = Math.max(cell.z(), stand.z()) + 1;
        for (var e : changedAt.entrySet()) {
            Cell c = e.getKey();
            if (e.getValue() >= since && c.x() >= x0 && c.x() <= x1 && c.y() >= y0 && c.y() <= y1 && c.z() >= z0 && c.z() <= z1) return true;
        }
        return false;
    }


    void changed(Cell c) {
        boolean dropped = active.values().removeIf(d -> near(d.cell(), c, d.reason().equals(NO_STANCE) ? NEAR_STANCE : NEAR_FAILURE));
        if (dropped) generation++;
        failures.keySet().removeIf(f -> near(f, c, NEAR_FAILURE));
        avoidRepeats.keySet().removeIf(p -> near(p.cell(), c, NEAR_FAILURE) || near(p.stand(), c, NEAR_FAILURE));
        misses.removeIf(p -> near(p.cell(), c, NEAR_FAILURE) || near(p.stand(), c, NEAR_FAILURE));
    }

    private static boolean near(Cell a, Cell b, int within) {
        return Math.abs(a.x() - b.x()) <= within && Math.abs(a.y() - b.y()) <= within && Math.abs(a.z() - b.z()) <= within;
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
     * Nothing set aside comes back with time alone: every live deferral waits for the world (no stance) or has failed
     * too often to be waited for ({@link #LAST_ASIDE}), and no stand is being avoided for any other cell, so idling longer
     * changes nothing.
     */
    boolean onlyNoStance(long tick) {
        for (Deferral d : active.values()) if (tick < d.until() && comesBack(d)) return false;
        for (Map.Entry<Pair, Long> e : avoid.entrySet()) {
            Deferral d = active.get(e.getKey().cell());
            if (tick < e.getValue() && (d == null || tick >= d.until() || comesBack(d))) return false;
        }
        return true;
    }

    /** The first cell nobody waits for any more though a stand may reach it, with why it failed; null when there is none. */
    String givenUp(long tick) {
        return active.values().stream().filter(d -> tick < d.until() && !d.reason().equals(NO_STANCE) && !comesBack(d))
            .min(Comparator.comparing(Deferral::cell)).map(d -> d.cell().text() + ": " + d.reason()).orElse(null);
    }

    /** It is worth waiting out: neither without a stance nor set aside for failing again and again. */
    private boolean comesBack(Deferral d) {
        return !d.reason().equals(NO_STANCE) && repeats.getOrDefault(d.cell(), 0) < LAST_ASIDE;
    }

    /** Nothing set aside comes back with time. */
    boolean onlyStanceless(long tick) {
        for (Deferral d : active.values()) if (tick < d.until() && comesBack(d)) return false;
        return true;
    }

    /**
     * The stand failed for the cell: it is left alone {@link #AVOID_TICKS}, twice as long with each repeat up to
     * {@link #MAX_BACKOFF}. A body on a roof that missed from the same spot came back to it every 400 ticks for ever.
     */
    void avoid(Cell cell, Cell stand, long tick) {
        Pair pair = new Pair(cell, stand);
        int r = avoidRepeats.merge(pair, 1, Integer::sum);
        avoid.put(pair, tick + Math.min(MAX_BACKOFF, AVOID_TICKS << Math.min(r - 1, 4)));
    }

    /** The body reached {@code stand} and still missed {@code cell}: avoided like any failed stand and not counted as a way to it while avoided. */
    void missed(Cell cell, Cell stand, long tick) {
        misses.add(new Pair(cell, stand));
        avoid(cell, stand, tick);
    }

    /** How often the stand has failed for the cell since the cell was done or something next to either changed. */
    int avoidRepeats(Cell cell, Cell stand) {
        return avoidRepeats.getOrDefault(new Pair(cell, stand), 0);
    }

    /** The stand is left alone for the cell until {@link #unhold}: it waits on another job, not on time. */
    void hold(Cell cell, Cell stand) {
        avoid.put(new Pair(cell, stand), Long.MAX_VALUE);
    }

    /** What {@link #hold} left alone is tried again. */
    void unhold(Cell cell, Cell stand) {
        avoid.remove(new Pair(cell, stand));
    }

    boolean avoided(Cell cell, Cell stand, long tick) {
        Long until = avoid.get(new Pair(cell, stand));
        return until != null && tick < until;
    }

    /**
     * Whether a stand a search named is still a way to the cell. One being left alone is until it has failed
     * {@link #SPENT} times: it comes back, unless a walk reached it and still missed. Else it is, unless it is
     * the body's own cell ({@code own}), from which nothing was doable.
     */
    boolean stanceAt(Cell cell, Cell stand, boolean own, long tick) {
        Pair pair = new Pair(cell, stand);
        if (avoided(cell, stand, tick)) return !misses.contains(pair) && avoidRepeats(cell, stand) < SPENT;
        return !own;
    }

    /** True while every pairing in {@code pairs} is still avoided at {@code tick}; false as soon as one lapses or is unheld. */
    boolean allAvoided(Set<Pair> pairs, long tick) {
        for (Pair p : pairs) {
            if (!avoided(p.cell(), p.stand(), tick)) return false;
        }
        return true;
    }

    /** The pairings being left alone: a body that had only those to choose from looks again when one is over. */
    int avoiding() {
        return avoid.size();
    }

    /** Bounds memory: forgets pairings that expired. */
    void prune(long tick) {
        avoid.values().removeIf(until -> tick >= until);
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
