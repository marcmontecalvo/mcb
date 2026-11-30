package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Shortest standable path for a body: 4 straight moves, 4 diagonals, a step up of one block and
 * drops of 1 to 3. Uniform-cost search with ties broken by cell order, so a given world always
 * gives the same path. Costs are walking-blocks: a step up costs what the slower climbing speed
 * adds, so the search prefers flat ground over a hop the body would take longer over.
 */
final class PathFinder {
    static final int NODE_LIMIT = 20000;
    static final int RADIUS = 64;
    static final int MAX_DROP = 3;
    private static final double DROP_COST_PER_BLOCK = 0.5;
    private static final double SQRT2 = Math.sqrt(2);
    private static final int[][] STRAIGHT = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONAL = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final WorldView world;
    private final SimRules rules;
    private final double stepUpCost;

    PathFinder(WorldView world, SimRules rules, SimCosts costs) {
        this.world = world;
        this.rules = rules;
        this.stepUpCost = Math.max(1.0, costs.walkBlocksPerTick() / costs.climbBlocksPerTick());
    }

    /**
     * The cells to walk through (start excluded, goal included) to the cheapest cell of
     * {@code goals}; empty when the start is a goal; null when there is no path within the node
     * limit and the radius. Nodes whose feet or head cell is in {@code avoid} are not used.
     */
    List<Cell> find(Cell start, Set<Cell> goals, Set<Cell> avoid) {
        Map<Cell, Double> best = new HashMap<>();
        Map<Cell, Cell> from = new HashMap<>();
        Set<Cell> closed = new HashSet<>();
        PriorityQueue<Node> open = new PriorityQueue<>();
        best.put(start, 0.0);
        open.add(new Node(start, 0.0));
        int expanded = 0;
        while (!open.isEmpty()) {
            Node n = open.poll();
            if (!closed.add(n.cell)) continue;
            if (goals.contains(n.cell)) return pathTo(n.cell, start, from);
            if (++expanded > NODE_LIMIT) return null;
            for (Cell next : neighbours(n.cell)) {
                if (Math.abs(next.x() - start.x()) > RADIUS || Math.abs(next.z() - start.z()) > RADIUS) continue;
                if (closed.contains(next)) continue;
                double step = cost(n.cell, next, avoid);
                if (step < 0) continue;
                double total = n.cost + step;
                Double known = best.get(next);
                if (known == null || total < known) {
                    best.put(next, total);
                    from.put(next, n.cell);
                    open.add(new Node(next, total));
                }
            }
        }
        return null;
    }

    /** Cost of one move between neighbouring cells, or -1 when a body cannot make it. */
    double cost(Cell from, Cell to, Set<Cell> avoid) {
        int dx = to.x() - from.x(), dz = to.z() - from.z(), dy = to.y() - from.y();
        int flat = Math.abs(dx) + Math.abs(dz);
        if (flat == 2 && Math.abs(dx) == 1) return diagonal(from, to, dy, avoid);
        if (flat != 1 || dy > 1 || dy < -MAX_DROP) return -1;
        if (held(avoid, to) || !rules.standable(world, to)) return -1;
        if (dy == 0) return 1;
        if (dy == 1) return rules.passable(world, from.offset(0, 2, 0)) ? stepUpCost : -1;
        // The body walks off the edge: the column beside it must be clear down to the landing.
        for (int y = to.y() + 2; y <= from.y() + 1; y++) {
            if (!rules.passable(world, new Cell(to.x(), y, to.z()))) return -1;
        }
        return 1 + DROP_COST_PER_BLOCK * -dy;
    }

    private double diagonal(Cell from, Cell to, int dy, Set<Cell> avoid) {
        if (dy != 0 || held(avoid, to) || !rules.standable(world, to)) return -1;
        // Both cells the body brushes past must be open, feet and head.
        for (Cell side : List.of(new Cell(to.x(), from.y(), from.z()), new Cell(from.x(), from.y(), to.z()))) {
            if (held(avoid, side) || !rules.passable(world, side) || !rules.passable(world, side.offset(0, 1, 0))) return -1;
        }
        return SQRT2;
    }

    private static boolean held(Set<Cell> avoid, Cell feet) {
        return !avoid.isEmpty() && (avoid.contains(feet) || avoid.contains(feet.offset(0, 1, 0)));
    }

    private static List<Cell> neighbours(Cell c) {
        List<Cell> out = new ArrayList<>(24);
        for (int[] d : STRAIGHT) {
            for (int dy = 1; dy >= -MAX_DROP; dy--) out.add(c.offset(d[0], dy, d[1]));
        }
        for (int[] d : DIAGONAL) out.add(c.offset(d[0], 0, d[1]));
        return out;
    }

    private static List<Cell> pathTo(Cell goal, Cell start, Map<Cell, Cell> from) {
        List<Cell> path = new ArrayList<>();
        for (Cell at = goal; !at.equals(start); at = from.get(at)) path.add(at);
        Collections.reverse(path);
        return path;
    }

    private record Node(Cell cell, double cost) implements Comparable<Node> {
        @Override
        public int compareTo(Node o) {
            int c = Double.compare(cost, o.cost);
            return c != 0 ? c : cell.compareTo(o.cell);
        }
    }
}
