package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Half a tall plant stands nowhere in the game, but a schematic has them where its edge, a brush or an editor cut one:
 * the lower half alone becomes the short plant, the upper half alone nothing (water, for one under water). An old one
 * may also name the upper half of a door wrongly, even as a second lower half: it goes by the half it stands on.
 */
public final class Halves {
    private static final Map<String, String> SHORT = Map.of("minecraft:tall_grass", "minecraft:short_grass",
        "minecraft:large_fern", "minecraft:fern", "minecraft:tall_seagrass", "minecraft:seagrass");
    private static final Set<String> OTHERS = Set.of("minecraft:sunflower", "minecraft:lilac", "minecraft:rose_bush",
        "minecraft:peony", "minecraft:pitcher_plant");

    private Halves() {}

    /** The same cells in the same order with every half plant mended, on top of the map; the map itself when there is none. */
    public static Map<Cell, String> mend(Map<Cell, String> cells) {
        return mend(cells, cells.keySet());
    }

    /** The same when only cells {@code among} these can have a half plant ({@link #mayBe}). */
    public static Map<Cell, String> mend(Map<Cell, String> cells, Iterable<Cell> among) {
        Map<Cell, String> changed = new LinkedHashMap<>();
        for (Cell cell : among) {
            String now = mended(cells, cell, cells.get(cell));
            if (now != null) changed.put(cell, now);
        }
        return AmendedCells.of(cells, changed);
    }

    /** A cell with this state may be half a plant, or half a door. */
    public static boolean mayBe(String state) {
        BlockState plant = BlockState.parse(state);
        if (plant.name().endsWith("_door")) return true;
        return plant.property("half") != null && (SHORT.containsKey(plant.name()) || OTHERS.contains(plant.name()));
    }

    private static String mended(Map<Cell, String> cells, Cell cell, String state) {
        BlockState plant = BlockState.parse(state);
        if (plant.name().endsWith("_door")) return door(cells, cell, plant);
        String half = plant.property("half");
        if (half == null || !SHORT.containsKey(plant.name()) && !OTHERS.contains(plant.name())) return null;
        boolean lower = half.equals("lower");
        String there = cells.get(cell.offset(0, lower ? 1 : -1, 0));
        BlockState other = there == null ? null : BlockState.parse(there);
        if (other != null && other.name().equals(plant.name()) && !half.equals(other.property("half"))) return null;
        if (lower) return SHORT.getOrDefault(plant.name(), BlockState.AIR);
        return plant.name().equals("minecraft:tall_seagrass") ? "minecraft:water[level=0]" : BlockState.AIR;
    }

    /** Doors take two cells each, counted from the lowest of the column. */
    private static String door(Map<Cell, String> cells, Cell cell, BlockState door) {
        int under = 0;
        while (isDoor(cells.get(cell.offset(0, -under - 1, 0)), door.name())) under++;
        if (under % 2 == 0) return null;
        BlockState lower = BlockState.parse(cells.get(cell.offset(0, -1, 0)));
        if (!"lower".equals(lower.property("half"))) return null;
        BlockState upper = lower.with("half", "upper");
        return upper.equals(door) ? null : upper.toString();
    }

    private static boolean isDoor(String state, String name) {
        return state != null && BlockState.name(state).equals(name);
    }
}
