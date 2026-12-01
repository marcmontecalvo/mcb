package com.vulpine.mcb.core.body;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a body carries: item id to count (sorted, no zero entries) and its free slots.
 *
 * @param uses for items that wear (tools, weapons): the uses each piece has left, most first. A body
 *     that does not know the wear of what it carries leaves this empty
 */
public record Inventory(Map<String, Integer> counts, int freeSlots, Map<String, List<Integer>> uses) {
    public Inventory {
        if (freeSlots < 0) throw new IllegalArgumentException("free slots < 0: " + freeSlots);
        SortedMap<String, Integer> sorted = new TreeMap<>();
        counts.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("negative count for " + item + ": " + n);
            if (n > 0) sorted.put(item, n);
        });
        counts = Collections.unmodifiableSortedMap(sorted);
        SortedMap<String, List<Integer>> wear = new TreeMap<>();
        uses.forEach((item, left) -> {
            if (left.isEmpty()) return;
            if (left.size() > sorted.getOrDefault(item, 0)) throw new IllegalArgumentException("wear of more " + item + " than carried: " + left);
            List<Integer> mostFirst = new ArrayList<>(left);
            mostFirst.sort(Comparator.reverseOrder());
            if (mostFirst.getLast() <= 0) throw new IllegalArgumentException("a worn out " + item + ": " + left);
            wear.put(item, Collections.unmodifiableList(mostFirst));
        });
        uses = Collections.unmodifiableSortedMap(wear);
    }

    /** With no wear known. */
    public Inventory(Map<String, Integer> counts, int freeSlots) {
        this(counts, freeSlots, Map.of());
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

    /** The uses left in each piece of {@code item}, most first; empty for what does not wear or is not known. */
    public List<Integer> uses(String item) {
        return uses.getOrDefault(item, List.of());
    }

    /** The uses left in all pieces of {@code item} together. */
    public int usesLeft(String item) {
        int n = 0;
        for (int left : uses(item)) n += left;
        return n;
    }
}
