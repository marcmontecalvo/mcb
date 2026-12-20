package com.vulpine.mcb.core.arena.design;

/** Block names the designs share. */
final class Palette {
    private Palette() {}

    /** {@code minecraft:<name>}, name may carry block-state properties. */
    static String mc(String name) {
        return "minecraft:" + name;
    }
}
