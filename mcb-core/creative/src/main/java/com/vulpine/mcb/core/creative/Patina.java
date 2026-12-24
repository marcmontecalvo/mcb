package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.BlockState;
import java.util.List;

/**
 * Copper without wax turns darker by itself, in three steps. A cell where that has happened is right, for a new block would
 * only start to age again.
 */
final class Patina {
    private static final String SPACE = "minecraft:", WAX = "waxed_";
    private static final List<String> OLDER = List.of("exposed_", "weathered_", "oxidized_");

    private Patina() {}

    /** Whether {@code have} is what {@code want} becomes by itself: the same block, older. */
    static boolean aged(String want, String have) {
        if (have == null) return false;
        String wanted = BlockState.name(want), there = BlockState.name(have);
        return !there.startsWith(SPACE + WAX) && age(there) > age(wanted) && fresh(there).equals(fresh(wanted))
                && BlockMatch.matches(want, wanted + have.substring(there.length()));
    }

    /** 0 for new copper, and for what is no copper at all. */
    private static int age(String name) {
        for (int i = 0; i < OLDER.size(); i++) {
            if (name.startsWith(SPACE + OLDER.get(i))) return i + 1;
        }
        return 0;
    }

    private static String fresh(String name) {
        int age = age(name);
        String plain = age == 0 ? name : SPACE + name.substring(SPACE.length() + OLDER.get(age - 1).length());
        return plain.equals("minecraft:copper") ? "minecraft:copper_block" : plain; // only the new block is called one
    }
}
