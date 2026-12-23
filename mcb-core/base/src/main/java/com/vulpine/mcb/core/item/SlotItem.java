package com.vulpine.mcb.core.item;

import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

/** {@code count} of the item {@code key} (an {@link ItemKey}) in one slot of a block that holds items. */
public record SlotItem(int slot, String key, int count) {
    public SlotItem {
        if (slot < 0 || count < 1) throw new IllegalArgumentException(count + " " + key + " in slot " + slot);
    }

    /** How many of each item these slots take. */
    public static Map<String, Integer> cost(Collection<SlotItem> slots) {
        Map<String, Integer> out = new TreeMap<>();
        for (SlotItem s : slots) out.merge(s.key(), s.count(), Integer::sum);
        return out;
    }

    /** What lies in {@code inside} is at least what this slot asks for. */
    public boolean in(Collection<SlotItem> inside) {
        return inside.stream().anyMatch(s -> s.slot == slot && s.count >= count && ItemKey.serves(s.key, key));
    }
}
