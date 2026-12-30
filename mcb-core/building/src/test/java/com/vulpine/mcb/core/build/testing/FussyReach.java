package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.WorkReach;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * A reach port that does every task from the stands named and no other, from each only so far off the stand's centre
 * (blocks, along x or z). The walks are the given port's.
 */
public record FussyReach(WorkReach walks, Map<Cell, Double> stands) implements WorkReach {
    @Override
    public String check(Cell feet, BuildTask task) {
        return stands.containsKey(feet) ? null : "out_of_reach";
    }

    @Override
    public String check(Pose body, BuildTask task) {
        Double loose = stands.get(body.cell());
        if (loose == null) return "out_of_reach";
        double off = Math.max(Math.abs(body.x() - body.cell().x() - 0.5), Math.abs(body.z() - body.cell().z() - 0.5));
        return off <= loose ? null : "no_line_of_sight";
    }

    @Override
    public Ways ways(Cell from) {
        return walks.ways(from);
    }

    @Override
    public Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, int limit, ToIntFunction<Cell> left, Set<Cell> dead) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Cell beyond(Collection<Cell> starts, Map<Cell, String> placed, Set<Cell> known, int limit, Predicate<Cell> out) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<Cell> dropOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, double health) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean harvests(String state, Set<String> carried) {
        return true;
    }

    @Override
    public WorkReach with(Map<Cell, String> placed) {
        return this;
    }

    @Override
    public com.vulpine.mcb.core.reach.Effort effort() {
        return walks.effort();
    }

    @Override
    public ReachWorld world() {
        return walks.world();
    }
}
