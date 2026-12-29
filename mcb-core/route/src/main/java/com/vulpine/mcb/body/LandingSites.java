package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.Map;

/**
 * Where a flight may come down: known, open to the sky, a floor the body can stand on, and level enough round it that a
 * landing two blocks off, or the slide after it, meets no wall, no drop that hurts and nothing that burns.
 */
final class LandingSites {
    /** A place to land and what it costs to go from it to where the body wants to be, in blocks walked. */
    record Site(int x, int y, int z, double off) { }

    /** How far round a place the ground must be level, and by how much it may fall away there. */
    private static final int ROUND = 2, FALLS_AWAY = 2;
    /** A block up or down on foot is dearer than one along. */
    private static final double CLIMB = 2;

    private final Skyline sky;
    private final RouteGeometry.Reader world;
    private final RouteGeometry geometry;
    private final Map<Long, Boolean> judged = new HashMap<>();
    /** The last search met a column that is not loaded nearer than the site it found. */
    private boolean unknown;

    LandingSites(Skyline sky, RouteGeometry.Reader world) {
        this.sky = sky;
        this.world = world;
        this.geometry = new RouteGeometry(world);
    }

    /** The place nearest (gx, gy, gz) on foot, no farther off than {@code radius} along the ground; null when none is known. */
    Site near(double gx, double gy, double gz, int radius) {
        int cx = (int) Math.floor(gx), cz = (int) Math.floor(gz);
        Site best = null;
        unknown = false;
        for (int ring = 0; ring <= radius && (best == null || ring < best.off()); ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int side = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += Math.max(1, side)) {
                    int x = cx + dx, z = cz + dz, top = sky.top(x, z);
                    if (top == Skyline.UNKNOWN) {
                        unknown = true;
                        continue;
                    }
                    double off = Math.hypot(dx, dz) + CLIMB * Math.abs(top - gy);
                    if ((best == null || off < best.off()) && lands(x, z)) best = new Site(x, top, z, off);
                }
            }
        }
        return best;
    }

    /** Whether the last search is not the last word: ground nearer than what it found is still to load. */
    boolean unknown() { return unknown; }

    /** Whether a body may come down on this column. */
    boolean lands(int x, int z) {
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Boolean known = judged.get(key);
        if (known == null) judged.put(key, known = judge(x, z));
        return known;
    }

    /** Whether the column ends in water a body can splash into. */
    boolean water(int x, int z) {
        int top = sky.top(x, z);
        var cell = top == Skyline.UNKNOWN ? null : world.cell(x, top - 1, z);
        return cell != null && "minecraft:water".equals(cell.get("fluid"));
    }

    private boolean judge(int x, int z) {
        int top = sky.top(x, z);
        for (int dx = -ROUND; dx <= ROUND; dx++) for (int dz = -ROUND; dz <= ROUND; dz++) {
            int beside = sky.top(x + dx, z + dz);
            if (beside == Skyline.UNKNOWN) unknown = true;
            if (beside == Skyline.UNKNOWN || beside > top || beside < top - FALLS_AWAY) return false;
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int y = sky.top(x + dx, z + dz);
            if (!geometry.standable(new RouteMotor.Point(x + dx, y, z + dz)) || farmland(x + dx, y - 1, z + dz)) return false;
        }
        return true;
    }

    /** A landing tramples it. */
    private boolean farmland(int x, int y, int z) {
        var cell = world.cell(x, y, z);
        return cell != null && "minecraft:farmland".equals(cell.get("block"));
    }
}
