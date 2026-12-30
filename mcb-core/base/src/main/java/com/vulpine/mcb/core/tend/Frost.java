package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.function.Function;

/**
 * Water freezes to brittle ice at once where blue ice is beside it (Minecraft 26.4, {@code LiquidBlock.shouldSpreadLiquid}).
 * Drawings from before have water there: the ice is right, for the water would not stay.
 */
public final class Frost {
    private static final String WATER = "minecraft:water", BRITTLE = "minecraft:brittle_ice", BLUE = "minecraft:blue_ice";
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Frost() {}

    /** Whether {@code have} is what the water that is wanted in the cell becomes by itself. */
    public static boolean settled(String want, String have, Cell cell, Function<Cell, String> world) {
        if (want == null || have == null || !BlockState.name(have).equals(BRITTLE) || !BlockState.name(want).equals(WATER)) return false;
        for (int[] side : SIDES) {
            String beside = world.apply(cell.offset(side[0], 0, side[1]));
            if (beside != null && BlockState.name(beside).equals(BLUE)) return true;
        }
        return false;
    }
}
