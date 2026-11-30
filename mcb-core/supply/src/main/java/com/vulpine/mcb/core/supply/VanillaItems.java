package com.vulpine.mcb.core.supply;

import java.util.List;
import java.util.Map;

/**
 * Vanilla stack sizes by name rule and the common foods' nutrition. The live adapter may pass
 * the game's real values instead; these rules cover every item a build or its kit uses.
 */
final class VanillaItems implements ItemFacts {
    static final VanillaItems INSTANCE = new VanillaItems();

    private static final List<String> SINGLE_SUFFIXES = List.of(
        "_axe", "_pickaxe", "_shovel", "_hoe", "_sword", "_helmet", "_chestplate", "_leggings",
        "_boots", "_bed", "shulker_box", "_boat", "_raft", "_bucket", "_stew", "_soup", "minecart");
    private static final List<String> SINGLE_NAMES = List.of(
        "shears", "bow", "crossbow", "trident", "fishing_rod", "flint_and_steel", "elytra", "shield",
        "potion", "splash_potion", "lingering_potion", "saddle", "totem_of_undying", "cake",
        "enchanted_book", "writable_book", "written_book", "mace", "spyglass", "brush");
    private static final List<String> SIXTEEN_SUFFIXES = List.of("_sign", "_banner");
    private static final List<String> SIXTEEN_NAMES = List.of(
        "bucket", "egg", "snowball", "ender_pearl", "honey_bottle", "armor_stand", "banner");

    private static final Map<String, Integer> FOODS = Map.ofEntries(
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

    private VanillaItems() {}

    @Override
    public int stackSize(String item) {
        String name = item.substring(item.indexOf(':') + 1);
        if (SINGLE_NAMES.contains(name) || SINGLE_SUFFIXES.stream().anyMatch(name::endsWith)) return 1;
        if (SIXTEEN_NAMES.contains(name) || SIXTEEN_SUFFIXES.stream().anyMatch(name::endsWith)) return 16;
        return DEFAULT_STACK;
    }

    @Override
    public int nutrition(String item) {
        return FOODS.getOrDefault(item, 0);
    }

    @Override
    public java.util.Set<String> foods() {
        return new java.util.TreeSet<>(FOODS.keySet());
    }
}
