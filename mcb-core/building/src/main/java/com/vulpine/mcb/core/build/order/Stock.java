package com.vulpine.mcb.core.build.order;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What the job can obtain, job-wide (everything carried plus what the supply ledger can still hand
 * out). The rules only ask "is this cost covered" and "how many of this item"; in a golden test it
 * is the one bot's inventory, the way Python's next_actions read it.
 */
public interface Stock {
    /** How many of the item the job can get; 0 for an unknown item. */
    int count(String item);

    /** Every item id this stock knows (tool lookup walks them in id order). */
    Set<String> items();

    /** A block of the item put down for a while can be taken back: no tool is missing that it takes to have it again. */
    default boolean takenBack(String item) {
        return true;
    }

    default boolean covers(Map<String, Integer> cost) {
        for (Map.Entry<String, Integer> e : cost.entrySet()) if (count(e.getKey()) < e.getValue()) return false;
        return true;
    }

    /**
     * The first tool of a kind ("hoe": any item ending "_hoe") with a count above zero, in item-id order
     * (build_plan._held_tool); null when there is none.
     */
    default String tool(String kind) {
        String suffix = "_" + kind;
        for (String item : new TreeSet<>(items())) if (count(item) > 0 && item.endsWith(suffix)) return item;
        return null;
    }

    /** A fixed stock (a copy of {@code counts}). */
    static Stock of(Map<String, Integer> counts) {
        return of(counts, item -> true);
    }

    /** As {@link #of(Map)}, with what {@link #takenBack} answers. */
    static Stock of(Map<String, Integer> counts, Predicate<String> takenBack) {
        Map<String, Integer> copy = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
        return new Stock() {
            @Override
            public int count(String item) {
                return copy.getOrDefault(item, 0);
            }

            @Override
            public Set<String> items() {
                return copy.keySet();
            }

            @Override
            public boolean takenBack(String item) {
                return takenBack.test(item);
            }
        };
    }
}
