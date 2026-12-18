package com.vulpine.mcb.body;

import java.util.Map;
import java.util.TreeMap;
import net.minecraft.world.item.ItemStack;

/** What an item stack is enchanted with, as the observation's inventory rows and {@link LiveBody} carry it. */
final class BodyEnchantments {
    private BodyEnchantments() { }

    /** The stack's enchantments, registry id to level (sorted by id); empty when it carries none. */
    static Map<String, Integer> of(ItemStack stack) {
        var levels = new TreeMap<String, Integer>();
        if (!stack.isEnchanted()) return levels;
        for (var e : stack.getEnchantments().entrySet()) {
            e.getKey().unwrapKey().ifPresent(key -> levels.put(key.identifier().toString(), e.getIntValue()));
        }
        return levels;
    }

    /**
     * Adds an inventory row's "enchantments" (id to level; omitted when the stack carries none). The host reads a trident's
     * Loyalty from it: a trident is thrown only if it comes back.
     */
    static void describe(ItemStack stack, Map<String, Object> row) {
        var levels = of(stack);
        if (!levels.isEmpty()) row.put("enchantments", levels);
    }
}
