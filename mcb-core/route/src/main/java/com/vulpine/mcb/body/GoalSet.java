package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * The goal cells of one search, each with the ticks ending there costs on top of the way. The estimate is the least
 * over all of them, asked for every node the search touches, so the goals are grouped by the cube of space they lie in
 * and a group that cannot beat the best so far is not looked into.
 */
final class GoalSet {
    /** {@code end}: charged when the walk ends here. {@code price}: that plus what entering the cell costs extra. */
    record Goal(int x, int y, int z, double end, double price) { }

    /** Ticks from {@code horizontal} blocks away (octile) and {@code rise} blocks below. Never falls as either grows in size. */
    interface Estimate {
        double of(double horizontal, double rise);
    }

    private record Group(int x0, int x1, int y0, int y1, int z0, int z1, double cheapest, List<Goal> goals) { }

    private static final int CUBE = 3;  // 8 cells a side, as a power of two

    private final Map<Long, Goal> byCell = new HashMap<>();
    private final List<Group> groups = new ArrayList<>();
    private final int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
    private final int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};

    /** {@code enter} is what standing in a goal's cell costs extra (a claim on it); {@code keep} drops goals no body can ever stand on. */
    GoalSet(Map<RoutePlanner.Node, Double> ends, ToDoubleFunction<Long> enter, Predicate<RoutePlanner.Node> keep) {
        var cubes = new TreeMap<Long, List<Goal>>();
        ends.entrySet().stream().sorted((a, b) -> compare(a.getKey(), b.getKey())).forEach(e -> {
            var n = e.getKey();
            if (!keep.test(n)) return;
            int y = (int) n.y();
            long cell = RoutePlanner.key(n.x(), y, n.z());
            var goal = new Goal(n.x(), y, n.z(), e.getValue(), e.getValue() + enter.applyAsDouble(cell));
            byCell.put(cell, goal);
            cubes.computeIfAbsent(RoutePlanner.key(n.x() >> CUBE, y >> CUBE, n.z() >> CUBE), __ -> new ArrayList<>()).add(goal);
            int[] at = {n.x(), y, n.z()};
            for (int i = 0; i < 3; i++) {
                low[i] = Math.min(low[i], at[i]);
                high[i] = Math.max(high[i], at[i]);
            }
        });
        for (var goals : cubes.values()) groups.add(group(goals));
    }

    private static int compare(RoutePlanner.Node a, RoutePlanner.Node b) {
        int c = Integer.compare(a.x(), b.x());
        if (c == 0) c = Double.compare(a.y(), b.y());
        return c != 0 ? c : Integer.compare(a.z(), b.z());
    }

    private static Group group(List<Goal> goals) {
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        double cheapest = Double.POSITIVE_INFINITY;
        for (var g : goals) {
            x0 = Math.min(x0, g.x); x1 = Math.max(x1, g.x);
            y0 = Math.min(y0, g.y); y1 = Math.max(y1, g.y);
            z0 = Math.min(z0, g.z); z1 = Math.max(z1, g.z);
            cheapest = Math.min(cheapest, g.price);
        }
        return new Group(x0, x1, y0, y1, z0, z1, cheapest, goals);
    }

    boolean isEmpty() { return byCell.isEmpty(); }
    Iterable<Goal> all() { return () -> groups.stream().flatMap(g -> g.goals.stream()).iterator(); }
    /** The goal whose cell this is, or null. */
    Goal at(int x, int y, int z) { return byCell.get(RoutePlanner.key(x, y, z)); }
    int lowX() { return low[0]; }
    int highX() { return high[0]; }
    int lowY() { return low[1]; }
    int highY() { return high[1]; }
    int lowZ() { return low[2]; }
    int highZ() { return high[2]; }

    /** The least estimate of any goal, its price included. */
    double least(RoutePlanner.Node from, Estimate estimate) {
        return cost(from, nearest(from, estimate), estimate);
    }

    /** The goal with the least estimate, its price included. */
    Goal nearest(RoutePlanner.Node from, Estimate estimate) {
        Goal best = null;
        double least = Double.POSITIVE_INFINITY;
        for (var group : groups) {
            if (best != null && bound(from, group, estimate) >= least) continue;
            for (var goal : group.goals) {
                double cost = cost(from, goal, estimate);
                if (best == null || cost < least) {
                    least = cost;
                    best = goal;
                }
            }
        }
        return best;
    }

    private static double cost(RoutePlanner.Node from, Goal goal, Estimate estimate) {
        return estimate.of(octile(Math.abs(from.x() - goal.x), Math.abs(from.z() - goal.z)), goal.y - from.y()) + goal.price;
    }

    private static double bound(RoutePlanner.Node from, Group g, Estimate estimate) {
        double dx = Math.max(0, Math.max(g.x0 - from.x(), from.x() - g.x1));
        double dz = Math.max(0, Math.max(g.z0 - from.z(), from.z() - g.z1));
        double rise = from.y() < g.y0 ? g.y0 - from.y() : from.y() > g.y1 ? g.y1 - from.y() : 0;
        return estimate.of(octile(dx, dz), rise) + g.cheapest;
    }

    static double octile(double ax, double az) {
        return Math.abs(ax - az) + Math.min(ax, az) * RoutePlanner.SQRT2;
    }
}
