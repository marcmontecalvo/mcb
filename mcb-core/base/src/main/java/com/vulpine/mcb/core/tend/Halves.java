package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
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
        Map<Cell, String> changed = new LinkedHashMap<>();
        cells.forEach((cell, state) -> {
            String now = mended(cells, cell, state);
            if (now != null) changed.put(cell, now);
        });
        return changed.isEmpty() ? cells : new Mended(cells, changed);
    }

    /** The cells with a few of their states changed: a view, for they may be millions. */
    private static final class Mended extends AbstractMap<Cell, String> {
        private final Map<Cell, String> cells, changed;

        Mended(Map<Cell, String> cells, Map<Cell, String> changed) {
            this.cells = cells;
            this.changed = changed;
        }

        @Override
        public int size() {
            return cells.size();
        }

        @Override
        public boolean containsKey(Object cell) {
            return cells.containsKey(cell);
        }

        @Override
        public String get(Object cell) {
            String now = changed.get(cell);
            return now != null ? now : cells.get(cell);
        }

        @Override
        public Set<Cell> keySet() {
            return Collections.unmodifiableSet(cells.keySet());
        }

        @Override
        public Set<Entry<Cell, String>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public int size() {
                    return cells.size();
                }

                @Override
                public Iterator<Entry<Cell, String>> iterator() {
                    Iterator<Entry<Cell, String>> each = cells.entrySet().iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return each.hasNext();
                        }

                        @Override
                        public Entry<Cell, String> next() {
                            Entry<Cell, String> e = each.next();
                            String now = changed.get(e.getKey());
                            return Map.entry(e.getKey(), now != null ? now : e.getValue());
                        }
                    };
                }
            };
        }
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
