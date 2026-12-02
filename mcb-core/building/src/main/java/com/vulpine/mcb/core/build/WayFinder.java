package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A walk out of somewhere on the reach unit's walk flood, so the build's idea of "can walk" is the one
 * spot ranking uses.
 */
final class WayFinder {
    private WayFinder() {}

    /**
     * The feet cells from {@code from} to the cheapest cell {@code out} accepts (of equals the lowest), the {@code placed}
     * blocks in the world; null when none can be walked to. A start that already qualifies is the whole way.
     */
    static List<Cell> find(ReachWorld world, Cell from, Map<Cell, String> placed, Predicate<Cell> out, int maxDrop) {
        if (out.test(from)) return List.of(from);
        ReachWorld then = placed.isEmpty() ? world : world.with(placed);
        WalkFlood flood = WalkFlood.until(then, from, maxDrop, WalkFlood.LIMIT, out);
        return flood.found() == null ? null : flood.route(flood.found());
    }
}
