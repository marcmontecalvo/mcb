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
    /** Air that a vine may grow down into. */
    private static final String ROOM = BlockState.AIR + "[vine=true]";
    private static final Set<String> HOLDS_NOTHING = Set.of(VINE, "minecraft:water", "minecraft:lava");
    private static final Map<String, int[]> SIDES = Map.of("north", new int[] {0, 0, -1}, "south", new int[] {0, 0, 1},
        "west", new int[] {-1, 0, 0}, "east", new int[] {1, 0, 0}, "up", new int[] {0, 1, 0});

    private HangingVines() {}

    /** The same cells in the same order with air, where a vine may hang, for each vine nothing holds; the map itself when there is none. */
    public static Map<Cell, String> leaveOut(Map<Cell, String> cells) {
        return leaveOut(cells, cells.keySet());
    }

    /** The same when only cells {@code among} these can have a vine ({@link #mayBe}). */
    public static Map<Cell, String> leaveOut(Map<Cell, String> cells, Iterable<Cell> among) {
        Map<Cell, String> changed = new LinkedHashMap<>();
        for (Cell cell : among) {
            String state = cells.get(cell);
            if (mayBe(state) && !held(cells, cell, BlockState.parse(state))) changed.put(cell, ROOM);
        }
        return AmendedCells.of(cells, changed);
    }

    /** A cell with this state has a vine. */
    public static boolean mayBe(String state) {
        return BlockState.name(state).equals(VINE);
    }

    /** {@code have} is a vine that has grown down to where one was left out. */
    public static boolean grewHere(BlockState want, BlockState have) {
        return "true".equals(want.property("vine")) && have.name().equals(VINE);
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
