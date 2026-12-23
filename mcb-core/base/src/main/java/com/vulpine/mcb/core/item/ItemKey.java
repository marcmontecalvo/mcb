package com.vulpine.mcb.core.item;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Names one exact item: its id, followed by its data as compact JSON when it carries any
 * ({@code minecraft:stone{"minecraft:custom_name":"Item filter"}}). A key without data is a plain item id, so every
 * table and count by id works with either. Wear is no part of a key: a worn axe is an axe.
 */
public final class ItemKey {
    private ItemKey() {}

    /** The item id a key names. */
    public static String id(String key) {
        int brace = key.indexOf('{');
        return brace < 0 ? key : key.substring(0, brace);
    }

    /** The data part, braces included; empty for a plain item. */
    public static String data(String key) {
        int brace = key.indexOf('{');
        return brace < 0 ? "" : key.substring(brace);
    }

    /** Whether the key asks for more than any item of its id. */
    public static boolean exact(String key) {
        return key.indexOf('{') >= 0;
    }

    /** Whether a stack named {@code key} will do where {@code asked} is wanted: any stack of a plain id, or the exact item. */
    public static boolean serves(String key, String asked) {
        return key.equals(asked) || !exact(asked) && id(key).equals(asked);
    }

    /** Counts by full key as counts by id. */
    public static Map<String, Integer> byId(Map<String, Integer> keyed) {
        Map<String, Integer> out = new LinkedHashMap<>();
        keyed.forEach((key, n) -> out.merge(id(key), n, Integer::sum));
        return out;
    }

    /** Of counts by full key, those that carry data. */
    public static Map<String, Integer> exactOnly(Map<String, Integer> keyed) {
        Map<String, Integer> out = new LinkedHashMap<>();
        keyed.forEach((key, n) -> {
            if (exact(key)) out.put(key, n);
        });
        return out;
    }

    /** Of counts by full key, those of plain items, in the same order. */
    public static Map<String, Integer> plainOnly(Map<String, Integer> keyed) {
        Map<String, Integer> out = new LinkedHashMap<>(keyed);
        out.keySet().removeIf(ItemKey::exact);
        return out;
    }

    /**
     * Counts by id, with the stacks of {@code wanted} keys counted under those keys instead of their id: nobody spends
     * a named stone as a stone while a job has a place for it.
     *
     * @param counts by item id, all stacks included
     * @param exact  of those, the ones that carry data, by full key
     */
    public static Map<String, Integer> split(Map<String, Integer> counts, Map<String, Integer> exact, Set<String> wanted) {
        if (exact.isEmpty() || wanted.isEmpty()) return counts;
        Map<String, Integer> out = null;
        for (Map.Entry<String, Integer> e : exact.entrySet()) {
            if (e.getValue() <= 0 || !wanted.contains(e.getKey())) continue;
            if (out == null) out = new LinkedHashMap<>(counts);
            out.computeIfPresent(id(e.getKey()), (item, n) -> n > e.getValue() ? n - e.getValue() : null);
            out.merge(e.getKey(), e.getValue(), Integer::sum);
        }
        return out == null ? counts : out;
    }
}
