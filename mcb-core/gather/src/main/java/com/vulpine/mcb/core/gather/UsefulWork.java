package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Whether a body's work brings anything in. Moving about is not progress: gaining a wanted item or a
 * step's output, delivering, placing a station and reaching new ground are. Declared waits do not count
 * against a body, and it is never judged in the middle of a walk that advances.
 */
final class UsefulWork {
    /** Longer than the longest walk over ground the body already knows. */
    static final long LIMIT = 1200;
    private static final int CUBE = 16;

    private final Set<Cell> ground = new HashSet<>();
    private Map<String, Integer> counts = Map.of();
    private long since = -1;
    private long declared;

    /** Each tick, with the body's declared wait ticks so far. */
    void tick(long tick, Cell here, long declaredTicks) {
        if (since < 0) since = tick;
        since += declaredTicks - declared;
        declared = declaredTicks;
        if (ground.add(new Cell(Math.floorDiv(here.x(), CUBE), Math.floorDiv(here.y(), CUBE), Math.floorDiv(here.z(), CUBE)))) since = tick;
    }

    void gained(long tick, Map<String, Integer> held) {
        since = tick;
        counts = new HashMap<>(held);
        ground.clear();
    }

    /** Looks whether the body now holds more of anything in {@code sought} than at the last gain. */
    void look(long tick, Map<String, Integer> held, Set<String> sought) {
        if (sought.stream().anyMatch(item -> held.getOrDefault(item, 0) > counts.getOrDefault(item, 0))) gained(tick, held);
    }

    /** The body was away on a stop for these ticks: that is nobody's lack of gain, so the clock stands still for them. */
    void excuse(long ticks) {
        if (since >= 0 && ticks > 0) since += ticks;
    }

    boolean stuck(long tick) { return since >= 0 && tick - since > LIMIT; }
}
