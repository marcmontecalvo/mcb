package com.vulpine.mcb.core.arena.plan;

import java.util.ArrayList;
import java.util.List;

/** Block light, spread the way the game does it: each step loses one level and only transparent cells carry it. */
public final class Light {
    private static final int[][] STEPS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private Light() {}

    /** The light level (0..15) of every cell, indexed like the grid. */
    public static byte[] levels(Grid grid) {
        byte[] light = new byte[grid.size()];
        List<List<Integer>> buckets = new ArrayList<>();
        for (int i = 0; i < 16; i++) buckets.add(new ArrayList<>());
        for (int i = 0; i < light.length; i++) {
            int e = grid.emit[i];
            if (e > 0) {
                light[i] = (byte) e;
                buckets.get(e).add(i);
            }
        }
        for (int level = 15; level >= 2; level--) {
            List<Integer> bucket = buckets.get(level);
            // The bucket for this level can only grow from higher levels, so one pass over it is enough.
            for (int i : bucket) {
                if (light[i] != level) continue;
                int z = i % grid.sz, y = i / grid.sz % grid.sy, x = i / (grid.sz * grid.sy);
                for (int[] s : STEPS) {
                    int nx = x + s[0], ny = y + s[1], nz = z + s[2];
                    if (!grid.inBounds(nx, ny, nz)) continue;
                    int j = grid.idx(nx, ny, nz);
                    if (grid.trans[j] != 0 && light[j] < level - 1) {
                        light[j] = (byte) (level - 1);
                        buckets.get(level - 1).add(j);
                    }
                }
            }
        }
        return light;
    }
}
