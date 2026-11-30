package com.vulpine.mcb.core.sim;

import java.util.Set;

/**
 * Block-name classes shared by the world's gravity and the standing rules, so the two never
 * disagree about what a plant or a falling block is. Names are namespaced ({@code minecraft:...}).
 */
final class Blocks {
    private Blocks() {}

    private static final Set<String> FLOWERS = Set.of(
        "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip",
        "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley");
    private static final Set<String> LOW_PLANTS = Set.of(
        "short_grass", "tall_grass", "fern", "large_fern", "dead_bush");
    private static final Set<String> FALLING = Set.of(
        "sand", "red_sand", "gravel", "suspicious_sand", "suspicious_gravel", "anvil", "chipped_anvil",
        "damaged_anvil", "dragon_egg");

    /** Name without the {@code minecraft:} namespace, for table lookups. */
    static String bare(String name) {
        return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
    }

    static boolean isFluid(String name) {
        return name.equals("minecraft:water") || name.equals("minecraft:lava");
    }

    /** Small plants a body walks through (wither_rose is a hazard and left out). */
    static boolean isSmallPlant(String name) {
        String b = bare(name);
        return LOW_PLANTS.contains(b) || FLOWERS.contains(b);
    }

    /** What a falling block lands in: it replaces the plant and nothing drops. */
    static boolean isReplaceablePlant(String name) {
        String b = bare(name);
        return isSmallPlant(name) || b.equals("snow") || b.equals("fire") || b.equals("vine");
    }

    static boolean isFalling(String name) {
        String b = bare(name);
        return FALLING.contains(b) || b.endsWith("_concrete_powder");
    }
}
