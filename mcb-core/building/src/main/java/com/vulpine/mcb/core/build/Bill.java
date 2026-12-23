package com.vulpine.mcb.core.build;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What a cell costs, with a small number for each item, so that who pays for tens of thousands of cells is worked out on
 * arrays instead of maps. Cells of the same cost can share one.
 */
final class Bill {
    private static final Map<String, Integer> NUMBERS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT = new AtomicInteger();

    /** The items' names in order, their numbers and how many of each. */
    final String[] names;
    final int[] items;
    final int[] counts;
    private final Map<String, Integer> cost;
    private final int hash;

    private Bill(TreeMap<String, Integer> cost) {
        this.cost = Collections.unmodifiableMap(cost); // item order: costs are compared and summed the same on every run
        names = cost.keySet().toArray(new String[0]);
        items = new int[cost.size()];
        counts = new int[cost.size()];
        int i = 0;
        for (Map.Entry<String, Integer> e : cost.entrySet()) {
            items[i] = number(e.getKey());
            counts[i++] = e.getValue();
        }
        hash = 31 * Arrays.hashCode(items) + Arrays.hashCode(counts);
    }

    static Bill of(Map<String, Integer> cost) {
        return new Bill(new TreeMap<>(cost));
    }

    /** The item's number: the same one for as long as the program runs. */
    static int number(String item) {
        Integer known = NUMBERS.get(item);
        return known != null ? known : NUMBERS.computeIfAbsent(item, k -> NEXT.getAndIncrement());
    }

    /** More than every number given out so far. */
    static int numbers() {
        return NEXT.get();
    }

    Map<String, Integer> cost() {
        return cost;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof Bill b && hash == b.hash && Arrays.equals(items, b.items) && Arrays.equals(counts, b.counts);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return cost.toString();
    }
}
