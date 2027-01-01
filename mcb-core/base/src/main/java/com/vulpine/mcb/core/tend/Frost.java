package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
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
        return byBlueIce(cell, world);
    }

    private static boolean byBlueIce(Cell cell, Function<Cell, String> world) {
        for (int[] side : SIDES) {
            String beside = world.apply(cell.offset(side[0], 0, side[1]));
            if (beside != null && BlockState.name(beside).equals(BLUE)) return true;
        }
        return false;
    }

    /** Ways water runs, against the stream: from above, and from each side. */
    private static final int[][] UP_STREAM = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Cells of the stream looked through for where it comes from. */
    private static final int STREAM = 200;

    /**
     * The source whose water runs into this cell of brittle ice, which blue ice is beside: taken out, the ice is there again at once, until the
     * source is gone. Null when it is no such ice or no water comes to it. Other brittle ice is part of the stream: what runs in there freezes.
     */
    public static Cell source(Cell cell, Function<Cell, String> world) {
        if (!is(world.apply(cell), BRITTLE) || !byBlueIce(cell, world)) return null;
        List<Cell> stream = new ArrayList<>(List.of(cell));
        for (int i = 0; i < stream.size() && i < STREAM; i++) {
            for (int[] d : UP_STREAM) {
                Cell c = stream.get(i).offset(d[0], d[1], d[2]);
                String state = world.apply(c);
                if (!is(state, WATER) && !is(state, BRITTLE) || stream.contains(c)) continue;
                if (is(state, WATER) && (BlockState.property(state, "level") == null || BlockState.property(state, "level").equals("0"))) return c;
                stream.add(c);
            }
        }
        return null;
    }

    private static boolean is(String state, String name) {
        return state != null && BlockState.name(state).equals(name);
    }
}
