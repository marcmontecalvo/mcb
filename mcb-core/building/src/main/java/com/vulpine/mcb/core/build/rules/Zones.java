package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;

/**
 * Work zones: square tiles of the footprint, {@link #ZONE} columns a side, about what the body covers
 * from two or three stances. The build is done one zone at a time, bottom up inside the zone, the way
 * a person finishes one wing before walking to the next (run 20261119T133618892664Z built by whole
 * layers: 824 walks, 47 of them 12-24 blocks across the house between two placements).
 * The "storeys" order of the Python is not ported (A/B variant; zones is the default).
 */
public final class Zones {
    public static final int ZONE = 8;
    /** The body's block interaction range. */
    public static final double WORK_REACH = 4.5;

    private static final int[][] FLAT = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Zones() {}

    /** The work zone of a cell (cells outside the footprint: the nearest zone). */
    public static Zone zoneOf(Template template, Cell pos) {
        int hx = Math.max(0, (template.size().x() - 1) / ZONE);
        int hz = Math.max(0, (template.size().z() - 1) / ZONE);
        int zx = Math.floorDiv(pos.x() - template.origin().x(), ZONE);
        int zz = Math.floorDiv(pos.z() - template.origin().z(), ZONE);
        return new Zone(Math.min(Math.max(zx, 0), hx), Math.min(Math.max(zz, 0), hz));
    }

    /**
     * Two template blocks beside {@code pos} at right angles. Placed after them it is a pocket whose
     * faces show only from inside it (run 20261102T223417173633Z), so it goes first in its layer.
     */
    public static boolean insideCorner(Template template, Cell pos) {
        int[][] solid = new int[4][];
        int n = 0;
        for (int[] d : FLAT) {
            String s = template.cells().get(pos.offset(d[0], 0, d[1]));
            if (s != null && !States.AIR.contains(States.parse(s).name())) solid[n++] = d;
        }
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i != j && solid[i][0] * solid[j][0] + solid[i][1] * solid[j][1] == 0) return true;
            }
        }
        return false;
    }
}
