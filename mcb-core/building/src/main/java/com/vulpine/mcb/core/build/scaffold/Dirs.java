package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The six directions in the order build_plan.py walks them (order decides which cell a search finds first). */
final class Dirs {
    /** Clockwise from north: the order scaffold searches try the horizontal neighbours. */
    static final List<String> CW = List.of("north", "east", "south", "west");
    /** build_plan._VEC: name to unit step, in insertion order. */
    static final Map<String, int[]> VEC = new LinkedHashMap<>();
    /** build_plan._NEIGHBOURS: the VEC steps without names. */
    static final List<int[]> NEIGHBOURS;
    /** The four horizontal steps in scaffolding.py's order. */
    static final int[][] FLAT = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    static {
        VEC.put("north", new int[] {0, 0, -1});
        VEC.put("south", new int[] {0, 0, 1});
        VEC.put("west", new int[] {-1, 0, 0});
        VEC.put("east", new int[] {1, 0, 0});
        VEC.put("up", new int[] {0, 1, 0});
        VEC.put("down", new int[] {0, -1, 0});
        NEIGHBOURS = List.copyOf(VEC.values());
    }

    private Dirs() {}

    static Cell add(Cell p, int[] v) {
        return p.offset(v[0], v[1], v[2]);
    }
}
