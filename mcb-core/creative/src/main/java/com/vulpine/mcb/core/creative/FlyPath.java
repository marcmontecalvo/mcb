package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** Shortest way through open air, cell by cell, and the longest straight leg along it. */
public final class FlyPath {
    /** Cells looked at before a search gives up; far more than a trip across a large house needs. */
    static final int MAX_CELLS = 20_000;
    private static final int[][] STEPS = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};

    private FlyPath() {}

    private record Node(Cell cell, double cost, double total, long order) implements Comparable<Node> {
        @Override
        public int compareTo(Node other) {
            // Of ways that look equally long, carry on with the one furthest along: open air is full of them.
            int by = Long.compare(Math.round(total * 1024), Math.round(other.total * 1024));
            if (by == 0) by = Double.compare(other.cost, cost);
            return by != 0 ? by : Long.compare(other.order, order);
        }
    }

    /** The way to one cell, or empty when it cannot be reached. */
    public static Optional<List<Cell>> to(Air air, Vec from, Cell goal) {
        if (!air.fits(goal)) return Optional.empty();
        return find(air, from, goal::equals, c -> Math.abs(c.x() - goal.x()) + Math.abs(c.y() - goal.y())
                + Math.abs(c.z() - goal.z()));
    }

    /**
     * The way into the box, to a cell that passes {@code usable}. The steps left to a box are known exactly, so a
     * long trip looks at little more than the way itself; with a rounder goal it looks at every cell on the way that
     * might be a step shorter.
     */
    static Optional<List<Cell>> into(Air air, Vec from, Box box, Predicate<Cell> usable) {
        return into(air, from, box, usable, MAX_CELLS).path();
    }

    static Search into(Air air, Vec from, Box box, Predicate<Cell> usable, int limit) {
        return search(air, from, c -> box.contains(c) && usable.test(c),
                c -> outside(c.x(), box.min().x(), box.max().x()) + outside(c.y(), box.min().y(), box.max().y())
                        + outside(c.z(), box.min().z(), box.max().z()), limit);
    }

    private static int outside(int at, int min, int max) {
        return Math.max(0, Math.max(min - at, at - max));
    }

    /**
     * The way to the nearest cell that passes {@code goal}. {@code left} must never overestimate
     * the number of cells still to go.
     */
    public static Optional<List<Cell>> find(Air air, Vec from, Predicate<Cell> goal, ToDoubleFunction<Cell> left) {
        return search(air, from, goal, left, MAX_CELLS).path();
    }

    /** {@code capped}: the search stopped at its limit, so no path does not mean there is none. */
    record Search(Optional<List<Cell>> path, boolean capped, Set<Cell> seen) {}

    static Search search(Air air, Vec from, Predicate<Cell> goal, ToDoubleFunction<Cell> left, int limit) {
        return new Searching(air, from, goal, left, limit).on(limit);
    }

    /** A search that can go on over several ticks. */
    static final class Searching {
        private final Air air;
        private final Predicate<Cell> goal;
        private final ToDoubleFunction<Cell> left;
        private final int limit;
        private final Map<Cell, Double> best = new HashMap<>();
        private final Map<Cell, Cell> previous = new HashMap<>();
        private final Set<Cell> closed = new HashSet<>();
        private final PriorityQueue<Node> open = new PriorityQueue<>();
        private long order;

        Searching(Air air, Vec from, Predicate<Cell> goal, ToDoubleFunction<Cell> left, int limit) {
            this(air, starts(air, from), cell -> from.distance(Air.centre(cell)), goal, left, limit);
        }

        /** From any of the {@code starts}, at the cost each has. */
        Searching(Air air, List<Cell> starts, ToDoubleFunction<Cell> costs, Predicate<Cell> goal, ToDoubleFunction<Cell> left, int limit) {
            this.air = air;
            this.goal = goal;
            this.left = left;
            this.limit = limit;
            for (Cell start : starts) {
                double cost = costs.applyAsDouble(start);
                best.put(start, cost);
                open.add(new Node(start, cost, cost + left.applyAsDouble(start), order++));
            }
        }

        /** Looks at {@code cells} more cells; null when it has to go on. */
        Search on(int cells) {
            int until = Math.min(limit, closed.size() + cells);
            while (!open.isEmpty() && closed.size() < until) {
                Node node = open.poll();
                Cell at = node.cell();
                if (!closed.add(at)) continue;
                if (goal.test(at)) return new Search(Optional.of(trace(previous, at)), false, closed);
                for (int[] step : STEPS) {
                    Cell next = at.offset(step[0], step[1], step[2]);
                    double cost = node.cost() + 1;
                    if (closed.contains(next) || best.getOrDefault(next, Double.MAX_VALUE) <= cost) continue;
                    if (!air.fits(next) || !air.clear(Air.centre(at), Air.centre(next))) continue;
                    best.put(next, cost);
                    previous.put(next, at);
                    open.add(new Node(next, cost, cost + left.applyAsDouble(next), order++));
                }
            }
            return open.isEmpty() || closed.size() >= limit ? new Search(Optional.empty(), !open.isEmpty(), closed) : null;
        }
    }

    /** The cells round the body it can move straight into: it may be off centre or on half a block. */
    static List<Cell> starts(Air air, Vec from) {
        Cell own = from.cell();
        if (air.fits(own) && air.clear(from, Air.centre(own))) return List.of(own);
        List<Cell> starts = new ArrayList<>();
        for (int y = -1; y <= 1; y++)
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) {
                    Cell cell = own.offset(x, y, z);
                    if (air.fits(cell) && air.clear(from, Air.centre(cell))) starts.add(cell);
                }
        return starts;
    }

    private static List<Cell> trace(Map<Cell, Cell> previous, Cell end) {
        List<Cell> path = new ArrayList<>();
        for (Cell at = end; at != null; at = previous.get(at)) path.add(at);
        Collections.reverse(path);
        return path;
    }

    /** The farthest cell of {@code path}, from {@code next} on, that is one clear straight move away; -1 for none. */
    public static int leg(Air air, Vec at, List<Cell> path, int next) {
        for (int i = path.size() - 1; i >= next; i--)
            if (air.clear(at, Air.centre(path.get(i)))) return i;
        return -1;
    }
}
