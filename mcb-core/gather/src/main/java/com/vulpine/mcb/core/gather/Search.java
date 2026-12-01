package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Where one body looks for sources it cannot see. Each missing source has its own ring of places still to
 * look from; a place visited is done for every source missing then. A source missed again after its last place is unfindable.
 */
final class Search {
    static final Set<String> MISSING = Set.of("no_source_in_view", "no_reachable_source", "no_animals_in_view", "animals_not_caught");

    private final List<Cell> rings;
    private final Map<String, ArrayDeque<Cell>> queues = new LinkedHashMap<>();
    private final Map<String, String> reasons = new LinkedHashMap<>();
    private final Set<String> missingNow = new LinkedHashSet<>();

    Search(Cell home, int cap) {
        this.rings = Explore.rings(home, cap);
    }

    void missed(String key, String reason) {
        missingNow.add(key);
        reasons.put(key, reason);
        queues.computeIfAbsent(key, ignored -> new ArrayDeque<>(rings));
    }

    /** Not to be had from where the body now is. */
    boolean missing(String key) { return missingNow.contains(key); }

    /** Why the source cannot be had at all; null while it may still be found. */
    String unfindable(String key) {
        var queue = queues.get(key);
        return missingNow.contains(key) && queue.isEmpty() ? reasons.get(key) : null;
    }

    /** The next place to look for one of these sources from, now counted as visited. */
    Optional<Cell> next(Collection<String> wanted) {
        for (String key : wanted) {
            if (!missingNow.contains(key) || queues.get(key).isEmpty()) continue;
            Cell point = queues.get(key).getFirst();
            missingNow.forEach(other -> queues.get(other).remove(point));
            return Optional.of(point);
        }
        return Optional.empty();
    }

    /** The body looks from somewhere else now: what it missed may be in view. */
    void moved() { missingNow.clear(); }

    void reset() {
        queues.clear();
        reasons.clear();
        missingNow.clear();
    }
}
