package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.core.reach.Box3;

/** An axis-aligned box in world coordinates. */
public record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    /** Two faces this close count as touching, not overlapping (vanilla's 1e-7). */
    static final double EPSILON = 1e-7;

    /** The box of something this wide and tall standing at (x, y, z). */
    public static Aabb at(double x, double y, double z, double width, double height) {
        double half = width / 2;
        return new Aabb(x - half, y, z - half, x + half, y + height, z + half);
    }

    /** A cell's own box moved to where the cell is. */
    static Aabb of(Box3 box, int x, int y, int z) {
        return new Aabb(x + box.minX(), y + box.minY(), z + box.minZ(), x + box.maxX(), y + box.maxY(), z + box.maxZ());
    }

    public Aabb move(double dx, double dy, double dz) {
        return new Aabb(minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz);
    }

    /** The box swept along a move: it grows in the direction of travel only. */
    Aabb expand(double dx, double dy, double dz) {
        return new Aabb(minX + Math.min(dx, 0), minY + Math.min(dy, 0), minZ + Math.min(dz, 0),
            maxX + Math.max(dx, 0), maxY + Math.max(dy, 0), maxZ + Math.max(dz, 0));
    }

    public Aabb inflate(double xz, double y) {
        return new Aabb(minX - xz, minY - y, minZ - xz, maxX + xz, maxY + y, maxZ + xz);
    }

    public boolean intersects(Aabb o) {
        return minX < o.maxX - EPSILON && maxX > o.minX + EPSILON && minY < o.maxY - EPSILON && maxY > o.minY + EPSILON
            && minZ < o.maxZ - EPSILON && maxZ > o.minZ + EPSILON;
    }

    private double min(int axis) {
        return axis == 0 ? minX : axis == 1 ? minY : minZ;
    }

    private double max(int axis) {
        return axis == 0 ? maxX : axis == 1 ? maxY : maxZ;
    }

    /** How far {@code moving} may go along the axis (at most {@code by}) before it touches this box. */
    double limit(int axis, Aabb moving, double by) {
        for (int other = 0; other < 3; other++) {
            if (other == axis) continue;
            if (moving.max(other) <= min(other) + EPSILON || moving.min(other) >= max(other) - EPSILON) return by;
        }
        if (by > 0 && moving.max(axis) <= min(axis) + EPSILON) return Math.min(by, min(axis) - moving.max(axis));
        if (by < 0 && moving.min(axis) >= max(axis) - EPSILON) return Math.max(by, max(axis) - moving.min(axis));
        return by;
    }
}
