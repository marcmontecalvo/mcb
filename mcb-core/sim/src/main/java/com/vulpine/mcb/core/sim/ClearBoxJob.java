package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The simulator's own demo job: break every non-air cell in some boxes. Deliberately naive:
 * each free worker claims the nearest unclaimed solid cell and walks to break it
 * ({@code WalkThenAct}). A cell that failed three times is given up. DONE when every cell is
 * air or given up (FAILED if any was given up). It exists to test the simulator and the bench
 * without other units' jobs; it is not a template for real job logic.
 *
 * <p>Zero think time: a worker whose task ends picks and starts the next cell in the same tick.
 * A failing worker skips that cell for {@link #SKIP_TICKS} so it tries others first; the world
 * is the truth, so a cell someone else already cleared counts as neither a break nor a failure.
 */
public final class ClearBoxJob implements Job {
    static final int MAX_FAILURES = 3;
    static final long SKIP_TICKS = 100;

    /** One body and what it is doing now; skips are per worker because reachability is. */
    private static final class Worker {
        final Body body;
        WalkThenAct task;
        Cell cell;
        /** The guard has the body: no cell is taken for it. */
        boolean suspended;
        final Map<Cell, Long> skipUntil = new TreeMap<>();

        Worker(Body body) {
            this.body = body;
        }
    }

    private final String id;
    private final WorldView world;
    /** Sorted once: the boxes never change, only what stands in them does. */
    private final List<Cell> cells;
    private final ClaimTable claims = new ClaimTable();
    private final Map<String, Worker> workers = new LinkedHashMap<>();
    private final Map<Cell, Integer> failures = new TreeMap<>();
    private final TreeSet<Cell> givenUp = new TreeSet<>();
    private JobStatus status = JobStatus.RUNNING;
    private int broken;

    public ClearBoxJob(String id, WorldView world, Collection<Box> boxes) {
        this.id = id;
        this.world = world;
        TreeSet<Cell> all = new TreeSet<>();
        for (Box box : boxes) for (Cell c : box) all.add(c);
        this.cells = List.copyOf(all);
    }

    @Override public String id() { return id; }

    @Override public String kind() { return "clear_box"; }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        for (Worker w : workers.values()) {
            if (w.suspended) continue;
            if (w.task != null) advance(w, tick);
            if (w.task == null) startNext(w, tick);
        }
        if (workers.values().stream().anyMatch(w -> w.task != null) || solidLeft() > 0) return;
        status = givenUp.stream().anyMatch(this::solid) ? JobStatus.FAILED : JobStatus.DONE;
    }

    @Override public JobStatus status() { return status; }

    /** {@code left}, {@code broken}, {@code given_up}, {@code workers}. */
    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("left", solidLeft());
        m.put("broken", broken);
        m.put("given_up", givenUp.stream().filter(this::solid).map(Cell::text).toList());
        m.put("workers", new ArrayList<>(workers.keySet()));
        return m;
    }

    @Override
    public void join(Body body) {
        workers.putIfAbsent(body.id(), new Worker(body));
    }

    @Override
    public void leave(String bodyId) {
        Worker w = workers.remove(bodyId);
        if (w == null) return;
        if (w.task != null) w.task.cancel();
        claims.releaseAll(bodyId);
    }

    /** The cell the body was breaking is given back (claim released, no failure counted); it stays of the job. */
    @Override
    public void suspend(String bodyId, String why) {
        Worker w = workers.get(bodyId);
        if (w == null || w.suspended) return;
        w.suspended = true;
        if (w.task != null) w.task.cancel();
        w.task = null;
        w.cell = null;
        claims.releaseAll(bodyId);
    }

    /** The next tick takes the nearest free cell, like a fresh joiner. */
    @Override
    public void resume(String bodyId) {
        Worker w = workers.get(bodyId);
        if (w != null) w.suspended = false;
    }

    @Override
    public void cancel(String why) {
        for (Worker w : workers.values()) {
            if (w.task != null) w.task.cancel();
            w.task = null;
            claims.releaseAll(w.body.id());
        }
        status = JobStatus.CANCELLED;
    }

    /** The claims this job holds (cells being broken). */
    public ClaimTable claims() { return claims; }

    private void advance(Worker w, long tick) {
        Task.Status s = w.task.tick(tick);
        if (s == Task.Status.RUNNING) {
            claims.renew(ClaimKey.cell(w.cell), w.body.id(), tick);
            return;
        }
        claims.release(ClaimKey.cell(w.cell), w.body.id());
        if (s == Task.Status.DONE) {
            broken++;
        } else if (solid(w.cell)) {
            if (failures.merge(w.cell, 1, Integer::sum) >= MAX_FAILURES) givenUp.add(w.cell);
            w.skipUntil.put(w.cell, tick + SKIP_TICKS);
        }
        w.task = null;
        w.cell = null;
    }

    private void startNext(Worker w, long tick) {
        Cell best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Cell c : cells) {
            if (!solid(c) || givenUp.contains(c) || w.skipUntil.getOrDefault(c, 0L) > tick
                || claims.heldByOther(ClaimKey.cell(c), w.body.id(), tick)) {
                continue;
            }
            double d = w.body.pose().distanceTo(c);
            if (d < bestDistance) {
                best = c;
                bestDistance = d;
            }
        }
        if (best == null || !claims.claim(ClaimKey.cell(best), w.body.id(), tick)) return;
        Cell target = best;
        w.cell = target;
        w.task = new WalkThenAct(w.body, Goal.reachToBreak(target), b -> b.breakBlock(target));
        w.task.tick(tick);
    }

    private int solidLeft() {
        int n = 0;
        for (Cell c : cells) if (solid(c) && !givenUp.contains(c)) n++;
        return n;
    }

    private boolean solid(Cell c) {
        String state = world.state(c);
        return state != null && !BlockState.isAir(BlockState.name(state));
    }
}
