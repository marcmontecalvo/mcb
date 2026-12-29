package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What of the help bodies brought for each other ({@link WorkPool.Kind#HELP}) lies in a chest. It is fetched as help
 * (and written off here); the rest of the chest is the crew's stock, taken from like any other chest's.
 */
final class HelpDesk {
    private final Map<Cell, Map<String, Integer>> credits = new LinkedHashMap<>();

    void delivered(Cell chest, Map<String, Integer> sent) {
        var credit = credits.computeIfAbsent(chest, ignored -> new LinkedHashMap<>());
        sent.forEach((item, n) -> credit.merge(item, n, Integer::sum));
    }

    int credit(Cell chest, String item) { return credits.getOrDefault(chest, Map.of()).getOrDefault(item, 0); }

    /** A chest that holds help of one of these items. */
    Optional<Cell> holding(Collection<String> items) {
        return credits.entrySet().stream().filter(e -> items.stream().anyMatch(item -> e.getValue().getOrDefault(item, 0) > 0))
            .map(Map.Entry::getKey).findFirst();
    }

    /** What of the item lies as help in the chests {@code these} accepts. */
    int credit(Predicate<Cell> these, String item) {
        return credits.keySet().stream().filter(these).mapToInt(chest -> Math.max(0, credit(chest, item))).sum();
    }

    void fetched(Cell chest, Map<String, Integer> taken) {
        taken.forEach((item, n) -> credits.getOrDefault(chest, new LinkedHashMap<>()).merge(item, -n, Integer::sum));
    }

    /** The chest is gone or someone emptied it. */
    void lost(Cell chest) { credits.remove(chest); }
}
