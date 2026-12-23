package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A vine is put on a wall and grows down from there. The lengths that hang free below it cannot be put up by hand, so a
 * build leaves them out: whatever grows there is as right as nothing.
 */
public final class HangingVines {
    private static final String VINE = "minecraft:vine";
    private static final Set<String> HOLDS_NOTHING = Set.of(VINE, "minecraft:water", "minecraft:lava");
    private static final Map<String, int[]> SIDES = Map.of("north", new int[] {0, 0, -1}, "south", new int[] {0, 0, 1},
        "west", new int[] {-1, 0, 0}, "east", new int[] {1, 0, 0}, "up", new int[] {0, 1, 0});

    private HangingVines() {}

    /** The same cells in the same order without the vines nothing holds; the map itself when there is none. */
    public static Map<Cell, String> leaveOut(Map<Cell, String> cells) {
        Map<Cell, String> out = new LinkedHashMap<>(cells);
        out.entrySet().removeIf(e -> BlockState.name(e.getValue()).equals(VINE) && !held(cells, e.getKey(), BlockState.parse(e.getValue())));
        return out.size() == cells.size() ? cells : out;
    }

    /** A block stands on a side it clings to; past the edge of the build there may be one. */
    private static boolean held(Map<Cell, String> cells, Cell cell, BlockState vine) {
        return SIDES.entrySet().stream().filter(side -> "true".equals(vine.property(side.getKey()))).anyMatch(side -> {
            int[] d = side.getValue();
            String there = cells.get(cell.offset(d[0], d[1], d[2]));
            return there == null || !BlockState.isAir(there) && !HOLDS_NOTHING.contains(BlockState.name(there));
        });
    }
}
