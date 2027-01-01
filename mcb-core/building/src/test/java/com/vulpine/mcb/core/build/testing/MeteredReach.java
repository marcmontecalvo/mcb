package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.ReachWork;
import com.vulpine.mcb.core.build.WorkReach;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** The production {@link ReachWork}, with the searches counted and timed for the benches. */
public final class MeteredReach implements WorkReach {
    private final WorkReach real;
    private long floods;
    private long floodNanos;
    private long ways;
    private long wayNanos;

    private int burden;

    /** From now on every spot search reads this many cells more: however hard a question is, a crew must live with it. */
    public void burden(int cells) {
        burden = cells;
    }

    public MeteredReach(WorldView world) {
        real = new ReachWork(world, ShapeTable.vanilla(), BlockTable.vanilla());
    }

    @Override
    public com.vulpine.mcb.core.reach.Effort effort() {
        return real.effort();
    }

    @Override
    public <T> T inOneWorld(java.util.function.ToIntBiFunction<Cell, Cell> shared, java.util.function.Supplier<T> decision) {
        return real.inOneWorld(shared, decision);
    }

    @Override
    public com.vulpine.mcb.core.reach.WalkFlood around(Cell from, int cells) {
        return real.around(from, cells);
    }

    @Override
    public com.vulpine.mcb.core.reach.WalkFlood inside(Cell from, com.vulpine.mcb.core.world.Box within, int limit) {
        return real.inside(from, within, limit);
    }

    @Override
    public com.vulpine.mcb.core.reach.ReachWorld world() {
        return real.world();
    }

    @Override
    public String check(Cell feet, BuildTask task) {
        return real.check(feet, task);
    }

    @Override
    public String check(Pose body, BuildTask task) {
        return real.check(body, task);
    }

    @Override
    public Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken) {
        long t0 = System.nanoTime();
        floods++;
        var extra = real.world();
        for (int i = 0; i < burden; i++) extra.state(from);
        try {
            return real.spots(from, tasks, taken);
        } finally {
            floodNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken, int most) {
        long t0 = System.nanoTime();
        floods++;
        var extra = real.world();
        for (int i = 0; i < burden; i++) extra.state(from);
        try {
            return real.spots(from, tasks, taken, most);
        } finally {
            floodNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out) {
        long t0 = System.nanoTime();
        ways++;
        try {
            return real.wayOut(from, placed, out);
        } finally {
            wayNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, int limit, ToIntFunction<Cell> left, Set<Cell> dead) {
        long t0 = System.nanoTime();
        ways++;
        try {
            return real.wayOut(from, placed, out, limit, left, dead);
        } finally {
            wayNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public Cell beyond(Collection<Cell> starts, Map<Cell, String> placed, Set<Cell> known, int limit, Predicate<Cell> out) {
        long t0 = System.nanoTime();
        ways++;
        try {
            return real.beyond(starts, placed, known, limit, out);
        } finally {
            wayNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public List<Cell> dropOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, double health) {
        long t0 = System.nanoTime();
        ways++;
        try {
            return real.dropOut(from, placed, out, health);
        } finally {
            wayNanos += System.nanoTime() - t0;
        }
    }

    @Override
    public boolean harvests(String state, Set<String> carried) {
        return real.harvests(state, carried);
    }

    @Override
    public String lowestTool(String state, com.vulpine.mcb.core.body.Inventory inventory) {
        return real.lowestTool(state, inventory);
    }

    @Override
    public WorkReach with(Map<Cell, String> placed) {
        return real.with(placed);
    }

    @Override
    public WorkReach flying() {
        return real.flying();
    }

    @Override
    public Ways ways(Cell from) {
        return real.ways(from);
    }

    @Override
    public Map<String, Integer> refusals(Cell from, BuildTask task, Set<Cell> taken) {
        return real.refusals(from, task, taken);
    }

    /** Spot searches made and the time they took. */
    public long floods() {
        return floods;
    }

    public double floodMillis() {
        return floodNanos / 1e6;
    }

    /** Way-out searches made and the time they took. */
    public long ways() {
        return ways;
    }

    public double wayMillis() {
        return wayNanos / 1e6;
    }
}
