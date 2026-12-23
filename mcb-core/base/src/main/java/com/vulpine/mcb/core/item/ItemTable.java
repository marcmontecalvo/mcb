package com.vulpine.mcb.core.item;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** {@link ItemFacts} held in tables. */
final class ItemTable implements ItemFacts {
    record Entry(int stack, int durability, int fuelTicks, Tool tool) {}

    private static final Entry PLAIN = new Entry(DEFAULT_STACK, 0, 0, null);

    private final Map<String, Entry> entries;
    private final Map<String, Integer> foods;

    ItemTable(Map<String, Entry> entries, Map<String, Integer> foods) {
        this.entries = new TreeMap<>(entries);
        this.foods = Collections.unmodifiableMap(new TreeMap<>(foods));
    }

    boolean known(String item) {
        return entries.containsKey(item);
    }

    private Entry entry(String item) {
        return entries.getOrDefault(ItemKey.id(item), PLAIN);
    }

    @Override public int stackSize(String item) { return entry(item).stack(); }
    @Override public int nutrition(String item) { return foods.getOrDefault(ItemKey.id(item), 0); }
    @Override public Set<String> foods() { return foods.keySet(); }
    @Override public Tool tool(String item) { return entry(item).tool(); }
    @Override public int durability(String item) { return entry(item).durability(); }
    @Override public int fuelTicks(String item) { return entry(item).fuelTicks(); }
}
