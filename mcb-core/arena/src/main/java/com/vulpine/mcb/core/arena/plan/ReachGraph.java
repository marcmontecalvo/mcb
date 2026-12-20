package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** The cells a walker can reach from its start, and the single moves between them (keyed by grid index). */
public final class ReachGraph {
    private final Grid grid;
    private final Map<Integer, int[]> edges;

    ReachGraph(Grid grid, Map<Integer, int[]> edges) {
        this.grid = grid;
        this.edges = edges;
    }

    public boolean contains(Cell cell) {
        return grid.inBounds(cell.x(), cell.y(), cell.z()) && edges.containsKey(grid.idx(cell.x(), cell.y(), cell.z()));
    }

    public Set<Cell> cells() {
        Set<Cell> out = new LinkedHashSet<>();
        for (int idx : edges.keySet()) out.add(grid.cell(idx));
        return out;
    }

    public int size() {
        return edges.size();
    }

    /** The cells one move from {@code cell}; empty when the cell is not in the graph. */
    public Set<Cell> moves(Cell cell) {
        if (!contains(cell)) return Set.of();
        Set<Cell> out = new LinkedHashSet<>();
        for (int to : edges.get(grid.idx(cell.x(), cell.y(), cell.z()))) out.add(grid.cell(to));
        return out;
    }

    Map<Integer, int[]> edges() {
        return edges;
    }

    /** Every cell in the graph that has a path back to {@code target}, found over reversed moves. */
    Set<Integer> reaching(int target) {
        Map<Integer, java.util.List<Integer>> back = new HashMap<>();
        for (Map.Entry<Integer, int[]> e : edges.entrySet()) {
            for (int to : e.getValue()) back.computeIfAbsent(to, k -> new java.util.ArrayList<>()).add(e.getKey());
        }
        Set<Integer> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        if (edges.containsKey(target)) {
            seen.add(target);
            queue.add(target);
        }
        while (!queue.isEmpty()) {
            int at = queue.poll();
            for (int from : back.getOrDefault(at, java.util.List.of())) if (seen.add(from)) queue.add(from);
        }
        return seen;
    }
}
