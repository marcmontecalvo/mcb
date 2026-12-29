package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Where a flight may come down: known, open to the sky, a floor the body can stand on, and level enough round it that a
 * landing two blocks off, or the slide after it, meets no wall, no drop that hurts and nothing that burns. Ground that is
 * only roughly so will do at a price, and water where no ground is near.
 */
final class LandingSites {
    /** A place to land and what it costs to go from it to where the body wants to be, in blocks walked; steps: with ground a block higher beside it. */
    record Site(int x, int y, int z, double off, boolean steps) { }

    /** How far round a place the ground must be level, and by how much it may fall away there. */
    private static final int ROUND = 2, FALLS_AWAY = 2;
    /** What a landing on a slope or among trees costs over one on level ground, and one in water, in blocks walked. */
    private static final double UNEVEN = 6, WET = 24;
    /** How far apart two places are that are worth trying one after the other. */
    private static final double APART = 4;
    /** A block up or down on foot is dearer than one along. */
    private static final double CLIMB = 2;

    private final Skyline sky;
    private final RouteGeometry.Reader world;
    private final RouteGeometry geometry;
    private final Map<Long, Double> judged = new HashMap<>();
    /** The last search met a column that is not loaded nearer than the site it found. */
    private boolean unknown;

    LandingSites(Skyline sky, RouteGeometry.Reader world) {
        this.sky = sky;
        this.world = world;
        this.geometry = new RouteGeometry(world);
    }

    /**
     * The places nearest (gx, gy, gz) on foot, the nearest first, no farther off than {@code radius} along the ground and
     * some way apart: where one is walled in by trees the next may not be.
     */
    List<Site> near(double gx, double gy, double gz, int radius, int count) {
        int cx = (int) Math.floor(gx), cz = (int) Math.floor(gz);
        var found = new ArrayList<Site>();
        List<Site> best = List.of();
        unknown = false;
        for (int ring = 0; ring <= radius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int side = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += Math.max(1, side)) {
                    int x = cx + dx, z = cz + dz, top = sky.top(x, z);
                    if (top == Skyline.UNKNOWN) {
                        unknown = true;
                        continue;
                    }
                    double off = Math.hypot(dx, dz) + CLIMB * Math.abs(top - gy), rough = rough(x, z);
                    if (!Double.isNaN(rough)) found.add(new Site(x, top, z, off + rough, rough == UNEVEN));
                }
            }
            if (found.size() < count) continue;
            best = apart(found, count);
            if (best.size() == count && best.getLast().off() <= ring) return best;
        }
        return apart(found, count);
    }

    private static List<Site> apart(List<Site> found, int count) {
        found.sort(java.util.Comparator.comparingDouble(Site::off));
        var picked = new ArrayList<Site>();
        for (Site s : found) {
            if (picked.size() == count) break;
            if (picked.stream().allMatch(p -> Math.hypot(p.x() - s.x(), p.z() - s.z()) >= APART)) picked.add(s);
        }
        return picked;
    }

    /** Whether the last search is not the last word: ground nearer than what it found is still to load. */
    boolean unknown() { return unknown; }

    /** What coming down on this column costs over level ground, in blocks walked; NaN where a body may not. */
    double rough(int x, int z) {
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Double known = judged.get(key);
        if (known == null) judged.put(key, known = judge(x, z));
        return known;
    }

    /** Whether the column ends in water a body can splash into. */
    boolean water(int x, int z) {
        int top = sky.top(x, z);
        var cell = top == Skyline.UNKNOWN ? null : world.cell(x, top - 1, z);
        return cell != null && "minecraft:water".equals(cell.get("fluid"));
    }

    private double judge(int x, int z) {
        if (water(x, z)) return WET;
        int top = sky.top(x, z);
        boolean level = true;
        for (int dx = -ROUND; dx <= ROUND; dx++) for (int dz = -ROUND; dz <= ROUND; dz++) {
            boolean next = Math.max(Math.abs(dx), Math.abs(dz)) <= 1;
            int beside = sky.top(x + dx, z + dz);
            if (beside == Skyline.UNKNOWN) unknown = true;
            if (beside == Skyline.UNKNOWN || next && (beside > top + 1 || beside < top - FALLS_AWAY)) return Double.NaN;
            level &= beside <= top && beside >= top - FALLS_AWAY;
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int y = sky.top(x + dx, z + dz);
            if (water(x + dx, z + dz)) level = false;
            else if (!geometry.standable(new RouteMotor.Point(x + dx, y, z + dz)) || farmland(x + dx, y - 1, z + dz)) return Double.NaN;
        }
        return level ? 0 : UNEVEN;
    }

    /** A landing tramples it. */
    private boolean farmland(int x, int y, int z) {
        var cell = world.cell(x, y, z);
        return cell != null && "minecraft:farmland".equals(cell.get("block"));
    }
}
