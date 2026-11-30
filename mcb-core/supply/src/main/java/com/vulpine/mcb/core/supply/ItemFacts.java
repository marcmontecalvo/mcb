package com.vulpine.mcb.core.supply;

import java.util.Map;
import java.util.TreeMap;

/**
 * What supply needs to know about an item: its stack size and, for food, its nutrition. The
 * live adapter can pass the game's own numbers; {@link #vanilla()} covers what builds use.
 */
public interface ItemFacts {
    int DEFAULT_STACK = 64;

    /** Items per inventory slot. */
    int stackSize(String item);

    /** Hunger points restored; 0 for anything that is not food. */
    int nutrition(String item);

    /** Every item {@link #nutrition} knows as food. */
    java.util.Set<String> foods();

    default boolean isFood(String item) {
        return nutrition(item) > 0;
    }

    /** Slots these counts fill when packed into full stacks. */
    default int slots(Map<String, Integer> counts) {
        int n = 0;
        for (var e : counts.entrySet()) {
            if (e.getValue() > 0) n += Math.ceilDiv(e.getValue(), stackSize(e.getKey()));
        }
        return n;
    }

    /** Fixed tables: {@code stacks} overrides the default stack of 64; {@code foods} item -> nutrition. */
    static ItemFacts of(Map<String, Integer> stacks, Map<String, Integer> foods) {
        Map<String, Integer> s = new TreeMap<>(stacks), f = new TreeMap<>(foods);
        return new ItemFacts() {
            @Override public int stackSize(String item) { return s.getOrDefault(item, DEFAULT_STACK); }
            @Override public int nutrition(String item) { return f.getOrDefault(item, 0); }
            @Override public java.util.Set<String> foods() { return java.util.Collections.unmodifiableSet(f.keySet()); }
        };
    }

    /** Vanilla stack rules and foods (see {@link VanillaItems}). */
    static ItemFacts vanilla() {
        return VanillaItems.INSTANCE;
    }
}
