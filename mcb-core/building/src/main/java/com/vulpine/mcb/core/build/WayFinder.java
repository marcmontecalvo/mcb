package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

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
        return find(world, from, placed, out, maxDrop, WalkFlood.LIMIT, c -> 0, Set.of());
    }

    /**
     * As the other, looking first where {@code left} (the steps a walk from a cell still takes at least) is least, and not
     * into the {@code dead} cells, which lead nowhere.
     */
    static List<Cell> find(ReachWorld world, Cell from, Map<Cell, String> placed, Predicate<Cell> out, int maxDrop, int limit,
                           ToIntFunction<Cell> left, Set<Cell> dead) {
        if (out.test(from)) return List.of(from);
        ReachWorld then = placed.isEmpty() ? world : world.with(placed);
        WalkFlood flood = WalkFlood.toward(then, from, maxDrop, limit, out, left, dead);
        return flood.found() == null ? null : flood.route(flood.found());
    }
}
