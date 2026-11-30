package com.vulpine.mcb.core.item;

import java.util.Map;

/**
 * Nutrition of the foods a body may choose to eat. The knowledge pack carries no food data, so this is
 * the one hand-kept item table. Foods that can poison or that people keep for their effect are left out.
 */
final class Foods {
    static final Map<String, Integer> NUTRITION = Map.ofEntries(
        Map.entry("minecraft:apple", 4), Map.entry("minecraft:baked_potato", 5),
        Map.entry("minecraft:beef", 3), Map.entry("minecraft:beetroot", 1),
        Map.entry("minecraft:bread", 5), Map.entry("minecraft:carrot", 3),
        Map.entry("minecraft:chicken", 2), Map.entry("minecraft:cod", 2),
        Map.entry("minecraft:cooked_beef", 8), Map.entry("minecraft:cooked_chicken", 6),
        Map.entry("minecraft:cooked_cod", 5), Map.entry("minecraft:cooked_mutton", 6),
        Map.entry("minecraft:cooked_porkchop", 8), Map.entry("minecraft:cooked_rabbit", 5),
        Map.entry("minecraft:cooked_salmon", 6), Map.entry("minecraft:cookie", 2),
        Map.entry("minecraft:dried_kelp", 1), Map.entry("minecraft:golden_apple", 4),
        Map.entry("minecraft:golden_carrot", 6), Map.entry("minecraft:melon_slice", 2),
        Map.entry("minecraft:mushroom_stew", 6), Map.entry("minecraft:mutton", 2),
        Map.entry("minecraft:porkchop", 3), Map.entry("minecraft:potato", 1),
        Map.entry("minecraft:pumpkin_pie", 8), Map.entry("minecraft:rabbit", 3),
        Map.entry("minecraft:salmon", 2), Map.entry("minecraft:sweet_berries", 2));

    private Foods() {}
}
