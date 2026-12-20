package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Flood fills over a {@link Grid} for a given {@link Walker}. */
public final class Reach {
    private Reach() {}

    /** The reachable cells (by index) from every start that fits, with each cell's one-move neighbours. */
    static ReachGraph graphOf(Grid grid, Walker walker, Iterable<Integer> starts) {
        Map<Integer, int[]> edges = new LinkedHashMap<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int start : starts) {
            if (!edges.containsKey(start)) {
                edges.put(start, null);
                queue.add(start);
            }
        }
        while (!queue.isEmpty()) {
            int at = queue.poll();
            Cell c = grid.cell(at);
            int[] moves = grid.moves(walker, c.x(), c.y(), c.z());
            edges.put(at, moves);
            for (int to : moves) {
                if (!edges.containsKey(to)) {
                    edges.put(to, null);
                    queue.add(to);
                }
            }
        }
        return new ReachGraph(grid, edges);
    }

    private static Set<Integer> fitting(Grid grid, Walker walker, Cell... starts) {
        Set<Integer> out = new LinkedHashSet<>();
        for (Cell s : starts) {
            if (grid.inBounds(s.x(), s.y(), s.z()) && grid.fits(walker, s.x(), s.y(), s.z())) out.add(grid.idx(s.x(), s.y(), s.z()));
        }
        return out;
    }

    /** The graph reachable from the starts that fit; empty when none does. */
    public static ReachGraph graph(Grid grid, Walker walker, Cell... starts) {
        return graphOf(grid, walker, fitting(grid, walker, starts));
    }

    /** The cells reachable from the starts that fit (the starts included). */
    public static Set<Cell> flood(Grid grid, Walker walker, Cell... starts) {
        return graph(grid, walker, starts).cells();
    }

    /** Index form of {@link #flood}. */
    static Set<Integer> floodIndexes(Grid grid, Walker walker, Cell... starts) {
        return new HashSet<>(graph(grid, walker, starts).edges().keySet());
    }
}
