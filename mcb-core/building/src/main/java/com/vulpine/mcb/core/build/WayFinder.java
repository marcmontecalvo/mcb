package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A walk out of somewhere on the reach unit's walk flood, so the build's idea of "can walk" is the one
 * spot ranking uses.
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
        WalkFlood flood = WalkFlood.from(solid, from, maxDrop, WalkFlood.LIMIT);
        Cell goal = null;
        for (Map.Entry<Cell, Integer> e : flood.costs().entrySet()) { // cell order, so a tie goes to the lowest cell
            if (out.test(e.getKey()) && (goal == null || e.getValue() < flood.cost(goal))) goal = e.getKey();
        }
        return goal == null ? null : flood.route(goal);
    }

    private static Map<Cell, String> solidCells(Set<Cell> blocked) {
        Map<Cell, String> out = new HashMap<>();
        for (Cell c : blocked) out.put(c, SOLID);
        return out;
    }
}
