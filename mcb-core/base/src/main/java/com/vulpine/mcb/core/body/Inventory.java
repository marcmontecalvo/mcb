package com.vulpine.mcb.core.body;

import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** What a body carries: item id to count (sorted, no zero entries) and its free slots. */
public record Inventory(Map<String, Integer> counts, int freeSlots) {
    public Inventory {
        if (freeSlots < 0) throw new IllegalArgumentException("free slots < 0: " + freeSlots);
        SortedMap<String, Integer> sorted = new TreeMap<>();
        counts.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("negative count for " + item + ": " + n);
            if (n > 0) sorted.put(item, n);
        });
        counts = Collections.unmodifiableSortedMap(sorted);
    }

    public static Inventory empty(int freeSlots) {
        return new Inventory(Map.of(), freeSlots);
    }

    public int count(String item) {
        return counts.getOrDefault(item, 0);
    }

    public boolean has(String item, int n) {
        return count(item) >= n;
    }
}
