package com.vulpine.mcb.core.arena.kit;

import java.util.List;
import java.util.Map;

/**
 * Edits applied to a copy of a kit, in this order: remove items (by id), replace an item with another entry, add
 * entries, then change enchantment levels per item (a null level removes the enchantment).
 */
public record KitTweak(List<String> removeItems, Map<String, GiveEntry> replaceItems, List<GiveEntry> addItems,
        Map<String, Map<String, Integer>> enchantTweaks) {
    public static final KitTweak NONE = new KitTweak(List.of(), Map.of(), List.of(), Map.of());

    public KitTweak {
        removeItems = removeItems == null ? List.of() : List.copyOf(removeItems);
        replaceItems = replaceItems == null ? Map.of() : Map.copyOf(replaceItems);
        addItems = addItems == null ? List.of() : List.copyOf(addItems);
        enchantTweaks = enchantTweaks == null ? Map.of() : Map.copyOf(enchantTweaks);
    }

    public boolean isEmpty() {
        return removeItems.isEmpty() && replaceItems.isEmpty() && addItems.isEmpty() && enchantTweaks.isEmpty();
    }
}
