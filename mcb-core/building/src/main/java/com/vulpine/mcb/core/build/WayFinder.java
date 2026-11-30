package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A walk out of somewhere on the reach unit's walking costs ({@link WalkFlood}), so the build's idea of
 * "can walk" is the one spot ranking uses. The flood gives costs, not routes: the route is read back from
 * them by stepping to the neighbour whose cost plus the step's own cost is this cell's cost. The moves
 * and step costs below are the flood's (level 1, up 2, drop 1, scaffolding up 3 / down 2); a flood
 * that changes them needs this to change with it (reach could offer the route itself).
 */
final class WayFinder {
    private static final String SOLID = "minecraft:stone";

    private WayFinder() {}

    /**
     * The feet cells from {@code from} to the cheapest cell {@code out} accepts, {@code blocked} cells
     * read as solid; null when none can be walked to. A start that already qualifies is the whole way.
     */
    static List<Cell> find(ReachWorld world, Cell from, Set<Cell> blocked, Predicate<Cell> out, int maxDrop) {
        if (out.test(from)) return List.of(from);
        ReachWorld solid = blocked.isEmpty() ? world : world.with(solidCells(blocked));
        Map<Cell, Integer> cost = WalkFlood.costs(solid, from, maxDrop, WalkFlood.LIMIT);
        Cell goal = null;
        for (Map.Entry<Cell, Integer> e : cost.entrySet()) { // cell order, so a tie goes to the lowest cell
            if (out.test(e.getKey()) && (goal == null || e.getValue() < cost.get(goal))) goal = e.getKey();
        }
        return goal == null ? null : route(cost, from, goal, maxDrop);
    }

    private static Map<Cell, String> solidCells(Set<Cell> blocked) {
        Map<Cell, String> out = new HashMap<>();
        for (Cell c : blocked) out.put(c, SOLID);
        return out;
    }

    private static List<Cell> route(Map<Cell, Integer> cost, Cell from, Cell goal, int maxDrop) {
        List<Cell> back = new ArrayList<>();
        for (Cell at = goal; ; at = before(cost, at, maxDrop)) {
            back.add(at);
            if (at.equals(from)) break;
        }
        Collections.reverse(back);
        return back;
    }

    /** The cell a walk to {@code at} came from: one whose cost plus the step to {@code at} is {@code at}'s cost. */
    private static Cell before(Map<Cell, Integer> cost, Cell at, int maxDrop) {
        int here = cost.get(at);
        // Up or down a scaffolding column first: where it ties with a sideways step up, it is the straight way.
        Cell below = at.offset(0, -1, 0);
        if (cost.containsKey(below) && cost.get(below) + 3 == here) return below;
        Cell above = at.offset(0, 1, 0);
        if (cost.containsKey(above) && cost.get(above) + 2 == here) return above;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            // a step to `at` was a rise of dy from the cell that is dy below it (a drop is a negative dy)
            for (int dy = 1; dy >= -maxDrop; dy--) {
                Cell p = at.offset(-d[0], -dy, -d[1]);
                Integer c = cost.get(p);
                if (c != null && c + (dy > 0 ? 2 : 1) == here) return p;
            }
        }
        throw new IllegalStateException("walk flood has no way into " + at);
    }
}
