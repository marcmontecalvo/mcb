package com.vulpine.mcb.core.arena.kit;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * One give entry: an item, how many, its enchantments (sorted by id) and, for potions and tipped arrows, the potion.
 * Library kits hold one entry per catalog item; the compiled give list holds one per inventory stack.
 */
public record GiveEntry(String item, int count, Map<String, Integer> enchantments, String potion) {
    public GiveEntry {
        enchantments = enchantments == null || enchantments.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new TreeMap<>(enchantments));
    }
}
