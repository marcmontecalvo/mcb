package com.vulpine.mcb.core.world;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** Finds blocks by kind. Only loaded chunks are looked at; a scan never loads one. */
@FunctionalInterface
public interface WorldScan {
    /**
     * What to look for.
     *
     * @param blocks block ids ({@code minecraft:oak_log}), any state
     * @param centre the middle of the area
     * @param radius how far the area reaches in x and in z
     * @param up how far it reaches above the centre
     * @param down how far it reaches below the centre
     * @param limit how many to return at most: the nearest ones
     */
    record Query(Set<String> blocks, Cell centre, int radius, int up, int down, int limit) {
        public Query {
            blocks = java.util.Collections.unmodifiableSortedSet(new TreeSet<>(blocks));
            Objects.requireNonNull(centre, "centre");
            if (radius < 0 || up < 0 || down < 0) throw new IllegalArgumentException("a scan area cannot be negative: " + radius + ", " + up + ", " + down);
            if (limit <= 0) throw new IllegalArgumentException("a scan needs a limit: " + limit);
        }

        public Box area() {
            return new Box(centre.offset(-radius, -down, -radius), centre.offset(radius, up, radius));
        }
    }

    /** A block found: where, and its id. */
    record Found(Cell cell, String block) {}

    /** The nearest matching blocks, nearest to the centre first (ties by cell). */
    List<Found> find(Query query);

    /** A scan that reads every cell of {@code world} in the area: right for any world, fast only for small areas. */
    static WorldScan over(WorldView world) {
        return new SectionScan(new SectionScan.Sections() {
            @Override
            public SectionScan.Reader open(Cell section, Set<String> blocks) {
                return (x, y, z) -> {
                    String state = world.state(new Cell(x, y, z));
                    if (state == null) return null;
                    int props = state.indexOf('[');
                    String block = props < 0 ? state : state.substring(0, props);
                    return blocks.contains(block) ? block : null;
                };
            }
        });
    }
}
