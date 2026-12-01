package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The blocks a body found no way to from about where it stands. They outlast the task that asked: one that waits
 * for what others hold would else look for a way to all of them again and again. From another place, or a while
 * later, the answer may be another.
 */
final class Rejected {
    static final int AGAIN_TICKS = 600;
    private static final int SAME_PLACE = 4;
    private final Map<Cell, Long> until = new HashMap<>();
    private Cell from;

    void add(Cell cell, Cell here, long tick) {
        moved(here);
        if (from == null) from = here;
        until.put(cell, tick + AGAIN_TICKS);
    }

    Set<Cell> at(Cell here, long tick) {
        moved(here);
        until.values().removeIf(end -> end <= tick);
        return new HashSet<>(until.keySet());
    }

    private void moved(Cell here) {
        if (from == null || here.distanceSquared(from) < SAME_PLACE * SAME_PLACE) return;
        until.clear();
        from = null;
    }
}
