package com.vulpine.mcb.core.tend;

/** The small lamp that stands on a block or hangs from one; a sea lantern and a jack o'lantern are whole blocks that need neither. */
public final class Lanterns {
    private Lanterns() {}

    /** {@code name}: with or without {@code minecraft:}. */
    public static boolean small(String name) {
        return name.endsWith("lantern") && !name.endsWith("sea_lantern") && !name.endsWith("jack_o_lantern");
    }
}
