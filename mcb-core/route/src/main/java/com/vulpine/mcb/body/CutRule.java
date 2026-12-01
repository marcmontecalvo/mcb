package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a walk may cut: a known dry full cube with a tool for it that nobody keeps, with nothing unknown and no fluid
 * beside or above it. The only copy of the rule: the planner's edits ask it on the world its edits made, and whoever
 * offers the planner a stand inside rock asks it on the world as it is.
 */
public final class CutRule {
    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final RouteGeometry.Reader reader;
    private final RoutePlanner.EditPolicy policy;

    public CutRule(RouteGeometry.Reader reader, RoutePlanner.EditPolicy policy) {
        this.reader = reader;
        this.policy = policy;
    }

    public boolean allows(int x, int y, int z) {
        var c = reader.cell(x, y, z);
        if (!RoutePlanner.fullDry(c) || policy.keeps(x, y, z) || !policy.breakCosts().containsKey(c.get("block"))) return false;
        // What rests on it falls out of its own cell: that is taken away too.
        for (var p : fallingOn(reader, x, y, z)) if (policy.keeps(p)) return false;
        for (var d : SIDES) {
            var n = reader.cell(x + d[0], y + d[1], z + d[2]);
            if (n == null || floods(n, d)) return false;
            // Sand and gravel beside or above are no hazard (owner ruling): the stack above is priced and dug
            // (fallingStack); one beside stays put. Only a stack over the bot's own head is refused (overHead).
        }
        return true;
    }

    /** The sand and gravel stacked on a cell, which fall when it is cut; the lowest first. */
    public static List<int[]> fallingOn(RouteGeometry.Reader reader, int x, int y, int z) {
        var out = new ArrayList<int[]>();
        for (int up = y + 1; ; up++) {
            var c = reader.cell(x, up, z);
            if (c == null || !RoutePlanner.FALLING.contains(c.get("block"))) return out;
            out.add(new int[]{x, up, z});
        }
    }

    /**
     * A known fluid would flow into the cell. Planning through the unknown leaves an unknown neighbour diggable: it
     * becomes known on the way.
     */
    static boolean besideFluid(RouteGeometry.Reader reader, int x, int y, int z) {
        for (var d : SIDES) {
            var n = reader.cell(x + d[0], y + d[1], z + d[2]);
            if (n != null && floods(n, d)) return true;
        }
        return false;
    }

    /**
     * A fluid in this neighbour would flow into the cut. One below never rises into it: the leaf over a one-deep
     * pool is cut to wade in under it.
     */
    private static boolean floods(Map<String, Object> neighbour, int[] side) {
        return side[1] != -1 && !RoutePlanner.dry(neighbour);
    }
}
