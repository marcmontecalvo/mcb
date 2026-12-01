package com.vulpine.mcb.core.sim;

/** Block id helpers. */
final class Blocks {
    private Blocks() {}


    /** Name without the {@code minecraft:} namespace, for table lookups. */
    static String bare(String name) {
        return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
    }

    static boolean isFluid(String name) {
        return name.equals("minecraft:water") || name.equals("minecraft:lava");
    }

}
