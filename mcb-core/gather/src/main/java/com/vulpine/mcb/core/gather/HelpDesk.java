package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;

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

    void fetched(Cell chest, Map<String, Integer> taken) {
        taken.forEach((item, n) -> credits.getOrDefault(chest, new LinkedHashMap<>()).merge(item, -n, Integer::sum));
    }

    /** The chest is gone or someone emptied it. */
    void lost(Cell chest) { credits.remove(chest); }
}
